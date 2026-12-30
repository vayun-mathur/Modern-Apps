//! Pure, safe Rust JavaScript engine (`libuniflix_js.so`) for the `uniflix` app.
//!
//! Runs installable `UniFlix` JS plugins (`resolve`, `servers`, `login`, `probe`, `alternates`)
//! with zero C dependencies and `#![forbid(unsafe_code)]`, enforcing a shared wall-clock
//! deadline, caller cancellation, a live heap-allocation cap, and a call-stack depth cap.

#![forbid(unsafe_code)]

pub mod ast;
mod ast_expr;
pub mod budget;
pub mod builtins;
pub mod env;
pub mod error;
pub mod eval;
mod eval_call;
mod eval_expr;
mod eval_loops;
mod eval_ops;
mod eval_props;
pub mod host;
mod jni_api;
pub mod lexer;
mod lexer_lit;
pub mod ordered_map;
pub mod parser;
mod parser_arrow;
mod parser_expr;
mod parser_pat;
pub mod token;
pub mod value;
mod value_drop;
mod value_ops;

use std::rc::Rc;

use crate::budget::{
    CancelToken, DEFAULT_MAX_STACK_BYTES, DEFAULT_MEMORY_LIMIT_BYTES, DEFAULT_TIMEOUT_MS,
};
use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::host::HostCallback;
use crate::value::JsValue;

/// Resource limits and cancellation options for a single JS plugin evaluation.
#[derive(Debug, Clone)]
pub struct EvalConfig {
    /// Wall-clock deadline in milliseconds (shared across load + invoke).
    pub timeout_ms: u64,
    /// Live heap allocation cap in bytes.
    pub memory_limit_bytes: usize,
    /// Stack budget in bytes (mapped to maximum JS call depth).
    pub max_stack_bytes: usize,
    /// Cancellation token allowing another thread to interrupt execution.
    pub cancel: CancelToken,
}

impl Default for EvalConfig {
    fn default() -> Self {
        Self {
            timeout_ms: DEFAULT_TIMEOUT_MS,
            memory_limit_bytes: DEFAULT_MEMORY_LIMIT_BYTES,
            max_stack_bytes: DEFAULT_MAX_STACK_BYTES,
            cancel: CancelToken::new(),
        }
    }
}

/// Phase at which a plugin evaluation failed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum EvalPhase {
    /// Failed while parsing or executing top-level plugin code.
    Load,
    /// Failed while invoking the requested plugin entry function.
    Invoke,
}

/// Detailed failure from [`eval_plugin`], carrying both the error and execution phase.
#[derive(Debug, Clone)]
pub struct PluginEvalError {
    /// Execution phase where the error occurred.
    pub phase: EvalPhase,
    /// Underlying engine error.
    pub error: JsError,
}

/// Evaluates an arbitrary JavaScript snippet and returns the resulting [`JsValue`].
pub fn eval_script(
    source: &str,
    config: EvalConfig,
    host: Option<&mut dyn HostCallback>,
) -> JsResult<JsValue> {
    let mut rt = Runtime::new(
        Some(config.timeout_ms),
        config.memory_limit_bytes,
        config.max_stack_bytes,
        config.cancel,
        host,
    )?;
    rt.eval_script(source)
}

/// Loads `source` into a fresh sandboxed runtime and invokes `function_name(args)` under one
/// shared deadline and memory budget.
pub fn eval_plugin(
    source: &str,
    function_name: &str,
    args_json: Option<&str>,
    optional: bool,
    config: EvalConfig,
    host: Option<&mut dyn HostCallback>,
) -> Result<String, PluginEvalError> {
    let mut rt = Runtime::new(
        Some(config.timeout_ms),
        config.memory_limit_bytes,
        config.max_stack_bytes,
        config.cancel,
        host,
    )
    .map_err(|error| PluginEvalError { phase: EvalPhase::Load, error })?;

    let _ = rt
        .eval_script(source)
        .map_err(|error| PluginEvalError { phase: EvalPhase::Load, error })?;

    rt.budget.check_now().map_err(|error| PluginEvalError { phase: EvalPhase::Invoke, error })?;

    let global = Rc::clone(&rt.global);
    let func_val = match env::get_var(&global, function_name) {
        Some(v @ JsValue::Function(_)) => v,
        _ if optional => return Ok(String::new()),
        Some(_) => {
            return Err(PluginEvalError {
                phase: EvalPhase::Invoke,
                error: JsError::runtime(format!("TypeError: {function_name} is not a function")),
            });
        }
        None => {
            return Err(PluginEvalError {
                phase: EvalPhase::Invoke,
                error: JsError::runtime(format!("ReferenceError: {function_name} is not defined")),
            });
        }
    };

    if let JsValue::Function(ref f) = func_val {
        if f.borrow().is_async {
            return Err(PluginEvalError {
                phase: EvalPhase::Invoke,
                error: JsError::runtime(format!(
                    "{function_name}() must be sync and return a JSON string (no promises)"
                )),
            });
        }
    }

    let call_args = match args_json {
        None => Vec::new(),
        Some(json) => {
            let js_str = rt
                .make_string(json)
                .map_err(|error| PluginEvalError { phase: EvalPhase::Invoke, error })?;
            let parsed = builtins::json::json_parse(&mut rt, &[js_str])
                .map_err(|error| PluginEvalError { phase: EvalPhase::Invoke, error })?;
            vec![parsed]
        }
    };

    let result = rt
        .call_value(&func_val, JsValue::Undefined, call_args)
        .map_err(|error| PluginEvalError { phase: EvalPhase::Invoke, error })?;

    let JsValue::String(s) = result else {
        return Err(PluginEvalError {
            phase: EvalPhase::Invoke,
            error: JsError::runtime(format!("{function_name}() must return a JSON string")),
        });
    };
    let text = s.as_str().to_string();
    if text.starts_with("Promise {") {
        return Err(PluginEvalError {
            phase: EvalPhase::Invoke,
            error: JsError::runtime(format!(
                "{function_name}() must be sync and return a JSON string (no promises)"
            )),
        });
    }
    Ok(text)
}
