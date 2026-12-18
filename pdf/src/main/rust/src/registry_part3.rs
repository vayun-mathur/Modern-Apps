// Registry helpers: `/Encrypt` raw-load masking, wider `startxref` scan,
// hybrid `/XRefStm` supplementation (Item 1), `/Pages` tree normalization
// (Item 7), and original-state capture for incremental updates (Item 12).

/// Original document state retained for encrypted or digitally signed PDFs so
/// `save_document` can append a true incremental update (Item 12).
pub(crate) struct SavedOrigin {
    pub(crate) raw_bytes: Vec<u8>,
    pub(crate) orig_objects: HashMap<ObjectId, Object>,
    pub(crate) orig_xref_start: usize,
    pub(crate) encryption: Option<SavedEncryptMeta>,
    pub(crate) has_signature: bool,
}

const MAX_ORIGIN_BYTES: usize = 32 * 1024 * 1024;

pub(crate) fn original_state() -> &'static Mutex<HashMap<i64, SavedOrigin>> {
    static ORIG: OnceLock<Mutex<HashMap<i64, SavedOrigin>>> = OnceLock::new();
    ORIG.get_or_init(|| Mutex::new(HashMap::new()))
}

fn detect_has_signature(doc: &Document) -> bool {
    if let Ok(cat) = doc.catalog() {
        if let Some(af) = cat.get(b"AcroForm").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok()) {
            let sig_flags = af.get(b"SigFlags").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(num).unwrap_or(0.0) as u32;
            if sig_flags & 1 != 0 {
                return true;
            }
        }
    }
    doc.objects.values().any(|obj| {
        obj.as_dict().ok().is_some_and(|d| {
            d.has_type(b"Sig")
                || (d.get(b"FT").ok().and_then(|o| o.as_name().ok()) == Some(b"Sig")
                    && d.get(b"V").is_ok())
        })
    })
}

fn build_saved_origin(
    bytes: &[u8],
    doc: &Document,
    enc_meta: Option<SavedEncryptMeta>,
) -> Option<SavedOrigin> {
    if bytes.len() > MAX_ORIGIN_BYTES {
        return None;
    }
    let has_signature = detect_has_signature(doc);
    if enc_meta.is_none() && !has_signature {
        return None;
    }
    Some(SavedOrigin {
        raw_bytes: bytes.to_vec(),
        orig_objects: doc.objects.iter().map(|(&k, v)| (k, v.clone())).collect(),
        orig_xref_start: doc.xref_start,
        encryption: enc_meta,
        has_signature,
    })
}

