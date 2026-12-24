//! KV-cached 4-layer T5 decoder with beam search (`beam = 3`, length penalty, repetition penalty,
//! no-repeat 3-gram blocking, and immediate stutter guard) for `youpipe_title_t5_v5.bin`.

use crate::sb_v5_ops::dot_f32;
use crate::title_t5_model::TitleT5Model;
use crate::title_t5_ops::{log_softmax_inplace, rms_norm_batch, softmax_inplace, t5_rel_bucket};
use crate::title_t5_tok::{BYTE_OFFSET, EOS_ID, ORIG_ID, PAD_ID, PIECE_OFFSET, UNK_ID};

/// Beam-search decoding hyperparameters verified 10/10 against `golden_title_t5.json`.
#[derive(Debug, Clone, Copy)]
pub struct BeamConfig {
    /// Number of beams kept per step (`3`).
    pub beam_size: usize,
    /// Maximum newly generated tokens (`36`).
    pub max_new: usize,
    /// Wu et al. length penalty exponent (`0.85`).
    pub length_penalty: f32,
    /// N-gram size blocked from repeating (`3`).
    pub no_repeat_ngram: usize,
    /// Multiplicative penalty on negative log-probs of previously generated pieces (`1.15`).
    pub rep_penalty: f32,
}

impl Default for BeamConfig {
    fn default() -> Self {
        Self {
            beam_size: 3,
            max_new: 36,
            length_penalty: 0.85,
            no_repeat_ngram: 3,
            rep_penalty: 1.15,
        }
    }
}

/// Precomputed cross-attention keys and values `[n_heads, S, d_kv]` for one decoder layer.
struct CrossKvLayer {
    k: Vec<f32>,
    v: Vec<f32>,
}

/// Self-attention KV cache for one beam across all decoder layers.
#[derive(Clone)]
struct BeamSelfKv {
    /// Per layer: `[n_heads, max_new, d_kv]`.
    k: Vec<Vec<f32>>,
    v: Vec<Vec<f32>>,
}

impl BeamSelfKv {
    fn new(n_dec: usize, n_heads: usize, max_new: usize, d_kv: usize) -> Self {
        let len = n_heads * max_new * d_kv;
        Self { k: vec![vec![0.0_f32; len]; n_dec], v: vec![vec![0.0_f32; len]; n_dec] }
    }

    fn copy_prefix_from(
        &mut self,
        src: &Self,
        n_heads: usize,
        max_new: usize,
        d_kv: usize,
        steps: usize,
    ) {
        let span = steps * d_kv;
        for layer in 0..self.k.len() {
            for h in 0..n_heads {
                let off = h * max_new * d_kv;
                self.k[layer][off..off + span].copy_from_slice(&src.k[layer][off..off + span]);
                self.v[layer][off..off + span].copy_from_slice(&src.v[layer][off..off + span]);
            }
        }
    }
}

struct Beam {
    score: f64,
    seq: Vec<u16>,
    finished: bool,
}

fn precompute_cross_kv(model: &TitleT5Model, enc_mem: &[f32], s_len: usize) -> Vec<CrossKvLayer> {
    let inner = model.n_heads * model.d_kv;
    let mut k_flat = vec![0.0_f32; s_len * inner];
    let mut v_flat = vec![0.0_f32; s_len * inner];
    let mut out = Vec::with_capacity(model.dec_blocks.len());

    for blk in &model.dec_blocks {
        blk.ck.matmul_batch(enc_mem, s_len, &mut k_flat);
        blk.cv.matmul_batch(enc_mem, s_len, &mut v_flat);
        let mut k_h = vec![0.0_f32; model.n_heads * s_len * model.d_kv];
        let mut v_h = vec![0.0_f32; model.n_heads * s_len * model.d_kv];
        for s in 0..s_len {
            for h in 0..model.n_heads {
                let src_off = s * inner + h * model.d_kv;
                let dst_off = (h * s_len + s) * model.d_kv;
                k_h[dst_off..dst_off + model.d_kv]
                    .copy_from_slice(&k_flat[src_off..src_off + model.d_kv]);
                v_h[dst_off..dst_off + model.d_kv]
                    .copy_from_slice(&v_flat[src_off..src_off + model.d_kv]);
            }
        }
        out.push(CrossKvLayer { k: k_h, v: v_h });
    }
    out
}

