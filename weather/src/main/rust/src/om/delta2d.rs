//! 2D delta / XOR inverse filters and scale-factor element conversions.
//!
//! Matches `delta2d.c` and `om_common.c` byte-for-byte.

use super::OmError;

/// In-place 2D prefix-sum decode on little-endian 8-bit integers (`delta2d_decode8`).
pub(crate) fn delta2d_decode8(length0: usize, length1: usize, buf: &mut [u8]) {
    if length0 <= 1 || length1 == 0 {
        return;
    }
    for d0 in 1..length0 {
        let prev_row = (d0 - 1) * length1;
        let cur_row = d0 * length1;
        for d1 in 0..length1 {
            let Some(&prev) = buf.get(prev_row + d1) else {
                return;
            };
            if let Some(cur) = buf.get_mut(cur_row + d1) {
                *cur = cur.wrapping_add(prev);
            }
        }
    }
}

/// In-place 2D prefix-sum decode on little-endian 16-bit integers (`delta2d_decode16`).
pub(crate) fn delta2d_decode16(length0: usize, length1: usize, buf: &mut [u8]) {
    if length0 <= 1 || length1 == 0 {
        return;
    }
    for d0 in 1..length0 {
        let prev_row = (d0 - 1) * length1;
        let cur_row = d0 * length1;
        for d1 in 0..length1 {
            let p_off = (prev_row + d1) * 2;
            let c_off = (cur_row + d1) * 2;
            let Some(p_bytes) = buf.get(p_off..p_off + 2).and_then(|s| <[u8; 2]>::try_from(s).ok())
            else {
                return;
            };
            let Some(c_slice) = buf.get_mut(c_off..c_off + 2) else {
                return;
            };
            let Ok(c_bytes) = <[u8; 2]>::try_from(&*c_slice) else {
                return;
            };
            let sum = i16::from_le_bytes(c_bytes).wrapping_add(i16::from_le_bytes(p_bytes));
            c_slice.copy_from_slice(&sum.to_le_bytes());
        }
    }
}

/// In-place 2D prefix-sum decode on little-endian 32-bit integers (`delta2d_decode32`).
pub(crate) fn delta2d_decode32(length0: usize, length1: usize, buf: &mut [u8]) {
    if length0 <= 1 || length1 == 0 {
        return;
    }
    for d0 in 1..length0 {
        let prev_row = (d0 - 1) * length1;
        let cur_row = d0 * length1;
        for d1 in 0..length1 {
            let p_off = (prev_row + d1) * 4;
            let c_off = (cur_row + d1) * 4;
            let Some(p_bytes) = buf.get(p_off..p_off + 4).and_then(|s| <[u8; 4]>::try_from(s).ok())
            else {
                return;
            };
            let Some(c_slice) = buf.get_mut(c_off..c_off + 4) else {
                return;
            };
            let Ok(c_bytes) = <[u8; 4]>::try_from(&*c_slice) else {
                return;
            };
            let sum = i32::from_le_bytes(c_bytes).wrapping_add(i32::from_le_bytes(p_bytes));
            c_slice.copy_from_slice(&sum.to_le_bytes());
        }
    }
}

/// In-place 2D prefix-sum decode on little-endian 64-bit integers (`delta2d_decode64`).
pub(crate) fn delta2d_decode64(length0: usize, length1: usize, buf: &mut [u8]) {
    if length0 <= 1 || length1 == 0 {
        return;
    }
    for d0 in 1..length0 {
        let prev_row = (d0 - 1) * length1;
        let cur_row = d0 * length1;
        for d1 in 0..length1 {
            let p_off = (prev_row + d1) * 8;
            let c_off = (cur_row + d1) * 8;
            let Some(p_bytes) = buf.get(p_off..p_off + 8).and_then(|s| <[u8; 8]>::try_from(s).ok())
            else {
                return;
            };
            let Some(c_slice) = buf.get_mut(c_off..c_off + 8) else {
                return;
            };
            let Ok(c_bytes) = <[u8; 8]>::try_from(&*c_slice) else {
                return;
            };
            let sum = i64::from_le_bytes(c_bytes).wrapping_add(i64::from_le_bytes(p_bytes));
            c_slice.copy_from_slice(&sum.to_le_bytes());
        }
    }
}

