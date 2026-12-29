use crate::page_content_edit::{
    delete_page_object, edit_page_text, list_page_objects, list_page_objects_wire,
    recolor_page_path, replace_page_image, restore_page_content, snapshot_page_content,
    transform_page_object, PageObjectKind,
};
use crate::*;

/// Minimal valid 1x1 red baseline JPEG (SOI..EOI) for real DCTDecode image tests.
fn tiny_jpeg_1x1() -> Vec<u8> {
    vec![
        0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00, 0x00,
        0x01, 0x00, 0x01, 0x00, 0x00, 0xFF, 0xDB, 0x00, 0x43, 0x00, 0x08, 0x06, 0x06, 0x07, 0x06,
        0x05, 0x08, 0x07, 0x07, 0x07, 0x09, 0x09, 0x08, 0x0A, 0x0C, 0x14, 0x0D, 0x0C, 0x0B, 0x0B,
        0x0C, 0x19, 0x12, 0x13, 0x0F, 0x14, 0x1D, 0x1A, 0x1F, 0x1E, 0x1D, 0x1A, 0x1C, 0x1C, 0x20,
        0x24, 0x2E, 0x27, 0x20, 0x22, 0x2C, 0x23, 0x1C, 0x1C, 0x28, 0x37, 0x29, 0x2C, 0x30, 0x31,
        0x34, 0x34, 0x34, 0x1F, 0x27, 0x39, 0x3D, 0x38, 0x32, 0x3C, 0x2E, 0x33, 0x34, 0x32, 0xFF,
        0xC0, 0x00, 0x0B, 0x08, 0x00, 0x01, 0x00, 0x01, 0x01, 0x01, 0x11, 0x00, 0xFF, 0xC4, 0x00,
        0x1F, 0x00, 0x00, 0x01, 0x05, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B,
        0xFF, 0xC4, 0x00, 0xB5, 0x10, 0x00, 0x02, 0x01, 0x03, 0x03, 0x02, 0x04, 0x03, 0x05, 0x05,
        0x04, 0x04, 0x00, 0x00, 0x01, 0x7D, 0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21,
        0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07, 0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xA1, 0x08,
        0x23, 0x42, 0xB1, 0xC1, 0x15, 0x52, 0xD1, 0xF0, 0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0A,
        0x16, 0x17, 0x18, 0x19, 0x1A, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2A, 0x34, 0x35, 0x36, 0x37,
        0x38, 0x39, 0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x53, 0x54, 0x55, 0x56,
        0x57, 0x58, 0x59, 0x5A, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6A, 0x73, 0x74, 0x75,
        0x76, 0x77, 0x78, 0x79, 0x7A, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89, 0x8A, 0x92, 0x93,
        0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9A, 0xA2, 0xA3, 0xA4, 0xA5, 0xA6, 0xA7, 0xA8, 0xA9,
        0xAA, 0xB2, 0xB3, 0xB4, 0xB5, 0xB6, 0xB7, 0xB8, 0xB9, 0xBA, 0xC2, 0xC3, 0xC4, 0xC5, 0xC6,
        0xC7, 0xC8, 0xC9, 0xCA, 0xD2, 0xD3, 0xD4, 0xD5, 0xD6, 0xD7, 0xD8, 0xD9, 0xDA, 0xE1, 0xE2,
        0xE3, 0xE4, 0xE5, 0xE6, 0xE7, 0xE8, 0xE9, 0xEA, 0xF1, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7,
        0xF8, 0xF9, 0xFA, 0xFF, 0xDA, 0x00, 0x08, 0x01, 0x01, 0x00, 0x00, 0x3F, 0x00, 0xFB, 0xD5,
        0xDB, 0x20, 0xA8, 0xF1, 0x45, 0x00, 0xFF, 0xD9,
    ]
}

