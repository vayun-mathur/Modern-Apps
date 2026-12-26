//! YouTube extractor for the youpipe app — a Rust port of PipePipeExtractor.
//!
//! Layering, innermost first:
//!
//! * [`json`] — nanojson-compatible accessors. Absent keys yield traversable empties, never
//!   errors. Read the module docs before touching any extractor; it is the invariant the whole
//!   upstream design rests on.
//! * [`http`] — the [`HttpClient`](http::HttpClient) trait. No transport of its own.
//! * [`innertube`] — client identity, headers, request-context construction.
//! * [`parsing`] — renderer helpers shared across extractors.
//! * [`linkhandler`] — URL ↔ id.
//! * [`decoder`] — signature / throttling deobfuscation via the PipePipe API (no JS engine).
//! * [`search`], [`stream`], [`browse`], [`suggestions`] — the extractors.
//! * [`native_http`] — the HTTP transport, over the shared flat-framed JNI bridge.
//! * this module — the JNI boundary. Results cross as JSON.
//!
//! Everything below the JNI layer is plain Rust and unit-testable on the host with no Android or
//! JVM present: `cargo test -p youpipe_extractor`.

pub mod browse;
pub mod decoder;
pub mod http;
pub mod innertube;
pub mod json;
pub mod linkhandler;
pub mod model;
pub mod native_http;
pub mod parsing;
pub mod response;
pub mod sb_v5_bpe;
pub mod sb_v5_decode;
pub mod sb_v5_features;
pub mod sb_v5_model;
pub mod sb_v5_ops;
pub mod search;
pub mod stream;
pub mod suggestions;
pub mod title_t5_decode;
pub mod title_t5_load;
pub mod title_t5_model;
pub mod title_t5_ops;
pub mod title_t5_tok;

/// JNI exports. Android-only: the crate builds and tests on the host without them.
///
/// Every entry point has the same shape: read the arguments, build a [`JniHttpClient`] over the
/// Kotlin downloader, call one extractor, return a JSON envelope. Exceptions never cross the
/// boundary — failures come back as `{"ok":false,"error":"..."}`.
#[cfg(target_os = "android")]
mod android {
    use jni::objects::{JByteArray, JObject, JString};
    use jni::sys::{jboolean, jstring};
    use jni::{Env, EnvUnowned};

    use crate::native_http::BridgeHttpClient;

    fn envelope<T: serde::Serialize>(result: crate::http::Result<T>) -> String {
        match result {
            Ok(value) => match serde_json::to_value(value) {
                Ok(data) => serde_json::json!({ "ok": true, "data": data }).to_string(),
                Err(e) => error_envelope(&e.to_string()),
            },
            Err(e) => error_envelope(&e.to_string()),
        }
    }

    fn error_envelope(message: &str) -> String {
        serde_json::json!({ "ok": false, "error": message }).to_string()
    }

    fn text(env: &mut Env<'_>, value: &JString<'_>) -> String {
        value.try_to_string(env).unwrap_or_default()
    }

    /// Optional strings arrive as null; treat empty as absent too.
    fn optional_text(env: &mut Env<'_>, value: &JString<'_>) -> Option<String> {
        if value.is_null() {
            return None;
        }
        let s = text(env, value);
        (!s.is_empty()).then_some(s)
    }

    fn to_jstring(env: &mut Env<'_>, value: String) -> jstring {
        env.new_string(value).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    }

