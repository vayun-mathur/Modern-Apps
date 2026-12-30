//! Internal fuzz harness for `pdf_render`'s full PDF & JPEG2000 pipeline.
//!
//! Exercises `open_document` -> `page_count` -> `render_page` -> `close_document`,
//! `interpret_page`, `images::jp2` (`decode` / `decode_raw_with_opts` / `decode_with_opts`),
//! `jbig2::decode_jbig2`, JPEG bounded decoders, stream `filters`, and `xfa`.

use crate::*;
use std::io::Write;
use std::time::{Duration, Instant};

const DEFAULT_FUZZ_ITERS: usize = 1_500;
const MAX_INPUT_BYTES: usize = 64 * 1024;

fn fuzz_iters() -> usize {
    std::env::var("FUZZ_ITERS")
        .ok()
        .and_then(|s| s.parse::<usize>().ok())
        .filter(|&n| n > 0)
        .unwrap_or(DEFAULT_FUZZ_ITERS)
}

struct Rng(u64);

impl Rng {
    fn new(seed: u64) -> Self {
        Self(seed.max(1))
    }
    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }
    fn next_u8(&mut self) -> u8 {
        self.next_u64() as u8
    }
    fn below(&mut self, n: usize) -> usize {
        if n <= 1 {
            0
        } else {
            (self.next_u64() % n as u64) as usize
        }
    }
}

const TOKENS: &[&[u8]] = &[
    b"%PDF-1.7\n",
    b"/XRef",
    b"/ObjStm",
    b"/JPXDecode",
    b"/JBIG2Decode",
    b"/DCTDecode",
    b"/FlateDecode",
    b"/BrotliDecode",
    b"/Encrypt",
    b"/XFA",
    b"/SMaskInData 2",
    b"stream\n",
    b"\nendstream\n",
    b"endobj\n",
    b"\xFF\x4F\xFF\x51",
    b"\xFF\x52\x00\x0C",
    b"\xFF\x5C\x00\x04",
    b"\xFF\x90\x00\x0A",
    b"\xFF\x93",
    b"\xFF\xD9",
    b"\x00\x00\x00\x0CjP  \r\n\x87\n",
    b"jp2h",
    b"jp2c",
];

fn mutate(rng: &mut Rng, corpus: &[Vec<u8>]) -> Vec<u8> {
    let mut buf = corpus[rng.below(corpus.len())].clone();
    for _ in 0..(1 + rng.below(5)) {
        match rng.below(9) {
            0 if !buf.is_empty() => {
                let idx = rng.below(buf.len());
                buf[idx] ^= 1u8 << rng.below(8);
            }
            1 if !buf.is_empty() => {
                let idx = rng.below(buf.len());
                buf[idx] = rng.next_u8();
            }
            2 if buf.len() >= 2 => {
                const VALS: &[u32] = &[0, 1, 2, 0x7F, 0x80, 0xFF, 0x7FFF, 0xFFFF, 0xFFFF_FFFF];
                let v = VALS[rng.below(VALS.len())];
                let idx = rng.below(buf.len() - 1);
                if buf.len() - idx >= 4 && rng.below(2) == 0 {
                    buf[idx..idx + 4].copy_from_slice(&v.to_be_bytes());
                } else {
                    buf[idx..idx + 2].copy_from_slice(&(v as u16).to_be_bytes());
                }
            }
            3 if !buf.is_empty() => {
                let s = rng.below(buf.len());
                let d = 1 + rng.below((buf.len() - s).min(48));
                buf.drain(s..s + d);
            }
            4 if buf.len() < MAX_INPUT_BYTES => {
                let p = rng.below(buf.len() + 1);
                let len = 1 + rng.below(20);
                let ins: Vec<u8> = (0..len).map(|_| rng.next_u8()).collect();
                buf.splice(p..p, ins);
            }
            5 if buf.len() < MAX_INPUT_BYTES => {
                let tok = TOKENS[rng.below(TOKENS.len())];
                let p = rng.below(buf.len() + 1);
                buf.splice(p..p, tok.iter().copied());
            }
            6 if !buf.is_empty() => {
                let n = rng.below(buf.len());
                buf.truncate(n);
            }
            7 if corpus.len() > 1 => {
                let other = &corpus[rng.below(corpus.len())];
                if !other.is_empty() {
                    let c1 = rng.below(buf.len() + 1);
                    let c2 = rng.below(other.len());
                    buf.truncate(c1);
                    buf.extend_from_slice(&other[c2..]);
                }
            }
            _ => {
                let len = rng.below(96);
                buf = (0..len).map(|_| rng.next_u8()).collect();
            }
        }
        buf.truncate(MAX_INPUT_BYTES);
    }
    buf
}

