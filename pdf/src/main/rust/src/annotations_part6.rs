pub(crate) fn list_annotations(handle: i64, page_index: i32) -> Option<Vec<u8>> {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    let page_id = nth_page_id(doc, page_index)?;
    let base = page_base_matrix(doc, page_id);

    let mut records: Vec<(i64, u8, [f64; 4], u32, String)> = Vec::new();
    if let Some(Object::Array(annots)) = doc
        .get_dictionary(page_id)
        .ok()
        .and_then(|d| d.get(b"Annots").ok())
        .and_then(|o| deref(doc, o))
    {
        for a in annots {
            // Direct annotation dictionaries are skipped deliberately: the
            // `encode_id` in the record below is the handle the editor uses to
            // select, move and delete the annotation, and a direct dictionary
            // has no ObjectId to fill it with. Surfacing one under a sentinel id
            // would offer edit affordances that silently do nothing. §12.5.2
            // permits the direct form and `render_annotations` paints it, so
            // such an annotation is visible but not selectable — a known and
            // accepted divergence, not an oversight.
            let id = match a.as_reference() {
                Ok(id) => id,
                Err(_) => continue,
            };
            let dict = match doc.get_dictionary(id) {
                Ok(d) => d,
                Err(_) => continue,
            };
            let subtype = dict.get(b"Subtype").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(|o| o.as_name().ok());
            let code = subtype.map(subtype_code).unwrap_or(0);
            // Report rects in displayed space so the editor's hit-testing and
            // selection boxes line up with the (rotation-baked) render.
            let rect = match annot_rect_with_fallback(doc, dict) {
                Some(r) => {
                    let n = normalize_rect(r);
                    let (dx0, dy0) = transform(&base, n[0], n[1]);
                    let (dx1, dy1) = transform(&base, n[2], n[3]);
                    normalize_rect([dx0, dy0, dx1, dy1])
                }
                None => continue,
            };
            // Item 19: inherit missing /C from /IRT parent if present, and deref /Contents
            // (falling back to linked /Popup /Contents when empty).
            let color = if dict.get(b"C").is_ok() {
                annot_color(doc, dict)
            } else if let Some(irt) = dict
                .get(b"IRT")
                .ok()
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_dict().ok())
            {
                annot_color(doc, irt)
            } else {
                annot_color(doc, dict)
            };
            let mut contents = dict
                .get(b"Contents")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_str().ok())
                .map(decode_pdf_text)
                .unwrap_or_default();
            if contents.is_empty() {
                if let Some(popup) = dict
                    .get(b"Popup")
                    .ok()
                    .and_then(|o| deref(doc, o))
                    .and_then(|o| o.as_dict().ok())
                {
                    contents = popup
                        .get(b"Contents")
                        .ok()
                        .and_then(|o| deref(doc, o).or(Some(o)))
                        .and_then(|o| o.as_str().ok())
                        .map(decode_pdf_text)
                        .unwrap_or_default();
                }
            }
            records.push((encode_id(id), code, rect, color, contents));
        }
    }

    let mut buf = Vec::new();
    buf.extend_from_slice(&(records.len() as u32).to_le_bytes());
    for (id, code, rect, color, contents) in records {
        buf.extend_from_slice(&id.to_le_bytes());
        buf.push(code);
        for v in rect {
            buf.extend_from_slice(&(v as f32).to_le_bytes());
        }
        buf.extend_from_slice(&color.to_le_bytes());
        let b = contents.as_bytes();
        let len = b.len().min(u16::MAX as usize);
        buf.extend_from_slice(&(len as u16).to_le_bytes());
        buf.extend_from_slice(&b[..len]);
    }
    Some(buf)
}

/// Encode a PDF text string (§7.9.2): PDFDocEncoding bytes when every
/// character is representable there, otherwise UTF-16BE with its FE FF BOM.
/// Never the Rust string's UTF-8 bytes, which no conforming reader may
/// interpret as text-string characters.
pub(crate) fn encode_pdf_text(s: &str) -> Object {
    Object::String(encode_pdf_text_bytes(s), lopdf::StringFormat::Literal)
}

pub(crate) fn encode_pdf_text_bytes(s: &str) -> Vec<u8> {
    if let Some(bytes) = pdfdoc_bytes(s) {
        return bytes;
    }
    let mut out = vec![0xFE, 0xFF];
    for unit in s.encode_utf16() {
        out.extend_from_slice(&unit.to_be_bytes());
    }
    out
}

