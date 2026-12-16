use std::path::Path;

use super::*;
use crate::kaldi_fbank::{KaldiFbank, DEFAULT_TAIL_PAD_SAMPLES};
use crate::nets::reference;
use crate::nets::zipformer::{build_from_weights, EncoderState};
use crate::weights::{graph, write_mixed, Fixture, Weights};

fn synthetic_tokens_text() -> String {
    let mut s = String::from("<blk> 0\n<sos/eos> 1\n<unk> 2\n");
    for i in 3..VOCAB_SIZE {
        s.push_str(&format!("\u{2581}T{i} {i}\n"));
    }
    s.push_str("#0 500\n#1 501\n");
    s
}

fn synthetic_decoder_weights() -> Weights {
    // Set embedding[i][c] = (i as f32) * 0.01 + (c as f32) * 0.001 (bounded in fp16)
    let mut emb = vec![0.0f32; VOCAB_SIZE * JOINER_DIM];
    for id in 0..VOCAB_SIZE {
        for c in 0..JOINER_DIM {
            emb[id * JOINER_DIM + c] = if id == 0 { 0.0 } else { ((id % 7) as f32) * 0.125 };
        }
    }
    // Identity-like grouped conv: for each oc, local channel `oc % 4` at k=0 gets +0.5, k=1 gets +1.0.
    let mut conv_w = vec![0.0f32; JOINER_DIM * DECODER_GROUP_CH * CONTEXT_SIZE];
    for oc in 0..JOINER_DIM {
        let local = oc % DECODER_GROUP_CH;
        let base = (oc * DECODER_GROUP_CH + local) * CONTEXT_SIZE;
        conv_w[base] = 0.5;
        conv_w[base + 1] = 1.0;
    }
    let conv_b = vec![0.0f32; JOINER_DIM];
    // Identity projection + small constant bias.
    let mut proj_w = vec![0.0f32; JOINER_DIM * JOINER_DIM];
    for i in 0..JOINER_DIM {
        proj_w[i * JOINER_DIM + i] = 1.0;
    }
    let proj_b = vec![0.25f32; JOINER_DIM];

    let blob = write_mixed(
        graph::ZIPFORMER_DECODER,
        &[
            Fixture::F16(vec![VOCAB_SIZE as u32, JOINER_DIM as u32], emb),
            Fixture::F16(
                vec![JOINER_DIM as u32, DECODER_GROUP_CH as u32, 1, CONTEXT_SIZE as u32],
                conv_w,
            ),
            Fixture::F16(vec![JOINER_DIM as u32], conv_b),
            Fixture::F16(vec![JOINER_DIM as u32, JOINER_DIM as u32, 1, 1], proj_w),
            Fixture::F16(vec![JOINER_DIM as u32], proj_b),
        ],
    );
    Weights::parse(&blob, graph::ZIPFORMER_DECODER).expect("parses decoder")
}

fn synthetic_joiner_weights(bias: Vec<f32>) -> Weights {
    let mut w = vec![0i8; VOCAB_SIZE * JOINER_DIM];
    // Row 3 reads channel 0 with +10, row 4 reads channel 1 with +10.
    w[3 * JOINER_DIM] = 10;
    w[4 * JOINER_DIM + 1] = 10;
    let scales = vec![0.5f32; VOCAB_SIZE];
    let blob = write_mixed(
        graph::ZIPFORMER_JOINER,
        &[
            Fixture::I8(vec![VOCAB_SIZE as u32, JOINER_DIM as u32, 1, 1], w),
            Fixture::F16(vec![VOCAB_SIZE as u32], scales),
            Fixture::F16(vec![VOCAB_SIZE as u32], bias),
        ],
    );
    Weights::parse(&blob, graph::ZIPFORMER_JOINER).expect("parses joiner")
}

