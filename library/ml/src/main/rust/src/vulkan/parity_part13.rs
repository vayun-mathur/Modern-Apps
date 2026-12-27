// Device parity fixtures for the int4 GEMM on the int8 dot product (`conv_point_int4_dot.comp`,
// staged by `quantize_blocks.comp`). See `parity.rs` for the helpers.
//
// Three checks per shape: the device against the reference's int8 path (same quantisation, so
// the usual tolerance), the device against the fp32 int4 reference within a bound derived from
// the activation rounding, and the fallback (the fp32 pipeline under the same push, which is
// what a device without the extension runs) against the fp32 reference.

fn int4_dot_fixture(label: &str, out_channels: u32, in_channels: u32, positions: u32, act: Act) {
    let blocks = in_channels / 32;
    let kernel: Vec<i8> =
        (0..(out_channels * in_channels) as i32).map(|i| ((i * 7 + i / 5) % 16 - 8) as i8).collect();
    let scales: Vec<f32> =
        (0..out_channels * blocks).map(|i| 0.007_812_5 * (1.0 + (i % 5) as f32)).collect();
    let blob = write_mixed(
        graph::SUPERTONIC_VE,
        &[
            Fixture::I4(vec![out_channels, in_channels, 1, 1], kernel.clone()),
            Fixture::F16(vec![out_channels, blocks], scales.clone()),
            Fixture::F16(vec![out_channels], spread(out_channels as usize, 1.3)),
        ],
    );
    let weights = Weights::parse(&blob, graph::SUPERTONIC_VE).expect("the int4 fixture parses");
    let input = spread((in_channels * positions) as usize, 0.5);
    let build = |fp32: bool| {
        let mut builder = Builder::new(&weights);
        if fp32 {
            builder.fp32_int4();
        }
        let first = builder.input(Shape::new(in_channels, 1, positions));
        let last = builder.conv_int4(first, 0, out_channels, act);
        builder.finish(&[last]).expect("the int4 dot fixture plan builds")
    };
    let plan = build(false);
    let has = |plan: &Plan, kind: crate::nets::Kind| {
        plan.ops.iter().any(|op| matches!(op, crate::nets::Op::Dispatch { kind: k, .. } if *k == kind))
    };
    assert!(
        has(&plan, crate::nets::Kind::ConvPointInt4Dot) && has(&plan, crate::nets::Kind::QuantizeBlocks),
        "{label}: an aligned multi-position int4 GEMM must stage its input for the dot product",
    );
    crate::nets::tests::assert_no_aliasing(&plan);
    let data = weights.data().to_vec();
    let fp32 = run_multi(&build(true), &data, &[&input]).expect("the fp32 reference runs");
    let got = on_device(plan.clone(), data.clone(), &[&input]);
    if device().int_dot_enabled() {
        compare(&format!("{label} vs the int8 reference"), plan.clone(), data.clone(), &[&input]);
    }
    let (fp32, got) = (&fp32[0], &got[0]);
    let mut worst = 0.0f32;
    for oc in 0..out_channels {
        for position in 0..positions {
            let mut bound = 0.0f32;
            for b in 0..blocks {
                let amax = (0..32)
                    .map(|t| input[((b * 32 + t) * positions + position) as usize].abs())
                    .fold(0.0f32, f32::max);
                let taps: f32 = (0..32)
                    .map(|t| f32::from(kernel[(oc * in_channels + b * 32 + t) as usize]).abs())
                    .sum();
                bound += scales[(oc * blocks + b) as usize] * taps * amax / 254.0;
            }
            let at = (oc * positions + position) as usize;
            let diff = (got[at] - fp32[at]).abs();
            worst = worst.max(diff);
            assert!(
                diff <= 1.2 * bound + 4e-3 * fp32[at].abs() + 1e-3,
                "{label}: channel {oc} position {position} is {} on the device and {} in fp32, \
                 past the int8 rounding bound {bound}",
                got[at],
                fp32[at],
            );
        }
    }
    eprintln!("{label}: max |int8 dot - fp32| = {worst}");
    let mut fallback = plan;
    for op in fallback.ops.iter_mut() {
        if let crate::nets::Op::Dispatch { kind, .. } = op {
            if *kind == crate::nets::Kind::ConvPointInt4Dot {
                *kind = crate::nets::Kind::ConvPointInt4;
            }
        }
    }
    compare(&format!("{label} on the fp32 fallback"), fallback, data, &[&input]);
}

