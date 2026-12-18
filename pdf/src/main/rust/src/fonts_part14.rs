// Helper functions split from `fonts_part1.rs` to keep files modular (<=500 lines).

fn parse_cid_to_gid_map(
    doc: &Document,
    descendant_dict: Option<&Dictionary>,
) -> Option<HashMap<u32, u16>> {
    let df = descendant_dict?;
    match df
        .get(b"CIDToGIDMap")
        .ok()
        .and_then(|o| deref(doc, o))
        .or_else(|| df.get(b"CIDToGIDMap").ok())
    {
        Some(Object::Stream(s)) => {
            let data = stream_data(s);
            let mut map = HashMap::new();
            for (i, chunk) in data.chunks(2).enumerate() {
                if chunk.len() < 2 {
                    break;
                }
                let gid = ((chunk[0] as u16) << 8) | chunk[1] as u16;
                if gid != 0 {
                    map.insert(i as u32, gid);
                }
            }
            if map.is_empty() {
                None
            } else {
                Some(map)
            }
        }
        Some(Object::Name(n)) if n == b"Identity" => None,
        _ => None,
    }
}

fn build_type3_font_data(doc: &Document, font: &Dictionary) -> Option<Type3Font> {
    type3::parse_type3_font(doc, font).map(|info| {
        let mut char_procs = HashMap::new();
        let base_names = named_base_encoding_names(doc, font);
        for (code, name) in &base_names {
            if let Some(id) = info.char_procs.get(name.as_bytes()) {
                char_procs.insert(*code, *id);
            }
        }
        for (code, name) in info.encoding.iter() {
            if name.as_slice() == b".notdef" {
                char_procs.remove(&(*code as u32));
            } else if let Some(id) = info.char_procs.get(name) {
                char_procs.insert(*code as u32, *id);
            }
        }
        if char_procs.is_empty() && info.encoding.is_empty() {
            for (code, name) in crate::type1::STANDARD_ENCODING {
                if let Some(id) = info.char_procs.get(name.as_bytes()) {
                    char_procs.insert(*code as u32, *id);
                }
            }
        }
        Type3Font { font_matrix: info.font_matrix, char_procs, resources: info.resources }
    })
}

fn detect_style_and_family(
    doc: &Document,
    fd: Option<&Dictionary>,
    lower: &str,
) -> (bool, bool, u8) {
    let mut bold = lower.contains("bold") || lower.contains("black") || lower.contains("heavy");
    let mut italic =
        lower.contains("italic") || lower.contains("oblique") || lower.contains("slanted");
    if let Some(desc) = fd {
        if let Some(flags) = desc.get(b"Flags").ok().and_then(|o| deref(doc, o)).and_then(num) {
            let f = flags as i64;
            if f & 64 != 0 {
                italic = true;
            }
            if f & (1 << 18) != 0 {
                bold = true;
            }
        }
        if let Some(angle) = desc.get(b"ItalicAngle").ok().and_then(|o| deref(doc, o)).and_then(num)
        {
            if angle.abs() > 0.5 {
                italic = true;
            }
        }
        if let Some(weight) = desc.get(b"FontWeight").ok().and_then(|o| deref(doc, o)).and_then(num)
        {
            if weight >= 600.0 {
                bold = true;
            }
        } else if let Some(name) =
            desc.get(b"FontWeight").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_name().ok())
        {
            if String::from_utf8_lossy(name).to_lowercase().contains("bold") {
                bold = true;
            }
        }
        if let Some(stemv) = desc.get(b"StemV").ok().and_then(|o| deref(doc, o)).and_then(num) {
            if stemv.abs() > 140.0 {
                bold = true;
            }
        }
        if desc
            .get(b"FontName")
            .ok()
            .and_then(|o| o.as_name().ok())
            .map(|n| String::from_utf8_lossy(n).to_lowercase().contains("bold"))
            .unwrap_or(false)
        {
            bold = true;
        }
    }
    let is_mono = lower.contains("courier") || lower.contains("mono") || lower.contains("consol");
    let is_sans = lower.contains("arial")
        || lower.contains("helvetica")
        || lower.contains("verdana")
        || lower.contains("tahoma")
        || lower.contains("calibri")
        || lower.contains("segoe")
        || lower.contains("trebuchet")
        || lower.contains("sans");
    let is_serif = !is_sans
        && (lower.contains("times")
            || lower.contains("georgia")
            || lower.contains("garamond")
            || lower.contains("minion")
            || lower.contains("palatino")
            || lower.contains("cambria")
            || lower.contains("antiqua")
            || lower.contains("serif")
            || lower.contains("roman"));
    let mut family: u8 = if is_mono {
        2
    } else if is_serif {
        1
    } else {
        0
    };
    if let Some(desc) = fd {
        if let Some(flags) = desc.get(b"Flags").ok().and_then(|o| deref(doc, o)).and_then(num) {
            let f = flags as i64;
            if f & 1 != 0 {
                family = 2;
            } else if f & 2 != 0 && !is_sans && !is_mono {
                family = 1;
            }
        }
    }
    (bold, italic, family)
}

