// Content-stream mutations: text edit, object transform, image replace.

/// Edit a baked-in text run in-place inside the page's `/Contents` stream.
/// Passing an empty `new_text` cleanly deletes the baked text span.
#[allow(clippy::too_many_arguments)]
pub(crate) fn edit_page_text(
    handle: i64,
    page_idx: usize,
    obj_idx: usize,
    new_text: &str,
    font_size: f32,
    argb: u32,
    dx: f32,
    dy: f32,
) -> bool {
    if new_text.is_empty() {
        return delete_page_object(handle, page_idx, obj_idx);
    }
    if !font_size.is_finite() || font_size <= 0.1 || !dx.is_finite() || !dy.is_finite() {
        return false;
    }
    let Ok(pidx) = i32::try_from(page_idx) else {
        return false;
    };
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let Some(doc) = reg.get_mut(&handle) else {
        return false;
    };
    let Some(page_id) = nth_page_id(doc, pidx) else {
        return false;
    };
    let (ops, _) = crate::content::page_operations(doc, page_id);
    let (scanned, anchors) = scan_page_objects(doc, page_id, &ops);
    let Some(target) = scanned.get(obj_idx).cloned() else {
        return false;
    };
    if target.info.kind != PageObjectKind::Text || target.info.op_end >= ops.len() {
        return false;
    }
    let base = page_base_matrix(doc, page_id);
    let disp_ctm = mat_mul(&target.ctm_before, &base);
    let Some(disp_inv) = mat_inverse_checked(&disp_ctm) else {
        return false;
    };

    let (font_res_name, encoded_bytes) =
        choose_and_register_edit_font(doc, page_id, &target.font_key, new_text);
    let rad = (target.info.angle_deg as f64).to_radians();
    let (cos_a, sin_a) = (rad.cos(), rad.sin());
    let nx = target.origin_disp.0 + dx as f64;
    let ny = target.origin_disp.1 + dy as f64;
    let trm_disp_new: Mat = [cos_a, sin_a, -sin_a, cos_a, nx, ny];
    let tm_new = mat_mul(&trm_disp_new, &disp_inv);
    if !tm_new.iter().all(|v| v.is_finite()) {
        return false;
    }

    let (r, g, b) = argb_to_rgb_f32(argb);
    let mut replacement = Vec::new();
    if target.in_text_object {
        replacement.push(Operation::new("ET", vec![]));
    }
    replacement.push(Operation::new("q", vec![]));
    replacement.push(Operation::new("rg", vec![r.into(), g.into(), b.into()]));
    replacement.push(Operation::new("Tc", vec![Object::Integer(0)]));
    replacement.push(Operation::new("Tw", vec![Object::Integer(0)]));
    replacement.push(Operation::new("Tz", vec![Object::Integer(100)]));
    replacement.push(Operation::new("Ts", vec![Object::Integer(0)]));
    replacement.push(Operation::new("Tr", vec![Object::Integer(0)]));
    replacement.push(Operation::new(
        "Tf",
        vec![Object::Name(font_res_name.into_bytes()), Object::Real(font_size)],
    ));
    replacement.push(Operation::new("BT", vec![]));
    replacement.push(matrix_op("Tm", &tm_new));
    replacement.push(Operation::new(
        "Tj",
        vec![Object::String(encoded_bytes, lopdf::StringFormat::Literal)],
    ));
    replacement.push(Operation::new("ET", vec![]));
    replacement.push(Operation::new("Q", vec![]));

    let new_ops = splice_text_span(&ops, &anchors, &target, replacement);
    write_page_content_ops(doc, page_id, new_ops)
}

