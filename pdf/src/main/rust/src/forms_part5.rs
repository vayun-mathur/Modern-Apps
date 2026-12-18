// Named destination resolution and name-tree search (Item 16).

/// Resolve a destination (array, dict with `/D` or `/SE`, or named) to a
/// 0-based page index, or -1.
pub(crate) fn resolve_dest(doc: &Document, dest: &Object, page_index: &HashMap<ObjectId, i32>) -> i32 {
    let dest = deref(doc, dest).unwrap_or(dest);
    let arr = match dest {
        Object::Array(a) => Some(a.clone()),
        Object::Dictionary(d) => {
            if let Some(a) = d.get(b"D").ok().and_then(|o| dest_array(doc, o)) {
                Some(a)
            } else if let Some(se) =
                d.get(b"SE").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok())
            {
                if let Some(pg) = se.get(b"Pg").ok().and_then(|o| o.as_reference().ok()) {
                    return page_index.get(&pg).copied().unwrap_or(-1);
                }
                None
            } else {
                None
            }
        }
        Object::Name(n) => named_dest(doc, n),
        Object::String(s, _) => named_dest(doc, s),
        _ => None,
    };
    if let Some(a) = arr {
        if let Some(first) = a.first() {
            if let Ok(id) = first.as_reference() {
                if let Some(&idx) = page_index.get(&id) {
                    return idx;
                }
                if let Ok(se) = doc.get_dictionary(id) {
                    if let Some(pg) = se.get(b"Pg").ok().and_then(|o| o.as_reference().ok()) {
                        return page_index.get(&pg).copied().unwrap_or(-1);
                    }
                }
            }
        }
    }
    -1
}

/// Item 16: Look up a named destination's explicit dest array, checking the
/// modern `/Names /Dests` name tree BEFORE legacy `/Dests` (pdf.js `catalog.js:767-772`).
pub(crate) fn named_dest(doc: &Document, name: &[u8]) -> Option<Vec<Object>> {
    let catalog = doc.catalog().ok()?;
    let decoded_target = decode_pdf_text(name);
    if let Some(root) = catalog
        .get(b"Names")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|d| d.get(b"Dests").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
    {
        let mut visited = std::collections::HashSet::new();
        if let Some(found) =
            search_name_tree_decoded(doc, root, name, &decoded_target, &mut visited, 0)
        {
            return Some(found);
        }
    }
    if let Some(Object::Dictionary(dests)) = catalog.get(b"Dests").ok().and_then(|o| deref(doc, o)) {
        if let Ok(v) = dests.get(name) {
            return dest_array(doc, v);
        }
        for (k, v) in dests.iter() {
            if decode_pdf_text(k) == decoded_target {
                return dest_array(doc, v);
            }
        }
    }
    None
}

pub(crate) fn dest_array(doc: &Document, obj: &Object) -> Option<Vec<Object>> {
    match deref(doc, obj)? {
        Object::Array(a) => Some(a.clone()),
        Object::Dictionary(d) => d.get(b"D").ok().and_then(|o| dest_array(doc, o)),
        _ => None,
    }
}

#[allow(dead_code)]
pub(crate) fn search_name_tree(
    doc: &Document,
    node: &lopdf::Dictionary,
    name: &[u8],
    visited: &mut std::collections::HashSet<ObjectId>,
) -> Option<Vec<Object>> {
    let decoded = decode_pdf_text(name);
    search_name_tree_decoded(doc, node, name, &decoded, visited, 0)
}

fn search_name_tree_decoded(
    doc: &Document,
    node: &lopdf::Dictionary,
    name: &[u8],
    decoded_target: &str,
    visited: &mut std::collections::HashSet<ObjectId>,
    depth: u32,
) -> Option<Vec<Object>> {
    if depth > 64 {
        return None;
    }
    if let Some(Object::Array(names)) = node.get(b"Names").ok().and_then(|o| deref(doc, o)) {
        let mut i = 0;
        while i + 1 < names.len() {
            if let Some(key_bytes) = deref(doc, &names[i])
                .or(Some(&names[i]))
                .and_then(|o| o.as_str().ok())
            {
                if key_bytes == name || decode_pdf_text(key_bytes) == decoded_target {
                    return dest_array(doc, &names[i + 1]);
                }
            }
            i += 2;
        }
    }
    if let Some(Object::Array(kids)) = node.get(b"Kids").ok().and_then(|o| deref(doc, o)) {
        for kid in kids {
            match kid {
                Object::Reference(id) => {
                    if !visited.insert(*id) {
                        continue;
                    }
                    if let Ok(child) = doc.get_dictionary(*id) {
                        if let Some(r) = search_name_tree_decoded(
                            doc,
                            child,
                            name,
                            decoded_target,
                            visited,
                            depth + 1,
                        ) {
                            return Some(r);
                        }
                    }
                }
                Object::Dictionary(child) => {
                    if let Some(r) = search_name_tree_decoded(
                        doc,
                        child,
                        name,
                        decoded_target,
                        visited,
                        depth + 1,
                    ) {
                        return Some(r);
                    }
                }
                _ => {}
            }
        }
    }
    None
}
