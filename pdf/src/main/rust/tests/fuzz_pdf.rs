//! PDF & JPEG2000 dependency fuzz harness (`pdf_render`).
//!
//! `pdf_render` declares `crate-type = ["cdylib"]` only, so this integration test directly fuzzes
//! its dependencies (`lopdf`, `hayro_jpeg2000`, `hayro_jbig2`, `flate2`, `jpeg_decoder`,
//! `brotli_decompressor`, `ttf_parser`, `skrifa`, `quick_xml`, `hayro`) without editing
//! `Cargo.toml`. Internal `pdf_render` pipeline fuzzing lives in `src/fuzz_render_tests.rs`.

mod fuzz_pdf_seeds;

use fuzz_pdf_seeds::{jp2_seeds, pdf_seeds};
use std::io::{Cursor, Read};
use std::time::{Duration, Instant};

const DEFAULT_FUZZ_ITERS: usize = 1_500;
const MAX_INPUT_BYTES: usize = 64 * 1024;
const MAX_DECOMPRESS_BYTES: u64 = 128 * 1024;
const MAX_FUZZ_DIM: u32 = 1024;
const MAX_FUZZ_PIXELS: u64 = 256 * 256;
const MAX_FUZZ_JP2_TILES: u64 = 1024;

fn fuzz_iters() -> usize {
    std::env::var("FUZZ_ITERS")
        .ok()
        .and_then(|s| s.parse().ok())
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
    b"stream\n",
    b"\nendstream\n",
    b"\xFF\x4F\xFF\x51",
    b"\xFF\x52\x00\x0C",
    b"\xFF\x5C\x00\x04",
    b"\xFF\x90\x00\x0A",
    b"\xFF\x93",
    b"\xFF\xD9",
    b"\x00\x00\x00\x0CjP  \r\n\x87\n",
    b"jp2h",
    b"colr",
    b"cdef",
    b"pclr",
    b"jp2c",
];

fn mutate_bytes(rng: &mut Rng, corpus: &[Vec<u8>]) -> Vec<u8> {
    let mut buf = corpus[rng.below(corpus.len())].clone();
    for _ in 0..(1 + rng.below(5)) {
        match rng.below(9) {
            0 if !buf.is_empty() => {
                let i = rng.below(buf.len());
                buf[i] ^= 1u8 << rng.below(8);
            }
            1 if !buf.is_empty() => {
                let i = rng.below(buf.len());
                buf[i] = rng.next_u8();
            }
            2 if buf.len() >= 2 => {
                const V: &[u32] = &[0, 1, 2, 0x7F, 0x80, 0xFF, 0x7FFF, 0xFFFF, 0xFFFF_FFFF];
                let (v, i) = (V[rng.below(V.len())], rng.below(buf.len() - 1));
                if buf.len() - i >= 4 && rng.below(2) == 0 {
                    buf[i..i + 4].copy_from_slice(&v.to_be_bytes());
                } else {
                    buf[i..i + 2].copy_from_slice(&(v as u16).to_be_bytes());
                }
            }
            3 if !buf.is_empty() => {
                let s = rng.below(buf.len());
                buf.drain(s..s + 1 + rng.below((buf.len() - s).min(64)));
            }
            4 if buf.len() < MAX_INPUT_BYTES => {
                let (p, n) = (rng.below(buf.len() + 1), 1 + rng.below(20));
                let ins: Vec<u8> = (0..n).map(|_| rng.next_u8()).collect();
                buf.splice(p..p, ins);
            }
            5 if buf.len() < MAX_INPUT_BYTES => {
                let (tok, p) = (TOKENS[rng.below(TOKENS.len())], rng.below(buf.len() + 1));
                if rng.below(2) == 0 && p + tok.len() <= buf.len() {
                    buf[p..p + tok.len()].copy_from_slice(tok);
                } else {
                    buf.splice(p..p, tok.iter().copied());
                }
            }
            6 if !buf.is_empty() => {
                let n = rng.below(buf.len());
                buf.truncate(n);
            }
            7 if corpus.len() > 1 => {
                let other = &corpus[rng.below(corpus.len())];
                if !other.is_empty() {
                    let (c1, c2) = (rng.below(buf.len() + 1), rng.below(other.len()));
                    buf.truncate(c1);
                    buf.extend_from_slice(&other[c2..]);
                }
            }
            _ => {
                let n = rng.below(96);
                buf = (0..n).map(|_| rng.next_u8()).collect();
            }
        }
        buf.truncate(MAX_INPUT_BYTES);
    }
    buf
}