/// Runs one KV-cached decoding step for `active_tokens` (one per active beam), returning
/// flattened logits `[active_tokens.len() * vocab_size]`.
#[allow(clippy::too_many_arguments)]
fn decode_step_batch(
    model: &TitleT5Model,
    active_tokens: &[u16],
    active_beams: &[usize],
    step: usize,
    max_new: usize,
    s_len: usize,
    cross_kv: &[CrossKvLayer],
    self_kvs: &mut [BeamSelfKv],
) -> Vec<f32> {
    let b_cnt = active_tokens.len();
    let d_model = model.d_model;
    let n_heads = model.n_heads;
    let d_kv = model.d_kv;
    let inner = n_heads * d_kv;

    let mut x = vec![0.0_f32; b_cnt * d_model];
    for (bi, &tok) in active_tokens.iter().enumerate() {
        model.shared.embed_row(usize::from(tok), &mut x[bi * d_model..(bi + 1) * d_model]);
    }

    let mut h_norm = vec![0.0_f32; b_cnt * d_model];
    let mut sq = vec![0.0_f32; b_cnt * inner];
    let mut sk = vec![0.0_f32; b_cnt * inner];
    let mut sv = vec![0.0_f32; b_cnt * inner];
    let mut attn_cat = vec![0.0_f32; b_cnt * inner];
    let mut proj = vec![0.0_f32; b_cnt * d_model];
    let mut ff_mid = vec![0.0_f32; b_cnt * model.d_ff];

    // Precompute causal relative bias for query position `step` attending to keys `0..=step`.
    let rel_table = &model.dec_rel_bias;
    let kv_len = step + 1;
    let mut step_rel_bias = vec![0.0_f32; n_heads * kv_len];
    for p in 0..kv_len {
        let bucket = t5_rel_bucket((p as i32) - (step as i32), false);
        for h in 0..n_heads {
            step_rel_bias[h * kv_len + p] = rel_table[bucket * n_heads + h];
        }
    }
    let mut scores = vec![0.0_f32; kv_len.max(s_len)];

    for (layer_idx, blk) in model.dec_blocks.iter().enumerate() {
        // 1. Causal self-attention with KV cache.
        rms_norm_batch(&x, &blk.norm1, d_model, &mut h_norm);
        blk.sq.matmul_batch(&h_norm, b_cnt, &mut sq);
        blk.sk.matmul_batch(&h_norm, b_cnt, &mut sk);
        blk.sv.matmul_batch(&h_norm, b_cnt, &mut sv);

        for (bi, &beam_slot) in active_beams.iter().enumerate() {
            let kv = &mut self_kvs[beam_slot];
            let k_layer = &mut kv.k[layer_idx];
            let v_layer = &mut kv.v[layer_idx];
            for h in 0..n_heads {
                let dst_step = (h * max_new + step) * d_kv;
                let src_h = bi * inner + h * d_kv;
                k_layer[dst_step..dst_step + d_kv].copy_from_slice(&sk[src_h..src_h + d_kv]);
                v_layer[dst_step..dst_step + d_kv].copy_from_slice(&sv[src_h..src_h + d_kv]);

                let q_vec = &sq[src_h..src_h + d_kv];
                let head_base = h * max_new * d_kv;
                let bias_h = &step_rel_bias[h * kv_len..(h + 1) * kv_len];
                let sc = &mut scores[..kv_len];
                for p in 0..kv_len {
                    let k_vec = &k_layer[head_base + p * d_kv..head_base + (p + 1) * d_kv];
                    sc[p] = dot_f32(q_vec, k_vec) + bias_h[p];
                }
                softmax_inplace(sc);

                let out_h = &mut attn_cat[src_h..src_h + d_kv];
                out_h.fill(0.0);
                for (p, &prob) in sc.iter().enumerate() {
                    let v_vec = &v_layer[head_base + p * d_kv..head_base + (p + 1) * d_kv];
                    for (d, &vv) in out_h.iter_mut().zip(v_vec.iter()) {
                        *d += prob * vv;
                    }
                }
            }
        }
        blk.so.matmul_batch(&attn_cat, b_cnt, &mut proj);
        for (xv, &pv) in x.iter_mut().zip(proj.iter()) {
            *xv += pv;
        }

        // 2. Cross-attention against precomputed encoder K/V (no relative bias).
        rms_norm_batch(&x, &blk.norm2, d_model, &mut h_norm);
        blk.cq.matmul_batch(&h_norm, b_cnt, &mut sq);
        let ckv = &cross_kv[layer_idx];
        for bi in 0..b_cnt {
            for h in 0..n_heads {
                let src_h = bi * inner + h * d_kv;
                let q_vec = &sq[src_h..src_h + d_kv];
                let head_base = h * s_len * d_kv;
                let sc = &mut scores[..s_len];
                for (s, sc_slot) in sc.iter_mut().enumerate() {
                    let k_vec = &ckv.k[head_base + s * d_kv..head_base + (s + 1) * d_kv];
                    *sc_slot = dot_f32(q_vec, k_vec);
                }
                softmax_inplace(sc);

                let out_h = &mut attn_cat[src_h..src_h + d_kv];
                out_h.fill(0.0);
                for (s, &prob) in sc.iter().enumerate() {
                    let v_vec = &ckv.v[head_base + s * d_kv..head_base + (s + 1) * d_kv];
                    for (d, &vv) in out_h.iter_mut().zip(v_vec.iter()) {
                        *d += prob * vv;
                    }
                }
            }
        }
        blk.co.matmul_batch(&attn_cat, b_cnt, &mut proj);
        for (xv, &pv) in x.iter_mut().zip(proj.iter()) {
            *xv += pv;
        }

        // 3. ReLU FFN.
        rms_norm_batch(&x, &blk.norm3, d_model, &mut h_norm);
        blk.wi.matmul_batch(&h_norm, b_cnt, &mut ff_mid);
        for v in &mut ff_mid {
            if *v < 0.0 {
                *v = 0.0;
            }
        }
        blk.wo.matmul_batch(&ff_mid, b_cnt, &mut proj);
        for (xv, &pv) in x.iter_mut().zip(proj.iter()) {
            *xv += pv;
        }
    }

    // Final decoder RMSNorm + T5 tied LM head scaling (d_model^-0.5).
    rms_norm_batch(&x, &model.dec_norm, d_model, &mut h_norm);
    let scale = (d_model as f32).powf(-0.5);
    for v in &mut h_norm {
        *v *= scale;
    }
    let mut logits = vec![0.0_f32; b_cnt * model.vocab_size];
    model.shared.lm_head_batch(&h_norm, b_cnt, &mut logits);
    logits
}