fn build_multi_element_pdf(rotate: i64, multi_stream: bool) -> i64 {
    let mut doc = Document::with_version("1.7");
    let font_id = doc.add_object(dictionary! {
        "Type" => name_obj("Font"),
        "Subtype" => name_obj("Type1"),
        "BaseFont" => name_obj("Helvetica"),
        "Encoding" => name_obj("WinAnsiEncoding"),
    });
    let subset_font_id = doc.add_object(dictionary! {
        "Type" => name_obj("Font"),
        "Subtype" => name_obj("TrueType"),
        "BaseFont" => name_obj("ABCDEF+TimesNewRoman-Bold"),
    });
    let img_id = doc.add_object(Stream::new(
        dictionary! {
            "Type" => name_obj("XObject"),
            "Subtype" => name_obj("Image"),
            "Width" => 10,
            "Height" => 10,
            "BitsPerComponent" => 8,
            "ColorSpace" => name_obj("DeviceRGB"),
            "Filter" => name_obj("DCTDecode"),
        },
        tiny_jpeg_1x1(),
    ));
    let form_id = doc.add_object(Stream::new(
        dictionary! {
            "Type" => name_obj("XObject"),
            "Subtype" => name_obj("Form"),
            "BBox" => rect_obj([0.0, 0.0, 60.0, 40.0]),
        },
        b"0 0.5 0 rg 0 0 60 40 re f".to_vec(),
    ));

    let part_a = concat!(
        "BT /F1 14 Tf 0 0 0 rg 1 0 0 1 72 700 Tm (Original Heading) Tj ",
        "0 -24 Td (Keep This Line) Tj ET\n",
        "BT /FSub 12 Tf 1 0 0 1 72 640 Tm (Subset Text) Tj ET\n",
        "q 100 0 0 80 72 500 cm /Im0 Do Q\n",
    )
    .as_bytes()
    .to_vec();
    let mut part_b = Vec::new();
    part_b.extend_from_slice(b"q 40 0 0 40 220 500 cm BI /W 2 /H 2 /BPC 8 /CS /G ID\n");
    part_b.extend_from_slice(&[0x10, 0x80, 0xC0, 0xFF]);
    part_b.extend_from_slice(b"\nEI Q\n");
    part_b.extend_from_slice(
        concat!(
            "q 1 0 0 rg 0 0 1 RG 2 w 72 380 120 50 re B Q\n",
            "q 0 1 0 RG 3 w 300 380 m 330 430 370 430 400 380 c S Q\n",
            "q 1 0 0 1 72 260 cm /Fm0 Do Q\n",
        )
        .as_bytes(),
    );

    let contents_obj = if multi_stream {
        let c1 = doc.add_object(Stream::new(dictionary! {}, part_a));
        let c2 = doc.add_object(Stream::new(dictionary! {}, part_b));
        Object::Array(vec![Object::Reference(c1), Object::Reference(c2)])
    } else {
        let mut combined = part_a;
        combined.extend_from_slice(&part_b);
        let c = doc.add_object(Stream::new(dictionary! {}, combined));
        Object::Reference(c)
    };

    let pages_id = doc.new_object_id();
    let mut page_dict = dictionary! {
        "Type" => name_obj("Page"),
        "Parent" => Object::Reference(pages_id),
        "MediaBox" => rect_obj([0.0, 0.0, 612.0, 792.0]),
        "Contents" => contents_obj,
        "Resources" => dictionary! {
            "Font" => dictionary! { "F1" => font_id, "FSub" => subset_font_id },
            "XObject" => dictionary! { "Im0" => img_id, "Fm0" => form_id },
        },
    };
    if rotate != 0 {
        page_dict.set("Rotate", Object::Integer(rotate));
    }
    let page_id = doc.add_object(page_dict);
    doc.objects.insert(
        pages_id,
        Object::Dictionary(dictionary! {
            "Type" => name_obj("Pages"),
            "Kids" => Object::Array(vec![Object::Reference(page_id)]),
            "Count" => 1,
        }),
    );
    let cat = doc.add_object(dictionary! {
        "Type" => name_obj("Catalog"),
        "Pages" => Object::Reference(pages_id),
    });
    doc.trailer.set("Root", cat);

    let handle = next_handle();
    registry().lock().unwrap_or_else(|e| e.into_inner()).insert(handle, doc);
    handle
}