fn is_misdeclared_gbk_chinese_font(
    doc: &Document,
    font: &lopdf::Dictionary,
    raw_base_font_bytes: Option<&[u8]>,
    has_font_file: bool,
) -> bool {
    if has_font_file {
        return false;
    }
    let is_winansi = matches!(
        font.get(b"Encoding").ok().and_then(|o| deref(doc, o)),
        Some(Object::Name(n)) if n == b"WinAnsiEncoding"
    );
    if !is_winansi {
        return false;
    }
    let Some(raw_name) = raw_base_font_bytes else {
        return false;
    };
    const GBK_CHINESE_NAMES: &[&[u8]] = &[
        b"\xCB\xCE\xCC\xE5",         // SimSun
        b"\xBA\xDA\xCC\xE5",         // SimHei
        b"\xBF\xAC\xCC\xE5",         // SimKai
        b"\xB7\xC2\xCB\xCE",         // SimFang
        b"\xBF\xAC\xCC\xE5-GB2312",  // SimKai-GB2312
        b"\xB7\xC2\xCB\xCE-GB2312",  // SimFang-GB2312
        b"\xC1\xA5\xCA\xE9",         // SimLi
        b"\xD0\xC2\xCB\xCE",         // NSimSun
        b"\xB7\xC2\xCB\xCE\xCC\xE5", // SimFang variant
        b"\xD0\xA1\xB1\xEA\xCB\xCE", // XiaoBiaoSong
    ];
    GBK_CHINESE_NAMES.contains(&raw_name)
}

