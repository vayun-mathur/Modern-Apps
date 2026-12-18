// Minimal ICC profile support for `/ICCBased` colour spaces (issue #321).
//
// Matrix/TRC profiles only — the shape every common RGB working-space
// profile (sRGB, Adobe RGB, Display P3) and Gray profile uses: per-channel
// tone curves plus an XYZ primary matrix. The conversion linearises each
// component through its TRC (the stored curve is the decode curve:
// `x^2.2` maps encoded values to linear light), takes
// the result to XYZ through the primary matrix, Bradford-adapts the
// profile white to D65, and finishes with the XYZ→sRGB matrix/gamma the
// CalRGB arm already uses.
//
// LUT-based profiles (AToB tables, typical of CMYK printer profiles) are
// NOT evaluated: parsing returns `None` and the caller falls back to the
// space's `/Alternate`, which is the honest boundary — a guessed CMYK LUT
// conversion would be worse than the alternate DeviceCMYK path.

/// A parsed ICC transform (matrix/TRC or LUT/CLUT), ready to evaluate per sample.
#[derive(Clone)]
pub(crate) enum IccTransform {
    Rgb {
        /// Rows [X;Y;Z] against linear [R,G,B]; columns are the primaries.
        matrix: [[f64; 3]; 3],
        white: [f64; 3],
        /// TRC linearisation tables, 256 entries per channel.
        lin: [Vec<f32>; 3],
    },
    Gray {
        white: [f64; 3],
        lin: Vec<f32>,
    },
    Lut(Box<IccLut>),
}

const ICC_MAX_PROFILE_BYTES: usize = 8 * 1024 * 1024;
const LUT_LEN: usize = 256;

fn be_u32(b: &[u8], off: usize) -> Option<u32> {
    let s = b.get(off..off + 4)?;
    Some(u32::from_be_bytes([s[0], s[1], s[2], s[3]]))
}

fn be_i32(b: &[u8], off: usize) -> Option<i32> {
    Some(be_u32(b, off)? as i32)
}

/// s15Fixed16Number: signed 16.16 fixed point.
fn s15(b: &[u8], off: usize) -> Option<f64> {
    Some(be_i32(b, off)? as f64 / 65536.0)
}

fn tag_data<'a>(profile: &'a [u8], sig: &[u8; 4]) -> Option<&'a [u8]> {
    if profile.len() < 132 {
        return None;
    }
    let count = be_u32(profile, 128)? as usize;
    if count > 512 {
        return None;
    }
    for i in 0..count {
        let e = 132 + i * 12;
        if profile.get(e..e + 4)? == sig {
            let off = be_u32(profile, e + 4)? as usize;
            let size = be_u32(profile, e + 8)? as usize;
            if size == 0 || off.checked_add(size).map_or(true, |end| end > profile.len()) {
                return None;
            }
            return profile.get(off..off + size);
        }
    }
    None
}

fn xyz_tag(profile: &[u8], sig: &[u8; 4]) -> Option<[f64; 3]> {
    let d = tag_data(profile, sig)?;
    if d.len() < 20 || &d[0..4] != b"XYZ " {
        return None;
    }
    let v = [s15(d, 8)?, s15(d, 12)?, s15(d, 16)?];
    if all_finite(&v) && v.iter().all(|x| x.abs() < 16.0) {
        Some(v)
    } else {
        None
    }
}