fn pdfdoc_bytes(s: &str) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(s.len());
    for c in s.chars() {
        out.push(pdfdoc_byte(c)?);
    }
    Some(out)
}

/// PDFDocEncoding (ISO 32000 Annex D.3) byte for `c`, where defined.
fn pdfdoc_byte(c: char) -> Option<u8> {
    Some(match c {
        '\u{02D8}' => 0x18, '\u{02C7}' => 0x19, '\u{02C6}' => 0x1A,
        '\u{02D9}' => 0x1B, '\u{02DD}' => 0x1C, '\u{02DB}' => 0x1D,
        '\u{02DA}' => 0x1E, '\u{02DC}' => 0x1F,
        '\u{2022}' => 0x80, '\u{2020}' => 0x81, '\u{2021}' => 0x82,
        '\u{2026}' => 0x83, '\u{2014}' => 0x84, '\u{2013}' => 0x85,
        '\u{0192}' => 0x86, '\u{2044}' => 0x87, '\u{2039}' => 0x88,
        '\u{203A}' => 0x89, '\u{2212}' => 0x8A, '\u{2030}' => 0x8B,
        '\u{201E}' => 0x8C, '\u{201C}' => 0x8D, '\u{201D}' => 0x8E,
        '\u{2018}' => 0x8F, '\u{2019}' => 0x90, '\u{201A}' => 0x91,
        '\u{2122}' => 0x92, '\u{FB01}' => 0x93, '\u{FB02}' => 0x94,
        '\u{0141}' => 0x95, '\u{0152}' => 0x96, '\u{0160}' => 0x97,
        '\u{0178}' => 0x98, '\u{017D}' => 0x99, '\u{0131}' => 0x9A,
        '\u{0142}' => 0x9B, '\u{0153}' => 0x9C, '\u{0161}' => 0x9D,
        '\u{017E}' => 0x9E, '\u{20AC}' => 0xA0,
        // 0xA1..=0xFF coincide with Latin-1, except 0xAD (undefined).
        c if ('\u{20}'..='\u{7E}').contains(&c) => c as u8,
        c if ('\u{A1}'..='\u{FF}').contains(&c) && c != '\u{AD}' => c as u8,
        _ => return None,
    })
}

fn pdfdoc_char(b: u8) -> Option<char> {
    // Inverse of `pdfdoc_byte`; scanning a fixed 32-entry special table plus
    // the two identity ranges beats carrying a second copy of the table.
    const SPECIAL: [(char, u8); 40] = [
        ('\u{02D8}', 0x18), ('\u{02C7}', 0x19), ('\u{02C6}', 0x1A),
        ('\u{02D9}', 0x1B), ('\u{02DD}', 0x1C), ('\u{02DB}', 0x1D),
        ('\u{02DA}', 0x1E), ('\u{02DC}', 0x1F), ('\u{2022}', 0x80),
        ('\u{2020}', 0x81), ('\u{2021}', 0x82), ('\u{2026}', 0x83),
        ('\u{2014}', 0x84), ('\u{2013}', 0x85), ('\u{0192}', 0x86),
        ('\u{2044}', 0x87), ('\u{2039}', 0x88), ('\u{203A}', 0x89),
        ('\u{2212}', 0x8A), ('\u{2030}', 0x8B), ('\u{201E}', 0x8C),
        ('\u{201C}', 0x8D), ('\u{201D}', 0x8E), ('\u{2018}', 0x8F),
        ('\u{2019}', 0x90), ('\u{201A}', 0x91), ('\u{2122}', 0x92),
        ('\u{FB01}', 0x93), ('\u{FB02}', 0x94), ('\u{0141}', 0x95),
        ('\u{0152}', 0x96), ('\u{0160}', 0x97), ('\u{0178}', 0x98),
        ('\u{017D}', 0x99), ('\u{0131}', 0x9A), ('\u{0142}', 0x9B),
        ('\u{0153}', 0x9C), ('\u{0161}', 0x9D), ('\u{017E}', 0x9E),
        ('\u{20AC}', 0xA0),
    ];
    if let Some((c, _)) = SPECIAL.iter().find(|(_, code)| *code == b) {
        return Some(*c);
    }
    match b {
        0x20..=0x7E => char::from_u32(b as u32),
        0xA1..=0xFF if b != 0xAD => char::from_u32(b as u32),
        _ => None,
    }
}
