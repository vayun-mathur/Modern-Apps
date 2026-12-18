// Link action resolution and `list_links` (Item 16).

/// Resolve a GoTo destination to a 0-based page index, or -1.
#[allow(dead_code)]
pub(crate) fn resolve_dest_page(
    doc: &Document,
    d: &Object,
    page_of: &HashMap<ObjectId, i32>,
) -> i32 {
    let d = deref(doc, d).unwrap_or(d);
    if let Object::Array(a) = d {
        if let Some(first) = a.first() {
            if let Ok(id) = first.as_reference() {
                if let Some(&idx) = page_of.get(&id) {
                    return idx;
                }
                if let Ok(se) = doc.get_dictionary(id) {
                    if let Some(pg_id) = se.get(b"Pg").ok().and_then(|o| o.as_reference().ok()) {
                        return *page_of.get(&pg_id).unwrap_or(&-1);
                    }
                }
            }
        }
    }
    -1
}

/// Read `/Catalog /URI /Base` for resolving relative link URLs (§12.6.4.7).
fn catalog_uri_base(doc: &Document) -> Option<String> {
    doc.catalog()
        .ok()?
        .get(b"URI")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|d| d.get(b"Base").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_str().ok())
        .map(|b| String::from_utf8_lossy(b).into_owned())
        .filter(|s| !s.is_empty())
}

/// Resolve a possibly-relative URI against `/Catalog /URI /Base` (Item 16).
fn resolve_uri_with_base(raw: &str, base: Option<&str>) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let has_scheme = trimmed.split_once(':').is_some_and(|(s, _)| {
        !s.is_empty() && s.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'+' | b'-' | b'.'))
    });
    if has_scheme {
        return trimmed.to_string();
    }
    let Some(base) = base.map(str::trim).filter(|b| !b.is_empty()) else {
        return trimmed.to_string();
    };
    if trimmed.starts_with('/') {
        if let Some(scheme_end) = base.find("://") {
            let after_scheme = scheme_end + 3;
            let host_end =
                base[after_scheme..].find('/').map(|p| after_scheme + p).unwrap_or(base.len());
            return format!("{}{trimmed}", &base[..host_end]);
        }
    }
    if base.ends_with('/') {
        format!("{base}{trimmed}")
    } else if let Some(slash) = base.rfind('/') {
        if base.find("://").is_some_and(|s| slash > s + 2) {
            format!("{}{trimmed}", &base[..=slash])
        } else {
            format!("{base}/{trimmed}")
        }
    } else {
        format!("{base}/{trimmed}")
    }
}

/// Extract a file path / URL string from a PDF `/F` entry (plain string or FileSpec dict).
fn extract_filespec_string(doc: &Document, obj: &Object) -> Option<String> {
    let resolved = deref(doc, obj).unwrap_or(obj);
    match resolved {
        Object::String(s, _) => Some(decode_pdf_text(s)),
        Object::Name(n) => Some(String::from_utf8_lossy(n).into_owned()),
        Object::Dictionary(d) => {
            for key in [b"UF".as_ref(), b"F", b"Unix", b"DOS", b"Mac"] {
                if let Some(s) = d
                    .get(key)
                    .ok()
                    .and_then(|o| deref(doc, o).or(Some(o)))
                    .and_then(|o| o.as_str().ok())
                {
                    return Some(decode_pdf_text(s));
                }
            }
            None
        }
        _ => None,
    }
}

/// Resolve a `/Named` action name to a 0-based page index (Item 16).
fn resolve_named_action(name: &[u8], current_page: i32, total_pages: i32) -> i32 {
    if total_pages <= 0 {
        return -1;
    }
    match name {
        b"NextPage" => (current_page + 1).min(total_pages - 1),
        b"PrevPage" => (current_page - 1).max(0),
        b"FirstPage" => 0,
        b"LastPage" => total_pages - 1,
        _ => -1,
    }
}

fn resolve_link_action(
    doc: &Document,
    action: &Dictionary,
    page_of: &HashMap<ObjectId, i32>,
    current_page: i32,
    total_pages: i32,
    uri_base: Option<&str>,
) -> (i32, String) {
    let mut dest_page = -1i32;
    let mut uri = String::new();
    let s = action
        .get(b"S")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok());
    match s {
        Some(b"URI") => {
            if let Some(raw_obj) = action.get(b"URI").ok().and_then(|o| deref(doc, o).or(Some(o))) {
                let raw = match raw_obj {
                    Object::String(u, _) => Some(String::from_utf8_lossy(u).into_owned()),
                    Object::Name(u) => Some(String::from_utf8_lossy(u).into_owned()),
                    _ => None,
                };
                if let Some(r) = raw {
                    uri = resolve_uri_with_base(&r, uri_base);
                }
            }
        }
        Some(b"GoTo") => {
            if let Ok(d) = action.get(b"D") {
                dest_page = resolve_dest(doc, deref(doc, d).unwrap_or(d), page_of);
            }
        }
        Some(b"GoToR") | Some(b"GoToE") => {
            if let Ok(f_obj) = action.get(b"F") {
                if let Some(f) = extract_filespec_string(doc, f_obj) {
                    uri = f;
                }
            }
        }
        Some(b"Launch") => {
            if let Ok(f_obj) = action.get(b"F") {
                if let Some(f) = extract_filespec_string(doc, f_obj) {
                    uri = f;
                }
            } else if let Some(win_f) = action
                .get(b"Win")
                .ok()
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_dict().ok())
                .and_then(|d| d.get(b"F").ok())
                .and_then(|o| extract_filespec_string(doc, o))
            {
                uri = win_f;
            }
        }
        Some(b"Named") => {
            if let Some(n) = action
                .get(b"N")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_name().ok())
            {
                dest_page = resolve_named_action(n, current_page, total_pages);
            }
        }
        _ => {}
    }
    (dest_page, uri)
}

