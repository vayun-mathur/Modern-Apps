// `GemmaConfig` table inference, dynamic cache-sizing helpers, and PLE-free host embedding gathers.

impl GemmaConfig {
    /// Infer a [`GemmaConfig`] directly from a `GEMMA_MINI_TEXT` `.maml`'s tensor table plus the
    /// companion vocabulary and head-chunk counts.
    pub fn infer_from_offsets(
        offsets: &crate::weights::Offsets,
        vocab: u32,
        head_chunks: usize,
    ) -> Result<Self, String> {
        let t0 = offsets.tensor(FINAL_NORM)?;
        let t1 = offsets.tensor(ROTARY_LOCAL)?;
        let t2 = offsets.tensor(ROTARY_GLOBAL)?;
        if t0.rank != 1 || t1.rank != 2 || t2.rank != 2 {
            return Err("unexpected header tensor ranks in Gemma text table".into());
        }
        let d_model = t0.dims[0];
        let max_context = t1.dims[0];
        let head_dim = t1.dims[1];
        let global_head_dim = t2.dims[1];
        let has_value_norm = offsets.tensor(3).is_ok_and(|t3| t3.rank == 1 && t3.dims[0] == head_dim)
            && offsets.tensor(4).is_ok_and(|t4| t4.rank == 1 && t4.dims[0] == global_head_dim)
            && offsets.tensor(5).is_ok_and(|t5| t5.rank == 1 && t5.dims[0] == d_model);
        let shared = if has_value_norm { 5 } else { 3 };
        let q_norm0 = offsets.tensor(shared + 1)?;
        let q_proj0 = offsets.tensor(shared + 2)?;
        let k_proj0 = offsets.tensor(shared + 6)?;
        let gate0 = offsets.tensor(shared + 17)?;
        let dim0 = q_norm0.dims[0];
        if dim0 == 0 || q_proj0.dims[0] % dim0 != 0 || k_proj0.dims[0] % dim0 != 0 {
            return Err("invalid attention projection dimensions in layer 0".into());
        }
        let heads = q_proj0.dims[0] / dim0;
        let kv_heads = k_proj0.dims[0] / dim0;
        let ffn = gate0.dims[0];
        let (ple_dim, after_ple) = match offsets.tensor(shared + 27) {
            Ok(t) if t.rank == 4 && t.dims[1] == d_model => (t.dims[0], shared + 34),
            _ => (0, shared + 27),
        };
        let has_skip_scale =
            offsets.tensor(after_ple).is_ok_and(|t| t.rank == 1 && t.dims[0] == 1);
        let owning_span = (after_ple + usize::from(has_skip_scale)) - shared;
        let shared_span = owning_span - 7;
        let mut at = shared;
        let mut layers = 0usize;
        let mut owns_cache_layers = 0usize;
        let mut ffn_slim = ffn;
        let mut first_full: Option<usize> = None;
        let total = offsets.len();
        while at < total {
            if ple_dim > 0 && total - at == PROJECTION_TENSORS + 1 {
                break;
            }
            let q_norm = offsets.tensor(at + 1)?;
            if global_head_dim != head_dim
                && q_norm.dims[0] == global_head_dim
                && first_full.is_none()
            {
                first_full = Some(layers);
            }
            let is_owning = offsets
                .tensor(at + 5)
                .is_ok_and(|t| t.rank == 1 && t.dims[0] == q_norm.dims[0])
                && offsets
                    .tensor(at + 6)
                    .is_ok_and(|t| t.rank == 4 && t.dims[0] == kv_heads * q_norm.dims[0]);
            if is_owning {
                owns_cache_layers += 1;
                at += owning_span;
            } else {
                ffn_slim = offsets.tensor(at + 10)?.dims[0];
                at += shared_span;
            }
            layers += 1;
        }
        let full_every = match first_full {
            Some(idx) => idx + 1,
            None if layers == 18 => 6,
            None => 5,
        };
        let classes_per_chunk = vocab.checked_div(head_chunks as u32).unwrap_or(vocab);
        Ok(Self {
            d_model,
            heads,
            kv_heads,
            head_dim,
            global_head_dim,
            layers,
            owns_cache_layers,
            full_every,
            ffn,
            ffn_slim,
            ple_dim,
            vocab,
            window: WINDOW.min(max_context),
            max_context,
            eps: EPSILON,
            logit_cap: LOGIT_CAP,
            q_norm_carries_scale: false,
            has_value_norm,
            has_skip_scale,
            has_s10_qint: false,
            head_chunks,
            classes_per_chunk,
        })
    }
}

/// Dynamic KV cache byte size for `cfg` at `context`.
pub const fn cache_bytes_for(cfg: &GemmaConfig, context: u32) -> u64 {
    cfg.cache_bytes(context)
}

/// Dynamic conservative prefill arena upper bound for `cfg` at `context` and `chunk`.
pub const fn estimated_prefill_arena_bytes_for(
    cfg: &GemmaConfig,
    context: u32,
    chunk: u32,
) -> u64 {
    cfg.estimated_prefill_arena_bytes(context, chunk)
}

/// Gather a single working-embedding row for `cfg` (`ple_dim == 0` or `ple_dim > 0`).
pub fn gather_token_row(
    embed: &crate::weights::Reader<'_>,
    cfg: &GemmaConfig,
    token: u32,
) -> Result<Vec<f32>, String> {
    if token >= cfg.vocab {
        return Err(format!("token {token} is past the {}-entry vocabulary", cfg.vocab));
    }
    embed.int4_row(embed::TOKENS, embed::TOKENS + 1, &[cfg.vocab, cfg.d_model], token)
}

/// Gather `tokens.len()` working-embedding rows in `[d_model, 1, width]` layout for `cfg`.
pub fn token_rows_for(
    embed: &crate::weights::Reader<'_>,
    cfg: &GemmaConfig,
    tokens: &[u32],
) -> Result<Vec<f32>, String> {
    let width = tokens.len();
    let d = cfg.d_model as usize;
    let mut out = vec![0f32; d * width];
    for (at, &token) in tokens.iter().enumerate() {
        let row = gather_token_row(embed, cfg, token)?;
        super::gemma4_gather::place(&mut out, &row, at, width);
    }
    Ok(out)
}