fn j2c_siz_safe(cs: &[u8]) -> bool {
    if cs.len() < 42 || !cs.starts_with(b"\xFF\x4F\xFF\x51") {
        return false;
    }
    let r = |o: usize| u32::from_be_bytes([cs[o], cs[o + 1], cs[o + 2], cs[o + 3]]);
    let (xs, ys, xo, yo) = (r(8), r(12), r(16), r(20));
    let (xt, yt, xto, yto) = (r(24), r(28), r(32), r(36));
    if xt == 0 || yt == 0 || xs <= xo || ys <= yo || xs < xto || ys < yto {
        return false;
    }
    let (w, h) = ((xs - xo) as u64, (ys - yo) as u64);
    let tiles = ((xs - xto).div_ceil(xt) as u64).saturating_mul((ys - yto).div_ceil(yt) as u64);
    w <= MAX_FUZZ_DIM as u64
        && h <= MAX_FUZZ_DIM as u64
        && w.saturating_mul(h) <= MAX_FUZZ_PIXELS
        && tiles > 0
        && tiles <= MAX_FUZZ_JP2_TILES
}

fn all_embedded_j2c_safe(data: &[u8]) -> bool {
    !data.windows(4).enumerate().any(|(i, w)| w == b"\xFF\x4F\xFF\x51" && !j2c_siz_safe(&data[i..]))
}

fn raw_pdf_safe_for_lopdf(data: &[u8]) -> bool {
    let (mut depth, mut i) = (0u32, 0usize);
    while i < data.len() {
        match data[i] {
            b'<' if data.get(i + 1) == Some(&b'<') => {
                depth += 1;
                i += 2;
            }
            b'>' if data.get(i + 1) == Some(&b'>') => {
                depth = depth.saturating_sub(1);
                i += 2;
            }
            b'[' => {
                depth += 1;
                i += 1;
            }
            b']' => {
                depth = depth.saturating_sub(1);
                i += 1;
            }
            _ => i += 1,
        }
        if depth > 64 {
            return false;
        }
    }
    true
}

/// Fuzz JPEG2000 (`.j2c` codestream and `.jp2` container) decoding via `hayro-jpeg2000`.
pub fn fuzz_one_jp2(data: &[u8]) {
    if data.len() > MAX_INPUT_BYTES {
        return;
    }
    let safe = all_embedded_j2c_safe(data);
    let configs = [
        hayro_jpeg2000::DecodeSettings::default(),
        hayro_jpeg2000::DecodeSettings {
            resolve_palette_indices: false,
            strict: true,
            target_resolution: Some((64, 64)),
        },
    ];
    for settings in &configs {
        let Ok(image) = hayro_jpeg2000::Image::new(data, settings) else {
            continue;
        };
        let (w, h) = (image.width(), image.height());
        let _ = (image.color_space(), image.has_alpha(), image.original_bit_depth());
        let px = (w as u64).saturating_mul(h as u64);
        let ch = (image.color_space().num_channels() as u64 + u64::from(image.has_alpha())).max(1);
        if safe
            && w > 0
            && h > 0
            && w <= MAX_FUZZ_DIM
            && h <= MAX_FUZZ_DIM
            && px <= MAX_FUZZ_PIXELS
            && px.saturating_mul(ch) <= MAX_FUZZ_PIXELS * 4
        {
            let mut ctx = hayro_jpeg2000::DecoderContext::default();
            if let Ok(dec) = image.decode(&mut ctx) {
                if !dec.components().is_empty() {
                    let _ = dec.data_u8();
                }
            }
        }
    }
}

