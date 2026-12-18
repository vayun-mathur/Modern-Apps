// ---------------------------------------------------------------------------
// Simple-font encodings (base encoding + /Differences)
// ---------------------------------------------------------------------------

pub(crate) mod encoding {
    use super::{deref, num, Object};
    use lopdf::Document;
    use std::collections::HashMap;

    /// Build a `code -> unicode char` map for a simple font: start from the base
    /// encoding (WinAnsi / MacRoman / Standard, or Symbol / ZapfDingbats for
    /// those base fonts), then apply any `/Encoding /Differences`.
    ///
    /// Returns `(map, builtin_first)`. `builtin_first` is true when the font is
    /// symbolic AND declares neither `/Encoding` nor `/BaseEncoding`: PDF 9.6.6.1
    /// gives the font program's built-in encoding priority there, so the base is
    /// left empty and the caller layers the built-in map underneath /Differences.
    pub fn build(doc: &Document, font: &lopdf::Dictionary) -> (HashMap<u32, char>, bool) {
        let base_font = font
            .get(b"BaseFont")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_name().ok())
            .map(|n| String::from_utf8_lossy(n).into_owned())
            .unwrap_or_default();

        let enc_obj = font.get(b"Encoding").ok().and_then(|o| deref(doc, o));
        let mut builtin_first = false;
        let base_name = match &enc_obj {
            Some(Object::Name(n)) => Some(String::from_utf8_lossy(n).into_owned()),
            Some(Object::Dictionary(d)) => d
                .get(b"BaseEncoding")
                .ok()
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_name().ok())
                .map(|n| String::from_utf8_lossy(n).into_owned()),
            _ => None,
        };
        let has_differences = matches!(
            &enc_obj,
            Some(Object::Dictionary(d)) if d.get(b"Differences").ok().and_then(|o| deref(doc, o)).is_some()
        );
        let has_explicit_encoding = base_name.is_some() || has_differences;
        let is_embedded = has_embedded_font_file(doc, font);
        let subtype =
            font.get(b"Subtype").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_name().ok());
        let is_truetype = subtype == Some(b"TrueType");
        let (sym_flag, nonsym_flag) = font_symbolic_flags(doc, font);
        // PDF §9.8.2: Symbolic and Nonsymbolic are mutually exclusive, but some
        // generators set both. Ignore Symbolic when Nonsymbolic is also set on a
        // TrueType font with /Differences (pdf.js evaluator.js:3294-3302).
        let effective_symbolic = if is_truetype && sym_flag && nonsym_flag && has_differences {
            false
        } else {
            sym_flag
        };

        // Do not force Symbol/ZapfDingbats tables on embedded fonts that carry an
        // explicit /Encoding (evaluator.js:3315-3323).
        let force_symbol_face = (!is_embedded || !has_explicit_encoding)
            && (base_font.contains("Symbol")
                || base_font.contains("ZapfDingbats")
                || base_font.contains("Dingbats"));

        let mut map = if force_symbol_face && base_font.contains("Symbol") {
            symbol_table()
        } else if force_symbol_face
            && (base_font.contains("ZapfDingbats") || base_font.contains("Dingbats"))
        {
            zapf_table()
        } else if base_name.is_none() && effective_symbolic {
            // Built-in encoding takes priority (PDF 9.6.6.1); the caller layers it
            // in. Only /Differences belongs in this map.
            builtin_first = true;
            HashMap::new()
        } else {
            match base_name.as_deref() {
                Some("WinAnsiEncoding") => win_ansi(),
                Some("MacRomanEncoding") => crate::glyphlist::mac_roman(),
                Some("MacExpertEncoding") => crate::glyphlist::mac_expert(),
                Some("ExpertEncoding") => expert(),
                Some("StandardEncoding") => standard(),
                Some("Symbol") | Some("SymbolSetEncoding") => symbol_table(),
                Some("ZapfDingbats") | Some("ZapfDingbatsEncoding") => zapf_table(),
                // PDF §9.6.6.1 Table 114: non-symbolic Type1/CFF without /Encoding
                // defaults to StandardEncoding; TrueType without Nonsymbolic uses WinAnsi.
                _ => {
                    if is_truetype && !nonsym_flag {
                        win_ansi()
                    } else if matches!(subtype, Some(b"Type1" | b"MMType1")) {
                        standard()
                    } else {
                        win_ansi()
                    }
                }
            }
        };

        // Apply /Differences: [ code /name /name code /name ... ].
        if let Some(Object::Dictionary(d)) = &enc_obj {
            if let Some(Object::Array(diffs)) =
                d.get(b"Differences").ok().and_then(|o| deref(doc, o))
            {
                let mut code = 0u32;
                for item in diffs {
                    let resolved = deref(doc, item).unwrap_or(item);
                    match resolved {
                        Object::Integer(_) | Object::Real(_) => {
                            // Clamp negatives to 0 to match outlines.rs's
                            // /Differences parser, which does `n.max(0)`.
                            code = num(resolved).unwrap_or(0.0).max(0.0) as u32;
                        }
                        Object::Name(name) => {
                            let s = String::from_utf8_lossy(name);
                            if s == ".notdef" {
                                map.remove(&code);
                            } else if let Some(c) = glyph_to_str(&s, &base_font)
                                .and_then(|st| st.chars().next())
                                .or_else(|| glyph_to_char(&s))
                            {
                                map.insert(code, c);
                            }
                            code += 1;
                        }
                        _ => {}
                    }
                }
            }
        }
        (map, builtin_first)
    }

    /// Returns `(Symbolic, Nonsymbolic)` from FontDescriptor `/Flags`
    /// (bit 3 = 4 Symbolic, bit 6 = 32 Nonsymbolic; PDF 9.8.2 Table 123).
    pub(crate) fn font_symbolic_flags(doc: &Document, font: &lopdf::Dictionary) -> (bool, bool) {
        font.get(b"FontDescriptor")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
            .and_then(|d| d.get(b"Flags").ok())
            .and_then(|o| deref(doc, o))
            .and_then(num)
            .map(|f| {
                let bits = f as i64;
                (bits & 4 != 0, bits & 32 != 0)
            })
            .unwrap_or((false, false))
    }

    fn has_embedded_font_file(doc: &Document, font: &lopdf::Dictionary) -> bool {
        let Some(fd) = font
            .get(b"FontDescriptor")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
        else {
            return false;
        };
        fd.get(b"FontFile").is_ok() || fd.get(b"FontFile2").is_ok() || fd.get(b"FontFile3").is_ok()
    }

    /// Resolve a glyph name to a full Unicode string (supports multi-codepoint
    /// `uniXXXXYYYY`, AMS/sequence names, PUA-to-standard remaps, `f_h`/`f_t`/`T_h`
    /// and underscore ligatures, and `Gxx`/`g00xx`/`Cddd` heuristics).
    pub fn glyph_to_str(name: &str, base_font: &str) -> Option<String> {
        if name.is_empty() || name == ".notdef" {
            return None;
        }
        // 1. Full AGL + AMS + sequences + StandardGlyphsUnicode PUA remaps + TeX/Dingbats.
        if let Some(s) = crate::glyphlist::agl_for_text(name, base_font) {
            return Some(s);
        }
        let base = name.split('.').next().unwrap_or(name);
        // 2. Multi-codepoint `uniXXXX[YYYY...]` (4-hex-digit chunks per AGL spec).
        if let Some(hex) = base.strip_prefix("uni") {
            if hex.len() >= 4 && hex.len() % 4 == 0 && hex.is_ascii() {
                let mut units = Vec::with_capacity(hex.len() / 4);
                let mut ok = true;
                for i in (0..hex.len()).step_by(4) {
                    if let Ok(u) = u16::from_str_radix(&hex[i..i + 4], 16) {
                        units.push(u);
                    } else {
                        ok = false;
                        break;
                    }
                }
                if ok && !units.is_empty() {
                    let s = String::from_utf16_lossy(&units);
                    if !s.is_empty() {
                        return Some(s);
                    }
                }
            }
        }
        // 3. `uXXXX`..`uXXXXXX`
        if base.starts_with('u') && (5..=7).contains(&base.len()) && base.is_ascii() {
            if let Ok(cp) = u32::from_str_radix(&base[1..], 16) {
                if let Some(c) = char::from_u32(cp) {
                    return Some(c.to_string());
                }
            }
        }
        // 4. Underscore-separated ligature names (`f_h`, `f_t`, `T_h`, `f_f_i`, etc.).
        if base.contains('_') {
            let mut joined = String::new();
            let mut all_ok = true;
            for part in base.split('_') {
                if part.is_empty() {
                    all_ok = false;
                    break;
                }
                if let Some(s) = glyph_to_str(part, base_font) {
                    joined.push_str(&s);
                } else {
                    all_ok = false;
                    break;
                }
            }
            if all_ok && !joined.is_empty() {
                return Some(joined);
            }
        }
        // 5. Curated common names.
        if let Some(c) = curated(base) {
            return Some(c.to_string());
        }
        // 6. Single-character glyph name (e.g. "A", "a", "1").
        let mut chars = base.chars();
        if let (Some(c), None) = (chars.next(), chars.clone().next()) {
            return Some(c.to_string());
        }
        // 7. Heuristics from pdf.js evaluator.js:3385-3428 (`Gxx`, `g00xx`, `Cddd`/`cddd`).
        if base.is_ascii() {
            let bytes = base.as_bytes();
            let heuristic_cp = match bytes[0] {
                b'G' if base.len() == 3 => u32::from_str_radix(&base[1..], 16).ok(),
                b'g' if base.len() == 5 => u32::from_str_radix(&base[1..], 16).ok(),
                b'C' | b'c' if (3..=4).contains(&base.len()) => base[1..]
                    .parse::<u32>()
                    .ok()
                    .or_else(|| u32::from_str_radix(&base[1..], 16).ok()),
                _ => None,
            };
            if let Some(cp) = heuristic_cp.filter(|&cp| cp > 0) {
                if let Some(c) = char::from_u32(cp) {
                    return Some(c.to_string());
                }
            }
        }
        None
    }

    /// Resolve an Adobe glyph name to a single Unicode scalar. Handles `uniXXXX`,
    /// `uXXXXXX`, the full Adobe Glyph List, single-character names, and named
    /// digits/letters.
    pub fn glyph_to_char(name: &str) -> Option<char> {
        // Strip a font-specific suffix like "name.sc" / "name.alt".
        let base = name.split('.').next().unwrap_or(name);
        if let Some(hex) = base.strip_prefix("uni") {
            // Slicing at byte 4 panics on non-ASCII (e.g. U+FFFD from a bad #XX escape).
            if hex.len() >= 4 && hex.is_ascii() {
                if let Ok(cp) = u32::from_str_radix(&hex[..4], 16) {
                    return char::from_u32(cp);
                }
            }
        }
        if base.starts_with('u') && base.len() >= 5 && base.len() <= 7 && base.is_ascii() {
            if let Ok(cp) = u32::from_str_radix(&base[1..], 16) {
                if let Some(c) = char::from_u32(cp) {
                    return Some(c);
                }
            }
        }
        // Full Adobe Glyph List (standard names).
        if let Some(c) = crate::glyphlist::agl(base) {
            return Some(c);
        }
        if let Some(c) = crate::glyphlist::dingbat_unicode(base) {
            return Some(c);
        }
        if let Some(c) = curated(base) {
            return Some(c);
        }
        // Single-character glyph name (e.g. "A", "a", "1").
        let mut chars = base.chars();
        if let (Some(c), None) = (chars.next(), chars.clone().next()) {
            return Some(c);
        }
        None
    }

    fn curated(name: &str) -> Option<char> {
        let c = match name {
            "space" | "nbspace" => ' ',
            "bullet" => '\u{2022}',
            "periodcentered" => '\u{00B7}',
            "endash" => '\u{2013}',
            "emdash" => '\u{2014}',
            "hyphen" | "sfthyphen" => '-',
            "quoteleft" => '\u{2018}',
            "quoteright" => '\u{2019}',
            "quotedblleft" => '\u{201C}',
            "quotedblright" => '\u{201D}',
            "quotesingle" => '\'',
            "quotedbl" => '"',
            "comma" => ',',
            "period" => '.',
            "colon" => ':',
            "semicolon" => ';',
            "slash" => '/',
            "backslash" => '\\',
            "asterisk" => '*',
            "ampersand" => '&',
            "at" => '@',
            "numbersign" => '#',
            "percent" => '%',
            "dollar" => '$',
            "cent" => '\u{00A2}',
            "sterling" => '\u{00A3}',
            "euro" => '\u{20AC}',
            "yen" => '\u{00A5}',
            "trademark" => '\u{2122}',
            "registered" => '\u{00AE}',
            "copyright" => '\u{00A9}',
            "degree" => '\u{00B0}',
            "plusminus" => '\u{00B1}',
            "multiply" => '\u{00D7}',
            "divide" => '\u{00F7}',
            "ellipsis" => '\u{2026}',
            "dagger" => '\u{2020}',
            "daggerdbl" => '\u{2021}',
            "paragraph" => '\u{00B6}',
            "section" => '\u{00A7}',
            "fi" => '\u{FB01}',
            "fl" => '\u{FB02}',
            "exclam" => '!',
            "question" => '?',
            "parenleft" => '(',
            "parenright" => ')',
            "bracketleft" => '[',
            "bracketright" => ']',
            "braceleft" => '{',
            "braceright" => '}',
            "less" => '<',
            "greater" => '>',
            "equal" => '=',
            "plus" => '+',
            "minus" => '\u{2212}',
            "underscore" => '_',
            "hyphenminus" => '-',
            "arrowright" => '\u{2192}',
            "arrowleft" => '\u{2190}',
            "arrowup" => '\u{2191}',
            "arrowdown" => '\u{2193}',
            "zero" => '0',
            "one" => '1',
            "two" => '2',
            "three" => '3',
            "four" => '4',
            "five" => '5',
            "six" => '6',
            "seven" => '7',
            "eight" => '8',
            "nine" => '9',
            _ => return None,
        };
        Some(c)
    }

    include!("fonts_part13.rs");
}

