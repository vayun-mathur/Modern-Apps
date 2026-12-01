//! Minimal, bounds-checked CFF (Compact Font Format / Type1C, `/FontFile3`)
//! parser used only to recover a simple font's built-in `code -> Unicode` map.
//! Features:
//! - CFF2 detection (major=2) returns empty with graceful unsupported error.
//! - DICT real numbers (operator 30 nibble-encoded) correctly parsed.
//! - Custom Encoding with supplemental encoding (high-bit 0x80) support.
//! - Predefined StandardEncoding and ExpertEncoding tables (CFF spec Appendix).
//! - Charset bounds check: SID range (391 + custom strings) for name-keyed
//!   fonts, CID range for CID-keyed ones (their charset holds CIDs, not SIDs).
//! - Full 391 standard strings table.
//!
//! Note: glyph OUTLINES are not produced here. `outlines.rs` extracts CFF/Type2
//! outlines via `ttf_parser::cff`, which implements the full Type 2 charstring
//! spec.

use std::collections::HashMap;

pub(crate) fn builtin_encoding(data: &[u8]) -> HashMap<u32, char> {
    parse(data).unwrap_or_default()
}

fn u8a(d: &[u8], o: usize) -> Option<u8> {
    d.get(o).copied()
}
fn u16a(d: &[u8], o: usize) -> Option<u16> {
    Some(((*d.get(o)? as u16) << 8) | *d.get(o + 1)? as u16)
}
fn offat(d: &[u8], o: usize, size: u8) -> Option<usize> {
    let mut v = 0usize;
    for i in 0..size as usize {
        v = (v << 8) | *d.get(o + i)? as usize;
    }
    Some(v)
}

struct Index {
    entries: Vec<(usize, usize)>,
    end: usize,
}

fn read_index(d: &[u8], pos: usize) -> Option<Index> {
    let count = u16a(d, pos)? as usize;
    if count == 0 {
        return Some(Index { entries: Vec::new(), end: pos + 2 });
    }
    // `count` is a u16, so the offset array is at most 65536 entries (~1 MB of
    // `entries`); no further cap is needed and capping lower would reject the
    // large CID-keyed CJK fonts that legitimately carry more than 32767 glyphs.
    let off_size = u8a(d, pos + 2)?;
    if off_size == 0 || off_size > 4 {
        return None;
    }
    let off_array = pos + 3;
    // Size the allocations from what the file actually contains, not from the
    // declared count: `count` is attacker-controlled and would otherwise reserve
    // (count+1) offsets for a truncated INDEX. The offset array must be present.
    let off_bytes = (count + 1).checked_mul(off_size as usize)?;
    if off_array.checked_add(off_bytes)? > d.len() {
        return None;
    }
    let mut offs = Vec::with_capacity(count + 1);
    for i in 0..=count {
        offs.push(offat(d, off_array + i * off_size as usize, off_size)?);
    }
    let data_base = off_array + (count + 1) * off_size as usize - 1;
    let mut entries = Vec::with_capacity(count);
    for i in 0..count {
        let s = data_base + offs[i];
        let e = data_base + offs[i + 1];
        if e > d.len() || s > e {
            return None;
        }
        entries.push((s, e));
    }
    Some(Index { entries, end: data_base + offs[count] })
}

/// Parse CFF real number encoded after operator 30 (nibble encoding).
/// Returns (value, new_pos).
fn parse_cff_real(d: &[u8], mut pos: usize) -> (Option<f64>, usize) {
    let mut s = String::new();
    let mut done = false;
    while pos < d.len() && !done {
        let b = d[pos];
        let nibbles = [b >> 4, b & 0x0F];
        for &nib in &nibbles {
            match nib {
                0x0..=0x9 => s.push((b'0' + nib) as char),
                0xA => s.push('.'),
                0xB => s.push('E'),
                0xC => s.push_str("E-"),
                0xD => {} // reserved
                0xE => s.push('-'),
                0xF => {
                    done = true;
                    break;
                }
                _ => {}
            }
        }
        pos += 1;
    }
    if s.is_empty() {
        return (None, pos);
    }
    // Handle edge like "E-" alone or "." alone
    match s.parse::<f64>() {
        Ok(v) => (Some(v), pos),
        Err(_) => (None, pos),
    }
}

