//! Host-CPU streaming Zipformer transducer decoder, joiner, token table, and greedy search
//! (Stage D of the Rewind port).
//!
//! Mirrors the contract pinned in `scripts/ml/zipformer_greedy.py` against
//! `zipformer_decoder.maml` (graph id 29, 5 fp16 tensors) and `zipformer_joiner.maml`
//! (graph id 30, 3 tensors: int8 linear + fp16 scale + fp16 bias):
//!
//! * [`TokenTable`] parses 0-indexed `tokens.txt` (500 active BPE pieces + trailing FST
//!   disambiguation markers `#0`/`#1`), validates `<blk>` / `<sos/eos>` / `<unk>`, and renders
//!   emitted token IDs by replacing SentencePiece `▁` (U+2581) with ASCII space and stripping
//!   leading whitespace.
//! * [`ZipformerDecoder`] runs the stateless context-2 predictor on the CPU: embedding gather ->
//!   grouped 1D conv (`groups = 128`, `kernel = 2`) -> ReLU -> `decoder_proj` (`[512, 512]`).
//! * [`ZipformerJoiner`] runs `tanh(encoder_out + decoder_out) @ W^T + bias` -> `[500]` logits
//!   against the dequantized int8 linear kernel.
//! * [`GreedySearch`] implements `OnlineTransducerGreedySearchDecoder` with `max_sym_per_frame = 1`,
//!   caching `decoder_out` across blank frames so blank frames pay zero decoder evaluations.

use std::path::Path;

use crate::weights::{graph, Reader, Weights};

/// Active transducer vocabulary size (token IDs `0..VOCAB_SIZE`).
pub const VOCAB_SIZE: usize = 500;
/// RNN-T blank symbol (`<blk>`), never emitted to output text.
pub const BLANK_ID: u32 = 0;
/// Start/end-of-sentence token ID (`<sos/eos>`).
pub const SOS_EOS_ID: u32 = 1;
/// Unknown token ID (`<unk>`).
pub const UNK_ID: u32 = 2;
/// Stateless decoder context window (`y: [y0, y1]`).
pub const CONTEXT_SIZE: usize = 2;
/// Encoder output feature width (`encoder_out` last dim).
pub const ENCODER_DIM: usize = 512;
/// Joiner hidden/input width (`decoder_out` and `encoder_out`).
pub const JOINER_DIM: usize = 512;
/// Group count of `decoder.conv` (`groups = 128`, `512 / 128 = 4` channels per group).
pub const DECODER_CONV_GROUPS: usize = 128;
/// Channels per group in `decoder.conv`.
pub const DECODER_GROUP_CH: usize = JOINER_DIM / DECODER_CONV_GROUPS;
/// Encoder output frame shift in seconds (`10 ms * 4x subsampling = 40 ms`).
pub const FRAME_SHIFT_SEC: f32 = 0.04;
/// Exact tensor count in `zipformer_decoder.maml` (graph id 29).
pub const DECODER_TENSORS: usize = 5;
/// Exact tensor count in `zipformer_joiner.maml` (graph id 30).
pub const JOINER_TENSORS: usize = 3;
/// SentencePiece word-boundary marker (`▁`).
pub const SPIECE_UNDERLINE: char = '\u{2581}';

/// 0-indexed SentencePiece BPE token table parsed from `tokens.txt`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TokenTable {
    pieces: Vec<String>,
}

impl TokenTable {
    /// Parse `tokens.txt` text (`<piece> <id>` per line, strictly 0-indexed).
    pub fn parse(text: &str) -> Result<Self, String> {
        let mut pieces = Vec::new();
        for raw in text.lines() {
            let line = raw.trim_end_matches('\r');
            if line.is_empty() {
                continue;
            }
            let (piece, id_str) = line.rsplit_once(' ').ok_or_else(|| {
                format!("tokens.txt line {} missing space delimiter", pieces.len())
            })?;
            let id: usize = id_str.parse().map_err(|e| {
                format!("tokens.txt invalid id {id_str:?} at line {}: {e}", pieces.len())
            })?;
            if id != pieces.len() {
                return Err(format!("tokens.txt id mismatch at line {}: got {id}", pieces.len()));
            }
            pieces.push(piece.to_string());
        }
        let table = Self { pieces };
        table.validate()?;
        Ok(table)
    }