fn load_wav_mono_f32(path: &Path) -> Result<(u32, Vec<f32>), String> {
    let bytes = std::fs::read(path).map_err(|e| format!("read {}: {e}", path.display()))?;
    if bytes.len() < 44 || &bytes[0..4] != b"RIFF" || &bytes[8..12] != b"WAVE" {
        return Err("not a RIFF WAVE file".into());
    }
    let mut off = 12usize;
    let mut sample_rate = 0u32;
    let mut channels = 0u16;
    let mut bits_per_sample = 0u16;
    let mut pcm: Option<&[u8]> = None;
    while off + 8 <= bytes.len() {
        let id = &bytes[off..off + 4];
        let size = u32::from_le_bytes(bytes[off + 4..off + 8].try_into().unwrap()) as usize;
        let body = &bytes[off + 8..(off + 8 + size).min(bytes.len())];
        if id == b"fmt " && body.len() >= 16 {
            channels = u16::from_le_bytes([body[2], body[3]]);
            sample_rate = u32::from_le_bytes([body[4], body[5], body[6], body[7]]);
            bits_per_sample = u16::from_le_bytes([body[14], body[15]]);
        } else if id == b"data" {
            pcm = Some(body);
            break;
        }
        off += 8 + size + (size & 1);
    }
    if channels != 1 || bits_per_sample != 16 {
        return Err(format!("expected mono PCM16, got ch={channels} bits={bits_per_sample}"));
    }
    let raw = pcm.ok_or("missing WAV data chunk")?;
    let samples =
        raw.chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect();
    Ok((sample_rate, samples))
}

#[test]
fn token_table_parses_validates_bounds_and_renders_sentencepiece() {
    let table = TokenTable::parse(&synthetic_tokens_text()).expect("parses");
    assert_eq!(table.len(), 502);
    assert_eq!(table.vocab_size(), VOCAB_SIZE);
    assert_eq!(table.disambig_tokens(), vec![(500, "#0"), (501, "#1")]);
    assert_eq!(table.render_piece(3).expect("valid"), " T3");
    assert!(table.render_piece(500).is_err(), "disambig id must be rejected");
    let text = table.decode_ids(&[BLANK_ID, 3, BLANK_ID, 4]).expect("decodes");
    assert_eq!(text, "T3 T4");
}

#[test]
fn decoder_and_joiner_match_exact_formulas_and_check_bounds() {
    let dec = ZipformerDecoder::from_weights(&synthetic_decoder_weights()).expect("loads");
    // Context [0, 0] -> emb0=0, emb1=0 -> conv=0 -> relu=0 -> proj_bias=0.25.
    let d0 = dec.forward([0, 0]).expect("runs");
    assert!(d0.iter().all(|&v| (v - 0.25).abs() < 1e-5));
    // Context [1, 2] -> emb0=0.125, emb1=0.25 -> conv=0.5*0.125 + 1.0*0.25 = 0.3125 -> +0.25 = 0.5625.
    let d12 = dec.forward([1, 2]).expect("runs");
    assert!(d12.iter().all(|&v| (v - 0.5625).abs() < 1e-4));
    // Out-of-vocab context must error.
    assert!(dec.forward([0, VOCAB_SIZE as u32]).is_err());

    let mut bias = vec![-1.0f32; VOCAB_SIZE];
    bias[BLANK_ID as usize] = 0.0;
    let join = ZipformerJoiner::from_weights(&synthetic_joiner_weights(bias)).expect("loads");
    let mut enc = vec![0.0f32; ENCODER_DIM];
    enc[0] = 2.0; // tanh(2.25) * (10 * 0.5) - 1.0 ≈ 3.89 -> token 3 wins
    let logits = join.forward(&enc, &d0).expect("runs");
    assert_eq!(argmax(&logits), 3);
    let want3 = (2.0f32 + 0.25).tanh() * 5.0 - 1.0;
    assert!((logits[3] - want3).abs() < 1e-4, "got {} want {want3}", logits[3]);
}

#[test]
fn greedy_search_enforces_max_one_symbol_per_frame_and_updates_context() {
    let dec = ZipformerDecoder::from_weights(&synthetic_decoder_weights()).expect("loads");
    let mut bias = vec![-1.0f32; VOCAB_SIZE];
    bias[BLANK_ID as usize] = 3.5;
    let join = ZipformerJoiner::from_weights(&synthetic_joiner_weights(bias)).expect("loads");
    let tokens = TokenTable::parse(&synthetic_tokens_text()).expect("parses");

    let mut search = GreedySearch::new(&dec, 0.0).expect("init");
    assert_eq!(search.hyp(), &[0, 0]);

    // 4 frames: blank, token 3, blank, token 4.
    let mut enc = vec![0.0f32; 4 * ENCODER_DIM];
    enc[ENCODER_DIM] = 3.0; // frame 1 -> token 3
    enc[3 * ENCODER_DIM + 1] = 3.0; // frame 3 -> token 4

    let emitted = search.decode_chunk(&enc, &dec, &join).expect("decodes");
    assert_eq!(emitted, vec![3, 4]);
    assert_eq!(search.emitted_ids(), &[3, 4]);
    assert_eq!(search.hyp(), &[0, 0, 3, 4]);
    assert_eq!(search.frame_offset(), 4);
    assert_eq!(search.num_trailing_blanks(), 0);
    assert_eq!(search.timestamps().len(), 2);
    assert!((search.timestamps()[0] - 0.04).abs() < 1e-6);
    assert!((search.timestamps()[1] - 0.12).abs() < 1e-6);
    assert_eq!(search.text(&tokens).expect("text"), "T3 T4");

    // Trailing blank increments counter without changing cached decoder_out.
    let before = search.decoder_out().to_vec();
    let emitted2 = search.decode_chunk(&vec![0.0f32; ENCODER_DIM], &dec, &join).expect("blank");
    assert!(emitted2.is_empty());
    assert_eq!(search.num_trailing_blanks(), 1);
    assert_eq!(search.decoder_out(), before.as_slice());

    // Reset clears hypothesis & timestamps and restores decoder([0, 0]).
    search.reset(&dec).expect("reset");
    assert!(search.emitted_ids().is_empty());
    assert_eq!(search.frame_offset(), 0);
    assert_eq!(search.num_trailing_blanks(), 0);
}

