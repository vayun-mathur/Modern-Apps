// Parameterized Gemma 3 / Gemma 4 forward-pass plan builders over `GemmaConfig`.

/// Declare every tensor of layer `index` for `cfg` against `weights`, in file order.
pub fn declare_layer_with(
    weights: &dyn WeightSource,
    cfg: &GemmaConfig,
    index: usize,
) -> Result<(), String> {
    let at = cfg.layer_at(index);
    let dim = cfg.head_dim(index);
    let inner = cfg.ffn(index);
    let mut next = at;
    let plain = |dims: &[u32], next: &mut usize| -> Result<(), String> {
        let here = *next;
        *next += 1;
        weights.shaped(here, dims).map(|_| ())
    };

    plain(&[cfg.d_model], &mut next)?;
    plain(&[dim], &mut next)?;
    projection(weights, &mut next, cfg.heads * dim, cfg.d_model)?;
    if cfg.owns_cache(index) {
        plain(&[dim], &mut next)?;
        projection(weights, &mut next, cfg.kv_heads * dim, cfg.d_model)?;
        projection(weights, &mut next, cfg.kv_heads * dim, cfg.d_model)?;
    }
    projection(weights, &mut next, cfg.d_model, cfg.heads * dim)?;
    plain(&[cfg.d_model], &mut next)?;
    plain(&[cfg.d_model], &mut next)?;
    projection(weights, &mut next, inner, cfg.d_model)?;
    projection(weights, &mut next, inner, cfg.d_model)?;
    projection(weights, &mut next, cfg.d_model, inner)?;
    plain(&[cfg.d_model], &mut next)?;
    if cfg.ple_dim > 0 {
        projection8(weights, &mut next, cfg.ple_dim, cfg.d_model)?;
        projection8(weights, &mut next, cfg.d_model, cfg.ple_dim)?;
        plain(&[cfg.d_model], &mut next)?;
    }
    if cfg.has_skip_scale {
        plain(&[1], &mut next)?;
    }
    if next != cfg.layer_at(index + 1) {
        return Err(format!(
            "layer {index} declared {} tensors, not the {} its span allows",
            next - at,
            cfg.layer_at(index + 1) - at
        ));
    }
    Ok(())
}

/// Whether `weights` appends an in-plan PLE combine triple + norm for `cfg`.
pub fn combines_in_plan_with(weights: &dyn WeightSource, cfg: &GemmaConfig) -> bool {
    cfg.ple_dim > 0 && weights.count() == cfg.tensors_with_combine()
}

