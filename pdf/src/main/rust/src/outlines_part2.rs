// TrueType/OpenType/CFF/Type1 format sniffing, `ttcf` face matching, OTTO CFF
// extraction, sfnt table repair, PDF §9.6.6.4 TrueType cmap resolution, and
// embedded advance-width recovery.

use std::sync::Mutex;

/// Detailed outline extraction result separating blank embedded glyphs from
/// missing/unparseable font programs (pdf.js canvas.js:3041).
#[derive(Clone)]
pub(crate) enum OutlineOutcome {
    /// Flattened contours in glyph-unit space plus the full 6-element FontMatrix
    /// mapping glyph space -> text space.
    Drawn { contours: Vec<Vec<(f64, f64)>>, font_matrix: [f64; 6] },
    /// Valid embedded font program, and this glyph has no contours (intentionally
    /// empty glyph, space, or `.notdef`/GID 0). Must NOT substitute a system font.
    BlankInFont,
    /// Font program missing or unparseable; caller may fall back to substitute font.
    Missing,
}

/// Detailed exact-Bezier `PathOp` outline result separating blank embedded glyphs
/// from missing/unparseable font programs.
#[derive(Clone)]
#[allow(dead_code)]
pub(crate) enum OutlineOpsOutcome {
    /// Exact Bezier `PathOp`s in glyph-unit space plus the full 6-element
    /// `FontMatrix` mapping glyph space -> text space.
    Drawn { ops: Vec<crate::model::PathOp>, font_matrix: [f64; 6] },
    /// Valid embedded font program, and this glyph has no contours.
    BlankInFont,
    /// Font program missing or unparseable; caller may fall back to substitute font.
    Missing,
}

/// Internal backing program behind `GlyphProgram::Cached`.
pub(crate) enum CachedKind {
    Sfnt {
        data: Vec<u8>,
        face_index: u32,
        upm: f64,
        is_symbolic: bool,
        has_encoding: bool,
        base_encoding: Option<String>,
    },
    Cff {
        data: Vec<u8>,
        upm: f64,
        cid_to_gid: Option<HashMap<u32, u16>>,
        matrices: crate::cff::CffMatrices,
    },
    Type1Lazy(crate::type1::LazyType1),
}

pub(crate) struct CachedGlyphProgram {
    pub(crate) kind: CachedKind,
    pub(crate) cache: Mutex<HashMap<u32, OutlineOutcome>>,
    pub(crate) ops_cache: Mutex<HashMap<u32, OutlineOpsOutcome>>,
    /// Pre-built TrueType bytecode hinting VM (`fpgm` + `prep` already executed)
    /// for tricky TrueType fonts; `None` for non-tricky / non-TrueType fonts.
    pub(crate) tricky_hinter: Option<skrifa::outline::HintingInstance>,
}

/// Extract a raw table slice `(offset, length)` from an sfnt table directory.
fn sfnt_find_table(data: &[u8], tag: &[u8; 4]) -> Option<(usize, usize)> {
    if data.len() < 12 {
        return None;
    }
    let num = u16::from_be_bytes([data[4], data[5]]) as usize;
    for i in 0..num {
        let rec = 12 + i * 16;
        if rec + 16 > data.len() {
            break;
        }
        if &data[rec..rec + 4] == tag {
            let off =
                u32::from_be_bytes([data[rec + 8], data[rec + 9], data[rec + 10], data[rec + 11]])
                    as usize;
            let len = u32::from_be_bytes([
                data[rec + 12],
                data[rec + 13],
                data[rec + 14],
                data[rec + 15],
            ]) as usize;
            if off < data.len() {
                return Some((off, len.min(data.len() - off)));
            }
        }
    }
    None
}

/// Extract the raw `CFF ` table from an `OTTO` OpenType wrapper when the outer
/// sfnt fails `ttf_parser::Face::parse` (pdf.js fonts.js:2983-2999).
fn extract_otto_cff(data: &[u8]) -> Option<Vec<u8>> {
    if data.len() < 12 || &data[0..4] != b"OTTO" {
        return None;
    }
    let (off, len) = sfnt_find_table(data, b"CFF ")?;
    if len < 4 {
        return None;
    }
    Some(data[off..off + len].to_vec())
}

