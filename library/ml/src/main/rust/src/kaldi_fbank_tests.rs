use super::*;

fn sine_wave(count: usize, hz: f64, amplitude: f32) -> Vec<f32> {
    (0..count)
        .map(|i| {
            let phase = std::f64::consts::TAU * hz * i as f64 / SAMPLE_RATE as f64;
            amplitude * (phase.sin() as f32)
        })
        .collect()
}

fn hashed_noise(count: usize) -> Vec<f32> {
    (0..count)
        .map(|i| {
            let mut h = (i as u32).wrapping_mul(73_856_093);
            h ^= h >> 13;
            h = h.wrapping_mul(1_274_126_177);
            h ^= h >> 16;
            ((h & 0xFFFF) as i32 - 32768) as f32 / 32768.0
        })
        .collect()
}

#[test]
fn povey_window_is_symmetric_with_zero_endpoints_and_unit_peak() {
    let w = povey_window(WINDOW_SAMPLES);
    assert_eq!(w.len(), WINDOW_SAMPLES);
    assert_eq!(w[0], 0.0);
    assert_eq!(w[WINDOW_SAMPLES - 1], 0.0);
    let mid = w[WINDOW_SAMPLES / 2];
    assert!((mid - 1.0).abs() < 1e-4, "mid={mid}");
    for i in 0..WINDOW_SAMPLES / 2 {
        let diff = (w[i] - w[WINDOW_SAMPLES - 1 - i]).abs();
        assert!(diff < 1e-6, "asymmetry at {i}: {} vs {}", w[i], w[WINDOW_SAMPLES - 1 - i]);
    }
    // At quarter window, Hann is ~0.5 and Povey is ~0.5^0.85 ≈ 0.5548.
    let q = w[WINDOW_SAMPLES / 4];
    let want_q = 0.5f32.powf(0.85);
    assert!((q - want_q).abs() < 1e-2, "quarter tap {q} vs {want_q}");
}

#[test]
fn mel_filterbank_covers_20_to_7600_hz_with_80_non_empty_bins() {
    let filters = mel_filterbank(&ZIPFORMER_FBANK).expect("builds");
    assert_eq!(filters.len(), NUM_MEL_BINS);
    for (idx, f) in filters.iter().enumerate() {
        assert!(!f.weights.is_empty(), "mel bin {idx} is empty");
        assert!(f.weights.iter().all(|&w| (0.0..=1.0001).contains(&w)));
        assert!(f.first_bin + f.weights.len() <= FFT_SIZE / 2);
    }
    // Bin 0 starts at 31.25 Hz (bin 1) because low_freq = 20 Hz > 0 Hz.
    assert_eq!(filters[0].first_bin, 1);
    // Last bin stops below 7600 Hz (7600 / 31.25 = 243.2 -> bin 243).
    let last = filters.last().expect("last filter");
    assert!(last.first_bin + last.weights.len() <= 245);
}

#[test]
fn snip_edges_false_frame_counts_match_kaldi_and_sherpa_chunk_steps() {
    let cfg = ZIPFORMER_FBANK;
    assert_eq!(num_frames(0, &cfg, false), 0);
    assert_eq!(num_frames(0, &cfg, true), 0);
    // Frame 0 ends at sample 280 (-120..280); before 280 online emits 0 frames.
    assert_eq!(num_frames(279, &cfg, false), 0);
    assert_eq!(num_frames(280, &cfg, false), 1);
    assert_eq!(num_frames(439, &cfg, false), 1);
    assert_eq!(num_frames(440, &cfg, false), 2);
    // With flush=true: (N + 80) / 160.
    assert_eq!(num_frames(80, &cfg, true), 1);
    assert_eq!(num_frames(79, &cfg, true), 0);
    assert_eq!(num_frames(16_000, &cfg, true), 100);

    // Pinned sherpa-onnx step counts on test_0.wav (106,000 samples) + tail pads.
    for (tail_samples, want_frames, want_chunks) in [
        (0usize, 663usize, 20usize),
        (5_120, 695, 21),
        (DEFAULT_TAIL_PAD_SAMPLES, 729, 22),
        (16_000, 763, 23),
    ] {
        let frames = num_frames(106_000 + tail_samples, &cfg, true);
        assert_eq!(frames, want_frames, "tail={tail_samples}");
        let chunks = (frames - CHUNK_FRAMES) / CHUNK_HOP + 1;
        assert_eq!(chunks, want_chunks, "tail={tail_samples}");
    }
}