/// Move, scale, and/or rotate ANY baked-in page object (`Text`, `Image`, `Path`, `Form`)
/// directly inside the page's `/Contents` stream using an inverse-CTM-aware
/// `q <delta_cm> ... Q` wrapper around its display-space center.
#[allow(clippy::too_many_arguments)]
pub(crate) fn transform_page_object(
    handle: i64,
    page_idx: usize,
    obj_idx: usize,
    dx: f32,
    dy: f32,
    scale_x: f32,
    scale_y: f32,
    rotate_deg: f32,
) -> bool {
    if ![dx, dy, scale_x, scale_y, rotate_deg].iter().all(|v| v.is_finite()) {
        return false;
    }
    if scale_x.abs() < 1e-4 || scale_y.abs() < 1e-4 {
        return false;
    }
    let Ok(pidx) = i32::try_from(page_idx) else {
        return false;
    };
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let Some(doc) = reg.get_mut(&handle) else {
        return false;
    };
    let Some(page_id) = nth_page_id(doc, pidx) else {
        return false;
    };
    let (ops, _) = crate::content::page_operations(doc, page_id);
    let (scanned, anchors) = scan_page_objects(doc, page_id, &ops);
    let Some(target) = scanned.get(obj_idx).cloned() else {
        return false;
    };
    if target.info.op_end >= ops.len() {
        return false;
    }
    let base = page_base_matrix(doc, page_id);
    let disp_ctm = mat_mul(&target.ctm_before, &base);
    let cx = (target.info.bbox[0] as f64 + target.info.bbox[2] as f64) * 0.5;
    let cy = (target.info.bbox[1] as f64 + target.info.bbox[3] as f64) * 0.5;
    let m_disp = display_transform_around_center(
        cx,
        cy,
        dx as f64,
        dy as f64,
        scale_x as f64,
        scale_y as f64,
        rotate_deg as f64,
    );
    let Some(delta_cm) = compute_local_delta_cm(&disp_ctm, &m_disp) else {
        return false;
    };

    let span = &ops[target.info.op_start..=target.info.op_end];
    let new_ops = if target.info.kind == PageObjectKind::Text && target.in_text_object {
        let mut rep = Vec::with_capacity(span.len() + 8);
        rep.push(Operation::new("ET", vec![]));
        rep.push(Operation::new("q", vec![]));
        rep.push(matrix_op("cm", &delta_cm));
        rep.push(Operation::new("BT", vec![]));
        let first_uses_lm = matches!(
            span.first().map(|op| op.operator.as_str()),
            Some("Td" | "TD" | "T*" | "'" | "\"")
        );
        let init_tm = if first_uses_lm { &target.lm_before } else { &target.tm_before };
        rep.push(matrix_op("Tm", init_tm));
        rep.extend(span.iter().cloned());
        rep.push(Operation::new("ET", vec![]));
        rep.push(Operation::new("Q", vec![]));
        splice_text_span(&ops, &anchors, &target, rep)
    } else if target.info.kind == PageObjectKind::Path && target.has_clip {
        let mut out = Vec::with_capacity(ops.len() + span.len() + 6);
        out.extend_from_slice(&ops[..target.info.op_start]);
        out.push(Operation::new("q", vec![]));
        out.push(matrix_op("cm", &delta_cm));
        for op in span {
            if op.operator != "W" && op.operator != "W*" {
                out.push(op.clone());
            }
        }
        out.push(Operation::new("Q", vec![]));
        for op in &span[..span.len().saturating_sub(1)] {
            out.push(op.clone());
        }
        out.push(Operation::new("n", vec![]));
        out.extend_from_slice(&ops[target.info.op_end + 1..]);
        out
    } else {
        let mut out = Vec::with_capacity(ops.len() + 3);
        out.extend_from_slice(&ops[..target.info.op_start]);
        out.push(Operation::new("q", vec![]));
        out.push(matrix_op("cm", &delta_cm));
        out.extend_from_slice(span);
        out.push(Operation::new("Q", vec![]));
        out.extend_from_slice(&ops[target.info.op_end + 1..]);
        out
    };
    write_page_content_ops(doc, page_id, new_ops)
}

/// Replace an embedded XObject image (`Do`) or inline image (`BI..EI`) in-place
/// with a newly added `/DCTDecode` JPEG Image XObject while preserving its exact
/// position and dimensions on the page.
pub(crate) fn replace_page_image(
    handle: i64,
    page_idx: usize,
    obj_idx: usize,
    img_w: u32,
    img_h: u32,
    jpeg_bytes: &[u8],
) -> bool {
    if img_w == 0 || img_h == 0 || jpeg_bytes.is_empty() {
        return false;
    }
    let Ok(pidx) = i32::try_from(page_idx) else {
        return false;
    };
    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let Some(doc) = reg.get_mut(&handle) else {
        return false;
    };
    let Some(page_id) = nth_page_id(doc, pidx) else {
        return false;
    };
    let (mut ops, _) = crate::content::page_operations(doc, page_id);
    let (scanned, _) = scan_page_objects(doc, page_id, &ops);
    let Some(target) = scanned.get(obj_idx).cloned() else {
        return false;
    };
    if target.info.kind != PageObjectKind::Image || target.info.op_start >= ops.len() {
        return false;
    }

    let mut img_dict = Dictionary::new();
    img_dict.set("Type", name_obj("XObject"));
    img_dict.set("Subtype", name_obj("Image"));
    img_dict.set("Width", Object::Integer(img_w as i64));
    img_dict.set("Height", Object::Integer(img_h as i64));
    img_dict.set("BitsPerComponent", Object::Integer(8));
    img_dict.set("ColorSpace", name_obj("DeviceRGB"));
    img_dict.set("Filter", name_obj("DCTDecode"));
    let img_id = doc.add_object(Stream::new(img_dict, jpeg_bytes.to_vec()));

    let res_name = unique_resource_name(doc, page_id, b"XObject", &format!("Im_MA_{}", img_id.0));
    ensure_page_resource(doc, page_id, "XObject", &res_name, img_id);

    ops[target.info.op_start] = Operation::new("Do", vec![Object::Name(res_name.into_bytes())]);
    write_page_content_ops(doc, page_id, ops)
}
