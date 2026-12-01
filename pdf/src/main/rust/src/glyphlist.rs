//! Standard PDF text encodings and Adobe Glyph List (AGL) name resolution.
//!
//! Provides full `code -> Unicode` tables for MacRomanEncoding, the Symbol font
//! encoding and the ZapfDingbats encoding, plus [`agl`], a glyph-name -> Unicode
//! resolver covering the standard Latin/Symbol/Dingbats glyph names used in PDF
//! `/Encoding /Differences`. Includes full Adobe Symbol (≈230 entries) and
//! ZapfDingbats (≈220 entries) and expanded AGL with ligatures and extended
//! Latin, plus O(1) lookup via `OnceLock<HashMap>`.

use std::collections::HashMap;
use std::sync::OnceLock;

fn build(pairs: &[(u32, u32)]) -> HashMap<u32, char> {
    let mut m = HashMap::new();
    for c in 0x20u32..0x7F {
        if let Some(ch) = char::from_u32(c) {
            m.insert(c, ch);
        }
    }
    for &(c, u) in pairs {
        if let Some(ch) = char::from_u32(u) {
            m.insert(c, ch);
        }
    }
    m
}

/// MacRomanEncoding as a full `code -> Unicode` map.
pub fn mac_roman() -> HashMap<u32, char> {
    build(MAC_ROMAN_HIGH)
}

/// Symbol font encoding (Adobe Symbol) as `code -> Unicode`.
pub fn symbol() -> HashMap<u32, char> {
    SYMBOL.iter().filter_map(|&(c, u)| char::from_u32(u).map(|ch| (c, ch))).collect()
}

/// ZapfDingbats encoding as `code -> Unicode`.
pub fn zapf() -> HashMap<u32, char> {
    ZAPF.iter().filter_map(|&(c, u)| char::from_u32(u).map(|ch| (c, ch))).collect()
}

// O(1) AGL lookup via OnceLock
static AGL_MAP: OnceLock<HashMap<&'static str, char>> = OnceLock::new();

fn agl_map() -> &'static HashMap<&'static str, char> {
    AGL_MAP.get_or_init(|| {
        let mut m = HashMap::with_capacity(AGL_LATIN.len() * 2);
        for &(name, cp) in AGL_LATIN {
            if let Some(ch) = char::from_u32(cp) {
                m.insert(name, ch);
            }
        }
        m
    })
}

/// Resolve an Adobe glyph name to a Unicode scalar - O(1).
pub fn agl(name: &str) -> Option<char> {
    if let Some(&c) = agl_map().get(name) {
        return Some(c);
    }
    // handle suffixes like "A.swash" -> "A"
    if let Some(dot) = name.find('.') {
        let base = &name[..dot];
        if let Some(&c) = agl_map().get(base) {
            return Some(c);
        }
    }
    None
}

include!("glyphlist_part1.rs");
include!("glyphlist_part2.rs");
include!("glyphlist_part3.rs");
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mac_roman_differs_from_latin() {
        let m = mac_roman();
        assert_eq!(m.get(&0xD5), Some(&'\u{2019}'));
        assert_eq!(m.get(&0x41), Some(&'A'));
        assert_eq!(m.get(&0x80), Some(&'\u{00C4}'));
    }

    #[test]
    fn symbol_greek() {
        let s = symbol();
        assert_eq!(s.get(&0x61), Some(&'\u{03B1}'));
        assert_eq!(s.get(&0x70), Some(&'\u{03C0}'));
    }

    #[test]
    fn agl_resolves_names() {
        assert_eq!(agl("Aacute"), Some('\u{00C1}'));
        assert_eq!(agl("bullet"), Some('\u{2022}'));
        assert_eq!(agl("omega"), Some('\u{03C9}'));
    }

    #[test]
    fn agl_ligatures() {
        assert_eq!(agl("ff"), Some('\u{FB00}'));
        assert_eq!(agl("fi"), Some('\u{FB01}'));
        assert_eq!(agl("fl"), Some('\u{FB02}'));
        assert_eq!(agl("ffi"), Some('\u{FB03}'));
        assert_eq!(agl("ffl"), Some('\u{FB04}'));
    }

    #[test]
    fn symbol_full() {
        let s = symbol();
        // Should have at least 200 entries after expansion
        assert!(s.len() >= 200, "symbol len {} < 200", s.len());
    }

    #[test]
    fn zapf_full() {
        let z = zapf();
        assert!(z.len() >= 200, "zapf len {} < 200", z.len());
    }

    #[test]
    fn mu_is_the_micro_sign_not_greek_mu() {
        // AGL: `mu` is U+00B5 MICRO SIGN; U+03BC is `mugreek`. The table listed
        // `mu` twice — once correctly with the Latin-1 names and again in the
        // Greek block as U+03BC — and the later insert silently won, so every
        // WinAnsi/Standard-encoded µ extracted as a Greek letter and a search for
        // the micro sign missed it.
        assert_eq!(agl("mu"), Some('\u{00B5}'));
        assert_eq!(agl("mugreek"), Some('\u{03BC}'));
    }

    #[test]
    fn mac_roman_db_is_currency() {
        // PDF 32000-1 Annex D.2 puts `currency` at 0333 (0xDB). Mac OS Roman puts
        // the Euro there, and this table is the PDF one.
        assert_eq!(mac_roman().get(&0xDB), Some(&'\u{00A4}'));
    }

    #[test]
    fn symbol_upper_range_is_the_symbol_encoding() {
        let s = symbol();
        assert_eq!(s.get(&0xE5), Some(&'\u{2211}'), "0xE5 is summation");
        assert_eq!(s.get(&0xF2), Some(&'\u{222B}'), "0xF2 is integral");
        assert_eq!(s.get(&0xE1), Some(&'\u{2329}'), "0xE1 is angleleft");
        assert_eq!(s.get(&0xF1), Some(&'\u{232A}'), "0xF1 is angleright");
        // The delimiter pieces resolve to the delimiter they are a piece of, not
        // to the geometric shapes that used to sit here.
        assert_eq!(s.get(&0xE6), Some(&'('));
        assert_eq!(s.get(&0xFB), Some(&']'));
        for code in 0xE1u32..=0xFE {
            let c = s.get(&code).copied().expect("every Symbol code >= 0xE1 is defined");
            assert!(
                !('\u{25A0}'..='\u{25FF}').contains(&c),
                "code {code:#X} still maps to a geometric shape ({c:?})"
            );
        }
    }

    #[test]
    fn unmappable_ligature_names_are_not_faked() {
        // `ft`, `fb` and `ct` have no Unicode ligature. They used to resolve to
        // U+FB00 (ff), putting a character in the extracted text that the page
        // does not contain.
        assert_eq!(agl("ft"), None);
        assert_eq!(agl("fb"), None);
        assert_eq!(agl("ct"), None);
        assert_eq!(agl("st"), Some('\u{FB06}'), "st really is a Unicode ligature");
    }
}
