//! Property access (`get_property`, `set_property`, `has_property`, `delete_property`).

use std::cell::RefCell;
use std::rc::Rc;

use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::{is_proto_pollution_key, JsFunction, JsValue};

impl Runtime<'_> {
    /// Reads property `key` from `obj`, resolving built-in prototype methods and accessors.
    pub fn get_property(&self, obj: &JsValue, key: &str) -> JsResult<JsValue> {
        match obj {
            JsValue::Undefined | JsValue::Null => Err(JsError::runtime(format!(
                "TypeError: Cannot read properties of {} (reading '{key}')",
                obj.to_js_string()
            ))),
            JsValue::Object(rc) => {
                if let Some(v) = rc.borrow().props.get(key) {
                    return Ok(v.clone());
                }
                if key == "hasOwnProperty" {
                    return Ok(native_method("Object.prototype.hasOwnProperty"));
                }
                if key == "toString" {
                    return Ok(native_method("Object.prototype.toString"));
                }
                Ok(JsValue::Undefined)
            }
            JsValue::Array(rc) => {
                if key == "length" {
                    return Ok(JsValue::Number(rc.borrow().elems.len() as f64));
                }
                if let Ok(idx) = key.parse::<usize>() {
                    return Ok(rc.borrow().elems.get(idx).cloned().unwrap_or(JsValue::Undefined));
                }
                if let Some(v) = rc.borrow().props.get(key) {
                    return Ok(v.clone());
                }
                Ok(array_method(key))
            }
            JsValue::String(s) => {
                if key == "length" {
                    return Ok(JsValue::Number(s.utf16_len() as f64));
                }
                if let Ok(idx) = key.parse::<usize>() {
                    return match crate::builtins::string::utf16_char_at(s.as_str(), idx) {
                        Some(ch_str) => self.make_string(ch_str),
                        None => Ok(JsValue::Undefined),
                    };
                }
                Ok(string_method(key))
            }
            JsValue::Number(_) => Ok(number_method(key)),
            JsValue::Bool(_) => Ok(if key == "toString" {
                native_method("Object.prototype.toString")
            } else {
                JsValue::Undefined
            }),
            JsValue::Function(rc) => {
                let f = rc.borrow();
                if let Some(v) = f.props.get(key) {
                    return Ok(v.clone());
                }
                match key {
                    "name" => self.make_string(f.name.as_str()),
                    "length" => {
                        let len = match &f.kind {
                            crate::value::FnKind::Closure(c) => c.params.len() as f64,
                            _ => 0.0,
                        };
                        Ok(JsValue::Number(len))
                    }
                    "constructor" => {
                        let ctor_name = if f.is_async { "AsyncFunction" } else { "Function" };
                        let ctor_obj = self.make_object()?;
                        ctor_obj
                            .borrow_mut()
                            .set("name".to_string(), self.make_string(ctor_name)?)?;
                        Ok(JsValue::Object(ctor_obj))
                    }
                    "call" => Ok(native_method("Function.prototype.call")),
                    "apply" => Ok(native_method("Function.prototype.apply")),
                    "bind" => Ok(native_method("Function.prototype.bind")),
                    "toString" => Ok(native_method("Object.prototype.toString")),
                    _ => Ok(JsValue::Undefined),
                }
            }
            JsValue::TypedArray(rc) => {
                let ta = rc.borrow();
                if key == "length" {
                    return Ok(JsValue::Number(ta.length as f64));
                }
                if key == "byteLength" {
                    return Ok(JsValue::Number(ta.byte_length() as f64));
                }
                if key == "byteOffset" {
                    return Ok(JsValue::Number(ta.byte_offset as f64));
                }
                if key == "buffer" {
                    return Ok(JsValue::ArrayBuffer(Rc::clone(&ta.buffer)));
                }
                if let Ok(idx) = key.parse::<usize>() {
                    return Ok(ta.get_elem(idx).map_or(JsValue::Undefined, JsValue::Number));
                }
                Ok(typed_array_method(key))
            }
            JsValue::ArrayBuffer(rc) => {
                if key == "byteLength" {
                    return Ok(JsValue::Number(rc.borrow().data.len() as f64));
                }
                if key == "slice" {
                    return Ok(native_method("ArrayBuffer.prototype.slice"));
                }
                Ok(JsValue::Undefined)
            }
            JsValue::DataView(rc) => {
                let dv = rc.borrow();
                match key {
                    "byteLength" => Ok(JsValue::Number(dv.byte_length as f64)),
                    "byteOffset" => Ok(JsValue::Number(dv.byte_offset as f64)),
                    "buffer" => Ok(JsValue::ArrayBuffer(Rc::clone(&dv.buffer))),
                    _ => Ok(dataview_method(key)),
                }
            }
            JsValue::RegExp(rc) => {
                let re = rc.borrow();
                match key {
                    "source" => self.make_string(re.pattern.as_str()),
                    "flags" => self.make_string(re.flags.as_str()),
                    "global" => Ok(JsValue::Bool(re.global)),
                    "ignoreCase" => Ok(JsValue::Bool(re.ignore_case)),
                    "multiline" => Ok(JsValue::Bool(re.multiline)),
                    "lastIndex" => Ok(JsValue::Number(re.last_index as f64)),
                    "test" => Ok(native_method("RegExp.prototype.test")),
                    "exec" => Ok(native_method("RegExp.prototype.exec")),
                    "toString" => Ok(native_method("Object.prototype.toString")),
                    _ => Ok(JsValue::Undefined),
                }
            }
            JsValue::Date(_) => Ok(date_method(key)),
            JsValue::Map(rc) => {
                if key == "size" {
                    return Ok(JsValue::Number(rc.borrow().entries.len() as f64));
                }
                Ok(map_method(key))
            }
            JsValue::Set(rc) => {
                if key == "size" {
                    return Ok(JsValue::Number(rc.borrow().values.len() as f64));
                }
                Ok(set_method(key))
            }
        }
    }

    /// Writes property `key = val` on `obj` (guarding against prototype pollution and memory caps).
    pub fn set_property(&self, obj: &JsValue, key: &str, val: JsValue) -> JsResult<()> {
        if is_proto_pollution_key(key) {
            return Ok(());
        }
        match obj {
            JsValue::Undefined | JsValue::Null => Err(JsError::runtime(format!(
                "TypeError: Cannot set properties of {} (setting '{key}')",
                obj.to_js_string()
            ))),
            JsValue::Object(rc) => rc.borrow_mut().set(key.to_string(), val),
            JsValue::Array(rc) => {
                let mut arr = rc.borrow_mut();
                if key == "length" {
                    let new_len = crate::value::to_uint32(val.to_number()) as usize;
                    arr.resize_elems(new_len)?;
                    return Ok(());
                }
                if let Some(idx) = key.parse::<u32>().ok().filter(|&i| i < u32::MAX) {
                    let idx = idx as usize;
                    if idx >= arr.elems.len() {
                        let new_len = idx
                            .checked_add(1)
                            .ok_or_else(|| JsError::memory_limit("JS memory limit exceeded"))?;
                        arr.resize_elems(new_len)?;
                    }
                    if let Some(slot) = arr.elems.get_mut(idx) {
                        *slot = val;
                    }
                } else {
                    arr.set_prop(key.to_string(), val)?;
                }
                Ok(())
            }
            JsValue::Function(rc) => {
                let mut f = rc.borrow_mut();
                if !f.props.contains_key(key) {
                    self.budget.mem().try_alloc(key.len().saturating_add(32))?;
                }
                let _ = f.props.insert(key.to_string(), val);
                Ok(())
            }
            JsValue::TypedArray(rc) => {
                if let Ok(idx) = key.parse::<usize>() {
                    rc.borrow().set_elem(idx, val.to_number());
                }
                Ok(())
            }
            JsValue::RegExp(rc) => {
                if key == "lastIndex" {
                    rc.borrow_mut().last_index = val.to_number().max(0.0) as usize;
                }
                Ok(())
            }
            _ => Ok(()),
        }
    }

    /// Returns true when `key in obj` holds.
    pub fn has_property(&self, obj: &JsValue, key: &str) -> bool {
        match obj {
            JsValue::Object(rc) => rc.borrow().props.contains_key(key),
            JsValue::Array(rc) => {
                let a = rc.borrow();
                if key == "length" || a.props.contains_key(key) {
                    return true;
                }
                key.parse::<usize>().is_ok_and(|i| i < a.elems.len())
            }
            JsValue::Function(rc) => rc.borrow().props.contains_key(key),
            JsValue::TypedArray(rc) => {
                key == "length" || key.parse::<usize>().is_ok_and(|i| i < rc.borrow().length)
            }
            _ => false,
        }
    }

    /// Deletes own property `key` from `obj`.
    pub fn delete_property(&self, obj: &JsValue, key: &str) {
        match obj {
            JsValue::Object(rc) => {
                let _ = rc.borrow_mut().props.shift_remove(key);
            }
            JsValue::Array(rc) => {
                let mut a = rc.borrow_mut();
                if let Ok(idx) = key.parse::<usize>() {
                    if let Some(slot) = a.elems.get_mut(idx) {
                        *slot = JsValue::Undefined;
                    }
                } else {
                    let _ = a.props.shift_remove(key);
                }
            }
            JsValue::Function(rc) => {
                let _ = rc.borrow_mut().props.shift_remove(key);
            }
            _ => {}
        }
    }
}

