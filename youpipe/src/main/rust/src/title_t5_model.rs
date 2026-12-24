//! Pure-CPU Rust inference engine for `youpipe_title_t5_v5.bin` (Pretrained `t5-efficient-mini`
//! DeArrow Clickbait Gate + Honest Title Rewriter).

use std::sync::{Arc, Mutex, OnceLock};

use serde::{Deserialize, Serialize};

use crate::sb_v5_ops::dot_f32;
use crate::title_t5_decode::{beam_decode, BeamConfig};
use crate::title_t5_load::parse_title_t5_model;
use crate::title_t5_ops::{
    rms_norm_batch, sigmoid_clamped, silu, softmax_inplace, t5_rel_bucket, Q4Matrix, Q8Matrix,
    T5Emb,
};
use crate::title_t5_tok::{
    extract_gate_surface_feats, PrunedUnigramTokenizer, CAP_ID, CHAP_ID, EOS_ID, MAX_INPUT_LEN,
    NUM_GATE_SURF,
};

static GLOBAL_TITLE_MODEL: OnceLock<Mutex<Option<Arc<TitleT5Model>>>> = OnceLock::new();

fn global_slot() -> &'static Mutex<Option<Arc<TitleT5Model>>> {
    GLOBAL_TITLE_MODEL.get_or_init(|| Mutex::new(None))
}

/// Loads and caches the global `youpipe_title_t5_v5.bin` model from raw asset bytes.
pub fn init_global_model(bytes: &[u8]) -> Result<(), String> {
    let model = Arc::new(TitleT5Model::from_bytes(bytes)?);
    let mut guard =
        global_slot().lock().map_err(|_| "title model cache lock poisoned".to_string())?;
    *guard = Some(model);
    Ok(())
}

/// JSON request accepted by `rewrite_json` / `YouPipeNative.rewriteTitleJson`.
#[derive(Debug, Deserialize)]
pub struct RewriteTitleRequest {
    /// Original YouTube video title.
    #[serde(alias = "origTitle")]
    pub orig_title: String,
    /// Optional channel / uploader display name.
    #[serde(default)]
    pub channel: String,
    /// Optional watch-page chapter titles.
    #[serde(default)]
    pub chapters: Vec<String>,
    /// Optional watch-page opening transcript (~950 chars).
    #[serde(default)]
    pub opening: String,
    /// Optional gate probability threshold override (defaults to `gate_threshold_hi_prec = 0.770`).
    #[serde(default)]
    pub threshold: Option<f32>,
}

/// Payload returned inside `{"ok": true, "data": ...}` from `rewrite_json`.
#[derive(Debug, Serialize, Deserialize)]
pub struct RewriteTitleResult {
    /// Clickbait gate probability in `[0, 1]`.
    #[serde(rename = "gateProb")]
    pub gate_prob: f32,
    /// Whether the title cleared the gate threshold and yielded a meaningfully different rewrite.
    #[serde(rename = "shouldRewrite")]
    pub should_rewrite: bool,
    /// Rewritten honest title when `should_rewrite` is true, else `null`.
    #[serde(rename = "honestTitle")]
    pub honest_title: Option<String>,
}

/// Runs the two-stage clickbait gate + T5 honest title rewriter using the cached global model
/// and returns a JSON envelope: `{"ok":true,"data":{...}}` or `{"ok":false,"error":"..."}`.
pub fn rewrite_json(input_json: &str) -> String {
    let model = {
        let Ok(guard) = global_slot().lock() else {
            return serde_json::json!({ "ok": false, "error": "title model cache lock poisoned" })
                .to_string();
        };
        guard.clone()
    };
    let Some(model) = model else {
        return serde_json::json!({ "ok": false, "error": "Title T5 v5 model not initialized" })
            .to_string();
    };
    let req: RewriteTitleRequest = match serde_json::from_str(input_json) {
        Ok(r) => r,
        Err(e) => {
            return serde_json::json!({ "ok": false, "error": format!("invalid input JSON: {e}") })
                .to_string();
        }
    };
    let res = model.rewrite_title(
        &req.orig_title,
        &req.channel,
        &req.chapters,
        &req.opening,
        req.threshold,
    );
    serde_json::json!({ "ok": true, "data": res }).to_string()
}

