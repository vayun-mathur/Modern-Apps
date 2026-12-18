// Hybrid `/XRefStm` supplementation (Item 1) and `/Pages` tree normalization (Item 7).

/// Item 1: Supplement `doc` with objects referenced only via hybrid-reference
/// `/XRefStm` streams (both on single-revision PDFs and on `/Prev` trailers,
/// both of which `lopdf 0.45` silently skips).
fn supplement_hybrid_xref_streams(bytes: &[u8], doc: &mut Document) {
    let pdf_start = find_pdf_header(bytes);
    let body = &bytes[pdf_start..];
    let mut xref_stm_offsets: Vec<usize> = Vec::new();
    let mut seen = std::collections::HashSet::new();

    if let Ok(off) = doc.trailer.get(b"XRefStm").and_then(|o| o.as_i64()) {
        if off > 0 && (off as usize) < body.len() && seen.insert(off as usize) {
            xref_stm_offsets.push(off as usize);
        }
    }
    for tdict in all_trailer_dicts(body).into_iter().rev() {
        if let Some(off) = int_after_key(&tdict, b"/XRefStm") {
            if off > 0 && off < body.len() && seen.insert(off) {
                xref_stm_offsets.push(off);
            }
        }
    }
    if xref_stm_offsets.is_empty() {
        return;
    }

    let mut type1_to_load: Vec<(u32, u16, usize)> = Vec::new();
    let mut type1_seen = std::collections::HashSet::new();
    let mut added_compressed = false;

    for off in xref_stm_offsets {
        let Some((stm_id, raw)) = slice_indirect_object(body, off) else {
            continue;
        };
        let parsed = parse_objects_from_slices(&[(stm_id, raw)]);
        let Some(Object::Stream(st)) = parsed.get(&stm_id) else {
            continue;
        };
        if !st.dict.has_type(b"XRef") {
            continue;
        }
        let Ok(w_arr) = st.dict.get(b"W").and_then(|o| o.as_array()) else {
            continue;
        };
        if w_arr.len() < 3 {
            continue;
        }
        let w: [usize; 3] = [
            w_arr[0].as_i64().unwrap_or(0).clamp(0, 8) as usize,
            w_arr[1].as_i64().unwrap_or(0).clamp(0, 8) as usize,
            w_arr[2].as_i64().unwrap_or(0).clamp(0, 8) as usize,
        ];
        let stride = w[0] + w[1] + w[2];
        if stride == 0 {
            continue;
        }
        let size = st.dict.get(b"Size").ok().and_then(|o| o.as_i64().ok()).unwrap_or(0).max(0) as u32;
        let index_pairs: Vec<(u32, u32)> = match st.dict.get(b"Index").and_then(|o| o.as_array()) {
            Ok(arr) if arr.len() >= 2 => arr
                .chunks_exact(2)
                .filter_map(|c| {
                    let start = u32::try_from(c[0].as_i64().ok()?).ok()?;
                    let count = u32::try_from(c[1].as_i64().ok()?).ok()?;
                    Some((start, count))
                })
                .collect(),
            _ => vec![(0, size)],
        };
        let decoded = decode_stream_content(doc, &st.dict, &st.content);
        if decoded.is_empty() {
            continue;
        }
        let read_be = |slice: &[u8]| -> u64 {
            slice.iter().fold(0u64, |acc, &b| (acc << 8) | b as u64)
        };
        let mut pos = 0usize;
        for (start, count) in index_pairs {
            for k in 0..count {
                if pos + stride > decoded.len() {
                    break;
                }
                let f0 = if w[0] == 0 { 1 } else { read_be(&decoded[pos..pos + w[0]]) };
                let f1 = read_be(&decoded[pos + w[0]..pos + w[0] + w[1]]);
                let f2 = read_be(&decoded[pos + w[0] + w[1]..pos + stride]);
                pos += stride;
                let obj_num = start.saturating_add(k);
                match f0 {
                    1 => {
                        let gen = f2 as u16;
                        let obj_off = f1 as usize;
                        if obj_off > 0
                            && obj_off < body.len()
                            && !doc.objects.contains_key(&(obj_num, gen))
                            && type1_seen.insert(obj_num)
                        {
                            type1_to_load.push((obj_num, gen, obj_off));
                            doc.reference_table.entries.entry(obj_num).or_insert(
                                lopdf::xref::XrefEntry::Normal {
                                    offset: obj_off as u32,
                                    generation: gen,
                                },
                            );
                        }
                    }
                    2 => {
                        let container = f1 as u32;
                        let idx = f2 as u16;
                        doc.reference_table.entries.entry(obj_num).or_insert(
                            lopdf::xref::XrefEntry::Compressed { container, index: idx },
                        );
                        added_compressed = true;
                    }
                    _ => {}
                }
            }
        }
    }

    if !type1_to_load.is_empty() {
        let mut slices: Vec<((u32, u16), &[u8])> = Vec::with_capacity(type1_to_load.len());
        for (_, _, off) in &type1_to_load {
            if let Some(s) = slice_indirect_object(body, *off) {
                slices.push(s);
            }
        }
        let loaded = parse_objects_from_slices(&slices);
        for (id, obj) in loaded {
            doc.max_id = doc.max_id.max(id.0);
            doc.objects.entry(id).or_insert(obj);
        }
    }

    if added_compressed && doc.trailer.get(b"Encrypt").is_err() && doc.trailer.get(b"Xncrypt").is_err() {
        expand_object_streams(doc);
    }
}

