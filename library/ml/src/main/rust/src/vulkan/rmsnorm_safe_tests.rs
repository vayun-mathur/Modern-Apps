//! Tests for `rmsnorm.comp` single-binding cleanliness and the conservative `rmsnorm_safe.comp`
//! fallback (`#1038`).

use std::sync::atomic::Ordering;
use std::sync::Arc;

use ash::vk;
use ash::vk::Handle as _;

use super::super::pipeline_extra::{format_pipeline_error, shader_slot, RMSNORM_SAFE};
use super::{Shaders, SHADERS};
use crate::nets::Kind;

fn handle(raw: u64) -> vk::Pipeline {
    vk::Pipeline::from_raw(raw)
}

#[test]
fn rmsnorm_compile_failure_falls_back_to_rmsnorm_safe_and_caches_it() {
    let shaders = Shaders::empty_for_test(false);
    let mut attempted = Vec::new();
    let pipe = shaders
        .resolve_with(Kind::RmsNorm, |name, spirv| {
            attempted.push(name);
            if name == "rmsnorm" {
                Err(format_pipeline_error(
                    "create_compute_pipelines",
                    name,
                    vk::Result::ERROR_UNKNOWN,
                ))
            } else {
                assert_eq!(spirv, RMSNORM_SAFE);
                Ok(handle(808))
            }
        })
        .expect("rmsnorm failure must fall back cleanly to rmsnorm_safe");
    assert_eq!(pipe, handle(808));
    assert_eq!(attempted, vec!["rmsnorm", "rmsnorm_safe"]);
    assert_eq!(shaders.compiled_count(), 1, "only rmsnorm_safe should be live");

    attempted.clear();
    let again = shaders
        .resolve_with(Kind::RmsNorm, |name, _| {
            attempted.push(name);
            Ok(handle(999))
        })
        .expect("cached rmsnorm_safe");
    assert_eq!(again, handle(808));
    assert!(attempted.is_empty());
}

