// Password preparation (SASLprep / NFKC / Latin-1 / PDFDocEncoding / 127-byte truncation)
// matching ISO 32000-2 §7.6.4.3 and pdf.js (`sasl_prep.js`, `crypto.js:915-920, 1165-1219`).

/// RFC 4013 Table C.1.2 non-ASCII spaces mapped to ASCII space (0x20).
/// Note: U+200B (ZERO WIDTH SPACE) is mapped to nothing in RFC 4013 Table B.1.
fn is_non_ascii_space(cp: u32) -> bool {
    matches!(
        cp,
        0x00A0
            | 0x1680
            | 0x2000..=0x200A
            | 0x202F
            | 0x205F
            | 0x3000
    )
}

/// RFC 4013 Table B.1 characters commonly mapped to nothing.
fn is_mapped_to_nothing(cp: u32) -> bool {
    matches!(
        cp,
        0x00AD
            | 0x034F
            | 0x1806
            | 0x180B..=0x180D
            | 0x200B..=0x200D
            | 0x2060
            | 0xFE00..=0xFE0F
            | 0xFEFF
    )
}

/// Compatibility decomposition for common NFKC characters used in passwords
/// (fullwidth ASCII, ligatures, superscripts/subscripts, fractions, Roman numerals, etc.).
fn compat_decompose(c: char, out: &mut String) {
    let cp = c as u32;
    if (0xFF01..=0xFF5E).contains(&cp) {
        if let Some(ascii) = char::from_u32(cp - 0xFEE0) {
            out.push(ascii);
            return;
        }
    }
    match c {
        '\u{00B2}' => out.push('2'),
        '\u{00B3}' => out.push('3'),
        '\u{00B5}' => out.push('\u{03BC}'),
        '\u{00B9}' => out.push('1'),
        '\u{00AA}' => out.push('a'),
        '\u{00BA}' => out.push('o'),
        '\u{00BC}' => out.push_str("1\u{2044}4"),
        '\u{00BD}' => out.push_str("1\u{2044}2"),
        '\u{00BE}' => out.push_str("3\u{2044}4"),
        '\u{0132}' => out.push_str("IJ"),
        '\u{0133}' => out.push_str("ij"),
        '\u{2070}' => out.push('0'),
        '\u{2074}'..='\u{2079}' => {
            if let Some(d) = char::from_u32(b'4' as u32 + (cp - 0x2074)) {
                out.push(d);
            }
        }
        '\u{2080}'..='\u{2089}' => {
            if let Some(d) = char::from_u32(b'0' as u32 + (cp - 0x2080)) {
                out.push(d);
            }
        }
        '\u{2122}' => out.push_str("TM"),
        '\u{2126}' => out.push('\u{03A9}'),
        '\u{212A}' => out.push('K'),
        '\u{212B}' => out.push('\u{00C5}'),
        '\u{2160}' => out.push('I'),
        '\u{2161}' => out.push_str("II"),
        '\u{2162}' => out.push_str("III"),
        '\u{2163}' => out.push_str("IV"),
        '\u{2164}' => out.push('V'),
        '\u{2165}' => out.push_str("VI"),
        '\u{2166}' => out.push_str("VII"),
        '\u{2167}' => out.push_str("VIII"),
        '\u{2168}' => out.push_str("IX"),
        '\u{2169}' => out.push('X'),
        '\u{2170}' => out.push('i'),
        '\u{2171}' => out.push_str("ii"),
        '\u{2172}' => out.push_str("iii"),
        '\u{2173}' => out.push_str("iv"),
        '\u{2174}' => out.push('v'),
        '\u{2175}' => out.push_str("vi"),
        '\u{2176}' => out.push_str("vii"),
        '\u{2177}' => out.push_str("viii"),
        '\u{2178}' => out.push_str("ix"),
        '\u{2179}' => out.push('x'),
        '\u{FB00}' => out.push_str("ff"),
        '\u{FB01}' => out.push_str("fi"),
        '\u{FB02}' => out.push_str("fl"),
        '\u{FB03}' => out.push_str("ffi"),
        '\u{FB04}' => out.push_str("ffl"),
        '\u{FB05}' => out.push_str("st"),
        '\u{FB06}' => out.push_str("st"),
        _ => out.push(c),
    }
}

