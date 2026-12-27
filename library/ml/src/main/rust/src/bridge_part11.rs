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

fn gemma4_head_file_plan(
    head: &Streamed,
    cfg: &gemma4::GemmaConfig,
    quant: crate::nets::gemma4_head::HeadQuant,
) -> Option<Reshaped<GemmaHeadKey>> {
    let offsets = head.offsets();
    if offsets.len() != cfg.head_chunks * 3 {
        return None;
    }
    let key = GemmaHeadKey { cfg: *cfg, quant, out: crate::nets::gemma4_head::HeadOut::Greedy };
    Reshaped::streamed(context::shared().ok()?, offsets, head, key, |offsets, k| {
        crate::nets::gemma4_head::build_plan_standalone_with(offsets, &k.cfg, k.quant, k.out)
    })
    .ok()
}

const CHUNK: u32 = 256;

fn warm_gemma4(
    net: &mut Reshaped<GemmaPass>,
    cfg: &gemma4::GemmaConfig,
    context: u32,
    max_storage_range: u64,
) -> Result<(), String> {
    let width = cfg.prefill_chunk_for(context, max_storage_range);
    let key = |mode: gemma4::Mode| GemmaPass { cfg: *cfg, pass: mode.at(context) };
    net.at(key(gemma4::Mode::Prefill { tokens: width }))?;
    net.at(key(gemma4::Mode::PrefillFresh { tokens: width }))?;
    net.at(key(gemma4::Mode::Tail))?;
    net.at(key(gemma4::Mode::DecodeStep))?;
    Ok(())
}

fn peek_graph_id(file: &File, offset: u64) -> Result<u32, String> {
    use std::os::unix::fs::FileExt;
    let mut header = [0u8; 12];
    file.read_exact_at(&mut header, offset)
        .map_err(|e| format!("cannot read .maml header: {e}"))?;
    Ok(u32::from_le_bytes([header[8], header[9], header[10], header[11]]))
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
    let is_mini = peek_graph_id(&text, text_at).ok() == Some(graph::GEMMA_MINI_TEXT);
    let (text_g, embed_g, head_g) = if is_mini {
        (graph::GEMMA_MINI_TEXT, graph::GEMMA_MINI_EMBED, graph::GEMMA_MINI_HEAD)
    } else {
        (graph::GEMMA4_TEXT, graph::GEMMA4_EMBED, graph::GEMMA4_HEAD)
    };
    let weights = Streamed::open(text, text_at, text_len, text_g)?;
    let mut embed = Streamed::open(embed, embed_at, embed_len, embed_g)?;
    if !embed.map() {
        log("gemma4 reads embedding rows with pread: the embed file did not map");
    }
    let head_file: Option<Streamed> = match head {
        Some(file) => Some(Streamed::open(file, head_at, head_len, head_g)?),
        None => None,
    };
    let tokenizer = env
        .convert_byte_array(tokenizer)
        .map_err(|e| format!("cannot read the tokenizer table: {e}"))?;
    let parsed = Table::parse_with(&tokenizer, GEMMA)?;
    let head_quant = head_file
        .as_ref()
        .map(|h| crate::nets::gemma4_head::detect_head_quant(&h.offsets()))
        .unwrap_or(crate::nets::gemma4_head::HeadQuant::I8);
    let cfg = if is_mini {
        let chunks = head_file.as_ref().map(|h| h.len() / 3).unwrap_or(4).max(1);
        gemma4::GemmaConfig::infer_from_offsets(&weights.offsets(), parsed.len() as u32, chunks)?
    } else {
        gemma4::GemmaConfig::e2b()
    };
    let fused = cfg.ple_dim > 0 && weights.len() == cfg.tensors_with_combine();
    if cfg.ple_dim > 0 && !fused && !gemma4::embed::carries_combine(&embed.reader()) {
        return Err("neither the text file nor the embed file carries the per-layer combine".into());
    }
    let host_head = !is_mini && gemma4::embed::carries_head_table(embed.len());
    if head_file.is_none() && !host_head {
        return Err("the head file is missing and the embed file carries no head table".into());
    }
    if parsed.len() != cfg.vocab as usize {
        return Err(format!("a tokenizer of {} pieces, not {}", parsed.len(), cfg.vocab));
    }
    if !parsed.has_byte_fallback() {
        return Err("a tokenizer without byte fallback, which cannot spell every reply".into());
    }
    let reader = weights.reader();
    let local = reader.fp16(gemma4::ROTARY_LOCAL, &[cfg.max_context, cfg.head_dim])?;
    let global = reader.fp16(gemma4::ROTARY_GLOBAL, &[cfg.max_context, cfg.global_head_dim])?;
    drop(reader);
    let ctx = context::shared()?;
    let max_storage_range = ctx.limits.max_storage_buffer_range;
    let cache = cfg.tier_for_limits(budget, max_storage_range);
    log(&format!(
        "gemma4 cache {cache} positions, {} MB, from a {} MB budget (maxStorageBufferRange {} MB)",
        cfg.cache_bytes(cache) / 1_000_000,
        budget / 1_000_000,
        max_storage_range / (1024 * 1024),
    ));
    let start_ctx = gemma4::CONTEXT_TIERS[0].min(cfg.max_context);
    let mut net = Reshaped::streamed(
        std::sync::Arc::clone(&ctx),
        weights.offsets(),
        &weights,
        GemmaPass { cfg, pass: gemma4::Mode::DecodeStep.at(start_ctx) },
        gemma4_plan,
    )?;
    warm_gemma4(&mut net, &cfg, start_ctx, max_storage_range)?;
    let mut head = head_file.as_ref().and_then(|h| gemma4_head_file_plan(h, &cfg, head_quant));
    if head.is_none() && !host_head {
        return Err("the head file did not build and the embed file carries no head table".into());
    }
    if let Some(head) = head.as_mut() {
        use crate::nets::gemma4_head::HeadOut;
        for out in [HeadOut::Logits, HeadOut::TopK, HeadOut::Greedy] {
            head.at(GemmaHeadKey { cfg, quant: head_quant, out })?;
        }
    }
    let mut gather_net = if cfg.ple_dim == 0 || fused { None } else { gemma4_gather_plan(&embed) };
    if let Some(gather) = gather_net.as_mut() {
        gather.at(CHUNK)?;
        gather.at(1)?;
    }
    Ok(Gemma4Handle {
        cfg,
        head_quant,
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
        context: start_ctx,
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
