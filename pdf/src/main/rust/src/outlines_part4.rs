// PDF §9.6.6.4 TrueType cmap resolution and embedded hmtx/hsbw width extraction.

/// PDF §9.6.6.4 TrueType `cmap` resolution for `CachedKind::Sfnt`.
fn resolve_sfnt_gid_spec(
    fi: &FontInfo,
    face: &ttf_parser::Face,
    code: u32,
    is_symbolic: bool,
    has_encoding: bool,
    base_encoding: Option<&str>,
) -> Option<ttf_parser::GlyphId> {
    let num_glyphs = face.number_of_glyphs();
    let as_gid = |g: u32| -> Option<ttf_parser::GlyphId> {
        if g < num_glyphs as u32 {
            Some(ttf_parser::GlyphId(g as u16))
        } else {
            None
        }
    };

    if fi.two_byte {
        let cid = fi.to_cid(code);
        let gid = match fi.cid_to_gid.as_ref() {
            Some(m) => match m.get(&cid).copied() {
                Some(0) | None => return None,
                Some(g) => g,
            },
            None => cid as u16,
        };
        return as_gid(gid as u32);
    }

    let Some(cmap) = face.tables().cmap else {
        if let Some(name) = fi.glyph_names.get(&code) {
            if let Some(gid) = face.glyph_index_by_name(name) {
                return Some(gid);
            }
            if let Some(gid) = name_as_gid(name).and_then(as_gid) {
                return Some(gid);
            }
        }
        return as_gid(code);
    };

    let has_post_names = face.tables().post.is_some()
        && (1..num_glyphs.min(16)).any(|g| face.glyph_name(ttf_parser::GlyphId(g)).is_some());

    let subtables: Vec<ttf_parser::cmap::Subtable> = cmap.subtables.into_iter().collect();
    let find_sub = |pid: ttf_parser::PlatformId, eid: u16| {
        subtables.iter().copied().find(|st| st.platform_id == pid && st.encoding_id == eid)
    };

    if is_symbolic {
        // PDF §9.6.6.4: symbolic TrueType queries (3,0) Symbol FIRST, then (1,0)
        // MacRoman, directly by raw character code — NEVER via WinAnsi/Standard Unicode.
        if let Some(st) = find_sub(ttf_parser::PlatformId::Windows, 0) {
            if let Some(gid) = st.glyph_index(code).or_else(|| st.glyph_index(0xF000 + code)) {
                return Some(gid);
            }
        }
        if let Some(st) = find_sub(ttf_parser::PlatformId::Macintosh, 0) {
            if let Some(gid) = st.glyph_index(code) {
                return Some(gid);
            }
        }
        for eid in [4u16, 3, 1, 0] {
            if let Some(st) = find_sub(ttf_parser::PlatformId::Unicode, eid) {
                if let Some(gid) = st.glyph_index(code).or_else(|| st.glyph_index(0xF000 + code)) {
                    return Some(gid);
                }
            }
        }
        if let Some(name) = fi.glyph_names.get(&code) {
            if let Some(gid) =
                face.glyph_index_by_name(name).or_else(|| name_as_gid(name).and_then(as_gid))
            {
                return Some(gid);
            }
        }
        if code == 0 && glyph_has_outline(face, ttf_parser::GlyphId(0)) {
            return Some(ttf_parser::GlyphId(0));
        }
        return None;
    }

    // Non-symbolic TrueType (PDF §9.6.6.4, pdf.js fonts.js:3279-3403).
    let base_name_for_code = |c: u32| -> Option<&'static str> {
        let tbl: &[(u8, &str)] = match base_encoding {
            Some("WinAnsiEncoding") => crate::fonts::encoding::WIN_ANSI_NAMES,
            Some("MacRomanEncoding") => crate::glyphlist::MAC_ROMAN_NAMES,
            Some("MacExpertEncoding") => crate::glyphlist::MAC_EXPERT_NAMES,
            Some("ExpertEncoding") => crate::glyphlist::EXPERT_NAMES,
            Some("StandardEncoding") => crate::type1::STANDARD_ENCODING,
            _ => crate::type1::STANDARD_ENCODING,
        };
        tbl.iter().find(|(k, _)| *k as u32 == c).map(|(_, n)| *n)
    };
    let diff_name = fi.glyph_names.get(&code).map(String::as_str);
    let glyph_name = diff_name.or_else(|| base_name_for_code(code));

    let win_uni = find_sub(ttf_parser::PlatformId::Windows, 10)
        .or_else(|| find_sub(ttf_parser::PlatformId::Windows, 1));
    let mac_sub = find_sub(ttf_parser::PlatformId::Macintosh, 0);
    let uni0_sub = find_sub(ttf_parser::PlatformId::Unicode, 4)
        .or_else(|| find_sub(ttf_parser::PlatformId::Unicode, 3))
        .or_else(|| find_sub(ttf_parser::PlatformId::Unicode, 1))
        .or_else(|| find_sub(ttf_parser::PlatformId::Unicode, 0));

    if let Some(dn) = diff_name {
        if dn == ".notdef" {
            return None;
        }
        if win_uni.is_none() && mac_sub.is_none() && uni0_sub.is_some() {
            if let Some(gid) = face.glyph_index_by_name(dn) {
                return Some(gid);
            }
        }
    }

    // 1. (3,1)/(3,10) Microsoft Unicode subtable via glyph name -> AGL Unicode.
    if let Some(st) = win_uni {
        if let Some(gn) = glyph_name {
            let std_name = crate::glyphlist::recover_standard_glyph_name(gn).unwrap_or(gn);
            if let Some(ch) = crate::fonts::encoding::glyph_to_char(std_name) {
                if let Some(gid) = st.glyph_index(ch as u32) {
                    return Some(gid);
                }
            }
        }
        if !has_post_names {
            if let Some(tu) = fi.to_unicode.as_ref().and_then(|m| m.get(&code)) {
                if let Some(ch) = tu.chars().next() {
                    if let Some(gid) = st.glyph_index(ch as u32) {
                        return Some(gid);
                    }
                }
            }
        }
        if let Some(ch) =
            fi.encoding.get(&code).copied().or_else(|| fi.cmap_uni.get(&code).copied())
        {
            if let Some(gid) = st.glyph_index(ch as u32) {
                return Some(gid);
            }
        }
    }

    // 2. (1,0) Macintosh Roman subtable via glyph name -> MacRoman index (fonts.js:3309-3312).
    if let Some(st) = mac_sub {
        if has_encoding {
            if let Some(gn) = glyph_name {
                let std_name = crate::glyphlist::recover_standard_glyph_name(gn).unwrap_or(gn);
                if let Some(mac_code) = crate::glyphlist::mac_roman_code_for_name(std_name) {
                    if let Some(gid) = st.glyph_index(mac_code) {
                        return Some(gid);
                    }
                }
            }
        }
        if let Some(gid) = st.glyph_index(code) {
            return Some(gid);
        }
    }

    // 3. (0,*) Unicode platform subtable.
    if let Some(st) = uni0_sub {
        if let Some(ch) =
            fi.encoding.get(&code).copied().or_else(|| fi.cmap_uni.get(&code).copied())
        {
            if let Some(gid) = st.glyph_index(ch as u32) {
                return Some(gid);
            }
        }
        if let Some(gid) = st.glyph_index(code) {
            return Some(gid);
        }
    }

    // 4. `post` table fallback for any missing non-symbolic charcode (fonts.js:3373-3391).
    if let Some(gn) = glyph_name {
        if let Some(gid) = face.glyph_index_by_name(gn) {
            if gid.0 != 0 {
                return Some(gid);
            }
        }
        if let Some(std_name) = crate::glyphlist::recover_standard_glyph_name(gn) {
            if let Some(gid) = face.glyph_index_by_name(std_name) {
                if gid.0 != 0 {
                    return Some(gid);
                }
            }
        }
        if let Some(gid) = name_as_gid(gn).and_then(as_gid) {
            return Some(gid);
        }
    }

    // 5. (3,0) Symbol subtable as last cmap fallback for mis-flagged fonts.
    if let Some(st) = find_sub(ttf_parser::PlatformId::Windows, 0) {
        if let Some(gid) = st.glyph_index(code).or_else(|| st.glyph_index(0xF000 + code)) {
            return Some(gid);
        }
    }

    // 6. Charcode 0 -> non-empty glyph 0 (fonts.js:3400-3402).
    if code == 0 && glyph_has_outline(face, ttf_parser::GlyphId(0)) {
        return Some(ttf_parser::GlyphId(0));
    }

    None
}

