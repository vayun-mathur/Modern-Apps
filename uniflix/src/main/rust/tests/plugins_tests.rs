//! Real-plugin parse, load, `servers()`, and mocked `resolve()` tests for all 4 `UniFlix` plugins.

use std::path::PathBuf;
use std::time::{SystemTime, UNIX_EPOCH};

use base64::Engine as _;
use uniflix_js::error::JsResult;
use uniflix_js::host::{HostArg, HostCallback, HostReturn};
use uniflix_js::{eval_plugin, EvalConfig, PluginEvalError};

fn read_plugin(file: &str) -> String {
    let manifest_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    let path = manifest_dir.join("../../../plugins").join(file);
    let res = std::fs::read_to_string(&path);
    assert!(res.is_ok(), "failed reading plugin {}: {:?}", path.display(), res.err());
    res.unwrap_or_default()
}

fn must_ok(res: Result<String, PluginEvalError>, label: &str) -> String {
    assert!(res.is_ok(), "{label} failed: {:?}", res.err());
    res.unwrap_or_default()
}

struct MockHost<F: FnMut(&str, &[HostArg]) -> JsResult<HostReturn>> {
    handler: F,
}

impl<F: FnMut(&str, &[HostArg]) -> JsResult<HostReturn>> HostCallback for MockHost<F> {
    fn call(&mut self, name: &str, args: &[HostArg]) -> JsResult<HostReturn> {
        (self.handler)(name, args)
    }
}

fn ok_fetch_json(body: &str) -> HostReturn {
    let b64 = base64::engine::general_purpose::STANDARD.encode(body.as_bytes());
    let resp = serde_json::json!({
        "status": 200,
        "ok": true,
        "text": body,
        "bytes": b64,
        "headers": {}
    });
    HostReturn::Str(resp.to_string())
}

