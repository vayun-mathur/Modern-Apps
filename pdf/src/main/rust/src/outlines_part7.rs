#[cfg(test)]
mod tricky_and_ops_tests {
    use super::tricky_test_helpers::*;
    use super::*;
    use crate::fonts::{FontInfo, FontStyle};
    use crate::model::PathOp;
    use std::sync::Arc;

    #[test]
    fn is_tricky_font_name_matches_all_tricky_fonts_js_families_and_strips_subset_prefix() {
        let positives = [
            "cpop",
            "CPOP",
            "DFGirl-W6-WIN-BF",
            "DFGothic-EB",
            "DFGyoSho-Lt",
            "DFHei",
            "DFHei-Md-HK-BF",
            "DFHSGothic-W5",
            "DFHSMincho-W3",
            "DFHSMincho-W7",
            "DFKaiSho-SB",
            "DFKaiShu",
            "DFKai-SB",
            "dfkai-sb",
            "DFMing",
            "DLC",
            "DLCLiShu",
            "DLCHayBold",
            "DLCHayMedium",
            "DLCKaiMedium",
            "DLCMingBold",
            "DLCMingMedium",
            "DLCHeavy",
            "HuaTianKaiTi?",
            "HuaTianKaiTi",
            "HuaTianSongTi?",
            "HuaTianSongTi",
            "Ming(for ISO10646)",
            "MingLiU",
            "mingliu",
            "ABCDEF+MingLiU",
            "XYZQWE+PMingLiU",
            "ABCDEF+DFKai-SB",
            "MingMedium",
            "PMingLiU",
            "MingLi43",
            "FZKai",
            "FZSong",
            "STSong",
            "ABCDEF+STSong-Light",
        ];
        for name in positives {
            assert!(is_tricky_font_name(name), "expected tricky: {name}");
        }
        let negatives = [
            "",
            "ABCDEF+",
            "Helvetica",
            "Arial",
            "Times-Roman",
            "Courier",
            "Roboto",
            "NotoSansCJKjp-Regular",
            "SimSun",
            "ABCDEF+Helvetica",
            "DejaVuSans",
        ];
        for name in negatives {
            assert!(!is_tricky_font_name(name), "expected non-tricky: {name}");
        }
    }

    #[test]
    fn skrifa_bytecode_vm_executes_fpgm_prep_and_glyph_shpix_with_exact_curves() {
        // prep: store 200 * 64 = 12800 (F26Dot6, = +200 font units at ppem=upm) in storage[0]
        // PUSHB[0] 0, PUSHW[0] 12800, WS
        let prep: &[u8] = &[0xB0, 0x00, 0xB8, 0x32, 0x00, 0x42];
        // fpgm: define function 0: read storage[0], set freedom vector to X, run SHPIX
        // PUSHB[0] 0, FDEF, PUSHB[0] 0, RS, SVTCA[1], SHPIX, ENDF
        let fpgm: &[u8] = &[0xB0, 0x00, 0x2C, 0xB0, 0x00, 0x43, 0x01, 0x38, 0x2D];
        // Glyph 1 ('A'): 5-point contour with 1 off-curve quadratic control point, plus
        // bytecode that shifts all 5 points via CALL(0):
        // PUSHB[4] 0, 1, 2, 3, 4, PUSHB[0] 5, SLOOP, PUSHB[0] 0, CALL
        let glyph_instr: &[u8] = &[0xB4, 0, 1, 2, 3, 4, 0xB0, 5, 0x17, 0xB0, 0, 0x2B];
        let g1 = encode_simple_glyph(
            &[(0, 0, true), (100, 0, true), (200, 100, false), (100, 200, true), (0, 200, true)],
            glyph_instr,
        );
        let ttf = build_test_ttf(
            Some("MingLiU"),
            &[vec![], g1, vec![], vec![], vec![]],
            &[(' ' as u16, 4), ('A' as u16, 1)],
            Some(fpgm),
            Some(prep),
        );

        assert!(is_tricky_sfnt(&ttf, 0, "ABCDEF+MingLiU"));
        let fi = make_sfnt_font_info(ttf.clone(), "ABCDEF+MingLiU", true);
        let (ops, upm) = fi.glyph_outline_ops('A' as u32).expect("hinted ops");
        assert_eq!(upm, 1000.0);
        assert!(ops.iter().any(|op| matches!(op, PathOp::Cubic(..))), "must emit exact Cubic");
        assert!(ops.iter().any(|op| matches!(op, PathOp::Line(..))), "must emit exact Line");
        assert!(ops.iter().any(|op| matches!(op, PathOp::Close)), "must close contour");

        // Compare hinted bounds vs unhinted ttf_parser bounds: every X shifted by +200.
        let face = ttf_parser::Face::parse(&ttf, 0).unwrap();
        let mut unhinted_pb = PathOpBuilder::new();
        face.outline_glyph(ttf_parser::GlyphId(1), &mut unhinted_pb).unwrap();
        let (u_min_x, u_max_x) = ops_x_bounds(&unhinted_pb.finish());
        let (h_min_x, h_max_x) = ops_x_bounds(&ops);
        assert!(
            (h_min_x - (u_min_x + 200.0)).abs() < 1.0,
            "min_x {h_min_x} vs {}",
            u_min_x + 200.0
        );
        assert!(
            (h_max_x - (u_max_x + 200.0)).abs() < 1.0,
            "max_x {h_max_x} vs {}",
            u_max_x + 200.0
        );

        // Flattened `glyph_outline` also runs the tricky bytecode VM.
        let (contours, flat_upm) = glyph_outline(&fi, 'A' as u32).expect("hinted contours");
        assert_eq!(flat_upm, 1000.0);
        let flat_min_x = contours[0].iter().map(|p| p.0).fold(f64::INFINITY, f64::min);
        assert!((flat_min_x - 200.0).abs() < 1.0, "flattened min_x {flat_min_x} expected ~200");
    }