fn native_method(name: &str) -> JsValue {
    JsValue::Function(Rc::new(RefCell::new(JsFunction::native(name))))
}

fn string_method(key: &str) -> JsValue {
    match key {
        "charAt" | "charCodeAt" | "codePointAt" | "indexOf" | "lastIndexOf" | "includes"
        | "startsWith" | "endsWith" | "slice" | "substring" | "substr" | "split" | "replace"
        | "replaceAll" | "match" | "search" | "toLowerCase" | "toUpperCase" | "trim"
        | "trimStart" | "trimEnd" | "repeat" | "padStart" | "padEnd" | "concat" | "at"
        | "toString" | "valueOf" => native_method(&format!("String.prototype.{key}")),
        _ => JsValue::Undefined,
    }
}

fn array_method(key: &str) -> JsValue {
    match key {
        "push" | "pop" | "shift" | "unshift" | "slice" | "splice" | "concat" | "join"
        | "indexOf" | "lastIndexOf" | "includes" | "reverse" | "sort" | "forEach" | "map"
        | "filter" | "reduce" | "reduceRight" | "find" | "findIndex" | "some" | "every"
        | "flat" | "flatMap" | "fill" | "at" | "toString" => {
            native_method(&format!("Array.prototype.{key}"))
        }
        _ => JsValue::Undefined,
    }
}

