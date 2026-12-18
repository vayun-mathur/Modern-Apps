/// ISO 32000 Annex C.2 architectural limit on indirect object numbers (8,388,607).
/// Objects above this in a raw byte scan are bogus/hostile tokens and are ignored
/// rather than killing recovery or inflating `/Size`.
const MAX_PDF_OBJ_ID: u32 = 8_388_607;

/// Offset of the `%PDF-` header within the first 1024 bytes (ISO 32000 §7.5.2),
/// or 0 when absent.
pub(crate) fn find_pdf_header(bytes: &[u8]) -> usize {
    let head = &bytes[..bytes.len().min(1024)];
    find_subsequence(head, b"%PDF-", 0).unwrap_or(0)
}

/// Scan `bytes` for `N G obj` indirect-object headers, returning a map of
/// object id -> (generation, byte offset of the first digit of `N`). When an id
/// appears more than once (incremental updates) the highest offset wins, which
/// matches "latest definition" semantics.
///
/// Stream bodies, comments, and literal strings are skipped so binary/text data
/// cannot produce false `N G obj` headers. Implausible object IDs (> `MAX_PDF_OBJ_ID`)
/// are ignored so one bogus header cannot break recovery or bloat `/Size`.
fn scan_indirect_objects(bytes: &[u8]) -> std::collections::BTreeMap<u32, (u16, usize)> {
    let mut map: std::collections::BTreeMap<u32, (u16, usize)> = std::collections::BTreeMap::new();
    let n = bytes.len();
    let mut i = 0usize;
    while i + 3 <= n {
        if bytes[i] == b'%' {
            while i < n && bytes[i] != b'\n' && bytes[i] != b'\r' {
                i += 1;
            }
            continue;
        }
        if bytes[i] == b'(' {
            let mut nest = 1usize;
            i += 1;
            while i < n && nest > 0 {
                match bytes[i] {
                    b'\\' => i += 1,
                    b'(' => nest += 1,
                    b')' => nest -= 1,
                    _ => {}
                }
                i += 1;
            }
            continue;
        }
        if bytes[i..].starts_with(b"stream")
            && i > 0
            && (is_pdf_ws(bytes[i - 1]) || bytes[i - 1] == b'>')
        {
            let after = i + 6;
            match find_subsequence(bytes, b"endstream", after) {
                Some(end) => {
                    i = end + 9;
                    continue;
                }
                None => break,
            }
        }
        if &bytes[i..i + 3] == b"obj"
            && (i + 3 == n
                || is_pdf_ws(bytes[i + 3])
                || bytes[i + 3] == b'<'
                || bytes[i + 3] == b'['
                || bytes[i + 3] == b'/'
                || bytes[i + 3] == b'(')
        {
            let mut p = i;
            while p > 0 && is_pdf_ws(bytes[p - 1]) {
                p -= 1;
            }
            let gen_end = p;
            while p > 0 && bytes[p - 1].is_ascii_digit() {
                p -= 1;
            }
            let gen_start = p;
            if gen_start == gen_end {
                i += 1;
                continue;
            }
            while p > 0 && is_pdf_ws(bytes[p - 1]) {
                p -= 1;
            }
            let num_end = p;
            while p > 0 && bytes[p - 1].is_ascii_digit() {
                p -= 1;
            }
            let num_start = p;
            if num_start == num_end {
                i += 1;
                continue;
            }
            let boundary = num_start == 0
                || is_pdf_ws(bytes[num_start - 1])
                || bytes[num_start - 1] == b'>';
            let num = std::str::from_utf8(&bytes[num_start..num_end])
                .ok()
                .and_then(|s| s.parse::<u32>().ok());
            let gen = std::str::from_utf8(&bytes[gen_start..gen_end])
                .ok()
                .and_then(|s| s.parse::<u16>().ok());
            if boundary {
                if let (Some(num), Some(gen)) = (num, gen) {
                    if num <= MAX_PDF_OBJ_ID {
                        let entry = map.entry(num).or_insert((gen, num_start));
                        if num_start >= entry.1 {
                            *entry = (gen, num_start);
                        }
                    }
                }
            }
            i += 3;
        } else {
            i += 1;
        }
    }
    map
}

