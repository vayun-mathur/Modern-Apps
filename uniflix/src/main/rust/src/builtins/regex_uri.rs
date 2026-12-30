//! `RegExp`, regex-backed `String` methods, URI encoding/decoding, `escape`/`unescape`, `btoa`/`atob`.

use std::cell::RefCell;
use std::rc::Rc;

use base64::Engine as _;
use regex::Regex;

use crate::builtins::string::{byte_to_utf16_idx, utf16_to_byte_idx};
use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::{JsArray, JsRegExp, JsValue};

/// Compiles a JS regex literal or `new RegExp(pattern, flags)` using the pure-Rust `regex` crate.
pub fn compile_regexp(pattern: &str, flags: &str) -> JsResult<JsValue> {
    let mut global = false;
    let mut ignore_case = false;
    let mut multiline = false;
    let mut dot_all = false;
    for ch in flags.chars() {
        match ch {
            'g' => global = true,
            'i' => ignore_case = true,
            'm' => multiline = true,
            's' => dot_all = true,
            'u' | 'y' => {}
            other => {
                return Err(JsError::syntax(format!("SyntaxError: Invalid RegExp flag '{other}'")));
            }
        }
    }
    let translated = translate_js_regex(pattern);
    let mut prefix = String::new();
    if ignore_case || multiline || dot_all {
        prefix.push_str("(?");
        if ignore_case {
            prefix.push('i');
        }
        if multiline {
            prefix.push('m');
        }
        if dot_all {
            prefix.push('s');
        }
        prefix.push(')');
    }
    let full = format!("{prefix}{translated}");
    let regex = Regex::new(&full)
        .map_err(|e| JsError::syntax(format!("SyntaxError: Invalid RegExp /{pattern}/: {e}")))?;
    Ok(JsValue::RegExp(Rc::new(RefCell::new(JsRegExp {
        pattern: pattern.to_string(),
        flags: flags.to_string(),
        regex,
        global,
        ignore_case,
        multiline,
        last_index: 0,
    }))))
}

/// Unescapes JS-specific `\/` sequences while keeping `\\` and character classes intact.
fn translate_js_regex(pattern: &str) -> String {
    let chars: Vec<char> = pattern.chars().collect();
    let mut out = String::with_capacity(pattern.len());
    let mut i = 0usize;
    while let Some(&ch) = chars.get(i) {
        if ch == '\\' {
            if let Some(&next) = chars.get(i + 1) {
                if next == '/' {
                    out.push('/');
                } else {
                    out.push('\\');
                    out.push(next);
                }
                i += 2;
                continue;
            }
        }
        out.push(ch);
        i += 1;
    }
    out
}

/// Dispatches `RegExp.prototype.test` and `RegExp.prototype.exec`.
pub fn call_regexp_method(
    rt: &Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::RegExp(re_rc) = this_val else {
        return Err(JsError::runtime(format!(
            "TypeError: RegExp.prototype.{method} requires RegExp"
        )));
    };
    let text = args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
    match method {
        "test" => {
            let mut re = re_rc.borrow_mut();
            let start_byte = if re.global { utf16_to_byte_idx(&text, re.last_index) } else { 0 };
            if start_byte > text.len() {
                re.last_index = 0;
                return Ok(JsValue::Bool(false));
            }
            if let Some(m) = re.regex.find_at(&text, start_byte) {
                if re.global {
                    re.last_index = byte_to_utf16_idx(&text, m.end());
                }
                Ok(JsValue::Bool(true))
            } else {
                if re.global {
                    re.last_index = 0;
                }
                Ok(JsValue::Bool(false))
            }
        }
        "exec" => exec_regexp(rt, re_rc, &text),
        _ => {
            Err(JsError::runtime(format!("TypeError: RegExp.prototype.{method} is not a function")))
        }
    }
}