/// Build any pass (`DecodeStep`, `Prefill`, `PrefillFresh`, `Tail`, `Trace`, `TraceTail`) for `cfg`.
pub fn build_with(
    weights: &dyn WeightSource,
    cfg: &GemmaConfig,
    pass: Pass,
) -> Result<Plan, String> {
    let Pass { mode, context } = pass;
    if !cfg.valid_context(context) {
        return Err(format!("a cache of {context} positions, which is not one of the tiers"));
    }
    let max_chunk = cfg.max_prefill_chunk();
    let run = match mode {
        Mode::DecodeStep => 0..cfg.layers,
        Mode::Tail => cfg.owns_cache_layers..cfg.layers,
        Mode::Prefill { tokens: 0 } | Mode::PrefillFresh { tokens: 0 } => {
            return Err("a prefill of no positions".into())
        }
        Mode::Prefill { tokens } if tokens <= context && tokens <= max_chunk => {
            0..cfg.owns_cache_layers
        }
        Mode::Prefill { tokens } if tokens <= context => {
            return Err(format!(
                "a prefill of {tokens} positions exceeds the {max_chunk}-token sliding ring chunk cap"
            ))
        }
        Mode::PrefillFresh { tokens } if tokens <= context => 0..cfg.owns_cache_layers,
        Mode::Prefill { tokens } | Mode::PrefillFresh { tokens } => {
            return Err(format!("a prefill of {tokens} positions, past a {context} cache"))
        }
        Mode::Trace { layers } if layers <= cfg.layers => 0..layers,
        Mode::Trace { layers } => {
            return Err(format!("a trace of {layers} of {} layers", cfg.layers))
        }
        Mode::TraceTail => 0..1,
    };
    let mut builder = Builder::new(weights);
    let b = &mut builder;

    let caches: Vec<(Id, Id)> = (0..cfg.owns_cache_layers)
        .map(|index| {
            let width = cfg.kv_heads * cfg.head_dim(index);
            let len = cfg.cache_len(index, context);
            let k = b.persistent(Shape::new(len, 1, width));
            let v = b.persistent(Shape::new(len, 1, width));
            (k, v)
        })
        .collect();

    let width = match mode {
        Mode::Prefill { tokens } | Mode::PrefillFresh { tokens } => tokens,
        _ => 1,
    };
    let mut x = b.input(Shape::new(cfg.d_model, 1, width));
    let per_layer_in = if cfg.ple_dim > 0 {
        Some(b.input(Shape::new(cfg.ple_dim * cfg.layers as u32, 1, width)))
    } else {
        None
    };
    let angles_local = b.input(Shape::new(cfg.head_dim, 1, width));
    let angles_global = b.input(Shape::new(cfg.global_head_dim, 1, width));
    let fused = combines_in_plan_with(weights, cfg);
    let per_layer_inputs = match per_layer_in {
        Some(raw) if fused => {
            let row =
                if mode == Mode::Tail { b.input(Shape::new(cfg.d_model, 1, 1)) } else { x };
            let groups = if matches!(mode, Mode::Prefill { .. } | Mode::PrefillFresh { .. }) {
                cfg.owns_cache_layers
            } else {
                cfg.layers
            };
            Some(combine_in_plan_with(b, cfg, row, raw, groups))
        }
        other => other,
    };

    b.host_tensor(ROTARY_LOCAL, &[cfg.max_context, cfg.head_dim]);
    b.host_tensor(ROTARY_GLOBAL, &[cfg.max_context, cfg.global_head_dim]);
    if cfg.has_value_norm {
        b.host_tensor(ONE_SLIDING, &[cfg.head_dim]);
        b.host_tensor(ONE_FULL, &[cfg.global_head_dim]);
    }

    let mut tail: Option<Vec<Id>> = None;
    let fresh = matches!(mode, Mode::PrefillFresh { .. });
    type KvPair = Option<(Id, Id)>;
    let (mut sliding_kv, mut full_kv): (KvPair, KvPair) = (None, None);
    for index in run.clone() {
        let angles = if cfg.is_full_attention(index) { angles_global } else { angles_local };
        let (cache_k, cache_v) = *caches
            .get(cfg.cache_source(index))
            .ok_or_else(|| format!("layer {index} reads cache {}", cfg.cache_source(index)))?;
        if matches!(mode, Mode::TraceTail) {
            let branches = layer_tail_with(b, cfg, x, per_layer_inputs, angles, cache_k, cache_v)?;
            x = *branches.last().unwrap_or(&x);
            tail = Some(branches);
            continue;
        }
        if width == 1 {
            x = layer_with(b, cfg, index, x, per_layer_inputs, angles, cache_k, cache_v)?;
            continue;
        }
        let full = cfg.is_full_attention(index);
        let carried = if full { full_kv } else { sliding_kv };
        let attend = if fresh { Attend::Chunk(carried) } else { Attend::Cache };
        let (next, kv) = prefill_layer_with(
            b,
            cfg,
            index,
            x,
            per_layer_inputs,
            angles,
            cache_k,
            cache_v,
            attend,
        )?;
        x = next;
        if let Some(kv) = kv {
            if full {
                full_kv = Some(kv);
            } else {
                sliding_kv = Some(kv);
            }
        }
    }

    for index in (0..cfg.layers).filter(|index| !run.contains(index)) {
        declare_layer_with(weights, cfg, index)?;
        name_layer_with(b, cfg, index);
    }
    match mode {
        Mode::TraceTail => {
            b.host_tensor(FINAL_NORM, &[cfg.d_model]);
            let Some(branches) = tail else {
                return Err("a tail trace with no layer 0".into());
            };
            builder.finish(&branches)
        }
        Mode::Trace { .. } => {
            b.host_tensor(FINAL_NORM, &[cfg.d_model]);
            match per_layer_inputs {
                Some(pl) => builder.finish(&[x, pl]),
                None => builder.finish(&[x]),
            }
        }
        Mode::Prefill { .. } | Mode::PrefillFresh { .. } => {
            b.host_tensor(FINAL_NORM, &[cfg.d_model]);
            builder.finish(&[x])
        }
        Mode::DecodeStep | Mode::Tail => {
            let state = b.rms_norm(x, FINAL_NORM, cfg.eps);
            builder.finish(&[state])
        }
    }
}