/// One T5 encoder transformer block.
pub struct EncBlock {
    pub(crate) norm1: Vec<f32>,
    pub(crate) q: Q4Matrix,
    pub(crate) k: Q4Matrix,
    pub(crate) v: Q4Matrix,
    pub(crate) o: Q4Matrix,
    pub(crate) norm2: Vec<f32>,
    pub(crate) wi: Q4Matrix,
    pub(crate) wo: Q4Matrix,
}

/// One T5 decoder transformer block.
pub struct DecBlock {
    pub(crate) norm1: Vec<f32>,
    pub(crate) sq: Q4Matrix,
    pub(crate) sk: Q4Matrix,
    pub(crate) sv: Q4Matrix,
    pub(crate) so: Q4Matrix,
    pub(crate) norm2: Vec<f32>,
    pub(crate) cq: Q4Matrix,
    pub(crate) ck: Q4Matrix,
    pub(crate) cv: Q4Matrix,
    pub(crate) co: Q4Matrix,
    pub(crate) norm3: Vec<f32>,
    pub(crate) wi: Q4Matrix,
    pub(crate) wo: Q4Matrix,
}

/// Loaded `youpipe_title_t5_v5.bin` model ready for pure-CPU inference.
pub struct TitleT5Model {
    pub(crate) vocab_size: usize,
    pub(crate) d_model: usize,
    pub(crate) n_heads: usize,
    pub(crate) d_kv: usize,
    pub(crate) d_ff: usize,
    pub(crate) n_dec: usize,
    /// Default high-precision gate threshold (`0.770`).
    pub gate_threshold_hi_prec: f32,
    /// Balanced F1 gate threshold (`0.345`).
    pub gate_threshold_bal: f32,
    /// Pruned SentencePiece Unigram tokenizer.
    pub tok: PrunedUnigramTokenizer,
    pub(crate) shared: T5Emb,
    pub(crate) enc_rel_bias: Vec<f32>,
    pub(crate) enc_blocks: Vec<EncBlock>,
    pub(crate) enc_norm: Vec<f32>,
    pub(crate) dec_rel_bias: Vec<f32>,
    pub(crate) dec_blocks: Vec<DecBlock>,
    pub(crate) dec_norm: Vec<f32>,
    pub(crate) gate_mu: Vec<f32>,
    pub(crate) gate_inv_sd: Vec<f32>,
    pub(crate) gate_fc1_w: Q8Matrix,
    pub(crate) gate_fc1_b: Vec<f32>,
    pub(crate) gate_fc2_w: Vec<f32>,
    pub(crate) gate_fc2_b: f32,
}

