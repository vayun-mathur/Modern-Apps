//! Tensor math primitives and binary tensor reader for `youpipe_sb_v5.bin`.
//!
//! Weight matrices are stored transposed as `[in_f, out_f]` so inner loops sweep output
//! channels independently with no floating-point reduction dependency, allowing LLVM to
//! auto-vectorize cleanly into packed NEON/SSE/AVX FMA instructions in 100% safe Rust.

/// Number of kernel taps per dilated Conv1d block.
pub const CONV_KERNEL: usize = 5;

/// Repacked Conv1d block weights (`5` `[d_model, d_model]` transposed tap matrices).
pub struct ConvBlock {
    /// Dilation factor (`1`, `2`, `4`, or `8`).
    pub dilation: usize,
    /// Repacked as `5` matrices of `[in_ch, out_ch]` (`w_taps_t[k][c * d + o] = w[o, c, k]`).
    pub w_taps_t: [Vec<f32>; CONV_KERNEL],
    /// Output channel bias `[d_model]`.
    pub bias: Vec<f32>,
    /// LayerNorm scale `[d_model]`.
    pub norm_w: Vec<f32>,
    /// LayerNorm bias `[d_model]`.
    pub norm_b: Vec<f32>,
}

/// One direction (forward or reverse) of a bidirectional GRU layer.
pub struct GruDir {
    /// Input width (`d_model` for `gru1`, `2 * gru_h` for `gru2`).
    pub in_dim: usize,
    /// Transposed input-to-hidden gate weights `[in_dim, 3 * hidden]`.
    pub w_ih_t: Vec<f32>,
    /// Transposed hidden-to-hidden gate weights `[hidden, 3 * hidden]`.
    pub w_hh_t: Vec<f32>,
    /// Input-to-hidden gate biases `[3 * hidden]`.
    pub b_ih: Vec<f32>,
    /// Hidden-to-hidden gate biases `[3 * hidden]`.
    pub b_hh: Vec<f32>,
}

/// Converts an IEEE 754 binary16 bit pattern to `f32`.
#[inline]
pub fn f16_to_f32(bits: u16) -> f32 {
    let sign = u32::from((bits >> 15) & 1) << 31;
    let exp = u32::from((bits >> 10) & 0x1f);
    let frac = u32::from(bits & 0x03ff);
    if exp == 0 {
        if frac == 0 {
            f32::from_bits(sign)
        } else {
            let mut e = 127 - 14;
            let mut f = frac;
            while (f & 0x0400) == 0 {
                f <<= 1;
                e -= 1;
            }
            f &= 0x03ff;
            f32::from_bits(sign | (e << 23) | (f << 13))
        }
    } else if exp == 31 {
        f32::from_bits(sign | (0xff << 23) | (frac << 13))
    } else {
        f32::from_bits(sign | ((exp + (127 - 15)) << 23) | (frac << 13))
    }
}

/// Bounds-checked little-endian binary reader for quantized model blobs.
pub struct BinCursor<'a> {
    data: &'a [u8],
    off: usize,
}

impl<'a> BinCursor<'a> {
    /// Creates a new cursor starting at byte offset 0.
    pub fn new(data: &'a [u8]) -> Self {
        Self { data, off: 0 }
    }

    /// Current byte offset consumed so far.
    pub fn offset(&self) -> usize {
        self.off
    }

