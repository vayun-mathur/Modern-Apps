//! Core JavaScript lexer: whitespace/comments, identifiers, numbers, and punctuators.

use crate::budget::Budget;
use crate::error::{JsError, JsResult};
use crate::token::{Keyword, Punct, Span, Token, TokenKind};

/// Tokenizes JavaScript source into a complete token stream ending with `TokenKind::Eof`.
pub fn tokenize(src: &str) -> JsResult<Vec<Token>> {
    Lexer::new(src).tokenize_all(None)
}

/// Tokenizes JavaScript source while enforcing the active runtime budget.
pub(crate) fn tokenize_with_budget(src: &str, budget: &mut Budget) -> JsResult<Vec<Token>> {
    budget.check_now()?;
    budget.mem().check_available(src.len().saturating_mul(4))?;
    Lexer::new(src).tokenize_all(Some(budget))
}

pub(crate) struct Lexer {
    chars: Vec<char>,
    pos: usize,
    line: usize,
    col: usize,
    pub(crate) template_brace_depths: Vec<usize>,
    pub(crate) brace_depth: usize,
}

impl Lexer {
    fn new(src: &str) -> Self {
        Self {
            chars: src.chars().collect(),
            pos: 0,
            line: 1,
            col: 1,
            template_brace_depths: Vec::new(),
            brace_depth: 0,
        }
    }

    pub(crate) fn peek(&self) -> Option<char> {
        self.chars.get(self.pos).copied()
    }

    pub(crate) fn peek_at(&self, offset: usize) -> Option<char> {
        self.chars.get(self.pos.saturating_add(offset)).copied()
    }

    pub(crate) fn bump(&mut self) -> Option<char> {
        let ch = self.chars.get(self.pos).copied()?;
        self.pos += 1;
        if ch == '\n' {
            self.line += 1;
            self.col = 1;
        } else {
            self.col += 1;
        }
        Some(ch)
    }

    pub(crate) fn span(&self) -> Span {
        Span { line: self.line, col: self.col }
    }

    fn tokenize_all(&mut self, mut budget: Option<&mut Budget>) -> JsResult<Vec<Token>> {
        let mut tokens: Vec<Token> = Vec::new();
        loop {
            if let Some(ref mut b) = budget {
                b.tick()?;
            }
            let line_before = self.skip_ws_and_comments()?;
            let span = self.span();
            let Some(ch) = self.peek() else {
                tokens.push(Token { kind: TokenKind::Eof, span, line_before });
                return Ok(tokens);
            };
            let kind = if ch == '}'
                && self.template_brace_depths.last().copied() == Some(self.brace_depth)
            {
                let _ = self.template_brace_depths.pop();
                let _ = self.bump();
                self.read_template_chunk(false)?
            } else if ch == '`' {
                let _ = self.bump();
                self.read_template_chunk(true)?
            } else if ch == '\'' || ch == '"' {
                TokenKind::Str(self.read_string(ch)?)
            } else if ch.is_ascii_digit()
                || (ch == '.' && self.peek_at(1).is_some_and(|c| c.is_ascii_digit()))
            {
                TokenKind::Number(self.read_number()?)
            } else if is_ident_start(ch) {
                self.read_ident_or_kw()
            } else if ch == '/' && can_start_regex(tokens.last()) {
                self.read_regex()?
            } else {
                self.read_punct()?
            };
            if matches!(kind, TokenKind::Punct(Punct::LBrace)) {
                self.brace_depth += 1;
            } else if matches!(kind, TokenKind::Punct(Punct::RBrace)) {
                self.brace_depth = self.brace_depth.saturating_sub(1);
            }
            tokens.push(Token { kind, span, line_before });
        }
    }

    fn skip_ws_and_comments(&mut self) -> JsResult<bool> {
        let mut saw_newline = false;
        while let Some(ch) = self.peek() {
            if ch == '\n' || ch == '\r' || ch == '\u{2028}' || ch == '\u{2029}' {
                saw_newline = true;
                let _ = self.bump();
            } else if ch.is_whitespace() || ch == '\u{feff}' {
                let _ = self.bump();
            } else if ch == '/' && self.peek_at(1) == Some('/') {
                let _ = self.bump();
                let _ = self.bump();
                while let Some(c) = self.peek() {
                    if c == '\n' || c == '\r' {
                        break;
                    }
                    let _ = self.bump();
                }
            } else if ch == '/' && self.peek_at(1) == Some('*') {
                let start = self.span();
                let _ = self.bump();
                let _ = self.bump();
                let mut closed = false;
                while let Some(c) = self.bump() {
                    if c == '\n' || c == '\r' {
                        saw_newline = true;
                    }
                    if c == '*' && self.peek() == Some('/') {
                        let _ = self.bump();
                        closed = true;
                        break;
                    }
                }
                if !closed {
                    return Err(JsError::syntax(format!(
                        "unterminated block comment at {}:{}",
                        start.line, start.col
                    )));
                }
            } else {
                break;
            }
        }
        Ok(saw_newline)
    }

