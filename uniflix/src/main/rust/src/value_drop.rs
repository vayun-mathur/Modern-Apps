//! Iterative `Drop` implementations and ordered `Map`/`Set` storage for runtime values.

use std::rc::Rc;

use crate::value::{JsArray, JsBuffer, JsObject, JsString, JsValue};

impl Drop for JsString {
    fn drop(&mut self) {
        if Rc::strong_count(&self.inner) == 1 {
            if let Some(ref t) = self.tracker {
                t.free(self.bytes);
            }
        }
    }
}

impl Drop for JsBuffer {
    fn drop(&mut self) {
        if let Some(ref t) = self.tracker {
            t.free(self.tracked_bytes);
        }
    }
}

impl Drop for JsObject {
    fn drop(&mut self) {
        if !self.props.is_empty() {
            drop_values_iteratively(self.props.take_values());
        }
        if let Some(ref t) = self.tracker {
            t.free(self.tracked_bytes);
        }
    }
}

impl Drop for JsArray {
    fn drop(&mut self) {
        if !self.elems.is_empty() || !self.props.is_empty() {
            let mut work = std::mem::take(&mut self.elems);
            work.extend(self.props.take_values());
            drop_values_iteratively(work);
        }
        if let Some(ref t) = self.tracker {
            t.free(self.tracked_bytes);
        }
    }
}

/// Ordered JS `Map` storage.
#[derive(Debug, Default)]
pub struct JsMap {
    /// Key-value entries in insertion order.
    pub entries: Vec<(JsValue, JsValue)>,
}

impl Drop for JsMap {
    fn drop(&mut self) {
        if !self.entries.is_empty() {
            let mut work = Vec::with_capacity(self.entries.len().saturating_mul(2));
            for (k, v) in self.entries.drain(..) {
                work.push(k);
                work.push(v);
            }
            drop_values_iteratively(work);
        }
    }
}

/// Ordered JS `Set` storage.
#[derive(Debug, Default)]
pub struct JsSet {
    /// Distinct values in insertion order.
    pub values: Vec<JsValue>,
}

impl Drop for JsSet {
    fn drop(&mut self) {
        if !self.values.is_empty() {
            drop_values_iteratively(std::mem::take(&mut self.values));
        }
    }
}

/// Iteratively drops nested `JsValue` containers so deep non-cyclic chains never overflow the stack.
fn drop_values_iteratively(mut work: Vec<JsValue>) {
    while let Some(val) = work.pop() {
        match val {
            JsValue::Array(rc) => {
                if let Ok(cell) = Rc::try_unwrap(rc) {
                    let mut arr = cell.into_inner();
                    work.append(&mut arr.elems);
                    work.extend(arr.props.take_values());
                }
            }
            JsValue::Object(rc) => {
                if let Ok(cell) = Rc::try_unwrap(rc) {
                    let mut obj = cell.into_inner();
                    work.extend(obj.props.take_values());
                }
            }
            JsValue::Map(rc) => {
                if let Ok(cell) = Rc::try_unwrap(rc) {
                    let mut map = cell.into_inner();
                    for (k, v) in map.entries.drain(..) {
                        work.push(k);
                        work.push(v);
                    }
                }
            }
            JsValue::Set(rc) => {
                if let Ok(cell) = Rc::try_unwrap(rc) {
                    let mut set = cell.into_inner();
                    work.append(&mut set.values);
                }
            }
            _ => {}
        }
    }
}
