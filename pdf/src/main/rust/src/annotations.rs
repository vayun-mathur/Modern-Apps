use crate::*;

/// The §12.5.5 appearance algorithm's matrix **A**: it maps the `/Matrix`-
/// transformed `/BBox` onto the annotation `/Rect`, and does NOT itself include
/// `/Matrix`.
///
/// This is the matrix to concatenate before invoking the appearance with `Do`,
/// because §8.10.2 makes `Do` concatenate the form's own `/Matrix` with the CTM.
/// Using the full `AA` there applies `/Matrix` twice. Callers that play the
/// appearance's operators directly want `appearance_matrix` instead.
pub(crate) fn appearance_fit_matrix(rect: [f64; 4], bbox: [f64; 4], matrix: Mat) -> Mat {
    let corners = [(bbox[0], bbox[1]), (bbox[2], bbox[1]), (bbox[2], bbox[3]), (bbox[0], bbox[3])];
    let mut tx0 = f64::INFINITY;
    let mut ty0 = f64::INFINITY;
    let mut tx1 = f64::NEG_INFINITY;
    let mut ty1 = f64::NEG_INFINITY;
    for (x, y) in corners {
        let (px, py) = transform(&matrix, x, y);
        tx0 = tx0.min(px);
        ty0 = ty0.min(py);
        tx1 = tx1.max(px);
        ty1 = ty1.max(py);
    }
    let rx0 = rect[0].min(rect[2]);
    let ry0 = rect[1].min(rect[3]);
    let rx1 = rect[0].max(rect[2]);
    let ry1 = rect[1].max(rect[3]);
    let bw = tx1 - tx0;
    let bh = ty1 - ty0;
    // Item 19 / pdf.js annotation.js:700-704: a degenerate /BBox resets to
    // pure translation to the /Rect origin instead of subtracting tx0/ty0.
    if bw.abs() <= 1e-6 || bh.abs() <= 1e-6 {
        return [1.0, 0.0, 0.0, 1.0, rx0, ry0];
    }
    let sx = (rx1 - rx0) / bw;
    let sy = (ry1 - ry0) / bh;
    [sx, 0.0, 0.0, sy, rx0 - sx * tx0, ry0 - sy * ty0]
}

/// Read a 6-element PDF transformation matrix, dereferencing both an indirect
/// `/Matrix` array and any indirect numeric elements inside it (Item 14).
pub(crate) fn read_matrix_deref(doc: &Document, obj: &Object) -> Option<Mat> {
    let resolved = deref(doc, obj).unwrap_or(obj);
    let Object::Array(arr) = resolved else {
        return None;
    };
    if arr.len() != 6 {
        return None;
    }
    let mut m = IDENTITY;
    for (i, el) in arr.iter().enumerate() {
        let v = deref(doc, el).or(Some(el)).and_then(num)?;
        if !v.is_finite() {
            return None;
        }
        m[i] = v;
    }
    Some(m)
}

/// The §12.5.5 appearance algorithm's matrix **AA** = `Matrix` × **A**: maps the
/// appearance stream's form space straight to page space.
///
/// For a caller that interprets the appearance's operator list itself (which
/// therefore never sees a `Do` to apply `/Matrix` for it). A caller that emits
/// `Do` must use `appearance_fit_matrix`.
pub(crate) fn appearance_matrix(rect: [f64; 4], bbox: [f64; 4], matrix: Mat) -> Mat {
    mat_mul(&matrix, &appearance_fit_matrix(rect, bbox, matrix))
}

/// Whether an annotation should be painted on screen. Shared by the renderer and
/// by `flatten_document`, which must not bake in anything invisible.
///
/// Per §12.5.3 Table 165 the `/F` flags are tested by VALUE: Hidden is bit
/// position 2 (value 2), NoView is bit position 6 (value 32). Also honors
/// optional content (§8.11.2) and skips `/Popup`, whose appearance is shown only
/// via its parent's open state (§12.5.6.14).
///
/// The `OcConfig` is a PARAMETER, deliberately. There was a `annot_visible_on_screen(doc,
/// dict)` convenience wrapper that called `OcConfig::from_doc` itself, and both callers
/// walk an `/Annots` array — so it rebuilt the catalog's whole membership configuration
/// once per annotation. It is deleted rather than left for the next caller to reach for,
/// because that shape is what silently undid a measured 8.8x win twice: once in the
/// renderer's `Do` arm and once here in `flatten_document`. Resolve the config once, at
/// the outermost point that has the document, and pass it down.
pub(crate) fn annot_visible_on_screen_with(
    oc: &OcConfig,
    doc: &Document,
    dict: &lopdf::Dictionary,
) -> bool {
    let flags =
        dict.get(b"F").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(num).unwrap_or(0.0)
            as i64;
    // Hidden (2) or NoView (32)
    if flags & 0b10 != 0 || flags & 0b10_0000 != 0 {
        return false;
    }
    if dict.get(b"OC").ok().map(|o| oc.object_hidden(doc, o)).unwrap_or(false) {
        return false;
    }
    let subtype = dict
        .get(b"Subtype")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok());
    if subtype == Some(b"Popup") {
        return false;
    }
    // Item 13 (§12.5.3 Table 165): Invisible (bit 0 = 1) suppresses unknown
    // annotation subtypes that have no appearance stream.
    if flags & 1 != 0 && dict.get(b"AP").is_err() {
        let is_known = subtype.is_some_and(|s| subtype_code(s) != 0);
        if !is_known {
            return false;
        }
    }
    true
}