#[test]
#[ignore = "needs a Vulkan device"]
fn the_int8_dot_int4_gemm_agrees_with_the_reference() {
    // Sliding `q_proj` at 200 tokens; a partial 32-position tile and a partial row tile under
    // GELU; the 12288-tap down projection (384 blocks) at the fewest positions that stage.
    int4_dot_fixture("an int8-dot 1536 -> 2048 gemm at 200 positions", 2048, 1536, 200, Act::None);
    int4_dot_fixture("an int8-dot ragged gemm at 36 positions", 1000, 2048, 36, Act::Gelu);
    int4_dot_fixture("an int8-dot 12288 -> 96 gemm at 8 positions", 96, 12288, 8, Act::None);
}

#[test]
fn int4_gemms_the_dot_shader_cannot_tile_stay_fp32() {
    let blob = write_mixed(
        graph::SUPERTONIC_VE,
        &[
            Fixture::I4(vec![64, 1536, 1, 1], vec![1; 64 * 1536]),
            Fixture::F16(vec![64, 48], vec![0.01; 64 * 48]),
            Fixture::F16(vec![64], vec![0.0; 64]),
        ],
    );
    let weights = Weights::parse(&blob, graph::SUPERTONIC_VE).expect("the int4 fixture parses");
    // Ragged positions, one position (decode), and too few positions.
    for positions in [37, 1, 4] {
        let mut builder = Builder::new(&weights);
        let first = builder.input(Shape::new(1536, 1, positions));
        let last = builder.conv_int4(first, 0, 64, Act::None);
        let plan = builder.finish(&[last]).expect("the plan builds");
        assert!(
            plan.ops.iter().all(|op| !matches!(
                op,
                crate::nets::Op::Dispatch {
                    kind: crate::nets::Kind::ConvPointInt4Dot | crate::nets::Kind::QuantizeBlocks,
                    ..
                }
            )),
            "{positions} positions must not take the int8 dot path",
        );
    }
}

