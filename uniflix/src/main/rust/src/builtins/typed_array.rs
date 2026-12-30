//! `ArrayBuffer`, `TypedArray` (`Uint8Array`, `Int8Array`, `Uint32Array`, ...), and `DataView`.

use std::cell::RefCell;
use std::rc::Rc;

use crate::error::{JsError, JsResult};
use crate::eval::Runtime;
use crate::value::{
    to_int32, to_uint32, JsBuffer, JsDataView, JsTypedArray, JsValue, TypedArrayKind,
};

/// Constructs `new ArrayBuffer(byteLength)`.
pub fn construct_arraybuffer(rt: &Runtime<'_>, args: &[JsValue]) -> JsResult<JsValue> {
    let n = args.first().map_or(0.0, JsValue::to_number);
    if n < 0.0 || !n.is_finite() {
        return Err(JsError::runtime("RangeError: Invalid ArrayBuffer length"));
    }
    let len = n.trunc() as usize;
    let buf = JsBuffer::new_zeroed(len, rt.budget.mem())?;
    Ok(JsValue::ArrayBuffer(Rc::new(RefCell::new(buf))))
}

/// `ArrayBuffer.prototype.slice(begin[, end])`.
pub fn call_arraybuffer_slice(
    rt: &Runtime<'_>,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::ArrayBuffer(buf_rc) = this_val else {
        return Err(JsError::runtime(
            "TypeError: ArrayBuffer.prototype.slice requires ArrayBuffer",
        ));
    };
    let len = buf_rc.borrow().data.len();
    let start = resolve_slice_idx(args.first(), 0, len);
    let end = resolve_slice_idx(args.get(1), len as isize, len);
    let data = if start >= end {
        Vec::new()
    } else {
        buf_rc.borrow().data.get(start..end).map(|s| s.to_vec()).unwrap_or_default()
    };
    let buf = JsBuffer::from_vec(data, rt.budget.mem())?;
    Ok(JsValue::ArrayBuffer(Rc::new(RefCell::new(buf))))
}

/// Constructs `new <Kind>Array(length | array | typedArray | buffer[, byteOffset, length])`.
pub fn construct_typed_array(
    rt: &Runtime<'_>,
    kind: TypedArrayKind,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let elem_size = kind.elem_size();
    match args.first() {
        None | Some(JsValue::Undefined) => {
            let buf = Rc::new(RefCell::new(JsBuffer::new_zeroed(0, rt.budget.mem())?));
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(JsTypedArray {
                kind,
                buffer: buf,
                byte_offset: 0,
                length: 0,
            }))))
        }
        Some(JsValue::ArrayBuffer(buf_rc)) => {
            let buf_len = buf_rc.borrow().data.len();
            let offset = args.get(1).map_or(0usize, |v| v.to_number().max(0.0) as usize);
            if offset > buf_len || offset % elem_size != 0 {
                return Err(JsError::runtime("RangeError: Invalid TypedArray byteOffset"));
            }
            let max_elems = (buf_len - offset) / elem_size;
            let length = match args.get(2) {
                None | Some(JsValue::Undefined) => max_elems,
                Some(v) => {
                    let req = v.to_number().max(0.0) as usize;
                    if req > max_elems {
                        return Err(JsError::runtime("RangeError: Invalid TypedArray length"));
                    }
                    req
                }
            };
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(JsTypedArray {
                kind,
                buffer: Rc::clone(buf_rc),
                byte_offset: offset,
                length,
            }))))
        }
        Some(JsValue::Array(arr_rc)) => {
            let elems = arr_rc.borrow().elems.clone();
            let len = elems.len();
            let byte_len = len.saturating_mul(elem_size);
            let buf = Rc::new(RefCell::new(JsBuffer::new_zeroed(byte_len, rt.budget.mem())?));
            let ta = JsTypedArray { kind, buffer: buf, byte_offset: 0, length: len };
            for (i, v) in elems.iter().enumerate() {
                ta.set_elem(i, v.to_number());
            }
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(ta))))
        }
        Some(JsValue::TypedArray(src_rc)) => {
            let src = src_rc.borrow();
            let len = src.length;
            let byte_len = len.saturating_mul(elem_size);
            let buf = Rc::new(RefCell::new(JsBuffer::new_zeroed(byte_len, rt.budget.mem())?));
            let ta = JsTypedArray { kind, buffer: buf, byte_offset: 0, length: len };
            for i in 0..len {
                ta.set_elem(i, src.get_elem(i).unwrap_or(0.0));
            }
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(ta))))
        }
        Some(v) => {
            let n = v.to_number();
            if n < 0.0 || !n.is_finite() {
                return Err(JsError::runtime("RangeError: Invalid TypedArray length"));
            }
            let len = n.trunc() as usize;
            let byte_len = len.saturating_mul(elem_size);
            let buf = Rc::new(RefCell::new(JsBuffer::new_zeroed(byte_len, rt.budget.mem())?));
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(JsTypedArray {
                kind,
                buffer: buf,
                byte_offset: 0,
                length: len,
            }))))
        }
    }
}

