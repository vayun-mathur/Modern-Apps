//! `JSON.parse` and `JSON.stringify` with ECMAScript semantics and memory-limit guards.

use std::rc::Rc;

use serde_json::Value as JsonVal;

use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::{format_number, JsValue};

/// `JSON.parse(text[, reviver])`.
pub fn json_parse(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let text = match args.first() {
        Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
        None => "undefined".to_string(),
    };
    let parsed: JsonVal = serde_json::from_str(&text)
        .map_err(|e| JsError::runtime(format!("SyntaxError: JSON.parse: {e}")))?;
    let val = serde_to_js(rt, parsed)?;
    if let Some(reviver) = args.get(1) {
        if matches!(reviver, JsValue::Function(_)) {
            let holder = rt.make_object()?;
            holder.borrow_mut().set(String::new(), val)?;
            let mut visited = Vec::new();
            return revive(rt, reviver, &JsValue::Object(holder), "", 0, &mut visited);
        }
    }
    Ok(val)
}

fn serde_to_js(rt: &mut Runtime<'_>, val: JsonVal) -> JsResult<JsValue> {
    rt.budget.tick()?;
    match val {
        JsonVal::Null => Ok(JsValue::Null),
        JsonVal::Bool(b) => Ok(JsValue::Bool(b)),
        JsonVal::Number(n) => Ok(JsValue::Number(n.as_f64().unwrap_or(0.0))),
        JsonVal::String(s) => rt.make_string(s),
        JsonVal::Array(arr) => {
            rt.budget
                .mem()
                .check_available(64usize.saturating_add(arr.len().saturating_mul(24)))?;
            let mut elems = Vec::with_capacity(arr.len());
            for item in arr {
                elems.push(serde_to_js(rt, item)?);
            }
            rt.make_array(elems)
        }
        JsonVal::Object(map) => {
            let obj = rt.make_object()?;
            {
                let mut b = obj.borrow_mut();
                for (k, v) in map {
                    let jv = serde_to_js(rt, v)?;
                    b.set(k, jv)?;
                }
            }
            Ok(JsValue::Object(obj))
        }
    }
}

fn revive(
    rt: &mut Runtime<'_>,
    reviver: &JsValue,
    holder: &JsValue,
    key: &str,
    depth: usize,
    visited: &mut Vec<usize>,
) -> JsResult<JsValue> {
    rt.budget.tick()?;
    if depth > 128 {
        return Err(JsError::stack_overflow("JSON.parse reviver nesting depth exceeded"));
    }
    let val = rt.get_property(holder, key)?;
    match &val {
        JsValue::Array(arr_rc) => {
            let ptr = Rc::as_ptr(arr_rc) as usize;
            if !visited.contains(&ptr) {
                visited.push(ptr);
                let len = arr_rc.borrow().elems.len();
                for i in 0..len {
                    let k = i.to_string();
                    let new_v = match revive(rt, reviver, &val, &k, depth + 1, visited) {
                        Ok(v) => v,
                        Err(e) => {
                            let _ = visited.pop();
                            return Err(e);
                        }
                    };
                    if matches!(new_v, JsValue::Undefined) {
                        rt.delete_property(&val, &k);
                    } else {
                        rt.set_property(&val, &k, new_v)?;
                    }
                }
                let _ = visited.pop();
            }
        }
        JsValue::Object(obj_rc) => {
            let ptr = Rc::as_ptr(obj_rc) as usize;
            if !visited.contains(&ptr) {
                visited.push(ptr);
                let keys: Vec<String> = obj_rc.borrow().props.keys().cloned().collect();
                for k in keys {
                    let new_v = match revive(rt, reviver, &val, &k, depth + 1, visited) {
                        Ok(v) => v,
                        Err(e) => {
                            let _ = visited.pop();
                            return Err(e);
                        }
                    };
                    if matches!(new_v, JsValue::Undefined) {
                        rt.delete_property(&val, &k);
                    } else {
                        rt.set_property(&val, &k, new_v)?;
                    }
                }
                let _ = visited.pop();
            }
        }
        _ => {}
    }
    let key_js = rt.make_string(key)?;
    rt.call_value(reviver, holder.clone(), vec![key_js, val])
}

/// `JSON.stringify(value[, replacer[, space]])`.
pub fn json_stringify(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let val = args.first().cloned().unwrap_or(JsValue::Undefined);
    let indent = match args.get(2) {
        Some(JsValue::Number(n)) => {
            let count = n.clamp(0.0, 10.0) as usize;
            if count == 0 {
                None
            } else {
                Some(" ".repeat(count))
            }
        }
        Some(JsValue::String(s)) => {
            let slice: String = s.as_str().chars().take(10).collect();
            if slice.is_empty() {
                None
            } else {
                Some(slice)
            }
        }
        _ => None,
    };
    let mut visited: Vec<usize> = Vec::new();
    let mut out = String::new();
    match stringify_value(rt, &val, &indent, 0, &mut visited, &mut out)? {
        true => rt.make_string(out),
        false => Ok(JsValue::Undefined),
    }
}

