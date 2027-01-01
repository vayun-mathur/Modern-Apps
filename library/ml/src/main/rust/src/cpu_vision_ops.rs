// Pure-Rust CPU op kernels for `CpuVisionNet`, included from `cpu_vision.rs`.

fn erf_approx(x: f32) -> f32 {
    let sign = if x < 0.0 { -1.0 } else { 1.0 };
    let a = x.abs();
    let t = 1.0 / (1.0 + 0.3275911 * a);
    let poly = t
        * (0.254_829_6
            + t * (-0.284_496_72
                + t * (1.421_413_8 + t * (-1.453_152_1 + t * 1.061_405_4))));
    sign * (1.0 - poly * (-a * a).exp())
}

#[inline(always)]
fn activate(x: f32, kind: u32, slope: f32) -> f32 {
    match kind {
        1 => x.max(0.0),
        2 => x * (x * (1.0 / 6.0) + 0.5).clamp(0.0, 1.0),
        3 => 1.0 / (1.0 + (-x).exp()),
        4 => {
            if x < 0.0 {
                x * slope
            } else {
                x
            }
        }
        5 => x.clamp(0.0, 1.0),
        6 => x / (1.0 + (-x).exp()),
        7 => x.clamp(0.0, 6.0),
        8 => 0.5 * x * (1.0 + erf_approx(x * std::f32::consts::FRAC_1_SQRT_2)),
        9 => x / (1.0 + (-(x - 1.0)).exp()),
        _ => x,
    }
}

/// Apply fused activation, optional residual/shift, and optional int8 quantisation to one channel.
fn finish_channel(
    out_plane: &mut [f32],
    weights: &[f32],
    res: Option<&[f32]>,
    shift: f32,
    p: &Push,
    oc: usize,
) {
    let slope = if p.act == 4 { weights[p.act_weight as usize + oc] } else { 0.0 };
    if p.act != 0 {
        for v in out_plane.iter_mut() {
            *v = activate(*v, p.act, slope);
        }
    }
    if let Some(r) = res {
        for (v, &rv) in out_plane.iter_mut().zip(r) {
            *v += rv;
        }
    }
    if shift != 0.0 {
        for v in out_plane.iter_mut() {
            *v += shift;
        }
    }
    if p.param0_bits != 0 {
        let scale = f32::from_bits(p.param0_bits);
        for v in out_plane.iter_mut() {
            *v = (*v / scale + 0.5).floor().clamp(-128.0, 127.0) * scale;
        }
    }
}

/// Split `out_c` across up to [`MAX_THREADS`] worker threads when work exceeds the parallel floor.
fn run_channels<F>(out_c: usize, macs: usize, out: &mut [f32], hw: usize, body: F)
where
    F: Fn(usize, &mut [f32]) + Sync,
{
    let workers = if out_c >= 8 && macs >= PARALLEL_MAC_FLOOR {
        std::thread::available_parallelism().map_or(1, usize::from).clamp(1, MAX_THREADS)
    } else {
        1
    };
    if workers <= 1 {
        for (oc, plane) in out.chunks_exact_mut(hw).enumerate() {
            body(oc, plane);
        }
        return;
    }
    let chunk_c = out_c.div_ceil(workers);
    std::thread::scope(|scope| {
        for (idx, chunk) in out.chunks_mut(chunk_c * hw).enumerate() {
            let start_c = idx * chunk_c;
            let body = &body;
            scope.spawn(move || {
                for (local, plane) in chunk.chunks_exact_mut(hw).enumerate() {
                    body(start_c + local, plane);
                }
            });
        }
    });
}