/// Fuzz PDF parsing, content streams, embedded codecs, fonts, XML, and `hayro`.
pub fn fuzz_one_pdf(data: &[u8]) {
    if data.len() > MAX_INPUT_BYTES {
        return;
    }
    if raw_pdf_safe_for_lopdf(data) {
        if let Ok(doc) = lopdf::Document::load_mem(data) {
            for (_, &pid) in doc.get_pages().iter().take(2) {
                let c = doc.get_page_content(pid);
                if c.len() <= MAX_INPUT_BYTES {
                    let _ = lopdf::content::Content::decode(&c);
                }
            }
        }
    }
    let _ = lopdf::content::Content::decode(data);

    let mut out = Vec::new();
    let _ = flate2::read::ZlibDecoder::new(data).take(MAX_DECOMPRESS_BYTES).read_to_end(&mut out);
    out.clear();
    let _ =
        flate2::read::DeflateDecoder::new(data).take(MAX_DECOMPRESS_BYTES).read_to_end(&mut out);
    out.clear();
    let _ = brotli_decompressor::Decompressor::new(data, 4096)
        .take(MAX_DECOMPRESS_BYTES)
        .read_to_end(&mut out);

    let mut dec = jpeg_decoder::Decoder::new(Cursor::new(data));
    if dec.read_info().is_ok() {
        if let Some(info) = dec.info() {
            let (w, h) = (info.width as u32, info.height as u32);
            if w > 0 && h > 0 && w <= MAX_FUZZ_DIM && h <= MAX_FUZZ_DIM {
                let _ = dec.decode();
            }
        }
    }

    if let Ok(img) =
        hayro_jbig2::Image::new(data).or_else(|_| hayro_jbig2::Image::new_embedded(data, None))
    {
        if img.width() > 0
            && img.height() > 0
            && img.width() <= MAX_FUZZ_DIM
            && img.height() <= MAX_FUZZ_DIM
        {
            struct Sink;
            impl hayro_jbig2::Decoder for Sink {
                fn push_pixel(&mut self, _: bool) {}
                fn push_pixel_chunk(&mut self, _: bool, _: u32) {}
                fn next_line(&mut self) {}
            }
            let _ = img.decode(&mut Sink);
        }
    }

    if let Ok(face) = ttf_parser::Face::parse(data, 0) {
        let _ = (face.number_of_glyphs(), face.glyph_index('A'));
    }
    if let Ok(font) = skrifa::FontRef::new(data) {
        let _ = skrifa::MetadataProvider::charmap(&font).map('A');
    }
    let mut xml = quick_xml::Reader::from_reader(data);
    let mut xbuf = Vec::new();
    for _ in 0..256 {
        xbuf.clear();
        if matches!(xml.read_event_into(&mut xbuf), Ok(quick_xml::events::Event::Eof) | Err(_)) {
            break;
        }
    }

    if data.starts_with(b"%PDF") && all_embedded_j2c_safe(data) {
        if let Ok(pdf) = hayro::hayro_syntax::Pdf::new(data.to_vec()) {
            if let Some(page) = pdf.pages().first() {
                let (w, h) = page.render_dimensions();
                if w.is_finite()
                    && h.is_finite()
                    && w > 0.0
                    && h > 0.0
                    && w <= 1024.0
                    && h <= 1024.0
                {
                    let _ = hayro::render(
                        page,
                        &hayro::RenderCache::new(),
                        &hayro::hayro_interpret::InterpreterSettings::default(),
                        &hayro::RenderSettings::default(),
                        &hayro::PixmapSettings {
                            x_scale: 0.25,
                            y_scale: 0.25,
                            bg_color: hayro::vello_cpu::color::palette::css::WHITE,
                        },
                    );
                }
            }
        }
    }
}

/// Unified libFuzzer/cargo-fuzz entry point exercising both PDF and JPEG2000 paths.
pub fn fuzz_one(data: &[u8]) {
    fuzz_one_pdf(data);
    fuzz_one_jp2(data);
}

fn run_fuzz(label: &str, seed: u64, corpus: &[Vec<u8>], iters: usize, f: fn(&[u8])) {
    let mut rng = Rng::new(seed);
    let t0 = Instant::now();
    for i in 0..iters {
        let m = mutate_bytes(&mut rng, corpus);
        let st = Instant::now();
        f(&m);
        assert!(st.elapsed() < Duration::from_secs(5), "{label} hung on iter {i}");
    }
    eprintln!("[fuzz_pdf] {label}: {iters} iterations in {:?}", t0.elapsed());
}

#[test]
fn fuzz_pdf_corpus_and_mutations() {
    let seeds = pdf_seeds();
    for s in &seeds {
        fuzz_one_pdf(s);
    }
    run_fuzz("pdf", 0x5044_465F_F022_0001, &seeds, fuzz_iters(), fuzz_one_pdf);
}

#[test]
fn fuzz_jp2_corpus_and_mutations() {
    let seeds = jp2_seeds();
    for (i, s) in seeds.iter().enumerate() {
        let img = hayro_jpeg2000::Image::new(s, &hayro_jpeg2000::DecodeSettings::default())
            .unwrap_or_else(|e| panic!("seed {i} Image::new: {e:?}"));
        let mut ctx = hayro_jpeg2000::DecoderContext::default();
        let dec = img.decode(&mut ctx).unwrap_or_else(|e| panic!("seed {i} decode: {e:?}"));
        assert!(!dec.components().is_empty(), "seed {i} empty components");
    }
    run_fuzz("jp2", 0x4A50_325F_F022_0002, &seeds, fuzz_iters(), fuzz_one_jp2);
}

#[test]
fn fuzz_combined_edge_cases_and_splices() {
    let mut mixed = pdf_seeds();
    mixed.extend(jp2_seeds());
    for edge in [
        &b""[..],
        b"%PDF-",
        b"\xFF\x4F\xFF\x51",
        b"\x00\x00\x00\x0CjP  \r\n\x87\n",
        &[0; 64],
        &[0xFF; 64],
    ] {
        fuzz_one(edge);
    }
    run_fuzz("combined", 0xC0BB_1ED0_F022_0003, &mixed, (fuzz_iters() / 3).max(250), fuzz_one);
}
