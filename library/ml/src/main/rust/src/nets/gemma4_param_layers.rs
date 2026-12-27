// Parameterized single-position (`layer_with`) and multi-position (`prefill_layer_with`) decoder
// layer emitters for `GemmaConfig`.

#[allow(clippy::too_many_arguments)]
fn layer_with(
    b: &mut Builder,
    cfg: &GemmaConfig,
    index: usize,
    x: Id,
    per_layer_inputs: Option<Id>,
    angles: Id,
    cache_k: Id,
    cache_v: Id,
) -> Result<Id, String> {
    let dim = cfg.head_dim(index);
    let inner = cfg.ffn(index);
    let at = cfg.layer_at(index);
    let mut next = at;
    let plain = |n: &mut usize| {
        let here = *n;
        *n += 1;
        here
    };
    let proj = |n: &mut usize| {
        let here = *n;
        *n += PROJECTION_TENSORS;
        here
    };

    let input_norm = plain(&mut next);
    let q_norm_at = plain(&mut next);
    let q_proj = proj(&mut next);
    let (k_norm_at, k_proj, v_proj) = if cfg.owns_cache(index) {
        (Some(plain(&mut next)), Some(proj(&mut next)), Some(proj(&mut next)))
    } else {
        (None, None, None)
    };
    let o_proj = proj(&mut next);
    let post_attention = plain(&mut next);
    let pre_ff = plain(&mut next);
    let gate_proj = proj(&mut next);
    let ff1_proj = proj(&mut next);
    let down = proj(&mut next);
    let post_ff = plain(&mut next);
    let ple = if cfg.ple_dim > 0 {
        Some((proj(&mut next), proj(&mut next), plain(&mut next)))
    } else {
        None
    };
    let skip_at = cfg.has_skip_scale.then(|| plain(&mut next));
    if next != cfg.layer_at(index + 1) {
        return Err(format!("layer {index} read {} tensors", next - at));
    }

    let qint = cfg.has_s10_qint && index < LAYERS;
    let normed = b.rms_norm(x, input_norm, cfg.eps);
    let normed_q = if qint { b.quantize(normed, QI_SCALE[index]) } else { normed };
    let q = point(b, q_proj, normed_q, cfg.heads * dim);
    let q = if qint { b.quantize(q, QO_SCALE[index]) } else { q };
    let q = b.rms_norm_grouped(q, q_norm_at, cfg.eps, cfg.heads);
    let q = b.rotary(q, angles, cfg.heads);

    let full = cfg.is_full_attention(index);
    if let (Some(k_norm_at), Some(k_proj), Some(v_proj)) = (k_norm_at, k_proj, v_proj) {
        let k = point(b, k_proj, normed_q, cfg.kv_heads * dim);
        let k = if qint { b.quantize(k, KO_SCALE[index]) } else { k };
        let k = b.rms_norm_grouped(k, k_norm_at, cfg.eps, cfg.kv_heads);
        let k = b.rotary(k, angles, cfg.kv_heads);
        let v = point(b, v_proj, normed_q, cfg.kv_heads * dim);
        let v = if qint { b.quantize(v, VO_SCALE[index]) } else { v };
        let v = if cfg.has_value_norm {
            let ones = if full { ONE_FULL } else { ONE_SLIDING };
            if cfg.kv_heads == 1 {
                b.rms_norm(v, ones, cfg.eps)
            } else {
                b.rms_norm_grouped(v, ones, cfg.eps, cfg.kv_heads)
            }
        } else {
            v
        };
        let k_row = b.reshaped(k, Shape::new(1, 1, cfg.kv_heads * dim));
        let v_row = b.reshaped(v, Shape::new(1, 1, cfg.kv_heads * dim));
        if full {
            b.cache_write(k_row, cache_k);
            b.cache_write(v_row, cache_v);
        } else {
            b.cache_write_ring(k_row, cache_k);
            b.cache_write_ring(v_row, cache_v);
        }
    }

    let slides = !full;
    let derive_scale = !cfg.q_norm_carries_scale;
    let scores = b.attn_scores_cached_scaled_ring(
        q,
        cache_k,
        cfg.heads,
        cfg.kv_heads,
        slides,
        derive_scale,
    );
    let probs = b.softmax_prefix_ring(scores, slides);
    let mixed = b.attn_apply_cached_grouped_ring(probs, cache_v, cfg.heads, cfg.kv_heads, slides);
    let mixed = if qint { b.quantize(mixed, MM_SCALE[index]) } else { mixed };
    let attended = point(b, o_proj, mixed, cfg.d_model);
    let attended = if qint { b.quantize(attended, O_SCALE[index]) } else { attended };
    let attended = b.rms_norm(attended, post_attention, cfg.eps);
    let x = b.add(x, attended);

    let ff_in = b.rms_norm(x, pre_ff, cfg.eps);
    let gelu_gate = point_act(b, gate_proj, ff_in, inner, Act::Gelu);
    let up = point(b, ff1_proj, ff_in, inner);
    let gated = b.mul(gelu_gate, up);
    let ff = point(b, down, gated, cfg.d_model);
    let ff = b.rms_norm(ff, post_ff, cfg.eps);
    let mut x = b.add(x, ff);

    if let (Some((gate_at, projection_at, post_per_layer)), Some(pl)) = (ple, per_layer_inputs) {
        let mine = b.slice_channels(pl, index as u32 * cfg.ple_dim, cfg.ple_dim);
        let gated_in = point8_act(b, gate_at, x, cfg.ple_dim, Act::Gelu);
        let combined = b.mul(gated_in, mine);
        let projected = point8(b, projection_at, combined, cfg.d_model);
        let branch = b.rms_norm(projected, post_per_layer, cfg.eps);
        x = b.add(x, branch);
    }
    if let Some(skip_at) = skip_at {
        x = b.mul_scalar(x, skip_at);
    }
    Ok(x)
}