#[test]
fn real_maml_decoder_joiner_and_tokens_load_and_respect_blank_penalty() {
    let dir = Path::new("/tmp/rewind-models");
    let dec_path = dir.join("zipformer_decoder.maml");
    let join_path = dir.join("zipformer_joiner.maml");
    let tok_path = dir.join("tokens.txt");
    if !dec_path.is_file() || !join_path.is_file() || !tok_path.is_file() {
        return;
    }

    let tokens = TokenTable::from_file(&tok_path).expect("tokens");
    assert_eq!(tokens.len(), 502);
    assert_eq!(tokens.disambig_tokens(), vec![(500, "#0"), (501, "#1")]);

    let dec_bytes = std::fs::read(&dec_path).expect("read decoder maml");
    let dec_w = Weights::parse(&dec_bytes, graph::ZIPFORMER_DECODER).expect("parse decoder");
    let dec = ZipformerDecoder::from_weights(&dec_w).expect("load decoder");

    let join_bytes = std::fs::read(&join_path).expect("read joiner maml");
    let join_w = Weights::parse(&join_bytes, graph::ZIPFORMER_JOINER).expect("parse joiner");
    let join = ZipformerJoiner::from_weights(&join_w).expect("load joiner");

    let d0 = dec.forward([BLANK_ID, BLANK_ID]).expect("dec([0, 0])");
    assert!(d0.iter().all(|v| v.is_finite()));
    let want_d0 =
        [-0.050445, -0.200708, 0.246210, 0.090060, 0.100514, -0.079974, -0.021401, -0.065002];
    for (i, &w) in want_d0.iter().enumerate() {
        assert!((d0[i] - w).abs() < 5e-3, "dec([0,0])[{i}]={} want {w}", d0[i]);
    }

    let d_ae = dec.forward([266, 54]).expect("dec([266, 54])");
    let want_dae =
        [-0.639629, -2.797389, 2.028839, 2.003776, 1.257477, -0.641550, -0.235953, 0.126243];
    for (i, &w) in want_dae.iter().enumerate() {
        assert!((d_ae[i] - w).abs() < 1e-2, "dec([266,54])[{i}]={} want {w}", d_ae[i]);
    }

    let enc_ramp: Vec<f32> = (0..ENCODER_DIM).map(|i| -0.5 + (i as f32) / 511.0).collect();
    let l0 = join.forward(&enc_ramp, &d0).expect("join(ramp, d0)");
    let want_l0 =
        [3.785739, -16.47103, -16.475647, -7.619171, -4.257809, -3.58094, -7.772207, -4.036276];
    for (i, &w) in want_l0.iter().enumerate() {
        assert!((l0[i] - w).abs() < 2e-2, "join([0,0])[{i}]={} want {w}", l0[i]);
    }
    assert_eq!(argmax(&l0), 0);

    let l_ae = join.forward(&enc_ramp, &d_ae).expect("join(ramp, d_ae)");
    let want_lae =
        [7.732385, -9.131941, -9.089815, 6.063128, -5.568226, -4.486538, 3.281927, -6.52459];
    for (i, &w) in want_lae.iter().enumerate() {
        assert!((l_ae[i] - w).abs() < 2e-2, "join([266,54])[{i}]={} want {w}", l_ae[i]);
    }
    assert_eq!(argmax(&l_ae), 0);

    // Forced non-blank emission updates context cleanly on all 8 frames.
    let mut search = GreedySearch::new(&dec, 50.0).expect("search");
    let emitted = search.decode_chunk(&vec![0.0f32; 8 * ENCODER_DIM], &dec, &join).expect("decode");
    assert_eq!(emitted.len(), 8);
    assert!(emitted.iter().all(|&id| id != BLANK_ID && (id as usize) < VOCAB_SIZE));
    assert!(search.timestamps().windows(2).all(|w| w[1] > w[0]));
}

