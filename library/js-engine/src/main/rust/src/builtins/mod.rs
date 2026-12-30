//! Built-in globals, constructors, prototype methods, and host-function dispatch.

pub mod array;
mod array_sort;
pub mod date_util;
pub mod json;
pub mod math_date;
pub mod object;
pub mod regex_uri;
pub mod string;
pub mod typed_array;
pub mod uri;

use std::cell::RefCell;
use std::rc::Rc;

use crate::env;
use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::host::{host_return_to_js, js_to_host_arg};
use crate::value::{JsFunction, JsValue, TypedArrayKind};

/// All `UniFlix` host callback names exposed as global functions.
pub const HOST_BINDINGS: &[&str] = &[
    "__ufetch",
    "__uaesgcm_open",
    "__uaescbc_seal",
    "__urand",
    "__usha256",
    "__uhmac_sha256",
    "__udrm_widevine_keyrequest",
    "__uwv_provide",
    "__uwv_encrypt",
    "__uwv_decrypt",
    "__uwv_sign",
    "__uwv_verify",
    "__uwv_close",
    "__usaveconfig",
];

fn make_native_fn(name: &str) -> JsValue {
    JsValue::Function(Rc::new(RefCell::new(JsFunction::native(name))))
}

fn attach_static(fn_val: &JsValue, prop: &str, val: JsValue) {
    if let JsValue::Function(rc) = fn_val {
        let _ = rc.borrow_mut().props.insert(prop.to_string(), val);
    }
}

fn attach_prototype(
    rt: &Runtime<'_>,
    ctor: &JsValue,
    prefix: &str,
    methods: &[&str],
) -> JsResult<()> {
    let proto = rt.make_object()?;
    {
        let mut p = proto.borrow_mut();
        for &m in methods {
            p.set(m.to_string(), make_native_fn(&format!("{prefix}.{m}")))?;
        }
    }
    attach_static(ctor, "prototype", JsValue::Object(proto));
    Ok(())
}

