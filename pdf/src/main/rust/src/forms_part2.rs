/// Resolve the rotation (0/90/180/270) of the page containing `wid`: uses
/// optional `/P` when present, else locates the page whose `/Annots` lists `wid`
/// (Item 15: widgets omitting `/P` on rotated pages).
fn widget_page_rotation(doc: &Document, wid: ObjectId) -> i64 {
    if let Some(pid) = doc
        .get_dictionary(wid)
        .ok()
        .and_then(|d| d.get(b"P").ok())
        .and_then(|o| o.as_reference().ok())
    {
        return page_rotation(doc, pid);
    }
    for (_, pid) in doc.get_pages() {
        if let Some(Object::Array(annots)) = doc
            .get_dictionary(pid)
            .ok()
            .and_then(|d| d.get(b"Annots").ok())
            .and_then(|o| deref(doc, o))
        {
            if annots.iter().any(|a| a.as_reference().ok() == Some(wid)) {
                return page_rotation(doc, pid);
            }
        }
    }
    0
}

/// Collect all widget IDs belonging to terminal field `root_id` (falling back
/// to `vec![fallback_id]` for a merged field+widget).
fn field_widget_ids(doc: &Document, root_id: ObjectId, fallback_id: ObjectId) -> Vec<ObjectId> {
    doc.get_dictionary(root_id)
        .ok()
        .and_then(|d| d.get(b"Kids").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_array().ok())
        .map(|kids| kids.iter().filter_map(|k| k.as_reference().ok()).collect::<Vec<_>>())
        .filter(|v: &Vec<ObjectId>| !v.is_empty())
        .unwrap_or_else(|| vec![fallback_id])
}

pub(crate) fn set_text_field(handle: i64, widget_id: i64, value: &str) -> bool {
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = match reg.get_mut(&handle) {
        Some(d) => d,
        None => return false,
    };
    if crate::xfa::is_xfa_field_id(widget_id) {
        return crate::xfa::update_xfa_field_by_id(
            doc,
            widget_id,
            crate::xfa::XfaFieldUpdate::Text(value),
        );
    }
    let id = decode_id(widget_id);
    let root_id = terminal_field_id(doc, id);
    let flags = inherited_num(doc, id, b"Ff").unwrap_or(0.0) as u32;
    let multiline = flags & (1 << 12) != 0; // Ff bit 13
    let comb = flags & (1 << 24) != 0; // Ff bit 25
    let quadding = field_quadding(doc, id);
    let max_len = inherited_num(doc, id, b"MaxLen").unwrap_or(0.0) as usize;
    let da = field_da(doc, id);
    let unicode_hex = !is_win_ansi_representable(value);
    let (da_res, da_font) = if unicode_hex {
        unicode_field_font_resources(value)
    } else {
        let w_dict = doc.get_dictionary(id).ok();
        da_font_resources_for_widget(doc, w_dict, da.font.as_deref())
    };

    let widget_ids = field_widget_ids(doc, root_id, id);
    let widget_rects: Vec<(ObjectId, [f64; 4], i64)> = widget_ids
        .iter()
        .filter_map(|&wid| {
            let r = doc
                .get_dictionary(wid)
                .ok()
                .and_then(|d| d.get(b"Rect").ok())
                .and_then(|o| read_rect(doc, o))
                .map(normalize_rect)?;
            Some((wid, r, widget_page_rotation(doc, wid)))
        })
        .collect();

    let mut aps: Vec<(ObjectId, ObjectId)> = Vec::with_capacity(widget_rects.len());
    for (wid, r, rot) in widget_rects {
        let (w, h, apm) = display_orientation(rot, r[2] - r[0], r[3] - r[1]);
        let size = field_font_size_fit(da.size, w, h, value, multiline);
        let content = build_text_appearance_inner(
            value,
            w,
            h,
            size,
            &da_font,
            da.argb,
            quadding,
            multiline,
            comb,
            max_len,
            unicode_hex,
        );
        aps.push((wid, make_appearance_oriented(doc, w, h, content, da_res.clone(), apm)));
    }

    let set_root = if let Ok(dict) = doc.get_dictionary_mut(root_id) {
        dict.set("V", encode_pdf_text(value));
        true
    } else {
        false
    };
    let mut set_widget = false;
    for (wid, ap_id) in &aps {
        if let Ok(dict) = doc.get_dictionary_mut(*wid) {
            let mut ap = Dictionary::new();
            ap.set("N", Object::Reference(*ap_id));
            dict.set("AP", Object::Dictionary(ap));
            set_widget = true;
        }
    }
    if !set_root && !set_widget {
        return false;
    }
    // Item 12: only request /NeedAppearances when we could not write /AP /N.
    if !set_widget {
        set_need_appearances(doc);
    }
    if crate::xfa::has_xfa(doc) {
        let name = full_field_name(doc, id);
        crate::xfa::sync_hybrid_xfa_dataset(doc, &name, value);
    }
    true
}

