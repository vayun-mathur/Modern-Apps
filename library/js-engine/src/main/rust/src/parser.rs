//! Statement and declaration parser for the pure-Rust JavaScript engine.

use crate::ast::{ForEachLeft, ForInit, Program, Stmt, SwitchCase, VarDeclarator, VarKind};
use crate::budget::Budget;
use crate::error::{JsError, JsResult};
use crate::lexer::{tokenize, tokenize_with_budget};
use crate::token::{Keyword, Punct, Token, TokenKind};

/// Maximum recursive nesting depth allowed during parsing (safe on 2 MiB debug stacks).
pub(crate) const MAX_PARSE_DEPTH: usize = 64;
/// Maximum left-leaning binary/member/call chain length allowed in one expression.
pub(crate) const MAX_CHAIN_DEPTH: usize = 128;

/// Parses a complete JavaScript program into an AST.
pub fn parse_program(src: &str) -> JsResult<Program> {
    let tokens = tokenize(src)?;
    let mut parser = Parser::new(tokens, None);
    parser.parse_all()
}

/// Parses a JavaScript program while enforcing the runtime's wall-clock and memory budgets.
pub(crate) fn parse_program_with_budget(src: &str, budget: &mut Budget) -> JsResult<Program> {
    let tokens = tokenize_with_budget(src, budget)?;
    let mut parser = Parser::new(tokens, Some(budget));
    parser.parse_all()
}

pub(crate) struct Parser<'b> {
    pub(crate) tokens: Vec<Token>,
    pub(crate) pos: usize,
    pub(crate) depth: usize,
    budget: Option<&'b mut Budget>,
}

impl<'b> Parser<'b> {
    pub(crate) fn new(tokens: Vec<Token>, budget: Option<&'b mut Budget>) -> Self {
        Self { tokens, pos: 0, depth: 0, budget }
    }

    fn parse_all(&mut self) -> JsResult<Program> {
        let mut stmts = Vec::new();
        while !self.at_eof() {
            stmts.push(self.parse_stmt()?);
        }
        Ok(Program { stmts })
    }

    pub(crate) fn tick(&mut self) -> JsResult<()> {
        if let Some(ref mut b) = self.budget {
            b.tick()?;
        }
        Ok(())
    }

    pub(crate) fn enter(&mut self) -> JsResult<()> {
        self.tick()?;
        if self.depth >= MAX_PARSE_DEPTH {
            return Err(JsError::syntax("maximum syntax nesting depth exceeded"));
        }
        self.depth += 1;
        Ok(())
    }

    pub(crate) fn exit(&mut self) {
        self.depth = self.depth.saturating_sub(1);
    }

    pub(crate) fn cur(&self) -> &Token {
        static EOF_TOK: Token = Token {
            kind: TokenKind::Eof,
            span: crate::token::Span { line: 0, col: 0 },
            line_before: false,
        };
        self.tokens.get(self.pos).unwrap_or(&EOF_TOK)
    }

    pub(crate) fn peek(&self, offset: usize) -> &Token {
        static EOF_TOK: Token = Token {
            kind: TokenKind::Eof,
            span: crate::token::Span { line: 0, col: 0 },
            line_before: false,
        };
        self.tokens.get(self.pos.saturating_add(offset)).unwrap_or(&EOF_TOK)
    }

    pub(crate) fn at_eof(&self) -> bool {
        matches!(self.cur().kind, TokenKind::Eof)
    }

    pub(crate) fn bump(&mut self) -> Token {
        let tok = self.cur().clone();
        if self.pos < self.tokens.len() {
            self.pos += 1;
        }
        tok
    }

    pub(crate) fn at_punct(&self, p: Punct) -> bool {
        self.cur().kind == TokenKind::Punct(p)
    }

    pub(crate) fn eat_punct(&mut self, p: Punct) -> bool {
        if self.at_punct(p) {
            let _ = self.bump();
            true
        } else {
            false
        }
    }

    pub(crate) fn expect_punct(&mut self, p: Punct) -> JsResult<()> {
        if self.eat_punct(p) {
            Ok(())
        } else {
            let tok = self.cur();
            Err(JsError::syntax(format!(
                "expected {:?}, got {:?} at {}:{}",
                p, tok.kind, tok.span.line, tok.span.col
            )))
        }
    }

