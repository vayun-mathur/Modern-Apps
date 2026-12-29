//! Tests for `om::OmReader` over synthetic in-memory `.om` files.
use crate::om::{OmBackend, OmCompression, OmDataType, OmReader, OmScalar};
use std::ops::Range;
use std::sync::Arc;

fn reader(data: Vec<u8>) -> OmReader<MemBackend> {
    OmReader::new(MemBackend::new(data)).expect("open synthetic om")
}
fn sample() -> Vec<u8> {
    build_om(&[
        array_var("temperature_2m", vec![1.0, 2.0, 3.0, 4.0, 5.0, 6.0], [2, 3]),
        array_var("wind_u_component_10m", vec![3.0, 0.0, 6.0, 0.0], [2, 2]),
        array_var("wind_v_component_10m", vec![4.0, 0.0, 8.0, 0.0], [2, 2]),
        TestVar { name: "scale", spec: VarSpec::ScalarF32(2.5) },
    ])
}

#[test]
fn open_and_find_children() {
    let r = reader(sample());
    assert!(r.get_child_by_name("temperature_2m").is_some());
    assert!(r.get_child_by_name("wind_u_component_10m").is_some());
    assert!(r.get_child_by_name("scale").is_some());
    assert!(r.get_child_by_name("missing").is_none());
    assert!(r.get_child_by_name("").is_none());
    assert!(r.get_child_by_name("temperature").is_none());
    assert!(r.get_child_by_name("temperature_2m ").is_none());
}
#[test]
fn is_array_distinguishes_array_and_scalar() {
    let r = reader(sample());
    assert!(r.get_child_by_name("temperature_2m").unwrap().is_array());
    let scale = r.get_child_by_name("scale").unwrap();
    assert!(!scale.is_array());
    assert_eq!(scale.read_scalar(), Some(&OmScalar::Float(2.5)));
    assert!(!r.is_array()); // root is a NONE scalar holding children
}
#[test]
fn read_f32_round_trip_full_and_subwindow() {
    let r = reader(sample());
    let t = r.get_child_by_name("temperature_2m").unwrap();
    let full = t.read_f32(&[0..2, 0..3]).unwrap();
    assert_eq!(full, vec![1.0, 2.0, 3.0, 4.0, 5.0, 6.0]);
    assert_eq!(t.read_f32(&[0..1, 1..3]).unwrap(), vec![2.0, 3.0]);
    assert_eq!(t.read_f32(&[1..2, 0..2]).unwrap(), vec![4.0, 5.0]);
    assert_eq!(t.read_f32(&[1..2, 2..3]).unwrap(), vec![6.0]);
    assert_eq!(t.read_f32(&[0..2, 0..1]).unwrap(), vec![1.0, 4.0]);
}
#[test]
fn read_f32_exact_values_other_var() {
    let r = reader(sample());
    let u = r.get_child_by_name("wind_u_component_10m").unwrap();
    assert_eq!(u.read_f32(&[0..2, 0..2]).unwrap(), vec![3.0, 0.0, 6.0, 0.0]);
}
#[allow(clippy::single_range_in_vec_init)]
#[test]
fn read_f32_on_scalar_is_err() {
    let r = reader(sample());
    let s = r.get_child_by_name("scale").unwrap();
    assert!(s.read_f32(&[0..1]).is_err());
}
#[allow(clippy::single_range_in_vec_init)]
#[test]
fn read_f32_out_of_bounds_is_err() {
    let r = reader(sample());
    let t = r.get_child_by_name("temperature_2m").unwrap();
    assert!(t.read_f32(&[0..3, 0..3]).is_err());
    assert!(t.read_f32(&[0..2, 0..4]).is_err());
    assert!(t.read_f32(&[2..3, 0..1]).is_err());
    assert!(t.read_f32(&[0..2]).is_err());
    assert!(t.read_f32(&[0..2, 0..3, 0..1]).is_err());
}
#[test]
fn read_f32_empty_range_yields_empty() {
    let r = reader(sample());
    let t = r.get_child_by_name("temperature_2m").unwrap();
    let out = t.read_f32(&[0..0, 0..3]);
    assert!(out.is_ok(), "{out:?}");
    assert_eq!(out.unwrap().len(), 0);
}
#[test]
fn open_empty_and_tiny_files_is_err() {
    assert!(OmReader::new(MemBackend::new(vec![])).is_err());
    assert!(OmReader::new(MemBackend::new(vec![0u8; 1])).is_err());
    assert!(OmReader::new(MemBackend::new(vec![0u8; 10])).is_err());
    assert!(OmReader::new(MemBackend::new(vec![0u8; 23])).is_err());
}
#[test]
fn open_garbage_is_err() {
    assert!(OmReader::new(MemBackend::new(vec![0xFFu8; 100])).is_err());
    assert!(OmReader::new(MemBackend::new(b"not an om file at all........".to_vec())).is_err());
    let mut g = vec![0u8; 200];
    g[0] = b'O';
    g[1] = b'M';
    g[2] = 3;
    assert!(OmReader::new(MemBackend::new(g)).is_err());
}
#[test]
fn open_truncated_synthetic_is_err() {
    let full = sample();
    for cut in [full.len() - 1, full.len() - 10, full.len() / 2, 30, 24] {
        assert!(OmReader::new(MemBackend::new(full[..cut].to_vec())).is_err(), "cut {cut} failed");
    }
}
#[test]
fn open_corrupt_trailer_points_elsewhere_is_err() {
    let mut f = sample();
    let n = f.len();
    f[n - 16..n - 8].copy_from_slice(&999_999u64.to_le_bytes());
    assert!(OmReader::new(MemBackend::new(f)).is_err());
}
#[test]
fn single_child_file_round_trip() {
    let data = build_om(&[array_var("x", vec![42.0], [1, 1])]);
    let r = reader(data);
    let x = r.get_child_by_name("x").unwrap();
    assert!(x.is_array());
    assert_eq!(x.read_f32(&[0..1, 0..1]).unwrap(), vec![42.0]);
}
#[test]
fn larger_grid_round_trip_with_negative_and_fractional() {
    let vals: Vec<f32> = (0..20).map(|i| i as f32 * 1.5 - 7.25).collect();
    let data = build_om(&[array_var("g", vals.clone(), [4, 5])]);
    let r = reader(data);
    let g = r.get_child_by_name("g").unwrap();
    assert_eq!(g.read_f32(&[0..4, 0..5]).unwrap(), vals);
    assert_eq!(g.read_f32(&[2..4, 3..5]).unwrap(), vec![vals[13], vals[14], vals[18], vals[19]]);
}
#[test]
fn nan_values_round_trip() {
    let data = build_om(&[array_var("n", vec![1.0, f32::NAN, 3.0, 4.0], [2, 2])]);
    let r = reader(data);
    let out = r.get_child_by_name("n").unwrap().read_f32(&[0..2, 0..2]).unwrap();
    assert_eq!(out[0], 1.0);
    assert!(out[1].is_nan());
    assert_eq!(out[2..], [3.0, 4.0]);
}
#[allow(clippy::reversed_empty_ranges)]
#[test]
fn read_f32_inverted_range_is_err_not_panic() {
    let r = reader(sample());
    let t = r.get_child_by_name("temperature_2m").unwrap();
    assert!(t.read_f32(&[1..0, 0..3]).is_err());
    assert!(t.read_f32(&[0..2, 3..1]).is_err());
}
#[test]
fn mem_backend_bounds() {
    let b = MemBackend::new(vec![10, 20, 30]);
    assert_eq!(b.count(), 3);
    assert_eq!(b.get_bytes(1, 2).unwrap(), vec![20, 30]);
    assert_eq!(b.get_bytes(0, 0).unwrap(), Vec::<u8>::new());
    assert!(b.get_bytes(3, 1).is_err());
    assert!(b.get_bytes(2, 2).is_err());
    assert!(b.get_bytes(100, 1).is_err());
    let _: Arc<MemBackend> = b;
}
#[test]
fn legacy_v1_header_opens_as_root_array() {
    let mut f = vec![0u8; 100];
    f[0] = b'O';
    f[1] = b'M';
    f[2] = 1;
    f[3] = 0;
    f[4..8].copy_from_slice(&1.0f32.to_le_bytes());
    f[8..16].copy_from_slice(&2u64.to_le_bytes());
    f[16..24].copy_from_slice(&2u64.to_le_bytes());
    f[24..32].copy_from_slice(&2u64.to_le_bytes());
    f[32..40].copy_from_slice(&2u64.to_le_bytes());
    let r = OmReader::new(MemBackend::new(f)).expect("legacy open");
    assert!(r.is_array());
    assert!(r.get_child_by_name("anything").is_none());
}
#[test]
fn legacy_header_with_bad_dims_is_err() {
    let mut f = vec![0u8; 100];
    f[0] = b'O';
    f[1] = b'M';
    f[2] = 2;
    f[3] = 0;
    f[4..8].copy_from_slice(&1.0f32.to_le_bytes());
    assert!(OmReader::new(MemBackend::new(f)).is_err());
}
#[test]
fn file_between_trailer_and_header_size_is_too_small() {
    assert!(OmReader::new(MemBackend::new(vec![0u8; 30])).is_err());
    assert!(OmReader::new(MemBackend::new(vec![7u8; 64])).is_err());
}
#[test]
fn empty_named_child_is_findable_by_empty_name() {
    let data = build_om(&[array_var("", vec![5.0], [1, 1])]);
    let r = reader(data);
    let v = r.get_child_by_name("").expect("empty-named child");
    assert!(v.is_array());
    assert_eq!(v.read_f32(&[0..1, 0..1]).unwrap(), vec![5.0]);
}