fn number_method(key: &str) -> JsValue {
    match key {
        "toString" | "toFixed" | "valueOf" => native_method(&format!("Number.prototype.{key}")),
        _ => JsValue::Undefined,
    }
}

fn typed_array_method(key: &str) -> JsValue {
    match key {
        "set" | "slice" | "subarray" | "fill" | "toString" => {
            native_method(&format!("TypedArray.prototype.{key}"))
        }
        _ => JsValue::Undefined,
    }
}

fn dataview_method(key: &str) -> JsValue {
    match key {
        "getUint8" | "setUint8" | "getInt8" | "setInt8" | "getUint16" | "setUint16"
        | "getInt16" | "setInt16" | "getUint32" | "setUint32" | "getInt32" | "setInt32" => {
            native_method(&format!("DataView.prototype.{key}"))
        }
        _ => JsValue::Undefined,
    }
}

fn date_method(key: &str) -> JsValue {
    match key {
        "getTime" | "valueOf" | "getUTCFullYear" | "getUTCMonth" | "getUTCDate" | "getUTCHours"
        | "getUTCMinutes" | "getUTCSeconds" | "getUTCMilliseconds" | "getFullYear"
        | "toISOString" | "toString" => native_method(&format!("Date.prototype.{key}")),
        _ => JsValue::Undefined,
    }
}

fn map_method(key: &str) -> JsValue {
    match key {
        "get" | "set" | "has" | "delete" | "clear" | "keys" | "values" | "entries" | "forEach" => {
            native_method(&format!("Map.prototype.{key}"))
        }
        _ => JsValue::Undefined,
    }
}

fn set_method(key: &str) -> JsValue {
    match key {
        "add" | "has" | "delete" | "clear" | "values" | "forEach" => {
            native_method(&format!("Set.prototype.{key}"))
        }
        _ => JsValue::Undefined,
    }
}