    pub(crate) fn at_kw(&self, kw: Keyword) -> bool {
        self.cur().kind == TokenKind::Kw(kw)
    }

    pub(crate) fn eat_kw(&mut self, kw: Keyword) -> bool {
        if self.at_kw(kw) {
            let _ = self.bump();
            true
        } else {
            false
        }
    }

    pub(crate) fn consume_semicolon(&mut self) -> JsResult<()> {
        if self.eat_punct(Punct::Semicolon) {
            return Ok(());
        }
        if self.at_eof() || self.at_punct(Punct::RBrace) || self.cur().line_before {
            return Ok(());
        }
        let tok = self.cur();
        Err(JsError::syntax(format!(
            "expected ';', got {:?} at {}:{}",
            tok.kind, tok.span.line, tok.span.col
        )))
    }

    pub(crate) fn parse_ident_name(&mut self) -> JsResult<String> {
        let tok = self.bump();
        match tok.kind {
            TokenKind::Ident(s) => Ok(s),
            TokenKind::Kw(Keyword::Async) => Ok("async".to_string()),
            TokenKind::Kw(Keyword::Of) => Ok("of".to_string()),
            TokenKind::Kw(Keyword::Await) => Ok("await".to_string()),
            other => Err(JsError::syntax(format!(
                "expected identifier, got {:?} at {}:{}",
                other, tok.span.line, tok.span.col
            ))),
        }
    }

    pub(crate) fn parse_prop_name_ident(&mut self) -> JsResult<String> {
        let tok = self.bump();
        match tok.kind {
            TokenKind::Ident(s) => Ok(s),
            TokenKind::Kw(kw) => Ok(kw.as_str().to_string()),
            other => Err(JsError::syntax(format!(
                "expected property name, got {:?} at {}:{}",
                other, tok.span.line, tok.span.col
            ))),
        }
    }

    pub(crate) fn parse_block_stmts(&mut self) -> JsResult<Vec<Stmt>> {
        self.expect_punct(Punct::LBrace)?;
        let mut stmts = Vec::new();
        while !self.at_punct(Punct::RBrace) && !self.at_eof() {
            stmts.push(self.parse_stmt()?);
        }
        self.expect_punct(Punct::RBrace)?;
        Ok(stmts)
    }

    pub(crate) fn parse_stmt(&mut self) -> JsResult<Stmt> {
        self.enter()?;
        let res = self.parse_stmt_inner();
        self.exit();
        res
    }