    fn read_ident_or_kw(&mut self) -> TokenKind {
        let mut ident = String::new();
        while let Some(ch) = self.peek() {
            if is_ident_continue(ch) {
                ident.push(ch);
                let _ = self.bump();
            } else {
                break;
            }
        }
        match Keyword::from_ident(&ident) {
            Some(kw) => TokenKind::Kw(kw),
            None => TokenKind::Ident(ident),
        }
    }

    fn read_number(&mut self) -> JsResult<f64> {
        let start = self.span();
        if self.peek() == Some('0') {
            match self.peek_at(1) {
                Some('x' | 'X') => {
                    let _ = self.bump();
                    let _ = self.bump();
                    return self.read_radix_int(16, start);
                }
                Some('b' | 'B') => {
                    let _ = self.bump();
                    let _ = self.bump();
                    return self.read_radix_int(2, start);
                }
                Some('o' | 'O') => {
                    let _ = self.bump();
                    let _ = self.bump();
                    return self.read_radix_int(8, start);
                }
                _ => {}
            }
        }
        let mut buf = String::new();
        self.collect_digits(&mut buf);
        if self.peek() == Some('.') {
            buf.push('.');
            let _ = self.bump();
            self.collect_digits(&mut buf);
        }
        if matches!(self.peek(), Some('e' | 'E')) {
            buf.push('e');
            let _ = self.bump();
            if matches!(self.peek(), Some('+' | '-')) {
                if let Some(sign) = self.bump() {
                    buf.push(sign);
                }
            }
            self.collect_digits(&mut buf);
        }
        buf.parse::<f64>().map_err(|_| {
            JsError::syntax(format!("invalid number '{}' at {}:{}", buf, start.line, start.col))
        })
    }

    fn collect_digits(&mut self, buf: &mut String) {
        while let Some(c) = self.peek() {
            if c.is_ascii_digit() {
                buf.push(c);
                let _ = self.bump();
            } else if c == '_' {
                let _ = self.bump();
            } else {
                break;
            }
        }
    }

    fn read_radix_int(&mut self, radix: u32, start: Span) -> JsResult<f64> {
        let mut acc: f64 = 0.0;
        let mut digits = 0usize;
        while let Some(c) = self.peek() {
            if c == '_' {
                let _ = self.bump();
                continue;
            }
            let Some(d) = c.to_digit(radix) else { break };
            acc = acc * f64::from(radix) + f64::from(d);
            digits += 1;
            let _ = self.bump();
        }
        if digits == 0 {
            return Err(JsError::syntax(format!(
                "missing digits in base-{} literal at {}:{}",
                radix, start.line, start.col
            )));
        }
        Ok(acc)
    }

