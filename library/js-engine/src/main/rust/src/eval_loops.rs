//! Loop, switch, try/catch/finally, labeled statements, and pattern destructuring.

use crate::ast::{
    AssignTarget, Expr, ForEachLeft, ForInit, Pattern, PropKey, Stmt, SwitchCase, VarKind,
};
use crate::env::{self, Env, EnvFrame};
use crate::error::{JsError, JsResult};
use crate::eval::{Flow, Runtime};
use crate::eval_call::enumerable_keys;
use crate::value::{strict_eq, JsValue};

impl Runtime<'_> {
    pub(crate) fn exec_labeled(
        &mut self,
        label: &str,
        stmt: &Stmt,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        match stmt {
            Stmt::While { cond, body } => self.exec_while(cond, body, Some(label), env, this_val),
            Stmt::DoWhile { body, cond } => {
                self.exec_do_while(body, cond, Some(label), env, this_val)
            }
            Stmt::For { init, cond, update, body } => self.exec_for(
                init.as_deref(),
                cond.as_ref(),
                update.as_ref(),
                body,
                Some(label),
                env,
                this_val,
            ),
            Stmt::ForIn { left, right, body } => {
                self.exec_for_in(left, right, body, Some(label), env, this_val)
            }
            Stmt::ForOf { left, right, body } => {
                self.exec_for_of(left, right, body, Some(label), env, this_val)
            }
            other => match self.exec_stmt(other, env, this_val)? {
                Flow::Break(Some(ref l)) if l == label => Ok(Flow::Normal(JsValue::Undefined)),
                flow => Ok(flow),
            },
        }
    }

    pub(crate) fn exec_while(
        &mut self,
        cond: &Expr,
        body: &Stmt,
        label: Option<&str>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        loop {
            self.budget.tick()?;
            let cv = match self.eval_expr_flow(cond, env, this_val)? {
                Flow::Normal(v) => v,
                other => return Ok(other),
            };
            if !cv.to_boolean() {
                break;
            }
            match self.exec_stmt(body, env, this_val)? {
                Flow::Normal(_) | Flow::Continue(None) => {}
                Flow::Continue(Some(ref l)) if label == Some(l.as_str()) => {}
                Flow::Break(None) => break,
                Flow::Break(Some(ref l)) if label == Some(l.as_str()) => break,
                other => return Ok(other),
            }
        }
        Ok(Flow::Normal(JsValue::Undefined))
    }

    pub(crate) fn exec_do_while(
        &mut self,
        body: &Stmt,
        cond: &Expr,
        label: Option<&str>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        loop {
            self.budget.tick()?;
            match self.exec_stmt(body, env, this_val)? {
                Flow::Normal(_) | Flow::Continue(None) => {}
                Flow::Continue(Some(ref l)) if label == Some(l.as_str()) => {}
                Flow::Break(None) => break,
                Flow::Break(Some(ref l)) if label == Some(l.as_str()) => break,
                other => return Ok(other),
            }
            let cv = match self.eval_expr_flow(cond, env, this_val)? {
                Flow::Normal(v) => v,
                other => return Ok(other),
            };
            if !cv.to_boolean() {
                break;
            }
        }
        Ok(Flow::Normal(JsValue::Undefined))
    }

    #[allow(clippy::too_many_arguments)]
    pub(crate) fn exec_for(
        &mut self,
        init: Option<&ForInit>,
        cond: Option<&Expr>,
        update: Option<&Expr>,
        body: &Stmt,
        label: Option<&str>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let loop_env = EnvFrame::new_child(env, false);
        if let Some(init) = init {
            match init {
                ForInit::VarDecl { kind, decls } => {
                    for d in decls {
                        let val = match &d.init {
                            Some(e) => match self.eval_expr_flow(e, &loop_env, this_val)? {
                                Flow::Normal(v) => v,
                                other => return Ok(other),
                            },
                            None => JsValue::Undefined,
                        };
                        if let Some(t) =
                            self.bind_pattern(&d.pattern, val, Some(*kind), &loop_env, this_val)?
                        {
                            return Ok(Flow::Throw(t));
                        }
                    }
                }
                ForInit::Expr(e) => match self.eval_expr_flow(e, &loop_env, this_val)? {
                    Flow::Normal(_) => {}
                    other => return Ok(other),
                },
            }
        }
        loop {
            self.budget.tick()?;
            if let Some(c) = cond {
                let cv = match self.eval_expr_flow(c, &loop_env, this_val)? {
                    Flow::Normal(v) => v,
                    other => return Ok(other),
                };
                if !cv.to_boolean() {
                    break;
                }
            }
            match self.exec_stmt(body, &loop_env, this_val)? {
                Flow::Normal(_) | Flow::Continue(None) => {}
                Flow::Continue(Some(ref l)) if label == Some(l.as_str()) => {}
                Flow::Break(None) => break,
                Flow::Break(Some(ref l)) if label == Some(l.as_str()) => break,
                other => return Ok(other),
            }
            if let Some(u) = update {
                match self.eval_expr_flow(u, &loop_env, this_val)? {
                    Flow::Normal(_) => {}
                    other => return Ok(other),
                }
            }
        }
        Ok(Flow::Normal(JsValue::Undefined))
    }

    pub(crate) fn exec_for_in(
        &mut self,
        left: &ForEachLeft,
        right: &Expr,
        body: &Stmt,
        label: Option<&str>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let obj = match self.eval_expr_flow(right, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        let keys = enumerable_keys(self, &obj)?;
        for key in keys {
            self.budget.tick()?;
            let iter_env = EnvFrame::new_child(env, false);
            let kv = self.make_string(key)?;
            if let Some(t) = self.assign_foreach_left(left, kv, &iter_env, this_val)? {
                return Ok(Flow::Throw(t));
            }
            match self.exec_stmt(body, &iter_env, this_val)? {
                Flow::Normal(_) | Flow::Continue(None) => {}
                Flow::Continue(Some(ref l)) if label == Some(l.as_str()) => {}
                Flow::Break(None) => break,
                Flow::Break(Some(ref l)) if label == Some(l.as_str()) => break,
                other => return Ok(other),
            }
        }
        Ok(Flow::Normal(JsValue::Undefined))
    }

    pub(crate) fn exec_for_of(
        &mut self,
        left: &ForEachLeft,
        right: &Expr,
        body: &Stmt,
        label: Option<&str>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let iter_val = match self.eval_expr_flow(right, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        let items = self.collect_iterable(&iter_val)?;
        for item in items {
            self.budget.tick()?;
            let iter_env = EnvFrame::new_child(env, false);
            if let Some(t) = self.assign_foreach_left(left, item, &iter_env, this_val)? {
                return Ok(Flow::Throw(t));
            }
            match self.exec_stmt(body, &iter_env, this_val)? {
                Flow::Normal(_) | Flow::Continue(None) => {}
                Flow::Continue(Some(ref l)) if label == Some(l.as_str()) => {}
                Flow::Break(None) => break,
                Flow::Break(Some(ref l)) if label == Some(l.as_str()) => break,
                other => return Ok(other),
            }
        }
        Ok(Flow::Normal(JsValue::Undefined))
    }

    fn assign_foreach_left(
        &mut self,
        left: &ForEachLeft,
        val: JsValue,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Option<JsValue>> {
        match left {
            ForEachLeft::VarDecl { kind, pattern } => {
                self.bind_pattern(pattern, val, Some(*kind), env, this_val)
            }
            ForEachLeft::Target(Expr::Ident(name)) => {
                env::set_var(env, name, val)?;
                Ok(None)
            }
            ForEachLeft::Target(Expr::Member { object, property, .. }) => {
                let target =
                    AssignTarget::Member { object: object.clone(), property: property.clone() };
                match self.assign_target(&target, val, env, this_val)? {
                    Flow::Throw(t) => Ok(Some(t)),
                    _ => Ok(None),
                }
            }
            ForEachLeft::Target(_) => Err(JsError::syntax("invalid for-in/of target")),
        }
    }

    pub(crate) fn exec_switch(
        &mut self,
        discriminant: &Expr,
        cases: &[SwitchCase],
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let disc = match self.eval_expr_flow(discriminant, env, this_val)? {
            Flow::Normal(v) => v,
            other => return Ok(other),
        };
        let sw_env = EnvFrame::new_child(env, false);
        let mut match_idx: Option<usize> = None;
        let mut default_idx: Option<usize> = None;
        for (i, clause) in cases.iter().enumerate() {
            match &clause.test {
                Some(test_expr) => {
                    let tv = match self.eval_expr_flow(test_expr, &sw_env, this_val)? {
                        Flow::Normal(v) => v,
                        other => return Ok(other),
                    };
                    if strict_eq(&disc, &tv) {
                        match_idx = Some(i);
                        break;
                    }
                }
                None => default_idx = Some(i),
            }
        }
        let Some(start) = match_idx.or(default_idx) else {
            return Ok(Flow::Normal(JsValue::Undefined));
        };
        for clause in cases.get(start..).unwrap_or(&[]) {
            match self.exec_stmts(&clause.body, &sw_env, this_val)? {
                Flow::Normal(_) => {}
                Flow::Break(None) => return Ok(Flow::Normal(JsValue::Undefined)),
                other => return Ok(other),
            }
        }
        Ok(Flow::Normal(JsValue::Undefined))
    }

    pub(crate) fn exec_try(
        &mut self,
        body: &[Stmt],
        catch: Option<&(Option<Pattern>, Vec<Stmt>)>,
        finally: Option<&[Stmt]>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Flow> {
        let try_env = EnvFrame::new_child(env, false);
        let mut outcome = match self.exec_stmts(body, &try_env, this_val) {
            Ok(flow) => Ok(flow),
            Err(err) if !err.is_fatal_abort() => {
                let err_val = self.make_error_value("Error", err.message())?;
                Ok(Flow::Throw(err_val))
            }
            Err(fatal) => Err(fatal),
        };
        if let Ok(Flow::Throw(thrown)) = outcome {
            if let Some((param, handler)) = catch {
                let catch_env = EnvFrame::new_child(env, false);
                if let Some(pat) = param {
                    if let Some(t) =
                        self.bind_pattern(pat, thrown, Some(VarKind::Let), &catch_env, this_val)?
                    {
                        outcome = Ok(Flow::Throw(t));
                    } else {
                        outcome = self.exec_stmts(handler, &catch_env, this_val);
                    }
                } else {
                    outcome = self.exec_stmts(handler, &catch_env, this_val);
                }
            } else {
                outcome = Ok(Flow::Throw(thrown));
            }
        }
        if let Some(fin) = finally {
            if let Err(ref e) = outcome {
                if e.is_fatal_abort() {
                    return outcome;
                }
            }
            let fin_env = EnvFrame::new_child(env, false);
            match self.exec_stmts(fin, &fin_env, this_val)? {
                Flow::Normal(_) => {}
                override_flow => return Ok(override_flow),
            }
        }
        outcome
    }

    pub(crate) fn bind_pattern(
        &mut self,
        pattern: &Pattern,
        val: JsValue,
        decl: Option<VarKind>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Option<JsValue>> {
        self.budget.enter_eval()?;
        let res = self.bind_pattern_inner(pattern, val, decl, env, this_val);
        self.budget.exit_eval();
        res
    }

    fn bind_pattern_inner(
        &mut self,
        pattern: &Pattern,
        val: JsValue,
        decl: Option<VarKind>,
        env: &Env,
        this_val: &JsValue,
    ) -> JsResult<Option<JsValue>> {
        match pattern {
            Pattern::Ident(name) => {
                match decl {
                    Some(VarKind::Var) => env::declare_var(env, name, val),
                    Some(VarKind::Let) => env::declare_lexical(env, name, val, false),
                    Some(VarKind::Const) => env::declare_lexical(env, name, val, true),
                    None => env::set_var(env, name, val)?,
                }
                Ok(None)
            }
            Pattern::Array { elems, rest } => {
                let items = self.collect_iterable(&val)?;
                for (i, slot) in elems.iter().enumerate() {
                    let Some(pe) = slot else { continue };
                    let mut v = items.get(i).cloned().unwrap_or(JsValue::Undefined);
                    if matches!(v, JsValue::Undefined) {
                        if let Some(def) = &pe.default {
                            v = match self.eval_expr_flow(def, env, this_val)? {
                                Flow::Normal(dv) => dv,
                                Flow::Throw(t) => return Ok(Some(t)),
                                _ => JsValue::Undefined,
                            };
                        }
                    }
                    if let Some(t) = self.bind_pattern(&pe.pattern, v, decl, env, this_val)? {
                        return Ok(Some(t));
                    }
                }
                if let Some(rpat) = rest {
                    let tail = items.get(elems.len()..).map(|s| s.to_vec()).unwrap_or_default();
                    let arr = self.make_array(tail)?;
                    if let Some(t) = self.bind_pattern(rpat, arr, decl, env, this_val)? {
                        return Ok(Some(t));
                    }
                }
                Ok(None)
            }
            Pattern::Object { props, rest } => {
                let mut used_keys = Vec::new();
                for prop in props {
                    let key_str = match &prop.key {
                        PropKey::Static(s) => s.clone(),
                        PropKey::Computed(e) => match self.eval_expr_flow(e, env, this_val)? {
                            Flow::Normal(v) => v.to_js_string(),
                            Flow::Throw(t) => return Ok(Some(t)),
                            _ => String::new(),
                        },
                    };
                    used_keys.push(key_str.clone());
                    let mut v = self.get_property(&val, &key_str)?;
                    if matches!(v, JsValue::Undefined) {
                        if let Some(def) = &prop.default {
                            v = match self.eval_expr_flow(def, env, this_val)? {
                                Flow::Normal(dv) => dv,
                                Flow::Throw(t) => return Ok(Some(t)),
                                _ => JsValue::Undefined,
                            };
                        }
                    }
                    if let Some(t) = self.bind_pattern(&prop.pattern, v, decl, env, this_val)? {
                        return Ok(Some(t));
                    }
                }
                if let Some(rest_name) = rest {
                    let rest_obj = self.make_object()?;
                    if let JsValue::Object(src) = &val {
                        let pairs: Vec<(String, JsValue)> = src
                            .borrow()
                            .props
                            .iter()
                            .filter(|(k, _)| !used_keys.contains(k))
                            .map(|(k, v)| (k.clone(), v.clone()))
                            .collect();
                        let mut rb = rest_obj.borrow_mut();
                        for (k, v) in pairs {
                            rb.set(k, v)?;
                        }
                    }
                    let _ = self.bind_pattern(
                        &Pattern::Ident(rest_name.clone()),
                        JsValue::Object(rest_obj),
                        decl,
                        env,
                        this_val,
                    )?;
                }
                Ok(None)
            }
        }
    }
}
