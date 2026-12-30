//! Safe, reference-counted byte views (`RegionView`) and bounds-checked
//! little-endian primitive readers over mmap'd or owned buffers.

use std::ops::Range;
use std::sync::Arc;

use crate::mmap::MmapRegion;

#[derive(Clone)]
enum ByteBacking {
    Mmap(Arc<MmapRegion>),
    Owned(Arc<[u8]>),
    Empty,
}

/// An owned, cheaply cloneable sub-range over either a read-only `MmapRegion`
/// or an owned byte buffer. Keeps its backing alive automatically without raw
/// pointers or manual lifetime/ownership structs.
#[derive(Clone)]
pub(crate) struct RegionView {
    backing: ByteBacking,
    start: usize,
    end: usize,
}

impl RegionView {
    /// An empty zero-byte view.
    pub(crate) const fn empty() -> Self {
        Self { backing: ByteBacking::Empty, start: 0, end: 0 }
    }

    /// Wrap an entire `MmapRegion`.
    pub(crate) fn from_mmap(region: MmapRegion) -> Self {
        let end = region.len();
        Self { backing: ByteBacking::Mmap(Arc::new(region)), start: 0, end }
    }

    /// Wrap an owned byte vector.
    pub(crate) fn from_vec(bytes: Vec<u8>) -> Self {
        let end = bytes.len();
        Self { backing: ByteBacking::Owned(Arc::from(bytes)), start: 0, end }
    }

    /// Byte length of this view.
    #[inline(always)]
    pub(crate) fn len(&self) -> usize {
        self.end - self.start
    }

    /// True when this view covers zero bytes.
    #[inline(always)]
    pub(crate) fn is_empty(&self) -> bool {
        self.start == self.end
    }

    /// Borrow the bytes covered by this view.
    #[inline(always)]
    pub(crate) fn as_bytes(&self) -> &[u8] {
        let full: &[u8] = match &self.backing {
            ByteBacking::Mmap(r) => r.as_bytes(),
            ByteBacking::Owned(b) => b,
            ByteBacking::Empty => &[],
        };
        full.get(self.start..self.end).unwrap_or(&[])
    }

    /// Return a checked sub-view covering `range` relative to this view.
    pub(crate) fn subslice(&self, range: Range<usize>) -> Option<Self> {
        if range.start > range.end || range.end > self.len() {
            return None;
        }
        let start = self.start.checked_add(range.start)?;
        let end = self.start.checked_add(range.end)?;
        Some(Self { backing: self.backing.clone(), start, end })
    }

    /// Return a checked sub-view from `offset` to the end of this view.
    pub(crate) fn slice_from(&self, offset: usize) -> Option<Self> {
        self.subslice(offset..self.len())
    }
}

/// Read a little-endian `u16` at byte offset `off`.
#[inline(always)]
pub(crate) fn read_u16_le(bytes: &[u8], off: usize) -> Option<u16> {
    let end = off.checked_add(2)?;
    bytes.get(off..end)?.try_into().ok().map(u16::from_le_bytes)
}

/// Read a little-endian `i16` at byte offset `off`.
#[inline(always)]
pub(crate) fn read_i16_le(bytes: &[u8], off: usize) -> Option<i16> {
    let end = off.checked_add(2)?;
    bytes.get(off..end)?.try_into().ok().map(i16::from_le_bytes)
}

/// Read a little-endian `u32` at byte offset `off`.
#[inline(always)]
pub(crate) fn read_u32_le(bytes: &[u8], off: usize) -> Option<u32> {
    let end = off.checked_add(4)?;
    bytes.get(off..end)?.try_into().ok().map(u32::from_le_bytes)
}

/// Read a little-endian `i32` at byte offset `off`.
#[inline(always)]
pub(crate) fn read_i32_le(bytes: &[u8], off: usize) -> Option<i32> {
    let end = off.checked_add(4)?;
    bytes.get(off..end)?.try_into().ok().map(i32::from_le_bytes)
}

/// Read a little-endian `u64` at byte offset `off`.
#[inline(always)]
pub(crate) fn read_u64_le(bytes: &[u8], off: usize) -> Option<u64> {
    let end = off.checked_add(8)?;
    bytes.get(off..end)?.try_into().ok().map(u64::from_le_bytes)
}

/// Read the `idx`-th little-endian `u16` (at byte offset `idx * 2`).
#[inline(always)]
pub(crate) fn read_u16_idx(bytes: &[u8], idx: usize) -> Option<u16> {
    read_u16_le(bytes, idx.checked_mul(2)?)
}

/// Read the `idx`-th little-endian `i16` (at byte offset `idx * 2`).
#[inline(always)]
pub(crate) fn read_i16_idx(bytes: &[u8], idx: usize) -> Option<i16> {
    read_i16_le(bytes, idx.checked_mul(2)?)
}

/// Read the `idx`-th little-endian `u32` (at byte offset `idx * 4`).
#[inline(always)]
pub(crate) fn read_u32_idx(bytes: &[u8], idx: usize) -> Option<u32> {
    read_u32_le(bytes, idx.checked_mul(4)?)
}

/// Read the `idx`-th little-endian `i32` (at byte offset `idx * 4`).
#[inline(always)]
pub(crate) fn read_i32_idx(bytes: &[u8], idx: usize) -> Option<i32> {
    read_i32_le(bytes, idx.checked_mul(4)?)
}

/// Read the `idx`-th little-endian `u64` (at byte offset `idx * 8`).
#[inline(always)]
pub(crate) fn read_u64_idx(bytes: &[u8], idx: usize) -> Option<u64> {
    read_u64_le(bytes, idx.checked_mul(8)?)
}
