/// Magic marker for the trailing extended form-field metadata section (`"FFX2"`).
/// Old parsers (and unit tests that read only the base records) stop after the
/// `count` base records; `SafePdfListings.parseFormFields` detects this magic and
/// reads `(u32 flags, u32 maxLen, u16 optCount, [u16 len + utf8 opt]...)` per field.
pub(crate) const FORM_FIELD_EXT_MAGIC: u32 = 0x4646_5832;

/// Extract display option strings from a field's `/Opt` array (§12.7.4.4 / §12.7.4.2).
fn extract_field_options(doc: &Document, opt_obj: Option<&Object>) -> Vec<(String, String)> {
    let Some(Object::Array(opts)) = opt_obj.and_then(|o| deref(doc, o).or(Some(o))) else {
        return Vec::new();
    };
    let text = |o: &Object| match deref(doc, o).unwrap_or(o) {
        Object::String(s, _) => decode_pdf_text(s),
        Object::Name(n) => String::from_utf8_lossy(n).into_owned(),
        _ => String::new(),
    };
    let mut out = Vec::with_capacity(opts.len());
    for o in opts {
        match deref(doc, o).unwrap_or(o) {
            Object::Array(pair) if pair.len() >= 2 => {
                out.push((text(&pair[0]), text(&pair[1])));
            }
            other => {
                let s = text(other);
                out.push((s.clone(), s));
            }
        }
    }
    out
}

/// Format a field value object (`/V` or `/DV`), honoring `/I` over `/V` and
/// mapping export values to display values for Choice fields (Item 9).
fn resolve_field_display_value(
    doc: &Document,
    id: ObjectId,
    is_choice: bool,
    options: &[(String, String)],
) -> String {
    if is_choice && !options.is_empty() {
        // §12.7.4.4 / pdf.js annotation.js:4080-4154: `/I` takes precedence over `/V`.
        if let Some(Object::Array(indices)) =
            field_attr(doc, id, b"I").and_then(|o| deref(doc, o).or(Some(o)))
        {
            let selected: Vec<String> = indices
                .iter()
                .filter_map(|o| deref(doc, o).or(Some(o)).and_then(num))
                .filter_map(|idx| {
                    let i = idx as usize;
                    options.get(i).map(|(_, disp)| disp.clone())
                })
                .collect();
            if !selected.is_empty() {
                return selected.join(", ");
            }
        }
    }
    let val_obj = field_attr(doc, id, b"V")
        .or_else(|| field_attr(doc, id, b"DV"))
        .and_then(|o| deref(doc, o).or(Some(o)));
    let raw = match val_obj {
        Some(Object::String(s, _)) => decode_pdf_text(s),
        Some(Object::Name(n)) => String::from_utf8_lossy(n).into_owned(),
        Some(Object::Array(arr)) => arr
            .iter()
            .filter_map(|x| match deref(doc, x).unwrap_or(x) {
                Object::String(s, _) => Some(decode_pdf_text(s)),
                Object::Name(n) => Some(String::from_utf8_lossy(n).into_owned()),
                _ => None,
            })
            .collect::<Vec<_>>()
            .join(", "),
        _ => String::new(),
    };
    if is_choice && !raw.is_empty() && !options.is_empty() {
        if let Some((_, disp)) = options.iter().find(|(exp, disp)| exp == &raw || disp == &raw) {
            return disp.clone();
        }
    }
    raw
}

/// On-state name for a button widget from its `/AP /N` subdictionary.
fn button_on_state_name(doc: &Document, dict: &Dictionary) -> Option<Vec<u8>> {
    dict.get(b"AP")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|ap| ap.get(b"N").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|states| states.iter().map(|(k, _)| k.clone()).find(|k| k.as_slice() != b"Off"))
}