/// Sample a TRC tag (`curv` or `para`) at `t` in 0..=1.
fn trc_curve_at(tag: &[u8], t: f64) -> Option<f64> {
    match tag.get(0..4)? {
        b"curv" => {
            let n = be_u32(tag, 8)? as usize;
            if n == 0 {
                return Some(t);
            }
            if n == 1 {
                let gamma = tag.get(12).copied()? as f64 + tag.get(13).copied()? as f64 / 256.0;
                return Some(t.clamp(0.0, 1.0).powf(gamma.max(0.01)));
            }
            if n > (1 << 20) {
                return None;
            }
            let pos = t.clamp(0.0, 1.0) * (n - 1) as f64;
            let i = (pos.floor() as usize).min(n - 1);
            let frac = pos - i as f64;
            let val = |k: usize| -> Option<f64> {
                let o = 12 + k * 2;
                let raw = u16::from_be_bytes([*tag.get(o)?, *tag.get(o + 1)?]) as f64 / 65535.0;
                Some(raw)
            };
            let a = val(i)?;
            let b = if i + 1 < n { val(i + 1)? } else { a };
            Some(a + (b - a) * frac)
        }
        b"para" => {
            let kind = u16::from_be_bytes([*tag.get(8)?, *tag.get(9)?]) as usize;
            let nparams = [1usize, 3, 4, 5, 7].get(kind).copied()?;
            let mut p = [0.0f64; 7];
            for (i, slot) in p.iter_mut().enumerate().take(nparams) {
                *slot = s15(tag, 12 + i * 4)?;
            }
            let (g, a, b, c, d, e, f) = (p[0], p[1], p[2], p[3], p[4], p[5], p[6]);
            let x = t.clamp(0.0, 1.0);
            let base = (a * x + b).max(0.0).powf(g.max(0.01));
            let y = match kind {
                0 => x.powf(g.max(0.01)),
                1 => {
                    if a.abs() > 1e-12 && x >= -b / a {
                        base
                    } else {
                        0.0
                    }
                }
                2 => {
                    if a.abs() > 1e-12 && x >= -b / a {
                        base + c
                    } else {
                        c
                    }
                }
                3 => {
                    if x >= d {
                        base
                    } else {
                        c * x
                    }
                }
                _ => {
                    // ICC.1:2010 Table 65 parametricCurveType function type 4:
                    // Y = (a*X + b)^g + e  for X >= d
                    // Y = c*X + f          for X < d
                    if x >= d {
                        base + e
                    } else {
                        c * x + f
                    }
                }
            };
            Some(y)
        }
        _ => None,
    }
}

/// Linearisation table: encoded value → linear light. The stored TRC is
/// already this decode curve (a 2.2-gamma profile stores `x^2.2`, which
/// maps encoded 0.5 to linear ~0.214), so it is sampled directly — NOT
/// inverted. Verified against the fixtures: their `curv` tables hold
/// `0.5 -> 0.2145`, the sRGB decode of mid-grey.
fn linearisation_lut(tag: &[u8]) -> Option<Vec<f32>> {
    let mut lut = vec![0.0f32; LUT_LEN];
    for (i, slot) in lut.iter_mut().enumerate() {
        *slot = trc_curve_at(tag, i as f64 / (LUT_LEN - 1) as f64)?.clamp(0.0, 1.0) as f32;
    }
    Some(lut)
}

fn lut_at(lut: &[f32], v: f64) -> f64 {
    let pos = v.clamp(0.0, 1.0) * (LUT_LEN - 1) as f64;
    let i = (pos.floor() as usize).min(LUT_LEN - 1);
    let f = pos - i as f64;
    let a = lut[i] as f64;
    let b = if i + 1 < LUT_LEN { lut[i + 1] as f64 } else { a };
    a + (b - a) * f
}

/// Parse an ICC profile byte stream into a matrix/TRC or LUT/CLUT transform.
/// Supports RGB, Gray, and CMYK (4-component) profiles with XYZ or Lab PCS.
pub(crate) fn parse_icc_profile(data: &[u8]) -> Option<IccTransform> {
    if data.len() < 132 || data.len() > ICC_MAX_PROFILE_BYTES {
        return None;
    }
    if &data[36..40] != b"acsp" {
        return None;
    }
    // ICC.1:2010 §7.2.15: rXYZ/gXYZ/bXYZ and Gray PCS outputs live in the
    // Profile Connection Space whose illuminant is D50 (stored in header
    // bytes 68..80), NOT the media white point (`wtpt`, which is D65 for
    // sRGB). Adapting from `wtpt` leaves D50 white unadapted and tints pure
    // white yellow (RGB 255,252,221).
    let pcs_white = match (s15(data, 68), s15(data, 72), s15(data, 76)) {
        (Some(x), Some(y), Some(z)) if all_finite(&[x, y, z]) && x > 0.1 && y > 0.1 && z > 0.1 => {
            [x, y, z]
        }
        _ => [0.96422, 1.0, 0.82521],
    };
    let pcs_is_lab = &data[20..24] == b"Lab ";
    match &data[16..20] {
        b"RGB " => {
            // Prefer matrix/TRC when present on non-Lab-PCS profiles; fall back to A2B0/A2B1 LUT
            // (used by v4 LUT-only RGB profiles and Lab-PCS RGB profiles).
            if !pcs_is_lab {
                if let (Some(r), Some(g), Some(b), Some(rt), Some(gt), Some(bt)) = (
                    xyz_tag(data, b"rXYZ"),
                    xyz_tag(data, b"gXYZ"),
                    xyz_tag(data, b"bXYZ"),
                    tag_data(data, b"rTRC").and_then(linearisation_lut),
                    tag_data(data, b"gTRC").and_then(linearisation_lut),
                    tag_data(data, b"bTRC").and_then(linearisation_lut),
                ) {
                    let matrix = [
                        [r[0], g[0], b[0]],
                        [r[1], g[1], b[1]],
                        [r[2], g[2], b[2]],
                    ];
                    return Some(IccTransform::Rgb { matrix, white: pcs_white, lin: [rt, gt, bt] });
                }
            }
            parse_lut_profile(data, 3, pcs_white).map(|l| IccTransform::Lut(Box::new(l)))
        }
        b"GRAY" => {
            if !pcs_is_lab {
                if let Some(lin) = tag_data(data, b"kTRC").and_then(linearisation_lut) {
                    return Some(IccTransform::Gray { white: pcs_white, lin });
                }
            }
            parse_lut_profile(data, 1, pcs_white).map(|l| IccTransform::Lut(Box::new(l)))
        }
        b"CMYK" => parse_lut_profile(data, 4, pcs_white).map(|l| IccTransform::Lut(Box::new(l))),
        _ => None,
    }
}

