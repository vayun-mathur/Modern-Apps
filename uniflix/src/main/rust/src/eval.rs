//! Core runtime, statement dispatch, and declaration hoisting.

use std::cell::RefCell;
use std::rc::Rc;

use crate::ast::{ForEachLeft, ForInit, Pattern, Stmt, VarKind};
use crate::budget::{Budget, CancelToken};
use crate::builtins;
use crate::env::{self, Env, EnvFrame};
use crate::error::{JsError, JsResult};
use crate::host::HostCallback;
use crate::ordered_map::OrderedMap;
use crate::parser::parse_program;
use crate::value::{
    ClosureBody, FnKind, JsArray, JsClosure, JsFunction, JsObject, JsString, JsValue,
};

/// Internal statement completion signal.
pub(crate) enum Flow {
    Normal(JsValue),
    Return(JsValue),
    Break(Option<String>),
    Continue(Option<String>),
    Throw(JsValue),
}

/// Evaluation runtime owning global scope, resource budget, and optional host bridge.
pub struct Runtime<'h> {
    /// Root global lexical environment.
    pub global: Env,
    /// Resource caps (deadline, cancel token, live heap cap, call stack depth).
    pub budget: Budget,
    /// Optional host callback handler for `__u*` functions.
    pub host: Option<&'h mut dyn HostCallback>,
}

impl<'h> Runtime<'h> {
    /// Creates a fresh JS runtime with all built-ins and host bindings registered.
    pub fn new(
        timeout_ms: Option<u64>,
        memory_limit_bytes: usize,
        max_stack_bytes: usize,
        cancel: CancelToken,
        host: Option<&'h mut dyn HostCallback>,
    ) -> JsResult<Self> {
        let global = EnvFrame::new_global();
        let budget = Budget::new(timeout_ms, memory_limit_bytes, max_stack_bytes, cancel);
        let mut rt = Self { global, budget, host };
        builtins::register_globals(&mut rt)?;
        Ok(rt)
    }

    /// Allocates a tracked JS string under this runtime's memory budget.
    pub fn make_string(&self, s: impl Into<String>) -> JsResult<JsValue> {
        Ok(JsValue::String(JsString::tracked(s, self.budget.mem())?))
    }

    /// Allocates a tracked empty JS object.
    pub fn make_object(&self) -> JsResult<Rc<RefCell<JsObject>>> {
        Ok(Rc::new(RefCell::new(JsObject::new(self.budget.mem())?)))
    }

    /// Allocates a tracked JS array from elements.
    pub fn make_array(&self, elems: Vec<JsValue>) -> JsResult<JsValue> {
        Ok(JsValue::Array(Rc::new(RefCell::new(JsArray::from_vec(elems, self.budget.mem())?))))
    }

    /// Allocates an `Error` (or subclass) object with `name` and `message`.
    pub fn make_error_value(&self, name: &str, msg: &str) -> JsResult<JsValue> {
        let obj = Rc::new(RefCell::new(JsObject::with_class(name, self.budget.mem())?));
        {
            let mut b = obj.borrow_mut();
            b.set("name".to_string(), self.make_string(name)?)?;
            b.set("message".to_string(), self.make_string(msg)?)?;
        }
        Ok(JsValue::Object(obj))
    }

    /// Evaluates a top-level JS script string in the global scope and returns its completion value.
    pub fn eval_script(&mut self, source: &str) -> JsResult<JsValue> {
        let prog = parse_program(source)?;
        let env = Rc::clone(&self.global);
        self.hoist_stmts(&prog.stmts, &env)?;
        match self.exec_stmts(&prog.stmts, &env, &JsValue::Undefined)? {
            Flow::Normal(v) | Flow::Return(v) => Ok(v),
            Flow::Throw(val) => Err(self.thrown_to_error(&val)),
            Flow::Break(_) => Err(JsError::syntax("illegal break statement")),
            Flow::Continue(_) => Err(JsError::syntax("illegal continue statement")),
        }
    }

