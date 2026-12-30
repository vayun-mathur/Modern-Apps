jni_direct! { /// Discard the front end's partial frame and the trunk's 230 ms of context.
Java_com_vayunmathur_library_ml_MlNative_resetMusicGate; (_class: JClass<'l>, handle: jlong) {
    MUSIC_GATE_HANDLES.with(handle, |gate| gate.reset());
} }

jni_direct! { /// Free the gate. Idempotent on the Kotlin side, which nulls its handle first.
Java_com_vayunmathur_library_ml_MlNative_destroyMusicGate; (_class: JClass<'l>, handle: jlong) {
    MUSIC_GATE_HANDLES.remove(handle);
} }

/// whisper-base, as `:speech` holds it. Handed to Kotlin as an opaque `jlong`.
///
/// # One net, two plans, and two kinds of cache
///
/// [`Reshaped`] keyed by [`whisper::Mode`]. The encoder runs once per utterance and the decode step
/// is recorded once - its key carries no step number, which reaches the plan through
/// [`StepParams`] - so a transcription pays one re-record on each switch between the two.
///
/// The **cross-attention** caches are the difference from a plain decoder. Whisper's decoder
/// cross-attends over 1500 encoder positions through each layer's own key and value projections,
/// so recomputing them per step would be 4.7 GMAC against the logits head's 26.5 MMAC.
/// [`whisper::Mode::Encode`] computes them once into tensors that stay on the device, at offsets
/// both plans agree on. See `nets::whisper`.
///
/// # The weights file stays open
///
/// [`whisper::embed_positions`] gathers a 1 KB embedding row per token out of the 26.6 MB tied table
/// on the host, so the [`Streamed`] is retained for the same reason SMaLL-100's is.
struct WhisperHandle {
    net: Reshaped<whisper::Mode>,
    weights: Streamed,
    /// Read from `generation_config.json` by Kotlin and checked once at construction.
    decoding: whisper_post::Decoding,
}

fn whisper_plan(offsets: &Offsets, mode: whisper::Mode) -> Result<Plan, String> {
    whisper::build(offsets, mode)
}

/// The two GPU passes, as [`whisper_post::Nets`] wants them.
///
/// Built per transcription and dropped with it. Neither kind of cache is here: the encoder pass
/// leaves the cross-attention K and V in the arena and the decode plan writes its self-attention
/// rows there too.
struct WhisperNets<'a> {
    net: &'a mut Reshaped<whisper::Mode>,
    weights: &'a Streamed,
    /// Whether this transcription's encoder has run, so a step cannot read last utterance's caches.
    encoded: bool,
}

impl WhisperNets<'_> {
    fn new<'a>(handle: &'a mut WhisperHandle) -> WhisperNets<'a> {
        WhisperNets { net: &mut handle.net, weights: &handle.weights, encoded: false }
    }
}

impl whisper_post::Nets for WhisperNets<'_> {
    fn encode(&mut self, mel: &[f32]) -> Result<(), String> {
        let expected = whisper::MELS as usize * whisper::MEL_FRAMES as usize;
        if mel.len() != expected {
            return Err(format!("{} mel values, not {expected}", mel.len()));
        }
        let net = self.net.at(whisper::Mode::Encode)?;
        // The one output is the hidden states, which only the parity script reads. The twelve
        // cross caches it also computed stay on the device.
        net.infer_raw_many(&[mel])?;
        self.encoded = true;
        Ok(())
    }

    fn decode_step(&mut self, token: u32, step: usize) -> Result<Vec<f32>, String> {
        if !self.encoded {
            return Err("a decode step before the encoder ran".into());
        }
        let cache_len = u32::try_from(step).map_err(|_| "a step past u32")?;
        if cache_len >= whisper::MAX_POSITIONS {
            return Err(format!(
                "step {step} is past the {} the KV cache holds",
                whisper::MAX_POSITIONS
            ));
        }
        // The embedding row and the learned position, both on the host and summed in f32.
        let embedded = whisper::embed_positions(self.weights.reader(), &[token], cache_len)?;

        // One key for every step, so this re-records once - leaving `Encode` - and never again.
        let net = self.net.at(whisper::Mode::DecodeStep)?;
        net.set_params(StepParams { prefix: cache_len, window_start: 0 })?;
        let out = net.infer_raw_many(&[&embedded])?;

        // The logits, and nothing else: the self-attention rows went into the device-side cache.
        if out.len() != 1 {
            return Err(format!("a decode step returned {} tensors, not one", out.len()));
        }
        let logits = out.into_iter().next().ok_or("no logits")?;
        if logits.len() != whisper::VOCAB as usize {
            return Err(format!("{} logits, not {}", logits.len(), whisper::VOCAB));
        }
        Ok(logits)
    }
}

