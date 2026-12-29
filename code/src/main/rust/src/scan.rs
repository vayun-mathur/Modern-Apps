//! String, character, raw-string, template-literal, attribute, and preprocessor scanners.

use crate::cursor::{scan_block_comment, scan_ident, scan_line_comment, Cursor};
use crate::KIND_STRING;

/// Result of scanning a C/C++ preprocessor directive (`#include <...>` / `#define`).
pub(crate) struct PreprocessorSpan {
    /// Byte span of the directive token itself (e.g. `#include`).
    pub(crate) directive: (usize, usize),
    /// Optional byte span of an angle-bracket header (`<stdio.h>`).
    pub(crate) header: Option<(usize, usize)>,
}

/// Scans a quoted string or character literal (`"..."`, `'...'`, or `` `...` ``).
pub(crate) fn scan_quoted(
    c: &mut Cursor<'_>,
    quote: u8,
    multiline: bool,
    allow_escape: bool,
) -> (usize, usize) {
    let start = c.pos();
    c.advance_ascii();
    while let Some(b) = c.peek() {
        if allow_escape && b == b'\\' {
            c.advance_ascii();
            if c.peek() == Some(b'\r') && c.peek_at(1) == Some(b'\n') {
                c.advance_ascii_n(2);
            } else {
                c.advance_char();
            }
        } else if b == quote {
            c.advance_ascii();
            break;
        } else if !multiline && (b == b'\n' || b == b'\r') {
            break;
        } else {
            c.advance_char();
        }
    }
    (start, c.pos())
}

/// Scans a triple-quoted string (`"""..."""` or `'''...'''`).
pub(crate) fn scan_triple_string(
    c: &mut Cursor<'_>,
    quote: u8,
    allow_escape: bool,
) -> (usize, usize) {
    let start = c.pos();
    c.advance_ascii_n(3);
    let closing = [quote, quote, quote];
    while let Some(b) = c.peek() {
        if allow_escape && b == b'\\' {
            c.advance_ascii();
            c.advance_char();
        } else if c.starts_with(&closing) {
            while c.peek_at(3) == Some(quote) {
                c.advance_ascii();
            }
            c.advance_ascii_n(3);
            break;
        } else {
            c.advance_char();
        }
    }
    (start, c.pos())
}

/// Scans a JS/TS backtick template literal, tracking `${...}` interpolation braces.
pub(crate) fn scan_template_literal(c: &mut Cursor<'_>) -> (usize, usize) {
    let start = c.pos();
    c.advance_ascii();
    while let Some(b) = c.peek() {
        if b == b'\\' {
            c.advance_ascii();
            c.advance_char();
        } else if b == b'`' {
            c.advance_ascii();
            break;
        } else if c.starts_with(b"${") {
            c.advance_ascii_n(2);
            skip_balanced_braces(c);
        } else {
            c.advance_char();
        }
    }
    (start, c.pos())
}

fn skip_balanced_braces(c: &mut Cursor<'_>) {
    let mut depth: u32 = 1;
    while depth > 0 && !c.is_eof() {
        match c.peek() {
            Some(b'{') => {
                depth = depth.saturating_add(1);
                c.advance_ascii();
            }
            Some(b'}') => {
                depth -= 1;
                c.advance_ascii();
            }
            Some(b'"') => {
                let _ = scan_quoted(c, b'"', false, true);
            }
            Some(b'\'') => {
                let _ = scan_quoted(c, b'\'', false, true);
            }
            Some(b'`') => {
                let _ = scan_template_literal(c);
            }
            Some(b'/') if c.starts_with(b"//") => {
                let _ = scan_line_comment(c);
            }
            Some(b'/') if c.starts_with(b"/*") => {
                let _ = scan_block_comment(c, false);
            }
            _ => c.advance_char(),
        }
    }
}

