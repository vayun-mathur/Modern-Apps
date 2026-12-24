//! Software-packed fp16 (`-DML_PACKED_FP16`) SPIR-V shaders for Vulkan 1.1 GPUs without
//! `shaderFloat16` or `storageBuffer16BitAccess` (e.g. Adreno 619 / Fairphone 4).
//!
//! Kept in its own file so `pipeline.rs` and `pipeline_extra.rs` stay well under the 500-line
//! Rust limit. Indices match `SHADERS[0..PACKED_SHADER_COUNT]` (all 56 portable shaders;
//! `conv_point_int4_dot` is excluded because `packed_fp16` devices run `conv_point_int4`).

use super::pipeline::{ShaderSpec, SHADER_COUNT};

pub(crate) const PACKED_SHADER_COUNT: usize = SHADER_COUNT - 1;

macro_rules! packed_spec {
    ($name:literal, $file:literal) => {
        ShaderSpec {
            name: $name,
            spirv: include_bytes!(concat!(env!("OUT_DIR"), "/packed/", $file, ".comp.spv")),
        }
    };
}

pub(crate) const PACKED_SHADERS: [ShaderSpec; PACKED_SHADER_COUNT] = [
    packed_spec!("conv", "conv"),
    packed_spec!("conv_transpose", "conv_transpose"),
    packed_spec!("maxpool", "maxpool"),
    packed_spec!("avgpool", "avgpool"),
    packed_spec!("resize", "resize"),
    packed_spec!("resize_nearest", "resize_nearest"),
    packed_spec!("gap", "gap"),
    packed_spec!("add", "add"),
    packed_spec!("mul_bcast", "mul_bcast"),
    packed_spec!("affine", "affine"),
    packed_spec!("layernorm", "layernorm"),
    packed_spec!("instancenorm", "instancenorm"),
    packed_spec!("attn_scores", "attn_scores"),
    packed_spec!("softmax", "softmax"),
    packed_spec!("attn_apply", "attn_apply"),
    packed_spec!("attn_scores_relative", "attn_scores_relative"),
    packed_spec!("attn_apply_relative", "attn_apply_relative"),
    packed_spec!("attn_scores_banded", "attn_scores_banded"),
    packed_spec!("attn_apply_banded", "attn_apply_banded"),
    packed_spec!("embed", "embed"),
    packed_spec!("conv_int8", "conv_int8"),
    packed_spec!("conv_point", "conv_point"),
    packed_spec!("conv_point_int8", "conv_point_int8"),
    packed_spec!("mul", "mul"),
    packed_spec!("constant", "constant"),
    packed_spec!("add_bcast", "add_bcast"),
    packed_spec!("rotary", "rotary"),
    packed_spec!("attn_scores_cached", "attn_scores_cached"),
    packed_spec!("attn_apply_cached", "attn_apply_cached"),
    packed_spec!("conv_vec_int8", "conv_vec_int8"),
    packed_spec!("softmax_causal", "softmax_causal"),
    packed_spec!("rmsnorm", "rmsnorm"),
    packed_spec!("softmax_prefix", "softmax_prefix"),
    packed_spec!("cache_write", "cache_write"),
    packed_spec!("softcap", "softcap"),
    packed_spec!("activate", "activate"),
    packed_spec!("gated_activate", "gated_activate"),
    packed_spec!("conv_vec_int4", "conv_vec_int4"),
    packed_spec!("conv_point_int4", "conv_point_int4"),
    packed_spec!("mul_scalar", "mul_scalar"),
    packed_spec!("clamp", "clamp"),
    packed_spec!("conv_vec_q2k", "conv_vec_q2k"),
    packed_spec!("conv_point_q2k", "conv_point_q2k"),
    packed_spec!("conv_q2k", "conv_q2k"),
    packed_spec!("quantize", "quantize"),
    packed_spec!("argmax", "argmax"),
    packed_spec!("argmax_fold", "argmax_fold"),
    packed_spec!("topk", "topk"),
    packed_spec!("quantize_blocks", "quantize_blocks"),
    packed_spec!("rel_pos_skew", "rel_pos_skew"),
    packed_spec!("causal_cum_avg", "causal_cum_avg"),
    packed_spec!("simple_downsample", "simple_downsample"),
    packed_spec!("simple_upsample", "simple_upsample"),
    packed_spec!("transpose_hw", "transpose_hw"),
    packed_spec!("slice_positions", "slice_positions"),
    packed_spec!("concat_w", "concat_w"),
];