    /// Read and parse `tokens.txt` from disk.
    pub fn from_file(path: &Path) -> Result<Self, String> {
        let text = std::fs::read_to_string(path)
            .map_err(|e| format!("read tokens {}: {e}", path.display()))?;
        Self::parse(&text)
    }

    fn validate(&self) -> Result<(), String> {
        if self.pieces.len() < VOCAB_SIZE {
            return Err(format!(
                "tokens.txt has {} entries < vocab_size {VOCAB_SIZE}",
                self.pieces.len()
            ));
        }
        if self.pieces[BLANK_ID as usize] != "<blk>" {
            return Err(format!(
                "expected blank_id={BLANK_ID} to be '<blk>', got {:?}",
                self.pieces[BLANK_ID as usize]
            ));
        }
        if self.pieces[SOS_EOS_ID as usize] != "<sos/eos>" {
            return Err(format!(
                "expected sos/eos at {SOS_EOS_ID}, got {:?}",
                self.pieces[SOS_EOS_ID as usize]
            ));
        }
        if self.pieces[UNK_ID as usize] != "<unk>" {
            return Err(format!(
                "expected unk at {UNK_ID}, got {:?}",
                self.pieces[UNK_ID as usize]
            ));
        }
        Ok(())
    }

    /// Total lines parsed from `tokens.txt` (including trailing disambiguation symbols).
    pub fn len(&self) -> usize {
        self.pieces.len()
    }

    /// Returns `true` if the table has no entries (always `false` after validation).
    pub fn is_empty(&self) -> bool {
        self.pieces.is_empty()
    }

    /// Active model vocabulary size (`0..VOCAB_SIZE`).
    pub fn vocab_size(&self) -> usize {
        VOCAB_SIZE
    }

    /// Trailing FST disambiguation tokens (`id >= VOCAB_SIZE`, e.g. `#0`, `#1`).
    pub fn disambig_tokens(&self) -> Vec<(u32, &str)> {
        self.pieces[VOCAB_SIZE..]
            .iter()
            .enumerate()
            .map(|(off, s)| ((VOCAB_SIZE + off) as u32, s.as_str()))
            .collect()
    }

    /// Raw piece for an active vocabulary token ID (`0..VOCAB_SIZE`).
    pub fn piece(&self, token_id: u32) -> Result<&str, String> {
        let idx = token_id as usize;
        if idx >= VOCAB_SIZE {
            return Err(format!("token_id {token_id} out of active vocab [0, {VOCAB_SIZE})"));
        }
        Ok(&self.pieces[idx])
    }

    /// Render one active token ID with U+2581 (`▁`) replaced by ASCII space.
    pub fn render_piece(&self, token_id: u32) -> Result<String, String> {
        Ok(self.piece(token_id)?.replace(SPIECE_UNDERLINE, " "))
    }

    /// Decode emitted token IDs into text: skip `BLANK_ID`, replace `▁` with `' '`,
    /// concatenate, and strip leading whitespace (matches `sherpa-onnx` `result.text`).
    pub fn decode_ids(&self, token_ids: &[u32]) -> Result<String, String> {
        let mut out = String::new();
        for &tid in token_ids {
            if tid == BLANK_ID {
                continue;
            }
            let piece = self.piece(tid)?;
            for ch in piece.chars() {
                if ch == SPIECE_UNDERLINE {
                    out.push(' ');
                } else {
                    out.push(ch);
                }
            }
        }
        Ok(out.trim_start().to_string())
    }
}

/// Host-CPU stateless Zipformer transducer predictor (`zipformer_decoder.maml`, graph id 29).
pub struct ZipformerDecoder {
    /// `[VOCAB_SIZE, JOINER_DIM]` row-major.
    embedding: Vec<f32>,
    /// `[JOINER_DIM, DECODER_GROUP_CH, CONTEXT_SIZE]` row-major (`[512, 4, 1, 2]`).
    conv_weight: Vec<f32>,
    /// `[JOINER_DIM]` (zero-synthesised in `.maml`, applied verbatim).
    conv_bias: Vec<f32>,
    /// `[JOINER_DIM, JOINER_DIM]` row-major (`[out, in]`).
    proj_weight: Vec<f32>,
    /// `[JOINER_DIM]`.
    proj_bias: Vec<f32>,
}

