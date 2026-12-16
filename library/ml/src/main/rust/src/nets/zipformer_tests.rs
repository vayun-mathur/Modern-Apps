use super::*;
use crate::nets::reference;
use crate::nets::schedule::{is_sound, schedule};
use crate::nets::tests::{assert_no_aliasing, Shapes};
use crate::nets::{Act, Builder, Op, Shape};
use crate::preprocess::f32_to_f16;
use crate::weights::{graph, Weights};

fn encode_f16_blob(values: &[f32]) -> Vec<u8> {
    let mut bytes = Vec::with_capacity(values.len() * 2);
    for &v in values {
        bytes.extend_from_slice(&f32_to_f16(v).to_le_bytes());
    }
    bytes
}

struct OffsetWeights {
    offsets: Vec<(usize, u32)>,
}

impl WeightSource for OffsetWeights {
    fn shaped(&self, index: usize, _dims: &[u32]) -> Result<u32, String> {
        self.offsets
            .iter()
            .find(|&&(i, _)| i == index)
            .map(|&(_, off)| off)
            .ok_or_else(|| format!("missing weight {index}"))
    }
    fn shaped_words(&self, index: usize, dims: &[u32]) -> Result<u32, String> {
        self.shaped(index, dims).map(|e| e / 2)
    }
    fn count(&self) -> usize {
        self.offsets.len()
    }
}

#[test]
fn chunk_is_39_frames_of_80_dim_fbank() {
    assert_eq!(CHUNK_FRAMES * FEATURE_DIM, 3120);
}

#[test]
fn five_stacks_wide_512() {
    assert_eq!(ENCODER_STACKS, 5);
    assert_eq!(ENCODER_DIM, 512);
}

#[test]
fn double_swish_matches_formula() {
    let src = Shapes::new(0);
    let mut b = Builder::new(&src);
    let x = b.input(Shape::new(1, 1, 6));
    let y = b.activate(x, Act::DoubleSwish);
    let plan = b.finish(&[y]).expect("builds");
    let inp = [-3.0f32, -1.0, 0.0, 1.0, 2.0, 4.0];
    let got = reference::run(&plan, &[], &inp).expect("runs");
    for (&xi, &yi) in inp.iter().zip(&got) {
        let want = xi / (1.0 + (-(xi - 1.0)).exp());
        assert!((yi - want).abs() < 5e-3, "x={xi}: got={yi}, want={want}");
    }
}

#[test]
fn rel_pos_skew_matches_formula() {
    // H=2, T_q=3, T_kv=4, D_p=2 -> pe_len = 4 + 3 - 1 = 6
    let h = 2u32;
    let t_q = 3u32;
    let t_kv = 4u32;
    let d_p = 2u32;
    let pe_len = t_kv + t_q - 1;
    let pe_vals: Vec<f32> = (0..(h * d_p * pe_len)).map(|i| (i as f32) * 0.125 - 1.0).collect();
    let blob = encode_f16_blob(&pe_vals);
    let ws = OffsetWeights { offsets: vec![(0, 0)] };
    let mut b = Builder::new(&ws);
    let scores = b.input(Shape::new(h, t_q, t_kv));
    let q_pos = b.input(Shape::new(h * d_p, 1, t_q));
    let out = b.rel_pos_skew(scores, q_pos, 0);
    let plan = b.finish(&[out]).expect("builds");
    assert_no_aliasing(&plan);

    let sc_vals: Vec<f32> = (0..(h * t_q * t_kv)).map(|i| (i as f32) * 0.25).collect();
    let qp_vals: Vec<f32> = (0..(h * d_p * t_q)).map(|i| (i as f32) * 0.5 - 2.0).collect();
    let got = reference::run_multi(&plan, &blob, &[&sc_vals, &qp_vals]).expect("runs");
    for head in 0..h as usize {
        for q in 0..t_q as usize {
            for k in 0..t_kv as usize {
                let p_idx = (t_q as usize - 1 - q) + k;
                let mut dot = 0.0f32;
                for d in 0..d_p as usize {
                    let qp = qp_vals[(head * d_p as usize + d) * t_q as usize + q];
                    let pe = pe_vals[(head * d_p as usize + d) * pe_len as usize + p_idx];
                    dot += qp * pe;
                }
                let idx = (head * t_q as usize + q) * t_kv as usize + k;
                let want = sc_vals[idx] + dot;
                assert!(
                    (got[0][idx] - want).abs() < 0.05,
                    "idx={idx}: got={}, want={want}",
                    got[0][idx]
                );
            }
        }
    }
}

