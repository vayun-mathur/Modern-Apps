//! Pure, safe Rust JavaScript plugin engine (`libuniflix_js.so`) for the `uniflix` app.
//!
//! Re-exports the shared [`ma_js_engine`] runtime and adds the JNI bindings for
//! `com.vayunmathur.uniflix.platform.JsEngineNative`.

#![forbid(unsafe_code)]

pub use ma_js_engine::*;

mod jni_api;