fn exec_regexp(rt: &Runtime<'_>, re_rc: &Rc<RefCell<JsRegExp>>, text: &str) -> JsResult<JsValue> {
    let mut re = re_rc.borrow_mut();
    let start_byte = if re.global { utf16_to_byte_idx(text, re.last_index) } else { 0 };
    if start_byte > text.len() {
        re.last_index = 0;
        return Ok(JsValue::Null);
    }
    let Some(caps) = re.regex.captures_at(text, start_byte) else {
        if re.global {
            re.last_index = 0;
        }
        return Ok(JsValue::Null);
    };
    let full = caps.get(0).ok_or_else(|| JsError::runtime("missing regex match"))?;
    if re.global {
        re.last_index = byte_to_utf16_idx(text, full.end());
    }
    let match_index = byte_to_utf16_idx(text, full.start()) as f64;
    let mut elems = Vec::with_capacity(caps.len());
    for i in 0..caps.len() {
        match caps.get(i) {
            Some(m) => elems.push(rt.make_string(m.as_str())?),
            None => elems.push(JsValue::Undefined),
        }
    }
    let mut arr = JsArray::from_vec(elems, rt.budget.mem())?;
    let _ = arr.props.insert("index".to_string(), JsValue::Number(match_index));
    let _ = arr.props.insert("input".to_string(), rt.make_string(text)?);
    Ok(JsValue::Array(Rc::new(RefCell::new(arr))))
}

/// `String.prototype.match(regexp)`.
pub fn string_match(rt: &Runtime<'_>, s: &str, args: &[JsValue]) -> JsResult<JsValue> {
    let re_val = match args.first() {
        Some(JsValue::RegExp(_)) => args.first().cloned().unwrap_or(JsValue::Undefined),
        Some(JsValue::Undefined) | None => compile_regexp("", "")?,
        Some(v) => compile_regexp(&v.to_js_string(), "")?,
    };
    let JsValue::RegExp(re_rc) = re_val else {
        return Ok(JsValue::Null);
    };
    let is_global = re_rc.borrow().global;
    if !is_global {
        return exec_regexp(rt, &re_rc, s);
    }
    re_rc.borrow_mut().last_index = 0;
    let re = re_rc.borrow().regex.clone();
    let mut matches = Vec::new();
    for m in re.find_iter(s) {
        matches.push(rt.make_string(m.as_str())?);
    }
    if matches.is_empty() {
        Ok(JsValue::Null)
    } else {
        rt.make_array(matches)
    }
}

/// `String.prototype.search(regexp)`.
pub fn string_search(s: &str, args: &[JsValue]) -> JsResult<JsValue> {
    let re_val = match args.first() {
        Some(JsValue::RegExp(_)) => args.first().cloned().unwrap_or(JsValue::Undefined),
        Some(JsValue::Undefined) | None => compile_regexp("", "")?,
        Some(v) => compile_regexp(&v.to_js_string(), "")?,
    };
    let JsValue::RegExp(re_rc) = re_val else {
        return Ok(JsValue::Number(-1.0));
    };
    let found = re_rc.borrow().regex.find(s).map(|m| byte_to_utf16_idx(s, m.start()) as f64);
    Ok(JsValue::Number(found.unwrap_or(-1.0)))
}

