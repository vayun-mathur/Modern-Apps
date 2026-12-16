use std::path::Path;

use super::{
    reflect_pad_right, SileroVad, CONTEXT_SAMPLES, DEFAULT_THRESHOLD, HIDDEN, INPUT_SAMPLES,
    PADDED_SAMPLES, STFT_BINS, STFT_FILTER_LEN, TENSORS, WINDOW_SAMPLES,
};
use crate::weights::{graph, Weights, DTYPE_F16};

fn f32_to_f16_bits(v: f32) -> u16 {
    let bits = v.to_bits();
    let sign = ((bits >> 16) & 0x8000) as u16;
    let exp = ((bits >> 23) & 0xff) as i32;
    let mant = bits & 0x7f_ffff;
    if exp == 0 {
        return sign;
    }
    let new_exp = exp - 127 + 15;
    if new_exp >= 31 {
        return sign | 0x7c00;
    }
    if new_exp <= 0 {
        return sign;
    }
    sign | ((new_exp as u16) << 10) | ((mant >> 13) as u16)
}

fn build_maml(graph_id: u32, tensors: &[(&[u32], &[f32])]) -> Vec<u8> {
    let header_bytes = 64usize;
    let table_bytes = tensors.len() * 32;
    let data_offset = header_bytes + table_bytes;
    let mut table = Vec::with_capacity(table_bytes);
    let mut data = Vec::new();
    for (dims, vals) in tensors {
        while !data.len().is_multiple_of(16) {
            data.push(0u8);
        }
        let offset = data.len() as u32;
        for &v in *vals {
            data.extend_from_slice(&f32_to_f16_bits(v).to_le_bytes());
        }
        let mut d4 = [0u32; 4];
        for (i, &d) in dims.iter().enumerate() {
            d4[i] = d;
        }
        table.extend_from_slice(&(dims.len() as u32).to_le_bytes());
        for d in d4 {
            table.extend_from_slice(&d.to_le_bytes());
        }
        table.extend_from_slice(&DTYPE_F16.to_le_bytes());
        table.extend_from_slice(&offset.to_le_bytes());
        table.extend_from_slice(&(vals.len() as u32).to_le_bytes());
    }
    let mut out = Vec::with_capacity(data_offset + data.len());
    out.extend_from_slice(b"MAML");
    out.extend_from_slice(&1u32.to_le_bytes());
    out.extend_from_slice(&graph_id.to_le_bytes());
    out.extend_from_slice(&(tensors.len() as u32).to_le_bytes());
    out.extend_from_slice(&[0u8; 32]);
    out.extend_from_slice(&(data_offset as u32).to_le_bytes());
    out.extend_from_slice(&(data.len() as u32).to_le_bytes());
    out.extend_from_slice(&0u64.to_le_bytes());
    out.extend_from_slice(&table);
    out.extend_from_slice(&data);
    out
}

fn synthetic_vad(head_bias: f32) -> SileroVad {
    let t0 = vec![0.0f32; 2 * STFT_BINS * STFT_FILTER_LEN];
    let t1 = vec![0.0f32; 128 * STFT_BINS * 3];
    let t2 = vec![0.0f32; 128];
    let t3 = vec![0.0f32; 64 * 128 * 3];
    let t4 = vec![0.0f32; 64];
    let t5 = vec![0.0f32; 64 * 64 * 3];
    let t6 = vec![0.0f32; 64];
    let t7 = vec![0.0f32; 128 * 64 * 3];
    let t8 = vec![0.0f32; 128];
    let t9 = vec![0.0f32; 4 * HIDDEN * HIDDEN];
    let t10 = vec![0.0f32; 4 * HIDDEN * HIDDEN];
    let t11 = vec![0.0f32; 4 * HIDDEN];
    let t12 = vec![0.0f32; 4 * HIDDEN];
    let t13 = vec![0.0f32; HIDDEN];
    let t14 = vec![head_bias];
    let specs: Vec<(&[u32], &[f32])> = vec![
        (&[2 * STFT_BINS as u32, 1, STFT_FILTER_LEN as u32], &t0),
        (&[128, STFT_BINS as u32, 3], &t1),
        (&[128], &t2),
        (&[64, 128, 3], &t3),
        (&[64], &t4),
        (&[64, 64, 3], &t5),
        (&[64], &t6),
        (&[128, 64, 3], &t7),
        (&[128], &t8),
        (&[4 * HIDDEN as u32, HIDDEN as u32], &t9),
        (&[4 * HIDDEN as u32, HIDDEN as u32], &t10),
        (&[4 * HIDDEN as u32], &t11),
        (&[4 * HIDDEN as u32], &t12),
        (&[1, HIDDEN as u32, 1], &t13),
        (&[1], &t14),
    ];
    assert_eq!(specs.len(), TENSORS);
    let blob = build_maml(graph::SILERO_VAD_V5, &specs);
    let weights = Weights::parse(&blob, graph::SILERO_VAD_V5).expect("parse synthetic vad");
    SileroVad::from_weights(&weights).expect("build synthetic vad")
}

#[test]
fn reflect_pad_right_matches_onnx_reflect_mode() {
    let mut input = [0.0f32; INPUT_SAMPLES];
    for (i, slot) in input.iter_mut().enumerate() {
        *slot = i as f32;
    }
    let mut out = [0.0f32; PADDED_SAMPLES];
    reflect_pad_right(&input, &mut out);
    assert_eq!(out[INPUT_SAMPLES - 1], 575.0);
    assert_eq!(out[INPUT_SAMPLES], 574.0);
    assert_eq!(out[INPUT_SAMPLES + 1], 573.0);
    assert_eq!(out[PADDED_SAMPLES - 1], 511.0);
}

