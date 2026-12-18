// XFA extraction from `/Catalog /AcroForm /XFA` and static vs dynamic XFA classification.

/// Extracted XFA packet streams from `/Catalog /AcroForm /XFA`.
#[derive(Clone, Debug)]
struct XfaPackets {
    /// True when `/XFA` is a single XDP stream rather than a `[name, stream, ...]` array.
    single_stream: bool,
    /// `(packet_name, optional_stream_object_id, decoded_xml)` in document order.
    packets: Vec<(String, Option<ObjectId>, String)>,
}

impl XfaPackets {
    fn packet(&self, wanted: &str) -> Option<&str> {
        self.packets
            .iter()
            .find(|(name, _, _)| name.eq_ignore_ascii_case(wanted))
            .map(|(_, _, xml)| xml.as_str())
    }

    /// Return the `<template>...</template>` XML slice, whether from a dedicated `"template"`
    /// packet or embedded inside a single XDP stream.
    fn template_xml(&self) -> Option<String> {
        if let Some(t) = self.packet("template") {
            if !t.trim().is_empty() {
                return Some(t.to_string());
            }
        }
        for (_, _, xml) in &self.packets {
            if let Some(slice) = extract_xml_element_slice(xml, "template") {
                return Some(slice.to_string());
            }
        }
        None
    }

    /// Return the `<xfa:datasets>...</xfa:datasets>` XML slice, whether from a dedicated
    /// `"datasets"` packet or embedded inside a single XDP stream.
    fn datasets_xml(&self) -> Option<String> {
        if let Some(d) = self.packet("datasets") {
            if !d.trim().is_empty() {
                return Some(d.to_string());
            }
        }
        for (_, _, xml) in &self.packets {
            if let Some(slice) = extract_xml_element_slice(xml, "datasets") {
                return Some(slice.to_string());
            }
        }
        None
    }

    /// Locate the indirect `ObjectId` holding the writable datasets XML (either the `"datasets"`
    /// packet stream or the single XDP stream).
    fn datasets_stream_id(&self) -> Option<ObjectId> {
        if self.single_stream {
            return self.packets.first().and_then(|(_, id, _)| *id);
        }
        self.packets
            .iter()
            .find(|(name, _, _)| name.eq_ignore_ascii_case("datasets"))
            .and_then(|(_, id, _)| *id)
    }
}

/// Extract a `<[prefix:]local ...>...</[prefix:]local>` slice from a larger XDP XML document
/// so single-stream XDP payloads can isolate `template` or `datasets` cleanly.
fn extract_xml_element_slice<'a>(xml: &'a str, local: &str) -> Option<&'a str> {
    let bytes = xml.as_bytes();
    let n = bytes.len();
    let mut i = 0usize;
    while i < n {
        let Some(rel) = xml[i..].find('<') else {
            break;
        };
        let start = i + rel;
        i = start + 1;
        if i >= n {
            break;
        }
        let first = bytes[i];
        if first == b'/' || first == b'!' || first == b'?' {
            continue;
        }
        let name_start = i;
        while i < n && !bytes[i].is_ascii_whitespace() && bytes[i] != b'>' && bytes[i] != b'/' {
            i += 1;
        }
        let full_name = &xml[name_start..i];
        let tag_local = full_name.rsplit(':').next().unwrap_or(full_name);
        if tag_local != local {
            continue;
        }
        // Scan to end of opening tag, respecting quotes.
        let mut in_quote: Option<u8> = None;
        while i < n {
            let b = bytes[i];
            if let Some(q) = in_quote {
                if b == q {
                    in_quote = None;
                }
            } else if b == b'"' || b == b'\'' {
                in_quote = Some(b);
            } else if b == b'>' {
                if i > start && bytes[i - 1] == b'/' {
                    return Some(&xml[start..=i]);
                }
                i += 1;
                break;
            }
            i += 1;
        }
        // Track nested occurrences of the same local tag to find the matching closing tag.
        let mut depth = 1usize;
        while i < n && depth > 0 {
            let Some(next_lt) = xml[i..].find('<') else {
                return Some(&xml[start..]);
            };
            let pos = i + next_lt;
            if xml[pos..].starts_with("<!--") {
                i = xml[pos + 4..].find("-->").map(|e| pos + 4 + e + 3).unwrap_or(n);
                continue;
            }
            if xml[pos..].starts_with("<![CDATA[") {
                i = xml[pos + 9..].find("]]>").map(|e| pos + 9 + e + 3).unwrap_or(n);
                continue;
            }
            let mut j = pos + 1;
            let is_close = j < n && bytes[j] == b'/';
            if is_close {
                j += 1;
            }
            let ns = j;
            while j < n && !bytes[j].is_ascii_whitespace() && bytes[j] != b'>' && bytes[j] != b'/'
            {
                j += 1;
            }
            let tn = &xml[ns..j];
            let tl = tn.rsplit(':').next().unwrap_or(tn);
            // Advance to closing '>'
            let mut q: Option<u8> = None;
            let mut self_closing = false;
            while j < n {
                let b = bytes[j];
                if let Some(qc) = q {
                    if b == qc {
                        q = None;
                    }
                } else if b == b'"' || b == b'\'' {
                    q = Some(b);
                } else if b == b'>' {
                    self_closing = !is_close && j > pos && bytes[j - 1] == b'/';
                    j += 1;
                    break;
                }
                j += 1;
            }
            if tl == local {
                if is_close {
                    depth -= 1;
                    if depth == 0 {
                        return Some(&xml[start..j]);
                    }
                } else if !self_closing {
                    depth += 1;
                }
            }
            i = j;
        }
        return Some(&xml[start..]);
    }
    None
}

