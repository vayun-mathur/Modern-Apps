//! Local pure-Rust YouTube `base.js` signature and throttling-parameter (`n`) decoder.
//!
//! Discovers the active YouTube player from `https://www.youtube.com/iframe_api` (falling back to
//! `https://www.youtube.com/embed/dQw4w9WgXcQ`), fetches its `base.js`, extracts
//! `signatureTimestamp` along with the `sig` and `n` solver programs, and executes them locally
//! inside the sandboxed pure-Rust [`ma_js_engine`] runtime.
//!
//! Player bundles are cached for 24 hours per player id and decoded values are cached for the
//! lifetime of the process, keyed by player id so player rollovers invalidate naturally.

use serde::Serialize;
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

use crate::decoder_extract::{
    default_base_js_url, extract_embed_player_info, extract_n_program, extract_player_id,
    extract_sig_program, extract_signature_timestamp,
};
use crate::decoder_js::run_solver;
use crate::http::{Error, HttpClient, Request, Result};

const IFRAME_API_URL: &str = "https://www.youtube.com/iframe_api";
const EMBED_FALLBACK_URL: &str = "https://www.youtube.com/embed/dQw4w9WgXcQ";
const BROWSER_USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const YOUTUBE_ORIGIN: &str = "https://www.youtube.com";
const YOUTUBE_REFERER: &str = "https://www.youtube.com/";
const PLAYER_METADATA_TTL_SECONDS: u64 = 24 * 60 * 60;

#[derive(Debug, Clone, Serialize)]
pub struct PlayerMetadata {
    pub player_id: String,
    /// Must be echoed in the player request or the returned URLs will not validate.
    pub signature_timestamp: i64,
    #[serde(skip)]
    fetched_at_secs: u64,
}

impl PlayerMetadata {
    fn is_expired(&self) -> bool {
        now_secs().saturating_sub(self.fetched_at_secs) >= PLAYER_METADATA_TTL_SECONDS
    }
}

/// Result of batch-decoding multiple signatures and `n` throttling parameters.
#[derive(Debug, Clone, Default, Serialize)]
pub struct BatchDecodeResult {
    pub signatures: HashMap<String, String>,
    pub n_parameters: HashMap<String, String>,
}

#[derive(Debug, Clone)]
struct PlayerBundle {
    metadata: PlayerMetadata,
    sig_program: std::result::Result<String, String>,
    n_program: std::result::Result<String, String>,
    fetched_at_secs: u64,
}

impl PlayerBundle {
    fn is_expired(&self) -> bool {
        now_secs().saturating_sub(self.fetched_at_secs) >= PLAYER_METADATA_TTL_SECONDS
    }
}

fn now_secs() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn latest_metadata_cache() -> &'static Mutex<Option<PlayerMetadata>> {
    static CACHE: OnceLock<Mutex<Option<PlayerMetadata>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(None))
}

fn player_bundle_cache() -> &'static Mutex<HashMap<String, PlayerBundle>> {
    static CACHE: OnceLock<Mutex<HashMap<String, PlayerBundle>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Decoded values keyed by `"<player_id>:<kind>:<input>"`.
fn decode_cache() -> &'static Mutex<HashMap<String, String>> {
    static CACHE: OnceLock<Mutex<HashMap<String, String>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

pub fn clear_caches() {
    if let Ok(mut g) = latest_metadata_cache().lock() {
        *g = None;
    }
    if let Ok(mut g) = player_bundle_cache().lock() {
        g.clear();
    }
    if let Ok(mut g) = decode_cache().lock() {
        g.clear();
    }
}

fn youtube_get<'a>(url: impl Into<String>) -> Request<'a> {
    Request::get(url)
        .header("User-Agent", BROWSER_USER_AGENT)
        .header("Origin", YOUTUBE_ORIGIN)
        .header("Referer", YOUTUBE_REFERER)
}

fn fetch_text_checked(http: &dyn HttpClient, url: &str, label: &str) -> Result<String> {
    let response = http.execute(youtube_get(url))?;
    if response.code != 200 {
        return Err(Error::Response(format!("{label} returned HTTP {}", response.code)));
    }
    if response.body.is_empty() {
        return Err(Error::Response(format!("{label} returned empty body")));
    }
    Ok(response.text())
}

