//! N-dimensional chunked `.om` array decoder scheduler matching `om_decoder.c`.
//!
//! Handles IO-coalesced LUT and data reads (preserving HTTP Range efficiency),
//! legacy v1/v2 flat LUTs and v3 `p4nddec64`-compressed 64-entry LUT chunks.
//! Single-chunk decompression, filtering, and sub-window extraction live in `chunk.rs`.

use std::ops::Range;

use super::variable::OmVariable;
use super::vp4d::p4nddec64;
use super::{OmBackend, OmCompression, OmDataType, OmError};

/// Number of LUT addresses compressed into each v3 LUT chunk (`LUT_CHUNK_COUNT`).
const LUT_CHUNK_COUNT: u64 = 64;
/// Default IO coalescing merge gap in bytes.
const IO_SIZE_MERGE: u64 = 512;
/// Default maximum single IO read size in bytes.
const IO_SIZE_MAX: u64 = 65536;

/// Half-open range of linear chunk indices `[lower, upper)`.
#[derive(Clone, Copy, Default)]
pub(crate) struct ChunkRange {
    pub(crate) lower: u64,
    pub(crate) upper: u64,
}

#[derive(Clone, Copy, Default)]
struct ReadState {
    offset: u64,
    count: u64,
    index_range: ChunkRange,
    chunk_index: ChunkRange,
    next_chunk: ChunkRange,
}

/// Prepared N-dimensional sub-window decoder.
pub(crate) struct OmDecoder {
    is_legacy: bool,
    pub(crate) data_type: OmDataType,
    pub(crate) compression: OmCompression,
    pub(crate) bytes_per_element: usize,
    pub(crate) bytes_per_element_compressed: usize,
    pub(crate) scale_factor: f32,
    pub(crate) add_offset: f32,
    pub(crate) dimensions: Vec<u64>,
    pub(crate) chunks: Vec<u64>,
    pub(crate) read_offset: Vec<u64>,
    pub(crate) read_count: Vec<u64>,
    number_of_chunks: u64,
    lut_start: u64,
    lut_chunk_length: u64,
    io_size_merge: u64,
    io_size_max: u64,
}

impl OmDecoder {
    /// Validate variable metadata and requested `[start, end)` ranges (`om_decoder_init`).
    pub(crate) fn init(var: &OmVariable, ranges: &[Range<u64>]) -> Result<Self, OmError> {
        let arr = var.array.as_ref().ok_or(OmError::InvalidDataType)?;
        let data_type = OmDataType::from_u8(var.data_type_raw).ok_or(OmError::InvalidDataType)?;
        let bytes_per_element = data_type.array_element_bytes().ok_or(OmError::InvalidDataType)?;
        let compression =
            OmCompression::from_u8(arr.compression_raw).ok_or(OmError::InvalidCompressionType)?;
        let bytes_per_element_compressed = compression.compressed_element_bytes(data_type)?;

        if ranges.len() != arr.dimensions.len() || ranges.is_empty() {
            return Err(OmError::InvalidDimensions);
        }

        let mut read_offset = Vec::with_capacity(ranges.len());
        let mut read_count = Vec::with_capacity(ranges.len());
        let mut n_chunks = 1u64;

        for (i, r) in ranges.iter().enumerate() {
            if r.end < r.start {
                return Err(OmError::InvalidReadCount);
            }
            let dim = *arr.dimensions.get(i).ok_or(OmError::InvalidDimensions)?;
            let chunk = *arr.chunks.get(i).ok_or(OmError::InvalidChunkDimensions)?;
            let count = r.end - r.start;
            if dim == 0 {
                return Err(OmError::InvalidDimensions);
            }
            if chunk == 0 || chunk > dim {
                return Err(OmError::InvalidChunkDimensions);
            }
            if r.start >= dim {
                return Err(OmError::InvalidReadOffset);
            }
            if count > dim || r.start.checked_add(count).is_none_or(|e| e > dim) {
                return Err(OmError::InvalidReadCount);
            }
            read_offset.push(r.start);
            read_count.push(count);
            n_chunks =
                n_chunks.checked_mul(dim.div_ceil(chunk)).ok_or(OmError::InvalidDimensions)?;
        }

        let lut_chunk_length = if arr.is_legacy {
            0
        } else {
            let n_lut_chunks =
                n_chunks.checked_add(1).ok_or(OmError::OutOfBoundRead)?.div_ceil(LUT_CHUNK_COUNT);
            let len = arr.lut_size / n_lut_chunks;
            if len == 0 || len.checked_mul(n_lut_chunks) != Some(arr.lut_size) {
                return Err(OmError::OutOfBoundRead);
            }
            len
        };

        Ok(Self {
            is_legacy: arr.is_legacy,
            data_type,
            compression,
            bytes_per_element,
            bytes_per_element_compressed,
            scale_factor: arr.scale_factor,
            add_offset: arr.add_offset,
            dimensions: arr.dimensions.clone(),
            chunks: arr.chunks.clone(),
            read_offset,
            read_count,
            number_of_chunks: n_chunks,
            lut_start: arr.lut_offset,
            lut_chunk_length,
            io_size_merge: IO_SIZE_MERGE,
            io_size_max: IO_SIZE_MAX,
        })
    }

