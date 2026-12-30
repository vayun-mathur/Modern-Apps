//! Runtime value types and live-memory-tracked heap objects.

use std::cell::RefCell;
use std::rc::Rc;

use regex::Regex;

use crate::ast::{Param, Stmt};
use crate::budget::MemTracker;
use crate::env::Env;
use crate::error::JsResult;
use crate::ordered_map::OrderedMap;

pub use crate::value_drop::{JsMap, JsSet};
pub use crate::value_ops::{
    abstract_eq, format_date_iso, format_number, format_number_radix, same_value_zero,
    str_to_number, strict_eq, to_int32, to_uint32,
};

/// Live-memory-tracked immutable JS string.
#[derive(Debug)]
pub struct JsString {
    pub(crate) inner: Rc<str>,
    pub(crate) tracker: Option<MemTracker>,
    pub(crate) bytes: usize,
}

impl Clone for JsString {
    fn clone(&self) -> Self {
        Self { inner: Rc::clone(&self.inner), tracker: self.tracker.clone(), bytes: self.bytes }
    }
}

impl JsString {
    /// Creates a tracked string, failing cleanly if adding its bytes exceeds the heap cap.
    pub fn tracked(s: impl Into<String>, tracker: &MemTracker) -> JsResult<Self> {
        let owned = s.into();
        let bytes = owned.len().max(1);
        tracker.try_alloc(bytes)?;
        Ok(Self { inner: Rc::from(owned), tracker: Some(tracker.clone()), bytes })
    }

    /// Creates an untracked small static/internal string.
    pub fn from_static(s: &str) -> Self {
        Self { inner: Rc::from(s), tracker: None, bytes: 0 }
    }

    /// Borrows the UTF-8 string slice.
    pub fn as_str(&self) -> &str {
        &self.inner
    }

    /// Returns JS `.length` (UTF-16 code unit count, O(1) fast-path for ASCII).
    pub fn utf16_len(&self) -> usize {
        if self.inner.is_ascii() {
            self.inner.len()
        } else {
            self.inner.encode_utf16().count()
        }
    }
}

/// Live-memory-tracked backing byte buffer shared by `ArrayBuffer`, `TypedArray`, and `DataView`.
#[derive(Debug)]
pub struct JsBuffer {
    /// Raw bytes.
    pub data: Vec<u8>,
    pub(crate) tracker: Option<MemTracker>,
    pub(crate) tracked_bytes: usize,
}

impl JsBuffer {
    /// Allocates a zeroed buffer of `len` bytes under `tracker`.
    pub fn new_zeroed(len: usize, tracker: &MemTracker) -> JsResult<Self> {
        tracker.try_alloc(len)?;
        Ok(Self { data: vec![0u8; len], tracker: Some(tracker.clone()), tracked_bytes: len })
    }

    /// Wraps an existing byte vector under `tracker`.
    pub fn from_vec(data: Vec<u8>, tracker: &MemTracker) -> JsResult<Self> {
        let len = data.len();
        tracker.try_alloc(len)?;
        Ok(Self { data, tracker: Some(tracker.clone()), tracked_bytes: len })
    }
}

/// Supported `TypedArray` element types.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TypedArrayKind {
    /// `Uint8Array`
    Uint8,
    /// `Int8Array`
    Int8,
    /// `Uint16Array`
    Uint16,
    /// `Int16Array`
    Int16,
    /// `Uint32Array`
    Uint32,
    /// `Int32Array`
    Int32,
}

impl TypedArrayKind {
    /// Element width in bytes.
    pub fn elem_size(self) -> usize {
        match self {
            Self::Uint8 | Self::Int8 => 1,
            Self::Uint16 | Self::Int16 => 2,
            Self::Uint32 | Self::Int32 => 4,
        }
    }

    /// Constructor name for `toString` / `instanceof`.
    pub fn name(self) -> &'static str {
        match self {
            Self::Uint8 => "Uint8Array",
            Self::Int8 => "Int8Array",
            Self::Uint16 => "Uint16Array",
            Self::Int16 => "Int16Array",
            Self::Uint32 => "Uint32Array",
            Self::Int32 => "Int32Array",
        }
    }
}