impl IccTransform {
    /// Convert one colour in this ICC space to an sRGB ARGB word.
    pub(crate) fn to_argb(&self, comps: &[f64]) -> Option<u32> {
        let (x, y, z, white) = match self {
            IccTransform::Rgb { matrix, white, lin } => {
                if comps.len() < 3 {
                    return None;
                }
                let lr = lut_at(&lin[0], comps[0]);
                let lg = lut_at(&lin[1], comps[1]);
                let lb = lut_at(&lin[2], comps[2]);
                (
                    matrix[0][0] * lr + matrix[0][1] * lg + matrix[0][2] * lb,
                    matrix[1][0] * lr + matrix[1][1] * lg + matrix[1][2] * lb,
                    matrix[2][0] * lr + matrix[2][1] * lg + matrix[2][2] * lb,
                    *white,
                )
            }
            IccTransform::Gray { white, lin } => {
                let l = lut_at(lin, comps.first().copied().unwrap_or(0.0));
                (white[0] * l, white[1] * l, white[2] * l, *white)
            }
            IccTransform::Lut(lut) => return lut.to_argb(comps),
        };
        Some(xyz_to_srgb_argb(x, y, z, white))
    }
}

include!("icc_part1.rs");
include!("icc_part2.rs");

#[cfg(test)]
fn s15_bytes(v: f64) -> [u8; 4] {
    ((v * 65536.0).round() as i32).to_be_bytes()
}