/// Replace `/Encrypt` (exact name, not `/EncryptMetadata`) with `/Xncrypt`
/// (same 8-byte length -> zero byte offset shifts!) inside `trailer << ... >>`
/// and `/Type /XRef` stream dictionaries so `lopdf` loads all objects via
/// `load_objects_raw` without invoking its broken decryption handler.
fn mask_encrypt_for_raw_load(bytes: &[u8]) -> Option<Vec<u8>> {
    if find_subsequence(bytes, b"/Encrypt", 0).is_none() {
        return None;
    }
    let mut out = bytes.to_vec();
    let mut changed = false;
    let mask_range = |buf: &mut [u8], start: usize, end: usize, changed: &mut bool| {
        let mut p = start;
        while p + 8 <= end {
            if &buf[p..p + 8] == b"/Encrypt" {
                let boundary = p + 8 == end
                    || is_pdf_ws(buf[p + 8])
                    || matches!(buf[p + 8], b'<' | b'[' | b'/' | b'(');
                if boundary {
                    buf[p + 1] = b'X';
                    *changed = true;
                    p += 8;
                    continue;
                }
            }
            p += 1;
        }
    };

    // 1. Mask inside every `trailer << ... >>` dictionary.
    let mut search = 0usize;
    let n = out.len();
    while let Some(rel) = out[search..].windows(7).position(|w| w == b"trailer") {
        let abs = search + rel;
        search = abs + 7;
        let mut i = abs + 7;
        while i < n && is_pdf_ws(out[i]) {
            i += 1;
        }
        if i + 1 < n && out[i] == b'<' && out[i + 1] == b'<' {
            let start = i;
            let mut depth = 0i32;
            while i < n {
                if out[i] == b'(' {
                    let mut nest = 1usize;
                    i += 1;
                    while i < n && nest > 0 {
                        match out[i] {
                            b'\\' => i += 1,
                            b'(' => nest += 1,
                            b')' => nest -= 1,
                            _ => {}
                        }
                        i += 1;
                    }
                    continue;
                }
                if i + 1 < n && out[i] == b'<' && out[i + 1] == b'<' {
                    depth += 1;
                    i += 2;
                } else if out[i] == b'<' {
                    // Hex string `<...>`: skip to its closing `>` so `>>>` never
                    // mis-parses as `>>` + `>`.
                    i += 1;
                    while i < n && out[i] != b'>' {
                        i += 1;
                    }
                    if i < n {
                        i += 1;
                    }
                } else if i + 1 < n && out[i] == b'>' && out[i + 1] == b'>' {
                    depth -= 1;
                    i += 2;
                    if depth == 0 {
                        mask_range(&mut out, start, i, &mut changed);
                        break;
                    }
                } else {
                    i += 1;
                }
            }
        }
    }

    // 2. Mask inside every `/Type /XRef` stream dictionary (plain text before `stream`).
    let mut from = 0usize;
    let mut count = 0u32;
    while let Some(hit) = find_subsequence(&out, b"/XRef", from) {
        from = hit + 5;
        count += 1;
        if count > 64 {
            break;
        }
        let back = hit.saturating_sub(4096);
        // Find the `obj` header that opens this /XRef object, NOT the last `<<`
        // (an inline `/Encrypt << /CF << ... >> >>` before `/Type /XRef` contains
        // nested `<<`s after `/Encrypt`).
        let start = out[back..hit]
            .windows(3)
            .rposition(|w| w == b"obj")
            .map(|p| back + p + 3)
            .unwrap_or(back);
        let win_end = (hit + 8192).min(out.len());
        let end = find_subsequence(&out[..win_end], b"stream", hit).unwrap_or(win_end);
        mask_range(&mut out, start, end, &mut changed);
    }

    changed.then_some(out)
}

fn restore_masked_encrypt(doc: &mut Document) {
    if let Some(v) = doc.trailer.remove(b"Xncrypt") {
        doc.trailer.set("Encrypt", v);
    }
    for obj in doc.objects.values_mut() {
        if let Object::Stream(st) = obj {
            if st.dict.has_type(b"XRef") {
                if let Some(v) = st.dict.remove(b"Xncrypt") {
                    st.dict.set("Encrypt", v);
                }
            }
        }
    }
}

/// Item 6: Scan backwards in 1024-byte chunks through `bytes` (without requiring
/// `%%EOF` within the last 512 bytes) for `startxref <offset>`. If found with
/// trailing garbage or missing `%%EOF`, return a cleanly terminated copy so
/// `lopdf` can parse the real xref table/stream.
fn trim_tail_to_startxref(bytes: &[u8]) -> Option<Vec<u8>> {
    let pdf_start = find_pdf_header(bytes);
    let body = &bytes[pdf_start..];
    if body.len() < 16 {
        return None;
    }
    let kw = b"startxref";
    let mut end = body.len();
    let mut found_pos: Option<usize> = None;
    while end > 0 {
        let start = end.saturating_sub(1024 + kw.len());
        if let Some(rel) = body[start..end].windows(kw.len()).rposition(|w| w == kw) {
            let abs = start + rel;
            // Parse the integer offset after `startxref`.
            let mut p = abs + kw.len();
            while p < body.len() && is_pdf_ws(body[p]) {
                p += 1;
            }
            let num_start = p;
            while p < body.len() && body[p].is_ascii_digit() {
                p += 1;
            }
            if p > num_start {
                if let Ok(off) = std::str::from_utf8(&body[num_start..p]).unwrap_or("").parse::<usize>() {
                    if off < abs {
                        found_pos = Some(p);
                        break;
                    }
                }
            }
        }
        if start == 0 {
            break;
        }
        end = end.saturating_sub(1024);
    }
    let end_after_off = found_pos?;
    // Only worth retrying if there was leading garbage, trailing garbage, or missing %%EOF.
    if pdf_start == 0 && body.len() - end_after_off <= 32 && body[end_after_off..].windows(5).any(|w| w == b"%%EOF") {
        return None;
    }
    let mut out = Vec::with_capacity(end_after_off + 8);
    out.extend_from_slice(&body[..end_after_off]);
    out.extend_from_slice(b"\n%%EOF\n");
    Some(out)
}