#[test]
fn streaming_chunks_are_bit_identical_to_one_shot_extraction() {
    let wave = hashed_noise(5_003);
    let mut batch_fe = KaldiFbank::zipformer().expect("builds");
    let mut batch_out = Vec::new();
    let batch_frames = batch_fe.extract(&wave, &mut batch_out);
    assert_eq!(batch_frames, num_frames(wave.len(), &ZIPFORMER_FBANK, true));

    for step in [1usize, 73, 160, 400, 1024] {
        let mut fe = KaldiFbank::zipformer().expect("builds");
        for piece in wave.chunks(step) {
            fe.accept_waveform(piece);
        }
        fe.input_finished();
        let mut stream_out = Vec::new();
        let stream_frames = fe.drain_frames(&mut stream_out);
        assert_eq!(stream_frames, batch_frames, "step={step}");
        assert_eq!(stream_out, batch_out, "streaming diverged from batch at step={step}");
    }
}

#[test]
fn chunk_queue_emits_39_frame_chunks_with_32_frame_hop_and_tail_flush() {
    let wave = hashed_noise(16_000); // 1.0 s -> 100 frames without tail pad
    let mut fe = KaldiFbank::zipformer().expect("builds");
    fe.accept_waveform(&wave);
    fe.finish_with_tail_pad(DEFAULT_TAIL_PAD_SAMPLES);
    // 16000 + 10560 = 26560 samples -> (26560 + 80) / 160 = 166 frames.
    // Chunks: 0..39, 32..71, 64..103, 96..135, 128..167 (167 > 166 -> 4 chunks).
    assert_eq!(fe.total_frames_emitted(), 166);
    assert_eq!(fe.chunks_ready(), 4);

    let mut all_frames = Vec::new();
    let mut batch = KaldiFbank::zipformer().expect("builds");
    let mut padded = wave.clone();
    padded.resize(wave.len() + DEFAULT_TAIL_PAD_SAMPLES, 0.0);
    batch.extract(&padded, &mut all_frames);

    let mut chunk = Vec::new();
    for c in 0..4 {
        assert!(fe.pop_chunk(&mut chunk));
        assert_eq!(chunk.len(), CHUNK_FRAMES * NUM_MEL_BINS);
        let start = c * CHUNK_HOP * NUM_MEL_BINS;
        assert_eq!(&chunk[..], &all_frames[start..start + CHUNK_FRAMES * NUM_MEL_BINS]);
    }
    assert!(!fe.pop_chunk(&mut chunk));
    assert_eq!(fe.chunks_ready(), 0);
}

#[test]
fn silence_and_dc_offset_sit_at_epsilon_log_floor() {
    let mut fe = KaldiFbank::zipformer().expect("builds");
    let floor = f32::EPSILON.ln();

    let mut out = Vec::new();
    let frames = fe.extract(&vec![0.0f32; 3_200], &mut out);
    assert_eq!(frames, 20);
    assert!(out.iter().all(|&v| v == floor));

    // Constant DC signal must be removed by `remove_dc_offset = true`.
    out.clear();
    fe.extract(&vec![0.42f32; 3_200], &mut out);
    for &v in &out {
        assert!((v - floor).abs() < 1e-4, "DC leaked into mel bin: {v} vs {floor}");
    }
}