fn conv_point(arena: &mut [f32], weights: &[f32], p: &Push) -> Result<(), String> {
    let (in_c, out_c) = (p.in_c as usize, p.out_c as usize);
    let hw = (p.out_h as usize) * (p.out_w as usize);
    let input = slice(arena, p.in0, in_c * hw)?.to_vec();
    let res_buf = if p.res != u32::MAX { Some(slice(arena, p.res, out_c * hw)?.to_vec()) } else { None };
    let shift_buf = if p.shift != u32::MAX { Some(slice(arena, p.shift, out_c)?.to_vec()) } else { None };
    let w_slice = slice(weights, p.weight, out_c * in_c)?;
    let bias = slice(weights, p.bias, out_c)?;
    if p.act == 4 {
        let _ = slice(weights, p.act_weight, out_c)?;
    }
    let out = slice_mut(arena, p.out, out_c * hw)?;
    let macs = out_c.saturating_mul(in_c).saturating_mul(hw);
    run_channels(out_c, macs, out, hw, |oc, plane| {
        plane.fill(bias[oc]);
        let w_row = &w_slice[oc * in_c..(oc + 1) * in_c];
        for (ic, &w) in w_row.iter().enumerate() {
            if w == 0.0 {
                continue;
            }
            let src = &input[ic * hw..(ic + 1) * hw];
            for (dst, &x) in plane.iter_mut().zip(src) {
                *dst += w * x;
            }
        }
        let res = res_buf.as_deref().map(|r| &r[oc * hw..(oc + 1) * hw]);
        let shift = shift_buf.as_deref().map_or(0.0, |s| s[oc]);
        finish_channel(plane, weights, res, shift, p, oc);
    });
    Ok(())
}

fn conv(arena: &mut [f32], weights: &[f32], p: &Push) -> Result<(), String> {
    let (in_c, in_h, in_w) = (p.in_c as usize, p.in_h as usize, p.in_w as usize);
    let (out_c, out_h, out_w) = (p.out_c as usize, p.out_h as usize, p.out_w as usize);
    let (kh, kw) = (p.kh as usize, p.kw as usize);
    let group = (p.group.max(1)) as usize;
    let (in_per_group, out_per_group) = (in_c / group, out_c / group);
    let (in_hw, out_hw) = (in_h * in_w, out_h * out_w);
    let input = slice(arena, p.in0, in_c * in_hw)?.to_vec();
    let res_buf = if p.res != u32::MAX { Some(slice(arena, p.res, out_c * out_hw)?.to_vec()) } else { None };
    let shift_buf = if p.shift != u32::MAX { Some(slice(arena, p.shift, out_c)?.to_vec()) } else { None };
    let w_slice = slice(weights, p.weight, out_c * in_per_group * kh * kw)?;
    let bias = slice(weights, p.bias, out_c)?;
    if p.act == 4 {
        let _ = slice(weights, p.act_weight, out_c)?;
    }
    let out = slice_mut(arena, p.out, out_c * out_hw)?;
    let macs = out_c.saturating_mul(in_per_group).saturating_mul(kh * kw).saturating_mul(out_hw);
    let (sh, sw, dh, dw) = (p.stride_h as usize, p.stride_w as usize, p.dil_h as usize, p.dil_w as usize);
    let (pad_t, pad_l, pad_edge) = (p.pad_t as isize, p.pad_l as isize, p.pad_edge as isize);

    run_channels(out_c, macs, out, out_hw, |oc, plane| {
        plane.fill(bias[oc]);
        let first_in = (oc / out_per_group) * in_per_group;
        let k_base = oc * in_per_group * kh * kw;
        for ic in 0..in_per_group {
            let in_plane = &input[(first_in + ic) * in_hw..(first_in + ic + 1) * in_hw];
            for ky in 0..kh {
                let tap_row = k_base + (ic * kh + ky) * kw;
                for oy in 0..out_h {
                    let iy_raw = (oy * sh + ky * dh) as isize - pad_t;
                    let iy = if pad_edge != 0 {
                        iy_raw.clamp(0, in_h as isize - 1) as usize
                    } else if iy_raw < 0 || iy_raw >= in_h as isize {
                        continue;
                    } else {
                        iy_raw as usize
                    };
                    let in_row = &in_plane[iy * in_w..(iy + 1) * in_w];
                    let out_row = &mut plane[oy * out_w..(oy + 1) * out_w];
                    for kx in 0..kw {
                        let w = w_slice[tap_row + kx];
                        if w == 0.0 {
                            continue;
                        }
                        let x_off = (kx * dw) as isize - pad_l;
                        if pad_edge == 0 && sw == 1 {
                            let ox_lo = (-x_off).max(0) as usize;
                            let ox_hi = ((in_w as isize - x_off).min(out_w as isize)).max(0) as usize;
                            if ox_lo < ox_hi {
                                let ix_lo = (ox_lo as isize + x_off) as usize;
                                let src = &in_row[ix_lo..ix_lo + (ox_hi - ox_lo)];
                                for (dst, &x) in out_row[ox_lo..ox_hi].iter_mut().zip(src) {
                                    *dst += w * x;
                                }
                            }
                        } else if pad_edge == 0 {
                            for (ox, dst) in out_row.iter_mut().enumerate() {
                                let ix = (ox * sw) as isize + x_off;
                                if ix >= 0 && ix < in_w as isize {
                                    *dst += w * in_row[ix as usize];
                                }
                            }
                        } else {
                            let last_x = (in_w as isize - pad_edge).max(0);
                            for (ox, dst) in out_row.iter_mut().enumerate() {
                                let ix = ((ox * sw) as isize + x_off).clamp(0, last_x) as usize;
                                *dst += w * in_row[ix];
                            }
                        }
                    }
                }
            }
        }
        let res = res_buf.as_deref().map(|r| &r[oc * out_hw..(oc + 1) * out_hw]);
        let shift = shift_buf.as_deref().map_or(0.0, |s| s[oc]);
        finish_channel(plane, weights, res, shift, p, oc);
    });
    Ok(())
}