fn glyph_has_outline(face: &ttf_parser::Face, gid: ttf_parser::GlyphId) -> bool {
    struct AnyContour(bool);
    impl ttf_parser::OutlineBuilder for AnyContour {
        fn move_to(&mut self, _: f32, _: f32) {}
        fn line_to(&mut self, _: f32, _: f32) {
            self.0 = true;
        }
        fn quad_to(&mut self, _: f32, _: f32, _: f32, _: f32) {
            self.0 = true;
        }
        fn curve_to(&mut self, _: f32, _: f32, _: f32, _: f32, _: f32, _: f32) {
            self.0 = true;
        }
        fn close(&mut self) {}
    }
    let mut probe = AnyContour(false);
    face.outline_glyph(gid, &mut probe);
    probe.0
}

/// Extract advance widths from an embedded font program (`hmtx` for Sfnt or
/// `hsbw`/`sbw` for Type 1) when `/Widths` is missing.
pub(crate) fn extract_embedded_widths(fi: &FontInfo) -> HashMap<u32, f64> {
    let mut out = HashMap::new();
    let Some(prog) = fi.glyph_program.as_deref() else {
        return out;
    };
    if fi.two_byte {
        return out;
    }
    match prog {
        GlyphProgram::Cached(cp) => match &cp.kind {
            CachedKind::Sfnt {
                data,
                face_index,
                upm,
                is_symbolic,
                has_encoding,
                base_encoding,
            } => {
                if let Ok(face) = ttf_parser::Face::parse(data, *face_index) {
                    for code in 0u32..=255 {
                        if let Some(gid) = resolve_sfnt_gid_spec(
                            fi,
                            &face,
                            code,
                            *is_symbolic,
                            *has_encoding,
                            base_encoding.as_deref(),
                        ) {
                            if let Some(adv) = face.glyph_hor_advance(gid) {
                                out.insert(code, adv as f64 / *upm);
                            }
                        }
                    }
                }
            }
            CachedKind::Type1Lazy(lazy) => {
                for code in 0u32..=255 {
                    let name = fi.glyph_names.get(&code).or_else(|| lazy.encoding.get(&code));
                    if let Some(n) = name {
                        if let Some(w) = lazy.width_by_name(n) {
                            out.insert(code, w);
                        }
                    }
                }
            }
            CachedKind::Cff { .. } => {}
        },
        GlyphProgram::Sfnt { data, upm } => {
            if let Ok(face) = ttf_parser::Face::parse(data, 0) {
                for code in 0u32..=255 {
                    if let Some(gid) = resolve_gid(fi, &face, code) {
                        if let Some(adv) = face.glyph_hor_advance(gid) {
                            out.insert(code, adv as f64 / *upm);
                        }
                    }
                }
            }
        }
        _ => {}
    }
    out
}