/// Select the best face index inside a `ttcf` TrueType Collection by matching
/// the `name` table against `base_font` (falling back to face 0).
fn select_ttc_face_index(data: &[u8], base_font: &str) -> u32 {
    let count = ttf_parser::fonts_in_collection(data).unwrap_or(1);
    if count <= 1 || base_font.is_empty() {
        return 0;
    }
    let needle = base_font
        .split('+')
        .next_back()
        .unwrap_or(base_font)
        .to_ascii_lowercase()
        .replace([' ', '-', '_'], "");
    if needle.is_empty() {
        return 0;
    }
    for idx in 0..count.min(64) {
        if let Ok(face) = ttf_parser::Face::parse(data, idx) {
            for name_rec in face.names() {
                if let Some(s) = name_rec.to_string() {
                    let norm = s.to_ascii_lowercase().replace([' ', '-', '_'], "");
                    if !norm.is_empty()
                        && (norm == needle || norm.contains(&needle) || needle.contains(&norm))
                    {
                        return idx;
                    }
                }
            }
        }
    }
    0
}

/// Attempt lightweight repairs on a corrupt sfnt TrueType stream so `ttf-parser`
/// can parse it: clamp truncated table lengths, reconcile `head.indexToLocFormat`
/// against `loca` size and `maxp.numGlyphs`, and sanitize non-monotonic `loca`
/// offsets (pdf.js fonts.js:2344-2553).
pub(crate) fn repair_sfnt(data: &[u8]) -> Option<Vec<u8>> {
    if data.len() < 12 {
        return None;
    }
    let magic = &data[0..4];
    if magic != [0x00, 0x01, 0x00, 0x00] && magic != b"true" && magic != b"OTTO" {
        return None;
    }
    let mut buf = data.to_vec();
    let num = u16::from_be_bytes([buf[4], buf[5]]) as usize;
    if 12 + num * 16 > buf.len() {
        return None;
    }

    // 1. Clamp any table length that runs past EOF.
    let mut head_loc = None;
    let mut maxp_loc = None;
    let mut loca_loc = None;
    let mut glyf_loc = None;
    for i in 0..num {
        let rec = 12 + i * 16;
        let tag = [buf[rec], buf[rec + 1], buf[rec + 2], buf[rec + 3]];
        let off =
            u32::from_be_bytes([buf[rec + 8], buf[rec + 9], buf[rec + 10], buf[rec + 11]]) as usize;
        let len = u32::from_be_bytes([buf[rec + 12], buf[rec + 13], buf[rec + 14], buf[rec + 15]])
            as usize;
        if off < buf.len() && off.saturating_add(len) > buf.len() {
            let clamped = (buf.len() - off) as u32;
            buf[rec + 12..rec + 16].copy_from_slice(&clamped.to_be_bytes());
        }
        let eff_len = if off < buf.len() { len.min(buf.len() - off) } else { 0 };
        match &tag {
            b"head" => head_loc = Some((off, eff_len)),
            b"maxp" => maxp_loc = Some((off, eff_len)),
            b"loca" => loca_loc = Some((off, eff_len, rec)),
            b"glyf" => glyf_loc = Some((off, eff_len)),
            _ => {}
        }
    }

    // 2. Reconcile maxp version/numGlyphs, head.indexToLocFormat, and loca offsets.
    if let (Some((ho, hl)), Some((mo, ml)), Some((lo, ll, _lrec)), Some((_, gl))) =
        (head_loc, maxp_loc, loca_loc, glyf_loc)
    {
        if hl >= 54 && ml >= 6 {
            // Fix maxp version if length is 6..31 but version claims 1.0
            if ml < 32 && &buf[mo..mo + 4] == [0x00, 0x01, 0x00, 0x00] {
                buf[mo..mo + 4].copy_from_slice(&[0x00, 0x00, 0x50, 0x00]);
            }
            let num_glyphs = u16::from_be_bytes([buf[mo + 4], buf[mo + 5]]) as usize;
            let expected_short = (num_glyphs + 1) * 2;
            let expected_long = (num_glyphs + 1) * 4;
            let fmt_off = ho + 50;
            let mut loc_fmt = i16::from_be_bytes([buf[fmt_off], buf[fmt_off + 1]]);
            if loc_fmt == 0 && ll >= expected_long && ll != expected_short {
                loc_fmt = 1;
                buf[fmt_off..fmt_off + 2].copy_from_slice(&1i16.to_be_bytes());
            } else if loc_fmt == 1 && ll < expected_long && ll >= expected_short {
                loc_fmt = 0;
                buf[fmt_off..fmt_off + 2].copy_from_slice(&0i16.to_be_bytes());
            }
            // Clamp & make loca offsets monotonic within glyf length.
            if loc_fmt == 0 && ll >= 2 {
                let entries = (ll / 2).min(num_glyphs + 1);
                let max_half = ((gl / 2).min(0xFFFF)) as u16;
                let mut prev = 0u16;
                for k in 0..entries {
                    let p = lo + k * 2;
                    let mut v = u16::from_be_bytes([buf[p], buf[p + 1]]).min(max_half);
                    if v < prev {
                        v = prev;
                    }
                    buf[p..p + 2].copy_from_slice(&v.to_be_bytes());
                    prev = v;
                }
            } else if loc_fmt == 1 && ll >= 4 {
                let entries = (ll / 4).min(num_glyphs + 1);
                let max_off = gl as u32;
                let mut prev = 0u32;
                for k in 0..entries {
                    let p = lo + k * 4;
                    let mut v = u32::from_be_bytes([buf[p], buf[p + 1], buf[p + 2], buf[p + 3]])
                        .min(max_off);
                    if v < prev {
                        v = prev;
                    }
                    buf[p..p + 4].copy_from_slice(&v.to_be_bytes());
                    prev = v;
                }
            }
        }
    }

    if ttf_parser::Face::parse(&buf, 0).is_ok() {
        Some(buf)
    } else {
        None
    }
}