fn parse_dict(d: &[u8]) -> HashMap<u16, Vec<f64>> {
    let mut out = HashMap::new();
    let mut operands: Vec<f64> = Vec::new();
    let mut i = 0usize;
    while i < d.len() {
        let b0 = d[i];
        if b0 <= 21 {
            let op = if b0 == 12 {
                i += 1;
                if i >= d.len() {
                    break;
                }
                1200 + d[i] as u16
            } else {
                b0 as u16
            };
            out.insert(op, std::mem::take(&mut operands));
            i += 1;
        } else if b0 == 28 {
            if i + 2 >= d.len() {
                i += 1;
                continue;
            }
            let v = i16::from_be_bytes([d[i + 1], d[i + 2]]);
            operands.push(v as f64);
            i += 3;
        } else if b0 == 29 {
            if i + 4 >= d.len() {
                i += 1;
                continue;
            }
            let v = i32::from_be_bytes([d[i + 1], d[i + 2], d[i + 3], d[i + 4]]);
            operands.push(v as f64);
            i += 5;
        } else if b0 == 30 {
            let (val, new_pos) = parse_cff_real(d, i + 1);
            if let Some(v) = val {
                operands.push(v);
            } else {
                // fallback 0.0 but logically should push parsed or 0 if invalid
                operands.push(0.0);
            }
            i = new_pos;
        } else if (32..=246).contains(&b0) {
            operands.push(b0 as f64 - 139.0);
            i += 1;
        } else if (247..=250).contains(&b0) {
            if i + 1 >= d.len() {
                i += 1;
                continue;
            }
            let b1 = d[i + 1] as f64;
            operands.push((b0 as f64 - 247.0) * 256.0 + b1 + 108.0);
            i += 2;
        } else if (251..=254).contains(&b0) {
            if i + 1 >= d.len() {
                i += 1;
                continue;
            }
            let b1 = d[i + 1] as f64;
            operands.push(-(b0 as f64 - 251.0) * 256.0 - b1 - 108.0);
            i += 2;
        } else {
            // 255 not valid in DICT but skip, 0-31 handled, otherwise unknown
            i += 1;
        }
    }
    out
}