/// Render each visible page annotation's normal appearance (`/AP /N`) into
/// primitives, mapping the appearance BBox into the annotation Rect, then
/// through `base` (page rotation / origin) into displayed space.
pub(crate) fn render_annotations(
    doc: &Document,
    page_id: ObjectId,
    base: &Mat,
    prims: &mut Vec<Prim>,
) {
    render_annotations_mode(doc, page_id, base, false, prims);
}

/// Text-only annotation rendering for search indexing (Item 19): interprets
/// annotation `/AP` and synthesized text without rasterizing images or shadings.
pub(crate) fn render_annotations_text_only(
    doc: &Document,
    page_id: ObjectId,
    base: &Mat,
    prims: &mut Vec<Prim>,
) {
    render_annotations_mode(doc, page_id, base, true, prims);
}

fn render_annotations_mode(
    doc: &Document,
    page_id: ObjectId,
    base: &Mat,
    text_only: bool,
    prims: &mut Vec<Prim>,
) {
    let annots = match doc
        .get_dictionary(page_id)
        .ok()
        .and_then(|d| d.get(b"Annots").ok())
        .and_then(|o| deref(doc, o))
    {
        Some(Object::Array(a)) => a.clone(),
        _ => return,
    };

    let oc = OcConfig::from_doc(doc);
    let page_rot = page_rotation(doc, page_id);
    for a in annots.iter().take(MAX_ANNOTATIONS) {
        let dict = match deref(doc, a).and_then(|o| o.as_dict().ok()) {
            Some(d) => d,
            None => continue,
        };
        if !annot_visible_on_screen_with(&oc, doc, dict) {
            continue;
        }
        render_annotation_opts(doc, dict, base, page_rot, text_only, prims);
    }
    if annots.len() > MAX_ANNOTATIONS {
        if cfg!(debug_assertions) {
            eprintln!(
                "[pdf_render/annotations] page has {} annotations - only the first {} are rendered",
                annots.len(),
                MAX_ANNOTATIONS
            );
        }
    }
}

#[cfg_attr(not(test), allow(dead_code))]
pub(crate) fn render_annotation(
    doc: &Document,
    dict: &lopdf::Dictionary,
    base: &Mat,
    prims: &mut Vec<Prim>,
) {
    render_annotation_opts(doc, dict, base, rotation_from_base(base), false, prims);
}

