//! Streaming Zipformer en-20M (`sherpa-onnx-streaming-zipformer-en-20M-2023-02-17`, INT8)
//! encoder Vulkan [`Plan`] builder (Stage C of the Rewind port).
//!
//! Architecture pinned from `encoder.int8.onnx` (`scripts/ml/zipformer_maml_design.md` and
//! `scripts/ml/zipformer_inventory.json`): 525 `.maml` tensors (graph id 28), 3-conv subsampling
//! stem (`[1, 39, 80] -> [256, 1, 16]`), 5 U-Net pyramid encoder stacks (2 layers/stack = 10
//! layers, downsampling factors `[1, 2, 4, 8, 2]`, left context `[64, 32, 16, 8, 32]`),
//! output 2x downsample + `encoder_proj` -> `encoder_out [1, 8, 512]` plus updated streaming
//! caches for all 10 layers.

use super::{Act, Builder, Id, Plan, Shape, WeightSource};
use crate::weights::Weights;

#[path = "zipformer_state.rs"]
mod state;
pub use state::{encode_cached_len, EncoderScalars, EncoderState};

/// Fbank feature dimension the encoder consumes.
pub const FEATURE_DIM: usize = 80;
/// Frames per streaming chunk (`x` is `[N, 39, 80]` in the ONNX graph).
pub const CHUNK_FRAMES: usize = 39;
/// Encoder output width (`encoder_out` last dim).
pub const ENCODER_DIM: usize = 512;
/// Number of Zipformer encoder stacks (`cached_len_0..cached_len_4`).
pub const ENCODER_STACKS: usize = 5;
/// Audio sample rate.
pub const SAMPLE_RATE: usize = 16000;
/// Encoder embed: three 3x3 convs (1->8->32->128) then a linear to 256 (ONNX tensor names).
pub const EMBED_CHANNELS: [usize; 3] = [8, 32, 128];
/// Zipformer model dimension before the final 512-wide output projection.
pub const MODEL_DIM: usize = 256;
/// Layers per stack (all 5 stacks have 2 layers each; 10 layers total).
pub const STACK0_LAYERS: usize = 2;
/// Layers per stack.
pub const LAYERS_PER_STACK: usize = 2;
/// Total Zipformer encoder layers across all 5 stacks.
pub const TOTAL_LAYERS: usize = ENCODER_STACKS * LAYERS_PER_STACK;
/// Depthwise conv kernel in each conv module.
pub const CONV_KERNEL: usize = 31;
/// Cached frames kept for each causal depthwise conv (`CONV_KERNEL - 1`).
pub const CONV_CACHE_LEN: u32 = (CONV_KERNEL as u32) - 1;
/// Frames emitted by the Conv2dSubsampling stem (`[39, 80] -> [16, 19]`).
pub const STEM_OUT_FRAMES: u32 = 16;
/// Frequency bins surviving the stem (`80 -> 80 -> 39 -> 19`).
pub const STEM_OUT_FREQ: u32 = 19;
/// Flattened stem feature dimension (`128 * 19 = 2432`).
pub const STEM_FLAT_DIM: u32 = (EMBED_CHANNELS[2] as u32) * STEM_OUT_FREQ;
/// Frames emitted by `encoder_out` (`16 / 2 = 8`).
pub const ENCODER_OUT_FRAMES: u32 = 8;
/// Downsampling factors per stack.
pub const DOWNSAMPLING_FACTORS: [u32; ENCODER_STACKS] = [1, 2, 4, 8, 2];
/// Active chunk frames per stack (`STEM_OUT_FRAMES / ds`).
pub const STACK_FRAMES: [u32; ENCODER_STACKS] = [16, 8, 4, 2, 8];
/// Left-context cache lengths per stack.
pub const LEFT_CONTEXT_LEN: [u32; ENCODER_STACKS] = [64, 32, 16, 8, 32];
/// Feed-forward hidden dimension.
pub const FFN_DIM: u32 = 768;
/// Attention head count.
pub const ATTN_HEADS: u32 = 8;
/// Query/key head dimension (`8 * 24 = 192`).
pub const QUERY_HEAD_DIM: u32 = 24;
/// Query/key total width (`192`).
pub const QK_DIM: u32 = ATTN_HEADS * QUERY_HEAD_DIM;
/// Value head dimension (`8 * 12 = 96`).
pub const VALUE_HEAD_DIM: u32 = 12;
/// Value total width (`96`).
pub const VAL_DIM: u32 = ATTN_HEADS * VALUE_HEAD_DIM;
/// Positional query head dimension (`8 * 4 = 32`).
pub const POS_HEAD_DIM: u32 = 4;
/// Positional query total width (`32`).
pub const POS_DIM: u32 = ATTN_HEADS * POS_HEAD_DIM;
/// Self-attention `in_proj` width (`Q:192 + K:192 + V:96 + P:32 = 512`).
pub const IN_PROJ_DIM: u32 = 2 * QK_DIM + VAL_DIM + POS_DIM;
/// Number of `(a, b)` combiner pairs (`out_combiner{,_1,_2}`, `skip_modules.4`, `out_combiner_3`).
pub const COMBINER_PAIRS: usize = 5;
/// Exact tensor count in `zipformer_encoder.maml` (graph id 28).
pub const ENCODER_TENSORS: usize = 525;