    fn parse_stmt_inner(&mut self) -> JsResult<Stmt> {
        if self.eat_punct(Punct::Semicolon) {
            return Ok(Stmt::Empty);
        }
        if self.at_punct(Punct::LBrace) {
            return Ok(Stmt::Block(self.parse_block_stmts()?));
        }
        if self.eat_kw(Keyword::Var) {
            return self.parse_var_stmt(VarKind::Var);
        }
        if self.eat_kw(Keyword::Let) {
            return self.parse_var_stmt(VarKind::Let);
        }
        if self.eat_kw(Keyword::Const) {
            return self.parse_var_stmt(VarKind::Const);
        }
        if self.at_kw(Keyword::Function) {
            return self.parse_function_decl(false);
        }
        if self.at_kw(Keyword::Async)
            && self.peek(1).kind == TokenKind::Kw(Keyword::Function)
            && !self.peek(1).line_before
        {
            let _ = self.bump();
            return self.parse_function_decl(true);
        }
        if self.eat_kw(Keyword::If) {
            return self.parse_if_stmt();
        }
        if self.eat_kw(Keyword::While) {
            self.expect_punct(Punct::LParen)?;
            let cond = self.parse_expr()?;
            self.expect_punct(Punct::RParen)?;
            let body = Box::new(self.parse_stmt()?);
            return Ok(Stmt::While { cond, body });
        }
        if self.eat_kw(Keyword::Do) {
            let body = Box::new(self.parse_stmt()?);
            if !self.eat_kw(Keyword::While) {
                return Err(JsError::syntax("expected 'while' after 'do' body"));
            }
            self.expect_punct(Punct::LParen)?;
            let cond = self.parse_expr()?;
            self.expect_punct(Punct::RParen)?;
            let _ = self.eat_punct(Punct::Semicolon);
            return Ok(Stmt::DoWhile { body, cond });
        }
        if self.eat_kw(Keyword::For) {
            return self.parse_for_stmt();
        }
        if self.eat_kw(Keyword::Switch) {
            return self.parse_switch_stmt();
        }
        if self.eat_kw(Keyword::Try) {
            return self.parse_try_stmt();
        }
        if self.eat_kw(Keyword::Return) {
            let val = if self.at_punct(Punct::Semicolon)
                || self.at_punct(Punct::RBrace)
                || self.at_eof()
                || self.cur().line_before
            {
                None
            } else {
                Some(self.parse_expr()?)
            };
            self.consume_semicolon()?;
            return Ok(Stmt::Return(val));
        }
        if self.eat_kw(Keyword::Throw) {
            if self.cur().line_before {
                return Err(JsError::syntax("illegal newline after throw"));
            }
            let expr = self.parse_expr()?;
            self.consume_semicolon()?;
            return Ok(Stmt::Throw(expr));
        }
        if self.eat_kw(Keyword::Break) {
            let label = if !self.cur().line_before && matches!(self.cur().kind, TokenKind::Ident(_))
            {
                Some(self.parse_ident_name()?)
            } else {
                None
            };
            self.consume_semicolon()?;
            return Ok(Stmt::Break(label));
        }
        if self.eat_kw(Keyword::Continue) {
            let label = if !self.cur().line_before && matches!(self.cur().kind, TokenKind::Ident(_))
            {
                Some(self.parse_ident_name()?)
            } else {
                None
            };
            self.consume_semicolon()?;
            return Ok(Stmt::Continue(label));
        }
        if matches!(self.cur().kind, TokenKind::Ident(_))
            && self.peek(1).kind == TokenKind::Punct(Punct::Colon)
        {
            let label = self.parse_ident_name()?;
            let _ = self.bump();
            let stmt = Box::new(self.parse_stmt()?);
            return Ok(Stmt::Labeled { label, stmt });
        }
        let expr = self.parse_expr()?;
        self.consume_semicolon()?;
        Ok(Stmt::Expr(expr))
    }

    fn parse_var_stmt(&mut self, kind: VarKind) -> JsResult<Stmt> {
        let decls = self.parse_var_declarators(true)?;
        self.consume_semicolon()?;
        Ok(Stmt::VarDecl { kind, decls })
    }

    pub(crate) fn parse_var_declarators(&mut self, allow_in: bool) -> JsResult<Vec<VarDeclarator>> {
        let mut decls = Vec::new();
        loop {
            let pattern = self.parse_pattern()?;
            let init = if self.eat_punct(Punct::Eq) {
                Some(self.parse_assign_expr(allow_in)?)
            } else {
                None
            };
            decls.push(VarDeclarator { pattern, init });
            if !self.eat_punct(Punct::Comma) {
                break;
            }
        }
        Ok(decls)
    }

    fn parse_function_decl(&mut self, is_async: bool) -> JsResult<Stmt> {
        if !self.eat_kw(Keyword::Function) {
            return Err(JsError::syntax("expected 'function'"));
        }
        let name = self.parse_ident_name()?;
        let params = self.parse_params()?;
        let body = self.parse_block_stmts()?;
        Ok(Stmt::FunctionDecl { name, params, body, is_async })
    }

    fn parse_if_stmt(&mut self) -> JsResult<Stmt> {
        self.expect_punct(Punct::LParen)?;
        let cond = self.parse_expr()?;
        self.expect_punct(Punct::RParen)?;
        let then_branch = Box::new(self.parse_stmt()?);
        let else_branch =
            if self.eat_kw(Keyword::Else) { Some(Box::new(self.parse_stmt()?)) } else { None };
        Ok(Stmt::If { cond, then_branch, else_branch })
    }