    fn read_punct(&mut self) -> JsResult<TokenKind> {
        let start = self.span();
        let (c0, c1, c2, c3) = (self.peek(), self.peek_at(1), self.peek_at(2), self.peek_at(3));
        let (punct, width) = match (c0, c1, c2, c3) {
            (Some('>'), Some('>'), Some('>'), Some('=')) => (Punct::UShrEq, 4),
            (Some('='), Some('='), Some('='), _) => (Punct::EqEqEq, 3),
            (Some('!'), Some('='), Some('='), _) => (Punct::NotEqEq, 3),
            (Some('>'), Some('>'), Some('>'), _) => (Punct::UShr, 3),
            (Some('<'), Some('<'), Some('='), _) => (Punct::ShlEq, 3),
            (Some('>'), Some('>'), Some('='), _) => (Punct::ShrEq, 3),
            (Some('*'), Some('*'), Some('='), _) => (Punct::StarStarEq, 3),
            (Some('&'), Some('&'), Some('='), _) => (Punct::AndAndEq, 3),
            (Some('|'), Some('|'), Some('='), _) => (Punct::OrOrEq, 3),
            (Some('?'), Some('?'), Some('='), _) => (Punct::NullishEq, 3),
            (Some('.'), Some('.'), Some('.'), _) => (Punct::DotDotDot, 3),
            (Some('='), Some('>'), _, _) => (Punct::Arrow, 2),
            (Some('='), Some('='), _, _) => (Punct::EqEq, 2),
            (Some('!'), Some('='), _, _) => (Punct::NotEq, 2),
            (Some('<'), Some('='), _, _) => (Punct::LtEq, 2),
            (Some('>'), Some('='), _, _) => (Punct::GtEq, 2),
            (Some('<'), Some('<'), _, _) => (Punct::Shl, 2),
            (Some('>'), Some('>'), _, _) => (Punct::Shr, 2),
            (Some('+'), Some('+'), _, _) => (Punct::PlusPlus, 2),
            (Some('-'), Some('-'), _, _) => (Punct::MinusMinus, 2),
            (Some('&'), Some('&'), _, _) => (Punct::AndAnd, 2),
            (Some('|'), Some('|'), _, _) => (Punct::OrOr, 2),
            (Some('?'), Some('?'), _, _) => (Punct::Nullish, 2),
            (Some('?'), Some('.'), _, _) if !c2.is_some_and(|c| c.is_ascii_digit()) => {
                (Punct::QuestionDot, 2)
            }
            (Some('*'), Some('*'), _, _) => (Punct::StarStar, 2),
            (Some('+'), Some('='), _, _) => (Punct::PlusEq, 2),
            (Some('-'), Some('='), _, _) => (Punct::MinusEq, 2),
            (Some('*'), Some('='), _, _) => (Punct::StarEq, 2),
            (Some('/'), Some('='), _, _) => (Punct::SlashEq, 2),
            (Some('%'), Some('='), _, _) => (Punct::PercentEq, 2),
            (Some('&'), Some('='), _, _) => (Punct::BitAndEq, 2),
            (Some('|'), Some('='), _, _) => (Punct::BitOrEq, 2),
            (Some('^'), Some('='), _, _) => (Punct::BitXorEq, 2),
            (Some('('), _, _, _) => (Punct::LParen, 1),
            (Some(')'), _, _, _) => (Punct::RParen, 1),
            (Some('{'), _, _, _) => (Punct::LBrace, 1),
            (Some('}'), _, _, _) => (Punct::RBrace, 1),
            (Some('['), _, _, _) => (Punct::LBracket, 1),
            (Some(']'), _, _, _) => (Punct::RBracket, 1),
            (Some('.'), _, _, _) => (Punct::Dot, 1),
            (Some(';'), _, _, _) => (Punct::Semicolon, 1),
            (Some(','), _, _, _) => (Punct::Comma, 1),
            (Some(':'), _, _, _) => (Punct::Colon, 1),
            (Some('?'), _, _, _) => (Punct::Question, 1),
            (Some('+'), _, _, _) => (Punct::Plus, 1),
            (Some('-'), _, _, _) => (Punct::Minus, 1),
            (Some('*'), _, _, _) => (Punct::Star, 1),
            (Some('/'), _, _, _) => (Punct::Slash, 1),
            (Some('%'), _, _, _) => (Punct::Percent, 1),
            (Some('&'), _, _, _) => (Punct::BitAnd, 1),
            (Some('|'), _, _, _) => (Punct::BitOr, 1),
            (Some('^'), _, _, _) => (Punct::BitXor, 1),
            (Some('~'), _, _, _) => (Punct::BitNot, 1),
            (Some('!'), _, _, _) => (Punct::Not, 1),
            (Some('<'), _, _, _) => (Punct::Lt, 1),
            (Some('>'), _, _, _) => (Punct::Gt, 1),
            (Some('='), _, _, _) => (Punct::Eq, 1),
            _ => {
                return Err(JsError::syntax(format!(
                    "unexpected character {:?} at {}:{}",
                    c0, start.line, start.col
                )));
            }
        };
        for _ in 0..width {
            let _ = self.bump();
        }
        Ok(TokenKind::Punct(punct))
    }
}

fn is_ident_start(ch: char) -> bool {
    ch == '_' || ch == '$' || ch.is_alphabetic()
}

fn is_ident_continue(ch: char) -> bool {
    is_ident_start(ch) || ch.is_numeric()
}

fn can_start_regex(prev: Option<&Token>) -> bool {
    let Some(tok) = prev else { return true };
    !matches!(
        &tok.kind,
        TokenKind::Ident(_)
            | TokenKind::Number(_)
            | TokenKind::Str(_)
            | TokenKind::TemplateNoSub(_)
            | TokenKind::TemplateTail(_)
            | TokenKind::Regex { .. }
            | TokenKind::Kw(Keyword::This | Keyword::True | Keyword::False | Keyword::Null)
            | TokenKind::Punct(
                Punct::RParen | Punct::RBracket | Punct::PlusPlus | Punct::MinusMinus
            )
    )
}
