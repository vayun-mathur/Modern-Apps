//! whisper's decode loop: a log-mel window to a list of token ids, one token at a time.
//!
//! # Why this is here rather than in Kotlin
//!
//! It was in Kotlin, inside `WhisperOnnxEngine`, threading nineteen ONNX tensors per step. The two
//! GPU stages arrive here as a **trait** instead so the sequencing is host-testable against a
//! scripted stub — the pattern [`super::translate`], [`super::ocr`] and [`super::supertonic`] all
//! use — because the order of the special tokens is where the mistakes are and none of them needs a
//! device to catch.
//!
//! # The prompt is four tokens, and `<|notimestamps|>` is one of them
//!
//! ```text
//! <|startoftranscript|>  <|xx|>  <|transcribe|>  <|notimestamps|>
//!        50258            lang       50359            50363
//! ```
//!
//! Dropping the last one does not fail: it changes the output from plain text to `<|0.00|>`-style
//! timestamped text, because the model was trained to predict a timestamp first unless told not to.
//! That is the same shape of hazard as SMaLL-100's "the target language goes on the source side",
//! and `tests::the_prompt_is_four_tokens_ending_in_no_timestamps` is what pins it.
//!
//! The reference feeds all four at once with `use_cache_branch=false`. This feeds them one at a
//! time, because [`crate::nets::whisper::Mode::DecodeStep`] is one query per step — and for a
//! causal decoder those are the same thing: token `t`'s hidden state depends only on tokens
//! `0..=t`, whichever order they were presented in. It costs three extra steps out of ~30.
//!
//! # Language detection is the first step's logits, not an extra pass
//!
//! With only `<|startoftranscript|>` fed, the highest-scoring **language token** is the detected
//! language — that is how whisper's own detection works. So step 0 is run whether or not the caller
//! named a language, and its logits are simply ignored when they did. No extra forward pass.
//!
//! The code-to-token table stays with the caller, as [`super::translate`]'s does: Kotlin already
//! reads `lang_to_id` out of `generation_config.json`, and duplicating 99 entries here would be two
//! places to get wrong.
//!
//! # Greedy, and the ids come back raw
//!
//! No beam search, matching the engine this replaces. And [`transcribe`] returns **token ids**, not
//! text: `WhisperTokenizer` is Kotlin, it is what skips the ids at or above 50,257 that have no text
//! form, and it stays untouched by this port.

/// Tokens the loop will emit before giving up.
///
/// One 30-second window cannot say more than this. It is the guard against a greedy decode that
/// never emits `<|endoftext|>`, which it can do by repeating itself, and it is the same 224 the
/// engine this replaces used.
pub const MAX_NEW_TOKENS: usize = 224;

/// Tokens the prompt occupies before the first generated one. See the module docs.
pub const PROMPT_TOKENS: usize = 4;

/// The special ids and suppression lists a decode needs, all read from `generation_config.json`.
///
/// Carried as a struct rather than as eight arguments because the caller builds it once, at
/// construction, and a decode is then one call. Every field is a `u32` id in the model's 51,865-entry
/// vocabulary; [`Decoding::check`] refuses anything outside it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Decoding {
    /// `<|startoftranscript|>`, 50258. `decoder_start_token_id`.
    pub start_of_transcript: u32,
    /// `<|endoftext|>`, 50257. `eos_token_id`, and what ends the loop.
    pub end_of_text: u32,
    /// `<|transcribe|>`, 50359. **Not** `<|translate|>`, which is the id one lower and would
    /// produce English for every language.
    pub transcribe: u32,
    /// `<|notimestamps|>`, 50363. See the module docs for what dropping it does.
    pub no_timestamps: u32,
    /// `max_length`, 448, which is also the decoder's position table.
    pub max_length: usize,
    /// The 99 `<|xx|>` language ids, in any order. Scored against each other when the caller did
    /// not name a language.
    pub languages: Vec<u32>,
    /// Never-emit ids — music notes and formatting artefacts — that upstream masks out.
    pub suppress: Vec<u32>,
    /// Additionally suppressed at the **first generated position only**: a leading space and
    /// `<|endoftext|>`, so a window with speech in it cannot return nothing.
    pub suppress_at_begin: Vec<u32>,
}

impl Decoding {
    /// Refuse a configuration that cannot have come from this model's `generation_config.json`.
    ///
    /// Checked at construction rather than per decode, and loudly: every one of these is an id the
    /// loop feeds or compares against, so a wrong one produces confident wrong text.
    pub fn check(&self, vocabulary: u32) -> Result<(), String> {
        let named = [
            ("start_of_transcript", self.start_of_transcript),
            ("end_of_text", self.end_of_text),
            ("transcribe", self.transcribe),
            ("no_timestamps", self.no_timestamps),
        ];
        for (what, id) in named {
            if id >= vocabulary {
                return Err(format!("{what} is {id}, past the {vocabulary}-entry vocabulary"));
            }
        }
        if self.languages.is_empty() {
            return Err(
                "no language tokens, so a language can be neither named nor detected".into()
            );
        }
        if let Some(&id) = self.languages.iter().find(|&&id| id >= vocabulary) {
            return Err(format!("language token {id} is past the vocabulary"));
        }
        if self.max_length <= PROMPT_TOKENS {
            return Err(format!(
                "max_length {} leaves nothing after the {PROMPT_TOKENS}-token prompt",
                self.max_length
            ));
        }
        Ok(())
    }

