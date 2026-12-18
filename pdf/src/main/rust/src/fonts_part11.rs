// Comprehensive unit tests for all font, CMap, encoding, outline, vertical-writing,
// and Type 1/3/CFF/TrueType parity fixes.

#[cfg(test)]
mod pdfjs_font_parity_tests {
    use super::*;
    use crate::outlines::{glyph_outline_detailed, OutlineOutcome};
    use lopdf::{dictionary, Stream};

    #[test]
    fn item1_predefined_cmaps_and_cid_to_unicode() {
        // Shift-JIS 90ms-RKSJ-H: 0x82A0 ('あ' U+3042) -> CID 842 -> "あ" via Adobe-Japan1-UCS2.
        let rksj = bcmap::load_predefined_cmap("90ms-RKSJ-H").expect("90ms-RKSJ-H loaded");
        assert_eq!(rksj.wmode, 0);
        assert_ne!(
            rksj.to_cid(0x82A0),
            0x82A0,
            "90ms-RKSJ-H must map code to real CID, not identity"
        );
        assert_eq!(rksj.to_unicode(0x82A0).as_deref(), Some("あ"));

        // GBK-EUC-H: 0xD6D0 ('中' U+4E2D) -> real CID -> "中" via Adobe-GB1-UCS2.
        let gbk = bcmap::load_predefined_cmap("GBK-EUC-H").expect("GBK-EUC-H loaded");
        assert_ne!(gbk.to_cid(0xD6D0), 0xD6D0);
        assert_eq!(gbk.to_unicode(0xD6D0).as_deref(), Some("中"));

        // ETen-B5-H (Big5): 0xA4A4 ('中' U+4E2D) -> real CID -> "中" via Adobe-CNS1-UCS2.
        let b5 = bcmap::load_predefined_cmap("ETen-B5-H").expect("ETen-B5-H loaded");
        assert_ne!(b5.to_cid(0xA4A4), 0xA4A4);
        assert_eq!(b5.to_unicode(0xA4A4).as_deref(), Some("中"));

        // KSCms-UHC-H: 0xB0A1 ('가' U+AC00) -> real CID -> "가" via Adobe-Korea1-UCS2.
        let uhc = bcmap::load_predefined_cmap("KSCms-UHC-H").expect("KSCms-UHC-H loaded");
        assert_ne!(uhc.to_cid(0xB0A1), 0xB0A1);
        assert_eq!(uhc.to_unicode(0xB0A1).as_deref(), Some("가"));

        // UniGB-UTF16-H & UniJIS-UTF8-H & UniJIS-UTF16-V
        let uni_gb = bcmap::load_predefined_cmap("UniGB-UTF16-H").expect("UniGB-UTF16-H");
        assert_ne!(uni_gb.to_cid(0x4E2D), 0x4E2D);
        assert_eq!(uni_gb.to_unicode(0x4E2D).as_deref(), Some("中"));

        let uni_jis_v = bcmap::load_predefined_cmap("UniJIS-UTF16-V").expect("UniJIS-UTF16-V");
        assert_eq!(uni_jis_v.wmode, 1);
        assert_eq!(uni_jis_v.to_unicode(0x3042).as_deref(), Some("あ"));

        // New codespace families
        assert!(cmap::predefined_codespace("UniJIS-UTF32-H").is_some());
        assert!(cmap::predefined_codespace("CNS-EUC-H").is_some());
        assert!(cmap::predefined_codespace("KSC-Johab-H").is_some());
        assert!(cmap::predefined_codespace("Roman").is_some());
        assert!(cmap::predefined_codespace("Katakana").is_some());
        assert!(cmap::predefined_codespace("Hiragana").is_some());
    }

