//! `Array` static and prototype built-in methods.

use std::rc::Rc;

use crate::builtins::array_sort::{array_sort, flatten_into, resolve_idx};
use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::{same_value_zero, strict_eq, JsValue};

/// `Array.from(iterable[, mapFn[, thisArg]])`.
pub fn array_from(rt: &mut Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let src = args.first().cloned().unwrap_or(JsValue::Undefined);
    let items = if let JsValue::Object(ref obj) = src {
        if let Some(len_val) = obj.borrow().props.get("length").cloned() {
            let raw = len_val.to_number();
            let n = if raw.is_nan() || raw <= 0.0 {
                0usize
            } else if raw.is_infinite() {
                return Err(JsError::memory_limit("JS memory limit exceeded"));
            } else {
                raw.trunc() as usize
            };
            rt.budget.mem().check_available(64usize.saturating_add(n.saturating_mul(24)))?;
            let mut v = Vec::with_capacity(n);
            for i in 0..n {
                rt.budget.tick()?;
                v.push(rt.get_property(&src, &i.to_string())?);
            }
            v
        } else {
            rt.collect_iterable(&src)?
        }
    } else {
        rt.collect_iterable(&src)?
    };
    if let Some(map_fn) = args.get(1) {
        if !matches!(map_fn, JsValue::Undefined) {
            let this_arg = args.get(2).cloned().unwrap_or(JsValue::Undefined);
            let mut mapped = Vec::with_capacity(items.len());
            for (i, item) in items.into_iter().enumerate() {
                let res =
                    rt.call_value(map_fn, this_arg.clone(), vec![item, JsValue::Number(i as f64)])?;
                mapped.push(res);
            }
            return rt.make_array(mapped);
        }
    }
    rt.make_array(items)
}

