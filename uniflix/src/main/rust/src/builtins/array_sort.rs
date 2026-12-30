//! Stable merge-sort, flattening, and index clamping helpers for `Array.prototype`.

use std::cell::RefCell;
use std::cmp::Ordering;
use std::rc::Rc;

use crate::error::JsResult;
use crate::eval::Runtime;
use crate::value::{JsArray, JsValue};

pub(crate) fn flatten_into(
    rt: &mut Runtime<'_>,
    elems: &[JsValue],
    depth: usize,
    visited: &mut Vec<usize>,
    out: &mut Vec<JsValue>,
) -> JsResult<()> {
    for v in elems {
        rt.budget.tick()?;
        if depth > 0 {
            if let JsValue::Array(sub) = v {
                let ptr = Rc::as_ptr(sub) as usize;
                if !visited.contains(&ptr) {
                    visited.push(ptr);
                    let sub_elems = sub.borrow().elems.clone();
                    let res = flatten_into(rt, &sub_elems, depth - 1, visited, out);
                    let _ = visited.pop();
                    res?;
                    continue;
                }
            }
        }
        rt.budget.mem().check_available(
            64usize.saturating_add(out.len().saturating_add(1).saturating_mul(24)),
        )?;
        out.push(v.clone());
    }
    Ok(())
}

/// Stable merge sort supporting arbitrary JS comparator callbacks with error propagation.
pub(crate) fn array_sort(
    rt: &mut Runtime<'_>,
    arr_rc: &Rc<RefCell<JsArray>>,
    this_val: &JsValue,
    cmp: Option<&JsValue>,
) -> JsResult<JsValue> {
    let mut items = arr_rc.borrow().elems.clone();
    let cmp_fn = cmp.filter(|v| !matches!(v, JsValue::Undefined)).cloned();
    merge_sort(rt, &mut items, cmp_fn.as_ref())?;
    arr_rc.borrow_mut().elems = items;
    Ok(this_val.clone())
}

fn merge_sort(rt: &mut Runtime<'_>, slice: &mut [JsValue], cmp: Option<&JsValue>) -> JsResult<()> {
    rt.budget.tick()?;
    let len = slice.len();
    if len <= 1 {
        return Ok(());
    }
    let mid = len / 2;
    let (left, right) = slice.split_at_mut(mid);
    merge_sort(rt, left, cmp)?;
    merge_sort(rt, right, cmp)?;
    let mut merged = Vec::with_capacity(len);
    let (mut i, mut j) = (0usize, 0usize);
    while i < left.len() && j < right.len() {
        rt.budget.tick()?;
        let a = left.get(i).cloned().unwrap_or(JsValue::Undefined);
        let b = right.get(j).cloned().unwrap_or(JsValue::Undefined);
        let ord = compare_items(rt, &a, &b, cmp)?;
        if ord != Ordering::Greater {
            merged.push(a);
            i += 1;
        } else {
            merged.push(b);
            j += 1;
        }
    }
    for v in left.get(i..).unwrap_or(&[]) {
        merged.push(v.clone());
    }
    for v in right.get(j..).unwrap_or(&[]) {
        merged.push(v.clone());
    }
    for (idx, val) in merged.into_iter().enumerate() {
        if let Some(slot) = slice.get_mut(idx) {
            *slot = val;
        }
    }
    Ok(())
}

fn compare_items(
    rt: &mut Runtime<'_>,
    a: &JsValue,
    b: &JsValue,
    cmp: Option<&JsValue>,
) -> JsResult<Ordering> {
    if matches!(a, JsValue::Undefined) && matches!(b, JsValue::Undefined) {
        return Ok(Ordering::Equal);
    }
    if matches!(a, JsValue::Undefined) {
        return Ok(Ordering::Greater);
    }
    if matches!(b, JsValue::Undefined) {
        return Ok(Ordering::Less);
    }
    if let Some(f) = cmp {
        let res = rt.call_value(f, JsValue::Undefined, vec![a.clone(), b.clone()])?.to_number();
        if res < 0.0 {
            Ok(Ordering::Less)
        } else if res > 0.0 {
            Ok(Ordering::Greater)
        } else {
            Ok(Ordering::Equal)
        }
    } else {
        Ok(a.to_js_string().cmp(&b.to_js_string()))
    }
}

pub(crate) fn resolve_idx(arg: Option<&JsValue>, default: isize, len: usize) -> usize {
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