fn render_annotation_opts(
    doc: &Document,
    dict: &lopdf::Dictionary,
    base: &Mat,
    page_rot: i64,
    text_only: bool,
    prims: &mut Vec<Prim>,
) {
    let rect = match annot_rect_with_fallback(doc, dict) {
        Some(r) => r,
        None => return,
    };

    let flags =
        dict.get(b"F").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(num).unwrap_or(0.0)
            as i64;
    let subtype = dict
        .get(b"Subtype")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok());
    // Item 13: NoRotate (bit 4 = 16) counter-rotates around the upper-left corner
    // of /Rect when the page is rotated. /Text sticky notes implicitly have
    // NoRotate (§12.5.6.4) unless their own /AP /Matrix already rotates them.
    let explicit_no_rotate = (flags & 16) != 0;
    let effective_base = if explicit_no_rotate && page_rot != 0 {
        mat_mul(&norotate_transform(rect, page_rot), base)
    } else {
        *base
    };
    let base = &effective_base;

    if subtype == Some(b"Widget".as_ref())
        && crate::forms::need_appearances(doc)
        && render_widget_value(doc, dict, rect, base, page_rot, text_only, prims)
    {
        return;
    }

    let ap = match dict.get(b"AP").ok().and_then(|o| deref(doc, o)) {
        Some(Object::Dictionary(d)) => d,
        _ => {
            synthesize_annotation_appearance_on_page(
                doc, dict, rect, base, page_rot, text_only, prims,
            );
            return;
        }
    };
    let normal = match ap.get(b"N").ok().and_then(|o| deref(doc, o)) {
        Some(Object::Stream(s)) => s,
        Some(Object::Dictionary(states)) => {
            let as_name = dict
                .get(b"AS")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_name().ok());
            let picked = match as_name {
                Some(n) => states.get(n).ok().or_else(|| {
                    if n == b"Off" {
                        return None;
                    }
                    let mut on: Vec<&Object> = states
                        .iter()
                        .filter(|(k, _)| k.as_slice() != b"Off")
                        .map(|(_, v)| v)
                        .collect();
                    match on.len() {
                        1 => Some(on.remove(0)),
                        _ => states.get(b"Off").ok(),
                    }
                }),
                None => states.get(b"Off").ok().or_else(|| {
                    if states.len() == 1 {
                        states.iter().next().map(|(_, v)| v)
                    } else {
                        None
                    }
                }),
            };
            match picked.and_then(|o| deref(doc, o)) {
                Some(Object::Stream(s)) => s,
                _ => {
                    synthesize_annotation_appearance_on_page(
                        doc, dict, rect, base, page_rot, text_only, prims,
                    );
                    return;
                }
            }
        }
        _ => {
            synthesize_annotation_appearance_on_page(
                doc, dict, rect, base, page_rot, text_only, prims,
            );
            return;
        }
    };

    // Item 14: missing /BBox defaults to [0, 0, rect_w, rect_h] (pdf.js annotation.js:695-716).
    let nr = normalize_rect(rect);
    let bbox_raw = normal.dict.get(b"BBox").ok().and_then(|o| read_rect(doc, o));
    let bbox = bbox_raw.unwrap_or([0.0, 0.0, (nr[2] - nr[0]).max(1.0), (nr[3] - nr[1]).max(1.0)]);
    // Item 14: dereference indirect /Matrix references.
    let matrix =
        normal.dict.get(b"Matrix").ok().and_then(|o| read_matrix_deref(doc, o)).unwrap_or(IDENTITY);

    // Item 13: implicit NoRotate on /Text annotations whose /AP has identity /Matrix.
    let text_no_rotate_base;
    let base = if !explicit_no_rotate
        && subtype == Some(b"Text".as_ref())
        && page_rot != 0
        && matrix == IDENTITY
    {
        text_no_rotate_base = mat_mul(&norotate_transform(rect, page_rot), base);
        &text_no_rotate_base
    } else {
        base
    };

    // Item 14: merge field-level /DR and /AcroForm /DR under the appearance's own /Resources.
    let mut res = normal
        .dict
        .get(b"Resources")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .cloned();
    if let Some(dr) = crate::forms::effective_dr_resources(doc, dict) {
        res = Some(match res {
            Some(own) => crate::registry::merge_resources_dicts(doc, &dr, &own).0,
            None => dr,
        });
    }

    // Item 14: distinguish intentionally empty /AP streams (no /Filter, empty or
    // whitespace-only content) from undecodable streams (non-empty or filtered
    // stream whose decode produced zero ops).
    let intentionally_blank = normal.dict.get(b"Filter").is_err()
        && normal.content.iter().all(|b| b.is_ascii_whitespace());
    if intentionally_blank {
        return;
    }

    let ops = crate::content::stream_operations(doc, normal);
    if ops.is_empty() {
        synthesize_annotation_appearance_on_page(doc, dict, rect, base, page_rot, text_only, prims);
        return;
    }

    let ctm = mat_mul(&appearance_matrix(rect, bbox, matrix), base);

    let (clip, clip_ctm) =
        match bbox_raw.map(normalize_rect).filter(|b| b[2] - b[0] > 0.0 && b[3] - b[1] > 0.0) {
            Some(b) => (Some(b), ctm),
            None => {
                let r = normalize_rect(rect);
                let usable = (r[2] - r[0] > 0.0 && r[3] - r[1] > 0.0).then_some(r);
                (usable, *base)
            }
        };
    let mut clip_bbox_device: Option<[f64; 4]> = None;
    if let Some(b) = clip {
        let dev: Vec<(f64, f64)> = [(b[0], b[1]), (b[2], b[1]), (b[2], b[3]), (b[0], b[3])]
            .iter()
            .map(|&(x, y)| transform(&clip_ctm, x, y))
            .collect();
        let xs = dev.iter().map(|p| p.0);
        let ys = dev.iter().map(|p| p.1);
        let bb = [
            xs.clone().fold(f64::INFINITY, f64::min),
            ys.clone().fold(f64::INFINITY, f64::min),
            xs.fold(f64::NEG_INFINITY, f64::max),
            ys.fold(f64::NEG_INFINITY, f64::max),
        ];
        if bb.iter().all(|v| v.is_finite()) && bb[2] > bb[0] && bb[3] > bb[1] {
            clip_bbox_device = Some(bb);
        }
        if !text_only {
            let pts: Vec<(f32, f32)> = dev.iter().map(|&(x, y)| (x as f32, y as f32)).collect();
            let mut path_ops = vec![PathOp::Move(pts[0].0, pts[0].1)];
            path_ops.extend(pts[1..].iter().map(|&(x, y)| PathOp::Line(x, y)));
            path_ops.push(PathOp::Close);
            prims.push(Prim::ClipPush { even_odd: false, pts, path_ops: Some(path_ops) });
        }
    }

    let gs = GraphicsState { ctm, ..Default::default() };
    let start = prims.len();
    interpret_content_seeded(doc, &ops, res.as_ref(), gs, prims, 1, text_only, clip_bbox_device);

    if !text_only {
        let ca = dict
            .get(b"CA")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(num)
            .unwrap_or(1.0);
        if ca < 1.0 && prims.len() > start {
            prims.insert(
                start,
                Prim::GroupPush {
                    isolated: true,
                    knockout: false,
                    alpha: ca.clamp(0.0, 1.0) as f32,
                    blend: BlendMode::Normal,
                },
            );
            prims.push(Prim::GroupPop);
        }
        if clip.is_some() {
            prims.push(Prim::ClipPop);
        }
    }
}

