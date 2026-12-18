// Hybrid XFA datasets lookup, dynamic XFA form-field wire listing (`FFX2`), and XML
// `<xfa:datasets>` write-back with missing-path creation and Flate re-compression.

use flate2::write::ZlibEncoder;
use flate2::Compression;
use std::io::Write;

/// Look up a field's value inside `/AcroForm /XFA` `<xfa:datasets>` using an AcroForm
/// fully-qualified field name (e.g. `"form1[0].Page1[0].LastName[0]"`), matching pdf.js's
/// `DatasetReader.getValue`.
pub(crate) fn lookup_dataset_value(doc: &Document, field_path: &str) -> Option<String> {
    if field_path.trim().is_empty() {
        return None;
    }
    let packets = extract_xfa_packets(doc)?;
    let ds_xml = packets.datasets_xml()?;
    let root = parse_xml_node(&ds_xml)?;
    let data_root = find_datasets_data_root(&root)?;
    let segs: Vec<SomSegment> = parse_som_path(field_path)
        .into_iter()
        .filter(|s| {
            !s.name.starts_with('#')
                && !matches!(
                    s.name.as_str(),
                    "$data" | "$record" | "xfa" | "$xfa" | "datasets" | "data"
                )
        })
        .collect();
    if segs.is_empty() {
        return None;
    }
    let node = search_dataset_node(data_root, &segs, 0)?;
    let val = data_node_value(node);
    if val.is_empty() { None } else { Some(val) }
}

/// Fallback display value for hybrid static-XFA AcroForm fields whose `/V` is absent,
/// mapping export values to display labels on Choice fields (matching pdf.js `xfaDatasets`).
pub(crate) fn hybrid_field_display_value(
    doc: &Document,
    field_path: &str,
    is_choice: bool,
    options: &[(String, String)],
) -> Option<String> {
    let xfa_val = lookup_dataset_value(doc, field_path)?;
    if is_choice && !options.is_empty() {
        if let Some((_, disp)) = options.iter().find(|(e, d)| e == &xfa_val || d == &xfa_val) {
            return Some(disp.clone());
        }
    }
    Some(xfa_val)
}

/// Depth-first SOM search matching pdf.js `SimpleDOMNode.searchNode`: skips `#...` class
/// markers and allows starting the match at any descendant if root subform wrappers differ.
fn search_dataset_node<'a>(node: &'a XmlNode, segs: &[SomSegment], pos: usize) -> Option<&'a XmlNode> {
    if pos >= segs.len() {
        return Some(node);
    }
    let seg = &segs[pos];
    let want_idx = seg.index.unwrap_or(0);
    // Try direct children matching `seg.name` at `want_idx` first.
    let hits = matching_children(node, &seg.name);
    if let Some(&(ci, _)) = hits.get(want_idx).or_else(|| hits.first()) {
        if let Some(XmlChild::Element(ch)) = node.children.get(ci) {
            if let Some(found) = search_dataset_node(ch, segs, pos + 1) {
                return Some(found);
            }
        }
    }
    // For the first path component, also search descendants (pdf.js skips intermediate wrappers).
    if pos == 0 {
        for ch in node.child_elements() {
            if let Some(found) = search_dataset_node(ch, segs, 0) {
                return Some(found);
            }
        }
    }
    None
}

