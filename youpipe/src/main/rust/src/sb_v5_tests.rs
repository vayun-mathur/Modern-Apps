//! Unit tests, golden-vector verification, and CPU inference benchmark for `youpipe_sb_v5.bin`.

use std::path::Path;
use std::time::Instant;

use serde::Deserialize;

use super::{detect_json, init_global_model, SbV5Model};
use crate::sb_v5_bpe::SimpleByteBpe;
use crate::sb_v5_decode::NUM_TAGS;
use crate::sb_v5_features::{Chapter, RawCue};
use crate::sb_v5_ops::f16_to_f32;

const COMPACT_GOLDEN_JSON: &str = include_str!("sb_v5_golden_fixture.json");

#[derive(Debug, Deserialize)]
struct GoldenSegment {
    start: f64,
    end: f64,
    category: String,
}

#[derive(Debug, Deserialize)]
struct GoldenCase {
    video_id: String,
    title: String,
    #[serde(default)]
    channel: String,
    duration: f64,
    #[serde(default)]
    chapters: Vec<(f64, String)>,
    raw_cues: Vec<(f64, f64, String)>,
    num_aug_cues: usize,
    sample_emissions_first12: Vec<Vec<f32>>,
    tag_path: Vec<usize>,
    predicted_segments: Vec<GoldenSegment>,
}

#[derive(Debug, Deserialize)]
struct GoldenFile {
    sponsorblock: Vec<GoldenCase>,
}

fn asset_model_bytes() -> Vec<u8> {
    let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../assets/youpipe_sb_v5.bin");
    std::fs::read(&path).unwrap_or_else(|e| panic!("failed to read {}: {e}", path.display()))
}

fn verify_golden_cases(model: &SbV5Model, cases: &[GoldenCase]) -> f32 {
    let mut global_max_diff = 0.0_f32;
    for case in cases {
        let cues: Vec<RawCue> = case
            .raw_cues
            .iter()
            .map(|(t0, t1, text)| RawCue { start_sec: *t0, end_sec: *t1, text: text.clone() })
            .collect();
        let chapters: Vec<Chapter> = case
            .chapters
            .iter()
            .map(|(s, t)| Chapter { start_sec: *s, title: t.clone() })
            .collect();

        let (aug, emissions, path, segs) =
            model.predict(&cues, case.duration, &case.title, &chapters, &case.channel);

        assert_eq!(aug.len(), case.num_aug_cues, "video {} aug cue count mismatch", case.video_id);

        let mut case_max_diff = 0.0_f32;
        for (row_idx, expected_row) in case.sample_emissions_first12.iter().enumerate() {
            assert_eq!(expected_row.len(), NUM_TAGS);
            let actual_row = &emissions[row_idx * NUM_TAGS..(row_idx + 1) * NUM_TAGS];
            for (tag_idx, (&act, &exp)) in actual_row.iter().zip(expected_row.iter()).enumerate() {
                let diff = (act - exp).abs();
                if diff > case_max_diff {
                    case_max_diff = diff;
                }
                assert!(
                    diff < 1e-3,
                    "video {} row {} tag {}: actual={} expected={} diff={}",
                    case.video_id,
                    row_idx,
                    tag_idx,
                    act,
                    exp,
                    diff
                );
            }
        }
        if case_max_diff > global_max_diff {
            global_max_diff = case_max_diff;
        }

        assert_eq!(path, case.tag_path, "video {} Viterbi tag_path mismatch", case.video_id);
        assert_eq!(
            segs.len(),
            case.predicted_segments.len(),
            "video {} segment count mismatch: actual={segs:?} expected={:?}",
            case.video_id,
            case.predicted_segments
        );
        for (act, exp) in segs.iter().zip(case.predicted_segments.iter()) {
            assert_eq!(act.category, exp.category, "video {} category mismatch", case.video_id);
            assert!(
                (act.start_sec - exp.start).abs() <= 1e-3,
                "video {} start mismatch: actual={} expected={}",
                case.video_id,
                act.start_sec,
                exp.start
            );
            assert!(
                (act.end_sec - exp.end).abs() <= 1e-3,
                "video {} end mismatch: actual={} expected={}",
                case.video_id,
                act.end_sec,
                exp.end
            );
            assert!(act.confidence > 0.0 && act.confidence <= 1.0);
        }
    }
    global_max_diff
}

#[test]
fn f16_conversion_handles_special_values() {
    assert_eq!(f16_to_f32(0x0000), 0.0);
    assert_eq!(f16_to_f32(0x3c00), 1.0);
    assert_eq!(f16_to_f32(0xc100), -2.5);
    assert!((f16_to_f32(0x0001) - 5.960_464_5e-8).abs() < 1e-12);
    assert!(f16_to_f32(0x7c00).is_infinite());
}

