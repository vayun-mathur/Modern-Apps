//! URI encoding/decoding, Annex B `escape`/`unescape`, and `btoa`/`atob` globals.

use base64::Engine as _;

use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::JsValue;

/// `encodeURIComponent(str)`.
pub fn encode_uri_component(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = match args.first() {
        Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
        None => "undefined".to_string(),
    };
    let encoded = percent_encode(rt, &s, is_uri_component_safe)?;
    rt.make_string(encoded)
}

/// `encodeURI(str)`.
pub fn encode_uri(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = match args.first() {
        Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
        None => "undefined".to_string(),
    };
    let encoded = percent_encode(rt, &s, is_uri_safe)?;
    rt.make_string(encoded)
}

fn percent_encode(rt: &mut Runtime<'_>, s: &str, safe: fn(u8) -> bool) -> JsResult<String> {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    rt.budget.mem().check_available(s.len())?;
    let mut out = String::with_capacity(s.len());
    for &b in s.as_bytes() {
        if safe(b) {
            out.push(b as char);
        } else {
            out.push('%');
            out.push(HEX.get((b >> 4) as usize).copied().unwrap_or(b'0') as char);
            out.push(HEX.get((b & 0x0f) as usize).copied().unwrap_or(b'0') as char);
        }
        if out.len() & 1023 == 0 {
            rt.budget.tick()?;
            rt.budget.mem().check_available(out.len())?;
        }
    }
    rt.budget.mem().check_available(out.len())?;
    Ok(out)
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
pub fn js_escape(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let s = match args.first() {
        Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
        None => "undefined".to_string(),
    };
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
        if out.len() & 1023 == 0 {
            rt.budget.tick()?;
            rt.budget.mem().check_available(out.len())?;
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
pub fn js_btoa(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = match args.first() {
        Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
        None => String::new(),
    };
    rt.budget.mem().check_available(s.len().saturating_mul(2))?;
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
pub fn js_atob(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let s = match args.first() {
        Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
        None => String::new(),
    };
    rt.budget.mem().check_available(s.len().saturating_mul(2))?;
    let clean: String = s.chars().filter(|c| !c.is_ascii_whitespace()).collect();
    let decoded = base64::engine::general_purpose::STANDARD
        .decode(clean)
        .map_err(|_| JsError::runtime("InvalidCharacterError: invalid base64 in atob"))?;
    let latin1: String = decoded.into_iter().map(char::from).collect();
    rt.make_string(latin1)
}
