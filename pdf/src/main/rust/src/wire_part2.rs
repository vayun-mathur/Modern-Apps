#[cfg(test)]
mod wire_v14_path_tests {
    use super::*;

    struct V14Reader<'a> {
        buf: &'a [u8],
        pos: usize,
    }
    impl<'a> V14Reader<'a> {
        fn u8(&mut self) -> u8 {
            let v = self.buf[self.pos];
            self.pos += 1;
            v
        }
        fn u32(&mut self) -> u32 {
            let v = u32::from_le_bytes(self.buf[self.pos..self.pos + 4].try_into().unwrap());
            self.pos += 4;
            v
        }
        fn f32(&mut self) -> f32 {
            let v = f32::from_le_bytes(self.buf[self.pos..self.pos + 4].try_into().unwrap());
            self.pos += 4;
            v
        }
        fn read_ops(&mut self) -> Vec<PathOp> {
            let n = self.u32() as usize;
            let mut out = Vec::with_capacity(n);
            for _ in 0..n {
                match self.u8() {
                    PATHOP_MOVE => out.push(PathOp::Move(self.f32(), self.f32())),
                    PATHOP_LINE => out.push(PathOp::Line(self.f32(), self.f32())),
                    PATHOP_CUBIC => out.push(PathOp::Cubic(
                        self.f32(),
                        self.f32(),
                        self.f32(),
                        self.f32(),
                        self.f32(),
                        self.f32(),
                    )),
                    PATHOP_CLOSE => out.push(PathOp::Close),
                    other => panic!("unexpected PathOp kind {other}"),
                }
            }
            out
        }
    }

    #[test]
    fn round_trips_fill_path_and_stroke_path_v14() {
        let fill_ops = vec![
            // Outer rounded box + inner cubic hole (even-odd).
            PathOp::Move(0.0, 0.0),
            PathOp::Line(100.0, 0.0),
            PathOp::Cubic(100.0, 50.0, 100.0, 100.0, 50.0, 100.0),
            PathOp::Line(0.0, 100.0),
            PathOp::Close,
            PathOp::Move(30.0, 50.0),
            PathOp::Cubic(30.0, 70.0, 70.0, 70.0, 70.0, 50.0),
            PathOp::Cubic(70.0, 30.0, 30.0, 30.0, 30.0, 50.0),
            PathOp::Close,
        ];
        let stroke_ops = vec![
            PathOp::Move(5.0, 5.0),
            PathOp::Cubic(15.0, 45.0, 45.0, 45.0, 55.0, 5.0),
            PathOp::Line(5.0, 5.0),
            PathOp::Close,
        ];
        let hairline_ops =
            vec![PathOp::Move(0.0, 10.0), PathOp::Cubic(20.0, 30.0, 40.0, -10.0, 60.0, 10.0)];
        let page = PageData {
            width: 200.0,
            height: 200.0,
            truncated: false,
            prims: vec![
                Prim::FillPath {
                    ops: fill_ops.clone(),
                    argb: 0xCC112233,
                    even_odd: true,
                    blend_mode: BlendMode::Multiply as u8,
                },
                Prim::StrokePath {
                    ops: stroke_ops.clone(),
                    argb: 0xFF445566,
                    width: 3.25,
                    line_cap: 1,
                    line_join: 2,
                    miter_limit: 4.5,
                    dash_array: vec![6.0, 3.0],
                    dash_phase: 1.5,
                    blend_mode: BlendMode::Screen as u8,
                    hairline: false,
                },
                Prim::StrokePath {
                    ops: hairline_ops.clone(),
                    argb: 0xFF000000,
                    width: 0.0,
                    line_cap: 0,
                    line_join: 0,
                    miter_limit: 10.0,
                    dash_array: vec![],
                    dash_phase: 0.0,
                    blend_mode: BlendMode::Normal as u8,
                    hairline: true,
                },
            ],
        };
        let buf = serialize(&page);
        let mut r = V14Reader { buf: &buf, pos: 0 };
        assert_eq!(r.u32(), WIRE_MAGIC);
        assert_eq!(r.u32(), 14);
        assert_eq!(r.f32(), 200.0);
        assert_eq!(r.f32(), 200.0);
        assert_eq!(r.u32(), 3);
        assert_eq!(r.u8(), 0);

        // Prim 0: FillPath
        assert_eq!(r.u8(), TAG_FILL_PATH);
        assert_eq!(r.u32(), 0xCC112233);
        assert_eq!(r.u8(), 1); // even_odd
        assert_eq!(r.u8(), BlendMode::Multiply as u8);
        assert_eq!(r.read_ops(), fill_ops);

        // Prim 1: StrokePath (dashed, closed, blended)
        assert_eq!(r.u8(), TAG_STROKE_PATH);
        assert_eq!(r.u32(), 0xFF445566);
        assert_eq!(r.f32(), 3.25);
        assert_eq!(r.u8(), 2);
        assert_eq!(r.f32(), 6.0);
        assert_eq!(r.f32(), 3.0);
        assert_eq!(r.f32(), 1.5);
        assert_eq!(r.u8(), 1);
        assert_eq!(r.u8(), 2);
        assert_eq!(r.f32(), 4.5);
        assert_eq!(r.u8(), BlendMode::Screen as u8);
        assert_eq!(r.u8(), 0); // non-hairline
        assert_eq!(r.read_ops(), stroke_ops);

        // Prim 2: Hairline StrokePath
        assert_eq!(r.u8(), TAG_STROKE_PATH);
        assert_eq!(r.u32(), 0xFF000000);
        assert_eq!(r.f32(), 0.0);
        assert_eq!(r.u8(), 0);
        assert_eq!(r.f32(), 0.0);
        assert_eq!(r.u8(), 0);
        assert_eq!(r.u8(), 0);
        assert_eq!(r.f32(), 10.0);
        assert_eq!(r.u8(), BlendMode::Normal as u8);
        assert_eq!(r.u8(), 1); // hairline
        assert_eq!(r.read_ops(), hairline_ops);
        assert_eq!(r.pos, buf.len(), "reader must consume exact wire buffer");
    }

    #[test]
    fn v14_fill_path_and_stroke_path_arm_byte_lengths() {
        const HEADER_LEN: usize = 4 + 4 + 4 + 4 + 4 + 1;
        let arm_len = |prim: Prim| -> usize {
            let page = PageData { width: 10.0, height: 10.0, prims: vec![prim], truncated: false };
            serialize(&page).len() - HEADER_LEN
        };
        let sample_ops = vec![
            PathOp::Move(0.0, 0.0),
            PathOp::Line(1.0, 1.0),
            PathOp::Cubic(1.0, 2.0, 3.0, 4.0, 5.0, 6.0),
            PathOp::Close,
        ];
        let ops_bytes = (1 + 8) + (1 + 8) + (1 + 24) + 1;

        // 15 FillPath: tag + argb + evenOdd + blend + u32 nPathOps + ops
        assert_eq!(
            arm_len(Prim::FillPath {
                ops: sample_ops.clone(),
                argb: 0xFF000000,
                even_odd: false,
                blend_mode: 0,
            }),
            1 + 4 + 1 + 1 + 4 + ops_bytes,
            "FillPath arm width changed",
        );

        // 16 StrokePath: tag + argb + width + nDash + 4*nDash + phase + cap + join +
        // miter + blend + hairline + u32 nPathOps + ops
        assert_eq!(
            arm_len(Prim::StrokePath {
                ops: sample_ops,
                argb: 0xFF000000,
                width: 2.0,
                line_cap: 1,
                line_join: 1,
                miter_limit: 10.0,
                dash_array: vec![3.0, 2.0],
                dash_phase: 0.5,
                blend_mode: 0,
                hairline: false,
            }),
            1 + 4 + 4 + 1 + 2 * 4 + 4 + 1 + 1 + 4 + 1 + 1 + 4 + ops_bytes,
            "StrokePath arm width changed",
        );
    }

    #[test]
    fn fill_path_exceeds_u16_max_ops_without_truncation() {
        let count = (u16::MAX as usize) + 500;
        let mut ops = Vec::with_capacity(count);
        ops.push(PathOp::Move(0.0, 0.0));
        for i in 1..count {
            ops.push(PathOp::Line(i as f32, 0.0));
        }
        let page = PageData {
            width: 100.0,
            height: 100.0,
            truncated: false,
            prims: vec![Prim::FillPath { ops, argb: 0xFF000000, even_odd: false, blend_mode: 0 }],
        };
        let buf = serialize(&page);
        let mut r = V14Reader { buf: &buf, pos: 4 + 4 + 4 + 4 + 4 + 1 };
        assert_eq!(r.u8(), TAG_FILL_PATH);
        let _argb = r.u32();
        let _eo = r.u8();
        let _blend = r.u8();
        let decoded = r.read_ops();
        assert_eq!(decoded.len(), count, "u32 op count must not truncate at u16::MAX");
        assert_eq!(r.pos, buf.len());
    }
}
