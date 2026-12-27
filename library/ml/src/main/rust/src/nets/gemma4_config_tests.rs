//! Parameterized `GemmaConfig` layout, E2B bit-identity, PLE-free builder, and 128 MiB Adreno
//! arena-ceiling tests.

use super::{
    build, build_with, cache_bytes, cache_bytes_for, declare_layer_with,
    estimated_prefill_arena_bytes_for, GemmaConfig, Mode, BYTES_PER_POSITION, CONTEXT_TIERS,
    TENSORS, TENSORS_WITH_COMBINE,
};
use crate::nets::gemma4_head::{build_plan_standalone_with, detect_head_quant, HeadOut, HeadQuant};
use crate::nets::tests::Shapes;
use crate::nets::{Kind, Op, Shape};
use crate::weights::{graph, write_mixed, Fixture, Weights};

const MIB: u64 = 1024 * 1024;

#[test]
fn e2b_config_matches_compile_time_constants_and_produces_identical_plans() {
    let cfg = GemmaConfig::e2b();
    assert_eq!(cfg.tensors(), TENSORS);
    assert_eq!(cfg.tensors_with_combine(), TENSORS_WITH_COMBINE);
    assert_eq!(cfg.bytes_per_position(), BYTES_PER_POSITION);
    for &tier in &CONTEXT_TIERS {
        assert_eq!(cache_bytes_for(&cfg, tier), cache_bytes(tier));
    }
    let tier = CONTEXT_TIERS[0];
    for tensors in [TENSORS, TENSORS_WITH_COMBINE] {
        let source = Shapes::new(tensors);
        for mode in [
            Mode::DecodeStep,
            Mode::Prefill { tokens: 8 },
            Mode::PrefillFresh { tokens: 8 },
            Mode::Tail,
            Mode::Trace { layers: 3 },
            Mode::TraceTail,
        ] {
            let legacy = build(&source, mode.at(tier)).expect("legacy e2b builds");
            let param = build_with(&source, &cfg, mode.at(tier)).expect("param e2b builds");
            assert_eq!(param.ops, legacy.ops, "{mode:?} (tensors={tensors}) ops drifted");
            assert_eq!(
                param.arena_elems, legacy.arena_elems,
                "{mode:?} (tensors={tensors}) arena drifted"
            );
            assert_eq!(param.inputs, legacy.inputs, "{mode:?} inputs drifted");
            assert_eq!(param.outputs, legacy.outputs, "{mode:?} outputs drifted");
        }
    }
}

#[test]
fn mini_512m_and_gemma3_presets_build_ple_free_and_fit_128_mib_through_16k() {
    let presets = [
        ("mini_512m_65k", GemmaConfig::mini_512m_65k()),
        ("gemma3_270m", GemmaConfig::gemma3_270m()),
        ("gemma3_510m_depth_pruned", GemmaConfig::gemma3_510m_depth_pruned()),
    ];
    for (name, cfg) in presets {
        assert_eq!(cfg.ple_dim, 0, "{name} must omit PLE");
        assert!(!cfg.has_s10_qint, "{name} must omit S10 activation quantisation");
        assert_eq!(cfg.inputs_count(), 3, "{name} takes 3 inputs without PLE");
        assert_eq!(
            cfg.head_chunks as u32 * cfg.classes_per_chunk,
            cfg.vocab,
            "{name} head chunks must tile vocab"
        );
        // Shared layers (when present) must read an owning layer of matching attention type.
        for index in 0..cfg.layers {
            let src = cfg.cache_source(index);
            assert!(cfg.owns_cache(src), "{name} layer {index} reads non-owner {src}");
            assert_eq!(
                cfg.is_full_attention(src),
                cfg.is_full_attention(index),
                "{name} layer {index} mismatched attention type with cache source {src}"
            );
        }

        let source = Shapes::new(cfg.tensors());
        for index in 0..cfg.layers {
            declare_layer_with(&source, &cfg, index)
                .unwrap_or_else(|e| panic!("{name} layer {index}: {e}"));
        }
        assert_eq!(cfg.tier_for_limits(u64::MAX, 128 * MIB), 16_384, "{name} must reach 16k");

        for &tier in &CONTEXT_TIERS {
            let chunk = cfg.prefill_chunk_for(tier, 128 * MIB);
            assert!(chunk >= 8, "{name} tier {tier}: chunk {chunk} < 8");
            assert!(
                estimated_prefill_arena_bytes_for(&cfg, tier, chunk) <= 128 * MIB,
                "{name} tier {tier} chunk {chunk} estimate > 128 MiB"
            );
            for mode in [
                Mode::DecodeStep,
                Mode::Tail,
                Mode::Prefill { tokens: chunk },
                Mode::PrefillFresh { tokens: chunk },
            ] {
                let plan = build_with(&source, &cfg, mode.at(tier))
                    .unwrap_or_else(|e| panic!("{name} {mode:?} @ {tier}: {e}"));
                assert_eq!(plan.inputs.len(), 3, "{name} {mode:?} must omit PLE input");
                let quant_ops = plan
                    .ops
                    .iter()
                    .filter(|op| matches!(op, Op::Dispatch { kind: Kind::Quantize, .. }))
                    .count();
                assert_eq!(quant_ops, 0, "{name} {mode:?} must have zero S10 Quantize ops");
                let actual = ((plan.arena_elems as u64) * 2).div_ceil(8) * 8;
                assert!(actual <= 128 * MIB, "{name} {mode:?} @ {tier} arena {actual} B > 128 MiB");
            }
        }
    }
    // Pin exact KV cache bytes for Design 1C (`mini_512m_65k`):
    // 10 sliding * 1024 * 512 B (5 MiB) + 2 full * 1024 B * ctx (16 MiB @ 8k, 32 MiB @ 16k).
    let mini = GemmaConfig::mini_512m_65k();
    assert_eq!(cache_bytes_for(&mini, 8192), 21 * MIB);
    assert_eq!(cache_bytes_for(&mini, 16_384), 37 * MIB);
    // Shared layers in mini_512m_65k (12 own, full_every=5 -> owners 4, 9 full; 11 last sliding).
    assert_eq!(mini.cache_source(12), 11);
    assert_eq!(mini.cache_source(14), 9);
}