    #[test]
    fn composite_glyph_heuristic_detects_unnamed_tricky_font_and_separates_stacked_strokes() {
        let fpgm: &[u8] = &[0xB0, 0x00, 0x21]; // PUSHB[0] 0, POP
        let prep: &[u8] = &[0xB0, 0x00, 0x21]; // PUSHB[0] 0, POP
        let stroke = encode_simple_glyph(
            &[(0, 0, true), (100, 0, true), (100, 100, true), (0, 100, true)],
            &[],
        );
        // Composite GID 3 places GID 1 at (0,0) and GID 2 at (0,0); bytecode shifts
        // component 2's 4 points (4, 5, 6, 7) by +300 px (+19200 = 0x4B00 in F26Dot6) along X.
        let comp_instr: &[u8] = &[
            0xB3, 4, 5, 6, 7, // PUSHB[3] 4, 5, 6, 7
            0xB0, 4, 0x17, // PUSHB[0] 4, SLOOP
            0xB8, 0x4B, 0x00, // PUSHW[0] 19200 (300 * 64)
            0x01, // SVTCA[1] (X axis)
            0x38, // SHPIX
        ];
        let comp = encode_composite_glyph(&[(1, 0, 0), (2, 0, 0)], comp_instr);
        let ttf = build_test_ttf(
            Some("GenericSubsetFont"),
            &[vec![], stroke.clone(), stroke, comp, vec![]],
            &[(' ' as u16, 4), ('C' as u16, 3)],
            Some(fpgm),
            Some(prep),
        );

        assert!(!is_tricky_font_name("GenericSubsetFont"));
        assert!(
            is_tricky_sfnt(&ttf, 0, "GenericSubsetFont"),
            "heuristic must detect tricky composite"
        );

        // Unhinted strokes pile up inside [0, 100].
        let face = ttf_parser::Face::parse(&ttf, 0).unwrap();
        let mut raw_pb = PathOpBuilder::new();
        face.outline_glyph(ttf_parser::GlyphId(3), &mut raw_pb).unwrap();
        let (_, raw_max_x) = ops_x_bounds(&raw_pb.finish());
        assert!((raw_max_x - 100.0).abs() < 1e-3, "unhinted components pile up at [0,100]");

        // Hinted strokes separate: component 2 moves to [300, 400].
        let fi = make_sfnt_font_info(ttf, "GenericSubsetFont", true);
        let (ops, _) = fi.glyph_outline_ops('C' as u32).expect("composite ops");
        let (h_min_x, h_max_x) = ops_x_bounds(&ops);
        assert!((h_min_x - 0.0).abs() < 1.0, "component 1 stays at 0, got {h_min_x}");
        assert!((h_max_x - 400.0).abs() < 1.0, "component 2 shifted to 400, got {h_max_x}");
    }

