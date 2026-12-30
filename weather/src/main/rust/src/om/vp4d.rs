//! TurboPFor (`vp4d`) block and stream decoders matching `vp4d.c`.
//!
//! Supports scalar (`8`/`16`/`32`/`64`) and 128-bit vertical SIMD (`128v16`/`128v32`/`128v64`)
//! wire formats, across plain (`p4dec*`), delta-0 (`p4nddec*`), and zigzag (`p4nzdec*`) modes.

use super::bitunpack::{
    bitunpack128v16, bitunpack128v32, bitunpack128v64, bitunpack_horiz_u16, bitunpack_horiz_u32,
    bitunpack_horiz_u64, bitunpack_horiz_u8, pad8,
};
use super::vint::{vbdec16, vbdec32, vbdec64, vbxget16, vbxget32, vbxget64, vbxget8};
use super::OmError;

/// Post-unpack transform applied per TurboPFor block.
#[derive(Clone, Copy)]
enum PostMode {
    Plain,
    Delta0,
    Zigzag,
}

/// Internal word-width operations shared across `u8`, `u16`, `u32`, and `u64` TurboPFor decoders.
trait P4Word: Copy + Default {
    const BITS: u8;
    const SUPPORTS_HYBRID: bool;

    fn map_b(b: u8) -> u8 {
        b
    }

    fn from_u64(v: u64) -> Self;
    fn wrapping_add(self, rhs: Self) -> Self;
    fn bit_or(self, rhs: Self) -> Self;
    fn shl(self, shift: u8) -> Self;
    fn zigzag_dec(self) -> Self;