/// `String.prototype.replace` and `String.prototype.replaceAll`.
pub fn string_replace(
    rt: &mut Runtime<'_>,
    s: &str,
    args: &[JsValue],
    replace_all: bool,
) -> JsResult<JsValue> {
    let search = args.first().cloned().unwrap_or(JsValue::Undefined);
    let replacer = args.get(1).cloned().unwrap_or(JsValue::Undefined);
    if let JsValue::RegExp(re_rc) = search {
        let (re, is_global) = {
            let b = re_rc.borrow();
            (b.regex.clone(), b.global || replace_all)
        };
        let mut out = String::with_capacity(s.len());
        let mut last_end = 0usize;
        for caps in re.captures_iter(s) {
            let Some(full) = caps.get(0) else { break };
            out.push_str(s.get(last_end..full.start()).unwrap_or(""));
            let replacement = if matches!(replacer, JsValue::Function(_)) {
                let mut cb_args = Vec::with_capacity(caps.len() + 2);
                for i in 0..caps.len() {
                    cb_args.push(match caps.get(i) {
                        Some(m) => rt.make_string(m.as_str())?,
                        None => JsValue::Undefined,
                    });
                }
                cb_args.push(JsValue::Number(byte_to_utf16_idx(s, full.start()) as f64));
                cb_args.push(rt.make_string(s)?);
                rt.call_value(&replacer, JsValue::Undefined, cb_args)?.to_js_string()
            } else {
                expand_js_replacement(&replacer.to_js_string(), &caps, s, full.start(), full.end())
            };
            out.push_str(&replacement);
            last_end = full.end();
            if !is_global {
                break;
            }
        }
        out.push_str(s.get(last_end..).unwrap_or(""));
        return rt.make_string(out);
    }
    let needle = search.to_js_string();
    if matches!(replacer, JsValue::Function(_)) {
        let mut out = String::with_capacity(s.len());
        let mut cursor = 0usize;
        while let Some(rel) = s.get(cursor..).and_then(|sub| sub.find(&needle)) {
            let abs = cursor + rel;
            out.push_str(s.get(cursor..abs).unwrap_or(""));
            let cb_args = vec![
                rt.make_string(needle.as_str())?,
                JsValue::Number(byte_to_utf16_idx(s, abs) as f64),
                rt.make_string(s)?,
            ];
            out.push_str(&rt.call_value(&replacer, JsValue::Undefined, cb_args)?.to_js_string());
            cursor = abs + needle.len();
            if !replace_all || needle.is_empty() {
                break;
            }
        }
        out.push_str(s.get(cursor..).unwrap_or(""));
        return rt.make_string(out);
    }
    let repl_str = replacer.to_js_string();
    let result =
        if replace_all { s.replace(&needle, &repl_str) } else { s.replacen(&needle, &repl_str, 1) };
    rt.make_string(result)
}

fn expand_js_replacement(
    tpl: &str,
    caps: &regex::Captures<'_>,
    input: &str,
    start: usize,
    end: usize,
) -> String {
    let chars: Vec<char> = tpl.chars().collect();
    let mut out = String::with_capacity(tpl.len());
    let mut i = 0usize;
    while let Some(&ch) = chars.get(i) {
        if ch == '$' {
            match chars.get(i + 1) {
                Some('$') => {
                    out.push('$');
                    i += 2;
                    continue;
                }
                Some('&') => {
                    if let Some(m) = caps.get(0) {
                        out.push_str(m.as_str());
                    }
                    i += 2;
                    continue;
                }
                Some('`') => {
                    out.push_str(input.get(..start).unwrap_or(""));
                    i += 2;
                    continue;
                }
                Some('\'') => {
                    out.push_str(input.get(end..).unwrap_or(""));
                    i += 2;
                    continue;
                }
                Some(d) if d.is_ascii_digit() => {
                    let mut idx = d.to_digit(10).unwrap_or(0) as usize;
                    let mut adv = 2usize;
                    if let Some(d2) = chars.get(i + 2).filter(|c| c.is_ascii_digit()) {
                        let two = idx * 10 + d2.to_digit(10).unwrap_or(0) as usize;
                        if two < caps.len() {
                            idx = two;
                            adv = 3;
                        }
                    }
                    if idx > 0 && idx < caps.len() {
                        if let Some(m) = caps.get(idx) {
                            out.push_str(m.as_str());
                        }
                        i += adv;
                        continue;
                    }
                }
                _ => {}
            }
        }
        out.push(ch);
        i += 1;
    }
    out
}

/// `encodeURIComponent(str)`.
pub fn encode_uri_component(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
    rt.make_string(percent_encode(&s, is_uri_component_safe))
}

/// `encodeURI(str)`.
pub fn encode_uri(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
    rt.make_string(percent_encode(&s, is_uri_safe))
}

fn percent_encode(s: &str, safe: fn(u8) -> bool) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut out = String::with_capacity(s.len());
    for &b in s.as_bytes() {
        if safe(b) {
            out.push(b as char);
        } else {
            out.push('%');
            out.push(HEX.get((b >> 4) as usize).copied().unwrap_or(b'0') as char);
            out.push(HEX.get((b & 0x0f) as usize).copied().unwrap_or(b'0') as char);
        }
    }
    out
}

fn is_uri_component_safe(b: u8) -> bool {
    b.is_ascii_alphanumeric()
        || matches!(b, b'-' | b'_' | b'.' | b'!' | b'~' | b'*' | b'\'' | b'(' | b')')
}

fn is_uri_safe(b: u8) -> bool {
    is_uri_component_safe(b)
        || matches!(b, b';' | b',' | b'/' | b'?' | b':' | b'@' | b'&' | b'=' | b'+' | b'$' | b'#')
}

