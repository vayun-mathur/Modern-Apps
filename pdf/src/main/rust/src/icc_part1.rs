// Pure-Rust ICC LUT/CLUT (`mft1`, `mft2`, `mAB ` / `A2B0` / `A2B1`) support
// for RGB, Gray, and CMYK (4-component) profiles with XYZ or Lab PCS.
// Included from `icc.rs`.

const ICC_MAX_CLUT_ENTRIES: usize = 4 * 1024 * 1024;
const ICC_MAX_CURVE_ENTRIES: usize = 4096;
const ICC_MAX_GRID_DIM: usize = 65;

#[derive(Clone, Copy, PartialEq)]
enum PcsKind {
    Xyz,
    /// ICC v2 `mft2` (16-bit) legacy Lab encoding: L* = v*65535/65280*100, a*/b* = v*65535/256 - 128.
    LabV2,
    /// ICC v4 (`mAB `) and 8-bit (`mft1`) Lab encoding: L* = v*100, a*/b* = v*255 - 128.
    LabV4,
}

#[derive(Clone)]
struct IccClut {
    dims: Vec<usize>,
    /// Interleaved output entries normalized to 0..=65535 (`prod(dims) * n_out`).
    data: Vec<u16>,
    n_out: usize,
}

#[derive(Clone)]
pub(crate) struct IccLut {
    n_in: usize,
    pcs: PcsKind,
    pcs_white: [f64; 3],
    a_curves: Option<Vec<Vec<f32>>>,
    clut: Option<IccClut>,
    m_curves: Option<Vec<Vec<f32>>>,
    /// 3x3 matrix + 3-element offset (for `mAB `).
    matrix: Option<([[f64; 3]; 3], [f64; 3])>,
    b_curves: Option<Vec<Vec<f32>>>,
}

fn be_u16(b: &[u8], off: usize) -> Option<u16> {
    let s = b.get(off..off + 2)?;
    Some(u16::from_be_bytes([s[0], s[1]]))
}

fn sample_curve_lut(lut: &[f32], v: f64) -> f64 {
    if lut.is_empty() {
        return v.clamp(0.0, 1.0);
    }
    if lut.len() == 1 {
        return lut[0] as f64;
    }
    let last = lut.len() - 1;
    let pos = v.clamp(0.0, 1.0) * last as f64;
    let i = (pos.floor() as usize).min(last);
    let f = pos - i as f64;
    let a = lut[i] as f64;
    let b = if i + 1 < lut.len() { lut[i + 1] as f64 } else { a };
    a + (b - a) * f
}

/// Parse a sequence of `count` consecutive `curv`/`para` tags (4-byte aligned)
/// starting at `off` within `tag`.
fn parse_curve_seq(tag: &[u8], mut off: usize, count: usize) -> Option<Vec<Vec<f32>>> {
    let mut curves = Vec::with_capacity(count);
    for _ in 0..count {
        let sub = tag.get(off..)?;
        let sig = sub.get(0..4)?;
        let elem_size = match sig {
            b"curv" => {
                let n = be_u32(sub, 8)? as usize;
                if n > (1 << 20) {
                    return None;
                }
                12usize.checked_add(n.checked_mul(2)?)?
            }
            b"para" => {
                let kind = be_u16(sub, 8)? as usize;
                let nparams = [1usize, 3, 4, 5, 7].get(kind).copied()?;
                12usize.checked_add(nparams * 4)?
            }
            _ => return None,
        };
        if sub.len() < elem_size {
            return None;
        }
        curves.push(linearisation_lut(&sub[..elem_size])?);
        let padded = elem_size.checked_add(3)? & !3;
        off = off.checked_add(padded)?;
    }
    Some(curves)
}

