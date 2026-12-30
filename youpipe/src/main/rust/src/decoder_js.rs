//! Sandboxed JavaScript execution for extracted YouTube `base.js` solvers via [`ma_js_engine`].

use ma_js_engine::budget::CancelToken;
use ma_js_engine::value::JsValue;
use ma_js_engine::{eval_script, EvalConfig};

use crate::http::{Error, Result};

const DECODER_TIMEOUT_MS: u64 = 200;
const DECODER_MEMORY_LIMIT_BYTES: usize = 8 * 1024 * 1024;
const DECODER_MAX_STACK_BYTES: usize = 256 * 1024;

/// Executes an extracted standalone solver program (`var __youpipe_solver = ...;`) on `input`.
///
/// The input is JSON-encoded as a JS string literal so arbitrary characters, quotes, or newlines
/// cannot break syntax or inject code. Execution runs under a strict 200 ms / 8 MiB / 256 KiB
/// sandbox with zero host callbacks.
pub(crate) fn run_solver(program: &str, input: &str, label: &str) -> Result<String> {
    let encoded = serde_json::to_string(input)
        .map_err(|e| Error::Parse(format!("failed to encode {label} decoder input: {e}")))?;
    let script = format!(
        "var window = globalThis;\nvar self = globalThis;\nvar _yt_player = {{}};\n{program}\n__youpipe_solver({encoded});"
    );
    let config = EvalConfig {
        timeout_ms: DECODER_TIMEOUT_MS,
        memory_limit_bytes: DECODER_MEMORY_LIMIT_BYTES,
        max_stack_bytes: DECODER_MAX_STACK_BYTES,
        cancel: CancelToken::new(),
    };
    let value = eval_script(&script, config, None)
        .map_err(|e| Error::Parse(format!("YouTube {label} JS decoder failed: {e}")))?;
    let JsValue::String(decoded) = value else {
        return Err(Error::Parse(format!(
            "YouTube {label} JS decoder returned non-string value: {}",
            value.to_js_string()
        )));
    };
    let text = decoded.as_str().to_string();
    if text.is_empty() {
        return Err(Error::Parse(format!(
            "YouTube {label} JS decoder returned empty output for input"
        )));
    }
    if text.starts_with("enhanced_except_") {
        return Err(Error::Parse(format!(
            "YouTube {label} JS decoder hit internal fallback error: {text}"
        )));
    }
    Ok(text)
}