impl ZipformerDecoder {
    /// Load decoder weights from an in-memory [`Weights`] parsed for [`graph::ZIPFORMER_DECODER`].
    pub fn from_weights(weights: &Weights) -> Result<Self, String> {
        if weights.graph_id != graph::ZIPFORMER_DECODER {
            return Err(format!(
                "decoder graph_id {}, expected {}",
                weights.graph_id,
                graph::ZIPFORMER_DECODER
            ));
        }
        if weights.len() != DECODER_TENSORS {
            return Err(format!(
                "decoder has {} tensors, expected {DECODER_TENSORS}",
                weights.len()
            ));
        }
        Self::from_reader(&weights.reader())
    }

    /// Load decoder weights through a [`Reader`] (supports both [`Weights`] and [`crate::weights::Streamed`]).
    pub fn from_reader(reader: &Reader<'_>) -> Result<Self, String> {
        let embedding = reader.fp16(0, &[VOCAB_SIZE as u32, JOINER_DIM as u32])?;
        let conv_weight = reader
            .fp16(1, &[JOINER_DIM as u32, DECODER_GROUP_CH as u32, 1, CONTEXT_SIZE as u32])?;
        let conv_bias = reader.fp16(2, &[JOINER_DIM as u32])?;
        let proj_weight = reader.fp16(3, &[JOINER_DIM as u32, JOINER_DIM as u32, 1, 1])?;
        let proj_bias = reader.fp16(4, &[JOINER_DIM as u32])?;
        Ok(Self { embedding, conv_weight, conv_bias, proj_weight, proj_bias })
    }

    /// Compute `decoder_out: [512]` into `out` for context `[y0, y1]`.
    pub fn forward_into(
        &self,
        context: [u32; CONTEXT_SIZE],
        out: &mut [f32],
    ) -> Result<(), String> {
        if out.len() != JOINER_DIM {
            return Err(format!("decoder out len {}, expected {JOINER_DIM}", out.len()));
        }
        let y0 = context[0] as usize;
        let y1 = context[1] as usize;
        if y0 >= VOCAB_SIZE || y1 >= VOCAB_SIZE {
            return Err(format!(
                "decoder context {:?} out of active vocab [0, {VOCAB_SIZE})",
                context
            ));
        }
        let emb0 = &self.embedding[y0 * JOINER_DIM..(y0 + 1) * JOINER_DIM];
        let emb1 = &self.embedding[y1 * JOINER_DIM..(y1 + 1) * JOINER_DIM];

        // Grouped 1D conv (groups = 128, kernel = 2) + ReLU.
        let mut hidden = [0.0f32; JOINER_DIM];
        for (oc, h_slot) in hidden.iter_mut().enumerate() {
            let g_base = (oc / DECODER_GROUP_CH) * DECODER_GROUP_CH;
            let w_base = oc * DECODER_GROUP_CH * CONTEXT_SIZE;
            let mut acc = self.conv_bias[oc];
            for ic in 0..DECODER_GROUP_CH {
                let w0 = self.conv_weight[w_base + ic * 2];
                let w1 = self.conv_weight[w_base + ic * 2 + 1];
                acc += emb0[g_base + ic] * w0 + emb1[g_base + ic] * w1;
            }
            *h_slot = acc.max(0.0);
        }

        // Linear projection `hidden @ proj_weight^T + proj_bias`.
        for (o, out_slot) in out.iter_mut().enumerate() {
            let row = &self.proj_weight[o * JOINER_DIM..(o + 1) * JOINER_DIM];
            let mut acc = self.proj_bias[o];
            for (&w, &x) in row.iter().zip(hidden.iter()) {
                acc += w * x;
            }
            *out_slot = acc;
        }
        Ok(())
    }

    /// Compute `decoder_out: Vec<f32>` (`[512]`) for context `[y0, y1]`.
    pub fn forward(&self, context: [u32; CONTEXT_SIZE]) -> Result<Vec<f32>, String> {
        let mut out = vec![0.0f32; JOINER_DIM];
        self.forward_into(context, &mut out)?;
        Ok(out)
    }
}

