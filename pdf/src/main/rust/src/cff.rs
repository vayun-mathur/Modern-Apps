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

include!("cff_part1.rs");
include!("cff_part2.rs");
include!("cff_part3.rs");