fn save_and_reopen(handle: i64) -> (i64, Vec<u8>) {
    let bytes = save_document(handle).expect("save_document failed");
    let h2 = open_document(&bytes);
    assert!(h2 > 0, "reopened saved PDF failed to parse");
    (h2, bytes)
}

fn interpreted_page(handle: i64) -> PageData {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle).expect("doc");
    let pid = nth_page_id(doc, 0).expect("page 0");
    interpret_page(doc, pid).expect("interpret_page")
}

#[test]
fn list_detects_text_images_paths_and_forms_across_multi_stream() {
    let h = build_multi_element_pdf(0, true);
    let objs = list_page_objects(h, 0);
    let texts: Vec<_> = objs.iter().filter(|o| o.kind == PageObjectKind::Text).collect();
    let images: Vec<_> = objs.iter().filter(|o| o.kind == PageObjectKind::Image).collect();
    let paths: Vec<_> = objs.iter().filter(|o| o.kind == PageObjectKind::Path).collect();
    let forms: Vec<_> = objs.iter().filter(|o| o.kind == PageObjectKind::Form).collect();

    assert_eq!(texts.len(), 3, "expected 3 baked text runs: {texts:?}");
    assert_eq!(texts[0].text, "Original Heading");
    assert_eq!(texts[1].text, "Keep This Line");
    assert_eq!(texts[2].text, "Subset Text");

    assert_eq!(images.len(), 2, "expected XObject + inline image: {images:?}");
    assert_eq!(images[0].resource_name, "Im0");
    assert_eq!((images[0].image_width, images[0].image_height), (10, 10));
    assert_eq!(images[1].resource_name, "inline");
    assert_eq!((images[1].image_width, images[1].image_height), (2, 2));

    assert_eq!(paths.len(), 2, "expected rect + bezier curve path: {paths:?}");
    assert_eq!(forms.len(), 1, "expected Form XObject: {forms:?}");
    assert_eq!(forms[0].resource_name, "Fm0");

    // Wire serialization sanity check.
    let wire = list_page_objects_wire(h, 0).expect("wire");
    let count = u32::from_le_bytes(wire[0..4].try_into().unwrap()) as usize;
    assert_eq!(count, objs.len());
    close_document(h);
}

