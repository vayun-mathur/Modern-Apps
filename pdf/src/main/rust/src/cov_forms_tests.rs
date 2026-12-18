//! Coverage tests for forms destination resolution and color component packing.
use crate::*;

fn doc_with_dests() -> (Document, ObjectId) {
    let mut doc = Document::with_version("1.7");
    let pages_id = doc.new_object_id();
    let page_id = doc.add_object(dictionary! { "Type" => "Page", "Parent" => pages_id });
    doc.objects.insert(
        pages_id,
        Object::Dictionary(dictionary! {
        "Type" => "Pages", "Kids" => Object::Array(vec![page_id.into()]), "Count" => 1 }),
    );
    let mut dests = Dictionary::new();
    dests.set("chap1", Object::Array(vec![Object::Reference(page_id), name_obj("XYZ")]));
    let catalog_id = doc.add_object(dictionary! {
    "Type" => "Catalog", "Pages" => pages_id, "Dests" => Object::Dictionary(dests) });
    doc.trailer.set("Root", catalog_id);
    (doc, page_id)
}

#[test]
fn resolve_dest_direct_named_and_unknown() {
    let (doc, page_id) = doc_with_dests();
    let mut pi = HashMap::new();
    pi.insert(page_id, 3i32);
    let direct = Object::Array(vec![Object::Reference(page_id), name_obj("Fit")]);
    assert_eq!(resolve_dest(&doc, &direct, &pi), 3);
    assert_eq!(resolve_dest(&doc, &name_obj("chap1"), &pi), 3, "named dest via /Dests");
    assert_eq!(resolve_dest(&doc, &Object::string_literal("chap1"), &pi), 3);
    assert_eq!(resolve_dest(&doc, &name_obj("missing"), &pi), -1);
    assert_eq!(resolve_dest(&doc, &Object::Integer(1), &pi), -1);
    assert_eq!(resolve_dest(&doc, &Object::Array(vec![]), &pi), -1);
    // Page not in index -> -1, not a panic.
    assert_eq!(resolve_dest(&doc, &direct, &HashMap::new()), -1);
}

#[test]
fn dest_array_unwraps_dict_d() {
    let (doc, page_id) = doc_with_dests();
    let inner = vec![Object::Reference(page_id)];
    let arr = Object::Array(inner.clone());
    assert_eq!(dest_array(&doc, &arr), Some(inner.clone()));
    let wrapped = Object::Dictionary(dictionary! { "D" => arr.clone() });
    assert_eq!(dest_array(&doc, &wrapped), Some(inner));
    assert_eq!(dest_array(&doc, &Object::Integer(5)), None);
    assert_eq!(named_dest(&doc, b"nope"), None);
}

/// One-page form with a single widget that is also its terminal field.
fn single_field_handle(ft: &str, opt: Option<Object>) -> (i64, ObjectId) {
    let mut doc = Document::with_version("1.7");
    let pages_id = doc.new_object_id();
    let widget = doc.add_object(dictionary! {
        "Type" => name_obj("Annot"), "Subtype" => name_obj("Widget"),
        "Rect" => rect_obj([0.0, 0.0, 200.0, 24.0]),
        "FT" => name_obj(ft), "T" => Object::string_literal("field"),
        "DA" => Object::string_literal("/Helv 10 Tf 0 g"),
    });
    if let Some(opt) = opt {
        doc.get_dictionary_mut(widget).unwrap().set("Opt", opt);
    }
    let page = doc.add_object(dictionary! {
        "Type" => name_obj("Page"), "Parent" => Object::Reference(pages_id),
        "MediaBox" => rect_obj([0.0, 0.0, 612.0, 792.0]),
        "Annots" => Object::Array(vec![Object::Reference(widget)]),
    });
    doc.objects.insert(
        pages_id,
        Object::Dictionary(dictionary! {
        "Type" => name_obj("Pages"),
        "Kids" => Object::Array(vec![Object::Reference(page)]), "Count" => 1 }),
    );
    let acro = doc.add_object(dictionary! {
    "Fields" => Object::Array(vec![Object::Reference(widget)]) });
    let cat = doc.add_object(dictionary! {
    "Type" => name_obj("Catalog"), "Pages" => Object::Reference(pages_id),
    "AcroForm" => Object::Reference(acro) });
    doc.trailer.set("Root", cat);
    let handle = next_handle();
    registry().lock().unwrap_or_else(|e| e.into_inner()).insert(handle, doc);
    (handle, widget)
}

fn raw_value_and_appearance(handle: i64, widget: ObjectId) -> (Vec<u8>, Vec<u8>) {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle).expect("doc");
    let dict = doc.get_dictionary(widget).expect("widget");
    let v = match dict.get(b"V").expect("/V") {
        Object::String(s, _) => s.clone(),
        other => panic!("/V is not a string: {other:?}"),
    };
    let content = dict
        .get(b"AP")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|ap| ap.get(b"N").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_stream().ok())
        .map(|s| s.content.clone())
        .unwrap_or_default();
    (v, content)
}

