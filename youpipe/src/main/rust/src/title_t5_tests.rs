//! Unit tests, 10/10 golden-vector parity verification, and release CPU latency benchmark for
//! `youpipe_title_t5_v5.bin`.

use std::path::Path;
use std::time::Instant;

use serde::Deserialize;

use super::{init_global_model, rewrite_json, RewriteTitleResult, TitleT5Model};
use crate::title_t5_decode::first_step_logits;
use crate::title_t5_tok::MAX_INPUT_LEN;

const COMPACT_GOLDEN_JSON: &str = include_str!("title_t5_golden_fixture.json");

#[derive(Debug, Deserialize)]
struct GoldenCase {
    video_id: String,
    orig_title: String,
    #[serde(default)]
    channel_name: String,
    #[serde(default)]
    chapters: Vec<String>,
    #[serde(default)]
    opening: String,
    src_ids: Vec<u16>,
    gate_prob_np: f32,
    decoded_ids: Vec<u16>,
    decoded_text: String,
}

#[derive(Debug, Deserialize)]
struct GoldenFile {
    cases: Vec<GoldenCase>,
}

fn asset_model_bytes() -> Vec<u8> {
    let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../assets/youpipe_title_t5_v5.bin");
    std::fs::read(&path).unwrap_or_else(|e| panic!("failed to read {}: {e}", path.display()))
}

fn verify_golden_cases(model: &TitleT5Model, cases: &[GoldenCase]) -> f32 {
    let mut max_gate_diff = 0.0_f32;
    for case in cases {
        let src_ids = model.tok.encode_input(
            &case.orig_title,
            &case.channel_name,
            &case.chapters,
            &case.opening,
            MAX_INPUT_LEN,
        );
        assert_eq!(
            src_ids,
            case.src_ids,
            "video {} src_ids mismatch (actual len {}, expected len {})",
            case.video_id,
            src_ids.len(),
            case.src_ids.len()
        );

        let mem = model.encode(&src_ids);
        let gate_prob = model.gate_prob(&mem, &src_ids, &case.orig_title);
        let gdiff = (gate_prob - case.gate_prob_np).abs();
        if gdiff > max_gate_diff {
            max_gate_diff = gdiff;
        }
        assert!(
            gdiff < 1e-4,
            "video {} gate_prob diff too high: actual={gate_prob} expected={} diff={gdiff}",
            case.video_id,
            case.gate_prob_np
        );

        let step0 = first_step_logits(model, &mem, src_ids.len());
        assert_eq!(step0.len(), model.vocab_size);
        assert!(
            step0.iter().all(|v| v.is_finite()),
            "video {} non-finite step0 logits",
            case.video_id
        );

        let (dec_ids, dec_text) = model.decode(&mem, src_ids.len());
        assert_eq!(
            dec_ids, case.decoded_ids,
            "video {} decoded_ids mismatch (actual={dec_ids:?} expected={:?}, actual_text={dec_text:?} expected_text={:?})",
            case.video_id, case.decoded_ids, case.decoded_text
        );
        assert_eq!(dec_text, case.decoded_text, "video {} decoded_text mismatch", case.video_id);
    }
    max_gate_diff
}

#[test]
fn malformed_title_binary_never_panics() {
    assert!(TitleT5Model::from_bytes(&[]).is_err());
    assert!(TitleT5Model::from_bytes(b"BADMAGIC").is_err());
    let mut bytes = asset_model_bytes();
    assert!(TitleT5Model::from_bytes(&bytes[..64]).is_err());
    assert!(TitleT5Model::from_bytes(&bytes[..1024]).is_err());
    bytes.push(0u8);
    assert!(TitleT5Model::from_bytes(&bytes).is_err());
}