fn parse_capabilities_and_bindings(spirv: &[u8]) -> (Vec<u32>, Vec<u32>) {
    assert!(!spirv.is_empty() && spirv.len() % 4 == 0);
    assert_eq!(&spirv[0..4], &[0x03, 0x02, 0x23, 0x07]);
    let words: Vec<u32> =
        spirv.chunks_exact(4).map(|c| u32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
    let mut caps = Vec::new();
    let mut bindings = Vec::new();
    let mut i = 5usize;
    while i < words.len() {
        let word = words[i];
        let count = (word >> 16) as usize;
        let opcode = word & 0xFFFF;
        assert!(count >= 1 && i + count <= words.len(), "malformed SPIR-V at word {i}");
        // OpCapability = 17
        if opcode == 17 && count >= 2 {
            caps.push(words[i + 1]);
        }
        // OpDecorate = 71, Decoration::Binding = 33
        if opcode == 71 && count >= 4 && words[i + 2] == 33 {
            bindings.push(words[i + 3]);
        }
        i += count;
    }
    bindings.sort_unstable();
    (caps, bindings)
}

#[test]
fn rmsnorm_and_rmsnorm_safe_spirv_have_unique_bindings_and_expected_capabilities() {
    let (safe_caps, safe_binds) = parse_capabilities_and_bindings(RMSNORM_SAFE);
    assert_eq!(safe_caps, vec![1], "rmsnorm_safe must declare only Capability::Shader (1)");
    assert_eq!(safe_binds, vec![0, 1], "rmsnorm_safe must declare exactly one binding 0 and 1");

    let (_, rms_binds) = parse_capabilities_and_bindings(SHADERS[shader_slot(Kind::RmsNorm)].spirv);
    assert_eq!(rms_binds, vec![0, 1], "rmsnorm must not alias duplicate SSBO bindings");
}

#[test]
fn rmsnorm_and_rmsnorm_safe_match_reference_across_edge_cases() {
    let Ok(ctx_normal) = crate::vulkan::context::Context::new().map(Arc::new) else {
        return;
    };
    let ctx_safe =
        Arc::new(crate::vulkan::context::Context::new().expect("second context for rmsnorm_safe"));
    ctx_safe.shaders().expect("safe shaders").force_rmsnorm_safe.store(true, Ordering::Release);

    struct RawBlob {
        bytes: Vec<u8>,
        tensors: Vec<crate::weights::Tensor>,
    }
    impl crate::weights::Blob for RawBlob {
        fn data_len(&self) -> u64 {
            self.bytes.len() as u64
        }
        fn tensors(&self) -> &[crate::weights::Tensor] {
            &self.tensors
        }
        fn read_at(&self, offset: u64, into: &mut [u8]) -> Result<(), String> {
            let start = offset as usize;
            into.copy_from_slice(&self.bytes[start..start + into.len()]);
            Ok(())
        }
    }
    struct OneWeight;
    impl crate::nets::WeightSource for OneWeight {
        fn shaped(&self, _index: usize, _dims: &[u32]) -> Result<u32, String> {
            Ok(0)
        }
        fn shaped_words(&self, _index: usize, _dims: &[u32]) -> Result<u32, String> {
            Ok(0)
        }
        fn count(&self) -> usize {
            1
        }
    }

    struct RmsCase {
        label: &'static str,
        channels: u32,
        groups: u32,
        positions: u32,
        input: Vec<f32>,
        gamma: Vec<f32>,
        eps: f32,
    }
    let case = |label, channels, groups, positions, input, gamma, eps| RmsCase {
        label,
        channels,
        groups,
        positions,
        input,
        gamma,
        eps,
    };

    // Normal, large, tiny, zero, and non-power-of-two dimensions across row (kw=1), tile (kw=2),
    // and scalar (kw=0) modes.
    let cases = [
        case(
            "normal_row_1536",
            1536,
            1,
            1,
            (0..1536).map(|i| ((i * 19 % 97) as f32 / 97.0 - 0.5) * 2.0).collect(),
            (0..1536).map(|i| 0.5 + (i % 13) as f32 * 0.1).collect(),
            1e-6,
        ),
        case(
            "non_pow2_odd_row_137",
            137,
            1,
            1,
            (0..137).map(|i| ((i * 23 % 41) as f32 / 41.0 - 0.5) * 3.0).collect(),
            (0..137).map(|i| 0.8 + (i % 7) as f32 * 0.05).collect(),
            1e-5,
        ),
        case(
            "non_pow2_tile_75x23",
            75,
            3,
            23,
            (0..(75 * 23)).map(|i| ((i * 17 % 71) as f32 / 71.0 - 0.5) * 1.5).collect(),
            (0..25).map(|i| 0.6 + (i % 5) as f32 * 0.15).collect(),
            1e-6,
        ),
        case(
            "large_values_64",
            64,
            1,
            1,
            (0..64).map(|i| if i % 2 == 0 { 120.0 } else { -100.0 }).collect(),
            vec![1.0; 64],
            1e-6,
        ),
        case(
            "tiny_values_64",
            64,
            1,
            1,
            (0..64).map(|i| (i as f32 + 1.0) * 1e-3).collect(),
            vec![1.0; 64],
            1e-6,
        ),
        case("all_zeros_64", 64, 1, 1, vec![0.0; 64], vec![1.5; 64], 1e-6),
        case(
            "quad_tile_128x20",
            128,
            2,
            20,
            (0..(128 * 20)).map(|i| ((i * 11 % 59) as f32 / 59.0 - 0.5) * 2.0).collect(),
            (0..64).map(|i| 0.7 + (i % 9) as f32 * 0.05).collect(),
            1e-6,
        ),
    ];

    for RmsCase { label, channels, groups, positions, input, gamma, eps } in &cases {
        let per_group = channels / groups;
        let mut bytes = Vec::with_capacity(gamma.len() * 2);
        for &g in gamma {
            bytes.extend_from_slice(&crate::preprocess::f32_to_f16(g).to_le_bytes());
        }
        let blob = RawBlob {
            bytes: bytes.clone(),
            tensors: vec![crate::weights::Tensor {
                rank: 1,
                dims: [per_group, 0, 0, 0],
                offset: 0,
                len: per_group,
                dtype: crate::weights::Dtype::F16,
            }],
        };
        let mut b = crate::nets::Builder::new(&OneWeight);
        let inp = b.input(crate::nets::Shape::new(*channels, 1, *positions));
        let out = b.rms_norm_grouped(inp, 0, *eps, *groups);
        let plan = b.finish(&[out]).expect("plan");

        let ref_out = crate::nets::reference::run(&plan, &bytes, input).expect("ref");
        let mut net_normal = crate::vulkan::run::Net::new(
            Arc::clone(&ctx_normal),
            plan.clone(),
            &blob,
            crate::preprocess::RESCALE_ONLY,
        )
        .expect("normal net");
        let normal_out = net_normal.infer_raw(input).expect("normal infer").remove(0);

        let mut net_safe = crate::vulkan::run::Net::new(
            Arc::clone(&ctx_safe),
            plan,
            &blob,
            crate::preprocess::RESCALE_ONLY,
        )
        .expect("safe net");
        let safe_out = net_safe.infer_raw(input).expect("safe infer").remove(0);

        assert_eq!(normal_out.len(), ref_out.len(), "{label}");
        assert_eq!(safe_out.len(), ref_out.len(), "{label}");
        let diff_normal_safe =
            normal_out.iter().zip(&safe_out).map(|(a, b)| (a - b).abs()).fold(0.0f32, f32::max);
        let diff_safe_ref =
            safe_out.iter().zip(&ref_out).map(|(a, b)| (a - b).abs()).fold(0.0f32, f32::max);
        assert!(
            diff_normal_safe < 1e-4,
            "{label}: rmsnorm vs rmsnorm_safe max diff {diff_normal_safe}"
        );
        assert!(diff_safe_ref < 1e-4, "{label}: rmsnorm_safe vs ref max diff {diff_safe_ref}");
    }
}
