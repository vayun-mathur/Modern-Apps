//! `Math`, `Number`, `Date`, `parseInt`, and `parseFloat` built-ins.

use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use chrono::{Datelike, TimeZone, Timelike, Utc};

use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::{
    format_date_iso, format_number, format_number_radix, to_int32, to_uint32, JsValue,
};

static RNG_STATE: AtomicU64 = AtomicU64::new(0x9E37_79B9_7F4A_7C15);

/// Current wall-clock time in milliseconds since Unix epoch.
pub fn now_ms() -> f64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0.0, |d| d.as_millis() as f64)
}

fn next_random() -> f64 {
    let time_mix =
        SystemTime::now().duration_since(UNIX_EPOCH).map_or(1u64, |d| d.as_nanos() as u64);
    let prev = RNG_STATE.fetch_add(0x9E37_79B9_7F4A_7C15 ^ time_mix, Ordering::Relaxed);
    let mut x = prev ^ (prev >> 12);
    x ^= x << 25;
    x ^= x >> 27;
    let mixed = x.wrapping_mul(0x2545_F491_4F6C_DD1D);
    ((mixed >> 11) as f64) / ((1u64 << 53) as f64)
}

/// Dispatches `Math.<method>`.
pub fn call_math(method: &str, args: &[JsValue]) -> JsResult<JsValue> {
    let a0 = args.first().map_or(f64::NAN, JsValue::to_number);
    let res = match method {
        "floor" => a0.floor(),
        "ceil" => a0.ceil(),
        "round" => {
            if a0.is_nan() || a0.is_infinite() || a0 == 0.0 {
                a0
            } else {
                (a0 + 0.5).floor()
            }
        }
        "trunc" => a0.trunc(),
        "abs" => a0.abs(),
        "sqrt" => a0.sqrt(),
        "log" => a0.ln(),
        "log2" => a0.log2(),
        "log10" => a0.log10(),
        "exp" => a0.exp(),
        "sin" => a0.sin(),
        "cos" => a0.cos(),
        "tan" => a0.tan(),
        "sign" => {
            if a0.is_nan() || a0 == 0.0 {
                a0
            } else if a0 > 0.0 {
                1.0
            } else {
                -1.0
            }
        }
        "pow" => {
            let a1 = args.get(1).map_or(f64::NAN, JsValue::to_number);
            a0.powf(a1)
        }
        "min" => {
            if args.is_empty() {
                f64::INFINITY
            } else {
                let mut best = f64::INFINITY;
                for v in args {
                    let n = v.to_number();
                    if n.is_nan() {
                        best = f64::NAN;
                        break;
                    }
                    if n < best || (n == 0.0 && best == 0.0 && n.is_sign_negative()) {
                        best = n;
                    }
                }
                best
            }
        }
        "max" => {
            if args.is_empty() {
                f64::NEG_INFINITY
            } else {
                let mut best = f64::NEG_INFINITY;
                for v in args {
                    let n = v.to_number();
                    if n.is_nan() {
                        best = f64::NAN;
                        break;
                    }
                    if n > best || (n == 0.0 && best == 0.0 && n.is_sign_positive()) {
                        best = n;
                    }
                }
                best
            }
        }
        "imul" => {
            let x = to_int32(a0);
            let y = to_int32(args.get(1).map_or(0.0, JsValue::to_number));
            f64::from(x.wrapping_mul(y))
        }
        "clz32" => f64::from(to_uint32(a0).leading_zeros()),
        "random" => next_random(),
        _ => return Err(JsError::runtime(format!("TypeError: Math.{method} is not a function"))),
    };
    Ok(JsValue::Number(res))
}

