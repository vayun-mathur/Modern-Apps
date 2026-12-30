//! Expression evaluation: literals, unary/update operators, member access, calls, and `new`.

use std::cell::RefCell;
use std::rc::Rc;

use crate::ast::{
    ArrayElem, ArrowBody, CallArg, Expr, MemberProp, ObjectProp, PropKey, UnaryOp, UpdateOp,
};
use crate::builtins;
use crate::env::{self, Env};
use crate::error::{JsError, JsResult};
use crate::eval::{Flow, Runtime};
use crate::ordered_map::OrderedMap;
use crate::value::{to_int32, ClosureBody, FnKind, JsClosure, JsFunction, JsValue};

impl Runtime<'_> {
    /// Evaluates an expression, propagating thrown JS exceptions via [`Flow::Throw`].
    pub(crate) fn eval_expr_flow(
        &mut self,
        expr: &Expr,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        self.budget.enter_eval()?;
        let raw = self.eval_expr_inner(expr, env, this_val);
        self.budget.exit_eval();
        match raw {
            Ok(flow) => Ok(flow),
            Err(err) if !err.is_fatal_abort() => {
                let err_val = self.make_error_value("Error", err.message())?;
                Ok(Flow::Throw(err_val))
            }
            Err(fatal) => Err(fatal),
        }
    }

    fn eval_expr_inner(&mut self, expr: &Expr, env: &Env, this_val: &JsValue) -> JsResult<Flow> {
        self.budget.tick()?;
        match expr {
            Expr::Undefined => Ok(Flow::Normal(JsValue::Undefined)),
            Expr::Null => Ok(Flow::Normal(JsValue::Null)),
            Expr::Bool(b) => Ok(Flow::Normal(JsValue::Bool(*b))),
            Expr::Number(n) => Ok(Flow::Normal(JsValue::Number(*n))),
            Expr::Str(s) => Ok(Flow::Normal(self.make_string(s.as_str())?)),
            Expr::Regex { pattern, flags } => {
                Ok(Flow::Normal(builtins::regex_uri::compile_regexp(pattern, flags)?))
            }
            Expr::This => Ok(Flow::Normal(this_val.clone())),
            Expr::Ident(name) => match env::get_var(env, name) {
                Some(v) => Ok(Flow::Normal(v)),
                None => Err(JsError::runtime(format!("ReferenceError: {name} is not defined"))),
            },
            Expr::Template { quasis, exprs } => self.eval_template(quasis, exprs, env, this_val),
            Expr::Array(elems) => self.eval_array_lit(elems, env, this_val),
            Expr::Object(props) => self.eval_object_lit(props, env, this_val),
            Expr::Function { name, params, body, is_async } => {
                self.eval_function_lit(name.as_ref(), params, body, *is_async, env)
            }
            Expr::Arrow { params, body, is_async } => {
                self.eval_arrow_lit(params, body, *is_async, env, this_val)
            }
            Expr::Unary { op, expr } => self.eval_unary(*op, expr, env, this_val),
            Expr::Update { op, prefix, expr } => {
                self.eval_update(*op, *prefix, expr, env, this_val)
            }
            Expr::Binary { op, left, right } => self.eval_binary(*op, left, right, env, this_val),
            Expr::Logical { op, left, right } => self.eval_logical(*op, left, right, env, this_val),
            Expr::Assign { op, left, right } => self.eval_assign(*op, left, right, env, this_val),
            Expr::Conditional { cond, then_expr, else_expr } => {
                let cv = match self.eval_expr_flow(cond, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                if cv.to_boolean() {
                    self.eval_expr_flow(then_expr, env, this_val)
                } else {
                    self.eval_expr_flow(else_expr, env, this_val)
                }
            }
            Expr::Member { object, property, optional } => {
                self.eval_member(object, property, *optional, env, this_val)
            }
            Expr::Call { callee, args, optional } => {
                self.eval_call(callee, args, *optional, env, this_val)
            }
            Expr::New { callee, args } => self.eval_new(callee, args, env, this_val),
            Expr::Sequence(items) => {
                let mut last = JsValue::Undefined;
                for item in items {
                    match self.eval_expr_flow(item, env, this_val)? {
                        Flow::Normal(v) => last = v,
                        other => return Ok(other),
                    }
                }
                Ok(Flow::Normal(last))
            }
        }
    }

    #[inline(never)]
    fn eval_template(
        &mut self,
        quasis: &[String],
        exprs: &[Expr],
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let mut out = String::new();
        for (i, q) in quasis.iter().enumerate() {
            self.budget.mem().check_available(out.len().saturating_add(q.len()))?;
            out.push_str(q);
            if let Some(e) = exprs.get(i) {
                let v = match self.eval_expr_flow(e, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                let mut visited = Vec::new();
                v.write_js_string(&mut out, &mut visited, Some(&mut self.budget))?;
            }
        }
        Ok(Flow::Normal(self.make_string(out)?))
    }

    #[inline(never)]
    fn eval_array_lit(
        &mut self,
        elems: &[ArrayElem],
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let mut items = Vec::with_capacity(elems.len());
        for elem in elems {
            match elem {
                ArrayElem::Hole => items.push(JsValue::Undefined),
                ArrayElem::Expr(e) => match self.eval_expr_flow(e, env, this_val)? {
                    Flow::Normal(v) => items.push(v),
                    other => return Ok(other),
                },
                ArrayElem::Spread(e) => {
                    let sv = match self.eval_expr_flow(e, env, this_val)? {
                        Flow::Normal(v) => v,
                        other => return Ok(other),
                    };
                    let extra = self.collect_iterable(&sv)?;
                    self.budget.mem().check_available(
                        items.len().saturating_add(extra.len()).saturating_mul(24),
                    )?;
                    items.extend(extra);
                }
            }
        }
        Ok(Flow::Normal(self.make_array(items)?))
    }

    #[inline(never)]
    fn eval_object_lit(
        &mut self,
        props: &[ObjectProp],
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let obj = self.make_object()?;
        for prop in props {
            match prop {
                ObjectProp::Prop { key, value } => {
                    let k = match key {
                        PropKey::Static(s) => s.clone(),
                        PropKey::Computed(e) => match self.eval_expr_flow(e, env, this_val)? {
                            Flow::Normal(v) => v.to_js_string(),
                            other => return Ok(other),
                        },
                    };
                    let v = match self.eval_expr_flow(value, env, this_val)? {
                        Flow::Normal(v) => v,
                        other => return Ok(other),
                    };
                    obj.borrow_mut().set(k, v)?;
                }
                ObjectProp::Spread(e) => {
                    let sv = match self.eval_expr_flow(e, env, this_val)? {
                        Flow::Normal(v) => v,
                        other => return Ok(other),
                    };
                    if let JsValue::Object(src) = sv {
                        let pairs: Vec<(String, JsValue)> = src
                            .borrow()
                            .props
                            .iter()
                            .map(|(k, v)| (k.clone(), v.clone()))
                            .collect();
                        let mut b = obj.borrow_mut();
                        for (k, v) in pairs {
                            b.set(k, v)?;
                        }
                    }
                }
            }
        }
        Ok(Flow::Normal(JsValue::Object(obj)))
    }

    #[inline(never)]
    fn eval_function_lit(
        &self,
        name: Option<&String>,
        params: &[crate::ast::Param],
        body: &[crate::ast::Stmt],
        is_async: bool,
        env: &Env,
    ) -> JsResult<Flow> {
        let func = JsFunction {
            name: name.cloned().unwrap_or_default(),
            kind: FnKind::Closure(JsClosure {
                params: params.to_vec(),
                body: ClosureBody::Block(body.to_vec()),
                env: Rc::clone(env),
                self_name: name.cloned(),
                is_arrow: false,
                bound_this: None,
            }),
            is_async,
            props: OrderedMap::new(),
        };
        Ok(Flow::Normal(JsValue::Function(Rc::new(RefCell::new(func)))))
    }

    #[inline(never)]
    fn eval_arrow_lit(
        &self,
        params: &[crate::ast::Param],
        body: &ArrowBody,
        is_async: bool,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let cbody = match body {
            ArrowBody::Expr(e) => ClosureBody::Expr(e.clone()),
            ArrowBody::Block(stmts) => ClosureBody::Block(stmts.clone()),
        };
        let func = JsFunction {
            name: String::new(),
            kind: FnKind::Closure(JsClosure {
                params: params.to_vec(),
                body: cbody,
                env: Rc::clone(env),
                self_name: None,
                is_arrow: true,
                bound_this: Some(this_val.clone()),
            }),
            is_async,
            props: OrderedMap::new(),
        };
        Ok(Flow::Normal(JsValue::Function(Rc::new(RefCell::new(func)))))
    }

    #[inline(never)]
    fn eval_member(
        &mut self,
        object: &Expr,
        property: &MemberProp,
        optional: bool,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let obj = match self.eval_expr_flow(object, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        if optional && obj.is_nullish() {
            return Ok(Flow::Normal(JsValue::Undefined));
        }
        let key = match self.eval_member_key(property, env, this_val)? {
            Flow::Normal(k) => k,
            other => return Ok(other),
        };
        Ok(Flow::Normal(self.get_property(&obj, &key.to_js_string())?))
    }

    pub(crate) fn eval_member_key(
        &mut self,
        prop: &MemberProp,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        match prop {
            MemberProp::Ident(name) => Ok(Flow::Normal(self.make_string(name.as_str())?)),
            MemberProp::Computed(e) => self.eval_expr_flow(e, env, this_val),
        }
    }

    fn eval_unary(
        &mut self,
        op: UnaryOp,
        expr: &Expr,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        if op == UnaryOp::Typeof {
            if let Expr::Ident(name) = expr {
                let ty = match env::get_var(env, name) {
                    Some(v) => v.typeof_str(),
                    None => "undefined",
                };
                return Ok(Flow::Normal(self.make_string(ty)?));
            }
            let val = match self.eval_expr_flow(expr, env, this_val)? {
                Flow::Normal(v) => v,
                other => return Ok(other),
            };
            return Ok(Flow::Normal(self.make_string(val.typeof_str())?));
        }
        if op == UnaryOp::Delete {
            if let Expr::Member { object, property, .. } = expr {
                let obj = match self.eval_expr_flow(object, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                let key = match self.eval_member_key(property, env, this_val)? {
                    Flow::Normal(k) => k.to_js_string(),
                    other => return Ok(other),
                };
                self.delete_property(&obj, &key);
            }
            return Ok(Flow::Normal(JsValue::Bool(true)));
        }
        let val = match self.eval_expr_flow(expr, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        let out = match op {
            UnaryOp::Plus => JsValue::Number(val.to_number()),
            UnaryOp::Minus => JsValue::Number(-val.to_number()),
            UnaryOp::Not => JsValue::Bool(!val.to_boolean()),
            UnaryOp::BitNot => JsValue::Number(f64::from(!to_int32(val.to_number()))),
            UnaryOp::Void => JsValue::Undefined,
            UnaryOp::Typeof | UnaryOp::Delete => JsValue::Undefined,
        };
        Ok(Flow::Normal(out))
    }

    fn eval_update(
        &mut self,
        op: UpdateOp,
        prefix: bool,
        expr: &Expr,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let delta = match op {
            UpdateOp::Inc => 1.0,
            UpdateOp::Dec => -1.0,
        };
        match expr {
            Expr::Ident(name) => {
                let old = env::get_var(env, name)
                    .ok_or_else(|| {
                        JsError::runtime(format!("ReferenceError: {name} is not defined"))
                    })?
                    .to_number();
                let new_val = old + delta;
                env::set_var(env, name, JsValue::Number(new_val))?;
                Ok(Flow::Normal(JsValue::Number(if prefix { new_val } else { old })))
            }
            Expr::Member { object, property, .. } => {
                let obj = match self.eval_expr_flow(object, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                let key = match self.eval_member_key(property, env, this_val)? {
                    Flow::Normal(k) => k.to_js_string(),
                    other => return Ok(other),
                };
                let old = self.get_property(&obj, &key)?.to_number();
                let new_val = old + delta;
                self.set_property(&obj, &key, JsValue::Number(new_val))?;
                Ok(Flow::Normal(JsValue::Number(if prefix { new_val } else { old })))
            }
            _ => Err(JsError::syntax("invalid increment/decrement target")),
        }
    }

    fn eval_call(
        &mut self,
        callee: &Expr,
        args: &[CallArg],
        optional: bool,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let (call_this, func_val) =
            if let Expr::Member { object, property, optional: mem_opt } = callee {
                let obj = match self.eval_expr_flow(object, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                if (*mem_opt || optional) && obj.is_nullish() {
                    return Ok(Flow::Normal(JsValue::Undefined));
                }
                let key = match self.eval_member_key(property, env, this_val)? {
                    Flow::Normal(k) => k.to_js_string(),
                    other => return Ok(other),
                };
                let prop_val = self.get_property(&obj, &key)?;
                (obj, prop_val)
            } else {
                let fv = match self.eval_expr_flow(callee, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                (JsValue::Undefined, fv)
            };
        if optional && func_val.is_nullish() {
            return Ok(Flow::Normal(JsValue::Undefined));
        }
        let arg_vals = match self.eval_call_args(args, env, this_val)? {
            Ok(v) => v,
            Err(flow) => return Ok(flow),
        };
        let result = self.call_value(&func_val, call_this, arg_vals)?;
        Ok(Flow::Normal(result))
    }

    fn eval_new(
        &mut self,
        callee: &Expr,
        args: &[CallArg],
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let ctor = match self.eval_expr_flow(callee, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        let arg_vals = match self.eval_call_args(args, env, this_val)? {
            Ok(v) => v,
            Err(flow) => return Ok(flow),
        };
        let JsValue::Function(ref fn_rc) = ctor else {
            return Err(JsError::runtime(format!(
                "TypeError: {} is not a constructor",
                ctor.to_js_string()
            )));
        };
        let kind = fn_rc.borrow().kind.clone();
        match kind {
            FnKind::Native(name) => {
                self.budget.enter_call()?;
                let res = builtins::construct_native(self, &name, arg_vals);
                self.budget.exit_call();
                Ok(Flow::Normal(res?))
            }
            _ => {
                let instance = JsValue::Object(self.make_object()?);
                let ret = self.call_value(&ctor, instance.clone(), arg_vals)?;
                let final_val =
                    if matches!(ret, JsValue::Object(_) | JsValue::Array(_) | JsValue::Function(_))
                    {
                        ret
                    } else {
                        instance
                    };
                Ok(Flow::Normal(final_val))
            }
        }
    }

    fn eval_call_args(
        &mut self,
        args: &[CallArg],
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Result<Vec<JsValue>, Flow>> {
        let mut out = Vec::with_capacity(args.len());
        for arg in args {
            match arg {
                CallArg::Expr(e) => match self.eval_expr_flow(e, env, this_val)? {
                    Flow::Normal(v) => out.push(v),
                    other => return Ok(Err(other)),
                },
                CallArg::Spread(e) => {
                    let sv = match self.eval_expr_flow(e, env, this_val)? {
                        Flow::Normal(v) => v,
                        other => return Ok(Err(other)),
                    };
                    let extra = self.collect_iterable(&sv)?;
                    self.budget.mem().check_available(
                        out.len().saturating_add(extra.len()).saturating_mul(24),
                    )?;
                    out.extend(extra);
                }
            }
        }
        Ok(Ok(out))
    }
}
