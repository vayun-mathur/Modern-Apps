pub(crate) fn font_info(doc: &Document, font: &lopdf::Dictionary) -> FontInfo {
    // Every one of these may be an indirect reference. An unresolved `/Subtype`
    // silently makes a Type0 font parse as a simple one — 2-byte codes read as
    // single bytes, so the whole string decodes to garbage.
    let subtype =
        font.get(b"Subtype").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_name().ok());
    let mut two_byte = matches!(subtype, Some(b"Type0"));
    let is_type3 = subtype == Some(b"Type3");
    let mut to_unicode: Option<HashMap<u32, String>> =
        font.get(b"ToUnicode").ok().and_then(|o| deref(doc, o)).and_then(|o| match o {
            Object::Stream(s) => Some(cmap::parse(&stream_data(s))),
            Object::Name(n) => {
                let name = String::from_utf8_lossy(n);
                if name == "Identity-H" || name == "Identity-V" {
                    None
                } else {
                    bcmap::load_ucs2_map(&name).map(|m| (*m).clone())
                }
            }
            _ => None,
        });

    // Descendant font dictionary (for Type0 fonts).
    let descendant_dict = font
        .get(b"DescendantFonts")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| match o {
            Object::Array(a) => a.first(),
            _ => None,
        })
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .cloned();

    // Check for non-embedded Chinese fonts misdeclared as /WinAnsiEncoding with
    // GBK-encoded BaseFont names (pdf.js evaluator.js:3243-3282, issue #20489).
    let raw_base_font_bytes: Option<Vec<u8>> = font
        .get(b"BaseFont")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_name().ok())
        .map(|n| n.to_vec());
    let fd_preview =
        font.get(b"FontDescriptor").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok());
    let has_font_file = fd_preview.is_some_and(|d| {
        d.get(b"FontFile").is_ok() || d.get(b"FontFile2").is_ok() || d.get(b"FontFile3").is_ok()
    });
    let mut promoted_gbk = false;
    if !two_byte
        && !is_type3
        && is_misdeclared_gbk_chinese_font(doc, font, raw_base_font_bytes.as_deref(), has_font_file)
    {
        two_byte = true;
        promoted_gbk = true;
    }

    // Type0 /Encoding CMap: Identity-H/V need no code->CID map (code == CID);
    // predefined CMaps load full binary CMap tables from `bcmap` (fonts_part9/10.rs);
    // embedded CMap streams are parsed for code->CID mapping and WMode.
    let mut encoding_cmap: Option<Arc<cmap::EncodingCMap>> = None;
    let mut cmap_wmode: u8 = 0;
    let mut is_identity_encoding = false;
    if promoted_gbk {
        if let Some(cm) = bcmap::load_predefined_cmap("GBK-EUC-H") {
            cmap_wmode = cm.wmode;
            encoding_cmap = Some(cm);
        }
    } else if two_byte {
        match font.get(b"Encoding").ok().and_then(|o| deref(doc, o)) {
            Some(Object::Name(n)) => {
                let name = String::from_utf8_lossy(n);
                if name.ends_with("-V") {
                    cmap_wmode = 1;
                }
                if name == "Identity-H" || name == "Identity-V" {
                    is_identity_encoding = true;
                } else if let Some(cm) = bcmap::load_predefined_cmap(&name) {
                    cmap_wmode = cmap_wmode.max(cm.wmode);
                    encoding_cmap = Some(cm);
                } else if let Some(codespace) = cmap::predefined_codespace(&name) {
                    encoding_cmap = Some(Arc::new(cmap::EncodingCMap {
                        codespace,
                        wmode: cmap_wmode,
                        ..Default::default()
                    }));
                }
            }
            Some(Object::Stream(s)) => {
                let cm = cmap::parse_encoding_cmap(&stream_data(s));
                cmap_wmode = cm.wmode;
                encoding_cmap = Some(Arc::new(cm));
            }
            _ => {
                is_identity_encoding = true;
            }
        }
    }

    // Adobe-{GB1,CNS1,Japan1,Korea1}-UCS2 CID->Unicode fallback when /ToUnicode is absent.
    if two_byte && to_unicode.as_ref().is_none_or(|m| m.is_empty()) {
        let ucs2_name: Option<String> = descendant_dict
            .as_ref()
            .and_then(|df| df.get(b"CIDSystemInfo").ok())
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
            .and_then(|csi| {
                let reg = csi
                    .get(b"Registry")
                    .ok()
                    .and_then(|o| deref(doc, o))
                    .and_then(|o| o.as_str().ok())
                    .map(|b| String::from_utf8_lossy(b).into_owned())?;
                let ord = csi
                    .get(b"Ordering")
                    .ok()
                    .and_then(|o| deref(doc, o))
                    .and_then(|o| o.as_str().ok())
                    .map(|b| String::from_utf8_lossy(b).into_owned())?;
                if reg == "Adobe" && matches!(ord.as_str(), "GB1" | "CNS1" | "Japan1" | "Korea1") {
                    Some(format!("Adobe-{ord}-UCS2"))
                } else {
                    None
                }
            });
        if let Some(ref uname) = ucs2_name {
            if let Some(ucs2) = bcmap::load_ucs2_map(uname) {
                if is_identity_encoding && encoding_cmap.is_none() {
                    // For Identity-H/V, code == CID, so UCS2 maps code -> Unicode directly.
                    to_unicode = Some((*ucs2).clone());
                } else if let Some(ref cm) = encoding_cmap {
                    if cm.cid_to_unicode.is_none() {
                        let mut cloned = (**cm).clone();
                        cloned.cid_to_unicode = Some(ucs2);
                        encoding_cmap = Some(Arc::new(cloned));
                    }
                }
            }
        }
    }

    // WMode: 0 horizontal (default), 1 vertical. Detect from Type0 font dict and descendant.
    let wmode: u8 = font
        .get(b"WMode")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(num)
        .map(|v| if v >= 1.0 { 1 } else { 0 })
        .unwrap_or(0) as u8;
    let desc_wmode: u8 = font
        .get(b"DescendantFonts")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| match o {
            Object::Array(a) => a.first(),
            _ => None,
        })
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|d| d.get(b"WMode").ok())
        .and_then(|o| deref(doc, o))
        .and_then(num)
        .map(|v| if v >= 1.0 { 1 } else { 0 })
        .unwrap_or(wmode);
    let effective_wmode = desc_wmode.max(wmode).max(cmap_wmode);

    // CIDToGIDMap & Type 3 glyph data.
    let cid_to_gid = parse_cid_to_gid_map(doc, descendant_dict.as_ref());
    let t3 = if is_type3 { build_type3_font_data(doc, font) } else { None };

    let (mut widths, default_width) = if two_byte {
        cid_widths(doc, font)
    } else if is_type3 {
        let fm_scale = t3.as_ref().map(|t| t.font_matrix[0]).unwrap_or(0.001);
        type3_widths(doc, font, fm_scale)
    } else {
        simple_widths(doc, font)
    };

    // Vertical metrics /W2 + /DW2 for WMode 1 (PDF 9.7.4.3).
    let (vert_map, vert_vy, default_vert) = parse_vertical_metrics(doc, descendant_dict.as_ref());
    if !vert_vy.is_empty() {
        let mut cm = encoding_cmap.as_deref().cloned().unwrap_or_else(|| cmap::EncodingCMap {
            wmode: effective_wmode,
            identity_two_byte: true,
            ..Default::default()
        });
        cm.vertical_vy = vert_vy;
        encoding_cmap = Some(Arc::new(cm));
    }

    let (encoding, builtin_first) =
        if two_byte { (HashMap::new(), false) } else { encoding::build(doc, font) };
    let cmap_uni = if two_byte || is_type3 {
        HashMap::new()
    } else {
        let mut m = ttf_code_map(doc, font);
        // Fall back to the embedded font program's built-in encoding for
        // symbolic/subset fonts that lack /ToUnicode and a TrueType cmap.
        if m.is_empty() {
            let t1 = type1_builtin_encoding(doc, font);
            if !t1.is_empty() {
                m = t1;
            } else {
                let cff = cff_builtin_encoding(doc, font);
                if !cff.is_empty() {
                    m = cff;
                }
            }
        }
        m
    };

    // PDF 9.6.6.1 resolution order for a symbolic font with no /Encoding and no
    // /BaseEncoding: the font program's BUILT-IN encoding outranks any implicit
    // base encoding. `encoding::build` left the base empty in that case, so
    // `encoding` currently holds only /Differences (which always wins) and the
    // built-in map in `cmap_uni` is consulted next by `push_code`. WinAnsi is
    // backfilled only for codes neither covers, so a font whose symbolic flag is
    // set spuriously and whose program yields no built-in encoding still decodes.
    let mut encoding = encoding;
    if builtin_first {
        for (code, ch) in encoding::win_ansi() {
            if !encoding.contains_key(&code) && !cmap_uni.contains_key(&code) {
                encoding.insert(code, ch);
            }
        }
    }

    // --- Font style detection for bold/italic synthesis ---
    let base_font_name = font
        .get(b"BaseFont")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_name().ok())
        .map(|n| String::from_utf8_lossy(n).to_string())
        .or_else(|| {
            // Try descendant for Type0
            font.get(b"DescendantFonts")
                .ok()
                .and_then(|o| deref(doc, o))
                .and_then(|o| match o {
                    Object::Array(a) => a.first(),
                    _ => None,
                })
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_dict().ok())
                .and_then(|d| d.get(b"BaseFont").ok())
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_name().ok())
                .map(|n| String::from_utf8_lossy(n).to_string())
        })
        .unwrap_or_default();

    let fd = font
        .get(b"FontDescriptor")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .cloned()
        .or_else(|| {
            // For Type0, try descendant's FontDescriptor
            font.get(b"DescendantFonts")
                .ok()
                .and_then(|o| deref(doc, o))
                .and_then(|o| match o {
                    Object::Array(a) => a.first(),
                    _ => None,
                })
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_dict().ok())
                .and_then(|d| d.get(b"FontDescriptor").ok())
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_dict().ok())
                .cloned()
        });

    let lower = base_font_name.to_lowercase();
    let (bold, italic, family) = detect_style_and_family(doc, fd.as_ref(), &lower);

    // --- Embedded glyph outline program (real font rendering) ---
    let enc_obj_for_prog = font.get(b"Encoding").ok().and_then(|o| deref(doc, o));
    let base_enc_name = match &enc_obj_for_prog {
        Some(Object::Name(n)) => Some(String::from_utf8_lossy(n).into_owned()),
        Some(Object::Dictionary(d)) => d
            .get(b"BaseEncoding")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_name().ok())
            .map(|n| String::from_utf8_lossy(n).into_owned()),
        _ => None,
    };
    let enc_diffs_map = if two_byte || is_type3 {
        HashMap::new()
    } else {
        crate::outlines::encoding_differences(doc, font)
    };
    let has_encoding = base_enc_name.is_some() || !enc_diffs_map.is_empty();
    let (sym_flag, nonsym_flag) = encoding::font_symbolic_flags(doc, font);
    let effective_symbolic =
        if subtype == Some(b"TrueType") && sym_flag && nonsym_flag && !enc_diffs_map.is_empty() {
            false
        } else {
            sym_flag
        };

    // Type 3 fonts draw via CharProc streams, not outline programs.
    let glyph_program = if is_type3 {
        None
    } else {
        crate::outlines::build_glyph_program_for_font(
            doc,
            font,
            fd.as_ref(),
            &base_font_name,
            effective_symbolic,
            has_encoding,
            base_enc_name.clone(),
        )
    };

    // Non-embedded CIDFontType2 + Identity-H/V standard fonts without /ToUnicode:
    // synthesize standard-font GID -> Unicode map (pdf.js fonts.js:1413-1536).
    if two_byte
        && glyph_program.is_none()
        && is_identity_encoding
        && to_unicode.as_ref().is_none_or(|m| m.is_empty())
    {
        let desc_is_cid2 = descendant_dict
            .as_ref()
            .and_then(|df| df.get(b"Subtype").ok())
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_name().ok())
            == Some(b"CIDFontType2");
        if desc_is_cid2 {
            if let Some(std_map) =
                crate::glyphlist::standard_font_cid_to_unicode(&base_font_name, cid_to_gid.as_ref())
            {
                to_unicode = Some(std_map);
            }
        }
    }

    let glyph_names = if two_byte || is_type3 {
        HashMap::new()
    } else {
        let mut m = if glyph_program.as_ref().is_some_and(|p| p.is_name_keyed()) {
            named_base_encoding_names(doc, font)
        } else {
            HashMap::new()
        };
        m.extend(enc_diffs_map);
        m
    };

    // --- Standard-14 & non-embedded metrics fallback ---
    if !two_byte && !is_type3 && widths.is_empty() {
        populate_fallback_afm_widths(
            doc,
            font,
            fd.as_ref(),
            &base_font_name,
            &lower,
            family,
            bold,
            italic,
            glyph_program.is_some(),
            &glyph_names,
            &encoding,
            &mut widths,
        );
    }

    let mut fi = FontInfo {
        two_byte,
        wmode: effective_wmode,
        vertical_metrics: Arc::new(vert_map),
        default_vertical: default_vert,
        cid_to_gid: cid_to_gid.map(Arc::new),
        to_unicode: to_unicode.map(Arc::new),
        encoding: Arc::new(encoding),
        cmap_uni: Arc::new(cmap_uni),
        cmap: encoding_cmap,
        widths: Arc::new(widths),
        default_width,
        t3,
        style: FontStyle { bold, italic },
        family,
        base_font: base_font_name,
        glyph_program: glyph_program.map(Arc::new),
        glyph_names: Arc::new(glyph_names),
    };

    // Embedded font missing `/Widths`: recover advance widths from embedded
    // `hmtx` (Sfnt) or `hsbw`/`sbw` (Type 1) so spacing matches the font program.
    if !fi.two_byte && !is_type3 && fi.widths.is_empty() && fi.glyph_program.is_some() {
        let embedded_w = crate::outlines::extract_embedded_widths(&fi);
        if !embedded_w.is_empty() {
            fi.widths = Arc::new(embedded_w);
        }
    }

    fi
}