fn conv_transpose(arena: &mut [f32], weights: &[f32], p: &Push) -> Result<(), String> {
    let (in_c, in_h, in_w) = (p.in_c as usize, p.in_h as usize, p.in_w as usize);
    let (out_c, out_h, out_w) = (p.out_c as usize, p.out_h as usize, p.out_w as usize);
    let (kh, kw, sh, sw) = (p.kh as usize, p.kw as usize, p.stride_h as usize, p.stride_w as usize);
    let (pad_t, pad_l, in_hw, out_hw) = (p.pad_t as isize, p.pad_l as isize, in_h * in_w, out_h * out_w);
    let input = slice(arena, p.in0, in_c * in_hw)?.to_vec();
    let res_buf = if p.res != u32::MAX { Some(slice(arena, p.res, out_c * out_hw)?.to_vec()) } else { None };
    let shift_buf = if p.shift != u32::MAX { Some(slice(arena, p.shift, out_c)?.to_vec()) } else { None };
    let w_slice = slice(weights, p.weight, in_c * out_c * kh * kw)?;
    let bias = slice(weights, p.bias, out_c)?;
    let out = slice_mut(arena, p.out, out_c * out_hw)?;

    for (oc, plane) in out.chunks_exact_mut(out_hw).enumerate() {
        plane.fill(bias[oc]);
        for ic in 0..in_c {
            let in_plane = &input[ic * in_hw..(ic + 1) * in_hw];
            let k_base = (ic * out_c + oc) * kh * kw;
            for iy in 0..in_h {
                let in_row = &in_plane[iy * in_w..(iy + 1) * in_w];
                for ky in 0..kh {
                    let oy = (iy * sh + ky) as isize - pad_t;
                    if oy < 0 || oy >= out_h as isize {
                        continue;
                    }
                    let out_row = &mut plane[oy as usize * out_w..(oy as usize + 1) * out_w];
                    for kx in 0..kw {
                        let w = w_slice[k_base + ky * kw + kx];
                        for (ix, &x) in in_row.iter().enumerate() {
                            let ox = (ix * sw + kx) as isize - pad_l;
                            if ox >= 0 && ox < out_w as isize {
                                out_row[ox as usize] += x * w;
                            }
                        }
                    }
                }
            }
        }
        let res = res_buf.as_deref().map(|r| &r[oc * out_hw..(oc + 1) * out_hw]);
        let shift = shift_buf.as_deref().map_or(0.0, |s| s[oc]);
        finish_channel(plane, weights, res, shift, p, oc);
    }
    Ok(())
}

