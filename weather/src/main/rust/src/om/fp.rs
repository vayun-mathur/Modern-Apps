//! TurboFloat XOR (`fpxdec32` and `fpxdec64`) decoders matching `fp.c`.
//!
//! Each block of up to 128 elements stores a 1-byte common leading-zero shift `b` followed by
//! a TurboPFor block (`p4dec128v*` for full 128-element blocks, scalar `p4dec*` for the tail).
//! Decoded values are bit-reversed, right-shifted by `b`, and prefix-XORed against `start = 0`.

use super::vp4d::{p4dec128v32, p4dec128v64, p4dec32, p4dec64};
use super::OmError;

/// Decompress `out.len()` 32-bit float bit patterns (`fpxdec32` with `start = 0`).
/// Returns the exact number of compressed input bytes consumed.
pub(crate) fn fpxdec32(input: &[u8], out: &mut [u32]) -> Result<usize, OmError> {
    let mut pos = 0usize;
    let mut start = 0u32;
    let mut rest = out;

    while rest.len() >= 128 {
        let (block, tail) = rest.split_at_mut(128);
        let b = u32::from(*input.get(pos).ok_or(OmError::OutOfBoundRead)?);
        pos += 1;
        let mut raw = [0u32; 128];
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += p4dec128v32(rem, &mut raw)?;
        for (dst, &u) in block.iter_mut().zip(raw.iter()) {
            let diff = if b >= 32 { 0 } else { u.reverse_bits() >> b };
            start ^= diff;
            *dst = start;
        }
        rest = tail;
    }

    if !rest.is_empty() {
        let b = u32::from(*input.get(pos).ok_or(OmError::OutOfBoundRead)?);
        pos += 1;
        let mut raw = [0u32; 128];
        let raw_slice = raw.get_mut(..rest.len()).ok_or(OmError::OutOfBoundRead)?;
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += p4dec32(rem, raw_slice)?;
        for (dst, &u) in rest.iter_mut().zip(raw_slice.iter()) {
            let diff = if b >= 32 { 0 } else { u.reverse_bits() >> b };
            start ^= diff;
            *dst = start;
        }
    }

    Ok(pos)
}

/// Decompress `out.len()` 64-bit double bit patterns (`fpxdec64` with `start = 0`).
/// Returns the exact number of compressed input bytes consumed.
pub(crate) fn fpxdec64(input: &[u8], out: &mut [u64]) -> Result<usize, OmError> {
    let mut pos = 0usize;
    let mut start = 0u64;
    let mut rest = out;

    while rest.len() >= 128 {
        let (block, tail) = rest.split_at_mut(128);
        let b = u32::from(*input.get(pos).ok_or(OmError::OutOfBoundRead)?);
        pos += 1;
        let mut raw = [0u64; 128];
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += p4dec128v64(rem, &mut raw)?;
        for (dst, &u) in block.iter_mut().zip(raw.iter()) {
            let diff = if b >= 64 { 0 } else { u.reverse_bits() >> b };
            start ^= diff;
            *dst = start;
        }
        rest = tail;
    }

    if !rest.is_empty() {
        let b = u32::from(*input.get(pos).ok_or(OmError::OutOfBoundRead)?);
        pos += 1;
        let mut raw = [0u64; 128];
        let raw_slice = raw.get_mut(..rest.len()).ok_or(OmError::OutOfBoundRead)?;
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += p4dec64(rem, raw_slice)?;
        for (dst, &u) in rest.iter_mut().zip(raw_slice.iter()) {
            let diff = if b >= 64 { 0 } else { u.reverse_bits() >> b };
            start ^= diff;
            *dst = start;
        }
    }

    Ok(pos)
}
