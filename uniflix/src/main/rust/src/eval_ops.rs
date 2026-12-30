//! Binary, logical, relational, `instanceof`, and assignment operators.

use crate::ast::{AssignOp, AssignTarget, BinaryOp, Expr, LogicalOp};
use crate::env::{self, Env};
use crate::error::{JsError, JsResult};
use crate::eval::{Flow, Runtime};
use crate::value::{abstract_eq, strict_eq, to_int32, to_uint32, JsValue};

impl Runtime<'_> {
    pub(crate) fn eval_logical(
        &mut self,
        op: LogicalOp,
        left: &Expr,
        right: &Expr,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let lv = match self.eval_expr_flow(left, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        match op {
            LogicalOp::And => {
                if !lv.to_boolean() {
                    Ok(Flow::Normal(lv))
                } else {
                    self.eval_expr_flow(right, env, this_val)
                }
            }
            LogicalOp::Or => {
                if lv.to_boolean() {
                    Ok(Flow::Normal(lv))
                } else {
                    self.eval_expr_flow(right, env, this_val)
                }
            }
            LogicalOp::Nullish => {
                if !lv.is_nullish() {
                    Ok(Flow::Normal(lv))
                } else {
                    self.eval_expr_flow(right, env, this_val)
                }
            }
        }
    }

    pub(crate) fn eval_binary(
        &mut self,
        op: BinaryOp,
        left: &Expr,
        right: &Expr,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let lv = match self.eval_expr_flow(left, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        let rv = match self.eval_expr_flow(right, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        Ok(Flow::Normal(self.apply_binary(op, &lv, &rv)?))
    }

    fn apply_binary(&self, op: BinaryOp, lv: &JsValue, rv: &JsValue) -> JsResult<JsValue> {
        Ok(match op {
            BinaryOp::Add => {
                if matches!(lv, JsValue::String(_)) || matches!(rv, JsValue::String(_)) {
                    let a = lv.to_js_string();
                    let b = rv.to_js_string();
                    let total = a.len().saturating_add(b.len());
                    if self.budget.mem().used().saturating_add(total) > self.budget.mem().limit() {
                        return Err(JsError::memory_limit("JS memory limit exceeded"));
                    }
                    let mut combined = String::with_capacity(total);
                    combined.push_str(&a);
                    combined.push_str(&b);
                    self.make_string(combined)?
                } else {
                    JsValue::Number(lv.to_number() + rv.to_number())
                }
            }
            BinaryOp::Sub => JsValue::Number(lv.to_number() - rv.to_number()),
            BinaryOp::Mul => JsValue::Number(lv.to_number() * rv.to_number()),
            BinaryOp::Div => JsValue::Number(lv.to_number() / rv.to_number()),
            BinaryOp::Mod => JsValue::Number(lv.to_number() % rv.to_number()),
            BinaryOp::Pow => JsValue::Number(lv.to_number().powf(rv.to_number())),
            BinaryOp::Eq => JsValue::Bool(abstract_eq(lv, rv)),
            BinaryOp::NotEq => JsValue::Bool(!abstract_eq(lv, rv)),
            BinaryOp::StrictEq => JsValue::Bool(strict_eq(lv, rv)),
            BinaryOp::StrictNotEq => JsValue::Bool(!strict_eq(lv, rv)),
            BinaryOp::Lt => JsValue::Bool(js_less_than(lv, rv)),
            BinaryOp::LtEq => JsValue::Bool(js_less_eq(lv, rv)),
            BinaryOp::Gt => JsValue::Bool(js_less_than(rv, lv)),
            BinaryOp::GtEq => JsValue::Bool(js_less_eq(rv, lv)),
            BinaryOp::Shl => {
                let l = to_int32(lv.to_number());
                let r = to_uint32(rv.to_number()) & 0x1f;
                JsValue::Number(f64::from(l.wrapping_shl(r)))
            }
            BinaryOp::Shr => {
                let l = to_int32(lv.to_number());
                let r = to_uint32(rv.to_number()) & 0x1f;
                JsValue::Number(f64::from(l.wrapping_shr(r)))
            }
            BinaryOp::UShr => {
                let l = to_uint32(lv.to_number());
                let r = to_uint32(rv.to_number()) & 0x1f;
                JsValue::Number(f64::from(l.wrapping_shr(r)))
            }
            BinaryOp::BitAnd => {
                JsValue::Number(f64::from(to_int32(lv.to_number()) & to_int32(rv.to_number())))
            }
            BinaryOp::BitOr => {
                JsValue::Number(f64::from(to_int32(lv.to_number()) | to_int32(rv.to_number())))
            }
            BinaryOp::BitXor => {
                JsValue::Number(f64::from(to_int32(lv.to_number()) ^ to_int32(rv.to_number())))
            }
            BinaryOp::In => JsValue::Bool(self.has_property(rv, &lv.to_js_string())),
            BinaryOp::Instanceof => JsValue::Bool(check_instanceof(lv, rv)),
        })
    }

    pub(crate) fn eval_assign(
        &mut self,
        op: AssignOp,
        left: &AssignTarget,
        right: &Expr,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        if op == AssignOp::Assign {
            let val = match self.eval_expr_flow(right, env, this_val)? {
                Flow::Normal(v) => v,
                other => return Ok(other),
            };
            return self.assign_target(left, val, env, this_val);
        }
        let (target_obj_key, cur_val) = match left {
            AssignTarget::Ident(name) => {
                let cur = env::get_var(env, name).ok_or_else(|| {
                    JsError::runtime(format!("ReferenceError: {name} is not defined"))
                })?;
                (None, cur)
            }
            AssignTarget::Member { object, property } => {
                let obj = match self.eval_expr_flow(object, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                let key = match self.eval_member_key(property, env, this_val)? {
                    Flow::Normal(k) => k.to_js_string(),
                    other => return Ok(other),
                };
                let cur = self.get_property(&obj, &key)?;
                (Some((obj, key)), cur)
            }
            AssignTarget::Pattern(_) => {
                return Err(JsError::syntax("compound assignment cannot destructure"));
            }
        };
        let short_circuit = match op {
            AssignOp::And => !cur_val.to_boolean(),
            AssignOp::Or => cur_val.to_boolean(),
            AssignOp::Nullish => !cur_val.is_nullish(),
            _ => false,
        };
        if short_circuit {
            return Ok(Flow::Normal(cur_val));
        }
        let rv = match self.eval_expr_flow(right, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        let new_val = match op {
            AssignOp::And | AssignOp::Or | AssignOp::Nullish | AssignOp::Assign => rv,
            AssignOp::Add => self.apply_binary(BinaryOp::Add, &cur_val, &rv)?,
            AssignOp::Sub => self.apply_binary(BinaryOp::Sub, &cur_val, &rv)?,
            AssignOp::Mul => self.apply_binary(BinaryOp::Mul, &cur_val, &rv)?,
            AssignOp::Div => self.apply_binary(BinaryOp::Div, &cur_val, &rv)?,
            AssignOp::Mod => self.apply_binary(BinaryOp::Mod, &cur_val, &rv)?,
            AssignOp::Pow => self.apply_binary(BinaryOp::Pow, &cur_val, &rv)?,
            AssignOp::Shl => self.apply_binary(BinaryOp::Shl, &cur_val, &rv)?,
            AssignOp::Shr => self.apply_binary(BinaryOp::Shr, &cur_val, &rv)?,
            AssignOp::UShr => self.apply_binary(BinaryOp::UShr, &cur_val, &rv)?,
            AssignOp::BitAnd => self.apply_binary(BinaryOp::BitAnd, &cur_val, &rv)?,
            AssignOp::BitOr => self.apply_binary(BinaryOp::BitOr, &cur_val, &rv)?,
            AssignOp::BitXor => self.apply_binary(BinaryOp::BitXor, &cur_val, &rv)?,
        };
        match (left, target_obj_key) {
            (AssignTarget::Ident(name), None) => env::set_var(env, name, new_val.clone())?,
            (_, Some((obj, key))) => self.set_property(&obj, &key, new_val.clone())?,
            _ => {}
        }
        Ok(Flow::Normal(new_val))
    }

    pub(crate) fn assign_target(
        &mut self,
        target: &AssignTarget,
        val: JsValue,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        match target {
            AssignTarget::Ident(name) => {
                env::set_var(env, name, val.clone())?;
                Ok(Flow::Normal(val))
            }
            AssignTarget::Member { object, property } => {
                let obj = match self.eval_expr_flow(object, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                let key = match self.eval_member_key(property, env, this_val)? {
                    Flow::Normal(k) => k.to_js_string(),
                    other => return Ok(other),
                };
                self.set_property(&obj, &key, val.clone())?;
                Ok(Flow::Normal(val))
            }
            AssignTarget::Pattern(pat) => {
                if let Some(t) = self.bind_pattern(pat, val.clone(), None, env, this_val)? {
                    return Ok(Flow::Throw(t));
                }
                Ok(Flow::Normal(val))
            }
        }
    }
}

fn js_less_than(a: &JsValue, b: &JsValue) -> bool {
    if let (JsValue::String(x), JsValue::String(y)) = (a, b) {
        return x.as_str() < y.as_str();
    }
    a.to_number() < b.to_number()
}

fn js_less_eq(a: &JsValue, b: &JsValue) -> bool {
    if let (JsValue::String(x), JsValue::String(y)) = (a, b) {
        return x.as_str() <= y.as_str();
    }
    a.to_number() <= b.to_number()
}

fn check_instanceof(lhs: &JsValue, rhs: &JsValue) -> bool {
    let JsValue::Function(f) = rhs else {
        return false;
    };
    let ctor_name = f.borrow().name.clone();
    match (lhs, ctor_name.as_str()) {
        (JsValue::Array(_), "Array") => true,
        (JsValue::RegExp(_), "RegExp") => true,
        (JsValue::Date(_), "Date") => true,
        (JsValue::Map(_), "Map") => true,
        (JsValue::Set(_), "Set") => true,
        (JsValue::ArrayBuffer(_), "ArrayBuffer") => true,
        (JsValue::DataView(_), "DataView") => true,
        (JsValue::TypedArray(ta), name) => ta.borrow().kind.name() == name,
        (JsValue::Object(obj), name) => {
            if name == "Object" {
                return true;
            }
            if let Some(ref cls) = obj.borrow().class_name {
                return cls == name || name == "Error";
            }
            false
        }
        (
            JsValue::Array(_) | JsValue::Function(_) | JsValue::RegExp(_) | JsValue::Date(_),
            "Object",
        ) => true,
        (JsValue::Function(_), "Function") => true,
        _ => false,
    }
}