/// On-state name for a specific widget `wid` (index `kid_idx` in `/Kids`),
/// checking button `/Opt` export array (Item 9) and `/AP /N` states.
fn widget_export_state(
    doc: &Document,
    wid: ObjectId,
    kid_idx: usize,
    opt_exports: &[String],
) -> Vec<u8> {
    if let Some(opt_val) = opt_exports.get(kid_idx) {
        if !opt_val.is_empty() {
            return opt_val.as_bytes().to_vec();
        }
    }
    doc.get_dictionary(wid)
        .ok()
        .and_then(|d| button_on_state_name(doc, d))
        .unwrap_or_else(|| b"Yes".to_vec())
}

pub(crate) fn set_checkbox(handle: i64, widget_id: i64, on: bool) -> bool {
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = match reg.get_mut(&handle) {
        Some(d) => d,
        None => return false,
    };
    if crate::xfa::is_xfa_field_id(widget_id) {
        return crate::xfa::update_xfa_field_by_id(
            doc,
            widget_id,
            crate::xfa::XfaFieldUpdate::Checkbox(on),
        );
    }
    let id = decode_id(widget_id);
    let field_id = terminal_field_id(doc, id);
    let flags = inherited_num(doc, id, b"Ff").unwrap_or(0.0) as u32;

    // Item 9: Pushbuttons (bit 17 = 1<<16) do not hold persistent on/off state.
    if flags & (1 << 16) != 0 {
        return false;
    }
    let is_radio = flags & (1 << 15) != 0;
    let no_toggle_to_off = flags & (1 << 14) != 0;
    let radios_in_unison = flags & (1 << 25) != 0;

    let opt_exports: Vec<String> = extract_field_options(doc, field_attr(doc, id, b"Opt"))
        .into_iter()
        .map(|(exp, _)| exp)
        .collect();

    let sibling_ids: Vec<ObjectId> = if field_id == id {
        Vec::new()
    } else {
        doc.get_dictionary(field_id)
            .ok()
            .and_then(|pd| pd.get(b"Kids").ok())
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_array().ok())
            .map(|kids| kids.iter().filter_map(|k| k.as_reference().ok()).collect())
            .unwrap_or_default()
    };

    let clicked_idx = sibling_ids.iter().position(|&k| k == id).unwrap_or(0);
    let on_state = widget_export_state(doc, id, clicked_idx, &opt_exports);

    // Item 9: Classify radio groups by Ff RADIO bit (1<<15), NOT solely by
    // sibling_ids.len() > 1 (which broke multi-widget checkbox groups).
    if is_radio {
        if !on && no_toggle_to_off {
            // §12.7.4.2 Table 226: NoToggleToOff forbids clearing a selected radio.
            return true;
        }
        let targets: Vec<ObjectId> = if sibling_ids.is_empty() { vec![id] } else { sibling_ids };
        let kid_states: Vec<(ObjectId, Vec<u8>)> = targets
            .iter()
            .enumerate()
            .map(|(idx, &kid)| {
                let k_on = widget_export_state(doc, kid, idx, &opt_exports);
                let selected = if !on {
                    false
                } else if kid == id {
                    true
                } else if radios_in_unison {
                    k_on == on_state
                } else {
                    false
                };
                let state = if selected {
                    doc.get_dictionary(kid)
                        .ok()
                        .and_then(|d| button_on_state_name(doc, d))
                        .unwrap_or(k_on)
                } else {
                    b"Off".to_vec()
                };
                (kid, state)
            })
            .collect();
        for (kid, state) in kid_states {
            if let Ok(kd) = doc.get_dictionary_mut(kid) {
                kd.set("AS", Object::Name(state));
            }
        }
        let v = if on { on_state } else { b"Off".to_vec() };
        if let Ok(pd) = doc.get_dictionary_mut(field_id) {
            pd.set("V", Object::Name(v.clone()));
        }
        if crate::xfa::has_xfa(doc) {
            let name = full_field_name(doc, id);
            let s = String::from_utf8_lossy(&v).into_owned();
            crate::xfa::sync_hybrid_xfa_dataset(doc, &name, &s);
        }
        return true;
    }

    // Checkbox (single widget OR multi-widget checkbox group where all kids
    // share the same checked state).
    let targets: Vec<ObjectId> = if sibling_ids.is_empty() { vec![id] } else { sibling_ids };
    let kid_states: Vec<(ObjectId, Vec<u8>)> = targets
        .iter()
        .enumerate()
        .map(|(idx, &kid)| {
            let st = if on {
                doc.get_dictionary(kid)
                    .ok()
                    .and_then(|d| button_on_state_name(doc, d))
                    .unwrap_or_else(|| widget_export_state(doc, kid, idx, &opt_exports))
            } else {
                b"Off".to_vec()
            };
            (kid, st)
        })
        .collect();
    let mut updated = false;
    for (kid, st) in kid_states {
        if let Ok(dict) = doc.get_dictionary_mut(kid) {
            dict.set("AS", Object::Name(st));
            updated = true;
        }
    }
    let field_v = if on { on_state } else { b"Off".to_vec() };
    if let Ok(dict) = doc.get_dictionary_mut(field_id) {
        dict.set("V", Object::Name(field_v.clone()));
        updated = true;
    }
    if updated && crate::xfa::has_xfa(doc) {
        let name = full_field_name(doc, id);
        let s = String::from_utf8_lossy(&field_v).into_owned();
        crate::xfa::sync_hybrid_xfa_dataset(doc, &name, &s);
    }
    updated
}