pub(crate) fn list_form_fields(handle: i64, page_index: i32) -> Option<Vec<u8>> {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    if crate::xfa::is_dynamic_xfa(doc) {
        return crate::xfa::list_xfa_form_fields_buf(doc, page_index);
    }
    let page_id = nth_page_id(doc, page_index)?;
    let base = page_base_matrix(doc, page_id);
    let oc = OcConfig::from_doc(doc);

    // Base fields: (widgetId, typeCode, rect, name, value, checked)
    // Extended meta: (flags, maxLen, displayOptions)
    let mut fields: Vec<(i64, u8, [f64; 4], String, String, u8)> = Vec::new();
    let mut metas: Vec<(u32, u32, Vec<String>)> = Vec::new();

    if let Some(Object::Array(annots)) = doc
        .get_dictionary(page_id)
        .ok()
        .and_then(|d| d.get(b"Annots").ok())
        .and_then(|o| deref(doc, o))
    {
        for a in annots {
            let id = match a.as_reference() {
                Ok(id) => id,
                Err(_) => continue,
            };
            let dict = match doc.get_dictionary(id) {
                Ok(d) => d,
                Err(_) => continue,
            };
            let is_widget = dict
                .get(b"Subtype")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_name().ok())
                == Some(b"Widget".as_ref());
            if !is_widget {
                continue;
            }
            // Item 9: filter Hidden / NoView widgets from interactive form overlay.
            if !annot_visible_on_screen_with(&oc, doc, dict) {
                continue;
            }
            let Some(ft) = field_attr(doc, id, b"FT")
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_name().ok())
            else {
                continue;
            };
            let flags = inherited_num(doc, id, b"Ff").unwrap_or(0.0) as u32;
            let max_len = inherited_num(doc, id, b"MaxLen").unwrap_or(0.0).max(0.0) as u32;
            // Item 9: classify Pushbutton (1<<16 -> 6) and Radio (1<<15 -> 5)
            // distinctly from Checkbox (1), and Signature (4).
            let type_code = match ft {
                b"Tx" => 0u8,
                b"Btn" => {
                    if flags & (1 << 16) != 0 {
                        6u8 // Pushbutton
                    } else if flags & (1 << 15) != 0 {
                        5u8 // Radio button
                    } else {
                        1u8 // Checkbox
                    }
                }
                b"Ch" => 2u8,
                b"Sig" => 4u8,
                _ => 3u8,
            };
            let rect = match dict.get(b"Rect").ok().and_then(|o| read_rect(doc, o)) {
                Some(r) => {
                    let n = normalize_rect(r);
                    let (dx0, dy0) = transform(&base, n[0], n[1]);
                    let (dx1, dy1) = transform(&base, n[2], n[3]);
                    normalize_rect([dx0, dy0, dx1, dy1])
                }
                None => continue,
            };
            let name = full_field_name(doc, id);
            let opt_pairs = extract_field_options(doc, field_attr(doc, id, b"Opt"));
            let mut value = if type_code == 6 {
                // Pushbutton caption from /MK /CA if available.
                dict.get(b"MK")
                    .ok()
                    .and_then(|o| deref(doc, o))
                    .and_then(|o| o.as_dict().ok())
                    .and_then(|mk| mk.get(b"CA").ok())
                    .and_then(|o| deref(doc, o).or(Some(o)))
                    .and_then(|o| o.as_str().ok())
                    .map(decode_pdf_text)
                    .unwrap_or_default()
            } else {
                resolve_field_display_value(doc, id, type_code == 2, &opt_pairs)
            };
            if type_code != 6 && value.is_empty() && field_attr(doc, id, b"V").is_none() {
                if let Some(v) =
                    crate::xfa::hybrid_field_display_value(doc, &name, type_code == 2, &opt_pairs)
                {
                    value = v;
                }
            }
            let checked = if type_code == 1 || type_code == 5 {
                match dict
                    .get(b"AS")
                    .ok()
                    .and_then(|o| deref(doc, o).or(Some(o)))
                    .and_then(|o| o.as_name().ok())
                {
                    Some(s) => (s != b"Off") as u8,
                    None => {
                        if let Some(on_state) = button_on_state_name(doc, dict) {
                            (value.as_bytes() == on_state.as_slice()) as u8
                        } else {
                            (!value.is_empty() && value != "Off") as u8
                        }
                    }
                }
            } else {
                0
            };
            let display_opts: Vec<String> = if type_code == 2 {
                opt_pairs.into_iter().map(|(_, d)| d).collect()
            } else {
                Vec::new()
            };
            fields.push((encode_id(id), type_code, rect, name, value, checked));
            metas.push((flags, max_len, display_opts));
        }
    }

    let mut buf = Vec::new();
    buf.extend_from_slice(&(fields.len() as u32).to_le_bytes());
    for (id, tc, rect, name, value, checked) in fields {
        buf.extend_from_slice(&id.to_le_bytes());
        buf.push(tc);
        for v in rect {
            buf.extend_from_slice(&(v as f32).to_le_bytes());
        }
        for s in [&name, &value] {
            let b = s.as_bytes();
            let len = b.len().min(u16::MAX as usize);
            buf.extend_from_slice(&(len as u16).to_le_bytes());
            buf.extend_from_slice(&b[..len]);
        }
        buf.push(checked);
    }
    // Trailing extended metadata section (Item 9): flags, maxLen, and choice options.
    buf.extend_from_slice(&FORM_FIELD_EXT_MAGIC.to_le_bytes());
    for (flags, max_len, opts) in metas {
        buf.extend_from_slice(&flags.to_le_bytes());
        buf.extend_from_slice(&max_len.to_le_bytes());
        let opt_cnt = opts.len().min(u16::MAX as usize);
        buf.extend_from_slice(&(opt_cnt as u16).to_le_bytes());
        for opt in opts.into_iter().take(opt_cnt) {
            let b = opt.as_bytes();
            let len = b.len().min(u16::MAX as usize);
            buf.extend_from_slice(&(len as u16).to_le_bytes());
            buf.extend_from_slice(&b[..len]);
        }
    }
    Some(buf)
}