fn max_pool(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let (c, in_h, in_w) = (p.out_c as usize, p.in_h as usize, p.in_w as usize);
    let (out_h, out_w) = (p.out_h as usize, p.out_w as usize);
    let (kh, kw, sh, sw) = (p.kh as usize, p.kw as usize, p.stride_h as usize, p.stride_w as usize);
    let input = slice(arena, p.in0, c * in_h * in_w)?.to_vec();
    let out = slice_mut(arena, p.out, c * out_h * out_w)?;
    for oc in 0..c {
        let src = &input[oc * in_h * in_w..(oc + 1) * in_h * in_w];
        let dst = &mut out[oc * out_h * out_w..(oc + 1) * out_h * out_w];
        for oy in 0..out_h {
            for ox in 0..out_w {
                let mut best = -65504.0f32;
                for ky in 0..kh {
                    let iy = oy * sh + ky;
                    if iy >= in_h {
                        continue;
                    }
                    for kx in 0..kw {
                        let ix = ox * sw + kx;
                        if ix < in_w {
                            best = best.max(src[iy * in_w + ix]);
                        }
                    }
                }
                dst[oy * out_w + ox] = best;
            }
        }
    }
    Ok(())
}

fn avg_pool(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let window = (p.kh * p.kw) as f32;
    if window == 0.0 {
        return Err("avg_pool over empty window".into());
    }
    let (c, in_h, in_w) = (p.out_c as usize, p.in_h as usize, p.in_w as usize);
    let (out_h, out_w) = (p.out_h as usize, p.out_w as usize);
    let (kh, kw, sh, sw) = (p.kh as usize, p.kw as usize, p.stride_h as usize, p.stride_w as usize);
    let input = slice(arena, p.in0, c * in_h * in_w)?.to_vec();
    let out = slice_mut(arena, p.out, c * out_h * out_w)?;
    for oc in 0..c {
        let src = &input[oc * in_h * in_w..(oc + 1) * in_h * in_w];
        let dst = &mut out[oc * out_h * out_w..(oc + 1) * out_h * out_w];
        for oy in 0..out_h {
            for ox in 0..out_w {
                let mut sum = 0.0f32;
                for ky in 0..kh {
                    let iy = oy * sh + ky;
                    if iy >= in_h {
                        continue;
                    }
                    for kx in 0..kw {
                        let ix = ox * sw + kx;
                        if ix < in_w {
                            sum += src[iy * in_w + ix];
                        }
                    }
                }
                dst[oy * out_w + ox] = sum / window;
            }
        }
    }
    Ok(())
}

fn global_avg_pool(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let elems = (p.in_h as usize) * (p.in_w as usize);
    if elems == 0 {
        return Err("global_avg_pool over empty plane".into());
    }
    let c = p.out_c as usize;
    let inv = 1.0 / elems as f32;
    let input = slice(arena, p.in0, c * elems)?.to_vec();
    let out = slice_mut(arena, p.out, c)?;
    for (dst, plane) in out.iter_mut().zip(input.chunks_exact(elems)) {
        *dst = plane.iter().copied().sum::<f32>() * inv;
    }
    Ok(())
}

fn bracket(dst: usize, in_extent: usize, out_extent: usize) -> (usize, usize, f32) {
    let source = ((dst as f32 + 0.5) * in_extent as f32 / out_extent as f32 - 0.5).max(0.0);
    let base = source.floor();
    let t = source - base;
    let low = (base as usize).min(in_extent - 1);
    (low, (low + 1).min(in_extent - 1), t)
}

fn resize(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let (c, in_h, in_w) = (p.out_c as usize, p.in_h as usize, p.in_w as usize);
    let (out_h, out_w) = (p.out_h as usize, p.out_w as usize);
    if in_h == 0 || in_w == 0 || out_h == 0 || out_w == 0 {
        return Err("resize with zero extent".into());
    }
    let xs: Vec<(usize, usize, f32)> = (0..out_w).map(|ox| bracket(ox, in_w, out_w)).collect();
    let ys: Vec<(usize, usize, f32)> = (0..out_h).map(|oy| bracket(oy, in_h, out_h)).collect();
    let input = slice(arena, p.in0, c * in_h * in_w)?.to_vec();
    let out = slice_mut(arena, p.out, c * out_h * out_w)?;
    for oc in 0..c {
        let src = &input[oc * in_h * in_w..(oc + 1) * in_h * in_w];
        let dst = &mut out[oc * out_h * out_w..(oc + 1) * out_h * out_w];
        for (oy, &(y0, y1, ty)) in ys.iter().enumerate() {
            let row0 = &src[y0 * in_w..(y0 + 1) * in_w];
            let row1 = &src[y1 * in_w..(y1 + 1) * in_w];
            let out_row = &mut dst[oy * out_w..(oy + 1) * out_w];
            for (d, &(x0, x1, tx)) in out_row.iter_mut().zip(&xs) {
                let top = row0[x0] + (row0[x1] - row0[x0]) * tx;
                let bot = row1[x0] + (row1[x1] - row1[x0]) * tx;
                *d = top + (bot - top) * ty;
            }
        }
    }
    Ok(())
}