#[test]
fn pure_tones_peak_at_expected_mel_channels() {
    let mut fe = KaldiFbank::zipformer().expect("builds");
    let mel_low = mel_scale(LOW_FREQ);
    let mel_high = mel_scale(SAMPLE_RATE as f32 * 0.5 + HIGH_FREQ);
    let mel_delta = (mel_high - mel_low) / (NUM_MEL_BINS + 1) as f32;

    for hz in [440.0f32, 1_500.0, 4_000.0] {
        let mut out = Vec::new();
        fe.extract(&sine_wave(4_800, hz as f64, 0.5), &mut out);
        let frame = &out[10 * NUM_MEL_BINS..11 * NUM_MEL_BINS];
        let peak = frame
            .iter()
            .enumerate()
            .max_by(|a, b| a.1.total_cmp(b.1))
            .map(|(i, _)| i)
            .expect("non-empty frame");
        let expected = ((mel_scale(hz) - mel_low) / mel_delta - 1.0).round() as usize;
        assert!(
            peak.abs_diff(expected) <= 1,
            "{hz} Hz peaked at mel bin {peak}, expected ~{expected}"
        );
    }
}

#[test]
fn short_utterance_with_heavy_reflection_produces_finite_frames() {
    let mut fe = KaldiFbank::zipformer().expect("builds");
    let mut out = Vec::new();
    let frames = fe.extract(&[0.1f32; 100], &mut out);
    assert_eq!(frames, 1);
    assert_eq!(out.len(), NUM_MEL_BINS);
    assert!(out.iter().all(|v| v.is_finite()));
}

#[test]
fn hashed_noise_matches_pinned_sherpa_onnx_kaldi_fbank_frames() {
    // Reference values extracted from sherpa-onnx 2.0.4 (`OnlineStream.get_frames`) on the exact
    // same `hashed_noise(4800)` signal: frame 0 checks left-edge reflection, frame 15 interior,
    // and frame 29 right-edge reflection across both ends of the 20..7600 Hz mel bank.
    let mut fe = KaldiFbank::zipformer().expect("builds");
    let mut out = Vec::new();
    let frames = fe.extract(&hashed_noise(4_800), &mut out);
    assert_eq!(frames, 30);

    let checks: [(usize, [f32; 8], [f32; 8]); 3] = [
        (
            0,
            [-3.806193, -1.700489, -1.116684, -1.602781, -2.045075, -2.755433, -5.591432, -3.72612],
            [6.93887, 6.984987, 7.756434, 7.856394, 6.660546, 7.17431, 6.697118, 7.646681],
        ),
        (
            15,
            [-5.855107, -4.454843, -4.01741, -3.449337, -1.683225, -0.723275, -0.938919, -2.940833],
            [6.680789, 6.901705, 7.11192, 7.317936, 7.083593, 6.972962, 6.729327, 6.456197],
        ),
        (
            29,
            [-3.012757, -3.158482, -4.356026, -4.701787, -2.98968, -1.62954, -0.120596, -0.095285],
            [7.067672, 6.30655, 7.671496, 7.535647, 7.522448, 7.44015, 7.0998, 8.010649],
        ),
    ];

    let mut worst = 0.0f32;
    for (frame_idx, low_ref, high_ref) in checks {
        let frame = &out[frame_idx * NUM_MEL_BINS..(frame_idx + 1) * NUM_MEL_BINS];
        for (i, &want) in low_ref.iter().enumerate() {
            worst = worst.max((frame[i] - want).abs());
        }
        for (i, &want) in high_ref.iter().enumerate() {
            worst = worst.max((frame[72 + i] - want).abs());
        }
    }
    assert!(worst < 1e-4, "worst deviation vs sherpa-onnx kaldi-native-fbank is {worst}");
}

#[test]
fn invalid_configs_are_rejected() {
    let mut bad_fft = ZIPFORMER_FBANK;
    bad_fft.fft_size = 300;
    assert!(KaldiFbank::new(bad_fft).is_err());

    let mut bad_preemph = ZIPFORMER_FBANK;
    bad_preemph.preemph_coeff = 1.5;
    assert!(KaldiFbank::new(bad_preemph).is_err());

    let mut bad_band = ZIPFORMER_FBANK;
    bad_band.low_freq = 7800.0;
    assert!(KaldiFbank::new(bad_band).is_err());
}
