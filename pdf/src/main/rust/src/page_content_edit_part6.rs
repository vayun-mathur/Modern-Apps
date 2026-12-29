// Flate stream writer, resource registration, subset-font safety, and math helpers.

use flate2::write::ZlibEncoder;
use flate2::Compression;
use std::io::Write;

/// Normalize and replace a page's `/Contents` with a single Flate-compressed
/// content stream encoding `ops`, purging any detached unreferenced streams so
/// edited/deleted content is physically removed from saved PDF bytes.
fn write_page_content_ops(doc: &mut Document, page_id: ObjectId, ops: Vec<Operation>) -> bool {
    let Some(encoded) = crate::docedit::encode_operations(ops) else {
        return false;
    };
    replace_page_content_bytes(doc, page_id, &encoded)
}

fn replace_page_content_bytes(doc: &mut Document, page_id: ObjectId, plain: &[u8]) -> bool {
    let stale = doc.get_page_contents(page_id);
    let stream = make_flate_stream(plain);
    let cid = doc.add_object(stream);
    if let Ok(page_dict) = doc.get_dictionary_mut(page_id) {
        page_dict.set("Contents", Object::Reference(cid));
    } else {
        return false;
    }
    let live = crate::docedit::referenced_object_ids(doc);
    for id in stale {
        if !live.contains(&id) {
            doc.objects.remove(&id);
        }
    }
    true
}

fn make_flate_stream(plain: &[u8]) -> Stream {
    let mut enc = ZlibEncoder::new(Vec::new(), Compression::default());
    if enc.write_all(plain).is_ok() {
        if let Ok(compressed) = enc.finish() {
            return Stream::new(dictionary! { "Filter" => name_obj("FlateDecode") }, compressed);
        }
    }
    Stream::new(dictionary! {}, plain.to_vec())
}

/// Ensure page `page_id` has an inline `/Resources /<category>` dict containing
/// `name -> id`, dereferencing and cloning any inherited or indirect resource
/// dictionaries so existing entries are NEVER overwritten or lost.
fn ensure_page_resource(
    doc: &mut Document,
    page_id: ObjectId,
    category: &str,
    name: &str,
    id: ObjectId,
) {
    let res_inline = matches!(
        doc.get_dictionary(page_id).ok().and_then(|d| d.get(b"Resources").ok()),
        Some(Object::Dictionary(_))
    );
    if !res_inline {
        let copied = inherited(doc, page_id, b"Resources")
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
            .cloned()
            .unwrap_or_else(Dictionary::new);
        if let Ok(p) = doc.get_dictionary_mut(page_id) {
            p.set("Resources", Object::Dictionary(copied));
        }
    }
    let cat_bytes = category.as_bytes();
    let existing_sub = doc
        .get_dictionary(page_id)
        .ok()
        .and_then(|p| p.get(b"Resources").ok())
        .and_then(|r| r.as_dict().ok())
        .and_then(|r| r.get(cat_bytes).ok())
        .and_then(|sub| match sub {
            Object::Dictionary(_) => None,
            other => deref(doc, other).and_then(|o| o.as_dict().ok()).cloned(),
        });
    if let Ok(p) = doc.get_dictionary_mut(page_id) {
        if let Ok(Object::Dictionary(res)) = p.get_mut(b"Resources") {
            if let Some(cloned_sub) = existing_sub {
                res.set(category, Object::Dictionary(cloned_sub));
            } else if !matches!(res.get(cat_bytes), Ok(Object::Dictionary(_))) {
                res.set(category, Object::Dictionary(Dictionary::new()));
            }
            if let Ok(Object::Dictionary(sub)) = res.get_mut(cat_bytes) {
                sub.set(name, Object::Reference(id));
            }
        }
    }
}