/// `TypedArray` view over a shared [`JsBuffer`].
#[derive(Debug, Clone)]
pub struct JsTypedArray {
    /// Element type.
    pub kind: TypedArrayKind,
    /// Shared backing buffer.
    pub buffer: Rc<RefCell<JsBuffer>>,
    /// Starting byte offset into `buffer`.
    pub byte_offset: usize,
    /// Number of elements in the view.
    pub length: usize,
}

impl JsTypedArray {
    /// Byte length of this view (`length * elem_size`).
    pub fn byte_length(&self) -> usize {
        self.length.saturating_mul(self.kind.elem_size())
    }

    /// Reads the element at index `idx` as a JS number.
    pub fn get_elem(&self, idx: usize) -> Option<f64> {
        if idx >= self.length {
            return None;
        }
        let buf = self.buffer.borrow();
        let off = self.byte_offset.saturating_add(idx.saturating_mul(self.kind.elem_size()));
        match self.kind {
            TypedArrayKind::Uint8 => buf.data.get(off).map(|&b| f64::from(b)),
            TypedArrayKind::Int8 => buf.data.get(off).map(|&b| f64::from(b as i8)),
            TypedArrayKind::Uint16 => {
                let end = off.checked_add(2)?;
                let arr: [u8; 2] = buf.data.get(off..end)?.try_into().ok()?;
                Some(f64::from(u16::from_ne_bytes(arr)))
            }
            TypedArrayKind::Int16 => {
                let end = off.checked_add(2)?;
                let arr: [u8; 2] = buf.data.get(off..end)?.try_into().ok()?;
                Some(f64::from(i16::from_ne_bytes(arr)))
            }
            TypedArrayKind::Uint32 => {
                let end = off.checked_add(4)?;
                let arr: [u8; 4] = buf.data.get(off..end)?.try_into().ok()?;
                Some(f64::from(u32::from_ne_bytes(arr)))
            }
            TypedArrayKind::Int32 => {
                let end = off.checked_add(4)?;
                let arr: [u8; 4] = buf.data.get(off..end)?.try_into().ok()?;
                Some(f64::from(i32::from_ne_bytes(arr)))
            }
        }
    }

    /// Writes a JS number into index `idx` using ECMAScript wrapping conversion.
    pub fn set_elem(&self, idx: usize, val: f64) {
        if idx >= self.length {
            return;
        }
        let mut buf = self.buffer.borrow_mut();
        let off = self.byte_offset.saturating_add(idx.saturating_mul(self.kind.elem_size()));
        match self.kind {
            TypedArrayKind::Uint8 | TypedArrayKind::Int8 => {
                if let Some(slot) = buf.data.get_mut(off) {
                    *slot = (to_uint32(val) & 0xff) as u8;
                }
            }
            TypedArrayKind::Uint16 | TypedArrayKind::Int16 => {
                let bytes = ((to_uint32(val) & 0xffff) as u16).to_ne_bytes();
                if let Some(dst) = off.checked_add(2).and_then(|end| buf.data.get_mut(off..end)) {
                    dst.copy_from_slice(&bytes);
                }
            }
            TypedArrayKind::Uint32 | TypedArrayKind::Int32 => {
                let bytes = to_uint32(val).to_ne_bytes();
                if let Some(dst) = off.checked_add(4).and_then(|end| buf.data.get_mut(off..end)) {
                    dst.copy_from_slice(&bytes);
                }
            }
        }
    }

    /// Extracts the underlying byte slice (for `Uint8Array`/`Int8Array` host bridge calls).
    pub fn to_raw_bytes(&self) -> Vec<u8> {
        let buf = self.buffer.borrow();
        let end = self.byte_offset.saturating_add(self.byte_length()).min(buf.data.len());
        buf.data.get(self.byte_offset..end).map(|s| s.to_vec()).unwrap_or_default()
    }
}

/// `DataView` over a shared [`JsBuffer`].
#[derive(Debug, Clone)]
pub struct JsDataView {
    /// Shared backing buffer.
    pub buffer: Rc<RefCell<JsBuffer>>,
    /// Starting byte offset.
    pub byte_offset: usize,
    /// View length in bytes.
    pub byte_length: usize,
}

/// Compiled regular expression value.
#[derive(Debug, Clone)]
pub struct JsRegExp {
    /// Original pattern text.
    pub pattern: String,
    /// Flag characters (`g`, `i`, `m`, `s`, `u`, `y`).
    pub flags: String,
    /// Compiled linear-time Rust regex.
    pub regex: Regex,
    /// True when `/g` flag is set.
    pub global: bool,
    /// True when `/i` flag is set.
    pub ignore_case: bool,
    /// True when `/m` flag is set.
    pub multiline: bool,
    /// Stateful match cursor for `/g` and `/y` regexes.
    pub last_index: usize,
}