fn block_ngrams_inplace(log_p: &mut [f32], seq: &[u16], n: usize) {
    let len = seq.len();
    if len < n {
        return;
    }
    let prefix = &seq[len - (n - 1)..];
    for i in 0..=(len - n) {
        if &seq[i..i + (n - 1)] == prefix {
            let blocked = usize::from(seq[i + n - 1]);
            if blocked < log_p.len() {
                log_p[blocked] = -1e9;
            }
        }
    }
}

fn top_k_indices(vals: &[f32], k: usize) -> Vec<(usize, f32)> {
    let mut best: Vec<(usize, f32)> = Vec::with_capacity(k + 1);
    for (idx, &v) in vals.iter().enumerate() {
        if best.len() < k || v > best.last().map_or(f32::NEG_INFINITY, |x| x.1) {
            best.push((idx, v));
            best.sort_by(|a, b| b.1.total_cmp(&a.1));
            if best.len() > k {
                best.pop();
            }
        }
    }
    best
}

/// Computes step-0 decoder logits for `<pad>` given `enc_mem` (used for golden logit verification).
pub fn first_step_logits(model: &TitleT5Model, enc_mem: &[f32], s_len: usize) -> Vec<f32> {
    let cross_kv = precompute_cross_kv(model, enc_mem, s_len);
    let mut self_kvs = vec![BeamSelfKv::new(model.n_dec, model.n_heads, 1, model.d_kv)];
    decode_step_batch(model, &[PAD_ID], &[0], 0, 1, s_len, &cross_kv, &mut self_kvs)
}

