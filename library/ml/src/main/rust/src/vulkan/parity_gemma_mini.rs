// Synthetic tiny PLE-free `GemmaConfig` fixture + live Vulkan llvmpipe parity tests against
// `nets::reference` for both the parameterized decoder (`GEMMA_MINI_TEXT`) and standalone logits
// heads (`GEMMA_MINI_HEAD`, I8 and I4).

use crate::nets::gemma4::{self, GemmaConfig, Mode};
use crate::nets::gemma4_head::{self, HeadOut, HeadQuant};
use crate::nets::reference::run_multi_at;

fn tiny_ple_free_config() -> GemmaConfig {
    GemmaConfig {
        d_model: 64,
        heads: 4,
        kv_heads: 1,
        head_dim: 16,
        global_head_dim: 32,
        layers: 4,
        owns_cache_layers: 2,
        full_every: 2,
        ffn: 128,
        ffn_slim: 192,
        ple_dim: 0,
        vocab: 128,
        window: 16,
        max_context: 64,
        eps: 1e-6,
        logit_cap: 30.0,
        q_norm_carries_scale: false,
        has_value_norm: true,
        has_skip_scale: true,
        has_s10_qint: false,
        head_chunks: 2,
        classes_per_chunk: 64,
    }
}

fn push_i4_proj(fixtures: &mut Vec<Fixture>, out: u32, inp: u32, seed: i32) {
    let blocks = inp.div_ceil(crate::weights::I4_BLOCK);
    let kernel: Vec<i8> = (0..(out * inp) as i32)
        .map(|i| (((i * 7 + seed * 13 + i / 5) % 13) - 6) as i8)
        .collect();
    let scales: Vec<f32> = (0..out * blocks)
        .map(|i| 0.015625 * (1.0 + ((i as i32 + seed).unsigned_abs() % 3) as f32 * 0.25))
        .collect();
    fixtures.push(Fixture::I4(vec![out, inp, 1, 1], kernel));
    fixtures.push(Fixture::F16(vec![out, blocks], scales));
    fixtures.push(Fixture::F16(vec![out], vec![0.0; out as usize]));
}

fn build_tiny_mini_text_weights(cfg: &GemmaConfig) -> Weights {
    let mut fixtures = Vec::new();
    // Shared header: FINAL_NORM, ROTARY_LOCAL, ROTARY_GLOBAL, ONE_SLIDING, ONE_FULL.
    fixtures.push(Fixture::F16(vec![cfg.d_model], vec![1.0; cfg.d_model as usize]));
    let rotary = |dim: u32| -> Vec<f32> {
        let half = (dim / 2) as usize;
        let mut out = Vec::with_capacity((cfg.max_context * dim) as usize);
        for pos in 0..cfg.max_context {
            for i in 0..half {
                let theta = (pos as f32) * 0.05 / (1.0 + i as f32);
                out.push(theta.cos());
            }
            for i in 0..half {
                let theta = (pos as f32) * 0.05 / (1.0 + i as f32);
                out.push(theta.sin());
            }
        }
        out
    };
    fixtures.push(Fixture::F16(vec![cfg.max_context, cfg.head_dim], rotary(cfg.head_dim)));
    fixtures.push(Fixture::F16(
        vec![cfg.max_context, cfg.global_head_dim],
        rotary(cfg.global_head_dim),
    ));
    if cfg.has_value_norm {
        fixtures.push(Fixture::F16(vec![cfg.head_dim], vec![1.0; cfg.head_dim as usize]));
        fixtures.push(Fixture::F16(
            vec![cfg.global_head_dim],
            vec![1.0; cfg.global_head_dim as usize],
        ));
    }
    for index in 0..cfg.layers {
        let dim = cfg.head_dim(index);
        let inner = cfg.ffn(index);
        let s = (index as i32) + 1;
        fixtures.push(Fixture::F16(vec![cfg.d_model], vec![1.0; cfg.d_model as usize]));
        fixtures.push(Fixture::F16(vec![dim], vec![1.0; dim as usize]));
        push_i4_proj(&mut fixtures, cfg.heads * dim, cfg.d_model, s * 11);
        if cfg.owns_cache(index) {
            fixtures.push(Fixture::F16(vec![dim], vec![1.0; dim as usize]));
            push_i4_proj(&mut fixtures, cfg.kv_heads * dim, cfg.d_model, s * 17);
            push_i4_proj(&mut fixtures, cfg.kv_heads * dim, cfg.d_model, s * 23);
        }
        push_i4_proj(&mut fixtures, cfg.d_model, cfg.heads * dim, s * 29);
        fixtures.push(Fixture::F16(vec![cfg.d_model], vec![1.0; cfg.d_model as usize]));
        fixtures.push(Fixture::F16(vec![cfg.d_model], vec![1.0; cfg.d_model as usize]));
        push_i4_proj(&mut fixtures, inner, cfg.d_model, s * 31);
        push_i4_proj(&mut fixtures, inner, cfg.d_model, s * 37);
        push_i4_proj(&mut fixtures, cfg.d_model, inner, s * 41);
        fixtures.push(Fixture::F16(vec![cfg.d_model], vec![1.0; cfg.d_model as usize]));
        if cfg.has_skip_scale {
            fixtures.push(Fixture::F16(vec![1], vec![0.95]));
        }
    }
    let blob = write_mixed(graph::GEMMA_MINI_TEXT, &fixtures);
    Weights::parse(&blob, graph::GEMMA_MINI_TEXT).expect("synthetic gemma mini text parses")
}

