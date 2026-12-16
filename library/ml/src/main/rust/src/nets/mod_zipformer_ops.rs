// Zipformer encoder runtime ops: `RelPosSkew`, `CausalCumAvg`, `SimpleDownsample`,
// `SimpleUpsample`, `TransposeHW`, `SlicePositions`, and `ConcatW`.

/// Two-lane fp16 integer encoding base (`lo + 2048 * hi`, exact up to 4.19M frames).
/// Matches [`EMBED_LANE`] and `shaders/causal_cum_avg.comp`.
pub const CAUSAL_LEN_LANE: u32 = EMBED_LANE;

/// Maximum downsample factor supported by `shaders/simple_downsample.comp`'s shared weights array.
pub const MAX_DOWNSAMPLE_FACTOR: u32 = 8;

/// Unresolved nodes for the Zipformer-specific ops, held behind `Node::Zipformer`.
#[derive(Clone, Debug)]
pub(crate) enum ZipformerNode {
    RelPosSkew {
        scores: Id,
        q_pos: Id,
        out: Id,
        pos_emb: u32,
        pos_dim: u32,
        pe_len: u32,
    },
    CausalCumAvg {
        x: Id,
        cached_avg: Id,
        cached_len: Id,
        out: Id,
    },
    SimpleDownsample {
        x: Id,
        out: Id,
        query: u32,
        factor: u32,
    },
    SimpleUpsample {
        x: Id,
        out: Id,
        bias: u32,
        factor: u32,
    },
    TransposeHW {
        input: Id,
        out: Id,
    },
    SlicePositions {
        input: Id,
        out: Id,
        start: u32,
    },
    ConcatW {
        a: Id,
        b: Id,
        out: Id,
    },
}

impl ZipformerNode {
    pub(crate) fn out(&self) -> Id {
        match *self {
            ZipformerNode::RelPosSkew { out, .. }
            | ZipformerNode::CausalCumAvg { out, .. }
            | ZipformerNode::SimpleDownsample { out, .. }
            | ZipformerNode::SimpleUpsample { out, .. }
            | ZipformerNode::TransposeHW { out, .. }
            | ZipformerNode::SlicePositions { out, .. }
            | ZipformerNode::ConcatW { out, .. } => out,
        }
    }

    pub(crate) fn inputs(&self) -> Vec<Id> {
        match *self {
            ZipformerNode::RelPosSkew { scores, q_pos, .. } => vec![scores, q_pos],
            ZipformerNode::CausalCumAvg { x, cached_avg, cached_len, .. } => {
                vec![x, cached_avg, cached_len]
            }
            ZipformerNode::SimpleDownsample { x, .. }
            | ZipformerNode::SimpleUpsample { x, .. } => vec![x],
            ZipformerNode::TransposeHW { input, .. }
            | ZipformerNode::SlicePositions { input, .. } => vec![input],
            ZipformerNode::ConcatW { a, b, .. } => vec![a, b],
        }
    }
}

impl Kind {
    pub(crate) fn arena_reads_zipformer(self, push: &Push) -> Reads {
        let dense = push.in_c * push.in_h * push.in_w;
        let written = push.out_c * push.out_h * push.out_w;
        match self {
            Kind::RelPosSkew => Reads::Ranges(vec![
                (push.in0, written),
                (push.in1, push.out_c * push.kh * push.out_h),
            ]),
            Kind::CausalCumAvg => {
                Reads::Ranges(vec![(push.in0, written), (push.in1, push.out_c), (push.res, 2)])
            }
            Kind::SimpleDownsample
            | Kind::SimpleUpsample
            | Kind::TransposeHW
            | Kind::SlicePositions => Reads::Ranges(vec![(push.in0, dense)]),
            Kind::ConcatW => Reads::Ranges(vec![
                (push.in0, push.in_c * push.in_h * push.kh),
                (push.in1, push.in_c * push.in_h * push.kw),
            ]),
            _ => Reads::Unknown,
        }
    }
}

impl<'a> Builder<'a> {
    /// Add skewed relative-position scores `Q_pos @ pos_emb` onto content `scores` `[H, T_q, T_kv]`.
    pub fn rel_pos_skew(&mut self, scores: Id, q_pos: Id, pos_emb_index: usize) -> Id {
        let (ss, sq) = (self.shape_of(scores), self.shape_of(q_pos));
        let heads = ss.c;
        let t_q = ss.h;
        let t_kv = ss.w;
        if sq.h != 1 || sq.w != t_q {
            self.fail(format!(
                "rel_pos_skew: q_pos {sq:?} does not match scores {ss:?} query length {t_q}"
            ));
        }
        if heads == 0 || sq.c % heads != 0 {
            self.fail(format!("rel_pos_skew: q_pos channels {} not divisible by {heads}", sq.c));
        }
        let pos_dim = sq.c.checked_div(heads).unwrap_or(0);
        let pe_len = t_kv.saturating_add(t_q).saturating_sub(1);
        let pos_emb = self.weight(pos_emb_index, &[heads, pos_dim, pe_len]);
        let out = self.tensor(ss);
        self.nodes.push(Node::Zipformer(ZipformerNode::RelPosSkew {
            scores,
            q_pos,
            out,
            pos_emb,
            pos_dim,
            pe_len,
        }));
        out
    }