    #[test]
    fn item1_non_embedded_gbk_chinese_winansi_promoted_to_gbk_euc_h() {
        let doc = Document::with_version("1.7");
        let font = dictionary! {
            "Type" => "Font",
            "Subtype" => "TrueType",
            "BaseFont" => Object::Name(b"\xCB\xCE\xCC\xE5".to_vec()), // SimSun in GBK
            "Encoding" => "WinAnsiEncoding",
        };
        let fi = font_info(&doc, &font);
        assert!(fi.two_byte, "SimSun misdeclared as WinAnsi must promote to composite");
        let mut s = String::new();
        fi.for_each_code(&[0xD6, 0xD0], |c, _| fi.push_code(c, &mut s));
        assert_eq!(s, "中");
    }

    #[test]
    fn item2_force_bold_flag_bit19_sets_bold_not_italic() {
        let mut doc = Document::with_version("1.7");
        let fd_bold = doc.add_object(dictionary! {
            "Type" => "FontDescriptor",
            "FontName" => "PlainFace",
            "Flags" => (1i64 << 18), // ForceBold = 262144
        });
        let font_bold = dictionary! {
            "Type" => "Font", "Subtype" => "TrueType", "BaseFont" => "PlainFace",
            "FontDescriptor" => fd_bold,
        };
        let fi = font_info(&doc, &font_bold);
        assert!(fi.style.bold, "Flags bit 19 (ForceBold) must set bold=true");
        assert!(!fi.style.italic, "Flags bit 19 (ForceBold) must NOT set italic=true");

        let fd_ital = doc.add_object(dictionary! {
            "Type" => "FontDescriptor",
            "FontName" => "PlainFace",
            "Flags" => 64i64, // Italic
        });
        let font_ital = dictionary! {
            "Type" => "Font", "Subtype" => "TrueType", "BaseFont" => "PlainFace",
            "FontDescriptor" => fd_ital,
        };
        let fi2 = font_info(&doc, &font_ital);
        assert!(fi2.style.italic);
        assert!(!fi2.style.bold);
    }

    #[test]
    fn item3_type3_base_encoding_with_partial_differences() {
        let mut doc = Document::with_version("1.7");
        let pa = doc.add_object(Stream::new(dictionary! {}, b"500 0 d0".to_vec()));
        let pb = doc.add_object(Stream::new(dictionary! {}, b"600 0 d0".to_vec()));
        let pc = doc.add_object(Stream::new(dictionary! {}, b"700 0 d0".to_vec()));
        let font = dictionary! {
            "Type" => "Font", "Subtype" => "Type3",
            "FontMatrix" => vec![0.001.into(), 0.into(), 0.into(), 0.001.into(), 0.into(), 0.into()],
            "CharProcs" => doc.add_object(dictionary! { "a" => pa, "b" => pb, "custom" => pc }),
            "Encoding" => dictionary! {
                "Type" => "Encoding",
                "BaseEncoding" => "WinAnsiEncoding",
                "Differences" => vec![65.into(), "custom".into(), 97.into(), ".notdef".into()],
            },
        };
        let t3 = font_info(&doc, &font).t3.expect("type3");
        assert_eq!(t3.char_procs.get(&65), Some(&pc), "Differences overrides 65");
        assert_eq!(
            t3.char_procs.get(&98),
            Some(&pb),
            "BaseEncoding supplies non-overridden 98 ('b')"
        );
        assert_eq!(t3.char_procs.get(&97), None, "Differences /.notdef removes base entry 97");
    }

    #[test]
    fn item5_mac_roman_and_mac_expert_glyph_names() {
        let doc = Document::with_version("1.7");
        let f_mac = dictionary! {
            "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica",
            "Encoding" => "MacRomanEncoding",
        };
        let names = named_base_encoding_names(&doc, &f_mac);
        assert_eq!(names.get(&0x8E).map(String::as_str), Some("eacute"));
        assert_eq!(names.get(&0xDB).map(String::as_str), Some("currency"));
        let fi_mac = font_info(&doc, &f_mac);
        assert_eq!(fi_mac.widths.get(&0x8E).copied(), Some(0.556), "MacRoman 0x8E eacute width");

        let f_exp = dictionary! {
            "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica",
            "Encoding" => "MacExpertEncoding",
        };
        let enames = named_base_encoding_names(&doc, &f_exp);
        assert_eq!(enames.get(&97).map(String::as_str), Some("Asmall"));
        let (emap, _) = encoding::build(&doc, &f_exp);
        assert_eq!(emap.get(&97), Some(&'a'), "MacExpert Asmall remaps PUA to 'a'");
    }