#[test]
fn bpe_pretokenize_and_merges_match_spec() {
    let chunks = SimpleByteBpe::pretokenize_chunks(b"hello world test");
    assert_eq!(chunks, vec![&b"hello"[..], &b" world"[..], &b" test"[..]]);

    // Merge 'h'+'e' -> 264, then (264)+'l' -> 265.
    let tok = SimpleByteBpe::new(&[
        (8 + u16::from(b'h'), 8 + u16::from(b'e')),
        (264, 8 + u16::from(b'l')),
    ]);
    let ids = tok.encode_lower("Hello", 24);
    assert_eq!(ids, vec![265, 8 + u16::from(b'l'), 8 + u16::from(b'o')]);
    assert_eq!(tok.encode_lower("Hello", 2), vec![265, 8 + u16::from(b'l')]);
}

#[test]
fn malformed_binary_never_panics() {
    assert!(SbV5Model::from_bytes(&[]).is_err());
    assert!(SbV5Model::from_bytes(b"BADMAGIC").is_err());
    let mut bytes = asset_model_bytes();
    assert!(SbV5Model::from_bytes(&bytes[..100]).is_err());
    bytes.push(0u8);
    assert!(SbV5Model::from_bytes(&bytes).is_err());
}

#[test]
fn compact_golden_fixtures_match_exact() {
    let bytes = asset_model_bytes();
    let model = SbV5Model::from_bytes(&bytes).expect("asset youpipe_sb_v5.bin must parse");
    let cases: Vec<GoldenCase> =
        serde_json::from_str(COMPACT_GOLDEN_JSON).expect("compact golden JSON must parse");
    assert_eq!(cases.len(), 3);
    let max_diff = verify_golden_cases(&model, &cases);
    eprintln!("compact golden (3 videos) max_em_diff = {max_diff:.6}");
    assert!(max_diff < 1e-3);
}

#[test]
fn all_ten_golden_vectors_match_exact() {
    let golden_path = Path::new("/tmp/youpipe-ml-out/golden_tests.json");
    if !golden_path.exists() {
        return;
    }
    let bytes = asset_model_bytes();
    let model = SbV5Model::from_bytes(&bytes).expect("asset youpipe_sb_v5.bin must parse");
    let raw = std::fs::read_to_string(golden_path).expect("read golden_tests.json");
    let file: GoldenFile = serde_json::from_str(&raw).expect("parse golden_tests.json");
    assert_eq!(file.sponsorblock.len(), 10);
    let max_diff = verify_golden_cases(&model, &file.sponsorblock);
    eprintln!("all 10 golden vectors PASSED: max_em_diff = {max_diff:.6}");
    assert!(max_diff < 1e-3);
}

#[test]
fn global_json_api_roundtrip_and_500_cue_benchmark() {
    let bytes = asset_model_bytes();
    init_global_model(&bytes).expect("init_global_model");

    let cases: Vec<GoldenCase> =
        serde_json::from_str(COMPACT_GOLDEN_JSON).expect("compact golden JSON");
    let first = &cases[0];
    let req = serde_json::json!({
        "title": first.title,
        "channel": first.channel,
        "duration_sec": first.duration,
        "chapters": first.chapters.iter().map(|(s, t)| serde_json::json!({"start_sec": s, "title": t})).collect::<Vec<_>>(),
        "cues": first.raw_cues.iter().map(|(t0, t1, txt)| serde_json::json!({"start_sec": t0, "end_sec": t1, "text": txt})).collect::<Vec<_>>(),
    });
    let resp_str = detect_json(&req.to_string());
    let resp: serde_json::Value = serde_json::from_str(&resp_str).expect("valid response JSON");
    assert_eq!(resp["ok"], serde_json::Value::Bool(true));
    let segs = resp["data"].as_array().expect("data array");
    assert_eq!(segs.len(), first.predicted_segments.len());

    // 30-minute / 500-cue synthetic benchmark.
    let model = SbV5Model::from_bytes(&bytes).expect("load model");
    let mut cues = Vec::with_capacity(500);
    for i in 0..500 {
        let t0 = (i as f64) * 3.6;
        let text = if (150..168).contains(&i) {
            "This video is sponsored by NordVPN, use code bridge at nordvpn.com for percent off"
        } else {
            "Today we are building a suspension bridge and measuring cable tension across the span"
        };
        cues.push(RawCue { start_sec: t0, end_sec: t0 + 3.4, text: text.to_string() });
    }
    let start = Instant::now();
    let (_, _, _, bench_segs) =
        model.predict(&cues, 1800.0, "How Suspension Bridges Work", &[], "Engineering");
    let elapsed_ms = start.elapsed().as_secs_f64() * 1000.0;
    eprintln!(
        "500-cue (30-min) inference took {elapsed_ms:.2} ms -> {} segments",
        bench_segs.len()
    );
    assert!(bench_segs.iter().any(|s| s.category == "sponsor"));
}