    /// Runs `body` with an attached [`Env`], returning null (which Kotlin reads as failure)
    /// if the attach fails. Every entry point has the same shape: read the arguments, build
    /// a [`BridgeHttpClient`] over the Kotlin downloader, call one extractor, return a JSON
    /// envelope. Exceptions never cross the boundary — failures come back as
    /// `{"ok":false,"error":"..."}`.
    fn with_attached_env(
        env: &mut EnvUnowned<'_>,
        body: impl FnOnce(&mut Env<'_>) -> String,
    ) -> jstring {
        env.with_env(|env| {
            let payload = body(env);
            Ok::<jstring, jni::errors::Error>(to_jstring(env, payload))
        })
        .resolve::<jni::errors::LogErrorAndDefault>()
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_search<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        query: JString<'l>,
        filter: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let query = text(env, &query);
            let filter = optional_text(env, &filter);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::search::search(&client, &query, filter.as_deref(), &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_searchPage<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        token: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let token = text(env, &token);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::search::search_page(&client, &token, &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_suggestions<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        query: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let query = text(env, &query);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::suggestions::suggestions_for(&client, &query, &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_channelInfo<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        id: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let id = text(env, &id);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::browse::channel_info(&client, &id, &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_playlistInfo<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        id: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let id = text(env, &id);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::browse::playlist_info(&client, &id, &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_trending<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::browse::trending(&client, &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_browseContinuation<
        'l,
    >(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        token: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let token = text(env, &token);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::browse::browse_continuation(&client, &token, &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_comments<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        video_id: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let video_id = text(env, &video_id);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::browse::comments(&client, &video_id, &hl, &gl))
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_commentsPage<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        token: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let token = text(env, &token);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            envelope(crate::browse::comments_page(&client, &token, &hl, &gl))
        })
    }

    /// Stream extraction runs two requests: `player` for the media, then `next` for the metadata
    /// only the watch page carries (verification, subscriber count, likes). A `next` failure is
    /// non-fatal — playback still works without those fields, so it is recorded and ignored.
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_streamInfo<'l>(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        video_id: JString<'l>,
        hl: JString<'l>,
        gl: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let video_id = text(env, &video_id);
            let hl = text(env, &hl);
            let gl = text(env, &gl);

            // Resolve the bridge class on this thread before the first request.
            crate::native_http::init(env);
            let client = BridgeHttpClient::new();
            let result =
                crate::stream::stream_info(&client, &video_id, &hl, &gl).map(|mut info| {
                    if let Err(e) =
                        crate::stream::augment_from_next(&client, &video_id, &hl, &gl, &mut info)
                    {
                        info.errors.push(format!("next request failed: {e}"));
                    }
                    info
                });
            envelope(result)
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_initSponsorBlockModel<
        'l,
    >(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        bytes: JByteArray<'l>,
    ) -> jboolean {
        env.with_env(|env| {
            let Ok(raw) = env.convert_byte_array(&bytes) else {
                return Ok::<jboolean, jni::errors::Error>(false);
            };
            Ok(crate::sb_v5_model::init_global_model(&raw).is_ok())
        })
        .resolve::<jni::errors::LogErrorAndDefault>()
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_detectSponsorSegmentsJson<
        'l,
    >(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        input_json: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let input = text(env, &input_json);
            crate::sb_v5_model::detect_json(&input)
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_initTitleModel<
        'l,
    >(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        bytes: JByteArray<'l>,
    ) -> jboolean {
        env.with_env(|env| {
            let Ok(raw) = env.convert_byte_array(&bytes) else {
                return Ok::<jboolean, jni::errors::Error>(false);
            };
            Ok(crate::title_t5_model::init_global_model(&raw).is_ok())
        })
        .resolve::<jni::errors::LogErrorAndDefault>()
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_youpipe_nativeext_YouPipeNative_rewriteTitleJson<
        'l,
    >(
        mut env: EnvUnowned<'l>,
        _this: JObject<'l>,
        input_json: JString<'l>,
    ) -> jstring {
        with_attached_env(&mut env, |env| {
            let input = text(env, &input_json);
            crate::title_t5_model::rewrite_json(&input)
        })
    }
}

#[cfg(test)]
mod jni_abi_tests {
    fn check_jni_env_by_value(src: &str) -> Result<usize, String> {
        let marker = "extern \"system\" fn Java_";
        let mut rest = src;
        let mut count = 0usize;
        while let Some(idx) = rest.find(marker) {
            let after_marker = &rest[idx + marker.len()..];
            let open = after_marker
                .find('(')
                .ok_or_else(|| "missing '(' in JNI export signature".to_string())?;
            let fn_name = after_marker[..open].trim();
            let after_open = &after_marker[open + 1..];
            let close =
                after_open.find(')').ok_or_else(|| format!("missing ')' in Java_{fn_name}"))?;
            let params = &after_open[..close];
            let first_param = params.split(',').next().unwrap_or("").trim();
            let (_, param_ty) = first_param
                .split_once(':')
                .ok_or_else(|| format!("Java_{fn_name}: missing ':' in first param"))?;
            let compact_ty: String = param_ty.chars().filter(|c| !c.is_whitespace()).collect();
            if compact_ty.starts_with('&') || !compact_ty.starts_with("EnvUnowned") {
                return Err(format!(
                    "Java_{fn_name}: first param must pass EnvUnowned by value, got `{}`",
                    param_ty.trim()
                ));
            }
            count += 1;
            rest = &after_open[close + 1..];
        }
        Ok(count)
    }

    #[test]
    fn all_jni_exports_pass_env_unowned_by_value() {
        let src = include_str!("lib.rs");
        let prod_src = src.split("#[cfg(test)]").next().unwrap_or(src);
        let count = check_jni_env_by_value(prod_src).expect("JNI ABI check failed");
        assert_eq!(count, 14, "expected 14 YouPipeNative JNI exports");
    }

    #[test]
    fn rejects_borrowed_env_unowned_in_jni_export() {
        let bad_mut =
            "pub extern \"system\" fn Java_example_foo<'l>(env: &mut EnvUnowned<'l>, _this: JObject<'l>) {}";
        let bad_ref =
            "pub extern \"system\" fn Java_example_bar<'l>(env: &EnvUnowned<'l>, _this: JObject<'l>) {}";
        assert!(check_jni_env_by_value(bad_mut).is_err());
        assert!(check_jni_env_by_value(bad_ref).is_err());
    }
}