impl TitleT5Model {
    /// Parses `youpipe_title_t5_v5.bin` bytes without panicking on malformed or truncated inputs.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, String> {
        parse_title_t5_model(bytes)
    }

    /// Runs the 4-layer bidirectional T5 encoder and returns `[src_ids.len() * d_model]`.
    pub fn encode(&self, src_ids: &[u16]) -> Vec<f32> {
        let s_len = src_ids.len();
        let d_model = self.d_model;
        if s_len == 0 {
            return Vec::new();
        }
        let n_heads = self.n_heads;
        let d_kv = self.d_kv;
        let inner = n_heads * d_kv;

        let mut x = vec![0.0_f32; s_len * d_model];
        for (i, &tid) in src_ids.iter().enumerate() {
            let idx = usize::from(tid).min(self.vocab_size - 1);
            self.shared.embed_row(idx, &mut x[i * d_model..(i + 1) * d_model]);
        }

        // Precompute bidirectional relative position bias [n_heads, S, S].
        let mut pos_bias = vec![0.0_f32; n_heads * s_len * s_len];
        for q_pos in 0..s_len {
            for k_pos in 0..s_len {
                let bucket = t5_rel_bucket((k_pos as i32) - (q_pos as i32), true);
                for h in 0..n_heads {
                    pos_bias[(h * s_len + q_pos) * s_len + k_pos] =
                        self.enc_rel_bias[bucket * n_heads + h];
                }
            }
        }

        let mut h_norm = vec![0.0_f32; s_len * d_model];
        let mut q = vec![0.0_f32; s_len * inner];
        let mut k = vec![0.0_f32; s_len * inner];
        let mut v = vec![0.0_f32; s_len * inner];
        let mut k_h = vec![0.0_f32; n_heads * s_len * d_kv];
        let mut v_h = vec![0.0_f32; n_heads * s_len * d_kv];
        let mut attn_cat = vec![0.0_f32; s_len * inner];
        let mut proj = vec![0.0_f32; s_len * d_model];
        let mut ff_mid = vec![0.0_f32; s_len * self.d_ff];
        let mut scores = vec![0.0_f32; s_len];

        for blk in &self.enc_blocks {
            rms_norm_batch(&x, &blk.norm1, d_model, &mut h_norm);
            blk.q.matmul_batch(&h_norm, s_len, &mut q);
            blk.k.matmul_batch(&h_norm, s_len, &mut k);
            blk.v.matmul_batch(&h_norm, s_len, &mut v);

            for s in 0..s_len {
                for h in 0..n_heads {
                    let src = s * inner + h * d_kv;
                    let dst = (h * s_len + s) * d_kv;
                    k_h[dst..dst + d_kv].copy_from_slice(&k[src..src + d_kv]);
                    v_h[dst..dst + d_kv].copy_from_slice(&v[src..src + d_kv]);
                }
            }

            for h in 0..n_heads {
                let h_kv_base = h * s_len * d_kv;
                for q_pos in 0..s_len {
                    let q_vec = &q[q_pos * inner + h * d_kv..q_pos * inner + (h + 1) * d_kv];
                    let bias_row =
                        &pos_bias[(h * s_len + q_pos) * s_len..(h * s_len + q_pos + 1) * s_len];
                    for (k_pos, sc) in scores.iter_mut().enumerate() {
                        let k_vec = &k_h[h_kv_base + k_pos * d_kv..h_kv_base + (k_pos + 1) * d_kv];
                        *sc = dot_f32(q_vec, k_vec) + bias_row[k_pos];
                    }
                    softmax_inplace(&mut scores);

                    let out_h =
                        &mut attn_cat[q_pos * inner + h * d_kv..q_pos * inner + (h + 1) * d_kv];
                    out_h.fill(0.0);
                    for (k_pos, &prob) in scores.iter().enumerate() {
                        let v_vec = &v_h[h_kv_base + k_pos * d_kv..h_kv_base + (k_pos + 1) * d_kv];
                        for (d, &vv) in out_h.iter_mut().zip(v_vec.iter()) {
                            *d += prob * vv;
                        }
                    }
                }
            }

            blk.o.matmul_batch(&attn_cat, s_len, &mut proj);
            for (xv, &pv) in x.iter_mut().zip(proj.iter()) {
                *xv += pv;
            }

            rms_norm_batch(&x, &blk.norm2, d_model, &mut h_norm);
            blk.wi.matmul_batch(&h_norm, s_len, &mut ff_mid);
            for val in &mut ff_mid {
                if *val < 0.0 {
                    *val = 0.0;
                }
            }
            blk.wo.matmul_batch(&ff_mid, s_len, &mut proj);
            for (xv, &pv) in x.iter_mut().zip(proj.iter()) {
                *xv += pv;
            }
        }

        let mut mem = vec![0.0_f32; s_len * d_model];
        rms_norm_batch(&x, &self.enc_norm, d_model, &mut mem);
        mem
    }

    /// Evaluates the leak-free standardized int8 clickbait gate on `enc_mem`.
    pub fn gate_prob(&self, enc_mem: &[f32], src_ids: &[u16], orig_title: &str) -> f32 {
        let s_len = src_ids.len();
        if s_len == 0 {
            return 0.0;
        }
        let d = self.d_model;
        let mut te = s_len;
        for (i, &tid) in src_ids.iter().enumerate() {
            if tid == CHAP_ID || tid == CAP_ID || tid == EOS_ID {
                te = i.max(1);
                break;
            }
        }
        let inv_te = 1.0 / (te as f32);
        let mut mean_pool = vec![0.0_f32; d];
        let mut max_pool = vec![f32::NEG_INFINITY; d];
        for i in 0..te {
            let row = &enc_mem[i * d..(i + 1) * d];
            for j in 0..d {
                mean_pool[j] += row[j];
                if row[j] > max_pool[j] {
                    max_pool[j] = row[j];
                }
            }
        }
        for v in &mut mean_pool {
            *v *= inv_te;
        }

        let surf = extract_gate_surface_feats(orig_title);
        let gate_in = 3 * d + NUM_GATE_SURF;
        let mut feat = Vec::with_capacity(gate_in);
        feat.extend_from_slice(&enc_mem[..d]);
        feat.extend_from_slice(&mean_pool);
        feat.extend_from_slice(&max_pool);
        feat.extend_from_slice(&surf);

        for ((fv, &mu), &inv_sd) in
            feat.iter_mut().zip(self.gate_mu.iter()).zip(self.gate_inv_sd.iter())
        {
            *fv = (*fv - mu) * inv_sd;
        }

        let gate_h = self.gate_fc1_w.out_f;
        let mut h = vec![0.0_f32; gate_h];
        self.gate_fc1_w.matmul_batch(&feat, 1, &mut h);
        for (hv, &b) in h.iter_mut().zip(self.gate_fc1_b.iter()) {
            *hv = silu(*hv + b);
        }
        let logit = dot_f32(&self.gate_fc2_w, &h) + self.gate_fc2_b;
        sigmoid_clamped(logit)
    }

    /// Runs beam-search decoding on an encoded memory buffer.
    pub fn decode(&self, enc_mem: &[f32], s_len: usize) -> (Vec<u16>, String) {
        beam_decode(self, enc_mem, s_len, BeamConfig::default())
    }

    /// Two-stage production entry point: evaluates the high-precision feed-only `(orig_title, channel)`
    /// gate first; only when `gate_prob >= threshold` does it encode any watch-page context and run
    /// the beam=3 T5 decoder.
    pub fn rewrite_title(
        &self,
        orig_title: &str,
        channel: &str,
        chapters: &[String],
        opening: &str,
        threshold: Option<f32>,
    ) -> RewriteTitleResult {
        if orig_title.trim().is_empty() {
            return RewriteTitleResult {
                gate_prob: 0.0,
                should_rewrite: false,
                honest_title: None,
            };
        }
        let thresh = threshold.unwrap_or(self.gate_threshold_hi_prec);

        // Stage 1: fast feed-only gate screening on (title + channel).
        let feed_ids = self.tok.encode_input(orig_title, channel, &[], "", MAX_INPUT_LEN);
        let feed_mem = self.encode(&feed_ids);
        let gate_prob = self.gate_prob(&feed_mem, &feed_ids, orig_title);
        if gate_prob < thresh {
            return RewriteTitleResult { gate_prob, should_rewrite: false, honest_title: None };
        }

        // Stage 2: decode using full watch-page context if provided, else reuse `feed_mem`.
        let has_ctx = chapters.iter().any(|c| !c.trim().is_empty()) || !opening.trim().is_empty();
        let (_, rewritten) = if has_ctx {
            let full_ids =
                self.tok.encode_input(orig_title, channel, chapters, opening, MAX_INPUT_LEN);
            let full_mem = self.encode(&full_ids);
            self.decode(&full_mem, full_ids.len())
        } else {
            self.decode(&feed_mem, feed_ids.len())
        };

        let meaningful = differs_meaningfully(orig_title, &rewritten);
        RewriteTitleResult {
            gate_prob,
            should_rewrite: meaningful,
            honest_title: meaningful.then_some(rewritten),
        }
    }
}

fn normalize_for_diff(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for (i, w) in s.split_whitespace().enumerate() {
        if i > 0 {
            out.push(' ');
        }
        out.push_str(&w.to_lowercase());
    }
    out
}

fn differs_meaningfully(orig: &str, rewritten: &str) -> bool {
    let clean = rewritten.trim();
    if clean.is_empty() {
        return false;
    }
    normalize_for_diff(orig) != normalize_for_diff(clean)
}

#[cfg(test)]
#[path = "title_t5_tests.rs"]
mod tests;
