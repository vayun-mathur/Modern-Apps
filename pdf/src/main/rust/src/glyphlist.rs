//! Standard PDF text encodings and Adobe Glyph List (AGL) name resolution.
//!
//! Provides full `code -> Unicode` tables for MacRomanEncoding, the Symbol font
//! encoding and the ZapfDingbats encoding, plus [`agl`], a glyph-name -> Unicode
//! resolver covering the standard Latin/Symbol/Dingbats glyph names used in PDF
//! `/Encoding /Differences`. Includes full Adobe Symbol (≈230 entries) and
//! ZapfDingbats (≈220 entries) and expanded AGL with ligatures and extended
//! Latin, plus O(1) lookup via `OnceLock<HashMap>`.

use flate2::read::ZlibDecoder;
use std::collections::HashMap;
use std::io::Read;
use std::sync::OnceLock;

/// Minimal base64 decoder for embedded compressed font/CMap tables.
pub(crate) fn decode_base64(s: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(s.len() * 3 / 4);
    let mut buf = 0u32;
    let mut bits = 0u32;
    for b in s.bytes() {
        let v = match b {
            b'A'..=b'Z' => b - b'A',
            b'a'..=b'z' => b - b'a' + 26,
            b'0'..=b'9' => b - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            b'=' | b'\n' | b'\r' | b' ' | b'\t' => continue,
            _ => continue,
        };
        buf = (buf << 6) | v as u32;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((buf >> bits) as u8);
        }
    }
    out
}

pub(crate) fn inflate_zlib_b64(b64: &str) -> Vec<u8> {
    let comp = decode_base64(b64);
    let mut dec = ZlibDecoder::new(comp.as_slice());
    let mut out = Vec::new();
    let _ = dec.read_to_end(&mut out);
    out
}

struct FullGlyphTables {
    /// Standard AGL (name -> Unicode string, including single & multi-codepoint).
    agl: HashMap<String, String>,
    /// Reverse AGL (Unicode scalar -> canonical AGL name) for `recoverGlyphName`.
    uni_to_agl: HashMap<char, String>,
    /// Text-extraction overrides: AMS math + multi-codepoint sequences + StandardGlyphsUnicode PUA remaps.
    text_extra: HashMap<String, String>,
    /// ZapfDingbats `aNNN` -> Unicode string.
    dingbats: HashMap<String, String>,
    /// Non-embedded CIDFontType2 standard-font GID -> Unicode maps.
    std_gid: HashMap<u32, u32>,
    mac_ord_gid: HashMap<u32, u32>,
    treb_supp: HashMap<u32, u32>,
    arial_blk_supp: HashMap<u32, u32>,
    calibri_supp: HashMap<u32, u32>,
}

static FULL_TABLES: OnceLock<FullGlyphTables> = OnceLock::new();

fn read_u32_be(b: &[u8], pos: &mut usize) -> u32 {
    if *pos + 4 > b.len() {
        return 0;
    }
    let v = u32::from_be_bytes([b[*pos], b[*pos + 1], b[*pos + 2], b[*pos + 3]]);
    *pos += 4;
    v
}

fn read_u16_be(b: &[u8], pos: &mut usize) -> u16 {
    if *pos + 2 > b.len() {
        return 0;
    }
    let v = u16::from_be_bytes([b[*pos], b[*pos + 1]]);
    *pos += 2;
    v
}

fn read_str_map(b: &[u8], pos: &mut usize) -> HashMap<String, String> {
    let count = read_u32_be(b, pos) as usize;
    let mut m = HashMap::with_capacity(count);
    for _ in 0..count {
        if *pos >= b.len() {
            break;
        }
        let kl = b[*pos] as usize;
        *pos += 1;
        if *pos + kl > b.len() {
            break;
        }
        let k = String::from_utf8_lossy(&b[*pos..*pos + kl]).into_owned();
        *pos += kl;
        if *pos >= b.len() {
            break;
        }
        let vl = b[*pos] as usize;
        *pos += 1;
        if *pos + vl > b.len() {
            break;
        }
        let v = String::from_utf8_lossy(&b[*pos..*pos + vl]).into_owned();
        *pos += vl;
        m.insert(k, v);
    }
    m
}