    fn parse_for_stmt(&mut self) -> JsResult<Stmt> {
        self.expect_punct(Punct::LParen)?;
        let var_kind = if self.eat_kw(Keyword::Var) {
            Some(VarKind::Var)
        } else if self.eat_kw(Keyword::Let) {
            Some(VarKind::Let)
        } else if self.eat_kw(Keyword::Const) {
            Some(VarKind::Const)
        } else {
            None
        };
        if let Some(kind) = var_kind {
            let decls = self.parse_var_declarators(false)?;
            if self.eat_kw(Keyword::In) || self.eat_kw(Keyword::Of) {
                let is_of = self
                    .tokens
                    .get(self.pos.saturating_sub(1))
                    .is_some_and(|t| t.kind == TokenKind::Kw(Keyword::Of));
                let first = decls
                    .into_iter()
                    .next()
                    .ok_or_else(|| JsError::syntax("missing for-in/of binding"))?;
                let right = self.parse_expr()?;
                self.expect_punct(Punct::RParen)?;
                let body = Box::new(self.parse_stmt()?);
                let left = ForEachLeft::VarDecl { kind, pattern: first.pattern };
                return Ok(if is_of {
                    Stmt::ForOf { left, right, body }
                } else {
                    Stmt::ForIn { left, right, body }
                });
            }
            self.expect_punct(Punct::Semicolon)?;
            return self.finish_c_for(Some(Box::new(ForInit::VarDecl { kind, decls })));
        }
        if self.eat_punct(Punct::Semicolon) {
            return self.finish_c_for(None);
        }
        let init_expr = self.parse_expr_with_in(false)?;
        if self.eat_kw(Keyword::In) {
            let right = self.parse_expr()?;
            self.expect_punct(Punct::RParen)?;
            let body = Box::new(self.parse_stmt()?);
            return Ok(Stmt::ForIn { left: ForEachLeft::Target(init_expr), right, body });
        }
        if self.eat_kw(Keyword::Of) {
            let right = self.parse_expr()?;
            self.expect_punct(Punct::RParen)?;
            let body = Box::new(self.parse_stmt()?);
            return Ok(Stmt::ForOf { left: ForEachLeft::Target(init_expr), right, body });
        }
        self.expect_punct(Punct::Semicolon)?;
        self.finish_c_for(Some(Box::new(ForInit::Expr(init_expr))))
    }

    fn finish_c_for(&mut self, init: Option<Box<ForInit>>) -> JsResult<Stmt> {
        let cond = if self.at_punct(Punct::Semicolon) { None } else { Some(self.parse_expr()?) };
        self.expect_punct(Punct::Semicolon)?;
        let update = if self.at_punct(Punct::RParen) { None } else { Some(self.parse_expr()?) };
        self.expect_punct(Punct::RParen)?;
        let body = Box::new(self.parse_stmt()?);
        Ok(Stmt::For { init, cond, update, body })
    }

    fn parse_switch_stmt(&mut self) -> JsResult<Stmt> {
        self.expect_punct(Punct::LParen)?;
        let discriminant = self.parse_expr()?;
        self.expect_punct(Punct::RParen)?;
        self.expect_punct(Punct::LBrace)?;
        let mut cases = Vec::new();
        while !self.at_punct(Punct::RBrace) && !self.at_eof() {
            let test = if self.eat_kw(Keyword::Case) {
                let expr = self.parse_expr()?;
                self.expect_punct(Punct::Colon)?;
                Some(expr)
            } else if self.eat_kw(Keyword::Default) {
                self.expect_punct(Punct::Colon)?;
                None
            } else {
                return Err(JsError::syntax("expected 'case' or 'default' in switch"));
            };
            let mut body = Vec::new();
            while !self.at_kw(Keyword::Case)
                && !self.at_kw(Keyword::Default)
                && !self.at_punct(Punct::RBrace)
                && !self.at_eof()
            {
                body.push(self.parse_stmt()?);
            }
            cases.push(SwitchCase { test, body });
        }
        self.expect_punct(Punct::RBrace)?;
        Ok(Stmt::Switch { discriminant, cases })
    }

    fn parse_try_stmt(&mut self) -> JsResult<Stmt> {
        let body = self.parse_block_stmts()?;
        let catch = if self.eat_kw(Keyword::Catch) {
            let param = if self.eat_punct(Punct::LParen) {
                let pat = self.parse_pattern()?;
                self.expect_punct(Punct::RParen)?;
                Some(pat)
            } else {
                None
            };
            let handler = self.parse_block_stmts()?;
            Some((param, handler))
        } else {
            None
        };
        let finally =
            if self.eat_kw(Keyword::Finally) { Some(self.parse_block_stmts()?) } else { None };
        if catch.is_none() && finally.is_none() {
            return Err(JsError::syntax("try statement requires catch or finally"));
        }
        Ok(Stmt::Try { body, catch, finally })
    }
}
