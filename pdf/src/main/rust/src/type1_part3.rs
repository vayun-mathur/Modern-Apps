/// Interpret a decrypted Type 1 charstring into exact Bezier `PathOp`s without
/// pre-flattening cubic curves.
pub(crate) fn run_charstring_ops(
    cs: &[u8],
    subrs: &[Vec<u8>],
    glyphs: &HashMap<String, Vec<u8>>,
    out: &mut crate::outlines::PathOpBuilder,
) -> Option<f64> {
    let mut st = Interp {
        stack: Vec::new(),
        ps_stack: Vec::new(),
        x: 0.0,
        y: 0.0,
        sbx: 0.0,
        width: None,
        flex_pts: Vec::new(),
        in_flex: false,
        subrs,
        glyphs,
        depth: 0,
        steps: 0,
    };
    st.exec(cs, out);
    st.width
}

/// Raw, lazily-interpretable Type 1 program (regular or CID-keyed Type 1 `StartData`).
pub(crate) struct LazyType1 {
    pub(crate) subrs: Vec<Vec<u8>>,
    pub(crate) raw_glyphs: HashMap<String, Vec<u8>>,
    pub(crate) encoding: HashMap<u32, String>,
    pub(crate) font_matrix: [f64; 6],
    pub(crate) is_cid: bool,
}

impl LazyType1 {
    /// Interpret one glyph by name into flattened contours + advance width (font units).
    pub(crate) fn outline_by_name(
        &self,
        name: &str,
    ) -> Option<(Vec<Vec<(f64, f64)>>, Option<f64>)> {
        let cs = self.raw_glyphs.get(name)?;
        let upm = if self.font_matrix[0].abs() > 1e-9 {
            (1.0 / self.font_matrix[0]).abs()
        } else {
            1000.0
        };
        let mut cb = ContourBuilder::adaptive(upm);
        let w = run_charstring(cs, &self.subrs, &self.raw_glyphs, &mut cb);
        Some((cb.finish(), w))
    }

    /// Interpret one glyph by name into exact cubic Bezier `PathOp`s + advance width
    /// (font units), without pre-flattening `curveto` operators.
    pub(crate) fn outline_ops_by_name(
        &self,
        name: &str,
    ) -> Option<(Vec<crate::model::PathOp>, Option<f64>)> {
        let cs = self.raw_glyphs.get(name)?;
        let mut pb = crate::outlines::PathOpBuilder::new();
        let w = run_charstring_ops(cs, &self.subrs, &self.raw_glyphs, &mut pb);
        Some((pb.finish(), w))
    }

    /// Extract the horizontal advance width (in text-space units) of a glyph name, if present.
    pub(crate) fn width_by_name(&self, name: &str) -> Option<f64> {
        let cs = self.raw_glyphs.get(name)?;
        let mut cb = ContourBuilder::new();
        let wx = run_charstring(cs, &self.subrs, &self.raw_glyphs, &mut cb)?;
        let sx = if self.font_matrix[0].abs() > 1e-9 { self.font_matrix[0].abs() } else { 0.001 };
        Some(wx * sx)
    }
}