/// Decompress one XFA stream via the crate's filter pipeline with a safety cap.
fn decode_xfa_stream(doc: &Document, stream: &Stream) -> Option<String> {
    if stream.content.len() > MAX_XFA_PACKET_BYTES {
        return None;
    }
    let decoded = if stream.dict.get(b"Filter").is_err() {
        stream.content.clone()
    } else {
        let specs = crate::filters::filter_specs_from_dict(doc, &stream.dict);
        if specs.is_empty() {
            stream.content.clone()
        } else {
            crate::filters::decode_stream_chain(stream.content.clone(), &specs, doc)?
        }
    };
    if decoded.len() > MAX_XFA_PACKET_BYTES {
        return None;
    }
    let raw = String::from_utf8_lossy(&decoded);
    let trimmed = raw.strip_prefix('\u{FEFF}').unwrap_or(&raw);
    Some(trimmed.to_string())
}

/// Locate the `/Catalog /AcroForm` dictionary.
fn xfa_acroform(doc: &Document) -> Option<&Dictionary> {
    doc.catalog()
        .ok()?
        .get(b"AcroForm")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_dict().ok())
}

/// Returns true when `/Catalog /AcroForm /XFA` is a non-empty stream or packet array.
pub(crate) fn has_xfa(doc: &Document) -> bool {
    let Some(af) = xfa_acroform(doc) else {
        return false;
    };
    let Ok(xfa_raw) = af.get(b"XFA") else {
        return false;
    };
    match deref(doc, xfa_raw).unwrap_or(xfa_raw) {
        Object::Stream(s) => !s.content.is_empty(),
        Object::Array(arr) => !arr.is_empty(),
        _ => false,
    }
}