fn discover_player(http: &dyn HttpClient) -> Result<(String, String)> {
    if let Ok(iframe_body) = fetch_text_checked(http, IFRAME_API_URL, "iframe_api") {
        if let Some(pid) = extract_player_id(&iframe_body) {
            let url = default_base_js_url(&pid);
            return Ok((pid, url));
        }
    }
    let embed_html = fetch_text_checked(http, EMBED_FALLBACK_URL, "youtube embed fallback")?;
    extract_embed_player_info(&embed_html)
        .ok_or_else(|| Error::Parse("unable to extract YouTube player id or base.js URL".into()))
}

fn compile_bundle(player_id: String, base_js: &str, require_sts: bool) -> Result<PlayerBundle> {
    let signature_timestamp = match extract_signature_timestamp(base_js) {
        Ok(sts) => sts,
        Err(e) if require_sts => return Err(e),
        Err(_) => 0,
    };
    let sig_program = extract_sig_program(base_js).map_err(|e| e.to_string());
    let n_program = extract_n_program(base_js).map_err(|e| e.to_string());
    let fetched_at_secs = now_secs();
    let metadata = PlayerMetadata { player_id, signature_timestamp, fetched_at_secs };
    Ok(PlayerBundle { metadata, sig_program, n_program, fetched_at_secs })
}

fn load_bundle_for_player(http: &dyn HttpClient, player_id: &str) -> Result<PlayerBundle> {
    if let Some(bundle) = player_bundle_cache()
        .lock()
        .ok()
        .and_then(|g| g.get(player_id).cloned())
        .filter(|b| !b.is_expired())
    {
        return Ok(bundle);
    }

    let url = default_base_js_url(player_id);
    let base_js = fetch_text_checked(http, &url, "base.js")?;
    let bundle = compile_bundle(player_id.to_string(), &base_js, false)?;
    if let Ok(mut g) = player_bundle_cache().lock() {
        g.insert(player_id.to_string(), bundle.clone());
    }
    Ok(bundle)
}

/// Current player id and signature timestamp, cached for 24h.
pub fn player_metadata(http: &dyn HttpClient) -> Result<PlayerMetadata> {
    if let Some(cached) = latest_metadata_cache().lock().ok().and_then(|g| g.clone()) {
        if !cached.is_expired() && cached.signature_timestamp > 0 {
            return Ok(cached);
        }
    }

    let (player_id, base_js_url) = discover_player(http)?;
    let base_js = fetch_text_checked(http, &base_js_url, "base.js")?;
    let bundle = compile_bundle(player_id.clone(), &base_js, true)?;
    let metadata = bundle.metadata.clone();

    if let Ok(mut g) = player_bundle_cache().lock() {
        g.insert(player_id, bundle);
    }
    if let Ok(mut g) = latest_metadata_cache().lock() {
        *g = Some(metadata.clone());
    }
    Ok(metadata)
}

/// Which obfuscated value is being decoded.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Param {
    /// `s` from a `signatureCipher`.
    Signature,
    /// The `n` throttling parameter present on every stream URL.
    Throttling,
}

impl Param {
    fn key(self) -> &'static str {
        match self {
            Param::Signature => "sig",
            Param::Throttling => "n",
        }
    }
}

fn eval_with_bundle(bundle: &PlayerBundle, param: Param, value: &str) -> Result<String> {
    let program = match param {
        Param::Signature => bundle.sig_program.as_deref(),
        Param::Throttling => bundle.n_program.as_deref(),
    }
    .map_err(|msg| Error::Parse(msg.to_string()))?;
    run_solver(program, value, param.key())
}

/// Decodes one value, consulting the cache first.
pub fn decode(http: &dyn HttpClient, player_id: &str, param: Param, value: &str) -> Result<String> {
    let cache_key = format!("{player_id}:{}:{value}", param.key());
    if let Some(hit) = decode_cache().lock().ok().and_then(|g| g.get(&cache_key).cloned()) {
        return Ok(hit);
    }

    let bundle = load_bundle_for_player(http, player_id)?;
    let decoded = eval_with_bundle(&bundle, param, value)?;

    if let Ok(mut g) = decode_cache().lock() {
        g.insert(cache_key, decoded.clone());
    }
    Ok(decoded)
}