/// Extract an indirect reference (`N G R`) that follows `key` inside a raw
/// trailer-dictionary byte slice. Ensures `key` is matched as a complete name.
fn ref_after_key(dict: &[u8], key: &[u8]) -> Option<(u32, u16)> {
    let mut from = 0usize;
    while let Some(rel) = dict[from..].windows(key.len()).position(|w| w == key) {
        let mut i = from + rel + key.len();
        from = from + rel + 1;
        let n = dict.len();
        if i < n && !is_pdf_ws(dict[i]) && !matches!(dict[i], b'<' | b'[' | b'/' | b'(') {
            continue;
        }
        let skip_ws = |i: &mut usize| {
            while *i < n && is_pdf_ws(dict[*i]) {
                *i += 1;
            }
        };
        let read_uint = |i: &mut usize| -> Option<u64> {
            let s = *i;
            while *i < n && dict[*i].is_ascii_digit() {
                *i += 1;
            }
            if *i == s {
                return None;
            }
            std::str::from_utf8(&dict[s..*i]).ok()?.parse().ok()
        };
        skip_ws(&mut i);
        let Some(num) = read_uint(&mut i) else { continue };
        skip_ws(&mut i);
        let Some(gen) = read_uint(&mut i) else { continue };
        skip_ws(&mut i);
        if i < n && dict[i] == b'R' {
            return Some((num as u32, gen as u16));
        }
    }
    None
}

/// Extract a raw value following `key` in a trailer dictionary: either an
/// indirect reference (`N G R`), a balanced dictionary (`<< ... >>`), or a
/// balanced array (`[ ... ]`). Used to preserve `/Encrypt` (ref or inline dict)
/// and `/ID` (`[ <...> <...> ]`) during XRef recovery (Item 6).
fn raw_value_after_key(dict: &[u8], key: &[u8]) -> Option<Vec<u8>> {
    if let Some((num, gen)) = ref_after_key(dict, key) {
        return Some(format!("{num} {gen} R").into_bytes());
    }
    let mut from = 0usize;
    let n = dict.len();
    while let Some(rel) = dict[from..].windows(key.len()).position(|w| w == key) {
        let mut i = from + rel + key.len();
        from = from + rel + 1;
        if i < n && !is_pdf_ws(dict[i]) && !matches!(dict[i], b'<' | b'[') {
            continue;
        }
        while i < n && is_pdf_ws(dict[i]) {
            i += 1;
        }
        if i + 1 < n && dict[i] == b'<' && dict[i + 1] == b'<' {
            let start = i;
            let mut depth = 0i32;
            while i < n {
                if dict[i] == b'(' {
                    let mut nest = 1usize;
                    i += 1;
                    while i < n && nest > 0 {
                        match dict[i] {
                            b'\\' => i += 1,
                            b'(' => nest += 1,
                            b')' => nest -= 1,
                            _ => {}
                        }
                        i += 1;
                    }
                    continue;
                }
                if i + 1 < n && dict[i] == b'<' && dict[i + 1] == b'<' {
                    depth += 1;
                    i += 2;
                } else if dict[i] == b'<' {
                    i += 1;
                    while i < n && dict[i] != b'>' {
                        i += 1;
                    }
                    if i < n {
                        i += 1;
                    }
                } else if i + 1 < n && dict[i] == b'>' && dict[i + 1] == b'>' {
                    depth -= 1;
                    i += 2;
                    if depth == 0 {
                        return Some(dict[start..i].to_vec());
                    }
                } else {
                    i += 1;
                }
            }
        } else if i < n && dict[i] == b'[' {
            let start = i;
            let mut depth = 0i32;
            while i < n {
                if dict[i] == b'(' {
                    let mut nest = 1usize;
                    i += 1;
                    while i < n && nest > 0 {
                        match dict[i] {
                            b'\\' => i += 1,
                            b'(' => nest += 1,
                            b')' => nest -= 1,
                            _ => {}
                        }
                        i += 1;
                    }
                    continue;
                }
                if dict[i] == b'[' {
                    depth += 1;
                    i += 1;
                } else if dict[i] == b']' {
                    depth -= 1;
                    i += 1;
                    if depth == 0 {
                        return Some(dict[start..i].to_vec());
                    }
                } else {
                    i += 1;
                }
            }
        }
    }
    None
}