#[cfg(test)]
mod encrypt_tests {
    use super::*;

    fn build_doc_bytes(title: &[u8]) -> Vec<u8> {
        let mut doc = Document::with_version("1.7");
        let info = doc.add_object(dictionary! {
            "Title" => Object::String(title.to_vec(), lopdf::StringFormat::Literal),
        });
        let pages_id = doc.new_object_id();
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page",
            "Parent" => pages_id,
            "MediaBox" => vec![0.into(), 0.into(), 100.into(), 100.into()],
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => "Pages",
                "Kids" => vec![page_id.into()],
                "Count" => 1,
            }),
        );
        let catalog = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => pages_id });
        doc.trailer.set("Root", catalog);
        doc.trailer.set("Info", info);
        let mut out = Vec::new();
        doc.save_to(&mut out).unwrap();
        out
    }

    fn roundtrip(algo: crate::EncryptAlgo) {
        let title = b"SecretTitle123";
        let plain = build_doc_bytes(title);
        let pw = b"hunter2";
        let enc = crate::encrypt_doc_bytes(&plain, pw, pw, algo).expect("encrypt");
        // Wrong/empty password should not authenticate.
        let mut doc0 = Document::load_mem(&enc).unwrap();
        assert!(doc0.trailer.get(b"Encrypt").is_ok(), "should be encrypted");
        assert_ne!(crate::decrypt_in_place(&mut doc0, b""), crate::DecryptStatus::Ok);
        // Correct password decrypts and recovers the /Title string. Goes
        // through the production open path: plain load_mem cannot carry a
        // user password (lopdf drops every object when its empty-password
        // authentication fails), so decrypt_in_place alone sees a husk.
        let doc = crate::registry::open_decrypted(&enc, pw).expect("open with correct password");
        let info_ref = doc.trailer.get(b"Info").unwrap().as_reference().unwrap();
        let info = doc.get_dictionary(info_ref).unwrap();
        let got = info.get(b"Title").unwrap().as_str().unwrap();
        assert_eq!(got, &title[..], "title should round-trip through {:?}", algo as u8);
    }

    #[test]
    fn rc4_save_roundtrip() {
        roundtrip(crate::EncryptAlgo::Rc4_128);
    }

    #[test]
    fn aes128_save_roundtrip() {
        roundtrip(crate::EncryptAlgo::Aes128);
    }

    #[test]
    fn aes256_save_roundtrip() {
        roundtrip(crate::EncryptAlgo::Aes256);
    }
}