fn resize_nearest(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let (c, in_h, in_w) = (p.out_c as usize, p.in_h as usize, p.in_w as usize);
    let (out_h, out_w) = (p.out_h as usize, p.out_w as usize);
    if in_h == 0 || in_w == 0 || out_h == 0 || out_w == 0 {
        return Err("resize_nearest with zero extent".into());
    }
    let xs: Vec<usize> = (0..out_w).map(|ox| (ox * in_w / out_w).min(in_w - 1)).collect();
    let input = slice(arena, p.in0, c * in_h * in_w)?.to_vec();
    let out = slice_mut(arena, p.out, c * out_h * out_w)?;
    for oc in 0..c {
        let src = &input[oc * in_h * in_w..(oc + 1) * in_h * in_w];
        let dst = &mut out[oc * out_h * out_w..(oc + 1) * out_h * out_w];
        for oy in 0..out_h {
            let iy = (oy * in_h / out_h).min(in_h - 1);
            let row = &src[iy * in_w..(iy + 1) * in_w];
            let out_row = &mut dst[oy * out_w..(oy + 1) * out_w];
            for (d, &ix) in out_row.iter_mut().zip(&xs) {
                *d = row[ix];
            }
        }
    }
    Ok(())
}

fn add(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let n = p.count as usize;
    let a = slice(arena, p.in0, n)?.to_vec();
    let b = slice(arena, p.in1, n)?.to_vec();
    let out = slice_mut(arena, p.out, n)?;
    for ((d, &x), &y) in out.iter_mut().zip(&a).zip(&b) {
        *d = x + y;
    }
    Ok(())
}

fn mul_broadcast(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let c = p.out_c as usize;
    let hw = (p.out_h as usize) * (p.out_w as usize);
    let a = slice(arena, p.in0, c * hw)?.to_vec();
    let gates = slice(arena, p.in1, c)?.to_vec();
    let out = slice_mut(arena, p.out, c * hw)?;
    for (oc, (dst, src)) in out.chunks_exact_mut(hw).zip(a.chunks_exact(hw)).enumerate() {
        let g = gates[oc];
        for (d, &x) in dst.iter_mut().zip(src) {
            *d = x * g;
        }
    }
    Ok(())
}

fn activate_op(arena: &mut [f32], weights: &[f32], p: &Push) -> Result<(), String> {
    let n = p.count as usize;
    let hw = ((p.out_h as usize) * (p.out_w as usize)).max(1);
    let input = slice(arena, p.in0, n)?.to_vec();
    let out = slice_mut(arena, p.out, n)?;
    for (i, (d, &x)) in out.iter_mut().zip(&input).enumerate() {
        let slope = if p.act == 4 { weights[p.act_weight as usize + i / hw] } else { 0.0 };
        *d = activate(x, p.act, slope);
    }
    Ok(())
}

fn instance_norm(arena: &mut [f32], p: &Push) -> Result<(), String> {
    let c = p.in_c as usize;
    let plane = (p.in_h as usize) * (p.in_w as usize);
    if plane == 0 {
        return Err("instance_norm over empty plane".into());
    }
    let eps = f32::from_bits(p.param1_bits);
    let inv_n = 1.0 / plane as f32;
    let input = slice(arena, p.in0, c * plane)?.to_vec();
    let out = slice_mut(arena, p.out, c * plane)?;
    for (dst, src) in out.chunks_exact_mut(plane).zip(input.chunks_exact(plane)) {
        let mean = src.iter().copied().sum::<f32>() * inv_n;
        let var = src.iter().map(|&x| (x - mean) * (x - mean)).sum::<f32>() * inv_n;
        let inv = 1.0 / (var + eps).sqrt();
        for (d, &x) in dst.iter_mut().zip(src) {
            *d = (x - mean) * inv;
        }
    }
    Ok(())
}