// Tensor table indices pinned in `scripts/ml/zipformer_inventory.json`.
const T_BASIC_NORM_ONES: usize = 0;
const T_BASIC_NORM_EPS: usize = 1;
const T_BYPASS_SCALES: usize = 2;
const T_COMBINER_SCALES: usize = 3;
const T_STEM_CONV0: usize = 4;
const T_STEM_CONV3: usize = 6;
const T_STEM_CONV6: usize = 8;
const T_STEM_OUT: usize = 10;
const T_STACKS_START: usize = 13;
const TENSORS_PER_LAYER: usize = 50;
const T_DOWNSAMPLE_OUTPUT: usize = 521;
const T_ENCODER_PROJ: usize = 522;

#[derive(Clone, Copy)]
struct LayerCacheIn {
    len: Id,
    avg: Id,
    key: Id,
    val: Id,
    val2: Id,
    conv1: Id,
    conv2: Id,
}

#[derive(Clone, Copy)]
struct LayerCacheOut {
    avg: Id,
    key: Id,
    val: Id,
    val2: Id,
    conv1: Id,
    conv2: Id,
}

/// Convenience entry point: read `EncoderScalars` from `weights` and build the encoder [`Plan`].
pub fn build_from_weights(weights: &Weights) -> Result<Plan, String> {
    let scalars = EncoderScalars::read(&weights.reader())?;
    build(weights, &scalars)
}

