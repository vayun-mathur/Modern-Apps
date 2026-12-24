//! Pure-CPU Rust inference engine for `youpipe_sb_v5.bin` (SponsorBlock All-8-Categories
//! neural cue sequence tagger + BIO-17 CRF).

use std::collections::HashMap;
use std::sync::{Arc, Mutex, OnceLock};

use serde::Deserialize;

use crate::sb_v5_bpe::SimpleByteBpe;
use crate::sb_v5_decode::{
    decode_tags_to_segments, viterbi_decode, DecodedSegment, NUM_CATS, NUM_TAGS,
};
use crate::sb_v5_features::{
    augment_cues_with_gaps, extract_static_features, AugCue, Chapter, RawCue, NUM_STATIC_FEATS,
};
use crate::sb_v5_ops::{
    conv1d_block, dot_f32, gelu, l2_normalize, layernorm_gelu_inplace, layernorm_inplace,
    linear_batch, mean_window, run_bigru, BinCursor, ConvBlock, GruDir, CONV_KERNEL,
};

const MAGIC: &[u8; 8] = b"YPSB0005";
const EXPECTED_VERSION: u32 = 5;
const NUM_COS_FEATS: usize = 5;
const HEAD1_OUT: usize = 192;

static GLOBAL_MODEL: OnceLock<Mutex<Option<Arc<SbV5Model>>>> = OnceLock::new();

fn global_slot() -> &'static Mutex<Option<Arc<SbV5Model>>> {
    GLOBAL_MODEL.get_or_init(|| Mutex::new(None))
}

/// Loads and caches the global `youpipe_sb_v5.bin` model from raw asset bytes.
pub fn init_global_model(bytes: &[u8]) -> Result<(), String> {
    let model = Arc::new(SbV5Model::from_bytes(bytes)?);
    let mut guard = global_slot().lock().map_err(|_| "model cache lock poisoned".to_string())?;
    *guard = Some(model);
    Ok(())
}

/// JSON request accepted by `detect_json` / `YouPipeNative.detectSponsorSegmentsJson`.
#[derive(Debug, Deserialize)]
pub struct DetectRequest {
    /// Video title.
    #[serde(default)]
    pub title: String,
    /// Channel / uploader display name.
    #[serde(default)]
    pub channel: String,
    /// Video duration in seconds.
    pub duration_sec: f64,
    /// Optional chapter markers.
    #[serde(default)]
    pub chapters: Vec<Chapter>,
    /// Raw timed transcript cues.
    #[serde(default)]
    pub cues: Vec<RawCue>,
}

/// Runs SponsorBlock inference using the cached global model and returns a JSON envelope:
/// `{"ok":true,"data":[...]}` or `{"ok":false,"error":"..."}`.
pub fn detect_json(input_json: &str) -> String {
    let model = {
        let Ok(guard) = global_slot().lock() else {
            return serde_json::json!({ "ok": false, "error": "model cache lock poisoned" })
                .to_string();
        };
        guard.clone()
    };
    let Some(model) = model else {
        return serde_json::json!({ "ok": false, "error": "SponsorBlock v5 model not initialized" })
            .to_string();
    };
    let req: DetectRequest = match serde_json::from_str(input_json) {
        Ok(r) => r,
        Err(e) => {
            return serde_json::json!({ "ok": false, "error": format!("invalid input JSON: {e}") })
                .to_string();
        }
    };
    let (_, _, _, segs) =
        model.predict(&req.cues, req.duration_sec, &req.title, &req.chapters, &req.channel);
    serde_json::json!({ "ok": true, "data": segs }).to_string()
}