/// Capture all `trailer << ... >>` dictionary byte slices (balanced `<< >>`),
/// ordered from earliest to latest in `bytes`.
fn all_trailer_dicts(bytes: &[u8]) -> Vec<Vec<u8>> {
    let kw = b"trailer";
    let mut out = Vec::new();
    let mut search_from = 0usize;
    let n = bytes.len();
    while let Some(rel) = bytes[search_from..].windows(kw.len()).position(|w| w == kw) {
        let abs = search_from + rel;
        search_from = abs + kw.len();
        let mut i = abs + kw.len();
        while i < n && is_pdf_ws(bytes[i]) {
            i += 1;
        }
        if i + 1 >= n || bytes[i] != b'<' || bytes[i + 1] != b'<' {
            continue;
        }
        let dict_start = i;
        let mut depth = 0i32;
        while i + 1 < n {
            if bytes[i] == b'(' {
                let mut nest = 1usize;
                i += 1;
                while i < n && nest > 0 {
                    match bytes[i] {
                        b'\\' => i += 1,
                        b'(' => nest += 1,
                        b')' => nest -= 1,
                        _ => {}
                    }
                    i += 1;
                }
                continue;
            }
            if bytes[i] == b'<' && bytes[i + 1] == b'<' {
                depth += 1;
                i += 2;
            } else if bytes[i] == b'<' {
                i += 1;
                while i < n && bytes[i] != b'>' {
                    i += 1;
                }
                if i < n {
                    i += 1;
                }
            } else if bytes[i] == b'>' && bytes[i + 1] == b'>' {
                depth -= 1;
                i += 2;
                if depth == 0 {
                    out.push(bytes[dict_start..i].to_vec());
                    break;
                }
            } else {
                i += 1;
            }
        }
    }
    out
}

/// Capture the last `trailer << ... >>` dictionary bytes (balanced `<< >>`).
#[cfg(test)]
fn last_trailer_dict(bytes: &[u8]) -> Option<Vec<u8>> {
    all_trailer_dicts(bytes).pop()
}

/// Locate the object id whose body declares `/Type /Catalog` (the document root).
fn find_catalog_id(
    objs: &std::collections::BTreeMap<u32, (u16, usize)>,
    bytes: &[u8],
) -> Option<(u32, u16)> {
    let mut fallback = None;
    for (id, (gen, off)) in objs.iter().rev() {
        let end = (*off + 4096).min(bytes.len());
        let window = &bytes[*off..end];
        if !window.windows(8).any(|w| w == b"/Catalog") {
            continue;
        }
        if window.windows(5).any(|w| w == b"/Type") {
            return Some((*id, *gen));
        }
        fallback = fallback.or(Some((*id, *gen)));
    }
    fallback
}

/// Extract the dictionary slice of every `/Type /XRef` stream object (highest id first).
fn xref_stream_dicts<'a>(
    objs: &std::collections::BTreeMap<u32, (u16, usize)>,
    bytes: &'a [u8],
) -> Vec<&'a [u8]> {
    let mut out = Vec::new();
    for (_, off) in objs.values().rev() {
        let end = (*off + 8192).min(bytes.len());
        let mut window = &bytes[*off..end];
        if let Some(p) = find_subsequence(window, b"stream", 0) {
            window = &window[..p];
        }
        if window.windows(5).any(|w| w == b"/XRef") {
            out.push(window);
        }
    }
    out
}

/// Recover `/Root` from a cross-reference STREAM dictionary (§7.5.8).
#[cfg(test)]
fn root_from_xref_stream(
    objs: &std::collections::BTreeMap<u32, (u16, usize)>,
    bytes: &[u8],
) -> Option<(u32, u16)> {
    for window in xref_stream_dicts(objs, bytes) {
        if let Some(r) = ref_after_key(window, b"/Root") {
            return Some(r);
        }
    }
    None
}