/// Build the streaming Zipformer encoder [`Plan`] for fixed `[1, 39, 80]` chunks.
pub fn build(weights: &dyn WeightSource, scalars: &EncoderScalars) -> Result<Plan, String> {
    let mut builder = Builder::new(weights);
    let b = &mut builder;

    // Mark the three host-read scalar tables so `Builder::finish` validates every tensor.
    b.host_tensor(T_BASIC_NORM_EPS, &[TOTAL_LAYERS as u32]);
    b.host_tensor(T_BYPASS_SCALES, &[TOTAL_LAYERS as u32]);
    b.host_tensor(T_COMBINER_SCALES, &[COMBINER_PAIRS as u32, 2]);

    // Input 0: `[1, 39, 80]` fbank chunk.
    let x_in = b.input(Shape::new(1, CHUNK_FRAMES as u32, FEATURE_DIM as u32));

    // Inputs 1..71: 7 streaming cache inputs per layer for all 10 layers.
    let mut cache_in = Vec::with_capacity(TOTAL_LAYERS);
    for g in 0..TOTAL_LAYERS {
        let lctx = LEFT_CONTEXT_LEN[g / LAYERS_PER_STACK];
        cache_in.push(LayerCacheIn {
            len: b.input(Shape::new(2, 1, 1)),
            avg: b.input(Shape::new(MODEL_DIM as u32, 1, 1)),
            key: b.input(Shape::new(QK_DIM, 1, lctx)),
            val: b.input(Shape::new(VAL_DIM, 1, lctx)),
            val2: b.input(Shape::new(VAL_DIM, 1, lctx)),
            conv1: b.input(Shape::new(MODEL_DIM as u32, 1, CONV_CACHE_LEN)),
            conv2: b.input(Shape::new(MODEL_DIM as u32, 1, CONV_CACHE_LEN)),
        });
    }

    // Conv2dSubsampling stem: `[1, 39, 80] -> [128, 16, 19] -> [2432, 1, 16] -> [256, 1, 16]`.
    let c0 = b.conv(
        x_in,
        T_STEM_CONV0,
        EMBED_CHANNELS[0] as u32,
        (3, 3),
        (1, 1),
        (1, 1),
        (0, 1, 0, 1),
        1,
        Act::DoubleSwish,
    );
    let c3 = b.conv(
        c0,
        T_STEM_CONV3,
        EMBED_CHANNELS[1] as u32,
        (3, 3),
        (2, 2),
        (1, 1),
        (0, 0, 0, 0),
        1,
        Act::DoubleSwish,
    );
    let c6 = b.conv(
        c3,
        T_STEM_CONV6,
        EMBED_CHANNELS[2] as u32,
        (3, 3),
        (1, 2),
        (1, 1),
        (0, 0, 0, 0),
        1,
        Act::DoubleSwish,
    );
    let transposed = b.transpose_hw(c6);
    let flat = b.reshaped(transposed, Shape::new(STEM_FLAT_DIM, 1, STEM_OUT_FRAMES));
    let mut x = point_int8(b, T_STEM_OUT, flat, MODEL_DIM as u32, Act::None);

    // 5 U-Net pyramid stacks (2 layers each).
    let mut cache_out = Vec::with_capacity(TOTAL_LAYERS);
    let mut cursor = T_STACKS_START;
    let mut skip_after_stack1 = None;

    for s in 0..ENCODER_STACKS {
        let ds = DOWNSAMPLING_FACTORS[s];
        let t_frames = STACK_FRAMES[s];
        let lctx = LEFT_CONTEXT_LEN[s];
        let stack_in = x;

        let mut sx = if s > 0 {
            let down = b.simple_downsample(stack_in, cursor, ds);
            cursor += 1;
            down
        } else {
            stack_in
        };

        for l in 0..LAYERS_PER_STACK {
            let g = s * LAYERS_PER_STACK + l;
            let (next_x, out_c) = encoder_layer(
                b,
                sx,
                cursor,
                cache_in[g],
                t_frames,
                lctx,
                scalars.basic_norm_eps[g],
                scalars.bypass_scales[g],
            );
            cursor += TENSORS_PER_LAYER;
            sx = next_x;
            cache_out.push(out_c);
        }

        if s > 0 {
            let up = b.simple_upsample(sx, cursor, ds);
            cursor += 1;
            let comb_idx = match s {
                1 => 0,
                2 => 1,
                3 => 2,
                4 => 4,
                _ => unreachable!(),
            };
            x = combine(b, stack_in, up, scalars.combiner_scales[comb_idx]);
            if s == 1 {
                skip_after_stack1 = Some(x);
            } else if s == 3 {
                let s1 = skip_after_stack1.expect("stack 1 precedes stack 3");
                x = combine(b, s1, x, scalars.combiner_scales[3]);
            }
        } else {
            x = sx;
        }
    }

    if cursor != T_DOWNSAMPLE_OUTPUT {
        return Err(format!(
            "zipformer tensor cursor ended at {cursor}, expected {T_DOWNSAMPLE_OUTPUT}"
        ));
    }

    // Output 2x downsample + linear projection -> `[1, 8, 512]`.
    let down_out = b.simple_downsample(x, T_DOWNSAMPLE_OUTPUT, 2);
    let proj = point_int8(b, T_ENCODER_PROJ, down_out, ENCODER_DIM as u32, Act::None);
    let proj_2d = b.reshaped(proj, Shape::new(1, ENCODER_DIM as u32, ENCODER_OUT_FRAMES));
    let encoder_out = b.transpose_hw(proj_2d);

    let mut outputs = Vec::with_capacity(1 + TOTAL_LAYERS * 6);
    outputs.push(encoder_out);
    for out_c in cache_out {
        outputs.push(out_c.avg);
        outputs.push(out_c.key);
        outputs.push(out_c.val);
        outputs.push(out_c.val2);
        outputs.push(out_c.conv1);
        outputs.push(out_c.conv2);
    }

    builder.finish(&outputs)
}