    /// Reads exactly `n` bytes or returns an error on EOF / overflow.
    pub fn take(&mut self, n: usize) -> Result<&'a [u8], String> {
        let end = self.off.checked_add(n).ok_or_else(|| "offset overflow".to_string())?;
        if end > self.data.len() {
            return Err(format!(
                "unexpected EOF at offset {} needing {} bytes (len {})",
                self.off,
                n,
                self.data.len()
            ));
        }
        let slice = &self.data[self.off..end];
        self.off = end;
        Ok(slice)
    }

    /// Reads a little-endian `u16`.
    pub fn u16(&mut self) -> Result<u16, String> {
        let b = self.take(2)?;
        Ok(u16::from_le_bytes([b[0], b[1]]))
    }

    /// Reads a little-endian `u32`.
    pub fn u32(&mut self) -> Result<u32, String> {
        let b = self.take(4)?;
        Ok(u32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }

    /// Reads a little-endian IEEE 754 `f32`.
    pub fn f32(&mut self) -> Result<f32, String> {
        let b = self.take(4)?;
        Ok(f32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }

    /// Reads `n` little-endian IEEE 754 `f32` values.
    pub fn f32_vec(&mut self, n: usize) -> Result<Vec<f32>, String> {
        let bytes = self.take(n.checked_mul(4).ok_or("size overflow")?)?;
        let mut out = Vec::with_capacity(n);
        for chunk in bytes.chunks_exact(4) {
            out.push(f32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]));
        }
        Ok(out)
    }

    /// Reads `n` little-endian IEEE 754 binary16 values converted to `f32`.
    pub fn f16_vec(&mut self, n: usize) -> Result<Vec<f32>, String> {
        let bytes = self.take(n.checked_mul(2).ok_or("size overflow")?)?;
        let mut out = Vec::with_capacity(n);
        for chunk in bytes.chunks_exact(2) {
            out.push(f16_to_f32(u16::from_le_bytes([chunk[0], chunk[1]])));
        }
        Ok(out)
    }

    /// Reads a per-out-channel int8 tensor `[out_f, in_f]` and dequantizes it into row-major `f32`.
    pub fn q8_dequant(&mut self, rows: usize, cols: usize) -> Result<Vec<f32>, String> {
        let total = rows.checked_mul(cols).ok_or("tensor size overflow")?;
        let q_bytes = self.take(total)?;
        let scales = self.f16_vec(rows)?;
        let mut out = vec![0.0_f32; total];
        for (o, &scale) in scales.iter().enumerate() {
            let src = &q_bytes[o * cols..(o + 1) * cols];
            let dst = &mut out[o * cols..(o + 1) * cols];
            for (d, &q) in dst.iter_mut().zip(src.iter()) {
                *d = f32::from(q as i8) * scale;
            }
        }
        Ok(out)
    }

    /// Reads a per-out-channel int8 matrix `[out_f, in_f]` and stores it transposed `[in_f, out_f]`.
    pub fn q8_dequant_transposed(&mut self, out_f: usize, in_f: usize) -> Result<Vec<f32>, String> {
        let total = out_f.checked_mul(in_f).ok_or("tensor size overflow")?;
        let q_bytes = self.take(total)?;
        let scales = self.f16_vec(out_f)?;
        let mut out = vec![0.0_f32; total];
        for (o, &scale) in scales.iter().enumerate() {
            let src = &q_bytes[o * in_f..(o + 1) * in_f];
            for (k, &q) in src.iter().enumerate() {
                out[k * out_f + o] = f32::from(q as i8) * scale;
            }
        }
        Ok(out)
    }

    /// Reads `tok_emb` `[rows, cols]` keeping compact `i8` storage + per-row `f32` scales.
    pub fn q8_compact(&mut self, rows: usize, cols: usize) -> Result<(Vec<i8>, Vec<f32>), String> {
        let total = rows.checked_mul(cols).ok_or("tensor size overflow")?;
        let q_bytes = self.take(total)?;
        let q: Vec<i8> = q_bytes.iter().map(|&b| b as i8).collect();
        let scales = self.f16_vec(rows)?;
        Ok((q, scales))
    }
}

/// 4-way unrolled inner product for short vectors (cosine similarities / norms).
#[inline]
pub fn dot_f32(a: &[f32], b: &[f32]) -> f32 {
    let mut s0 = 0.0_f32;
    let mut s1 = 0.0_f32;
    let mut s2 = 0.0_f32;
    let mut s3 = 0.0_f32;
    let mut ac = a.chunks_exact(4);
    let mut bc = b.chunks_exact(4);
    for (x, y) in ac.by_ref().zip(bc.by_ref()) {
        s0 += x[0] * y[0];
        s1 += x[1] * y[1];
        s2 += x[2] * y[2];
        s3 += x[3] * y[3];
    }
    let mut sum = (s0 + s1) + (s2 + s3);
    for (&x, &y) in ac.remainder().iter().zip(bc.remainder().iter()) {
        sum += x * y;
    }
    sum
}

#[inline]
fn axpy_4rows(xs: [&[f32]; 4], w_t: &[f32], out_f: usize, ys: [&mut [f32]; 4]) {
    let [y0, y1, y2, y3] = ys;
    for (k, w_k) in w_t.chunks_exact(out_f).enumerate() {
        let a0 = xs[0][k];
        let a1 = xs[1][k];
        let a2 = xs[2][k];
        let a3 = xs[3][k];
        for ((((d0, d1), d2), d3), &w) in
            y0.iter_mut().zip(y1.iter_mut()).zip(y2.iter_mut()).zip(y3.iter_mut()).zip(w_k.iter())
        {
            *d0 += a0 * w;
            *d1 += a1 * w;
            *d2 += a2 * w;
            *d3 += a3 * w;
        }
    }
}