/// Set the AcroForm `/NeedAppearances` flag on either an indirect OR inline
/// `/AcroForm` dictionary (Item 12).
pub(crate) fn set_need_appearances(doc: &mut Document) {
    let root_id = match doc.trailer.get(b"Root").ok().and_then(|o| o.as_reference().ok()) {
        Some(id) => id,
        None => return,
    };
    let acro_ref = doc
        .get_dictionary(root_id)
        .ok()
        .and_then(|c| c.get(b"AcroForm").ok())
        .and_then(|o| o.as_reference().ok());
    if let Some(id) = acro_ref {
        if let Ok(af) = doc.get_dictionary_mut(id) {
            af.set("NeedAppearances", Object::Boolean(true));
        }
    } else if let Ok(cat) = doc.get_dictionary_mut(root_id) {
        if let Ok(Object::Dictionary(af)) = cat.get_mut(b"AcroForm") {
            af.set("NeedAppearances", Object::Boolean(true));
        }
    }
}

/// Build the content stream for a text field's `/N` appearance, honoring
/// alignment (`/Q`: 0 left, 1 center, 2 right — including on comb fields!),
/// multiline wrapping, comb cells, and `/DA` font/size/colour.
#[cfg(test)]
#[allow(clippy::too_many_arguments)]
fn build_text_appearance(
    value: &str,
    w: f64,
    h: f64,
    size: f64,
    font: &[u8],
    argb: u32,
    quadding: i64,
    multiline: bool,
    comb: bool,
    max_len: usize,
) -> Vec<u8> {
    build_text_appearance_inner(value, w, h, size, font, argb, quadding, multiline, comb, max_len, false)
}

#[allow(clippy::too_many_arguments)]
fn build_text_appearance_inner(
    value: &str,
    w: f64,
    h: f64,
    size: f64,
    font: &[u8],
    argb: u32,
    quadding: i64,
    multiline: bool,
    comb: bool,
    max_len: usize,
    unicode_hex: bool,
) -> Vec<u8> {
    let char_w = size * if unicode_hex { 0.6 } else { 0.5 };
    let (r, g, b) = argb_rgb(argb);
    let mut body = String::new();
    body.push_str(&format!(
        "q {r:.3} {g:.3} {b:.3} rg BT /{} {size:.3} Tf ",
        String::from_utf8_lossy(font)
    ));
    let encode_tj = |s: &str| -> String {
        if unicode_hex {
            format!("{} Tj ", format_pdf_hex_utf16(s))
        } else {
            format!("({}) Tj ", escape_pdf_literal(s))
        }
    };

    if comb && !multiline && max_len > 0 {
        let cell_w = w / max_len as f64;
        let base_y = centered_baseline(h, size);
        let chars: Vec<char> = value.chars().take(max_len).collect();
        // Item 15 / pdf.js annotation.js:3158-3164: honour /Q alignment on comb fields.
        let start_cell = match quadding {
            1 => (max_len.saturating_sub(chars.len())) / 2,
            2 => max_len.saturating_sub(chars.len()),
            _ => 0,
        };
        for (i, ch) in chars.into_iter().enumerate() {
            let cx = (start_cell + i) as f64 * cell_w + (cell_w - char_w) / 2.0;
            body.push_str(&format!(
                "1 0 0 1 {cx:.2} {base_y:.2} Tm {}",
                encode_tj(&ch.to_string())
            ));
        }
    } else if multiline {
        let value = value.replace("\r\n", "\n");
        let leading = size * 1.15;
        let max_chars = ((w - 4.0) / char_w).floor().max(1.0) as usize;
        let mut lines: Vec<String> = Vec::new();
        for raw in value.split(['\n', '\r']) {
            if raw.is_empty() {
                lines.push(String::new());
                continue;
            }
            let mut cur = String::new();
            for word in raw.split(' ') {
                if cur.is_empty() {
                    cur = word.to_string();
                } else if cur.chars().count() + 1 + word.chars().count() <= max_chars {
                    cur.push(' ');
                    cur.push_str(word);
                } else {
                    lines.push(std::mem::take(&mut cur));
                    cur = word.to_string();
                }
            }
            lines.push(cur);
        }
        let mut y = h - size - 2.0;
        for line in lines {
            let x = aligned_x(&line, w, char_w, quadding);
            body.push_str(&format!("1 0 0 1 {x:.2} {y:.2} Tm {}", encode_tj(&line)));
            y -= leading;
            if y < -size {
                break;
            }
        }
    } else {
        let x = aligned_x(value, w, char_w, quadding);
        let y = centered_baseline(h, size);
        body.push_str(&format!("1 0 0 1 {x:.2} {y:.2} Tm {}", encode_tj(value)));
    }
    body.push_str("ET Q");
    body.into_bytes()
}