/// Attempts to scan a Rust raw/byte/C string (`r#"..."#`, `b"..."`, `br#"..."#`, `c"..."`, `b'a'`).
pub(crate) fn try_scan_rust_prefixed_string(c: &mut Cursor<'_>) -> Option<(usize, usize)> {
    let start = c.pos();
    let b0 = c.peek()?;
    let b1 = c.peek_at(1);

    let raw_offset: Option<usize> = if b0 == b'r' {
        Some(1)
    } else if matches!(b0, b'b' | b'c') && b1 == Some(b'r') {
        Some(2)
    } else {
        None
    };
    if let Some(off) = raw_offset {
        let mut hashes: usize = 0;
        while c.peek_at(off.saturating_add(hashes)) == Some(b'#') {
            hashes += 1;
        }
        if c.peek_at(off.saturating_add(hashes)) == Some(b'"') {
            c.advance_ascii_n(off.saturating_add(hashes).saturating_add(1));
            scan_raw_body(c, hashes);
            return Some((start, c.pos()));
        }
    }

    if matches!(b0, b'b' | b'c') && b1 == Some(b'"') {
        c.advance_ascii();
        let _ = scan_quoted(c, b'"', true, true);
        return Some((start, c.pos()));
    }
    if b0 == b'b' && b1 == Some(b'\'') {
        c.advance_ascii();
        if let Some((_, end, _)) = scan_rust_char_or_lifetime(c) {
            return Some((start, end));
        }
    }
    None
}

fn scan_raw_body(c: &mut Cursor<'_>, hashes: usize) {
    while let Some(b) = c.peek() {
        if b == b'"' {
            let matched = (0..hashes).all(|h| c.peek_at(1 + h) == Some(b'#'));
            if matched {
                c.advance_ascii_n(1 + hashes);
                return;
            }
            c.advance_ascii();
        } else {
            c.advance_char();
        }
    }
}

/// Scans a Rust `'a'` character literal vs `'a` lifetime, returning `Some` only for char literals.
pub(crate) fn scan_rust_char_or_lifetime(c: &mut Cursor<'_>) -> Option<(usize, usize, i32)> {
    let start = c.pos();
    if c.peek_at(1) == Some(b'\\') {
        let mut off: usize = 2;
        if c.peek_at(off).is_some_and(|esc| esc != b'\n' && esc != b'\r') {
            off += 1;
            while off <= 16 {
                match c.peek_at(off) {
                    Some(b'\'') => {
                        c.advance_ascii_n(off + 1);
                        return Some((start, c.pos(), KIND_STRING));
                    }
                    Some(b'\n' | b'\r') | None => break,
                    Some(_) => off += 1,
                }
            }
        }
    }

    if let Some(ch) = c.char_at(1) {
        if ch != '\'' && ch != '\\' && ch != '\n' && ch != '\r' {
            let close_off = 1 + ch.len_utf8();
            if c.peek_at(close_off) == Some(b'\'') {
                c.advance_ascii();
                c.advance_char();
                c.advance_ascii();
                return Some((start, c.pos(), KIND_STRING));
            }
        }
    }

    c.advance_ascii();
    if c.peek().is_some_and(|b| b.is_ascii_alphabetic() || b == b'_') {
        while c.peek().is_some_and(|b| b.is_ascii_alphanumeric() || b == b'_') {
            c.advance_ascii();
        }
    }
    None
}

/// Attempts to scan a Python prefixed string (`f""`, `r''`, `b"""..."""`, `fr""`, etc.).
pub(crate) fn try_scan_python_prefixed_string(c: &mut Cursor<'_>) -> Option<(usize, usize)> {
    let start = c.pos();
    let b0 = c.peek()?.to_ascii_lowercase();
    let b1 = c.peek_at(1).map(|b| b.to_ascii_lowercase());
    let b2 = c.peek_at(2);

    let prefix_len = match (b0, b1, b2) {
        (b'f' | b'r' | b'b' | b'u', Some(b'"' | b'\''), _) => 1,
        (b'f' | b'b', Some(b'r'), Some(b'"' | b'\''))
        | (b'r', Some(b'f' | b'b'), Some(b'"' | b'\'')) => 2,
        _ => return None,
    };

    c.advance_ascii_n(prefix_len);
    let quote = c.peek()?;
    if c.starts_with(&[quote, quote, quote]) {
        let _ = scan_triple_string(c, quote, true);
    } else {
        let _ = scan_quoted(c, quote, false, true);
    }
    Some((start, c.pos()))
}

