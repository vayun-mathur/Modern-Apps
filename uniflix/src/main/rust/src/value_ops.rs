//! ECMAScript value coercions, number formatting, and equality relations.

use std::rc::Rc;

use crate::budget::Budget;
use crate::error::JsResult;
use crate::value::JsValue;

/// Hard upper bound for unbudgeted aggregate stringification (guards DAG arrays/TypedArrays).
const MAX_UNBUDGETED_COERCE_BYTES: usize = 8 * 1024 * 1024;
/// Maximum recursion depth for value coercions (`to_number`, `to_js_string`).
const MAX_COERCE_DEPTH: usize = 64;

impl JsValue {
    /// ECMAScript `typeof` result string.
    pub fn typeof_str(&self) -> &'static str {
        match self {
            Self::Undefined => "undefined",
            Self::Bool(_) => "boolean",
            Self::Number(_) => "number",
            Self::String(_) => "string",
            Self::Function(_) => "function",
            Self::Null
            | Self::Object(_)
            | Self::Array(_)
            | Self::TypedArray(_)
            | Self::ArrayBuffer(_)
            | Self::DataView(_)
            | Self::RegExp(_)
            | Self::Date(_)
            | Self::Map(_)
            | Self::Set(_) => "object",
        }
    }

    /// ECMAScript `ToBoolean`.
    pub fn to_boolean(&self) -> bool {
        match self {
            Self::Undefined | Self::Null => false,
            Self::Bool(b) => *b,
            Self::Number(n) => *n != 0.0 && !n.is_nan(),
            Self::String(s) => !s.as_str().is_empty(),
            _ => true,
        }
    }

    /// ECMAScript `ToNumber` (cycle-safe on self-referential single-element arrays).
    pub fn to_number(&self) -> f64 {
        let mut visited = Vec::new();
        self.to_number_inner(&mut visited)
    }

    fn to_number_inner(&self, visited: &mut Vec<usize>) -> f64 {
        match self {
            Self::Undefined => f64::NAN,
            Self::Null => 0.0,
            Self::Bool(true) => 1.0,
            Self::Bool(false) => 0.0,
            Self::Number(n) => *n,
            Self::Date(ms) => *ms,
            Self::String(s) => str_to_number(s.as_str()),
            Self::Array(arr) => {
                let ptr = Rc::as_ptr(arr) as usize;
                if visited.contains(&ptr) || visited.len() >= MAX_COERCE_DEPTH {
                    return 0.0;
                }
                let b = arr.borrow();
                if b.elems.is_empty() {
                    0.0
                } else if b.elems.len() == 1 {
                    visited.push(ptr);
                    let res = b.elems.first().map_or(0.0, |v| v.to_number_inner(visited));
                    let _ = visited.pop();
                    res
                } else {
                    f64::NAN
                }
            }
            _ => f64::NAN,
        }
    }

    /// ECMAScript `ToString` (cycle-safe on cyclic arrays and error objects).
    pub fn to_js_string(&self) -> String {
        if let Self::String(s) = self {
            return s.as_str().to_string();
        }
        let mut out = String::new();
        let mut visited = Vec::new();
        let _ = self.write_js_string(&mut out, &mut visited, None);
        out
    }

    /// Budgeted ECMAScript `ToString`, enforcing both wall-clock deadline and memory cap.
    pub fn to_js_string_budgeted(&self, budget: &mut Budget) -> JsResult<String> {
        if let Self::String(s) = self {
            budget.mem().check_available(s.as_str().len())?;
            return Ok(s.as_str().to_string());
        }
        let mut out = String::new();
        let mut visited = Vec::new();
        self.write_js_string(&mut out, &mut visited, Some(budget))?;
        Ok(out)
    }

    /// Appends the ECMAScript `ToString` representation of `self` into `out` under `budget`.
    pub(crate) fn write_js_string(
        &self,
        out: &mut String,
        visited: &mut Vec<usize>,
        mut budget: Option<&mut Budget>,
    ) -> JsResult<()> {
        if let Some(ref mut b) = budget {
            b.tick()?;
            b.mem().check_available(out.len())?;
        } else if out.len() >= MAX_UNBUDGETED_COERCE_BYTES {
            return Ok(());
        }
        match self {
            Self::Undefined => out.push_str("undefined"),
            Self::Null => out.push_str("null"),
            Self::Bool(true) => out.push_str("true"),
            Self::Bool(false) => out.push_str("false"),
            Self::Number(n) => out.push_str(&format_number(*n)),
            Self::String(s) => {
                if let Some(ref b) = budget {
                    b.mem().check_available(out.len().saturating_add(s.as_str().len()))?;
                }
                out.push_str(s.as_str());
            }
            Self::Array(arr) => {
                let ptr = Rc::as_ptr(arr) as usize;
                if visited.contains(&ptr) || visited.len() >= MAX_COERCE_DEPTH {
                    return Ok(());
                }
                visited.push(ptr);
                let elems = arr.borrow().elems.clone();
                for (i, v) in elems.iter().enumerate() {
                    if i > 0 {
                        out.push(',');
                    }
                    if !matches!(v, Self::Undefined | Self::Null) {
                        v.write_js_string(out, visited, budget.as_deref_mut())?;
                    }
                    if let Some(ref mut b) = budget {
                        b.tick()?;
                        b.mem().check_available(out.len())?;
                    } else if out.len() >= MAX_UNBUDGETED_COERCE_BYTES {
                        break;
                    }
                }
                let _ = visited.pop();
            }
            Self::TypedArray(ta) => {
                let t = ta.borrow();
                for i in 0..t.length {
                    if i > 0 {
                        out.push(',');
                    }
                    if let Some(n) = t.get_elem(i) {
                        out.push_str(&format_number(n));
                    }
                    if let Some(ref mut b) = budget {
                        b.tick()?;
                        b.mem().check_available(out.len())?;
                    } else if out.len() >= MAX_UNBUDGETED_COERCE_BYTES {
                        break;
                    }
                }
            }
            Self::RegExp(re) => {
                let r = re.borrow();
                out.push('/');
                out.push_str(&r.pattern);
                out.push('/');
                out.push_str(&r.flags);
            }
            Self::Date(ms) => {
                if ms.is_nan() {
                    out.push_str("Invalid Date");
                } else {
                    out.push_str(&format_date_iso(*ms));
                }
            }
            Self::Function(f) => {
                out.push_str("function ");
                out.push_str(&f.borrow().name);
                out.push_str("() { [native code] }");
            }
            Self::Object(obj) => {
                let ptr = Rc::as_ptr(obj) as usize;
                let cls_and_props = {
                    let o = obj.borrow();
                    o.class_name.clone().map(|cls| {
                        (cls, o.props.get("name").cloned(), o.props.get("message").cloned())
                    })
                };
                if let Some((cls, name_prop, msg_prop)) = cls_and_props {
                    if visited.contains(&ptr) || visited.len() >= MAX_COERCE_DEPTH {
                        out.push_str(&cls);
                        return Ok(());
                    }
                    visited.push(ptr);
                    let mut name_buf = String::new();
                    if let Some(np) = name_prop {
                        np.write_js_string(&mut name_buf, visited, budget.as_deref_mut())?;
                    } else {
                        name_buf.push_str(&cls);
                    }
                    let mut msg_buf = String::new();
                    if let Some(mp) = msg_prop {
                        mp.write_js_string(&mut msg_buf, visited, budget)?;
                    }
                    let _ = visited.pop();
                    out.push_str(&name_buf);
                    if !msg_buf.is_empty() {
                        out.push_str(": ");
                        out.push_str(&msg_buf);
                    }
                } else {
                    out.push_str("[object Object]");
                }
            }
            Self::ArrayBuffer(_) => out.push_str("[object ArrayBuffer]"),
            Self::DataView(_) => out.push_str("[object DataView]"),
            Self::Map(_) => out.push_str("[object Map]"),
            Self::Set(_) => out.push_str("[object Set]"),
        }
        Ok(())
    }

    /// True if value is `null` or `undefined`.
    pub fn is_nullish(&self) -> bool {
        matches!(self, Self::Undefined | Self::Null)
    }
}