fn centered_baseline(h: f64, size: f64) -> f64 {
    const ASCENDER: f64 = 0.718;
    const DESCENDER: f64 = 0.207;
    (h - (ASCENDER + DESCENDER) * size) / 2.0 + DESCENDER * size
}

fn aligned_x(line: &str, w: f64, char_w: f64, quadding: i64) -> f64 {
    let text_w = line.chars().count() as f64 * char_w;
    match quadding {
        1 => ((w - text_w) / 2.0).max(2.0),
        2 => (w - text_w - 2.0).max(2.0),
        _ => 2.0,
    }
}

fn field_font_size(da_size: f64, h: f64) -> f64 {
    if da_size > 0.0 {
        da_size
    } else {
        (h - 4.0).clamp(6.0, 14.0)
    }
}

/// Item 15: Width-aware auto-sizing when `da_size == 0` on single-line fields.
fn field_font_size_fit(da_size: f64, w: f64, h: f64, value: &str, multiline: bool) -> f64 {
    let base = field_font_size(da_size, h);
    if da_size > 0.0 || multiline || value.is_empty() {
        return base;
    }
    let n = value.chars().count().max(1) as f64;
    let max_by_width = ((w - 4.0).max(4.0) / (0.52 * n)).clamp(6.0, 14.0);
    base.min(max_by_width)
}

pub(crate) fn need_appearances(doc: &Document) -> bool {
    acroform(doc)
        .and_then(|af| af.get(b"NeedAppearances").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_bool().ok())
        .unwrap_or(false)
}

fn widget_attr<'a>(doc: &'a Document, w: &'a Dictionary, key: &[u8]) -> Option<&'a Object> {
    if let Ok(v) = w.get(key) {
        return Some(v);
    }
    field_attr(doc, w.get(b"Parent").ok()?.as_reference().ok()?, key)
}

fn widget_display_value(doc: &Document, w: &Dictionary, choice: bool) -> Option<String> {
    let text = |o: &Object| match deref(doc, o).unwrap_or(o) {
        Object::String(s, _) => decode_pdf_text(s),
        Object::Name(n) => String::from_utf8_lossy(n).into_owned(),
        _ => String::new(),
    };
    let opt_pairs = if choice {
        extract_field_options(doc, widget_attr(doc, w, b"Opt"))
    } else {
        Vec::new()
    };
    if choice && !opt_pairs.is_empty() {
        if let Some(Object::Array(indices)) =
            widget_attr(doc, w, b"I").and_then(|o| deref(doc, o).or(Some(o)))
        {
            let selected: Vec<String> = indices
                .iter()
                .filter_map(|o| deref(doc, o).or(Some(o)).and_then(num))
                .filter_map(|idx| opt_pairs.get(idx as usize).map(|(_, disp)| disp.clone()))
                .collect();
            if !selected.is_empty() {
                return Some(selected.join(", "));
            }
        }
    }
    let v = widget_attr(doc, w, b"V").or_else(|| widget_attr(doc, w, b"DV"))?;
    let value = match deref(doc, v).unwrap_or(v) {
        Object::Array(sel) => sel.iter().map(text).filter(|s| !s.is_empty()).collect::<Vec<_>>().join(", "),
        other => text(other),
    };
    if value.is_empty() {
        return None;
    }
    if !choice {
        return Some(value);
    }
    for (exp, disp) in &opt_pairs {
        if exp == &value {
            return Some(disp.clone());
        }
    }
    Some(value)
}
