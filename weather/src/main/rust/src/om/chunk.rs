//! Single-chunk decompression, 2D inverse filtering, and N-dimensional sub-window extraction.

use super::decoder::{ChunkRange, OmDecoder, MAX_CHUNK_BUFFER_BYTES};
use super::delta2d::{
    copy_int16_to_float, copy_int16_to_float_log10, copy_int32_to_float, copy_int64_to_double,
    delta2d_decode16, delta2d_decode32, delta2d_decode64, delta2d_decode8, delta2d_decode_xor32,
};
use super::fp::{fpxdec32, fpxdec64};
use super::vp4d::{
    p4nddec128v16, p4nddec128v32, p4nddec64, p4nddec8, p4nzdec128v16, p4nzdec128v32, p4nzdec64,
    p4nzdec8,
};
use super::{OmCompression, OmDataType, OmError};

impl OmDecoder {
    /// Decode a contiguous range of compressed chunks from `data` into `into`.
    pub(crate) fn decode_chunks(
        &self,
        chunks: ChunkRange,
        data: &[u8],
        into: &mut [u8],
        chunk_buf: &mut Vec<u8>,
    ) -> Result<(), OmError> {
        let mut pos = 0usize;
        for chunk_num in chunks.lower..chunks.upper {
            if pos >= data.len() {
                return Err(OmError::DeflatedSizeMismatch);
            }
            let slice = data.get(pos..).ok_or(OmError::DeflatedSizeMismatch)?;
            let consumed = self.decode_one_chunk(chunk_num, slice, into, chunk_buf)?;
            pos += consumed;
        }
        if pos != data.len() {
            return Err(OmError::DeflatedSizeMismatch);
        }
        Ok(())
    }