    #[test]
    fn item6_blank_embedded_glyph_does_not_substitute() {
        let t1 = crate::type1::Type1Font {
            glyphs: [("space".to_string(), Vec::new())].into_iter().collect(),
            encoding: [(32u32, "space".to_string())].into_iter().collect(),
            font_matrix: [0.001, 0.0, 0.0, 0.001, 0.0, 0.0],
        };
        let fi = FontInfo {
            two_byte: false,
            wmode: 0,
            vertical_metrics: Arc::default(),
            default_vertical: (0.88, -1.0),
            cid_to_gid: None,
            to_unicode: None,
            encoding: Arc::new([(32u32, ' '), (65u32, 'A')].into_iter().collect()),
            cmap_uni: Arc::default(),
            cmap: None,
            widths: Arc::new([(32u32, 0.25), (65u32, 0.5)].into_iter().collect()),
            default_width: 0.5,
            t3: None,
            style: FontStyle::default(),
            family: 0,
            base_font: "Embedded".to_string(),
            glyph_program: Some(Arc::new(crate::outlines::GlyphProgram::Type1(t1))),
            glyph_names: Arc::new([(32u32, "space".to_string())].into_iter().collect()),
        };
        assert!(matches!(glyph_outline_detailed(&fi, 32), OutlineOutcome::BlankInFont));
        assert!(matches!(glyph_outline_detailed(&fi, 65), OutlineOutcome::BlankInFont));
        let doc = Document::with_version("1.7");
        let mut fonts = HashMap::new();
        fonts.insert(b"F1".to_vec(), fi);
        let gs = GraphicsState { font_key: b"F1".to_vec(), font_size: 12.0, ..Default::default() };
        let mut prims = Vec::new();
        show_string(&doc, &mut prims, &gs, &fonts, &IDENTITY, b"A", 0);
        // Must NOT emit a painting substitute Text record (outline must be true, argb 0).
        for p in &prims {
            if let Prim::Text { outline, argb, .. } = p {
                assert!(*outline, "blank embedded glyph must not paint substitute text");
                assert_eq!(*argb, 0);
            }
        }
    }

    #[test]
    fn item7_negative_tf_font_size_emits_valid_wire_metrics() {
        let doc = Document::with_version("1.7");
        let mut fonts = HashMap::new();
        fonts.insert(
            b"F1".to_vec(),
            font_info(
                &doc,
                &dictionary! { "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica" },
            ),
        );
        // Flipped CTM [-1 0 0 -1] with Tf = -12 -> upright +12 text (det > 0).
        let gs = GraphicsState {
            font_key: b"F1".to_vec(),
            font_size: -12.0,
            ctm: [-1.0, 0.0, 0.0, -1.0, 100.0, 100.0],
            ..Default::default()
        };
        let mut prims = Vec::new();
        show_string(&doc, &mut prims, &gs, &fonts, &IDENTITY, b"A", 0);
        let (size, angle, adv) = prims
            .iter()
            .find_map(|p| match p {
                Prim::Text { size, angle, advance, .. } => Some((*size, *angle, *advance)),
                _ => None,
            })
            .expect("text prim");
        assert!((size - 12.0).abs() < 1e-3, "expected +12, got {size}");
        assert!(angle.abs() < 1e-3, "expected 0 deg, got {angle}");
        assert!(adv > 5.0, "positive advance expected, got {adv}");
    }