/// Dispatches `Array.prototype.<method>`.
pub fn call_method(
    rt: &mut Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::Array(arr_rc) = this_val else {
        return Err(JsError::runtime(format!(
            "TypeError: Array.prototype.{method} requires Array"
        )));
    };
    match method {
        "push" => {
            let mut arr = arr_rc.borrow_mut();
            for a in args {
                arr.push(a.clone())?;
            }
            Ok(JsValue::Number(arr.elems.len() as f64))
        }
        "pop" => Ok(arr_rc.borrow_mut().elems.pop().unwrap_or(JsValue::Undefined)),
        "shift" => {
            let mut arr = arr_rc.borrow_mut();
            if arr.elems.is_empty() {
                Ok(JsValue::Undefined)
            } else {
                Ok(arr.elems.remove(0))
            }
        }
        "unshift" => {
            let mut arr = arr_rc.borrow_mut();
            arr.charge_extra_elems(args.len())?;
            for (i, a) in args.iter().enumerate() {
                arr.elems.insert(i, a.clone());
            }
            Ok(JsValue::Number(arr.elems.len() as f64))
        }
        "join" => {
            let sep = match args.first() {
                None | Some(JsValue::Undefined) => ",".to_string(),
                Some(v) => v.to_js_string_budgeted(&mut rt.budget)?,
            };
            let elems = arr_rc.borrow().elems.clone();
            let mut visited = vec![Rc::as_ptr(arr_rc) as usize];
            let mut joined = String::new();
            for (i, v) in elems.iter().enumerate() {
                rt.budget.tick()?;
                if i > 0 {
                    rt.budget.mem().check_available(joined.len().saturating_add(sep.len()))?;
                    joined.push_str(&sep);
                }
                if !matches!(v, JsValue::Undefined | JsValue::Null) {
                    v.write_js_string(&mut joined, &mut visited, Some(&mut rt.budget))?;
                }
            }
            rt.make_string(joined)
        }
        "toString" => call_method(rt, "join", this_val, &[]),
        "slice" => {
            let len = arr_rc.borrow().elems.len();
            let start = resolve_idx(args.first(), 0, len);
            let end = resolve_idx(args.get(1), len as isize, len);
            let slice = if start >= end {
                Vec::new()
            } else {
                arr_rc.borrow().elems.get(start..end).map(|s| s.to_vec()).unwrap_or_default()
            };
            rt.make_array(slice)
        }
        "splice" => {
            if args.is_empty() {
                return rt.make_array(Vec::new());
            }
            let len = arr_rc.borrow().elems.len();
            let start = resolve_idx(args.first(), 0, len);
            let delete_count = match args.get(1) {
                None => len.saturating_sub(start),
                Some(v) => {
                    let n = v.to_number();
                    if n.is_nan() || n <= 0.0 {
                        0
                    } else {
                        (n.trunc() as usize).min(len.saturating_sub(start))
                    }
                }
            };
            let insert: Vec<JsValue> = args.get(2..).map(|s| s.to_vec()).unwrap_or_default();
            let removed: Vec<JsValue> = {
                let mut arr = arr_rc.borrow_mut();
                arr.charge_extra_elems(insert.len().saturating_sub(delete_count))?;
                arr.elems.splice(start..start + delete_count, insert).collect()
            };
            rt.make_array(removed)
        }
        "concat" => {
            let mut out = arr_rc.borrow().elems.clone();
            for a in args {
                rt.budget.tick()?;
                if let JsValue::Array(other) = a {
                    let extra = other.borrow().elems.len();
                    rt.budget.mem().check_available(
                        64usize.saturating_add(out.len().saturating_add(extra).saturating_mul(24)),
                    )?;
                    out.extend(other.borrow().elems.iter().cloned());
                } else {
                    rt.budget.mem().check_available(
                        64usize.saturating_add(out.len().saturating_add(1).saturating_mul(24)),
                    )?;
                    out.push(a.clone());
                }
            }
            rt.make_array(out)
        }
        "indexOf" => {
            let target = args.first().cloned().unwrap_or(JsValue::Undefined);
            let elems = arr_rc.borrow().elems.clone();
            let len = elems.len();
            let from = resolve_idx(args.get(1), 0, len);
            for (i, v) in elems.iter().enumerate().skip(from) {
                if strict_eq(v, &target) {
                    return Ok(JsValue::Number(i as f64));
                }
            }
            Ok(JsValue::Number(-1.0))
        }
        "lastIndexOf" => {
            let target = args.first().cloned().unwrap_or(JsValue::Undefined);
            let elems = arr_rc.borrow().elems.clone();
            if elems.is_empty() {
                return Ok(JsValue::Number(-1.0));
            }
            let from = match args.get(1) {
                None => elems.len() - 1,
                Some(v) => {
                    let n = v.to_number();
                    if n.is_nan() {
                        0
                    } else {
                        let i = n.trunc() as isize;
                        let resolved = if i < 0 { elems.len() as isize + i } else { i };
                        if resolved < 0 {
                            return Ok(JsValue::Number(-1.0));
                        }
                        (resolved as usize).min(elems.len() - 1)
                    }
                }
            };
            for i in (0..=from).rev() {
                if let Some(v) = elems.get(i) {
                    if strict_eq(v, &target) {
                        return Ok(JsValue::Number(i as f64));
                    }
                }
            }
            Ok(JsValue::Number(-1.0))
        }
        "includes" => {
            let target = args.first().cloned().unwrap_or(JsValue::Undefined);
            let elems = arr_rc.borrow().elems.clone();
            let from = resolve_idx(args.get(1), 0, elems.len());
            for v in elems.iter().skip(from) {
                if same_value_zero(v, &target) {
                    return Ok(JsValue::Bool(true));
                }
            }
            Ok(JsValue::Bool(false))
        }
        "reverse" => {
            arr_rc.borrow_mut().elems.reverse();
            Ok(this_val.clone())
        }
        "sort" => array_sort(rt, arr_rc, this_val, args.first()),
        "forEach" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            for (i, item) in snapshot.into_iter().enumerate() {
                let _ = rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item, JsValue::Number(i as f64), this_val.clone()],
                )?;
            }
            Ok(JsValue::Undefined)
        }
        "map" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            let mut out = Vec::with_capacity(snapshot.len());
            for (i, item) in snapshot.into_iter().enumerate() {
                out.push(rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item, JsValue::Number(i as f64), this_val.clone()],
                )?);
            }
            rt.make_array(out)
        }
        "filter" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            let mut out = Vec::new();
            for (i, item) in snapshot.into_iter().enumerate() {
                let keep = rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item.clone(), JsValue::Number(i as f64), this_val.clone()],
                )?;
                if keep.to_boolean() {
                    out.push(item);
                }
            }
            rt.make_array(out)
        }
        "reduce" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            let (mut acc, start) = if let Some(init) = args.get(1) {
                (init.clone(), 0usize)
            } else {
                let first = snapshot.first().cloned().ok_or_else(|| {
                    JsError::runtime("TypeError: Reduce of empty array with no initial value")
                })?;
                (first, 1usize)
            };
            for (i, item) in snapshot.into_iter().enumerate().skip(start) {
                acc = rt.call_value(
                    &cb,
                    JsValue::Undefined,
                    vec![acc, item, JsValue::Number(i as f64), this_val.clone()],
                )?;
            }
            Ok(acc)
        }
        "reduceRight" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            let (mut acc, end) = if let Some(init) = args.get(1) {
                (init.clone(), snapshot.len())
            } else {
                let last = snapshot.last().cloned().ok_or_else(|| {
                    JsError::runtime("TypeError: Reduce of empty array with no initial value")
                })?;
                (last, snapshot.len().saturating_sub(1))
            };
            for i in (0..end).rev() {
                if let Some(item) = snapshot.get(i).cloned() {
                    acc = rt.call_value(
                        &cb,
                        JsValue::Undefined,
                        vec![acc, item, JsValue::Number(i as f64), this_val.clone()],
                    )?;
                }
            }
            Ok(acc)
        }
        "find" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            for (i, item) in snapshot.into_iter().enumerate() {
                let matched = rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item.clone(), JsValue::Number(i as f64), this_val.clone()],
                )?;
                if matched.to_boolean() {
                    return Ok(item);
                }
            }
            Ok(JsValue::Undefined)
        }
        "findIndex" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            for (i, item) in snapshot.into_iter().enumerate() {
                let matched = rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item, JsValue::Number(i as f64), this_val.clone()],
                )?;
                if matched.to_boolean() {
                    return Ok(JsValue::Number(i as f64));
                }
            }
            Ok(JsValue::Number(-1.0))
        }
        "some" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            for (i, item) in snapshot.into_iter().enumerate() {
                let matched = rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item, JsValue::Number(i as f64), this_val.clone()],
                )?;
                if matched.to_boolean() {
                    return Ok(JsValue::Bool(true));
                }
            }
            Ok(JsValue::Bool(false))
        }
        "every" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            for (i, item) in snapshot.into_iter().enumerate() {
                let matched = rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item, JsValue::Number(i as f64), this_val.clone()],
                )?;
                if !matched.to_boolean() {
                    return Ok(JsValue::Bool(false));
                }
            }
            Ok(JsValue::Bool(true))
        }
        "flat" => {
            let depth = match args.first() {
                None | Some(JsValue::Undefined) => 1usize,
                Some(v) => v.to_number().clamp(0.0, 128.0) as usize,
            };
            let elems = arr_rc.borrow().elems.clone();
            let mut visited = vec![Rc::as_ptr(arr_rc) as usize];
            let mut out = Vec::new();
            flatten_into(rt, &elems, depth, &mut visited, &mut out)?;
            rt.make_array(out)
        }
        "flatMap" => {
            let cb = args.first().cloned().unwrap_or(JsValue::Undefined);
            let this_arg = args.get(1).cloned().unwrap_or(JsValue::Undefined);
            let snapshot = arr_rc.borrow().elems.clone();
            let mut out = Vec::new();
            for (i, item) in snapshot.into_iter().enumerate() {
                let mapped = rt.call_value(
                    &cb,
                    this_arg.clone(),
                    vec![item, JsValue::Number(i as f64), this_val.clone()],
                )?;
                if let JsValue::Array(sub) = mapped {
                    let sub_len = sub.borrow().elems.len();
                    rt.budget
                        .mem()
                        .check_available(64usize.saturating_add(
                            out.len().saturating_add(sub_len).saturating_mul(24),
                        ))?;
                    out.extend(sub.borrow().elems.iter().cloned());
                } else {
                    rt.budget.mem().check_available(
                        64usize.saturating_add(out.len().saturating_add(1).saturating_mul(24)),
                    )?;
                    out.push(mapped);
                }
            }
            rt.make_array(out)
        }
        "fill" => {
            let fill_val = args.first().cloned().unwrap_or(JsValue::Undefined);
            let len = arr_rc.borrow().elems.len();
            let start = resolve_idx(args.get(1), 0, len);
            let end = resolve_idx(args.get(2), len as isize, len);
            let mut arr = arr_rc.borrow_mut();
            for i in start..end {
                if let Some(slot) = arr.elems.get_mut(i) {
                    *slot = fill_val.clone();
                }
            }
            Ok(this_val.clone())
        }
        "at" => {
            let elems = &arr_rc.borrow().elems;
            let len = elems.len() as isize;
            let raw = args.first().map_or(0.0, JsValue::to_number).trunc() as isize;
            let idx = if raw < 0 { len + raw } else { raw };
            if idx < 0 || idx >= len {
                Ok(JsValue::Undefined)
            } else {
                Ok(elems.get(idx as usize).cloned().unwrap_or(JsValue::Undefined))
            }
        }
        _ => {
            Err(JsError::runtime(format!("TypeError: Array.prototype.{method} is not a function")))
        }
    }
}
