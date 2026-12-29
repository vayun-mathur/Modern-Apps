//! UTF-8 char-boundary-safe cursor, identifier, comment, and number scanners.

/// UTF-8 char-boundary-safe cursor over a source string.
pub(crate) struct Cursor<'a> {
    src: &'a str,
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> Cursor<'a> {
    /// Creates a new cursor positioned at byte 0.
    #[inline]
    pub(crate) fn new(src: &'a str) -> Self {
        Self { src, bytes: src.as_bytes(), pos: 0 }
    }

    /// Current byte offset (always a valid UTF-8 char boundary).
    #[inline]
    pub(crate) fn pos(&self) -> usize {
        self.pos
    }

    /// Returns true if the cursor has reached the end of input.
    #[inline]
    pub(crate) fn is_eof(&self) -> bool {
        self.pos >= self.bytes.len()
    }

    /// Peeks the byte at the current position.
    #[inline]
    pub(crate) fn peek(&self) -> Option<u8> {
        self.bytes.get(self.pos).copied()
    }

    /// Peeks the byte at `pos + offset`.
    #[inline]
    pub(crate) fn peek_at(&self, offset: usize) -> Option<u8> {
        self.pos.checked_add(offset).and_then(|idx| self.bytes.get(idx).copied())
    }

    /// Peeks the byte at an absolute index.
    #[inline]
    pub(crate) fn byte_at(&self, idx: usize) -> Option<u8> {
        self.bytes.get(idx).copied()
    }

    /// Returns the next Unicode scalar value at `pos + offset`, if on a char boundary.
    #[inline]
    pub(crate) fn char_at(&self, offset: usize) -> Option<char> {
        let idx = self.pos.checked_add(offset)?;
        self.src.get(idx..)?.chars().next()
    }

    /// Returns true if the remaining bytes start with `prefix`.
    #[inline]
    pub(crate) fn starts_with(&self, prefix: &[u8]) -> bool {
        self.bytes.get(self.pos..).is_some_and(|rest| rest.starts_with(prefix))
    }

    /// Advances by one ASCII byte (caller must ensure `peek()` is ASCII `< 0x80`).
    #[inline]
    pub(crate) fn advance_ascii(&mut self) {
        if self.pos < self.bytes.len() {
            self.pos += 1;
        }
    }

    /// Advances by `n` ASCII bytes (caller must ensure the next `n` bytes are ASCII).
    #[inline]
    pub(crate) fn advance_ascii_n(&mut self, n: usize) {
        self.pos = self.pos.saturating_add(n).min(self.bytes.len());
    }

    /// Advances by one full UTF-8 character, preserving the char-boundary invariant.
    #[inline]
    pub(crate) fn advance_char(&mut self) {
        if let Some(b) = self.peek() {
            if b < 0x80 {
                self.pos += 1;
            } else if let Some(ch) = self.src.get(self.pos..).and_then(|s| s.chars().next()) {
                self.pos = self.pos.saturating_add(ch.len_utf8()).min(self.bytes.len());
            } else {
                self.pos = self.bytes.len();
            }
        }
    }

    /// Returns the substring slice `start..end`, or empty if out of bounds.
    #[inline]
    pub(crate) fn slice(&self, start: usize, end: usize) -> &'a str {
        self.src.get(start..end).unwrap_or("")
    }

    /// Skips horizontal ASCII whitespace (`' '` and `'\t'`).
    #[inline]
    pub(crate) fn skip_hspace(&mut self) {
        while matches!(self.peek(), Some(b' ' | b'\t')) {
            self.advance_ascii();
        }
    }

    /// Peeks the next non-horizontal-whitespace byte at or after `pos`.
    pub(crate) fn peek_next_non_hspace(&self) -> Option<(usize, u8)> {
        let mut idx = self.pos;
        while let Some(&b) = self.bytes.get(idx) {
            if b == b' ' || b == b'\t' {
                idx += 1;
            } else {
                return Some((idx, b));
            }
        }
        None
    }
}

/// Returns true if `b` can start an identifier (ASCII letter, `_`, or optional `$`).
#[inline]
pub(crate) fn is_ident_start(b: u8, allow_dollar: bool) -> bool {
    b.is_ascii_alphabetic() || b == b'_' || (allow_dollar && b == b'$')
}

/// Returns true if `b` can continue an identifier (ASCII alphanumeric, `_`, or optional `$`).
#[inline]
pub(crate) fn is_ident_continue(b: u8, allow_dollar: bool) -> bool {
    b.is_ascii_alphanumeric() || b == b'_' || (allow_dollar && b == b'$')
}