/// StandardEncoding names per PDF/PostScript spec (code -> glyph name)
const STANDARD_ENCODING_NAMES: [Option<&'static str>; 256] = [
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 0-7
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 8-15
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 16-23
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 24-31
    Some("space"),
    Some("exclam"),
    Some("quotedbl"),
    Some("numbersign"), // 32-35
    Some("dollar"),
    Some("percent"),
    Some("ampersand"),
    Some("quoteright"), // 36-39
    Some("parenleft"),
    Some("parenright"),
    Some("asterisk"),
    Some("plus"), // 40-43
    Some("comma"),
    Some("hyphen"),
    Some("period"),
    Some("slash"), //44-47
    Some("zero"),
    Some("one"),
    Some("two"),
    Some("three"), //48-51
    Some("four"),
    Some("five"),
    Some("six"),
    Some("seven"), //52-55
    Some("eight"),
    Some("nine"),
    Some("colon"),
    Some("semicolon"), //56-59
    Some("less"),
    Some("equal"),
    Some("greater"),
    Some("question"), //60-63
    Some("at"),
    Some("A"),
    Some("B"),
    Some("C"), //64-67
    Some("D"),
    Some("E"),
    Some("F"),
    Some("G"), //68-71
    Some("H"),
    Some("I"),
    Some("J"),
    Some("K"), //72-75
    Some("L"),
    Some("M"),
    Some("N"),
    Some("O"), //76-79
    Some("P"),
    Some("Q"),
    Some("R"),
    Some("S"), //80-83
    Some("T"),
    Some("U"),
    Some("V"),
    Some("W"), //84-87
    Some("X"),
    Some("Y"),
    Some("Z"),
    Some("bracketleft"), //88-91
    Some("backslash"),
    Some("bracketright"),
    Some("asciicircum"),
    Some("underscore"), //92-95
    Some("quoteleft"),
    Some("a"),
    Some("b"),
    Some("c"), //96-99
    Some("d"),
    Some("e"),
    Some("f"),
    Some("g"), //100-103
    Some("h"),
    Some("i"),
    Some("j"),
    Some("k"), //104-107
    Some("l"),
    Some("m"),
    Some("n"),
    Some("o"), //108-111
    Some("p"),
    Some("q"),
    Some("r"),
    Some("s"), //112-115
    Some("t"),
    Some("u"),
    Some("v"),
    Some("w"), //116-119
    Some("x"),
    Some("y"),
    Some("z"),
    Some("braceleft"), //120-123
    Some("bar"),
    Some("braceright"),
    Some("asciitilde"),
    None, //124-127
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //128-135
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //136-143
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //144-151
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //152-159
    None, //160
    Some("exclamdown"),
    Some("cent"),
    Some("sterling"),
    Some("fraction"), //161-164
    Some("yen"),
    Some("florin"),
    Some("section"),
    Some("currency"), //165-168
    Some("quotesingle"),
    Some("quotedblleft"),
    Some("guillemotleft"),
    Some("guilsinglleft"), //169-172
    Some("guilsinglright"),
    Some("fi"),
    Some("fl"),
    None, //173-176
    Some("endash"),
    Some("dagger"),
    Some("daggerdbl"),
    Some("periodcentered"), //177-180
    None,
    Some("paragraph"),
    Some("bullet"),
    Some("quotesinglbase"), //181-184
    Some("quotedblbase"),
    Some("quotedblright"),
    Some("guillemotright"),
    Some("ellipsis"), //185-188
    Some("perthousand"),
    None,
    Some("questiondown"), //189-191 (189 perthousand, 190 none, 191 questiondown)
    Some("grave"),
    Some("acute"),
    Some("circumflex"),
    Some("tilde"), //192-195
    Some("macron"),
    Some("breve"),
    Some("dotaccent"),
    Some("dieresis"), //196-199
    None,
    Some("ring"),
    Some("cedilla"),
    None, //200-203
    Some("hungarumlaut"),
    Some("ogonek"),
    Some("caron"),
    Some("emdash"), //204-207
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //208-215
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //216-223
    Some("AE"),
    Some("ordfeminine"),
    None,
    None,
    None,
    None,
    Some("Lslash"),
    Some("Oslash"), //224-231
    Some("OE"),
    Some("ordmasculine"),
    Some("ae"),
    None,
    None,
    None,
    Some("lslash"),
    Some("oslash"), //232-239
    Some("oe"),
    Some("germandbls"),
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //240-255 (remainder .notdef)
];

