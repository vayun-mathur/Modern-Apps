//! Variable-byte integer decoders matching TurboPFor's `vint.h` / `vint.c`.
//!
//! Provides two wire formats used inside TurboPFor streams:
//! - `vbxget*` (prefix-coded varint used for the initial `start` element of delta/zigzag streams)
//! - `vbdec*` (TurboVByte array decoder used for hybrid variable-byte exceptions in `vp4d`)

use super::OmError;

/// TurboVByte thresholds matching `vint.h` (`VB_SIZE = 64`, `VB_MAX = 254`, `VB_B2 = 6`, `VB_B3 = 3`).
const VB_MAX: u8 = 254;
const VB_OVERFLOW: u8 = VB_MAX + 1;
const VB_BA3: u8 = 249;
const VB_BA2: u8 = 241;
const VB_OFS1: u8 = 177;
const VB_OFS2: u64 = 177 + (1 << 14);

/// Read a single `u8` start value (`vbxget8`). Returns `(value, bytes_consumed)`.
pub(crate) fn vbxget8(input: &[u8]) -> Result<(u8, usize), OmError> {
    let b0 = *input.first().ok_or(OmError::OutOfBoundRead)?;
    Ok((b0, 1))
}

/// Read a prefix-coded `u32` (`vbxget32`). Returns `(value, bytes_consumed)`.
pub(crate) fn vbxget32(input: &[u8]) -> Result<(u32, usize), OmError> {
    let b0 = *input.first().ok_or(OmError::OutOfBoundRead)?;
    if b0 & 0x80 == 0 {
        return Ok((u32::from(b0), 1));
    }
    if b0 & 0x40 == 0 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let val = (u32::from(b0 & 0x3f) << 8) | u32::from(b1);
        return Ok((val, 2));
    }
    if b0 & 0x20 == 0 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let b2 = *input.get(2).ok_or(OmError::OutOfBoundRead)?;
        let lo = u16::from_le_bytes([b1, b2]);
        let val = (u32::from(b0 & 0x1f) << 16) | u32::from(lo);
        return Ok((val, 3));
    }
    if b0 & 0x10 == 0 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let b2 = *input.get(2).ok_or(OmError::OutOfBoundRead)?;
        let b3 = *input.get(3).ok_or(OmError::OutOfBoundRead)?;
        let val = (u32::from(b0 & 0x0f) << 24)
            | (u32::from(b1) << 16)
            | (u32::from(b2) << 8)
            | u32::from(b3);
        return Ok((val, 4));
    }
    let slice = input.get(1..5).ok_or(OmError::OutOfBoundRead)?;
    let bytes: [u8; 4] = slice.try_into().map_err(|_| OmError::OutOfBoundRead)?;
    Ok((u32::from_le_bytes(bytes), 5))
}

/// Read a prefix-coded `u16` (`vbxget16`, delegates to `vbxget32` and truncates).
pub(crate) fn vbxget16(input: &[u8]) -> Result<(u16, usize), OmError> {
    let (v, n) = vbxget32(input)?;
    Ok((v as u16, n))
}

/// Read a prefix-coded `u64` (`vbxget64`). Returns `(value, bytes_consumed)`.
pub(crate) fn vbxget64(input: &[u8]) -> Result<(u64, usize), OmError> {
    let b0 = *input.first().ok_or(OmError::OutOfBoundRead)?;
    if b0 & 0x80 == 0 {
        return Ok((u64::from(b0), 1));
    }
    if b0 & 0x40 == 0 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let val = (u64::from(b0 & 0x3f) << 8) | u64::from(b1);
        return Ok((val, 2));
    }
    if b0 & 0x20 == 0 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let b2 = *input.get(2).ok_or(OmError::OutOfBoundRead)?;
        let lo = u16::from_le_bytes([b1, b2]);
        let val = (u64::from(b0 & 0x1f) << 16) | u64::from(lo);
        return Ok((val, 3));
    }
    if b0 & 0x10 == 0 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let b2 = *input.get(2).ok_or(OmError::OutOfBoundRead)?;
        let b3 = *input.get(3).ok_or(OmError::OutOfBoundRead)?;
        let val = (u64::from(b0 & 0x0f) << 24)
            | (u64::from(b1) << 16)
            | (u64::from(b2) << 8)
            | u64::from(b3);
        return Ok((val, 4));
    }
    if b0 & 0x08 == 0 {
        let slice = input.get(1..5).ok_or(OmError::OutOfBoundRead)?;
        let bytes: [u8; 4] = slice.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let val = (u64::from(b0 & 0x07) << 32) | u64::from(u32::from_le_bytes(bytes));
        return Ok((val, 5));
    }
    if b0 & 0x04 == 0 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let slice = input.get(2..6).ok_or(OmError::OutOfBoundRead)?;
        let bytes: [u8; 4] = slice.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let hi = (u64::from(b0 & 0x07) << 8) | u64::from(b1);
        let val = (hi << 32) | u64::from(u32::from_le_bytes(bytes));
        return Ok((val, 6));
    }
    if b0 & 0x02 == 0 {
        let s1 = input.get(1..3).ok_or(OmError::OutOfBoundRead)?;
        let s2 = input.get(3..7).ok_or(OmError::OutOfBoundRead)?;
        let b12: [u8; 2] = s1.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let b36: [u8; 4] = s2.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let val = (u64::from(b0 & 0x03) << 48)
            | (u64::from(u16::from_le_bytes(b12)) << 32)
            | u64::from(u32::from_le_bytes(b36));
        return Ok((val, 7));
    }
    if b0 & 0x01 == 0 {
        let slice = input.get(1..8).ok_or(OmError::OutOfBoundRead)?;
        let mut be = [0u8; 8];
        if let Some(dst) = be.get_mut(1..8) {
            dst.copy_from_slice(slice);
        }
        return Ok((u64::from_be_bytes(be), 8));
    }
    let slice = input.get(1..9).ok_or(OmError::OutOfBoundRead)?;
    let bytes: [u8; 8] = slice.try_into().map_err(|_| OmError::OutOfBoundRead)?;
    Ok((u64::from_le_bytes(bytes), 9))
}