    /// Zipformer `PoolingModule` causal running average:
    /// `out[c, t] = (cached_avg[c] * cached_len + cumsum(x)[c, t]) / (cached_len + t + 1)`.
    pub fn causal_cum_avg(&mut self, x: Id, cached_avg: Id, cached_len: Id) -> Id {
        let (sx, sa, sl) = (self.shape_of(x), self.shape_of(cached_avg), self.shape_of(cached_len));
        if sx.h != 1 || sx.w == 0 {
            self.fail(format!("causal_cum_avg: x {sx:?} must be [C, 1, T]"));
        }
        if sa != Shape::new(sx.c, 1, 1) {
            self.fail(format!("causal_cum_avg: cached_avg {sa:?} must be [{}, 1, 1]", sx.c));
        }
        if sl != Shape::new(2, 1, 1) {
            self.fail(format!("causal_cum_avg: cached_len {sl:?} must be [2, 1, 1]"));
        }
        let out = self.tensor(sx);
        self.nodes.push(Node::Zipformer(ZipformerNode::CausalCumAvg {
            x,
            cached_avg,
            cached_len,
            out,
        }));
        out
    }

    /// Zipformer `SimpleDownsample`: softmax-weighted temporal pooling over `factor`-frame blocks.
    pub fn simple_downsample(&mut self, x: Id, query_index: usize, factor: u32) -> Id {
        let sx = self.shape_of(x);
        if sx.h != 1 || factor == 0 || factor > MAX_DOWNSAMPLE_FACTOR || sx.w % factor != 0 {
            self.fail(format!(
                "simple_downsample: x {sx:?} incompatible with factor {factor}"
            ));
        }
        let query = self.weight(query_index, &[sx.c]);
        let out = self.tensor(Shape::new(sx.c, 1, sx.w / factor.max(1)));
        self.nodes.push(Node::Zipformer(ZipformerNode::SimpleDownsample {
            x,
            out,
            query,
            factor,
        }));
        out
    }

    /// Zipformer `SimpleUpsample`: repeat each frame `factor` times and add `[factor, 1, C]` bias.
    pub fn simple_upsample(&mut self, x: Id, bias_index: usize, factor: u32) -> Id {
        let sx = self.shape_of(x);
        if sx.h != 1 || factor == 0 {
            self.fail(format!("simple_upsample: x {sx:?} incompatible with factor {factor}"));
        }
        let bias = self.weight(bias_index, &[factor, 1, sx.c]);
        let out = self.tensor(Shape::new(sx.c, 1, sx.w * factor));
        self.nodes.push(Node::Zipformer(ZipformerNode::SimpleUpsample { x, out, bias, factor }));
        out
    }

    /// Transpose `[C, H, W]` -> `[C, W, H]`.
    pub fn transpose_hw(&mut self, input: Id) -> Id {
        let si = self.shape_of(input);
        let out = self.tensor(Shape::new(si.c, si.w, si.h));
        self.nodes.push(Node::Zipformer(ZipformerNode::TransposeHW { input, out }));
        out
    }

    /// Slice columns `start .. start + count` along the width axis of `[C, H, W]`.
    pub fn slice_positions(&mut self, input: Id, start: u32, count: u32) -> Id {
        let si = self.shape_of(input);
        if count == 0 || start.saturating_add(count) > si.w {
            self.fail(format!(
                "slice_positions: {start}..{} out of range for {si:?}",
                start.saturating_add(count)
            ));
        }
        let out = self.tensor(Shape::new(si.c, si.h, count));
        self.nodes.push(Node::Zipformer(ZipformerNode::SlicePositions { input, out, start }));
        out
    }

    /// Concatenate two tensors `[C, H, W0]` and `[C, H, W1]` along width in one compute dispatch.
    pub fn concat_w(&mut self, a: Id, b: Id) -> Id {
        let (sa, sb) = (self.shape_of(a), self.shape_of(b));
        if sa.c != sb.c || sa.h != sb.h {
            self.fail(format!("concat_w: incompatible shapes {sa:?} and {sb:?}"));
        }
        let out = self.tensor(Shape::new(sa.c, sa.h, sa.w + sb.w));
        self.nodes.push(Node::Zipformer(ZipformerNode::ConcatW { a, b, out }));
        out
    }