#[allow(dead_code)]
fn _range(r: Range<u64>) -> Range<u64> {
    r
}

// ---- pure-Rust synthetic `.om` v3 builder (shared with lib_tests) ----

#[derive(Clone)]
pub struct MemBackend {
    pub data: Arc<Vec<u8>>,
}
impl MemBackend {
    pub fn new(data: Vec<u8>) -> Arc<Self> {
        Arc::new(Self { data: Arc::new(data) })
    }
}
impl OmBackend for MemBackend {
    fn count(&self) -> usize {
        self.data.len()
    }
    fn get_bytes(&self, offset: u64, count: u64) -> Result<Vec<u8>, String> {
        if count == 0 {
            return Ok(Vec::new());
        }
        let (o, c) = (offset as usize, count as usize);
        if o >= self.data.len() || o + c > self.data.len() {
            return Err("out of bounds".to_string());
        }
        Ok(self.data[o..o + c].to_vec())
    }
}

pub enum VarSpec {
    Array { values: Vec<f32>, dims: [u64; 2] },
    ScalarF32(f32),
}

pub struct TestVar {
    pub name: &'static str,
    pub spec: VarSpec,
}

/// Encode a 2D `f32` array into a single `COMPRESSION_FPX_XOR2D` chunk using pure Rust.
fn encode_fpx32_chunk(values: &[f32], dims: [u64; 2]) -> Vec<u8> {
    let (rows, cols) = (dims[0] as usize, dims[1] as usize);
    let mut words: Vec<u32> = values.iter().map(|v| v.to_bits()).collect();
    // Inverse of delta2d_decode_xor32: bottom-up row XOR.
    if rows > 1 {
        for d0 in (1..rows).rev() {
            for d1 in 0..cols {
                words[d0 * cols + d1] ^= words[(d0 - 1) * cols + d1];
            }
        }
    }
    // Encode with shift b=0 and plain 32-bit bitpacking (valid for both 128v32 and scalar tail).
    let mut out = Vec::new();
    let mut prev = 0u32;
    for block in words.chunks(128) {
        out.push(0u8); // leading-zero shift b = 0
        out.push(32u8); // TurboPFor header: plain bitpack width = 32 bits
        for &w in block {
            let xored = w ^ prev;
            prev = w;
            out.extend_from_slice(&xored.reverse_bits().to_le_bytes());
        }
    }
    out
}