/// Serialize laid-out interactive XFA fields for `page_index` in the exact `list_form_fields`
/// wire format (base records + `FORM_FIELD_EXT_MAGIC` `"FFX2"` metadata trailer).
pub(crate) fn list_xfa_form_fields_buf(doc: &Document, page_index: i32) -> Option<Vec<u8>> {
    let idx = usize::try_from(page_index).ok()?;
    let pages = build_xfa_pages(doc)?;
    let page = pages.get(idx)?;

    let mut buf = Vec::new();
    buf.extend_from_slice(&(page.fields.len() as u32).to_le_bytes());
    for f in &page.fields {
        buf.extend_from_slice(&f.id.to_le_bytes());
        buf.push(f.type_code);
        for v in f.rect {
            buf.extend_from_slice(&(v as f32).to_le_bytes());
        }
        for s in [&f.name, &f.value] {
            let b = s.as_bytes();
            let len = b.len().min(u16::MAX as usize);
            buf.extend_from_slice(&(len as u16).to_le_bytes());
            buf.extend_from_slice(&b[..len]);
        }
        buf.push(f.checked);
    }
    buf.extend_from_slice(&crate::forms::FORM_FIELD_EXT_MAGIC.to_le_bytes());
    for f in &page.fields {
        buf.extend_from_slice(&f.flags.to_le_bytes());
        buf.extend_from_slice(&f.max_len.to_le_bytes());
        let opts = if f.type_code == 2 { f.options_display.as_slice() } else { &[] };
        let opt_cnt = opts.len().min(u16::MAX as usize);
        buf.extend_from_slice(&(opt_cnt as u16).to_le_bytes());
        for opt in opts.iter().take(opt_cnt) {
            let b = opt.as_bytes();
            let len = b.len().min(u16::MAX as usize);
            buf.extend_from_slice(&(len as u16).to_le_bytes());
            buf.extend_from_slice(&b[..len]);
        }
    }
    Some(buf)
}

/// Update a dynamic-XFA field identified by synthetic `widget_id`, writing back `<xfa:datasets>`.
pub(crate) fn update_xfa_field_by_id(
    doc: &mut Document,
    widget_id: i64,
    update: XfaFieldUpdate<'_>,
) -> bool {
    let Some(pages) = build_xfa_pages(doc) else {
        return false;
    };
    let target = pages
        .iter()
        .flat_map(|p| p.fields.iter())
        .find(|f| f.id == widget_id)
        .cloned();
    let Some(field) = target else {
        return false;
    };
    if field.data_path.is_empty() || field.type_code == 6 {
        return false;
    }
    let new_value = match update {
        XfaFieldUpdate::Text(v) => v.to_string(),
        XfaFieldUpdate::Checkbox(on) => {
            if field.type_code == 5 {
                if on { field.on_value.clone() } else { String::new() }
            } else if on {
                field.on_value.clone()
            } else {
                field.off_value.clone()
            }
        }
        XfaFieldUpdate::Choice(v) => {
            // Map display option back to save/export value when `<items save="1">` is present.
            field
                .options_display
                .iter()
                .position(|d| d == v)
                .and_then(|i| field.options_save.get(i))
                .cloned()
                .unwrap_or_else(|| v.to_string())
        }
    };
    write_dataset_value(doc, &field.data_path, &new_value)
}

/// Synchronize a hybrid static-XFA AcroForm edit back into `/AcroForm /XFA` `<xfa:datasets>`.
pub(crate) fn sync_hybrid_xfa_dataset(doc: &mut Document, field_path: &str, value: &str) -> bool {
    if field_path.trim().is_empty() || !has_xfa(doc) {
        return false;
    }
    write_dataset_value(doc, field_path, value)
}

