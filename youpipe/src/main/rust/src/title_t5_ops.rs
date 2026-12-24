//! Compact int4/int8 tensor storage and pure-CPU SIMD-friendly math primitives for
//! `youpipe_title_t5_v5.bin`.
//!
//! Weights stay packed in 4-bit nibbles (with pre-converted `f32` per-group scales) so RAM stays
//! small on mobile (~12 MB total). For multi-row projections (`rows >= 4`, i.e. all encoder and
//! cross-attention K/V projections), `Q4Matrix::matmul_batch` unpacks a small 64-output-channel
//! L2-resident tile `[in_f, 64]` once and sweeps all rows with a 4-row contiguous `f32` AXPY loop
//! that LLVM auto-vectorizes cleanly into NEON/SSE/AVX FMA instructions in 100% safe Rust.

use crate::sb_v5_ops::BinCursor;

/// Output-channel tile width for L2-resident transposed AXPY (`in_f <= 1536` -> tile <= 384 KB).
const OUT_TILE: usize = 64;

/// Compact symmetric group-wise int4 matrix `[out_f, in_f]`.
pub struct Q4Matrix {
    /// Number of output rows.
    pub out_f: usize,
    /// Number of input columns (even and divisible by `group_size`).
    pub in_f: usize,
    /// Quantization group width (`32` for shared embedding, `64` for transformer linear layers).
    pub group_size: usize,
    /// Packed bytes `[out_f * (in_f / 2)]`: low nibble = even col, high nibble = odd col (`q = nib - 8`).
    pub packed: Vec<u8>,
    /// Pre-converted `f32` group scales `[out_f * (in_f / group_size)]`.
    pub scales: Vec<f32>,
}

/// Compact per-out-channel int8 matrix `[out_f, in_f]`.
pub struct Q8Matrix {
    /// Number of output rows.
    pub out_f: usize,
    /// Number of input columns.
    pub in_f: usize,
    /// Row-major `i8` weights `[out_f * in_f]`.
    pub q: Vec<i8>,
    /// Pre-converted `f32` per-row scales `[out_f]`.
    pub scales: Vec<f32>,
}

/// Shared tied token embedding / LM head weight matrix (int4 or int8).
pub enum T5Emb {
    /// Symmetric group-wise int4 (`emb_bits == 4`).
    Q4(Q4Matrix),
    /// Per-row int8 (`emb_bits == 8`).
    Q8(Q8Matrix),
}

impl Q4Matrix {
    /// Parses a `wq4(out_f, in_f, group_size)` tensor from `cur`.
    pub fn read(
        cur: &mut BinCursor<'_>,
        out_f: usize,
        in_f: usize,
        group_size: usize,
    ) -> Result<Self, String> {
        if group_size == 0 || group_size % 8 != 0 || in_f % group_size != 0 {
            return Err(format!("invalid Q4 shape ({out_f}, {in_f}) group_size={group_size}"));
        }
        let half = in_f / 2;
        let ng = in_f / group_size;
        let packed_len = out_f.checked_mul(half).ok_or("Q4 packed overflow")?;
        let scales_len = out_f.checked_mul(ng).ok_or("Q4 scales overflow")?;
        let packed = cur.take(packed_len)?.to_vec();
        let scales = cur.f16_vec(scales_len)?;
        Ok(Self { out_f, in_f, group_size, packed, scales })
    }

    /// Dequantizes a single row `row_idx` into `dst` (length `in_f`).
    pub fn dequant_row(&self, row_idx: usize, dst: &mut [f32]) {
        let half = self.in_f / 2;
        let half_g = self.group_size / 2;
        let ng = self.in_f / self.group_size;
        let p_row = &self.packed[row_idx * half..(row_idx + 1) * half];
        let s_row = &self.scales[row_idx * ng..(row_idx + 1) * ng];
        for (g, &scale) in s_row.iter().enumerate() {
            let p_blk = &p_row[g * half_g..(g + 1) * half_g];
            let d_blk = &mut dst[g * self.group_size..(g + 1) * self.group_size];
            for (j, &b) in p_blk.iter().enumerate() {
                let q0 = f32::from((b & 0x0f) as i8 - 8);
                let q1 = f32::from((b >> 4) as i8 - 8);
                d_blk[2 * j] = q0 * scale;
                d_blk[2 * j + 1] = q1 * scale;
            }
        }
    }