/// Host-CPU Zipformer transducer joiner (`zipformer_joiner.maml`, graph id 30).
pub struct ZipformerJoiner {
    /// Dequantized `[VOCAB_SIZE, JOINER_DIM]` row-major (`int8 * scale`).
    weight: Vec<f32>,
    /// `[VOCAB_SIZE]`.
    bias: Vec<f32>,
}

impl ZipformerJoiner {
    /// Load joiner weights from an in-memory [`Weights`] parsed for [`graph::ZIPFORMER_JOINER`].
    pub fn from_weights(weights: &Weights) -> Result<Self, String> {
        if weights.graph_id != graph::ZIPFORMER_JOINER {
            return Err(format!(
                "joiner graph_id {}, expected {}",
                weights.graph_id,
                graph::ZIPFORMER_JOINER
            ));
        }
        if weights.len() != JOINER_TENSORS {
            return Err(format!("joiner has {} tensors, expected {JOINER_TENSORS}", weights.len()));
        }
        Self::from_reader(&weights.reader())
    }

    /// Load joiner weights through a [`Reader`] (supports both [`Weights`] and [`crate::weights::Streamed`]).
    pub fn from_reader(reader: &Reader<'_>) -> Result<Self, String> {
        let weight = reader.int8_all(0, 1, &[VOCAB_SIZE as u32, JOINER_DIM as u32, 1, 1])?;
        let bias = reader.fp16(2, &[VOCAB_SIZE as u32])?;
        Ok(Self { weight, bias })
    }

    /// Compute `logits: [500]` into `logits` from one `encoder_out: [512]` and `decoder_out: [512]`.
    pub fn forward_into(
        &self,
        encoder_out: &[f32],
        decoder_out: &[f32],
        logits: &mut [f32],
    ) -> Result<(), String> {
        if encoder_out.len() != JOINER_DIM {
            return Err(format!(
                "joiner encoder_out len {}, expected {JOINER_DIM}",
                encoder_out.len()
            ));
        }
        if decoder_out.len() != JOINER_DIM {
            return Err(format!(
                "joiner decoder_out len {}, expected {JOINER_DIM}",
                decoder_out.len()
            ));
        }
        if logits.len() != VOCAB_SIZE {
            return Err(format!("joiner logits len {}, expected {VOCAB_SIZE}", logits.len()));
        }
        let mut hidden = [0.0f32; JOINER_DIM];
        for ((h, &e), &d) in hidden.iter_mut().zip(encoder_out.iter()).zip(decoder_out.iter()) {
            *h = (e + d).tanh();
        }
        for (v, slot) in logits.iter_mut().enumerate() {
            let row = &self.weight[v * JOINER_DIM..(v + 1) * JOINER_DIM];
            let mut acc = self.bias[v];
            for (&w, &x) in row.iter().zip(hidden.iter()) {
                acc += w * x;
            }
            *slot = acc;
        }
        Ok(())
    }

    /// Compute `logits: Vec<f32>` (`[500]`) from one `encoder_out: [512]` and `decoder_out: [512]`.
    pub fn forward(&self, encoder_out: &[f32], decoder_out: &[f32]) -> Result<Vec<f32>, String> {
        let mut logits = vec![0.0f32; VOCAB_SIZE];
        self.forward_into(encoder_out, decoder_out, &mut logits)?;
        Ok(logits)
    }
}

/// Persistent per-stream greedy transducer decoder state (`max_sym_per_frame = 1`).
#[derive(Clone, Debug)]
pub struct GreedySearch {
    hyp: Vec<u32>,
    timestamps: Vec<f32>,
    frame_offset: usize,
    num_trailing_blanks: usize,
    blank_penalty: f32,
    decoder_out: Vec<f32>,
    logits: Vec<f32>,
}

impl GreedySearch {
    /// Initialize a fresh stream with `hyp = [BLANK_ID, BLANK_ID]` and cached `decoder([0, 0])`.
    pub fn new(decoder: &ZipformerDecoder, blank_penalty: f32) -> Result<Self, String> {
        let mut state = Self {
            hyp: vec![BLANK_ID; CONTEXT_SIZE],
            timestamps: Vec::new(),
            frame_offset: 0,
            num_trailing_blanks: 0,
            blank_penalty,
            decoder_out: vec![0.0f32; JOINER_DIM],
            logits: vec![0.0f32; VOCAB_SIZE],
        };
        decoder.forward_into([BLANK_ID; CONTEXT_SIZE], &mut state.decoder_out)?;
        Ok(state)
    }