/// Runs KV-cached beam search decoding and returns `(best_token_ids_without_pad_or_eos, decoded_text)`.
pub fn beam_decode(
    model: &TitleT5Model,
    enc_mem: &[f32],
    s_len: usize,
    cfg: BeamConfig,
) -> (Vec<u16>, String) {
    let k_beams = cfg.beam_size.max(1);
    let max_new = cfg.max_new.max(1);
    let vocab = model.vocab_size;

    let cross_kv = precompute_cross_kv(model, enc_mem, s_len);
    let mut self_kvs: Vec<BeamSelfKv> = (0..k_beams)
        .map(|_| BeamSelfKv::new(model.n_dec, model.n_heads, max_new, model.d_kv))
        .collect();
    let mut next_kvs = self_kvs.clone();

    let mut beams = vec![Beam { score: 0.0, seq: vec![PAD_ID], finished: false }];

    for step in 0..max_new {
        let mut active_tokens = Vec::with_capacity(beams.len());
        let mut active_slots = Vec::with_capacity(beams.len());
        for (slot, b) in beams.iter().enumerate() {
            if !b.finished {
                active_tokens.push(*b.seq.last().unwrap_or(&PAD_ID));
                active_slots.push(slot);
            }
        }
        if active_tokens.is_empty() {
            break;
        }

        let mut logits = decode_step_batch(
            model,
            &active_tokens,
            &active_slots,
            step,
            max_new,
            s_len,
            &cross_kv,
            &mut self_kvs,
        );

        let mut cands: Vec<(f64, Vec<u16>, bool, usize)> = Vec::with_capacity(k_beams * k_beams);
        let mut active_cursor = 0usize;

        for (slot, b) in beams.iter().enumerate() {
            if b.finished {
                let mut ns = b.seq.clone();
                ns.push(EOS_ID);
                cands.push((b.score, ns, true, slot));
                continue;
            }
            let row = &mut logits[active_cursor * vocab..(active_cursor + 1) * vocab];
            active_cursor += 1;

            log_softmax_inplace(row);
            row[usize::from(PAD_ID)] = -1e9;
            row[usize::from(UNK_ID)] = -1e9;
            for slot in &mut row[usize::from(ORIG_ID)..usize::from(BYTE_OFFSET)] {
                *slot = -1e9;
            }
            if step == 0 {
                row[usize::from(EOS_ID)] = -1e9;
            }

            // Repetition penalty once per unique previously generated piece token.
            if (cfg.rep_penalty - 1.0).abs() > f32::EPSILON && b.seq.len() > 1 {
                let mut seen: Vec<u16> =
                    b.seq[1..].iter().copied().filter(|&t| t >= PIECE_OFFSET).collect();
                seen.sort_unstable();
                seen.dedup();
                for t in seen {
                    let idx = usize::from(t);
                    if idx < vocab {
                        row[idx] *= cfg.rep_penalty;
                    }
                }
            }
            if cfg.no_repeat_ngram >= 2 && b.seq.len() >= cfg.no_repeat_ngram {
                block_ngrams_inplace(row, &b.seq, cfg.no_repeat_ngram);
            }
            if b.seq.len() >= 2 {
                let last = b.seq[b.seq.len() - 1];
                if last >= PIECE_OFFSET && usize::from(last) < vocab {
                    row[usize::from(last)] -= 3.0;
                }
            }

            for (tok_idx, lp) in top_k_indices(row, k_beams) {
                let tok = tok_idx as u16;
                let mut ns = b.seq.clone();
                ns.push(tok);
                cands.push((b.score + f64::from(lp), ns, tok == EOS_ID, slot));
            }
        }

        cands.sort_by(|a, b| b.0.total_cmp(&a.0));
        cands.truncate(k_beams);

        let all_finished = cands.iter().all(|c| c.2);
        let mut next_beams = Vec::with_capacity(cands.len());
        for (new_slot, (score, seq, finished, parent_slot)) in cands.into_iter().enumerate() {
            if !all_finished {
                next_kvs[new_slot].copy_prefix_from(
                    &self_kvs[parent_slot],
                    model.n_heads,
                    max_new,
                    model.d_kv,
                    step + 1,
                );
            }
            next_beams.push(Beam { score, seq, finished });
        }
        std::mem::swap(&mut self_kvs, &mut next_kvs);
        beams = next_beams;

        if all_finished {
            break;
        }
    }

    let mut best_val = f64::NEG_INFINITY;
    let mut best_seq: Vec<u16> = Vec::new();
    for b in &beams {
        let raw = if b.seq.len() > 1 { &b.seq[1..] } else { &[] };
        let cut = match raw.iter().position(|&t| t == EOS_ID) {
            Some(pos) => &raw[..pos],
            None => raw,
        };
        let lp = ((5.0 + cut.len().max(1) as f64) / 6.0).powf(f64::from(cfg.length_penalty));
        let val = b.score / lp;
        if val > best_val {
            best_val = val;
            best_seq = cut.to_vec();
        }
    }
    let text = model.tok.decode(&best_seq);
    (best_seq, text)
}
