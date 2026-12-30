//! Parameter, destructuring pattern, property key, and assignment-target conversion helpers.

use crate::ast::{
    ArrayElem, AssignOp, AssignTarget, Expr, ObjPatProp, ObjectProp, Param, Pattern, PatternElem,
    PropKey,
};
use crate::error::{JsError, JsResult};
use crate::parser::{Parser, MAX_PARSE_DEPTH};
use crate::token::{Punct, TokenKind};

impl Parser<'_> {
    pub(crate) fn parse_params(&mut self) -> JsResult<Vec<Param>> {
        self.expect_punct(Punct::LParen)?;
        let mut params = Vec::new();
        while !self.at_punct(Punct::RParen) && !self.at_eof() {
            let rest = self.eat_punct(Punct::DotDotDot);
            let pattern = self.parse_pattern()?;
            let default = if !rest && self.eat_punct(Punct::Eq) {
                Some(self.parse_assign_expr(true)?)
            } else {
                None
            };
            params.push(Param { pattern, default, rest });
            if !self.eat_punct(Punct::Comma) {
                break;
            }
        }
        self.expect_punct(Punct::RParen)?;
        Ok(params)
    }

    pub(crate) fn parse_pattern(&mut self) -> JsResult<Pattern> {
        self.enter()?;
        let res = self.parse_pattern_inner();
        self.exit();
        res
    }

    fn parse_pattern_inner(&mut self) -> JsResult<Pattern> {
        if self.eat_punct(Punct::LBracket) {
            let mut elems = Vec::new();
            let mut rest = None;
            while !self.at_punct(Punct::RBracket) && !self.at_eof() {
                if self.eat_punct(Punct::Comma) {
                    elems.push(None);
                    continue;
                }
                if self.eat_punct(Punct::DotDotDot) {
                    rest = Some(Box::new(self.parse_pattern()?));
                    let _ = self.eat_punct(Punct::Comma);
                    break;
                }
                let pat = self.parse_pattern()?;
                let default = if self.eat_punct(Punct::Eq) {
                    Some(self.parse_assign_expr(true)?)
                } else {
                    None
                };
                elems.push(Some(PatternElem { pattern: pat, default }));
                if !self.eat_punct(Punct::Comma) {
                    break;
                }
            }
            self.expect_punct(Punct::RBracket)?;
            return Ok(Pattern::Array { elems, rest });
        }
        if self.eat_punct(Punct::LBrace) {
            let mut props = Vec::new();
            let mut rest = None;
            while !self.at_punct(Punct::RBrace) && !self.at_eof() {
                if self.eat_punct(Punct::DotDotDot) {
                    rest = Some(self.parse_ident_name()?);
                    let _ = self.eat_punct(Punct::Comma);
                    break;
                }
                let key = self.parse_prop_key()?;
                let pattern = if self.eat_punct(Punct::Colon) {
                    self.parse_pattern()?
                } else if let PropKey::Static(ref name) = key {
                    Pattern::Ident(name.clone())
                } else {
                    return Err(JsError::syntax("computed destructuring key requires ':'"));
                };
                let default = if self.eat_punct(Punct::Eq) {
                    Some(self.parse_assign_expr(true)?)
                } else {
                    None
                };
                props.push(ObjPatProp { key, pattern, default });
                if !self.eat_punct(Punct::Comma) {
                    break;
                }
            }
            self.expect_punct(Punct::RBrace)?;
            return Ok(Pattern::Object { props, rest });
        }
        Ok(Pattern::Ident(self.parse_ident_name()?))
    }

    pub(crate) fn parse_prop_key(&mut self) -> JsResult<PropKey> {
        if self.eat_punct(Punct::LBracket) {
            let expr = self.parse_assign_expr(true)?;
            self.expect_punct(Punct::RBracket)?;
            return Ok(PropKey::Computed(Box::new(expr)));
        }
        let tok = self.bump();
        match tok.kind {
            TokenKind::Ident(s) | TokenKind::Str(s) => Ok(PropKey::Static(s)),
            TokenKind::Kw(kw) => Ok(PropKey::Static(kw.as_str().to_string())),
            TokenKind::Number(n) => Ok(PropKey::Static(crate::value::format_number(n))),
            other => Err(JsError::syntax(format!(
                "expected property key, got {:?} at {}:{}",
                other, tok.span.line, tok.span.col
            ))),
        }
    }
}

pub(crate) fn expr_to_assign_target(expr: Expr) -> JsResult<AssignTarget> {
    match expr {
        Expr::Ident(s) => Ok(AssignTarget::Ident(s)),
        Expr::Member { object, property, optional: false } => {
            Ok(AssignTarget::Member { object, property })
        }
        Expr::Array(_) | Expr::Object(_) => Ok(AssignTarget::Pattern(expr_to_pattern(expr, 0)?)),
        _ => Err(JsError::syntax("invalid assignment target")),
    }
}

fn expr_to_pattern(expr: Expr, depth: usize) -> JsResult<Pattern> {
    if depth >= MAX_PARSE_DEPTH {
        return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
    }
    match expr {
        Expr::Ident(s) => Ok(Pattern::Ident(s)),
        Expr::Array(elems) => {
            let mut out = Vec::new();
            let mut rest = None;
            for elem in elems {
                match elem {
                    ArrayElem::Hole => out.push(None),
                    ArrayElem::Spread(e) => rest = Some(Box::new(expr_to_pattern(e, depth + 1)?)),
                    ArrayElem::Expr(Expr::Assign { op: AssignOp::Assign, left, right }) => {
                        let pat = match left {
                            AssignTarget::Ident(s) => Pattern::Ident(s),
                            AssignTarget::Pattern(p) => p,
                            AssignTarget::Member { .. } => {
                                return Err(JsError::syntax("invalid destructuring target"));
                            }
                        };
                        out.push(Some(PatternElem { pattern: pat, default: Some(*right) }));
                    }
                    ArrayElem::Expr(e) => {
                        out.push(Some(PatternElem {
                            pattern: expr_to_pattern(e, depth + 1)?,
                            default: None,
                        }));
                    }
                }
            }
            Ok(Pattern::Array { elems: out, rest })
        }
        Expr::Object(props) => {
            let mut out = Vec::new();
            let mut rest = None;
            for prop in props {
                match prop {
                    ObjectProp::Spread(Expr::Ident(s)) => rest = Some(s),
                    ObjectProp::Spread(_) => {
                        return Err(JsError::syntax("object rest target must be identifier"));
                    }
                    ObjectProp::Prop { key, value } => {
                        let (pat, default) = match value {
                            Expr::Assign { op: AssignOp::Assign, left, right } => {
                                let p = match left {
                                    AssignTarget::Ident(s) => Pattern::Ident(s),
                                    AssignTarget::Pattern(p) => p,
                                    AssignTarget::Member { .. } => {
                                        return Err(JsError::syntax(
                                            "invalid destructuring target",
                                        ));
                                    }
                                };
                                (p, Some(*right))
                            }
                            other => (expr_to_pattern(other, depth + 1)?, None),
                        };
                        out.push(ObjPatProp { key, pattern: pat, default });
                    }
                }
            }
            Ok(Pattern::Object { props: out, rest })
        }
        _ => Err(JsError::syntax("invalid destructuring assignment target")),
    }
}
