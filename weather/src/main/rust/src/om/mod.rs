//! Pure-Rust, 100% safe `.om` v3 (and legacy v1/v2) synchronous decoder.
//!
//! Decodes Open-Meteo `.om` files without any C/FFI dependencies or `unsafe` code:
//! trailer/legacy bootstrap, variable tree navigation, TurboPFor (`vp4d`), TurboFloat XOR
//! (`fpxdec32`/`fpxdec64`), TurboVByte (`vint`), 2D delta/XOR filters, and N-dimensional
//! sub-window extraction with IO-coalesced range reads.

#![forbid(unsafe_code)]
#![deny(
    missing_docs,
    clippy::unwrap_used,
    clippy::expect_used,
    clippy::indexing_slicing,
    clippy::panic
)]

use std::fmt;
use std::ops::Range;
use std::sync::Arc;

mod bitunpack;
mod chunk;
mod decoder;
mod delta2d;
mod fp;
mod variable;
mod vint;
mod vp4d;

use self::decoder::OmDecoder;
use self::variable::{
    header_type, read_trailer, HeaderType, OmVariable, LEGACY_HEADER_SIZE, TRAILER_SIZE,
};

/// Synchronous byte-range source backing a `.om` file (e.g. HTTP Range fetches).
pub trait OmBackend: Send + Sync {
    /// Total file size in bytes.
    fn count(&self) -> usize;
    /// Fetch `count` bytes starting at `offset`.
    fn get_bytes(&self, offset: u64, count: u64) -> Result<Vec<u8>, String>;
}

/// Errors produced while parsing or decoding a `.om` file (`OmError_t` parity).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OmError {
    /// Compression codec id is unsupported or invalid (`ERROR_INVALID_COMPRESSION_TYPE`).
    InvalidCompressionType,
    /// Data type id is unsupported or mismatched (`ERROR_INVALID_DATA_TYPE`).
    InvalidDataType,
    /// Buffer bounds exceeded or corrupted metadata/stream (`ERROR_OUT_OF_BOUND_READ`).
    OutOfBoundRead,
    /// File lacks a valid `.om` header or trailer (`ERROR_NOT_AN_OM_FILE`).
    NotAnOmFile,
    /// Decompressed byte count did not match the chunk payload size (`ERROR_DEFLATED_SIZE_MISMATCH`).
    DeflatedSizeMismatch,
    /// Zero or mismatched array dimensions (`ERROR_INVALID_DIMENSIONS`).
    InvalidDimensions,
    /// Zero or out-of-range chunk dimensions (`ERROR_INVALID_CHUNK_DIMENSIONS`).
    InvalidChunkDimensions,
    /// Read offset lies outside the array bounds (`ERROR_INVALID_READ_OFFSET`).
    InvalidReadOffset,
    /// Read count is inverted or extends past the array bounds (`ERROR_INVALID_READ_COUNT`).
    InvalidReadCount,
}

impl fmt::Display for OmError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let msg = match self {
            Self::InvalidCompressionType => "Invalid compression type",
            Self::InvalidDataType => "Invalid data type",
            Self::OutOfBoundRead => "Corrupted data with potential out-of-bound read",
            Self::NotAnOmFile => "Not an OM file",
            Self::DeflatedSizeMismatch => "Corrupted data: Deflated size does not match",
            Self::InvalidDimensions => "Invalid dimensions",
            Self::InvalidChunkDimensions => "Invalid chunk dimensions",
            Self::InvalidReadOffset => "Invalid read offset dimensions",
            Self::InvalidReadCount => "Invalid read count dimensions",
        };
        f.write_str(msg)
    }
}

