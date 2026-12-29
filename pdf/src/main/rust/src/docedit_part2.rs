/// Flatten a multi-level `/Pages` tree or indirect `/Kids` array into a flat
/// list of page object IDs directly under `pages_id` (Item 18).
fn prepare_flat_kids_for_edit(doc: &mut Document, pages_id: ObjectId) -> Option<Vec<ObjectId>> {
    let direct_leaf_kids: Option<Vec<ObjectId>> = doc
        .get_dictionary(pages_id)
        .ok()
        .and_then(|d| d.get(b"Kids").ok())
        .and_then(|o| o.as_array().ok())
        .and_then(|a| {
            let mut ids = Vec::with_capacity(a.len());
            for item in a {
                let id = item.as_reference().ok()?;
                let d = doc.get_dictionary(id).ok()?;
                if d.get(b"Kids").is_ok() {
                    return None;
                }
                ids.push(id);
            }
            Some(ids)
        });
    if let Some(ids) = direct_leaf_kids {
        return Some(ids);
    }
    let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();
    let empty_map: HashMap<ObjectId, ObjectId> = HashMap::new();
    let attrs: Vec<(ObjectId, FlattenedPageAttrs)> = page_ids
        .iter()
        .map(|&pid| (pid, collect_flattened_attrs(doc, pid, &empty_map)))
        .collect();
    for (pid, a) in &attrs {
        apply_flattened_attrs(doc, *pid, pages_id, a);
    }
    let kids_objs: Vec<Object> = page_ids.iter().map(|&id| Object::Reference(id)).collect();
    if let Ok(pages) = doc.get_dictionary_mut(pages_id) {
        pages.set("Kids", Object::Array(kids_objs));
        pages.set("Count", Object::Integer(page_ids.len() as i64));
    }
    Some(page_ids)
}

/// Every object id referenced from the trailer or from any object in `doc`.
///
/// References are collected, not followed, so this cannot loop on a cyclic graph.
/// Used to decide whether an object that has just been detached is now unreachable.
pub(crate) fn referenced_object_ids(doc: &Document) -> std::collections::HashSet<ObjectId> {
    fn walk(obj: &Object, out: &mut std::collections::HashSet<ObjectId>) {
        match obj {
            Object::Reference(id) => {
                out.insert(*id);
            }
            Object::Array(a) => a.iter().for_each(|o| walk(o, out)),
            Object::Dictionary(d) => d.iter().for_each(|(_, v)| walk(v, out)),
            Object::Stream(s) => s.dict.iter().for_each(|(_, v)| walk(v, out)),
            _ => {}
        }
    }
    let mut out = std::collections::HashSet::new();
    for (_, v) in doc.trailer.iter() {
        walk(v, &mut out);
    }
    for obj in doc.objects.values() {
        walk(obj, &mut out);
    }
    out
}

/// Whether the document has any redaction annotations pending.
pub(crate) fn has_redactions(handle: i64) -> bool {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = match reg.get(&handle) {
        Some(d) => d,
        None => return false,
    };
    for page_id in doc.get_pages().values().copied() {
        if let Some(Object::Array(annots)) = doc
            .get_dictionary(page_id)
            .ok()
            .and_then(|d| d.get(b"Annots").ok())
            .and_then(|o| deref(doc, o))
        {
            for a in annots {
                if let Some(dict) = a.as_reference().ok().and_then(|id| doc.get_dictionary(id).ok()) {
                    if matches!(dict.get(b"PdfRedact"), Ok(Object::Boolean(true))) {
                        return true;
                    }
                }
            }
        }
    }
    false
}

