//! Golden-fixture tests decoding genuine C-encoded `.om` binaries across every
//! codec, every numeric dtype, 128v SIMD hybrid-vbyte, multi-LUT chunks, 3D arrays,
//! and legacy v1/v2 layouts.

use crate::om::{OmCompression, OmDataType, OmReader};
use crate::om_golden_data::*;
use crate::om_tests::MemBackend;

fn decode_child(file: &[u8], name: &str, ranges: &[std::ops::Range<u64>]) -> Vec<u8> {
    let r = OmReader::new(MemBackend::new(file.to_vec())).expect("open golden");
    r.get_child_by_name(name).expect("find child").read_raw_bytes(ranges).expect("decode")
}

#[test]
fn golden_pfor_delta2d_int16_and_log() {
    assert_eq!(decode_child(GOLDEN_PFOR_INT16, "t", &[0..3, 0..4]), GOLDEN_PFOR_INT16_EXP);
    // Verify sub-window matches slice of expected 3x4 f32 grid (row 1..3, col 1..3).
    let sub = decode_child(GOLDEN_PFOR_INT16, "t", &[1..3, 1..3]);
    let exp_f32: Vec<u32> = GOLDEN_PFOR_INT16_EXP
        .chunks_exact(4)
        .map(|c| u32::from_le_bytes(c.try_into().unwrap()))
        .collect();
    let sub_u32: Vec<u32> =
        sub.chunks_exact(4).map(|c| u32::from_le_bytes(c.try_into().unwrap())).collect();
    assert_eq!(sub_u32, vec![exp_f32[5], exp_f32[6], exp_f32[9], exp_f32[10]]);

    assert_eq!(decode_child(GOLDEN_PFOR_INT16_LOG, "p", &[0..3, 0..4]), GOLDEN_PFOR_INT16_LOG_EXP);
}

#[test]
fn golden_fpx_xor2d_f32_and_f64() {
    assert_eq!(decode_child(GOLDEN_FPX32, "f", &[0..4, 0..5]), GOLDEN_FPX32_EXP);
    let r = OmReader::new(MemBackend::new(GOLDEN_FPX32.to_vec())).unwrap();
    let f = r.get_child_by_name("f").unwrap();
    assert_eq!(f.data_type(), Some(OmDataType::FloatArray));
    assert_eq!(f.compression(), Some(OmCompression::FpxXor2d));
    assert_eq!(f.dimensions(), &[4, 5]);
    let vals = f.read_f32(&[0..4, 0..5]).unwrap();
    assert_eq!(vals[0].to_bits(), 0.0f32.to_bits());
    assert_eq!(vals[1].to_bits(), (-0.0f32).to_bits());
    assert!(vals[2].is_nan());
    assert_eq!(vals[3], f32::INFINITY);
    assert_eq!(vals[4], f32::NEG_INFINITY);
    assert_eq!(vals[5], f32::MIN);
    assert_eq!(vals[6], f32::MAX);
    assert_eq!(vals[7].to_bits(), 1);

    assert_eq!(decode_child(GOLDEN_FPX64, "d", &[0..2, 0..3]), GOLDEN_FPX64_EXP);
    let rd = OmReader::new(MemBackend::new(GOLDEN_FPX64.to_vec())).unwrap();
    let d = rd.get_child_by_name("d").unwrap();
    let dvals = d.read_f64(&[0..2, 0..3]).unwrap();
    assert_eq!(dvals[0].to_bits(), 0.0f64.to_bits());
    assert_eq!(dvals[1].to_bits(), (-0.0f64).to_bits());
    assert!(dvals[2].is_nan());
    assert_eq!(dvals[3], f64::INFINITY);
    assert_eq!(dvals[4], -1e100);
    assert_eq!(dvals[5], std::f64::consts::PI);
    // Calling read_f32 on a DoubleArray must fail cleanly.
    assert!(d.read_f32(&[0..2, 0..3]).is_err());
}