/// A synthetic sRGB matrix profile must round-trip sRGB colours: identity
/// primaries/white with a 2.2 TRC, so encoded red stays red and mid grey
/// stays mid grey (within LUT quantisation).
#[cfg(test)]
#[test]
fn synthetic_srgb_profile_round_trips() {
    // Standard ICC sRGB profile: media wtpt is D65, while PCS illuminant
    // (header 68..80) and rXYZ/gXYZ/bXYZ are D50-adapted per ICC.1:2010.
    let primaries: [(&[u8; 4], [f64; 3]); 4] = [
        (b"wtpt", [0.95045, 1.0, 1.08905]),
        (b"rXYZ", [0.43607, 0.22249, 0.01392]),
        (b"gXYZ", [0.38515, 0.71687, 0.09708]),
        (b"bXYZ", [0.14307, 0.06061, 0.71410]),
    ];
    let mut data = vec![0u8; 128 + 4 + 7 * 12];
    data[16..20].copy_from_slice(b"RGB ");
    data[36..40].copy_from_slice(b"acsp");
    data[68..72].copy_from_slice(&s15_bytes(0.96420));
    data[72..76].copy_from_slice(&s15_bytes(1.0));
    data[76..80].copy_from_slice(&s15_bytes(0.82491));
    data[128..132].copy_from_slice(&7u32.to_be_bytes());
    let mut off = data.len();
    let mut entries: Vec<([u8; 4], u32, u32)> = Vec::new();
    for (sig, xyz) in primaries {
        let mut tag = Vec::new();
        tag.extend_from_slice(b"XYZ ");
        tag.extend_from_slice(&[0; 4]);
        for v in xyz {
            tag.extend_from_slice(&s15_bytes(v));
        }
        entries.push((*sig, off as u32, tag.len() as u32));
        data.extend_from_slice(&tag);
        off += tag.len();
    }
    for sig in [b"rTRC", b"gTRC", b"bTRC"] {
        let mut tag = Vec::new();
        tag.extend_from_slice(b"curv");
        tag.extend_from_slice(&[0; 4]);
        tag.extend_from_slice(&1u32.to_be_bytes()); // one entry: gamma
        tag.extend_from_slice(&563u16.to_be_bytes()); // 2.199 as u8Fixed8
        entries.push((*sig, off as u32, tag.len() as u32));
        data.extend_from_slice(&tag);
        off += tag.len();
    }
    for (i, (sig, o, s)) in entries.iter().enumerate() {
        let e = 132 + i * 12;
        data[e..e + 4].copy_from_slice(sig);
        data[e + 4..e + 8].copy_from_slice(&o.to_be_bytes());
        data[e + 8..e + 12].copy_from_slice(&s.to_be_bytes());
    }
    let t = parse_icc_profile(&data).expect("matrix/TRC RGB profile must parse");
    // Pure white must stay pure white (no yellow D50 tint!).
    let white = t.to_argb(&[1.0, 1.0, 1.0]).expect("white converts");
    assert_eq!(white, 0xFFFF_FFFF, "D50-PCS sRGB white must adapt to pure white, got {white:08x}");
    let red = t.to_argb(&[1.0, 0.0, 0.0]).expect("red converts");
    assert!((red >> 16) & 0xFF >= 250 && ((red >> 8) & 0xFF) <= 5 && (red & 0xFF) <= 5, "red got {red:08x}");
    let grey = t.to_argb(&[0.5, 0.5, 0.5]).expect("grey converts");
    let g = (grey >> 8) & 0xFF;
    assert!((120..=136).contains(&g), "mid grey must stay mid grey, got {grey:08x}");
    // A CMYK profile without any A2B0/A2B1 LUT must refuse rather than guess.
    let mut cmyk = data.clone();
    cmyk[16..20].copy_from_slice(b"CMYK");
    assert!(parse_icc_profile(&cmyk).is_none());
}

#[cfg(test)]
#[test]
fn para_type_4_uses_e_and_f_parameters() {
    // sRGB v4 para type 4: g=2.4, a=1/1.055, b=0.055/1.055, c=1/12.92, d=0.04045, e=0, f=0.
    // The old bug added `c` (~0.0774) above `d`, shifting 0.5 from ~0.214 to ~0.291!
    let mut tag = Vec::new();
    tag.extend_from_slice(b"para");
    tag.extend_from_slice(&[0; 4]);
    tag.extend_from_slice(&4u16.to_be_bytes());
    tag.extend_from_slice(&0u16.to_be_bytes());
    for v in [2.4, 1.0 / 1.055, 0.055 / 1.055, 1.0 / 12.92, 0.04045, 0.0, 0.0] {
        tag.extend_from_slice(&s15_bytes(v));
    }
    let mid = trc_curve_at(&tag, 0.5).expect("para 4 mid");
    assert!((mid - 0.214).abs() < 0.005, "sRGB para type 4 at 0.5 should be ~0.214, got {mid}");
    let low = trc_curve_at(&tag, 0.02).expect("para 4 low");
    assert!((low - 0.02 / 12.92).abs() < 0.001, "sRGB para type 4 at 0.02, got {low}");
}

