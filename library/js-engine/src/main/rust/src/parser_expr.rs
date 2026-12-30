//! Expression parser (Pratt precedence climbing + arrows, literals, postfix chains).

use crate::ast::{
    ArrayElem, AssignOp, BinaryOp, CallArg, Expr, LogicalOp, MemberProp, ObjectProp, PropKey,
    UnaryOp, UpdateOp,
};
use crate::error::{JsError, JsResult};
use crate::parser::{Parser, MAX_CHAIN_DEPTH};
use crate::parser_pat::expr_to_assign_target;
use crate::token::{Keyword, Punct, TokenKind};

impl Parser<'_> {
    pub(crate) fn parse_expr(&mut self) -> JsResult<Expr> {
        self.parse_expr_with_in(true)
    }

    pub(crate) fn parse_expr_with_in(&mut self, allow_in: bool) -> JsResult<Expr> {
        let first = self.parse_assign_expr(allow_in)?;
        if !self.at_punct(Punct::Comma) {
            return Ok(first);
        }
        let mut items = vec![first];
        while self.eat_punct(Punct::Comma) {
            items.push(self.parse_assign_expr(allow_in)?);
        }
        Ok(Expr::Sequence(items))
    }

    pub(crate) fn parse_assign_expr(&mut self, allow_in: bool) -> JsResult<Expr> {
        self.enter()?;
        let res = self.parse_assign_expr_inner(allow_in);
        self.exit();
        res
    }

    fn parse_assign_expr_inner(&mut self, allow_in: bool) -> JsResult<Expr> {
        if let Some(arrow) = self.try_parse_arrow()? {
            return Ok(arrow);
        }
        let lhs = self.parse_conditional_expr(allow_in)?;
        if let Some(op) = self.peek_assign_op() {
            let _ = self.bump();
            let target = expr_to_assign_target(lhs)?;
            let rhs = self.parse_assign_expr(allow_in)?;
            return Ok(Expr::Assign { op, left: target, right: Box::new(rhs) });
        }
        Ok(lhs)
    }

    fn peek_assign_op(&self) -> Option<AssignOp> {
        match self.cur().kind {
            TokenKind::Punct(Punct::Eq) => Some(AssignOp::Assign),
            TokenKind::Punct(Punct::PlusEq) => Some(AssignOp::Add),
            TokenKind::Punct(Punct::MinusEq) => Some(AssignOp::Sub),
            TokenKind::Punct(Punct::StarEq) => Some(AssignOp::Mul),
            TokenKind::Punct(Punct::SlashEq) => Some(AssignOp::Div),
            TokenKind::Punct(Punct::PercentEq) => Some(AssignOp::Mod),
            TokenKind::Punct(Punct::StarStarEq) => Some(AssignOp::Pow),
            TokenKind::Punct(Punct::ShlEq) => Some(AssignOp::Shl),
            TokenKind::Punct(Punct::ShrEq) => Some(AssignOp::Shr),
            TokenKind::Punct(Punct::UShrEq) => Some(AssignOp::UShr),
            TokenKind::Punct(Punct::BitAndEq) => Some(AssignOp::BitAnd),
            TokenKind::Punct(Punct::BitOrEq) => Some(AssignOp::BitOr),
            TokenKind::Punct(Punct::BitXorEq) => Some(AssignOp::BitXor),
            TokenKind::Punct(Punct::AndAndEq) => Some(AssignOp::And),
            TokenKind::Punct(Punct::OrOrEq) => Some(AssignOp::Or),
            TokenKind::Punct(Punct::NullishEq) => Some(AssignOp::Nullish),
            _ => None,
        }
    }

    fn parse_conditional_expr(&mut self, allow_in: bool) -> JsResult<Expr> {
        let cond = self.parse_binary_expr(1, allow_in)?;
        if self.eat_punct(Punct::Question) {
            let then_expr = self.parse_assign_expr(true)?;
            self.expect_punct(Punct::Colon)?;
            let else_expr = self.parse_assign_expr(allow_in)?;
            return Ok(Expr::Conditional {
                cond: Box::new(cond),
                then_expr: Box::new(then_expr),
                else_expr: Box::new(else_expr),
            });
        }
        Ok(cond)
    }

    fn parse_binary_expr(&mut self, min_prec: u8, allow_in: bool) -> JsResult<Expr> {
        let mut lhs = self.parse_unary_expr()?;
        let mut chain_depth = 0usize;
        while let Some((prec, right_assoc, op)) = self.peek_bin_op(allow_in) {
            if prec < min_prec {
                break;
            }
            self.tick()?;
            chain_depth += 1;
            if self.depth.saturating_add(chain_depth) > MAX_CHAIN_DEPTH {
                return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
            }
            let _ = self.bump();
            let next_min = if right_assoc { prec } else { prec + 1 };
            self.enter()?;
            let rhs = self.parse_binary_expr(next_min, allow_in);
            self.exit();
            let rhs = rhs?;
            lhs = match op {
                BinOrLog::Bin(b) => {
                    Expr::Binary { op: b, left: Box::new(lhs), right: Box::new(rhs) }
                }
                BinOrLog::Log(l) => {
                    Expr::Logical { op: l, left: Box::new(lhs), right: Box::new(rhs) }
                }
            };
        }
        Ok(lhs)
    }

    fn peek_bin_op(&self, allow_in: bool) -> Option<(u8, bool, BinOrLog)> {
        let out = match self.cur().kind {
            TokenKind::Punct(Punct::Nullish) => (1, false, BinOrLog::Log(LogicalOp::Nullish)),
            TokenKind::Punct(Punct::OrOr) => (2, false, BinOrLog::Log(LogicalOp::Or)),
            TokenKind::Punct(Punct::AndAnd) => (3, false, BinOrLog::Log(LogicalOp::And)),
            TokenKind::Punct(Punct::BitOr) => (4, false, BinOrLog::Bin(BinaryOp::BitOr)),
            TokenKind::Punct(Punct::BitXor) => (5, false, BinOrLog::Bin(BinaryOp::BitXor)),
            TokenKind::Punct(Punct::BitAnd) => (6, false, BinOrLog::Bin(BinaryOp::BitAnd)),
            TokenKind::Punct(Punct::EqEq) => (7, false, BinOrLog::Bin(BinaryOp::Eq)),
            TokenKind::Punct(Punct::NotEq) => (7, false, BinOrLog::Bin(BinaryOp::NotEq)),
            TokenKind::Punct(Punct::EqEqEq) => (7, false, BinOrLog::Bin(BinaryOp::StrictEq)),
            TokenKind::Punct(Punct::NotEqEq) => (7, false, BinOrLog::Bin(BinaryOp::StrictNotEq)),
            TokenKind::Punct(Punct::Lt) => (8, false, BinOrLog::Bin(BinaryOp::Lt)),
            TokenKind::Punct(Punct::LtEq) => (8, false, BinOrLog::Bin(BinaryOp::LtEq)),
            TokenKind::Punct(Punct::Gt) => (8, false, BinOrLog::Bin(BinaryOp::Gt)),
            TokenKind::Punct(Punct::GtEq) => (8, false, BinOrLog::Bin(BinaryOp::GtEq)),
            TokenKind::Kw(Keyword::Instanceof) => (8, false, BinOrLog::Bin(BinaryOp::Instanceof)),
            TokenKind::Kw(Keyword::In) if allow_in => (8, false, BinOrLog::Bin(BinaryOp::In)),
            TokenKind::Punct(Punct::Shl) => (9, false, BinOrLog::Bin(BinaryOp::Shl)),
            TokenKind::Punct(Punct::Shr) => (9, false, BinOrLog::Bin(BinaryOp::Shr)),
            TokenKind::Punct(Punct::UShr) => (9, false, BinOrLog::Bin(BinaryOp::UShr)),
            TokenKind::Punct(Punct::Plus) => (10, false, BinOrLog::Bin(BinaryOp::Add)),
            TokenKind::Punct(Punct::Minus) => (10, false, BinOrLog::Bin(BinaryOp::Sub)),
            TokenKind::Punct(Punct::Star) => (11, false, BinOrLog::Bin(BinaryOp::Mul)),
            TokenKind::Punct(Punct::Slash) => (11, false, BinOrLog::Bin(BinaryOp::Div)),
            TokenKind::Punct(Punct::Percent) => (11, false, BinOrLog::Bin(BinaryOp::Mod)),
            TokenKind::Punct(Punct::StarStar) => (12, true, BinOrLog::Bin(BinaryOp::Pow)),
            _ => return None,
        };
        Some(out)
    }

    fn parse_unary_expr(&mut self) -> JsResult<Expr> {
        let unary_op = match self.cur().kind {
            TokenKind::Punct(Punct::Plus) => Some(UnaryOp::Plus),
            TokenKind::Punct(Punct::Minus) => Some(UnaryOp::Minus),
            TokenKind::Punct(Punct::Not) => Some(UnaryOp::Not),
            TokenKind::Punct(Punct::BitNot) => Some(UnaryOp::BitNot),
            TokenKind::Kw(Keyword::Typeof) => Some(UnaryOp::Typeof),
            TokenKind::Kw(Keyword::Void) => Some(UnaryOp::Void),
            TokenKind::Kw(Keyword::Delete) => Some(UnaryOp::Delete),
            _ => None,
        };
        if let Some(op) = unary_op {
            let _ = self.bump();
            self.enter()?;
            let expr = self.parse_unary_expr();
            self.exit();
            return Ok(Expr::Unary { op, expr: Box::new(expr?) });
        }
        if self.eat_punct(Punct::PlusPlus) {
            self.enter()?;
            let expr = self.parse_unary_expr();
            self.exit();
            return Ok(Expr::Update { op: UpdateOp::Inc, prefix: true, expr: Box::new(expr?) });
        }
        if self.eat_punct(Punct::MinusMinus) {
            self.enter()?;
            let expr = self.parse_unary_expr();
            self.exit();
            return Ok(Expr::Update { op: UpdateOp::Dec, prefix: true, expr: Box::new(expr?) });
        }
        self.parse_postfix_expr()
    }

    fn parse_postfix_expr(&mut self) -> JsResult<Expr> {
        let expr = self.parse_lhs_expr()?;
        if !self.cur().line_before {
            if self.eat_punct(Punct::PlusPlus) {
                return Ok(Expr::Update { op: UpdateOp::Inc, prefix: false, expr: Box::new(expr) });
            }
            if self.eat_punct(Punct::MinusMinus) {
                return Ok(Expr::Update { op: UpdateOp::Dec, prefix: false, expr: Box::new(expr) });
            }
        }
        Ok(expr)
    }

    fn parse_lhs_expr(&mut self) -> JsResult<Expr> {
        let mut expr = if self.eat_kw(Keyword::New) {
            self.parse_new_expr()?
        } else {
            self.parse_primary_expr()?
        };
        let mut chain_depth = 0usize;
        loop {
            if self.eat_punct(Punct::Dot) {
                chain_depth += 1;
                if self.depth.saturating_add(chain_depth) > MAX_CHAIN_DEPTH {
                    return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
                }
                let name = self.parse_prop_name_ident()?;
                expr = Expr::Member {
                    object: Box::new(expr),
                    property: MemberProp::Ident(name),
                    optional: false,
                };
            } else if self.eat_punct(Punct::LBracket) {
                chain_depth += 1;
                if self.depth.saturating_add(chain_depth) > MAX_CHAIN_DEPTH {
                    return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
                }
                let key = self.parse_expr()?;
                self.expect_punct(Punct::RBracket)?;
                expr = Expr::Member {
                    object: Box::new(expr),
                    property: MemberProp::Computed(Box::new(key)),
                    optional: false,
                };
            } else if self.eat_punct(Punct::QuestionDot) {
                chain_depth += 1;
                if self.depth.saturating_add(chain_depth) > MAX_CHAIN_DEPTH {
                    return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
                }
                if self.eat_punct(Punct::LBracket) {
                    let key = self.parse_expr()?;
                    self.expect_punct(Punct::RBracket)?;
                    expr = Expr::Member {
                        object: Box::new(expr),
                        property: MemberProp::Computed(Box::new(key)),
                        optional: true,
                    };
                } else if self.at_punct(Punct::LParen) {
                    let args = self.parse_call_args()?;
                    expr = Expr::Call { callee: Box::new(expr), args, optional: true };
                } else {
                    let name = self.parse_prop_name_ident()?;
                    expr = Expr::Member {
                        object: Box::new(expr),
                        property: MemberProp::Ident(name),
                        optional: true,
                    };
                }
            } else if self.at_punct(Punct::LParen) {
                chain_depth += 1;
                if self.depth.saturating_add(chain_depth) > MAX_CHAIN_DEPTH {
                    return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
                }
                let args = self.parse_call_args()?;
                expr = Expr::Call { callee: Box::new(expr), args, optional: false };
            } else {
                break;
            }
        }
        Ok(expr)
    }

    fn parse_new_expr(&mut self) -> JsResult<Expr> {
        self.enter()?;
        let res = self.parse_new_expr_inner();
        self.exit();
        res
    }

    fn parse_new_expr_inner(&mut self) -> JsResult<Expr> {
        let mut callee = if self.eat_kw(Keyword::New) {
            self.parse_new_expr()?
        } else {
            self.parse_primary_expr()?
        };
        let mut chain_depth = 0usize;
        loop {
            if self.eat_punct(Punct::Dot) {
                chain_depth += 1;
                if self.depth.saturating_add(chain_depth) > MAX_CHAIN_DEPTH {
                    return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
                }
                let name = self.parse_prop_name_ident()?;
                callee = Expr::Member {
                    object: Box::new(callee),
                    property: MemberProp::Ident(name),
                    optional: false,
                };
            } else if self.eat_punct(Punct::LBracket) {
                chain_depth += 1;
                if self.depth.saturating_add(chain_depth) > MAX_CHAIN_DEPTH {
                    return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
                }
                let key = self.parse_expr()?;
                self.expect_punct(Punct::RBracket)?;
                callee = Expr::Member {
                    object: Box::new(callee),
                    property: MemberProp::Computed(Box::new(key)),
                    optional: false,
                };
            } else {
                break;
            }
        }
        let args = if self.at_punct(Punct::LParen) { self.parse_call_args()? } else { Vec::new() };
        Ok(Expr::New { callee: Box::new(callee), args })
    }

    fn parse_call_args(&mut self) -> JsResult<Vec<CallArg>> {
        self.expect_punct(Punct::LParen)?;
        let mut args = Vec::new();
        while !self.at_punct(Punct::RParen) && !self.at_eof() {
            if self.eat_punct(Punct::DotDotDot) {
                args.push(CallArg::Spread(self.parse_assign_expr(true)?));
            } else {
                args.push(CallArg::Expr(self.parse_assign_expr(true)?));
            }
            if !self.eat_punct(Punct::Comma) {
                break;
            }
        }
        self.expect_punct(Punct::RParen)?;
        Ok(args)
    }

    fn parse_primary_expr(&mut self) -> JsResult<Expr> {
        if self.at_kw(Keyword::Async)
            && self.peek(1).kind == TokenKind::Kw(Keyword::Function)
            && !self.peek(1).line_before
        {
            let _ = self.bump();
            return self.parse_function_expr(true);
        }
        if self.at_kw(Keyword::Function) {
            return self.parse_function_expr(false);
        }
        let tok = self.bump();
        match tok.kind {
            TokenKind::Number(n) => Ok(Expr::Number(n)),
            TokenKind::Str(s) => Ok(Expr::Str(s)),
            TokenKind::TemplateNoSub(s) => {
                Ok(Expr::Template { quasis: vec![s], exprs: Vec::new() })
            }
            TokenKind::TemplateHead(head) => self.parse_template_rest(head),
            TokenKind::Regex { pattern, flags } => Ok(Expr::Regex { pattern, flags }),
            TokenKind::Kw(Keyword::True) => Ok(Expr::Bool(true)),
            TokenKind::Kw(Keyword::False) => Ok(Expr::Bool(false)),
            TokenKind::Kw(Keyword::Null) => Ok(Expr::Null),
            TokenKind::Kw(Keyword::This) => Ok(Expr::This),
            TokenKind::Ident(s) => Ok(Expr::Ident(s)),
            TokenKind::Kw(Keyword::Async) => Ok(Expr::Ident("async".to_string())),
            TokenKind::Kw(Keyword::Of) => Ok(Expr::Ident("of".to_string())),
            TokenKind::Punct(Punct::LParen) => {
                let expr = self.parse_expr()?;
                self.expect_punct(Punct::RParen)?;
                Ok(expr)
            }
            TokenKind::Punct(Punct::LBracket) => self.parse_array_literal(),
            TokenKind::Punct(Punct::LBrace) => self.parse_object_literal(),
            other => Err(JsError::syntax(format!(
                "unexpected token {:?} at {}:{}",
                other, tok.span.line, tok.span.col
            ))),
        }
    }

    fn parse_function_expr(&mut self, is_async: bool) -> JsResult<Expr> {
        let _ = self.bump();
        let name = if matches!(self.cur().kind, TokenKind::Ident(_)) {
            Some(self.parse_ident_name()?)
        } else {
            None
        };
        let params = self.parse_params()?;
        let body = self.parse_block_stmts()?;
        Ok(Expr::Function { name, params, body, is_async })
    }

    fn parse_template_rest(&mut self, head: String) -> JsResult<Expr> {
        let mut quasis = vec![head];
        let mut exprs = Vec::new();
        loop {
            exprs.push(self.parse_expr()?);
            let tok = self.bump();
            match tok.kind {
                TokenKind::TemplateMiddle(s) => quasis.push(s),
                TokenKind::TemplateTail(s) => {
                    quasis.push(s);
                    break;
                }
                other => {
                    return Err(JsError::syntax(format!(
                        "expected template continuation, got {:?}",
                        other
                    )));
                }
            }
        }
        Ok(Expr::Template { quasis, exprs })
    }

    fn parse_array_literal(&mut self) -> JsResult<Expr> {
        let mut elems = Vec::new();
        while !self.at_punct(Punct::RBracket) && !self.at_eof() {
            if self.eat_punct(Punct::Comma) {
                elems.push(ArrayElem::Hole);
                continue;
            }
            if self.eat_punct(Punct::DotDotDot) {
                elems.push(ArrayElem::Spread(self.parse_assign_expr(true)?));
            } else {
                elems.push(ArrayElem::Expr(self.parse_assign_expr(true)?));
            }
            if !self.eat_punct(Punct::Comma) {
                break;
            }
        }
        self.expect_punct(Punct::RBracket)?;
        Ok(Expr::Array(elems))
    }

    fn parse_object_literal(&mut self) -> JsResult<Expr> {
        let mut props = Vec::new();
        while !self.at_punct(Punct::RBrace) && !self.at_eof() {
            if self.eat_punct(Punct::DotDotDot) {
                props.push(ObjectProp::Spread(self.parse_assign_expr(true)?));
            } else {
                let key = self.parse_prop_key()?;
                let value = if self.eat_punct(Punct::Colon) {
                    self.parse_assign_expr(true)?
                } else if self.at_punct(Punct::LParen) {
                    let params = self.parse_params()?;
                    let body = self.parse_block_stmts()?;
                    Expr::Function { name: None, params, body, is_async: false }
                } else if let PropKey::Static(ref name) = key {
                    Expr::Ident(name.clone())
                } else {
                    return Err(JsError::syntax("computed object property requires ':'"));
                };
                props.push(ObjectProp::Prop { key, value });
            }
            if !self.eat_punct(Punct::Comma) {
                break;
            }
        }
        self.expect_punct(Punct::RBrace)?;
        Ok(Expr::Object(props))
    }
}

enum BinOrLog {
    Bin(BinaryOp),
    Log(LogicalOp),
}