#[test]
fn golden_pfor_delta2d_all_10_dtypes() {
    assert_eq!(decode_child(GOLDEN_PFOR_I8, "x", &[0..2, 0..3]), vec![0x80, 0xff, 0, 1, 42, 127]);
    let exp_i16: Vec<u8> =
        [-30000i16, -1, 0, 1, 500, 30000].iter().flat_map(|v| v.to_le_bytes()).collect();
    assert_eq!(decode_child(GOLDEN_PFOR_I16, "x", &[0..2, 0..3]), exp_i16);
    let exp_u16: Vec<u8> =
        [0u16, 100, 500, 1000, 50000, 65535].iter().flat_map(|v| v.to_le_bytes()).collect();
    assert_eq!(decode_child(GOLDEN_PFOR_U16, "x", &[0..2, 0..3]), exp_u16);
    let exp_i32: Vec<u8> =
        [i32::MIN, -1000, 0, 42, 100_000, i32::MAX].iter().flat_map(|v| v.to_le_bytes()).collect();
    assert_eq!(decode_child(GOLDEN_PFOR_I32, "x", &[0..2, 0..3]), exp_i32);
    let exp_i64: Vec<u8> = [i64::MIN, -9_000_000_000i64, 0, 7, 1i64 << 50, i64::MAX]
        .iter()
        .flat_map(|v| v.to_le_bytes())
        .collect();
    assert_eq!(decode_child(GOLDEN_PFOR_I64, "x", &[0..2, 0..3]), exp_i64);
    let exp_u64: Vec<u8> = [0u64, 128, 1 << 20, 1 << 40, 1 << 56, u64::MAX]
        .iter()
        .flat_map(|v| v.to_le_bytes())
        .collect();
    assert_eq!(decode_child(GOLDEN_PFOR_U64, "x", &[0..2, 0..3]), exp_u64);
    assert_eq!(decode_child(GOLDEN_PFOR_F32, "x", &[0..2, 0..3]), GOLDEN_PFOR_F32_EXP);
    assert_eq!(decode_child(GOLDEN_PFOR_F64, "x", &[0..2, 0..3]), GOLDEN_PFOR_F64_EXP);
}

#[test]
fn golden_simd_vbyte_multi_lut_3d_and_legacy() {
    // 128v32 SIMD hybrid-vbyte 0x40 + 1-elem tail
    let mut v32_in = [1u32; 128];
    v32_in[10] = 500;
    v32_in[50] = 20_000;
    let exp_v32: Vec<u8> = std::iter::once(0u32)
        .chain(v32_in.iter().copied())
        .scan(0u32, |acc, d| {
            *acc = acc.wrapping_add(d);
            Some(*acc)
        })
        .flat_map(|v| v.to_le_bytes())
        .collect();
    assert_eq!(decode_child(GOLDEN_PFOR_U32_VBYTE129, "vb", &[0..1, 0..129]), exp_v32);

    // 70-chunk u8 spanning 2 LUT chunks (>64 entries)
    let exp_u8: Vec<u8> = (0..140u8).collect();
    assert_eq!(decode_child(GOLDEN_MULTI_LUT_U8, "m", &[0..70, 0..2]), exp_u8);
    // Straddle LUT chunk boundary 63 -> 64
    assert_eq!(decode_child(GOLDEN_MULTI_LUT_U8, "m", &[62..67, 0..2]), exp_u8[124..134].to_vec());

    // 3D multi-chunk [3, 4, 5] chunks [2, 2, 3]
    let exp_3d: Vec<f32> = (0..60).map(|i| i as f32 * 0.5 - 10.0).collect();
    let r3 = OmReader::new(MemBackend::new(GOLDEN_3D_FPX32.to_vec())).unwrap();
    let x3 = r3.get_child_by_name("x").unwrap();
    assert_eq!(x3.read_f32(&[0..3, 0..4, 0..5]).unwrap(), exp_3d);
    let sub3 = x3.read_f32(&[1..3, 1..3, 2..5]).unwrap();
    let mut exp_sub3 = Vec::new();
    for d0 in 1..3 {
        for d1 in 1..3 {
            for d2 in 2..5 {
                exp_sub3.push(exp_3d[d0 * 20 + d1 * 5 + d2]);
            }
        }
    }
    assert_eq!(sub3, exp_sub3);

    // Legacy v1 and v2
    let rv1 = OmReader::new(MemBackend::new(GOLDEN_LEGACY_V1.to_vec())).unwrap();
    assert_eq!(rv1.read_raw_bytes(&[0..3, 0..4]).unwrap(), GOLDEN_LEGACY_V1_EXP);
    let rv2 = OmReader::new(MemBackend::new(GOLDEN_LEGACY_V2.to_vec())).unwrap();
    let v2_vals = rv2.read_f32(&[0..3, 0..4]).unwrap();
    assert_eq!(v2_vals[0], -12.5);
    assert!(v2_vals[2].is_nan());
    assert_eq!(v2_vals[11], 6.6);
}