/// In-place 2D XOR decode on 32-bit words (`delta2d_decode_xor` and `delta2d_decode_xor_double`).
///
/// Upstream Open-Meteo's C `delta2d_decode_xor_double` casts `double*` to `int*` (32-bit) and
/// XORs `length0 * length1` 32-bit words, matching `delta2d_encode_xor_double`. Both float and
/// double XOR2D therefore execute the exact same 32-bit word XOR pass.
pub(crate) fn delta2d_decode_xor32(length0: usize, length1: usize, buf: &mut [u8]) {
    if length0 <= 1 || length1 == 0 {
        return;
    }
    for d0 in 1..length0 {
        let prev_row = (d0 - 1) * length1;
        let cur_row = d0 * length1;
        for d1 in 0..length1 {
            let p_off = (prev_row + d1) * 4;
            let c_off = (cur_row + d1) * 4;
            let Some(p_bytes) = buf.get(p_off..p_off + 4).and_then(|s| <[u8; 4]>::try_from(s).ok())
            else {
                return;
            };
            let Some(c_slice) = buf.get_mut(c_off..c_off + 4) else {
                return;
            };
            let Ok(c_bytes) = <[u8; 4]>::try_from(&*c_slice) else {
                return;
            };
            let xored = u32::from_le_bytes(c_bytes) ^ u32::from_le_bytes(p_bytes);
            c_slice.copy_from_slice(&xored.to_le_bytes());
        }
    }
}

/// Convert `count` little-endian `i16` values into `f32` (`om_common_copy_int16_to_float`).
pub(crate) fn copy_int16_to_float(
    count: usize,
    scale_factor: f32,
    add_offset: f32,
    src: &[u8],
    dst: &mut [u8],
) -> Result<(), OmError> {
    let s_bytes = src
        .get(..count.checked_mul(2).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    let d_bytes = dst
        .get_mut(..count.checked_mul(4).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    for (s, d) in s_bytes.chunks_exact(2).zip(d_bytes.chunks_exact_mut(4)) {
        let raw: [u8; 2] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let val = i16::from_le_bytes(raw);
        let f = if val == i16::MAX { f32::NAN } else { f32::from(val) / scale_factor - add_offset };
        d.copy_from_slice(&f.to_le_bytes());
    }
    Ok(())
}

/// Convert `count` little-endian `i16` values into `f32` via `10^(v/scale) - 1`
/// (`om_common_copy_int16_to_float_log10`).
pub(crate) fn copy_int16_to_float_log10(
    count: usize,
    scale_factor: f32,
    src: &[u8],
    dst: &mut [u8],
) -> Result<(), OmError> {
    let s_bytes = src
        .get(..count.checked_mul(2).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    let d_bytes = dst
        .get_mut(..count.checked_mul(4).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    for (s, d) in s_bytes.chunks_exact(2).zip(d_bytes.chunks_exact_mut(4)) {
        let raw: [u8; 2] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let val = i16::from_le_bytes(raw);
        let f = if val == i16::MAX {
            f32::NAN
        } else {
            10.0_f32.powf(f32::from(val) / scale_factor) - 1.0_f32
        };
        d.copy_from_slice(&f.to_le_bytes());
    }
    Ok(())
}

/// Convert `count` little-endian `i32` values into `f32` (`om_common_copy_int32_to_float`).
pub(crate) fn copy_int32_to_float(
    count: usize,
    scale_factor: f32,
    add_offset: f32,
    src: &[u8],
    dst: &mut [u8],
) -> Result<(), OmError> {
    let s_bytes = src
        .get(..count.checked_mul(4).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    let d_bytes = dst
        .get_mut(..count.checked_mul(4).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    for (s, d) in s_bytes.chunks_exact(4).zip(d_bytes.chunks_exact_mut(4)) {
        let raw: [u8; 4] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let val = i32::from_le_bytes(raw);
        let f = if val == i32::MAX { f32::NAN } else { (val as f32) / scale_factor - add_offset };
        d.copy_from_slice(&f.to_le_bytes());
    }
    Ok(())
}

/// Convert `count` little-endian `i64` values into `f64` (`om_common_copy_int64_to_double`).
pub(crate) fn copy_int64_to_double(
    count: usize,
    scale_factor: f32,
    add_offset: f32,
    src: &[u8],
    dst: &mut [u8],
) -> Result<(), OmError> {
    let s_bytes = src
        .get(..count.checked_mul(8).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    let d_bytes = dst
        .get_mut(..count.checked_mul(8).ok_or(OmError::OutOfBoundRead)?)
        .ok_or(OmError::OutOfBoundRead)?;
    let sf = f64::from(scale_factor);
    let ao = f64::from(add_offset);
    for (s, d) in s_bytes.chunks_exact(8).zip(d_bytes.chunks_exact_mut(8)) {
        let raw: [u8; 8] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        let val = i64::from_le_bytes(raw);
        let f = if val == i64::MAX { f64::NAN } else { (val as f64) / sf - ao };
        d.copy_from_slice(&f.to_le_bytes());
    }
    Ok(())
}
