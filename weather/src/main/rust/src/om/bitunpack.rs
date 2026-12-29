//! Horizontal and 128-bit vertical bit-unpacking matching TurboPFor's `bitunpack.c`.
//!
//! All functions return the exact number of input bytes consumed and reject truncated
//! inputs with [`OmError::OutOfBoundRead`].

use super::OmError;

/// Ceiling division by 8 (`PAD8`).
#[inline]
pub(crate) fn pad8(bits: usize) -> usize {
    bits.div_ceil(8)
}

/// Extract `b` bits starting at bit offset `bit_pos` from `src` (little-endian bitstream).
#[inline]
fn read_bits_le(src: &[u8], bit_pos: usize, b: usize) -> Result<u64, OmError> {
    let byte_idx = bit_pos / 8;
    let bit_shift = bit_pos % 8;
    let span = (bit_shift + b).div_ceil(8);
    let bytes = src.get(byte_idx..byte_idx + span).ok_or(OmError::OutOfBoundRead)?;
    let mut acc = 0u128;
    for (i, &byte) in bytes.iter().enumerate() {
        acc |= u128::from(byte) << (i * 8);
    }
    let shifted = acc >> bit_shift;
    let mask = if b == 64 { u128::from(u64::MAX) } else { (1u128 << b) - 1 };
    Ok((shifted & mask) as u64)
}

/// Horizontally unpack `out.len()` integers of width `b` (`0..=8`) into `u8`.
pub(crate) fn bitunpack_horiz_u8(input: &[u8], out: &mut [u8], b: u8) -> Result<usize, OmError> {
    let b = usize::from(b);
    if b > 8 {
        return Err(OmError::OutOfBoundRead);
    }
    if out.is_empty() || b == 0 {
        out.fill(0);
        return Ok(0);
    }
    let nbytes = pad8(out.len().checked_mul(b).ok_or(OmError::OutOfBoundRead)?);
    let src = input.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
    for (i, dst) in out.iter_mut().enumerate() {
        *dst = read_bits_le(src, i * b, b)? as u8;
    }
    Ok(nbytes)
}

/// Horizontally unpack `out.len()` integers of width `b` (`0..=16`) into `u16`.
pub(crate) fn bitunpack_horiz_u16(input: &[u8], out: &mut [u16], b: u8) -> Result<usize, OmError> {
    let b = usize::from(b);
    if b > 16 {
        return Err(OmError::OutOfBoundRead);
    }
    if out.is_empty() || b == 0 {
        out.fill(0);
        return Ok(0);
    }
    let nbytes = pad8(out.len().checked_mul(b).ok_or(OmError::OutOfBoundRead)?);
    let src = input.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
    for (i, dst) in out.iter_mut().enumerate() {
        *dst = read_bits_le(src, i * b, b)? as u16;
    }
    Ok(nbytes)
}

/// Horizontally unpack `out.len()` integers of width `b` (`0..=32`) into `u32`.
pub(crate) fn bitunpack_horiz_u32(input: &[u8], out: &mut [u32], b: u8) -> Result<usize, OmError> {
    let b = usize::from(b);
    if b > 32 {
        return Err(OmError::OutOfBoundRead);
    }
    if out.is_empty() || b == 0 {
        out.fill(0);
        return Ok(0);
    }
    let nbytes = pad8(out.len().checked_mul(b).ok_or(OmError::OutOfBoundRead)?);
    let src = input.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
    for (i, dst) in out.iter_mut().enumerate() {
        *dst = read_bits_le(src, i * b, b)? as u32;
    }
    Ok(nbytes)
}

/// Horizontally unpack `out.len()` integers of width `b` (`0..=64`) into `u64`.
pub(crate) fn bitunpack_horiz_u64(input: &[u8], out: &mut [u64], b: u8) -> Result<usize, OmError> {
    let b = usize::from(b);
    if b > 64 {
        return Err(OmError::OutOfBoundRead);
    }
    if out.is_empty() || b == 0 {
        out.fill(0);
        return Ok(0);
    }
    let nbytes = pad8(out.len().checked_mul(b).ok_or(OmError::OutOfBoundRead)?);
    let src = input.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
    for (i, dst) in out.iter_mut().enumerate() {
        *dst = read_bits_le(src, i * b, b)?;
    }
    Ok(nbytes)
}