/// Loaded SponsorBlock v5 model ready for pure-CPU inference.
pub struct SbV5Model {
    vocab: usize,
    emb_dim: usize,
    d_model: usize,
    gru_h: usize,
    tok: SimpleByteBpe,
    feat_mean: [f32; NUM_STATIC_FEATS],
    feat_std: [f32; NUM_STATIC_FEATS],
    cat_bias: [f32; NUM_CATS],
    min_dur: [f32; NUM_CATS],
    merge_gap: [f32; NUM_CATS],
    tok_emb_q: Vec<i8>,
    tok_emb_s: Vec<f32>,
    tok_imp: Vec<f32>,
    in_w: Vec<f32>,
    in_b: Vec<f32>,
    in_nw: Vec<f32>,
    in_nb: Vec<f32>,
    convs: Vec<ConvBlock>,
    gru1: [GruDir; 2],
    gru2: [GruDir; 2],
    out_nw: Vec<f32>,
    out_nb: Vec<f32>,
    h1_w: Vec<f32>,
    h1_b: Vec<f32>,
    h2_w: Vec<f32>,
    h2_b: Vec<f32>,
    crf_trans: Vec<f32>,
    crf_start: Vec<f32>,
    crf_end: Vec<f32>,
}

impl SbV5Model {
    /// Parses `youpipe_sb_v5.bin` bytes without panicking on malformed or truncated inputs.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, String> {
        let mut cur = BinCursor::new(bytes);
        let magic = cur.take(8)?;
        if magic != MAGIC {
            return Err("invalid youpipe_sb_v5 magic header".to_string());
        }
        let ver = cur.u32()?;
        if ver != EXPECTED_VERSION {
            return Err(format!("unsupported version {ver}, expected {EXPECTED_VERSION}"));
        }
        let vocab = cur.u32()? as usize;
        let emb_dim = cur.u32()? as usize;
        let d_model = cur.u32()? as usize;
        let gru_h = cur.u32()? as usize;
        let n_convs = cur.u32()? as usize;
        let n_stat = cur.u32()? as usize;
        let n_tags = cur.u32()? as usize;
        let n_merges = cur.u32()? as usize;

        if n_stat != NUM_STATIC_FEATS || n_tags != NUM_TAGS {
            return Err(format!("unexpected static={n_stat} or tags={n_tags}"));
        }
        if vocab < 264 || emb_dim == 0 || d_model == 0 || gru_h == 0 || n_convs > 16 {
            return Err("invalid model dimensions in header".to_string());
        }

        let mut merges = Vec::with_capacity(n_merges);
        for _ in 0..n_merges {
            let a = cur.u16()?;
            let b = cur.u16()?;
            merges.push((a, b));
        }
        let tok = SimpleByteBpe::new(&merges);

        let feat_mean: [f32; NUM_STATIC_FEATS] =
            cur.f32_vec(NUM_STATIC_FEATS)?.try_into().map_err(|_| "feat_mean len")?;
        let feat_std: [f32; NUM_STATIC_FEATS] =
            cur.f32_vec(NUM_STATIC_FEATS)?.try_into().map_err(|_| "feat_std len")?;
        let cat_bias: [f32; NUM_CATS] =
            cur.f32_vec(NUM_CATS)?.try_into().map_err(|_| "cat_bias len")?;
        let min_dur: [f32; NUM_CATS] =
            cur.f32_vec(NUM_CATS)?.try_into().map_err(|_| "min_dur len")?;
        let merge_gap: [f32; NUM_CATS] =
            cur.f32_vec(NUM_CATS)?.try_into().map_err(|_| "merge_gap len")?;

        let (tok_emb_q, tok_emb_s) = cur.q8_compact(vocab, emb_dim)?;
        let tok_imp = cur.f16_vec(vocab)?;

        let in_dim = emb_dim * 2 + NUM_STATIC_FEATS + NUM_COS_FEATS;
        let in_w = cur.q8_dequant_transposed(d_model, in_dim)?;
        let in_b = cur.f32_vec(d_model)?;
        let in_nw = cur.f32_vec(d_model)?;
        let in_nb = cur.f32_vec(d_model)?;