    #[test]
    fn malformed_infinite_bytecode_terminates_safely_and_falls_back_to_unhinted() {
        // Infinite backward jump: PUSHW[0] -3 (0xFFFD), JMPR (0x1C)
        let inf_loop: &[u8] = &[0xB8, 0xFF, 0xFD, 0x1C];
        let sq = encode_simple_glyph(
            &[(10, 10, true), (90, 10, true), (90, 90, true), (10, 90, true)],
            &[],
        );
        // Case 1: infinite loop in `prep` -> `build_tricky_hinter` fails safely -> unhinted fallback
        let ttf_bad_prep = build_test_ttf(
            Some("DFKai-SB"),
            &[vec![], sq],
            &[('A' as u16, 1)],
            None,
            Some(inf_loop),
        );
        let fi1 = make_sfnt_font_info(ttf_bad_prep, "DFKai-SB", true);
        let (ops1, _) = fi1.glyph_outline_ops('A' as u32).expect("fallback ops on bad prep");
        let (min_x, max_x) = ops_x_bounds(&ops1);
        assert!((min_x - 10.0).abs() < 1e-3 && (max_x - 90.0).abs() < 1e-3);

        // Case 2: infinite loop in glyph instructions -> VM budget terminates safely -> valid outline
        let bad_glyph = encode_simple_glyph(
            &[(10, 10, true), (90, 10, true), (90, 90, true), (10, 90, true)],
            inf_loop,
        );
        let ttf_bad_glyph =
            build_test_ttf(Some("DFKai-SB"), &[vec![], bad_glyph], &[('A' as u16, 1)], None, None);
        let fi2 = make_sfnt_font_info(ttf_bad_glyph, "DFKai-SB", false);
        let (ops2, _) =
            fi2.glyph_outline_ops('A' as u32).expect("safe outline on bad glyph bytecode");
        assert!(!ops2.is_empty());
    }

    #[test]
    fn quadratic_to_cubic_elevation_is_mathematically_lossless() {
        let p0 = (10.0_f64, 20.0_f64);
        let q = (130.0_f64, 260.0_f64);
        let p2 = (250.0_f64, 50.0_f64);

        let mut pb = PathOpBuilder::new();
        pb.move_to_f64(p0.0, p0.1);
        pb.quad_to_f64(q.0, q.1, p2.0, p2.1);
        pb.close_subpath();
        let ops = pb.finish();
        assert_eq!(ops.len(), 3);
        let PathOp::Cubic(c1x, c1y, c2x, c2y, ex, ey) = ops[1] else {
            panic!("expected Cubic, got {:?}", ops[1]);
        };
        let exp_c1x = p0.0 + (2.0 / 3.0) * (q.0 - p0.0);
        let exp_c1y = p0.1 + (2.0 / 3.0) * (q.1 - p0.1);
        let exp_c2x = p2.0 + (2.0 / 3.0) * (q.0 - p2.0);
        let exp_c2y = p2.1 + (2.0 / 3.0) * (q.1 - p2.1);
        assert!((c1x as f64 - exp_c1x).abs() < 1e-4);
        assert!((c1y as f64 - exp_c1y).abs() < 1e-4);
        assert!((c2x as f64 - exp_c2x).abs() < 1e-4);
        assert!((c2y as f64 - exp_c2y).abs() < 1e-4);
        assert!((ex as f64 - p2.0).abs() < 1e-4);
        assert!((ey as f64 - p2.1).abs() < 1e-4);

        for t in [0.0_f64, 0.1, 0.25, 0.5, 0.75, 0.9, 1.0] {
            let u = 1.0 - t;
            let qx = u * u * p0.0 + 2.0 * u * t * q.0 + t * t * p2.0;
            let qy = u * u * p0.1 + 2.0 * u * t * q.1 + t * t * p2.1;
            let cx = u * u * u * p0.0
                + 3.0 * u * u * t * (c1x as f64)
                + 3.0 * u * t * t * (c2x as f64)
                + t * t * t * (ex as f64);
            let cy = u * u * u * p0.1
                + 3.0 * u * u * t * (c1y as f64)
                + 3.0 * u * t * t * (c2y as f64)
                + t * t * t * (ey as f64);
            assert!((qx - cx).abs() < 1e-3 && (qy - cy).abs() < 1e-3, "mismatch at t={t}");
        }
    }