/// Decode the `Tj` operands of an appearance stream as WinAnsi bytes.
fn appearance_text(content: &[u8]) -> String {
    let win = encoding::win_ansi();
    let mut out = String::new();
    for op in crate::content::parse_operations_lenient(content) {
        if op.operator == "Tj" {
            if let Some(Object::String(bytes, _)) = op.operands.first() {
                out.extend(bytes.iter().map(|b| win.get(&(*b as u32)).copied().unwrap_or('?')));
            }
        }
    }
    out
}

fn listed_value(handle: i64) -> String {
    let buf = list_form_fields(handle, 0).expect("fields");
    let count = u32::from_le_bytes(buf[0..4].try_into().unwrap());
    assert_eq!(count, 1);
    // id(8) type(1) rect(16) then name len+bytes, value len+bytes
    let mut p = 4 + 8 + 1 + 16;
    let nlen = u16::from_le_bytes(buf[p..p + 2].try_into().unwrap()) as usize;
    p += 2 + nlen;
    let vlen = u16::from_le_bytes(buf[p..p + 2].try_into().unwrap()) as usize;
    p += 2;
    String::from_utf8(buf[p..p + vlen].to_vec()).expect("wire value is UTF-8")
}

#[test]
fn text_field_non_ascii_value_round_trips_without_mojibake() {
    // 'café — €' is representable in PDFDocEncoding and in WinAnsi, but its
    // UTF-8 bytes are neither: writing them verbatim makes §7.9.2 readers
    // (including decode_pdf_text) show 'café' as 'cafÃ©' etc.
    let (handle, widget) = single_field_handle("Tx", None);
    assert!(set_text_field(handle, encode_id(widget), "café — €"));
    let (raw, content) = raw_value_and_appearance(handle, widget);
    assert_ne!(raw, "café — €".as_bytes(), "/V must not hold raw UTF-8: {raw:?}");
    assert_eq!(decode_pdf_text(&raw), "café — €", "/V bytes {raw:?}");
    assert_eq!(
        appearance_text(&content),
        "café — €",
        "appearance: {}",
        String::from_utf8_lossy(&content)
    );
    assert_eq!(listed_value(handle), "café — €");
    // The serialised file must carry the same bytes, not a UTF-8 re-encode.
    let saved = save_document(handle).expect("save");
    assert!(!saved.windows(3).any(|w| w == "é".as_bytes()), "saved /V or appearance leaks UTF-8 é");
    close_document(handle);
}

#[test]
fn text_field_beyond_pdfdoc_uses_utf16be_with_bom() {
    let (handle, widget) = single_field_handle("Tx", None);
    let value = "café 漢字 €";
    assert!(set_text_field(handle, encode_id(widget), value));
    let (raw, _) = raw_value_and_appearance(handle, widget);
    assert_eq!(&raw[..2], &[0xFE, 0xFF], "non-PDFDoc value needs UTF-16BE BOM: {raw:?}");
    assert_eq!(decode_pdf_text(&raw), value);
    assert_eq!(listed_value(handle), value);
    close_document(handle);
}

#[test]
fn choice_field_non_ascii_value_round_trips_without_mojibake() {
    let opt =
        Object::Array(vec![Object::string_literal("café — €"), Object::string_literal("plain")]);
    let (handle, widget) = single_field_handle("Ch", Some(opt));
    assert!(set_choice_field(handle, encode_id(widget), "café — €"));
    let (raw, content) = raw_value_and_appearance(handle, widget);
    assert_ne!(raw, "café — €".as_bytes(), "/V must not hold raw UTF-8");
    assert_eq!(decode_pdf_text(&raw), "café — €");
    assert_eq!(appearance_text(&content), "café — €");
    assert_eq!(listed_value(handle), "café — €");
    close_document(handle);
}

#[test]
fn comps_to_rgb_all_arities_and_short_input() {
    assert_eq!(comps_to_rgb(&[10, 20, 30], 3), (10, 20, 30));
    assert_eq!(comps_to_rgb(&[0, 0, 0, 0], 4), (255, 255, 255));
    assert_eq!(comps_to_rgb(&[0, 0, 0, 255], 4), (44, 46, 53));
    assert_eq!(comps_to_rgb(&[255, 0, 0, 0], 4), (0, 185, 242));
    assert_eq!(comps_to_rgb(&[128], 1), (128, 128, 128));
    assert_eq!(comps_to_rgb(&[], 1), (0, 0, 0));
    assert_eq!(comps_to_rgb(&[77, 99], 9), (77, 77, 77), "DeviceN fallback uses first comp");
    // Truncated component slices must never panic (decoder robustness).
    assert_eq!(comps_to_rgb(&[10], 3), (10, 0, 0));
    assert_eq!(comps_to_rgb(&[10, 20], 4), (244, 237, 246));
    assert_eq!(comps_to_rgb(&[], 3), (0, 0, 0));
    assert_eq!(comps_to_rgb(&[], 4), (255, 255, 255));
}