    fn vbxget(input: &[u8]) -> Result<(Self, usize), OmError>;
    fn unpack_horiz(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError>;
    fn unpack_128v(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError>;
    fn vbdec(input: &[u8], out: &mut [Self]) -> Result<usize, OmError>;
}

impl P4Word for u8 {
    const BITS: u8 = 8;
    const SUPPORTS_HYBRID: bool = false;

    fn from_u64(v: u64) -> Self {
        v as u8
    }
    fn wrapping_add(self, rhs: Self) -> Self {
        u8::wrapping_add(self, rhs)
    }
    fn bit_or(self, rhs: Self) -> Self {
        self | rhs
    }
    fn shl(self, shift: u8) -> Self {
        self << shift
    }
    fn zigzag_dec(self) -> Self {
        (self >> 1) ^ 0u8.wrapping_sub(self & 1)
    }
    fn vbxget(input: &[u8]) -> Result<(Self, usize), OmError> {
        vbxget8(input)
    }
    fn unpack_horiz(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        bitunpack_horiz_u8(input, out, b)
    }
    fn unpack_128v(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        bitunpack_horiz_u8(input, out, b)
    }
    fn vbdec(_input: &[u8], _out: &mut [Self]) -> Result<usize, OmError> {
        Err(OmError::OutOfBoundRead)
    }
}

impl P4Word for u16 {
    const BITS: u8 = 16;
    const SUPPORTS_HYBRID: bool = true;

    fn from_u64(v: u64) -> Self {
        v as u16
    }
    fn wrapping_add(self, rhs: Self) -> Self {
        u16::wrapping_add(self, rhs)
    }
    fn bit_or(self, rhs: Self) -> Self {
        self | rhs
    }
    fn shl(self, shift: u8) -> Self {
        self << shift
    }
    fn zigzag_dec(self) -> Self {
        (self >> 1) ^ 0u16.wrapping_sub(self & 1)
    }
    fn vbxget(input: &[u8]) -> Result<(Self, usize), OmError> {
        vbxget16(input)
    }
    fn unpack_horiz(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        bitunpack_horiz_u16(input, out, b)
    }
    fn unpack_128v(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        let arr: &mut [u16; 128] = out.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        bitunpack128v16(input, arr, b)
    }
    fn vbdec(input: &[u8], out: &mut [Self]) -> Result<usize, OmError> {
        vbdec16(input, out)
    }
}

impl P4Word for u32 {
    const BITS: u8 = 32;
    const SUPPORTS_HYBRID: bool = true;

    fn from_u64(v: u64) -> Self {
        v as u32
    }
    fn wrapping_add(self, rhs: Self) -> Self {
        u32::wrapping_add(self, rhs)
    }
    fn bit_or(self, rhs: Self) -> Self {
        self | rhs
    }
    fn shl(self, shift: u8) -> Self {
        self << shift
    }
    fn zigzag_dec(self) -> Self {
        (self >> 1) ^ 0u32.wrapping_sub(self & 1)
    }
    fn vbxget(input: &[u8]) -> Result<(Self, usize), OmError> {
        vbxget32(input)
    }
    fn unpack_horiz(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        bitunpack_horiz_u32(input, out, b)
    }
    fn unpack_128v(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        let arr: &mut [u32; 128] = out.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        bitunpack128v32(input, arr, b)
    }
    fn vbdec(input: &[u8], out: &mut [Self]) -> Result<usize, OmError> {
        vbdec32(input, out)
    }
}

impl P4Word for u64 {
    const BITS: u8 = 64;
    const SUPPORTS_HYBRID: bool = true;

    fn map_b(b: u8) -> u8 {
        if b == 63 {
            64
        } else {
            b
        }
    }
    fn from_u64(v: u64) -> Self {
        v
    }
    fn wrapping_add(self, rhs: Self) -> Self {
        u64::wrapping_add(self, rhs)
    }
    fn bit_or(self, rhs: Self) -> Self {
        self | rhs
    }
    fn shl(self, shift: u8) -> Self {
        self << shift
    }
    fn zigzag_dec(self) -> Self {
        (self >> 1) ^ 0u64.wrapping_sub(self & 1)
    }
    fn vbxget(input: &[u8]) -> Result<(Self, usize), OmError> {
        vbxget64(input)
    }
    fn unpack_horiz(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        bitunpack_horiz_u64(input, out, b)
    }
    fn unpack_128v(input: &[u8], out: &mut [Self], b: u8) -> Result<usize, OmError> {
        let arr: &mut [u64; 128] = out.try_into().map_err(|_| OmError::OutOfBoundRead)?;
        bitunpack128v64(input, arr, b)
    }
    fn vbdec(input: &[u8], out: &mut [Self]) -> Result<usize, OmError> {
        vbdec64(input, out)
    }
}

/// Count set bits in positions `0..n` of a little-endian exception bitmap.
fn count_bitmap(bitmap: &[u8], n: usize) -> usize {
    let full = n / 8;
    let rem = n % 8;
    let mut total = 0usize;
    for &byte in bitmap.iter().take(full) {
        total += byte.count_ones() as usize;
    }
    if rem > 0 {
        if let Some(&last) = bitmap.get(full) {
            let mask = (1u8 << rem) - 1;
            total += (last & mask).count_ones() as usize;
        }
    }
    total
}

/// Apply delta-0 or zigzag prefix sum in place over `out`, starting from `start`.
fn apply_post<T: P4Word>(out: &mut [T], mode: PostMode, mut start: T) {
    match mode {
        PostMode::Plain => {}
        PostMode::Delta0 => {
            for v in out.iter_mut() {
                start = start.wrapping_add(*v);
                *v = start;
            }
        }
        PostMode::Zigzag => {
            for v in out.iter_mut() {
                start = start.wrapping_add(v.zigzag_dec());
                *v = start;
            }
        }
    }
}

/// Decode a single TurboPFor block (`n <= 128`) into `out`. Returns bytes consumed.
fn p4dec_block<T: P4Word>(
    input: &[u8],
    out: &mut [T],
    vertical: bool,
    mode: PostMode,
    start: T,
) -> Result<usize, OmError> {
    let n = out.len();
    if n == 0 {
        return Ok(0);
    }
    let header = *input.first().ok_or(OmError::OutOfBoundRead)?;
    let mut pos = 1usize;

    if header & 0xc0 == 0xc0 {
        // Constant block: all `n` items share one value encoded in `(b + 7) / 8` bytes.
        let b = T::map_b(header & 0x3f);
        if b > T::BITS {
            return Err(OmError::OutOfBoundRead);
        }
        let nbytes = pad8(usize::from(b));
        let raw = input.get(pos..pos + nbytes).ok_or(OmError::OutOfBoundRead)?;
        pos += nbytes;
        let mut le = [0u8; 8];
        if let Some(dst) = le.get_mut(..nbytes) {
            dst.copy_from_slice(raw);
        }
        let mut val = u64::from_le_bytes(le);
        if b == 0 {
            val = 0;
        } else if b < 64 {
            val &= (1u64 << b) - 1;
        }
        out.fill(T::from_u64(val));
        apply_post(out, mode, start);
        return Ok(pos);
    }

    if header & 0x40 == 0 {
        if header & 0x80 == 0 {
            // Plain bitpacked block (no exceptions).
            let b = T::map_b(header & 0x7f);
            if b > T::BITS {
                return Err(OmError::OutOfBoundRead);
            }
            let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
            let used = if vertical && n == 128 {
                T::unpack_128v(rem, out, b)?
            } else {
                T::unpack_horiz(rem, out, b)?
            };
            pos += used;
            apply_post(out, mode, start);
            return Ok(pos);
        }

        // Bitmap-PFOR block: header (0x80 | b), bx, bitmap (PAD8(n)), exceptions, base values.
        let b = header & 0x7f;
        let bx = *input.get(pos).ok_or(OmError::OutOfBoundRead)?;
        pos += 1;
        if b >= T::BITS || bx > T::BITS {
            return Err(OmError::OutOfBoundRead);
        }
        let bmp_len = pad8(n);
        let bitmap = input.get(pos..pos + bmp_len).ok_or(OmError::OutOfBoundRead)?;
        pos += bmp_len;

        let num_ex = count_bitmap(bitmap, n);
        let mut ex = [T::default(); 128];
        let ex_slice = ex.get_mut(..num_ex).ok_or(OmError::OutOfBoundRead)?;
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += T::unpack_horiz(rem, ex_slice, bx)?;

        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += if vertical && n == 128 {
            T::unpack_128v(rem, out, b)?
        } else {
            T::unpack_horiz(rem, out, b)?
        };

        let mut k = 0usize;
        for (idx, slot) in out.iter_mut().enumerate() {
            let byte = *bitmap.get(idx / 8).ok_or(OmError::OutOfBoundRead)?;
            if (byte & (1u8 << (idx % 8))) != 0 {
                let hi = *ex_slice.get(k).ok_or(OmError::OutOfBoundRead)?;
                k += 1;
                *slot = slot.wrapping_add(hi.shl(b));
            }
        }
        apply_post(out, mode, start);
        return Ok(pos);
    }

    // Hybrid variable-byte exceptions: header (0x40 | b), count bx, base values, vbdec, indices.
    if !T::SUPPORTS_HYBRID {
        return Err(OmError::OutOfBoundRead);
    }
    let b = header & 0x3f;
    if b >= T::BITS {
        return Err(OmError::OutOfBoundRead);
    }
    let num_ex = usize::from(*input.get(pos).ok_or(OmError::OutOfBoundRead)?);
    pos += 1;
    if num_ex > n {
        return Err(OmError::OutOfBoundRead);
    }

    let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
    pos += if vertical && n == 128 {
        T::unpack_128v(rem, out, b)?
    } else {
        T::unpack_horiz(rem, out, b)?
    };

    let mut ex = [T::default(); 128];
    let ex_slice = ex.get_mut(..num_ex).ok_or(OmError::OutOfBoundRead)?;
    let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
    pos += T::vbdec(rem, ex_slice)?;

    let end = pos.checked_add(num_ex).ok_or(OmError::OutOfBoundRead)?;
    let indices = input.get(pos..end).ok_or(OmError::OutOfBoundRead)?;
    pos += num_ex;
    for (&idx_u8, &hi) in indices.iter().zip(ex_slice.iter()) {
        let slot = out.get_mut(usize::from(idx_u8)).ok_or(OmError::OutOfBoundRead)?;
        *slot = slot.bit_or(hi.shl(b));
    }
    apply_post(out, mode, start);
    Ok(pos)
}

/// Decode a multi-block `p4nd*` / `p4nz*` stream (`vbxget` start + 128-elem blocks + scalar tail).
fn p4n_delta_stream<T: P4Word>(
    input: &[u8],
    out: &mut [T],
    vertical: bool,
    mode: PostMode,
) -> Result<usize, OmError> {
    if out.is_empty() {
        return Ok(0);
    }
    let (mut start, mut pos) = T::vbxget(input)?;
    if let Some(first) = out.first_mut() {
        *first = start;
    }
    let mut rest = out.get_mut(1..).ok_or(OmError::OutOfBoundRead)?;
    while rest.len() >= 128 {
        let (block, tail) = rest.split_at_mut(128);
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += p4dec_block(rem, block, vertical, mode, start)?;
        start = *block.last().ok_or(OmError::OutOfBoundRead)?;
        rest = tail;
    }
    if !rest.is_empty() {
        let rem = input.get(pos..).ok_or(OmError::OutOfBoundRead)?;
        pos += p4dec_block(rem, rest, false, mode, start)?;
    }
    Ok(pos)
}

/// Single-block scalar `p4dec32` (used by `fpxdec32` tail).
pub(crate) fn p4dec32(input: &[u8], out: &mut [u32]) -> Result<usize, OmError> {
    p4dec_block(input, out, false, PostMode::Plain, 0)
}

/// Single-block scalar `p4dec64` (used by `fpxdec64` tail).
pub(crate) fn p4dec64(input: &[u8], out: &mut [u64]) -> Result<usize, OmError> {
    p4dec_block(input, out, false, PostMode::Plain, 0)
}

/// Single-block 128-element vertical `p4dec128v32` (used by `fpxdec32`).
pub(crate) fn p4dec128v32(input: &[u8], out: &mut [u32; 128]) -> Result<usize, OmError> {
    p4dec_block(input, out.as_mut_slice(), true, PostMode::Plain, 0)
}

/// Single-block 128-element vertical/hybrid `p4dec128v64` (used by `fpxdec64`).
pub(crate) fn p4dec128v64(input: &[u8], out: &mut [u64; 128]) -> Result<usize, OmError> {
    p4dec_block(input, out.as_mut_slice(), true, PostMode::Plain, 0)
}

/// Stream decoder `p4nddec8` (unsigned 8-bit delta-0).
pub(crate) fn p4nddec8(input: &[u8], out: &mut [u8]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, false, PostMode::Delta0)
}

/// Stream decoder `p4nzdec8` (signed 8-bit zigzag).
pub(crate) fn p4nzdec8(input: &[u8], out: &mut [u8]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, false, PostMode::Zigzag)
}