/// Read one TurboVByte-encoded unsigned integer (`_vbget32` / `_vbget64`).
fn vbget_one(input: &[u8], max_bytes: usize) -> Result<(u64, usize), OmError> {
    let b0 = *input.first().ok_or(OmError::OutOfBoundRead)?;
    if b0 < VB_OFS1 {
        return Ok((u64::from(b0), 1));
    }
    if b0 < VB_BA2 {
        let b1 = *input.get(1).ok_or(OmError::OutOfBoundRead)?;
        let val = ((u64::from(b0 - VB_OFS1)) << 8) + u64::from(b1) + u64::from(VB_OFS1);
        return Ok((val, 2));
    }
    if b0 < VB_BA3 {
        let slice = input.get(1..3).ok_or(OmError::OutOfBoundRead)?;
        let b12: [u8; 2] = slice.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let val = u64::from(u16::from_le_bytes(b12)) + (u64::from(b0 - VB_BA2) << 16) + VB_OFS2;
        return Ok((val, 3));
    }
    let nbytes = 3usize + usize::from(b0 - VB_BA3);
    if nbytes > max_bytes || nbytes > 8 {
        return Err(OmError::OutOfBoundRead);
    }
    let slice = input.get(1..1 + nbytes).ok_or(OmError::OutOfBoundRead)?;
    let mut le = [0u8; 8];
    if let Some(dst) = le.get_mut(..nbytes) {
        dst.copy_from_slice(slice);
    }
    Ok((u64::from_le_bytes(le), 1 + nbytes))
}

/// Decode `out.len()` TurboVByte-encoded `u16` values (`vbdec16`). Returns bytes consumed.
pub(crate) fn vbdec16(input: &[u8], out: &mut [u16]) -> Result<usize, OmError> {
    if out.is_empty() {
        return Ok(0);
    }
    if *input.first().ok_or(OmError::OutOfBoundRead)? == VB_OVERFLOW {
        let raw_len = out.len().checked_mul(2).ok_or(OmError::OutOfBoundRead)?;
        let raw_end = raw_len.checked_add(1).ok_or(OmError::OutOfBoundRead)?;
        let raw = input.get(1..raw_end).ok_or(OmError::OutOfBoundRead)?;
        for (dst, chunk) in out.iter_mut().zip(raw.chunks_exact(2)) {
            let b: [u8; 2] = chunk.try_into().map_err(|_| OmError::OutOfBoundRead)?;
            *dst = u16::from_le_bytes(b);
        }
        return Ok(1 + raw_len);
    }
    let mut pos = 0usize;
    for dst in out.iter_mut() {
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        let (v, used) = vbget_one(rem, 4)?;
        *dst = v as u16;
        pos += used;
    }
    Ok(pos)
}

/// Decode `out.len()` TurboVByte-encoded `u32` values (`vbdec32`). Returns bytes consumed.
pub(crate) fn vbdec32(input: &[u8], out: &mut [u32]) -> Result<usize, OmError> {
    if out.is_empty() {
        return Ok(0);
    }
    if *input.first().ok_or(OmError::OutOfBoundRead)? == VB_OVERFLOW {
        let raw_len = out.len().checked_mul(4).ok_or(OmError::OutOfBoundRead)?;
        let raw_end = raw_len.checked_add(1).ok_or(OmError::OutOfBoundRead)?;
        let raw = input.get(1..raw_end).ok_or(OmError::OutOfBoundRead)?;
        for (dst, chunk) in out.iter_mut().zip(raw.chunks_exact(4)) {
            let b: [u8; 4] = chunk.try_into().map_err(|_| OmError::OutOfBoundRead)?;
            *dst = u32::from_le_bytes(b);
        }
        return Ok(1 + raw_len);
    }
    let mut pos = 0usize;
    for dst in out.iter_mut() {
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        let (v, used) = vbget_one(rem, 4)?;
        *dst = v as u32;
        pos += used;
    }
    Ok(pos)
}

/// Decode `out.len()` TurboVByte-encoded `u64` values (`vbdec64`). Returns bytes consumed.
pub(crate) fn vbdec64(input: &[u8], out: &mut [u64]) -> Result<usize, OmError> {
    if out.is_empty() {
        return Ok(0);
    }
    if *input.first().ok_or(OmError::OutOfBoundRead)? == VB_OVERFLOW {
        let raw_len = out.len().checked_mul(8).ok_or(OmError::OutOfBoundRead)?;
        let raw_end = raw_len.checked_add(1).ok_or(OmError::OutOfBoundRead)?;
        let raw = input.get(1..raw_end).ok_or(OmError::OutOfBoundRead)?;
        for (dst, chunk) in out.iter_mut().zip(raw.chunks_exact(8)) {
            let b: [u8; 8] = chunk.try_into().map_err(|_| OmError::OutOfBoundRead)?;
            *dst = u64::from_le_bytes(b);
        }
        return Ok(1 + raw_len);
    }
    let mut pos = 0usize;
    for dst in out.iter_mut() {
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        let (v, used) = vbget_one(rem, 8)?;
        *dst = v;
        pos += used;
    }
    Ok(pos)
}