/// Dispatches `Number.<static>` and `Number.prototype.<method>`.
pub fn call_number(
    rt: &Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    match method {
        "isNaN" => {
            Ok(JsValue::Bool(matches!(args.first(), Some(JsValue::Number(n)) if n.is_nan())))
        }
        "isFinite" => {
            Ok(JsValue::Bool(matches!(args.first(), Some(JsValue::Number(n)) if n.is_finite())))
        }
        "isInteger" => Ok(JsValue::Bool(
            matches!(args.first(), Some(JsValue::Number(n)) if n.is_finite() && n.fract() == 0.0),
        )),
        "prototype.valueOf" => Ok(JsValue::Number(this_val.to_number())),
        "prototype.toString" => {
            let n = this_val.to_number();
            let radix = match args.first() {
                None | Some(JsValue::Undefined) => 10u32,
                Some(v) => {
                    let r = v.to_number().trunc();
                    if !(2.0..=36.0).contains(&r) {
                        return Err(JsError::runtime(
                            "RangeError: toString() radix must be between 2 and 36",
                        ));
                    }
                    r as u32
                }
            };
            rt.make_string(format_number_radix(n, radix))
        }
        "prototype.toFixed" => {
            let n = this_val.to_number();
            let digits = match args.first() {
                None | Some(JsValue::Undefined) => 0usize,
                Some(v) => {
                    let d = v.to_number().trunc();
                    if !(0.0..=100.0).contains(&d) {
                        return Err(JsError::runtime(
                            "RangeError: toFixed() digits argument out of range",
                        ));
                    }
                    d as usize
                }
            };
            let s = if n.is_finite() { format!("{n:.digits$}") } else { format_number(n) };
            rt.make_string(s)
        }
        _ => Err(JsError::runtime(format!("TypeError: Number.{method} is not a function"))),
    }
}

/// Global `parseInt(str, radix)`.
pub fn global_parse_int(args: &[JsValue]) -> JsResult<JsValue> {
    let raw = args.first().map_or_else(String::new, JsValue::to_js_string);
    let mut s = raw.trim_start();
    let mut sign = 1.0f64;
    if let Some(rest) = s.strip_prefix('-') {
        sign = -1.0;
        s = rest;
    } else if let Some(rest) = s.strip_prefix('+') {
        s = rest;
    }
    let mut radix = match args.get(1) {
        None | Some(JsValue::Undefined) => 0i32,
        Some(v) => to_int32(v.to_number()),
    };
    let strip_prefix = if radix == 0 {
        radix = 10;
        true
    } else if radix == 16 {
        true
    } else if !(2..=36).contains(&radix) {
        return Ok(JsValue::Number(f64::NAN));
    } else {
        false
    };
    if strip_prefix {
        if let Some(rest) = s.strip_prefix("0x").or_else(|| s.strip_prefix("0X")) {
            radix = 16;
            s = rest;
        }
    }
    let mut acc = 0.0f64;
    let mut saw_digit = false;
    for ch in s.chars() {
        let Some(d) = ch.to_digit(radix as u32) else {
            break;
        };
        acc = acc * f64::from(radix) + f64::from(d);
        saw_digit = true;
    }
    Ok(JsValue::Number(if saw_digit { sign * acc } else { f64::NAN }))
}

/// Global `parseFloat(str)`.
pub fn global_parse_float(args: &[JsValue]) -> JsResult<JsValue> {
    let raw = args.first().map_or_else(String::new, JsValue::to_js_string);
    let s = raw.trim_start();
    if s.starts_with("Infinity") || s.starts_with("+Infinity") {
        return Ok(JsValue::Number(f64::INFINITY));
    }
    if s.starts_with("-Infinity") {
        return Ok(JsValue::Number(f64::NEG_INFINITY));
    }
    let bytes = s.as_bytes();
    let mut end = 0usize;
    if matches!(bytes.first(), Some(b'+' | b'-')) {
        end += 1;
    }
    let mut saw_digit = false;
    while matches!(bytes.get(end), Some(b'0'..=b'9')) {
        saw_digit = true;
        end += 1;
    }
    if bytes.get(end) == Some(&b'.') {
        end += 1;
        while matches!(bytes.get(end), Some(b'0'..=b'9')) {
            saw_digit = true;
            end += 1;
        }
    }
    if !saw_digit {
        return Ok(JsValue::Number(f64::NAN));
    }
    let exp_start = end;
    if matches!(bytes.get(end), Some(b'e' | b'E')) {
        end += 1;
        if matches!(bytes.get(end), Some(b'+' | b'-')) {
            end += 1;
        }
        let exp_digits_start = end;
        while matches!(bytes.get(end), Some(b'0'..=b'9')) {
            end += 1;
        }
        if end == exp_digits_start {
            end = exp_start;
        }
    }
    let prefix = s.get(..end).unwrap_or("");
    Ok(JsValue::Number(prefix.parse::<f64>().unwrap_or(f64::NAN)))
}

/// Constructs `new Date(...)`.
pub fn construct_date(args: &[JsValue]) -> JsResult<JsValue> {
    let ms = match args.len() {
        0 => now_ms(),
        1 => match args.first() {
            Some(JsValue::Date(t)) => *t,
            Some(JsValue::String(s)) => parse_date_string(s.as_str()),
            Some(v) => v.to_number(),
            None => now_ms(),
        },
        _ => date_from_parts(args),
    };
    Ok(JsValue::Date(ms))
}