#[test]
fn token_table_rejects_malformed_inputs() {
    assert!(TokenTable::parse("<blk> 0\n<sos/eos> 1\n<unk> 2\n").is_err());
    let bad_id = synthetic_tokens_text().replace("#0 500", "#0 505");
    assert!(TokenTable::parse(&bad_id).is_err());
    let bad_blk = synthetic_tokens_text().replace("<blk> 0", "<blank> 0");
    assert!(TokenTable::parse(&bad_blk).is_err());
}

#[test]
fn end_to_end_test_0_wav_matches_sherpa_onnx_token_for_token() {
    let dir = Path::new("/tmp/rewind-models");
    let enc_path = dir.join("zipformer_encoder.maml");
    let dec_path = dir.join("zipformer_decoder.maml");
    let join_path = dir.join("zipformer_joiner.maml");
    let tok_path = dir.join("tokens.txt");
    let wav_path = dir.join("test_0.wav");
    if !enc_path.is_file()
        || !dec_path.is_file()
        || !join_path.is_file()
        || !tok_path.is_file()
        || !wav_path.is_file()
    {
        return;
    }
    // Full 22-chunk CPU reference encoder pass takes ~18s in --release; run automatically in
    // release builds or when ZIPFORMER_E2E=1 is set.
    if cfg!(debug_assertions) && std::env::var_os("ZIPFORMER_E2E").is_none() {
        return;
    }

    let (sr, samples) = load_wav_mono_f32(&wav_path).expect("load test_0.wav");
    assert_eq!(sr, 16_000);

    let enc_bytes = std::fs::read(&enc_path).expect("read encoder");
    let enc_w = Weights::parse(&enc_bytes, graph::ZIPFORMER_ENCODER).expect("parse encoder");
    let enc_plan = build_from_weights(&enc_w).expect("build encoder plan");

    let dec_bytes = std::fs::read(&dec_path).expect("read decoder");
    let dec_w = Weights::parse(&dec_bytes, graph::ZIPFORMER_DECODER).expect("parse decoder");
    let dec = ZipformerDecoder::from_weights(&dec_w).expect("load decoder");

    let join_bytes = std::fs::read(&join_path).expect("read joiner");
    let join_w = Weights::parse(&join_bytes, graph::ZIPFORMER_JOINER).expect("parse joiner");
    let join = ZipformerJoiner::from_weights(&join_w).expect("load joiner");
    let tokens = TokenTable::from_file(&tok_path).expect("load tokens");

    let mut fe = KaldiFbank::zipformer().expect("fbank");
    fe.accept_waveform(&samples);
    fe.finish_with_tail_pad(DEFAULT_TAIL_PAD_SAMPLES);

    let mut enc_state = EncoderState::new();
    let mut search = GreedySearch::new(&dec, 0.0).expect("search");
    let mut chunk = Vec::new();
    let mut steps = 0usize;
    while fe.pop_chunk(&mut chunk) {
        let inputs = enc_state.plan_inputs(&chunk);
        let outputs = reference::run_multi(&enc_plan, enc_w.data(), &inputs).expect("enc chunk");
        search.decode_chunk(&outputs[0], &dec, &join).expect("greedy chunk");
        enc_state.apply_outputs(&outputs).expect("apply caches");
        steps += 1;
    }

    let got_pieces: Vec<String> =
        search.emitted_ids().iter().map(|&id| tokens.render_piece(id).expect("piece")).collect();
    let got_text = search.text(&tokens).expect("text");

    // Exact 40/40 token-for-token and timestamp-for-timestamp parity against sherpa-onnx fbank +
    // encoder.int8.onnx + decoder.onnx + joiner.int8.onnx + Stage-D greedy search on test_0.wav.
    let want_ids: [u32; 40] = [
        266, 54, 36, 31, 385, 38, 20, 58, 4, 224, 58, 150, 129, 17, 21, 3, 148, 417, 176, 22, 26,
        7, 153, 4, 35, 371, 124, 12, 34, 371, 23, 83, 9, 4, 51, 89, 228, 25, 131, 3,
    ];
    let want_pieces = [
        " AFTER", " E", "AR", "LY", " NIGHT", "F", "A", "LL", " THE", " YE", "LL", "OW", " LA",
        "M", "P", "S", " WOULD", " LIGHT", " UP", " HE", "RE", " AND", " THERE", " THE", " S",
        "QUA", "LI", "D", " ", "QUA", "R", "TER", " OF", " THE", " B", "RA", "FF", "L", "EL", "S",
    ];
    let want_timestamps: [f32; 40] = [
        0.68, 1.00, 1.16, 1.20, 1.48, 1.72, 1.76, 1.92, 2.00, 2.16, 2.28, 2.36, 2.52, 2.64, 2.68,
        2.76, 2.92, 3.08, 3.40, 3.60, 3.72, 3.88, 4.12, 4.48, 4.64, 4.68, 4.84, 4.96, 5.16, 5.20,
        5.32, 5.36, 5.60, 5.72, 5.92, 5.96, 6.08, 6.24, 6.36, 6.60,
    ];
    let want_text = "AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP HERE AND THERE THE SQUALID QUARTER OF THE BRAFFLELS";

    assert_eq!(steps, 22);
    assert_eq!(search.emitted_ids(), &want_ids);
    assert_eq!(got_pieces, want_pieces);
    assert_eq!(search.timestamps().len(), want_timestamps.len());
    for (i, (&got_t, &want_t)) in search.timestamps().iter().zip(&want_timestamps).enumerate() {
        assert!((got_t - want_t).abs() < 1e-4, "ts[{i}] got={got_t} want={want_t}");
    }
    assert_eq!(got_text, want_text);
}

