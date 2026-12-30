//! Pure-Rust extraction of player metadata, signature (`sig`) solvers, and throttling (`n`)
//! solvers from YouTube's `iframe_api`, embed HTML, and `base.js`.

use std::sync::OnceLock;

use regex::Regex;

use crate::decoder_scan::{
    assemble_solver_program, extract_balanced, is_js_builtin_or_keyword, resolve_named_function,
    MAX_SOLVER_BODY_BYTES,
};
use crate::http::{Error, Result};

const ENCLOSING_SEARCH_WINDOW: usize = 65_536;

/// Extracts the player id from `/s/player/<id>/` in `iframe_api` or embed HTML.
pub(crate) fn extract_player_id(body: &str) -> Option<String> {
    static RE: OnceLock<Regex> = OnceLock::new();
    let re = RE.get_or_init(|| {
        Regex::new(
            r"(?:https?:\\?/\\?/www\.youtube\.com)?\\?/s\\?/player\\?/([A-Za-z0-9_-]{6,16})\\?/",
        )
        .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    re.captures(body).and_then(|c| c.get(1)).map(|m| m.as_str().to_string())
}

/// Extracts `(player_id, base_js_url)` from YouTube embed HTML (`"jsUrl":"/s/player/.../base.js"`).
pub(crate) fn extract_embed_player_info(html: &str) -> Option<(String, String)> {
    static JS_URL_RE: OnceLock<Regex> = OnceLock::new();
    let re = JS_URL_RE.get_or_init(|| {
        Regex::new(
            r#"(?:"jsUrl"\s*:\s*")((?:\\?/)s(?:\\?/)player(?:\\?/)[A-Za-z0-9_-]{6,16}(?:\\?/)[^"]+base\.js)""#,
        )
        .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    if let Some(caps) = re.captures(html) {
        if let Some(raw_path) = caps.get(1) {
            let unescaped = raw_path.as_str().replace("\\/", "/");
            if let Some(pid) = extract_player_id(&unescaped) {
                return Some((pid, format!("https://www.youtube.com{unescaped}")));
            }
        }
    }
    static PATH_RE: OnceLock<Regex> = OnceLock::new();
    let path_re = PATH_RE.get_or_init(|| {
        Regex::new(r#"(/s/player/([A-Za-z0-9_-]{6,16})/[^"'\\\s]*base\.js)"#)
            .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    if let Some(caps) = path_re.captures(html) {
        let path = caps.get(1)?.as_str();
        let pid = caps.get(2)?.as_str().to_string();
        return Some((pid, format!("https://www.youtube.com{path}")));
    }
    let pid = extract_player_id(html)?;
    Some((pid.clone(), default_base_js_url(&pid)))
}

/// Canonical `base.js` URL for a YouTube player id.
pub(crate) fn default_base_js_url(player_id: &str) -> String {
    format!("https://www.youtube.com/s/player/{player_id}/player_ias.vflset/en_US/base.js")
}

/// Extracts `signatureTimestamp` (`sts`) from `base.js`.
pub(crate) fn extract_signature_timestamp(base_js: &str) -> Result<i64> {
    static RE: OnceLock<Regex> = OnceLock::new();
    let re = RE.get_or_init(|| {
        Regex::new(r"signatureTimestamp\s*:\s*(\d+)")
            .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    let digits = re
        .captures(base_js)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
        .ok_or_else(|| Error::Parse("base.js missing signatureTimestamp".into()))?;
    let sts = digits
        .parse::<i64>()
        .map_err(|e| Error::Parse(format!("invalid signatureTimestamp '{digits}': {e}")))?;
    if sts <= 0 {
        return Err(Error::Parse("base.js signatureTimestamp must be positive".into()));
    }
    Ok(sts)
}

/// Extracts a standalone JS program defining `var __youpipe_solver = function(a){...};` for `sig`.
pub(crate) fn extract_sig_program(base_js: &str) -> Result<String> {
    let solver_fn = find_sig_solver_fn(base_js)
        .ok_or_else(|| Error::Parse("unable to locate signature deobfuscator in base.js".into()))?;
    Ok(assemble_solver_program(base_js, &solver_fn))
}

/// Extracts a standalone JS program defining `var __youpipe_solver = function(a){...};` for `n`.
pub(crate) fn extract_n_program(base_js: &str) -> Result<String> {
    let solver_fn = find_n_solver_fn(base_js)
        .ok_or_else(|| Error::Parse("unable to locate n-parameter solver in base.js".into()))?;
    Ok(assemble_solver_program(base_js, &solver_fn))
}

fn find_sig_solver_fn(base_js: &str) -> Option<String> {
    static CALL_PATTERNS: OnceLock<Vec<Regex>> = OnceLock::new();
    let patterns = CALL_PATTERNS.get_or_init(|| {
        [
            r"\b[cs]\s*&&\s*[a-zA-Z0-9_$]+\.set\([^,]+,\s*(?:encodeURIComponent\s*\()?\s*([A-Za-z0-9_$]+)\s*\(",
            r"\bc\s*&&\s*\(\s*c\s*=\s*([A-Za-z0-9_$]+)\s*\(\s*decodeURIComponent\s*\(\s*c\s*\)\s*\)",
            r"&&\s*([A-Za-z0-9_$]+)\s*\(\s*decodeURIComponent\s*\(",
            r"\.set\([^,]+,\s*(?:encodeURIComponent\s*\()?\s*([A-Za-z0-9_$]+)\s*\(\s*decodeURIComponent\s*\(",
        ]
        .iter()
        .filter_map(|p| Regex::new(p).ok())
        .collect()
    });

    for re in patterns {
        for caps in re.captures_iter(base_js) {
            if let Some(name) = caps.get(1).map(|m| m.as_str()) {
                if is_js_builtin_or_keyword(name) {
                    continue;
                }
                if let Some(fn_expr) = resolve_named_function(base_js, name, None) {
                    if !fn_expr.contains("enhanced_except_") {
                        return Some(fn_expr);
                    }
                }
            }
        }
    }

    // Direct body pattern: classic `a=a.split("")` or modern lookup-table `a=a[X[k]]("")`.
    static BODY_PATTERNS: OnceLock<Vec<Regex>> = OnceLock::new();
    let body_patterns = BODY_PATTERNS.get_or_init(|| {
        [
            r#"function(?:\s+[A-Za-z0-9_$]+)?\s*\(\s*([A-Za-z0-9_$]+)\s*\)\s*\{\s*[A-Za-z0-9_$]+\s*=\s*[A-Za-z0-9_$]+\.split\s*\(\s*(?:""|'')\s*\)"#,
            r#"function(?:\s+[A-Za-z0-9_$]+)?\s*\(\s*([A-Za-z0-9_$]+)\s*\)\s*\{\s*[A-Za-z0-9_$]+\s*=\s*[A-Za-z0-9_$]+\s*\[\s*[A-Za-z0-9_$]+\s*\[\s*\d+\s*\]\s*\]\s*\(\s*(?:""|''|[A-Za-z0-9_$]+\s*\[\s*\d+\s*\])\s*\)"#,
        ]
        .iter()
        .filter_map(|p| Regex::new(p).ok())
        .collect()
    });

    for re in body_patterns {
        for m in re.find_iter(base_js) {
            let Some(rel_brace) = m.as_str().find('{') else {
                continue;
            };
            let brace_idx = m.start() + rel_brace;
            if let Some(body) = extract_balanced(base_js, brace_idx, b'{', b'}') {
                if body.len() <= 8_000 && !body.contains("enhanced_except_") {
                    let header = &base_js[m.start()..brace_idx];
                    return Some(format!("{header}{body}"));
                }
            }
        }
    }
    None
}

fn find_n_solver_fn(base_js: &str) -> Option<String> {
    // 1. Direct `"enhanced_except_..."` / `'enhanced_except_...'` inside the `n` catch handler.
    let mut search_from = 0usize;
    while let Some(rel) = base_js[search_from..].find("enhanced_except_") {
        let pos = search_from + rel;
        search_from = pos + "enhanced_except_".len();
        let prev = pos.checked_sub(1).and_then(|i| base_js.as_bytes().get(i)).copied();
        if !matches!(prev, Some(b'"' | b'\'')) {
            continue;
        }
        if let Some(fn_expr) = extract_enclosing_function(base_js, pos) {
            return Some(fn_expr);
        }
    }

    // 2. `enhanced_except_` inside a global string table `var X="...;enhanced_except_...".split(";")`.
    if let Some((table_var, idx)) = find_string_table_entry(base_js, "enhanced_except_") {
        let ref_pat = format!("{table_var}[{idx}]");
        let mut from = 0usize;
        while let Some(rel) = base_js[from..].find(&ref_pat) {
            let pos = from + rel;
            from = pos + ref_pat.len();
            if let Some(fn_expr) = extract_enclosing_function(base_js, pos) {
                return Some(fn_expr);
            }
        }
    }

    // 3. Array-indexed or direct call sites: `.get("n"))&&(b=fn[0](b)` or `.get(X[k]))&&(b=fn[0](b)`.
    static CALL_PATTERNS: OnceLock<Vec<Regex>> = OnceLock::new();
    let patterns = CALL_PATTERNS.get_or_init(|| {
        [
            r#"\.get\s*\(\s*(?:"n"|'n'|[A-Za-z0-9_$]+\s*\[\s*\d+\s*\])\s*\)\s*\)\s*&&\s*\(\s*[A-Za-z0-9_$]+\s*=\s*([A-Za-z0-9_$]+)(?:\s*\[\s*(\d+)\s*\])?\s*\(\s*[A-Za-z0-9_$]+\s*\)"#,
            r"&&\s*\(\s*[A-Za-z0-9_$]+\s*=\s*([A-Za-z0-9_$]+)\s*\[\s*(\d+)\s*\]\s*\(\s*[A-Za-z0-9_$]+\s*\)",
        ]
        .iter()
        .filter_map(|p| Regex::new(p).ok())
        .collect()
    });
    for re in patterns {
        for caps in re.captures_iter(base_js) {
            let Some(name) = caps.get(1).map(|m| m.as_str()) else {
                continue;
            };
            if is_js_builtin_or_keyword(name) {
                continue;
            }
            let arr_idx = caps.get(2).and_then(|m| m.as_str().parse::<usize>().ok());
            if let Some(fn_expr) = resolve_named_function(base_js, name, arr_idx) {
                return Some(fn_expr);
            }
        }
    }

    // 4. `String.prototype.split.call(a, "")` / `String.prototype[X[k]].call(a, ...)` inside `n`.
    static PROTO_SPLIT_RE: OnceLock<Regex> = OnceLock::new();
    let proto_re = PROTO_SPLIT_RE.get_or_init(|| {
        Regex::new(
            r"String\.prototype(?:\.split|\s*\[\s*[A-Za-z0-9_$]+\s*\[\s*\d+\s*\]\s*\])\.call\s*\(",
        )
        .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    for m in proto_re.find_iter(base_js) {
        if let Some(fn_expr) = extract_enclosing_function(base_js, m.start()) {
            return Some(fn_expr);
        }
    }

    // 5. Classic `function(a){var b=a.split(""),c=[...]` array-of-functions pattern.
    static ARR_FN_RE: OnceLock<Regex> = OnceLock::new();
    let arr_re = ARR_FN_RE.get_or_init(|| {
        Regex::new(
            r#"function(?:\s+[A-Za-z0-9_$]+)?\s*\(\s*[A-Za-z0-9_$]+\s*\)\s*\{\s*var\s+[A-Za-z0-9_$]+\s*=\s*[A-Za-z0-9_$]+(?:\.split|\s*\[\s*[A-Za-z0-9_$]+\s*\[\s*\d+\s*\]\s*\])\s*\(\s*(?:""|''|[A-Za-z0-9_$]+\s*\[\s*\d+\s*\])\s*\)\s*,\s*[A-Za-z0-9_$]+\s*=\s*\["#,
        )
        .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    for m in arr_re.find_iter(base_js) {
        if let Some(rel_brace) = m.as_str().find('{') {
            let brace_idx = m.start() + rel_brace;
            if let Some(body) = extract_balanced(base_js, brace_idx, b'{', b'}') {
                if body.len() <= MAX_SOLVER_BODY_BYTES {
                    let header = &base_js[m.start()..brace_idx];
                    return Some(format!("{header}{body}"));
                }
            }
        }
    }
    None
}

fn find_string_table_entry(base_js: &str, needle: &str) -> Option<(String, usize)> {
    static SPLIT_RE: OnceLock<Regex> = OnceLock::new();
    let re = SPLIT_RE.get_or_init(|| {
        Regex::new(
            r#"(?:^|[;,\n\r]|\bvar\s+)([A-Za-z0-9_$]+)\s*=\s*(?:"([^"]*)"|'([^']*)')\.split\s*\(\s*(?:"([^"]+)"|'([^']+)')\s*\)"#,
        )
        .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    for caps in re.captures_iter(base_js) {
        let var_name = caps.get(1)?.as_str();
        let raw_str = caps.get(2).or_else(|| caps.get(3))?.as_str();
        let delim = caps.get(4).or_else(|| caps.get(5))?.as_str();
        if !raw_str.contains(needle) {
            continue;
        }
        if let Some(idx) = raw_str.split(delim).position(|part| part.starts_with(needle)) {
            return Some((var_name.to_string(), idx));
        }
    }
    None
}

fn extract_enclosing_function(src: &str, anchor_idx: usize) -> Option<String> {
    static FN_HDR_RE: OnceLock<Regex> = OnceLock::new();
    let re = FN_HDR_RE.get_or_init(|| {
        Regex::new(r"function(?:\s+[A-Za-z0-9_$]+)?\s*\(\s*([A-Za-z0-9_$]+)\s*\)\s*\{")
            .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    let mut win_start = anchor_idx.saturating_sub(ENCLOSING_SEARCH_WINDOW);
    while win_start > 0 && !src.is_char_boundary(win_start) {
        win_start -= 1;
    }
    let prefix = src.get(win_start..anchor_idx)?;
    let mut best: Option<(usize, String)> = None;
    for caps in re.captures_iter(prefix) {
        let Some(m) = caps.get(0) else {
            continue;
        };
        let param = caps.get(1).map_or("", |p| p.as_str());
        if param == "_yt_player" {
            continue;
        }
        let abs_start = win_start + m.start();
        let brace_idx = win_start + m.end() - 1;
        let Some(body) = extract_balanced(src, brace_idx, b'{', b'}') else {
            continue;
        };
        if body.len() > MAX_SOLVER_BODY_BYTES || !body.contains("return") {
            continue;
        }
        // Skip outer IIFEs like `(function(g){ ... })(_yt_player)`.
        let after_body = src.get(brace_idx + body.len()..).unwrap_or("").trim_start();
        let before_fn = src.get(..abs_start).unwrap_or("").trim_end();
        if before_fn.ends_with('(') && after_body.starts_with(")(") {
            continue;
        }
        if brace_idx + body.len() > anchor_idx {
            let header = &src[abs_start..brace_idx];
            if best.as_ref().is_none_or(|(prev_start, _)| abs_start > *prev_start) {
                best = Some((abs_start, format!("{header}{body}")));
            }
        }
    }
    best.map(|(_, s)| s)
}
