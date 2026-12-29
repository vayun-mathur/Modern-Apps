//! Single-pass, zero-allocation-per-token syntax highlighter for all 10 supported languages.

use crate::cursor::{
    is_ident_start, scan_block_comment, scan_ident, scan_line_comment, scan_number, Cursor,
};
use crate::languages::LanguageSpec;
use crate::scan::{
    scan_c_preprocessor, scan_quoted, scan_rust_attribute, scan_rust_char_or_lifetime,
    scan_template_literal, scan_triple_string, try_scan_cpp_prefixed_string,
    try_scan_python_prefixed_string, try_scan_rust_prefixed_string,
};
use crate::{
    KIND_ANNOTATION, KIND_COMMENT, KIND_FUNCTION, KIND_KEYWORD, KIND_NUMBER, KIND_PROPERTY,
    KIND_STRING, KIND_TYPE,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum PrevToken {
    Other,
    MemberAccess,
    FnDecl,
    TypeDecl,
    TypeHint,
    FieldStart,
    ValueEnd,
}

/// Highlights `source` using `spec`, returning packed `(startByte, endByte, kind)` triples.
pub(crate) fn highlight(spec: &LanguageSpec, source: &str) -> Vec<i32> {
    if source.is_empty() {
        return Vec::new();
    }
    if spec.json_mode {
        return lex_json(source);
    }
    lex_code(spec, source)
}

#[inline]
fn emit(out: &mut Vec<i32>, start: usize, end: usize, kind: i32) {
    if start < end {
        if let (Ok(s), Ok(e)) = (i32::try_from(start), i32::try_from(end)) {
            out.push(s);
            out.push(e);
            out.push(kind);
        }
    }
}

fn lex_json(source: &str) -> Vec<i32> {
    let mut out = Vec::with_capacity(source.len() / 8);
    let mut c = Cursor::new(source);
    while let Some(b) = c.peek() {
        match b {
            b'"' => {
                let (s, e) = scan_quoted(&mut c, b'"', false, true);
                emit(&mut out, s, e, KIND_STRING);
            }
            b'-' if c.peek_at(1).is_some_and(|n| n.is_ascii_digit()) => {
                let (s, e) = scan_number(&mut c, true);
                emit(&mut out, s, e, KIND_NUMBER);
            }
            b'0'..=b'9' => {
                let (s, e) = scan_number(&mut c, false);
                emit(&mut out, s, e, KIND_NUMBER);
            }
            b'a'..=b'z' | b'A'..=b'Z' | b'_' => {
                let (s, e) = scan_ident(&mut c, false);
                if matches!(c.slice(s, e), "true" | "false" | "null") {
                    emit(&mut out, s, e, KIND_NUMBER);
                }
            }
            _ => c.advance_char(),
        }
    }
    out
}

struct LexState {
    at_line_start: bool,
    prev: PrevToken,
    containers: Vec<u8>,
}

impl LexState {
    fn new() -> Self {
        Self { at_line_start: true, prev: PrevToken::Other, containers: Vec::with_capacity(16) }
    }

    #[inline]
    fn in_brace_body(&self) -> bool {
        self.containers.last() == Some(&b'{')
    }

    #[inline]
    fn push_container(&mut self, ch: u8) {
        if self.containers.len() < 512 {
            self.containers.push(ch);
        }
    }

    #[inline]
    fn pop_container(&mut self, expected: u8) {
        if self.containers.last() == Some(&expected) {
            let _ = self.containers.pop();
        }
    }
}

fn lex_code(spec: &LanguageSpec, source: &str) -> Vec<i32> {
    let mut out = Vec::with_capacity(source.len() / 6);
    let mut c = Cursor::new(source);
    let mut st = LexState::new();

    while let Some(b) = c.peek() {
        if b == b'\n' || b == b'\r' {
            c.advance_ascii();
            st.at_line_start = true;
            continue;
        }
        if matches!(b, b' ' | b'\t' | 0x0B | 0x0C) {
            c.advance_ascii();
            continue;
        }

        if handle_comment_or_directive(spec, b, &mut c, &mut out, &mut st) {
            continue;
        }

        let was_value_end = st.prev == PrevToken::ValueEnd;
        st.at_line_start = false;

        if spec.at_annotations && b == b'@' && !was_value_end {
            scan_at_annotation(spec, &mut c, &mut out);
            st.prev = PrevToken::Other;
            continue;
        }
        if handle_quotes(spec, b, &mut c, &mut out, &mut st)
            || handle_prefixed_strings(spec, &mut c, &mut out, &mut st)
        {
            continue;
        }

        if b.is_ascii_digit()
            || (b == b'.'
                && !spec.rust_lifetimes
                && !was_value_end
                && c.peek_at(1).is_some_and(|n| n.is_ascii_digit()))
        {
            let (s, e) = scan_number(&mut c, false);
            emit(&mut out, s, e, KIND_NUMBER);
            st.prev = PrevToken::ValueEnd;
            continue;
        }

        if is_ident_start(b, spec.ident_allows_dollar) || b >= 0x80 {
            let (s, e) = scan_ident(&mut c, spec.ident_allows_dollar);
            if e > s {
                classify_ident(spec, &c, s, e, &mut out, &mut st);
            } else {
                c.advance_char();
                st.prev = PrevToken::Other;
            }
            continue;
        }

        handle_punctuation(spec, b, &mut c, &mut st);
    }

    out
}

fn handle_comment_or_directive(
    spec: &LanguageSpec,
    b: u8,
    c: &mut Cursor<'_>,
    out: &mut Vec<i32>,
    st: &mut LexState,
) -> bool {
    if spec.line_comment_slash && c.starts_with(b"//") {
        let (s, e) = scan_line_comment(c);
        emit(out, s, e, KIND_COMMENT);
        st.at_line_start = false;
        return true;
    }
    if spec.block_comment && c.starts_with(b"/*") {
        let (s, e) = scan_block_comment(c, spec.nested_block_comment);
        emit(out, s, e, KIND_COMMENT);
        st.at_line_start = false;
        return true;
    }
    if spec.line_comment_hash && b == b'#' {
        let (s, e) = scan_line_comment(c);
        emit(out, s, e, KIND_COMMENT);
        st.at_line_start = false;
        return true;
    }
    if spec.rust_attributes && (c.starts_with(b"#[") || c.starts_with(b"#![")) {
        let (s, e) = scan_rust_attribute(c);
        emit(out, s, e, KIND_ANNOTATION);
        st.at_line_start = false;
        st.prev = PrevToken::Other;
        return true;
    }
    if spec.c_preprocessor && st.at_line_start && b == b'#' {
        st.at_line_start = false;
        st.prev = PrevToken::Other;
        if let Some(pp) = scan_c_preprocessor(c) {
            emit(out, pp.directive.0, pp.directive.1, KIND_KEYWORD);
            if let Some((hs, he)) = pp.header {
                emit(out, hs, he, KIND_STRING);
            }
        }
        return true;
    }
    false
}

fn scan_at_annotation(spec: &LanguageSpec, c: &mut Cursor<'_>, out: &mut Vec<i32>) {
    let at_pos = c.pos();
    c.advance_ascii();
    if !c.peek().is_some_and(|ch| is_ident_start(ch, spec.ident_allows_dollar)) {
        return;
    }
    emit(out, at_pos, at_pos + 1, KIND_ANNOTATION);
    let (ns, ne) = scan_ident(c, spec.ident_allows_dollar);
    emit(out, ns, ne, KIND_ANNOTATION);
    while c.peek() == Some(b'.')
        && c.peek_at(1).is_some_and(|ch| is_ident_start(ch, spec.ident_allows_dollar))
    {
        c.advance_ascii();
        let (seg_s, seg_e) = scan_ident(c, spec.ident_allows_dollar);
        emit(out, seg_s, seg_e, KIND_ANNOTATION);
    }
}

fn handle_quotes(
    spec: &LanguageSpec,
    b: u8,
    c: &mut Cursor<'_>,
    out: &mut Vec<i32>,
    st: &mut LexState,
) -> bool {
    if b == b'"' {
        let (s, e) = if spec.triple_double_string && c.starts_with(b"\"\"\"") {
            scan_triple_string(c, b'"', spec.triple_double_escaped)
        } else {
            scan_quoted(c, b'"', spec.rust_raw_strings, true)
        };
        emit(out, s, e, KIND_STRING);
        st.prev = PrevToken::ValueEnd;
        return true;
    }
    if b == b'\'' {
        if spec.triple_single_string && c.starts_with(b"'''") {
            let (s, e) = scan_triple_string(c, b'\'', true);
            emit(out, s, e, KIND_STRING);
            st.prev = PrevToken::ValueEnd;
            return true;
        }
        if spec.rust_lifetimes {
            if let Some((s, e, k)) = scan_rust_char_or_lifetime(c) {
                emit(out, s, e, k);
                st.prev = PrevToken::ValueEnd;
            } else {
                st.prev = PrevToken::Other;
            }
            return true;
        }
        if spec.single_quote_string || spec.single_quote_char {
            let (s, e) = scan_quoted(c, b'\'', false, true);
            emit(out, s, e, if spec.char_kind_is_number { KIND_NUMBER } else { KIND_STRING });
            st.prev = PrevToken::ValueEnd;
            return true;
        }
    }
    if b == b'`' && (spec.backtick_template || spec.backtick_raw) {
        let (s, e) = if spec.backtick_template {
            scan_template_literal(c)
        } else {
            scan_quoted(c, b'`', true, false)
        };
        emit(out, s, e, KIND_STRING);
        st.prev = PrevToken::ValueEnd;
        return true;
    }
    false
}

fn handle_prefixed_strings(
    spec: &LanguageSpec,
    c: &mut Cursor<'_>,
    out: &mut Vec<i32>,
    st: &mut LexState,
) -> bool {
    if spec.rust_raw_strings {
        if let Some((s, e)) = try_scan_rust_prefixed_string(c) {
            emit(out, s, e, KIND_STRING);
            st.prev = PrevToken::ValueEnd;
            return true;
        }
    }
    if spec.python_string_prefixes {
        if let Some((s, e)) = try_scan_python_prefixed_string(c) {
            emit(out, s, e, KIND_STRING);
            st.prev = PrevToken::ValueEnd;
            return true;
        }
    }
    if spec.cpp_raw_strings {
        let char_kind = if spec.char_kind_is_number { KIND_NUMBER } else { KIND_STRING };
        if let Some((s, e, k)) = try_scan_cpp_prefixed_string(c, char_kind) {
            emit(out, s, e, k);
            st.prev = PrevToken::ValueEnd;
            return true;
        }
    }
    false
}

fn classify_ident(
    spec: &LanguageSpec,
    c: &Cursor<'_>,
    s: usize,
    e: usize,
    out: &mut Vec<i32>,
    st: &mut LexState,
) {
    let word = c.slice(s, e);
    let next_non_ws = c.peek_next_non_hspace();
    let followed_by_paren = matches!(next_non_ws, Some((_, b'(')));

    if st.prev == PrevToken::MemberAccess {
        emit(out, s, e, if followed_by_paren { KIND_FUNCTION } else { KIND_PROPERTY });
        st.prev = PrevToken::ValueEnd;
        return;
    }
    if spec.is_keyword(word) {
        emit(out, s, e, KIND_KEYWORD);
        st.prev = if spec.is_fn_decl_keyword(word) {
            PrevToken::FnDecl
        } else if spec.is_type_decl_keyword(word) {
            PrevToken::TypeDecl
        } else if st.in_brace_body()
            && st.prev == PrevToken::FieldStart
            && spec.is_field_modifier(word)
        {
            PrevToken::FieldStart
        } else {
            PrevToken::Other
        };
        return;
    }
    if spec.is_constant(word) {
        emit(out, s, e, KIND_NUMBER);
    } else if spec.is_builtin_type(word) || st.prev == PrevToken::TypeDecl {
        emit(out, s, e, KIND_TYPE);
    } else if st.prev == PrevToken::FnDecl
        || (spec.rust_macros && c.peek() == Some(b'!') && c.peek_at(1) != Some(b'='))
        || followed_by_paren
    {
        emit(out, s, e, KIND_FUNCTION);
    } else if st.in_brace_body()
        && st.prev == PrevToken::FieldStart
        && matches!(next_non_ws, Some((idx, b':')) if !matches!(c.byte_at(idx + 1), Some(b':' | b'=')))
    {
        emit(out, s, e, KIND_PROPERTY);
    } else if is_screaming_constant(word) {
        emit(out, s, e, KIND_NUMBER);
    } else if is_pascal_type(word)
        || (st.prev == PrevToken::TypeHint
            && word.len() == 1
            && word.as_bytes().first().is_some_and(u8::is_ascii_uppercase))
    {
        emit(out, s, e, KIND_TYPE);
    }
    st.prev = PrevToken::ValueEnd;
}

fn handle_punctuation(spec: &LanguageSpec, b: u8, c: &mut Cursor<'_>, st: &mut LexState) {
    match b {
        b'{' => {
            c.advance_ascii();
            st.push_container(b'{');
            st.prev = PrevToken::FieldStart;
        }
        b'}' => {
            c.advance_ascii();
            st.pop_container(b'{');
            st.prev = PrevToken::Other;
        }
        b'(' | b'[' => {
            c.advance_ascii();
            st.push_container(b);
            st.prev = PrevToken::Other;
        }
        b')' | b']' => {
            c.advance_ascii();
            st.pop_container(if b == b')' { b'(' } else { b'[' });
            st.prev = PrevToken::ValueEnd;
        }
        b',' | b';' => {
            c.advance_ascii();
            st.prev = if st.in_brace_body() { PrevToken::FieldStart } else { PrevToken::Other };
        }
        b'.' if c.starts_with(b"..") => {
            while c.peek() == Some(b'.') {
                c.advance_ascii();
            }
            st.prev = PrevToken::Other;
        }
        b'.' => {
            c.advance_ascii();
            st.prev = PrevToken::MemberAccess;
        }
        b'-' if c.starts_with(b"->") => {
            c.advance_ascii_n(2);
            st.prev = if spec.arrow_member { PrevToken::MemberAccess } else { PrevToken::TypeHint };
        }
        b':' if c.starts_with(b"::") => {
            c.advance_ascii_n(2);
            st.prev = PrevToken::Other;
        }
        b':' | b'<' => {
            c.advance_ascii();
            st.prev = PrevToken::TypeHint;
        }
        _ => {
            c.advance_char();
            st.prev = PrevToken::Other;
        }
    }
}

/// Returns true for `SCREAMING_CASE` constants (len >= 2, starts with `A..=Z`, no lowercase).
fn is_screaming_constant(word: &str) -> bool {
    let bytes = word.as_bytes();
    if bytes.len() < 2 || !bytes.first().is_some_and(u8::is_ascii_uppercase) {
        return false;
    }
    let mut upper_count: usize = 0;
    for &b in bytes {
        if b.is_ascii_uppercase() {
            upper_count += 1;
        } else if !b.is_ascii_digit() && b != b'_' {
            return false;
        }
    }
    upper_count >= 2 || bytes.contains(&b'_')
}

/// Returns true for `PascalCase` type identifiers (starts with `A..=Z`, has at least one `a..=z`).
fn is_pascal_type(word: &str) -> bool {
    let bytes = word.as_bytes();
    bytes.first().is_some_and(u8::is_ascii_uppercase) && bytes.iter().any(u8::is_ascii_lowercase)
}