#[test]
fn incremental_pcm_chunking_tail_flush_and_reset_cycle() {
    let dec = ZipformerDecoder::from_weights(&synthetic_decoder_weights()).expect("loads");
    let mut bias = vec![-1.0f32; VOCAB_SIZE];
    bias[BLANK_ID as usize] = 3.5;
    let join = ZipformerJoiner::from_weights(&synthetic_joiner_weights(bias)).expect("loads");
    let tokens = TokenTable::parse(&synthetic_tokens_text()).expect("parses");

    let mut fe = KaldiFbank::zipformer().expect("fbank");
    let mut search = GreedySearch::new(&dec, 0.0).expect("search");
    let mut chunk = Vec::new();
    let mut chunks_seen = 0usize;

    // Stream 1.0 s of 16 kHz audio in 512-sample (32 ms) microphone frames.
    let pcm: Vec<f32> = (0..16_000)
        .map(|i| 0.25 * (2.0 * std::f32::consts::PI * 440.0 * i as f32 / 16_000.0).sin())
        .collect();
    for frame in pcm.chunks(512) {
        fe.accept_waveform(frame);
        while fe.pop_chunk(&mut chunk) {
            assert_eq!(chunk.len(), 39 * 80);
            let mut enc = vec![0.0f32; 8 * ENCODER_DIM];
            enc[chunks_seen % 2] = 3.0;
            let ids = search.decode_chunk(&enc, &dec, &join).expect("decode");
            assert_eq!(ids.len(), 1);
            chunks_seen += 1;
        }
    }
    assert!(chunks_seen >= 2, "1.0 s PCM should emit at least two 39-frame chunks");

    // Tail flush with 0.66 s zero padding drains final lookahead chunks.
    fe.finish_with_tail_pad(DEFAULT_TAIL_PAD_SAMPLES);
    let mut tail_chunks = 0usize;
    while fe.pop_chunk(&mut chunk) {
        assert_eq!(chunk.len(), 39 * 80);
        let mut enc = vec![0.0f32; 8 * ENCODER_DIM];
        enc[0] = 3.0;
        search.decode_chunk(&enc, &dec, &join).expect("tail decode");
        tail_chunks += 1;
    }
    assert!(tail_chunks >= 2, "tail pad should drain trailing chunks");
    assert!(!search.text(&tokens).expect("text").is_empty());

    // Reset prepares a clean second utterance.
    fe.reset();
    search.reset(&dec).expect("reset");
    assert_eq!(fe.frames_queued(), 0);
    assert!(search.emitted_ids().is_empty());
    fe.accept_waveform(&pcm[..1024]);
    fe.finish_with_tail_pad(DEFAULT_TAIL_PAD_SAMPLES);
    assert!(fe.pop_chunk(&mut chunk));
}