/// Canonical composition of `(base, combining_mark)` for common Latin diacritics.
fn compose_pair(base: char, mark: char) -> Option<char> {
    Some(match (base, mark) {
        ('A', '\u{0300}') => 'À', ('A', '\u{0301}') => 'Á', ('A', '\u{0302}') => 'Â',
        ('A', '\u{0303}') => 'Ã', ('A', '\u{0308}') => 'Ä', ('A', '\u{030A}') => 'Å',
        ('C', '\u{0327}') => 'Ç', ('E', '\u{0300}') => 'È', ('E', '\u{0301}') => 'É',
        ('E', '\u{0302}') => 'Ê', ('E', '\u{0308}') => 'Ë', ('I', '\u{0300}') => 'Ì',
        ('I', '\u{0301}') => 'Í', ('I', '\u{0302}') => 'Î', ('I', '\u{0308}') => 'Ï',
        ('N', '\u{0303}') => 'Ñ', ('O', '\u{0300}') => 'Ò', ('O', '\u{0301}') => 'Ó',
        ('O', '\u{0302}') => 'Ô', ('O', '\u{0303}') => 'Õ', ('O', '\u{0308}') => 'Ö',
        ('U', '\u{0300}') => 'Ù', ('U', '\u{0301}') => 'Ú', ('U', '\u{0302}') => 'Û',
        ('U', '\u{0308}') => 'Ü', ('Y', '\u{0301}') => 'Ý', ('Y', '\u{0308}') => 'Ÿ',
        ('a', '\u{0300}') => 'à', ('a', '\u{0301}') => 'á', ('a', '\u{0302}') => 'â',
        ('a', '\u{0303}') => 'ã', ('a', '\u{0308}') => 'ä', ('a', '\u{030A}') => 'å',
        ('c', '\u{0327}') => 'ç', ('e', '\u{0300}') => 'è', ('e', '\u{0301}') => 'é',
        ('e', '\u{0302}') => 'ê', ('e', '\u{0308}') => 'ë', ('i', '\u{0300}') => 'ì',
        ('i', '\u{0301}') => 'í', ('i', '\u{0302}') => 'î', ('i', '\u{0308}') => 'ï',
        ('n', '\u{0303}') => 'ñ', ('o', '\u{0300}') => 'ò', ('o', '\u{0301}') => 'ó',
        ('o', '\u{0302}') => 'ô', ('o', '\u{0303}') => 'õ', ('o', '\u{0308}') => 'ö',
        ('u', '\u{0300}') => 'ù', ('u', '\u{0301}') => 'ú', ('u', '\u{0302}') => 'û',
        ('u', '\u{0308}') => 'ü', ('y', '\u{0301}') => 'ý', ('y', '\u{0308}') => 'ÿ',
        ('S', '\u{030C}') => 'Š', ('s', '\u{030C}') => 'š',
        ('Z', '\u{030C}') => 'Ž', ('z', '\u{030C}') => 'ž',
        ('C', '\u{0301}') => 'Ć', ('c', '\u{0301}') => 'ć',
        ('C', '\u{030C}') => 'Č', ('c', '\u{030C}') => 'č',
        ('N', '\u{0301}') => 'Ń', ('n', '\u{0301}') => 'ń',
        ('S', '\u{0301}') => 'Ś', ('s', '\u{0301}') => 'ś',
        ('Z', '\u{0301}') => 'Ź', ('z', '\u{0301}') => 'ź',
        ('Z', '\u{0307}') => 'Ż', ('z', '\u{0307}') => 'ż',
        _ => return None,
    })
}

/// SASLprep (RFC 4013) password normalization for PDF R6 (matching pdf.js `sasl_prep.js`).
pub fn sasl_prep(input: &str) -> String {
    let mut mapped = String::with_capacity(input.len());
    for c in input.chars() {
        let cp = c as u32;
        if is_non_ascii_space(cp) {
            mapped.push(' ');
        } else if !is_mapped_to_nothing(cp) {
            compat_decompose(c, &mut mapped);
        }
    }
    // Canonical composition pass (NFC for decomposed sequences like e + U+0301 -> é).
    let mut out: Vec<char> = Vec::with_capacity(mapped.len());
    for c in mapped.chars() {
        if let Some(&prev) = out.last() {
            if let Some(comp) = compose_pair(prev, c) {
                *out.last_mut().unwrap() = comp;
                continue;
            }
        }
        out.push(c);
    }
    out.into_iter().collect()
}

