// Gemma-4 bridge free functions, split out of `bridge_part6.rs` so each
// file stays under the 500-line Rust limit: the host `combine`, the
// head/gather plan constructors, the prefill chunking helpers, and the
// `createGemma4` / `encodeGemma4` JNI entry points with their builder.
//
// Same module scope via `bridge.rs` (`include!`), so item order is
// irrelevant — e.g. `CHUNK` here is read by `prefill` in part6.

/// Host `combine`: projection + grouped-norm + scaled add over rows the
/// caller already gathered.
///
/// A thin wrapper over `gemma4::combine_cached` — the single shared
/// implementation, served from the process-constant combine cache (see
/// `nets::gemma4_part4`). The device combine plan
/// (`gemma4_gather::build_plan`) must agree bit-for-bit — the
/// `--gather-parity` gate in `run_gemma4` enforces it.
fn gather_combine_host(
    embed: &Streamed,
    hidden: &[f32],
    embedded: &[f32],
) -> Result<Vec<f32>, String> {
    crate::nets::gemma4::combine_cached(&embed.reader(), hidden, embedded)
}

/// The device combine plan over an EMBED file, uploading only the ~13 MB it reads
/// (`Reshaped::windowed`), or `None` when the file predates the plan's tensors.
/// Keyed by column count: 1 for a decode step, the chunk width for a prefill.
fn gemma4_gather_plan(embed: &Streamed) -> Option<Reshaped<u32>> {
    Reshaped::windowed(
        context::shared().ok()?,
        embed.offsets(),
        embed,
        &[1],
        |offsets, width| crate::nets::gemma4_gather::build_plan_at(offsets, width),
    )
    .ok()
}

/// The head over the standalone head file (`graph::GEMMA4_HEAD`, the 48
/// int8 triples, ~385 MB): one upload, one recording per `HeadOut` (greedy id,
/// the 16 logit splits, the device top 64). `None` when the file does not match.
fn gemma4_head_file_plan(head: &Streamed) -> Option<Reshaped<crate::nets::gemma4_head::HeadOut>> {
    let offsets = head.offsets();
    if offsets.len() != crate::nets::gemma4_head::HEAD_FILE_TENSORS {
        return None;
    }
    Reshaped::streamed(
        context::shared().ok()?,
        offsets,
        head,
        crate::nets::gemma4_head::HeadOut::Greedy,
        |offsets, out| crate::nets::gemma4_head::build_plan_standalone(offsets, out),
    )
    .ok()
}
/// Positions one prefill submit covers. Every chunk attends the whole cache, so the split only
/// trades GEMM width against the `8 x CHUNK x context` score maps (4 MB each at 256 x 1024).
const CHUNK: u32 = 256;

/// Grow the arena to the widest prefill chunk that fits `max_storage_range`, then record the
/// decode step so subsequent prompts never grow an already-populated KV cache arena.
fn warm_gemma4(
    net: &mut Reshaped<gemma4::Pass>,
    context: u32,
    max_storage_range: u64,
) -> Result<(), String> {
    let width = gemma4::prefill_chunk_for(context, max_storage_range);
    net.at(gemma4::Mode::Prefill { tokens: width }.at(context))?;
    net.at(gemma4::Mode::PrefillFresh { tokens: width }.at(context))?;
    net.at(gemma4::Mode::Tail.at(context))?;
    net.at(gemma4::Mode::DecodeStep.at(context))?;
    Ok(())
}

/// The most likely token from finite logits, rejecting empty or all-non-finite rows instead of
/// silently returning token 0 (`<pad>`).
fn argmax_checked(logits: &[f32]) -> Result<u32, String> {
    let mut best: Option<(f32, u32)> = None;
    for (index, &value) in logits.iter().enumerate() {
        if !value.is_finite() {
            continue;
        }
        if best.is_none_or(|(peak, _)| value > peak) {
            best = Some((value, index as u32));
        }
    }
    best.map(|(_, id)| id).ok_or_else(|| "all logits are non-finite".into())
}