/// Sniff embedded font bytes by magic header regardless of which `/FontFile*`
/// key carried them, returning a cached `GlyphProgram` with full metadata.
pub(crate) fn build_glyph_program_for_font(
    doc: &lopdf::Document,
    font: &lopdf::Dictionary,
    fd: Option<&lopdf::Dictionary>,
    base_font: &str,
    is_symbolic: bool,
    has_encoding: bool,
    base_encoding: Option<String>,
) -> Option<GlyphProgram> {
    let fd = fd?;
    // Check FontFile2, FontFile3, FontFile in preference order, sniffing magic
    // bytes so a mislabelled stream (e.g. CFF in FontFile2 or Type1 in FontFile3)
    // still loads cleanly.
    let candidates = [
        (b"FontFile2".as_slice(), font_file_stream(doc, fd, b"FontFile2")),
        (b"FontFile3".as_slice(), font_file_stream(doc, fd, b"FontFile3")),
        (b"FontFile".as_slice(), font_file_stream(doc, fd, b"FontFile")),
    ];
    for (key, maybe_data) in candidates {
        let Some(data) = maybe_data else { continue };
        if data.is_empty() {
            continue;
        }
        // 1. TrueType Collection (`ttcf`)
        if data.len() >= 4 && &data[0..4] == b"ttcf" {
            let face_index = select_ttc_face_index(&data, base_font);
            if let Ok(face) = ttf_parser::Face::parse(&data, face_index) {
                let upm = (face.units_per_em() as f64).max(1.0);
                let tricky_hinter = is_tricky_sfnt(&data, face_index, base_font)
                    .then(|| build_tricky_hinter(&data, face_index, upm))
                    .flatten();
                return Some(GlyphProgram::Cached(Box::new(CachedGlyphProgram {
                    kind: CachedKind::Sfnt {
                        data,
                        face_index,
                        upm,
                        is_symbolic,
                        has_encoding,
                        base_encoding,
                    },
                    cache: Mutex::new(HashMap::new()),
                    ops_cache: Mutex::new(HashMap::new()),
                    tricky_hinter,
                })));
            }
        }
        // 2. Sfnt (TrueType / OpenType)
        let looks_sfnt = data.len() >= 4
            && (data[0..4] == [0x00, 0x01, 0x00, 0x00]
                || &data[0..4] == b"true"
                || &data[0..4] == b"OTTO"
                || &data[0..4] == b"typ1");
        if looks_sfnt || key == b"FontFile2" {
            if let Ok(face) = ttf_parser::Face::parse(&data, 0) {
                let upm = (face.units_per_em() as f64).max(1.0);
                let tricky_hinter = is_tricky_sfnt(&data, 0, base_font)
                    .then(|| build_tricky_hinter(&data, 0, upm))
                    .flatten();
                return Some(GlyphProgram::Cached(Box::new(CachedGlyphProgram {
                    kind: CachedKind::Sfnt {
                        data,
                        face_index: 0,
                        upm,
                        is_symbolic,
                        has_encoding,
                        base_encoding,
                    },
                    cache: Mutex::new(HashMap::new()),
                    ops_cache: Mutex::new(HashMap::new()),
                    tricky_hinter,
                })));
            }
            // Corrupt OTTO wrapper -> fall back to raw `CFF ` table (fonts.js:2983-2999).
            if let Some(cff_bytes) = extract_otto_cff(&data) {
                if let Some(prog) = build_cached_cff(cff_bytes) {
                    return Some(prog);
                }
            }
            // Corrupt TrueType sfnt -> attempt table repair before giving up.
            if let Some(repaired) = repair_sfnt(&data) {
                if let Ok(face) = ttf_parser::Face::parse(&repaired, 0) {
                    let upm = (face.units_per_em() as f64).max(1.0);
                    let tricky_hinter = is_tricky_sfnt(&repaired, 0, base_font)
                        .then(|| build_tricky_hinter(&repaired, 0, upm))
                        .flatten();
                    return Some(GlyphProgram::Cached(Box::new(CachedGlyphProgram {
                        kind: CachedKind::Sfnt {
                            data: repaired,
                            face_index: 0,
                            upm,
                            is_symbolic,
                            has_encoding,
                            base_encoding,
                        },
                        cache: Mutex::new(HashMap::new()),
                        ops_cache: Mutex::new(HashMap::new()),
                        tricky_hinter,
                    })));
                }
            }
        }
        // 3. Bare CFF (`/Type1C`, `/CIDFontType0C`, or mislabelled stream)
        if data.len() >= 4 && data[0] == 1 && data[2] >= 4 {
            if let Some(prog) = build_cached_cff(data.clone()) {
                return Some(prog);
            }
        }
        // 4. Bare Type 1 (PFA, PFB with 0x80 headers, or CID-keyed `StartData`)
        let looks_t1 = (data.len() >= 2 && &data[0..2] == b"%!")
            || (data.len() >= 6 && data[0] == 0x80 && matches!(data[1], 1 | 2))
            || key == b"FontFile";
        if looks_t1 {
            if let Some(lazy) = crate::type1::parse_lazy(&data) {
                return Some(GlyphProgram::Cached(Box::new(CachedGlyphProgram {
                    kind: CachedKind::Type1Lazy(lazy),
                    cache: Mutex::new(HashMap::new()),
                    ops_cache: Mutex::new(HashMap::new()),
                    tricky_hinter: None,
                })));
            }
        }
        // Unparseable FontFile2 preserves the legacy `Sfnt { upm: 1000.0 }` sentinel.
        if key == b"FontFile2" {
            let _ = font;
            return Some(GlyphProgram::Sfnt { data, upm: 1000.0 });
        }
    }
    None
}

fn build_cached_cff(data: Vec<u8>) -> Option<GlyphProgram> {
    let table = ttf_parser::cff::Table::parse(&data)?;
    let matrices = crate::cff::font_matrices(&data).unwrap_or_else(|| {
        let tm = table.matrix();
        crate::cff::CffMatrices {
            top: [
                tm.sx as f64,
                tm.ky as f64,
                tm.kx as f64,
                tm.sy as f64,
                tm.tx as f64,
                tm.ty as f64,
            ],
            fd_matrices: Vec::new(),
            gid_to_fd: Vec::new(),
        }
    });
    let sx = matrices.top[0];
    let upm = if sx.abs() > 1e-9 { (1.0 / sx).abs() } else { 1000.0 };
    let cid_to_gid = crate::cff::cid_to_gid_map(&data);
    Some(GlyphProgram::Cached(Box::new(CachedGlyphProgram {
        kind: CachedKind::Cff { data, upm, cid_to_gid, matrices },
        cache: Mutex::new(HashMap::new()),
        ops_cache: Mutex::new(HashMap::new()),
        tricky_hinter: None,
    })))
}
