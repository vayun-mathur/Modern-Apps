//! Gap-aware cue normalization and 47-dim static feature extraction for `youpipe_sb_v5.bin`.
//!
//! Matches `augment_cues_with_gaps` and `extract_static_features` in `train_sb_large.py` 1:1.

use serde::Deserialize;

/// Number of static per-cue features expected by the v5 SponsorBlock model.
pub const NUM_STATIC_FEATS: usize = 47;

const LEX_URL: &[&str] = &[
    ".com",
    ".org",
    ".gg",
    ".co/",
    ".tv",
    ".io",
    "http",
    "www.",
    "link in",
    "description below",
    "pinned comment",
    "qr code",
    "down below",
];
const LEX_PROMO: &[&str] = &[
    "code ",
    "coupon",
    "% off",
    "percent off",
    "discount",
    "free trial",
    "sign up",
    "use my link",
    "first month",
    "click the link",
    "check out",
    "promo",
];
const LEX_SPONSOR: &[&str] = &[
    "sponsor",
    "sponsored",
    "brought to you",
    "thank you to",
    "thanks to",
    "partnered with",
    "today's video is",
    "made possible by",
    "special thanks",
    "today's sponsor",
];
const LEX_SELFPROMO: &[&str] = &[
    "merch",
    "patreon",
    "channel member",
    "my course",
    "my book",
    "newsletter",
    "discord",
    "second channel",
    "podcast",
    "my store",
    "my shop",
    "my website",
    "nebula",
    "floatplane",
    "ko-fi",
    "membership",
];
const LEX_INTERACTION: &[&str] = &[
    "subscribe",
    "like button",
    "hit the bell",
    "notification",
    "comment below",
    "thumbs up",
    "smash that",
    "leave a comment",
    "follow me",
    "ring the bell",
    "hit like",
    "let me know in the comments",
    "drop a like",
    "don't forget to like",
];
const LEX_INTRO_PREV: &[&str] = &[
    "welcome back",
    "in today's video",
    "coming up",
    "in this video",
    "before we start",
    "let's get into",
    "stay tuned",
    "later in this",
    "today we're going",
    "previously on",
    "last time on",
];
const LEX_OUTRO: &[&str] = &[
    "thanks for watching",
    "thank you for watching",
    "see you in the next",
    "see you next",
    "catch you in",
    "watch this video",
    "check out this video",
    "until next time",
    "peace out",
    "that's all for",
    "see you guys",
    "i'll see you",
];
const LEX_MUSIC: &[&str] = &[
    "[music]",
    "♪",
    "♫",
    "[applause]",
    "[laughter]",
    "[cheering]",
    "[instrumental]",
    "(music)",
    "[singing]",
];
const LEX_FILLER: &[&str] = &[
    "by the way",
    "fun fact",
    "side note",
    "speaking of",
    "quick story",
    "anyway",
    "back to the",
    "before we move on",
    "random thought",
    "wait a second",
    "real quick",
    "tangent",
    "off topic",
];

const CHAP_SPONSOR_KW: &[&str] =
    &["sponsor", "ad ", "ad:", "promo", "plug", "merch", "patreon", "subscribe", "thanks to"];
const CHAP_INTRO_OUTRO_KW: &[&str] = &[
    "intro", "outro", "credit", "end", "preview", "teaser", "recap", "opening", "closing",
    "ending", "hook",
];

const CHANNEL_STRIP_CHARS: &[char] =
    &['.', ',', '!', '?', ';', ':', '"', '\'', '(', ')', '[', ']', '{', '}', '|', '-', '_'];

/// Raw timed transcript cue passed into the SponsorBlock tagger.
#[derive(Debug, Clone, Deserialize)]
pub struct RawCue {
    /// Cue start time in seconds.
    pub start_sec: f64,
    /// Cue end time in seconds.
    pub end_sec: f64,
    /// Cue text content.
    pub text: String,
}

/// Video chapter marker passed into the SponsorBlock tagger.
#[derive(Debug, Clone, Deserialize)]
pub struct Chapter {
    /// Chapter start time in seconds.
    pub start_sec: f64,
    /// Chapter title text.
    pub title: String,
}