/// Remove content under redaction annotations and cover the region with black,
/// then delete the annotations. Returns whether any redaction was applied.
///
/// SECURITY LIMITATION — this is NOT a true redaction. `redact_operations`
/// removes only text-showing operators whose ORIGIN falls inside a rect, using an
/// approximate advance, so it does not remove images, inline images, form
/// XObjects, shadings or vector artwork; nor text that starts outside the rect
/// and runs into it. For all of those the black rectangle only COVERS the
/// content, which remains extractable from the saved file. Anything relying on
/// this for confidentiality needs content-level removal per §12.5.6.24 first.
///
/// What IS guaranteed: the operators this does drop are gone from the file, not
/// merely hidden — the pre-redaction content stream is detached and, when nothing
/// else references it, deleted, so `save_document` cannot ship it.
///
/// Refuses the WHOLE operation, without touching the document, if any page's content
/// stream can only be recovered by the lenient tokenizer — see the comment at the
/// `page_operations` call below.
pub(crate) fn apply_redactions(handle: i64) -> bool {
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = match reg.get_mut(&handle) {
        Some(d) => d,
        None => return false,
    };
    let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();
    // Phase 1 collects the work for every page and may refuse outright; phase 2 is the
    // only part that mutates. Nothing is written until every page has been read, so a
    // refusal can never leave the document half-redacted.
    type PageWork = (ObjectId, Vec<[f64; 4]>, Vec<ObjectId>, Vec<u8>);
    let mut work: Vec<PageWork> = Vec::new();
    for page_id in page_ids {
        let annot_ids: Vec<ObjectId> = match doc
            .get_dictionary(page_id)
            .ok()
            .and_then(|d| d.get(b"Annots").ok())
            .and_then(|o| deref(doc, o))
        {
            Some(Object::Array(a)) => a.iter().filter_map(|o| o.as_reference().ok()).collect(),
            _ => continue,
        };
        let mut rects: Vec<[f64; 4]> = Vec::new();
        let mut redact_ids: Vec<ObjectId> = Vec::new();
        for aid in &annot_ids {
            if let Ok(dict) = doc.get_dictionary(*aid) {
                if matches!(dict.get(b"PdfRedact"), Ok(Object::Boolean(true))) {
                    if let Some(r) = dict.get(b"Rect").ok().and_then(|o| read_rect(doc, o)) {
                        rects.push(normalize_rect(r));
                        redact_ids.push(*aid);
                    }
                }
            }
        }
        if rects.is_empty() {
            continue;
        }
        // §8.9.7: lopdf 0.36 parses inline images inside nom's `cut(...)`, so one inline
        // image fails the entire stream. Every other caller falls back to the lenient
        // tokenizer and draws whatever it recovered, but redaction must not: an operator
        // the recovery skipped is a text-show operator we never had the chance to drop,
        // and re-encoding the recovered list would also discard whatever it could not
        // tokenize. Either way we would paint the black box, delete the annotation and
        // hand back a file the user believes is redacted with the text still in it. That
        // is worse than not redacting, so fail loudly: the annotations stay, so
        // `has_redactions` stays true and the UI keeps offering the action, and no black
        // box appears to claim otherwise.
        let (ops, recovered) = crate::content::page_operations(doc, page_id);
        if recovered {
            if cfg!(debug_assertions) {
                eprintln!(
                    "[pdf_render/docedit] page {page_id:?}: strict content parse failed; \
                     refusing to redact a stream that could only be recovered leniently"
                );
            }
            return false;
        }
        let new_ops = redact_operations(ops, &rects);
        // Re-encode in phase 1 so an encoding failure refuses cleanly instead of
        // replacing the page's content stream with empty bytes and wiping the page.
        let Some(encoded) = encode_operations(new_ops) else {
            return false;
        };
        work.push((page_id, rects, redact_ids, encoded));
    }

    let mut applied = false;
    // The pre-redaction content streams, detached below. §12.5.6.24 wants the content
    // GONE, and `save_document` writes every object in the document — leaving them
    // behind ships the redacted text inside the file for any object dumper to read.
    let mut stale: Vec<ObjectId> = Vec::new();
    for (page_id, rects, redact_ids, encoded) in work {
        // §7.8.2: the page content is one concatenated stream, and the redacted
        // operator list can end with an unbalanced `q ... cm` or an active clip.
        // Bracketing it in q/Q means the cover rectangles below are painted from
        // the default graphics state — otherwise a leftover CTM could translate
        // them off the region they must hide, or a leftover clip discard them
        // entirely. Same fix flatten_document applies for the same reason.
        let mut bytes = b"q\n".to_vec();
        bytes.extend_from_slice(&encoded);
        bytes.extend_from_slice(b"\nQ\n");
        let mut cover = String::new();
        for r in &rects {
            cover.push_str(&format!(
                " q 0 0 0 rg {:.2} {:.2} {:.2} {:.2} re f Q",
                r[0], r[1], r[2] - r[0], r[3] - r[1]
            ));
        }
        bytes.extend_from_slice(cover.as_bytes());
        stale.extend(doc.get_page_contents(page_id));
        let cid = doc.add_object(Stream::new(dictionary! {}, bytes));
        if let Ok(p) = doc.get_dictionary_mut(page_id) {
            p.set("Contents", Object::Reference(cid));
        }
        for rid in redact_ids {
            remove_annot_ref(doc, page_id, rid);
            doc.objects.remove(&rid);
        }
        applied = true;
    }
    if applied {
        // Only drop a detached stream nothing else still points at: a /Contents stream
        // may legitimately be shared between pages (page imports duplicate the object
        // graph, not the objects), and removing one of those would blank the other page.
        let live = referenced_object_ids(doc);
        for id in stale {
            if !live.contains(&id) {
                doc.objects.remove(&id);
            }
        }
        // Redaction must physically purge removed content via a full rewrite on save,
        // never an incremental update that keeps the pre-redaction bytes intact.
        drop(reg);
        original_state().lock().unwrap_or_else(|e| e.into_inner()).remove(&handle);
        return true;
    }
    applied
}

