//! ECMAScript value coercions, number formatting, and equality relations.

use std::rc::Rc;

use crate::value::JsValue;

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

    /// ECMAScript `ToNumber`.
    pub fn to_number(&self) -> f64 {
        match self {
            Self::Undefined => f64::NAN,
            Self::Null => 0.0,
            Self::Bool(true) => 1.0,
            Self::Bool(false) => 0.0,
            Self::Number(n) => *n,
            Self::Date(ms) => *ms,
            Self::String(s) => str_to_number(s.as_str()),
            Self::Array(arr) => {
                let b = arr.borrow();
                if b.elems.is_empty() {
                    0.0
                } else if b.elems.len() == 1 {
                    b.elems.first().map_or(0.0, Self::to_number)
                } else {
                    f64::NAN
                }
            }
            _ => f64::NAN,
        }
    }

    /// ECMAScript `ToString`.
    pub fn to_js_string(&self) -> String {
        match self {
            Self::Undefined => "undefined".to_string(),
            Self::Null => "null".to_string(),
            Self::Bool(true) => "true".to_string(),
            Self::Bool(false) => "false".to_string(),
            Self::Number(n) => format_number(*n),
            Self::String(s) => s.as_str().to_string(),
            Self::Array(arr) => arr
                .borrow()
                .elems
                .iter()
                .map(|v| match v {
                    Self::Undefined | Self::Null => String::new(),
                    other => other.to_js_string(),
                })
                .collect::<Vec<_>>()
                .join(","),
            Self::TypedArray(ta) => {
                let t = ta.borrow();
                (0..t.length)
                    .map(|i| t.get_elem(i).map_or_else(String::new, format_number))
                    .collect::<Vec<_>>()
                    .join(",")
            }
            Self::RegExp(re) => {
                let r = re.borrow();
                format!("/{}/{}", r.pattern, r.flags)
            }
            Self::Date(ms) => {
                if ms.is_nan() {
                    "Invalid Date".to_string()
                } else {
                    format_date_iso(*ms)
                }
            }
            Self::Function(f) => format!("function {}() {{ [native code] }}", f.borrow().name),
            Self::Object(obj) => {
                let o = obj.borrow();
                if let Some(ref cls) = o.class_name {
                    let msg = o.props.get("message").map(Self::to_js_string).unwrap_or_default();
                    let name =
                        o.props.get("name").map(Self::to_js_string).unwrap_or_else(|| cls.clone());
                    if msg.is_empty() {
                        return name;
                    }
                    return format!("{name}: {msg}");
                }
                "[object Object]".to_string()
            }
            Self::ArrayBuffer(_) => "[object ArrayBuffer]".to_string(),
            Self::DataView(_) => "[object DataView]".to_string(),
            Self::Map(_) => "[object Map]".to_string(),
            Self::Set(_) => "[object Set]".to_string(),
        }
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
    let millis = ms.trunc() as i64;
    match chrono::DateTime::from_timestamp_millis(millis) {
        Some(dt) => dt.format("%Y-%m-%dT%H:%M:%S%.3fZ").to_string(),
        None => "Invalid Date".to_string(),
    }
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