    /// Total number of output elements (`∏ read_count`).
    pub(crate) fn output_elements(&self) -> Result<usize, OmError> {
        let mut total = 1usize;
        for &c in &self.read_count {
            let cu = usize::try_from(c).map_err(|_| OmError::OutOfBoundRead)?;
            total = total.checked_mul(cu).ok_or(OmError::OutOfBoundRead)?;
        }
        Ok(total)
    }

    /// Decode the requested sub-window into raw little-endian bytes (`output_elements * elem_size`).
    pub(crate) fn decode_raw<B: OmBackend>(&self, backend: &B) -> Result<Vec<u8>, String> {
        let total_elems = self.output_elements().map_err(|e| e.to_string())?;
        if total_elems == 0 {
            return Ok(Vec::new());
        }
        let out_bytes_len = total_elems
            .checked_mul(self.bytes_per_element)
            .ok_or_else(|| OmError::OutOfBoundRead.to_string())?;
        let mut out = vec![0u8; out_bytes_len];

        let mut max_chunk_elems = 1usize;
        for &c in &self.chunks {
            let cu = usize::try_from(c).map_err(|_| OmError::OutOfBoundRead.to_string())?;
            max_chunk_elems = max_chunk_elems
                .checked_mul(cu)
                .ok_or_else(|| OmError::OutOfBoundRead.to_string())?;
        }
        let chunk_buf_len = max_chunk_elems
            .checked_mul(self.bytes_per_element_compressed)
            .ok_or_else(|| OmError::OutOfBoundRead.to_string())?;
        let mut chunk_buf = vec![0u8; chunk_buf_len];

        let mut index_read = self.init_index_read();
        while self.next_index_read(&mut index_read) {
            let index_data = backend.get_bytes(index_read.offset, index_read.count)?;
            if index_data.len() as u64 != index_read.count {
                return Err(OmError::OutOfBoundRead.to_string());
            }
            let mut data_read = ReadState {
                index_range: index_read.index_range,
                next_chunk: index_read.chunk_index,
                ..ReadState::default()
            };
            while self.next_data_read(&mut data_read, &index_data).map_err(|e| e.to_string())? {
                let compressed = backend.get_bytes(data_read.offset, data_read.count)?;
                if compressed.len() as u64 != data_read.count {
                    return Err(OmError::OutOfBoundRead.to_string());
                }
                self.decode_chunks(data_read.chunk_index, &compressed, &mut out, &mut chunk_buf)
                    .map_err(|e| e.to_string())?;
            }
        }
        Ok(out)
    }

    fn init_index_read(&self) -> ReadState {
        let mut chunk_start = 0u64;
        let mut chunk_end = 1u64;
        for i in 0..self.dimensions.len() {
            let Some(&dim) = self.dimensions.get(i) else { break };
            let Some(&chunk) = self.chunks.get(i) else { break };
            let Some(&ro) = self.read_offset.get(i) else { break };
            let Some(&rc) = self.read_count.get(i) else { break };
            let lower = ro / chunk;
            let upper = (ro + rc).div_ceil(chunk);
            let count = upper - lower;
            let n_chunks = dim.div_ceil(chunk);
            chunk_start = chunk_start * n_chunks + lower;
            if rc == dim {
                chunk_end *= n_chunks;
            } else {
                chunk_end = chunk_start + count;
            }
        }
        ReadState {
            next_chunk: ChunkRange { lower: chunk_start, upper: chunk_end },
            ..ReadState::default()
        }
    }

    fn next_chunk_position(&self, chunk_index: &mut ChunkRange) -> bool {
        let mut rolling = 1u64;
        let mut linear_count = 1u64;
        let mut linear = true;
        let dims = self.dimensions.len();

        for i_fwd in 0..dims {
            let i = dims - i_fwd - 1;
            let (Some(&dim), Some(&chunk), Some(&ro), Some(&rc)) = (
                self.dimensions.get(i),
                self.chunks.get(i),
                self.read_offset.get(i),
                self.read_count.get(i),
            ) else {
                return false;
            };
            let n_chunks = dim.div_ceil(chunk);
            let lower = ro / chunk;
            let upper = (ro + rc).div_ceil(chunk);
            let count = upper - lower;

            chunk_index.lower += rolling;
            if i == dims - 1 && dim != rc {
                linear_count = count;
                linear = false;
            }
            if linear && dim == rc {
                linear_count *= n_chunks;
            } else {
                linear = false;
            }

            let c0 = (chunk_index.lower / rolling) % n_chunks;
            if c0 != upper && c0 != 0 {
                break;
            }
            chunk_index.lower -= count * rolling;
            rolling *= n_chunks;
            if i == 0 {
                chunk_index.upper = chunk_index.lower;
                return false;
            }
        }
        chunk_index.upper = chunk_index.lower + linear_count;
        true
    }

