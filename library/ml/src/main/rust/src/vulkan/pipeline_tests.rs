//! Tests for the lazy pipeline table: every `Kind` maps to its own shader slot, pipelines compile
//! lazily on first use, errors name the exact shader, `ConvPointInt4Dot` automatically disables
//! `int_dot` and falls back to `conv_point_int4` on failure, and every embedded SPIR-V blob is
//! valid and word-aligned.

use std::sync::atomic::Ordering;

use ash::vk;
use ash::vk::Handle as _;

use super::super::pipeline_extra::{format_pipeline_error, shader_slot};
use super::super::pipeline_packed::{PACKED_SHADERS, PACKED_SHADER_COUNT};
use super::{Shaders, SHADERS, SHADER_COUNT};
use crate::nets::Kind;

fn handle(raw: u64) -> vk::Pipeline {
    vk::Pipeline::from_raw(raw)
}

const ALL_KINDS: &[Kind] = &[
    Kind::Conv,
    Kind::ConvTranspose,
    Kind::MaxPool,
    Kind::AvgPool,
    Kind::Resize,
    Kind::ResizeNearest,
    Kind::GlobalAvgPool,
    Kind::Add,
    Kind::MulBroadcast,
    Kind::Affine,
    Kind::LayerNorm,
    Kind::InstanceNorm,
    Kind::AttnScores,
    Kind::Softmax,
    Kind::AttnApply,
    Kind::AttnScoresRelative,
    Kind::AttnApplyRelative,
    Kind::AttnScoresBanded,
    Kind::AttnApplyBanded,
    Kind::Embed,
    Kind::ConvInt8,
    Kind::ConvPoint,
    Kind::ConvPointInt8,
    Kind::Mul,
    Kind::Constant,
    Kind::AddBroadcast,
    Kind::Rotary,
    Kind::AttnScoresCached,
    Kind::AttnApplyCached,
    Kind::ConvVecInt8,
    Kind::SoftmaxCausal,
    Kind::RmsNorm,
    Kind::SoftmaxPrefix,
    Kind::CacheWrite,
    Kind::Softcap,
    Kind::Activate,
    Kind::GatedActivate,
    Kind::ConvVecInt4,
    Kind::ConvPointInt4,
    Kind::MulScalar,
    Kind::Clamp,
    Kind::ConvVecQ2K,
    Kind::ConvPointQ2K,
    Kind::ConvQ2K,
    Kind::Quantize,
    Kind::Argmax,
    Kind::ArgmaxFold,
    Kind::TopK,
    Kind::QuantizeBlocks,
    Kind::RelPosSkew,
    Kind::CausalCumAvg,
    Kind::SimpleDownsample,
    Kind::SimpleUpsample,
    Kind::TransposeHW,
    Kind::SlicePositions,
    Kind::ConcatW,
    Kind::ConvPointInt4Dot,
];

#[test]
fn every_kind_maps_to_a_unique_slot_and_pipeline() {
    assert_eq!(ALL_KINDS.len(), SHADER_COUNT);
    let shaders = Shaders::empty_for_test(true);
    let mut seen_slots = [false; SHADER_COUNT];
    let mut compiled = Vec::new();
    for &kind in ALL_KINDS {
        let slot = shader_slot(kind);
        assert!(!seen_slots[slot], "duplicate slot {slot} for {kind:?}");
        seen_slots[slot] = true;
        let expected = handle((slot + 1) as u64);
        let pipe = shaders
            .resolve_with(kind, |name, _| {
                compiled.push(name);
                Ok(expected)
            })
            .expect("test compiler succeeds");
        assert_eq!(pipe, expected, "{kind:?}");
    }
    assert_eq!(compiled.len(), SHADER_COUNT);
    assert_eq!(shaders.compiled_count(), SHADER_COUNT);
}

#[test]
fn pipelines_compile_lazily_and_at_most_once() {
    let shaders = Shaders::empty_for_test(false);
    assert_eq!(shaders.compiled_count(), 0);
    let mut calls = Vec::new();
    let first = shaders
        .resolve_with(Kind::RmsNorm, |name, _| {
            calls.push(name);
            Ok(handle(42))
        })
        .expect("rmsnorm compiles");
    assert_eq!(first, handle(42));
    assert_eq!(calls, vec!["rmsnorm"]);
    assert_eq!(shaders.compiled_count(), 1);

    // Second lookup hits the OnceLock cache without invoking the compiler again.
    let second = shaders
        .resolve_with(Kind::RmsNorm, |name, _| {
            calls.push(name);
            Ok(handle(999))
        })
        .expect("cached rmsnorm");
    assert_eq!(second, handle(42));
    assert_eq!(calls, vec!["rmsnorm"]);
    assert_eq!(shaders.compiled_count(), 1);
}