/// Extract an integer following `key` inside a raw dictionary slice.
fn int_after_key(dict: &[u8], key: &[u8]) -> Option<usize> {
    let mut from = 0usize;
    let n = dict.len();
    while let Some(rel) = dict[from..].windows(key.len()).position(|w| w == key) {
        let mut i = from + rel + key.len();
        from = from + rel + 1;
        if i < n && !is_pdf_ws(dict[i]) {
            continue;
        }
        while i < n && is_pdf_ws(dict[i]) {
            i += 1;
        }
        let s = i;
        while i < n && dict[i].is_ascii_digit() {
            i += 1;
        }
        if i > s {
            return std::str::from_utf8(&dict[s..i]).ok()?.parse().ok();
        }
    }
    None
}

/// Find the end of one indirect object starting at `body[off..]`, respecting
/// `stream ... endstream` so binary data containing `endobj` does not truncate it.
fn slice_indirect_object(body: &[u8], off: usize) -> Option<((u32, u16), &[u8])> {
    let slice = body.get(off..)?;
    let mut p = 0usize;
    while p < slice.len() && is_pdf_ws(slice[p]) {
        p += 1;
    }
    let ns = p;
    while p < slice.len() && slice[p].is_ascii_digit() {
        p += 1;
    }
    let num: u32 = std::str::from_utf8(&slice[ns..p]).ok()?.parse().ok()?;
    while p < slice.len() && is_pdf_ws(slice[p]) {
        p += 1;
    }
    let gs = p;
    while p < slice.len() && slice[p].is_ascii_digit() {
        p += 1;
    }
    let gen: u16 = std::str::from_utf8(&slice[gs..p]).ok()?.parse().ok()?;
    while p < slice.len() && is_pdf_ws(slice[p]) {
        p += 1;
    }
    if !slice[p..].starts_with(b"obj") {
        return None;
    }
    p += 3;
    let n = slice.len();
    while p < n {
        if slice[p] == b'(' {
            let mut nest = 1usize;
            p += 1;
            while p < n && nest > 0 {
                match slice[p] {
                    b'\\' => p += 1,
                    b'(' => nest += 1,
                    b')' => nest -= 1,
                    _ => {}
                }
                p += 1;
            }
            continue;
        }
        if slice[p..].starts_with(b"stream")
            && p > 0
            && (is_pdf_ws(slice[p - 1]) || slice[p - 1] == b'>')
        {
            let after = p + 6;
            let end_stm = find_subsequence(slice, b"endstream", after)?;
            p = end_stm + 9;
            continue;
        }
        if slice[p..].starts_with(b"endobj") {
            return Some(((num, gen), &slice[..p + 6]));
        }
        p += 1;
    }
    None
}

/// Parse one or more raw indirect-object slices using `lopdf` via a tiny
/// synthetic classic-xref wrapper.
fn parse_objects_from_slices(slices: &[((u32, u16), &[u8])]) -> HashMap<ObjectId, Object> {
    if slices.is_empty() {
        return HashMap::new();
    }
    let mut mini = b"%PDF-1.7\n".to_vec();
    let mut by_id: std::collections::BTreeMap<u32, (u16, usize)> = std::collections::BTreeMap::new();
    for &((num, gen), raw) in slices {
        let off = mini.len();
        mini.extend_from_slice(raw);
        mini.push(b'\n');
        by_id.insert(num, (gen, off));
    }
    let max_id = by_id.keys().next_back().copied().unwrap_or(0);
    let xref_pos = mini.len();
    mini.extend_from_slice(b"xref\n0 1\n0000000000 65535 f \n");
    for (&num, &(gen, off)) in &by_id {
        mini.extend_from_slice(format!("{num} 1\n{off:010} {gen:05} n \n").as_bytes());
    }
    mini.extend_from_slice(
        format!("trailer\n<< /Size {} >>\nstartxref\n{xref_pos}\n%%EOF\n", max_id + 1).as_bytes(),
    );
    Document::load_mem(&mini).map(|d| d.objects.into_iter().collect()).unwrap_or_default()
}