/// Serialize link annotations for a page: rect (displayed space), destination
/// page (-1 if none), and URI (empty if none).
pub(crate) fn list_links(handle: i64, page_index: i32) -> Option<Vec<u8>> {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    let page_id = nth_page_id(doc, page_index)?;
    let base = page_base_matrix(doc, page_id);
    let pages = doc.get_pages();
    let total_pages = pages.len() as i32;
    let mut page_of: HashMap<ObjectId, i32> = HashMap::new();
    for (n, id) in pages {
        page_of.insert(id, (n as i32) - 1);
    }
    let uri_base = catalog_uri_base(doc);
    let oc = OcConfig::from_doc(doc);
    let mut records: Vec<([f64; 4], i32, String)> = Vec::new();
    if let Some(Object::Array(annots)) = doc
        .get_dictionary(page_id)
        .ok()
        .and_then(|d| d.get(b"Annots").ok())
        .and_then(|o| deref(doc, o))
    {
        for a in annots {
            let dict = match deref(doc, a).and_then(|o| o.as_dict().ok()) {
                Some(d) => d,
                None => continue,
            };
            if dict
                .get(b"Subtype")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_name().ok())
                != Some(b"Link".as_ref())
            {
                continue;
            }
            if !annot_visible_on_screen_with(&oc, doc, dict) {
                continue;
            }
            let mut hit_rects: Vec<[f64; 4]> = Vec::new();
            if let Some(qp) = dict.get(b"QuadPoints").ok().and_then(|o| finite_coords(doc, o)) {
                for q in qp.chunks_exact(8) {
                    let mut minx = f64::INFINITY;
                    let mut miny = f64::INFINITY;
                    let mut maxx = f64::NEG_INFINITY;
                    let mut maxy = f64::NEG_INFINITY;
                    for pair in q.chunks_exact(2) {
                        let (dx, dy) = transform(&base, pair[0], pair[1]);
                        minx = minx.min(dx);
                        miny = miny.min(dy);
                        maxx = maxx.max(dx);
                        maxy = maxy.max(dy);
                    }
                    if maxx > minx && maxy > miny {
                        hit_rects.push([minx, miny, maxx, maxy]);
                    }
                }
            }
            if hit_rects.is_empty() {
                if let Some(r) = dict.get(b"Rect").ok().and_then(|o| read_rect(doc, o)) {
                    let n = normalize_rect(r);
                    let (x0, y0) = transform(&base, n[0], n[1]);
                    let (x1, y1) = transform(&base, n[2], n[3]);
                    hit_rects.push(normalize_rect([x0, y0, x1, y1]));
                } else {
                    continue;
                }
            }

            let mut dest_page = -1i32;
            let mut uri = String::new();
            if let Some(action) =
                dict.get(b"A").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok())
            {
                let (dp, u) = resolve_link_action(
                    doc,
                    action,
                    &page_of,
                    page_index,
                    total_pages,
                    uri_base.as_deref(),
                );
                dest_page = dp;
                uri = u;
            } else if let Ok(d) = dict.get(b"Dest") {
                dest_page = resolve_dest(doc, deref(doc, d).unwrap_or(d), &page_of);
            } else if let Some(aa) =
                dict.get(b"AA").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok())
            {
                for key in [b"U".as_ref(), b"D"] {
                    if let Some(act) =
                        aa.get(key).ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok())
                    {
                        let (dp, u) = resolve_link_action(
                            doc,
                            act,
                            &page_of,
                            page_index,
                            total_pages,
                            uri_base.as_deref(),
                        );
                        if dp >= 0 || !u.is_empty() {
                            dest_page = dp;
                            uri = u;
                            break;
                        }
                    }
                }
            }
            if dest_page >= 0 || !uri.is_empty() {
                for rect in hit_rects {
                    records.push((rect, dest_page, uri.clone()));
                }
            }
        }
    }
    let mut buf = Vec::new();
    buf.extend_from_slice(&(records.len() as u32).to_le_bytes());
    for (rect, dest, uri) in records {
        for v in rect {
            buf.extend_from_slice(&(v as f32).to_le_bytes());
        }
        buf.extend_from_slice(&dest.to_le_bytes());
        let b = uri.as_bytes();
        let len = b.len().min(u16::MAX as usize);
        buf.extend_from_slice(&(len as u16).to_le_bytes());
        buf.extend_from_slice(&b[..len]);
    }
    Some(buf)
}