#[test]
fn edit_page_text_roundtrip_updates_text_size_color_pos_and_subset_font() {
    let h = build_multi_element_pdf(0, true);
    let before_objs = list_page_objects(h, 0);
    let keep_bbox_before = before_objs[1].bbox;

    // Edit obj 0 ("Original Heading") -> new text, 22pt, green, shifted (+20, -10).
    let green = 0xFF00_CC22u32;
    assert!(edit_page_text(h, 0, 0, "Updated Title", 22.0, green, 20.0, -10.0));

    // Also edit obj 2 (subsetted TrueType serif bold font) -> registers /F_MA_SerifB.
    let objs_mid = list_page_objects(h, 0);
    let subset_idx = objs_mid.iter().position(|o| o.text == "Subset Text").expect("subset");
    assert!(edit_page_text(h, 0, subset_idx, "Safe Serif Edit", 16.0, 0xFF11_2233, 0.0, 0.0));

    let (h2, saved) = save_and_reopen(h);
    let objs2 = list_page_objects(h2, 0);
    assert!(objs2.iter().all(|o| !o.text.contains("Original Heading")));
    let edited = objs2.iter().find(|o| o.text == "Updated Title").expect("edited text");
    assert!((edited.font_size - 22.0).abs() < 0.5, "got size {}", edited.font_size);
    assert_eq!(edited.fill_argb, green);
    assert!((edited.bbox[0] - (before_objs[0].bbox[0] + 20.0)).abs() < 1.5);

    // Adjacent line in the same BT..ET stayed at its exact coordinates.
    let kept = objs2.iter().find(|o| o.text == "Keep This Line").expect("kept line");
    assert!((kept.bbox[0] - keep_bbox_before[0]).abs() < 0.5);
    assert!((kept.bbox[1] - keep_bbox_before[1]).abs() < 0.5);

    // Subset font edit succeeded and renders cleanly with Standard-14 Serif Bold.
    let serif_edit = objs2.iter().find(|o| o.text == "Safe Serif Edit").expect("serif edit");
    assert!(serif_edit.font_name.contains("Times"), "got font {}", serif_edit.font_name);

    // Verify rendered primitives match and old text is absent from rendered output + saved bytes.
    let page = interpreted_page(h2);
    let all_rendered: String = page
        .prims
        .iter()
        .filter_map(|p| if let Prim::Text { text, .. } = p { Some(text.as_str()) } else { None })
        .collect();
    assert!(all_rendered.contains("Updated Title"));
    assert!(all_rendered.contains("Safe Serif Edit"));
    assert!(!all_rendered.contains("Original Heading"));
    assert!(!String::from_utf8_lossy(&saved).contains("Original Heading"));

    close_document(h2);
    close_document(h);
}

#[test]
fn transform_page_object_moves_scales_and_rotates_all_kinds_and_rotated_page() {
    let h = build_multi_element_pdf(0, false);
    let initial = list_page_objects(h, 0);

    // Move + scale image (Im0), path (rect), form (Fm0), and text (obj 0).
    let img_idx = initial.iter().position(|o| o.resource_name == "Im0").unwrap();
    let img_bb0 = initial[img_idx].bbox;
    assert!(transform_page_object(h, 0, img_idx, 30.0, -20.0, 1.5, 2.0, 0.0));

    let objs_after_img = list_page_objects(h, 0);
    let path_idx = objs_after_img.iter().position(|o| o.kind == PageObjectKind::Path).unwrap();
    let path_bb0 = objs_after_img[path_idx].bbox;
    assert!(transform_page_object(h, 0, path_idx, 40.0, 15.0, 1.0, 1.0, 0.0));

    let objs_after_path = list_page_objects(h, 0);
    let form_idx = objs_after_path.iter().position(|o| o.resource_name == "Fm0").unwrap();
    let form_bb0 = objs_after_path[form_idx].bbox;
    assert!(transform_page_object(h, 0, form_idx, 0.0, 0.0, 1.0, 1.0, 90.0));

    let objs_after_form = list_page_objects(h, 0);
    let txt_bb0 = objs_after_form[0].bbox;
    assert!(transform_page_object(h, 0, 0, 25.0, -15.0, 1.0, 1.0, 0.0));

    let (h2, _) = save_and_reopen(h);
    let final_objs = list_page_objects(h2, 0);
    let img2 = final_objs.iter().find(|o| o.resource_name == "Im0").unwrap();
    let cx0 = (img_bb0[0] + img_bb0[2]) * 0.5;
    let cy0 = (img_bb0[1] + img_bb0[3]) * 0.5;
    let cx2 = (img2.bbox[0] + img2.bbox[2]) * 0.5;
    let cy2 = (img2.bbox[1] + img2.bbox[3]) * 0.5;
    assert!((cx2 - (cx0 + 30.0)).abs() < 1.0, "img cx2={cx2} vs {}", cx0 + 30.0);
    assert!((cy2 - (cy0 - 20.0)).abs() < 1.0, "img cy2={cy2} vs {}", cy0 - 20.0);
    assert!(((img2.bbox[2] - img2.bbox[0]) - (img_bb0[2] - img_bb0[0]) * 1.5).abs() < 1.0);
    assert!(((img2.bbox[3] - img2.bbox[1]) - (img_bb0[3] - img_bb0[1]) * 2.0).abs() < 1.0);

    let path2 = final_objs.iter().find(|o| o.kind == PageObjectKind::Path).unwrap();
    assert!((path2.bbox[0] - (path_bb0[0] + 40.0)).abs() < 1.0);
    assert!((path2.bbox[1] - (path_bb0[1] + 15.0)).abs() < 1.0);

    // 90° rotated 60x40 form now has width ~40 and height ~60.
    let form2 = final_objs.iter().find(|o| o.resource_name == "Fm0").unwrap();
    let fw0 = form_bb0[2] - form_bb0[0];
    let fh0 = form_bb0[3] - form_bb0[1];
    assert!(((form2.bbox[2] - form2.bbox[0]) - fh0).abs() < 1.0);
    assert!(((form2.bbox[3] - form2.bbox[1]) - fw0).abs() < 1.0);

    let txt2 = final_objs.iter().find(|o| o.text == "Original Heading").unwrap();
    assert!((txt2.bbox[0] - (txt_bb0[0] + 25.0)).abs() < 1.5);
    assert!((txt2.bbox[1] - (txt_bb0[1] - 15.0)).abs() < 1.5);

    close_document(h2);
    close_document(h);

    // Now test on a /Rotate 90 page!
    let hr = build_multi_element_pdf(90, false);
    let r_objs = list_page_objects(hr, 0);
    let r_img_idx = r_objs.iter().position(|o| o.resource_name == "Im0").unwrap();
    let r_bb0 = r_objs[r_img_idx].bbox;
    assert!(transform_page_object(hr, 0, r_img_idx, 35.0, 25.0, 1.0, 1.0, 0.0));
    let (hr2, _) = save_and_reopen(hr);
    let r_objs2 = list_page_objects(hr2, 0);
    let r_img2 = r_objs2.iter().find(|o| o.resource_name == "Im0").unwrap();
    assert!((r_img2.bbox[0] - (r_bb0[0] + 35.0)).abs() < 1.0);
    assert!((r_img2.bbox[1] - (r_bb0[1] + 25.0)).abs() < 1.0);
    close_document(hr2);
    close_document(hr);
}

