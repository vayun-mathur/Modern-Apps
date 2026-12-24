//! Binary parser for `youpipe_title_t5_v5.bin` (`YPT50005` format v5).

use crate::sb_v5_ops::BinCursor;
use crate::title_t5_model::{DecBlock, EncBlock, TitleT5Model};
use crate::title_t5_ops::{Q4Matrix, Q8Matrix, T5Emb};
use crate::title_t5_tok::{PrunedUnigramTokenizer, NUM_GATE_SURF, PIECE_OFFSET};

const MAGIC: &[u8; 8] = b"YPT50005";
const EXPECTED_VERSION: u32 = 5;

/// Parses `youpipe_title_t5_v5.bin` bytes without panicking on malformed or truncated inputs.
pub fn parse_title_t5_model(bytes: &[u8]) -> Result<TitleT5Model, String> {
    let mut cur = BinCursor::new(bytes);
    let magic = cur.take(8)?;
    if magic != MAGIC {
        return Err("invalid youpipe_title_t5_v5 magic header".to_string());
    }
    let version = cur.u32()?;
    if version != EXPECTED_VERSION {
        return Err(format!("unsupported version {version}, expected {EXPECTED_VERSION}"));
    }
    let vocab_size = cur.u32()? as usize;
    let d_model = cur.u32()? as usize;
    let n_heads = cur.u32()? as usize;
    let d_kv = cur.u32()? as usize;
    let d_ff = cur.u32()? as usize;
    let n_enc = cur.u32()? as usize;
    let n_dec = cur.u32()? as usize;
    let body_gs = cur.u32()? as usize;
    let emb_bits = cur.u32()?;
    let emb_gs = cur.u32()? as usize;
    let num_gate_surf = cur.u32()? as usize;
    let gate_hidden = cur.u32()? as usize;
    let gate_threshold_hi_prec = cur.f32()?;
    let gate_threshold_bal = cur.f32()?;

    if vocab_size <= usize::from(PIECE_OFFSET) || vocab_size > usize::from(u16::MAX) {
        return Err(format!("invalid vocab_size {vocab_size}"));
    }
    if d_model == 0 || n_heads == 0 || d_kv == 0 || d_ff == 0 || n_enc == 0 || n_dec == 0 {
        return Err("invalid model dimensions in header".to_string());
    }
    if n_enc > 24 || n_dec > 24 || num_gate_surf != NUM_GATE_SURF || gate_hidden == 0 {
        return Err("unsupported layer or gate dimensions in header".to_string());
    }
    let hdim = n_heads.checked_mul(d_kv).ok_or("hdim overflow")?;

    // Pruned SentencePiece Unigram piece table.
    let n_pieces = vocab_size - usize::from(PIECE_OFFSET);
    let mut pieces = Vec::with_capacity(n_pieces);
    let mut scores = Vec::with_capacity(n_pieces);
    for _ in 0..n_pieces {
        let plen = usize::from(cur.u16()?);
        let sc = cur.f32()?;
        let pb = cur.take(plen)?.to_vec();
        pieces.push(pb);
        scores.push(sc);
    }
    let tok = PrunedUnigramTokenizer::new(pieces, &scores)?;

    // Tied shared embedding.
    let shared = match emb_bits {
        4 => T5Emb::Q4(Q4Matrix::read(&mut cur, vocab_size, d_model, emb_gs)?),
        8 => T5Emb::Q8(Q8Matrix::read(&mut cur, vocab_size, d_model)?),
        _ => return Err(format!("unsupported emb_bits {emb_bits}")),
    };

    // Encoder blocks.
    let mut enc_rel_bias = Vec::new();
    let mut enc_blocks = Vec::with_capacity(n_enc);
    for i in 0..n_enc {
        let norm1 = cur.f32_vec(d_model)?;
        let q = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let k = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let v = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let o = Q4Matrix::read(&mut cur, d_model, hdim, body_gs)?;
        if i == 0 {
            enc_rel_bias = cur.f32_vec(32 * n_heads)?;
        }
        let norm2 = cur.f32_vec(d_model)?;
        let wi = Q4Matrix::read(&mut cur, d_ff, d_model, body_gs)?;
        let wo = Q4Matrix::read(&mut cur, d_model, d_ff, body_gs)?;
        enc_blocks.push(EncBlock { norm1, q, k, v, o, norm2, wi, wo });
    }
    let enc_norm = cur.f32_vec(d_model)?;

    // Decoder blocks.
    let mut dec_rel_bias = Vec::new();
    let mut dec_blocks = Vec::with_capacity(n_dec);
    for i in 0..n_dec {
        let norm1 = cur.f32_vec(d_model)?;
        let sq = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let sk = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let sv = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let so = Q4Matrix::read(&mut cur, d_model, hdim, body_gs)?;
        if i == 0 {
            dec_rel_bias = cur.f32_vec(32 * n_heads)?;
        }
        let norm2 = cur.f32_vec(d_model)?;
        let cq = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let ck = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let cv = Q4Matrix::read(&mut cur, hdim, d_model, body_gs)?;
        let co = Q4Matrix::read(&mut cur, d_model, hdim, body_gs)?;
        let norm3 = cur.f32_vec(d_model)?;
        let wi = Q4Matrix::read(&mut cur, d_ff, d_model, body_gs)?;
        let wo = Q4Matrix::read(&mut cur, d_model, d_ff, body_gs)?;
        dec_blocks.push(DecBlock { norm1, sq, sk, sv, so, norm2, cq, ck, cv, co, norm3, wi, wo });
    }
    let dec_norm = cur.f32_vec(d_model)?;

    // Standardized int8 Clickbait Gate Head.
    let gate_in = 3 * d_model + num_gate_surf;
    let gate_mu = cur.f32_vec(gate_in)?;
    let gate_inv_sd = cur.f32_vec(gate_in)?;
    let gate_fc1_w = Q8Matrix::read(&mut cur, gate_hidden, gate_in)?;
    let gate_fc1_b = cur.f32_vec(gate_hidden)?;
    let gate_fc2_w = cur.f32_vec(gate_hidden)?;
    let gate_fc2_b = cur.f32()?;

    if cur.offset() != bytes.len() {
        return Err(format!(
            "trailing bytes in title model: consumed {} of {}",
            cur.offset(),
            bytes.len()
        ));
    }

    Ok(TitleT5Model {
        vocab_size,
        d_model,
        n_heads,
        d_kv,
        d_ff,
        n_dec,
        gate_threshold_hi_prec,
        gate_threshold_bal,
        tok,
        shared,
        enc_rel_bias,
        enc_blocks,
        enc_norm,
        dec_rel_bias,
        dec_blocks,
        dec_norm,
        gate_mu,
        gate_inv_sd,
        gate_fc1_w,
        gate_fc1_b,
        gate_fc2_w,
        gate_fc2_b,
    })
}