fn combine_in_plan_with(
    b: &mut Builder,
    cfg: &GemmaConfig,
    hidden: Id,
    rows: Id,
    layers: usize,
) -> Id {
    let combine_proj = cfg.tensors();
    let combine_norm = combine_proj + PROJECTION_TENSORS;
    let wide = cfg.ple_dim * layers as u32;
    let (projected, rows) = if layers == cfg.layers {
        let projected = b.conv_int8(
            hidden,
            combine_proj,
            wide,
            (1, 1),
            (1, 1),
            (1, 1),
            (0, 0, 0, 0),
            1,
            Act::None,
        );
        (projected, rows)
    } else {
        let all = cfg.ple_dim * cfg.layers as u32;
        let weight = b
            .weights
            .shaped_words(combine_proj, &[all, cfg.d_model, 1, 1])
            .unwrap_or_else(|e| {
                b.fail(e);
                0
            });
        if let Some(slot) = b.read.get_mut(combine_proj) {
            *slot = true;
        }
        let scale = b.weight(combine_proj + 1, &[all]);
        let bias = b.weight(combine_proj + 2, &[all]);
        let one = (1, 1);
        let projected = b.conv_int8_raw(
            hidden,
            weight,
            scale,
            bias,
            wide,
            Act::None,
            one,
            one,
            one,
            (0, 0, 0, 0),
            1,
            super::Quant::I8,
        );
        (projected, b.slice_channels(rows, 0, wide))
    };
    let normed = b.rms_norm_grouped(projected, combine_norm, cfg.eps, layers as u32);
    let scaled = b.affine(rows, super::gemma4_gather::GATHER_SCALE, 0.0);
    let summed = b.add(scaled, normed);
    b.affine(summed, std::f32::consts::FRAC_1_SQRT_2, 0.0)
}

#[allow(clippy::too_many_arguments)]
fn layer_tail_with(
    b: &mut Builder,
    cfg: &GemmaConfig,
    x: Id,
    per_layer_inputs: Option<Id>,
    angles: Id,
    cache_k: Id,
    cache_v: Id,
) -> Result<Vec<Id>, String> {
    if cfg.ple_dim > 0 && *cfg == GemmaConfig::e2b() {
        let pl = per_layer_inputs.ok_or("missing per_layer_inputs for E2B TraceTail")?;
        return layer_tail(b, x, pl, angles, cache_k, cache_v).map(|arr| arr.to_vec());
    }
    let out = layer_with(b, cfg, 0, x, per_layer_inputs, angles, cache_k, cache_v)?;
    Ok(vec![out])
}

fn name_layer_with(b: &mut Builder, cfg: &GemmaConfig, index: usize) {
    let dim = cfg.head_dim(index);
    let inner = cfg.ffn(index);
    let blocks = |inp: u32| inp.div_ceil(crate::weights::I4_BLOCK);
    let mut next = cfg.layer_at(index);
    let plain = |b: &mut Builder, n: &mut usize, dims: &[u32]| {
        b.host_tensor(*n, dims);
        *n += 1;
    };
    let proj4 = |b: &mut Builder, n: &mut usize, out: u32, inp: u32| {
        b.host_tensor(*n, &[out, inp, 1, 1]);
        b.host_tensor(*n + 1, &[out, blocks(inp)]);
        b.host_tensor(*n + 2, &[out]);
        *n += PROJECTION_TENSORS;
    };
    let proj8 = |b: &mut Builder, n: &mut usize, out: u32, inp: u32| {
        b.host_tensor(*n, &[out, inp, 1, 1]);
        b.host_tensor(*n + 1, &[out]);
        b.host_tensor(*n + 2, &[out]);
        *n += PROJECTION_TENSORS;
    };
    plain(b, &mut next, &[cfg.d_model]);
    plain(b, &mut next, &[dim]);
    proj4(b, &mut next, cfg.heads * dim, cfg.d_model);
    if cfg.owns_cache(index) {
        plain(b, &mut next, &[dim]);
        proj4(b, &mut next, cfg.kv_heads * dim, cfg.d_model);
        proj4(b, &mut next, cfg.kv_heads * dim, cfg.d_model);
    }
    proj4(b, &mut next, cfg.d_model, cfg.heads * dim);
    plain(b, &mut next, &[cfg.d_model]);
    plain(b, &mut next, &[cfg.d_model]);
    proj4(b, &mut next, inner, cfg.d_model);
    proj4(b, &mut next, inner, cfg.d_model);
    proj4(b, &mut next, cfg.d_model, inner);
    plain(b, &mut next, &[cfg.d_model]);
    if cfg.ple_dim > 0 {
        proj8(b, &mut next, cfg.ple_dim, cfg.d_model);
        proj8(b, &mut next, cfg.d_model, cfg.ple_dim);
        plain(b, &mut next, &[cfg.d_model]);
    }
    if cfg.has_skip_scale {
        plain(b, &mut next, &[1]);
    }
    debug_assert_eq!(next, cfg.layer_at(index + 1), "layer {index} names past its span");
}

/// [`Mode::Tail`]'s inputs for column `at` of a `width`-wide prefill for `cfg`.
pub fn tail_inputs_with(
    cfg: &GemmaConfig,
    residual: &[f32],
    inputs: &[&[f32]],
    at: usize,
    width: usize,
    fused: bool,
) -> Vec<Vec<f32>> {
    use super::gemma4_gather::column;
    let mut out = vec![column(residual, at, width)];
    out.extend(inputs[1..].iter().map(|block| column(block, at, width)));
    if fused && cfg.ple_dim > 0 {
        out.push(column(inputs[0], at, width));
    }
    out
}
