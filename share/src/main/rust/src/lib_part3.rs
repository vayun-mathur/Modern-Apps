// File-list JSON (docs/specs/share-protocol-contract.md §6), part of `lib.rs` via `include!`.
//
// Split out of `lib.rs` to keep that file under the `rustFileLength` gate,
// like `lib_part1.rs` / `lib_part2.rs`; shares `lib.rs` scope textually.

fn json_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\u{08}' => out.push_str("\\b"),
            '\u{0c}' => out.push_str("\\f"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                use std::fmt::Write as _;
                let _ = write!(out, "\\u{:04x}", c as u32);
            }
            c => out.push(c),
        }
    }
    out
}

fn file_list_json(files: &[payload::FileMeta]) -> String {
    let mut json = String::from("[");
    for (i, f) in files.iter().enumerate() {
        if i > 0 {
            json.push(',');
        }
        json.push_str(&format!(
            "{{\"name\":\"{}\",\"sizeBytes\":{},\"mimeType\":\"{}\"}}",
            json_escape(&f.name),
            f.size_bytes,
            json_escape(&f.mime_type),
        ));
    }
    json.push(']');
    json
}

/// Parse the fixed `[{name,sizeBytes,mimeType}]` shape produced by `ShareSession`.
///
/// Hand-rolled rather than adding `serde_json` to this crate: the shape is fixed by
/// `docs/specs/share-protocol-contract.md` §6 and both sides of it live in this repository.
fn parse_file_list_json(text: &str) -> Option<Vec<payload::FileMeta>> {
    fn parse_str(s: &str) -> Option<(String, &str)> {
        let rest = s.trim_start().strip_prefix('"')?;
        let mut out = String::new();
        let mut chars = rest.char_indices();
        loop {
            let (idx, c) = chars.next()?;
            match c {
                '"' => return Some((out, &rest[idx + 1..])),
                '\\' => match chars.next()?.1 {
                    '"' => out.push('"'),
                    '\\' => out.push('\\'),
                    '/' => out.push('/'),
                    'b' => out.push('\u{8}'),
                    'f' => out.push('\u{c}'),
                    'n' => out.push('\n'),
                    'r' => out.push('\r'),
                    't' => out.push('\t'),
                    'u' => {
                        let mut hex = String::with_capacity(4);
                        for _ in 0..4 {
                            hex.push(chars.next()?.1);
                        }
                        let code = u32::from_str_radix(&hex, 16).ok()?;
                        out.push(char::from_u32(code).unwrap_or('\u{fffd}'));
                    }
                    _ => return None,
                },
                c => out.push(c),
            }
        }
    }
    fn parse_obj(obj: &str) -> Option<payload::FileMeta> {
        let mut rest = obj.trim().strip_prefix('{')?.strip_suffix('}')?.trim();
        let (mut name, mut size, mut mime) = (None, None, String::new());
        while !rest.is_empty() {
            let (key, after_key) = parse_str(rest)?;
            let after_colon = after_key.trim_start().strip_prefix(':')?.trim_start();
            let after_val = match key.as_str() {
                "name" => {
                    let (v, tail) = parse_str(after_colon)?;
                    name = Some(v);
                    tail
                }
                "mimeType" => {
                    let (v, tail) = parse_str(after_colon)?;
                    mime = v;
                    tail
                }
                "sizeBytes" => {
                    let n = after_colon.bytes().take_while(u8::is_ascii_digit).count();
                    if n == 0 {
                        return None;
                    }
                    size = Some(after_colon[..n].parse::<u64>().ok()?);
                    &after_colon[n..]
                }
                _ => return None,
            };
            rest = after_val.trim_start();
            if let Some(next) = rest.strip_prefix(',') {
                rest = next.trim_start();
                if rest.is_empty() {
                    return None;
                }
            } else if !rest.is_empty() {
                return None;
            }
        }
        Some(payload::FileMeta { name: name?, size_bytes: size?, mime_type: mime, payload_id: 0 })
    }

    let inner = text
        .trim()
        .strip_prefix('[')
        .and_then(|s| s.strip_suffix(']'))?
        .trim();
    if inner.is_empty() {
        return Some(Vec::new());
    }
    // Split the objects on the commas *between* them: a `,` or `}` inside
    // a string value (a file named `a},b.txt`) is not a separator.
    let mut objects = Vec::new();
    let mut in_string = false;
    let mut escaped = false;
    let mut depth = 0i32;
    let mut start = 0;
    for (i, c) in inner.char_indices() {
        if in_string {
            if escaped {
                escaped = false;
            } else if c == '\\' {
                escaped = true;
            } else if c == '"' {
                in_string = false;
            }
        } else if c == '"' {
            in_string = true;
        } else if c == '{' {
            depth += 1;
        } else if c == '}' {
            depth -= 1;
        } else if c == ',' && depth == 0 {
            objects.push(&inner[start..i]);
            start = i + 1;
        }
    }
    objects.push(&inner[start..]);
    objects.into_iter().map(parse_obj).collect()
}