jni_fn! { /// Bring up whisper-base from its one `.maml` and the ids read from `generation_config.json`.
///
/// Returns 0 on failure. The descriptor is an `AssetFileDescriptor`'s, so it carries an offset and a
/// length: the file is a range of the APK rather than a file of its own.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env`, arrays it owns, and a descriptor nothing else holds.
Java_com_vayunmathur_library_ml_MlNative_createWhisper -> jlong; (_class: JClass<'l>, fd: jint, offset: jlong, length: jlong, special: JIntArray<'l>, languages: JIntArray<'l>, suppress: JIntArray<'l>, suppress_at_begin: JIntArray<'l>) |env| {
        // The descriptor first, and adopted into an owning `File` before anything else may fail: the
        // caller detached it, so a path that returns without wrapping it leaks it for the life of the
        // process.
        let Some(file) = adopt_fd(fd) else {
            log(&format!("whisper is unavailable: descriptor {fd} is not open"));
            return Ok(0);
        };
        let built = build_whisper(
            env,
            file,
            offset,
            length,
            &special,
            &languages,
            &suppress,
            &suppress_at_begin,
        );
        Ok(match built {
            Ok(handle) => WHISPER_HANDLES.insert(handle),
            Err(e) => {
                log(&format!("whisper is unavailable: {e}"));
                0
            }
        })
    } }

/// The five scalars `createWhisper` takes in its `special` array, in order.
///
/// An array rather than five `jint` parameters because the JNI signature is already eight arguments
/// wide, and because these five arrive together out of one JSON file.
const WHISPER_SPECIAL: usize = 5;

#[allow(clippy::too_many_arguments)]
fn build_whisper<'l>(
    env: &Env,
    file: File,
    offset: jlong,
    length: jlong,
    special: &JIntArray<'l>,
    languages: &JIntArray<'l>,
    suppress: &JIntArray<'l>,
    suppress_at_begin: &JIntArray<'l>,
) -> Result<WhisperHandle, String> {
    let (at, len) = match (u64::try_from(offset), u64::try_from(length)) {
        (Ok(at), Ok(len)) => (at, len),
        _ => return Err(format!("the graph spans {offset}+{length}")),
    };
    let weights = Streamed::open(file, at, len, graph::WHISPER)?;
    if weights.len() != whisper::TENSORS {
        return Err(format!("a file of {} tensors, not {}", weights.len(), whisper::TENSORS));
    }

    let ids = |array: &JIntArray<'l>| -> Result<Vec<u32>, String> {
        read_int_array(env, array)?
            .into_iter()
            .map(|id| u32::try_from(id).map_err(|_| format!("{id} is not a token")))
            .collect()
    };
    let special = ids(special)?;
    let [start_of_transcript, end_of_text, transcribe, no_timestamps, max_length] =
        <[u32; WHISPER_SPECIAL]>::try_from(special.as_slice())
            .map_err(|_| format!("{} special ids, not {WHISPER_SPECIAL}", special.len()))?;
    let decoding = whisper_post::Decoding {
        start_of_transcript,
        end_of_text,
        transcribe,
        no_timestamps,
        max_length: max_length as usize,
        languages: ids(languages)?,
        suppress: ids(suppress)?,
        suppress_at_begin: ids(suppress_at_begin)?,
    };
    // Checked here rather than per transcription, so a broken `generation_config.json` fails at
    // construction — when the UI can still report the recogniser as unavailable.
    decoding.check(whisper::VOCAB)?;

    // Recorded on the decode step first, then the encoder every transcription runs first: the
    // first recording of each kernel is the expensive one, and this keeps it out of the first
    // transcription's switch into decoding. Windowed over both so the encoder's int8 weights are
    // widened at upload (its plan lists them; the decode step's does not).
    let mut net = Reshaped::windowed(
        context::shared()?,
        weights.offsets(),
        &weights,
        &[whisper::Mode::DecodeStep, whisper::Mode::Encode],
        whisper_plan,
    )?;
    net.at(whisper::Mode::Encode)?;
    Ok(WhisperHandle { net, weights, decoding })
}

