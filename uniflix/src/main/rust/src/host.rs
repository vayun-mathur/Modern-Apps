//! Host callback interface and binary argument/result framing for JNI crossings.

use crate::error::{JsError, JsResult};
use crate::value::{JsBuffer, JsString, JsTypedArray, JsValue, TypedArrayKind};
use std::cell::RefCell;
use std::rc::Rc;

use crate::budget::MemTracker;

/// Typed argument marshalled from JS to a host binding (`__ufetch`, `__usha256`, ...).
#[derive(Debug, Clone)]
pub enum HostArg {
    /// `null` or `undefined`.
    Null,
    /// Boolean argument.
    Bool(bool),
    /// Numeric argument.
    Number(f64),
    /// UTF-8 string argument.
    Str(String),
    /// Raw byte buffer (from `Uint8Array` or `Int8Array`).
    Bytes(Vec<u8>),
}

/// Typed result returned from a host binding back to JS.
#[derive(Debug, Clone)]
pub enum HostReturn {
    /// `null` / `undefined`.
    Null,
    /// Boolean result.
    Bool(bool),
    /// Numeric result.
    Number(f64),
    /// UTF-8 string result.
    Str(String),
    /// Raw bytes returned to JS as a `Uint8Array`.
    Bytes(Vec<u8>),
}

/// Callback implemented by the embedding host (Kotlin JNI bridge or Rust unit-test mock).
pub trait HostCallback {
    /// Invokes host binding `name` with marshalled `args`.
    fn call(&mut self, name: &str, args: &[HostArg]) -> JsResult<HostReturn>;
}

/// Converts a JS runtime value into a marshalled [`HostArg`].
pub fn js_to_host_arg(val: &JsValue) -> HostArg {
    match val {
        JsValue::Undefined | JsValue::Null => HostArg::Null,
        JsValue::Bool(b) => HostArg::Bool(*b),
        JsValue::Number(n) => HostArg::Number(*n),
        JsValue::String(s) => HostArg::Str(s.as_str().to_string()),
        JsValue::TypedArray(ta) => HostArg::Bytes(ta.borrow().to_raw_bytes()),
        JsValue::ArrayBuffer(buf) => HostArg::Bytes(buf.borrow().data.clone()),
        other => HostArg::Str(other.to_js_string()),
    }
}

/// Converts a [`HostReturn`] back into a tracked [`JsValue`].
pub fn host_return_to_js(ret: HostReturn, mem: &MemTracker) -> JsResult<JsValue> {
    match ret {
        HostReturn::Null => Ok(JsValue::Null),
        HostReturn::Bool(b) => Ok(JsValue::Bool(b)),
        HostReturn::Number(n) => Ok(JsValue::Number(n)),
        HostReturn::Str(s) => Ok(JsValue::String(JsString::tracked(s, mem)?)),
        HostReturn::Bytes(bytes) => {
            let len = bytes.len();
            let buf = Rc::new(RefCell::new(JsBuffer::from_vec(bytes, mem)?));
            Ok(JsValue::TypedArray(Rc::new(RefCell::new(JsTypedArray {
                kind: TypedArrayKind::Uint8,
                buffer: buf,
                byte_offset: 0,
                length: len,
            }))))
        }
    }
}

/// Encodes `args` into the flat big-endian binary frame expected by Kotlin `JsHostCallback.invoke`.
pub fn encode_args_frame(args: &[HostArg]) -> Vec<u8> {
    let mut out = Vec::new();
    out.extend_from_slice(&(args.len() as u32).to_be_bytes());
    for arg in args {
        match arg {
            HostArg::Null => out.push(0),
            HostArg::Bool(b) => {
                out.push(1);
                out.push(u8::from(*b));
            }
            HostArg::Number(n) => {
                out.push(2);
                out.extend_from_slice(&n.to_be_bytes());
            }
            HostArg::Str(s) => {
                out.push(3);
                let b = s.as_bytes();
                out.extend_from_slice(&(b.len() as u32).to_be_bytes());
                out.extend_from_slice(b);
            }
            HostArg::Bytes(b) => {
                out.push(4);
                out.extend_from_slice(&(b.len() as u32).to_be_bytes());
                out.extend_from_slice(b);
            }
        }
    }
    out
}

/// Decodes the tagged binary return frame produced by Kotlin `JsHostCallback.invoke`.
pub fn decode_return_frame(bytes: &[u8]) -> JsResult<HostReturn> {
    let Some(&tag) = bytes.first() else {
        return Ok(HostReturn::Null);
    };
    let payload = bytes.get(1..).unwrap_or(&[]);
    match tag {
        0 => Ok(HostReturn::Null),
        1 => Ok(HostReturn::Bool(payload.first().copied().unwrap_or(0) != 0)),
        2 => {
            let arr: [u8; 8] = payload
                .get(0..8)
                .and_then(|s| s.try_into().ok())
                .ok_or_else(|| JsError::runtime("malformed host number frame"))?;
            Ok(HostReturn::Number(f64::from_be_bytes(arr)))
        }
        3 => {
            let text = String::from_utf8_lossy(payload).into_owned();
            Ok(HostReturn::Str(text))
        }
        4 => Ok(HostReturn::Bytes(payload.to_vec())),
        5 => Err(JsError::runtime(String::from_utf8_lossy(payload).into_owned())),
        6 => Err(JsError::cancelled(String::from_utf8_lossy(payload).into_owned())),
        7 => Err(JsError::timeout(String::from_utf8_lossy(payload).into_owned())),
        _ => Err(JsError::runtime(format!("unknown host return tag {tag}"))),
    }
}