fn build_tiny_mini_head_weights(cfg: &GemmaConfig, quant: HeadQuant) -> Weights {
    let mut fixtures = Vec::new();
    for chunk in 0..cfg.head_chunks {
        let out = cfg.classes_per_chunk;
        let inp = cfg.d_model;
        let s = (chunk as i32) + 3;
        match quant {
            HeadQuant::I8 => {
                let kernel: Vec<i8> = (0..(out * inp) as i32)
                    .map(|i| (((i * 5 + s * 19) % 61) - 30) as i8)
                    .collect();
                fixtures.push(Fixture::I8(vec![out, inp, 1, 1], kernel));
                fixtures.push(Fixture::F16(vec![out], vec![0.015625; out as usize]));
                fixtures.push(Fixture::F16(vec![out], vec![0.0; out as usize]));
            }
            HeadQuant::I4 => push_i4_proj(&mut fixtures, out, inp, s * 53),
        }
    }
    let blob = write_mixed(graph::GEMMA_MINI_HEAD, &fixtures);
    Weights::parse(&blob, graph::GEMMA_MINI_HEAD).expect("synthetic gemma mini head parses")
}

#[test]
fn tiny_ple_free_gemma_mini_infers_config_and_runs_cpu_reference() {
    let cfg = tiny_ple_free_config();
    let weights = build_tiny_mini_text_weights(&cfg);
    assert_eq!(weights.len(), cfg.tensors());
    let inferred = GemmaConfig::infer_from_offsets(&weights.offsets(), cfg.vocab, cfg.head_chunks)
        .expect("infer_from_offsets succeeds");
    assert_eq!(inferred.d_model, cfg.d_model);
    assert_eq!(inferred.heads, cfg.heads);
    assert_eq!(inferred.kv_heads, cfg.kv_heads);
    assert_eq!(inferred.head_dim, cfg.head_dim);
    assert_eq!(inferred.global_head_dim, cfg.global_head_dim);
    assert_eq!(inferred.layers, cfg.layers);
    assert_eq!(inferred.owns_cache_layers, cfg.owns_cache_layers);
    assert_eq!(inferred.full_every, cfg.full_every);
    assert_eq!(inferred.ffn, cfg.ffn);
    assert_eq!(inferred.ffn_slim, cfg.ffn_slim);
    assert_eq!(inferred.ple_dim, 0);
    assert_eq!(inferred.has_value_norm, cfg.has_value_norm);
    assert_eq!(inferred.has_skip_scale, cfg.has_skip_scale);

    let decode = gemma4::build_with(&weights, &cfg, Mode::DecodeStep.at(cfg.max_context))
        .expect("decode builds");
    assert_eq!(decode.inputs.len(), 3);
    let arena_bytes = ((decode.arena_elems as u64) * 2).div_ceil(8) * 8;
    assert!(arena_bytes <= 128 * 1024 * 1024);

    let x = spread(cfg.d_model as usize, 0.35);
    let local = weights
        .reader()
        .fp16(gemma4::ROTARY_LOCAL, &[cfg.max_context, cfg.head_dim])
        .expect("local rotary");
    let global = weights
        .reader()
        .fp16(gemma4::ROTARY_GLOBAL, &[cfg.max_context, cfg.global_head_dim])
        .expect("global rotary");
    let out = run_multi_at(
        &decode,
        weights.data(),
        &[&x, &local[..cfg.head_dim as usize], &global[..cfg.global_head_dim as usize]],
        0,
        0,
    )
    .expect("cpu reference decode runs");
    assert_eq!(out.len(), 1);
    assert_eq!(out[0].len(), cfg.d_model as usize);
    assert!(out[0].iter().all(|v| v.is_finite()));
    assert!(out[0].iter().any(|v| v.abs() > 1e-4));
}

