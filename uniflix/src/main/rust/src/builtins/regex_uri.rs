//! `RegExp` and regex-backed `String` methods (re-exports URI/base64 helpers from
//! [`crate::builtins::uri`]).

use std::cell::RefCell;
use std::rc::Rc;

use regex::RegexBuilder;

use crate::builtins::string::{byte_to_utf16_idx, utf16_to_byte_idx};
pub use crate::builtins::uri::{
    decode_uri, decode_uri_component, encode_uri, encode_uri_component, js_atob, js_btoa,
    js_escape, js_unescape,
};
use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::{JsArray, JsRegExp, JsValue};

/// Maximum compiled NFA/DFA size for a single JS `RegExp` (256 KiB).
const MAX_REGEX_SIZE_BYTES: usize = 256 * 1024;
/// Maximum syntax nesting depth inside a JS `RegExp` pattern.
const MAX_REGEX_NEST_LIMIT: u32 = 64;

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
    let regex = RegexBuilder::new(&full)
        .size_limit(MAX_REGEX_SIZE_BYTES)
        .dfa_size_limit(MAX_REGEX_SIZE_BYTES)
        .nest_limit(MAX_REGEX_NEST_LIMIT)
        .build()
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
pub fn string_match(rt: &mut Runtime<'_>, s: &str, args: &[JsValue]) -> JsResult<JsValue> {
    let re_val = match args.first() {
        Some(JsValue::RegExp(_)) => args.first().cloned().unwrap_or(JsValue::Undefined),
        Some(JsValue::Undefined) | None => compile_regexp("", "")?,
        Some(v) => compile_regexp(&v.to_js_string_budgeted(&mut rt.budget)?, "")?,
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
        rt.budget.tick()?;
        rt.budget.mem().check_available(
            64usize.saturating_add(matches.len().saturating_add(1).saturating_mul(24)),
        )?;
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
        let repl_tpl = if matches!(replacer, JsValue::Function(_)) {
            None
        } else {
            Some(replacer.to_js_string_budgeted(&mut rt.budget)?)
        };
        let mut out = String::with_capacity(s.len());
        let mut last_end = 0usize;
        for caps in re.captures_iter(s) {
            rt.budget.tick()?;
            let Some(full) = caps.get(0) else { break };
            let prefix = s.get(last_end..full.start()).unwrap_or("");
            rt.budget.mem().check_available(out.len().saturating_add(prefix.len()))?;
            out.push_str(prefix);
            let replacement = if let Some(ref tpl) = repl_tpl {
                expand_js_replacement(rt, tpl, &caps, s, full.start(), full.end(), out.len())?
            } else {
                let mut cb_args = Vec::with_capacity(caps.len() + 2);
                for i in 0..caps.len() {
                    cb_args.push(match caps.get(i) {
                        Some(m) => rt.make_string(m.as_str())?,
                        None => JsValue::Undefined,
                    });
                }
                cb_args.push(JsValue::Number(byte_to_utf16_idx(s, full.start()) as f64));
                cb_args.push(rt.make_string(s)?);
                let cb_res = rt.call_value(&replacer, JsValue::Undefined, cb_args)?;
                cb_res.to_js_string_budgeted(&mut rt.budget)?
            };
            rt.budget.mem().check_available(out.len().saturating_add(replacement.len()))?;
            out.push_str(&replacement);
            last_end = full.end();
            if !is_global {
                break;
            }
        }
        let tail = s.get(last_end..).unwrap_or("");
        rt.budget.mem().check_available(out.len().saturating_add(tail.len()))?;
        out.push_str(tail);
        return rt.make_string(out);
    }
    let needle = search.to_js_string_budgeted(&mut rt.budget)?;
    if matches!(replacer, JsValue::Function(_)) {
        let mut out = String::with_capacity(s.len());
        let mut cursor = 0usize;
        while let Some(rel) = s.get(cursor..).and_then(|sub| sub.find(&needle)) {
            rt.budget.tick()?;
            let abs = cursor + rel;
            let prefix = s.get(cursor..abs).unwrap_or("");
            rt.budget.mem().check_available(out.len().saturating_add(prefix.len()))?;
            out.push_str(prefix);
            let cb_args = vec![
                rt.make_string(needle.as_str())?,
                JsValue::Number(byte_to_utf16_idx(s, abs) as f64),
                rt.make_string(s)?,
            ];
            let repl = rt
                .call_value(&replacer, JsValue::Undefined, cb_args)?
                .to_js_string_budgeted(&mut rt.budget)?;
            rt.budget.mem().check_available(out.len().saturating_add(repl.len()))?;
            out.push_str(&repl);
            cursor = abs + needle.len();
            if !replace_all || needle.is_empty() {
                break;
            }
        }
        let tail = s.get(cursor..).unwrap_or("");
        rt.budget.mem().check_available(out.len().saturating_add(tail.len()))?;
        out.push_str(tail);
        return rt.make_string(out);
    }
    let repl_str = replacer.to_js_string_budgeted(&mut rt.budget)?;
    let mut out = String::with_capacity(s.len());
    if needle.is_empty() {
        if replace_all {
            rt.budget.mem().check_available(repl_str.len())?;
            out.push_str(&repl_str);
            for ch in s.chars() {
                rt.budget.tick()?;
                rt.budget.mem().check_available(
                    out.len().saturating_add(ch.len_utf8()).saturating_add(repl_str.len()),
                )?;
                out.push(ch);
                out.push_str(&repl_str);
            }
        } else {
            rt.budget.mem().check_available(repl_str.len().saturating_add(s.len()))?;
            out.push_str(&repl_str);
            out.push_str(s);
        }
        return rt.make_string(out);
    }
    let mut cursor = 0usize;
    while let Some(rel) = s.get(cursor..).and_then(|sub| sub.find(&needle)) {
        rt.budget.tick()?;
        let abs = cursor + rel;
        let prefix = s.get(cursor..abs).unwrap_or("");
        rt.budget.mem().check_available(
            out.len().saturating_add(prefix.len()).saturating_add(repl_str.len()),
        )?;
        out.push_str(prefix);
        out.push_str(&repl_str);
        cursor = abs + needle.len();
        if !replace_all {
            break;
        }
    }
    let tail = s.get(cursor..).unwrap_or("");
    rt.budget.mem().check_available(out.len().saturating_add(tail.len()))?;
    out.push_str(tail);
    rt.make_string(out)
}

fn expand_js_replacement(
    rt: &mut Runtime<'_>,
    tpl: &str,
    caps: &regex::Captures<'_>,
    input: &str,
    start: usize,
    end: usize,
    existing_out_len: usize,
) -> JsResult<String> {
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
                        rt.budget.mem().check_available(
                            existing_out_len
                                .saturating_add(out.len())
                                .saturating_add(m.as_str().len()),
                        )?;
                        out.push_str(m.as_str());
                    }
                    i += 2;
                    continue;
                }
                Some('`') => {
                    let pre = input.get(..start).unwrap_or("");
                    rt.budget.mem().check_available(
                        existing_out_len.saturating_add(out.len()).saturating_add(pre.len()),
                    )?;
                    out.push_str(pre);
                    i += 2;
                    continue;
                }
                Some('\'') => {
                    let post = input.get(end..).unwrap_or("");
                    rt.budget.mem().check_available(
                        existing_out_len.saturating_add(out.len()).saturating_add(post.len()),
                    )?;
                    out.push_str(post);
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
                            rt.budget.mem().check_available(
                                existing_out_len
                                    .saturating_add(out.len())
                                    .saturating_add(m.as_str().len()),
                            )?;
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
    Ok(out)
}