#[inline]
fn axpy_1row(x: &[f32], w_t: &[f32], out_f: usize, y: &mut [f32]) {
    for (&xk, w_k) in x.iter().zip(w_t.chunks_exact(out_f)) {
        for (d, &w) in y.iter_mut().zip(w_k.iter()) {
            *d += xk * w;
        }
    }
}

/// Computes `X[T, in_f] @ W_T[in_f, out_f] + B[out_f]`.
pub fn linear_batch(
    x: &[f32],
    t_len: usize,
    in_f: usize,
    w_t: &[f32],
    b: &[f32],
    out_f: usize,
) -> Vec<f32> {
    let mut out = vec![0.0_f32; t_len * out_f];
    for row in out.chunks_exact_mut(out_f) {
        row.copy_from_slice(b);
    }
    let mut t = 0usize;
    while t + 4 <= t_len {
        let x0 = &x[t * in_f..(t + 1) * in_f];
        let x1 = &x[(t + 1) * in_f..(t + 2) * in_f];
        let x2 = &x[(t + 2) * in_f..(t + 3) * in_f];
        let x3 = &x[(t + 3) * in_f..(t + 4) * in_f];
        let (y0, rest) = out[t * out_f..(t + 4) * out_f].split_at_mut(out_f);
        let (y1, rest) = rest.split_at_mut(out_f);
        let (y2, y3) = rest.split_at_mut(out_f);
        axpy_4rows([x0, x1, x2, x3], w_t, out_f, [y0, y1, y2, y3]);
        t += 4;
    }
    while t < t_len {
        let xt = &x[t * in_f..(t + 1) * in_f];
        let yt = &mut out[t * out_f..(t + 1) * out_f];
        axpy_1row(xt, w_t, out_f, yt);
        t += 1;
    }
    out
}

/// Evaluates a zero-padded dilated Conv1d block (`kernel_size = 5`, `pad = 2 * dilation`).
pub fn conv1d_block(x: &[f32], t_len: usize, d: usize, blk: &ConvBlock, y: &mut [f32]) {
    for row in y.chunks_exact_mut(d) {
        row.copy_from_slice(&blk.bias);
    }
    let dil = blk.dilation as isize;
    let pad = 2 * dil;

    for (k, w_tap_t) in blk.w_taps_t.iter().enumerate() {
        let shift = (k as isize) * dil - pad;
        let t_start = (-shift).max(0) as usize;
        let t_end = ((t_len as isize) - shift).clamp(0, t_len as isize) as usize;
        if t_start >= t_end {
            continue;
        }
        let mut t = t_start;
        while t + 4 <= t_end {
            let s0 = (t as isize + shift) as usize;
            let x0 = &x[s0 * d..(s0 + 1) * d];
            let x1 = &x[(s0 + 1) * d..(s0 + 2) * d];
            let x2 = &x[(s0 + 2) * d..(s0 + 3) * d];
            let x3 = &x[(s0 + 3) * d..(s0 + 4) * d];
            let (y0, rest) = y[t * d..(t + 4) * d].split_at_mut(d);
            let (y1, rest) = rest.split_at_mut(d);
            let (y2, y3) = rest.split_at_mut(d);
            axpy_4rows([x0, x1, x2, x3], w_tap_t, d, [y0, y1, y2, y3]);
            t += 4;
        }
        while t < t_end {
            let src_t = (t as isize + shift) as usize;
            let xt = &x[src_t * d..(src_t + 1) * d];
            let yt = &mut y[t * d..(t + 1) * d];
            axpy_1row(xt, w_tap_t, d, yt);
            t += 1;
        }
    }
}

/// Runs a bidirectional GRU layer returning concatenated `[T, 2 * hidden]` states.
pub fn run_bigru(x: &[f32], t_len: usize, dirs: &[GruDir; 2], hidden: usize) -> Vec<f32> {
    let mut out = vec![0.0_f32; t_len * 2 * hidden];
    run_gru_dir(x, t_len, &dirs[0], hidden, false, &mut out, 0);
    run_gru_dir(x, t_len, &dirs[1], hidden, true, &mut out, hidden);
    out
}

