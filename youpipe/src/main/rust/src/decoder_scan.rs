//! Balanced JavaScript scanning and dependency resolution for extracted `base.js` solvers.

use std::collections::HashSet;
use std::sync::OnceLock;

use regex::Regex;

pub(crate) const MAX_SOLVER_BODY_BYTES: usize = 100_000;

/// Resolves a function by name, optionally dereferencing a `var name = [fn0, fn1]` wrapper array.
pub(crate) fn resolve_named_function(
    base_js: &str,
    name: &str,
    array_index: Option<usize>,
) -> Option<String> {
    if let Some(idx) = array_index {
        let arr_pat =
            format!(r"(?:^|[;,\n\r]|\bvar\s+|\blet\s+|\bconst\s+){}\s*=\s*\[", regex::escape(name));
        if let Ok(re) = Regex::new(&arr_pat) {
            for m in re.find_iter(base_js) {
                let open_idx = m.end() - 1;
                if let Some(arr_lit) = extract_balanced(base_js, open_idx, b'[', b']') {
                    let inner = &arr_lit[1..arr_lit.len().saturating_sub(1)];
                    if let Some(target) = inner.split(',').nth(idx).map(str::trim) {
                        if !target.is_empty() && target.chars().all(is_ident_char) {
                            if let Some(resolved) = resolve_named_function(base_js, target, None) {
                                return Some(resolved);
                            }
                        }
                    }
                }
            }
        }
    }

    // `var name = function(...) { ... }` or `name = function(...) { ... }`
    let assign_pat = format!(
        r"(?:^|[;,\n\r]|\bvar\s+|\blet\s+|\bconst\s+){}\s*=\s*(function(?:\s+[A-Za-z0-9_$]+)?\s*\([^)]*\)\s*)\{{",
        regex::escape(name)
    );
    if let Ok(re) = Regex::new(&assign_pat) {
        for caps in re.captures_iter(base_js) {
            let full = caps.get(0)?;
            let header = caps.get(1)?.as_str();
            let brace_idx = full.end() - 1;
            if let Some(body) = extract_balanced(base_js, brace_idx, b'{', b'}') {
                if body.len() <= MAX_SOLVER_BODY_BYTES {
                    return Some(format!("{header}{body}"));
                }
            }
        }
    }

    // `function name(...) { ... }`
    let decl_pat =
        format!(r"(?:^|[;}}\n\r])\s*(function\s+{}\s*\([^)]*\)\s*)\{{", regex::escape(name));
    if let Ok(re) = Regex::new(&decl_pat) {
        for caps in re.captures_iter(base_js) {
            let full = caps.get(0)?;
            let header = caps.get(1)?.as_str();
            let brace_idx = full.end() - 1;
            if let Some(body) = extract_balanced(base_js, brace_idx, b'{', b'}') {
                if body.len() <= MAX_SOLVER_BODY_BYTES {
                    return Some(format!("{header}{body}"));
                }
            }
        }
    }
    None
}

/// Assembles a self-contained JS snippet containing any referenced globals/helpers + the solver.
pub(crate) fn assemble_solver_program(base_js: &str, solver_fn: &str) -> String {
    let mut collected: Vec<(String, String)> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    let mut frontier = vec![solver_fn.to_string()];

    // Resolve up to 2 transitive hops (e.g. solver -> helper object -> global string table).
    for _ in 0..2 {
        let mut next_frontier = Vec::new();
        for snippet in &frontier {
            for ident in find_free_identifiers(snippet) {
                if !seen.insert(ident.clone()) {
                    continue;
                }
                if let Some(decl) = extract_global_binding(base_js, &ident) {
                    next_frontier.push(decl.clone());
                    collected.push((ident, decl));
                }
            }
        }
        if next_frontier.is_empty() {
            break;
        }
        frontier = next_frontier;
    }

    // Deeper dependencies (lookup tables) must be declared before helpers that reference them.
    collected.reverse();
    let mut out = String::new();
    for (_, decl) in collected {
        out.push_str(&decl);
        out.push('\n');
    }
    out.push_str("var __youpipe_solver = ");
    out.push_str(solver_fn);
    out.push(';');
    out
}