#[test]
fn causal_cum_avg_matches_formula_across_chunks() {
    let src = Shapes::new(0);
    let mut b = Builder::new(&src);
    let x = b.input(Shape::new(2, 1, 4));
    let cavg = b.input(Shape::new(2, 1, 1));
    let clen = b.input(Shape::new(2, 1, 1));
    let out = b.causal_cum_avg(x, cavg, clen);
    let plan = b.finish(&[out]).expect("builds");
    assert_no_aliasing(&plan);

    // Cold start (len = 0)
    let x0 = [1.0f32, 3.0, 5.0, 7.0, 2.0, 4.0, 6.0, 8.0];
    let avg0 = [0.0f32, 0.0];
    let len0 = encode_cached_len(0);
    let got0 = reference::run_multi(&plan, &[], &[&x0, &avg0, &len0]).expect("runs");
    let want0 = [1.0f32, 2.0, 3.0, 4.0, 2.0, 3.0, 4.0, 5.0];
    for (g, w) in got0[0].iter().zip(&want0) {
        assert!((g - w).abs() < 1e-3, "cold: got={g}, want={w}");
    }

    // Large cached_len > 2048 (tests two-lane fp16 exactness)
    let prev_len = 5000u32;
    let avg1 = [2.0f32, -1.0];
    let len1 = encode_cached_len(prev_len);
    let x1 = [10.0f32, 10.0, 10.0, 10.0, 3.0, 3.0, 3.0, 3.0];
    let got1 = reference::run_multi(&plan, &[], &[&x1, &avg1, &len1]).expect("runs");
    for c in 0..2 {
        let mut run = avg1[c] * (prev_len as f32);
        for t in 0..4 {
            run += x1[c * 4 + t];
            let want = run / ((prev_len + t as u32 + 1) as f32);
            let g = got1[0][c * 4 + t];
            assert!((g - want).abs() < 5e-3, "c={c} t={t}: got={g}, want={want}");
        }
    }
}

#[test]
fn simple_downsample_and_upsample_match_formulas() {
    let c = 4u32;
    let factor = 2u32;
    let query = [0.5f32, -0.5, 0.25, 0.75];
    let bias = [0.1f32, 0.2, 0.3, 0.4, -0.1, -0.2, -0.3, -0.4];
    let mut raw = Vec::new();
    raw.extend_from_slice(&query);
    raw.extend_from_slice(&bias);
    let blob = encode_f16_blob(&raw);
    let ws = OffsetWeights { offsets: vec![(0, 0), (1, c)] };

    let mut b = Builder::new(&ws);
    let x = b.input(Shape::new(c, 1, 4));
    let ds = b.simple_downsample(x, 0, factor);
    let us = b.simple_upsample(ds, 1, factor);
    let plan = b.finish(&[ds, us]).expect("builds");
    assert_no_aliasing(&plan);

    let xv: Vec<f32> = (0..16).map(|i| (i as f32) * 0.25 - 1.5).collect();
    let got = reference::run_multi(&plan, &blob, &[&xv]).expect("runs");
    // Hand-verify downsampled frame 0 and 1
    let mut want_ds = vec![0.0f32; (c * 2) as usize];
    for to in 0..2usize {
        let mut s = [0.0f32; 2];
        for r in 0..2usize {
            for ch in 0..c as usize {
                s[r] += xv[ch * 4 + to * 2 + r] * query[ch];
            }
        }
        let peak = s[0].max(s[1]);
        let e0 = (s[0] - peak).exp();
        let e1 = (s[1] - peak).exp();
        let w0 = e0 / (e0 + e1);
        let w1 = e1 / (e0 + e1);
        for ch in 0..c as usize {
            want_ds[ch * 2 + to] = w0 * xv[ch * 4 + to * 2] + w1 * xv[ch * 4 + to * 2 + 1];
        }
    }
    for (g, w) in got[0].iter().zip(&want_ds) {
        assert!((g - w).abs() < 1e-2, "ds: got={g}, want={w}");
    }
    for ch in 0..c as usize {
        for to in 0..4usize {
            let want = want_ds[ch * 2 + to / 2] + bias[(to % 2) * c as usize + ch];
            let g = got[1][ch * 4 + to];
            assert!((g - want).abs() < 1e-2, "us ch={ch} to={to}: got={g}, want={want}");
        }
    }
}

