//! `Object`, `Function`, `Map`, and `Set` built-in methods.

use std::cell::RefCell;
use std::rc::Rc;

use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::eval_call::enumerable_keys;
use crate::ordered_map::OrderedMap;
use crate::value::{same_value_zero, FnKind, JsFunction, JsMap, JsSet, JsValue};

/// Dispatches `Object.<method>` and `Object.prototype.<method>`.
pub fn call_object_static(
    rt: &mut Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    match method {
        "prototype.hasOwnProperty" => {
            let key = args.first().map_or_else(String::new, JsValue::to_js_string);
            Ok(JsValue::Bool(rt.has_property(this_val, &key)))
        }
        "prototype.toString" => {
            let s = match this_val {
                JsValue::Object(rc) if rc.borrow().class_name.is_none() => {
                    "[object Object]".to_string()
                }
                other => other.to_js_string_budgeted(&mut rt.budget)?,
            };
            rt.make_string(s)
        }
        "hasOwn" => {
            let target = args.first().unwrap_or(&JsValue::Undefined);
            let key = args.get(1).map_or_else(String::new, JsValue::to_js_string);
            Ok(JsValue::Bool(rt.has_property(target, &key)))
        }
        "keys" => {
            let target = args.first().unwrap_or(&JsValue::Undefined);
            let mut out = Vec::new();
            for k in enumerable_keys(rt, target)? {
                out.push(rt.make_string(k)?);
            }
            rt.make_array(out)
        }
        "values" => {
            let target = args.first().unwrap_or(&JsValue::Undefined);
            let mut out = Vec::new();
            for k in enumerable_keys(rt, target)? {
                out.push(rt.get_property(target, &k)?);
            }
            rt.make_array(out)
        }
        "entries" => {
            let target = args.first().unwrap_or(&JsValue::Undefined);
            let mut out = Vec::new();
            for k in enumerable_keys(rt, target)? {
                let v = rt.get_property(target, &k)?;
                let ks = rt.make_string(k)?;
                out.push(rt.make_array(vec![ks, v])?);
            }
            rt.make_array(out)
        }
        "assign" => {
            let target = args.first().cloned().unwrap_or(JsValue::Undefined);
            if target.is_nullish() {
                return Err(JsError::runtime(
                    "TypeError: Cannot convert undefined or null to object",
                ));
            }
            for src in args.get(1..).unwrap_or(&[]) {
                if src.is_nullish() {
                    continue;
                }
                for k in enumerable_keys(rt, src)? {
                    let v = rt.get_property(src, &k)?;
                    rt.set_property(&target, &k, v)?;
                }
            }
            Ok(target)
        }
        "fromEntries" => {
            let iter = args.first().cloned().unwrap_or(JsValue::Undefined);
            let items = rt.collect_iterable(&iter)?;
            let obj = rt.make_object()?;
            for entry in items {
                let pair = rt.collect_iterable(&entry)?;
                let k = pair.first().map_or_else(String::new, JsValue::to_js_string);
                let v = pair.get(1).cloned().unwrap_or(JsValue::Undefined);
                obj.borrow_mut().set(k, v)?;
            }
            Ok(JsValue::Object(obj))
        }
        "create" => {
            let obj = rt.make_object()?;
            if let Some(JsValue::Object(proto)) = args.first() {
                let pairs: Vec<(String, JsValue)> =
                    proto.borrow().props.iter().map(|(k, v)| (k.clone(), v.clone())).collect();
                let mut b = obj.borrow_mut();
                for (k, v) in pairs {
                    b.set(k, v)?;
                }
            }
            Ok(JsValue::Object(obj))
        }
        "freeze" => Ok(args.first().cloned().unwrap_or(JsValue::Undefined)),
        _ => Err(JsError::runtime(format!("TypeError: Object.{method} is not a function"))),
    }
}

