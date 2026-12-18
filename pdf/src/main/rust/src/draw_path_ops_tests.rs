#[cfg(test)]
mod bezier_path_ops_tests {
    use crate::*;
    use lopdf::content::Operation;

    fn op(name: &str, operands: Vec<Object>) -> Operation {
        Operation::new(name, operands)
    }

    #[test]
    fn cubic_fill_emits_single_fill_path_with_even_odd_hole_and_polygons_stay_fill() {
        let doc = Document::with_version("1.7");
        // Square outer + smooth circular Bezier hole with even-odd `f*`.
        let ops = vec![
            op("re", vec![0.into(), 0.into(), 100.into(), 100.into()]),
            op("m", vec![30.into(), 50.into()]),
            op("c", vec![30.into(), 70.into(), 70.into(), 70.into(), 70.into(), 50.into()]),
            op("c", vec![70.into(), 30.into(), 30.into(), 30.into(), 30.into(), 50.into()]),
            op("h", vec![]),
            op("f*", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops, None, GraphicsState::default(), &mut prims, 0, false);
        assert_eq!(prims.len(), 1);
        match &prims[0] {
            Prim::FillPath { ops, even_odd, .. } => {
                assert!(*even_odd);
                assert_eq!(ops.iter().filter(|o| matches!(o, PathOp::Move(..))).count(), 2);
                assert_eq!(ops.iter().filter(|o| matches!(o, PathOp::Cubic(..))).count(), 2);
                assert_eq!(ops.iter().filter(|o| matches!(o, PathOp::Close)).count(), 2);
            }
            _ => panic!("curved fill must emit Prim::FillPath, not pre-flattened Prim::Fill"),
        }

        // Pure polygon path stays Prim::Fill for compatibility.
        let poly = vec![op("re", vec![0.into(), 0.into(), 10.into(), 10.into()]), op("f", vec![])];
        let mut poly_prims = Vec::new();
        interpret_content(&doc, &poly, None, GraphicsState::default(), &mut poly_prims, 0, false);
        assert!(matches!(poly_prims.as_slice(), [Prim::Fill { .. }]));
    }

    #[test]
    fn cubic_stroke_emits_stroke_path_preserving_close_hairline_dashes_and_negative_width() {
        let doc = Document::with_version("1.7");
        let ops = vec![
            op("w", vec![(-3.0f32).into()]),
            op("J", vec![1.into()]),
            op("j", vec![2.into()]),
            op("M", vec![5.0f32.into()]),
            op("d", vec![Object::Array(vec![4.into(), 2.into()]), 1.into()]),
            op("m", vec![0.into(), 0.into()]),
            op("c", vec![10.into(), 20.into(), 30.into(), 20.into(), 40.into(), 0.into()]),
            op("s", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &ops, None, GraphicsState::default(), &mut prims, 0, false);
        match prims.as_slice() {
            [Prim::StrokePath {
                ops,
                width,
                line_cap,
                line_join,
                miter_limit,
                dash_array,
                dash_phase,
                hairline,
                ..
            }] => {
                assert!((*width - 3.0).abs() < 1e-4, "-3 w must abs() to 3.0");
                assert_eq!((*line_cap, *line_join), (1, 2));
                assert!((*miter_limit - 5.0).abs() < 1e-4);
                assert_eq!(dash_array.as_slice(), &[4.0, 2.0]);
                assert!((*dash_phase - 1.0).abs() < 1e-4);
                assert!(!*hairline);
                assert!(ops.iter().any(|o| matches!(o, PathOp::Cubic(..))));
                assert_eq!(ops.last(), Some(&PathOp::Close));
            }
            _ => panic!("expected one Prim::StrokePath"),
        }

        // Hairline 0 w on a cubic curve sets hairline=true, width=0.
        let hair = vec![
            op("w", vec![0.into()]),
            op("m", vec![0.into(), 0.into()]),
            op("c", vec![5.into(), 10.into(), 15.into(), 10.into(), 20.into(), 0.into()]),
            op("S", vec![]),
        ];
        let mut hair_prims = Vec::new();
        interpret_content(&doc, &hair, None, GraphicsState::default(), &mut hair_prims, 0, false);
        assert!(matches!(
            hair_prims.as_slice(),
            [Prim::StrokePath { width, hairline: true, .. }] if *width == 0.0
        ));
    }

    #[test]
    fn cubic_stroke_preserves_degenerate_round_cap_dot_and_aniso_expansion() {
        let doc = Document::with_version("1.7");
        // Degenerate zero-length cubic with round cap -> filled Bezier dot.
        let dot_ops = vec![
            op("w", vec![4.into()]),
            op("J", vec![1.into()]),
            op("m", vec![10.into(), 10.into()]),
            op("c", vec![10.into(), 10.into(), 10.into(), 10.into(), 10.into(), 10.into()]),
            op("S", vec![]),
        ];
        let mut prims = Vec::new();
        interpret_content(&doc, &dot_ops, None, GraphicsState::default(), &mut prims, 0, false);
        assert!(
            matches!(prims.as_slice(), [Prim::FillPath { ops, .. }] if path_ops_have_cubic(ops)),
            "degenerate round-cap cubic must emit filled dot"
        );

        // Anisotropic CTM with non-zero width still expands to Fill for true axis widths.
        let aniso_ops = vec![
            op("cm", vec![5.into(), 0.into(), 0.into(), 1.into(), 0.into(), 0.into()]),
            op("w", vec![2.into()]),
            op("m", vec![0.into(), 0.into()]),
            op("c", vec![0.into(), 5.into(), 5.into(), 10.into(), 10.into(), 10.into()]),
            op("S", vec![]),
        ];
        let mut aniso_prims = Vec::new();
        interpret_content(
            &doc,
            &aniso_ops,
            None,
            GraphicsState::default(),
            &mut aniso_prims,
            0,
            false,
        );
        assert!(matches!(aniso_prims.as_slice(), [Prim::Fill { .. }]));
    }

    #[test]
    fn emit_glyph_path_ops_transforms_and_emits_bezier_fill_and_stroke() {
        let glyph_ops = vec![
            PathOp::Move(0.0, 0.0),
            PathOp::Cubic(0.0, 500.0, 500.0, 1000.0, 1000.0, 1000.0),
            PathOp::Line(1000.0, 0.0),
            PathOp::Close,
        ];
        let ctm: Mat = [0.02, 0.0, 0.0, 0.02, 10.0, 20.0];
        let gs = GraphicsState {
            fill: 0xFF112233,
            stroke: 0xFF445566,
            line_width: 1.5,
            line_cap: 1,
            line_join: 1,
            miter_limit: 4.0,
            blend_mode: BlendMode::Multiply,
            ..Default::default()
        };
        let mut prims = Vec::new();
        assert!(emit_glyph_path_ops(
            &mut prims,
            &glyph_ops,
            &ctm,
            &gs,
            true,
            true,
            1.5,
            &[2.0, 1.0],
            0.5
        ));
        assert_eq!(prims.len(), 2);
        match &prims[0] {
            Prim::FillPath { ops, argb, blend_mode, .. } => {
                assert_eq!(*argb, 0xFF112233);
                assert_eq!(*blend_mode, BlendMode::Multiply as u8);
                assert_eq!(ops[0], PathOp::Move(10.0, 20.0));
                assert_eq!(ops[1], PathOp::Cubic(10.0, 30.0, 20.0, 40.0, 30.0, 40.0));
            }
            _ => panic!("expected FillPath"),
        }
        match &prims[1] {
            Prim::StrokePath { width, dash_array, hairline, .. } => {
                assert!((*width - 1.5).abs() < 1e-4);
                assert_eq!(dash_array.as_slice(), &[2.0, 1.0]);
                assert!(!*hairline);
            }
            _ => panic!("expected StrokePath"),
        }
    }
}