    /// Reset decoder hypothesis and caches for a new utterance (leaving encoder caches untouched).
    pub fn reset(&mut self, decoder: &ZipformerDecoder) -> Result<(), String> {
        self.hyp.clear();
        self.hyp.resize(CONTEXT_SIZE, BLANK_ID);
        self.timestamps.clear();
        self.frame_offset = 0;
        self.num_trailing_blanks = 0;
        decoder.forward_into([BLANK_ID; CONTEXT_SIZE], &mut self.decoder_out)
    }

    /// Run greedy transducer search over `encoder_out` (`[T_out, 512]` flattened).
    ///
    /// Emits at most one non-blank symbol per encoder frame (`max_sym_per_frame = 1`),
    /// returning the newly emitted token IDs for this chunk.
    pub fn decode_chunk(
        &mut self,
        encoder_out: &[f32],
        decoder: &ZipformerDecoder,
        joiner: &ZipformerJoiner,
    ) -> Result<Vec<u32>, String> {
        if encoder_out.len() % ENCODER_DIM != 0 {
            return Err(format!(
                "encoder_out len {} is not a multiple of {ENCODER_DIM}",
                encoder_out.len()
            ));
        }
        let t_out = encoder_out.len() / ENCODER_DIM;
        let mut emitted = Vec::new();
        for t in 0..t_out {
            let enc_frame = &encoder_out[t * ENCODER_DIM..(t + 1) * ENCODER_DIM];
            joiner.forward_into(enc_frame, &self.decoder_out, &mut self.logits)?;
            if self.blank_penalty != 0.0 {
                self.logits[BLANK_ID as usize] -= self.blank_penalty;
            }
            let y = argmax(&self.logits) as u32;
            if y != BLANK_ID {
                self.hyp.push(y);
                self.timestamps.push((self.frame_offset + t) as f32 * FRAME_SHIFT_SEC);
                self.num_trailing_blanks = 0;
                let n = self.hyp.len();
                let ctx = [self.hyp[n - 2], self.hyp[n - 1]];
                decoder.forward_into(ctx, &mut self.decoder_out)?;
                emitted.push(y);
            } else {
                self.num_trailing_blanks += 1;
            }
        }
        self.frame_offset += t_out;
        Ok(emitted)
    }

    /// Emitted non-blank token IDs (`hyp[CONTEXT_SIZE..]`).
    pub fn emitted_ids(&self) -> &[u32] {
        &self.hyp[CONTEXT_SIZE..]
    }

    /// Full hypothesis including leading `[BLANK_ID, BLANK_ID]` context.
    pub fn hyp(&self) -> &[u32] {
        &self.hyp
    }

    /// Emitted token timestamps in seconds on the 40 ms encoder frame grid.
    pub fn timestamps(&self) -> &[f32] {
        &self.timestamps
    }

    /// Cumulative encoder output frames processed so far.
    pub fn frame_offset(&self) -> usize {
        self.frame_offset
    }

    /// Consecutive blank frames since the last emitted non-blank token (for endpointing).
    pub fn num_trailing_blanks(&self) -> usize {
        self.num_trailing_blanks
    }

    /// Currently cached predictor vector (`[512]`).
    pub fn decoder_out(&self) -> &[f32] {
        &self.decoder_out
    }

    /// Render the current hypothesis to text using `tokens`.
    pub fn text(&self, tokens: &TokenTable) -> Result<String, String> {
        tokens.decode_ids(self.emitted_ids())
    }
}

fn argmax(values: &[f32]) -> usize {
    let mut best_idx = 0usize;
    let mut best_val = f32::NEG_INFINITY;
    for (i, &v) in values.iter().enumerate() {
        if v > best_val {
            best_val = v;
            best_idx = i;
        }
    }
    best_idx
}

#[cfg(test)]
#[path = "zipformer_tests.rs"]
mod tests;