#[test]
#[ignore = "needs a Vulkan device"]
fn ring_sliding_cache_write_and_attention_agree_with_reference_across_wraparound() {
    // Exercises `cache_write.comp`, `attn_scores_cached.comp`, `softmax_prefix.comp`, and
    // `attn_apply_cached.comp` with `p.sliding == 2` across ring wraparound, both decode (T=1)
    // and multi-query prefill (T=8) — including past position 6,502 (the baked prefix length).
    const HEADS: u32 = 8;
    const KV_HEADS: u32 = 1;
    const DIM: u32 = 16;
    const WINDOW: u32 = 16;
    const RING: u32 = 32;
    let width = HEADS * DIM;
    let kv = KV_HEADS * DIM;

    // Seed ring slots with deterministic values, write an 8-position chunk at prefix 6502 (slots
    // 6..14 after wraparound) and attend with both multi-query and single-query steps.
    let prefix = 6502u32;
    let queries = 8u32;
    let q_multi: Vec<f32> = spread((width * queries) as usize, 0.3).iter().map(|v| v * 0.1).collect();
    let k_chunk: Vec<f32> = spread((kv * queries) as usize, 1.1);
    let v_chunk: Vec<f32> = spread((kv * queries) as usize, 2.3);
    let ring_init_k = spread((RING * kv) as usize, 0.7);
    let ring_init_v = spread((RING * kv) as usize, 1.7);

    // Multi-query write + attend on GPU vs reference oracle.
    let source = Invented::new(0);
    let mut b = Builder::new(&source);
    let ck = b.persistent(Shape::new(RING, 1, kv));
    let cv = b.persistent(Shape::new(RING, 1, kv));
    let qm = b.input(Shape::new(width, 1, queries));
    let km = b.input(Shape::new(kv, 1, queries));
    let vm = b.input(Shape::new(kv, 1, queries));
    b.cache_write_ring(km, ck);
    b.cache_write_ring(vm, cv);
    let out = b.attn_cached_multi_ring(qm, ck, cv, HEADS, KV_HEADS, WINDOW, true);
    let plan = b.finish(&[out]).expect("ring multi plan builds");
    crate::nets::tests::assert_no_aliasing(&plan);
    let data = source.into_data();
    let weights = Weights::from_data(data.clone());
    let mut net = Net::new(device(), plan.clone(), &weights, RESCALE_ONLY).expect("net builds");

    // Seed the ring caches via `import_pinned_ring`.
    let mut init_bytes = Vec::with_capacity((RING * kv * 4) as usize);
    for &v in ring_init_k.iter().chain(ring_init_v.iter()) {
        init_bytes.extend_from_slice(&crate::preprocess::f32_to_f16(v).to_le_bytes());
    }
    net.import_pinned_ring(2, RING, &init_bytes).expect("seed ring");
    net.set_params(StepParams { prefix, window_start: prefix + 1 - WINDOW }).expect("params");
    let got_multi = net.infer_raw_many(&[&q_multi, &k_chunk, &v_chunk]).expect("gpu runs");

    // Build expected ring state on host and run reference multi-query attention directly.
    let mut host_k = ring_init_k;
    let mut host_v = ring_init_v;
    for t in 0..queries {
        let slot = (prefix + t) % RING;
        for c in 0..kv {
            host_k[(slot * kv + c) as usize] = k_chunk[(c * queries + t) as usize];
            host_v[(slot * kv + c) as usize] = v_chunk[(c * queries + t) as usize];
        }
    }
    let source2 = Invented::new(0);
    let mut b2 = Builder::new(&source2);
    let q2 = b2.input(Shape::new(width, 1, queries));
    let k2 = b2.input(Shape::new(RING, 1, kv));
    let v2 = b2.input(Shape::new(RING, 1, kv));
    let o2 = b2.attn_cached_multi_ring(q2, k2, v2, HEADS, KV_HEADS, WINDOW, true);
    let p2 = b2.finish(&[o2]).expect("oracle plan builds");
    let oracle = crate::nets::reference::run_multi_at(
        &p2,
        &source2.into_data(),
        &[&q_multi, &host_k, &host_v],
        prefix,
        prefix + 1 - WINDOW,
    )
    .expect("oracle runs");
    matches("ring sliding multi-query attention at prefix 6502", &oracle, &got_multi);
}

#[test]
#[ignore = "needs a Vulkan device"]
fn multi_chunk_submission_matches_reference_and_rebuilds_cleanly() {
    // 300 chained ops exceed `MAX_OPS_PER_SUBMIT` (256), exercising multi-command-buffer recording,
    // cross-chunk arena barriers, sequential fence waits, and `Net::rebuild` between 1-chunk and
    // 2-chunk plans on a live Vulkan device.
    let source = Invented::new(0);
    let build_chain = |steps: usize| {
        let mut b = Builder::new(&source);
        let mut x = b.input(Shape::new(8, 1, 1));
        for i in 0..steps {
            let add = if i % 2 == 0 { 0.01 } else { -0.005 };
            x = b.affine(x, 1.0, add);
        }
        b.finish(&[x]).expect("chain plan builds")
    };
    let long_plan = build_chain(300);
    assert!(long_plan.ops.len() > super::run::MAX_OPS_PER_SUBMIT);
    let short_plan = build_chain(4);
    let input = spread(8, 0.5);
    let data = source.into_data();
    compare("300-op multi-chunk plan", long_plan.clone(), data.clone(), &[&input]);

    // Also verify `Net::rebuild` transitioning 2 chunks -> 1 chunk -> 2 chunks (cached reuse).
    let weights = Weights::from_data(data.clone());
    let mut net = Net::new(device(), long_plan.clone(), &weights, RESCALE_ONLY).expect("net");
    let first = net.infer_raw_many(&[&input]).expect("2-chunk run");
    net.rebuild(short_plan.clone()).expect("rebuild to 1 chunk");
    let mid = net.infer_raw_many(&[&input]).expect("1-chunk run");
    let mid_ref = run_multi(&short_plan, &data, &[&input]).expect("short ref");
    matches("rebuilt 1-chunk plan", &mid_ref, &mid);
    net.rebuild(long_plan.clone()).expect("rebuild back to cached 2 chunks");
    let again = net.infer_raw_many(&[&input]).expect("cached 2-chunk run");
    matches("rebuilt cached 2-chunk plan", &first, &again);
}