pub(crate) fn set_choice_field(handle: i64, widget_id: i64, value: &str) -> bool {
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = match reg.get_mut(&handle) {
        Some(d) => d,
        None => return false,
    };
    if crate::xfa::is_xfa_field_id(widget_id) {
        return crate::xfa::update_xfa_field_by_id(
            doc,
            widget_id,
            crate::xfa::XfaFieldUpdate::Choice(value),
        );
    }
    let id = decode_id(widget_id);
    let root_id = terminal_field_id(doc, id);

    let mut opt_index = None;
    let mut export = value.to_string();
    let mut display = value.to_string();
    let opt_pairs = extract_field_options(doc, field_attr(doc, id, b"Opt"));
    for (i, (exp, disp)) in opt_pairs.iter().enumerate() {
        if disp == value || exp == value {
            opt_index = Some(i);
            export = exp.clone();
            display = disp.clone();
            break;
        }
    }

    let da = field_da(doc, id);
    let unicode_hex = !is_win_ansi_representable(&display);
    let (da_res, da_font) = if unicode_hex {
        unicode_field_font_resources(&display)
    } else {
        let w_dict = doc.get_dictionary(id).ok();
        da_font_resources_for_widget(doc, w_dict, da.font.as_deref())
    };
    let quadding = field_quadding(doc, id);

    // Item 15: regenerate /AP /N on EVERY sibling /Kids widget of this choice
    // field (not just the clicked widget) and resolve rotation even without /P.
    let widget_ids = field_widget_ids(doc, root_id, id);
    let widget_rects: Vec<(ObjectId, [f64; 4], i64)> = widget_ids
        .iter()
        .filter_map(|&wid| {
            let r = doc
                .get_dictionary(wid)
                .ok()
                .and_then(|d| d.get(b"Rect").ok())
                .and_then(|o| read_rect(doc, o))
                .map(normalize_rect)?;
            Some((wid, r, widget_page_rotation(doc, wid)))
        })
        .collect();

    let mut aps: Vec<(ObjectId, ObjectId)> = Vec::with_capacity(widget_rects.len());
    for (wid, r, rot) in widget_rects {
        let (w, h, apm) = display_orientation(rot, r[2] - r[0], r[3] - r[1]);
        let size = field_font_size_fit(da.size, w, h, &display, false);
        let content = build_text_appearance_inner(
            &display,
            w,
            h,
            size,
            &da_font,
            da.argb,
            quadding,
            false,
            false,
            0,
            unicode_hex,
        );
        aps.push((wid, make_appearance_oriented(doc, w, h, content, da_res.clone(), apm)));
    }

    if let Ok(dict) = doc.get_dictionary_mut(root_id) {
        dict.set("V", encode_pdf_text(&export));
        match opt_index {
            Some(i) => {
                dict.set("I", Object::Array(vec![Object::Integer(i as i64)]));
            }
            None => {
                dict.remove(b"I");
            }
        }
    } else {
        return false;
    }
    let mut set_widget = false;
    for (wid, ap_id) in &aps {
        if let Ok(dict) = doc.get_dictionary_mut(*wid) {
            let mut ap = Dictionary::new();
            ap.set("N", Object::Reference(*ap_id));
            dict.set("AP", Object::Dictionary(ap));
            set_widget = true;
        }
    }
    if !set_widget {
        set_need_appearances(doc);
    }
    if crate::xfa::has_xfa(doc) {
        let name = full_field_name(doc, id);
        crate::xfa::sync_hybrid_xfa_dataset(doc, &name, &export);
    }
    true
}