/// ExpertEncoding names (simplified but covering oldstyle and small caps per CFF spec)
const EXPERT_ENCODING_NAMES: [Option<&'static str>; 256] = {
    let mut a: [Option<&'static str>; 256] = [None; 256];
    // 32-127 populated below via const assignments in the original list
    a[32] = Some("space");
    a[33] = Some("exclamsmall");
    a[34] = Some("Hungarumlautsmall");
    a[36] = Some("dollaroldstyle");
    a[37] = Some("dollarsuperior");
    a[38] = Some("ampersandsmall");
    a[39] = Some("Acutesmall");
    a[40] = Some("parenleftsuperior");
    a[41] = Some("parenrightsuperior");
    a[42] = Some("twodotenleader");
    a[43] = Some("onedotenleader");
    a[44] = Some("comma");
    a[45] = Some("hyphen");
    a[46] = Some("period");
    a[47] = Some("slash");
    a[48] = Some("zerooldstyle");
    a[49] = Some("oneoldstyle");
    a[50] = Some("twooldstyle");
    a[51] = Some("threeoldstyle");
    a[52] = Some("fouroldstyle");
    a[53] = Some("fiveoldstyle");
    a[54] = Some("sixoldstyle");
    a[55] = Some("sevenoldstyle");
    a[56] = Some("eightoldstyle");
    a[57] = Some("nineoldstyle");
    a[58] = Some("commasuperior");
    a[59] = Some("threequartersemdash");
    a[60] = Some("periodsuperior");
    a[62] = Some("asuperior");
    a[63] = Some("bsuperior");
    a[64] = Some("centsuperior");
    a[65] = Some("dsuperior");
    a[66] = Some("esuperior");
    a[67] = Some("isuperior");
    a[68] = Some("lsuperior");
    a[69] = Some("msuperior");
    a[70] = Some("nsuperior");
    a[71] = Some("osuperior");
    a[72] = Some("rsuperior");
    a[73] = Some("ssuperior");
    a[74] = Some("tsuperior");
    a[75] = Some("ff");
    a[76] = Some("fi");
    a[77] = Some("fl");
    a[78] = Some("ffi");
    a[79] = Some("ffl");
    a[80] = Some("parenleftinferior");
    a[81] = Some("parenrightinferior");
    a[82] = Some("Circumflexsmall");
    a[83] = Some("hyphensuperior");
    a[84] = Some("Gravesmall");
    a[85] = Some("Asmall");
    a[86] = Some("Bsmall");
    a[87] = Some("Csmall");
    a[88] = Some("Dsmall");
    a[89] = Some("Esmall");
    a[90] = Some("Fsmall");
    a[91] = Some("Gsmall");
    a[92] = Some("Hsmall");
    a[93] = Some("Ismall");
    a[94] = Some("Jsmall");
    a[95] = Some("Ksmall");
    a[96] = Some("Lsmall");
    a[97] = Some("Msmall");
    a[98] = Some("Nsmall");
    a[99] = Some("Osmall");
    a[100] = Some("Psmall");
    a[101] = Some("Qsmall");
    a[102] = Some("Rsmall");
    a[103] = Some("Ssmall");
    a[104] = Some("Tsmall");
    a[105] = Some("Usmall");
    a[106] = Some("Vsmall");
    a[107] = Some("Wsmall");
    a[108] = Some("Xsmall");
    a[109] = Some("Ysmall");
    a[110] = Some("Zsmall");
    a[111] = Some("colonmonetary");
    a[112] = Some("onefitted");
    a[113] = Some("rupiah");
    a[114] = Some("Tildesmall");
    a[115] = Some("exclamdownsmall");
    a[116] = Some("centoldstyle");
    a[117] = Some("Lslashsmall");
    a[118] = Some("Scaronsmall");
    a[119] = Some("Zcaronsmall");
    a[120] = Some("Dieresissmall");
    a[121] = Some("Brevesmall");
    a[122] = Some("Caronsmall");
    a[123] = Some("Dotaccentsmall");
    a[124] = Some("Macronsmall");
    a[125] = Some("figuredash");
    a[126] = Some("hypheninferior");
    a[127] = Some("Ogoneksmall");
    a[128] = Some("Ringsmall");
    a[129] = Some("Cedillasmall");
    a
};

fn sid_for_name(name: &str) -> Option<usize> {
    STD_STRINGS.iter().position(|&n| n == name)
}

fn standard_encoding_map() -> HashMap<u8, usize> {
    let mut m = HashMap::new();
    for (code, opt_name) in STANDARD_ENCODING_NAMES.iter().enumerate() {
        if let Some(name) = opt_name {
            if let Some(sid) = sid_for_name(name) {
                m.insert(code as u8, sid);
            }
        }
    }
    m
}

fn expert_encoding_map() -> HashMap<u8, usize> {
    let mut m = HashMap::new();
    for (code, opt_name) in EXPERT_ENCODING_NAMES.iter().enumerate() {
        if let Some(name) = opt_name {
            if let Some(sid) = sid_for_name(name) {
                m.insert(code as u8, sid);
            }
        }
    }
    m
}

/// Custom encoding result: base code->GID and supplemental code->SID overrides
fn parse_custom_encoding(d: &[u8], off: usize) -> Option<(HashMap<u8, u16>, HashMap<u8, usize>)> {
    let fmt = u8a(d, off)?;
    let is_supplemental = (fmt & 0x80) != 0;
    let base_fmt = fmt & 0x7F;
    let mut base = HashMap::new();
    let mut pos = off + 1;
    if base_fmt == 0 {
        let ncodes = u8a(d, pos)? as usize;
        pos += 1;
        if pos + ncodes > d.len() {
            return None;
        }
        for i in 0..ncodes {
            let code = u8a(d, pos + i)?;
            base.insert(code, (i + 1) as u16);
        }
        pos += ncodes;
    } else if base_fmt == 1 {
        let nranges = u8a(d, pos)? as usize;
        pos += 1;
        let mut gid = 1u16;
        for _ in 0..nranges {
            if pos + 1 >= d.len() {
                return None;
            }
            let first = u8a(d, pos)?;
            let nleft = u8a(d, pos + 1)?;
            pos += 2;
            for k in 0..=nleft {
                base.insert(first.wrapping_add(k), gid);
                gid = gid.wrapping_add(1);
            }
        }
    } else {
        return None;
    }
    let mut supplements = HashMap::new();
    if is_supplemental {
        if pos >= d.len() {
            return Some((base, supplements));
        }
        let nsups = u8a(d, pos)? as usize;
        pos += 1;
        for _ in 0..nsups {
            if pos + 2 >= d.len() {
                break;
            }
            let code = u8a(d, pos)?;
            let sid = u16a(d, pos + 1)? as usize;
            pos += 3;
            supplements.insert(code, sid);
        }
    }
    Some((base, supplements))
}

/// For a CID-keyed CFF (Top DICT has ROS, op 1230), parse the charset — which for
/// a CIDFont maps GID -> CID — and invert it to CID -> GID so a CID can select the
/// right glyph outline. Returns `None` for non-CID CFF or on parse failure.
pub fn cid_to_gid_map(d: &[u8]) -> Option<HashMap<u32, u16>> {
    if u8a(d, 0)? != 1 {
        return None;
    }
    let hdr_size = u8a(d, 2)? as usize;
    if hdr_size < 4 || hdr_size > d.len() {
        return None;
    }
    let name_idx = read_index(d, hdr_size)?;
    let top_idx = read_index(d, name_idx.end)?;
    let string_idx = read_index(d, top_idx.end)?;
    let (ts, te) = *top_idx.entries.first()?;
    let top = parse_dict(d.get(ts..te)?);
    // Only CID-keyed fonts (ROS present) need CID->GID remapping.
    if !top.contains_key(&1230) {
        return None;
    }
    let cs_off = *top.get(&17)?.first()? as usize; // CharStrings INDEX offset (op 17)
    let nglyphs = read_index(d, cs_off)?.entries.len();
    if nglyphs == 0 || nglyphs > 65535 {
        return None;
    }
    let charset_off = top.get(&15).and_then(|v| v.first()).copied().unwrap_or(0.0) as usize;
    let mut map: HashMap<u32, u16> = HashMap::new();
    map.insert(0, 0); // CID 0 (.notdef) -> GID 0
    if charset_off > 2 {
        // Custom charset: entries are CIDs for CID-keyed fonts.
        let gid_to_cid = parse_charset(d, charset_off, nglyphs, string_idx.entries.len(), true)?;
        for (gid, cid) in gid_to_cid {
            map.insert(cid as u32, gid);
        }
    } else {
        // Predefined charset offset (0/1/2): treat as identity (CID == GID).
        for gid in 0..nglyphs as u16 {
            map.insert(gid as u32, gid);
        }
    }
    Some(map)
}

include!("cff_part1.rs");