#[test]
fn replace_page_image_swaps_xobject_and_inline_image_preserving_bbox() {
    let h = build_multi_element_pdf(0, false);
    let objs0 = list_page_objects(h, 0);
    let xobj_idx = objs0.iter().position(|o| o.resource_name == "Im0").unwrap();
    let xobj_bb = objs0[xobj_idx].bbox;
    let inline_idx = objs0.iter().position(|o| o.resource_name == "inline").unwrap();
    let inline_bb = objs0[inline_idx].bbox;

    let new_jpeg = tiny_jpeg_1x1();
    assert!(replace_page_image(h, 0, xobj_idx, 64, 48, &new_jpeg));
    assert!(replace_page_image(h, 0, inline_idx, 32, 32, &new_jpeg));

    let (h2, _) = save_and_reopen(h);
    let imgs2: Vec<_> =
        list_page_objects(h2, 0).into_iter().filter(|o| o.kind == PageObjectKind::Image).collect();
    assert_eq!(imgs2.len(), 2);
    assert_eq!((imgs2[0].image_width, imgs2[0].image_height), (64, 48));
    assert!(imgs2[0].resource_name.starts_with("Im_MA_"));
    assert!((imgs2[0].bbox[0] - xobj_bb[0]).abs() < 0.5);
    assert!((imgs2[0].bbox[2] - xobj_bb[2]).abs() < 0.5);

    assert_eq!((imgs2[1].image_width, imgs2[1].image_height), (32, 32));
    assert!(imgs2[1].resource_name.starts_with("Im_MA_"));
    assert!((imgs2[1].bbox[0] - inline_bb[0]).abs() < 0.5);
    assert!((imgs2[1].bbox[3] - inline_bb[3]).abs() < 0.5);

    close_document(h2);
    close_document(h);
}