#[test]
fn all_four_real_plugins_parse_load_and_answer_servers() {
    let cases = [
        ("disneyplus.js", r#"["Disney+"]"#),
        ("max.js", r#"["Max"]"#),
        ("netflix.js", r#"["Netflix"]"#),
        ("paramountplus.js", r#"["Paramount+"]"#),
    ];
    for (file, expected) in cases {
        let src = read_plugin(file);
        let res =
            must_ok(eval_plugin(&src, "servers", None, false, EvalConfig::default(), None), file);
        assert_eq!(res, expected, "unexpected servers() for {file}");
    }
}

#[test]
fn disneyplus_real_plugin_resolves_with_mocked_ufetch() {
    let src = read_plugin("disneyplus.js");
    let mut host = MockHost {
        handler: |name, args| match name {
            "__urand" => Ok(HostReturn::Bytes(vec![0x11; 16])),
            "__usaveconfig" => Ok(HostReturn::Bool(true)),
            "__ufetch" => {
                let url = match args.first() {
                    Some(HostArg::Str(s)) => s.as_str(),
                    _ => "",
                };
                if url.contains("bam-sdk") {
                    Ok(ok_fetch_json(
                        r#"{"services":{"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search","method":"GET"}}}},"content":{"client":{"endpoints":{"getSiteSearch":{"href":"https://content.example/site","method":"GET"},"getSearchResults":{"href":"https://content.example/res","method":"GET"}}}},"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}","method":"POST"}}},"extras":{"playbackEncryptionDefault":"ctr","mediaQualityDefault":"regular"}},"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv","method":"POST"}}}}}}"#,
                    ))
                } else if url.contains("explore.example") {
                    Ok(ok_fetch_json(
                        r#"{"containers":[{"items":[{"id":"mv-1","mediaId":"mv-1","title":"Moana","type":"movie"}]}]}"#,
                    ))
                } else if url.contains("media.example") {
                    Ok(ok_fetch_json(
                        r#"{"stream":{"sources":[{"complete":{"url":"https://cdn.example/moana.mpd"}}]}}"#,
                    ))
                } else {
                    Ok(ok_fetch_json("{}"))
                }
            }
            _ => Ok(HostReturn::Null),
        },
    };
    let now_ms = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0u128, |d| d.as_millis());
    let future_exp = (now_ms + 3_600_000).to_string();
    let cfg = serde_json::json!({"accessToken": "tok-1", "expiresAt": future_exp}).to_string();
    let args =
        serde_json::json!({"tmdb": 277834, "type": "movie", "title": "Moana", "config": cfg})
            .to_string();
    let out = must_ok(
        eval_plugin(&src, "resolve", Some(&args), false, EvalConfig::default(), Some(&mut host)),
        "disneyplus resolve",
    );
    let parsed: serde_json::Value = serde_json::from_str(&out).unwrap_or_default();
    assert_eq!(
        parsed.get("streamUrl").and_then(|v| v.as_str()),
        Some("https://cdn.example/moana.mpd")
    );
    assert_eq!(parsed.get("licenseUrl").and_then(|v| v.as_str()), Some("https://lic.example/wv"));
}

#[test]
fn paramountplus_real_plugin_resolves_with_mocked_ufetch() {
    let src = read_plugin("paramountplus.js");
    let mut host = MockHost {
        handler: |name, args| {
            match name {
            "__urand" => Ok(HostReturn::Bytes(vec![0x22; 16])),
            "__uaescbc_seal" => Ok(HostReturn::Bytes(vec![0x33; 32])),
            "__usaveconfig" => Ok(HostReturn::Bool(true)),
            "__udrm_widevine_keyrequest" => Ok(HostReturn::Str(
                r#"{"keyRequest":"AQID","provisionRequest":"","duid":"","sessionId":"c2Vzcw==","securityLevel":"L3"}"#
                    .to_string(),
            )),
            "__uwv_close" => Ok(HostReturn::Bool(true)),
            "__ufetch" => {
                let url = match args.first() {
                    Some(HostArg::Str(s)) => s.as_str(),
                    _ => "",
                };
                if url.contains("contentsearch/search.json") {
                    Ok(ok_fetch_json(
                        r#"{"terms":[{"term_type":"movie","movie_content_id":"cid-99","title":"Top Gun"}]}"#,
                    ))
                } else if url.contains("/apps/user/ip.json") {
                    Ok(ok_fetch_json(r#"{"success":true,"ip":"1.2.3.4","region":"US"}"#))
                } else if url.contains("irdeto-control") {
                    Ok(ok_fetch_json(
                        r#"{"success":true,"streamingUrl":"https://cdn.example/pplus.mpd","url":"https://lic.example/pplus","ls_session":"ls-1"}"#,
                    ))
                } else {
                    Ok(ok_fetch_json("{}"))
                }
            }
            _ => Ok(HostReturn::Null),
        }
        },
    };
    let args = serde_json::json!({
        "tmdb": 744,
        "type": "movie",
        "title": "Top Gun",
        "config": r#"{"cookie":"CBS_COM=abc"}"#
    })
    .to_string();
    let out = must_ok(
        eval_plugin(&src, "resolve", Some(&args), false, EvalConfig::default(), Some(&mut host)),
        "paramountplus resolve",
    );
    let parsed: serde_json::Value = serde_json::from_str(&out).unwrap_or_default();
    assert_eq!(
        parsed.get("streamUrl").and_then(|v| v.as_str()),
        Some("https://cdn.example/pplus.mpd")
    );
    assert_eq!(
        parsed.get("licenseUrl").and_then(|v| v.as_str()),
        Some("https://lic.example/pplus")
    );
}

#[test]
fn max_real_plugin_resolves_and_runs_pure_js_hmac() {
    let src = read_plugin("max.js");
    let mut host = MockHost {
        handler: |name, args| {
            match name {
            "__urand" => Ok(HostReturn::Bytes(vec![0x44; 16])),
            "__usaveconfig" => Ok(HostReturn::Bool(true)),
            "__udrm_widevine_keyrequest" => Ok(HostReturn::Str(
                r#"{"keyRequest":"AQID","provisionRequest":"","duid":"","sessionId":"c2Vzcw==","securityLevel":"L3"}"#
                    .to_string(),
            )),
            "__uwv_close" => Ok(HostReturn::Bool(true)),
            "__ufetch" => {
                let url = match args.first() {
                    Some(HostArg::Str(s)) => s.as_str(),
                    _ => "",
                };
                if url.contains("headwaiter") {
                    Ok(ok_fetch_json(r#"{"routing":{"homeMarket":"amer","tenant":"beam"}}"#))
                } else if url.contains("/cms/routes/search/result") {
                    Ok(ok_fetch_json(
                        r#"{"data":{"items":[{"video":{"id":"vid-1","name":"Dune","videoType":"MOVIE"}}]}}"#,
                    ))
                } else if url.contains("playbackInfo") {
                    Ok(ok_fetch_json(
                        r#"{"data":{"manifest":{"format":"dash","url":"https://cdn.example/dune.mpd"},"drm":{"schemes":{"widevine":{"licenseUrl":"https://lic.example/max"}}}}}"#,
                    ))
                } else {
                    Ok(ok_fetch_json("{}"))
                }
            }
            _ => Ok(HostReturn::Null),
        }
        },
    };
    let args = serde_json::json!({
        "tmdb": 438631,
        "type": "movie",
        "title": "Dune",
        "config": r#"{"accessToken":"tok-max","homeMarket":"amer","tenant":"beam","deviceId":"dev-1","fingerprintId":"fp-1"}"#
    })
    .to_string();
    let out = must_ok(
        eval_plugin(&src, "resolve", Some(&args), false, EvalConfig::default(), Some(&mut host)),
        "max resolve",
    );
    let parsed: serde_json::Value = serde_json::from_str(&out).unwrap_or_default();
    assert_eq!(
        parsed.get("streamUrl").and_then(|v| v.as_str()),
        Some("https://cdn.example/dune.mpd")
    );
    assert_eq!(parsed.get("licenseUrl").and_then(|v| v.as_str()), Some("https://lic.example/max"));
}

#[test]
fn netflix_real_plugin_probe_validates_stored_master_token() {
    let src = read_plugin("netflix.js");
    let exp = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0u64, |d| d.as_secs()) + 3600;
    let td = serde_json::json!({
        "expiration": exp,
        "renewalwindow": exp - 600,
        "sequencenumber": 1,
        "serialnumber": 42
    })
    .to_string();
    let td_b64 = base64::engine::general_purpose::STANDARD.encode(td.as_bytes());
    let master = serde_json::json!({"tokendata": td_b64, "signature": "AA=="}).to_string();
    let cfg = serde_json::json!({
        "masterToken": master,
        "appKey": "AAAA",
        "appId": "com.netflix.app",
        "appKeyVersion": "1"
    })
    .to_string();
    let out = must_ok(
        eval_plugin(&src, "probe", Some(&cfg), true, EvalConfig::default(), None),
        "netflix probe",
    );
    let parsed: serde_json::Value = serde_json::from_str(&out).unwrap_or_default();
    assert_eq!(parsed.get("ok").and_then(|v| v.as_bool()), Some(true));
    assert_eq!(parsed.get("stage").and_then(|v| v.as_str()), Some("session"));
}