/// Attempts to scan a C++ raw string (`R"delim(...)delim"`) or prefixed string/char literal.
pub(crate) fn try_scan_cpp_prefixed_string(
    c: &mut Cursor<'_>,
    char_kind: i32,
) -> Option<(usize, usize, i32)> {
    let start = c.pos();
    let (b0, b1, b2, b3) = (c.peek()?, c.peek_at(1), c.peek_at(2), c.peek_at(3));

    let raw_quote_off = match (b0, b1, b2, b3) {
        (b'R', Some(b'"'), _, _) => Some(1),
        (b'L' | b'u' | b'U', Some(b'R'), Some(b'"'), _) => Some(2),
        (b'u', Some(b'8'), Some(b'R'), Some(b'"')) => Some(3),
        _ => None,
    };
    if let Some(q_off) = raw_quote_off {
        if let Some(end) = try_scan_cpp_raw_body(c, q_off) {
            return Some((start, end, KIND_STRING));
        }
    }

    let pref_len = match (b0, b1, b2) {
        (b'L' | b'u' | b'U', Some(b'"' | b'\''), _) => 1,
        (b'u', Some(b'8'), Some(b'"' | b'\'')) => 2,
        _ => return None,
    };
    c.advance_ascii_n(pref_len);
    let quote = c.peek()?;
    let _ = scan_quoted(c, quote, false, true);
    let kind = if quote == b'\'' { char_kind } else { KIND_STRING };
    Some((start, c.pos(), kind))
}

fn try_scan_cpp_raw_body(c: &mut Cursor<'_>, q_off: usize) -> Option<usize> {
    let mut delim_len: usize = 0;
    while delim_len <= 16 {
        match c.peek_at(q_off + 1 + delim_len) {
            Some(b'(') => break,
            Some(b) if b.is_ascii_graphic() && b != b')' && b != b'\\' => delim_len += 1,
            _ => return None,
        }
    }
    if delim_len > 16 || c.peek_at(q_off + 1 + delim_len) != Some(b'(') {
        return None;
    }
    let delim_start = c.pos() + q_off + 1;
    c.advance_ascii_n(q_off + 1 + delim_len + 1);

    while let Some(b) = c.peek() {
        if b == b')' {
            let matched = (0..delim_len).all(|i| c.peek_at(1 + i) == c.byte_at(delim_start + i));
            if matched && c.peek_at(1 + delim_len) == Some(b'"') {
                c.advance_ascii_n(1 + delim_len + 1);
                return Some(c.pos());
            }
            c.advance_ascii();
        } else {
            c.advance_char();
        }
    }
    Some(c.pos())
}

/// Scans a Rust attribute (`#[...]` or `#![...]`) balancing brackets and skipping strings/comments.
pub(crate) fn scan_rust_attribute(c: &mut Cursor<'_>) -> (usize, usize) {
    let start = c.pos();
    c.advance_ascii_n(if c.starts_with(b"#![") { 3 } else { 2 });
    let mut depth: u32 = 1;
    while depth > 0 && !c.is_eof() {
        match c.peek() {
            Some(b'[') => {
                depth = depth.saturating_add(1);
                c.advance_ascii();
            }
            Some(b']') => {
                depth -= 1;
                c.advance_ascii();
            }
            Some(b'"') => {
                let _ = scan_quoted(c, b'"', true, true);
            }
            Some(b'/') if c.starts_with(b"//") => {
                let _ = scan_line_comment(c);
            }
            Some(b'/') if c.starts_with(b"/*") => {
                let _ = scan_block_comment(c, true);
            }
            _ => c.advance_char(),
        }
    }
    (start, c.pos())
}

/// Scans a C/C++ preprocessor directive at line start (`#include <...>`, `#define`, etc.).
pub(crate) fn scan_c_preprocessor(c: &mut Cursor<'_>) -> Option<PreprocessorSpan> {
    let start = c.pos();
    c.advance_ascii();
    c.skip_hspace();
    if !c.peek().is_some_and(|b| b.is_ascii_alphabetic()) {
        return None;
    }
    let (word_start, word_end) = scan_ident(c, false);
    let word = c.slice(word_start, word_end);
    let header = if word == "include" || word == "import" {
        c.skip_hspace();
        if c.peek() == Some(b'<') {
            let lt_start = c.pos();
            c.advance_ascii();
            while let Some(b) = c.peek() {
                if b == b'>' {
                    c.advance_ascii();
                    break;
                }
                if b == b'\n' || b == b'\r' {
                    break;
                }
                c.advance_char();
            }
            Some((lt_start, c.pos()))
        } else {
            None
        }
    } else {
        None
    };
    Some(PreprocessorSpan { directive: (start, word_end), header })
}