#[test]
fn transpose_hw_slice_positions_and_concat_w_match_formulas() {
    let src = Shapes::new(0);
    let mut b = Builder::new(&src);
    let a = b.input(Shape::new(2, 2, 3));
    let t = b.transpose_hw(a);
    let left = b.input(Shape::new(2, 1, 2));
    let right = b.input(Shape::new(2, 1, 3));
    let joined = b.concat_w(left, right);
    let tail = b.slice_positions(joined, 2, 3);
    let plan = b.finish(&[t, joined, tail]).expect("builds");
    assert_no_aliasing(&plan);

    let av: Vec<f32> = (0..12).map(|i| i as f32).collect();
    let lv = [10.0f32, 11.0, 20.0, 21.0];
    let rv = [12.0f32, 13.0, 14.0, 22.0, 23.0, 24.0];
    let got = reference::run_multi(&plan, &[], &[&av, &lv, &rv]).expect("runs");
    assert_eq!(got[0], vec![0.0, 3.0, 1.0, 4.0, 2.0, 5.0, 6.0, 9.0, 7.0, 10.0, 8.0, 11.0]);
    assert_eq!(got[1], vec![10.0, 11.0, 12.0, 13.0, 14.0, 20.0, 21.0, 22.0, 23.0, 24.0]);
    assert_eq!(got[2], vec![12.0, 13.0, 14.0, 22.0, 23.0, 24.0]);
}

#[test]
fn encoder_plan_builds_validates_all_525_tensors_and_schedules_soundly() {
    let stub = Shapes::new(ENCODER_TENSORS);
    let scalars = EncoderScalars::default();
    let plan = build(&stub, &scalars).expect("zipformer encoder plan builds");
    assert_eq!(plan.inputs.len(), 1 + TOTAL_LAYERS * 7);
    assert_eq!(plan.outputs.len(), 1 + TOTAL_LAYERS * 6);
    assert_eq!(plan.inputs[0].shape, Shape::new(1, CHUNK_FRAMES as u32, FEATURE_DIM as u32));
    assert_eq!(plan.outputs[0].shape, Shape::new(1, ENCODER_OUT_FRAMES, ENCODER_DIM as u32));
    assert_no_aliasing(&plan);
    let sched = schedule(&plan);
    assert_eq!(sched.causes.unknown, 0, "no unaudited op kinds");
    assert_eq!(sched.causes.unbounded, 0, "no unbounded writes");
    is_sound(&plan, &sched).expect("schedule is sound");
    let dispatches = plan.ops.iter().filter(|o| matches!(o, Op::Dispatch { .. })).count();
    assert!(dispatches < 900, "expected compact plan, got {dispatches} dispatches");
}