/// Write a single PDF `Object` into `out` in valid PDF syntax (ISO 32000 §7.3).
fn write_pdf_object(out: &mut Vec<u8>, obj: &Object) {
    match obj {
        Object::Null => out.extend_from_slice(b"null"),
        Object::Boolean(b) => out.extend_from_slice(if *b { b"true" } else { b"false" }),
        Object::Integer(i) => out.extend_from_slice(i.to_string().as_bytes()),
        Object::Real(r) => {
            if r.is_finite() {
                out.extend_from_slice(format!("{r}").as_bytes());
            } else {
                out.push(b'0');
            }
        }
        Object::Name(n) => {
            out.push(b'/');
            for &b in n {
                if (0x21..=0x7E).contains(&b)
                    && !matches!(b, b'#' | b'(' | b')' | b'<' | b'>' | b'[' | b']' | b'{' | b'}' | b'/' | b'%')
                {
                    out.push(b);
                } else {
                    out.extend_from_slice(format!("#{b:02X}").as_bytes());
                }
            }
        }
        Object::String(bytes, lopdf::StringFormat::Hexadecimal) => {
            out.push(b'<');
            for &b in bytes {
                out.extend_from_slice(format!("{b:02X}").as_bytes());
            }
            out.push(b'>');
        }
        Object::String(bytes, lopdf::StringFormat::Literal) => {
            out.push(b'(');
            for &b in bytes {
                match b {
                    b'(' => out.extend_from_slice(b"\\("),
                    b')' => out.extend_from_slice(b"\\)"),
                    b'\\' => out.extend_from_slice(b"\\\\"),
                    b'\r' => out.extend_from_slice(b"\\r"),
                    b'\n' => out.extend_from_slice(b"\\n"),
                    _ => out.push(b),
                }
            }
            out.push(b')');
        }
        Object::Array(arr) => {
            out.push(b'[');
            for (idx, item) in arr.iter().enumerate() {
                if idx > 0 {
                    out.push(b' ');
                }
                write_pdf_object(out, item);
            }
            out.push(b']');
        }
        Object::Dictionary(d) => {
            out.extend_from_slice(b"<<");
            for (k, v) in d.iter() {
                out.push(b' ');
                write_pdf_object(out, &Object::Name(k.clone()));
                out.push(b' ');
                write_pdf_object(out, v);
            }
            out.extend_from_slice(b" >>");
        }
        Object::Stream(st) => {
            let mut dict = st.dict.clone();
            dict.set("Length", Object::Integer(st.content.len() as i64));
            write_pdf_object(out, &Object::Dictionary(dict));
            out.extend_from_slice(b"\nstream\n");
            out.extend_from_slice(&st.content);
            out.extend_from_slice(b"\nendstream");
        }
        Object::Reference((num, gen)) => {
            out.extend_from_slice(format!("{num} {gen} R").as_bytes());
        }
    }
}

