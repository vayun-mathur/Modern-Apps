// Content-stream mutations: path recolor, object delete, and text-block splicing.

/// Recolor and/or change stroke width of a baked vector `Path` in-place.
/// Pass `fill_argb == 0` / `stroke_argb == 0` to omit fill / stroke color.
pub(crate) fn recolor_page_path(
    handle: i64,
    page_idx: usize,
    obj_idx: usize,
    fill_argb: u32,
    stroke_argb: u32,
    line_width: f32,
) -> bool {
    if !line_width.is_finite() || line_width < 0.0 {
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
    let (scanned, _) = scan_page_objects(doc, page_id, &ops);
    let Some(target) = scanned.get(obj_idx).cloned() else {
        return false;
    };
    if target.info.kind != PageObjectKind::Path || target.info.op_end >= ops.len() {
        return false;
    }
    let base = page_base_matrix(doc, page_id);
    let disp_ctm = mat_mul(&target.ctm_before, &base);
    let scale = ctm_avg_scale(&disp_ctm);
    let span = &ops[target.info.op_start..=target.info.op_end];
    let Some(last_op) = span.last() else {
        return false;
    };

    let want_fill = fill_argb != 0;
    let want_stroke = stroke_argb != 0;
    let orig_eo = last_op.operator.ends_with('*');
    let orig_close = matches!(last_op.operator.as_str(), "s" | "b" | "b*");
    let new_paint = match (want_fill, want_stroke) {
        (true, true) => match (orig_close, orig_eo) {
            (true, true) => "b*",
            (true, false) => "b",
            (false, true) => "B*",
            (false, false) => "B",
        },
        (true, false) => {
            if orig_eo {
                "f*"
            } else {
                "f"
            }
        }
        (false, true) => {
            if orig_close {
                "s"
            } else {
                "S"
            }
        }
        (false, false) => last_op.operator.as_str(),
    };

    let mut wrapped = Vec::with_capacity(span.len() + 8);
    wrapped.push(Operation::new("q", vec![]));
    if want_fill {
        let (r, g, b) = argb_to_rgb_f32(fill_argb);
        wrapped.push(Operation::new("rg", vec![r.into(), g.into(), b.into()]));
    }
    if want_stroke {
        let (r, g, b) = argb_to_rgb_f32(stroke_argb);
        wrapped.push(Operation::new("RG", vec![r.into(), g.into(), b.into()]));
    }
    if line_width > 0.0 {
        let lw_user = (line_width as f64 / scale).max(0.05) as f32;
        wrapped.push(Operation::new("w", vec![Object::Real(lw_user)]));
    }
    for op in &span[..span.len() - 1] {
        if is_path_style_op(op.operator.as_str()) {
            continue;
        }
        if target.has_clip && (op.operator == "W" || op.operator == "W*") {
            continue;
        }
        wrapped.push(op.clone());
    }
    wrapped.push(Operation::new(new_paint, vec![]));
    wrapped.push(Operation::new("Q", vec![]));

    let mut new_ops = Vec::with_capacity(ops.len() + wrapped.len() + span.len());
    new_ops.extend_from_slice(&ops[..target.info.op_start]);
    new_ops.extend(wrapped);
    if target.has_clip {
        for op in &span[..span.len() - 1] {
            if !is_path_style_op(op.operator.as_str()) {
                new_ops.push(op.clone());
            }
        }
        new_ops.push(Operation::new("n", vec![]));
    }
    new_ops.extend_from_slice(&ops[target.info.op_end + 1..]);
    write_page_content_ops(doc, page_id, new_ops)
}

/// Remove ONLY the target baked object's painting operators while preserving
/// every surrounding graphics/text state operator so adjacent objects never move
/// or change appearance.
pub(crate) fn delete_page_object(handle: i64, page_idx: usize, obj_idx: usize) -> bool {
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

    let new_ops = match target.info.kind {
        PageObjectKind::Text if target.in_text_object => {
            let mut preserved = Vec::new();
            for op in &ops[target.info.op_start..=target.info.op_end] {
                if op.operator == "\"" && op.operands.len() >= 2 {
                    preserved.push(Operation::new("Tw", vec![op.operands[0].clone()]));
                    preserved.push(Operation::new("Tc", vec![op.operands[1].clone()]));
                }
            }
            splice_text_span_in_bt(&ops, &anchors, &target, preserved)
        }
        PageObjectKind::Path => {
            let mut out = Vec::with_capacity(ops.len());
            out.extend_from_slice(&ops[..target.info.op_start]);
            let span = &ops[target.info.op_start..=target.info.op_end];
            if target.has_clip {
                for op in &span[..span.len() - 1] {
                    out.push(op.clone());
                }
                out.push(Operation::new("n", vec![]));
            } else {
                for op in &span[..span.len() - 1] {
                    if !is_path_geom_op(op.operator.as_str()) {
                        out.push(op.clone());
                    }
                }
            }
            out.extend_from_slice(&ops[target.info.op_end + 1..]);
            out
        }
        _ => {
            let mut out = Vec::with_capacity(ops.len());
            out.extend_from_slice(&ops[..target.info.op_start]);
            out.extend_from_slice(&ops[target.info.op_end + 1..]);
            out
        }
    };
    write_page_content_ops(doc, page_id, new_ops)
}

fn is_path_style_op(name: &str) -> bool {
    matches!(
        name,
        "rg" | "RG" | "g" | "G" | "k" | "K" | "cs" | "CS" | "sc" | "SC" | "scn" | "SCN" | "w"
    )
}

fn is_path_geom_op(name: &str) -> bool {
    matches!(name, "m" | "l" | "c" | "v" | "y" | "re" | "h" | "W" | "W*")
}

/// Splice a replacement that ALREADY closed `BT` (`ET q ... Q`) back into an
/// enclosing `BT..ET` block, reopening `BT` and restoring exact text matrices.
fn splice_text_span(
    ops: &[Operation],
    anchors: &[OpTextAnchor],
    target: &ScannedObject,
    replacement: Vec<Operation>,
) -> Vec<Operation> {
    let mut out = Vec::with_capacity(ops.len() + replacement.len() + 6);
    out.extend_from_slice(&ops[..target.info.op_start]);
    out.extend(replacement);
    if !target.in_text_object {
        out.extend_from_slice(&ops[target.info.op_end + 1..]);
        return out;
    }
    let tail_start = target.info.op_end + 1;
    if ops.get(tail_start).is_some_and(|op| op.operator == "ET") {
        out.extend_from_slice(&ops[tail_start + 1..]);
        return out;
    }
    out.push(Operation::new("BT", vec![]));
    append_anchored_text_tail(&mut out, ops, anchors, tail_start, &target.tm_after, &target.lm_after);
    out
}

/// Splice a replacement that stays INSIDE `BT..ET` (used by `delete_page_object`).
fn splice_text_span_in_bt(
    ops: &[Operation],
    anchors: &[OpTextAnchor],
    target: &ScannedObject,
    replacement: Vec<Operation>,
) -> Vec<Operation> {
    let mut out = Vec::with_capacity(ops.len() + replacement.len() + 4);
    out.extend_from_slice(&ops[..target.info.op_start]);
    out.extend(replacement);
    let tail_start = target.info.op_end + 1;
    if ops.get(tail_start).is_some_and(|op| op.operator == "ET") {
        out.extend_from_slice(&ops[tail_start..]);
        return out;
    }
    append_anchored_text_tail(&mut out, ops, anchors, tail_start, &target.tm_after, &target.lm_after);
    out
}

/// Restore exact post-span `Tm`/`Tlm` for the remainder of the current `BT..ET`
/// block so no subsequent `Tj`/`TJ`/`Td`/`TD`/`T*`/`'`/`"` can drift.
fn append_anchored_text_tail(
    out: &mut Vec<Operation>,
    ops: &[Operation],
    anchors: &[OpTextAnchor],
    tail_start: usize,
    tm_after: &Mat,
    lm_after: &Mat,
) {
    let mut saw_bare_show = false;
    let mut first_rel_after_show: Option<usize> = None;
    for (i, op) in ops.iter().enumerate().skip(tail_start) {
        match op.operator.as_str() {
            "ET" | "Tm" => break,
            "Tj" | "TJ" => saw_bare_show = true,
            "Td" | "TD" | "T*" | "'" | "\"" => {
                if saw_bare_show {
                    first_rel_after_show = Some(i);
                }
                break;
            }
            _ => {}
        }
    }
    let restore_mat = if saw_bare_show { tm_after } else { lm_after };
    out.push(matrix_op("Tm", restore_mat));

    if let Some(rel_idx) = first_rel_after_show {
        out.extend_from_slice(&ops[tail_start..rel_idx]);
        let rel_op = &ops[rel_idx];
        let anchor = anchors[rel_idx];
        match rel_op.operator.as_str() {
            "Td" | "T*" => out.push(matrix_op("Tm", &anchor.lm_after)),
            "TD" => {
                out.push(Operation::new("TL", vec![Object::Real(anchor.leading_after as f32)]));
                out.push(matrix_op("Tm", &anchor.lm_after));
            }
            "'" => {
                out.push(matrix_op("Tm", &anchor.lm_after));
                if let Some(s) = rel_op.operands.first() {
                    out.push(Operation::new("Tj", vec![s.clone()]));
                }
            }
            "\"" => {
                if rel_op.operands.len() >= 3 {
                    out.push(Operation::new("Tw", vec![rel_op.operands[0].clone()]));
                    out.push(Operation::new("Tc", vec![rel_op.operands[1].clone()]));
                    out.push(matrix_op("Tm", &anchor.lm_after));
                    out.push(Operation::new("Tj", vec![rel_op.operands[2].clone()]));
                }
            }
            _ => out.push(rel_op.clone()),
        }
        out.extend_from_slice(&ops[rel_idx + 1..]);
    } else {
        out.extend_from_slice(&ops[tail_start..]);
    }
}