fn read_gid_map(b: &[u8], pos: &mut usize) -> HashMap<u32, u32> {
    let count = read_u32_be(b, pos) as usize;
    let mut m = HashMap::with_capacity(count);
    for _ in 0..count {
        if *pos + 6 > b.len() {
            break;
        }
        let gid = read_u16_be(b, pos) as u32;
        let uni = read_u32_be(b, pos);
        m.insert(gid, uni);
    }
    m
}

fn full_tables() -> &'static FullGlyphTables {
    FULL_TABLES.get_or_init(|| {
        let raw = inflate_zlib_b64(FULL_GLYPHLIST_ZLIB_B64);
        let mut pos = 0usize;
        let mut agl = read_str_map(&raw, &mut pos);
        // Ensure all legacy AGL_LATIN entries are present.
        for &(name, cp) in AGL_LATIN {
            if let Some(ch) = char::from_u32(cp) {
                agl.entry(name.to_string()).or_insert_with(|| ch.to_string());
            }
        }
        let text_extra = read_str_map(&raw, &mut pos);
        let dingbats = read_str_map(&raw, &mut pos);
        let std_gid = read_gid_map(&raw, &mut pos);
        let mac_ord_gid = read_gid_map(&raw, &mut pos);
        let treb_supp = read_gid_map(&raw, &mut pos);
        let arial_blk_supp = read_gid_map(&raw, &mut pos);
        let calibri_supp = read_gid_map(&raw, &mut pos);
        let _sym_gid = read_gid_map(&raw, &mut pos);

        let mut uni_to_agl: HashMap<char, String> = HashMap::with_capacity(agl.len());
        // Deterministic ordering: shorter / lexicographically earlier name wins.
        let mut keys: Vec<&String> = agl.keys().collect();
        keys.sort_by(|a, b| a.len().cmp(&b.len()).then_with(|| a.cmp(b)));
        for k in keys {
            let v = &agl[k];
            let mut cs = v.chars();
            if let (Some(c), None) = (cs.next(), cs.next()) {
                uni_to_agl.entry(c).or_insert_with(|| k.clone());
            }
        }
        FullGlyphTables {
            agl,
            uni_to_agl,
            text_extra,
            dingbats,
            std_gid,
            mac_ord_gid,
            treb_supp,
            arial_blk_supp,
            calibri_supp,
        }
    })
}

fn build(pairs: &[(u32, u32)]) -> HashMap<u32, char> {
    let mut m = HashMap::new();
    for c in 0x20u32..0x7F {
        if let Some(ch) = char::from_u32(c) {
            m.insert(c, ch);
        }
    }
    for &(c, u) in pairs {
        if let Some(ch) = char::from_u32(u) {
            m.insert(c, ch);
        }
    }
    m
}

/// MacRomanEncoding as a full `code -> Unicode` map.
pub fn mac_roman() -> HashMap<u32, char> {
    build(MAC_ROMAN_HIGH)
}

/// MacExpertEncoding as a `code -> Unicode` map (remapping PUA smallcaps/oldstyle to standard Unicode).
pub fn mac_expert() -> HashMap<u32, char> {
    let mut m = HashMap::new();
    for &(code, name) in MAC_EXPERT_NAMES {
        if let Some(s) = agl_for_text(name, "") {
            if let Some(c) = s.chars().next() {
                m.insert(code as u32, c);
            }
        }
    }
    m
}

/// Symbol font encoding (Adobe Symbol) as `code -> Unicode`.
pub fn symbol() -> HashMap<u32, char> {
    SYMBOL.iter().filter_map(|&(c, u)| char::from_u32(u).map(|ch| (c, ch))).collect()
}