    /// Converts an uncaught JS value into a [`JsError::Runtime`].
    pub(crate) fn thrown_to_error(&self, val: &JsValue) -> JsError {
        if let JsValue::Object(obj) = val {
            let b = obj.borrow();
            if b.class_name.is_some() {
                if let Some(msg) = b.props.get("message") {
                    let name = b
                        .props
                        .get("name")
                        .map(JsValue::to_js_string)
                        .unwrap_or_else(|| "Error".to_string());
                    let m = msg.to_js_string();
                    return JsError::runtime(if m.is_empty() {
                        name
                    } else {
                        format!("{name}: {m}")
                    });
                }
            }
        }
        JsError::runtime(val.to_js_string())
    }

    /// Hoists `var` declarations and `function` declarations inside a script or function body.
    pub(crate) fn hoist_stmts(&mut self, stmts: &[Stmt], env: &Env) -> JsResult<()> {
        for stmt in stmts {
            self.hoist_stmt(stmt, env)?;
        }
        Ok(())
    }

    fn hoist_stmt(&mut self, stmt: &Stmt, env: &Env) -> JsResult<()> {
        match stmt {
            Stmt::FunctionDecl { name, params, body, is_async } => {
                let func = JsFunction {
                    name: name.clone(),
                    kind: FnKind::Closure(JsClosure {
                        params: params.clone(),
                        body: ClosureBody::Block(body.clone()),
                        env: Rc::clone(env),
                        self_name: Some(name.clone()),
                        is_arrow: false,
                        bound_this: None,
                    }),
                    is_async: *is_async,
                    props: OrderedMap::new(),
                };
                env::declare_var(env, name, JsValue::Function(Rc::new(RefCell::new(func))));
            }
            Stmt::VarDecl { kind: VarKind::Var, decls } => {
                for d in decls {
                    hoist_pattern_vars(&d.pattern, env);
                }
            }
            Stmt::Block(inner) => self.hoist_stmts(inner, env)?,
            Stmt::If { then_branch, else_branch, .. } => {
                self.hoist_stmt(then_branch, env)?;
                if let Some(el) = else_branch {
                    self.hoist_stmt(el, env)?;
                }
            }
            Stmt::While { body, .. }
            | Stmt::DoWhile { body, .. }
            | Stmt::Labeled { stmt: body, .. } => {
                self.hoist_stmt(body, env)?;
            }
            Stmt::For { init, body, .. } => {
                if let Some(init_box) = init {
                    if let ForInit::VarDecl { kind: VarKind::Var, decls } = init_box.as_ref() {
                        for d in decls {
                            hoist_pattern_vars(&d.pattern, env);
                        }
                    }
                }
                self.hoist_stmt(body, env)?;
            }
            Stmt::ForIn { left, body, .. } | Stmt::ForOf { left, body, .. } => {
                if let ForEachLeft::VarDecl { kind: VarKind::Var, pattern } = left {
                    hoist_pattern_vars(pattern, env);
                }
                self.hoist_stmt(body, env)?;
            }
            Stmt::Switch { cases, .. } => {
                for c in cases {
                    self.hoist_stmts(&c.body, env)?;
                }
            }
            Stmt::Try { body, catch, finally } => {
                self.hoist_stmts(body, env)?;
                if let Some((_, handler)) = catch {
                    self.hoist_stmts(handler, env)?;
                }
                if let Some(fin) = finally {
                    self.hoist_stmts(fin, env)?;
                }
            }
            _ => {}
        }
        Ok(())
    }

    pub(crate) fn exec_stmts(
        &mut self,
        stmts: &[Stmt],
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let mut last = JsValue::Undefined;
        for stmt in stmts {
            match self.exec_stmt(stmt, env, this_val)? {
                Flow::Normal(v) => last = v,
                other => return Ok(other),
            }
        }
        Ok(Flow::Normal(last))
    }