/// Truncate UTF-8 password bytes to at most 127 bytes (ISO 32000-2 §7.6.4.3).
pub fn truncate_utf8_127(bytes: &[u8]) -> Vec<u8> {
    bytes[..bytes.len().min(127)].to_vec()
}

/// Prepare candidate password byte slices for R5/R6 authentication:
/// - R6: SASLprep + UTF-8 truncated to 127 bytes, with raw UTF-8 (127 B) fallback.
/// - R5: UTF-8 truncated to 127 bytes.
pub fn password_candidates_v5(pw: &[u8], rev: u8) -> Vec<Vec<u8>> {
    let raw = truncate_utf8_127(pw);
    if rev >= 6 {
        if let Ok(s) = std::str::from_utf8(pw) {
            let prepped = sasl_prep(s);
            let prepped_bytes = truncate_utf8_127(prepped.as_bytes());
            if prepped_bytes != raw {
                return vec![prepped_bytes, raw];
            }
        }
    }
    vec![raw]
}

/// Encode a UTF-8 password string as Latin-1 bytes (matching pdf.js `stringToBytes`).
pub fn encode_password_r4(pw: &[u8]) -> Vec<u8> {
    let Ok(s) = std::str::from_utf8(pw) else {
        return pw.to_vec();
    };
    s.chars()
        .map(|c| {
            let cp = c as u32;
            if cp <= 0xFF {
                cp as u8
            } else {
                // PDFDocEncoding fallback for non-Latin1 characters like € or —
                match c {
                    '\u{20AC}' => 0xA0,
                    '\u{2014}' => 0x84,
                    '\u{2013}' => 0x85,
                    '\u{2022}' => 0x80,
                    '\u{2026}' => 0x83,
                    '\u{2122}' => 0x92,
                    _ => (cp & 0xFF) as u8,
                }
            }
        })
        .collect()
}

/// Prepare candidate password byte slices for R2–R4 authentication:
/// Latin-1 / PDFDocEncoding first (matching pdf.js), with raw UTF-8 fallback.
pub fn password_candidates_r4(pw: &[u8]) -> Vec<Vec<u8>> {
    let latin1 = encode_password_r4(pw);
    if latin1 != pw {
        vec![latin1, pw.to_vec()]
    } else {
        vec![latin1]
    }
}

#[cfg(test)]
mod sasl_and_owner_tests {
    use super::*;

    #[test]
    fn sasl_prep_handles_spaces_mapped_to_nothing_and_nfkc() {
        assert_eq!(sasl_prep("a\u{00A0}b\u{3000}c"), "a b c");
        assert_eq!(sasl_prep("pa\u{00AD}ss\u{200B}word"), "password");
        assert_eq!(sasl_prep("ＡＢＣ１２３"), "ABC123");
        assert_eq!(sasl_prep("e\u{0301}clair"), "éclair");
        assert_eq!(sasl_prep("ﬁle"), "file");
    }

    #[test]
    fn r3_owner_password_works_for_short_key_lengths() {
        // V=2/R=3 with 56-bit key (n = 7 < 16): Alg. 3 hashes all 16 MD5 bytes.
        let id0 = b"0123456789abcdef";
        let p: i32 = -4;
        let n = 7;
        let rev = 3u8;
        let o = compute_o(b"owner_secret", b"user_secret", n, rev);
        let key = compute_key(b"user_secret", &o, p, id0, n, rev, true);
        let u = compute_u(&key, id0, rev);
        let params = AuthParams {
            pw: b"owner_secret",
            o: &o,
            u: &u,
            p,
            id0,
            n,
            rev,
            encrypt_metadata: true,
        };
        assert_eq!(
            authenticate_owner_fallback(&params),
            Some(key),
            "R3 owner password must recover the exact file key for n={n}"
        );
    }

    #[test]
    fn password_v5_truncates_to_127_bytes() {
        let long = "a".repeat(200);
        let cands = password_candidates_v5(long.as_bytes(), 6);
        assert_eq!(cands.len(), 1);
        assert_eq!(cands[0].len(), 127);
    }
}