fn parse_mft1(tag: &[u8], expected_in: usize, pcs_is_lab: bool, pcs_white: [f64; 3]) -> Option<IccLut> {
    if tag.len() < 48 || &tag[0..4] != b"mft1" {
        return None;
    }
    let n_in = tag[8] as usize;
    let n_out = tag[9] as usize;
    let grid = tag[10] as usize;
    if n_in != expected_in || n_out != 3 || !(2..=ICC_MAX_GRID_DIM).contains(&grid) {
        return None;
    }
    let mut clut_cells = 1usize;
    for _ in 0..n_in {
        clut_cells = clut_cells.checked_mul(grid)?;
        if clut_cells > ICC_MAX_CLUT_ENTRIES {
            return None;
        }
    }
    let clut_entries = clut_cells.checked_mul(n_out)?;
    if clut_entries > ICC_MAX_CLUT_ENTRIES {
        return None;
    }
    let in_len = n_in.checked_mul(256)?;
    let out_len = n_out.checked_mul(256)?;
    let total = 48usize.checked_add(in_len)?.checked_add(clut_entries)?.checked_add(out_len)?;
    if tag.len() < total {
        return None;
    }
    let mut off = 48usize;
    let mut a_curves = Vec::with_capacity(n_in);
    for _ in 0..n_in {
        let tbl: Vec<f32> = tag[off..off + 256].iter().map(|&b| b as f32 / 255.0).collect();
        a_curves.push(tbl);
        off += 256;
    }
    let mut clut_data = Vec::with_capacity(clut_entries);
    for &b in &tag[off..off + clut_entries] {
        clut_data.push((b as u16) * 257);
    }
    off += clut_entries;
    let mut b_curves = Vec::with_capacity(n_out);
    for _ in 0..n_out {
        let tbl: Vec<f32> = tag[off..off + 256].iter().map(|&b| b as f32 / 255.0).collect();
        b_curves.push(tbl);
        off += 256;
    }
    Some(IccLut {
        n_in,
        pcs: if pcs_is_lab { PcsKind::LabV4 } else { PcsKind::Xyz },
        pcs_white,
        a_curves: Some(a_curves),
        clut: Some(IccClut { dims: vec![grid; n_in], data: clut_data, n_out }),
        m_curves: None,
        matrix: None,
        b_curves: Some(b_curves),
    })
}

fn parse_mft2(tag: &[u8], expected_in: usize, pcs_is_lab: bool, pcs_white: [f64; 3]) -> Option<IccLut> {
    if tag.len() < 52 || &tag[0..4] != b"mft2" {
        return None;
    }
    let n_in = tag[8] as usize;
    let n_out = tag[9] as usize;
    let grid = tag[10] as usize;
    let in_entries = be_u16(tag, 48)? as usize;
    let out_entries = be_u16(tag, 50)? as usize;
    if n_in != expected_in
        || n_out != 3
        || !(2..=ICC_MAX_GRID_DIM).contains(&grid)
        || !(2..=ICC_MAX_CURVE_ENTRIES).contains(&in_entries)
        || !(2..=ICC_MAX_CURVE_ENTRIES).contains(&out_entries)
    {
        return None;
    }
    let mut clut_cells = 1usize;
    for _ in 0..n_in {
        clut_cells = clut_cells.checked_mul(grid)?;
        if clut_cells > ICC_MAX_CLUT_ENTRIES {
            return None;
        }
    }
    let clut_entries = clut_cells.checked_mul(n_out)?;
    if clut_entries > ICC_MAX_CLUT_ENTRIES {
        return None;
    }
    let in_bytes = n_in.checked_mul(in_entries)?.checked_mul(2)?;
    let clut_bytes = clut_entries.checked_mul(2)?;
    let out_bytes = n_out.checked_mul(out_entries)?.checked_mul(2)?;
    let total = 52usize.checked_add(in_bytes)?.checked_add(clut_bytes)?.checked_add(out_bytes)?;
    if tag.len() < total {
        return None;
    }
    let mut off = 52usize;
    let mut a_curves = Vec::with_capacity(n_in);
    for _ in 0..n_in {
        let mut tbl = Vec::with_capacity(in_entries);
        for _ in 0..in_entries {
            tbl.push(be_u16(tag, off)? as f32 / 65535.0);
            off += 2;
        }
        a_curves.push(tbl);
    }
    let mut clut_data = Vec::with_capacity(clut_entries);
    for _ in 0..clut_entries {
        clut_data.push(be_u16(tag, off)?);
        off += 2;
    }
    let mut b_curves = Vec::with_capacity(n_out);
    for _ in 0..n_out {
        let mut tbl = Vec::with_capacity(out_entries);
        for _ in 0..out_entries {
            tbl.push(be_u16(tag, off)? as f32 / 65535.0);
            off += 2;
        }
        b_curves.push(tbl);
    }
    Some(IccLut {
        n_in,
        pcs: if pcs_is_lab { PcsKind::LabV2 } else { PcsKind::Xyz },
        pcs_white,
        a_curves: Some(a_curves),
        clut: Some(IccClut { dims: vec![grid; n_in], data: clut_data, n_out }),
        m_curves: None,
        matrix: None,
        b_curves: Some(b_curves),
    })
}