jni_fn! { /// Transcribe one log-mel window into token ids, or null on failure.
///
/// `mel` is `[80 * 3000]` row-major, from `WhisperFeatures.logMel`. `language` is a `<|xx|>` token
/// the caller resolved from a code, or **negative** to detect.
///
/// The ids come back raw, including any special or timestamp token the model emitted:
/// `WhisperTokenizer` is what skips those, and it is unchanged by this port.
Java_com_vayunmathur_library_ml_MlNative_transcribeWhisper -> jintArray; (_class: JClass<'l>, handle: jlong, mel: JFloatArray<'l>, language: jint) |env| {
        let null = std::ptr::null_mut();
        if handle == 0 {
            return Ok(null);
        }
        let wanted = if language < 0 { None } else { u32::try_from(language).ok() };
        let values = read_float_array(env, &mel);
        let Some(ids) = WHISPER_HANDLES.with(handle, |handle| {
            values.and_then(|values| run_whisper(handle, &values, wanted))
        }) else {
            return Ok(null);
        };
        Ok(match ids.and_then(|ids| new_int_array(env, &ids)) {
            Ok(array) => array,
            Err(e) => {
                log(&format!("whisper failed: {e}"));
                null
            }
        })
    } }

fn run_whisper(
    handle: &mut WhisperHandle,
    mel: &[f32],
    language: Option<u32>,
) -> Result<Vec<i32>, String> {
    // Cloned so the config can be read while the nets borrow the handle mutably. A hundred-odd ids
    // against a transcription that reads a 70 MiB file.
    let decoding = handle.decoding.clone();
    let mut nets = WhisperNets::new(handle);
    let ids = whisper_post::transcribe(&mut nets, &decoding, mel, language)?;
    ids.into_iter()
        .map(|id| i32::try_from(id).map_err(|_| format!("token {id} does not fit an int")))
        .collect()
}

jni_direct! { /// Free whisper's net, its open weights file and both caches.
///
/// When it is the last user of the shared `VkDevice`, the device goes away with it.
Java_com_vayunmathur_library_ml_MlNative_destroyWhisper; (_class: JClass<'l>, handle: jlong) {
    WHISPER_HANDLES.remove(handle);
} }

fn new_int_array(env: &mut Env, values: &[i32]) -> Result<jintArray, String> {
    let array: JIntArray = env
        .new_int_array(values.len())
        .map_err(|e| format!("new_int_array: {e}"))?;
    array
        .set_region(env, 0, values)
        .map_err(|e| format!("set_int_array_region: {e}"))?;
    Ok(array.into_raw())
}

fn read_float_array(env: &Env, array: &JFloatArray) -> Result<Vec<f32>, String> {
    let len = array.len(env).map_err(|e| format!("array length: {e}"))?;
    let mut out = vec![0.0f32; len];
    array
        .get_region(env, 0, &mut out)
        .map_err(|e| format!("get_float_array_region: {e}"))?;
    Ok(out)
}

fn read_int_array(env: &Env, array: &JIntArray) -> Result<Vec<i32>, String> {
    let len = array.len(env).map_err(|e| format!("array length: {e}"))?;
    let mut out = vec![0i32; len];
    array
        .get_region(env, 0, &mut out)
        .map_err(|e| format!("get_int_array_region: {e}"))?;
    Ok(out)
}

fn read_short_array(env: &Env, array: &JShortArray) -> Result<Vec<i16>, String> {
    let len = array.len(env).map_err(|e| format!("array length: {e}"))?;
    let mut out = vec![0i16; len];
    array
        .get_region(env, 0, &mut out)
        .map_err(|e| format!("get_short_array_region: {e}"))?;
    Ok(out)
}

fn new_float_array(env: &mut Env, values: &[f32]) -> Result<jfloatArray, String> {
    let array: JFloatArray = env
        .new_float_array(values.len())
        .map_err(|e| format!("new_float_array: {e}"))?;
    array
        .set_region(env, 0, values)
        .map_err(|e| format!("set_float_array_region: {e}"))?;
    Ok(array.into_raw())
}