/// Ordinary JS object with insertion-ordered own properties.
#[derive(Debug)]
pub struct JsObject {
    /// Own properties in insertion order.
    pub props: OrderedMap<String, JsValue>,
    /// Optional built-in class tag (e.g. `"Error"`, `"TypeError"`).
    pub class_name: Option<String>,
    pub(crate) tracker: Option<MemTracker>,
    pub(crate) tracked_bytes: usize,
}

impl JsObject {
    /// Creates an empty tracked object.
    pub fn new(tracker: &MemTracker) -> JsResult<Self> {
        let base = 64;
        tracker.try_alloc(base)?;
        Ok(Self {
            props: OrderedMap::new(),
            class_name: None,
            tracker: Some(tracker.clone()),
            tracked_bytes: base,
        })
    }

    /// Creates an object tagged with a built-in class name (e.g. `"Error"`).
    pub fn with_class(class_name: impl Into<String>, tracker: &MemTracker) -> JsResult<Self> {
        let mut obj = Self::new(tracker)?;
        obj.class_name = Some(class_name.into());
        Ok(obj)
    }

    /// Sets an own property while blocking prototype-pollution keys.
    pub fn set(&mut self, key: String, val: JsValue) -> JsResult<()> {
        if is_proto_pollution_key(&key) {
            return Ok(());
        }
        if !self.props.contains_key(&key) {
            let cost = key.len().saturating_add(32);
            if let Some(ref t) = self.tracker {
                t.try_alloc(cost)?;
                self.tracked_bytes = self.tracked_bytes.saturating_add(cost);
            }
        }
        let _ = self.props.insert(key, val);
        Ok(())
    }
}

/// Returns true for prototype-chain keys blocked from mutating ordinary objects.
pub fn is_proto_pollution_key(key: &str) -> bool {
    matches!(key, "__proto__" | "__defineGetter__" | "__defineSetter__")
}

/// JS array with extra own properties (used by `RegExp.exec` for `.index` / `.input`).
#[derive(Debug)]
pub struct JsArray {
    /// Dense indexed elements.
    pub elems: Vec<JsValue>,
    /// Extra named properties (e.g. `index`, `input`).
    pub props: OrderedMap<String, JsValue>,
    pub(crate) tracker: Option<MemTracker>,
    pub(crate) tracked_bytes: usize,
}

impl JsArray {
    /// Creates an array from an element vector under live memory tracking.
    pub fn from_vec(elems: Vec<JsValue>, tracker: &MemTracker) -> JsResult<Self> {
        let cost = 64usize.saturating_add(elems.len().saturating_mul(24));
        tracker.try_alloc(cost)?;
        Ok(Self {
            elems,
            props: OrderedMap::new(),
            tracker: Some(tracker.clone()),
            tracked_bytes: cost,
        })
    }

    /// Pushes one element while charging the live memory tracker.
    pub fn push(&mut self, val: JsValue) -> JsResult<()> {
        if let Some(ref t) = self.tracker {
            t.try_alloc(24)?;
            self.tracked_bytes = self.tracked_bytes.saturating_add(24);
        }
        self.elems.push(val);
        Ok(())
    }

    /// Resizes the element vector to `new_len` while updating tracked memory accurately.
    pub fn resize_elems(&mut self, new_len: usize) -> JsResult<()> {
        if new_len > self.elems.len() {
            let extra = new_len - self.elems.len();
            let cost = extra.saturating_mul(24);
            if let Some(ref t) = self.tracker {
                t.try_alloc(cost)?;
                self.tracked_bytes = self.tracked_bytes.saturating_add(cost);
            }
        } else if new_len < self.elems.len() {
            let freed = (self.elems.len() - new_len).saturating_mul(24);
            if let Some(ref t) = self.tracker {
                t.free(freed);
                self.tracked_bytes = self.tracked_bytes.saturating_sub(freed);
            }
        }
        self.elems.resize(new_len, JsValue::Undefined);
        Ok(())
    }

