#[cfg(test)]
mod pdfjs_parity_interp_tests {
    use crate::outlines::GlyphProgram;
    use crate::type1::Type1Font;
    use crate::*;
    use lopdf::content::Operation;
    use lopdf::{dictionary, Stream};
    use std::sync::Arc;

    fn op(name: &str, operands: Vec<Object>) -> Operation {
        Operation::new(name, operands)
    }

    #[test]
    fn closed_strokes_set_closed_flag_and_open_loop_does_not() {
        let doc = Document::with_version("1.7");
        // `re S` -> closed = true
        let ops_re = vec![op("re", vec![0.into(), 0.into(), 20.into(), 20.into()]), op("S", vec![])];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops_re, None, GraphicsState::default(), &mut prims, 0, false);
        let (_, closed_re) = prims
            .iter()
            .find_map(|p| match p {
                Prim::Stroke { miter, .. } => Some(decode_stroke_miter(*miter)),
                _ => None,
            })
            .expect("re S emits Stroke");
        assert!(closed_re, "re S must preserve closed=true");

        // Open path returning to start without `h` -> closed = false
        let ops_open = vec![
            op("m", vec![0.into(), 0.into()]),
            op("l", vec![20.into(), 0.into()]),
            op("l", vec![20.into(), 20.into()]),
            op("l", vec![0.into(), 0.into()]),
            op("S", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops_open, None, GraphicsState::default(), &mut prims, 0, false);
        let (_, closed_open) = prims
            .iter()
            .find_map(|p| match p {
                Prim::Stroke { miter, .. } => Some(decode_stroke_miter(*miter)),
                _ => None,
            })
            .expect("open S emits Stroke");
        assert!(!closed_open, "open path without h/s must keep closed=false");

        // Wire v13 sets closed bit (1) and hairline bit (2).
        let ops_hair = vec![
            op("w", vec![0.into()]),
            op("re", vec![0.into(), 0.into(), 10.into(), 10.into()]),
            op("S", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops_hair, None, GraphicsState::default(), &mut prims, 0, false);
        let page = PageData { width: 100.0, height: 100.0, prims, truncated: false };
        let wire = wire::serialize(&page);
        assert_eq!(*wire.last().unwrap(), 3, "v13 stroke_flags must carry closed(1)|hairline(2)");
    }

    #[test]
    fn anisotropic_ctm_expands_stroke_with_true_axis_widths() {
        let doc = Document::with_version("1.7");
        let ops = vec![
            op("cm", vec![10.into(), 0.into(), 0.into(), 1.into(), 0.into(), 0.into()]),
            op("w", vec![2.into()]),
            // Vertical segment in user space (0,0)-(0,10) -> width along X = 2*10 = 20
            op("m", vec![0.into(), 0.into()]),
            op("l", vec![0.into(), 10.into()]),
            op("S", vec![]),
            // Horizontal segment in user space (0,0)-(10,0) -> width along Y = 2*1 = 2
            op("m", vec![0.into(), 0.into()]),
            op("l", vec![10.into(), 0.into()]),
            op("S", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops, None, GraphicsState::default(), &mut prims, 0, false);
        let fills: Vec<&Vec<Vec<(f32, f32)>>> = prims
            .iter()
            .filter_map(|p| match p {
                Prim::Fill { contours, .. } => Some(contours),
                _ => None,
            })
            .collect();
        assert_eq!(fills.len(), 2, "anisotropic strokes expand to Fill contours");
        let bbox = |cs: &[Vec<(f32, f32)>]| {
            let (mut x0, mut y0, mut x1, mut y1) = (f32::INFINITY, f32::INFINITY, f32::NEG_INFINITY, f32::NEG_INFINITY);
            for &(x, y) in cs.iter().flatten() {
                x0 = x0.min(x); y0 = y0.min(y); x1 = x1.max(x); y1 = y1.max(y);
            }
            (x1 - x0, y1 - y0)
        };
        let (vw, _) = bbox(fills[0]);
        let (_, hh) = bbox(fills[1]);
        assert!((vw - 20.0).abs() < 0.2, "vertical stroke under 10x X CTM must be 20pt wide, got {vw}");
        assert!((hh - 2.0).abs() < 0.2, "horizontal stroke under 1x Y CTM must be 2pt tall, got {hh}");
    }

    #[test]
    fn negative_line_width_and_miter_clamp_and_negative_dash_rejection() {
        let doc = Document::with_version("1.7");
        let ops = vec![
            op("w", vec![(-4.0f32).into()]),
            op("M", vec![0.25f32.into()]),
            op("d", vec![Object::Array(vec![3.into(), (-1).into()]), 0.into()]),
            op("m", vec![0.into(), 0.into()]),
            op("l", vec![10.into(), 0.into()]),
            op("S", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops, None, GraphicsState::default(), &mut prims, 0, false);
        let (w, m, dash) = prims
            .iter()
            .find_map(|p| match p {
                Prim::Stroke { width, miter, dash, .. } => Some((*width, *miter, dash.clone())),
                _ => None,
            })
            .expect("stroke emitted");
        assert!((w - 4.0).abs() < 1e-4, "-4 w must abs()-normalize to 4.0, got {w}");
        assert!((m - 1.0).abs() < 1e-4, "M < 1.0 must clamp to 1.0, got {m}");
        assert!(dash.is_empty(), "dash array with negative entry must be rejected to solid");
    }

    #[test]
    fn bm_unknown_array_resets_to_normal_and_smask_preserves_blend_mode() {
        let mut doc = Document::with_version("1.7");
        let mask_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Form",
                "BBox" => vec![0.into(), 0.into(), 50.into(), 50.into()],
                "Group" => dictionary! { "S" => "Transparency" },
            },
            b"1 g 0 0 50 50 re f".to_vec(),
        ));
        let gs_mul = doc.add_object(dictionary! {
            "BM" => "Multiply",
            "SMask" => dictionary! { "S" => "Luminosity", "G" => Object::Reference(mask_id) },
        });
        let gs_unknown = doc.add_object(dictionary! {
            "BM" => vec![Object::Name(b"VendorUnknownMode".to_vec())],
            "SMask" => "None",
        });
        let res = dictionary! {
            "ExtGState" => dictionary! {
                "GM" => Object::Reference(gs_mul),
                "GU" => Object::Reference(gs_unknown),
            }
        };
        let ops = vec![
            op("gs", vec![Object::Name(b"GM".to_vec())]),
            op("re", vec![0.into(), 0.into(), 20.into(), 20.into()]),
            op("f", vec![]),
            op("gs", vec![Object::Name(b"GU".to_vec())]),
            op("re", vec![30.into(), 0.into(), 20.into(), 20.into()]),
            op("f", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops, Some(&res), GraphicsState::default(), &mut prims, 0, false);

        // First fill must be wrapped in GroupPush(Multiply) outside SoftMaskPush, with inner Fill set to Normal.
        assert!(matches!(prims.first(), Some(Prim::GroupPush { blend: BlendMode::Multiply, .. })));
        assert!(matches!(prims.get(1), Some(Prim::SoftMaskPush { .. })));
        assert!(matches!(prims.get(2), Some(Prim::Fill { blend: BlendMode::Normal, .. })));
        // Second fill after `/BM [/VendorUnknownMode]` must reset to Normal.
        assert!(matches!(prims.last(), Some(Prim::Fill { blend: BlendMode::Normal, .. })));
    }

    #[test]
    fn soft_mask_coalesces_disjoint_shapes_but_not_overlapping_shapes() {
        let mut doc = Document::with_version("1.7");
        let mask_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Form",
                "BBox" => vec![0.into(), 0.into(), 100.into(), 100.into()],
                "Group" => dictionary! { "S" => "Transparency" },
            },
            b"0.5 g 0 0 100 100 re f".to_vec(),
        ));
        let gs_id = doc.add_object(dictionary! {
            "SMask" => dictionary! { "S" => "Luminosity", "G" => Object::Reference(mask_id) },
        });
        let res = dictionary! { "ExtGState" => dictionary! { "G1" => Object::Reference(gs_id) } };

        // Disjoint shapes coalesce into 1 bracket.
        let disjoint_ops = vec![
            op("gs", vec![Object::Name(b"G1".to_vec())]),
            op("re", vec![0.into(), 0.into(), 10.into(), 10.into()]),
            op("f", vec![]),
            op("re", vec![50.into(), 50.into(), 10.into(), 10.into()]),
            op("f", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &disjoint_ops, Some(&res), GraphicsState::default(), &mut prims, 0, false);
        assert_eq!(prims.iter().filter(|p| matches!(p, Prim::SoftMaskPush { .. })).count(), 1);

        // Overlapping shapes get 2 separate brackets per §11.6.5.1.
        let overlap_ops = vec![
            op("gs", vec![Object::Name(b"G1".to_vec())]),
            op("re", vec![0.into(), 0.into(), 30.into(), 30.into()]),
            op("f", vec![]),
            op("re", vec![10.into(), 10.into(), 30.into(), 30.into()]),
            op("f", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &overlap_ops, Some(&res), GraphicsState::default(), &mut prims, 0, false);
        assert_eq!(prims.iter().filter(|p| matches!(p, Prim::SoftMaskPush { .. })).count(), 2);
    }

    #[test]
    fn deferred_clip_empty_w_n_and_non_path_ops_do_not_flush_clip() {
        let doc = Document::with_version("1.7");
        // Empty `W n` must emit an empty clip (not drop it).
        let ops_empty = vec![op("W", vec![]), op("n", vec![])];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops_empty, None, GraphicsState::default(), &mut prims, 0, false);
        assert_eq!(prims.iter().filter(|p| matches!(p, Prim::ClipPush { .. })).count(), 1);

        // `W W* n` emits ONE even-odd clip, and segments after `W` are included.
        let ops_deferred = vec![
            op("m", vec![0.into(), 0.into()]),
            op("W", vec![]),
            op("l", vec![50.into(), 0.into()]),
            op("l", vec![50.into(), 50.into()]),
            op("W*", vec![]),
            op("BT", vec![]),
            op("ET", vec![]),
            op("n", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops_deferred, None, GraphicsState::default(), &mut prims, 0, false);
        let clips: Vec<(bool, usize)> = prims
            .iter()
            .filter_map(|p| match p {
                Prim::ClipPush { even_odd, path_ops, .. } => {
                    Some((*even_odd, path_ops.as_ref().map(|v| v.len()).unwrap_or(0)))
                }
                _ => None,
            })
            .collect();
        assert_eq!(clips.len(), 1, "W W* n must emit exactly one clip");
        assert!(clips[0].0, "W* must override W to even_odd=true");
        assert!(clips[0].1 >= 3, "segments added after W must be included in the clip");
    }

    #[test]
    fn grayscale_transparency_group_desaturates_child_colors() {
        let mut doc = Document::with_version("1.7");
        let form_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Form",
                "BBox" => vec![0.into(), 0.into(), 50.into(), 50.into()],
                "Group" => dictionary! {
                    "S" => "Transparency",
                    "CS" => "DeviceGray",
                    "I" => true,
                },
            },
            b"1 0 0 rg 0 0 50 50 re f".to_vec(),
        ));
        let res = dictionary! { "XObject" => dictionary! { "Fm0" => Object::Reference(form_id) } };
        let ops = vec![op("Do", vec![Object::Name(b"Fm0".to_vec())])];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops, Some(&res), GraphicsState::default(), &mut prims, 0, false);
        let fill_argb = prims
            .iter()
            .find_map(|p| match p {
                Prim::Fill { argb, .. } => Some(*argb),
                _ => None,
            })
            .expect("gray group emits fill");
        let r = (fill_argb >> 16) & 0xFF;
        let g = (fill_argb >> 8) & 0xFF;
        let b = fill_argb & 0xFF;
        assert_eq!((r, g, b), (r, r, r), "pure red in /CS /DeviceGray group must be desaturated");
        assert!((r as i32 - 77).abs() <= 1, "Rec.601 luma of red is ~77, got {r}");
    }

    #[test]
    fn form_cycle_detection_and_deep_acyclic_and_inherited_font() {
        let mut doc = Document::with_version("1.7");
        // Self-referential Form XObject cycle terminates immediately on first cycle.
        let cyc_id = doc.new_object_id();
        let cyc_stream = Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Form",
                "BBox" => vec![0.into(), 0.into(), 10.into(), 10.into()],
                "Resources" => dictionary! { "XObject" => dictionary! { "Self" => Object::Reference(cyc_id) } },
            },
            b"0 0 5 5 re f /Self Do".to_vec(),
        );
        doc.objects.insert(cyc_id, Object::Stream(cyc_stream));
        let res = dictionary! { "XObject" => dictionary! { "Self" => Object::Reference(cyc_id) } };
        let mut prims = Vec::new();
        interpret_content(
            &doc,
            &[op("Do", vec![Object::Name(b"Self".to_vec())])],
            Some(&res),
            GraphicsState::default(),
            &mut prims,
            0,
            false,
        );
        assert_eq!(prims.iter().filter(|p| matches!(p, Prim::Fill { .. })).count(), 1);

        // Acyclic chain 15 levels deep (past old depth<10 limit) reaches the leaf!
        let mut child_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Form",
                "BBox" => vec![0.into(), 0.into(), 10.into(), 10.into()],
            },
            b"0 0 5 5 re f".to_vec(),
        ));
        for _ in 0..14 {
            child_id = doc.add_object(Stream::new(
                dictionary! {
                    "Type" => "XObject", "Subtype" => "Form",
                    "BBox" => vec![0.into(), 0.into(), 10.into(), 10.into()],
                    "Resources" => dictionary! { "XObject" => dictionary! { "C" => Object::Reference(child_id) } },
                },
                b"/C Do".to_vec(),
            ));
        }
        let deep_res = dictionary! { "XObject" => dictionary! { "Root" => Object::Reference(child_id) } };
        let mut prims = Vec::new();
        interpret_content(
            &doc,
            &[op("Do", vec![Object::Name(b"Root".to_vec())])],
            Some(&deep_res),
            GraphicsState::default(),
            &mut prims,
            0,
            false,
        );
        assert_eq!(prims.iter().filter(|p| matches!(p, Prim::Fill { .. })).count(), 1);
    }

    #[test]
    fn embedded_font_tr7_clips_using_real_outlines_even_without_unicode() {
        let doc = Document::with_version("1.7");
        let t1 = Type1Font {
            glyphs: [(
                "A".to_string(),
                vec![vec![(0.0, 0.0), (1000.0, 0.0), (1000.0, 1000.0), (0.0, 1000.0), (0.0, 0.0)]],
            )]
            .into_iter()
            .collect(),
            encoding: [(65u32, "A".to_string())].into_iter().collect(),
            font_matrix: [0.001, 0.0, 0.0, 0.001, 0.0, 0.0],
        };
        let fi = FontInfo {
            two_byte: false, wmode: 0, vertical_metrics: Arc::default(),
            default_vertical: (0.880, -1.0), cid_to_gid: None, to_unicode: None,
            encoding: Arc::default(), // No Unicode mapping -> s.isEmpty()!
            cmap_uni: Arc::default(), cmap: None,
            widths: Arc::new([(65u32, 0.5)].into_iter().collect()),
            default_width: 0.5, t3: None, style: FontStyle::default(),
            family: 0, base_font: String::new(),
            glyph_program: Some(Arc::new(GlyphProgram::Type1(t1))),
            glyph_names: Arc::new([(65u32, "A".to_string())].into_iter().collect()),
        };
        let ops = vec![
            op("BT", vec![]),
            op("Tr", vec![7.into()]),
            op("Tm", vec![1.into(), 0.into(), 0.5f32.into(), 1.into(), 10.into(), 20.into()]),
            op("Tj", vec![Object::string_literal("A")]),
            op("ET", vec![]),
        ];
        let mut prims = Vec::new();
        let gs = GraphicsState { font_key: b"F1".to_vec(), font_size: 20.0, ..Default::default() };
        interpret_content_with_font(&doc, &ops, None, gs, &mut prims, 0, false, None, Some(fi));
        assert!(
            prims.iter().any(|p| matches!(p, Prim::ClipPush { path_ops: Some(ops), .. } if ops.len() >= 4)),
            "embedded Tr 7 must emit real outline ClipPush even with no Unicode mapping"
        );
        assert!(
            !prims.iter().any(|p| matches!(p, Prim::TextClipApply)),
            "embedded Tr 7 clip should not fall back to empty substitute TextClipApply"
        );
    }

    #[test]
    fn filtered_inline_images_glued_numbers_and_nested_operands() {
        // Glued numbers: 100.5.25 -> 100.5, 0.25
        let ops = content::parse_operations_lenient(b"100.5.25 m");
        assert_eq!(ops.len(), 1);
        assert_eq!(ops[0].operands.len(), 2);

        // Nested operands: /F2 /GS2 gs 5.711 Tf -> gs [/GS2], Tf [/F2, 5.711]
        let ops = content::parse_operations_lenient(b"/F2 /GS2 gs 5.711 Tf");
        assert_eq!(ops[0].operator, "gs");
        assert_eq!(ops[0].operands, vec![Object::Name(b"GS2".to_vec())]);
        assert_eq!(ops[1].operator, "Tf");
        assert_eq!(ops[1].operands.len(), 2);
        assert_eq!(ops[1].operands[0], Object::Name(b"F2".to_vec()));

        // DCT inline image containing false ` EI ` inside APP0 segment before EOI 0xFFD9,
        // followed by `/GS1 gs` (which old plausible_resume rejected!).
        let mut dct = b"BI /W 1 /H 1 /CS /G /BPC 8 /F /DCT ID ".to_vec();
        let jpeg = vec![
            0xFF, 0xD8, // SOI
            0xFF, 0xE0, 0x00, 0x08, b' ', b'E', b'I', b' ', b'Q', b' ', // APP0 containing ` EI Q `
            0xFF, 0xD9, // EOI
        ];
        dct.extend_from_slice(&jpeg);
        dct.extend_from_slice(b" EI /GS1 gs");
        let ops = content::parse_operations_lenient(&dct);
        assert_eq!(ops.len(), 2);
        assert_eq!(ops[0].operator, "BI");
        assert_eq!(ops[1].operator, "gs");
        if let Object::Stream(s) = &ops[0].operands[0] {
            assert_eq!(s.content, jpeg);
        } else {
            panic!("expected inline image stream");
        }

        // ASCII85 inline image abutting EI without preceding whitespace, followed by `(Hi) Tj`.
        let a85 = b"BI /W 1 /H 1 /CS /G /BPC 8 /F /A85 ID 9jqo^~>EI (Hi) Tj";
        let ops = content::parse_operations_lenient(a85);
        assert_eq!(ops.len(), 2);
        assert_eq!(ops[0].operator, "BI");
        assert_eq!(ops[1].operator, "Tj");
    }

    #[test]
    fn direct_pattern_type2_dict_and_d1_bbox_clip_and_unclosed_bt_reset() {
        let mut doc = Document::with_version("1.7");
        // Direct PatternType 2 dictionary inside /Resources /Pattern
        let fn_obj = dictionary! {
            "FunctionType" => 2,
            "Domain" => vec![0.into(), 1.into()],
            "C0" => vec![1.0f32.into(), 0.0f32.into(), 0.0f32.into()],
            "C1" => vec![0.0f32.into(), 0.0f32.into(), 1.0f32.into()],
            "N" => 1.0f32,
        };
        let shading = dictionary! {
            "ShadingType" => 2,
            "ColorSpace" => "DeviceRGB",
            "Coords" => vec![0.into(), 0.into(), 50.into(), 0.into()],
            "Function" => Object::Dictionary(fn_obj),
        };
        let pat_dict = dictionary! {
            "Type" => "Pattern",
            "PatternType" => 2,
            "Shading" => Object::Dictionary(shading),
        };
        let font = doc.add_object(dictionary! {
            "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica",
        });
        let res = dictionary! {
            "Pattern" => dictionary! { "P1" => Object::Dictionary(pat_dict) },
            "Font" => dictionary! { "F1" => Object::Reference(font) },
        };
        let ops = vec![
            op("cs", vec![Object::Name(b"Pattern".to_vec())]),
            op("scn", vec![Object::Name(b"P1".to_vec())]),
            op("re", vec![0.into(), 0.into(), 50.into(), 50.into()]),
            op("f", vec![]),
            // Pattern on text (`color` #11)
            op("BT", vec![]),
            op("Tf", vec![Object::Name(b"F1".to_vec()), 24.into()]),
            op("Tj", vec![Object::string_literal("A")]),
            op("ET", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops, Some(&res), GraphicsState::default(), &mut prims, 0, false);
        let images = prims.iter().filter(|p| matches!(p, Prim::Image { .. })).count();
        assert_eq!(images, 2, "both direct PatternType 2 fill and patterned text must paint");

        // `d1` emits bbox ClipPush
        let d1_ops = vec![
            op("d1", vec![500.into(), 0.into(), 0.into(), 0.into(), 500.into(), 700.into()]),
            op("re", vec![0.into(), 0.into(), 100.into(), 100.into()]),
            op("f", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &d1_ops, None, GraphicsState::default(), &mut prims, 0, false);
        assert!(prims.iter().any(|p| matches!(p, Prim::ClipPush { .. })), "d1 must clip to bbox");

        // Unclosed BT with Tr 7 followed by another BT must flush+pop instead of leaking
        let bt_ops = vec![
            op("BT", vec![]),
            op("Tf", vec![Object::Name(b"F1".to_vec()), 12.into()]),
            op("Tr", vec![7.into()]),
            op("Tj", vec![Object::string_literal("A")]),
            // Missing ET! Second BT starts directly:
            op("BT", vec![]),
            op("Tr", vec![0.into()]),
            op("Tj", vec![Object::string_literal("B")]),
            op("ET", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &bt_ops, Some(&res), GraphicsState::default(), &mut prims, 0, false);
        let applies = prims.iter().filter(|p| matches!(p, Prim::TextClipApply)).count();
        let pops = prims.iter().filter(|p| matches!(p, Prim::ClipPop)).count();
        assert_eq!(applies, 1, "unclosed BT must flush stale substitute textClipPath");
        assert_eq!(pops, 1, "flushed unclosed BT clip must be immediately popped");
    }
}
