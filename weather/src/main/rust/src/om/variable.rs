//! `.om` file header, trailer, and variable metadata parser & validator.
//!
//! Matches `om_file.c` and `om_variable.c` for both v3 (trailer-rooted tree of
//! array and scalar variables) and legacy v1/v2 (40-byte header-as-root 2D float array).

use super::{OmCompression, OmDataType, OmError, OmScalar};

/// Size of the v3 file trailer in bytes (`sizeof(OmTrailer_t)`).
pub(crate) const TRAILER_SIZE: usize = 24;
/// Size of the legacy v1/v2 file header in bytes (`sizeof(OmHeaderV1_t)`).
pub(crate) const LEGACY_HEADER_SIZE: usize = 40;
/// Size of the v3 scalar variable fixed prefix (`sizeof(OmVariableV3_t)`).
const VAR_SCALAR_HEADER_SIZE: usize = 8;
/// Size of the v3 array variable fixed prefix (`sizeof(OmVariableArrayV3_t)`).
const VAR_ARRAY_HEADER_SIZE: usize = 40;
/// Maximum supported array rank to bound per-chunk metadata allocations.
const MAX_DIMENSIONS: usize = 32;

/// Header classification matching `OmHeaderType_t`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum HeaderType {
    Invalid,
    Legacy,
    ReadTrailer,
}

/// Read a little-endian `u16` at byte offset `off`.
fn read_u16(buf: &[u8], off: usize) -> Result<u16, OmError> {
    let end = off.checked_add(2).ok_or(OmError::OutOfBoundRead)?;
    let s = buf.get(off..end).ok_or(OmError::OutOfBoundRead)?;
    let b: [u8; 2] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
    Ok(u16::from_le_bytes(b))
}

/// Read a little-endian `u32` at byte offset `off`.
fn read_u32(buf: &[u8], off: usize) -> Result<u32, OmError> {
    let end = off.checked_add(4).ok_or(OmError::OutOfBoundRead)?;
    let s = buf.get(off..end).ok_or(OmError::OutOfBoundRead)?;
    let b: [u8; 4] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
    Ok(u32::from_le_bytes(b))
}

/// Read a little-endian `u64` at byte offset `off`.
fn read_u64(buf: &[u8], off: usize) -> Result<u64, OmError> {
    let end = off.checked_add(8).ok_or(OmError::OutOfBoundRead)?;
    let s = buf.get(off..end).ok_or(OmError::OutOfBoundRead)?;
    let b: [u8; 8] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
    Ok(u64::from_le_bytes(b))
}

/// Read a little-endian `f32` at byte offset `off`.
fn read_f32(buf: &[u8], off: usize) -> Result<f32, OmError> {
    let end = off.checked_add(4).ok_or(OmError::OutOfBoundRead)?;
    let s = buf.get(off..end).ok_or(OmError::OutOfBoundRead)?;
    let b: [u8; 4] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
    Ok(f32::from_le_bytes(b))
}

/// Read a little-endian `f64` at byte offset `off`.
fn read_f64(buf: &[u8], off: usize) -> Result<f64, OmError> {
    let end = off.checked_add(8).ok_or(OmError::OutOfBoundRead)?;
    let s = buf.get(off..end).ok_or(OmError::OutOfBoundRead)?;
    let b: [u8; 8] = s.try_into().map_err(|_| OmError::OutOfBoundRead)?;
    Ok(f64::from_le_bytes(b))
}

/// Inspect the 3-byte magic + version prefix (`om_header_type`).
pub(crate) fn header_type(buf: &[u8]) -> HeaderType {
    let (Some(&m0), Some(&m1), Some(&ver)) = (buf.first(), buf.get(1), buf.get(2)) else {
        return HeaderType::Invalid;
    };
    if m0 != b'O' || m1 != b'M' || ver == 0 || ver > 3 {
        return HeaderType::Invalid;
    }
    if ver == 3 {
        HeaderType::ReadTrailer
    } else {
        HeaderType::Legacy
    }
}

/// Parse the 24-byte v3 trailer (`om_trailer_read`), returning `(root_offset, root_size)`.
pub(crate) fn read_trailer(buf: &[u8]) -> Option<(u64, u64)> {
    if buf.len() < TRAILER_SIZE {
        return None;
    }
    if buf.first() != Some(&b'O') || buf.get(1) != Some(&b'M') || buf.get(2) != Some(&3) {
        return None;
    }
    let root_offset = read_u64(buf, 8).ok()?;
    let root_size = read_u64(buf, 16).ok()?;
    Some((root_offset, root_size))
}

/// Child variable location `(offset, size)` in the backing `.om` file.
#[derive(Debug, Clone, Copy)]
pub(crate) struct ChildRef {
    pub(crate) offset: u64,
    pub(crate) size: u64,
}

/// Parsed array-specific metadata for both legacy v1/v2 and v3 numeric arrays.
#[derive(Debug, Clone)]
pub(crate) struct ArrayMeta {
    pub(crate) is_legacy: bool,
    pub(crate) compression_raw: u8,
    pub(crate) scale_factor: f32,
    pub(crate) add_offset: f32,
    pub(crate) lut_offset: u64,
    pub(crate) lut_size: u64,
    pub(crate) dimensions: Vec<u64>,
    pub(crate) chunks: Vec<u64>,
}