/// Mutate (creating missing elements along `som_path`) `<xfa:datasets>` inside `doc` and
/// write the re-compressed XML stream back into the PDF document.
fn write_dataset_value(doc: &mut Document, som_path: &str, new_value: &str) -> bool {
    let Some(packets) = extract_xfa_packets(doc) else {
        return false;
    };
    let segs: Vec<(String, usize)> = parse_som_path(som_path)
        .into_iter()
        .filter(|s| {
            !s.name.starts_with('#')
                && !matches!(
                    s.name.as_str(),
                    "$data" | "$record" | "$" | "!" | "xfa" | "$xfa" | "datasets" | "data"
                )
        })
        .map(|s| (sanitize_xml_tag(&s.name), s.index.unwrap_or(0)))
        .filter(|(n, _)| !n.is_empty())
        .collect();
    if segs.is_empty() {
        return false;
    }

    if packets.single_stream {
        let Some((_, Some(stm_id), xdp_xml)) = packets.packets.first() else {
            return false;
        };
        let mut root = parse_xml_node(xdp_xml).unwrap_or_else(default_xdp_root);
        let data_node = ensure_datasets_data_mut(&mut root);
        set_or_create_som_path(data_node, &segs, new_value);
        let mut out_xml = String::new();
        root.write_xml(&mut out_xml);
        return write_stream_flate(doc, *stm_id, out_xml.as_bytes());
    }

    // Array `/XFA`: update existing `"datasets"` stream or insert a fresh one before `"postamble"`.
    let existing_xml = packets.datasets_xml();
    let mut ds_root = existing_xml
        .as_deref()
        .and_then(parse_xml_node)
        .unwrap_or_else(default_datasets_root);
    let data_node = ensure_datasets_data_mut(&mut ds_root);
    set_or_create_som_path(data_node, &segs, new_value);
    let mut out_xml = String::new();
    ds_root.write_xml(&mut out_xml);

    if let Some(ds_id) = packets.datasets_stream_id() {
        write_stream_flate(doc, ds_id, out_xml.as_bytes())
    } else {
        insert_new_datasets_packet(doc, out_xml.as_bytes())
    }
}

fn sanitize_xml_tag(name: &str) -> String {
    let mut out = String::with_capacity(name.len());
    for (i, ch) in name.chars().enumerate() {
        let valid = if i == 0 {
            ch.is_ascii_alphabetic() || ch == '_'
        } else {
            ch.is_ascii_alphanumeric() || matches!(ch, '_' | '-' | '.')
        };
        if valid {
            out.push(ch);
        }
    }
    out
}

fn default_datasets_root() -> XmlNode {
    let mut ds = XmlNode::new(
        "xfa:datasets".to_string(),
        vec![("xmlns:xfa".to_string(), "http://www.xfa.org/schema/xfa-data/1.0/".to_string())],
    );
    ds.children.push(XmlChild::Element(XmlNode::new("xfa:data".to_string(), Vec::new())));
    ds
}

fn default_xdp_root() -> XmlNode {
    let mut xdp = XmlNode::new(
        "xdp:xdp".to_string(),
        vec![("xmlns:xdp".to_string(), "http://ns.adobe.com/xdp/".to_string())],
    );
    xdp.children.push(XmlChild::Element(default_datasets_root()));
    xdp
}

fn ensure_datasets_data_mut(root: &mut XmlNode) -> &mut XmlNode {
    if root.local_name == "data" {
        return root;
    }
    if root.local_name == "datasets" {
        let idx = if let Some(pos) = root
            .children
            .iter()
            .position(|c| matches!(c, XmlChild::Element(e) if e.local_name == "data"))
        {
            pos
        } else {
            root.children.push(XmlChild::Element(XmlNode::new("xfa:data".to_string(), Vec::new())));
            root.children.len() - 1
        };
        if let XmlChild::Element(ref mut d) = root.children[idx] {
            return d;
        }
        unreachable!()
    }
    // Single-stream `<xdp:xdp>`: find or create `<xfa:datasets>` child, then `<xfa:data>`.
    let ds_pos = if let Some(pos) = root
        .children
        .iter()
        .position(|c| matches!(c, XmlChild::Element(e) if e.local_name == "datasets"))
    {
        pos
    } else {
        root.children.push(XmlChild::Element(default_datasets_root()));
        root.children.len() - 1
    };
    if let XmlChild::Element(ref mut ds) = root.children[ds_pos] {
        return ensure_datasets_data_mut(ds);
    }
    unreachable!()
}

