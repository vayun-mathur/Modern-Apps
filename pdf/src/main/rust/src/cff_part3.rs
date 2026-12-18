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

/// Top DICT and per-FDArray `FontMatrix` tables for a CFF font (Adobe TN #5176 §18).
#[derive(Clone)]
pub(crate) struct CffMatrices {
    pub(crate) top: [f64; 6],
    pub(crate) fd_matrices: Vec<[f64; 6]>,
    pub(crate) gid_to_fd: Vec<u8>,
}

impl CffMatrices {
    pub(crate) fn matrix_for_gid(&self, gid: u16) -> [f64; 6] {
        if !self.fd_matrices.is_empty() {
            if let Some(&fd) = self.gid_to_fd.get(gid as usize) {
                if let Some(&m) = self.fd_matrices.get(fd as usize) {
                    return m;
                }
            }
        }
        self.top
    }
}

fn as_mat6(vals: &[f64]) -> Option<[f64; 6]> {
    if vals.len() == 6 && vals.iter().all(|v| v.is_finite()) {
        Some([vals[0], vals[1], vals[2], vals[3], vals[4], vals[5]])
    } else {
        None
    }
}

/// Parse Top DICT `FontMatrix` and, for CID-keyed CFF fonts, each `FDArray`
/// sub-DICT's `FontMatrix` composed with Top DICT's `FontMatrix` plus `FDSelect`.
pub(crate) fn font_matrices(d: &[u8]) -> Option<CffMatrices> {
    const DEFAULT_M: [f64; 6] = [0.001, 0.0, 0.0, 0.001, 0.0, 0.0];
    if u8a(d, 0)? != 1 {
        return None;
    }
    let hdr_size = u8a(d, 2)? as usize;
    if hdr_size < 4 || hdr_size > d.len() {
        return None;
    }
    let name_idx = read_index(d, hdr_size)?;
    let top_idx = read_index(d, name_idx.end)?;
    let (ts, te) = *top_idx.entries.first()?;
    let top = parse_dict(d.get(ts..te)?);
    let top_explicit = top.get(&1207).and_then(|v| as_mat6(v));
    let top_m = top_explicit.unwrap_or(DEFAULT_M);

    let is_cid = top.contains_key(&1230);
    if !is_cid {
        return Some(CffMatrices { top: top_m, fd_matrices: Vec::new(), gid_to_fd: Vec::new() });
    }

    let cs_off = *top.get(&17)?.first()? as usize;
    let nglyphs = read_index(d, cs_off)?.entries.len();
    if nglyphs == 0 || nglyphs > 65535 {
        return Some(CffMatrices { top: top_m, fd_matrices: Vec::new(), gid_to_fd: Vec::new() });
    }

    // Parse FDArray (op 12 36 = 1236)
    let mut fd_matrices = Vec::new();
    if let Some(fd_arr_off) = top.get(&1236).and_then(|v| v.first()).copied().map(|v| v as usize) {
        if let Some(fd_idx) = read_index(d, fd_arr_off) {
            for &(s, e) in &fd_idx.entries {
                let fd_dict = d.get(s..e).map(parse_dict).unwrap_or_default();
                let fd_explicit = fd_dict.get(&1207).and_then(|v| as_mat6(v));
                // Compose per pdf.js cff_parser.js:1666-1676:
                // - Both present: apply fd_matrix then top_matrix.
                // - Only one present: use that one.
                // - Neither present: default [0.001 0 0 0.001 0 0].
                let composed = match (top_explicit, fd_explicit) {
                    (Some(tm), Some(fm)) => crate::mat_mul(&fm, &tm),
                    (Some(tm), None) => tm,
                    (None, Some(fm)) => fm,
                    (None, None) => DEFAULT_M,
                };
                fd_matrices.push(composed);
            }
        }
    }

    // Parse FDSelect (op 12 37 = 1237)
    let mut gid_to_fd = vec![0u8; nglyphs];
    if let Some(fds_off) = top.get(&1237).and_then(|v| v.first()).copied().map(|v| v as usize) {
        if let Some(fmt) = u8a(d, fds_off) {
            if fmt == 0 {
                if let Some(slice) = d.get(fds_off + 1..fds_off + 1 + nglyphs) {
                    gid_to_fd.copy_from_slice(slice);
                }
            } else if fmt == 3 {
                if let Some(nranges) = u16a(d, fds_off + 1).map(|v| v as usize) {
                    let mut p = fds_off + 3;
                    for _ in 0..nranges {
                        let (Some(first), Some(fd), Some(next_first)) = (
                            u16a(d, p).map(|v| v as usize),
                            u8a(d, p + 2),
                            u16a(d, p + 3).map(|v| v as usize),
                        ) else {
                            break;
                        };
                        let end = next_first.min(nglyphs);
                        for slot in gid_to_fd.iter_mut().take(end).skip(first.min(end)) {
                            *slot = fd;
                        }
                        p += 3;
                    }
                }
            }
        }
    }

    Some(CffMatrices { top: top_m, fd_matrices, gid_to_fd })
}