    pub(crate) fn exec_stmt(
        &mut self,
        stmt: &Stmt,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        self.budget.tick()?;
        match stmt {
            Stmt::Empty | Stmt::FunctionDecl { .. } => Ok(Flow::Normal(JsValue::Undefined)),
            Stmt::Block(stmts) => {
                let block_env = EnvFrame::new_child(env, false);
                self.exec_stmts(stmts, &block_env, this_val)
            }
            Stmt::VarDecl { kind, decls } => {
                for d in decls {
                    let val = match &d.init {
                        Some(expr) => match self.eval_expr_flow(expr, env, this_val)? {
                            Flow::Normal(v) => v,
                            other => return Ok(other),
                        },
                        None => JsValue::Undefined,
                    };
                    if let Some(thrown) =
                        self.bind_pattern(&d.pattern, val, Some(*kind), env, this_val)?
                    {
                        return Ok(Flow::Throw(thrown));
                    }
                }
                Ok(Flow::Normal(JsValue::Undefined))
            }
            Stmt::Expr(expr) => self.eval_expr_flow(expr, env, this_val),
            Stmt::Return(opt) => {
                let val = match opt {
                    Some(e) => match self.eval_expr_flow(e, env, this_val)? {
                        Flow::Normal(v) => v,
                        other => return Ok(other),
                    },
                    None => JsValue::Undefined,
                };
                Ok(Flow::Return(val))
            }
            Stmt::Throw(expr) => match self.eval_expr_flow(expr, env, this_val)? {
                Flow::Normal(v) => Ok(Flow::Throw(v)),
                other => Ok(other),
            },
            Stmt::Break(lbl) => Ok(Flow::Break(lbl.clone())),
            Stmt::Continue(lbl) => Ok(Flow::Continue(lbl.clone())),
            Stmt::If { cond, then_branch, else_branch } => {
                let cv = match self.eval_expr_flow(cond, env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                if cv.to_boolean() {
                    self.exec_stmt(then_branch, env, this_val)
                } else if let Some(el) = else_branch {
                    self.exec_stmt(el, env, this_val)
                } else {
                    Ok(Flow::Normal(JsValue::Undefined))
                }
            }
            Stmt::While { cond, body } => self.exec_while(cond, body, None, env, this_val),
            Stmt::DoWhile { body, cond } => self.exec_do_while(body, cond, None, env, this_val),
            Stmt::For { init, cond, update, body } => self.exec_for(
                init.as_deref(),
                cond.as_ref(),
                update.as_ref(),
                body,
                None,
                env,
                this_val,
            ),
            Stmt::ForIn { left, right, body } => {
                self.exec_for_in(left, right, body, None, env, this_val)
            }
            Stmt::ForOf { left, right, body } => {
                self.exec_for_of(left, right, body, None, env, this_val)
            }
            Stmt::Switch { discriminant, cases } => {
                self.exec_switch(discriminant, cases, env, this_val)
            }
            Stmt::Try { body, catch, finally } => {
                self.exec_try(body, catch.as_ref(), finally.as_deref(), env, this_val)
            }
            Stmt::Labeled { label, stmt } => self.exec_labeled(label, stmt, env, this_val),
        }
    }
}

fn hoist_pattern_vars(pattern: &Pattern, env: &Env) {
    match pattern {
        Pattern::Ident(name) => env::hoist_var(env, name),
        Pattern::Array { elems, rest } => {
            for e in elems.iter().flatten() {
                hoist_pattern_vars(&e.pattern, env);
            }
            if let Some(r) = rest {
                hoist_pattern_vars(r, env);
            }
        }
        Pattern::Object { props, rest } => {
            for p in props {
                hoist_pattern_vars(&p.pattern, env);
            }
            if let Some(r) = rest {
                env::hoist_var(env, r);
            }
        }
    }
}