/// Converts a JS string to a number per ECMAScript `StringToNumber`.
pub fn str_to_number(raw: &str) -> f64 {
    let s = raw.trim();
    if s.is_empty() {
        return 0.0;
    }
    if s == "Infinity" || s == "+Infinity" {
        return f64::INFINITY;
    }
    if s == "-Infinity" {
        return f64::NEG_INFINITY;
    }
    if let Some(hex) = s.strip_prefix("0x").or_else(|| s.strip_prefix("0X")) {
        return u64::from_str_radix(hex, 16).map_or(f64::NAN, |v| v as f64);
    }
    if let Some(bin) = s.strip_prefix("0b").or_else(|| s.strip_prefix("0B")) {
        return u64::from_str_radix(bin, 2).map_or(f64::NAN, |v| v as f64);
    }
    if let Some(oct) = s.strip_prefix("0o").or_else(|| s.strip_prefix("0O")) {
        return u64::from_str_radix(oct, 8).map_or(f64::NAN, |v| v as f64);
    }
    s.parse::<f64>().unwrap_or(f64::NAN)
}

/// ECMAScript `ToUint32`.
pub fn to_uint32(n: f64) -> u32 {
    if !n.is_finite() || n == 0.0 {
        return 0;
    }
    let int = n.trunc();
    int.rem_euclid(4_294_967_296.0) as u32
}

