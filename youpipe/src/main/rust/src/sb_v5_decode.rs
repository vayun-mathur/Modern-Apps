//! BIO-17 linear-chain CRF Viterbi decoder and segment post-processing for `youpipe_sb_v5.bin`.

use serde::Serialize;

use crate::sb_v5_features::AugCue;

/// Number of SponsorBlock categories supported by the v5 tagger.
pub const NUM_CATS: usize = 8;
/// Number of BIO tags (`O` + `B`/`I` per category = `1 + 2 * 8 = 17`).
pub const NUM_TAGS: usize = 1 + 2 * NUM_CATS;

/// Category names ordered by tag index `0..8`.
pub const CATEGORIES: [&str; NUM_CATS] = [
    "sponsor",
    "selfpromo",
    "interaction",
    "intro",
    "outro",
    "preview",
    "music_offtopic",
    "filler",
];

/// Decoded SponsorBlock segment returned by the v5 sequence tagger.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct DecodedSegment {
    /// Category string (`sponsor`, `selfpromo`, `interaction`, `intro`, `outro`, `preview`,
    /// `music_offtopic`, `filler`).
    pub category: String,
    /// Start timestamp in seconds, rounded to milliseconds.
    pub start_sec: f64,
    /// End timestamp in seconds, rounded to milliseconds.
    pub end_sec: f64,
    /// Start timestamp in milliseconds.
    pub start_ms: i64,
    /// End timestamp in milliseconds.
    pub end_ms: i64,
    /// Mean softmax confidence in `(0.0, 1.0]` over cues assigned to this segment.
    pub confidence: f32,
}

/// Runs exact 17-state linear-chain CRF Viterbi decoding over `[T, 17]` bias-adjusted emissions.
pub fn viterbi_decode(
    emissions: &[f32],
    t_len: usize,
    transitions: &[f32],
    start_trans: &[f32],
    end_trans: &[f32],
) -> Vec<usize> {
    if t_len == 0 {
        return Vec::new();
    }
    let mut dp = [0.0_f32; NUM_TAGS];
    for c in 0..NUM_TAGS {
        dp[c] = start_trans[c] + emissions[c];
    }
    let mut bp = vec![0u8; t_len * NUM_TAGS];
    let mut next_dp = [0.0_f32; NUM_TAGS];

    for t in 1..t_len {
        let em_row = &emissions[t * NUM_TAGS..(t + 1) * NUM_TAGS];
        let bp_row = &mut bp[t * NUM_TAGS..(t + 1) * NUM_TAGS];
        for (to_tag, (next_val, bp_slot)) in next_dp.iter_mut().zip(bp_row.iter_mut()).enumerate() {
            let mut best_score = f32::NEG_INFINITY;
            let mut best_prev = 0usize;
            for (from_tag, &prev_dp) in dp.iter().enumerate() {
                let score = prev_dp + transitions[from_tag * NUM_TAGS + to_tag];
                if score > best_score {
                    best_score = score;
                    best_prev = from_tag;
                }
            }
            *bp_slot = best_prev as u8;
            *next_val = best_score + em_row[to_tag];
        }
        dp = next_dp;
    }

    let mut best_last = 0usize;
    let mut best_final = f32::NEG_INFINITY;
    for (tag, (&d, &e)) in dp.iter().zip(end_trans.iter()).enumerate() {
        let score = d + e;
        if score > best_final {
            best_final = score;
            best_last = tag;
        }
    }

    let mut path = vec![0usize; t_len];
    path[t_len - 1] = best_last;
    for t in (1..t_len).rev() {
        path[t - 1] = usize::from(bp[t * NUM_TAGS + path[t]]);
    }
    path
}

fn cue_category_prob(em_row: &[f32], cat: usize) -> f32 {
    let max_v = em_row.iter().copied().fold(f32::NEG_INFINITY, f32::max);
    let mut denom = 0.0_f32;
    for &v in em_row {
        denom += (v - max_v).exp();
    }
    if denom <= 0.0 {
        return 0.5;
    }
    let b_tag = 1 + 2 * cat;
    let i_tag = 2 + 2 * cat;
    let num = (em_row[b_tag] - max_v).exp() + (em_row[i_tag] - max_v).exp();
    (num / denom).clamp(0.0, 1.0)
}

#[derive(Debug, Clone)]
struct Span {
    s0: f64,
    s1: f64,
    cat: usize,
    prob_sum: f32,
    prob_count: usize,
}

/// Converts a BIO-17 Viterbi tag path into merged, duration-filtered segments matching
/// `decode_tags_to_segments` in `train_sb_large.py` 1:1.
pub fn decode_tags_to_segments(
    aug_cues: &[AugCue],
    tag_path: &[usize],
    adj_emissions: &[f32],
    min_dur: &[f32; NUM_CATS],
    merge_gap: &[f32; NUM_CATS],
) -> Vec<DecodedSegment> {
    let mut raw_segs: Vec<Span> = Vec::new();
    let mut cur: Option<Span> = None;

    for (idx, (cue, &tag)) in aug_cues.iter().zip(tag_path.iter()).enumerate() {
        if tag == 0 || tag >= NUM_TAGS {
            if let Some(span) = cur.take() {
                raw_segs.push(span);
            }
            continue;
        }
        let cat = (tag - 1) / 2;
        let is_b = (tag - 1) % 2 == 0;
        let em_row = &adj_emissions[idx * NUM_TAGS..(idx + 1) * NUM_TAGS];
        let prob = cue_category_prob(em_row, cat);

        let extend = match &cur {
            Some(span) => {
                span.cat == cat && (!is_b || (cue.t0 - span.s1) <= f64::from(merge_gap[cat]))
            }
            None => false,
        };
        if extend {
            if let Some(span) = cur.as_mut() {
                span.s1 = cue.t1;
                span.prob_sum += prob;
                span.prob_count += 1;
            }
        } else {
            if let Some(span) = cur.take() {
                raw_segs.push(span);
            }
            cur = Some(Span { s0: cue.t0, s1: cue.t1, cat, prob_sum: prob, prob_count: 1 });
        }
    }
    if let Some(span) = cur.take() {
        raw_segs.push(span);
    }

    let mut merged: Vec<Span> = Vec::with_capacity(raw_segs.len());
    for seg in raw_segs {
        let should_merge = merged.last().is_some_and(|prev| {
            prev.cat == seg.cat && (seg.s0 - prev.s1) <= f64::from(merge_gap[seg.cat])
        });
        if should_merge {
            if let Some(prev) = merged.last_mut() {
                prev.s1 = seg.s1;
                prev.prob_sum += seg.prob_sum;
                prev.prob_count += seg.prob_count;
            }
        } else {
            merged.push(seg);
        }
    }

    let mut out = Vec::with_capacity(merged.len());
    for seg in merged {
        if (seg.s1 - seg.s0) < f64::from(min_dur[seg.cat]) {
            continue;
        }
        let start_ms = (seg.s0 * 1000.0).round() as i64;
        let end_ms = (seg.s1 * 1000.0).round() as i64;
        let confidence =
            if seg.prob_count > 0 { seg.prob_sum / (seg.prob_count as f32) } else { 0.5 };
        out.push(DecodedSegment {
            category: CATEGORIES[seg.cat].to_string(),
            start_sec: (start_ms as f64) / 1000.0,
            end_sec: (end_ms as f64) / 1000.0,
            start_ms,
            end_ms,
            confidence,
        });
    }
    out
}