    pub(crate) fn emit_zipformer(
        &self,
        node: &ZipformerNode,
        at: &dyn Fn(Id) -> Result<u32, String>,
        shape: &dyn Fn(Id) -> Shape,
        ops: &mut Vec<Op>,
    ) -> Result<(), String> {
        match *node {
            ZipformerNode::RelPosSkew { scores, q_pos, out, pos_emb, pos_dim, pe_len } => {
                let so = shape(out);
                ops.push(Op::Dispatch {
                    kind: Kind::RelPosSkew,
                    push: Push {
                        in0: at(scores)?,
                        in1: at(q_pos)?,
                        out: at(out)?,
                        weight: pos_emb,
                        in_c: so.c,
                        in_h: so.h,
                        in_w: so.w,
                        out_c: so.c,
                        out_h: so.h,
                        out_w: so.w,
                        kh: pos_dim,
                        kw: pe_len,
                        count: so.len(),
                        ..Push::default()
                    },
                    invocations: so.len(),
                });
            }
            ZipformerNode::CausalCumAvg { x, cached_avg, cached_len, out } => {
                let so = shape(out);
                ops.push(Op::Dispatch {
                    kind: Kind::CausalCumAvg,
                    push: Push {
                        in0: at(x)?,
                        in1: at(cached_avg)?,
                        out: at(out)?,
                        res: at(cached_len)?,
                        in_c: so.c,
                        in_h: so.h,
                        in_w: so.w,
                        out_c: so.c,
                        out_h: so.h,
                        out_w: so.w,
                        count: so.c,
                        ..Push::default()
                    },
                    invocations: so.c,
                });
            }
            ZipformerNode::SimpleDownsample { x, out, query, factor } => {
                let (si, so) = (shape(x), shape(out));
                ops.push(Op::Dispatch {
                    kind: Kind::SimpleDownsample,
                    push: Push {
                        in0: at(x)?,
                        out: at(out)?,
                        weight: query,
                        in_c: si.c,
                        in_h: si.h,
                        in_w: si.w,
                        out_c: so.c,
                        out_h: so.h,
                        out_w: so.w,
                        kw: factor,
                        count: so.w,
                        ..Push::default()
                    },
                    invocations: so.w * ROW_REDUCE_LANES,
                });
            }
            ZipformerNode::SimpleUpsample { x, out, bias, factor } => {
                let (si, so) = (shape(x), shape(out));
                ops.push(Op::Dispatch {
                    kind: Kind::SimpleUpsample,
                    push: Push {
                        in0: at(x)?,
                        out: at(out)?,
                        weight: bias,
                        in_c: si.c,
                        in_h: si.h,
                        in_w: si.w,
                        out_c: so.c,
                        out_h: so.h,
                        out_w: so.w,
                        kw: factor,
                        count: so.len(),
                        ..Push::default()
                    },
                    invocations: so.len(),
                });
            }
            ZipformerNode::TransposeHW { input, out } => {
                let (si, so) = (shape(input), shape(out));
                ops.push(Op::Dispatch {
                    kind: Kind::TransposeHW,
                    push: Push {
                        in0: at(input)?,
                        out: at(out)?,
                        in_c: si.c,
                        in_h: si.h,
                        in_w: si.w,
                        out_c: so.c,
                        out_h: so.h,
                        out_w: so.w,
                        count: so.len(),
                        ..Push::default()
                    },
                    invocations: so.len(),
                });
            }
            ZipformerNode::SlicePositions { input, out, start } => {
                let (si, so) = (shape(input), shape(out));
                ops.push(Op::Dispatch {
                    kind: Kind::SlicePositions,
                    push: Push {
                        in0: at(input)?,
                        out: at(out)?,
                        in_c: si.c,
                        in_h: si.h,
                        in_w: si.w,
                        out_c: so.c,
                        out_h: so.h,
                        out_w: so.w,
                        pad_l: start,
                        count: so.len(),
                        ..Push::default()
                    },
                    invocations: so.len(),
                });
            }
            ZipformerNode::ConcatW { a, b, out } => {
                let (sa, sb, so) = (shape(a), shape(b), shape(out));
                ops.push(Op::Dispatch {
                    kind: Kind::ConcatW,
                    push: Push {
                        in0: at(a)?,
                        in1: at(b)?,
                        out: at(out)?,
                        in_c: so.c,
                        in_h: so.h,
                        in_w: so.w,
                        out_c: so.c,
                        out_h: so.h,
                        out_w: so.w,
                        kh: sa.w,
                        kw: sb.w,
                        count: so.len(),
                        ..Push::default()
                    },
                    invocations: so.len(),
                });
            }
        }
        Ok(())
    }
}