        let mut convs = Vec::with_capacity(n_convs);
        for i in 0..n_convs {
            let raw_w = cur.q8_dequant(d_model, d_model * CONV_KERNEL)?;
            let mut w_taps_t = std::array::from_fn(|_| vec![0.0_f32; d_model * d_model]);
            for o in 0..d_model {
                for c in 0..d_model {
                    let base = (o * d_model + c) * CONV_KERNEL;
                    let dst_idx = c * d_model + o;
                    for k in 0..CONV_KERNEL {
                        w_taps_t[k][dst_idx] = raw_w[base + k];
                    }
                }
            }
            let bias = cur.f32_vec(d_model)?;
            let norm_w = cur.f32_vec(d_model)?;
            let norm_b = cur.f32_vec(d_model)?;
            convs.push(ConvBlock { dilation: 1usize << i, w_taps_t, bias, norm_w, norm_b });
        }

        let read_gru = |cur: &mut BinCursor<'_>, in_g: usize| -> Result<GruDir, String> {
            let w_ih_t = cur.q8_dequant_transposed(3 * gru_h, in_g)?;
            let w_hh_t = cur.q8_dequant_transposed(3 * gru_h, gru_h)?;
            let b_ih = cur.f32_vec(3 * gru_h)?;
            let b_hh = cur.f32_vec(3 * gru_h)?;
            Ok(GruDir { in_dim: in_g, w_ih_t, w_hh_t, b_ih, b_hh })
        };

        let gru1 = [read_gru(&mut cur, d_model)?, read_gru(&mut cur, d_model)?];
        let gru2 = [read_gru(&mut cur, 2 * gru_h)?, read_gru(&mut cur, 2 * gru_h)?];

        let out_nw = cur.f32_vec(2 * gru_h)?;
        let out_nb = cur.f32_vec(2 * gru_h)?;
        let h1_w = cur.q8_dequant_transposed(HEAD1_OUT, 2 * gru_h)?;
        let h1_b = cur.f32_vec(HEAD1_OUT)?;
        let h2_w = cur.q8_dequant_transposed(NUM_TAGS, HEAD1_OUT)?;
        let h2_b = cur.f32_vec(NUM_TAGS)?;

        let crf_trans = cur.f32_vec(NUM_TAGS * NUM_TAGS)?;
        let crf_start = cur.f32_vec(NUM_TAGS)?;
        let crf_end = cur.f32_vec(NUM_TAGS)?;

        if cur.offset() != bytes.len() {
            return Err(format!(
                "trailing bytes in model: consumed {} of {}",
                cur.offset(),
                bytes.len()
            ));
        }

        Ok(Self {
            vocab,
            emb_dim,
            d_model,
            gru_h,
            tok,
            feat_mean,
            feat_std,
            cat_bias,
            min_dur,
            merge_gap,
            tok_emb_q,
            tok_emb_s,
            tok_imp,
            in_w,
            in_b,
            in_nw,
            in_nb,
            convs,
            gru1,
            gru2,
            out_nw,
            out_nb,
            h1_w,
            h1_b,
            h2_w,
            h2_b,
            crf_trans,
            crf_start,
            crf_end,
        })
    }

    fn add_tok_emb(&self, tid: u16, weight: f32, dst: &mut [f32]) {
        let idx = usize::from(tid);
        if idx >= self.vocab {
            return;
        }
        let scale = self.tok_emb_s[idx] * weight;
        let src = &self.tok_emb_q[idx * self.emb_dim..(idx + 1) * self.emb_dim];
        for (d, &q) in dst.iter_mut().zip(src.iter()) {
            *d += f32::from(q) * scale;
        }
    }

    /// Runs the full neural forward pass and returns `(augmented_cues, emissions [T * 17])`.
    pub fn forward_emissions(
        &self,
        raw_cues: &[RawCue],
        duration: f64,
        title: &str,
        chapters: &[Chapter],
        channel: &str,
    ) -> (Vec<AugCue>, Vec<f32>) {
        let aug = augment_cues_with_gaps(raw_cues, duration);
        let t_len = aug.len();
        if t_len == 0 {
            return (aug, Vec::new());
        }

        let mut sf = extract_static_features(&aug, duration, chapters, channel);
        for row in sf.chunks_exact_mut(NUM_STATIC_FEATS) {
            for ((slot, &mean), &std) in
                row.iter_mut().zip(self.feat_mean.iter()).zip(self.feat_std.iter())
            {
                *slot = ((*slot - mean) / std).clamp(-8.0, 8.0);
            }
        }

        let e_dim = self.emb_dim;
        let mut emb_mean = vec![0.0_f32; t_len * e_dim];
        let mut emb_att = vec![0.0_f32; t_len * e_dim];
        let mut bpe_cache = HashMap::new();

        for (i, cue) in aug.iter().enumerate() {
            if cue.is_gap || cue.text.is_empty() {
                continue;
            }
            let toks = self.tok.encode_lower_cached(&cue.text, 24, &mut bpe_cache);
            if toks.is_empty() {
                continue;
            }
            let inv_n = 1.0 / (toks.len() as f32);
            let mean_dst = &mut emb_mean[i * e_dim..(i + 1) * e_dim];
            for &tid in &toks {
                self.add_tok_emb(tid, inv_n, mean_dst);
            }
            let max_imp = toks
                .iter()
                .map(|&tid| self.tok_imp.get(usize::from(tid)).copied().unwrap_or(0.0))
                .fold(f32::NEG_INFINITY, f32::max);
            let mut weights = Vec::with_capacity(toks.len());
            let mut w_sum = 0.0_f32;
            for &tid in &toks {
                let imp = self.tok_imp.get(usize::from(tid)).copied().unwrap_or(0.0);
                let w = (imp - max_imp).exp();
                weights.push(w);
                w_sum += w;
            }
            let inv_w = if w_sum > 0.0 { 1.0 / w_sum } else { inv_n };
            let att_dst = &mut emb_att[i * e_dim..(i + 1) * e_dim];
            for (&tid, w) in toks.iter().zip(weights.iter()) {
                self.add_tok_emb(tid, w * inv_w, att_dst);
            }
        }

        let ttoks = self.tok.encode_lower_cached(title, 32, &mut bpe_cache);
        let mut t_mean = vec![0.0_f32; e_dim];
        if !ttoks.is_empty() {
            let inv_n = 1.0 / (ttoks.len() as f32);
            for &tid in &ttoks {
                self.add_tok_emb(tid, inv_n, &mut t_mean);
            }
        }
        l2_normalize(&mut t_mean);

        let mut en = emb_mean.clone();
        for row in en.chunks_exact_mut(e_dim) {
            l2_normalize(row);
        }

        let mut cos_feats = vec![0.0_f32; t_len * NUM_COS_FEATS];
        let mut win_buf = vec![0.0_f32; e_dim];
        for i in 0..t_len {
            let en_i = &en[i * e_dim..(i + 1) * e_dim];
            let cf = &mut cos_feats[i * NUM_COS_FEATS..(i + 1) * NUM_COS_FEATS];
            cf[0] = dot_f32(en_i, &t_mean);
            if i > 0 {
                cf[1] = dot_f32(en_i, &en[(i - 1) * e_dim..i * e_dim]);
                let lo = i.saturating_sub(5);
                mean_window(&emb_mean, lo, i, e_dim, &mut win_buf);
                l2_normalize(&mut win_buf);
                cf[3] = dot_f32(en_i, &win_buf);
            }
            if i + 1 < t_len {
                cf[2] = dot_f32(en_i, &en[(i + 1) * e_dim..(i + 2) * e_dim]);
                let hi = (i + 6).min(t_len);
                mean_window(&emb_mean, i + 1, hi, e_dim, &mut win_buf);
                l2_normalize(&mut win_buf);
                cf[4] = dot_f32(en_i, &win_buf);
            }
        }

        // Concatenate [emb_mean, emb_att, sf, cos_feats] -> [T, in_dim].
        let in_dim = e_dim * 2 + NUM_STATIC_FEATS + NUM_COS_FEATS;
        let mut x_in = vec![0.0_f32; t_len * in_dim];
        for i in 0..t_len {
            let dst = &mut x_in[i * in_dim..(i + 1) * in_dim];
            dst[..e_dim].copy_from_slice(&emb_mean[i * e_dim..(i + 1) * e_dim]);
            dst[e_dim..2 * e_dim].copy_from_slice(&emb_att[i * e_dim..(i + 1) * e_dim]);
            dst[2 * e_dim..2 * e_dim + NUM_STATIC_FEATS]
                .copy_from_slice(&sf[i * NUM_STATIC_FEATS..(i + 1) * NUM_STATIC_FEATS]);
            dst[2 * e_dim + NUM_STATIC_FEATS..]
                .copy_from_slice(&cos_feats[i * NUM_COS_FEATS..(i + 1) * NUM_COS_FEATS]);
        }

        // Input projection + LayerNorm + GELU.
        let mut x = linear_batch(&x_in, t_len, in_dim, &self.in_w, &self.in_b, self.d_model);
        layernorm_gelu_inplace(&mut x, self.d_model, &self.in_nw, &self.in_nb);

        // 4 Residual dilated Conv1d blocks (dilations 1, 2, 4, 8).
        let mut conv_y = vec![0.0_f32; t_len * self.d_model];
        for blk in &self.convs {
            conv1d_block(&x, t_len, self.d_model, blk, &mut conv_y);
            layernorm_gelu_inplace(&mut conv_y, self.d_model, &blk.norm_w, &blk.norm_b);
            for (xv, &yv) in x.iter_mut().zip(conv_y.iter()) {
                *xv += yv;
            }
        }

        // 2-layer Bidirectional GRU with residual connection h2 + h1.
        let h1 = run_bigru(&x, t_len, &self.gru1, self.gru_h);
        let mut h2 = run_bigru(&h1, t_len, &self.gru2, self.gru_h);
        for (a, &b) in h2.iter_mut().zip(h1.iter()) {
            *a += b;
        }
        layernorm_inplace(&mut h2, 2 * self.gru_h, &self.out_nw, &self.out_nb);

        // Classification head: head1 + GELU -> head2.
        let mut h = linear_batch(&h2, t_len, 2 * self.gru_h, &self.h1_w, &self.h1_b, HEAD1_OUT);
        for v in &mut h {
            *v = gelu(*v);
        }
        let emissions = linear_batch(&h, t_len, HEAD1_OUT, &self.h2_w, &self.h2_b, NUM_TAGS);
        (aug, emissions)
    }

    /// Runs full end-to-end prediction: emissions + bias adjustment + BIO-17 CRF Viterbi +
    /// post-processed SponsorBlock segments.
    pub fn predict(
        &self,
        raw_cues: &[RawCue],
        duration: f64,
        title: &str,
        chapters: &[Chapter],
        channel: &str,
    ) -> (Vec<AugCue>, Vec<f32>, Vec<usize>, Vec<DecodedSegment>) {
        let (aug, emissions) = self.forward_emissions(raw_cues, duration, title, chapters, channel);
        let t_len = aug.len();
        if t_len == 0 {
            return (aug, emissions, Vec::new(), Vec::new());
        }
        let mut em_adj = emissions.clone();
        for row in em_adj.chunks_exact_mut(NUM_TAGS) {
            for c in 0..NUM_CATS {
                let bias = self.cat_bias[c];
                row[1 + 2 * c] += bias;
                row[2 + 2 * c] += bias;
            }
        }
        let path = viterbi_decode(&em_adj, t_len, &self.crf_trans, &self.crf_start, &self.crf_end);
        let segs = decode_tags_to_segments(&aug, &path, &em_adj, &self.min_dur, &self.merge_gap);
        (aug, emissions, path, segs)
    }
}

#[cfg(test)]
#[path = "sb_v5_tests.rs"]
mod tests;