/// ZapfDingbats encoding as `code -> Unicode`.
pub fn zapf() -> HashMap<u32, char> {
    ZAPF.iter().filter_map(|&(c, u)| char::from_u32(u).map(|ch| (c, ch))).collect()
}

/// Resolve an Adobe glyph name to a single Unicode scalar (AGL) — O(1).
pub fn agl(name: &str) -> Option<char> {
    let t = full_tables();
    let lookup = |n: &str| -> Option<char> {
        let s = t.agl.get(n)?;
        let mut cs = s.chars();
        match (cs.next(), cs.next()) {
            (Some(c), None) => Some(c),
            _ => None,
        }
    };
    if let Some(c) = lookup(name) {
        return Some(c);
    }
    if let Some(dot) = name.find('.') {
        if let Some(c) = lookup(&name[..dot]) {
            return Some(c);
        }
    }
    None
}

/// Resolve a ZapfDingbats `aNNN` glyph name to a Unicode scalar.
pub fn dingbat_unicode(name: &str) -> Option<char> {
    full_tables().dingbats.get(name).and_then(|s| s.chars().next())
}

/// Resolve an Adobe / AMS / sequence / PUA-remapped glyph name to a Unicode string
/// for text extraction (`getGlyphsUnicodeForText` in pdf.js).
pub fn agl_for_text(name: &str, base_font: &str) -> Option<String> {
    let t = full_tables();
    let stripped_font = base_font.split('+').next_back().unwrap_or(base_font);
    let lower_font = stripped_font.to_ascii_lowercase();
    let base = name.split('.').next().unwrap_or(name);

    // Font-specific TeX / Dingbats overrides (unicode.js:187-203).
    if lower_font.contains("dingbats") {
        if let Some(s) = t.dingbats.get(name).or_else(|| t.dingbats.get(base)) {
            return Some(s.clone());
        }
    }
    if lower_font.starts_with("cmbsy")
        || lower_font.starts_with("cmsy")
        || lower_font.starts_with("lmmathsymbols")
        || lower_font == "pxsy"
        || lower_font == "txsy"
        || lower_font == "pxbsy"
        || lower_font == "txbsy"
    {
        match base {
            "diamond" => return Some("\u{2662}".to_string()),
            "heart" => return Some("\u{2661}".to_string()),
            _ => {}
        }
    } else if lower_font.starts_with("msam")
        || lower_font == "pxsya"
        || lower_font == "txsya"
        || lower_font == "pxbsya"
        || lower_font == "txbsya"
    {
        if base == "diamond" {
            return Some("\u{2662}".to_string());
        }
    } else if lower_font.starts_with("msbm") {
        match base {
            "kappa" => return Some("\u{03F0}".to_string()),
            "gimel" => return Some("\u{2137}".to_string()),
            _ => {}
        }
    }

    // Text-extraction overrides (StandardGlyphsUnicode PUA->standard + AMS + sequences).
    if let Some(s) = t.text_extra.get(name).or_else(|| t.text_extra.get(base)) {
        return Some(s.clone());
    }
    // Full AGL table.
    if let Some(s) = t.agl.get(name).or_else(|| t.agl.get(base)) {
        return Some(s.clone());
    }
    // Dingbats `aNNN` fallback even when font name doesn't say Dingbats.
    if let Some(s) = t.dingbats.get(name).or_else(|| t.dingbats.get(base)) {
        return Some(s.clone());
    }
    None
}

/// Recover a canonical AGL glyph name from a non-standard glyph name (e.g.
/// Scribus `uni00E9` -> `"eacute"`), matching pdf.js `recoverGlyphName`.
pub fn recover_standard_glyph_name(name: &str) -> Option<&'static str> {
    let t = full_tables();
    if let Some((k, _)) = t.agl.get_key_value(name) {
        return Some(k.as_str());
    }
    if let Some(c) = crate::fonts::encoding::glyph_to_char(name) {
        if let Some(k) = t.uni_to_agl.get(&c) {
            return Some(k.as_str());
        }
    }
    None
}