/// `decodeURIComponent(str)` / `decodeURI(str)`.
pub fn decode_uri_component(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
    rt.make_string(percent_decode(&s)?)
}

/// `decodeURI(str)`.
pub fn decode_uri(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    decode_uri_component(rt, args)
}

fn percent_decode(s: &str) -> JsResult<String> {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0usize;
    while let Some(&b) = bytes.get(i) {
        if b == b'%' {
            let h1 = bytes.get(i + 1).and_then(|&c| (c as char).to_digit(16));
            let h2 = bytes.get(i + 2).and_then(|&c| (c as char).to_digit(16));
            match (h1, h2) {
                (Some(hi), Some(lo)) => {
                    out.push(((hi << 4) | lo) as u8);
                    i += 3;
                }
                _ => return Err(JsError::runtime("URIError: URI malformed")),
            }
        } else {
            out.push(b);
            i += 1;
        }
    }
    String::from_utf8(out).map_err(|_| JsError::runtime("URIError: URI malformed"))
}

/// ECMAScript Annex B `escape(str)` — used by `netflix.js` `utf8Decode`.
pub fn js_escape(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let s = args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
    let mut out = String::with_capacity(s.len());
    for u in s.encode_utf16() {
        let safe = u < 128
            && ((u as u8).is_ascii_alphanumeric()
                || matches!(u as u8, b'@' | b'*' | b'_' | b'+' | b'-' | b'.' | b'/'));
        if safe {
            out.push((u as u8) as char);
        } else if u < 256 {
            out.push('%');
            out.push(HEX.get(((u >> 4) & 0xf) as usize).copied().unwrap_or(b'0') as char);
            out.push(HEX.get((u & 0xf) as usize).copied().unwrap_or(b'0') as char);
        } else {
            out.push_str(&format!("%u{u:04X}"));
        }
    }
    rt.make_string(out)
}

/// ECMAScript Annex B `unescape(str)` — used by all 4 plugins' `utf8(s)` helper.
pub fn js_unescape(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
    let chars: Vec<char> = s.chars().collect();
    let mut out = String::with_capacity(s.len());
    let mut i = 0usize;
    while let Some(&ch) = chars.get(i) {
        if ch == '%' {
            if chars.get(i + 1) == Some(&'u') {
                if let Some(code) = parse_hex_chars(&chars, i + 2, 4) {
                    if let Some(c) = char::from_u32(code) {
                        out.push(c);
                        i += 6;
                        continue;
                    }
                }
            } else if let Some(code) = parse_hex_chars(&chars, i + 1, 2) {
                if let Some(c) = char::from_u32(code) {
                    out.push(c);
                    i += 3;
                    continue;
                }
            }
        }
        out.push(ch);
        i += 1;
    }
    rt.make_string(out)
}

fn parse_hex_chars(chars: &[char], start: usize, count: usize) -> Option<u32> {
    let mut acc = 0u32;
    for j in 0..count {
        let d = chars.get(start + j)?.to_digit(16)?;
        acc = (acc << 4) | d;
    }
    Some(acc)
}

/// `btoa(str)` (Latin-1 bytes to base64).
pub fn js_btoa(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = args.first().map_or_else(String::new, JsValue::to_js_string);
    let mut bytes = Vec::with_capacity(s.len());
    for ch in s.chars() {
        let cp = ch as u32;
        if cp > 0xff {
            return Err(JsError::runtime("InvalidCharacterError: btoa input contains char > 0xFF"));
        }
        bytes.push(cp as u8);
    }
    rt.make_string(base64::engine::general_purpose::STANDARD.encode(bytes))
}

/// `atob(str)` (base64 to Latin-1 string).
pub fn js_atob(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = args.first().map_or_else(String::new, JsValue::to_js_string);
    let clean: String = s.chars().filter(|c| !c.is_ascii_whitespace()).collect();
    let decoded = base64::engine::general_purpose::STANDARD
        .decode(clean)
        .map_err(|_| JsError::runtime("InvalidCharacterError: invalid base64 in atob"))?;
    let latin1: String = decoded.into_iter().map(char::from).collect();
    rt.make_string(latin1)
}