fn parse_vertical_metrics(
    doc: &Document,
    vert_desc: Option<&Dictionary>,
) -> (HashMap<u32, (f64, f64)>, HashMap<u32, f64>, (f64, f64)) {
    let mut vm = HashMap::new();
    let mut vvy = HashMap::new();
    let mut dw2 = (0.880, -1.0);
    let Some(df) = vert_desc else {
        return (vm, vvy, dw2);
    };
    if let Some(Object::Array(arr)) = df.get(b"DW2").ok().and_then(|o| deref(doc, o)) {
        let v: Vec<f64> =
            arr.iter().filter_map(|o| deref(doc, o).and_then(num).or_else(|| num(o))).collect();
        if v.len() >= 2 {
            dw2 = (v[0] / 1000.0, v[1] / 1000.0);
        }
    }
    if let Some(Object::Array(w2)) = df.get(b"W2").ok().and_then(|o| deref(doc, o)) {
        let mut i = 0;
        while i < w2.len() {
            let c0 = match w2.get(i).and_then(|o| deref(doc, o)).and_then(num) {
                Some(v) => v.max(0.0) as u32,
                None => break,
            };
            match w2.get(i + 1).and_then(|o| deref(doc, o)) {
                Some(Object::Array(list)) => {
                    let vals: Vec<f64> =
                        list.iter().filter_map(|o| deref(doc, o).and_then(num)).collect();
                    for (j, t) in vals.chunks(3).enumerate() {
                        if t.len() < 3 {
                            break;
                        }
                        let cid = c0.saturating_add(j as u32).min(MAX_CID);
                        vm.insert(cid, (t[0] / 1000.0, t[1] / 1000.0));
                        let vy = t[2] / 1000.0;
                        if (vy - dw2.0).abs() > 1e-9 {
                            vvy.insert(cid, vy);
                        }
                    }
                    i += 2;
                }
                _ => {
                    let c1 = w2.get(i + 1).and_then(|o| deref(doc, o)).and_then(num);
                    let w1y = w2.get(i + 2).and_then(|o| deref(doc, o)).and_then(num);
                    let v1x = w2.get(i + 3).and_then(|o| deref(doc, o)).and_then(num);
                    let v1y = w2.get(i + 4).and_then(|o| deref(doc, o)).and_then(num);
                    if let (Some(c1), Some(w1y), Some(v1x)) = (c1, w1y, v1x) {
                        let c1 = (c1.max(0.0) as u32).min(MAX_CID);
                        let vy = v1y.map(|v| v / 1000.0).unwrap_or(dw2.0);
                        for cid in c0..=c1 {
                            vm.insert(cid, (w1y / 1000.0, v1x / 1000.0));
                            if (vy - dw2.0).abs() > 1e-9 {
                                vvy.insert(cid, vy);
                            }
                        }
                    }
                    i += 5;
                }
            }
        }
    }
    (vm, vvy, dw2)
}

#[allow(clippy::too_many_arguments)]
fn populate_fallback_afm_widths(
    doc: &Document,
    font: &Dictionary,
    fd: Option<&Dictionary>,
    base_font_name: &str,
    lower: &str,
    family: u8,
    bold: bool,
    italic: bool,
    has_glyph_program: bool,
    glyph_names: &HashMap<u32, String>,
    encoding: &HashMap<u32, char>,
    widths: &mut HashMap<u32, f64>,
) {
    let afm_opt = crate::afm::standard_14_widths(base_font_name).or_else(|| {
        if !has_glyph_program
            && !base_font_name.is_empty()
            && fd.and_then(|d| d.get(b"MissingWidth").ok()).is_none()
        {
            Some(crate::afm::fallback_family_widths(family, bold, italic))
        } else {
            None
        }
    });
    let Some(afm) = afm_opt else { return };
    let base_names = named_base_encoding_names(doc, font);
    let is_zapf = lower.contains("zapf") || lower.contains("dingbat");
    let by_char: HashMap<char, f64> = {
        let mut names: Vec<&String> = afm.keys().collect();
        names.sort();
        let mut m = HashMap::new();
        for n in names {
            if let Some(c) = encoding::glyph_to_char(n) {
                m.entry(c).or_insert(afm[n]);
            }
        }
        m
    };
    for code in 0u32..=255 {
        let name = glyph_names
            .get(&code)
            .cloned()
            .or_else(|| base_names.get(&code).cloned())
            .or_else(|| {
                if is_zapf {
                    crate::glyphlist::ZAPF_DINGBATS_NAMES
                        .iter()
                        .find(|(c, _)| *c as u32 == code)
                        .map(|(_, n)| (*n).to_string())
                } else {
                    None
                }
            })
            .or_else(|| {
                crate::type1::STANDARD_ENCODING
                    .iter()
                    .find(|(c, _)| *c as u32 == code)
                    .map(|(_, n)| (*n).to_string())
            });
        if let Some(w) = name.as_deref().and_then(|n| afm.get(n)) {
            widths.insert(code, *w);
            continue;
        }
        if let Some(w) = encoding.get(&code).and_then(|c| by_char.get(c)) {
            widths.insert(code, *w);
        }
    }
}