/// Stream decoder `p4nddec128v16` (unsigned 16-bit delta-0, 128v blocks + scalar tail).
pub(crate) fn p4nddec128v16(input: &[u8], out: &mut [u16]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, true, PostMode::Delta0)
}

/// Stream decoder `p4nzdec128v16` (signed 16-bit zigzag, 128v blocks + scalar tail).
pub(crate) fn p4nzdec128v16(input: &[u8], out: &mut [u16]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, true, PostMode::Zigzag)
}

/// Stream decoder `p4nddec128v32` (unsigned 32-bit delta-0, 128v blocks + scalar tail).
pub(crate) fn p4nddec128v32(input: &[u8], out: &mut [u32]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, true, PostMode::Delta0)
}

/// Stream decoder `p4nzdec128v32` (signed 32-bit zigzag, 128v blocks + scalar tail).
pub(crate) fn p4nzdec128v32(input: &[u8], out: &mut [u32]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, true, PostMode::Zigzag)
}

/// Stream decoder `p4nddec64` (unsigned 64-bit delta-0; also used for v3 LUT chunks).
pub(crate) fn p4nddec64(input: &[u8], out: &mut [u64]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, false, PostMode::Delta0)
}

/// Stream decoder `p4nzdec64` (signed 64-bit zigzag).
pub(crate) fn p4nzdec64(input: &[u8], out: &mut [u64]) -> Result<usize, OmError> {
    p4n_delta_stream(input, out, false, PostMode::Zigzag)
}