    #[test]
    fn glyph_outline_ops_caches_drawn_and_blank_outcomes_on_cached_program() {
        let g1 = encode_simple_glyph(
            &[(0, 0, true), (100, 0, true), (100, 100, true), (0, 100, true)],
            &[],
        );
        let ttf = build_test_ttf(
            Some("PlainFont"),
            &[vec![], g1, vec![]],
            &[(' ' as u16, 2), ('A' as u16, 1)],
            None,
            None,
        );
        let fi = make_sfnt_font_info(ttf, "PlainFont", true);
        let GlyphProgram::Cached(cp) = fi.glyph_program.as_deref().unwrap() else {
            panic!("expected Cached program");
        };
        assert_eq!(cp.ops_cache.lock().unwrap().len(), 0);

        let (ops1, upm1) = fi.glyph_outline_ops('A' as u32).expect("ops1");
        assert_eq!(upm1, 1000.0);
        assert_eq!(cp.ops_cache.lock().unwrap().len(), 1);

        let (ops2, upm2) = glyph_outline_ops(&fi, 'A' as u32).expect("ops2");
        assert_eq!(upm2, 1000.0);
        assert_eq!(ops1.len(), ops2.len());
        assert_eq!(cp.ops_cache.lock().unwrap().len(), 1, "second lookup hits cache");

        assert!(fi.glyph_outline_ops(' ' as u32).is_none(), "space is blank");
        assert!(matches!(
            glyph_outline_ops_detailed(&fi, ' ' as u32),
            OutlineOpsOutcome::BlankInFont
        ));
        assert_eq!(cp.ops_cache.lock().unwrap().len(), 2, "blank outcome cached");
    }

    #[test]
    fn type1_lazy_outline_ops_preserves_exact_cubic_curves_without_flattening() {
        // hsbw(0, 500), rmoveto(0, 0), rrcurveto(10, 20, 30, 40, 50, 0), rlineto(-90, -60), endchar
        // Type 1 small numbers: v in -107..=107 encoded as (v + 139) as u8.
        let enc = |v: i32| (v + 139) as u8;
        let cs = vec![
            enc(0),
            enc(100),
            13, // hsbw
            enc(0),
            enc(0),
            21, // rmoveto (0, 0)
            enc(10),
            enc(20),
            enc(30),
            enc(40),
            enc(50),
            enc(0),
            8, // rrcurveto -> c1=(10,20), c2=(40,60), p=(90,60)
            enc(-90),
            enc(-60),
            5,  // rlineto (0, 0)
            14, // endchar
        ];
        let mut raw_glyphs = HashMap::new();
        raw_glyphs.insert("A".to_string(), cs);
        let mut enc_map = HashMap::new();
        enc_map.insert(65u32, "A".to_string());
        let lazy = crate::type1::LazyType1 {
            subrs: Vec::new(),
            raw_glyphs,
            encoding: enc_map,
            font_matrix: [0.001, 0.0, 0.0, 0.001, 0.0, 0.0],
            is_cid: false,
        };
        let prog = GlyphProgram::Cached(Box::new(CachedGlyphProgram {
            kind: CachedKind::Type1Lazy(lazy),
            cache: Mutex::new(HashMap::new()),
            ops_cache: Mutex::new(HashMap::new()),
            tricky_hinter: None,
        }));
        let fi = FontInfo {
            two_byte: false,
            wmode: 0,
            vertical_metrics: Arc::default(),
            default_vertical: (0.880, -1.0),
            cid_to_gid: None,
            to_unicode: None,
            encoding: Arc::default(),
            cmap_uni: Arc::default(),
            cmap: None,
            widths: Arc::default(),
            default_width: 0.5,
            t3: None,
            style: FontStyle::default(),
            family: 0,
            base_font: "TestType1".to_string(),
            glyph_program: Some(Arc::new(prog)),
            glyph_names: Arc::default(),
        };
        let (ops, upm) = fi.glyph_outline_ops(65).expect("type1 ops");
        assert_eq!(upm, 1000.0);
        assert_eq!(ops.len(), 4, "Move + exact Cubic + Line + Close, not flattened");
        let PathOp::Cubic(x1, y1, x2, y2, x, y) = ops[1] else {
            panic!("expected exact Cubic, got {:?}", ops[1]);
        };
        assert_eq!((x1, y1, x2, y2, x, y), (10.0, 20.0, 40.0, 60.0, 90.0, 60.0));
    }
}