/// Parsed, validated variable metadata (`OmVariable_t` equivalent).
#[derive(Debug, Clone)]
pub(crate) struct OmVariable {
    pub(crate) data_type_raw: u8,
    pub(crate) compression_raw: u8,
    pub(crate) name: String,
    pub(crate) children: Vec<ChildRef>,
    pub(crate) array: Option<ArrayMeta>,
    pub(crate) scalar: Option<OmScalar>,
}

impl OmVariable {
    /// Parse and validate a variable metadata block (`om_variable_init` + `om_variable_validate`).
    pub(crate) fn parse(buf: &[u8]) -> Result<Self, OmError> {
        if buf.len() < 3 {
            return Err(OmError::NotAnOmFile);
        }
        // Detect legacy v1/v2 header layout (`magic == "OM"` and `version in 1..=2`).
        if buf.first() == Some(&b'O')
            && buf.get(1) == Some(&b'M')
            && matches!(buf.get(2), Some(1 | 2))
        {
            return Self::parse_legacy(buf);
        }

        let data_type_raw = *buf.first().ok_or(OmError::NotAnOmFile)?;
        let compression_raw = *buf.get(1).ok_or(OmError::NotAnOmFile)?;
        let is_numeric_array = (12..=21).contains(&data_type_raw);
        if is_numeric_array {
            Self::parse_v3_array(buf, data_type_raw, compression_raw)
        } else {
            Self::parse_v3_scalar(buf, data_type_raw, compression_raw)
        }
    }

    fn parse_legacy(buf: &[u8]) -> Result<Self, OmError> {
        if buf.len() < LEGACY_HEADER_SIZE {
            return Err(OmError::OutOfBoundRead);
        }
        let version = *buf.get(2).ok_or(OmError::OutOfBoundRead)?;
        let compression_raw = if version == 1 {
            OmCompression::PforDelta2dInt16 as u8
        } else {
            *buf.get(3).ok_or(OmError::OutOfBoundRead)?
        };
        let scale_factor = read_f32(buf, 4)?;
        let dim0 = read_u64(buf, 8)?;
        let dim1 = read_u64(buf, 16)?;
        let chunk0 = read_u64(buf, 24)?;
        let chunk1 = read_u64(buf, 32)?;

        if dim0 == 0 || dim1 == 0 {
            return Err(OmError::InvalidDimensions);
        }
        if chunk0 == 0 || chunk0 > dim0 || chunk1 == 0 || chunk1 > dim1 {
            return Err(OmError::InvalidChunkDimensions);
        }

        Ok(Self {
            data_type_raw: OmDataType::FloatArray as u8,
            compression_raw,
            name: String::new(),
            children: Vec::new(),
            array: Some(ArrayMeta {
                is_legacy: true,
                compression_raw,
                scale_factor,
                add_offset: 0.0,
                lut_offset: LEGACY_HEADER_SIZE as u64,
                lut_size: 0,
                dimensions: vec![dim0, dim1],
                chunks: vec![chunk0, chunk1],
            }),
            scalar: None,
        })
    }

    fn parse_children(buf: &[u8], base: usize, count: usize) -> Result<Vec<ChildRef>, OmError> {
        let sizes_bytes = count.checked_mul(8).ok_or(OmError::OutOfBoundRead)?;
        let offsets_base = base.checked_add(sizes_bytes).ok_or(OmError::OutOfBoundRead)?;
        let end = offsets_base.checked_add(sizes_bytes).ok_or(OmError::OutOfBoundRead)?;
        if end > buf.len() {
            return Err(OmError::OutOfBoundRead);
        }
        let mut children = Vec::with_capacity(count);
        for i in 0..count {
            let size = read_u64(buf, base + i * 8)?;
            let offset = read_u64(buf, offsets_base + i * 8)?;
            children.push(ChildRef { offset, size });
        }
        Ok(children)
    }