fn parse_mab(tag: &[u8], expected_in: usize, pcs_is_lab: bool, pcs_white: [f64; 3]) -> Option<IccLut> {
    if tag.len() < 32 || &tag[0..4] != b"mAB " {
        return None;
    }
    let n_in = tag[8] as usize;
    let n_out = tag[9] as usize;
    if n_in != expected_in || n_out != 3 {
        return None;
    }
    let b_off = be_u32(tag, 12)? as usize;
    let mat_off = be_u32(tag, 16)? as usize;
    let m_off = be_u32(tag, 20)? as usize;
    let clut_off = be_u32(tag, 24)? as usize;
    let a_off = be_u32(tag, 28)? as usize;

    let a_curves = if a_off != 0 { Some(parse_curve_seq(tag, a_off, n_in)?) } else { None };
    let b_curves = if b_off != 0 { Some(parse_curve_seq(tag, b_off, n_out)?) } else { None };
    let m_curves = if m_off != 0 { Some(parse_curve_seq(tag, m_off, n_out)?) } else { None };
    let matrix = if mat_off != 0 {
        if tag.len() < mat_off.checked_add(48)? {
            return None;
        }
        let m = [
            [s15(tag, mat_off)?, s15(tag, mat_off + 4)?, s15(tag, mat_off + 8)?],
            [s15(tag, mat_off + 12)?, s15(tag, mat_off + 16)?, s15(tag, mat_off + 20)?],
            [s15(tag, mat_off + 24)?, s15(tag, mat_off + 28)?, s15(tag, mat_off + 32)?],
        ];
        let o = [s15(tag, mat_off + 36)?, s15(tag, mat_off + 40)?, s15(tag, mat_off + 44)?];
        if !m.iter().all(|r| all_finite(r)) || !all_finite(&o) {
            return None;
        }
        Some((m, o))
    } else {
        None
    };
    let clut = if clut_off != 0 {
        let sub = tag.get(clut_off..)?;
        if sub.len() < 20 {
            return None;
        }
        let mut dims = Vec::with_capacity(n_in);
        let mut cells = 1usize;
        for &g in &sub[0..n_in] {
            let g = g as usize;
            if !(2..=ICC_MAX_GRID_DIM).contains(&g) {
                return None;
            }
            dims.push(g);
            cells = cells.checked_mul(g)?;
            if cells > ICC_MAX_CLUT_ENTRIES {
                return None;
            }
        }
        let prec = sub[16];
        if prec != 1 && prec != 2 {
            return None;
        }
        let entries = cells.checked_mul(n_out)?;
        if entries > ICC_MAX_CLUT_ENTRIES {
            return None;
        }
        let bytes = entries.checked_mul(prec as usize)?;
        let raw = sub.get(20..20usize.checked_add(bytes)?)?;
        let mut data = Vec::with_capacity(entries);
        if prec == 1 {
            for &b in raw {
                data.push((b as u16) * 257);
            }
        } else {
            for chunk in raw.chunks_exact(2) {
                data.push(u16::from_be_bytes([chunk[0], chunk[1]]));
            }
        }
        Some(IccClut { dims, data, n_out })
    } else {
        None
    };
    // Without a CLUT, input channels must match output channels (3) to pass through.
    if clut.is_none() && n_in != n_out {
        return None;
    }
    Some(IccLut {
        n_in,
        pcs: if pcs_is_lab { PcsKind::LabV4 } else { PcsKind::Xyz },
        pcs_white,
        a_curves,
        clut,
        m_curves,
        matrix,
        b_curves,
    })
}

fn parse_lut_profile(data: &[u8], expected_in: usize, pcs_white: [f64; 3]) -> Option<IccLut> {
    let pcs_is_lab = match &data[20..24] {
        b"Lab " => true,
        b"XYZ " => false,
        _ => return None,
    };
    // Try A2B0 (perceptual), then A2B1 (relative colorimetric).
    for sig in [b"A2B0", b"A2B1"] {
        if let Some(tag) = tag_data(data, sig) {
            let parsed = match tag.get(0..4) {
                Some(b"mft1") => parse_mft1(tag, expected_in, pcs_is_lab, pcs_white),
                Some(b"mft2") => parse_mft2(tag, expected_in, pcs_is_lab, pcs_white),
                Some(b"mAB ") => parse_mab(tag, expected_in, pcs_is_lab, pcs_white),
                _ => None,
            };
            if parsed.is_some() {
                return parsed;
            }
        }
    }
    None
}

