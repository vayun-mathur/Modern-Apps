//! Fuzz harness & regression tests for the pure-Rust `.om` v1/v2/v3 decoder (`weather_om::om`).
//!
//! Exposes a libFuzzer/cargo-fuzz-ready entry point [`fuzz_one`] and runs a deterministic
//! pure-`std` mutation campaign controlled by `FUZZ_ITERS` (default: `3_000`).

use std::collections::VecDeque;
use std::ops::Range;
use std::slice;
use std::sync::Arc;
use weather_om::om::{OmBackend, OmCompression, OmDataType, OmReader};

const DEFAULT_FUZZ_ITERS: usize = 3_000;
const MAX_NODES_VISITED: usize = 16;
const MAX_TREE_DEPTH: usize = 4;
const MAX_MUTATED_LEN: usize = 4_096;

struct SliceBackend(Vec<u8>);

impl SliceBackend {
    fn new(data: &[u8]) -> Arc<Self> {
        Arc::new(Self(data.to_vec()))
    }
}

impl OmBackend for SliceBackend {
    fn count(&self) -> usize {
        self.0.len()
    }

    fn get_bytes(&self, offset: u64, count: u64) -> Result<Vec<u8>, String> {
        if count == 0 {
            return Ok(Vec::new());
        }
        let start = usize::try_from(offset).map_err(|_| "offset overflow".to_string())?;
        let len = usize::try_from(count).map_err(|_| "count overflow".to_string())?;
        let end = start.checked_add(len).ok_or_else(|| "range overflow".to_string())?;
        self.0.get(start..end).map(<[u8]>::to_vec).ok_or_else(|| "out of bounds".to_string())
    }
}

fn bounded_prefix_ranges(dims: &[u64], max_elems: u64) -> Vec<Range<u64>> {
    let mut rem = max_elems.max(1);
    let mut out = Vec::with_capacity(dims.len());
    for (idx, &d) in dims.iter().enumerate() {
        if d == 0 {
            out.push(0..0);
            continue;
        }
        let cap = match dims.len() - idx {
            1 => rem,
            2 => (rem as f64).sqrt().floor().max(1.0) as u64,
            _ => 4,
        };
        let span = d.min(cap.max(1)).min(rem).max(1);
        out.push(0..span);
        rem = (rem / span).max(1);
    }
    out
}

/// libFuzzer / cargo-fuzz-ready entry point for arbitrary `.om` bytes.
///
/// Must NEVER panic, OOM, stack-overflow, or hang on any input slice.
pub fn fuzz_one(data: &[u8]) {
    let Ok(root) = OmReader::new(SliceBackend::new(data)) else {
        return;
    };
    let mut queue = VecDeque::from([(root, 0usize)]);
    let mut visited = 0usize;

    while let Some((node, depth)) = queue.pop_front() {
        if visited >= MAX_NODES_VISITED {
            break;
        }
        visited += 1;

        let _ = (node.name(), node.is_array(), node.data_type(), node.compression());
        let _ = node.read_scalar();
        let child_count = node.children_count();
        if child_count <= 16 {
            let _ = node.get_child_by_name(node.name());
            let _ = node.get_child_by_name("__missing__");
        }

        let dims = node.dimensions();
        if !dims.is_empty() {
            let head = bounded_prefix_ranges(dims, 256);
            let _ = node.read_raw_bytes(&head);
            let _ = node.read_f32(&head);
            let _ = node.read_f64(&head);

            // Tail ranges exercise final chunks (`c0 = n_chunks - 1`) and `u64::MAX` edges.
            let spans = bounded_prefix_ranges(dims, 16);
            let tail: Vec<Range<u64>> = dims
                .iter()
                .zip(&spans)
                .map(|(&d, r)| d.saturating_sub(r.end - r.start)..d)
                .collect();
            let _ = node.read_raw_bytes(&tail);

            let mid: Vec<Range<u64>> = dims
                .iter()
                .map(|&d| {
                    let s = 1u64.min(d.saturating_sub(1));
                    s..s.saturating_add(2).min(d)
                })
                .collect();
            let _ = node.read_raw_bytes(&mid);

            if visited == 1 {
                let mut empty = head;
                if let Some(first) = empty.first_mut() {
                    *first = 0..0;
                }
                let _ = node.read_raw_bytes(&empty);
                let oob: Vec<Range<u64>> = dims.iter().map(|&d| 0..d.saturating_add(1)).collect();
                let _ = node.read_raw_bytes(&oob);
            }
        } else {
            let one = 0..1;
            let _ = node.read_raw_bytes(&[]);
            let _ = node.read_f32(slice::from_ref(&one));
            let _ = node.read_f64(slice::from_ref(&one));
        }

        if depth < MAX_TREE_DEPTH && child_count > 0 {
            let take = child_count.min(6);
            for idx in 0..take {
                if let Some(c) = node.get_child(idx) {
                    queue.push_back((c, depth + 1));
                }
            }
            if child_count > take {
                if let Some(last) = node.get_child(child_count - 1) {
                    queue.push_back((last, depth + 1));
                }
            }
        }
    }
}