/// Extract and decompress all `/Catalog /AcroForm /XFA` packets.
fn extract_xfa_packets(doc: &Document) -> Option<XfaPackets> {
    let af = xfa_acroform(doc)?;
    let xfa_raw = af.get(b"XFA").ok()?;
    let xfa_ref_id = xfa_raw.as_reference().ok();
    let xfa_obj = deref(doc, xfa_raw).unwrap_or(xfa_raw);

    match xfa_obj {
        Object::Stream(stream) => {
            let xml = decode_xfa_stream(doc, stream)?;
            if xml.trim().is_empty() {
                return None;
            }
            Some(XfaPackets {
                single_stream: true,
                packets: vec![("xdp:xdp".to_string(), xfa_ref_id, xml)],
            })
        }
        Object::Array(arr) => {
            if arr.is_empty() {
                return None;
            }
            let mut packets = Vec::new();
            let mut total_bytes = 0usize;
            let mut i = 0usize;
            while i + 1 < arr.len() {
                let name = match deref(doc, &arr[i]).unwrap_or(&arr[i]) {
                    Object::String(s, _) => decode_pdf_text(s),
                    Object::Name(n) => String::from_utf8_lossy(n).into_owned(),
                    _ => String::new(),
                };
                let stm_id = arr[i + 1].as_reference().ok();
                if let Some(Object::Stream(stream)) = deref(doc, &arr[i + 1]) {
                    if let Some(xml) = decode_xfa_stream(doc, stream) {
                        total_bytes = total_bytes.saturating_add(xml.len());
                        if total_bytes > MAX_XFA_TOTAL_BYTES {
                            break;
                        }
                        packets.push((name, stm_id, xml));
                    }
                }
                i += 2;
            }
            if packets.is_empty() {
                None
            } else {
                Some(XfaPackets { single_stream: false, packets })
            }
        }
        _ => None,
    }
}

/// True when `/Catalog /NeedsRendering` is explicitly `true`.
fn catalog_needs_rendering(doc: &Document) -> bool {
    doc.catalog()
        .ok()
        .and_then(|c| c.get(b"NeedsRendering").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_bool().ok())
        .unwrap_or(false)
}

/// Check whether page 0 contains the standard Adobe dynamic-XFA "Please wait..." stub message.
fn first_page_is_xfa_placeholder(doc: &Document) -> bool {
    let pages = doc.get_pages();
    if pages.is_empty() {
        return true;
    }
    if pages.len() > 2 {
        return false;
    }
    let Some(&page_id) = pages.values().next() else {
        return false;
    };
    // Quick text extraction of page 0 via content stream ops (fast, no image decoding).
    let (ops, _) = crate::content::page_operations(doc, page_id);
    if ops.is_empty() {
        return true;
    }
    let mut joined = String::new();
    for op in &ops {
        if matches!(op.operator.as_str(), "Tj" | "'" | "\"") {
            for arg in &op.operands {
                if let Object::String(s, _) = arg {
                    joined.push_str(&decode_pdf_text(s));
                }
            }
        } else if op.operator == "TJ" {
            if let Some(Object::Array(arr)) = op.operands.first() {
                for item in arr {
                    if let Object::String(s, _) = item {
                        joined.push_str(&decode_pdf_text(s));
                    }
                }
            }
        }
    }
    // Also try full text-only interpretation if raw TJ strings used custom encoding/ToUnicode.
    if joined.len() < 20 {
        let res = resources_dict(doc, page_id);
        let gs = GraphicsState { ctm: page_base_matrix(doc, page_id), ..Default::default() };
        let mut prims = Vec::new();
        interpret_content(doc, &ops, res.as_ref(), gs, &mut prims, 0, true);
        for p in &prims {
            if let Prim::Text { text, .. } = p {
                joined.push_str(text);
            }
        }
    }
    let lower = joined.to_ascii_lowercase();
    let has_please_wait = lower.contains("please wait");
    let has_stub_body = lower.contains("not eventually replaced")
        || lower.contains("proper version of adobe")
        || lower.contains("upgrade to the latest version of adobe")
        || lower.contains("pdf viewer may not be able to display this type of document");
    (has_please_wait && has_stub_body)
        || lower.contains("if this message is not eventually replaced")
}

/// Detect whether `doc` is a dynamic/pure XFA PDF that must be laid out and rendered by the
/// XFA engine rather than the regular PDF page content interpreter.
///
/// Static XFA PDFs (AcroForm + real pre-rendered PDF pages without `/NeedsRendering true`)
/// return `false` so their native PDF pages render normally while still syncing `datasets`.
pub(crate) fn is_dynamic_xfa(doc: &Document) -> bool {
    if !has_xfa(doc) {
        return false;
    }
    let Some(packets) = extract_xfa_packets(doc) else {
        return false;
    };
    if packets.template_xml().is_none() {
        return false;
    }
    if catalog_needs_rendering(doc) {
        return true;
    }
    first_page_is_xfa_placeholder(doc)
}