    fn decode_one_chunk(
        &self,
        chunk_idx: u64,
        data: &[u8],
        into: &mut [u8],
        chunk_buf: &mut Vec<u8>,
    ) -> Result<usize, OmError> {
        let dims = self.dimensions.len();
        let mut chunk_lens = vec![0usize; dims];
        let mut local_starts = vec![0usize; dims];
        let mut copy_lens = vec![0usize; dims];
        let mut out_starts = vec![0usize; dims];
        let mut chunk_strides = vec![1usize; dims];
        let mut out_strides = vec![1usize; dims];

        let mut rolling = 1u64;
        let mut length_in_chunk = 1usize;
        let mut out_stride = 1usize;
        let mut no_data = false;

        for i_fwd in 0..dims {
            let i = dims - i_fwd - 1;
            let dim = *self.dimensions.get(i).ok_or(OmError::InvalidDimensions)?;
            let chunk = *self.chunks.get(i).ok_or(OmError::InvalidChunkDimensions)?;
            let ro = *self.read_offset.get(i).ok_or(OmError::InvalidReadOffset)?;
            let rc = *self.read_count.get(i).ok_or(OmError::InvalidReadCount)?;

            let n_chunks = dim.div_ceil(chunk);
            let c0 = (chunk_idx / rolling) % n_chunks;
            let g_start = c0.checked_mul(chunk).ok_or(OmError::OutOfBoundRead)?;
            let g_end = g_start.saturating_add(chunk).min(dim);
            let len0 = usize::try_from(g_end - g_start).map_err(|_| OmError::OutOfBoundRead)?;

            if ro + rc <= g_start || ro >= g_end {
                no_data = true;
            } else {
                let clamp_start = g_start.max(ro);
                let clamp_end = g_end.min(ro + rc);
                if let Some(s) = local_starts.get_mut(i) {
                    *s = usize::try_from(clamp_start - g_start)
                        .map_err(|_| OmError::OutOfBoundRead)?;
                }
                if let Some(s) = copy_lens.get_mut(i) {
                    *s = usize::try_from(clamp_end - clamp_start)
                        .map_err(|_| OmError::OutOfBoundRead)?;
                }
                if let Some(s) = out_starts.get_mut(i) {
                    *s = usize::try_from(clamp_start - ro).map_err(|_| OmError::OutOfBoundRead)?;
                }
            }

            if let Some(s) = chunk_lens.get_mut(i) {
                *s = len0;
            }
            if let Some(s) = chunk_strides.get_mut(i) {
                *s = length_in_chunk;
            }
            if let Some(s) = out_strides.get_mut(i) {
                *s = out_stride;
            }

            rolling = rolling.checked_mul(n_chunks).ok_or(OmError::OutOfBoundRead)?;
            length_in_chunk = length_in_chunk.checked_mul(len0).ok_or(OmError::OutOfBoundRead)?;
            let rc_u = usize::try_from(rc).map_err(|_| OmError::OutOfBoundRead)?;
            out_stride = out_stride.checked_mul(rc_u).ok_or(OmError::OutOfBoundRead)?;
        }

        if length_in_chunk > max_elements_for_compressed(self.compression, data.len()) {
            return Err(OmError::OutOfBoundRead);
        }
        let buf_used = length_in_chunk
            .checked_mul(self.bytes_per_element_compressed)
            .filter(|&n| n <= MAX_CHUNK_BUFFER_BYTES)
            .ok_or(OmError::OutOfBoundRead)?;
        if chunk_buf.len() < buf_used {
            chunk_buf.resize(buf_used, 0);
        }
        let active_buf = chunk_buf.get_mut(..buf_used).ok_or(OmError::OutOfBoundRead)?;
        let consumed = self.decompress(data, length_in_chunk, active_buf)?;
        if no_data {
            return Ok(consumed);
        }

        let length_last = *chunk_lens.last().ok_or(OmError::InvalidDimensions)?;
        self.apply_filter(active_buf, length_in_chunk, length_last);

        // Copy hyper-rectangle row-by-row along the fastest dimension (`dims - 1`).
        let fast_len = *copy_lens.last().ok_or(OmError::InvalidDimensions)?;
        let fast_src_off = *local_starts.last().ok_or(OmError::InvalidDimensions)?;
        let fast_dst_off = *out_starts.last().ok_or(OmError::InvalidDimensions)?;

        if dims == 1 {
            self.copy_elements(fast_len, active_buf, fast_src_off, into, fast_dst_off)?;
            return Ok(consumed);
        }

        let outer_dims = dims - 1;
        let mut coords = vec![0usize; outer_dims];
        loop {
            let mut src_elem = fast_src_off;
            let mut dst_elem = fast_dst_off;
            for d in 0..outer_dims {
                let c = *coords.get(d).ok_or(OmError::OutOfBoundRead)?;
                let ls = *local_starts.get(d).ok_or(OmError::OutOfBoundRead)?;
                let os = *out_starts.get(d).ok_or(OmError::OutOfBoundRead)?;
                let cs = *chunk_strides.get(d).ok_or(OmError::OutOfBoundRead)?;
                let ds = *out_strides.get(d).ok_or(OmError::OutOfBoundRead)?;
                let s_step = ls
                    .checked_add(c)
                    .and_then(|v| v.checked_mul(cs))
                    .ok_or(OmError::OutOfBoundRead)?;
                let d_step = os
                    .checked_add(c)
                    .and_then(|v| v.checked_mul(ds))
                    .ok_or(OmError::OutOfBoundRead)?;
                src_elem = src_elem.checked_add(s_step).ok_or(OmError::OutOfBoundRead)?;
                dst_elem = dst_elem.checked_add(d_step).ok_or(OmError::OutOfBoundRead)?;
            }
            self.copy_elements(fast_len, active_buf, src_elem, into, dst_elem)?;

            // Increment multi-dimensional odometer across `0..outer_dims`.
            let mut carry = true;
            for d_rev in (0..outer_dims).rev() {
                let limit = *copy_lens.get(d_rev).ok_or(OmError::OutOfBoundRead)?;
                if let Some(coord) = coords.get_mut(d_rev) {
                    *coord += 1;
                    if *coord < limit {
                        carry = false;
                        break;
                    }
                    *coord = 0;
                }
            }
            if carry {
                break;
            }
        }
        Ok(consumed)
    }