// Compact `.om` builders & seed corpus

fn from_hex(hex: &str) -> Vec<u8> {
    let bytes: Vec<u8> = hex.bytes().filter(|b| !b.is_ascii_whitespace()).collect();
    bytes
        .chunks_exact(2)
        .map(|p| u8::from_str_radix(std::str::from_utf8(p).unwrap(), 16).unwrap())
        .collect()
}

fn encode_lut_chunk(offsets: &[u64]) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(&first) = offsets.first() else {
        return out;
    };
    if first < (1 << 7) {
        out.push(first as u8);
    } else if first < (1 << 14) {
        out.extend_from_slice(&((first as u16) | 0x8000).to_be_bytes());
    } else {
        out.push(0xff);
        out.extend_from_slice(&first.to_le_bytes());
    }
    if offsets.len() > 1 {
        out.push(63); // plain 64-bit bitpacking (`map_b(63) == 64`)
        for pair in offsets.windows(2) {
            out.extend_from_slice(&pair[1].wrapping_sub(pair[0]).to_le_bytes());
        }
    }
    out
}

fn build_v3(
    dt: u8,
    codec: u8,
    dims: &[u64],
    chunks: &[u64],
    payloads: &[&[u8]],
    lut_ov: Option<(u64, u64)>,
) -> Vec<u8> {
    let mut f = vec![b'O', b'M', 3];
    let mut offs = Vec::with_capacity(payloads.len() + 1);
    offs.push(f.len() as u64);
    for p in payloads {
        f.extend_from_slice(p);
        offs.push(f.len() as u64);
    }
    let (lut_off, lut_sz) = lut_ov.unwrap_or_else(|| {
        let mut lcs: Vec<Vec<u8>> = offs.chunks(64).map(encode_lut_chunk).collect();
        let w = lcs.iter().map(Vec::len).max().unwrap_or(1);
        let start = f.len() as u64;
        for lc in &mut lcs {
            lc.resize(w, 0);
            f.extend_from_slice(lc);
        }
        (start, f.len() as u64 - start)
    });

    let child_off = f.len() as u64;
    f.extend_from_slice(&[dt, codec, 1, 0, 0, 0, 0, 0]);
    for v in [lut_sz, lut_off, dims.len() as u64] {
        f.extend_from_slice(&v.to_le_bytes());
    }
    f.extend_from_slice(&10.0f32.to_le_bytes());
    f.extend_from_slice(&0.0f32.to_le_bytes());
    for &v in dims.iter().chain(chunks.iter()) {
        f.extend_from_slice(&v.to_le_bytes());
    }
    f.push(b'v');
    let child_sz = f.len() as u64 - child_off;

    let root_off = f.len() as u64;
    f.extend_from_slice(&[OmDataType::None as u8, OmCompression::None as u8, 0, 0, 1, 0, 0, 0]);
    f.extend_from_slice(&child_sz.to_le_bytes());
    f.extend_from_slice(&child_off.to_le_bytes());
    let root_sz = f.len() as u64 - root_off;

    f.extend_from_slice(&[b'O', b'M', 3, 0, 0, 0, 0, 0]);
    f.extend_from_slice(&root_off.to_le_bytes());
    f.extend_from_slice(&root_sz.to_le_bytes());
    f
}

fn v3_fpx(dims: &[u64], chunks: &[u64], payloads: &[&[u8]], lut: Option<(u64, u64)>) -> Vec<u8> {
    build_v3(
        OmDataType::FloatArray as u8,
        OmCompression::FpxXor2d as u8,
        dims,
        chunks,
        payloads,
        lut,
    )
}