#[test]
#[ignore = "needs a Vulkan device"]
fn gemma_mini_ple_free_decoder_and_head_match_reference_on_llvmpipe() {
    let cfg = tiny_ple_free_config();
    let weights = build_tiny_mini_text_weights(&cfg);
    let ctx = device();
    let max_range = ctx.limits.max_storage_buffer_range;

    let local_all = weights
        .reader()
        .fp16(gemma4::ROTARY_LOCAL, &[cfg.max_context, cfg.head_dim])
        .expect("local rotary");
    let global_all = weights
        .reader()
        .fp16(gemma4::ROTARY_GLOBAL, &[cfg.max_context, cfg.global_head_dim])
        .expect("global rotary");

    // 1. DecodeStep at prefix 0 on live Vulkan vs CPU reference.
    let decode = gemma4::build_with(&weights, &cfg, Mode::DecodeStep.at(cfg.max_context))
        .expect("decode plan builds");
    let decode_arena = ((decode.arena_elems as u64) * 2).div_ceil(8) * 8;
    assert!(
        decode_arena <= max_range,
        "decode arena {decode_arena} B > maxStorageBufferRange {max_range} B"
    );
    let x0 = spread(cfg.d_model as usize, 0.35);
    let l0 = &local_all[..cfg.head_dim as usize];
    let g0 = &global_all[..cfg.global_head_dim as usize];
    let host_decode = run_multi_at(&decode, weights.data(), &[&x0, l0, g0], 0, 0)
        .expect("cpu reference decode");
    let gpu_decode = on_device_at(decode, weights.data().to_vec(), &[&x0, l0, g0], 0);
    matches("gemma_mini ple_dim=0 DecodeStep on llvmpipe", &host_decode, &gpu_decode);

    // 2. PrefillFresh { tokens: 4 } on live Vulkan vs CPU reference.
    const TOKENS: u32 = 4;
    let prefill =
        gemma4::build_with(&weights, &cfg, Mode::PrefillFresh { tokens: TOKENS }.at(cfg.max_context))
            .expect("prefill fresh builds");
    let prefill_arena = ((prefill.arena_elems as u64) * 2).div_ceil(8) * 8;
    assert!(
        prefill_arena <= max_range,
        "prefill arena {prefill_arena} B > maxStorageBufferRange {max_range} B"
    );
    let x_batch = spread((cfg.d_model * TOKENS) as usize, 0.4);
    let mut l_batch = vec![0f32; (cfg.head_dim * TOKENS) as usize];
    let mut g_batch = vec![0f32; (cfg.global_head_dim * TOKENS) as usize];
    for t in 0..TOKENS as usize {
        let lr = &local_all[t * cfg.head_dim as usize..(t + 1) * cfg.head_dim as usize];
        let gr = &global_all[t * cfg.global_head_dim as usize..(t + 1) * cfg.global_head_dim as usize];
        crate::nets::gemma4_gather::place(&mut l_batch, lr, t, TOKENS as usize);
        crate::nets::gemma4_gather::place(&mut g_batch, gr, t, TOKENS as usize);
    }
    compare(
        "gemma_mini ple_dim=0 PrefillFresh(4) on llvmpipe",
        prefill,
        weights.data().to_vec(),
        &[&x_batch, &l_batch, &g_batch],
    );

    // 3. Standalone GEMMA_MINI_HEAD (both I8 and I4, Logits + Greedy + TopK) on llvmpipe.
    let state = &gpu_decode[0];
    for quant in [HeadQuant::I8, HeadQuant::I4] {
        let hw = build_tiny_mini_head_weights(&cfg, quant);
        assert_eq!(gemma4_head::detect_head_quant(&hw.offsets()), quant);
        for out_mode in [HeadOut::Logits, HeadOut::Greedy, HeadOut::TopK] {
            let plan = gemma4_head::build_plan_standalone_with(&hw, &cfg, quant, out_mode)
                .expect("head plan builds");
            compare(
                &format!("gemma_mini head {quant:?}/{out_mode:?} on llvmpipe"),
                plan,
                hw.data().to_vec(),
                &[state],
            );
        }
    }
}
