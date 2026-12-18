// Bounded FormCalc lexer, recursive-descent parser, and expression evaluator for `<calculate>`.

#[derive(Clone, Debug, PartialEq)]
enum FcToken {
    Number(f64),
    Str(String),
    Ident(String),
    Plus,
    Minus,
    Star,
    Slash,
    LParen,
    RParen,
    LBracket,
    RBracket,
    Comma,
    Dot,
    Eq,
    Ne,
    Lt,
    Le,
    Gt,
    Ge,
    Assign,
    Semi,
    Eof,
}

#[derive(Clone, Debug)]
enum FcVal {
    Num(f64),
    Str(String),
    List(Vec<FcVal>),
}

impl FcVal {
    fn as_f64(&self) -> f64 {
        match self {
            FcVal::Num(n) => if n.is_finite() { *n } else { 0.0 },
            FcVal::Str(s) => s.trim().replace(',', "").parse::<f64>().unwrap_or(0.0),
            FcVal::List(v) => v.first().map(FcVal::as_f64).unwrap_or(0.0),
        }
    }

    fn as_string(&self) -> String {
        match self {
            FcVal::Str(s) => s.clone(),
            FcVal::Num(n) => format_fc_number(*n),
            FcVal::List(v) => v.first().map(FcVal::as_string).unwrap_or_default(),
        }
    }

    fn flatten_nums(&self, out: &mut Vec<f64>) {
        match self {
            FcVal::List(v) => {
                for x in v {
                    x.flatten_nums(out);
                }
            }
            other => out.push(other.as_f64()),
        }
    }

    fn flatten_strings(&self, out: &mut Vec<String>) {
        match self {
            FcVal::List(v) => {
                for x in v {
                    x.flatten_strings(out);
                }
            }
            other => out.push(other.as_string()),
        }
    }
}

fn format_fc_number(n: f64) -> String {
    if !n.is_finite() {
        return "0".to_string();
    }
    let rounded = (n * 1_000_000.0).round() / 1_000_000.0;
    if (rounded - rounded.round()).abs() < 1e-9 {
        format!("{}", rounded.round() as i64)
    } else {
        let s = format!("{rounded:.6}");
        s.trim_end_matches('0').trim_end_matches('.').to_string()
    }
}

fn lex_formcalc(src: &str) -> Vec<FcToken> {
    let mut tokens = Vec::new();
    let bytes = src.as_bytes();
    let n = bytes.len();
    let mut i = 0usize;
    while i < n && tokens.len() < 1024 {
        let b = bytes[i];
        if b.is_ascii_whitespace() {
            i += 1;
            continue;
        }
        // Comments: `// ...` or `; ...` (FormCalc uses `;` for comments in some templates,
        // though JS-style scripts use `;` as statement separator — skip `//` only).
        if b == b'/' && i + 1 < n && bytes[i + 1] == b'/' {
            while i < n && bytes[i] != b'\n' {
                i += 1;
            }
            continue;
        }
        if b == b'"' || b == b'\'' {
            let q = b;
            i += 1;
            let mut s = String::new();
            while i < n {
                if bytes[i] == q {
                    if i + 1 < n && bytes[i + 1] == q {
                        s.push(q as char);
                        i += 2;
                        continue;
                    }
                    i += 1;
                    break;
                }
                s.push(bytes[i] as char);
                i += 1;
            }
            tokens.push(FcToken::Str(s));
            continue;
        }
        if b.is_ascii_digit() || (b == b'.' && i + 1 < n && bytes[i + 1].is_ascii_digit()) {
            let start = i;
            while i < n && (bytes[i].is_ascii_digit() || bytes[i] == b'.') {
                i += 1;
            }
            if i < n && (bytes[i] == b'e' || bytes[i] == b'E') {
                i += 1;
                if i < n && (bytes[i] == b'+' || bytes[i] == b'-') {
                    i += 1;
                }
                while i < n && bytes[i].is_ascii_digit() {
                    i += 1;
                }
            }
            let num = src[start..i].parse::<f64>().unwrap_or(0.0);
            tokens.push(FcToken::Number(num));
            continue;
        }
        if b.is_ascii_alphabetic() || b == b'_' || b == b'$' {
            let start = i;
            i += 1;
            while i < n && (bytes[i].is_ascii_alphanumeric() || matches!(bytes[i], b'_' | b'-')) {
                i += 1;
            }
            tokens.push(FcToken::Ident(src[start..i].to_string()));
            continue;
        }
        match b {
            b'+' => { tokens.push(FcToken::Plus); i += 1; }
            b'-' => { tokens.push(FcToken::Minus); i += 1; }
            b'*' => { tokens.push(FcToken::Star); i += 1; }
            b'/' => { tokens.push(FcToken::Slash); i += 1; }
            b'(' => { tokens.push(FcToken::LParen); i += 1; }
            b')' => { tokens.push(FcToken::RParen); i += 1; }
            b'[' => { tokens.push(FcToken::LBracket); i += 1; }
            b']' => { tokens.push(FcToken::RBracket); i += 1; }
            b',' => { tokens.push(FcToken::Comma); i += 1; }
            b'.' => { tokens.push(FcToken::Dot); i += 1; }
            b';' => { tokens.push(FcToken::Semi); i += 1; }
            b'=' if i + 1 < n && bytes[i + 1] == b'=' => { tokens.push(FcToken::Eq); i += 2; }
            b'=' => { tokens.push(FcToken::Assign); i += 1; }
            b'!' if i + 1 < n && bytes[i + 1] == b'=' => { tokens.push(FcToken::Ne); i += 2; }
            b'<' if i + 1 < n && bytes[i + 1] == b'=' => { tokens.push(FcToken::Le); i += 2; }
            b'<' if i + 1 < n && bytes[i + 1] == b'>' => { tokens.push(FcToken::Ne); i += 2; }
            b'<' => { tokens.push(FcToken::Lt); i += 1; }
            b'>' if i + 1 < n && bytes[i + 1] == b'=' => { tokens.push(FcToken::Ge); i += 2; }
            b'>' => { tokens.push(FcToken::Gt); i += 1; }
            _ => { i += 1; }
        }
    }
    tokens.push(FcToken::Eof);
    tokens
}

