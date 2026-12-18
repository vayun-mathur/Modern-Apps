// Full-precision (1/2/4/8/12/16-bit) sample unpackers, bilinear mask sampler,
// and MaskPolarity. Included from `images.rs`.

pub(crate) const MAX_UNPACKED_SAMPLE_BYTES: usize = 64 * 1024 * 1024;

pub(crate) fn unpack_samples_to_bytes(samples: &[u8], w: usize, h: usize, ncomp: usize, bpc: u32) -> Option<Vec<u8>> {
    unpack_samples_decimated(samples, w, h, ncomp, bpc, 1).map(|(_, _, v)| v)
}

pub(crate) fn unpack_samples_decimated(
    samples: &[u8],
    w: usize,
    h: usize,
    ncomp: usize,
    bpc: u32,
    step: usize,
) -> Option<(usize, usize, Vec<u8>)> {
    if w == 0 || h == 0 || ncomp == 0 {
        return None;
    }
    let bpc = match bpc {
        1 | 2 | 4 | 8 | 12 | 16 => bpc,
        _ => 8,
    };
    let step = step.max(1);
    let ow = w.div_ceil(step);
    let oh = h.div_ceil(step);
    let out_len = ow.checked_mul(oh)?.checked_mul(ncomp)?;
    if out_len > MAX_UNPACKED_SAMPLE_BYTES {
        return None;
    }
    let row_bytes = w.checked_mul(ncomp)?.checked_mul(bpc as usize)?.div_ceil(8);
    let mut out = vec![0u8; out_len];
    for oy in 0..oh {
        let row_start = (oy * step) * row_bytes;
        for ox in 0..ow {
            let sx = ox * step;
            let obase = (oy * ow + ox) * ncomp;
            for c in 0..ncomp {
                let si = sx * ncomp + c;
                let raw: u32 = match bpc {
                    8 => samples.get(row_start + si).copied().unwrap_or(0) as u32,
                    16 => samples.get(row_start + si * 2).copied().unwrap_or(0) as u32,
                    _ => {
                        let bit_off = si * bpc as usize;
                        let mut acc = 0u32;
                        for k in 0..bpc as usize {
                            let bp = bit_off + k;
                            let byte = samples.get(row_start + bp / 8).copied().unwrap_or(0);
                            acc = (acc << 1) | ((byte >> (7 - (bp % 8))) & 1) as u32;
                        }
                        acc
                    }
                };
                out[obase + c] = match bpc {
                    1 => if raw != 0 { 255 } else { 0 },
                    2 => (raw * 85) as u8,
                    4 => (raw * 17) as u8,
                    12 => (raw >> 4) as u8,
                    _ => raw as u8,
                };
            }
        }
    }
    Some((ow, oh, out))
}

/// Unpack `bpc`-bit samples into raw integer `u16` values (`0..=(1<<bpc)-1`),
/// preserving full 12-bit and 16-bit precision for `/Decode`, `ColorSpace`, and
/// color-key `/Mask` evaluation. Keeps every `step`-th pixel and row.
pub(crate) fn unpack_samples_decimated_u16(
    samples: &[u8],
    w: usize,
    h: usize,
    ncomp: usize,
    bpc: u32,
    step: usize,
) -> Option<(usize, usize, Vec<u16>)> {
    if w == 0 || h == 0 || ncomp == 0 {
        return None;
    }
    let bpc = match bpc {
        1 | 2 | 4 | 8 | 12 | 16 => bpc,
        _ => 8,
    };
    let step = step.max(1);
    let ow = w.div_ceil(step);
    let oh = h.div_ceil(step);
    let out_len = ow.checked_mul(oh)?.checked_mul(ncomp)?;
    if out_len > MAX_UNPACKED_SAMPLE_BYTES {
        return None;
    }
    let row_bytes = w
        .checked_mul(ncomp)?
        .checked_mul(bpc as usize)?
        .div_ceil(8);
    let mut out = vec![0u16; out_len];
    for oy in 0..oh {
        let row_start = (oy * step) * row_bytes;
        for ox in 0..ow {
            let sx = ox * step;
            let obase = (oy * ow + ox) * ncomp;
            for c in 0..ncomp {
                let si = sx * ncomp + c;
                let raw: u16 = match bpc {
                    8 => samples.get(row_start + si).copied().unwrap_or(0) as u16,
                    16 => {
                        let hi = samples.get(row_start + si * 2).copied().unwrap_or(0) as u16;
                        let lo = samples.get(row_start + si * 2 + 1).copied().unwrap_or(0) as u16;
                        (hi << 8) | lo
                    }
                    _ => {
                        let bit_off = si * bpc as usize;
                        let mut acc = 0u16;
                        for k in 0..bpc as usize {
                            let bp = bit_off + k;
                            let byte = samples.get(row_start + bp / 8).copied().unwrap_or(0);
                            acc = (acc << 1) | ((byte >> (7 - (bp % 8))) & 1) as u16;
                        }
                        acc
                    }
                };
                out[obase + c] = raw;
            }
        }
    }
    Some((ow, oh, out))
}

/// Bilinear sample of a `sw*sh` 1-channel (0..255) buffer at fractional (sx,sy).
fn bilinear_mask_sample(buf: &[u8], sw: usize, sh: usize, sx: f64, sy: f64) -> u8 {
    if sw == 0 || sh == 0 {
        return 0;
    }
    let x0 = sx.floor().clamp(0.0, (sw - 1) as f64) as usize;
    let y0 = sy.floor().clamp(0.0, (sh - 1) as f64) as usize;
    let x1 = (x0 + 1).min(sw - 1);
    let y1 = (y0 + 1).min(sh - 1);
    let fx = (sx - x0 as f64).clamp(0.0, 1.0);
    let fy = (sy - y0 as f64).clamp(0.0, 1.0);
    let s00 = buf.get(y0 * sw + x0).copied().unwrap_or(0) as f64;
    let s10 = buf.get(y0 * sw + x1).copied().unwrap_or(0) as f64;
    let s01 = buf.get(y1 * sw + x0).copied().unwrap_or(0) as f64;
    let s11 = buf.get(y1 * sw + x1).copied().unwrap_or(0) as f64;
    let top = s00 * (1.0 - fx) + s10 * fx;
    let bot = s01 * (1.0 - fx) + s11 * fx;
    (top * (1.0 - fy) + bot * fy).round().clamp(0.0, 255.0) as u8
}

/// Which convention a mask stream's samples follow.
#[derive(Copy, Clone, PartialEq)]
pub(crate) enum MaskPolarity {
    /// `/SMask` (§11.6.5.3): sample 1 = opaque.
    GrayLuminance,
    /// Explicit stencil `/Mask` (§8.9.6.4): sample 1 = masked out.
    StencilMaskedIf1,
}