/// Batch-decodes multiple signatures and throttling parameters for `player_id`, loading `base.js`
/// at most once and reusing cached results per `(player_id, kind, value)`.
pub fn decode_batch(
    http: &dyn HttpClient,
    player_id: &str,
    signatures: &[String],
    throttling: &[String],
) -> Result<BatchDecodeResult> {
    let mut out = BatchDecodeResult::default();
    let mut uncached_sigs: Vec<&str> = Vec::new();
    let mut uncached_ns: Vec<&str> = Vec::new();

    if let Ok(cache) = decode_cache().lock() {
        for sig in signatures {
            let key = format!("{player_id}:sig:{sig}");
            if let Some(hit) = cache.get(&key) {
                out.signatures.insert(sig.clone(), hit.clone());
            } else if !uncached_sigs.contains(&sig.as_str()) {
                uncached_sigs.push(sig.as_str());
            }
        }
        for n in throttling {
            let key = format!("{player_id}:n:{n}");
            if let Some(hit) = cache.get(&key) {
                out.n_parameters.insert(n.clone(), hit.clone());
            } else if !uncached_ns.contains(&n.as_str()) {
                uncached_ns.push(n.as_str());
            }
        }
    }

    if uncached_sigs.is_empty() && uncached_ns.is_empty() {
        return Ok(out);
    }

    let bundle = load_bundle_for_player(http, player_id)?;

    let mut newly_decoded: Vec<(String, String)> = Vec::new();
    for sig in uncached_sigs {
        let decoded = eval_with_bundle(&bundle, Param::Signature, sig)?;
        newly_decoded.push((format!("{player_id}:sig:{sig}"), decoded.clone()));
        out.signatures.insert(sig.to_string(), decoded);
    }
    for n in uncached_ns {
        let decoded = eval_with_bundle(&bundle, Param::Throttling, n)?;
        newly_decoded.push((format!("{player_id}:n:{n}"), decoded.clone()));
        out.n_parameters.insert(n.to_string(), decoded);
    }

    if let Ok(mut cache) = decode_cache().lock() {
        for (k, v) in newly_decoded {
            cache.insert(k, v);
        }
    }
    Ok(out)
}

/// Rewrites a stream URL with its `n` parameter decoded.
///
/// A URL with no `n` is returned unchanged — that is not an error.
pub fn deobfuscate_throttling(http: &dyn HttpClient, player_id: &str, url: &str) -> Result<String> {
    let Some(obfuscated) = throttling_param(url) else {
        return Ok(url.to_string());
    };
    let decoded = decode(http, player_id, Param::Throttling, &obfuscated)?;
    Ok(replace_query_param(url, "n", &decoded))
}

/// Replaces only the value of query parameter `key` without touching other URL segments.
fn replace_query_param(url: &str, key: &str, new_value: &str) -> String {
    let Some((base, rest)) = url.split_once('?') else {
        return url.to_string();
    };
    let (query, fragment) = match rest.split_once('#') {
        Some((q, f)) => (q, Some(f)),
        None => (rest, None),
    };
    let mut out = String::with_capacity(url.len() + new_value.len());
    out.push_str(base);
    out.push('?');
    for (i, pair) in query.split('&').enumerate() {
        if i > 0 {
            out.push('&');
        }
        if let Some((k, _)) = pair.split_once('=') {
            if k == key {
                out.push_str(k);
                out.push('=');
                out.push_str(new_value);
                continue;
            }
        }
        out.push_str(pair);
    }
    if let Some(frag) = fragment {
        out.push('#');
        out.push_str(frag);
    }
    out
}

/// Value of the `n` query parameter, if present.
pub(crate) fn throttling_param(url: &str) -> Option<String> {
    if !url.contains("&n=") && !url.contains("?n=") {
        return None;
    }
    let query = url.split_once('?')?.1.split('#').next()?;
    query.split('&').find_map(|pair| {
        let (k, v) = pair.split_once('=')?;
        (k == "n" && !v.is_empty()).then(|| v.to_string())
    })
}

pub(crate) fn url_encode(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for byte in value.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(byte as char)
            }
            _ => out.push_str(&format!("%{byte:02X}")),
        }
    }
    out
}

#[cfg(test)]
#[path = "decoder_tests.rs"]
mod tests;