#[test]
fn recolor_page_path_updates_fill_stroke_and_line_width_roundtrip() {
    let h = build_multi_element_pdf(0, false);
    let objs0 = list_page_objects(h, 0);
    let path_idx = objs0.iter().position(|o| o.kind == PageObjectKind::Path).unwrap();
    let new_fill = 0xFFFF_8800u32;
    let new_stroke = 0xFF88_00FFu32;
    assert!(recolor_page_path(h, 0, path_idx, new_fill, new_stroke, 5.0));

    let (h2, _) = save_and_reopen(h);
    let path2 = list_page_objects(h2, 0)
        .into_iter()
        .find(|o| o.kind == PageObjectKind::Path)
        .expect("recolored path");
    assert_eq!(path2.fill_argb, new_fill);
    assert_eq!(path2.stroke_argb, new_stroke);
    assert!((path2.line_width - 5.0).abs() < 0.25, "got lw {}", path2.line_width);

    let page = interpreted_page(h2);
    let has_fill = page.prims.iter().any(|p| match p {
        Prim::Fill { argb, .. } | Prim::FillPath { argb, .. } => *argb == new_fill,
        _ => false,
    });
    let has_stroke = page.prims.iter().any(|p| match p {
        Prim::Stroke { argb, .. } | Prim::StrokePath { argb, .. } => *argb == new_stroke,
        _ => false,
    });
    assert!(has_fill, "reopened PDF primitives must contain updated fill color");
    assert!(has_stroke, "reopened PDF primitives must contain updated stroke color");

    close_document(h2);
    close_document(h);
}

#[test]
fn delete_page_object_removes_only_target_and_keeps_adjacent_coordinates() {
    let h = build_multi_element_pdf(0, false);
    let objs0 = list_page_objects(h, 0);
    let keep_bb0 = objs0[1].bbox;
    let form_bb0 = objs0.iter().find(|o| o.resource_name == "Fm0").unwrap().bbox;

    // Delete obj 0 ("Original Heading") via empty edit_page_text, then delete Im0 and first path.
    assert!(edit_page_text(h, 0, 0, "", 14.0, 0xFF00_0000, 0.0, 0.0));
    let after1 = list_page_objects(h, 0);
    let img_idx = after1.iter().position(|o| o.resource_name == "Im0").unwrap();
    assert!(delete_page_object(h, 0, img_idx));
    let after2 = list_page_objects(h, 0);
    let path_idx = after2.iter().position(|o| o.kind == PageObjectKind::Path).unwrap();
    assert!(delete_page_object(h, 0, path_idx));

    let (h2, _) = save_and_reopen(h);
    let objs2 = list_page_objects(h2, 0);
    assert!(objs2.iter().all(|o| o.text != "Original Heading"));
    assert!(objs2.iter().all(|o| o.resource_name != "Im0"));
    assert_eq!(objs2.iter().filter(|o| o.kind == PageObjectKind::Path).count(), 1);

    let kept = objs2.iter().find(|o| o.text == "Keep This Line").expect("kept");
    assert!((kept.bbox[0] - keep_bb0[0]).abs() < 0.5);
    assert!((kept.bbox[1] - keep_bb0[1]).abs() < 0.5);
    let form2 = objs2.iter().find(|o| o.resource_name == "Fm0").expect("form");
    assert!((form2.bbox[0] - form_bb0[0]).abs() < 0.5);
    assert!((form2.bbox[1] - form_bb0[1]).abs() < 0.5);

    close_document(h2);
    close_document(h);
}

