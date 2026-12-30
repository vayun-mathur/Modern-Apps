//! Security & resource-budget hardening tests: deadline, cancel, heap cap, stack cap.

use std::time::Duration;

use uniflix_js::budget::CancelToken;
use uniflix_js::error::JsError;
use uniflix_js::{eval_plugin, EvalConfig, PluginEvalError};

fn must_err(res: Result<String, PluginEvalError>) -> JsError {
    assert!(res.is_err(), "expected error, got {:?}", res);
    res.err().map_or_else(|| JsError::runtime("unreachable"), |e| e.error)
}

#[test]
fn infinite_loop_trips_wall_clock_deadline() {
    let cfg = EvalConfig { timeout_ms: 150, ..EvalConfig::default() };
    let err = must_err(eval_plugin(
        "function resolve(){ while (true) {} }",
        "resolve",
        None,
        false,
        cfg,
        None,
    ));
    assert!(matches!(err, JsError::Timeout(_)), "got {err:?}");
}

#[test]
fn shared_deadline_spans_load_and_invoke() {
    let cfg = EvalConfig { timeout_ms: 250, ..EvalConfig::default() };
    let src = "var s0 = Date.now(); while (Date.now() - s0 < 150) {} \
               function resolve(){ var s1 = Date.now(); while (Date.now() - s1 < 150) {} return '{}'; }";
    let err = must_err(eval_plugin(src, "resolve", None, false, cfg, None));
    assert!(matches!(err, JsError::Timeout(_)), "got {err:?}");
}

#[test]
fn cancel_token_interrupts_running_loop() {
    let token = CancelToken::new();
    let trigger = token.clone();
    let handle = std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(60));
        trigger.cancel();
    });
    let cfg = EvalConfig { timeout_ms: 10_000, cancel: token, ..EvalConfig::default() };
    let err = must_err(eval_plugin(
        "function resolve(){ while (true) {} }",
        "resolve",
        None,
        false,
        cfg,
        None,
    ));
    let _ = handle.join();
    assert!(matches!(err, JsError::Cancelled(_)), "got {err:?}");
}

#[test]
fn unbounded_string_growth_trips_memory_limit() {
    let cfg = EvalConfig {
        timeout_ms: 5_000,
        memory_limit_bytes: 4 * 1024 * 1024,
        ..EvalConfig::default()
    };
    let src = "function resolve(){ var s=''; for (var i=0;i<64;i++) s += 'x'.repeat(1024*1024); return '{}'; }";
    let err = must_err(eval_plugin(src, "resolve", None, false, cfg, None));
    assert!(matches!(err, JsError::MemoryLimit(_)), "got {err:?}");
}

#[test]
fn unbounded_array_growth_trips_memory_limit() {
    let cfg = EvalConfig {
        timeout_ms: 5_000,
        memory_limit_bytes: 2 * 1024 * 1024,
        ..EvalConfig::default()
    };
    let src = "function resolve(){ var a=[]; while(true){ a.push('abcdefghij'.repeat(100)); } }";
    let err = must_err(eval_plugin(src, "resolve", None, false, cfg, None));
    assert!(matches!(err, JsError::MemoryLimit(_)), "got {err:?}");
}

#[test]
fn deep_recursion_trips_stack_cap() {
    let cfg = EvalConfig { max_stack_bytes: 64 * 1024, ..EvalConfig::default() };
    let src = "function f(){ return f(); } function resolve(){ f(); return '{}'; }";
    let err = must_err(eval_plugin(src, "resolve", None, false, cfg, None));
    assert!(matches!(err, JsError::StackOverflow(_)), "got {err:?}");
}

#[test]
fn async_entry_function_is_rejected() {
    let src = "async function resolve(a){ return '{}'; }";
    let err = must_err(eval_plugin(src, "resolve", Some("{}"), false, EvalConfig::default(), None));
    assert!(err.message().contains("must be sync"), "{err}");
}