/// Normalized cue after gap augmentation (either speech or synthetic `[GAP]`).
#[derive(Debug, Clone)]
pub struct AugCue {
    /// Start time in seconds.
    pub t0: f64,
    /// End time in seconds.
    pub t1: f64,
    /// Trimmed text (empty for synthetic gap cues).
    pub text: String,
    /// Whether this cue is a synthetic `[GAP]` span.
    pub is_gap: bool,
}

fn has_any(text_lower: &str, kws: &[&str]) -> f32 {
    for kw in kws {
        if text_lower.contains(kw) {
            return 1.0;
        }
    }
    0.0
}

fn emit_gaps(aug: &mut Vec<AugCue>, g0: f64, g1: f64) {
    let span = g1 - g0;
    let n_chunks = ((span / 6.0).ceil() as usize).max(1);
    let step = span / (n_chunks as f64);
    for k in 0..n_chunks {
        let a = g0 + (k as f64) * step;
        let b = if k + 1 == n_chunks { g1 } else { g0 + ((k + 1) as f64) * step };
        aug.push(AugCue { t0: a, t1: b, text: String::new(), is_gap: true });
    }
}

/// Normalizes speech cues and inserts chunked synthetic `[GAP]` cues (`<= 6.0 s` each).
pub fn augment_cues_with_gaps(raw_cues: &[RawCue], duration: f64) -> Vec<AugCue> {
    let dur = duration.max(1.0);
    let mut speech: Vec<(f64, f64, String)> = Vec::with_capacity(raw_cues.len());
    for c in raw_cues {
        let t0 = c.start_sec.min(dur).max(0.0);
        let t1 = c.end_sec.min(dur).max(t0 + 0.05);
        let txt = c.text.trim();
        if txt.is_empty() {
            continue;
        }
        speech.push((t0, t1, txt.to_string()));
    }
    speech.sort_by(|a, b| a.0.total_cmp(&b.0));
    if speech.is_empty() {
        return Vec::new();
    }

    let mut aug = Vec::with_capacity(speech.len() + 16);
    if speech[0].0 >= 2.0 {
        emit_gaps(&mut aug, 0.0, speech[0].0);
    }
    for (i, (t0, t1, txt)) in speech.iter().enumerate() {
        aug.push(AugCue { t0: *t0, t1: *t1, text: txt.clone(), is_gap: false });
        if let Some((next_t0, _, _)) = speech.get(i + 1) {
            if next_t0 - t1 >= 3.0 {
                emit_gaps(&mut aug, *t1, *next_t0);
            }
        }
    }
    if let Some((_, last_t1, _)) = speech.last() {
        if dur - last_t1 >= 2.0 {
            emit_gaps(&mut aug, *last_t1, dur);
        }
    }
    aug
}