/// Reject any hidden state containing NaN, Inf, or all zeros before feeding it into the logits head.
/// An all-zero final hidden state (e.g. from a dropped/out-of-range GPU buffer store) is finite
/// but produces 262,144 tied zero logits whose top-k tie-breaks to IDs 0..63 (`<unused0..50>`).
fn check_finite_state(state: &[f32], position: u32) -> Result<(), String> {
    let mut any_non_zero = false;
    for (index, &value) in state.iter().enumerate() {
        if !value.is_finite() {
            return Err(format!("non-finite hidden state ({value}) at position {position}, dim {index}"));
        }
        if value != 0.0 {
            any_non_zero = true;
        }
    }
    if !any_non_zero {
        return Err(format!("collapsed all-zero hidden state at position {position}"));
    }
    Ok(())
}

/// True when a `[logit, id, ...]` top-k list exhibits the exact signature of constant/zero/saturated
/// logits over Gemma 4's vocabulary: at least 16 candidates with identical logits and consecutive
/// lowest-index tie-break IDs `0, 1, 2, ...` (which decode largely to `<unused0>`..`<unused50>`).
fn is_degenerate_top_k(pairs: &[f32]) -> bool {
    let count = pairs.len() / 2;
    if count < 16 {
        return false;
    }
    let first_logit = pairs[0];
    if !first_logit.is_finite() {
        return true;
    }
    for i in 0..count {
        if pairs[i * 2] != first_logit || pairs[i * 2 + 1] != i as f32 {
            return false;
        }
    }
    true
}

/// Format compact non-PII native runtime diagnostics parsed by `Gemma4Handle`.
fn format_gemma4_diag(
    gpu: &str,
    int_dot: bool,
    non_finite: bool,
    packed_fp16: bool,
    error: Option<&str>,
) -> String {
    let clean = |s: &str, max: usize| -> String {
        s.chars().filter(|&c| c != '\n' && c != '\r' && c != '|').take(max).collect()
    };
    let clean_gpu = clean(gpu, 64);
    match error.map(|e| clean(e, 96)).filter(|e| !e.is_empty()) {
        Some(err) => {
            format!("gpu={clean_gpu}|dot={int_dot}|nan={non_finite}|packed={packed_fp16}|err={err}")
        }
        None => format!("gpu={clean_gpu}|dot={int_dot}|nan={non_finite}|packed={packed_fp16}"),
    }
}

// `budget` is the bytes of KV cache this device will spend. See `gemma4::tier_for`.
jni_fn! { /// Bring up Gemma 4 from its two `.maml`s and its tokenizer table. Returns 0 on failure.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env`, arrays it owns, and descriptors nothing else holds.
#[allow(clippy::too_many_arguments)] Java_com_vayunmathur_library_ml_MlNative_createGemma4 -> jlong; (_class: JClass<'l>, text_fd: jint, text_offset: jlong, text_length: jlong, embed_fd: jint, embed_offset: jlong, embed_length: jlong, head_fd: jint, head_offset: jlong, head_length: jlong, tokenizer: JByteArray<'l>, budget: jlong) |env| {
        // Adopt every non-negative descriptor into an owning `File` BEFORE any early return:
        // the caller detached them, so returning early on one invalid fd without wrapping the
        // other valid ones would leak those descriptors for the life of the process.
        // SAFETY: the caller detached each non-negative descriptor, so nothing else owns it,
        // and `File` closes it on drop on every path.
        let text = if text_fd >= 0 { Some(unsafe { File::from_raw_fd(text_fd) }) } else { None };
        let embed = if embed_fd >= 0 { Some(unsafe { File::from_raw_fd(embed_fd) }) } else { None };
        let head = if head_fd >= 0 { Some(unsafe { File::from_raw_fd(head_fd) }) } else { None };
        let (Some(text), Some(embed)) = (text, embed) else {
            let message = format!("gemma4 is unavailable: descriptors {text_fd} and {embed_fd}");
            set_gemma4_error(Some(message.clone()));
            log(&message);
            return Ok(0);
        };
        let spans = (
            u64::try_from(text_offset),
            u64::try_from(text_length),
            u64::try_from(embed_offset),
            u64::try_from(embed_length),
            u64::try_from(head_offset),
            u64::try_from(head_length),
        );
        let built = match spans {
            (Ok(ta), Ok(tl), Ok(ea), Ok(el), Ok(ha), Ok(hl)) => {
                build_gemma4(env, text, ta, tl, embed, ea, el, head, ha, hl, &tokenizer, budget.max(0) as u64)
            }
            _ => Err("a graph span that is not a positive offset and length".to_string()),
        };
        Ok(match built {
            Ok(handle) => {
                set_gemma4_error(None);
                Box::into_raw(Box::new(handle)) as jlong
            }
            Err(e) => {
                set_gemma4_error(Some(e.clone()));
                log(&format!("gemma4 is unavailable: {e}"));
                0
            }
        })
    } }