#[allow(clippy::too_many_arguments)]
fn prefill_layer_with(
    b: &mut Builder,
    cfg: &GemmaConfig,
    index: usize,
    x: Id,
    per_layer_inputs: Option<Id>,
    angles: Id,
    cache_k: Id,
    cache_v: Id,
    attend: Attend,
) -> Result<(Id, Option<(Id, Id)>), String> {
    let dim = cfg.head_dim(index);
    let inner = cfg.ffn(index);
    let at = cfg.layer_at(index);
    let mut next = at;
    let plain = |n: &mut usize| {
        let here = *n;
        *n += 1;
        here
    };
    let proj = |n: &mut usize| {
        let here = *n;
        *n += PROJECTION_TENSORS;
        here
    };

    let input_norm = plain(&mut next);
    let q_norm_at = plain(&mut next);
    let q_proj = proj(&mut next);
    let (k_norm_at, k_proj, v_proj) = if cfg.owns_cache(index) {
        (Some(plain(&mut next)), Some(proj(&mut next)), Some(proj(&mut next)))
    } else {
        (None, None, None)
    };
    let o_proj = proj(&mut next);
    let post_attention = plain(&mut next);
    let pre_ff = plain(&mut next);
    let gate_proj = proj(&mut next);
    let ff1_proj = proj(&mut next);
    let down = proj(&mut next);
    let post_ff = plain(&mut next);
    let ple = if cfg.ple_dim > 0 {
        Some((proj(&mut next), proj(&mut next), plain(&mut next)))
    } else {
        None
    };
    let skip_at = cfg.has_skip_scale.then(|| plain(&mut next));
    if next != cfg.layer_at(index + 1) {
        return Err(format!("layer {index} read {} tensors", next - at));
    }

    let qint = cfg.has_s10_qint && index < LAYERS;
    let normed = b.rms_norm(x, input_norm, cfg.eps);
    let normed_q = if qint { b.quantize(normed, QI_SCALE[index]) } else { normed };
    let q = point(b, q_proj, normed_q, cfg.heads * dim);
    let q = if qint { b.quantize(q, QO_SCALE[index]) } else { q };
    let q = b.rms_norm_grouped(q, q_norm_at, cfg.eps, cfg.heads);
    let q = b.rotary(q, angles, cfg.heads);

    let full = cfg.is_full_attention(index);
    let mut mine = None;
    if let (Some(k_norm_at), Some(k_proj), Some(v_proj)) = (k_norm_at, k_proj, v_proj) {
        let k = point(b, k_proj, normed_q, cfg.kv_heads * dim);
        let k = if qint { b.quantize(k, KO_SCALE[index]) } else { k };
        let k = b.rms_norm_grouped(k, k_norm_at, cfg.eps, cfg.kv_heads);
        let k = b.rotary(k, angles, cfg.kv_heads);
        let v = point(b, v_proj, normed_q, cfg.kv_heads * dim);
        let v = if qint { b.quantize(v, VO_SCALE[index]) } else { v };
        let v = if cfg.has_value_norm {
            let ones = if full { ONE_FULL } else { ONE_SLIDING };
            if cfg.kv_heads == 1 {
                b.rms_norm(v, ones, cfg.eps)
            } else {
                b.rms_norm_grouped(v, ones, cfg.eps, cfg.kv_heads)
            }
        } else {
            v
        };
        if full {
            b.cache_write(k, cache_k);
            b.cache_write(v, cache_v);
        } else {
            b.cache_write_ring(k, cache_k);
            b.cache_write_ring(v, cache_v);
        }
        mine = Some((k, v));
    }

    let slides = !full;
    let derive_scale = !cfg.q_norm_carries_scale;
    let mixed = match attend {
        Attend::Cache => b.attn_cached_multi_scaled_ring(
            q,
            cache_k,
            cache_v,
            cfg.heads,
            cfg.kv_heads,
            if slides { cfg.window } else { 0 },
            slides,
            derive_scale,
        ),
        Attend::Chunk(carried) => {
            let (k, v) = mine
                .or(carried)
                .ok_or_else(|| format!("layer {index} has no keys and none were carried forward"))?;
            let scores =
                b.attn_scores_grouped_scaled(q, k, cfg.heads, cfg.kv_heads, derive_scale);
            let probs = b.softmax_causal_windowed(scores, if slides { cfg.window } else { 0 });
            b.attn_apply_grouped(probs, v, cfg.heads, cfg.kv_heads)
        }
    };
    let mixed = if qint { b.quantize(mixed, MM_SCALE[index]) } else { mixed };
    let attended = point(b, o_proj, mixed, cfg.d_model);
    let attended = if qint { b.quantize(attended, O_SCALE[index]) } else { attended };
    let attended = b.rms_norm(attended, post_attention, cfg.eps);
    let x = b.add(x, attended);

    let ff_in = b.rms_norm(x, pre_ff, cfg.eps);
    let gelu_gate = point_act(b, gate_proj, ff_in, inner, Act::Gelu);
    let up = point(b, ff1_proj, ff_in, inner);
    let gated = b.mul(gelu_gate, up);
    let ff = point(b, down, gated, cfg.d_model);
    let ff = b.rms_norm(ff, post_ff, cfg.eps);
    let mut x = b.add(x, ff);

    if let (Some((gate_at, projection_at, post_per_layer)), Some(pl)) = (ple, per_layer_inputs) {
        let mine_pl = b.slice_channels(pl, index as u32 * cfg.ple_dim, cfg.ple_dim);
        let gated_in = point8_act(b, gate_at, x, cfg.ple_dim, Act::Gelu);
        let combined = b.mul(gated_in, mine_pl);
        let projected = point8(b, projection_at, combined, cfg.d_model);
        let branch = b.rms_norm(projected, post_per_layer, cfg.eps);
        x = b.add(x, branch);
    }
    if let Some(skip_at) = skip_at {
        x = b.mul_scalar(x, skip_at);
    }
    Ok((x, mine))
}
