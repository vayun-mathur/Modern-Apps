//! JNI bindings for `com.vayunmathur.uniflix.platform.JsEngineNative`.
//!
//! Uses an integer handle table for cancellation tokens so zero raw pointers or `unsafe` blocks
//! are needed. Host callbacks cross JNI via a single flat `byte[]` method:
//! `JsHostCallback.invoke(name: String, argsFrame: ByteArray): ByteArray`.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Mutex, OnceLock};

use jni::objects::{JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jlong, jstring};
use jni::{jni_sig, jni_str, Env};
use jni_bridge::jni_fn;
use serde::Serialize;

use crate::budget::CancelToken;
use crate::error::{JsError, JsResult};
use crate::host::{decode_return_frame, encode_args_frame, HostArg, HostCallback, HostReturn};
use crate::{eval_plugin, EvalConfig, EvalPhase, PluginEvalError};

static NEXT_TOKEN_ID: AtomicI64 = AtomicI64::new(1);
static CANCEL_TOKENS: OnceLock<Mutex<HashMap<i64, CancelToken>>> = OnceLock::new();

fn token_map() -> &'static Mutex<HashMap<i64, CancelToken>> {
    CANCEL_TOKENS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn create_token() -> jlong {
    let id = NEXT_TOKEN_ID.fetch_add(1, Ordering::Relaxed);
    if let Ok(mut map) = token_map().lock() {
        let _ = map.insert(id, CancelToken::new());
    }
    id
}

fn lookup_token(id: jlong) -> CancelToken {
    if id <= 0 {
        return CancelToken::new();
    }
    token_map().lock().ok().and_then(|map| map.get(&id).cloned()).unwrap_or_default()
}

fn interrupt_token(id: jlong) {
    if let Ok(map) = token_map().lock() {
        if let Some(tok) = map.get(&id) {
            tok.cancel();
        }
    }
}

fn release_token(id: jlong) {
    if let Ok(mut map) = token_map().lock() {
        let _ = map.remove(&id);
    }
}

#[derive(Serialize)]
struct OkEnvelope<'a> {
    ok: &'a str,
}

#[derive(Serialize)]
struct ErrEnvelope<'a> {
    err: &'a str,
    kind: &'a str,
}