/// ECMAScript `ToInt32`.
pub fn to_int32(n: f64) -> i32 {
    to_uint32(n) as i32
}

/// Formats a JS number using base-10 ECMAScript formatting.
pub fn format_number(n: f64) -> String {
    if n.is_nan() {
        return "NaN".to_string();
    }
    if n == 0.0 {
        return "0".to_string();
    }
    if n.is_infinite() {
        return if n.is_sign_negative() { "-Infinity" } else { "Infinity" }.to_string();
    }
    if n.fract() == 0.0 && n.abs() <= 9_007_199_254_740_991.0 {
        return format!("{}", n as i64);
    }
    format!("{n}")
}

/// Formats a JS number in an arbitrary radix `2..=36`.
pub fn format_number_radix(n: f64, radix: u32) -> String {
    if radix == 10 {
        return format_number(n);
    }
    if n.is_nan() {
        return "NaN".to_string();
    }
    if n == 0.0 {
        return "0".to_string();
    }
    if n.is_infinite() {
        return if n.is_sign_negative() { "-Infinity" } else { "Infinity" }.to_string();
    }
    const DIGITS: &[u8; 36] = b"0123456789abcdefghijklmnopqrstuvwxyz";
    let neg = n.is_sign_negative();
    let mut int_part = n.abs().trunc() as u128;
    let mut digits = Vec::new();
    if int_part == 0 {
        digits.push('0');
    } else {
        while int_part > 0 {
            let rem = (int_part % u128::from(radix)) as usize;
            digits.push(DIGITS.get(rem).copied().unwrap_or(b'0') as char);
            int_part /= u128::from(radix);
        }
    }
    if neg {
        digits.push('-');
    }
    digits.into_iter().rev().collect()
}

/// Formats epoch milliseconds as an ISO-8601 UTC timestamp string.
pub fn format_date_iso(ms: f64) -> String {
    crate::builtins::date_util::format_iso_millis(ms)
}

/// ECMAScript `===` strict equality.
pub fn strict_eq(a: &JsValue, b: &JsValue) -> bool {
    match (a, b) {
        (JsValue::Undefined, JsValue::Undefined) | (JsValue::Null, JsValue::Null) => true,
        (JsValue::Bool(x), JsValue::Bool(y)) => x == y,
        (JsValue::Number(x), JsValue::Number(y)) => x == y,
        (JsValue::String(x), JsValue::String(y)) => x.as_str() == y.as_str(),
        (JsValue::Object(x), JsValue::Object(y)) => Rc::ptr_eq(x, y),
        (JsValue::Array(x), JsValue::Array(y)) => Rc::ptr_eq(x, y),
        (JsValue::Function(x), JsValue::Function(y)) => Rc::ptr_eq(x, y),
        (JsValue::TypedArray(x), JsValue::TypedArray(y)) => Rc::ptr_eq(x, y),
        (JsValue::ArrayBuffer(x), JsValue::ArrayBuffer(y)) => Rc::ptr_eq(x, y),
        (JsValue::DataView(x), JsValue::DataView(y)) => Rc::ptr_eq(x, y),
        (JsValue::RegExp(x), JsValue::RegExp(y)) => Rc::ptr_eq(x, y),
        (JsValue::Map(x), JsValue::Map(y)) => Rc::ptr_eq(x, y),
        (JsValue::Set(x), JsValue::Set(y)) => Rc::ptr_eq(x, y),
        (JsValue::Date(x), JsValue::Date(y)) => x == y,
        _ => false,
    }
}

/// ECMAScript `SameValueZero` (used by `Array.includes`, `Map`, `Set`).
pub fn same_value_zero(a: &JsValue, b: &JsValue) -> bool {
    if let (JsValue::Number(x), JsValue::Number(y)) = (a, b) {
        if x.is_nan() && y.is_nan() {
            return true;
        }
    }
    strict_eq(a, b)
}

/// ECMAScript `==` abstract equality.
pub fn abstract_eq(a: &JsValue, b: &JsValue) -> bool {
    match (a, b) {
        (JsValue::Null, JsValue::Undefined) | (JsValue::Undefined, JsValue::Null) => true,
        (JsValue::Number(x), JsValue::String(y)) => *x == str_to_number(y.as_str()),
        (JsValue::String(x), JsValue::Number(y)) => str_to_number(x.as_str()) == *y,
        (JsValue::Bool(x), other) => {
            abstract_eq(&JsValue::Number(if *x { 1.0 } else { 0.0 }), other)
        }
        (other, JsValue::Bool(y)) => {
            abstract_eq(other, &JsValue::Number(if *y { 1.0 } else { 0.0 }))
        }
        _ => strict_eq(a, b),
    }
}