    fn next_index_read(&self, ir: &mut ReadState) -> bool {
        if ir.next_chunk.lower >= ir.next_chunk.upper {
            return false;
        }
        ir.chunk_index = ir.next_chunk;
        ir.index_range.lower = ir.next_chunk.lower;
        let mut chunk_idx = ir.next_chunk.lower;

        let is_v3 = !self.is_legacy;
        let elem_count = if is_v3 { LUT_CHUNK_COUNT } else { 1 };
        let chunk_len = if is_v3 { self.lut_chunk_length } else { 8 };
        let align_off = if is_v3 || ir.index_range.lower == 0 { 0 } else { 1 };
        let end_align = if is_v3 { 1 } else { 0 };

        let read_start = (ir.next_chunk.lower - align_off) / elem_count * chunk_len;

        loop {
            let max_read = (self.io_size_max / chunk_len).saturating_mul(elem_count);
            let next_count = ir.next_chunk.upper - ir.next_chunk.lower;
            let next_inc = max_read.saturating_sub(1).min(next_count.saturating_sub(1)).max(1);

            if ir.next_chunk.lower + next_inc >= ir.next_chunk.upper {
                if !self.next_chunk_position(&mut ir.next_chunk) {
                    break;
                }
                let read_end_next =
                    (ir.next_chunk.lower + end_align).div_ceil(elem_count) * chunk_len;
                let read_start_next = read_end_next.saturating_sub(chunk_len);
                let read_end_prev = (chunk_idx / elem_count) * chunk_len;
                if read_end_next.saturating_sub(read_start) > self.io_size_max {
                    break;
                }
                if read_start_next.saturating_sub(read_end_prev) > self.io_size_merge {
                    break;
                }
            } else {
                let read_end_next =
                    ((ir.next_chunk.lower + next_inc + end_align) / elem_count) * chunk_len;
                if read_end_next.saturating_sub(read_start) > self.io_size_max {
                    ir.next_chunk.lower += 1;
                    break;
                }
                ir.next_chunk.lower += next_inc;
            }
            chunk_idx = ir.next_chunk.lower;
        }

        let read_end = ((chunk_idx + end_align) / elem_count + 1) * chunk_len;
        ir.offset = self.lut_start + read_start;
        ir.count = read_end - read_start;
        ir.index_range.upper = chunk_idx + 1;
        true
    }

    fn next_data_read(&self, dr: &mut ReadState, index_data: &[u8]) -> Result<bool, OmError> {
        if dr.next_chunk.lower >= dr.next_chunk.upper {
            return Ok(false);
        }
        if self.is_legacy {
            return self.next_data_read_legacy(dr, index_data);
        }

        let mut chunk_idx = dr.next_chunk.lower;
        dr.chunk_index.lower = chunk_idx;

        let mut lut = [0u64; LUT_CHUNK_COUNT as usize];
        let mut lut_chunk = chunk_idx / LUT_CHUNK_COUNT;
        let lut_len = self.lut_chunk_length;
        let lut_base_off = (dr.index_range.lower / LUT_CHUNK_COUNT) * lut_len;

        self.decompress_lut_chunk(index_data, lut_chunk, lut_base_off, &mut lut)?;
        let start_pos =
            *lut.get((chunk_idx % LUT_CHUNK_COUNT) as usize).ok_or(OmError::OutOfBoundRead)?;
        let mut end_pos = start_pos;

        loop {
            let next_lut_chunk = (dr.next_chunk.lower + 1) / LUT_CHUNK_COUNT;
            if next_lut_chunk != lut_chunk {
                self.decompress_lut_chunk(index_data, next_lut_chunk, lut_base_off, &mut lut)?;
                lut_chunk = next_lut_chunk;
            }
            let data_end_pos = *lut
                .get(((dr.next_chunk.lower + 1) % LUT_CHUNK_COUNT) as usize)
                .ok_or(OmError::OutOfBoundRead)?;
            if data_end_pos < end_pos {
                return Err(OmError::OutOfBoundRead);
            }
            if start_pos != end_pos
                && (data_end_pos - start_pos > self.io_size_max
                    || data_end_pos - end_pos > self.io_size_merge)
            {
                break;
            }
            end_pos = data_end_pos;
            chunk_idx = dr.next_chunk.lower;

            if chunk_idx + 1 >= dr.next_chunk.upper {
                if !self.next_chunk_position(&mut dr.next_chunk) {
                    break;
                }
            } else {
                dr.next_chunk.lower += 1;
            }
            if dr.next_chunk.lower >= dr.index_range.upper {
                dr.next_chunk = ChunkRange::default();
                break;
            }
        }

        dr.offset = start_pos;
        dr.count = end_pos.checked_sub(start_pos).ok_or(OmError::OutOfBoundRead)?;
        dr.chunk_index.upper = chunk_idx + 1;
        Ok(true)
    }

