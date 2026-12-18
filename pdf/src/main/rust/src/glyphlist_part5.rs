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
        assert!(s.len() >= 200, "symbol len {} < 200", s.len());
    }

    #[test]
    fn zapf_full() {
        let z = zapf();
        assert!(z.len() >= 200, "zapf len {} < 200", z.len());
    }

    #[test]
    fn mu_is_the_micro_sign_not_greek_mu() {
        assert_eq!(agl("mu"), Some('\u{00B5}'));
        assert_eq!(agl("mugreek"), Some('\u{03BC}'));
    }

    #[test]
    fn mac_roman_db_is_currency() {
        assert_eq!(mac_roman().get(&0xDB), Some(&'\u{00A4}'));
    }

    #[test]
    fn symbol_upper_range_is_the_symbol_encoding() {
        let s = symbol();
        assert_eq!(s.get(&0xE5), Some(&'\u{2211}'), "0xE5 is summation");
        assert_eq!(s.get(&0xF2), Some(&'\u{222B}'), "0xF2 is integral");
        assert_eq!(s.get(&0xE1), Some(&'\u{2329}'), "0xE1 is angleleft");
        assert_eq!(s.get(&0xF1), Some(&'\u{232A}'), "0xF1 is angleright");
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
        assert_eq!(agl("ft"), None);
        assert_eq!(agl("fb"), None);
        assert_eq!(agl("ct"), None);
        assert_eq!(agl("st"), Some('\u{FB06}'), "st really is a Unicode ligature");
    }
}