/// Populates the global scope of `rt` with standard JS globals and `UniFlix` host functions.
pub fn register_globals(rt: &mut Runtime<'_>) -> JsResult<()> {
    let g = Rc::clone(&rt.global);
    env::declare_var(&g, "undefined", JsValue::Undefined);
    env::declare_var(&g, "NaN", JsValue::Number(f64::NAN));
    env::declare_var(&g, "Infinity", JsValue::Number(f64::INFINITY));

    // Global functions
    for name in [
        "parseInt",
        "parseFloat",
        "isNaN",
        "isFinite",
        "encodeURIComponent",
        "decodeURIComponent",
        "encodeURI",
        "decodeURI",
        "escape",
        "unescape",
        "btoa",
        "atob",
    ] {
        env::declare_var(&g, name, make_native_fn(name));
    }

    // Object constructor + static methods + prototype
    let obj_ctor = make_native_fn("Object");
    for m in ["keys", "values", "entries", "assign", "fromEntries", "create", "freeze", "hasOwn"] {
        attach_static(&obj_ctor, m, make_native_fn(&format!("Object.{m}")));
    }
    attach_prototype(rt, &obj_ctor, "Object.prototype", &["hasOwnProperty", "toString"])?;
    env::declare_var(&g, "Object", obj_ctor);

    // Function constructor stub + prototype (dynamic Function("...") eval stays disabled)
    let fn_ctor = make_native_fn("Function");
    attach_prototype(rt, &fn_ctor, "Function.prototype", &["call", "apply", "bind"])?;
    if let JsValue::Function(ref rc) = fn_ctor {
        if let Some(JsValue::Object(ref proto)) = rc.borrow().props.get("prototype") {
            proto
                .borrow_mut()
                .set("toString".to_string(), make_native_fn("Object.prototype.toString"))?;
        }
    }
    env::declare_var(&g, "Function", fn_ctor);

    // Array constructor + static methods + prototype
    let arr_ctor = make_native_fn("Array");
    for m in ["isArray", "from", "of"] {
        attach_static(&arr_ctor, m, make_native_fn(&format!("Array.{m}")));
    }
    attach_prototype(
        rt,
        &arr_ctor,
        "Array.prototype",
        &[
            "push",
            "pop",
            "shift",
            "unshift",
            "slice",
            "splice",
            "concat",
            "join",
            "indexOf",
            "lastIndexOf",
            "includes",
            "reverse",
            "sort",
            "forEach",
            "map",
            "filter",
            "reduce",
            "reduceRight",
            "find",
            "findIndex",
            "some",
            "every",
            "flat",
            "flatMap",
            "fill",
            "at",
            "toString",
        ],
    )?;
    env::declare_var(&g, "Array", arr_ctor);

    // String constructor + static methods + prototype
    let str_ctor = make_native_fn("String");
    attach_static(&str_ctor, "fromCharCode", make_native_fn("String.fromCharCode"));
    attach_static(&str_ctor, "fromCodePoint", make_native_fn("String.fromCodePoint"));
    attach_prototype(
        rt,
        &str_ctor,
        "String.prototype",
        &[
            "charAt",
            "charCodeAt",
            "codePointAt",
            "indexOf",
            "lastIndexOf",
            "includes",
            "startsWith",
            "endsWith",
            "slice",
            "substring",
            "substr",
            "split",
            "replace",
            "replaceAll",
            "match",
            "search",
            "toLowerCase",
            "toUpperCase",
            "trim",
            "trimStart",
            "trimEnd",
            "repeat",
            "padStart",
            "padEnd",
            "concat",
            "at",
            "toString",
            "valueOf",
        ],
    )?;
    env::declare_var(&g, "String", str_ctor);

    // Number constructor + constants & static methods + prototype
    let num_ctor = make_native_fn("Number");
    for m in ["isNaN", "isFinite", "isInteger"] {
        attach_static(&num_ctor, m, make_native_fn(&format!("Number.{m}")));
    }
    attach_static(&num_ctor, "parseInt", make_native_fn("parseInt"));
    attach_static(&num_ctor, "parseFloat", make_native_fn("parseFloat"));
    attach_static(&num_ctor, "MAX_SAFE_INTEGER", JsValue::Number(9_007_199_254_740_991.0));
    attach_static(&num_ctor, "MIN_SAFE_INTEGER", JsValue::Number(-9_007_199_254_740_991.0));
    attach_static(&num_ctor, "MAX_VALUE", JsValue::Number(f64::MAX));
    attach_static(&num_ctor, "MIN_VALUE", JsValue::Number(f64::MIN_POSITIVE));
    attach_static(&num_ctor, "NaN", JsValue::Number(f64::NAN));
    attach_static(&num_ctor, "POSITIVE_INFINITY", JsValue::Number(f64::INFINITY));
    attach_static(&num_ctor, "NEGATIVE_INFINITY", JsValue::Number(f64::NEG_INFINITY));
    attach_prototype(rt, &num_ctor, "Number.prototype", &["toString", "toFixed", "valueOf"])?;
    env::declare_var(&g, "Number", num_ctor);

    // Boolean
    env::declare_var(&g, "Boolean", make_native_fn("Boolean"));

    // Math
    let math = rt.make_object()?;
    {
        let mut m = math.borrow_mut();
        m.set("PI".to_string(), JsValue::Number(std::f64::consts::PI))?;
        m.set("E".to_string(), JsValue::Number(std::f64::consts::E))?;
        m.set("LN2".to_string(), JsValue::Number(std::f64::consts::LN_2))?;
        m.set("LN10".to_string(), JsValue::Number(std::f64::consts::LN_10))?;
        m.set("SQRT2".to_string(), JsValue::Number(std::f64::consts::SQRT_2))?;
        for f in [
            "floor", "ceil", "round", "trunc", "abs", "min", "max", "pow", "sqrt", "log", "log2",
            "log10", "exp", "sin", "cos", "tan", "random", "sign", "imul", "clz32",
        ] {
            m.set(f.to_string(), make_native_fn(&format!("Math.{f}")))?;
        }
    }
    env::declare_var(&g, "Math", JsValue::Object(math));

    // JSON
    let json_obj = rt.make_object()?;
    {
        let mut j = json_obj.borrow_mut();
        j.set("parse".to_string(), make_native_fn("JSON.parse"))?;
        j.set("stringify".to_string(), make_native_fn("JSON.stringify"))?;
    }
    env::declare_var(&g, "JSON", JsValue::Object(json_obj));

    // Date
    let date_ctor = make_native_fn("Date");
    attach_static(&date_ctor, "now", make_native_fn("Date.now"));
    attach_static(&date_ctor, "parse", make_native_fn("Date.parse"));
    attach_static(&date_ctor, "UTC", make_native_fn("Date.UTC"));
    attach_prototype(
        rt,
        &date_ctor,
        "Date.prototype",
        &[
            "getTime",
            "valueOf",
            "getUTCFullYear",
            "getUTCMonth",
            "getUTCDate",
            "getUTCHours",
            "getUTCMinutes",
            "getUTCSeconds",
            "getUTCMilliseconds",
            "getFullYear",
            "toISOString",
            "toString",
        ],
    )?;
    env::declare_var(&g, "Date", date_ctor);

    // RegExp
    let regexp_ctor = make_native_fn("RegExp");
    attach_prototype(rt, &regexp_ctor, "RegExp.prototype", &["test", "exec"])?;
    if let JsValue::Function(ref rc) = regexp_ctor {
        if let Some(JsValue::Object(ref proto)) = rc.borrow().props.get("prototype") {
            proto
                .borrow_mut()
                .set("toString".to_string(), make_native_fn("Object.prototype.toString"))?;
        }
    }
    env::declare_var(&g, "RegExp", regexp_ctor);

    // Errors, TypedArrays, DataView, ArrayBuffer, Map, Set
    for name in [
        "Error",
        "TypeError",
        "RangeError",
        "SyntaxError",
        "ReferenceError",
        "URIError",
        "ArrayBuffer",
        "DataView",
        "Uint8Array",
        "Int8Array",
        "Uint16Array",
        "Int16Array",
        "Uint32Array",
        "Int32Array",
        "Map",
        "Set",
    ] {
        env::declare_var(&g, name, make_native_fn(name));
    }

    // console
    let console = rt.make_object()?;
    {
        let mut c = console.borrow_mut();
        for f in ["log", "warn", "error", "info", "debug"] {
            c.set(f.to_string(), make_native_fn("console.noop"))?;
        }
    }
    env::declare_var(&g, "console", JsValue::Object(console));

    // Host callbacks
    for &name in HOST_BINDINGS {
        env::declare_var(&g, name, make_native_fn(name));
    }

    // globalThis mirror object (lightweight)
    let gt = rt.make_object()?;
    env::declare_var(&g, "globalThis", JsValue::Object(gt));
    Ok(())
}