#[allow(clippy::too_many_arguments)]
fn encoder_layer(
    b: &mut Builder,
    x_in: Id,
    base: usize,
    cache: LayerCacheIn,
    t_frames: u32,
    lctx: u32,
    norm_eps: f32,
    bypass_scale: f32,
) -> (Id, LayerCacheOut) {
    let d_model = MODEL_DIM as u32;
    let mut t = base;

    // 1. FeedForward 1
    let ff1 = feed_forward(b, x_in, t);
    t += 6;
    let x = b.add(x_in, ff1);

    // 2. PoolingModule (CausalCumAvg + bias-free linear)
    let cum_avg = b.causal_cum_avg(x, cache.avg, cache.len);
    let new_avg = b.slice_positions(cum_avg, t_frames - 1, 1);
    let pooled = point_int8(b, t, cum_avg, d_model, Act::None);
    t += 3;
    let x = b.add(x, pooled);

    // 3. Self-Attention 1 (Q/K/V/P + relative-pos skew; attention weights reused by Self-Attention 2)
    let qkvp = point_int8(b, t, x, IN_PROJ_DIM, Act::None);
    t += 3;
    let pos_emb_idx = t;
    t += 1;
    let q = b.slice_channels(qkvp, 0, QK_DIM);
    let k = b.slice_channels(qkvp, QK_DIM, QK_DIM);
    let v = b.slice_channels(qkvp, 2 * QK_DIM, VAL_DIM);
    let p = b.slice_channels(qkvp, 2 * QK_DIM + VAL_DIM, POS_DIM);

    let k_full = b.concat_w(cache.key, k);
    let v_full = b.concat_w(cache.val, v);
    let new_key = b.slice_positions(k_full, t_frames, lctx);
    let new_val = b.slice_positions(v_full, t_frames, lctx);

    let content = b.attn_scores_prescaled(q, k_full, ATTN_HEADS);
    let scores = b.rel_pos_skew(content, p, pos_emb_idx);
    let attn_weights = b.softmax(scores);
    let mixed1 = b.attn_apply(attn_weights, v_full, ATTN_HEADS);
    let attn1 = point_int8(b, t, mixed1, d_model, Act::None);
    t += 3;
    let x = b.add(x, attn1);

    // 4. ConvModule 1
    let (c1, new_conv1) = conv_module(b, x, t, cache.conv1, t_frames);
    t += 8;
    let x = b.add(x, c1);

    // 5. FeedForward 2
    let ff2 = feed_forward(b, x, t);
    t += 6;
    let x = b.add(x, ff2);

    // 6. Self-Attention 2 (reuses `attn_weights` from Self-Attention 1)
    let v2 = point_int8(b, t, x, VAL_DIM, Act::None);
    t += 3;
    let v2_full = b.concat_w(cache.val2, v2);
    let new_val2 = b.slice_positions(v2_full, t_frames, lctx);
    let mixed2 = b.attn_apply(attn_weights, v2_full, ATTN_HEADS);
    let attn2 = point_int8(b, t, mixed2, d_model, Act::None);
    t += 3;
    let x = b.add(x, attn2);

    // 7. ConvModule 2
    let (c2, new_conv2) = conv_module(b, x, t, cache.conv2, t_frames);
    t += 8;
    let x = b.add(x, c2);

    // 8. FeedForward 3
    let ff3 = feed_forward(b, x, t);
    t += 6;
    debug_assert_eq!(t, base + TENSORS_PER_LAYER);
    let x = b.add(x, ff3);

    // 9. BasicNorm + BypassModule: `x_in + s * (norm(x) - x_in) = (1 - s) * x_in + s * norm(x)`.
    let normed = b.rms_norm(x, T_BASIC_NORM_ONES, norm_eps);
    let out = combine(b, x_in, normed, [1.0 - bypass_scale, bypass_scale]);

    (
        out,
        LayerCacheOut {
            avg: new_avg,
            key: new_key,
            val: new_val,
            val2: new_val2,
            conv1: new_conv1,
            conv2: new_conv2,
        },
    )
}

fn point_int8(b: &mut Builder, at: usize, x: Id, out_c: u32, act: Act) -> Id {
    b.conv_int8(x, at, out_c, (1, 1), (1, 1), (1, 1), (0, 0, 0, 0), 1, act)
}

fn feed_forward(b: &mut Builder, x: Id, at: usize) -> Id {
    let h = point_int8(b, at, x, FFN_DIM, Act::DoubleSwish);
    point_int8(b, at + 3, h, MODEL_DIM as u32, Act::None)
}

fn conv_module(b: &mut Builder, x: Id, at: usize, cache: Id, t_frames: u32) -> (Id, Id) {
    let d_model = MODEL_DIM as u32;
    let pw1 = point_int8(b, at, x, 2 * d_model, Act::None);
    let gated = b.gated_activate(pw1, Act::Sigmoid);
    let full = b.concat_w(cache, gated);
    let new_cache = b.slice_positions(full, t_frames, CONV_CACHE_LEN);
    let dw = b.conv(
        full,
        at + 3,
        d_model,
        (1, CONV_KERNEL as u32),
        (1, 1),
        (1, 1),
        (0, 0, 0, 0),
        d_model,
        Act::DoubleSwish,
    );
    let out = point_int8(b, at + 5, dw, d_model, Act::None);
    (out, new_cache)
}

fn combine(b: &mut Builder, a: Id, c: Id, weights: [f32; 2]) -> Id {
    let sa = b.affine(a, weights[0], 0.0);
    let sc = b.affine(c, weights[1], 0.0);
    b.add(sa, sc)
}

#[cfg(test)]
#[path = "zipformer_tests.rs"]
mod tests;