    #[test]
    fn item8_cmap_parser_odd_hex_comments_dicts_and_cidchar() {
        // Left-padded odd hex <041> -> 'A', odd 1-byte <42> -> 'B', % comments, << /WMode 1 >>.
        let tu = b"% comment <0000> <FFFF>\n\
            << /Registry (Adobe) /WMode 1 >> def\n\
            2 beginbfchar\n<01> <041>\n<02> <42>\nendbfchar\n\
            1 begincidchar\n<03> 67\nendcidchar\n";
        let m = cmap::parse(tu);
        assert_eq!(m.get(&1).map(String::as_str), Some("A"));
        assert_eq!(m.get(&2).map(String::as_str), Some("B"));
        assert_eq!(m.get(&3).map(String::as_str), Some("C"));

        let enc_cm = cmap::parse_encoding_cmap(
            b"% /WMode 0 ignored\n<< /WMode 1 >> def\n1 begincidchar\n<041> 42\nendcidchar\n",
        );
        assert_eq!(enc_cm.wmode, 1, "<< /WMode 1 >> must not be swallowed as hex");
        assert_eq!(enc_cm.to_cid(0x41), 42);
    }

    #[test]
    fn item10_wmode1_per_cid_vy_tc_sign_and_vertical_forms() {
        let mut doc = Document::with_version("1.7");
        let desc = doc.add_object(dictionary! {
            "Type" => "Font", "Subtype" => "CIDFontType2", "BaseFont" => "TestCJK",
            "DW2" => vec![880.into(), (-1000).into()],
            "W2" => vec![65.into(), Object::Array(vec![(-900).into(), 500.into(), 700.into()])],
        });
        let font = dictionary! {
            "Type" => "Font", "Subtype" => "Type0", "BaseFont" => "TestCJK",
            "Encoding" => "Identity-V",
            "DescendantFonts" => vec![desc.into()],
        };
        let fi = font_info(&doc, &font);
        assert_eq!(fi.wmode, 1);
        assert!((fi.vertical_vy(65) - 0.700).abs() < 1e-6, "per-CID v_y must be retained");
        assert!((fi.vertical_vy(66) - 0.880).abs() < 1e-6, "unmapped CID uses DW2 v_y");

        // ISO §9.4.4: ty = w1y * Tfs + Tc (positive Tc shifts in +y, reducing downward step).
        let mut fonts = HashMap::new();
        fonts.insert(b"F1".to_vec(), fi);
        let gs = GraphicsState {
            font_key: b"F1".to_vec(),
            font_size: 10.0,
            char_spacing: 2.0,
            ..Default::default()
        };
        let mut prims = Vec::new();
        let adv = show_string(&doc, &mut prims, &gs, &fonts, &IDENTITY, &[0x00, 0x41], 0);
        // w1y = -0.9, Tfs = 10 -> -9.0 + Tc(2.0) = -7.0
        assert!((adv - (-7.0)).abs() < 1e-6, "expected -7.0, got {adv}");

        // Vertical presentation form U+300C -> U+FE41 & prolonged mark U+30FC rotated -90 deg.
        let mut prims2 = Vec::new();
        show_string(&doc, &mut prims2, &gs, &fonts, &IDENTITY, &[0x30, 0x0C, 0x30, 0xFC], 0);
        let texts: Vec<(String, f32)> = prims2
            .iter()
            .filter_map(|p| match p {
                Prim::Text { text, angle, .. } => Some((text.clone(), *angle)),
                _ => None,
            })
            .collect();
        assert_eq!(texts[0].0, "\u{FE41}");
        assert!((texts[1].1 - (-90.0)).abs() < 1e-3);
    }

