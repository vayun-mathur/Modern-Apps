// ICC CLUT interpolation and PCS (XYZ / Lab v2 / Lab v4) -> sRGB evaluation.
// Included from `icc.rs`.

impl IccClut {
    fn eval(&self, inputs: &[f64]) -> [f64; 3] {
        let n = self.dims.len();
        if n == 0 || self.n_out < 3 {
            return [0.0; 3];
        }
        // ICC CLUT layout: channel 0 varies slowest, channel n-1 varies fastest.
        let mut strides = [1usize; 4];
        for i in (0..n.saturating_sub(1)).rev() {
            strides[i] = strides[i + 1] * self.dims[i + 1];
        }
        let mut idx0 = [0usize; 4];
        let mut idx1 = [0usize; 4];
        let mut frac = [0.0f64; 4];
        for i in 0..n.min(4) {
            let d = self.dims[i];
            let pos = inputs[i].clamp(0.0, 1.0) * (d - 1) as f64;
            let i0 = (pos.floor() as usize).min(d - 1);
            idx0[i] = i0;
            idx1[i] = (i0 + 1).min(d - 1);
            frac[i] = pos - i0 as f64;
        }
        let at = |cell: usize| -> [f64; 3] {
            let base = cell * self.n_out;
            [
                self.data[base] as f64 / 65535.0,
                self.data[base + 1] as f64 / 65535.0,
                self.data[base + 2] as f64 / 65535.0,
            ]
        };
        if n == 3 {
            // Tetrahedral interpolation (Sakamoto): 4 lookups, exact on neutral axis.
            let c000 = at(idx0[0] * strides[0] + idx0[1] * strides[1] + idx0[2]);
            let c111 = at(idx1[0] * strides[0] + idx1[1] * strides[1] + idx1[2]);
            let (fx, fy, fz) = (frac[0], frac[1], frac[2]);
            let (p1, p2, w0, w1, w2, w3) = if fx >= fy {
                if fy >= fz {
                    (
                        at(idx1[0] * strides[0] + idx0[1] * strides[1] + idx0[2]),
                        at(idx1[0] * strides[0] + idx1[1] * strides[1] + idx0[2]),
                        1.0 - fx, fx - fy, fy - fz, fz,
                    )
                } else if fx >= fz {
                    (
                        at(idx1[0] * strides[0] + idx0[1] * strides[1] + idx0[2]),
                        at(idx1[0] * strides[0] + idx0[1] * strides[1] + idx1[2]),
                        1.0 - fx, fx - fz, fz - fy, fy,
                    )
                } else {
                    (
                        at(idx0[0] * strides[0] + idx0[1] * strides[1] + idx1[2]),
                        at(idx1[0] * strides[0] + idx0[1] * strides[1] + idx1[2]),
                        1.0 - fz, fz - fx, fx - fy, fy,
                    )
                }
            } else if fz >= fy {
                (
                    at(idx0[0] * strides[0] + idx0[1] * strides[1] + idx1[2]),
                    at(idx0[0] * strides[0] + idx1[1] * strides[1] + idx1[2]),
                    1.0 - fz, fz - fy, fy - fx, fx,
                )
            } else if fz >= fx {
                (
                    at(idx0[0] * strides[0] + idx1[1] * strides[1] + idx0[2]),
                    at(idx0[0] * strides[0] + idx1[1] * strides[1] + idx1[2]),
                    1.0 - fy, fy - fz, fz - fx, fx,
                )
            } else {
                (
                    at(idx0[0] * strides[0] + idx1[1] * strides[1] + idx0[2]),
                    at(idx1[0] * strides[0] + idx1[1] * strides[1] + idx0[2]),
                    1.0 - fy, fy - fx, fx - fz, fz,
                )
            };
            return [
                w0 * c000[0] + w1 * p1[0] + w2 * p2[0] + w3 * c111[0],
                w0 * c000[1] + w1 * p1[1] + w2 * p2[1] + w3 * c111[1],
                w0 * c000[2] + w1 * p1[2] + w2 * p2[2] + w3 * c111[2],
            ];
        }
        // General multilinear interpolation (1D / 2D / 4D hypercube: 2^n corners <= 16).
        let corners = 1usize << n.min(4);
        let mut out = [0.0f64; 3];
        for corner in 0..corners {
            let mut weight = 1.0f64;
            let mut cell = 0usize;
            for i in 0..n.min(4) {
                if (corner >> i) & 1 == 1 {
                    weight *= frac[i];
                    cell += idx1[i] * strides[i];
                } else {
                    weight *= 1.0 - frac[i];
                    cell += idx0[i] * strides[i];
                }
            }
            if weight == 0.0 {
                continue;
            }
            let c = at(cell);
            out[0] += weight * c[0];
            out[1] += weight * c[1];
            out[2] += weight * c[2];
        }
        out
    }
}