fn build_legacy(ver: u8, codec: u8, d: [u64; 2], c: [u64; 2], lut: &[u64], body: &[u8]) -> Vec<u8> {
    let mut f = vec![b'O', b'M', ver, codec];
    f.extend_from_slice(&10.0f32.to_le_bytes());
    for v in [d[0], d[1], c[0], c[1]].iter().chain(lut.iter()) {
        f.extend_from_slice(&v.to_le_bytes());
    }
    f.extend_from_slice(body);
    f
}

fn build_v3_scalars_and_cycle() -> Vec<u8> {
    let mut f = vec![b'O', b'M', 3];
    let (mut offs, mut sizes) = (Vec::new(), Vec::new());
    let val_lens: [usize; 11] = [0, 1, 1, 2, 2, 4, 4, 8, 8, 4, 8];
    for (dt, &n) in val_lens.iter().enumerate() {
        let off = f.len() as u64;
        f.extend_from_slice(&[dt as u8, 4, 1, 0, 0, 0, 0, 0]);
        f.extend(std::iter::repeat_n(0x42u8, n));
        f.push(b'a' + dt as u8);
        offs.push(off);
        sizes.push(f.len() as u64 - off);
    }
    let off = f.len() as u64;
    f.extend_from_slice(&[11, 4, 1, 0, 0, 0, 0, 0]);
    f.extend_from_slice(&5u64.to_le_bytes());
    f.extend_from_slice(b"hellos");
    offs.push(off);
    sizes.push(f.len() as u64 - off);

    let root_off = f.len() as u64;
    let total = (offs.len() + 1) as u32;
    let root_sz = 8 + u64::from(total) * 16;
    f.extend_from_slice(&[0, 4, 0, 0]);
    f.extend_from_slice(&total.to_le_bytes());
    for &sz in sizes.iter().chain(slice::from_ref(&root_sz)) {
        f.extend_from_slice(&sz.to_le_bytes());
    }
    for &o in offs.iter().chain(slice::from_ref(&root_off)) {
        f.extend_from_slice(&o.to_le_bytes());
    }
    f.extend_from_slice(&[b'O', b'M', 3, 0, 0, 0, 0, 0]);
    f.extend_from_slice(&root_off.to_le_bytes());
    f.extend_from_slice(&root_sz.to_le_bytes());
    f
}

// Real C-encoded golden fixtures: v3 PforDelta2dInt16, v3 128v32 hybrid-vbyte, legacy v1, legacy v2.
const GOLDEN_HEX: &[&str] = &[
    "4f4d03c0bbfe0bfa20e2c500c0ff7f10a4ff5ff98ef8c059ffc516c06fffc516\
     0304a95514000100000000000400000000000000200000000000000002000000\
     00000000000020410000a0c10300000000000000040000000000000002000000\
     0000000002000000000000007400040000010000004900000000000000240000\
     00000000004f4d0300000000006d000000000000001800000000000000",
    "4f4d03004102fffffffffffffffffbefffffffffffffb149d75f0a3203c51911\
     0202000000000003000000000000001c00000000000000020000000000000000\
     00803f0000000001000000000000008100000000000000010000000000000081\
     00000000000000766200040000010000004a000000000000001f000000000000\
     004f4d03000000000069000000000000001800000000000000",
    "4f4d010000002041030000000000000004000000000000000200000000000000\
     0200000000000000080000000000000012000000000000001500000000000000\
     1800000000000000c083ff0afad07a31c0ff7f10cbfe5ff9fef621c51637c516",
    "4f4d02010000803f030000000000000004000000000000000200000000000000\
     020000000000000010000000000000001f000000000000002900000000000000\
     33000000000000000090100c33b333b383128312011f021a018c13069999cdcc\
     6cffe16b1f1f6c011f01656666c0feffdf011f81060000803133f3",
];