    fn decompress(
        &self,
        input: &[u8],
        count: usize,
        out_bytes: &mut [u8],
    ) -> Result<usize, OmError> {
        match self.compression {
            OmCompression::PforDelta2dInt16 | OmCompression::PforDelta2dInt16Logarithmic => {
                let mut tmp = vec![0u16; count];
                let used = p4nzdec128v16(input, &mut tmp)?;
                write_u16_le(&tmp, out_bytes)?;
                Ok(used)
            }
            OmCompression::FpxXor2d => match self.data_type {
                OmDataType::FloatArray => {
                    let mut tmp = vec![0u32; count];
                    let used = fpxdec32(input, &mut tmp)?;
                    write_u32_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                OmDataType::DoubleArray => {
                    let mut tmp = vec![0u64; count];
                    let used = fpxdec64(input, &mut tmp)?;
                    write_u64_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                _ => Err(OmError::InvalidDataType),
            },
            OmCompression::PforDelta2d => match self.data_type {
                OmDataType::Int8Array => p4nzdec8(input, out_bytes),
                OmDataType::Uint8Array => p4nddec8(input, out_bytes),
                OmDataType::Int16Array => {
                    let mut tmp = vec![0u16; count];
                    let used = p4nzdec128v16(input, &mut tmp)?;
                    write_u16_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                OmDataType::Uint16Array => {
                    let mut tmp = vec![0u16; count];
                    let used = p4nddec128v16(input, &mut tmp)?;
                    write_u16_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                OmDataType::Int32Array | OmDataType::FloatArray => {
                    let mut tmp = vec![0u32; count];
                    let used = p4nzdec128v32(input, &mut tmp)?;
                    write_u32_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                OmDataType::Uint32Array => {
                    let mut tmp = vec![0u32; count];
                    let used = p4nddec128v32(input, &mut tmp)?;
                    write_u32_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                OmDataType::Int64Array | OmDataType::DoubleArray => {
                    let mut tmp = vec![0u64; count];
                    let used = p4nzdec64(input, &mut tmp)?;
                    write_u64_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                OmDataType::Uint64Array => {
                    let mut tmp = vec![0u64; count];
                    let used = p4nddec64(input, &mut tmp)?;
                    write_u64_le(&tmp, out_bytes)?;
                    Ok(used)
                }
                _ => Err(OmError::InvalidDataType),
            },
            OmCompression::None => Err(OmError::InvalidCompressionType),
        }
    }

    fn apply_filter(&self, buf: &mut [u8], length_in_chunk: usize, length_last: usize) {
        if length_last == 0 {
            return;
        }
        let rows = length_in_chunk / length_last;
        match self.compression {
            OmCompression::PforDelta2dInt16 | OmCompression::PforDelta2dInt16Logarithmic => {
                delta2d_decode16(rows, length_last, buf);
            }
            OmCompression::FpxXor2d => {
                delta2d_decode_xor32(rows, length_last, buf);
            }
            OmCompression::PforDelta2d => match self.data_type {
                OmDataType::Int8Array | OmDataType::Uint8Array => {
                    delta2d_decode8(rows, length_last, buf);
                }
                OmDataType::Int16Array | OmDataType::Uint16Array => {
                    delta2d_decode16(rows, length_last, buf);
                }
                OmDataType::Int32Array | OmDataType::Uint32Array | OmDataType::FloatArray => {
                    delta2d_decode32(rows, length_last, buf);
                }
                OmDataType::Int64Array | OmDataType::Uint64Array | OmDataType::DoubleArray => {
                    delta2d_decode64(rows, length_last, buf);
                }
                _ => {}
            },
            OmCompression::None => {}
        }
    }

    fn copy_elements(
        &self,
        count: usize,
        src_buf: &[u8],
        src_elem: usize,
        dst_buf: &mut [u8],
        dst_elem: usize,
    ) -> Result<(), OmError> {
        let src_off = src_elem
            .checked_mul(self.bytes_per_element_compressed)
            .ok_or(OmError::OutOfBoundRead)?;
        let dst_off =
            dst_elem.checked_mul(self.bytes_per_element).ok_or(OmError::OutOfBoundRead)?;
        let src = src_buf.get(src_off..).ok_or(OmError::OutOfBoundRead)?;
        let dst = dst_buf.get_mut(dst_off..).ok_or(OmError::OutOfBoundRead)?;

        match self.compression {
            OmCompression::PforDelta2dInt16 => {
                copy_int16_to_float(count, self.scale_factor, self.add_offset, src, dst)
            }
            OmCompression::PforDelta2dInt16Logarithmic => {
                copy_int16_to_float_log10(count, self.scale_factor, src, dst)
            }
            OmCompression::FpxXor2d => {
                let nbytes =
                    count.checked_mul(self.bytes_per_element).ok_or(OmError::OutOfBoundRead)?;
                let s = src.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
                let d = dst.get_mut(..nbytes).ok_or(OmError::OutOfBoundRead)?;
                d.copy_from_slice(s);
                Ok(())
            }
            OmCompression::PforDelta2d => match self.data_type {
                OmDataType::FloatArray => {
                    copy_int32_to_float(count, self.scale_factor, self.add_offset, src, dst)
                }
                OmDataType::DoubleArray => {
                    copy_int64_to_double(count, self.scale_factor, self.add_offset, src, dst)
                }
                _ => {
                    let nbytes =
                        count.checked_mul(self.bytes_per_element).ok_or(OmError::OutOfBoundRead)?;
                    let s = src.get(..nbytes).ok_or(OmError::OutOfBoundRead)?;
                    let d = dst.get_mut(..nbytes).ok_or(OmError::OutOfBoundRead)?;
                    d.copy_from_slice(s);
                    Ok(())
                }
            },
            OmCompression::None => Err(OmError::InvalidCompressionType),
        }
    }
}

/// Mathematical upper bound on elements decodable from `input_len` compressed bytes.
///
/// Every TurboPFor delta stream consumes >= 1 byte (`vbxget` start) plus >= 1 header byte per
/// 128-element block; every TurboFloat XOR stream consumes >= 2 bytes (`b` + header) per block.
fn max_elements_for_compressed(compression: OmCompression, input_len: usize) -> usize {
    match compression {
        OmCompression::FpxXor2d => (input_len / 2).saturating_mul(128),
        OmCompression::PforDelta2d
        | OmCompression::PforDelta2dInt16
        | OmCompression::PforDelta2dInt16Logarithmic => {
            if input_len == 0 {
                0
            } else {
                1usize.saturating_add((input_len - 1).saturating_mul(128))
            }
        }
        OmCompression::None => 0,
    }
}

fn write_u16_le(vals: &[u16], dst: &mut [u8]) -> Result<(), OmError> {
    if dst.len() != vals.len() * 2 {
        return Err(OmError::OutOfBoundRead);
    }
    for (v, chunk) in vals.iter().zip(dst.chunks_exact_mut(2)) {
        chunk.copy_from_slice(&v.to_le_bytes());
    }
    Ok(())
}

fn write_u32_le(vals: &[u32], dst: &mut [u8]) -> Result<(), OmError> {
    if dst.len() != vals.len() * 4 {
        return Err(OmError::OutOfBoundRead);
    }
    for (v, chunk) in vals.iter().zip(dst.chunks_exact_mut(4)) {
        chunk.copy_from_slice(&v.to_le_bytes());
    }
    Ok(())
}

fn write_u64_le(vals: &[u64], dst: &mut [u8]) -> Result<(), OmError> {
    if dst.len() != vals.len() * 8 {
        return Err(OmError::OutOfBoundRead);
    }
    for (v, chunk) in vals.iter().zip(dst.chunks_exact_mut(8)) {
        chunk.copy_from_slice(&v.to_le_bytes());
    }
    Ok(())
}