/// Vertically unpack 128 `u16` values (`bitunpack128v16`): 8 parallel 16-bit SIMD lanes,
/// 16 values per lane, `b` 128-bit input words (`16 * b` bytes).
pub(crate) fn bitunpack128v16(input: &[u8], out: &mut [u16; 128], b: u8) -> Result<usize, OmError> {
    let b = usize::from(b);
    if b > 16 {
        return Err(OmError::OutOfBoundRead);
    }
    if b == 0 {
        out.fill(0);
        return Ok(0);
    }
    let nbytes = 16 * b;
    let src = input.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
    let mask: u32 = if b == 16 { u32::from(u16::MAX) } else { (1u32 << b) - 1 };

    for lane in 0..8usize {
        let mut words = [0u16; 16];
        for (j, word) in words.iter_mut().take(b).enumerate() {
            let off = j * 16 + lane * 2;
            let bytes = src.get(off..off + 2).ok_or(OmError::OutOfBoundRead)?;
            let pair: [u8; 2] = bytes.try_into().map_err(|_| OmError::OutOfBoundRead)?;
            *word = u16::from_le_bytes(pair);
        }
        for g in 0..16usize {
            let bit_pos = g * b;
            let w_idx = bit_pos / 16;
            let bit_off = bit_pos % 16;
            let w0 = u32::from(*words.get(w_idx).ok_or(OmError::OutOfBoundRead)?);
            let combined = if bit_off + b > 16 {
                let w1 = u32::from(*words.get(w_idx + 1).ok_or(OmError::OutOfBoundRead)?);
                (w0 >> bit_off) | (w1 << (16 - bit_off))
            } else {
                w0 >> bit_off
            };
            if let Some(dst) = out.get_mut(g * 8 + lane) {
                *dst = (combined & mask) as u16;
            }
        }
    }
    Ok(nbytes)
}

/// Vertically unpack 128 `u32` values (`bitunpack128v32`): 4 parallel 32-bit SIMD lanes,
/// 32 values per lane, `b` 128-bit input words (`16 * b` bytes).
pub(crate) fn bitunpack128v32(input: &[u8], out: &mut [u32; 128], b: u8) -> Result<usize, OmError> {
    let b = usize::from(b);
    if b > 32 {
        return Err(OmError::OutOfBoundRead);
    }
    if b == 0 {
        out.fill(0);
        return Ok(0);
    }
    let nbytes = 16 * b;
    let src = input.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
    let mask: u64 = if b == 32 { u64::from(u32::MAX) } else { (1u64 << b) - 1 };

    for lane in 0..4usize {
        let mut words = [0u32; 32];
        for (j, word) in words.iter_mut().take(b).enumerate() {
            let off = j * 16 + lane * 4;
            let bytes = src.get(off..off + 4).ok_or(OmError::OutOfBoundRead)?;
            let quad: [u8; 4] = bytes.try_into().map_err(|_| OmError::OutOfBoundRead)?;
            *word = u32::from_le_bytes(quad);
        }
        for g in 0..32usize {
            let bit_pos = g * b;
            let w_idx = bit_pos / 32;
            let bit_off = bit_pos % 32;
            let w0 = u64::from(*words.get(w_idx).ok_or(OmError::OutOfBoundRead)?);
            let combined = if bit_off + b > 32 {
                let w1 = u64::from(*words.get(w_idx + 1).ok_or(OmError::OutOfBoundRead)?);
                (w0 >> bit_off) | (w1 << (32 - bit_off))
            } else {
                w0 >> bit_off
            };
            if let Some(dst) = out.get_mut(g * 4 + lane) {
                *dst = (combined & mask) as u32;
            }
        }
    }
    Ok(nbytes)
}

/// Unpack 128 `u64` values (`bitunpack128v64`): uses 128v32 vertical layout when `b <= 32`,
/// and horizontal 64-bit packing when `33 <= b <= 64`.
pub(crate) fn bitunpack128v64(input: &[u8], out: &mut [u64; 128], b: u8) -> Result<usize, OmError> {
    if b <= 32 {
        let mut tmp = [0u32; 128];
        let used = bitunpack128v32(input, &mut tmp, b)?;
        for (dst, &src) in out.iter_mut().zip(tmp.iter()) {
            *dst = u64::from(src);
        }
        Ok(used)
    } else {
        bitunpack_horiz_u64(input, out.as_mut_slice(), b)
    }
}