/// Dispatches `Function.prototype.call`, `.apply`, and `.bind`.
pub fn call_function_method(
    rt: &mut Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::Function(fn_rc) = this_val else {
        return Err(JsError::runtime(format!(
            "TypeError: Function.prototype.{method} requires a function"
        )));
    };
    match method {
        "call" => {
            let bound_this = args.first().cloned().unwrap_or(JsValue::Undefined);
            let call_args = args.get(1..).map(|s| s.to_vec()).unwrap_or_default();
            rt.call_value(this_val, bound_this, call_args)
        }
        "apply" => {
            let bound_this = args.first().cloned().unwrap_or(JsValue::Undefined);
            let call_args = match args.get(1) {
                None | Some(JsValue::Undefined | JsValue::Null) => Vec::new(),
                Some(arr) => rt.collect_iterable(arr)?,
            };
            rt.call_value(this_val, bound_this, call_args)
        }
        "bind" => {
            let this_arg = args.first().cloned().unwrap_or(JsValue::Undefined);
            let extra_args = args.get(1..).map(|s| s.to_vec()).unwrap_or_default();
            // Flatten nested `bind()` chains (ECMAScript preserves the original bound `this` and
            // prepends earlier bound args) so repeated `.bind()` never creates deep call/drop stacks.
            let (target, final_this, mut merged_args, orig_name, is_async) = {
                let f = fn_rc.borrow();
                match &f.kind {
                    FnKind::Bound { target, this_arg: prev_this, bound_args } => (
                        Rc::clone(target),
                        prev_this.clone(),
                        bound_args.clone(),
                        f.name.clone(),
                        f.is_async,
                    ),
                    _ => (Rc::clone(fn_rc), this_arg, Vec::new(), f.name.clone(), f.is_async),
                }
            };
            let new_args_len = merged_args.len().saturating_add(extra_args.len());
            let cost = 64usize
                .saturating_add(orig_name.len().saturating_add(6))
                .saturating_add(new_args_len.saturating_mul(24));
            rt.budget.mem().try_alloc(cost)?;
            merged_args.extend(extra_args);
            let bound_name = format!("bound {orig_name}");
            let bound_fn = JsFunction {
                name: bound_name,
                kind: FnKind::Bound { target, this_arg: final_this, bound_args: merged_args },
                is_async,
                props: OrderedMap::new(),
            };
            Ok(JsValue::Function(Rc::new(RefCell::new(bound_fn))))
        }
        _ => Err(JsError::runtime(format!(
            "TypeError: Function.prototype.{method} is not a function"
        ))),
    }
}

/// Constructs `new Map([iterable])`.
pub fn construct_map(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let mut map = JsMap::default();
    if let Some(iter) = args.first() {
        if !iter.is_nullish() {
            for entry in rt.collect_iterable(iter)? {
                rt.budget.tick()?;
                let pair = rt.collect_iterable(&entry)?;
                let k = pair.first().cloned().unwrap_or(JsValue::Undefined);
                let v = pair.get(1).cloned().unwrap_or(JsValue::Undefined);
                rt.budget.mem().try_alloc(48)?;
                map_upsert(&mut map, k, v);
            }
        }
    }
    Ok(JsValue::Map(Rc::new(RefCell::new(map))))
}