#[test]
fn parameterized_standalone_head_supports_i8_and_i4_at_65k_vocab() {
    let cfg = GemmaConfig::mini_512m_65k();
    let source = Shapes::new(cfg.head_chunks * 3);
    for quant in [HeadQuant::I8, HeadQuant::I4] {
        let logits = build_plan_standalone_with(&source, &cfg, quant, HeadOut::Logits)
            .expect("logits head builds");
        assert_eq!(logits.inputs[0].shape, Shape::new(cfg.d_model, 1, 1));
        assert_eq!(logits.outputs.len(), cfg.head_chunks);
        for out in &logits.outputs {
            assert_eq!(out.shape, Shape::new(cfg.classes_per_chunk, 1, 1));
        }
        let greedy = build_plan_standalone_with(&source, &cfg, quant, HeadOut::Greedy)
            .expect("greedy head builds");
        assert_eq!(greedy.outputs.len(), 1);
        assert_eq!(greedy.outputs[0].shape, Shape::new(2, 1, 1));
        let topk = build_plan_standalone_with(&source, &cfg, quant, HeadOut::TopK)
            .expect("topk head builds");
        assert_eq!(topk.outputs[0].shape, Shape::new(192, 1, 1));
        crate::nets::tests::assert_no_aliasing(&logits);
    }

    // Verify `detect_head_quant` distinguishes rank-2 I4 scales from rank-1 I8 scales.
    let i8_blob = write_mixed(
        graph::GEMMA_MINI_HEAD,
        &[
            Fixture::I8(vec![64, 64, 1, 1], vec![1; 64 * 64]),
            Fixture::F16(vec![64], vec![0.01; 64]),
            Fixture::F16(vec![64], vec![0.0; 64]),
        ],
    );
    let i8_w = Weights::parse(&i8_blob, graph::GEMMA_MINI_HEAD).expect("i8 head parses");
    assert_eq!(detect_head_quant(&i8_w.offsets()), HeadQuant::I8);

    let i4_blob = write_mixed(
        graph::GEMMA_MINI_HEAD,
        &[
            Fixture::I4(vec![64, 64, 1, 1], vec![1; 64 * 64]),
            Fixture::F16(vec![64, 2], vec![0.01; 64 * 2]),
            Fixture::F16(vec![64], vec![0.0; 64]),
        ],
    );
    let i4_w = Weights::parse(&i4_blob, graph::GEMMA_MINI_HEAD).expect("i4 head parses");
    assert_eq!(detect_head_quant(&i4_w.offsets()), HeadQuant::I4);
}