impl IccLut {
    fn to_argb(&self, comps: &[f64]) -> Option<u32> {
        if comps.len() < self.n_in {
            return None;
        }
        let mut inp = [0.0f64; 4];
        for i in 0..self.n_in.min(4) {
            let v = comps[i].clamp(0.0, 1.0);
            inp[i] = match &self.a_curves {
                Some(curves) => sample_curve_lut(&curves[i], v),
                None => v,
            };
        }
        let mut out = match &self.clut {
            Some(clut) => clut.eval(&inp[..self.n_in]),
            None => [inp[0], inp[1], inp[2]],
        };
        if let Some(m_curves) = &self.m_curves {
            for i in 0..3 {
                out[i] = sample_curve_lut(&m_curves[i], out[i]);
            }
        }
        if let Some((m, o)) = &self.matrix {
            let v = out;
            out = [
                (m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2] + o[0]).clamp(0.0, 1.0),
                (m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2] + o[1]).clamp(0.0, 1.0),
                (m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2] + o[2]).clamp(0.0, 1.0),
            ];
        }
        if let Some(b_curves) = &self.b_curves {
            for i in 0..3 {
                out[i] = sample_curve_lut(&b_curves[i], out[i]);
            }
        }
        let (x, y, z) = match self.pcs {
            PcsKind::Xyz => {
                const S: f64 = 65535.0 / 32768.0;
                (out[0] * S, out[1] * S, out[2] * S)
            }
            PcsKind::LabV2 => {
                let l = (out[0] * (65535.0 / 65280.0) * 100.0).clamp(0.0, 100.0);
                let a = out[1] * (65535.0 / 256.0) - 128.0;
                let b = out[2] * (65535.0 / 256.0) - 128.0;
                lab_pcs_to_xyz(l, a, b, self.pcs_white)
            }
            PcsKind::LabV4 => {
                let l = (out[0] * 100.0).clamp(0.0, 100.0);
                let a = out[1] * 255.0 - 128.0;
                let b = out[2] * 255.0 - 128.0;
                lab_pcs_to_xyz(l, a, b, self.pcs_white)
            }
        };
        Some(xyz_to_srgb_argb(x, y, z, self.pcs_white))
    }
}

fn lab_pcs_to_xyz(l: f64, a: f64, b: f64, white: [f64; 3]) -> (f64, f64, f64) {
    let fy = (l + 16.0) / 116.0;
    let fx = a / 500.0 + fy;
    let fz = fy - b / 200.0;
    const EPS: f64 = 216.0 / 24389.0;
    const KAPPA: f64 = 24389.0 / 27.0;
    let fx3 = fx * fx * fx;
    let fy3 = fy * fy * fy;
    let fz3 = fz * fz * fz;
    let xr = if fx3 > EPS { fx3 } else { (116.0 * fx - 16.0) / KAPPA };
    let yr = if l > KAPPA * EPS { fy3 } else { l / KAPPA };
    let zr = if fz3 > EPS { fz3 } else { (116.0 * fz - 16.0) / KAPPA };
    (xr * white[0], yr * white[1], zr * white[2])
}

fn xyz_to_srgb_argb(x: f64, y: f64, z: f64, white: [f64; 3]) -> u32 {
    let (x, y, z) = adapt_to_d65(x, y, z, white);
    let r_lin = 3.2406 * x - 1.5372 * y - 0.4986 * z;
    let g_lin = -0.9689 * x + 1.8758 * y + 0.0415 * z;
    let b_lin = 0.0557 * x - 0.2040 * y + 1.0570 * z;
    let gamma_corr = |u: f64| -> f64 {
        let u = u.clamp(0.0, 1.0);
        if u <= 0.0031308 {
            12.92 * u
        } else {
            1.055 * u.powf(1.0 / 2.4) - 0.055
        }
    };
    rgb_to_argb(gamma_corr(r_lin), gamma_corr(g_lin), gamma_corr(b_lin))
}