fn encode_plugin_result(res: Result<String, PluginEvalError>) -> String {
    match res {
        Ok(val) => serde_json::to_string(&OkEnvelope { ok: &val })
            .unwrap_or_else(|_| r#"{"err":"serialization failed","kind":"runtime"}"#.to_string()),
        Err(PluginEvalError { phase, error }) => {
            let kind = if error.is_fatal_abort() {
                error.kind_tag()
            } else if phase == EvalPhase::Load {
                "load"
            } else {
                error.kind_tag()
            };
            serde_json::to_string(&ErrEnvelope { err: error.message(), kind }).unwrap_or_else(
                |_| r#"{"err":"error serialization failed","kind":"runtime"}"#.to_string(),
            )
        }
    }
}

fn to_jstring(env: &mut Env, s: &str) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn read_str(env: &Env, s: &JString) -> JsResult<String> {
    s.try_to_string(env).map_err(|e| JsError::runtime(format!("invalid JNI string: {e}")))
}

struct JniHostBridge<'a, 'l> {
    env: &'a mut Env<'l>,
    callback: &'a JObject<'l>,
}

impl HostCallback for JniHostBridge<'_, '_> {
    fn call(&mut self, name: &str, args: &[HostArg]) -> JsResult<HostReturn> {
        if self.callback.is_null() {
            return Err(JsError::runtime(format!("{name}: host callback is null")));
        }
        let jname = self.env.new_string(name).map_err(|e| {
            self.env.exception_clear();
            JsError::runtime(format!("{name}: JNI string alloc failed: {e}"))
        })?;
        let frame = encode_args_frame(args);
        let jframe = self.env.byte_array_from_slice(&frame).map_err(|e| {
            self.env.exception_clear();
            JsError::runtime(format!("{name}: JNI args frame alloc failed: {e}"))
        })?;
        let result = self
            .env
            .call_method(
                self.callback,
                jni_str!("invoke"),
                jni_sig!("(Ljava/lang/String;[B)[B"),
                &[JValue::Object(&jname), JValue::Object(&jframe)],
            )
            .map_err(|e| {
                self.env.exception_clear();
                JsError::runtime(format!("{name}: host callback failed: {e}"))
            })?;
        let obj = result
            .l()
            .map_err(|e| JsError::runtime(format!("{name}: bad host return type: {e}")))?;
        if obj.is_null() {
            return Ok(HostReturn::Null);
        }
        let byte_arr = self
            .env
            .cast_local::<JByteArray>(obj)
            .map_err(|e| JsError::runtime(format!("{name}: host return not byte[]: {e}")))?;
        let bytes = self.env.convert_byte_array(byte_arr).map_err(|e| {
            self.env.exception_clear();
            JsError::runtime(format!("{name}: failed reading host return bytes: {e}"))
        })?;
        decode_return_frame(&bytes)
    }
}

jni_fn! {
    /// Allocates a new cancellation token id for one plugin evaluation.
    Java_com_vayunmathur_uniflix_platform_JsEngineNative_nativeCreateCancelToken -> jlong;
    (_class: JClass<'l>) |env| {
        let _ = env;
        Ok(create_token())
    }
}

jni_fn! {
    /// Signals interruption to the evaluation associated with `token`.
    Java_com_vayunmathur_uniflix_platform_JsEngineNative_nativeInterrupt;
    (_class: JClass<'l>, token: jlong) |env| {
        let _ = env;
        interrupt_token(token);
        Ok(())
    }
}

jni_fn! {
    /// Releases the cancellation token entry after evaluation completes.
    Java_com_vayunmathur_uniflix_platform_JsEngineNative_nativeReleaseCancelToken;
    (_class: JClass<'l>, token: jlong) |env| {
        let _ = env;
        release_token(token);
        Ok(())
    }
}

jni_fn! {
    /// Loads plugin source and invokes `functionName(argsJson)` under one shared budget.
    #[allow(clippy::too_many_arguments)]
    Java_com_vayunmathur_uniflix_platform_JsEngineNative_nativeEvalPlugin -> jstring;
    (
        _class: JClass<'l>,
        source: JString<'l>,
        function_name: JString<'l>,
        args_json: JString<'l>,
        optional: jboolean,
        timeout_ms: jlong,
        memory_limit_bytes: jlong,
        max_stack_bytes: jlong,
        cancel_token: jlong,
        callback: JObject<'l>,
    ) |env| {
        let src_str = match read_str(env, &source) {
            Ok(s) => s,
            Err(e) => {
                let encoded = encode_plugin_result(Err(PluginEvalError {
                    phase: EvalPhase::Load,
                    error: e,
                }));
                return Ok(to_jstring(env, &encoded));
            }
        };
        let fn_str = match read_str(env, &function_name) {
            Ok(s) => s,
            Err(e) => {
                let encoded = encode_plugin_result(Err(PluginEvalError {
                    phase: EvalPhase::Invoke,
                    error: e,
                }));
                return Ok(to_jstring(env, &encoded));
            }
        };
        let args_opt = if args_json.is_null() {
            None
        } else {
            match read_str(env, &args_json) {
                Ok(s) => Some(s),
                Err(e) => {
                    let encoded = encode_plugin_result(Err(PluginEvalError {
                        phase: EvalPhase::Invoke,
                        error: e,
                    }));
                    return Ok(to_jstring(env, &encoded));
                }
            }
        };
        let config = EvalConfig {
            timeout_ms: timeout_ms.max(1) as u64,
            memory_limit_bytes: memory_limit_bytes.max(64 * 1024) as usize,
            max_stack_bytes: max_stack_bytes.max(16 * 1024) as usize,
            cancel: lookup_token(cancel_token),
        };
        let mut bridge = JniHostBridge { env, callback: &callback };
        let res = eval_plugin(
            &src_str,
            &fn_str,
            args_opt.as_deref(),
            optional,
            config,
            Some(&mut bridge),
        );
        let encoded = encode_plugin_result(res);
        Ok(to_jstring(env, &encoded))
    }
}