    fn decompress_lut_chunk(
        &self,
        index_data: &[u8],
        lut_chunk: u64,
        lut_base_off: u64,
        lut: &mut [u64; LUT_CHUNK_COUNT as usize],
    ) -> Result<(), OmError> {
        let total_entries = self.number_of_chunks + 1;
        let elem_count =
            ((lut_chunk + 1) * LUT_CHUNK_COUNT).min(total_entries) - lut_chunk * LUT_CHUNK_COUNT;
        let start = (lut_chunk * self.lut_chunk_length)
            .checked_sub(lut_base_off)
            .ok_or(OmError::OutOfBoundRead)?;
        let start_usize = usize::try_from(start).map_err(|_| OmError::OutOfBoundRead)?;
        let len_usize =
            usize::try_from(self.lut_chunk_length).map_err(|_| OmError::OutOfBoundRead)?;
        let slice = index_data
            .get(start_usize..start_usize.checked_add(len_usize).ok_or(OmError::OutOfBoundRead)?)
            .ok_or(OmError::OutOfBoundRead)?;
        let out_slice = lut
            .get_mut(..usize::try_from(elem_count).map_err(|_| OmError::OutOfBoundRead)?)
            .ok_or(OmError::OutOfBoundRead)?;
        let _ = p4nddec64(slice, out_slice)?;
        Ok(())
    }

    fn next_data_read_legacy(
        &self,
        dr: &mut ReadState,
        index_data: &[u8],
    ) -> Result<bool, OmError> {
        let mut chunk_idx = dr.next_chunk.lower;
        dr.chunk_index.lower = chunk_idx;
        let is_offset0 = dr.index_range.lower == 0;

        let read_lut_entry = |pos_idx: u64| -> Result<u64, OmError> {
            let byte_off = usize::try_from(pos_idx.checked_mul(8).ok_or(OmError::OutOfBoundRead)?)
                .map_err(|_| OmError::OutOfBoundRead)?;
            let s = index_data.get(byte_off..byte_off + 8).ok_or(OmError::OutOfBoundRead)?;
            let b: [u8; 8] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
            Ok(u64::from_le_bytes(b))
        };

        let start_pos = if is_offset0 && chunk_idx == 0 {
            0
        } else {
            let pos = if is_offset0 {
                chunk_idx - dr.index_range.lower - 1
            } else {
                chunk_idx - dr.index_range.lower
            };
            read_lut_entry(pos)?
        };
        let mut end_pos = start_pos;

        loop {
            let pos = if is_offset0 {
                dr.next_chunk.lower - dr.index_range.lower
            } else {
                dr.next_chunk.lower - dr.index_range.lower + 1
            };
            let data_end_pos = read_lut_entry(pos)?;
            if data_end_pos < end_pos {
                return Err(OmError::OutOfBoundRead);
            }
            if start_pos != end_pos
                && (data_end_pos - start_pos > self.io_size_max
                    || data_end_pos - end_pos > self.io_size_merge)
            {
                break;
            }
            end_pos = data_end_pos;
            chunk_idx = dr.next_chunk.lower;

            if dr.next_chunk.lower + 1 >= dr.next_chunk.upper {
                if !self.next_chunk_position(&mut dr.next_chunk) {
                    break;
                }
            } else {
                dr.next_chunk.lower += 1;
            }
            if dr.next_chunk.lower >= dr.index_range.upper {
                dr.next_chunk = ChunkRange::default();
                break;
            }
        }

        let data_start = 40u64
            .checked_add(self.number_of_chunks.checked_mul(8).ok_or(OmError::OutOfBoundRead)?)
            .ok_or(OmError::OutOfBoundRead)?;
        dr.offset = start_pos.checked_add(data_start).ok_or(OmError::OutOfBoundRead)?;
        dr.count = end_pos.checked_sub(start_pos).ok_or(OmError::OutOfBoundRead)?;
        dr.chunk_index.upper = chunk_idx + 1;
        Ok(true)
    }
}
