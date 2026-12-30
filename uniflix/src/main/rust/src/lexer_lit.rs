//! String, template literal, escape sequence, and regex literal lexing helpers.

use crate::error::{JsError, JsResult};
use crate::lexer::Lexer;
use crate::token::{Span, TokenKind};

impl Lexer {
    pub(crate) fn read_string(&mut self, quote: char) -> JsResult<String> {
        let start = self.span();
        let _ = self.bump();
        let mut out = String::new();
        while let Some(ch) = self.bump() {
            if ch == quote {
                return Ok(out);
            }
            if ch == '\n' || ch == '\r' {
                return Err(JsError::syntax(format!(
                    "unterminated string at {}:{}",
                    start.line, start.col
                )));
            }
            if ch == '\\' {
                self.read_escape(&mut out, start)?;
            } else {
                out.push(ch);
            }
        }
        Err(JsError::syntax(format!("unterminated string at {}:{}", start.line, start.col)))
    }

    pub(crate) fn read_template_chunk(&mut self, is_start: bool) -> JsResult<TokenKind> {
        let start = self.span();
        let mut out = String::new();
        while let Some(ch) = self.bump() {
            if ch == '`' {
                return Ok(if is_start {
                    TokenKind::TemplateNoSub(out)
                } else {
                    TokenKind::TemplateTail(out)
                });
            }
            if ch == '$' && self.peek() == Some('{') {
                let _ = self.bump();
                self.template_brace_depths.push(self.brace_depth);
                return Ok(if is_start {
                    TokenKind::TemplateHead(out)
                } else {
                    TokenKind::TemplateMiddle(out)
                });
            }
            if ch == '\\' {
                self.read_escape(&mut out, start)?;
            } else if ch == '\r' {
                if self.peek() == Some('\n') {
                    let _ = self.bump();
                }
                out.push('\n');
            } else {
                out.push(ch);
            }
        }
        Err(JsError::syntax(format!(
            "unterminated template literal at {}:{}",
            start.line, start.col
        )))
    }

    fn read_escape(&mut self, out: &mut String, start: Span) -> JsResult<()> {
        let Some(esc) = self.bump() else {
            return Err(JsError::syntax(format!(
                "unterminated escape at {}:{}",
                start.line, start.col
            )));
        };
        match esc {
            'n' => out.push('\n'),
            'r' => out.push('\r'),
            't' => out.push('\t'),
            'b' => out.push('\u{0008}'),
            'f' => out.push('\u{000c}'),
            'v' => out.push('\u{000b}'),
            '0' => out.push('\0'),
            '\\' => out.push('\\'),
            '\'' => out.push('\''),
            '"' => out.push('"'),
            '`' => out.push('`'),
            '\n' => {}
            '\r' => {
                if self.peek() == Some('\n') {
                    let _ = self.bump();
                }
            }
            'x' => {
                let code = self.read_hex_digits(2, start)?;
                if let Some(c) = char::from_u32(code) {
                    out.push(c);
                }
            }
            'u' => {
                let code = if self.peek() == Some('{') {
                    let _ = self.bump();
                    let mut val: u32 = 0;
                    let mut count = 0usize;
                    while let Some(c) = self.peek() {
                        if c == '}' {
                            let _ = self.bump();
                            break;
                        }
                        let Some(d) = c.to_digit(16) else {
                            return Err(JsError::syntax(format!(
                                "invalid unicode escape at {}:{}",
                                start.line, start.col
                            )));
                        };
                        val = val.saturating_mul(16).saturating_add(d);
                        count += 1;
                        let _ = self.bump();
                    }
                    if count == 0 {
                        return Err(JsError::syntax("empty unicode escape"));
                    }
                    val
                } else {
                    self.read_hex_digits(4, start)?
                };
                if let Some(c) = char::from_u32(code) {
                    out.push(c);
                } else {
                    out.push('\u{FFFD}');
                }
            }
            other => out.push(other),
        }
        Ok(())
    }

    fn read_hex_digits(&mut self, count: usize, start: Span) -> JsResult<u32> {
        let mut val: u32 = 0;
        for _ in 0..count {
            let Some(c) = self.bump() else {
                return Err(JsError::syntax(format!(
                    "truncated hex escape at {}:{}",
                    start.line, start.col
                )));
            };
            let Some(d) = c.to_digit(16) else {
                return Err(JsError::syntax(format!(
                    "invalid hex escape '{}' at {}:{}",
                    c, start.line, start.col
                )));
            };
            val = (val << 4) | d;
        }
        Ok(val)
    }

    pub(crate) fn read_regex(&mut self) -> JsResult<TokenKind> {
        let start = self.span();
        let _ = self.bump(); // opening '/'
        let mut pattern = String::new();
        let mut in_class = false;
        let mut closed = false;
        while let Some(ch) = self.bump() {
            if ch == '\n' || ch == '\r' {
                return Err(JsError::syntax(format!(
                    "unterminated regex literal at {}:{}",
                    start.line, start.col
                )));
            }
            if ch == '\\' {
                pattern.push('\\');
                if let Some(next) = self.bump() {
                    pattern.push(next);
                } else {
                    return Err(JsError::syntax("unterminated regex escape"));
                }
            } else if ch == '[' && !in_class {
                in_class = true;
                pattern.push(ch);
            } else if ch == ']' && in_class {
                in_class = false;
                pattern.push(ch);
            } else if ch == '/' && !in_class {
                closed = true;
                break;
            } else {
                pattern.push(ch);
            }
        }
        if !closed {
            return Err(JsError::syntax(format!(
                "unterminated regex literal at {}:{}",
                start.line, start.col
            )));
        }
        let mut flags = String::new();
        while let Some(c) = self.peek() {
            if c.is_ascii_alphabetic() {
                flags.push(c);
                let _ = self.bump();
            } else {
                break;
            }
        }
        Ok(TokenKind::Regex { pattern, flags })
    }
}