fn parse_date_string(s: &str) -> f64 {
    let trimmed = s.trim();
    if let Ok(dt) = chrono::DateTime::parse_from_rfc3339(trimmed) {
        return dt.timestamp_millis() as f64;
    }
    if let Ok(dt) = chrono::DateTime::parse_from_rfc2822(trimmed) {
        return dt.timestamp_millis() as f64;
    }
    if let Ok(nd) = chrono::NaiveDate::parse_from_str(trimmed, "%Y-%m-%d") {
        if let Some(ndt) = nd.and_hms_opt(0, 0, 0) {
            return Utc.from_utc_datetime(&ndt).timestamp_millis() as f64;
        }
    }
    if let Ok(ndt) = chrono::NaiveDateTime::parse_from_str(trimmed, "%Y-%m-%d %H:%M:%S") {
        return Utc.from_utc_datetime(&ndt).timestamp_millis() as f64;
    }
    f64::NAN
}

fn date_from_parts(args: &[JsValue]) -> f64 {
    let y = args.first().map_or(0.0, JsValue::to_number);
    let m = args.get(1).map_or(0.0, JsValue::to_number);
    let d = args.get(2).map_or(1.0, JsValue::to_number);
    let h = args.get(3).map_or(0.0, JsValue::to_number);
    let min = args.get(4).map_or(0.0, JsValue::to_number);
    let sec = args.get(5).map_or(0.0, JsValue::to_number);
    let ms = args.get(6).map_or(0.0, JsValue::to_number);
    if !y.is_finite() || !m.is_finite() || !d.is_finite() {
        return f64::NAN;
    }
    let year = if (0.0..=99.0).contains(&y) { 1900 + y as i32 } else { y as i32 };
    let month = (m as i32 + 1).clamp(1, 12) as u32;
    let day = (d as i32).clamp(1, 31) as u32;
    Utc.with_ymd_and_hms(
        year,
        month,
        day,
        (h as i32).clamp(0, 23) as u32,
        (min as i32).clamp(0, 59) as u32,
        (sec as i32).clamp(0, 59) as u32,
    )
    .single()
    .map_or(f64::NAN, |dt| dt.timestamp_millis() as f64 + ms)
}

/// Dispatches `Date.<static>` and `Date.prototype.<method>`.
pub fn call_date(
    rt: &Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    match method {
        "now" => Ok(JsValue::Number(now_ms())),
        "parse" => {
            let s = args.first().map_or_else(String::new, JsValue::to_js_string);
            Ok(JsValue::Number(parse_date_string(&s)))
        }
        "UTC" => Ok(JsValue::Number(date_from_parts(args))),
        _ => {
            let ms = match this_val {
                JsValue::Date(v) => *v,
                _ => return Err(JsError::runtime("TypeError: this is not a Date object")),
            };
            match method {
                "prototype.getTime" | "prototype.valueOf" => Ok(JsValue::Number(ms)),
                "prototype.toISOString" | "prototype.toString" => {
                    if ms.is_nan() {
                        if method == "prototype.toISOString" {
                            return Err(JsError::runtime("RangeError: Invalid time value"));
                        }
                        return rt.make_string("Invalid Date");
                    }
                    rt.make_string(format_date_iso(ms))
                }
                _ => {
                    if !ms.is_finite() {
                        return Ok(JsValue::Number(f64::NAN));
                    }
                    let Some(dt) = chrono::DateTime::from_timestamp_millis(ms.trunc() as i64)
                    else {
                        return Ok(JsValue::Number(f64::NAN));
                    };
                    let val = match method {
                        "prototype.getUTCFullYear" | "prototype.getFullYear" => {
                            f64::from(dt.year())
                        }
                        "prototype.getUTCMonth" => f64::from(dt.month0()),
                        "prototype.getUTCDate" => f64::from(dt.day()),
                        "prototype.getUTCHours" => f64::from(dt.hour()),
                        "prototype.getUTCMinutes" => f64::from(dt.minute()),
                        "prototype.getUTCSeconds" => f64::from(dt.second()),
                        "prototype.getUTCMilliseconds" => f64::from(dt.timestamp_subsec_millis()),
                        _ => {
                            return Err(JsError::runtime(format!(
                                "TypeError: Date.{method} is not a function"
                            )));
                        }
                    };
                    Ok(JsValue::Number(val))
                }
            }
        }
    }
}