fn build_seed_corpus() -> Vec<Vec<u8>> {
    let mut seeds: Vec<Vec<u8>> = GOLDEN_HEX.iter().map(|h| from_hex(h)).collect();
    let c0: &[u8] = &[0x00, 0xc0];
    seeds.extend([vec![], vec![b'O', b'M', 3], vec![0u8; 23], vec![b'O', b'M', 1, 0]]);

    // All codecs (0=PforInt16, 1=FpxXor2d, 2=PforDelta2d, 3=PforInt16Log, 4=None) + all 10 dtypes
    for (dt, codec) in [(20, 0), (20, 3), (20, 1), (21, 1), (20, 4)] {
        seeds.push(build_v3(dt, codec, &[2, 3], &[2, 3], &[c0], None));
    }
    for dt in 12u8..=21 {
        seeds.push(build_v3(dt, 2, &[2, 3], &[2, 3], &[c0], None));
    }
    // 3D multi-chunk, >64-chunk multi-LUT, 128v bitmap/vbyte, scalars+cycle, boundary edges
    let (c8, c68) = (vec![c0; 8], vec![c0; 68]);
    let bm: &[u8] = &[0x00, 0x80, 0x04, 0xff, 0x00, 0x55, 0xaa, 0x41, 0x02, 0xff, 0x10, 0x20];
    seeds.push(v3_fpx(&[3, 3, 3], &[2, 2, 2], &c8, None));
    seeds.push(build_v3(13, 2, &[68, 2], &[1, 2], &c68, None));
    seeds.push(build_v3(14, 2, &[1, 130], &[1, 130], &[bm], None));
    seeds.push(build_v3_scalars_and_cycle());
    seeds.push(build_legacy(1, 0, [1 << 30, 1 << 30], [1 << 30, 1 << 30], &[2], c0));
    seeds.push(build_legacy(2, 3, [u64::MAX, 1], [(1 << 63) + 1, 1], &[2, 4], &[0, 0xc0, 0, 0xc0]));
    seeds.push(v3_fpx(&[u64::MAX, 1], &[(1 << 63) + 1, 1], &[c0, c0], None));
    seeds
}

// Deterministic pure-std PRNG & byte mutator

struct Rng(u64);

impl Rng {
    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }

    fn next_usize(&mut self, bound: usize) -> usize {
        (self.next_u64() as usize) % bound
    }
}

#[rustfmt::skip]
const BOUNDARIES: &[u64] = &[
    0, 1, 2, 3, 8, 24, 40, 63, 64, 128, 129, 255,
    0xffff_ffff, (1 << 63) - 1, (1 << 63) + 1, u64::MAX,
];

fn mutate(buf: &mut Vec<u8>, corpus: &[Vec<u8>], rng: &mut Rng) {
    for _ in 0..=rng.next_usize(6) {
        if buf.is_empty() {
            let n = 1 + rng.next_usize(64);
            buf.extend((0..n).map(|_| rng.next_u64() as u8));
            continue;
        }
        match rng.next_usize(7) {
            0 => {
                let i = rng.next_usize(buf.len());
                buf[i] ^= 1u8 << rng.next_usize(8);
            }
            1 => {
                let i = rng.next_usize(buf.len());
                buf[i] = rng.next_u64() as u8;
            }
            2 => {
                let val = BOUNDARIES[rng.next_usize(BOUNDARIES.len())];
                let w = [1usize, 2, 4, 8][rng.next_usize(4)].min(buf.len());
                let i = rng.next_usize(buf.len() - w + 1);
                buf[i..i + w].copy_from_slice(&val.to_le_bytes()[..w]);
            }
            3 => {
                let i = rng.next_usize(buf.len());
                let delta = (rng.next_usize(33) as i16 - 16) as i8;
                buf[i] = buf[i].wrapping_add_signed(delta);
            }
            4 => {
                let s = rng.next_usize(buf.len());
                let del = 1 + rng.next_usize((buf.len() - s).clamp(1, 64));
                buf.drain(s..(s + del).min(buf.len()));
            }
            5 if buf.len() < MAX_MUTATED_LEN => {
                let pos = rng.next_usize(buf.len() + 1);
                let n = (1 + rng.next_usize(32)).min(MAX_MUTATED_LEN - buf.len());
                let ins: Vec<u8> = (0..n).map(|_| rng.next_u64() as u8).collect();
                buf.splice(pos..pos, ins);
            }
            _ => {
                let other = &corpus[rng.next_usize(corpus.len())];
                if !other.is_empty() {
                    let ca = rng.next_usize(buf.len() + 1);
                    let cb = rng.next_usize(other.len());
                    buf.truncate(ca);
                    let take = (other.len() - cb).min(MAX_MUTATED_LEN.saturating_sub(buf.len()));
                    buf.extend_from_slice(&other[cb..cb + take]);
                }
            }
        }
    }
}