/// Concatenate the visible text of every page, one blank line between pages.
fn all_pages_text(doc: &Document) -> String {
    let mut out = String::new();
    let append_prims = |prims: &[Prim], out: &mut String| {
        let mut last_y = f32::NAN;
        for p in prims {
            if let Prim::Text { text, y, .. } = p {
                if !last_y.is_nan() && (last_y - *y).abs() > 2.0 {
                    out.push('\n');
                }
                out.push_str(text);
                last_y = *y;
            }
        }
    };
    if let Some(n) = crate::xfa::xfa_page_count(doc) {
        for i in 0..n {
            if let Some(pd) = crate::xfa::render_xfa_page(doc, i) {
                append_prims(&pd.prims, &mut out);
            }
            out.push_str("\n\n");
        }
        return out;
    }
    for (_num, page_id) in doc.get_pages() {
        if let Ok(pd) = interpret_page(doc, page_id) {
            append_prims(&pd.prims, &mut out);
        }
        out.push_str("\n\n");
    }
    out
}

pub(crate) fn document_text(handle: i64) -> Option<String> {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    Some(std::thread::scope(|s| {
        match std::thread::Builder::new()
            .name("pdf-text".to_owned())
            .stack_size(crate::docedit::RENDER_STACK_BYTES)
            .spawn_scoped(s, || all_pages_text(doc))
        {
            Ok(h) => match h.join() {
                Ok(r) => r,
                Err(payload) => std::panic::resume_unwind(payload),
            },
            Err(_) => all_pages_text(doc),
        }
    }))
}