/// Dispatches `Map.prototype.<method>`.
pub fn call_map_method(
    rt: &mut Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::Map(map_rc) = this_val else {
        return Err(JsError::runtime(format!("TypeError: Map.prototype.{method} requires Map")));
    };
    match method {
        "get" => {
            let key = args.first().unwrap_or(&JsValue::Undefined);
            Ok(map_rc
                .borrow()
                .entries
                .iter()
                .find(|(k, _)| same_value_zero(k, key))
                .map_or(JsValue::Undefined, |(_, v)| v.clone()))
        }
        "set" => {
            let k = args.first().cloned().unwrap_or(JsValue::Undefined);
            let v = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            rt.budget.mem().try_alloc(48)?;
            map_upsert(&mut map_rc.borrow_mut(), k, v);
            Ok(this_val.clone())
        }
        "has" => {
            let key = args.first().unwrap_or(&JsValue::Undefined);
            Ok(JsValue::Bool(map_rc.borrow().entries.iter().any(|(k, _)| same_value_zero(k, key))))
        }
        "delete" => {
            let key = args.first().unwrap_or(&JsValue::Undefined);
            let mut m = map_rc.borrow_mut();
            let before = m.entries.len();
            m.entries.retain(|(k, _)| !same_value_zero(k, key));
            Ok(JsValue::Bool(m.entries.len() < before))
        }
        "clear" => {
            map_rc.borrow_mut().entries.clear();
            Ok(JsValue::Undefined)
        }
        "keys" => {
            let keys: Vec<JsValue> =
                map_rc.borrow().entries.iter().map(|(k, _)| k.clone()).collect();
            rt.make_array(keys)
        }
        "values" => {
            let vals: Vec<JsValue> =
                map_rc.borrow().entries.iter().map(|(_, v)| v.clone()).collect();
            rt.make_array(vals)
        }
        "entries" => {
            let snap = map_rc.borrow().entries.clone();
            let mut out = Vec::with_capacity(snap.len());
            for (k, v) in snap {
                out.push(rt.make_array(vec![k, v])?);
            }
            rt.make_array(out)
        }
        "forEach" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snap = map_rc.borrow().entries.clone();
            for (k, v) in snap {
                let _ = rt.call_value(&cb, this_arg.clone(), vec![v, k, this_val.clone()])?;
            }
            Ok(JsValue::Undefined)
        }
        _ => Err(JsError::runtime(format!("TypeError: Map.prototype.{method} is not a function"))),
    }
}

fn map_upsert(map: &mut JsMap, key: JsValue, val: JsValue) {
    for (k, v) in &mut map.entries {
        if same_value_zero(k, &key) {
            *v = val;
            return;
        }
    }
    map.entries.push((key, val));
}

/// Constructs `new Set([iterable])`.
pub fn construct_set(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let mut set = JsSet::default();
    if let Some(iter) = args.first() {
        if !iter.is_nullish() {
            for v in rt.collect_iterable(iter)? {
                rt.budget.tick()?;
                if !set.values.iter().any(|x| same_value_zero(x, &v)) {
                    rt.budget.mem().try_alloc(24)?;
                    set.values.push(v);
                }
            }
        }
    }
    Ok(JsValue::Set(Rc::new(RefCell::new(set))))
}

/// Dispatches `Set.prototype.<method>`.
pub fn call_set_method(
    rt: &mut Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::Set(set_rc) = this_val else {
        return Err(JsError::runtime(format!("TypeError: Set.prototype.{method} requires Set")));
    };
    match method {
        "add" => {
            let v = args.first().cloned().unwrap_or(JsValue::Undefined);
            let mut s = set_rc.borrow_mut();
            if !s.values.iter().any(|x| same_value_zero(x, &v)) {
                rt.budget.mem().try_alloc(24)?;
                s.values.push(v);
            }
            Ok(this_val.clone())
        }
        "has" => {
            let v = args.first().unwrap_or(&JsValue::Undefined);
            Ok(JsValue::Bool(set_rc.borrow().values.iter().any(|x| same_value_zero(x, v))))
        }
        "delete" => {
            let v = args.first().unwrap_or(&JsValue::Undefined);
            let mut s = set_rc.borrow_mut();
            let before = s.values.len();
            s.values.retain(|x| !same_value_zero(x, v));
            Ok(JsValue::Bool(s.values.len() < before))
        }
        "clear" => {
            set_rc.borrow_mut().values.clear();
            Ok(JsValue::Undefined)
        }
        "values" => rt.make_array(set_rc.borrow().values.clone()),
        "forEach" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snap = set_rc.borrow().values.clone();
            for v in snap {
                let _ =
                    rt.call_value(&cb, this_arg.clone(), vec![v.clone(), v, this_val.clone()])?;
            }
            Ok(JsValue::Undefined)
        }
        _ => Err(JsError::runtime(format!("TypeError: Set.prototype.{method} is not a function"))),
    }
}