    #[test]
    fn item12_type1_pfb_headers_and_len_iv_minus_one() {
        // Build a minimal Type 1 with /lenIV -1 (plaintext charstrings) wrapped in PFB segments.
        fn eexec_crypt(plain: &[u8]) -> Vec<u8> {
            let mut r = 55665u16;
            let mut out = Vec::new();
            for &p in [0u8, 0, 0, 0].iter().chain(plain) {
                let c = p ^ (r >> 8) as u8;
                r = (c as u16).wrapping_add(r).wrapping_mul(52845).wrapping_add(22719);
                out.push(c);
            }
            out
        }
        let sq = vec![139, 248, 136, 13, 139, 139, 21, 239, 139, 5, 139, 239, 5, 39, 139, 5, 9, 14];
        let mut priv_seg = Vec::new();
        priv_seg.extend_from_slice(b"/lenIV -1 def\n/CharStrings 1 dict dup begin\n");
        priv_seg.extend_from_slice(format!("/A {} RD ", sq.len()).as_bytes());
        priv_seg.extend_from_slice(&sq); // PLAINTEXT because lenIV == -1!
        priv_seg.extend_from_slice(b" ND\nend\n");

        let ascii_seg = b"%!PS-AdobeFont-1.0\n% /Encoding StandardEncoding\n/FontMatrix [0.001 0.0002 0 0.001 0 0] def\n/Encoding 256 array\ndup\t65 /A put\nreadonly def\ncurrentfile eexec\n";
        let bin_seg = eexec_crypt(&priv_seg);

        let mut pfb = Vec::new();
        pfb.extend_from_slice(&[0x80, 0x01]);
        pfb.extend_from_slice(&(ascii_seg.len() as u32).to_le_bytes());
        pfb.extend_from_slice(ascii_seg);
        pfb.extend_from_slice(&[0x80, 0x02]);
        pfb.extend_from_slice(&(bin_seg.len() as u32).to_le_bytes());
        pfb.extend_from_slice(&bin_seg);
        pfb.extend_from_slice(&[0x80, 0x03]);

        let t1 = crate::type1::parse_lazy(&pfb).expect("PFB + lenIV -1 must parse");
        assert_eq!(t1.encoding.get(&65).map(String::as_str), Some("A"));
        assert!((t1.font_matrix[1] - 0.0002).abs() < 1e-9, "skew retained in FontMatrix");
        let (contours, width) = t1.outline_by_name("A").expect("outline A");
        assert_eq!(contours.len(), 1);
        assert_eq!(width, Some(500.0));
    }

    #[test]
    fn item15_and_16_full_agl_multi_char_pua_and_non_embedded_afm() {
        // Multi-codepoint uniXXXXYYYY, underscore ligatures, PUA remaps, heuristics.
        assert_eq!(encoding::glyph_to_str("uni00660069", "").as_deref(), Some("fi"));
        assert_eq!(encoding::glyph_to_str("f_h", "").as_deref(), Some("fh"));
        assert_eq!(encoding::glyph_to_str("f_t", "").as_deref(), Some("ft"));
        assert_eq!(encoding::glyph_to_str("T_h", "").as_deref(), Some("Th"));
        assert_eq!(encoding::glyph_to_str("Asmall", "").as_deref(), Some("a"));
        assert_eq!(encoding::glyph_to_str("zerooldstyle", "").as_deref(), Some("0"));
        assert_eq!(encoding::glyph_to_str("G41", "").as_deref(), Some("A"));
        assert_eq!(encoding::glyph_to_str("g0042", "").as_deref(), Some("B"));
        assert_eq!(encoding::glyph_to_str("C067", "").as_deref(), Some("C"));
        assert_eq!(encoding::glyph_to_str("a1", "ZapfDingbats").as_deref(), Some("\u{2701}"));

        // Non-embedded Office fonts resolve AFM widths (no flat 0.5 em).
        for face in
            ["Calibri", "Cambria", "TrebuchetMS", "Verdana", "Tahoma", "Impact", "LucidaConsole"]
        {
            assert!(crate::afm::standard_14_widths(face).is_some(), "{face} must resolve AFM");
        }
        // ZapfDingbats gets real per-code AFM widths via aNNN names.
        let doc = Document::with_version("1.7");
        let zapf = font_info(
            &doc,
            &dictionary! { "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "ZapfDingbats" },
        );
        assert!(
            zapf.widths.get(&0x21).is_some(),
            "ZapfDingbats 0x21 (a1) must have real AFM width"
        );

        // Non-embedded CIDFontType2 + Identity-H standard font GID -> Unicode.
        let std_cid = crate::glyphlist::standard_font_cid_to_unicode("Calibri", None)
            .expect("Calibri GID map");
        assert_eq!(std_cid.get(&36).map(String::as_str), Some("A"));
    }
}