    /// Unpacks output rows `o0..o0+tile` into transposed `[in_f, tile]` (`tile <= OUT_TILE`).
    fn unpack_tile_t(&self, o0: usize, tile: usize, buf: &mut [f32]) {
        let half = self.in_f / 2;
        let half_g = self.group_size / 2;
        let ng = self.in_f / self.group_size;
        for dt in 0..tile {
            let row_o = o0 + dt;
            let p_row = &self.packed[row_o * half..(row_o + 1) * half];
            let s_row = &self.scales[row_o * ng..(row_o + 1) * ng];
            for (g, &scale) in s_row.iter().enumerate() {
                let p_blk = &p_row[g * half_g..(g + 1) * half_g];
                let k_base = g * self.group_size;
                for (j, &b) in p_blk.iter().enumerate() {
                    let q0 = f32::from((b & 0x0f) as i8 - 8) * scale;
                    let q1 = f32::from((b >> 4) as i8 - 8) * scale;
                    buf[(k_base + 2 * j) * tile + dt] = q0;
                    buf[(k_base + 2 * j + 1) * tile + dt] = q1;
                }
            }
        }
    }

    /// Computes `out[rows, out_f] = x[rows, in_f] @ W^T`.
    pub fn matmul_batch(&self, x: &[f32], rows: usize, out: &mut [f32]) {
        if rows == 0 {
            return;
        }
        if rows >= 4 {
            self.matmul_tiled_axpy(x, rows, out);
            return;
        }
        self.matmul_small_batch(x, rows, out);
    }

    /// L2-tiled `[in_f, OUT_TILE]` transposed `f32` AXPY path for `rows >= 4`.
    fn matmul_tiled_axpy(&self, x: &[f32], rows: usize, out: &mut [f32]) {
        out[..rows * self.out_f].fill(0.0);
        let mut tile_buf = vec![0.0_f32; self.in_f * OUT_TILE];

        let mut o0 = 0usize;
        while o0 < self.out_f {
            let tile = (self.out_f - o0).min(OUT_TILE);
            let w_t = &mut tile_buf[..self.in_f * tile];
            self.unpack_tile_t(o0, tile, w_t);

            let mut r = 0usize;
            while r + 4 <= rows {
                let x0 = &x[r * self.in_f..(r + 1) * self.in_f];
                let x1 = &x[(r + 1) * self.in_f..(r + 2) * self.in_f];
                let x2 = &x[(r + 2) * self.in_f..(r + 3) * self.in_f];
                let x3 = &x[(r + 3) * self.in_f..(r + 4) * self.in_f];
                let (r0, rest) = out[r * self.out_f..(r + 4) * self.out_f].split_at_mut(self.out_f);
                let (r1, rest) = rest.split_at_mut(self.out_f);
                let (r2, r3) = rest.split_at_mut(self.out_f);
                axpy_4rows_tile(
                    [x0, x1, x2, x3],
                    w_t,
                    tile,
                    [
                        &mut r0[o0..o0 + tile],
                        &mut r1[o0..o0 + tile],
                        &mut r2[o0..o0 + tile],
                        &mut r3[o0..o0 + tile],
                    ],
                );
                r += 4;
            }
            while r < rows {
                let xr = &x[r * self.in_f..(r + 1) * self.in_f];
                let yr = &mut out[r * self.out_f + o0..r * self.out_f + o0 + tile];
                axpy_1row_tile(xr, w_t, tile, yr);
                r += 1;
            }
            o0 += tile;
        }
    }

    /// Direct deinterleaved SIMD dot path for `rows` in `1..=3` (single/beam-3 decode steps).
    fn matmul_small_batch(&self, x: &[f32], rows: usize, out: &mut [f32]) {
        match rows {
            3 => self.run_small_batch::<3>(x, out),
            2 => self.run_small_batch::<2>(x, out),
            _ => self.run_small_batch::<1>(x, out),
        }
    }

    fn run_small_batch<const N: usize>(&self, x: &[f32], out: &mut [f32]) {
        let half = self.in_f / 2;
        let half_g = self.group_size / 2;
        let ng = self.in_f / self.group_size;
        let mut xe = vec![0.0_f32; N * half];
        let mut xo = vec![0.0_f32; N * half];
        let mut gsum = vec![0.0_f32; N * ng];
        for k in 0..N {
            prep_row(
                &x[k * self.in_f..(k + 1) * self.in_f],
                half_g,
                &mut xe[k * half..(k + 1) * half],
                &mut xo[k * half..(k + 1) * half],
                &mut gsum[k * ng..(k + 1) * ng],
            );
        }
        let e: [&[f32]; N] = std::array::from_fn(|k| &xe[k * half..(k + 1) * half]);
        let o: [&[f32]; N] = std::array::from_fn(|k| &xo[k * half..(k + 1) * half]);
        let gs: [&[f32]; N] = std::array::from_fn(|k| &gsum[k * ng..(k + 1) * ng]);

        for row_o in 0..self.out_f {
            let p_row = &self.packed[row_o * half..(row_o + 1) * half];
            let s_row = &self.scales[row_o * ng..(row_o + 1) * ng];
            let v = match half_g {
                32 => dot_n_const::<N, 32>(p_row, s_row, e, o, gs),
                16 => dot_n_const::<N, 16>(p_row, s_row, e, o, gs),
                _ => dot_n_dyn::<N>(p_row, s_row, half_g, e, o, gs),
            };
            for (k, &val) in v.iter().enumerate() {
                out[k * self.out_f + row_o] = val;
            }
        }
    }
}