/// Variable data type (`OmDataType_t`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum OmDataType {
    /// Empty container node (e.g. file root).
    None = 0,
    /// Signed 8-bit scalar.
    Int8 = 1,
    /// Unsigned 8-bit scalar.
    Uint8 = 2,
    /// Signed 16-bit scalar.
    Int16 = 3,
    /// Unsigned 16-bit scalar.
    Uint16 = 4,
    /// Signed 32-bit scalar.
    Int32 = 5,
    /// Unsigned 32-bit scalar.
    Uint32 = 6,
    /// Signed 64-bit scalar.
    Int64 = 7,
    /// Unsigned 64-bit scalar.
    Uint64 = 8,
    /// 32-bit float scalar.
    Float = 9,
    /// 64-bit float scalar.
    Double = 10,
    /// UTF-8 string scalar.
    String = 11,
    /// Signed 8-bit N-dimensional array.
    Int8Array = 12,
    /// Unsigned 8-bit N-dimensional array.
    Uint8Array = 13,
    /// Signed 16-bit N-dimensional array.
    Int16Array = 14,
    /// Unsigned 16-bit N-dimensional array.
    Uint16Array = 15,
    /// Signed 32-bit N-dimensional array.
    Int32Array = 16,
    /// Unsigned 32-bit N-dimensional array.
    Uint32Array = 17,
    /// Signed 64-bit N-dimensional array.
    Int64Array = 18,
    /// Unsigned 64-bit N-dimensional array.
    Uint64Array = 19,
    /// 32-bit float N-dimensional array.
    FloatArray = 20,
    /// 64-bit float N-dimensional array.
    DoubleArray = 21,
    /// String array (unimplemented in `.om` v3).
    StringArray = 22,
}

impl OmDataType {
    /// Convert a raw wire byte into [`OmDataType`].
    pub(crate) fn from_u8(v: u8) -> Option<Self> {
        match v {
            0 => Some(Self::None),
            1 => Some(Self::Int8),
            2 => Some(Self::Uint8),
            3 => Some(Self::Int16),
            4 => Some(Self::Uint16),
            5 => Some(Self::Int32),
            6 => Some(Self::Uint32),
            7 => Some(Self::Int64),
            8 => Some(Self::Uint64),
            9 => Some(Self::Float),
            10 => Some(Self::Double),
            11 => Some(Self::String),
            12 => Some(Self::Int8Array),
            13 => Some(Self::Uint8Array),
            14 => Some(Self::Int16Array),
            15 => Some(Self::Uint16Array),
            16 => Some(Self::Int32Array),
            17 => Some(Self::Uint32Array),
            18 => Some(Self::Int64Array),
            19 => Some(Self::Uint64Array),
            20 => Some(Self::FloatArray),
            21 => Some(Self::DoubleArray),
            22 => Some(Self::StringArray),
            _ => None,
        }
    }

    /// Bytes per decoded element for numeric array types (`om_get_bytes_per_element`).
    pub(crate) fn array_element_bytes(self) -> Option<usize> {
        match self {
            Self::Int8Array | Self::Uint8Array => Some(1),
            Self::Int16Array | Self::Uint16Array => Some(2),
            Self::Int32Array | Self::Uint32Array | Self::FloatArray => Some(4),
            Self::Int64Array | Self::Uint64Array | Self::DoubleArray => Some(8),
            _ => None,
        }
    }
}

/// Chunk compression codec (`OmCompression_t`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum OmCompression {
    /// Lossy 16-bit scaled integer + 2D delta + TurboPFor (`COMPRESSION_PFOR_DELTA2D_INT16`).
    PforDelta2dInt16 = 0,
    /// Lossless 2D XOR + TurboFloat XOR (`COMPRESSION_FPX_XOR2D`).
    FpxXor2d = 1,
    /// 2D delta + TurboPFor across integer and scaled float/double arrays (`COMPRESSION_PFOR_DELTA2D`).
    PforDelta2d = 2,
    /// Logarithmic `log10(1+x)` 16-bit scaled integer + 2D delta + TurboPFor.
    PforDelta2dInt16Logarithmic = 3,
    /// Uncompressed sentinel (rejected by `.om` v3 array decoders).
    None = 4,
}

impl OmCompression {
    /// Convert a raw wire byte into [`OmCompression`].
    pub(crate) fn from_u8(v: u8) -> Option<Self> {
        match v {
            0 => Some(Self::PforDelta2dInt16),
            1 => Some(Self::FpxXor2d),
            2 => Some(Self::PforDelta2d),
            3 => Some(Self::PforDelta2dInt16Logarithmic),
            4 => Some(Self::None),
            _ => None,
        }
    }