/// Dispatches `TypedArray.prototype.<method>`.
pub fn call_typed_array_method(
    rt: &mut Runtime<'_>,
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::TypedArray(ta_rc) = this_val else {
        return Err(JsError::runtime(format!(
            "TypeError: TypedArray.prototype.{method} requires TypedArray"
        )));
    };
    match method {
        "set" => {
            let offset = args.get(1).map_or(0usize, |v| v.to_number().max(0.0) as usize);
            let src =
                args.first().ok_or_else(|| JsError::runtime("TypeError: set requires source"))?;
            match src {
                JsValue::TypedArray(src_rc) => {
                    // Snapshot values first in case src and dst share the same buffer.
                    let src_vals: Vec<f64> = {
                        let s = src_rc.borrow();
                        (0..s.length).map(|i| s.get_elem(i).unwrap_or(0.0)).collect()
                    };
                    let dst = ta_rc.borrow();
                    if offset.saturating_add(src_vals.len()) > dst.length {
                        return Err(JsError::runtime("RangeError: offset is out of bounds"));
                    }
                    for (i, val) in src_vals.into_iter().enumerate() {
                        dst.set_elem(offset + i, val);
                    }
                }
                JsValue::Array(arr_rc) => {
                    let elems = arr_rc.borrow().elems.clone();
                    let dst = ta_rc.borrow();
                    if offset.saturating_add(elems.len()) > dst.length {
                        return Err(JsError::runtime("RangeError: offset is out of bounds"));
                    }
                    for (i, val) in elems.iter().enumerate() {
                        dst.set_elem(offset + i, val.to_number());
                    }
                }
                _ => return Err(JsError::runtime("TypeError: invalid source for TypedArray.set")),
            }
            Ok(JsValue::Undefined)
        }
        "slice" => {
            let src = ta_rc.borrow();
            let start = resolve_slice_idx(args.first(), 0, src.length);
            let end = resolve_slice_idx(args.get(1), src.length as isize, src.length);
            let new_len = end.saturating_sub(start);
            let byte_len = new_len.saturating_mul(src.kind.elem_size());
            let buf = Rc::new(RefCell::new(JsBuffer::new_zeroed(byte_len, rt.budget.mem())?));
            let dst = JsTypedArray { kind: src.kind, buffer: buf, byte_offset: 0, length: new_len };
            for i in 0..new_len {
                dst.set_elem(i, src.get_elem(start + i).unwrap_or(0.0));
            }
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(dst))))
        }
        "subarray" => {
            let src = ta_rc.borrow();
            let start = resolve_slice_idx(args.first(), 0, src.length);
            let end = resolve_slice_idx(args.get(1), src.length as isize, src.length);
            let new_len = end.saturating_sub(start);
            let new_offset =
                src.byte_offset.saturating_add(start.saturating_mul(src.kind.elem_size()));
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(JsTypedArray {
                kind: src.kind,
                buffer: Rc::clone(&src.buffer),
                byte_offset: new_offset,
                length: new_len,
            }))))
        }
        "fill" => {
            let val = args.first().map_or(0.0, JsValue::to_number);
            let ta = ta_rc.borrow();
            let start = resolve_slice_idx(args.get(1), 0, ta.length);
            let end = resolve_slice_idx(args.get(2), ta.length as isize, ta.length);
            for i in start..end {
                ta.set_elem(i, val);
            }
            Ok(this_val.clone())
        }
        "toString" => {
            let s = this_val.to_js_string_budgeted(&mut rt.budget)?;
            rt.make_string(s)
        }
        _ => Err(JsError::runtime(format!(
            "TypeError: TypedArray.prototype.{method} is not a function"
        ))),
    }
}

/// Constructs `new DataView(buffer[, byteOffset[, byteLength]])`.
pub fn construct_dataview(args: &[JsValue]) -> JsResult<JsValue> {
    let Some(JsValue::ArrayBuffer(buf_rc)) = args.first() else {
        return Err(JsError::runtime("TypeError: DataView first argument must be an ArrayBuffer"));
    };
    let buf_len = buf_rc.borrow().data.len();
    let offset = args.get(1).map_or(0usize, |v| v.to_number().max(0.0) as usize);
    if offset > buf_len {
        return Err(JsError::runtime("RangeError: DataView byteOffset out of bounds"));
    }
    let byte_length = match args.get(2) {
        None | Some(JsValue::Undefined) => buf_len - offset,
        Some(v) => {
            let req = v.to_number().max(0.0) as usize;
            if offset.saturating_add(req) > buf_len {
                return Err(JsError::runtime("RangeError: DataView byteLength out of bounds"));
            }
            req
        }
    };
    Ok(JsValue::DataView(Rc::new(RefCell::new(JsDataView {
        buffer: Rc::clone(buf_rc),
        byte_offset: offset,
        byte_length,
    }))))
}