#[inline]
fn axpy_4rows_tile(xs: [&[f32]; 4], w_t: &[f32], tile: usize, ys: [&mut [f32]; 4]) {
    let [y0, y1, y2, y3] = ys;
    for (k, w_k) in w_t.chunks_exact(tile).enumerate() {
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
fn axpy_1row_tile(x: &[f32], w_t: &[f32], tile: usize, y: &mut [f32]) {
    for (&xk, w_k) in x.iter().zip(w_t.chunks_exact(tile)) {
        for (d, &w) in y.iter_mut().zip(w_k.iter()) {
            *d += xk * w;
        }
    }
}

#[inline]
fn prep_row(x: &[f32], half_g: usize, xe: &mut [f32], xo: &mut [f32], gsum: &mut [f32]) {
    for (j, pair) in x.chunks_exact(2).enumerate() {
        xe[j] = pair[0];
        xo[j] = pair[1];
    }
    for (g, slot) in gsum.iter_mut().enumerate() {
        let base = g * half_g;
        let mut s = 0.0_f32;
        for j in 0..half_g {
            s += xe[base + j] + xo[base + j];
        }
        *slot = 8.0 * s;
    }
}

#[inline]
fn dot_n_const<const N: usize, const HG: usize>(
    p_row: &[u8],
    s_row: &[f32],
    xe: [&[f32]; N],
    xo: [&[f32]; N],
    gsum: [&[f32]; N],
) -> [f32; N] {
    let mut tot = [0.0_f32; N];
    for (g, &scale) in s_row.iter().enumerate() {
        let base = g * HG;
        let p = &p_row[base..base + HG];
        let mut acc = [[0.0_f32; 4]; N];
        let mut c = 0usize;
        while c < HG {
            let mut w0 = [0.0_f32; 4];
            let mut w1 = [0.0_f32; 4];
            for l in 0..4 {
                let b = p[c + l];
                w0[l] = f32::from(b & 0x0f);
                w1[l] = f32::from(b >> 4);
            }
            for k in 0..N {
                let ek = &xe[k][base + c..base + c + 4];
                let ok = &xo[k][base + c..base + c + 4];
                for l in 0..4 {
                    acc[k][l] += w0[l] * ek[l] + w1[l] * ok[l];
                }
            }
            c += 4;
        }
        for k in 0..N {
            let s = (acc[k][0] + acc[k][1]) + (acc[k][2] + acc[k][3]);
            tot[k] += (s - gsum[k][g]) * scale;
        }
    }
    tot
}

#[inline]
fn dot_n_dyn<const N: usize>(
    p_row: &[u8],
    s_row: &[f32],
    hg: usize,
    xe: [&[f32]; N],
    xo: [&[f32]; N],
    gsum: [&[f32]; N],
) -> [f32; N] {
    let mut tot = [0.0_f32; N];
    for (g, &scale) in s_row.iter().enumerate() {
        let base = g * hg;
        let mut acc = [[0.0_f32; 4]; N];
        let mut c = 0usize;
        while c < hg {
            let mut w0 = [0.0_f32; 4];
            let mut w1 = [0.0_f32; 4];
            for l in 0..4 {
                let b = p_row[base + c + l];
                w0[l] = f32::from(b & 0x0f);
                w1[l] = f32::from(b >> 4);
            }
            for k in 0..N {
                let ek = &xe[k][base + c..base + c + 4];
                let ok = &xo[k][base + c..base + c + 4];
                for l in 0..4 {
                    acc[k][l] += w0[l] * ek[l] + w1[l] * ok[l];
                }
            }
            c += 4;
        }
        for k in 0..N {
            let s = (acc[k][0] + acc[k][1]) + (acc[k][2] + acc[k][3]);
            tot[k] += (s - gsum[k][g]) * scale;
        }
    }
    tot
}

impl Q8Matrix {
    /// Parses a `wq8(out_f, in_f)` tensor from `cur`.
    pub fn read(cur: &mut BinCursor<'_>, out_f: usize, in_f: usize) -> Result<Self, String> {
        let (q, scales) = cur.q8_compact(out_f, in_f)?;
        Ok(Self { out_f, in_f, q, scales })
    }

    /// Dequantizes a single row into `dst`.
    pub fn dequant_row(&self, row_idx: usize, dst: &mut [f32]) {
        let scale = self.scales[row_idx];
        let src = &self.q[row_idx * self.in_f..(row_idx + 1) * self.in_f];
        for (d, &q) in dst.iter_mut().zip(src.iter()) {
            *d = f32::from(q) * scale;
        }
    }

    /// Computes `out[rows, out_f] = x[rows, in_f] @ W^T`.
    pub fn matmul_batch(&self, x: &[f32], rows: usize, out: &mut [f32]) {
        for r in 0..rows {
            let xr = &x[r * self.in_f..(r + 1) * self.in_f];
            let yr = &mut out[r * self.out_f..(r + 1) * self.out_f];
            for (o, y_slot) in yr.iter_mut().enumerate() {
                let qr = &self.q[o * self.in_f..(o + 1) * self.in_f];
                let mut acc = 0.0_f32;
                for (&xv, &qv) in xr.iter().zip(qr.iter()) {
                    acc += xv * f32::from(qv);
                }
                *y_slot = acc * self.scales[o];
            }
        }
    }
}

impl T5Emb {
    /// Dequantizes one token embedding row into `dst`.
    pub fn embed_row(&self, tid: usize, dst: &mut [f32]) {
        match self {
            Self::Q4(m) => m.dequant_row(tid, dst),
            Self::Q8(m) => m.dequant_row(tid, dst),
        }
    }

    /// Computes LM head logits `out[rows, vocab] = x[rows, d_model] @ shared^T`.
    pub fn lm_head_batch(&self, x: &[f32], rows: usize, out: &mut [f32]) {
        match self {
            Self::Q4(m) => m.matmul_batch(x, rows, out),
            Self::Q8(m) => m.matmul_batch(x, rows, out),
        }
    }
}

/// Applies T5 RMSNorm (`eps = 1e-6`, no bias) over each row of width `dim`.
pub fn rms_norm_batch(x: &[f32], w: &[f32], dim: usize, out: &mut [f32]) {
    let inv_d = 1.0 / (dim as f32);
    for (src, dst) in x.chunks_exact(dim).zip(out.chunks_exact_mut(dim)) {
        let mut sq = 0.0_f32;
        for &v in src {
            sq += v * v;
        }
        let inv_rms = 1.0 / (sq * inv_d + 1e-6).sqrt();
        for ((d, &v), &wi) in dst.iter_mut().zip(src.iter()).zip(w.iter()) {
            *d = v * inv_rms * wi;
        }
    }
}

/// Applies numerically stable softmax in-place over `row`.
#[inline]
pub fn softmax_inplace(row: &mut [f32]) {
    let mut m = f32::NEG_INFINITY;
    for &v in row.iter() {
        if v > m {
            m = v;
        }
    }
    let mut sum = 0.0_f32;
    for v in row.iter_mut() {
        let e = (*v - m).exp();
        *v = e;
        sum += e;
    }
    let inv = 1.0 / sum;
    for v in row.iter_mut() {
        *v *= inv;
    }
}

/// Applies numerically stable log-softmax in-place over `row`.
#[inline]
pub fn log_softmax_inplace(row: &mut [f32]) {
    let mut m = f32::NEG_INFINITY;
    for &v in row.iter() {
        if v > m {
            m = v;
        }
    }
    let mut sum = 0.0_f32;
    for &v in row.iter() {
        sum += (v - m).exp();
    }
    let lse = m + sum.ln();
    for v in row.iter_mut() {
        *v -= lse;
    }
}

/// Computes T5's 32-bucket relative position index (`max_distance = 128`, `rel_pos = k_pos - q_pos`).
#[inline]
pub fn t5_rel_bucket(rel_pos: i32, bidirectional: bool) -> usize {
    let mut num_buckets = 32_i32;
    let max_distance = 128.0_f64;
    let mut rb = 0_i32;
    let rp = if bidirectional {
        num_buckets /= 2;
        if rel_pos > 0 {
            rb += num_buckets;
        }
        rel_pos.abs()
    } else {
        -rel_pos.min(0)
    };
    let max_exact = num_buckets / 2;
    if rp < max_exact {
        return (rb + rp) as usize;
    }
    let ratio = (f64::from(rp.max(1)) / f64::from(max_exact)).ln()
        / (max_distance / f64::from(max_exact)).ln();
    let val = max_exact + (ratio * f64::from(num_buckets - max_exact)) as i32;
    (rb + val.min(num_buckets - 1)) as usize
}

/// SiLU activation (`x / (1 + exp(-x))`).
#[inline]
pub fn silu(x: f32) -> f32 {
    x / (1.0 + (-x).exp())
}

/// Clamped logistic sigmoid matching `NumpyDeArrowT5.gate_prob`.
#[inline]
pub fn sigmoid_clamped(x: f32) -> f32 {
    1.0 / (1.0 + (-x.clamp(-40.0, 40.0)).exp())
}