/// Merge ancestor `/Resources` dictionary under child `/Resources` dictionary
/// (pdf.js `Dict.merge` semantics: child wins on colliding resource names).
pub(crate) fn merge_resources_dicts(
    doc: &Document,
    parent: &Dictionary,
    child: &Dictionary,
) -> (Dictionary, bool) {
    let mut out = child.clone();
    let mut changed = false;
    for (cat_key, parent_val) in parent.iter() {
        let p_sub = deref(doc, parent_val).unwrap_or(parent_val);
        match out.get(cat_key).ok().and_then(|o| deref(doc, o).or(Some(o))).cloned() {
            None => {
                out.set(cat_key.clone(), parent_val.clone());
                changed = true;
            }
            Some(Object::Dictionary(mut c_sub)) => {
                if let Object::Dictionary(p_dict) = p_sub {
                    let mut sub_changed = false;
                    for (k, v) in p_dict.iter() {
                        if c_sub.get(k).is_err() {
                            c_sub.set(k.clone(), v.clone());
                            sub_changed = true;
                        }
                    }
                    if sub_changed {
                        out.set(cat_key.clone(), Object::Dictionary(c_sub));
                        changed = true;
                    }
                }
            }
            Some(_) => {}
        }
    }
    (out, changed)
}

/// Item 7: Normalize the `/Pages` tree right after load/decrypt.
pub(crate) fn normalize_page_tree(doc: &mut Document) {
    let Ok(root_id) = doc.trailer.get(b"Root").and_then(|o| o.as_reference()) else {
        return;
    };
    let pages_obj = doc.get_dictionary(root_id).ok().and_then(|c| c.get(b"Pages").ok()).cloned();
    let pages_id = match pages_obj {
        Some(Object::Reference(id)) => id,
        Some(Object::Dictionary(d)) => {
            let id = doc.add_object(Object::Dictionary(d));
            if let Ok(cat) = doc.get_dictionary_mut(root_id) {
                cat.set("Pages", Object::Reference(id));
            }
            id
        }
        _ => return,
    };

    let mut visited = std::collections::HashSet::new();
    normalize_pages_node(doc, pages_id, None, &mut visited, 0);
}

fn normalize_pages_node(
    doc: &mut Document,
    node_id: ObjectId,
    inherited_res: Option<Dictionary>,
    visited: &mut std::collections::HashSet<ObjectId>,
    depth: u32,
) {
    if depth > 64 || !visited.insert(node_id) {
        return;
    }
    let own_res = doc
        .get_dictionary(node_id)
        .ok()
        .and_then(|d| d.get(b"Resources").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_dict().ok())
        .cloned();
    let (merged_res, res_changed) = match (inherited_res.as_ref(), own_res.as_ref()) {
        (Some(p), Some(c)) => {
            let (m, ch) = merge_resources_dicts(doc, p, c);
            (Some(m), ch)
        }
        (Some(p), None) => (Some(p.clone()), false),
        (None, Some(c)) => (Some(c.clone()), false),
        (None, None) => (None, false),
    };

    let kids_entry = doc.get_dictionary(node_id).ok().and_then(|d| d.get(b"Kids").ok()).cloned();
    let (kids_ref_id, kids_arr_opt) = match kids_entry {
        Some(Object::Array(a)) => (None, Some(a)),
        Some(Object::Reference(rid)) => {
            let a = doc.get_object(rid).ok().and_then(|o| o.as_array().ok()).cloned();
            (Some(rid), a)
        }
        _ => (None, None),
    };

    let Some(kids_arr) = kids_arr_opt else {
        let need_type = !matches!(
            doc.get_dictionary(node_id).ok().and_then(|d| d.get(b"Type").ok()),
            Some(Object::Name(n)) if n == b"Page"
        );
        if need_type || res_changed {
            if let Ok(d) = doc.get_dictionary_mut(node_id) {
                if need_type {
                    d.set("Type", name_obj("Page"));
                }
                if res_changed {
                    if let Some(m) = merged_res {
                        d.set("Resources", Object::Dictionary(m));
                    }
                }
            }
        }
        return;
    };

    let need_pages_type = !matches!(
        doc.get_dictionary(node_id).ok().and_then(|d| d.get(b"Type").ok()),
        Some(Object::Name(n)) if n == b"Pages"
    );
    if need_pages_type {
        if let Ok(d) = doc.get_dictionary_mut(node_id) {
            d.set("Type", name_obj("Pages"));
        }
    }

    let mut new_kids = Vec::with_capacity(kids_arr.len());
    let mut kids_modified = false;
    let mut child_ids = Vec::with_capacity(kids_arr.len());

    for kid in kids_arr {
        match kid {
            Object::Reference(kid_id) => {
                if visited.contains(&kid_id) {
                    kids_modified = true;
                    continue;
                }
                new_kids.push(Object::Reference(kid_id));
                child_ids.push(kid_id);
            }
            Object::Dictionary(mut inline_dict) => {
                if inline_dict.get(b"Parent").is_err() {
                    inline_dict.set("Parent", Object::Reference(node_id));
                }
                let kid_id = doc.add_object(Object::Dictionary(inline_dict));
                new_kids.push(Object::Reference(kid_id));
                child_ids.push(kid_id);
                kids_modified = true;
            }
            _ => {
                kids_modified = true;
            }
        }
    }

    if kids_modified {
        if let Some(rid) = kids_ref_id {
            if let Ok(obj) = doc.get_object_mut(rid) {
                *obj = Object::Array(new_kids);
            }
        } else if let Ok(d) = doc.get_dictionary_mut(node_id) {
            d.set("Kids", Object::Array(new_kids));
        }
    }

    for kid_id in child_ids {
        normalize_pages_node(doc, kid_id, merged_res.clone(), visited, depth + 1);
    }
}