#[test]
fn synthetic_zero_weights_yield_sigmoid_of_head_bias_and_reject_bad_len() {
    let mut vad = synthetic_vad(0.0);
    let p = vad.step_frame(&[0.0f32; WINDOW_SAMPLES]).expect("512-sample frame");
    assert!((p - 0.5).abs() < 1e-6, "expected 0.5, got {p}");
    assert!(vad.step_frame(&[0.0f32; 100]).is_err());

    let mut pos = synthetic_vad(2.0);
    let p_pos = pos.step_frame(&[0.0f32; WINDOW_SAMPLES]).expect("512-sample frame");
    let want = 1.0 / (1.0 + (-2.0f32).exp());
    assert!((p_pos - want).abs() < 1e-3, "got {p_pos}, want {want}");
    assert!(pos.is_speech(&[0.0f32; WINDOW_SAMPLES], DEFAULT_THRESHOLD).unwrap());
}

#[test]
fn rejects_wrong_graph_id_and_tensor_count() {
    let tiny = build_maml(graph::SILERO_VAD_V5, &[(&[1], &[0.0])]);
    let w = Weights::parse(&tiny, graph::SILERO_VAD_V5).expect("parses header");
    assert!(SileroVad::from_weights(&w).is_err());
    assert!(Weights::parse(&tiny, graph::ZIPFORMER_ENCODER).is_err());
}

/// Minimal 16-bit mono PCM WAV reader for host parity tests.
fn read_wav_f32(path: &Path) -> Vec<f32> {
    let bytes = std::fs::read(path).expect("read wav");
    assert_eq!(&bytes[0..4], b"RIFF");
    assert_eq!(&bytes[8..12], b"WAVE");
    let mut at = 12usize;
    while at + 8 <= bytes.len() {
        let tag = &bytes[at..at + 4];
        let size = u32::from_le_bytes(bytes[at + 4..at + 8].try_into().unwrap()) as usize;
        at += 8;
        if tag == b"data" {
            let pcm_bytes = &bytes[at..at + size];
            return pcm_bytes
                .chunks_exact(2)
                .map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0)
                .collect();
        }
        at += size + (size & 1);
    }
    panic!("WAV missing data chunk");
}

#[test]
fn real_maml_matches_sherpa_onnx_on_test_0_wav() {
    let maml_path = Path::new("/tmp/rewind-models/silero_vad_v5.maml");
    let wav_path = Path::new("/tmp/rewind-models/test_0.wav");
    if !maml_path.is_file() || !wav_path.is_file() {
        return;
    }
    let bytes = std::fs::read(maml_path).expect("read silero_vad_v5.maml");
    let weights = Weights::parse(&bytes, graph::SILERO_VAD_V5).expect("parse silero_vad_v5.maml");
    let mut vad = SileroVad::from_weights(&weights).expect("build silero vad");
    let pcm = read_wav_f32(wav_path);

    // 1. Sherpa-onnx 576-sample sliding framing (`pcm[k*512 .. k*512+576]`).
    let mut probs_sherpa = Vec::new();
    let mut start = 0usize;
    while start + INPUT_SAMPLES <= pcm.len() {
        let win: &[f32; INPUT_SAMPLES] =
            pcm[start..start + INPUT_SAMPLES].try_into().expect("576 samples");
        probs_sherpa.push(vad.step_window_576(win));
        start += WINDOW_SAMPLES;
    }
    assert_eq!(probs_sherpa.len(), 206);
    assert_eq!(probs_sherpa.iter().filter(|&&p| p >= 0.5).count(), 180);

    // Pinned fp32 ONNX / sherpa-onnx anchor probabilities across the 6.625 s clip.
    let sherpa_anchors: &[(usize, f32)] = &[
        (0, 0.015585),
        (10, 0.001818),
        (11, 0.003728),
        (12, 0.559547),
        (13, 0.961932),
        (18, 0.455368),
        (19, 0.898232),
        (50, 0.998523),
        (100, 0.982619),
        (150, 0.932318),
        (192, 0.982894),
        (193, 0.305633),
        (194, 0.124300),
        (205, 0.003762),
    ];
    for &(idx, want) in sherpa_anchors {
        let got = probs_sherpa[idx];
        assert!(
            (got - want).abs() < 1e-3,
            "sherpa framing window {idx}: got {got:.6}, want {want:.6}"
        );
    }

    // 2. Streaming 512-sample framing (`step_frame` with zero-initialised 64-sample context).
    vad.reset();
    assert_eq!(vad.hidden_state(), &[0.0; HIDDEN]);
    assert_eq!(vad.cell_state(), &[0.0; HIDDEN]);
    let mut probs_stream = Vec::new();
    for chunk in pcm.chunks_exact(WINDOW_SAMPLES) {
        probs_stream.push(vad.step_frame(chunk).expect("step 512"));
    }
    assert_eq!(probs_stream.len(), 207);
    assert_eq!(probs_stream.iter().filter(|&&p| p >= 0.5).count(), 180);

    let stream_anchors: &[(usize, f32)] = &[
        (0, 0.015548),
        (12, 0.153698),
        (13, 0.946036),
        (18, 0.814135),
        (50, 0.999685),
        (192, 0.988815),
        (193, 0.416781),
        (205, 0.004408),
    ];
    for &(idx, want) in stream_anchors {
        let got = probs_stream[idx];
        assert!(
            (got - want).abs() < 1e-3,
            "stream framing window {idx}: got {got:.6}, want {want:.6}"
        );
    }

    // Reset reproduces window 0 identically.
    let first = probs_stream[0];
    vad.reset();
    let again = vad.step_frame(&pcm[..WINDOW_SAMPLES]).expect("re-step 0");
    assert_eq!(first, again);
    assert_eq!(CONTEXT_SAMPLES, 64);
}