/// Map an AGL glyph name to its PDF MacRomanEncoding code (0..=255), for
/// non-symbolic TrueType fonts that carry only a `(1,0)` Macintosh cmap.
pub fn mac_roman_code_for_name(name: &str) -> Option<u32> {
    MAC_ROMAN_NAMES.iter().find(|(_, n)| *n == name).map(|(c, _)| *c as u32)
}

/// Build a fallback `CID/GID -> Unicode` map for non-embedded `CIDFontType2`
/// standard fonts using `Identity-H/V` without `/ToUnicode` (fonts.js:1413-1536).
pub fn standard_font_cid_to_unicode(
    base_font: &str,
    cid_to_gid: Option<&HashMap<u32, u16>>,
) -> Option<HashMap<u32, String>> {
    let stripped = base_font.split('+').next_back().unwrap_or(base_font);
    let lower = stripped.to_ascii_lowercase();
    let t = full_tables();

    let is_symbol = lower.contains("symbol")
        && !lower.contains("itcsymbol")
        && !lower.contains("segoeuisymbol");
    if is_symbol {
        // Windows Symbol font GID ordering (fonts.js:489-499).
        let sym_by_code: HashMap<u8, &str> = SYMBOL_NAMES.iter().copied().collect();
        let mut out = HashMap::new();
        let mut gid = 3u32;
        for (lo, hi) in [(0x20u8, 0x7Eu8), (0xA1u8, 0xFEu8)] {
            for code in lo..=hi {
                if let Some(&nm) = sym_by_code.get(&code) {
                    if let Some(s) = agl_for_text(nm, base_font) {
                        out.insert(gid, s);
                    }
                }
                gid += 1;
            }
        }
        return Some(out);
    }

    let is_trebuchet = lower.contains("trebuchet");
    let is_arial_black = lower.contains("arialblack") || lower.contains("arial-black");
    let is_calibri = lower.contains("calibri");
    let is_std_or_mapped = is_trebuchet
        || is_arial_black
        || is_calibri
        || lower.contains("arial")
        || lower.contains("helvetica")
        || lower.contains("times")
        || lower.contains("courier")
        || lower.contains("tahoma")
        || lower.contains("verdana")
        || lower.contains("cambria")
        || lower.contains("georgia")
        || lower.contains("centurygothic")
        || lower.contains("gillsans")
        || lower.contains("impact")
        || lower.contains("lucidaconsole");

    if !is_std_or_mapped {
        return None;
    }

    let mut gid_map: HashMap<u32, u32> = if is_trebuchet {
        let mut m = t.mac_ord_gid.clone();
        for (&k, &v) in &t.treb_supp {
            m.insert(k, v);
        }
        m
    } else {
        let mut m = t.std_gid.clone();
        if is_arial_black {
            for (&k, &v) in &t.arial_blk_supp {
                m.insert(k, v);
            }
        } else if is_calibri {
            for (&k, &v) in &t.calibri_supp {
                m.insert(k, v);
            }
        }
        m
    };

    if let Some(c2g) = cid_to_gid {
        let mut remapped = HashMap::with_capacity(c2g.len().max(gid_map.len()));
        for (&cid, &gid) in c2g {
            if let Some(&uni) = gid_map.get(&(gid as u32)) {
                remapped.insert(cid, uni);
            }
        }
        for (k, v) in gid_map {
            remapped.entry(k).or_insert(v);
        }
        gid_map = remapped;
    }

    let out: HashMap<u32, String> = gid_map
        .into_iter()
        .filter_map(|(cid, uni)| char::from_u32(uni).map(|c| (cid, c.to_string())))
        .collect();
    if out.is_empty() {
        None
    } else {
        Some(out)
    }
}

include!("glyphlist_part1.rs");
include!("glyphlist_part2.rs");
include!("glyphlist_part3.rs");
include!("glyphlist_part4.rs");
include!("glyphlist_part5.rs");
