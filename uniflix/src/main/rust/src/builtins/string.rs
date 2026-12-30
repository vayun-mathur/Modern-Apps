//! `String` static and prototype built-in methods (with ASCII fast-path and UTF-16 semantics).

use crate::builtins::regex_uri;
use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::JsValue;

/// Returns the single UTF-16 unit at index `idx` as a `String`, or `None` if out of bounds.
pub fn utf16_char_at(s: &str, idx: usize) -> Option<String> {
    if s.is_ascii() {
        return s.as_bytes().get(idx).map(|&b| (b as char).to_string());
    }
    let u = s.encode_utf16().nth(idx)?;
    Some(String::from_utf16_lossy(&[u]))
}

/// Returns the UTF-16 code unit at index `idx`, or `None` if out of bounds.
fn utf16_code_at(s: &str, idx: usize) -> Option<u16> {
    if s.is_ascii() {
        return s.as_bytes().get(idx).map(|&b| u16::from(b));
    }
    s.encode_utf16().nth(idx)
}

/// Converts a UTF-16 code unit index to a UTF-8 byte offset in `s`.
pub fn utf16_to_byte_idx(s: &str, utf16_idx: usize) -> usize {
    if s.is_ascii() {
        return utf16_idx.min(s.len());
    }
    let mut u16_pos = 0usize;
    for (byte_pos, ch) in s.char_indices() {
        if u16_pos >= utf16_idx {
            return byte_pos;
        }
        u16_pos += ch.len_utf16();
    }
    s.len()
}

/// Converts a UTF-8 byte offset in `s` to a UTF-16 code unit index.
pub fn byte_to_utf16_idx(s: &str, byte_idx: usize) -> usize {
    if s.is_ascii() {
        return byte_idx.min(s.len());
    }
    s.get(..byte_idx).map_or(0, |prefix| prefix.encode_utf16().count())
}

/// `String.fromCharCode(...codes)` — combines adjacent UTF-16 surrogate pairs cleanly.
pub fn from_char_code(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let mut units: Vec<u16> = Vec::with_capacity(args.len());
    for a in args {
        units.push((crate::value::to_uint32(a.to_number()) & 0xffff) as u16);
    }
    let s = String::from_utf16_lossy(&units);
    rt.make_string(s)
}

/// `String.fromCodePoint(...codePoints)`.
pub fn from_code_point(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let mut out = String::new();
    for a in args {
        let n = a.to_number();
        if !n.is_finite() || n.fract() != 0.0 || !(0.0..=1_114_111.0).contains(&n) {
            return Err(JsError::runtime("RangeError: Invalid code point"));
        }
        if let Some(ch) = char::from_u32(n as u32) {
            out.push(ch);
        }
    }
    rt.make_string(out)
}