/// Read an annotation color array (`/C`, `/IC`) as ARGB, or `None` when the
/// array is empty (meaning "no color" / transparent) or absent.
///
/// The array is dereferenced: §7.3.10 lets any object be indirect, and an
/// indirect `/C` previously read as "no colour", silently substituting the
/// default instead of the author's.
fn markup_color(doc: &Document, dict: &lopdf::Dictionary, key: &[u8]) -> Option<u32> {
    let arr = dict.get(key).ok().and_then(|o| deref(doc, o).or(Some(o)))?.as_array().ok()?;
    let c: Vec<f64> = arr.iter().filter_map(num).collect();
    match c.len() {
        1 => Some(gray_to_argb(c[0])),
        3 => Some(rgb_to_argb(c[0], c[1], c[2])),
        4 => Some(cmyk_to_argb(c[0], c[1], c[2], c[3])),
        _ => None,
    }
}

/// Border dash array from ExGState `/D` or `/BS /D` or `/Border` dash [3rd?].
fn annot_border_dash(doc: &Document, dict: &lopdf::Dictionary) -> Vec<f64> {
    const MAX_D: usize = 32;
    if let Some(b) = dict.get(b"BS").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok())
    {
        if let Some(db) = b.get(b"D").ok().and_then(|o| deref(doc, o).or(Some(o))) {
            let (d, _phase) = parse_dash_extgstate(doc, db);
            if !d.is_empty() {
                return d.into_iter().take(MAX_D).collect();
            }
        }
    }
    if let Some(Object::Array(b)) = dict.get(b"Border").ok().and_then(|o| deref(doc, o)) {
        if b.len() >= 4 {
            if let Some(Object::Array(dash_arr)) = b.get(3) {
                return dash_arr.iter().filter_map(num).filter(|v| *v >= 0.0).take(MAX_D).collect();
            }
        }
    }
    Vec::new()
}

/// Numbers of an annotation's coordinate array (`/QuadPoints`, `/L`,
/// `/Vertices`, one `/InkList` path), or `None` when any of them is non-finite.
///
/// §7.3.3 numbers are finite, but a real with more digits than `f32` can hold
/// parses to an infinity, and one poisoned coordinate propagates through every
/// primitive derived from it — the rasterizer drops a path containing a
/// non-finite point silently, so the annotation vanishes with no error
/// anywhere. Rejecting the whole array matches `read_rect`'s treatment of a
/// non-finite `/Rect`, and matches this function's rule for missing geometry:
/// draw nothing rather than a shape the file did not actually give.
pub(crate) fn finite_coords(doc: &Document, obj: &Object) -> Option<Vec<f64>> {
    let v: Vec<f64> = deref(doc, obj)?.as_array().ok()?.iter().filter_map(num).collect();
    v.iter().all(|n| n.is_finite()).then_some(v)
}

include!("annotations_part1.rs");
include!("annotations_part2.rs");
include!("annotations_part3.rs");
include!("annotations_part4.rs");
include!("annotations_part5.rs");
include!("annotations_part6.rs");
include!("annotations_part7.rs");
include!("annotations_part8.rs");
include!("annotations_part9.rs");