fn stringify_value(
    rt: &mut Runtime<'_>,
    val: &JsValue,
    indent: &Option<String>,
    depth: usize,
    visited: &mut Vec<usize>,
    out: &mut String,
) -> JsResult<bool> {
    rt.budget.tick()?;
    if depth > 128 {
        return Err(JsError::stack_overflow("JSON.stringify nesting depth exceeded"));
    }
    rt.budget.mem().check_available(out.len())?;
    match val {
        JsValue::Undefined | JsValue::Function(_) => Ok(false),
        JsValue::Null => {
            out.push_str("null");
            Ok(true)
        }
        JsValue::Bool(b) => {
            out.push_str(if *b { "true" } else { "false" });
            Ok(true)
        }
        JsValue::Number(n) => {
            if n.is_finite() {
                out.push_str(&format_number(*n));
            } else {
                out.push_str("null");
            }
            Ok(true)
        }
        JsValue::String(s) => {
            write_json_string(rt, s.as_str(), out)?;
            Ok(true)
        }
        JsValue::Date(ms) => {
            if ms.is_nan() {
                out.push_str("null");
            } else {
                write_json_string(rt, &crate::value::format_date_iso(*ms), out)?;
            }
            Ok(true)
        }
        JsValue::Array(arr_rc) => {
            let ptr = Rc::as_ptr(arr_rc) as usize;
            if visited.contains(&ptr) {
                return Err(JsError::runtime("TypeError: Converting circular structure to JSON"));
            }
            visited.push(ptr);
            let elems = arr_rc.borrow().elems.clone();
            out.push('[');
            for (i, item) in elems.iter().enumerate() {
                rt.budget.tick()?;
                if i > 0 {
                    out.push(',');
                }
                write_indent(indent, depth + 1, out);
                let mark = out.len();
                let written = match stringify_value(rt, item, indent, depth + 1, visited, out) {
                    Ok(b) => b,
                    Err(e) => {
                        let _ = visited.pop();
                        return Err(e);
                    }
                };
                if !written {
                    out.truncate(mark);
                    out.push_str("null");
                }
                rt.budget.mem().check_available(out.len())?;
            }
            if !elems.is_empty() {
                write_indent(indent, depth, out);
            }
            out.push(']');
            let _ = visited.pop();
            Ok(true)
        }
        JsValue::Object(obj_rc) => {
            let ptr = Rc::as_ptr(obj_rc) as usize;
            if visited.contains(&ptr) {
                return Err(JsError::runtime("TypeError: Converting circular structure to JSON"));
            }
            visited.push(ptr);
            let pairs: Vec<(String, JsValue)> =
                obj_rc.borrow().props.iter().map(|(k, v)| (k.clone(), v.clone())).collect();
            out.push('{');
            let mut written = 0usize;
            for (k, v) in pairs {
                rt.budget.tick()?;
                if matches!(v, JsValue::Undefined | JsValue::Function(_)) {
                    continue;
                }
                let mark = out.len();
                if written > 0 {
                    out.push(',');
                }
                write_indent(indent, depth + 1, out);
                write_json_string(rt, &k, out)?;
                out.push(':');
                if indent.is_some() {
                    out.push(' ');
                }
                let ok = match stringify_value(rt, &v, indent, depth + 1, visited, out) {
                    Ok(b) => b,
                    Err(e) => {
                        let _ = visited.pop();
                        return Err(e);
                    }
                };
                if ok {
                    written += 1;
                } else {
                    out.truncate(mark);
                }
                rt.budget.mem().check_available(out.len())?;
            }
            if written > 0 {
                write_indent(indent, depth, out);
            }
            out.push('}');
            let _ = visited.pop();
            Ok(true)
        }
        JsValue::TypedArray(ta_rc) => {
            let len = ta_rc.borrow().length;
            out.push('{');
            for i in 0..len {
                rt.budget.tick()?;
                if i > 0 {
                    out.push(',');
                }
                write_json_string(rt, &i.to_string(), out)?;
                out.push(':');
                let elem = ta_rc.borrow().get_elem(i).unwrap_or(0.0);
                out.push_str(&format_number(elem));
                rt.budget.mem().check_available(out.len())?;
            }
            out.push('}');
            Ok(true)
        }
        JsValue::RegExp(_)
        | JsValue::ArrayBuffer(_)
        | JsValue::DataView(_)
        | JsValue::Map(_)
        | JsValue::Set(_) => {
            out.push_str("{}");
            Ok(true)
        }
    }
}

fn write_indent(indent: &Option<String>, depth: usize, out: &mut String) {
    if let Some(ref pad) = indent {
        out.push('\n');
        for _ in 0..depth {
            out.push_str(pad);
        }
    }
}

fn write_json_string(rt: &mut Runtime<'_>, s: &str, out: &mut String) -> JsResult<()> {
    rt.budget.mem().check_available(out.len().saturating_add(s.len()).saturating_add(2))?;
    out.push('"');
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\u{0008}' => out.push_str("\\b"),
            '\u{000c}' => out.push_str("\\f"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                use std::fmt::Write;
                let _ = write!(out, "\\u{:04x}", c as u32);
            }
            c => out.push(c),
        }
        if out.len() & 1023 == 0 {
            rt.budget.mem().check_available(out.len())?;
        }
    }
    out.push('"');
    rt.budget.mem().check_available(out.len())
}