#[test]
fn encoder_builds_against_emitted_maml_and_matches_parity_fixture_if_present() {
    let maml_path = std::path::Path::new("/tmp/rewind-models/zipformer_encoder.maml");
    if !maml_path.is_file() {
        return;
    }
    let bytes = std::fs::read(maml_path).expect("read zipformer_encoder.maml");
    let weights = Weights::parse(&bytes, graph::ZIPFORMER_ENCODER).expect("parse maml");
    assert_eq!(weights.len(), ENCODER_TENSORS);
    let plan = build_from_weights(&weights).expect("build plan against real maml");
    assert_no_aliasing(&plan);
    assert_eq!(plan.outputs[0].shape, Shape::new(1, ENCODER_OUT_FRAMES, ENCODER_DIM as u32));

    // If the sherpa-onnx parity fixture exists, run multi-chunk parity directly here!
    let fix_path = std::path::Path::new("/tmp/rewind-models/zipformer_parity_chunks.bin");
    if !fix_path.is_file() {
        let mut state = EncoderState::new();
        let chunk = vec![0.0f32; CHUNK_FRAMES * FEATURE_DIM];
        let inputs = state.plan_inputs(&chunk);
        let outputs = reference::run_multi(&plan, weights.data(), &inputs).expect("chunk 0 runs");
        assert!(outputs[0].iter().all(|v| v.is_finite()));
        state.apply_outputs(&outputs).expect("apply outputs");
        return;
    }

    let raw = std::fs::read(fix_path).expect("read parity fixture");
    let total_chunks = u32::from_le_bytes(raw[0..4].try_into().unwrap()) as usize;
    let max_chunks = if cfg!(debug_assertions) && std::env::var_os("ZIPFORMER_PARITY_ALL").is_none()
    {
        total_chunks.min(2)
    } else {
        total_chunks
    };
    let chunk_elems = CHUNK_FRAMES * FEATURE_DIM;
    let out_elems = (ENCODER_OUT_FRAMES as usize) * ENCODER_DIM;
    let mut off = 4usize;
    let mut read_f32s = |n: usize| -> Vec<f32> {
        let slice = &raw[off..off + n * 4];
        off += n * 4;
        slice.chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect()
    };

    let mut dumped = Vec::new();
    let mut state = EncoderState::new();
    for c in 0..max_chunks {
        let chunk = read_f32s(chunk_elems);
        let want = read_f32s(out_elems);
        let inputs = state.plan_inputs(&chunk);
        let outputs = reference::run_multi(&plan, weights.data(), &inputs).expect("chunk runs");
        let got = &outputs[0];
        assert_eq!(got.len(), want.len());
        if std::env::var_os("ZIPFORMER_DUMP_OUT").is_some() {
            for &v in got {
                dumped.extend_from_slice(&v.to_le_bytes());
            }
        }

        let (mut dot, mut na, mut nb, mut max_abs, mut sum_abs) =
            (0.0f64, 0.0f64, 0.0f64, 0.0f64, 0.0f64);
        for (&g, &w) in got.iter().zip(&want) {
            let (gf, wf) = (g as f64, w as f64);
            dot += gf * wf;
            na += gf * gf;
            nb += wf * wf;
            let d = (gf - wf).abs();
            if d > max_abs {
                max_abs = d;
            }
            sum_abs += d;
        }
        let cos = dot / (na.sqrt() * nb.sqrt());
        let mean_abs = sum_abs / (got.len() as f64);
        eprintln!(
            "zipformer parity chunk {c}: cos={cos:.6} mean_abs={mean_abs:.5} max_abs={max_abs:.5}"
        );
        assert!(cos > 0.995, "chunk {c} cosine too low: {cos}");
        state.apply_outputs(&outputs).expect("apply outputs");
    }
    if let Ok(dump_path) = std::env::var("ZIPFORMER_DUMP_OUT") {
        std::fs::write(&dump_path, &dumped).expect("write dumped encoder_out");
    }
}
