//! Lexical environment frames supporting `var` hoisting and `let`/`const` block scoping.

use std::cell::RefCell;
use std::rc::Rc;

use crate::error::{JsError, JsResult};
use crate::ordered_map::OrderedMap;
use crate::value::JsValue;

/// Shared handle to a lexical scope frame.
pub type Env = Rc<RefCell<EnvFrame>>;

#[derive(Debug, Clone)]
struct Binding {
    value: JsValue,
    is_const: bool,
}

/// One lexical scope frame in the scope chain.
#[derive(Debug)]
pub struct EnvFrame {
    parent: Option<Env>,
    bindings: OrderedMap<String, Binding>,
    is_function_scope: bool,
}

impl EnvFrame {
    /// Creates a root global scope frame.
    pub fn new_global() -> Env {
        Rc::new(RefCell::new(Self {
            parent: None,
            bindings: OrderedMap::new(),
            is_function_scope: true,
        }))
    }

    /// Creates a child lexical frame (either a function scope or a block scope).
    pub fn new_child(parent: &Env, is_function_scope: bool) -> Env {
        Rc::new(RefCell::new(Self {
            parent: Some(Rc::clone(parent)),
            bindings: OrderedMap::new(),
            is_function_scope,
        }))
    }
}

/// Declares a function-scoped `var` binding in the nearest enclosing function/global frame.
pub fn declare_var(env: &Env, name: &str, value: JsValue) {
    let target = nearest_function_scope(env);
    let mut frame = target.borrow_mut();
    let _ = frame.bindings.insert(name.to_string(), Binding { value, is_const: false });
}

/// Declares a `var` binding initialized to `undefined` only if not already present (for hoisting).
pub fn hoist_var(env: &Env, name: &str) {
    let target = nearest_function_scope(env);
    let mut frame = target.borrow_mut();
    if !frame.bindings.contains_key(name) {
        let _ = frame
            .bindings
            .insert(name.to_string(), Binding { value: JsValue::Undefined, is_const: false });
    }
}

/// Declares a block-scoped `let` or `const` binding in the current frame.
pub fn declare_lexical(env: &Env, name: &str, value: JsValue, is_const: bool) {
    let mut frame = env.borrow_mut();
    let _ = frame.bindings.insert(name.to_string(), Binding { value, is_const });
}

/// Looks up `name` through the lexical scope chain.
pub fn get_var(env: &Env, name: &str) -> Option<JsValue> {
    let mut cur = Some(Rc::clone(env));
    while let Some(frame_rc) = cur {
        let frame = frame_rc.borrow();
        if let Some(binding) = frame.bindings.get(name) {
            return Some(binding.value.clone());
        }
        cur = frame.parent.clone();
    }
    None
}

/// Updates an existing binding or creates a global binding in sloppy mode.
pub fn set_var(env: &Env, name: &str, value: JsValue) -> JsResult<()> {
    let mut cur = Some(Rc::clone(env));
    let mut root = Rc::clone(env);
    while let Some(frame_rc) = cur {
        let parent = {
            let mut frame = frame_rc.borrow_mut();
            if let Some(binding) = frame.bindings.get_mut(name) {
                if binding.is_const {
                    return Err(JsError::runtime(format!(
                        "TypeError: Assignment to constant variable '{name}'"
                    )));
                }
                binding.value = value;
                return Ok(());
            }
            frame.parent.clone()
        };
        if parent.is_none() {
            root = frame_rc;
        }
        cur = parent;
    }
    // Sloppy-mode implicit global assignment.
    let mut global = root.borrow_mut();
    let _ = global.bindings.insert(name.to_string(), Binding { value, is_const: false });
    Ok(())
}

/// Walks up to the nearest function or global scope frame.
pub fn nearest_function_scope(env: &Env) -> Env {
    let mut cur = Rc::clone(env);
    loop {
        let next = {
            let frame = cur.borrow();
            if frame.is_function_scope {
                return Rc::clone(&cur);
            }
            frame.parent.clone()
        };
        match next {
            Some(p) => cur = p,
            None => return cur,
        }
    }
}