fn run_gru_dir(
    x: &[f32],
    t_len: usize,
    g: &GruDir,
    hidden: usize,
    reverse: bool,
    out: &mut [f32],
    out_offset: usize,
) {
    let gates = 3 * hidden;
    let x_proj = linear_batch(x, t_len, g.in_dim, &g.w_ih_t, &g.b_ih, gates);
    let mut h = vec![0.0_f32; hidden];
    let mut gh = vec![0.0_f32; gates];

    for step in 0..t_len {
        let t = if reverse { t_len - 1 - step } else { step };
        let gi = &x_proj[t * gates..(t + 1) * gates];
        gh.copy_from_slice(&g.b_hh);
        axpy_1row(&h, &g.w_hh_t, gates, &mut gh);
        for i in 0..hidden {
            let r = sigmoid(gi[i] + gh[i]);
            let z = sigmoid(gi[hidden + i] + gh[hidden + i]);
            let n = (gi[2 * hidden + i] + r * gh[2 * hidden + i]).tanh();
            h[i] = (1.0 - z) * n + z * h[i];
        }
        let dst = &mut out[t * 2 * hidden + out_offset..t * 2 * hidden + out_offset + hidden];
        dst.copy_from_slice(&h);
    }
}

/// Normalizes a vector in-place to unit L2 norm clamped at `1e-6`.
pub fn l2_normalize(v: &mut [f32]) {
    let norm = dot_f32(v, v).sqrt().max(1e-6);
    let inv = 1.0 / norm;
    for x in v.iter_mut() {
        *x *= inv;
    }
}

/// Computes the elementwise mean of rows `lo..hi` into `dst`.
pub fn mean_window(src: &[f32], lo: usize, hi: usize, dim: usize, dst: &mut [f32]) {
    dst.fill(0.0);
    let count = hi.saturating_sub(lo);
    if count == 0 {
        return;
    }
    for i in lo..hi {
        let row = &src[i * dim..(i + 1) * dim];
        for (d, &v) in dst.iter_mut().zip(row.iter()) {
            *d += v;
        }
    }
    let inv = 1.0 / (count as f32);
    for d in dst.iter_mut() {
        *d *= inv;
    }
}

/// Applies LayerNorm (`eps = 1e-5`) in-place over each row of width `dim`.
pub fn layernorm_inplace(x: &mut [f32], dim: usize, w: &[f32], b: &[f32]) {
    let inv_d = 1.0 / (dim as f32);
    for row in x.chunks_exact_mut(dim) {
        let mean: f32 = row.iter().sum::<f32>() * inv_d;
        let var: f32 = row.iter().map(|&v| (v - mean) * (v - mean)).sum::<f32>() * inv_d;
        let inv_std = 1.0 / (var + 1e-5).sqrt();
        for ((v, &wi), &bi) in row.iter_mut().zip(w.iter()).zip(b.iter()) {
            *v = (*v - mean) * inv_std * wi + bi;
        }
    }
}

/// Applies LayerNorm (`eps = 1e-5`) followed by exact `erf`-based GELU in-place.
pub fn layernorm_gelu_inplace(x: &mut [f32], dim: usize, w: &[f32], b: &[f32]) {
    let inv_d = 1.0 / (dim as f32);
    for row in x.chunks_exact_mut(dim) {
        let mean: f32 = row.iter().sum::<f32>() * inv_d;
        let var: f32 = row.iter().map(|&v| (v - mean) * (v - mean)).sum::<f32>() * inv_d;
        let inv_std = 1.0 / (var + 1e-5).sqrt();
        for ((v, &wi), &bi) in row.iter_mut().zip(w.iter()).zip(b.iter()) {
            *v = gelu((*v - mean) * inv_std * wi + bi);
        }
    }
}

#[inline]
fn sigmoid(x: f32) -> f32 {
    1.0 / (1.0 + (-x.clamp(-40.0, 40.0)).exp())
}

#[inline]
fn erf_f32(x: f32) -> f32 {
    let sign = f64::from(x.signum());
    let ax = f64::from(x.abs());
    let t = 1.0 / (1.0 + 0.327_591_1 * ax);
    let poly = (((((1.061_405_429 * t - 1.453_152_027) * t) + 1.421_413_741) * t - 0.284_496_736)
        * t
        + 0.254_829_592)
        * t;
    let y = 1.0 - poly * (-ax * ax).exp();
    (sign * y) as f32
}

/// Exact `erf`-based Gaussian Error Linear Unit (`0.5 * x * (1 + erf(x / sqrt(2)))`).
#[inline]
pub fn gelu(x: f32) -> f32 {
    0.5 * x * (1.0 + erf_f32(x * std::f32::consts::FRAC_1_SQRT_2))
}