/// Fuzz `pdf_render`'s internal JP2/J2K, JBIG2, and JPEG decode paths directly.
pub(crate) fn fuzz_one_jp2(data: &[u8]) {
    if data.len() > MAX_INPUT_BYTES {
        return;
    }
    let _ = images::jp2::decode(data);
    for smask in 0..=2u8 {
        for cs_hint in [
            None,
            Some(images::jp2::Interp::Gray),
            Some(images::jp2::Interp::Rgb),
            Some(images::jp2::Interp::Cmyk),
        ] {
            let opts = images::jp2::JpxOpts { smask_in_data: smask, cs_hint };
            let _ = images::jp2::decode_raw_with_opts(data, opts);
        }
    }
    let _ = images::jp2::decode_with_opts(
        data,
        images::jp2::JpxOpts { smask_in_data: 2, cs_hint: Some(images::jp2::Interp::Rgb) },
    );
    let _ = jbig2::decode_jbig2(data, None, 256, 256);
    let _ = decode_jpeg_raw_components(data, None);
    let _ = decode_jpeg_rgba_decoded(data, false);
    let _ = decode_jpeg_gray(data);
}

/// Fuzz `pdf_render`'s full PDF pipeline (`open_document` -> `page_count` -> `render_page` ->
/// `close_document`, `filters`, `xfa`, and `images::jp2`).
pub(crate) fn fuzz_one(data: &[u8]) {
    if data.len() > MAX_INPUT_BYTES {
        return;
    }
    let pw_state = pdf_password_state(data);

    // Registry open/render/close path (always close handle so the LRU stays clean).
    let h = open_document(data);
    if h != 0 {
        let n = page_count(h);
        for idx in 0..n.min(2) {
            if let Some(wire) = render_page(h, idx) {
                assert!(wire.len() >= 20, "wire buffer shorter than header");
            }
        }
        let _ = list_outline(h);
        let _ = list_form_fields(h, 0);
        close_document(h);
    } else if pw_state != 0 {
        let hp = open_document_pw(data, b"password");
        if hp != 0 {
            let _ = render_page(hp, 0);
            close_document(hp);
        }
    }

    // Direct filter decoders on small inputs.
    if data.len() <= 4096 {
        let _ = filters::decode_ascii_hex(data);
        let _ = filters::decode_ascii85(data);
        let _ = filters::decode_runlength(data);
        let _ = filters::decode_flate(data);
        let _ = filters::decode_brotli(data);
    }

    // Direct JP2/JBIG2/JPEG entry points when input looks like a codestream or short probe.
    if data.len() <= 1024
        || data.starts_with(b"\xFF\x4F")
        || data.starts_with(b"\x00\x00\x00\x0C")
        || data.starts_with(b"\xFF\xD8")
    {
        fuzz_one_jp2(data);
    }
}

fn build_j2c(w: u32, h: u32, ncomp: u16, decomp: u8, tw: u32, th: u32) -> Vec<u8> {
    let mut out = vec![0xFF, 0x4F, 0xFF, 0x51];
    out.extend_from_slice(&(38u16 + 3 * ncomp).to_be_bytes());
    out.extend_from_slice(&0u16.to_be_bytes());
    for v in [w, h, 0, 0, tw, th, 0, 0] {
        out.extend_from_slice(&v.to_be_bytes());
    }
    out.extend_from_slice(&ncomp.to_be_bytes());
    for _ in 0..ncomp {
        out.extend_from_slice(&[0x07, 0x01, 0x01]);
    }
    out.extend_from_slice(&[
        0xFF,
        0x52,
        0x00,
        0x0C,
        0x00,
        0x00,
        0x00,
        0x01,
        u8::from(ncomp >= 3),
        decomp,
        0x02,
        0x02,
        0x00,
        0x01,
    ]);
    let subbands = 1usize + 3 * decomp as usize;
    out.extend_from_slice(&[0xFF, 0x5C]);
    out.extend_from_slice(&((3 + subbands) as u16).to_be_bytes());
    out.push(0x40);
    for sb in 0..subbands {
        out.push(if sb == 0 { 0x40 } else { 0x48 });
    }
    out.extend_from_slice(&[
        0xFF, 0x90, 0x00, 0x0A, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0xFF, 0x93,
    ]);
    out.extend(std::iter::repeat_n(0x00u8, (decomp as usize + 1) * ncomp as usize));
    out.extend_from_slice(&[0xFF, 0xD9]);
    out
}