/// Snapshot of bound field values for FormCalc evaluation.
struct FcEnv {
    /// `(som_path_lowercase, field_name_lowercase, value)` in document order.
    entries: Vec<(String, String, String)>,
}

impl FcEnv {
    fn from_subforms(subforms: &[XfaSubform]) -> Self {
        let mut entries = Vec::new();
        for sf in subforms {
            Self::collect_sf(sf, &mut entries);
        }
        Self { entries }
    }

    fn collect_sf(sf: &XfaSubform, out: &mut Vec<(String, String, String)>) {
        for ch in &sf.children {
            match ch {
                XfaNode::Subform(sub) => Self::collect_sf(sub, out),
                XfaNode::Field(f) => {
                    if !f.name.is_empty() {
                        out.push((
                            f.data_path.to_ascii_lowercase(),
                            f.name.to_ascii_lowercase(),
                            f.value.clone(),
                        ));
                    }
                }
                XfaNode::ExclGroup(eg) => {
                    if !eg.name.is_empty() {
                        out.push((
                            eg.data_path.to_ascii_lowercase(),
                            eg.name.to_ascii_lowercase(),
                            eg.value.clone(),
                        ));
                    }
                }
                XfaNode::Draw(_) => {}
            }
        }
    }

    /// Resolve a FormCalc field / SOM reference (supporting wildcards `Row[*].Amount`,
    /// scoped sibling lookup under `scope_prefix`, and unqualified names).
    fn resolve(&self, path: &[(String, Option<usize>)], scope_prefix: &str) -> FcVal {
        // Strip trailing `.rawValue` (JS-style scripts) and leading `$` / `this`.
        let mut clean: Vec<(String, Option<usize>)> = path
            .iter()
            .filter(|(n, _)| {
                !n.eq_ignore_ascii_case("rawvalue")
                    && n != "$"
                    && !n.eq_ignore_ascii_case("this")
            })
            .cloned()
            .collect();
        if clean.is_empty() {
            return FcVal::Num(0.0);
        }
        let has_wildcard = clean.iter().any(|(_, idx)| idx.is_none());
        let suffix_segs: Vec<(String, Option<usize>)> = clean
            .drain(..)
            .map(|(n, i)| (n.to_ascii_lowercase(), i))
            .collect();

        let matches_som = |som: &str| -> bool {
            let parts = parse_som_path(som);
            if parts.len() < suffix_segs.len() {
                return false;
            }
            let offset = parts.len() - suffix_segs.len();
            for (p, (want_name, want_idx)) in parts[offset..].iter().zip(&suffix_segs) {
                if p.name != *want_name {
                    return false;
                }
                if let Some(wi) = want_idx {
                    if p.index.unwrap_or(0) != *wi {
                        return false;
                    }
                }
            }
            true
        };

        let mut matched: Vec<FcVal> = Vec::new();
        // 1. Prefer sibling-scoped matches when not wildcarding across the whole table.
        if !has_wildcard && !scope_prefix.is_empty() {
            let pfx = scope_prefix.to_ascii_lowercase();
            for (som, _, val) in &self.entries {
                if som.starts_with(&pfx) && matches_som(som) {
                    matched.push(FcVal::Str(val.clone()));
                }
            }
        }
        // 2. Match anywhere by SOM suffix.
        if matched.is_empty() {
            for (som, _, val) in &self.entries {
                if matches_som(som) {
                    matched.push(FcVal::Str(val.clone()));
                }
            }
        }
        // 3. Fallback: unqualified leaf field name match (when data_path omitted subform wrapper).
        if matched.is_empty() && suffix_segs.len() == 1 {
            let want = &suffix_segs[0].0;
            for (_, fname, val) in &self.entries {
                if fname == want {
                    matched.push(FcVal::Str(val.clone()));
                }
            }
        }
        if matched.is_empty() {
            FcVal::Num(0.0)
        } else if matched.len() == 1 && !has_wildcard {
            matched.into_iter().next().unwrap()
        } else {
            FcVal::List(matched)
        }
    }
}