/// Extracts a top-level `var name = ...;` or `function name(...){...}` binding from `base_js`.
fn extract_global_binding(base_js: &str, name: &str) -> Option<String> {
    let assign_pat =
        format!(r"(?:^|[;,\n\r]|\bvar\s+|\blet\s+|\bconst\s+){}\s*=\s*", regex::escape(name));
    if let Ok(re) = Regex::new(&assign_pat) {
        for m in re.find_iter(base_js) {
            let rhs_start = m.end();
            let first = base_js.as_bytes().get(rhs_start).copied()?;
            match first {
                b'{' => {
                    if let Some(obj) = extract_balanced(base_js, rhs_start, b'{', b'}') {
                        if obj.len() <= MAX_SOLVER_BODY_BYTES {
                            return Some(format!("var {name} = {obj};"));
                        }
                    }
                }
                b'[' => {
                    if let Some(arr) = extract_balanced(base_js, rhs_start, b'[', b']') {
                        if arr.len() <= 200_000 {
                            return Some(format!("var {name} = {arr};"));
                        }
                    }
                }
                b'"' | b'\'' => {
                    if let Some(str_end) = scan_string_literal(base_js.as_bytes(), rhs_start) {
                        let after = base_js.get(str_end..).unwrap_or("");
                        let trimmed = after.trim_start();
                        let ws_len = after.len() - trimmed.len();
                        if trimmed.starts_with(".split") {
                            if let Some(rel_paren) = trimmed.find('(') {
                                let paren_idx = str_end + ws_len + rel_paren;
                                if let Some(call_args) =
                                    extract_balanced(base_js, paren_idx, b'(', b')')
                                {
                                    let end = paren_idx + call_args.len();
                                    return Some(format!(
                                        "var {name} = {};",
                                        &base_js[rhs_start..end]
                                    ));
                                }
                            }
                        }
                        return Some(format!("var {name} = {};", &base_js[rhs_start..str_end]));
                    }
                }
                b'f' if base_js[rhs_start..].starts_with("function") => {
                    if let Some(rel_brace) = base_js[rhs_start..].find('{') {
                        let brace_idx = rhs_start + rel_brace;
                        if let Some(body) = extract_balanced(base_js, brace_idx, b'{', b'}') {
                            if body.len() <= MAX_SOLVER_BODY_BYTES {
                                let end = brace_idx + body.len();
                                return Some(format!("var {name} = {};", &base_js[rhs_start..end]));
                            }
                        }
                    }
                }
                _ => {}
            }
        }
    }

    resolve_named_function(base_js, name, None).map(|fn_expr| format!("var {name} = {fn_expr};"))
}