fn jp2_box(tag: &[u8; 4], body: &[u8]) -> Vec<u8> {
    let mut b = Vec::with_capacity(8 + body.len());
    b.extend_from_slice(&((8 + body.len()) as u32).to_be_bytes());
    b.extend_from_slice(tag);
    b.extend_from_slice(body);
    b
}

fn build_jp2(w: u32, h: u32, ncomp: u16, enum_cs: u32, cdef_alpha: bool) -> Vec<u8> {
    let mut out = b"\x00\x00\x00\x0CjP  \r\n\x87\n".to_vec();
    out.extend_from_slice(&jp2_box(b"ftyp", b"jp2 \x00\x00\x00\x00jp2 "));
    let mut ihdr = Vec::new();
    ihdr.extend_from_slice(&h.to_be_bytes());
    ihdr.extend_from_slice(&w.to_be_bytes());
    ihdr.extend_from_slice(&ncomp.to_be_bytes());
    ihdr.extend_from_slice(&[0x07, 0x07, 0x00, 0x00]);
    let mut colr = vec![0x01, 0x00, 0x00];
    colr.extend_from_slice(&enum_cs.to_be_bytes());
    let mut jp2h = jp2_box(b"ihdr", &ihdr);
    jp2h.extend_from_slice(&jp2_box(b"colr", &colr));
    if cdef_alpha && ncomp == 4 {
        let mut cdef = 4u16.to_be_bytes().to_vec();
        for (i, (t, a)) in [(0u16, 1u16), (0, 2), (0, 3), (1, 0)].into_iter().enumerate() {
            cdef.extend_from_slice(&(i as u16).to_be_bytes());
            cdef.extend_from_slice(&t.to_be_bytes());
            cdef.extend_from_slice(&a.to_be_bytes());
        }
        jp2h.extend_from_slice(&jp2_box(b"cdef", &cdef));
    }
    out.extend_from_slice(&jp2_box(b"jp2h", &jp2h));
    out.extend_from_slice(&jp2_box(b"jp2c", &build_j2c(w, h, ncomp, 1, w, h)));
    out
}

fn raw_pdf(objs: &[(u32, Vec<u8>)], trailer_extra: &str) -> Vec<u8> {
    let mut out = b"%PDF-1.7\n%\xE2\xE3\xCF\xD3\n".to_vec();
    let max_id = objs.iter().map(|(id, _)| *id as usize).max().unwrap_or(0);
    let mut offsets = vec![0usize; max_id + 1];
    for (id, body) in objs {
        offsets[*id as usize] = out.len();
        out.extend_from_slice(format!("{id} 0 obj\n").as_bytes());
        out.extend_from_slice(body);
        out.extend_from_slice(b"\nendobj\n");
    }
    let xref_pos = out.len();
    out.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", offsets.len()).as_bytes());
    for &off in offsets.iter().skip(1) {
        if off == 0 {
            out.extend_from_slice(b"0000000000 65535 f \n");
        } else {
            out.extend_from_slice(format!("{off:010} 00000 n \n").as_bytes());
        }
    }
    out.extend_from_slice(
        format!(
            "trailer\n<< /Size {} {trailer_extra} >>\nstartxref\n{xref_pos}\n%%EOF\n",
            offsets.len()
        )
        .as_bytes(),
    );
    out
}

fn raw_stream(dict: &str, body: &[u8]) -> Vec<u8> {
    let mut v = format!("{dict}\nstream\n").into_bytes();
    v.extend_from_slice(body);
    v.extend_from_slice(b"\nendstream");
    v
}

fn flate_bytes(data: &[u8]) -> Vec<u8> {
    let mut enc = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
    enc.write_all(data).unwrap();
    enc.finish().unwrap()
}