/// Scans an ASCII/Unicode identifier starting at the current cursor position.
pub(crate) fn scan_ident(c: &mut Cursor<'_>, allow_dollar: bool) -> (usize, usize) {
    let start = c.pos();
    while let Some(b) = c.peek() {
        if is_ident_continue(b, allow_dollar) {
            c.advance_ascii();
        } else if b >= 0x80 && c.char_at(0).is_some_and(char::is_alphanumeric) {
            c.advance_char();
        } else {
            break;
        }
    }
    (start, c.pos())
}

/// Scans a single-line comment (`//...` or `#...`), stopping before `\r` or `\n`.
pub(crate) fn scan_line_comment(c: &mut Cursor<'_>) -> (usize, usize) {
    let start = c.pos();
    while let Some(b) = c.peek() {
        if b == b'\n' || b == b'\r' {
            break;
        }
        c.advance_char();
    }
    (start, c.pos())
}

/// Scans a `/* ... */` block comment, optionally supporting nesting (Rust, Kotlin).
pub(crate) fn scan_block_comment(c: &mut Cursor<'_>, nested: bool) -> (usize, usize) {
    let start = c.pos();
    c.advance_ascii_n(2);
    let mut depth: u32 = 1;
    while depth > 0 && !c.is_eof() {
        if nested && c.starts_with(b"/*") {
            depth = depth.saturating_add(1);
            c.advance_ascii_n(2);
        } else if c.starts_with(b"*/") {
            depth -= 1;
            c.advance_ascii_n(2);
        } else {
            c.advance_char();
        }
    }
    (start, c.pos())
}

/// Scans a numeric literal (decimal, hex, binary, octal, float, scientific, underscores, suffixes).
pub(crate) fn scan_number(c: &mut Cursor<'_>, allow_leading_minus: bool) -> (usize, usize) {
    let start = c.pos();
    if allow_leading_minus && c.peek() == Some(b'-') {
        c.advance_ascii();
    }
    if c.peek() == Some(b'0') {
        match c.peek_at(1) {
            Some(b'x' | b'X') => {
                c.advance_ascii_n(2);
                while c.peek().is_some_and(|b| b.is_ascii_hexdigit() || b == b'_') {
                    c.advance_ascii();
                }
                if c.peek() == Some(b'.') && c.peek_at(1).is_some_and(|b| b.is_ascii_hexdigit()) {
                    c.advance_ascii();
                    while c.peek().is_some_and(|b| b.is_ascii_hexdigit() || b == b'_') {
                        c.advance_ascii();
                    }
                }
                if matches!(c.peek(), Some(b'p' | b'P')) {
                    scan_exponent(c);
                }
                scan_number_suffix(c);
                return (start, c.pos());
            }
            Some(b'b' | b'B') => {
                c.advance_ascii_n(2);
                while matches!(c.peek(), Some(b'0' | b'1' | b'_')) {
                    c.advance_ascii();
                }
                scan_number_suffix(c);
                return (start, c.pos());
            }
            Some(b'o' | b'O') => {
                c.advance_ascii_n(2);
                while matches!(c.peek(), Some(b'0'..=b'7' | b'_')) {
                    c.advance_ascii();
                }
                scan_number_suffix(c);
                return (start, c.pos());
            }
            _ => {}
        }
    }

    while c.peek().is_some_and(|b| b.is_ascii_digit() || b == b'_') {
        c.advance_ascii();
    }
    if c.peek() == Some(b'.') && c.peek_at(1).is_some_and(|b| b.is_ascii_digit()) {
        c.advance_ascii();
        while c.peek().is_some_and(|b| b.is_ascii_digit() || b == b'_') {
            c.advance_ascii();
        }
    }
    if matches!(c.peek(), Some(b'e' | b'E')) {
        scan_exponent(c);
    }
    scan_number_suffix(c);
    (start, c.pos())
}

fn scan_exponent(c: &mut Cursor<'_>) {
    let sign_off = usize::from(matches!(c.peek_at(1), Some(b'+' | b'-')));
    if c.peek_at(1 + sign_off).is_some_and(|b| b.is_ascii_digit()) {
        c.advance_ascii_n(1 + sign_off);
        while c.peek().is_some_and(|b| b.is_ascii_digit() || b == b'_') {
            c.advance_ascii();
        }
    }
}

fn scan_number_suffix(c: &mut Cursor<'_>) {
    if c.peek().is_some_and(|b| b.is_ascii_alphabetic()) {
        while c.peek().is_some_and(|b| b.is_ascii_alphanumeric() || b == b'_') {
            c.advance_ascii();
        }
    }
}