fn find_free_identifiers(snippet: &str) -> Vec<String> {
    let locals = collect_local_identifiers(snippet);
    static REF_RE: OnceLock<Regex> = OnceLock::new();
    let re = REF_RE.get_or_init(|| {
        Regex::new(r"(?:^|[^A-Za-z0-9_$.])([A-Za-z_$][A-Za-z0-9_$]*)\s*(?:\[|\.|\()")
            .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for caps in re.captures_iter(snippet) {
        let Some(ident) = caps.get(1).map(|m| m.as_str()) else {
            continue;
        };
        if locals.contains(ident) || is_js_builtin_or_keyword(ident) {
            continue;
        }
        if seen.insert(ident.to_string()) {
            out.push(ident.to_string());
        }
    }
    out
}

fn collect_local_identifiers(snippet: &str) -> HashSet<String> {
    let mut locals = HashSet::new();
    static PARAM_RE: OnceLock<Regex> = OnceLock::new();
    let param_re = PARAM_RE.get_or_init(|| {
        Regex::new(r"(?:function(?:\s+([A-Za-z_$][A-Za-z0-9_$]*))?|catch)\s*\(([^)]*)\)")
            .unwrap_or_else(|_| Regex::new("$^").expect("static fallback"))
    });
    for caps in param_re.captures_iter(snippet) {
        if let Some(fn_name) = caps.get(1) {
            locals.insert(fn_name.as_str().to_string());
        }
        if let Some(params) = caps.get(2) {
            for p in params.as_str().split(',') {
                let name = p.trim();
                if !name.is_empty() && name.chars().all(is_ident_char) {
                    locals.insert(name.to_string());
                }
            }
        }
    }
    // Scan `var`/`let`/`const` declarator lists including comma-separated bindings (`var b=..., c=...`).
    static DECL_KW_RE: OnceLock<Regex> = OnceLock::new();
    let kw_re = DECL_KW_RE.get_or_init(|| {
        Regex::new(r"\b(?:var|let|const)\s+").unwrap_or_else(|_| Regex::new("$^").expect("static"))
    });
    let bytes = snippet.as_bytes();
    for m in kw_re.find_iter(snippet) {
        let mut i = m.end();
        let mut expect_name = true;
        let mut depth = 0usize;
        while i < bytes.len() {
            let b = bytes[i];
            if b == b'\'' || b == b'"' || b == b'`' {
                match scan_string_literal(bytes, i) {
                    Some(next) => {
                        i = next;
                        continue;
                    }
                    None => break,
                }
            }
            if depth == 0 && (b == b';' || b == b'}') {
                break;
            }
            if matches!(b, b'(' | b'[' | b'{') {
                depth += 1;
            } else if matches!(b, b')' | b']' | b'}') {
                depth = depth.saturating_sub(1);
            } else if depth == 0 && b == b',' {
                expect_name = true;
            } else if depth == 0 && expect_name && !b.is_ascii_whitespace() {
                let start = i;
                while i < bytes.len() && is_ident_char(bytes[i] as char) {
                    i += 1;
                }
                if i > start {
                    locals.insert(snippet[start..i].to_string());
                }
                expect_name = false;
                continue;
            }
            i += 1;
        }
    }
    locals
}

/// Extracts a balanced delimiter slice (`{...}`, `[...]`, or `(...)`) starting at `open_idx`,
/// skipping JS string literals, template literals, comments, and regex literals.
pub(crate) fn extract_balanced(
    src: &str,
    open_idx: usize,
    open_ch: u8,
    close_ch: u8,
) -> Option<&str> {
    let bytes = src.as_bytes();
    if bytes.get(open_idx) != Some(&open_ch) {
        return None;
    }
    let mut i = open_idx;
    let mut depth = 0usize;
    let mut prev_non_ws: Option<u8> = None;

    while i < bytes.len() {
        let b = bytes[i];
        match b {
            b'\'' | b'"' | b'`' => {
                i = scan_string_literal(bytes, i)?;
                prev_non_ws = Some(b);
                continue;
            }
            b'/' if bytes.get(i + 1) == Some(&b'/') => {
                i += 2;
                while i < bytes.len() && bytes[i] != b'\n' {
                    i += 1;
                }
                continue;
            }
            b'/' if bytes.get(i + 1) == Some(&b'*') => {
                i += 2;
                while i + 1 < bytes.len() && !(bytes[i] == b'*' && bytes[i + 1] == b'/') {
                    i += 1;
                }
                i = (i + 2).min(bytes.len());
                continue;
            }
            b'/' if is_regex_start(prev_non_ws) => {
                if let Some(next_i) = scan_regex_literal(bytes, i) {
                    i = next_i;
                    prev_non_ws = Some(b'/');
                    continue;
                }
            }
            _ => {
                if b == open_ch {
                    depth += 1;
                } else if b == close_ch {
                    depth -= 1;
                    if depth == 0 {
                        return src.get(open_idx..=i);
                    }
                }
                if !b.is_ascii_whitespace() {
                    prev_non_ws = Some(b);
                }
            }
        }
        i += 1;
    }
    None
}

fn scan_string_literal(bytes: &[u8], start: usize) -> Option<usize> {
    let quote = *bytes.get(start)?;
    let mut i = start + 1;
    while i < bytes.len() {
        let b = bytes[i];
        if b == b'\\' {
            i += 2;
            continue;
        }
        if b == quote {
            return Some(i + 1);
        }
        i += 1;
    }
    None
}

fn scan_regex_literal(bytes: &[u8], start: usize) -> Option<usize> {
    let mut i = start + 1;
    let mut in_class = false;
    while i < bytes.len() {
        let b = bytes[i];
        if b == b'\n' || b == b'\r' {
            return None;
        }
        if b == b'\\' {
            i += 2;
            continue;
        }
        if b == b'[' {
            in_class = true;
        } else if b == b']' {
            in_class = false;
        } else if b == b'/' && !in_class {
            i += 1;
            while i < bytes.len() && bytes[i].is_ascii_alphabetic() {
                i += 1;
            }
            return Some(i);
        }
        i += 1;
    }
    None
}

fn is_regex_start(prev_non_ws: Option<u8>) -> bool {
    matches!(
        prev_non_ws,
        None | Some(
            b'=' | b'('
                | b'['
                | b','
                | b':'
                | b';'
                | b'!'
                | b'&'
                | b'|'
                | b'?'
                | b'{'
                | b'}'
                | b'~'
                | b'^'
                | b'+'
                | b'-'
                | b'*'
                | b'%'
                | b'<'
                | b'>'
        )
    )
}

pub(crate) fn is_ident_char(ch: char) -> bool {
    ch.is_ascii_alphanumeric() || ch == '_' || ch == '$'
}

const JS_BUILTINS: &[&str] = &[
    "var",
    "let",
    "const",
    "function",
    "return",
    "if",
    "else",
    "for",
    "while",
    "do",
    "switch",
    "case",
    "default",
    "break",
    "continue",
    "try",
    "catch",
    "finally",
    "throw",
    "new",
    "typeof",
    "void",
    "delete",
    "in",
    "of",
    "instanceof",
    "true",
    "false",
    "null",
    "undefined",
    "this",
    "arguments",
    "String",
    "Array",
    "Object",
    "Number",
    "Boolean",
    "Math",
    "Date",
    "JSON",
    "RegExp",
    "Error",
    "TypeError",
    "RangeError",
    "SyntaxError",
    "ReferenceError",
    "URIError",
    "Map",
    "Set",
    "Uint8Array",
    "Int8Array",
    "Uint16Array",
    "Int16Array",
    "Uint32Array",
    "Int32Array",
    "ArrayBuffer",
    "DataView",
    "Function",
    "console",
    "globalThis",
    "window",
    "self",
    "parseInt",
    "parseFloat",
    "isNaN",
    "isFinite",
    "encodeURIComponent",
    "decodeURIComponent",
    "encodeURI",
    "decodeURI",
    "escape",
    "unescape",
    "btoa",
    "atob",
    "NaN",
    "Infinity",
    "_yt_player",
];

pub(crate) fn is_js_builtin_or_keyword(name: &str) -> bool {
    JS_BUILTINS.contains(&name)
}