/// Rebuild a parseable PDF by scanning for indirect objects and appending a
/// fresh classic cross-reference table + trailer pointing at the scanned
/// offsets. Strips any leading garbage before `%PDF-` so rebuilt offsets match
/// what `lopdf` sees (Item 6), preserves `/Encrypt` and `/ID` (Item 6), and
/// supports sparse high object IDs via per-run subsections (Item 20).
fn rebuild_with_scanned_xref(bytes: &[u8]) -> Option<Vec<u8>> {
    // Strip leading garbage before `%PDF-` so every scanned offset and `xref_pos`
    // is relative to `%PDF-` (byte 0), matching `lopdf`'s header stripping.
    let pdf_start = find_pdf_header(bytes);
    let body = &bytes[pdf_start..];

    let objs = scan_indirect_objects(body);
    if objs.is_empty() {
        return None;
    }
    let max_id = *objs.keys().max()?;

    // Collect trailer dicts (latest first) and /XRef stream dicts (highest id first).
    let trailers = all_trailer_dicts(body);
    let xref_dicts = xref_stream_dicts(&objs, body);

    let find_ref = |key: &[u8]| -> Option<(u32, u16)> {
        trailers
            .iter()
            .rev()
            .find_map(|d| ref_after_key(d, key))
            .or_else(|| xref_dicts.iter().find_map(|d| ref_after_key(d, key)))
    };
    let find_raw = |key: &[u8]| -> Option<Vec<u8>> {
        trailers
            .iter()
            .rev()
            .find_map(|d| raw_value_after_key(d, key))
            .or_else(|| xref_dicts.iter().find_map(|d| raw_value_after_key(d, key)))
    };

    let root = find_ref(b"/Root").or_else(|| find_catalog_id(&objs, body))?;
    let info = find_ref(b"/Info");
    // Preserve both masked (/Xncrypt) and unmasked (/Encrypt) keys plus /ID.
    let encrypt_key_and_val: Option<(&[u8], Vec<u8>)> = find_raw(b"/Xncrypt")
        .map(|v| (&b"/Xncrypt "[..], v))
        .or_else(|| find_raw(b"/Encrypt").map(|v| (&b"/Encrypt "[..], v)));
    let id_val = find_raw(b"/ID");

    let mut out = body.to_vec();
    if !out.ends_with(b"\n") {
        out.push(b'\n');
    }
    let xref_pos = out.len();
    out.extend_from_slice(b"xref\n");
    out.extend_from_slice(b"0 1\n");
    out.extend_from_slice(b"0000000000 65535 f \n");
    let ids: Vec<u32> = objs.keys().copied().filter(|&id| id != 0).collect();
    let mut i = 0usize;
    while i < ids.len() {
        let start = ids[i];
        let mut j = i;
        while j + 1 < ids.len() && ids[j + 1] == ids[j] + 1 {
            j += 1;
        }
        out.extend_from_slice(format!("{} {}\n", start, j - i + 1).as_bytes());
        for &id in &ids[i..=j] {
            if let Some((gen, off)) = objs.get(&id) {
                out.extend_from_slice(format!("{:010} {:05} n \n", off, gen).as_bytes());
            }
        }
        i = j + 1;
    }
    out.extend_from_slice(b"trailer\n<<");
    out.extend_from_slice(format!("/Size {}", max_id + 1).as_bytes());
    out.extend_from_slice(format!("/Root {} {} R", root.0, root.1).as_bytes());
    if let Some((inum, igen)) = info {
        out.extend_from_slice(format!("/Info {} {} R", inum, igen).as_bytes());
    }
    if let Some((ekey, eval)) = encrypt_key_and_val {
        out.extend_from_slice(ekey);
        out.extend_from_slice(&eval);
    }
    if let Some(id_bytes) = id_val {
        out.extend_from_slice(b"/ID ");
        out.extend_from_slice(&id_bytes);
    }
    out.extend_from_slice(b">>\n");
    out.extend_from_slice(format!("startxref\n{}\n%%EOF\n", xref_pos).as_bytes());
    Some(out)
}

pub(crate) fn page_count(handle: i64) -> i32 {
    let mut reg = registry().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Some(idx) = reg.get_index_of(&handle) {
        let len = reg.len();
        if len > 0 && idx + 1 < len {
            reg.move_index(idx, len - 1);
        }
        reg.get(&handle)
            .map(|d| crate::xfa::xfa_page_count(d).unwrap_or_else(|| d.get_pages().len()) as i32)
            .unwrap_or(0)
    } else {
        0
    }
}

pub(crate) fn close_document(handle: i64) {
    {
        let mut reg = registry().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        reg.shift_remove(&handle);
    }
    let mut ic = index_cache().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    ic.remove(&handle);
    drop(ic);
    let mut orig = original_state().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    orig.remove(&handle);
}