/// Dispatches a native function or method call.
pub fn call_native(
    rt: &mut Runtime<'_>,
    name: &str,
    this_val: JsValue,
    args: Vec<JsValue>,
) -> JsResult<JsValue> {
    if HOST_BINDINGS.contains(&name) {
        let marshalled: Vec<_> = args.iter().map(js_to_host_arg).collect();
        let ret = match rt.host.as_deref_mut() {
            Some(cb) => cb.call(name, &marshalled)?,
            None => return Err(JsError::runtime(format!("{name}: host bridge unavailable"))),
        };
        return host_return_to_js(ret, rt.budget.mem());
    }
    if name == "console.noop" {
        return Ok(JsValue::Undefined);
    }
    if let Some(m) = name.strip_prefix("String.prototype.") {
        return string::call_method(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("Array.prototype.") {
        return array::call_method(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("Object.") {
        return object::call_object_static(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("Function.prototype.") {
        return object::call_function_method(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("Math.") {
        return math_date::call_math(m, &args);
    }
    if let Some(m) = name.strip_prefix("Number.") {
        return math_date::call_number(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("Date.") {
        return math_date::call_date(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("TypedArray.prototype.") {
        return typed_array::call_typed_array_method(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("DataView.prototype.") {
        return typed_array::call_dataview_method(m, &this_val, &args);
    }
    if name == "ArrayBuffer.prototype.slice" {
        return typed_array::call_arraybuffer_slice(rt, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("RegExp.prototype.") {
        return regex_uri::call_regexp_method(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("Map.prototype.") {
        return object::call_map_method(rt, m, &this_val, &args);
    }
    if let Some(m) = name.strip_prefix("Set.prototype.") {
        return object::call_set_method(rt, m, &this_val, &args);
    }
    match name {
        "String" => {
            let s = match args.first() {
                Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
                None => String::new(),
            };
            rt.make_string(s)
        }
        "String.fromCharCode" => string::from_char_code(rt, &args),
        "String.fromCodePoint" => string::from_code_point(rt, &args),
        "Number" => Ok(JsValue::Number(args.first().map_or(0.0, JsValue::to_number))),
        "Boolean" => Ok(JsValue::Bool(args.first().is_some_and(JsValue::to_boolean))),
        "Array" => construct_native(rt, "Array", args),
        "Array.isArray" => Ok(JsValue::Bool(matches!(args.first(), Some(JsValue::Array(_))))),
        "Array.from" => array::array_from(rt, &args),
        "Array.of" => rt.make_array(args),
        "Object" => construct_native(rt, "Object", args),
        "JSON.parse" => json::json_parse(rt, &args),
        "JSON.stringify" => json::json_stringify(rt, &args),
        "parseInt" => math_date::global_parse_int(&args),
        "parseFloat" => math_date::global_parse_float(&args),
        "isNaN" => Ok(JsValue::Bool(args.first().is_none_or(|v| v.to_number().is_nan()))),
        "isFinite" => Ok(JsValue::Bool(args.first().is_some_and(|v| v.to_number().is_finite()))),
        "encodeURIComponent" => uri::encode_uri_component(rt, &args),
        "decodeURIComponent" => uri::decode_uri_component(rt, &args),
        "encodeURI" => uri::encode_uri(rt, &args),
        "decodeURI" => uri::decode_uri(rt, &args),
        "escape" => uri::js_escape(rt, &args),
        "unescape" => uri::js_unescape(rt, &args),
        "btoa" => uri::js_btoa(rt, &args),
        "atob" => uri::js_atob(rt, &args),
        "Date" => rt.make_string(crate::value::format_date_iso(math_date::now_ms())),
        "RegExp" => construct_native(rt, "RegExp", args),
        "Error" | "TypeError" | "RangeError" | "SyntaxError" | "ReferenceError" | "URIError" => {
            construct_native(rt, name, args)
        }
        _ => Err(JsError::runtime(format!("TypeError: unknown native function '{name}'"))),
    }
}

/// Dispatches `new Builtin(...)` constructor calls.
pub fn construct_native(rt: &mut Runtime<'_>, name: &str, args: Vec<JsValue>) -> JsResult<JsValue> {
    match name {
        "Object" => match args.into_iter().next() {
            Some(v @ (JsValue::Object(_) | JsValue::Array(_) | JsValue::Function(_))) => Ok(v),
            _ => Ok(JsValue::Object(rt.make_object()?)),
        },
        "Array" => {
            if args.len() == 1 {
                if let Some(JsValue::Number(n)) = args.first() {
                    if *n >= 0.0 && n.fract() == 0.0 && *n <= 100_000_000.0 {
                        let len = *n as usize;
                        rt.budget
                            .mem()
                            .check_available(64usize.saturating_add(len.saturating_mul(24)))?;
                        return rt.make_array(vec![JsValue::Undefined; len]);
                    }
                    return Err(JsError::runtime("RangeError: Invalid array length"));
                }
            }
            rt.make_array(args)
        }
        "Error" | "TypeError" | "RangeError" | "SyntaxError" | "ReferenceError" | "URIError" => {
            let msg = match args.first() {
                Some(JsValue::Undefined) | None => String::new(),
                Some(v) => v.to_js_string(),
            };
            rt.make_error_value(name, &msg)
        }
        "Date" => math_date::construct_date(&args),
        "RegExp" => {
            let pat = match args.first() {
                Some(JsValue::RegExp(re)) => re.borrow().pattern.clone(),
                Some(JsValue::Undefined) | None => String::new(),
                Some(v) => v.to_js_string(),
            };
            let flags = match args.get(1) {
                Some(JsValue::Undefined) | None => match args.first() {
                    Some(JsValue::RegExp(re)) => re.borrow().flags.clone(),
                    _ => String::new(),
                },
                Some(v) => v.to_js_string(),
            };
            regex_uri::compile_regexp(&pat, &flags)
        }
        "ArrayBuffer" => typed_array::construct_arraybuffer(rt, &args),
        "DataView" => typed_array::construct_dataview(&args),
        "Uint8Array" => typed_array::construct_typed_array(rt, TypedArrayKind::Uint8, &args),
        "Int8Array" => typed_array::construct_typed_array(rt, TypedArrayKind::Int8, &args),
        "Uint16Array" => typed_array::construct_typed_array(rt, TypedArrayKind::Uint16, &args),
        "Int16Array" => typed_array::construct_typed_array(rt, TypedArrayKind::Int16, &args),
        "Uint32Array" => typed_array::construct_typed_array(rt, TypedArrayKind::Uint32, &args),
        "Int32Array" => typed_array::construct_typed_array(rt, TypedArrayKind::Int32, &args),
        "Map" => object::construct_map(rt, &args),
        "Set" => object::construct_set(rt, &args),
        "String" => {
            let s = match args.first() {
                Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
                None => String::new(),
            };
            rt.make_string(s)
        }
        "Number" => Ok(JsValue::Number(args.first().map_or(0.0, JsValue::to_number))),
        "Boolean" => Ok(JsValue::Bool(args.first().is_some_and(JsValue::to_boolean))),
        _ => Err(JsError::runtime(format!("TypeError: {name} is not a constructor"))),
    }
}