    /// Bytes per compressed-domain element (`om_get_bytes_per_element_compressed`).
    pub(crate) fn compressed_element_bytes(self, dt: OmDataType) -> Result<usize, OmError> {
        match self {
            Self::PforDelta2dInt16 | Self::PforDelta2dInt16Logarithmic => {
                if dt != OmDataType::FloatArray {
                    return Err(OmError::InvalidDataType);
                }
                Ok(2)
            }
            Self::FpxXor2d => match dt {
                OmDataType::FloatArray => Ok(4),
                OmDataType::DoubleArray => Ok(8),
                _ => Err(OmError::InvalidDataType),
            },
            Self::PforDelta2d => dt.array_element_bytes().ok_or(OmError::InvalidDataType),
            Self::None => Err(OmError::InvalidCompressionType),
        }
    }
}

/// Decoded scalar variable value.
#[derive(Debug, Clone, PartialEq)]
#[allow(dead_code)]
pub enum OmScalar {
    /// `DATA_TYPE_NONE`.
    None,
    /// `DATA_TYPE_INT8`.
    Int8(i8),
    /// `DATA_TYPE_UINT8`.
    Uint8(u8),
    /// `DATA_TYPE_INT16`.
    Int16(i16),
    /// `DATA_TYPE_UINT16`.
    Uint16(u16),
    /// `DATA_TYPE_INT32`.
    Int32(i32),
    /// `DATA_TYPE_UINT32`.
    Uint32(u32),
    /// `DATA_TYPE_INT64`.
    Int64(i64),
    /// `DATA_TYPE_UINT64`.
    Uint64(u64),
    /// `DATA_TYPE_FLOAT`.
    Float(f32),
    /// `DATA_TYPE_DOUBLE`.
    Double(f64),
    /// `DATA_TYPE_STRING`.
    String(String),
}

/// Upper bound on a single variable metadata block size (16 MiB).
const MAX_VARIABLE_SIZE: u64 = 16 * 1024 * 1024;

fn load_variable<B: OmBackend>(
    backend: &Arc<B>,
    offset: u64,
    size: u64,
) -> Result<OmVariable, String> {
    let file_size = backend.count() as u64;
    if size > MAX_VARIABLE_SIZE || offset.checked_add(size).is_none_or(|end| end > file_size) {
        return Err(OmError::OutOfBoundRead.to_string());
    }
    let data = backend.get_bytes(offset, size)?;
    if data.len() as u64 != size {
        return Err(OmError::OutOfBoundRead.to_string());
    }
    OmVariable::parse(&data).map_err(|e| e.to_string())
}

/// A reader positioned at one variable in the `.om` hierarchy.
pub struct OmReader<B: OmBackend> {
    backend: Arc<B>,
    var: OmVariable,
}

impl<B: OmBackend> OmReader<B> {
    /// Open a `.om` file: read the 24-byte trailer to find the root variable (v3),
    /// falling back to the legacy 40-byte header-as-root layout (v1/v2).
    pub fn new(backend: Arc<B>) -> Result<Self, String> {
        let file_size = backend.count();

        if file_size >= TRAILER_SIZE {
            let trailer =
                backend.get_bytes((file_size - TRAILER_SIZE) as u64, TRAILER_SIZE as u64)?;
            if let Some((offset, size)) = read_trailer(&trailer) {
                let var = load_variable(&backend, offset, size)?;
                return Ok(Self { backend, var });
            }
        }

        if file_size < LEGACY_HEADER_SIZE {
            return Err("file too small".to_string());
        }
        let header = backend.get_bytes(0, LEGACY_HEADER_SIZE as u64)?;
        if header_type(&header) != HeaderType::Legacy {
            return Err("not an om file".to_string());
        }
        let var = OmVariable::parse(&header).map_err(|e| e.to_string())?;
        Ok(Self { backend, var })
    }