/// Dispatches `String.prototype.<method>`.
pub fn call_method(
    rt: &mut Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let s = this_val.to_js_string_budgeted(&mut rt.budget)?;
    let len = if s.is_ascii() { s.len() } else { s.encode_utf16().count() };
    match method {
        "toString" | "valueOf" => rt.make_string(s),
        "charAt" => {
            let idx = args.first().map_or(0.0, JsValue::to_number);
            let out = if idx.is_nan() {
                utf16_char_at(&s, 0).unwrap_or_default()
            } else if idx < 0.0 || idx >= len as f64 {
                String::new()
            } else {
                utf16_char_at(&s, idx as usize).unwrap_or_default()
            };
            rt.make_string(out)
        }
        "charCodeAt" => {
            let idx = args.first().map_or(0.0, JsValue::to_number);
            if idx.is_nan() {
                return Ok(JsValue::Number(utf16_code_at(&s, 0).map_or(f64::NAN, f64::from)));
            }
            if idx < 0.0 || idx >= len as f64 {
                return Ok(JsValue::Number(f64::NAN));
            }
            Ok(JsValue::Number(utf16_code_at(&s, idx as usize).map_or(f64::NAN, f64::from)))
        }
        "codePointAt" => {
            let idx = args.first().map_or(0.0, JsValue::to_number);
            if idx < 0.0 || idx >= len as f64 {
                return Ok(JsValue::Undefined);
            }
            let b = utf16_to_byte_idx(&s, idx as usize);
            let cp = s.get(b..).and_then(|sub| sub.chars().next()).map(|c| f64::from(c as u32));
            Ok(cp.map_or(JsValue::Undefined, JsValue::Number))
        }
        "indexOf" => {
            let needle =
                args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
            let from = args.get(1).map_or(0usize, |v| {
                let n = v.to_number();
                if n.is_nan() || n <= 0.0 {
                    0
                } else {
                    (n as usize).min(len)
                }
            });
            let start_b = utf16_to_byte_idx(&s, from);
            let found = s
                .get(start_b..)
                .and_then(|sub| sub.find(&needle))
                .map(|rel| byte_to_utf16_idx(&s, start_b + rel) as f64);
            Ok(JsValue::Number(found.unwrap_or(-1.0)))
        }
        "lastIndexOf" => {
            let needle =
                args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
            let max_pos = match args.get(1) {
                None | Some(JsValue::Undefined) => len,
                Some(v) => {
                    let n = v.to_number();
                    if n.is_nan() {
                        len
                    } else if n < 0.0 {
                        0
                    } else {
                        (n as usize).min(len)
                    }
                }
            };
            let end_b = utf16_to_byte_idx(
                &s,
                max_pos.saturating_add(needle.encode_utf16().count()).min(len),
            );
            let found = s
                .get(..end_b)
                .and_then(|sub| sub.rfind(&needle))
                .map(|b| byte_to_utf16_idx(&s, b) as f64);
            Ok(JsValue::Number(found.unwrap_or(-1.0)))
        }
        "includes" => {
            let needle =
                args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
            let from = args.get(1).map_or(0usize, |v| v.to_number().max(0.0) as usize).min(len);
            let start_b = utf16_to_byte_idx(&s, from);
            Ok(JsValue::Bool(s.get(start_b..).is_some_and(|sub| sub.contains(&needle))))
        }
        "startsWith" => {
            let needle =
                args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
            let pos = args.get(1).map_or(0usize, |v| v.to_number().max(0.0) as usize).min(len);
            let start_b = utf16_to_byte_idx(&s, pos);
            Ok(JsValue::Bool(s.get(start_b..).is_some_and(|sub| sub.starts_with(&needle))))
        }
        "endsWith" => {
            let needle =
                args.first().map_or_else(|| "undefined".to_string(), JsValue::to_js_string);
            let end = match args.get(1) {
                None | Some(JsValue::Undefined) => len,
                Some(v) => v.to_number().max(0.0).min(len as f64) as usize,
            };
            let end_b = utf16_to_byte_idx(&s, end);
            Ok(JsValue::Bool(s.get(..end_b).is_some_and(|sub| sub.ends_with(&needle))))
        }
        "slice" => {
            let start = resolve_slice_idx(args.first(), 0, len);
            let end = resolve_slice_idx(args.get(1), len as isize, len);
            if start >= end {
                return rt.make_string("");
            }
            let sb = utf16_to_byte_idx(&s, start);
            let eb = utf16_to_byte_idx(&s, end);
            rt.make_string(s.get(sb..eb).unwrap_or(""))
        }
        "substring" => {
            let mut a = clamp_pos(args.first(), 0, len);
            let mut b = clamp_pos(args.get(1), len, len);
            if a > b {
                std::mem::swap(&mut a, &mut b);
            }
            let sb = utf16_to_byte_idx(&s, a);
            let eb = utf16_to_byte_idx(&s, b);
            rt.make_string(s.get(sb..eb).unwrap_or(""))
        }
        "substr" => {
            let start = resolve_slice_idx(args.first(), 0, len);
            let count = match args.get(1) {
                None | Some(JsValue::Undefined) => len.saturating_sub(start),
                Some(v) => v.to_number().max(0.0).min((len - start) as f64) as usize,
            };
            let sb = utf16_to_byte_idx(&s, start);
            let eb = utf16_to_byte_idx(&s, start.saturating_add(count).min(len));
            rt.make_string(s.get(sb..eb).unwrap_or(""))
        }
        "toLowerCase" => rt.make_string(s.to_lowercase()),
        "toUpperCase" => rt.make_string(s.to_uppercase()),
        "trim" => rt.make_string(s.trim()),
        "trimStart" => rt.make_string(s.trim_start()),
        "trimEnd" => rt.make_string(s.trim_end()),
        "repeat" => {
            let n = args.first().map_or(0.0, JsValue::to_number);
            if n < 0.0 || n.is_infinite() {
                return Err(JsError::runtime("RangeError: Invalid count value"));
            }
            let count = if n.is_nan() { 0 } else { n.trunc() as usize };
            let total_bytes = s.len().saturating_mul(count);
            // Guard memory cap BEFORE allocating the repeated string!
            if rt.budget.mem().used().saturating_add(total_bytes) > rt.budget.mem().limit() {
                return Err(JsError::memory_limit("JS memory limit exceeded"));
            }
            rt.make_string(s.repeat(count))
        }
        "padStart" | "padEnd" => {
            let raw_target = args.first().map_or(0.0, JsValue::to_number);
            if raw_target.is_infinite() && raw_target.is_sign_positive() {
                return Err(JsError::memory_limit("JS memory limit exceeded"));
            }
            let target = if raw_target.is_nan() || raw_target <= 0.0 {
                0
            } else {
                raw_target.trunc() as usize
            };
            if target <= len {
                return rt.make_string(s);
            }
            let fill = match args.get(1) {
                None | Some(JsValue::Undefined) => " ".to_string(),
                Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
            };
            if fill.is_empty() {
                return rt.make_string(s);
            }
            let needed = target - len;
            rt.budget.mem().check_available(s.len().saturating_add(needed))?;
            let fill_chars: Vec<char> = fill.chars().collect();
            let mut pad = String::new();
            for i in 0..needed {
                rt.budget.tick()?;
                if let Some(&ch) = fill_chars.get(i % fill_chars.len()) {
                    rt.budget.mem().check_available(
                        s.len().saturating_add(pad.len()).saturating_add(ch.len_utf8()),
                    )?;
                    pad.push(ch);
                }
            }
            if method == "padStart" {
                rt.make_string(format!("{pad}{s}"))
            } else {
                rt.make_string(format!("{s}{pad}"))
            }
        }
        "concat" => {
            let mut out = s;
            for a in args {
                rt.budget.tick()?;
                let part = a.to_js_string_budgeted(&mut rt.budget)?;
                rt.budget.mem().check_available(out.len().saturating_add(part.len()))?;
                out.push_str(&part);
            }
            rt.make_string(out)
        }
        "at" => {
            let n = args.first().map_or(0.0, JsValue::to_number);
            let idx = if n.is_nan() { 0isize } else { n.trunc() as isize };
            let resolved = if idx < 0 { len as isize + idx } else { idx };
            if resolved < 0 || resolved >= len as isize {
                return Ok(JsValue::Undefined);
            }
            match utf16_char_at(&s, resolved as usize) {
                Some(c) => rt.make_string(c),
                None => Ok(JsValue::Undefined),
            }
        }
        "split" => string_split(rt, &s, args),
        "replace" => regex_uri::string_replace(rt, &s, args, false),
        "replaceAll" => regex_uri::string_replace(rt, &s, args, true),
        "match" => regex_uri::string_match(rt, &s, args),
        "search" => regex_uri::string_search(&s, args),
        _ => {
            Err(JsError::runtime(format!("TypeError: String.prototype.{method} is not a function")))
        }
    }
}