    fn parse_v3_array(buf: &[u8], data_type_raw: u8, compression_raw: u8) -> Result<Self, OmError> {
        if buf.len() < VAR_ARRAY_HEADER_SIZE {
            return Err(OmError::OutOfBoundRead);
        }
        let name_size = usize::from(read_u16(buf, 2)?);
        let children_count = read_u32(buf, 4)? as usize;
        let lut_size = read_u64(buf, 8)?;
        let lut_offset = read_u64(buf, 16)?;
        let dim_count_u64 = read_u64(buf, 24)?;
        let scale_factor = read_f32(buf, 32)?;
        let add_offset = read_f32(buf, 36)?;

        let dim_count = usize::try_from(dim_count_u64).map_err(|_| OmError::OutOfBoundRead)?;
        let children_bytes = children_count.checked_mul(16).ok_or(OmError::OutOfBoundRead)?;
        let dims_bytes = dim_count.checked_mul(16).ok_or(OmError::OutOfBoundRead)?;
        let expected = VAR_ARRAY_HEADER_SIZE
            .checked_add(children_bytes)
            .and_then(|v| v.checked_add(dims_bytes))
            .and_then(|v| v.checked_add(name_size))
            .ok_or(OmError::OutOfBoundRead)?;
        if expected > buf.len() {
            return Err(OmError::OutOfBoundRead);
        }
        if dim_count == 0 || dim_count > MAX_DIMENSIONS {
            return Err(OmError::InvalidDimensions);
        }

        let children = Self::parse_children(buf, VAR_ARRAY_HEADER_SIZE, children_count)?;
        let dims_base = VAR_ARRAY_HEADER_SIZE + children_bytes;
        let chunks_base = dims_base + dim_count * 8;
        let mut dimensions = Vec::with_capacity(dim_count);
        let mut chunks = Vec::with_capacity(dim_count);
        for i in 0..dim_count {
            dimensions.push(read_u64(buf, dims_base + i * 8)?);
            chunks.push(read_u64(buf, chunks_base + i * 8)?);
        }

        let name_base = dims_base + dims_bytes;
        let name_bytes =
            buf.get(name_base..name_base + name_size).ok_or(OmError::OutOfBoundRead)?;
        let name = String::from_utf8_lossy(name_bytes).into_owned();

        Ok(Self {
            data_type_raw,
            compression_raw,
            name,
            children,
            array: Some(ArrayMeta {
                is_legacy: false,
                compression_raw,
                scale_factor,
                add_offset,
                lut_offset,
                lut_size,
                dimensions,
                chunks,
            }),
            scalar: None,
        })
    }

    fn parse_v3_scalar(
        buf: &[u8],
        data_type_raw: u8,
        compression_raw: u8,
    ) -> Result<Self, OmError> {
        if buf.len() < VAR_SCALAR_HEADER_SIZE {
            return Err(OmError::OutOfBoundRead);
        }
        let name_size = usize::from(read_u16(buf, 2)?);
        let children_count = read_u32(buf, 4)? as usize;
        let children_bytes = children_count.checked_mul(16).ok_or(OmError::OutOfBoundRead)?;
        let val_base =
            VAR_SCALAR_HEADER_SIZE.checked_add(children_bytes).ok_or(OmError::OutOfBoundRead)?;
        if val_base > buf.len() {
            return Err(OmError::OutOfBoundRead);
        }

        let (scalar, val_size) = match OmDataType::from_u8(data_type_raw) {
            Some(OmDataType::None) => (Some(OmScalar::None), 0usize),
            Some(OmDataType::Int8) => {
                let b = *buf.get(val_base).ok_or(OmError::OutOfBoundRead)?;
                (Some(OmScalar::Int8(b as i8)), 1)
            }
            Some(OmDataType::Uint8) => {
                let b = *buf.get(val_base).ok_or(OmError::OutOfBoundRead)?;
                (Some(OmScalar::Uint8(b)), 1)
            }
            Some(OmDataType::Int16) => (Some(OmScalar::Int16(read_u16(buf, val_base)? as i16)), 2),
            Some(OmDataType::Uint16) => (Some(OmScalar::Uint16(read_u16(buf, val_base)?)), 2),
            Some(OmDataType::Int32) => (Some(OmScalar::Int32(read_u32(buf, val_base)? as i32)), 4),
            Some(OmDataType::Uint32) => (Some(OmScalar::Uint32(read_u32(buf, val_base)?)), 4),
            Some(OmDataType::Int64) => (Some(OmScalar::Int64(read_u64(buf, val_base)? as i64)), 8),
            Some(OmDataType::Uint64) => (Some(OmScalar::Uint64(read_u64(buf, val_base)?)), 8),
            Some(OmDataType::Float) => (Some(OmScalar::Float(read_f32(buf, val_base)?)), 4),
            Some(OmDataType::Double) => (Some(OmScalar::Double(read_f64(buf, val_base)?)), 8),
            Some(OmDataType::String) => {
                let str_len_u64 = read_u64(buf, val_base)?;
                let str_len = usize::try_from(str_len_u64).map_err(|_| OmError::OutOfBoundRead)?;
                let str_start = val_base.checked_add(8).ok_or(OmError::OutOfBoundRead)?;
                let str_end = str_start.checked_add(str_len).ok_or(OmError::OutOfBoundRead)?;
                let bytes = buf.get(str_start..str_end).ok_or(OmError::OutOfBoundRead)?;
                let s = String::from_utf8_lossy(bytes).into_owned();
                (Some(OmScalar::String(s)), 8 + str_len)
            }
            _ => return Err(OmError::InvalidDataType),
        };

        let name_base = val_base.checked_add(val_size).ok_or(OmError::OutOfBoundRead)?;
        let name_end = name_base.checked_add(name_size).ok_or(OmError::OutOfBoundRead)?;
        let name_bytes = buf.get(name_base..name_end).ok_or(OmError::OutOfBoundRead)?;
        let name = String::from_utf8_lossy(name_bytes).into_owned();
        let children = Self::parse_children(buf, VAR_SCALAR_HEADER_SIZE, children_count)?;

        Ok(Self { data_type_raw, compression_raw, name, children, array: None, scalar })
    }
}