/// Parse a CID-keyed Type 1 font program (Adobe TechNote 5014, CIDFontType 0)
/// whose binary charstring table follows `StartData` (pdf.js type1_parser.js:774-1031).
fn parse_cid_type1_lazy(data: &[u8]) -> Option<LazyType1> {
    let sample = &data[..data.len().min(4096)];
    if sample.len() < 2 || sample[0] != b'%' || sample[1] != b'!' {
        return None;
    }
    let sample_str = String::from_utf8_lossy(sample);
    if !sample_str.contains("Resource-CIDFont") && !sample_str.contains("/CIDFontType") {
        return None;
    }
    let sd_pos = find(data, b"StartData")?;
    let header = &data[..sd_pos];
    let clean_hdr = strip_ps_comments(header);
    let hdr_str = String::from_utf8_lossy(&clean_hdr);
    let is_hex = hdr_str.contains("(Hex)");

    let read_key_int = |key: &[u8]| -> Option<i64> {
        find(&clean_hdr, key).and_then(|p| read_int(&clean_hdr, p + key.len())).map(|(v, _)| v)
    };
    let cid_count = read_key_int(b"/CIDCount")? as usize;
    let cid_map_off = read_key_int(b"/CIDMapOffset")? as usize;
    let fd_bytes = read_key_int(b"/FDBytes").unwrap_or(1).clamp(0, 4) as usize;
    let gd_bytes = read_key_int(b"/GDBytes")?.clamp(1, 4) as usize;
    let subr_map_off = read_key_int(b"/SubrMapOffset").unwrap_or(-1);
    let sd_bytes = read_key_int(b"/SDBytes").unwrap_or(0).clamp(0, 4) as usize;
    let subr_count = read_key_int(b"/SubrCount").unwrap_or(0).max(0) as usize;
    let len_iv = read_key_int(b"/lenIV").unwrap_or(4);
    let font_matrix = parse_font_matrix(&clean_hdr);

    if cid_count == 0 || cid_count > 65536 {
        return None;
    }
    let bin_start = (sd_pos + 9 + 1).min(data.len());
    let raw_tail = &data[bin_start..];
    let binary: Vec<u8> = if is_hex {
        let mut out = Vec::new();
        let mut hi: Option<u8> = None;
        for &b in raw_tail {
            let v = match b {
                b'0'..=b'9' => b - b'0',
                b'a'..=b'f' => b - b'a' + 10,
                b'A'..=b'F' => b - b'A' + 10,
                b' ' | b'\r' | b'\n' | b'\t' => continue,
                _ => break,
            };
            match hi.take() {
                None => hi = Some(v),
                Some(h) => out.push((h << 4) | v),
            }
        }
        out
    } else {
        raw_tail.to_vec()
    };

    let read_be = |off: usize, n: usize| -> Option<usize> {
        if off.checked_add(n)? > binary.len() {
            return None;
        }
        let mut v = 0usize;
        for k in 0..n {
            v = (v << 8) | binary[off + k] as usize;
        }
        Some(v)
    };

    let entry_sz = fd_bytes + gd_bytes;
    if cid_map_off.checked_add((cid_count + 1).checked_mul(entry_sz)?)? > binary.len() {
        return None;
    }

    let mut subrs = Vec::new();
    if subr_count > 0 && subr_map_off >= 0 && sd_bytes >= 1 {
        let smo = subr_map_off as usize;
        if smo.saturating_add((subr_count + 1).saturating_mul(sd_bytes)) <= binary.len() {
            subrs.reserve(subr_count.min(65536));
            for i in 0..subr_count.min(65536) {
                let s = read_be(smo + i * sd_bytes, sd_bytes).unwrap_or(0);
                let e = read_be(smo + (i + 1) * sd_bytes, sd_bytes).unwrap_or(0);
                if e >= s && e <= binary.len() {
                    subrs.push(decrypt_charstring(&binary[s..e], len_iv));
                } else {
                    subrs.push(Vec::new());
                }
            }
        }
    }

    let mut raw_glyphs = HashMap::new();
    let mut prev_off = read_be(cid_map_off + fd_bytes, gd_bytes)?;
    for cid in 0..cid_count {
        let next_off = read_be(cid_map_off + (cid + 1) * entry_sz + fd_bytes, gd_bytes)?;
        if next_off > prev_off && next_off <= binary.len() {
            let name = if cid == 0 { ".notdef".to_string() } else { format!("cid{cid}") };
            raw_glyphs.insert(name, decrypt_charstring(&binary[prev_off..next_off], len_iv));
        }
        prev_off = next_off;
    }
    if raw_glyphs.is_empty() {
        return None;
    }
    Some(LazyType1 { subrs, raw_glyphs, encoding: HashMap::new(), font_matrix, is_cid: true })
}

/// Parse a Type 1 (regular PFA/PFB or CID-keyed `StartData`) font into a lazy
/// charstring table without eagerly flattening every unused glyph.
pub(crate) fn parse_lazy(data: &[u8]) -> Option<LazyType1> {
    let unpacked = strip_pfb_headers(data);
    let data = unpacked.as_ref();
    if let Some(cid_t1) = parse_cid_type1_lazy(data) {
        return Some(cid_t1);
    }
    let clear_end = find(data, b"eexec").unwrap_or(data.len());
    let cleartext = &data[..clear_end];
    let encoding = parse_encoding(cleartext);
    let font_matrix = parse_font_matrix(cleartext);

    let dec = extract_eexec(data)?;
    let (subrs, raw_glyphs) = parse_private(&dec);
    if raw_glyphs.is_empty() {
        return None;
    }
    Some(LazyType1 { subrs, raw_glyphs, encoding, font_matrix, is_cid: false })
}

pub(crate) fn parse(data: &[u8]) -> Option<Type1Font> {
    let lazy = parse_lazy(data)?;
    let mut glyphs = HashMap::with_capacity(lazy.raw_glyphs.len());
    for (name, cs) in &lazy.raw_glyphs {
        let mut cb = ContourBuilder::new();
        run_charstring(cs, &lazy.subrs, &lazy.raw_glyphs, &mut cb);
        glyphs.insert(name.clone(), cb.finish());
    }
    Some(Type1Font { glyphs, encoding: lazy.encoding, font_matrix: lazy.font_matrix })
}
