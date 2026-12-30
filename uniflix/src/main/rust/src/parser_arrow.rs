//! Arrow-function lookahead and parsing helpers for `Parser`.

use crate::ast::{ArrowBody, Expr, Param, Pattern};
use crate::error::JsResult;
use crate::parser::Parser;
use crate::token::{Keyword, Punct, TokenKind};

impl Parser<'_> {
    pub(crate) fn try_parse_arrow(&mut self) -> JsResult<Option<Expr>> {
        let saved = self.pos;
        let is_async = if self.at_kw(Keyword::Async) && !self.peek(1).line_before {
            let _ = self.bump();
            true
        } else {
            false
        };
        if matches!(self.cur().kind, TokenKind::Ident(_))
            && self.peek(1).kind == TokenKind::Punct(Punct::Arrow)
            && !self.peek(1).line_before
        {
            let name = self.parse_ident_name()?;
            let _ = self.bump();
            let body = self.parse_arrow_body()?;
            let params = vec![Param { pattern: Pattern::Ident(name), default: None, rest: false }];
            return Ok(Some(Expr::Arrow { params, body, is_async }));
        }
        if self.at_punct(Punct::LParen) && self.has_arrow_after_paren() {
            if let Ok(params) = self.parse_params() {
                if !self.cur().line_before && self.eat_punct(Punct::Arrow) {
                    let body = self.parse_arrow_body()?;
                    return Ok(Some(Expr::Arrow { params, body, is_async }));
                }
            }
        }
        self.pos = saved;
        Ok(None)
    }

    /// Scans forward iteratively from an opening `(` to its matching `)` and returns `true`
    /// only if the immediately following token is `=>` on the same line, preventing exponential
    /// backtracking on nested parenthesised expressions without arrows.
    fn has_arrow_after_paren(&self) -> bool {
        let mut idx = self.pos;
        let mut paren_depth = 0usize;
        let mut bracket_depth = 0usize;
        let mut brace_depth = 0usize;
        while let Some(tok) = self.tokens.get(idx) {
            match tok.kind {
                TokenKind::Punct(Punct::LParen) => paren_depth += 1,
                TokenKind::Punct(Punct::RParen) => {
                    paren_depth = paren_depth.saturating_sub(1);
                    if paren_depth == 0 {
                        if bracket_depth != 0 || brace_depth != 0 {
                            return false;
                        }
                        return self.tokens.get(idx + 1).is_some_and(|next| {
                            !next.line_before && next.kind == TokenKind::Punct(Punct::Arrow)
                        });
                    }
                }
                TokenKind::Punct(Punct::LBracket) => bracket_depth += 1,
                TokenKind::Punct(Punct::RBracket) => {
                    if bracket_depth == 0 {
                        return false;
                    }
                    bracket_depth -= 1;
                }
                TokenKind::Punct(Punct::LBrace) => brace_depth += 1,
                TokenKind::Punct(Punct::RBrace) => {
                    if brace_depth == 0 {
                        return false;
                    }
                    brace_depth -= 1;
                }
                TokenKind::Eof => return false,
                _ => {}
            }
            idx += 1;
        }
        false
    }

    fn parse_arrow_body(&mut self) -> JsResult<ArrowBody> {
        if self.at_punct(Punct::LBrace) {
            Ok(ArrowBody::Block(self.parse_block_stmts()?))
        } else {
            Ok(ArrowBody::Expr(Box::new(self.parse_assign_expr(true)?)))
        }
    }
}