/// The last `createGemma4` failure, for Kotlin to tell a missing or truncated file apart from a
/// device or Vulkan failure (#901's undifferentiated "failed to load").
///
/// A process-wide slot rather than a return value because the JNI boundary returns only the
/// handle: 0 already means failure, and the string rides beside it. Written on every create —
/// cleared on success — and read-then-cleared by `lastGemma4Error`, so a stale message can never
/// leak into a later load. `Mutex`, not `OnceLock`, because it is rewritten per attempt.
fn gemma4_error_slot() -> &'static std::sync::Mutex<Option<String>> {
    static SLOT: std::sync::OnceLock<std::sync::Mutex<Option<String>>> = std::sync::OnceLock::new();
    SLOT.get_or_init(|| std::sync::Mutex::new(None))
}

fn set_gemma4_error(message: Option<String>) {
    if let Ok(mut slot) = gemma4_error_slot().lock() {
        *slot = message;
    }
}

jni_fn! { /// The last `createGemma4` failure message, or null on success. Consumes the stored message.
///
/// # Safety
///
/// Called only by the JVM.
unsafe Java_com_vayunmathur_library_ml_MlNative_lastGemma4Error -> jstring; (_class: JClass<'l>) |env| {
        let message = gemma4_error_slot()
            .lock()
            .map(|mut slot| slot.take())
            .unwrap_or(None);
        Ok(match message {
            Some(text) => match env.new_string(text) {
                Ok(string) => string.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            None => std::ptr::null_mut(),
        })
    } }

#[allow(clippy::too_many_arguments)]
fn build_gemma4<'l>(
    env: &Env,
    text: File,
    text_at: u64,
    text_len: u64,
    embed: File,
    embed_at: u64,
    embed_len: u64,
    head: Option<File>,
    head_at: u64,
    head_len: u64,
    tokenizer: &JByteArray<'l>,
    budget: u64,
) -> Result<Gemma4Handle, String> {
    let weights = Streamed::open(text, text_at, text_len, graph::GEMMA4_TEXT)?;
    let mut embed = Streamed::open(embed, embed_at, embed_len, graph::GEMMA4_EMBED)?;
    if !embed.map() {
        log("gemma4 reads embedding rows with pread: the embed file did not map");
    }
    // The optional head file: opened (header-checked against GEMMA4_HEAD)
    // only when the caller passed a live descriptor. `None` keeps the old
    // two-file behavior exactly — host head, no third upload.
    let head_file: Option<Streamed> = match head {
        Some(file) => Some(Streamed::open(file, head_at, head_len, graph::GEMMA4_HEAD)?),
        None => None,
    };
    // A slim embed file (`embed::SLIM_TENSORS`) has neither the combine weights nor the head
    // table, so it needs the text file's combine and the head file. Refused here rather than
    // at the first token, and never served by the ~2 s/token host head.
    let fused = weights.len() == gemma4::TENSORS_WITH_COMBINE;
    if !fused && !gemma4::embed::carries_combine(&embed.reader()) {
        return Err("neither the text file nor the embed file carries the per-layer combine".into());
    }
    let host_head = gemma4::embed::carries_head_table(embed.len());
    if head_file.is_none() && !host_head {
        return Err("the head file is missing and the embed file carries no head table".into());
    }
    let tokenizer = env
        .convert_byte_array(tokenizer)
        .map_err(|e| format!("cannot read the tokenizer table: {e}"))?;
    // Parsed once here to refuse a bad table at construction rather than at the first turn, when
    // the UI has already committed to having a working assistant.
    let parsed = Table::parse_with(&tokenizer, GEMMA)?;
    if parsed.len() != gemma4::VOCAB as usize {
        return Err(format!("a tokenizer of {} pieces, not {}", parsed.len(), gemma4::VOCAB));
    }
    if !parsed.has_byte_fallback() {
        return Err("a tokenizer without byte fallback, which cannot spell every reply".into());
    }
    let reader = weights.reader();
    let local = reader.fp16(gemma4::ROTARY_LOCAL, &[gemma4::MAX_CONTEXT, gemma4::HEAD_DIM])?;
    let global =
        reader.fp16(gemma4::ROTARY_GLOBAL, &[gemma4::MAX_CONTEXT, gemma4::GLOBAL_HEAD_DIM])?;
    drop(reader);
    let ctx = context::shared()?;
    let max_storage_range = ctx.limits.max_storage_buffer_range;
    let cache = gemma4::tier_for_limits(budget, max_storage_range);
    log(&format!(
        "gemma4 cache {cache} positions, {} MB, from a {} MB budget (maxStorageBufferRange {} MB)",
        gemma4::cache_bytes(cache) / 1_000_000,
        budget / 1_000_000,
        max_storage_range / (1024 * 1024),
    ));
    let mut net = Reshaped::streamed(
        std::sync::Arc::clone(&ctx),
        weights.offsets(),
        &weights,
        gemma4::Mode::DecodeStep.at(gemma4::CONTEXT_TIERS[0]),
        gemma4_plan,
    )?;
    warm_gemma4(&mut net, gemma4::CONTEXT_TIERS[0], max_storage_range)?;
    // Never `Reshaped::streamed` over EMBED: it uploads the whole 3.6 GB file, which on top of
    // TEXT OOM-kills a Pixel 8. The gather net is windowed to the tensors it reads.
    let mut head = head_file.as_ref().and_then(gemma4_head_file_plan);
    if head.is_none() && !host_head {
        return Err("the head file did not build and the embed file carries no head table".into());
    }
    if let Some(head) = head.as_mut() {
        // Each mode's first recording costs ~70 ms on a Pixel 8; a sampled first token would pay
        // it. Logits first: it has the largest readback, so the staging grows once.
        use crate::nets::gemma4_head::HeadOut;
        for out in [HeadOut::Logits, HeadOut::TopK, HeadOut::Greedy] {
            head.at(out)?;
        }
    }
    // A text file that carries the combine needs no gather net.
    let mut gather_net = if fused { None } else { gemma4_gather_plan(&embed) };
    if let Some(gather) = gather_net.as_mut() {
        gather.at(CHUNK)?;
        gather.at(1)?;
    }
    Ok(Gemma4Handle {
        net,
        head,
        gather_net,
        weights,
        embed,
        head_file,
        tokenizer,
        local,
        global,
        ceiling: cache,
        max_storage_range,
        // Start at the smallest tier whatever the device affords. A conversation that stays
        // short never pays for a cache it does not use, and 19 MB against 108 MB is the
        // difference between the assistant being a background cost and being the reason
        // something else was killed.
        context: gemma4::CONTEXT_TIERS[0],
        position: 0,
        high_water: 0,
        pending: Vec::new(),
        last_non_finite: false,
        last_decode_error: None,
    })
}