// Fuzz campaign & dedicated bug-fix regression tests

#[test]
fn fuzz_om_seed_corpus_and_mutations() {
    let corpus = build_seed_corpus();
    for seed in &corpus {
        fuzz_one(seed);
    }
    let iters: usize =
        std::env::var("FUZZ_ITERS").ok().and_then(|s| s.parse().ok()).unwrap_or(DEFAULT_FUZZ_ITERS);
    let mut rng = Rng(0x5eed_cafe_dead_beef);
    let mut work = Vec::with_capacity(512);
    for _ in 0..iters {
        let base = &corpus[rng.next_usize(corpus.len())];
        work.clear();
        work.extend_from_slice(base);
        mutate(&mut work, &corpus, &mut rng);
        fuzz_one(&work);
    }
}

#[test]
fn regression_legacy_huge_chunk_no_oom() {
    let data = build_legacy(1, 0, [1 << 30, 1 << 30], [1 << 30, 1 << 30], &[2], &[0, 0xc0]);
    let r = OmReader::new(SliceBackend::new(&data)).expect("legacy header parses");
    assert!(r.read_f32(&[0..1, 0..1]).is_err());
    fuzz_one(&data);
}

#[test]
fn regression_v3_huge_chunk_no_oom() {
    let data = v3_fpx(&[1 << 28, 1 << 28], &[1 << 28, 1 << 28], &[&[0, 0xc0]], None);
    let c = OmReader::new(SliceBackend::new(&data)).unwrap().get_child_by_name("v").unwrap();
    assert!(c.read_f32(&[0..1, 0..1]).is_err());
    fuzz_one(&data);
}

#[test]
fn regression_next_chunk_position_u64_overflow() {
    let dim1 = (1u64 << 63) - 1;
    let lut = Some((3, (u64::MAX - 1).div_ceil(64)));
    let data = v3_fpx(&[2, dim1], &[1, 1], &[&[0, 0xc0]], lut);
    let c = OmReader::new(SliceBackend::new(&data)).unwrap().get_child_by_name("v").unwrap();
    assert!(c.read_raw_bytes(&[1..2, (dim1 - 1)..dim1]).is_err());
    fuzz_one(&data);
}

#[test]
fn regression_chunk_g_end_u64_overflow() {
    let chunk = (1u64 << 63) + 1;
    let data = v3_fpx(&[u64::MAX, 1], &[chunk, 1], &[&[0, 0xc0], &[0, 0xc0]], None);
    let c = OmReader::new(SliceBackend::new(&data)).unwrap().get_child_by_name("v").unwrap();
    assert!(c.read_raw_bytes(&[chunk..(chunk + 1), 0..1]).is_err());
    fuzz_one(&data);
}

#[test]
fn regression_lut_offset_u64_overflow() {
    let data = v3_fpx(&[70, 1], &[1, 1], &[&[0, 0xc0]], Some((u64::MAX - 2, 4)));
    let c = OmReader::new(SliceBackend::new(&data)).unwrap().get_child_by_name("v").unwrap();
    assert!(c.read_raw_bytes(&[65..66, 0..1]).is_err());
    fuzz_one(&data);
}

#[test]
fn regression_huge_variable_size_and_rank_rejected() {
    let mut trailer = vec![b'O', b'M', 3, 0, 0, 0, 0, 0];
    trailer.extend_from_slice(&0u64.to_le_bytes());
    trailer.extend_from_slice(&u64::MAX.to_le_bytes());
    assert!(OmReader::new(SliceBackend::new(&trailer)).is_err());

    let dims = vec![1u64; 40];
    let data = build_v3(13, 2, &dims, &dims, &[&[0, 0xc0]], None);
    assert!(OmReader::new(SliceBackend::new(&data)).unwrap().get_child(0).is_none());
    fuzz_one(&data);
}

#[test]
fn regression_cyclic_children_tree_terminates() {
    fuzz_one(&build_v3_scalars_and_cycle());
}