/// Encode a 2-entry v3 LUT `[start, end]` using `p4ndenc64` wire format.
fn encode_lut_2(start: u64, end: u64) -> Vec<u8> {
    let mut out = Vec::new();
    // vbxput64(start)
    if start < (1 << 7) {
        out.push(start as u8);
    } else if start < (1 << 14) {
        out.extend_from_slice(&((start as u16) | 0x8000).to_be_bytes());
    } else if start < (1 << 21) {
        out.push(((start >> 16) as u8) | 0xc0);
        out.extend_from_slice(&(start as u16).to_le_bytes());
    } else {
        out.push(0xff);
        out.extend_from_slice(&start.to_le_bytes());
    }
    // Constant block of 1 delta = (end - start) stored as 64-bit value (header 0xc0 | 63).
    let delta = end - start;
    out.push(0xc0 | 63);
    out.extend_from_slice(&delta.to_le_bytes());
    out
}

/// Build a valid `.om` v3 file in pure Rust: header, per-array data+LUT, variable
/// metadata, root scalar (`DATA_TYPE_NONE`) with all vars as children, and 24-byte trailer.
pub fn build_om(vars: &[TestVar]) -> Vec<u8> {
    let mut file = vec![b'O', b'M', 3];
    let mut child_offsets = Vec::with_capacity(vars.len());
    let mut child_sizes = Vec::with_capacity(vars.len());

    for v in vars {
        match &v.spec {
            VarSpec::Array { values, dims } => {
                assert_eq!(values.len() as u64, dims[0] * dims[1]);
                let data_offset = file.len() as u64;
                let compressed = encode_fpx32_chunk(values, *dims);
                file.extend_from_slice(&compressed);
                let data_end = file.len() as u64;

                let lut_offset = file.len() as u64;
                let lut = encode_lut_2(data_offset, data_end);
                let lut_size = lut.len() as u64;
                file.extend_from_slice(&lut);

                let child_off = file.len() as u64;
                // OmVariableArrayV3_t (40 bytes) + dims (16) + chunks (16) + name
                file.push(OmDataType::FloatArray as u8);
                file.push(OmCompression::FpxXor2d as u8);
                file.extend_from_slice(&(v.name.len() as u16).to_le_bytes());
                file.extend_from_slice(&0u32.to_le_bytes()); // children_count
                file.extend_from_slice(&lut_size.to_le_bytes());
                file.extend_from_slice(&lut_offset.to_le_bytes());
                file.extend_from_slice(&2u64.to_le_bytes()); // dimension_count
                file.extend_from_slice(&1.0f32.to_le_bytes()); // scale_factor
                file.extend_from_slice(&0.0f32.to_le_bytes()); // add_offset
                file.extend_from_slice(&dims[0].to_le_bytes());
                file.extend_from_slice(&dims[1].to_le_bytes());
                file.extend_from_slice(&dims[0].to_le_bytes()); // chunks == dims
                file.extend_from_slice(&dims[1].to_le_bytes());
                file.extend_from_slice(v.name.as_bytes());

                child_offsets.push(child_off);
                child_sizes.push(file.len() as u64 - child_off);
            }
            VarSpec::ScalarF32(val) => {
                let child_off = file.len() as u64;
                file.push(OmDataType::Float as u8);
                file.push(OmCompression::None as u8);
                file.extend_from_slice(&(v.name.len() as u16).to_le_bytes());
                file.extend_from_slice(&0u32.to_le_bytes());
                file.extend_from_slice(&val.to_le_bytes());
                file.extend_from_slice(v.name.as_bytes());
                child_offsets.push(child_off);
                child_sizes.push(file.len() as u64 - child_off);
            }
        }
    }

    let root_offset = file.len() as u64;
    file.push(OmDataType::None as u8);
    file.push(OmCompression::None as u8);
    file.extend_from_slice(&0u16.to_le_bytes());
    file.extend_from_slice(&(vars.len() as u32).to_le_bytes());
    for &sz in &child_sizes {
        file.extend_from_slice(&sz.to_le_bytes());
    }
    for &off in &child_offsets {
        file.extend_from_slice(&off.to_le_bytes());
    }
    let root_size = file.len() as u64 - root_offset;

    // 24-byte v3 trailer
    file.extend_from_slice(&[b'O', b'M', 3, 0, 0, 0, 0, 0]);
    file.extend_from_slice(&root_offset.to_le_bytes());
    file.extend_from_slice(&root_size.to_le_bytes());
    file
}

pub fn array_var(name: &'static str, values: Vec<f32>, dims: [u64; 2]) -> TestVar {
    TestVar { name, spec: VarSpec::Array { values, dims } }
}