fn resolve_slice_idx(arg: Option<&JsValue>, default: isize, len: usize) -> usize {
    let raw = match arg {
        None | Some(JsValue::Undefined) => default,
        Some(v) => {
            let n = v.to_number();
            if n.is_nan() {
                0
            } else if n.is_infinite() {
                if n.is_sign_negative() {
                    -(len as isize) - 1
                } else {
                    len as isize
                }
            } else {
                n.trunc() as isize
            }
        }
    };
    let len_i = len as isize;
    let clamped = if raw < 0 { (len_i + raw).max(0) } else { raw.min(len_i) };
    clamped as usize
}

fn clamp_pos(arg: Option<&JsValue>, default: usize, len: usize) -> usize {
    match arg {
        None | Some(JsValue::Undefined) => default,
        Some(v) => {
            let n = v.to_number();
            if n.is_nan() || n <= 0.0 {
                0
            } else {
                (n.trunc() as usize).min(len)
            }
        }
    }
}

fn string_split(rt: &mut Runtime<'_>, s: &str, args: &[JsValue]) -> JsResult<JsValue> {
    let limit = match args.get(1) {
        None | Some(JsValue::Undefined) => usize::MAX,
        Some(v) => crate::value::to_uint32(v.to_number()) as usize,
    };
    if limit == 0 {
        return rt.make_array(Vec::new());
    }
    let Some(sep_val) = args.first() else {
        return rt.make_array(vec![rt.make_string(s)?]);
    };
    if matches!(sep_val, JsValue::Undefined) {
        return rt.make_array(vec![rt.make_string(s)?]);
    }
    if let JsValue::RegExp(re_rc) = sep_val {
        let re = re_rc.borrow().regex.clone();
        let mut parts = Vec::new();
        for piece in re.split(s).take(limit) {
            rt.budget.tick()?;
            rt.budget.mem().check_available(
                64usize.saturating_add(parts.len().saturating_add(1).saturating_mul(24)),
            )?;
            parts.push(rt.make_string(piece)?);
        }
        return rt.make_array(parts);
    }
    let sep = sep_val.to_js_string_budgeted(&mut rt.budget)?;
    let mut parts = Vec::new();
    if sep.is_empty() {
        for ch in s.chars().take(limit) {
            rt.budget.tick()?;
            rt.budget.mem().check_available(
                64usize.saturating_add(parts.len().saturating_add(1).saturating_mul(24)),
            )?;
            parts.push(rt.make_string(ch.to_string())?);
        }
    } else {
        for piece in s.split(&sep).take(limit) {
            rt.budget.tick()?;
            rt.budget.mem().check_available(
                64usize.saturating_add(parts.len().saturating_add(1).saturating_mul(24)),
            )?;
            parts.push(rt.make_string(piece)?);
        }
    }
    rt.make_array(parts)
}