jni_fn! { /// Encode text to token ids, matching HuggingFace's `tokenizers` for this vocabulary.
///
/// `specials` are matched literally and never merged into - the chat markers a template inserts.
/// Passing them from Kotlin rather than hardcoding them here is deliberate: which markers a
/// prompt may contain is a policy question, and a model that let a user's text spell a turn
/// boundary would let them forge one.
///
/// # Safety
///
/// Called only by the JVM, with a live handle from `createGemma4`.
unsafe Java_com_vayunmathur_library_ml_MlNative_encodeGemma4 -> jintArray; (_class: JClass<'l>, handle: jlong, text: JString<'l>, specials: JObjectArray<'l>) |env| {
        if handle == 0 {
            return Ok(std::ptr::null_mut());
        }
        // SAFETY: the caller guarantees the handle came from `createGemma4` and is still live.
        let handle = unsafe { &*(handle as *const Gemma4Handle) };
        let encoded = match text.try_to_string(env) {
            Ok(text) => encode_gemma4(env, handle, &text, &specials),
            Err(e) => Err(format!("cannot read the prompt: {e}")),
        };
        Ok(match encoded {
            Ok(ids) => match new_int_array(env, &ids) {
                Ok(array) => array,
                Err(e) => {
                    log(&format!("gemma4 cannot return its token ids: {e}"));
                    std::ptr::null_mut()
                }
            },
            Err(e) => {
                log(&format!("gemma4 cannot encode: {e}"));
                std::ptr::null_mut()
            }
        })
    } }