/// Dispatches `DataView.prototype.<get|set><Type>`.
pub fn call_dataview_method(
    method: &str,
    this_val: &JsValue,
    args: &[JsValue],
) -> JsResult<JsValue> {
    let JsValue::DataView(dv_rc) = this_val else {
        return Err(JsError::runtime(format!(
            "TypeError: DataView.prototype.{method} requires DataView"
        )));
    };
    let dv = dv_rc.borrow();
    let raw_rel = args.first().map_or(0.0, JsValue::to_number);
    if raw_rel.is_nan() || raw_rel < 0.0 || !raw_rel.is_finite() {
        return Err(JsError::runtime("RangeError: DataView OOB"));
    }
    let rel = raw_rel.trunc() as usize;
    let abs = dv
        .byte_offset
        .checked_add(rel)
        .ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
    let check_range = |width: usize| -> JsResult<usize> {
        if rel.checked_add(width).is_none_or(|end| end > dv.byte_length) {
            return Err(JsError::runtime("RangeError: DataView OOB"));
        }
        abs.checked_add(width).ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))
    };
    match method {
        "getUint8" => {
            let _ = check_range(1)?;
            let buf = dv.buffer.borrow();
            let b =
                *buf.data.get(abs).ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
            Ok(JsValue::Number(f64::from(b)))
        }
        "getInt8" => {
            let _ = check_range(1)?;
            let buf = dv.buffer.borrow();
            let b =
                *buf.data.get(abs).ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
            Ok(JsValue::Number(f64::from(b as i8)))
        }
        "setUint8" | "setInt8" => {
            let _ = check_range(1)?;
            let val = (to_uint32(args.get(1).map_or(0.0, JsValue::to_number)) & 0xff) as u8;
            let mut buf = dv.buffer.borrow_mut();
            let slot = buf
                .data
                .get_mut(abs)
                .ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
            *slot = val;
            Ok(JsValue::Undefined)
        }
        "getUint16" | "getInt16" => {
            let end = check_range(2)?;
            let le = args.get(1).is_some_and(JsValue::to_boolean);
            let buf = dv.buffer.borrow();
            let slice = buf
                .data
                .get(abs..end)
                .ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
            let arr: [u8; 2] = slice.try_into().map_err(|_| JsError::runtime("RangeError: OOB"))?;
            let num = if method == "getUint16" {
                f64::from(if le { u16::from_le_bytes(arr) } else { u16::from_be_bytes(arr) })
            } else {
                f64::from(if le { i16::from_le_bytes(arr) } else { i16::from_be_bytes(arr) })
            };
            Ok(JsValue::Number(num))
        }
        "setUint16" | "setInt16" => {
            let end = check_range(2)?;
            let val = (to_uint32(args.get(1).map_or(0.0, JsValue::to_number)) & 0xffff) as u16;
            let le = args.get(2).is_some_and(JsValue::to_boolean);
            let bytes = if le { val.to_le_bytes() } else { val.to_be_bytes() };
            let mut buf = dv.buffer.borrow_mut();
            let dst = buf
                .data
                .get_mut(abs..end)
                .ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
            dst.copy_from_slice(&bytes);
            Ok(JsValue::Undefined)
        }
        "getUint32" | "getInt32" => {
            let end = check_range(4)?;
            let le = args.get(1).is_some_and(JsValue::to_boolean);
            let buf = dv.buffer.borrow();
            let slice = buf
                .data
                .get(abs..end)
                .ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
            let arr: [u8; 4] = slice.try_into().map_err(|_| JsError::runtime("RangeError: OOB"))?;
            let num = if method == "getUint32" {
                f64::from(if le { u32::from_le_bytes(arr) } else { u32::from_be_bytes(arr) })
            } else {
                f64::from(if le { i32::from_le_bytes(arr) } else { i32::from_be_bytes(arr) })
            };
            Ok(JsValue::Number(num))
        }
        "setUint32" | "setInt32" => {
            let end = check_range(4)?;
            let raw = args.get(1).map_or(0.0, JsValue::to_number);
            let le = args.get(2).is_some_and(JsValue::to_boolean);
            let bytes = if method == "setUint32" {
                let v = to_uint32(raw);
                if le {
                    v.to_le_bytes()
                } else {
                    v.to_be_bytes()
                }
            } else {
                let v = to_int32(raw);
                if le {
                    v.to_le_bytes()
                } else {
                    v.to_be_bytes()
                }
            };
            let mut buf = dv.buffer.borrow_mut();
            let dst = buf
                .data
                .get_mut(abs..end)
                .ok_or_else(|| JsError::runtime("RangeError: DataView OOB"))?;
            dst.copy_from_slice(&bytes);
            Ok(JsValue::Undefined)
        }
        _ => Err(JsError::runtime(format!(
            "TypeError: DataView.prototype.{method} is not a function"
        ))),
    }
}

fn resolve_slice_idx(arg: Option<&JsValue>, default: isize, len: usize) -> usize {
    let raw = match arg {
        None | Some(JsValue::Undefined) => default,
        Some(v) => {
            let n = v.to_number();
            if n.is_nan() {
                0
            } else {
                n.trunc() as isize
            }
        }
    };
    let len_i = len as isize;
    let clamped = if raw < 0 { (len_i + raw).max(0) } else { raw.min(len_i) };
    clamped as usize
}
