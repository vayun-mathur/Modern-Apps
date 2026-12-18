pub(crate) mod cmap {
    use std::collections::HashMap;
    use std::sync::Arc;

    #[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
    pub enum UnicodeCMapMode {
        #[default]
        None,
        Ucs2,
        Utf16,
        Utf8,
        Utf32,
    }

    enum Token {
        Hex(Vec<u8>),
        Int(u32),
        ArrayOpen,
        ArrayClose,
        Keyword(String),
    }

    /// Parse a `/ToUnicode` CMap stream into a `code -> string` map, handling
    /// `beginbfchar`/`endbfchar`, `beginbfrange`/`endbfrange`,
    /// `begincidchar`/`endcidchar`, `begincidrange`/`endcidrange`, and `usecmap`.
    pub fn parse(data: &[u8]) -> HashMap<u32, String> {
        let tokens = tokenize(data);
        let mut map = HashMap::new();
        let mut i = 0;
        while i < tokens.len() {
            match &tokens[i] {
                Token::Keyword(k) if k == "usecmap" => {
                    if let Some(Token::Keyword(name)) = i.checked_sub(1).and_then(|p| tokens.get(p))
                    {
                        let base = name.trim_start_matches('/');
                        if let Some(ucs2) = super::bcmap::load_ucs2_map(base) {
                            for (&c, s) in ucs2.iter() {
                                map.entry(c).or_insert_with(|| s.clone());
                            }
                        }
                    }
                    i += 1;
                }
                Token::Keyword(k) if k == "beginbfchar" => {
                    i += 1;
                    while i < tokens.len() {
                        if let Token::Keyword(e) = &tokens[i] {
                            if e == "endbfchar" {
                                break;
                            }
                        }
                        if let (Token::Hex(src), Some(Token::Hex(dst))) =
                            (&tokens[i], tokens.get(i + 1))
                        {
                            map.insert(code(src), utf16be(dst));
                            i += 2;
                        } else {
                            i += 1;
                        }
                    }
                    i += 1; // skip endbfchar
                }
                Token::Keyword(k) if k == "beginbfrange" => {
                    i += 1;
                    while i < tokens.len() {
                        if let Token::Keyword(e) = &tokens[i] {
                            if e == "endbfrange" {
                                break;
                            }
                        }
                        match (tokens.get(i), tokens.get(i + 1), tokens.get(i + 2)) {
                            (Some(Token::Hex(lo)), Some(Token::Hex(hi)), Some(Token::Hex(dst))) => {
                                let (lo, hi) = (code(lo), code(hi));
                                // A single bfrange cannot sanely span more than the
                                // 16-bit code space; clamp so a corrupt 4-byte `hi`
                                // cannot allocate billions of strings.
                                let hi = hi.min(lo.saturating_add(super::MAX_CID));
                                let base = utf16be_units(dst);
                                for (n, c) in (lo..=hi).enumerate() {
                                    map.insert(c, units_to_string_incremented(&base, n as u32));
                                }
                                i += 3;
                            }
                            (
                                Some(Token::Hex(lo)),
                                Some(Token::Hex(hi)),
                                Some(Token::ArrayOpen),
                            ) => {
                                let lo = code(lo);
                                // 9.10.3: the array holds one destination per code in
                                // lo..=hi. Clamped like the incrementing form so a
                                // corrupt `hi` cannot be outrun by a longer array.
                                let hi = code(hi).min(lo.saturating_add(super::MAX_CID));
                                i += 3; // skip lo, hi, '['
                                let mut n = 0u32;
                                while i < tokens.len() {
                                    match &tokens[i] {
                                        Token::ArrayClose => {
                                            i += 1;
                                            break;
                                        }
                                        Token::Hex(dst) => {
                                            // `lo` comes from the file and the array
                                            // may be longer than hi-lo+1, so cap the
                                            // walk at `hi` instead of letting it run
                                            // past the range and wrap.
                                            let c = lo.saturating_add(n);
                                            if c > hi {
                                                i += 1;
                                                continue;
                                            }
                                            map.insert(c, utf16be(dst));
                                            n += 1;
                                            i += 1;
                                        }
                                        _ => i += 1,
                                    }
                                }
                            }
                            _ => i += 1,
                        }
                    }
                    i += 1; // skip endbfrange
                }
                // Some ToUnicode CMaps contain `begincidchar`/`begincidrange`
                // entries (pdf.js issue #9367): treat numeric CID as Unicode scalar.
                Token::Keyword(k) if k == "begincidchar" => {
                    i += 1;
                    while i < tokens.len() {
                        if let Token::Keyword(e) = &tokens[i] {
                            if e == "endcidchar" {
                                break;
                            }
                        }
                        if let (Token::Hex(src), Some(Token::Int(cid))) =
                            (&tokens[i], tokens.get(i + 1))
                        {
                            if let Some(ch) = char::from_u32(*cid) {
                                map.insert(code(src), ch.to_string());
                            }
                            i += 2;
                        } else {
                            i += 1;
                        }
                    }
                    i += 1;
                }
                Token::Keyword(k) if k == "begincidrange" => {
                    i += 1;
                    while i < tokens.len() {
                        if let Token::Keyword(e) = &tokens[i] {
                            if e == "endcidrange" {
                                break;
                            }
                        }
                        if let (Some(Token::Hex(lo)), Some(Token::Hex(hi)), Some(Token::Int(cid))) =
                            (tokens.get(i), tokens.get(i + 1), tokens.get(i + 2))
                        {
                            let lo = code(lo);
                            let hi = code(hi).min(lo.saturating_add(super::MAX_CID));
                            for (n, c) in (lo..=hi).enumerate() {
                                if let Some(ch) = char::from_u32(cid.saturating_add(n as u32)) {
                                    map.insert(c, ch.to_string());
                                }
                            }
                            i += 3;
                        } else {
                            i += 1;
                        }
                    }
                    i += 1;
                }
                _ => i += 1,
            }
        }
        map
    }

    fn tokenize(data: &[u8]) -> Vec<Token> {
        let mut tokens = Vec::new();
        let mut i = 0;
        while i < data.len() {
            let b = data[i];
            match b {
                // Strip PostScript `% ...` line comments.
                b'%' => {
                    while i < data.len() && data[i] != b'\n' && data[i] != b'\r' {
                        i += 1;
                    }
                }
                // `<<` / `>>` are dictionary delimiters, NOT hex strings.
                b'<' if data.get(i + 1) == Some(&b'<') => {
                    i += 2;
                }
                b'>' if data.get(i + 1) == Some(&b'>') => {
                    i += 2;
                }
                b'<' => {
                    let mut hex = String::new();
                    i += 1;
                    while i < data.len() && data[i] != b'>' {
                        if !data[i].is_ascii_whitespace() {
                            hex.push(data[i] as char);
                        }
                        i += 1;
                    }
                    if i < data.len() {
                        i += 1; // consume '>'
                    }
                    tokens.push(Token::Hex(hex_to_bytes(&hex)));
                }
                b'[' => {
                    tokens.push(Token::ArrayOpen);
                    i += 1;
                }
                b']' => {
                    tokens.push(Token::ArrayClose);
                    i += 1;
                }
                _ if b.is_ascii_digit() => {
                    let s = i;
                    while i < data.len() && data[i].is_ascii_digit() {
                        i += 1;
                    }
                    if let Ok(n) = std::str::from_utf8(&data[s..i]).unwrap_or("").parse::<u32>() {
                        tokens.push(Token::Int(n));
                    }
                }
                _ if b.is_ascii_alphabetic() || b == b'/' => {
                    let s = i;
                    i += 1;
                    while i < data.len()
                        && (data[i].is_ascii_alphanumeric()
                            || matches!(data[i], b'*' | b'-' | b'_' | b'.'))
                    {
                        i += 1;
                    }
                    tokens.push(Token::Keyword(String::from_utf8_lossy(&data[s..i]).into_owned()));
                }
                _ => i += 1,
            }
        }
        tokens
    }

    fn hex_to_bytes(hex: &str) -> Vec<u8> {
        // Tokenizers push raw bytes as chars; non-ASCII input would slice inside a char.
        if !hex.is_ascii() {
            return Vec::new();
        }
        // Left-pad odd-length hex strings with '0' (pdf.js issue #18099: `<041>` -> `<0041>`).
        let h = if hex.len() % 2 == 1 { format!("0{hex}") } else { hex.to_string() };
        (0..h.len()).step_by(2).filter_map(|i| u8::from_str_radix(&h[i..i + 2], 16).ok()).collect()
    }

    fn code(bytes: &[u8]) -> u32 {
        let mut c = 0u32;
        for &b in bytes {
            c = (c << 8) | b as u32;
        }
        c
    }

    include!("fonts_part15.rs");

    /// Decode UTF-16BE bytes into code units, left-padding an odd-length byte
    /// sequence with a leading `0x00` byte (pdf.js evaluator.js:3599-3601).
    fn utf16be_units(bytes: &[u8]) -> Vec<u16> {
        if bytes.is_empty() {
            return Vec::new();
        }
        let mut out = Vec::with_capacity(bytes.len().div_ceil(2));
        let mut i = 0;
        if bytes.len() % 2 == 1 {
            out.push(bytes[0] as u16);
            i = 1;
        }
        while i + 1 < bytes.len() {
            out.push(((bytes[i] as u16) << 8) | bytes[i + 1] as u16);
            i += 2;
        }
        out
    }

    fn utf16be(bytes: &[u8]) -> String {
        String::from_utf16_lossy(&utf16be_units(bytes))
    }

    /// Increment the last UTF-16 code unit (or surrogate pair scalar) by `n`
    /// (per PDF bfrange semantics) and decode the result.
    fn units_to_string_incremented(units: &[u16], n: u32) -> String {
        let mut u = units.to_vec();
        let len = u.len();
        if len >= 2
            && (0xD800..=0xDBFF).contains(&u[len - 2])
            && (0xDC00..=0xDFFF).contains(&u[len - 1])
        {
            let base_cp =
                (((u[len - 2] as u32) - 0xD800) << 10) + ((u[len - 1] as u32) - 0xDC00) + 0x10000;
            let next_cp = base_cp.saturating_add(n);
            if let Some(ch) = char::from_u32(next_cp) {
                let mut buf = [0u16; 2];
                let enc = ch.encode_utf16(&mut buf);
                u.truncate(len - 2);
                u.extend_from_slice(enc);
                return String::from_utf16_lossy(&u);
            }
        }
        if let Some(last) = u.last_mut() {
            *last = last.wrapping_add(n as u16);
        }
        String::from_utf16_lossy(&u)
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        #[test]
        fn parses_bfchar_single_byte() {
            let cmap = b"2 beginbfchar\n<41> <0041>\n<42> <0042>\nendbfchar";
            let map = parse(cmap);
            assert_eq!(map.get(&0x41).map(String::as_str), Some("A"));
            assert_eq!(map.get(&0x42).map(String::as_str), Some("B"));
        }

        #[test]
        fn parses_bfchar_two_byte() {
            let cmap = b"1 beginbfchar\n<0003> <0048>\nendbfchar";
            let map = parse(cmap);
            assert_eq!(map.get(&0x0003).map(String::as_str), Some("H"));
        }

        #[test]
        fn parses_bfrange_incrementing() {
            let cmap = b"1 beginbfrange\n<0041> <0043> <0061>\nendbfrange";
            let map = parse(cmap);
            assert_eq!(map.get(&0x41).map(String::as_str), Some("a"));
            assert_eq!(map.get(&0x42).map(String::as_str), Some("b"));
            assert_eq!(map.get(&0x43).map(String::as_str), Some("c"));
        }

        #[test]
        fn parses_bfrange_after_preamble() {
            // A realistic ToUnicode with a dict/codespace preamble before the
            // bfrange block (regression for a token double-increment bug).
            let cmap = b"/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n<< /Registry (TTX+0) /Ordering (T1) /Supplement 0 >> def\n1 begincodespacerange\n<0000><FFFF>\nendcodespacerange\n2 beginbfrange\n<0033><0033><0050>\n<0055><0055><0072>\nendbfrange\nendcmap";
            let map = parse(cmap);
            assert_eq!(map.get(&0x33).map(String::as_str), Some("P"));
            assert_eq!(map.get(&0x55).map(String::as_str), Some("r"));
        }
    }
}