#[cfg(test)]
mod gemma4_diag_tests {
    #[test]
    fn argmax_checked_rejects_empty_and_all_non_finite_logits() {
        assert!(super::argmax_checked(&[]).is_err());
        assert!(super::argmax_checked(&[f32::NAN, f32::NAN]).is_err());
        assert!(super::argmax_checked(&[f32::NEG_INFINITY, f32::INFINITY, f32::NAN]).is_err());
        assert_eq!(super::argmax_checked(&[f32::NAN, -5.0, -1.0, -1.0]).unwrap(), 2);
    }

    #[test]
    fn check_finite_state_catches_nan_inf_and_all_zero_collapse() {
        assert!(super::check_finite_state(&[0.0, -1.5, 42.0], 7).is_ok());
        assert!(super::check_finite_state(&[0.0, f32::NAN, 1.0], 7).is_err());
        assert!(super::check_finite_state(&[0.0, f32::INFINITY], 7).is_err());
        let zero_err = super::check_finite_state(&[0.0; 16], 6515).expect_err("all-zero state");
        assert!(zero_err.contains("all-zero"), "{zero_err}");
    }

    #[test]
    fn is_degenerate_top_k_flags_constant_tie_break_over_low_ids() {
        let zeros: Vec<f32> = (0..64).flat_map(|i| [0.0, i as f32]).collect();
        assert!(super::is_degenerate_top_k(&zeros));
        let saturated: Vec<f32> = (0..64).flat_map(|i| [30.0, i as f32]).collect();
        assert!(super::is_degenerate_top_k(&saturated));
        // Distinct logits or non-0..k ids are healthy.
        let mut varied = zeros.clone();
        varied[0] = 1.5;
        assert!(!super::is_degenerate_top_k(&varied));
        let shifted: Vec<f32> = (0..64).flat_map(|i| [0.0, (i + 100) as f32]).collect();
        assert!(!super::is_degenerate_top_k(&shifted));
    }

    #[test]
    fn argmax_fold_sentinel_is_rejected_by_decode_token_id() {
        assert!(super::decode_token_id(2047.0, 2047.0, 262_144).is_err());
        assert_eq!(super::decode_token_id(7.0, 1.0, 262_144).unwrap(), 2055);
    }

    #[test]
    fn format_gemma4_diag_sanitises_delimiters() {
        assert_eq!(
            super::format_gemma4_diag("Adreno (TM) 732\n|rev", true, true, false, None),
            "gpu=Adreno (TM) 732rev|dot=true|nan=true|packed=false"
        );
        assert_eq!(
            super::format_gemma4_diag(
                "Adreno 810",
                false,
                false,
                false,
                Some("wait_for_fences ERROR_DEVICE_LOST|\n")
            ),
            "gpu=Adreno 810|dot=false|nan=false|packed=false|err=wait_for_fences ERROR_DEVICE_LOST"
        );
    }
}