#[test]
fn int_dot_compile_failure_disables_int_dot_and_falls_back_to_conv_point_int4() {
    let shaders = Shaders::empty_for_test(true);
    let mut attempted = Vec::new();
    let pipe = shaders
        .resolve_with(Kind::ConvPointInt4Dot, |name, _| {
            attempted.push(name);
            if name == "conv_point_int4_dot" {
                Err(format_pipeline_error(
                    "create_compute_pipelines",
                    name,
                    vk::Result::ERROR_UNKNOWN,
                ))
            } else {
                Ok(handle(77))
            }
        })
        .expect("dot failure must fall back cleanly to conv_point_int4");
    assert_eq!(pipe, handle(77));
    assert_eq!(attempted, vec!["conv_point_int4_dot", "conv_point_int4"]);
    assert!(!shaders.int_dot.load(Ordering::Acquire), "int_dot must flip to false");
    assert_eq!(shaders.compiled_count(), 1, "only conv_point_int4 should be live");

    // Subsequent calls go straight to the cached fallback without retrying the failing dot shader.
    attempted.clear();
    let again = shaders
        .resolve_with(Kind::ConvPointInt4Dot, |name, _| {
            attempted.push(name);
            Ok(handle(999))
        })
        .expect("cached fallback");
    assert_eq!(again, handle(77));
    assert!(attempted.is_empty());
}

#[test]
fn conv_point_int4_dot_skips_dot_shader_when_int_dot_is_disabled() {
    let shaders = Shaders::empty_for_test(false);
    let mut attempted = Vec::new();
    let pipe = shaders
        .resolve_with(Kind::ConvPointInt4Dot, |name, _| {
            attempted.push(name);
            Ok(handle(55))
        })
        .expect("portable fallback compiles");
    assert_eq!(pipe, handle(55));
    assert_eq!(attempted, vec!["conv_point_int4"]);
    assert_eq!(shaders.compiled_count(), 1);
}

#[test]
fn pipeline_error_messages_include_exact_shader_name() {
    let err = format_pipeline_error(
        "create_compute_pipelines",
        "conv_point_int4_dot",
        vk::Result::ERROR_UNKNOWN,
    );
    assert_eq!(err, "create_compute_pipelines(conv_point_int4_dot): ERROR_UNKNOWN");

    let shaders = Shaders::empty_for_test(false);
    let failure = shaders
        .resolve_with(Kind::RelPosSkew, |name, _| {
            Err(format_pipeline_error("create_compute_pipelines", name, vk::Result::ERROR_UNKNOWN))
        })
        .expect_err("non-dot shader failure propagates");
    assert_eq!(failure, "create_compute_pipelines(rel_pos_skew): ERROR_UNKNOWN");
    assert_eq!(shaders.compiled_count(), 0);
}

#[test]
fn every_spirv_blob_is_word_aligned_and_nonempty() {
    assert_eq!(SHADERS.len(), SHADER_COUNT);
    for spec in &SHADERS {
        assert!(!spec.name.is_empty());
        assert!(!spec.spirv.is_empty(), "shader {} is empty", spec.name);
        assert_eq!(spec.spirv.len() % 4, 0, "shader {} is not a whole number of words", spec.name);
        // The SPIR-V magic number, little-endian.
        assert_eq!(
            &spec.spirv[0..4],
            &[0x03, 0x02, 0x23, 0x07],
            "shader {} has no SPIR-V magic",
            spec.name
        );
    }
    assert_eq!(PACKED_SHADERS.len(), PACKED_SHADER_COUNT);
    for (slot, spec) in PACKED_SHADERS.iter().enumerate() {
        assert_eq!(spec.name, SHADERS[slot].name, "packed slot {slot} name mismatch");
        assert!(!spec.spirv.is_empty(), "packed shader {} is empty", spec.name);
        assert_eq!(
            spec.spirv.len() % 4,
            0,
            "packed shader {} is not a whole number of words",
            spec.name
        );
        assert_eq!(
            &spec.spirv[0..4],
            &[0x03, 0x02, 0x23, 0x07],
            "packed shader {} has no SPIR-V magic",
            spec.name
        );
    }
}

#[test]
fn packed_fp16_mode_selects_packed_spirv_and_bypasses_int_dot() {
    let shaders = Shaders::empty_for_test_with_mode(true, true);
    let mut seen_bytes: Option<&'static [u8]> = None;
    let pipe = shaders
        .resolve_with(Kind::ConvPointInt4Dot, |name, spirv| {
            assert_eq!(name, "conv_point_int4");
            seen_bytes = Some(spirv);
            Ok(handle(314))
        })
        .expect("packed fallback resolves conv_point_int4");
    assert_eq!(pipe, handle(314));
    assert_eq!(
        seen_bytes.unwrap(),
        PACKED_SHADERS[shader_slot(Kind::ConvPointInt4)].spirv,
        "packed_fp16 mode must serve PACKED_SHADERS SPIR-V"
    );
    assert_ne!(
        seen_bytes.unwrap(),
        SHADERS[shader_slot(Kind::ConvPointInt4)].spirv,
        "packed SPIR-V must differ from native fp16 SPIR-V"
    );
}