fn log(message: &str) {
    // 6 = ANDROID_LOG_ERROR.
    crate::timing::log_android(6, message);
}


/// Gemma 4 E2B, as `:openassistant` holds it. Handed to Kotlin as an opaque `jlong`.
///
/// # Why the loop is Kotlin's and not this module's
///
/// litertlm owned the whole turn: template, tool calls, sampling, streaming. Replacing it with a
/// single `generate(prompt) -> String` would reproduce that opacity and put the chat template,
/// the tool protocol and the stop conditions in Rust, where none of them belong. So the boundary
/// is one token: Kotlin pushes ids, asks for the next, and decides what to do with it. That is
/// also what lets the UI stream, since it already streams by writing each chunk to Room.
///
/// # Two files
///
/// The text model and the embedding are separate `.maml`s with separate graph ids. Nothing on the
/// device reads the embedding - a step needs one row of a 262144-row table - so it stays a
/// [`Streamed`] and is gathered on the host, exactly as NLLB's tied embedding is.
/// Plan cache key bundling the model config and pass mode for `Reshaped`.
#[derive(Clone, Copy, Debug, PartialEq)]
struct GemmaPass {
    cfg: gemma4::GemmaConfig,
    pass: gemma4::Pass,
}

/// Plan cache key bundling the model config, head quantisation, and output mode.
#[derive(Clone, Copy, Debug, PartialEq)]
struct GemmaHeadKey {
    cfg: gemma4::GemmaConfig,
    quant: crate::nets::gemma4_head::HeadQuant,
    out: crate::nets::gemma4_head::HeadOut,
}

struct Gemma4Handle {
    cfg: gemma4::GemmaConfig,
    head_quant: crate::nets::gemma4_head::HeadQuant,
    net: Reshaped<GemmaPass>,
    /// The GPU head over the standalone head file, one upload serving both
    /// plans: `at(Greedy)` is the device-argmax plan (one id back), `at(Logits)`
    /// the logit splits. `None` without a head file - the host head covers
    /// that.
    head: Option<Reshaped<GemmaHeadKey>>,
    /// The device combine over the EMBED file, windowed to the ~13 MB it reads:
    /// host-gathered rows in, combined per-layer block out. `None` falls back to
    /// the host combine (and is always `None` when `cfg.ple_dim == 0`).
    gather_net: Option<Reshaped<u32>>,
    /// The text model, retained for the rotary tables which are also host-read.
    weights: Streamed,
    /// The embedding table(s).
    embed: Streamed,
    /// The standalone GPU head file, retained for the handle's lifetime (`None` on old downloads).
    _head_file: Option<Streamed>,
    /// `scripts/ml/gemma4_tokenizer.py`'s table.
    tokenizer: Vec<u8>,
    /// Rotary angles for the sliding layers, `[max_context, head_dim]`, read once.
    local: Vec<f32>,
    /// The same for the full-attention layers, `[max_context, global_head_dim]`.
    global: Vec<f32>,
    /// The largest tier this device's memory and `maxStorageBufferRange` afford.
    ceiling: u32,
    /// `VkPhysicalDeviceLimits::maxStorageBufferRange` for this device, sizing prefill chunks.
    max_storage_range: u64,

    /// Positions the KV caches are allocated for: one of [`gemma4::CONTEXT_TIERS`].
    context: u32,

    /// Positions already in the KV cache, which is the next token's position.
    position: u32,
    /// Highest logical position written to the sliding ring buffers since the last reset/import.
    /// Used by `seekGemma4` to refuse rewinds that would read evicted sliding-window slots.
    high_water: u32,
    /// Pushed tokens not yet in the cache: held so the next step runs them and its own token as
    /// one prefill and reads its logits off the last column, with no decode step of its own.
    pending: Vec<u32>,
    /// True when the most recent decode/head step observed non-finite hidden states or logits.
    last_non_finite: bool,
    /// Short non-PII diagnostic from the last failed decode step, if any.
    last_decode_error: Option<String>,
}

fn gemma4_plan(offsets: &Offsets, key: GemmaPass) -> Result<Plan, String> {
    if key.cfg == gemma4::GemmaConfig::e2b() {
        gemma4::build(offsets, key.pass)
    } else {
        gemma4::build_with(offsets, &key.cfg, key.pass)
    }
}