/// Computes the `[T, 47]` raw static feature matrix (row-major flat `Vec<f32>`).
pub fn extract_static_features(
    aug_cues: &[AugCue],
    duration: f64,
    chapters: &[Chapter],
    channel: &str,
) -> Vec<f32> {
    let t_len = aug_cues.len();
    let dur = duration.max(1.0);
    let mut feats = vec![0.0_f32; t_len * NUM_STATIC_FEATS];
    if t_len == 0 {
        return feats;
    }

    let mut chaps: Vec<(f64, String)> =
        chapters.iter().map(|c| (c.start_sec, c.title.to_lowercase())).collect();
    chaps.sort_by(|a, b| a.0.total_cmp(&b.0));
    let has_chaps: f32 = if chaps.len() >= 2 { 1.0 } else { 0.0 };

    let ch_words: Vec<String> = channel
        .split_whitespace()
        .map(|w| w.trim_matches(CHANNEL_STRIP_CHARS).to_lowercase())
        .filter(|w| w.chars().count() >= 3)
        .collect();

    // Contiguous gap span duration for every gap cue.
    let mut contig_gap = vec![0.0_f32; t_len];
    let mut idx = 0usize;
    while idx < t_len {
        if aug_cues[idx].is_gap {
            let mut end = idx;
            while end < t_len && aug_cues[end].is_gap {
                end += 1;
            }
            let span = (aug_cues[end - 1].t1 - aug_cues[idx].t0).max(0.0);
            let val = span.ln_1p() as f32;
            for slot in &mut contig_gap[idx..end] {
                *slot = val;
            }
            idx = end;
        } else {
            idx += 1;
        }
    }

    let mut wps_list: Vec<f64> = Vec::with_capacity(t_len);
    let mut music_flags = vec![0.0_f32; t_len];
    let mut filler_flags = vec![0.0_f32; t_len];

    for (idx_c, cue) in aug_cues.iter().enumerate() {
        let t0 = cue.t0;
        let t1 = cue.t1;
        let txt = cue.text.as_str();
        let is_gap = cue.is_gap;
        let cue_dur = (t1 - t0).max(0.05);
        let t_mid = 0.5 * (t0 + t1);
        let wc = if txt.is_empty() { 0 } else { txt.split_whitespace().count() };
        let cc = txt.chars().count();
        let wps = ((wc as f64) / cue_dur.max(0.2)).min(10.0);
        if !is_gap && wc > 0 {
            wps_list.push(wps);
        }
        let mut alpha = 0usize;
        let mut upper = 0usize;
        let mut digits = 0usize;
        for ch in txt.chars() {
            if ch.is_alphabetic() {
                alpha += 1;
            }
            if ch.is_uppercase() {
                upper += 1;
            }
            if ch.is_numeric() {
                digits += 1;
            }
        }
        let tl = txt.to_lowercase();

        let mut d_prev_ch = 0.0_f64;
        let mut d_next_ch = 0.0_f64;
        let mut at_ch_boundary = 0.0_f32;
        let mut ch_sp = 0.0_f32;
        let mut ch_io = 0.0_f32;
        if has_chaps > 0.5 {
            let mut ci = 0usize;
            for (k, (ct, _)) in chaps.iter().enumerate() {
                if *ct <= t_mid {
                    ci = k;
                } else {
                    break;
                }
            }
            d_prev_ch = (t_mid - chaps[ci].0).max(0.0);
            let nxt_t = if ci + 1 < chaps.len() { chaps[ci + 1].0 } else { dur };
            d_next_ch = (nxt_t - t_mid).max(0.0);
            if d_prev_ch <= 4.0 || d_next_ch <= 4.0 {
                at_ch_boundary = 1.0;
            }
            let ctitle = chaps[ci].1.as_str();
            ch_sp = has_any(ctitle, CHAP_SPONSOR_KW);
            ch_io = has_any(ctitle, CHAP_INTRO_OUTRO_KW);
        }

        let m_flag = has_any(&tl, LEX_MUSIC);
        let fil_flag = has_any(&tl, LEX_FILLER);
        music_flags[idx_c] = if is_gap || m_flag > 0.5 { 1.0 } else { 0.0 };
        filler_flags[idx_c] = fil_flag;

        let ch_ov = if !ch_words.is_empty() && !tl.is_empty() {
            let hits = ch_words.iter().filter(|w| tl.contains(w.as_str())).count();
            (hits as f64 / ch_words.len() as f64) as f32
        } else {
            0.0
        };

        let f = &mut feats[idx_c * NUM_STATIC_FEATS..(idx_c + 1) * NUM_STATIC_FEATS];
        f[0] = (t0 / dur) as f32;
        f[1] = (t1 / dur) as f32;
        f[2] = ((dur - t1).max(0.0) / dur) as f32;
        f[3] = (t_mid / dur) as f32;
        f[4] = t0.max(0.0).ln_1p() as f32;
        f[5] = (dur - t1).max(0.0).ln_1p() as f32;
        f[6] = dur.ln_1p() as f32;
        f[7] = cue_dur.min(30.0) as f32;
        f[10] = if is_gap { 1.0 } else { 0.0 };
        f[13] = (wc as f64).ln_1p() as f32;
        f[14] = wps as f32;
        f[15] = (cc as f64).ln_1p() as f32;
        f[16] = if alpha > 0 { (upper as f64 / alpha as f64) as f32 } else { 0.0 };
        f[17] = if cc > 0 { (digits as f64 / cc as f64) as f32 } else { 0.0 };
        f[18] = if t0 < 15.0 { 1.0 } else { 0.0 };
        f[19] = if t0 < 60.0 { 1.0 } else { 0.0 };
        f[20] = if (dur - t1) < 15.0 { 1.0 } else { 0.0 };
        f[21] = if (dur - t1) < 60.0 { 1.0 } else { 0.0 };
        f[22] = has_chaps;
        f[23] = d_prev_ch.ln_1p() as f32;
        f[24] = d_next_ch.ln_1p() as f32;
        f[25] = at_ch_boundary;
        f[26] = ch_sp;
        f[27] = ch_io;
        f[28] = has_any(&tl, LEX_URL);
        f[29] = has_any(&tl, LEX_PROMO);
        f[30] = has_any(&tl, LEX_SPONSOR);
        f[31] = has_any(&tl, LEX_SELFPROMO);
        f[32] = has_any(&tl, LEX_INTERACTION);
        f[33] = has_any(&tl, LEX_INTRO_PREV);
        f[34] = has_any(&tl, LEX_OUTRO);
        f[35] = m_flag;
        f[36] = fil_flag;
        f[37] = if idx_c == 0 { 1.0 } else { 0.0 };
        f[38] = if idx_c + 1 == t_len { 1.0 } else { 0.0 };
        f[41] = contig_gap[idx_c];
        f[42] = ch_ov;
        f[44] = if txt.contains('?') || txt.contains('!') { 1.0 } else { 0.0 };
        f[45] = if t0 < 5.0 { 1.0 } else { 0.0 };
        f[46] = if (dur - t1) < 5.0 { 1.0 } else { 0.0 };
    }

    // Nearest speech cue gap_before / gap_after (features 8, 9, 11, 12).
    let mut last_sp_end = 0.0_f64;
    for (idx_c, cue) in aug_cues.iter().enumerate() {
        let gb = (cue.t0 - last_sp_end).max(0.0);
        let base = idx_c * NUM_STATIC_FEATS;
        feats[base + 8] = gb.ln_1p() as f32;
        feats[base + 11] = if gb >= 2.0 { 1.0 } else { 0.0 };
        if !cue.is_gap {
            last_sp_end = cue.t1;
        }
    }
    let mut next_sp_start = dur;
    for idx_c in (0..t_len).rev() {
        let cue = &aug_cues[idx_c];
        let ga = (next_sp_start - cue.t1).max(0.0);
        let base = idx_c * NUM_STATIC_FEATS;
        feats[base + 9] = ga.ln_1p() as f32;
        feats[base + 12] = if ga >= 2.0 { 1.0 } else { 0.0 };
        if !cue.is_gap {
            next_sp_start = cue.t0;
        }
    }

    // Feature 39: relative speech rate vs video median.
    let med_wps = if wps_list.is_empty() {
        2.5_f64
    } else {
        wps_list.sort_by(f64::total_cmp);
        let mid = wps_list.len() / 2;
        let m = if wps_list.len() % 2 == 1 {
            wps_list[mid]
        } else {
            0.5 * (wps_list[mid - 1] + wps_list[mid])
        };
        m.max(0.5)
    } as f32;

    for idx_c in 0..t_len {
        let base = idx_c * NUM_STATIC_FEATS;
        feats[base + 39] = (feats[base + 14] / med_wps).min(4.0);

        let lo3 = idx_c.saturating_sub(3);
        let hi3 = (idx_c + 4).min(t_len);
        let sum3: f32 = music_flags[lo3..hi3].iter().sum();
        feats[base + 40] = sum3 / ((hi3 - lo3) as f32);

        let lo2 = idx_c.saturating_sub(2);
        let hi2 = (idx_c + 3).min(t_len);
        let sum2: f32 = filler_flags[lo2..hi2].iter().sum();
        feats[base + 43] = sum2 / ((hi2 - lo2) as f32);
    }

    feats
}