#[test]
fn snapshot_and_restore_page_content_enables_exact_undo_and_redo() {
    let h = build_multi_element_pdf(0, true);
    let snap_before = snapshot_page_content(h, 0).expect("snapshot before");
    let objs_before = list_page_objects(h, 0);

    assert!(edit_page_text(h, 0, 0, "Changed For Undo", 18.0, 0xFFFF_0000, 15.0, 5.0));
    let snap_after = snapshot_page_content(h, 0).expect("snapshot after");
    assert_eq!(list_page_objects(h, 0)[0].text, "Changed For Undo");

    // Undo -> restores exact original objects & coordinates.
    assert!(restore_page_content(h, 0, &snap_before));
    let objs_undone = list_page_objects(h, 0);
    assert_eq!(objs_undone.len(), objs_before.len());
    assert_eq!(objs_undone[0].text, "Original Heading");
    assert!((objs_undone[0].bbox[0] - objs_before[0].bbox[0]).abs() < 0.1);

    // Redo -> restores edited state.
    assert!(restore_page_content(h, 0, &snap_after));
    let (h2, _) = save_and_reopen(h);
    let objs_redone = list_page_objects(h2, 0);
    assert_eq!(objs_redone[0].text, "Changed For Undo");

    close_document(h2);
    close_document(h);
}

#[test]
fn delete_first_of_two_same_line_tj_runs_keeps_second_and_next_line_anchored() {
    let mut doc = Document::with_version("1.7");
    let font_id = doc.add_object(dictionary! {
        "Type" => name_obj("Font"),
        "Subtype" => name_obj("Type1"),
        "BaseFont" => name_obj("Helvetica"),
        "Encoding" => name_obj("WinAnsiEncoding"),
    });
    let stream_bytes = concat!(
        "BT /F1 12 Tf 1 0 0 1 72 700 Tm ",
        "0 0 0 rg (Prefix ) Tj ",
        "1 0 0 rg (Suffix) Tj ",
        "0 -20 Td (NextLine) Tj ET",
    )
    .as_bytes()
    .to_vec();
    let cid = doc.add_object(Stream::new(dictionary! {}, stream_bytes));
    let pages_id = doc.new_object_id();
    let page_id = doc.add_object(dictionary! {
        "Type" => name_obj("Page"),
        "Parent" => Object::Reference(pages_id),
        "MediaBox" => rect_obj([0.0, 0.0, 612.0, 792.0]),
        "Contents" => Object::Reference(cid),
        "Resources" => dictionary! { "Font" => dictionary! { "F1" => font_id } },
    });
    doc.objects.insert(
        pages_id,
        Object::Dictionary(dictionary! {
            "Type" => name_obj("Pages"),
            "Kids" => Object::Array(vec![Object::Reference(page_id)]),
            "Count" => 1,
        }),
    );
    let cat = doc.add_object(dictionary! {
        "Type" => name_obj("Catalog"),
        "Pages" => Object::Reference(pages_id),
    });
    doc.trailer.set("Root", cat);
    let h = next_handle();
    registry().lock().unwrap_or_else(|e| e.into_inner()).insert(h, doc);

    let before = list_page_objects(h, 0);
    assert_eq!(before.len(), 3);
    let suffix_bb0 = before[1].bbox;
    let next_bb0 = before[2].bbox;

    assert!(delete_page_object(h, 0, 0));
    let (h2, _) = save_and_reopen(h);
    let after = list_page_objects(h2, 0);
    assert_eq!(after.len(), 2);
    assert_eq!(after[0].text, "Suffix");
    assert_eq!(after[1].text, "NextLine");
    assert!((after[0].bbox[0] - suffix_bb0[0]).abs() < 0.5, "Suffix jumped horizontally");
    assert!((after[1].bbox[0] - next_bb0[0]).abs() < 0.5, "NextLine jumped horizontally");
    assert!((after[1].bbox[1] - next_bb0[1]).abs() < 0.5, "NextLine jumped vertically");

    close_document(h2);
    close_document(h);
}