    /// Name of this variable (empty for root or legacy v1/v2 files).
    #[allow(dead_code)]
    pub fn name(&self) -> &str {
        &self.var.name
    }

    /// Number of direct child variables.
    #[allow(dead_code)]
    pub fn children_count(&self) -> usize {
        self.var.children.len()
    }

    /// Load the direct child at `index`.
    #[allow(dead_code)]
    pub fn get_child(&self, index: usize) -> Option<Self> {
        let c = *self.var.children.get(index)?;
        let var = load_variable(&self.backend, c.offset, c.size).ok()?;
        Some(Self { backend: self.backend.clone(), var })
    }

    /// Linear scan of direct children for one whose name matches exactly.
    pub fn get_child_by_name(&self, name: &str) -> Option<Self> {
        for &c in &self.var.children {
            if let Ok(var) = load_variable(&self.backend, c.offset, c.size) {
                if var.name == name {
                    return Some(Self { backend: self.backend.clone(), var });
                }
            }
        }
        None
    }

    /// Whether this variable is a numeric array (`INT8_ARRAY..=DOUBLE_ARRAY`).
    pub fn is_array(&self) -> bool {
        (12..=21).contains(&self.var.data_type_raw)
    }

    /// Parsed [`OmDataType`] if recognized.
    #[allow(dead_code)]
    pub fn data_type(&self) -> Option<OmDataType> {
        OmDataType::from_u8(self.var.data_type_raw)
    }

    /// Parsed [`OmCompression`] if recognized.
    #[allow(dead_code)]
    pub fn compression(&self) -> Option<OmCompression> {
        OmCompression::from_u8(self.var.compression_raw)
    }

    /// Array dimensions (empty slice for scalars).
    #[allow(dead_code)]
    pub fn dimensions(&self) -> &[u64] {
        self.var.array.as_ref().map_or(&[], |a| a.dimensions.as_slice())
    }

    /// Scalar value if this variable is a scalar.
    #[allow(dead_code)]
    pub fn read_scalar(&self) -> Option<&OmScalar> {
        self.var.scalar.as_ref()
    }

    /// Decode an N-dimensional sub-window into raw little-endian element bytes.
    pub fn read_raw_bytes(&self, ranges: &[Range<u64>]) -> Result<Vec<u8>, String> {
        if ranges.iter().any(|r| r.end < r.start) {
            return Err("invalid range: end < start".to_string());
        }
        let decoder = OmDecoder::init(&self.var, ranges).map_err(|e| e.to_string())?;
        decoder.decode_raw(self.backend.as_ref())
    }

    /// Read an N-dimensional `FloatArray` sub-window as row-major `f32`.
    pub fn read_f32(&self, ranges: &[Range<u64>]) -> Result<Vec<f32>, String> {
        if self.data_type() != Some(OmDataType::FloatArray) {
            return Err(OmError::InvalidDataType.to_string());
        }
        let raw = self.read_raw_bytes(ranges)?;
        let mut out = Vec::with_capacity(raw.len() / 4);
        for chunk in raw.chunks_exact(4) {
            let b: [u8; 4] = chunk.try_into().map_err(|_| OmError::OutOfBoundRead.to_string())?;
            out.push(f32::from_le_bytes(b));
        }
        Ok(out)
    }

    /// Read an N-dimensional `DoubleArray` sub-window as row-major `f64`.
    #[allow(dead_code)]
    pub fn read_f64(&self, ranges: &[Range<u64>]) -> Result<Vec<f64>, String> {
        if self.data_type() != Some(OmDataType::DoubleArray) {
            return Err(OmError::InvalidDataType.to_string());
        }
        let raw = self.read_raw_bytes(ranges)?;
        let mut out = Vec::with_capacity(raw.len() / 8);
        for chunk in raw.chunks_exact(8) {
            let b: [u8; 8] = chunk.try_into().map_err(|_| OmError::OutOfBoundRead.to_string())?;
            out.push(f64::from_le_bytes(b));
        }
        Ok(out)
    }
}