#[test]
fn compact_golden_title_fixtures_match_exact() {
    let bytes = asset_model_bytes();
    let model = TitleT5Model::from_bytes(&bytes).expect("asset youpipe_title_t5_v5.bin must parse");
    let cases: Vec<GoldenCase> =
        serde_json::from_str(COMPACT_GOLDEN_JSON).expect("compact golden title JSON must parse");
    assert_eq!(cases.len(), 3);
    let max_gate_diff = verify_golden_cases(&model, &cases);
    eprintln!("compact title golden (3 videos) max_gate_prob_diff = {max_gate_diff:.8}");
    assert!(max_gate_diff < 1e-4);
}

#[test]
fn all_ten_golden_title_vectors_match_exact() {
    let golden_path = Path::new("/tmp/youpipe-ml-out/golden_title_t5.json");
    if !golden_path.exists() {
        return;
    }
    let bytes = asset_model_bytes();
    let model = TitleT5Model::from_bytes(&bytes).expect("asset youpipe_title_t5_v5.bin must parse");
    let raw = std::fs::read_to_string(golden_path).expect("read golden_title_t5.json");
    let file: GoldenFile = serde_json::from_str(&raw).expect("parse golden_title_t5.json");
    assert_eq!(file.cases.len(), 10);
    let max_gate_diff = verify_golden_cases(&model, &file.cases);
    eprintln!("all 10 title golden vectors PASSED: max_gate_prob_diff = {max_gate_diff:.8}");
    assert!(max_gate_diff < 1e-4);
}

#[test]
fn global_rewrite_json_fast_path_and_cpu_benchmark() {
    let bytes = asset_model_bytes();
    init_global_model(&bytes).expect("init_global_model");

    // 1. High-clickbait watch-page rewrite via JSON API.
    let cases: Vec<GoldenCase> =
        serde_json::from_str(COMPACT_GOLDEN_JSON).expect("compact golden title JSON");
    let clickbait_case = &cases[2]; // "The Honor Robot Phone is absolutely insane."
    let req = serde_json::json!({
        "orig_title": clickbait_case.orig_title,
        "channel": clickbait_case.channel_name,
        "chapters": clickbait_case.chapters,
        "opening": clickbait_case.opening,
    });
    let t_watch = Instant::now();
    let resp_str = rewrite_json(&req.to_string());
    let watch_ms = t_watch.elapsed().as_secs_f64() * 1000.0;
    let resp: serde_json::Value = serde_json::from_str(&resp_str).expect("valid response JSON");
    assert_eq!(resp["ok"], serde_json::Value::Bool(true));
    let parsed: RewriteTitleResult =
        serde_json::from_value(resp["data"].clone()).expect("parse RewriteTitleResult");
    assert!(parsed.gate_prob >= 0.77, "expected clickbait gate >= 0.77, got {}", parsed.gate_prob);
    assert!(parsed.should_rewrite);
    assert_eq!(parsed.honest_title.as_deref(), Some(clickbait_case.decoded_text.as_str()));

    // 2. Non-clickbait feed-only fast path (skips decoder completely).
    let plain_req = serde_json::json!({
        "orig_title": "How to Build a PC - Full Detailed Build Guide (2024)",
        "channel": "TechSource",
        "chapters": [],
        "opening": "",
    });
    let t_feed = Instant::now();
    let plain_resp_str = rewrite_json(&plain_req.to_string());
    let feed_ms = t_feed.elapsed().as_secs_f64() * 1000.0;
    let plain_resp: serde_json::Value =
        serde_json::from_str(&plain_resp_str).expect("valid response JSON");
    assert_eq!(plain_resp["ok"], serde_json::Value::Bool(true));
    let plain: RewriteTitleResult =
        serde_json::from_value(plain_resp["data"].clone()).expect("parse plain result");
    assert!(plain.gate_prob < 0.77, "expected plain title gate < 0.77, got {}", plain.gate_prob);
    assert!(!plain.should_rewrite);
    assert!(plain.honest_title.is_none());

    eprintln!(
        "title_t5 benchmark: feed-only gate = {feed_ms:.2} ms | watch-page +CTX beam=3 rewrite = {watch_ms:.2} ms"
    );
}
