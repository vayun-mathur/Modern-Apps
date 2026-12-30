//! Function invocation, closure binding, iterable collection, and key enumeration.

use std::cell::RefCell;
use std::rc::Rc;

use crate::ast::VarKind;
use crate::builtins;
use crate::env::{self, EnvFrame};
use crate::error::{JsError, JsResult};
use crate::eval::{Flow, Runtime};
use crate::value::{ClosureBody, FnKind, JsClosure, JsFunction, JsValue};

impl Runtime<'_> {
    /// Calls a JS or native function value with `this_val` and `args`.
    pub fn call_value(
        &mut self,
        callee: &JsValue,
        this_val: JsValue,
        args: Vec<JsValue>,
    ) -> JsResult<JsValue> {
        let JsValue::Function(fn_rc) = callee else {
            return Err(JsError::runtime(format!(
                "TypeError: {} is not a function",
                callee.to_js_string()
            )));
        };
        let kind = fn_rc.borrow().kind.clone();
        match kind {
            FnKind::Native(name) => {
                self.budget.enter_call()?;
                let res = builtins::call_native(self, &name, this_val, args);
                self.budget.exit_call();
                res
            }
            FnKind::Bound { target, this_arg, bound_args } => {
                self.budget.enter_call()?;
                let total = bound_args.len().saturating_add(args.len());
                let res = match self.budget.mem().check_available(total.saturating_mul(24)) {
                    Ok(()) => {
                        let mut merged = bound_args;
                        merged.extend(args);
                        self.call_value(&JsValue::Function(target), this_arg, merged)
                    }
                    Err(e) => Err(e),
                };
                self.budget.exit_call();
                res
            }
            FnKind::Closure(closure) => {
                self.budget.enter_call()?;
                let res = self.call_closure(&closure, fn_rc, this_val, args);
                self.budget.exit_call();
                res
            }
        }
    }

    fn call_closure(
        &mut self,
        closure: &JsClosure,
        fn_rc: &Rc<RefCell<JsFunction>>,
        this_val: JsValue,
        args: Vec<JsValue>,
    ) -> JsResult<JsValue> {
        let call_env = EnvFrame::new_child(&closure.env, true);
        let eff_this = if closure.is_arrow {
            closure.bound_this.clone().unwrap_or(JsValue::Undefined)
        } else {
            this_val
        };
        if let Some(ref self_name) = closure.self_name {
            env::declare_lexical(&call_env, self_name, JsValue::Function(Rc::clone(fn_rc)), true);
        }
        if !closure.is_arrow {
            let arguments_val = self.make_array(args.clone())?;
            env::declare_var(&call_env, "arguments", arguments_val);
        }
        for (i, param) in closure.params.iter().enumerate() {
            let val = if param.rest {
                let rest_slice = args.get(i..).map(|s| s.to_vec()).unwrap_or_default();
                self.make_array(rest_slice)?
            } else {
                let mut v = args.get(i).cloned().unwrap_or(JsValue::Undefined);
                if matches!(v, JsValue::Undefined) {
                    if let Some(def) = &param.default {
                        v = match self.eval_expr_flow(def, &call_env, &eff_this)? {
                            Flow::Normal(dv) => dv,
                            Flow::Throw(t) => return Err(self.thrown_to_error(&t)),
                            _ => JsValue::Undefined,
                        };
                    }
                }
                v
            };
            if let Some(t) =
                self.bind_pattern(&param.pattern, val, Some(VarKind::Var), &call_env, &eff_this)?
            {
                return Err(self.thrown_to_error(&t));
            }
        }
        match &closure.body {
            ClosureBody::Expr(expr) => match self.eval_expr_flow(expr, &call_env, &eff_this)? {
                Flow::Normal(v) => Ok(v),
                Flow::Throw(t) => Err(self.thrown_to_error(&t)),
                _ => Ok(JsValue::Undefined),
            },
            ClosureBody::Block(stmts) => {
                self.hoist_stmts(stmts, &call_env)?;
                match self.exec_stmts(stmts, &call_env, &eff_this)? {
                    Flow::Normal(_) => Ok(JsValue::Undefined),
                    Flow::Return(v) => Ok(v),
                    Flow::Throw(t) => Err(self.thrown_to_error(&t)),
                    Flow::Break(_) => Err(JsError::syntax("illegal break statement")),
                    Flow::Continue(_) => Err(JsError::syntax("illegal continue statement")),
                }
            }
        }
    }

    /// Collects elements of any JS iterable (Array, String, `TypedArray`, Map, Set).
    pub(crate) fn collect_iterable(&mut self, val: &JsValue) -> JsResult<Vec<JsValue>> {
        match val {
            JsValue::Array(arr) => {
                let len = arr.borrow().elems.len();
                self.budget.mem().check_available(len.saturating_mul(24))?;
                Ok(arr.borrow().elems.clone())
            }
            JsValue::String(s) => {
                let text = s.as_str().to_string();
                let approx = text.len().saturating_mul(24);
                self.budget
                    .mem()
                    .check_available(approx.min(text.chars().count().saturating_mul(24)))?;
                let mut out = Vec::new();
                for ch in text.chars() {
                    self.budget.tick()?;
                    out.push(self.make_string(ch.to_string())?);
                }
                Ok(out)
            }
            JsValue::TypedArray(ta) => {
                let len = ta.borrow().length;
                self.budget.mem().check_available(len.saturating_mul(24))?;
                let mut out = Vec::with_capacity(len);
                for i in 0..len {
                    self.budget.tick()?;
                    let elem = ta.borrow().get_elem(i).unwrap_or(0.0);
                    out.push(JsValue::Number(elem));
                }
                Ok(out)
            }
            JsValue::Set(set) => {
                let len = set.borrow().values.len();
                self.budget.mem().check_available(len.saturating_mul(24))?;
                Ok(set.borrow().values.clone())
            }
            JsValue::Map(map) => {
                let snap = map.borrow().entries.clone();
                self.budget.mem().check_available(snap.len().saturating_mul(112))?;
                let mut out = Vec::with_capacity(snap.len());
                for (k, v) in snap {
                    self.budget.tick()?;
                    out.push(self.make_array(vec![k, v])?);
                }
                Ok(out)
            }
            _ => {
                Err(JsError::runtime(format!("TypeError: {} is not iterable", val.to_js_string())))
            }
        }
    }
}