    /// Tokens the loop may generate: whatever the position table has left, capped at
    /// [`MAX_NEW_TOKENS`].
    fn budget(&self) -> usize {
        self.max_length.saturating_sub(PROMPT_TOKENS).min(MAX_NEW_TOKENS)
    }
}

/// The two GPU stages, as a trait, so the loop below is host-testable.
pub trait Nets {
    /// The encoder over one 30-second log-mel window, `[80 * 3000]` row-major.
    ///
    /// Run once. It also computes every decoder layer's cross-attention keys and values, which the
    /// implementation retains — so unlike [`super::translate::Nets`] nothing is handed back here.
    fn encode(&mut self, mel: &[f32]) -> Result<(), String>;

    /// One decoder step: the token in, the logits over the whole vocabulary out.
    ///
    /// `step` is the position, so the implementation knows how long its self-attention cache should
    /// be and where to append this token's key and value.
    fn decode_step(&mut self, token: u32, step: usize) -> Result<Vec<f32>, String>;
}

/// Transcribe one log-mel window into token ids, for the caller's tokenizer to decode.
///
/// `language` is a `<|xx|>` token the caller resolved from a code, or `None` to detect. An unknown
/// code should arrive as `None` rather than as a guess: detection is what whisper does by default
/// and is better than the wrong language.
///
/// An empty result means the window held nothing the model would transcribe, which is not a failure.
pub fn transcribe(
    nets: &mut dyn Nets,
    config: &Decoding,
    mel: &[f32],
    language: Option<u32>,
) -> Result<Vec<u32>, String> {
    if let Some(id) = language {
        if !config.languages.contains(&id) {
            return Err(format!(
                "{id} is not one of the {} language tokens",
                config.languages.len()
            ));
        }
    }
    nets.encode(mel)?;

    // Step 0 is `<|startoftranscript|>` alone, and its logits are the language distribution — which
    // is run whether or not the caller named a language, because the token has to be fed either way.
    let mut logits = nets.decode_step(config.start_of_transcript, 0)?;
    let language = match language {
        Some(id) => id,
        None => best_of(&logits, &config.languages)
            .ok_or("the decoder scored no language token at step 0")?,
    };
    // The rest of the prompt. Each of these three positions' logits is discarded: the model is
    // predicting the next *prompt* token, which is already decided.
    for (offset, token) in
        [language, config.transcribe, config.no_timestamps].into_iter().enumerate()
    {
        logits = nets.decode_step(token, 1 + offset)?;
    }

    // `logits` now predicts the first token of the transcript.
    let mut produced: Vec<u32> = Vec::new();
    let budget = config.budget();
    for index in 0..budget {
        let begin: &[u32] = if index == 0 { &config.suppress_at_begin } else { &[] };
        let next = argmax(&logits, &config.suppress, begin).ok_or_else(|| {
            format!("the decoder returned {} usable logits at token {index}", logits.len())
        })?;
        if next == config.end_of_text {
            break;
        }
        produced.push(next);
        if produced.len() == budget {
            // The budget is spent, so there is no next token to predict and no step to run for it.
            break;
        }
        logits = nets.decode_step(next, PROMPT_TOKENS + index)?;
    }
    Ok(produced)
}

/// The highest-scoring id among `candidates`, or `None` if none of them is in range.
///
/// Used for language detection, which scores the 99 language tokens against each other and ignores
/// every other logit — including the far larger text ones, which is why this is not an `argmax` with
/// a mask.
fn best_of(logits: &[f32], candidates: &[u32]) -> Option<u32> {
    let mut best: Option<(u32, f32)> = None;
    for &id in candidates {
        let Some(&value) = logits.get(id as usize) else {
            continue;
        };
        if value.is_nan() {
            continue;
        }
        if best.is_none_or(|(_, top)| value > top) {
            best = Some((id, value));
        }
    }
    best.map(|(id, _)| id)
}

/// The index of the largest value, skipping every id in `suppress` or `also`.
///
/// Ties take the lowest index, which is what `argmax` does everywhere else here and what makes a
/// greedy decode reproducible. NaN never wins, so a net that produced one degrades to picking some
/// other token rather than to whichever comparison happened first.
fn argmax(logits: &[f32], suppress: &[u32], also: &[u32]) -> Option<u32> {
    let mut best: Option<(usize, f32)> = None;
    for (index, &value) in logits.iter().enumerate() {
        if value.is_nan() {
            continue;
        }
        let id = index as u32;
        if suppress.contains(&id) || also.contains(&id) {
            continue;
        }
        if best.is_none_or(|(_, top)| value > top) {
            best = Some((index, value));
        }
    }
    best.map(|(index, _)| index as u32)
}

include!("whisper_part1.rs");