    /// Inserts an extra named property on the array while charging tracked memory.
    pub fn set_prop(&mut self, key: String, val: JsValue) -> JsResult<()> {
        if is_proto_pollution_key(&key) {
            return Ok(());
        }
        if !self.props.contains_key(&key) {
            let cost = key.len().saturating_add(32);
            if let Some(ref t) = self.tracker {
                t.try_alloc(cost)?;
                self.tracked_bytes = self.tracked_bytes.saturating_add(cost);
            }
        }
        let _ = self.props.insert(key, val);
        Ok(())
    }

    /// Charges tracked memory for `extra_elems` newly inserted elements (e.g. `unshift`/`splice`).
    pub fn charge_extra_elems(&mut self, extra_elems: usize) -> JsResult<()> {
        let cost = extra_elems.saturating_mul(24);
        if cost > 0 {
            if let Some(ref t) = self.tracker {
                t.try_alloc(cost)?;
                self.tracked_bytes = self.tracked_bytes.saturating_add(cost);
            }
        }
        Ok(())
    }
}

/// Closure body representation for user-defined functions and arrows.
#[derive(Debug, Clone)]
pub enum ClosureBody {
    /// Block statement list (regular functions and block-body arrows).
    Block(Vec<Stmt>),
    /// Concise expression body (expression arrows).
    Expr(Box<crate::ast::Expr>),
}

/// User-defined JavaScript function closure.
#[derive(Debug, Clone)]
pub struct JsClosure {
    /// Formal parameters.
    pub params: Vec<Param>,
    /// Function body.
    pub body: ClosureBody,
    /// Captured lexical environment.
    pub env: Env,
    /// Optional internal name for named function expressions.
    pub self_name: Option<String>,
    /// True for arrow functions (lexical `this`).
    pub is_arrow: bool,
    /// Captured `this` for arrow functions.
    pub bound_this: Option<JsValue>,
}

/// Callable function representation (either JS closure or built-in/host native function).
#[derive(Debug, Clone)]
pub enum FnKind {
    /// User-defined JS function or arrow.
    Closure(JsClosure),
    /// Built-in or host function dispatched by name.
    Native(String),
    /// Bound function created via `Function.prototype.bind`.
    Bound {
        /// Underlying target function.
        target: Rc<RefCell<JsFunction>>,
        /// Bound `this` argument.
        this_arg: JsValue,
        /// Prepended bound arguments.
        bound_args: Vec<JsValue>,
    },
}

/// First-class JS function object (supports own properties like `doLogin._session = c`).
#[derive(Debug, Clone)]
pub struct JsFunction {
    /// Function display name.
    pub name: String,
    /// Implementation kind.
    pub kind: FnKind,
    /// True for `async function` / `async () => ...`.
    pub is_async: bool,
    /// Own properties attached to the function object.
    pub props: OrderedMap<String, JsValue>,
}

impl JsFunction {
    /// Creates a native function value.
    pub fn native(name: impl Into<String>) -> Self {
        let name = name.into();
        Self {
            name: name.clone(),
            kind: FnKind::Native(name),
            is_async: false,
            props: OrderedMap::new(),
        }
    }
}

/// Dynamic JavaScript runtime value.
#[derive(Debug, Clone)]
pub enum JsValue {
    /// `undefined`
    Undefined,
    /// `null`
    Null,
    /// Boolean primitive.
    Bool(bool),
    /// IEEE-754 double-precision number.
    Number(f64),
    /// Tracked string primitive.
    String(JsString),
    /// Ordinary object (including `Error` instances).
    Object(Rc<RefCell<JsObject>>),
    /// Array instance.
    Array(Rc<RefCell<JsArray>>),
    /// Callable function object.
    Function(Rc<RefCell<JsFunction>>),
    /// `TypedArray` view (`Uint8Array`, `Int8Array`, `Uint32Array`, ...).
    TypedArray(Rc<RefCell<JsTypedArray>>),
    /// Raw `ArrayBuffer`.
    ArrayBuffer(Rc<RefCell<JsBuffer>>),
    /// `DataView` over an `ArrayBuffer`.
    DataView(Rc<RefCell<JsDataView>>),
    /// Regular expression instance.
    RegExp(Rc<RefCell<JsRegExp>>),
    /// `Date` instance storing epoch milliseconds (or `NaN`).
    Date(f64),
    /// `Map` instance.
    Map(Rc<RefCell<JsMap>>),
    /// `Set` instance.
    Set(Rc<RefCell<JsSet>>),
}