/// Walk or create elements along `segs` inside `<xfa:data>` and assign `value` to the leaf.
fn set_or_create_som_path(data_root: &mut XmlNode, segs: &[(String, usize)], value: &str) {
    let mut cur = data_root;
    for (name, idx) in segs {
        let mut count = 0usize;
        let mut found_pos = None;
        for (ci, child) in cur.children.iter().enumerate() {
            if let XmlChild::Element(e) = child {
                if e.local_name == *name {
                    if count == *idx {
                        found_pos = Some(ci);
                        break;
                    }
                    count += 1;
                }
            }
        }
        let target_pos = match found_pos {
            Some(pos) => pos,
            None => {
                let needed = (*idx + 1).saturating_sub(count).min(MAX_XFA_OCCUR);
                for _ in 0..needed {
                    cur.children.push(XmlChild::Element(XmlNode::new(name.clone(), Vec::new())));
                }
                cur.children.len() - 1
            }
        };
        if let XmlChild::Element(ref mut next) = cur.children[target_pos] {
            cur = next;
        } else {
            return;
        }
    }
    cur.set_text(value);
}

fn compress_flate(raw: &[u8]) -> Option<Vec<u8>> {
    let mut enc = ZlibEncoder::new(Vec::new(), Compression::default());
    enc.write_all(raw).ok()?;
    enc.finish().ok()
}

fn write_stream_flate(doc: &mut Document, stm_id: ObjectId, xml_bytes: &[u8]) -> bool {
    let compressed = compress_flate(xml_bytes);
    let Ok(Object::Stream(stream)) = doc.get_object_mut(stm_id) else {
        return false;
    };
    stream.dict.remove(b"DecodeParms");
    if let Some(comp) = compressed {
        stream.dict.set("Filter", name_obj("FlateDecode"));
        stream.dict.set("Length", Object::Integer(comp.len() as i64));
        stream.content = comp;
    } else {
        stream.dict.remove(b"Filter");
        stream.dict.set("Length", Object::Integer(xml_bytes.len() as i64));
        stream.content = xml_bytes.to_vec();
    }
    true
}

fn insert_new_datasets_packet(doc: &mut Document, xml_bytes: &[u8]) -> bool {
    let (dict, content) = match compress_flate(xml_bytes) {
        Some(comp) => (
            dictionary! {
                "Filter" => name_obj("FlateDecode"),
                "Length" => Object::Integer(comp.len() as i64),
            },
            comp,
        ),
        None => (dictionary! { "Length" => Object::Integer(xml_bytes.len() as i64) }, xml_bytes.to_vec()),
    };
    let stm_id = doc.add_object(Stream::new(dict, content));

    let root_id = match doc.trailer.get(b"Root").ok().and_then(|o| o.as_reference().ok()) {
        Some(id) => id,
        None => return false,
    };
    let af_ref = doc
        .get_dictionary(root_id)
        .ok()
        .and_then(|c| c.get(b"AcroForm").ok())
        .and_then(|o| o.as_reference().ok());
    let xfa_ref = xfa_acroform(doc)
        .and_then(|af| af.get(b"XFA").ok())
        .and_then(|o| o.as_reference().ok());

    let splice = |arr: &mut Vec<Object>| {
        let insert_at = if arr.len() >= 2 {
            let last_name = arr[arr.len() - 2]
                .as_str()
                .ok()
                .map(decode_pdf_text)
                .unwrap_or_default();
            if last_name.eq_ignore_ascii_case("postamble") || last_name == "/xdp:xdp" {
                arr.len() - 2
            } else {
                arr.len()
            }
        } else {
            arr.len()
        };
        arr.insert(insert_at, Object::string_literal("datasets"));
        arr.insert(insert_at + 1, Object::Reference(stm_id));
    };

    if let Some(arr_id) = xfa_ref {
        if let Ok(Object::Array(arr)) = doc.get_object_mut(arr_id) {
            splice(arr);
            return true;
        }
    }
    if let Some(af_id) = af_ref {
        if let Ok(af) = doc.get_dictionary_mut(af_id) {
            if let Ok(Object::Array(arr)) = af.get_mut(b"XFA") {
                splice(arr);
                return true;
            }
        }
    } else if let Ok(cat) = doc.get_dictionary_mut(root_id) {
        if let Ok(Object::Dictionary(af)) = cat.get_mut(b"AcroForm") {
            if let Ok(Object::Array(arr)) = af.get_mut(b"XFA") {
                splice(arr);
                return true;
            }
        }
    }
    false
}