/// Enumerates own enumerable keys for `for..in` and `Object.keys`, enforcing the runtime budget.
pub(crate) fn enumerable_keys(rt: &mut Runtime<'_>, val: &JsValue) -> JsResult<Vec<String>> {
    match val {
        JsValue::Object(obj) => {
            let len = obj.borrow().props.len();
            rt.budget.mem().check_available(len.saturating_mul(32))?;
            Ok(obj.borrow().props.keys().cloned().collect())
        }
        JsValue::Array(arr) => {
            let (elen, plen) = {
                let b = arr.borrow();
                (b.elems.len(), b.props.len())
            };
            rt.budget.mem().check_available(elen.saturating_add(plen).saturating_mul(32))?;
            let mut keys = Vec::with_capacity(elen.saturating_add(plen));
            for i in 0..elen {
                rt.budget.tick()?;
                keys.push(i.to_string());
            }
            keys.extend(arr.borrow().props.keys().cloned());
            Ok(keys)
        }
        JsValue::Function(f) => {
            let len = f.borrow().props.len();
            rt.budget.mem().check_available(len.saturating_mul(32))?;
            Ok(f.borrow().props.keys().cloned().collect())
        }
        JsValue::TypedArray(ta) => {
            let len = ta.borrow().length;
            rt.budget.mem().check_available(len.saturating_mul(32))?;
            let mut keys = Vec::with_capacity(len);
            for i in 0..len {
                rt.budget.tick()?;
                keys.push(i.to_string());
            }
            Ok(keys)
        }
        JsValue::String(s) => {
            let len = s.utf16_len();
            rt.budget.mem().check_available(len.saturating_mul(32))?;
            let mut keys = Vec::with_capacity(len);
            for i in 0..len {
                rt.budget.tick()?;
                keys.push(i.to_string());
            }
            Ok(keys)
        }
        _ => Ok(Vec::new()),
    }
}