fn unique_resource_name(
    doc: &Document,
    page_id: ObjectId,
    category: &[u8],
    base_name: &str,
) -> String {
    let sub = resources_dict(doc, page_id).and_then(|r| {
        r.get(category)
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
            .cloned()
    });
    let exists = |n: &str| sub.as_ref().is_some_and(|d| d.get(n.as_bytes()).is_ok());
    if !exists(base_name) {
        return base_name.to_string();
    }
    for suffix in 1u32..100_000 {
        let candidate = format!("{base_name}_{suffix}");
        if !exists(&candidate) {
            return candidate;
        }
    }
    format!("{base_name}_x")
}

/// Decide whether the original font can safely encode `new_text` in WinAnsi, or
/// register a matching Standard-14 `/Type1` font (`/F_MA_Sans*`, `/F_MA_Serif*`,
/// `/F_MA_Mono*`) in `/Resources /Font`.
fn choose_and_register_edit_font(
    doc: &mut Document,
    page_id: ObjectId,
    orig_font_key: &[u8],
    new_text: &str,
) -> (String, Vec<u8>) {
    let encoded = encode_win_ansi(new_text);
    let orig_res = resources_dict(doc, page_id);
    let orig_font_dict = orig_res
        .as_ref()
        .and_then(|r| r.get(b"Font").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|fd| fd.get(orig_font_key).ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .cloned();

    if let Some(ref fd) = orig_font_dict {
        if can_reuse_simple_winansi_font(doc, fd, new_text) {
            return (String::from_utf8_lossy(orig_font_key).into_owned(), encoded);
        }
    }

    let (family, style) = orig_font_dict
        .as_ref()
        .map(|fd| {
            let fi = font_info(doc, fd);
            (fi.family, fi.style)
        })
        .unwrap_or((0, FontStyle::default()));

    let (res_name, base_font) = match (family, style.bold, style.italic) {
        (1, false, false) => ("F_MA_Serif", "Times-Roman"),
        (1, true, false) => ("F_MA_SerifB", "Times-Bold"),
        (1, false, true) => ("F_MA_SerifI", "Times-Italic"),
        (1, true, true) => ("F_MA_SerifBI", "Times-BoldItalic"),
        (2, false, false) => ("F_MA_Mono", "Courier"),
        (2, true, false) => ("F_MA_MonoB", "Courier-Bold"),
        (2, false, true) => ("F_MA_MonoI", "Courier-Oblique"),
        (2, true, true) => ("F_MA_MonoBI", "Courier-BoldOblique"),
        (_, true, false) => ("F_MA_SansB", "Helvetica-Bold"),
        (_, false, true) => ("F_MA_SansI", "Helvetica-Oblique"),
        (_, true, true) => ("F_MA_SansBI", "Helvetica-BoldOblique"),
        _ => ("F_MA_Sans", "Helvetica"),
    };

    let already_registered = orig_res
        .as_ref()
        .and_then(|r| r.get(b"Font").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .is_some_and(|d| d.get(res_name.as_bytes()).is_ok());

    if !already_registered {
        let font_id = doc.add_object(dictionary! {
            "Type" => name_obj("Font"),
            "Subtype" => name_obj("Type1"),
            "BaseFont" => name_obj(base_font),
            "Encoding" => name_obj("WinAnsiEncoding"),
        });
        ensure_page_resource(doc, page_id, "Font", res_name, font_id);
    }

    (res_name.to_string(), encoded)
}

fn can_reuse_simple_winansi_font(doc: &Document, fd: &Dictionary, new_text: &str) -> bool {
    let subtype = fd.get(b"Subtype").ok().and_then(|o| o.as_name().ok());
    if subtype != Some(b"Type1") {
        return false;
    }
    let Some(base_bytes) = fd.get(b"BaseFont").ok().and_then(|o| o.as_name().ok()) else {
        return false;
    };
    let base = String::from_utf8_lossy(base_bytes);
    if base.len() > 7
        && base.as_bytes()[6] == b'+'
        && base.as_bytes()[..6].iter().all(|b| b.is_ascii_uppercase())
    {
        return false;
    }
    let is_std14_text = matches!(
        base.as_ref(),
        "Helvetica"
            | "Helvetica-Bold"
            | "Helvetica-Oblique"
            | "Helvetica-BoldOblique"
            | "Times-Roman"
            | "Times-Bold"
            | "Times-Italic"
            | "Times-BoldItalic"
            | "Courier"
            | "Courier-Bold"
            | "Courier-Oblique"
            | "Courier-BoldOblique"
    );
    if !is_std14_text {
        return false;
    }
    match fd.get(b"Encoding").ok().and_then(|o| deref(doc, o)) {
        Some(Object::Name(n)) if n == b"WinAnsiEncoding" => true,
        None => new_text.chars().all(|c| (' '..='~').contains(&c)),
        _ => false,
    }
}

fn encode_win_ansi(s: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(s.len());
    for c in s.chars() {
        let b = match c {
            ' '..='~' => c as u8,
            '\u{00A0}'..='\u{00FF}' => c as u8,
            '\u{20AC}' => 0x80,
            '\u{201A}' => 0x82,
            '\u{0192}' => 0x83,
            '\u{201E}' => 0x84,
            '\u{2026}' => 0x85,
            '\u{2020}' => 0x86,
            '\u{2021}' => 0x87,
            '\u{02C6}' => 0x88,
            '\u{2030}' => 0x89,
            '\u{0160}' => 0x8A,
            '\u{2039}' => 0x8B,
            '\u{0152}' => 0x8C,
            '\u{017D}' => 0x8E,
            '\u{2018}' => 0x91,
            '\u{2019}' => 0x92,
            '\u{201C}' => 0x93,
            '\u{201D}' => 0x94,
            '\u{2022}' => 0x95,
            '\u{2013}' => 0x96,
            '\u{2014}' => 0x97,
            '\u{02DC}' => 0x98,
            '\u{2122}' => 0x99,
            '\u{0161}' => 0x9A,
            '\u{203A}' => 0x9B,
            '\u{0153}' => 0x9C,
            '\u{017E}' => 0x9E,
            '\u{0178}' => 0x9F,
            '\t' | '\n' | '\r' => b' ',
            _ => b'?',
        };
        out.push(b);
    }
    out
}

fn display_transform_around_center(
    cx: f64,
    cy: f64,
    dx: f64,
    dy: f64,
    scale_x: f64,
    scale_y: f64,
    rotate_deg: f64,
) -> Mat {
    let t_neg = translate(-cx, -cy);
    let sc: Mat = [scale_x, 0.0, 0.0, scale_y, 0.0, 0.0];
    let rad = rotate_deg.to_radians();
    let (c, s) = (rad.cos(), rad.sin());
    let rot: Mat = [c, s, -s, c, 0.0, 0.0];
    let t_pos = translate(cx + dx, cy + dy);
    let m1 = mat_mul(&t_neg, &sc);
    let m2 = mat_mul(&m1, &rot);
    mat_mul(&m2, &t_pos)
}

/// Compute `delta_cm = disp_ctm * m_disp * disp_ctm^{-1}` so injecting
/// `q <delta_cm> cm ... Q` right before an object applies `m_disp` in display
/// space regardless of `/Rotate`, `/CropBox`, `/UserUnit`, or nested `cm`s.
fn compute_local_delta_cm(disp_ctm: &Mat, m_disp: &Mat) -> Option<Mat> {
    let inv = mat_inverse_checked(disp_ctm)?;
    let step1 = mat_mul(disp_ctm, m_disp);
    let delta = mat_mul(&step1, &inv);
    delta.iter().all(|v| v.is_finite()).then_some(delta)
}

fn matrix_op(name: &str, m: &Mat) -> Operation {
    Operation::new(name, m.iter().map(|&v| Object::Real(v as f32)).collect())
}

fn argb_to_rgb_f32(argb: u32) -> (f32, f32, f32) {
    let r = ((argb >> 16) & 0xFF) as f32 / 255.0;
    let g = ((argb >> 8) & 0xFF) as f32 / 255.0;
    let b = (argb & 0xFF) as f32 / 255.0;
    (r, g, b)
}