/// Item 12: Append an incremental update (§7.5.6) onto `origin.raw_bytes`,
/// preserving all prior signed byte ranges and re-encrypting modified/added
/// objects under the document's original encryption state when encrypted.
fn save_incremental_update(doc: &Document, origin: &SavedOrigin) -> Option<Vec<u8>> {
    let enc_id = origin.encryption.as_ref().and_then(|e| e.enc_id);
    let mut changed: Vec<ObjectId> = Vec::new();
    for (&id, obj) in &doc.objects {
        if enc_id == Some(id) {
            continue;
        }
        if origin.orig_objects.get(&id) != Some(obj) {
            changed.push(id);
        }
    }
    changed.sort_by_key(|id| id.0);
    if changed.is_empty() {
        return Some(origin.raw_bytes.clone());
    }

    let pdf_start = find_pdf_header(&origin.raw_bytes);
    let mut out = origin.raw_bytes.clone();
    if !out.ends_with(b"\n") {
        out.push(b'\n');
    }

    let mut written: Vec<(ObjectId, usize)> = Vec::with_capacity(changed.len());
    for id in changed {
        let Some(orig_obj) = doc.objects.get(&id) else {
            continue;
        };
        let mut obj = orig_obj.clone();
        if let Some(enc) = &origin.encryption {
            enc.encrypt_object(doc, id, &mut obj);
        }
        let off = out.len().saturating_sub(pdf_start);
        out.extend_from_slice(format!("{} {} obj\n", id.0, id.1).as_bytes());
        write_pdf_object(&mut out, &obj);
        out.extend_from_slice(b"\nendobj\n");
        written.push((id, off));
    }

    let new_xref_pos = out.len().saturating_sub(pdf_start);
    out.extend_from_slice(b"xref\n");
    let mut i = 0usize;
    while i < written.len() {
        let start = written[i].0.0;
        let mut j = i;
        while j + 1 < written.len() && written[j + 1].0.0 == written[j].0.0 + 1 {
            j += 1;
        }
        out.extend_from_slice(format!("{} {}\n", start, j - i + 1).as_bytes());
        for &((_, gen), off) in &written[i..=j] {
            out.extend_from_slice(format!("{off:010} {gen:05} n \n").as_bytes());
        }
        i = j + 1;
    }

    let max_id = doc
        .objects
        .keys()
        .map(|id| id.0)
        .chain(written.iter().map(|(id, _)| id.0))
        .max()
        .unwrap_or(0)
        .max(doc.max_id);
    let mut trailer = Dictionary::new();
    trailer.set("Size", Object::Integer((max_id + 1) as i64));
    if let Ok(root) = doc.trailer.get(b"Root") {
        trailer.set("Root", root.clone());
    }
    if let Ok(info) = doc.trailer.get(b"Info") {
        trailer.set("Info", info.clone());
    }
    if origin.orig_xref_start > 0 {
        trailer.set("Prev", Object::Integer(origin.orig_xref_start as i64));
    }
    if let Some(enc) = &origin.encryption {
        trailer.set("Encrypt", enc.encrypt_entry.clone());
        if let Some(id_entry) = &enc.id_entry {
            trailer.set("ID", id_entry.clone());
        }
    } else if let Ok(id_entry) = doc.trailer.get(b"ID") {
        trailer.set("ID", id_entry.clone());
    }
    out.extend_from_slice(b"trailer\n");
    write_pdf_object(&mut out, &Object::Dictionary(trailer));
    out.extend_from_slice(format!("\nstartxref\n{new_xref_pos}\n%%EOF\n").as_bytes());
    Some(out)
}

pub(crate) fn save_document(handle: i64) -> Option<Vec<u8>> {
    // Lock ordering: registry -> original_state.
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get_mut(&handle)?;
    {
        let orig_map = original_state().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(origin) = orig_map.get(&handle) {
            if origin.has_signature || origin.encryption.is_some() {
                if let Some(bytes) = save_incremental_update(doc, origin) {
                    return Some(bytes);
                }
            }
        }
    }
    let mut buf = Vec::new();
    doc.save_to(&mut buf).ok()?;
    Some(buf)
}