fn pdf_seeds() -> Vec<Vec<u8>> {
    let jp2 = build_jp2(4, 4, 4, 16, true);
    let flated = flate_bytes(b"q 100 0 0 100 10 10 cm /Im0 Do Q BT /F1 12 Tf 10 10 Td (Hi) Tj ET");
    let s1 = raw_pdf(
        &[
            (1, b"<< /Type /Catalog /Pages 2 0 R >>".to_vec()),
            (2, b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_vec()),
            (3, b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Resources << /Font << /F1 6 0 R >> /XObject << /Im0 5 0 R >> >> /Contents 4 0 R >>".to_vec()),
            (4, raw_stream(&format!("<< /Filter /FlateDecode /Length {} >>", flated.len()), &flated)),
            (5, raw_stream(&format!("<< /Type /XObject /Subtype /Image /Width 4 /Height 4 /BitsPerComponent 8 /ColorSpace /DeviceRGB /SMaskInData 2 /Filter /JPXDecode /Length {} >>", jp2.len()), &jp2)),
            (6, b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".to_vec()),
        ],
        "/Root 1 0 R",
    );
    let xdp = b"<xdp:xdp><template><subform name=\"f\" layout=\"tb\">\
                <pageSet><pageArea name=\"p\"><contentArea x=\"0.5in\" y=\"0.5in\" w=\"7.5in\" h=\"10in\"/></pageArea></pageSet>\
                <field name=\"n\" w=\"2in\" h=\"0.3in\"><ui><textEdit/></ui></field></subform></template>\
                <xfa:datasets><xfa:data><f><n>Test</n></f></xfa:data></xfa:datasets></xdp:xdp>";
    let s2 = raw_pdf(
        &[
            (1, b"<< /Type /Catalog /Pages 2 0 R /AcroForm << /XFA 5 0 R >> >>".to_vec()),
            (2, b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_vec()),
            (3, b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] >>".to_vec()),
            (5, raw_stream(&format!("<< /Length {} >>", xdp.len()), xdp)),
        ],
        "/Root 1 0 R",
    );
    let s3 = raw_pdf(
        &[
            (1, b"<< /Type /Catalog /Pages 2 0 R >>".to_vec()),
            (2, b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_vec()),
            (3, b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Contents 4 0 R >>".to_vec()),
            (4, raw_stream("<< /Length 28 >>", b"0 0 50 50 re f 10 10 20 20 S")),
            (5, b"<< /Filter /Standard /V 2 /R 3 /Length 128 /P -4 /O <00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF> /U <00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF> >>".to_vec()),
        ],
        "/Root 1 0 R /Encrypt 5 0 R /ID [<0123456789ABCDEF> <0123456789ABCDEF>]",
    );
    vec![s1, s2, s3]
}

fn jp2_seeds() -> Vec<Vec<u8>> {
    vec![
        build_j2c(2, 2, 1, 0, 2, 2),
        build_j2c(4, 4, 3, 1, 4, 4),
        build_jp2(4, 4, 3, 16, false),
        build_jp2(4, 4, 1, 17, false),
        build_jp2(4, 4, 4, 16, true),
        build_jp2(4, 4, 3, 18, false),
    ]
}

#[test]
fn fuzz_render_pdf_pipeline() {
    let seeds = pdf_seeds();
    for seed in &seeds {
        fuzz_one(seed);
    }
    let iters = fuzz_iters();
    let mut rng = Rng::new(0x7064_665F_F022_0101);
    let t0 = Instant::now();
    for i in 0..iters {
        let mutant = mutate(&mut rng, &seeds);
        let step_t0 = Instant::now();
        fuzz_one(&mutant);
        assert!(
            step_t0.elapsed() < Duration::from_secs(5),
            "fuzz_render pdf slow/hung on iter {i} ({} bytes)",
            mutant.len()
        );
    }
    eprintln!("[fuzz_render] pdf pipeline: {iters} iterations in {:?}", t0.elapsed());
}

#[test]
fn fuzz_render_jp2_pipeline() {
    let seeds = jp2_seeds();
    for (idx, seed) in seeds.iter().enumerate() {
        assert!(images::jp2::decode(seed).is_some(), "jp2 seed {idx} must decode via pdf_render");
    }
    let iters = fuzz_iters();
    let mut rng = Rng::new(0x6A70_325F_F022_0102);
    let t0 = Instant::now();
    for i in 0..iters {
        let mutant = mutate(&mut rng, &seeds);
        let step_t0 = Instant::now();
        fuzz_one_jp2(&mutant);
        assert!(
            step_t0.elapsed() < Duration::from_secs(5),
            "fuzz_render jp2 slow/hung on iter {i} ({} bytes)",
            mutant.len()
        );
    }
    eprintln!("[fuzz_render] jp2 pipeline: {iters} iterations in {:?}", t0.elapsed());
}

/// Regression: crafted 60-byte JP2/J2C codestreams declaring millions/billions of tiles
/// (e.g. `4096x4096` with `XTsiz=1, YTsiz=1` or huge `Xsiz - XTOsiz` on a 4x4 image) used to
/// make `hayro-jpeg2000` eagerly allocate `Vec<Tile>` and hang/OOM inside `jp2::decode`.
#[test]
fn fuzz_render_regression_jp2_tile_bomb_rejected_immediately() {
    // 1. 4096x4096 with 1x1 tiles = 16,777,216 tiles (within MAX_IMAGE_DIM and MAX_IMAGE_PIXELS).
    let bomb_grid = build_j2c(4096, 4096, 1, 0, 1, 1);
    let t0 = Instant::now();
    assert!(images::jp2::decode(&bomb_grid).is_none());
    assert!(t0.elapsed() < Duration::from_secs(1), "tile bomb must reject immediately");

    // 2. 4x4 image area with huge reference-grid offset: XOsiz=0x7FFF0000, Xsiz=0x7FFF0004, XTOsiz=0, XTsiz=1.
    let mut bomb_offset = build_j2c(4, 4, 1, 0, 1, 1);
    bomb_offset[8..12].copy_from_slice(&0x7FFF_0004u32.to_be_bytes());
    bomb_offset[16..20].copy_from_slice(&0x7FFF_0000u32.to_be_bytes());
    let t1 = Instant::now();
    assert!(images::jp2::decode(&bomb_offset).is_none());
    assert!(t1.elapsed() < Duration::from_secs(1), "offset tile bomb must reject immediately");
}

/// Regression: a 20000x20000 3-channel J2C with 0 DWT levels could not be reduced by
/// `target_resolution`, so `jp2::decode_raw_with_opts` used to call `hayro-jpeg2000::decode`
/// and allocate ~4.8 GB of `f32` channel buffers.
#[test]
fn fuzz_render_regression_jp2_zero_dwt_oversized_rejected_without_oom() {
    let bomb = build_j2c(20_000, 20_000, 3, 0, 20_000, 20_000);
    let t0 = Instant::now();
    assert!(images::jp2::decode(&bomb).is_none());
    assert!(t0.elapsed() < Duration::from_secs(1), "0-DWT oversized J2C must reject before decode");
}

/// Regression: a tiny JPEG whose SOF0 declares 65535x65535 RGB24 used to trigger a ~12.8 GB
/// allocation inside `jpeg_decoder::Decoder::decode()` before the dimension guard ran.
#[test]
fn fuzz_render_regression_jpeg_oversized_sof_rejected_before_decode() {
    let mut jpeg = vec![
        0xFF, 0xD8, // SOI
        0xFF, 0xC0, 0x00, 0x11, // SOF0, len=17
        0x08, // precision 8
        0xFF, 0xFF, // height = 65535
        0xFF, 0xFF, // width = 65535
        0x03, // 3 components
        0x01, 0x11, 0x00, 0x02, 0x11, 0x00, 0x03, 0x11, 0x00, 0xFF, 0xDA, 0x00, 0x0C, 0x03, 0x01,
        0x00, 0x02, 0x00, 0x03, 0x00, 0x00, 0x3F, 0x00, 0xFF, 0xD9, // EOI
    ];
    let t0 = Instant::now();
    assert!(decode_jpeg_raw_components(&jpeg, None).is_none());
    assert!(decode_jpeg_rgba_decoded(&jpeg, false).is_none());
    assert!(decode_jpeg_gray(&jpeg).is_none());
    // Also test a 20000x20000 non-scalable lossless (SOF3) header (> 4 * MAX_IMAGE_PIXELS).
    jpeg[3] = 0xC3;
    jpeg[7..9].copy_from_slice(&20_000u16.to_be_bytes());
    jpeg[9..11].copy_from_slice(&20_000u16.to_be_bytes());
    assert!(decode_jpeg_raw_components(&jpeg, None).is_none());
    assert!(t0.elapsed() < Duration::from_secs(1), "oversized JPEG SOF must reject at read_info");
}