#[cfg(test)]
#[test]
fn cmyk_mft1_mft2_and_mab_lab_profiles_evaluate() {
    let wrap_profile = |space: &[u8; 4], pcs: &[u8; 4], a2b0: &[u8]| -> Vec<u8> {
        let mut data = vec![0u8; 128 + 4 + 12];
        data[16..20].copy_from_slice(space);
        data[20..24].copy_from_slice(pcs);
        data[36..40].copy_from_slice(b"acsp");
        data[68..72].copy_from_slice(&s15_bytes(0.96422));
        data[72..76].copy_from_slice(&s15_bytes(1.0));
        data[76..80].copy_from_slice(&s15_bytes(0.82521));
        data[128..132].copy_from_slice(&1u32.to_be_bytes());
        let off = data.len() as u32;
        data[132..136].copy_from_slice(b"A2B0");
        data[136..140].copy_from_slice(&off.to_be_bytes());
        data[140..144].copy_from_slice(&(a2b0.len() as u32).to_be_bytes());
        data.extend_from_slice(a2b0);
        data
    };

    // 1. mft1 CMYK -> Lab: 2x2x2x2 CLUT where (0,0,0,0) -> L*=100,a*=0,b*=0 (white),
    //    and (1,1,1,1) -> L*=0,a*=0,b*=0 (black).
    let mut mft1 = vec![0u8; 48];
    mft1[0..4].copy_from_slice(b"mft1");
    mft1[8] = 4; // n_in
    mft1[9] = 3; // n_out
    mft1[10] = 2; // grid = 2
    for _ in 0..4 {
        for i in 0..=255u8 { mft1.push(i); }
    }
    for idx in 0..16 {
        let l = if idx == 0 { 255u8 } else { 0u8 };
        mft1.extend_from_slice(&[l, 128, 128]);
    }
    for _ in 0..3 {
        for i in 0..=255u8 { mft1.push(i); }
    }
    let prof1 = parse_icc_profile(&wrap_profile(b"CMYK", b"Lab ", &mft1)).expect("mft1 CMYK");
    assert_eq!(prof1.to_argb(&[0.0, 0.0, 0.0, 0.0]), Some(0xFFFF_FFFF));
    assert_eq!(prof1.to_argb(&[1.0, 1.0, 1.0, 1.0]), Some(0xFF00_0000));

    // 2. mft2 CMYK -> LabV2: 2x2x2x2 CLUT, 2-entry identity curves.
    let mut mft2 = vec![0u8; 52];
    mft2[0..4].copy_from_slice(b"mft2");
    mft2[8] = 4;
    mft2[9] = 3;
    mft2[10] = 2;
    mft2[48..50].copy_from_slice(&2u16.to_be_bytes());
    mft2[50..52].copy_from_slice(&2u16.to_be_bytes());
    for _ in 0..4 {
        mft2.extend_from_slice(&0u16.to_be_bytes());
        mft2.extend_from_slice(&65535u16.to_be_bytes());
    }
    for idx in 0..16 {
        let l: u16 = if idx == 0 { 0xFF00 } else { 0x0000 };
        mft2.extend_from_slice(&l.to_be_bytes());
        mft2.extend_from_slice(&0x8000u16.to_be_bytes());
        mft2.extend_from_slice(&0x8000u16.to_be_bytes());
    }
    for _ in 0..3 {
        mft2.extend_from_slice(&0u16.to_be_bytes());
        mft2.extend_from_slice(&65535u16.to_be_bytes());
    }
    let prof2 = parse_icc_profile(&wrap_profile(b"CMYK", b"Lab ", &mft2)).expect("mft2 CMYK");
    assert_eq!(prof2.to_argb(&[0.0, 0.0, 0.0, 0.0]), Some(0xFFFF_FFFF));
    assert_eq!(prof2.to_argb(&[1.0, 1.0, 1.0, 1.0]), Some(0xFF00_0000));

    // 3. mAB CMYK -> LabV4: 2x2x2x2 16-bit CLUT, no curves.
    let mut mab = vec![0u8; 32];
    mab[0..4].copy_from_slice(b"mAB ");
    mab[8] = 4;
    mab[9] = 3;
    mab[24..28].copy_from_slice(&32u32.to_be_bytes()); // clut_off = 32
    let mut clut = vec![0u8; 20];
    clut[0] = 2; clut[1] = 2; clut[2] = 2; clut[3] = 2;
    clut[16] = 2; // 16-bit precision
    for idx in 0..16 {
        let l: u16 = if idx == 0 { 0xFFFF } else { 0x0000 };
        clut.extend_from_slice(&l.to_be_bytes());
        clut.extend_from_slice(&0x8080u16.to_be_bytes());
        clut.extend_from_slice(&0x8080u16.to_be_bytes());
    }
    mab.extend_from_slice(&clut);
    let prof3 = parse_icc_profile(&wrap_profile(b"CMYK", b"Lab ", &mab)).expect("mAB CMYK");
    assert_eq!(prof3.to_argb(&[0.0, 0.0, 0.0, 0.0]), Some(0xFFFF_FFFF));
    assert_eq!(prof3.to_argb(&[1.0, 1.0, 1.0, 1.0]), Some(0xFF00_0000));
}

