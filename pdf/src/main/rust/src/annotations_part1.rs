/// Recover the page rotation (0/90/180/270) encoded in `base` (`page_base_matrix`).
#[cfg_attr(not(test), allow(dead_code))]
fn rotation_from_base(base: &Mat) -> i64 {
    if base[0].abs() < 1e-6 && base[1] < -0.5 && base[2] > 0.5 {
        90
    } else if base[0] < -0.5 && base[3] < -0.5 {
        180
    } else if base[0].abs() < 1e-6 && base[1] > 0.5 && base[2] < -0.5 {
        270
    } else {
        0
    }
}

/// Counter-rotation matrix around the upper-left corner `(rx0, ry1)` of `rect`
/// in page space for `NoRotate` annotations on rotated pages (§12.5.3 / pdf.js).
fn norotate_transform(rect: [f64; 4], page_rot: i64) -> Mat {
    let r = normalize_rect(rect);
    let (px, py) = (r[0], r[3]);
    let rot: Mat = match page_rot {
        90 => [0.0, 1.0, -1.0, 0.0, 0.0, 0.0],
        180 => [-1.0, 0.0, 0.0, -1.0, 0.0, 0.0],
        270 => [0.0, -1.0, 1.0, 0.0, 0.0, 0.0],
        _ => return IDENTITY,
    };
    mat_mul(&mat_mul(&translate(-px, -py), &rot), &translate(px, py))
}

/// Resolve an annotation's `/Rect`, or synthesize a fallback `/Rect` from `/L`,
/// `/Vertices`, or `/InkList` when `/Rect` is absent or zero-sized (Item 19).
pub(crate) fn annot_rect_with_fallback(doc: &Document, dict: &lopdf::Dictionary) -> Option<[f64; 4]> {
    if let Some(r) = dict.get(b"Rect").ok().and_then(|o| read_rect(doc, o)) {
        let nr = normalize_rect(r);
        if nr[2] - nr[0] > 0.0 || nr[3] - nr[1] > 0.0 {
            return Some(r);
        }
        if let Some(fb) = fallback_rect_from_geometry(doc, dict) {
            return Some(fb);
        }
        return Some(r);
    }
    fallback_rect_from_geometry(doc, dict)
}

fn fallback_rect_from_geometry(doc: &Document, dict: &lopdf::Dictionary) -> Option<[f64; 4]> {
    let mut minx = f64::INFINITY;
    let mut miny = f64::INFINITY;
    let mut maxx = f64::NEG_INFINITY;
    let mut maxy = f64::NEG_INFINITY;
    let mut add_pts = |coords: &[f64]| {
        for pair in coords.chunks_exact(2) {
            minx = minx.min(pair[0]);
            miny = miny.min(pair[1]);
            maxx = maxx.max(pair[0]);
            maxy = maxy.max(pair[1]);
        }
    };
    if let Some(l) = dict.get(b"L").ok().and_then(|o| finite_coords(doc, o)) {
        if l.len() >= 4 {
            add_pts(&l[..4]);
        }
    } else if let Some(v) = dict.get(b"Vertices").ok().and_then(|o| finite_coords(doc, o)) {
        if v.len() >= 4 {
            add_pts(&v);
        }
    } else if let Some(Object::Array(paths)) = dict.get(b"InkList").ok().and_then(|o| deref(doc, o)) {
        for p in paths {
            if let Some(coords) = finite_coords(doc, p) {
                add_pts(&coords);
            }
        }
    }
    if minx.is_finite() && miny.is_finite() && maxx.is_finite() && maxy.is_finite() {
        let pad = 2.0;
        Some([minx - pad, miny - pad, maxx + pad, maxy + pad])
    } else {
        None
    }
}

/// Explicit border width from `/BS /W` or `/Border` `[rx, ry, w]`, capped
/// against half the rect dimensions (Item 19 / pdf.js `annotation.js:1648-1662`).
fn annot_border_width_opt(doc: &Document, dict: &lopdf::Dictionary, rect: [f64; 4]) -> Option<f64> {
    let raw = if let Some(bs) = dict
        .get(b"BS")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
    {
        Some(bs.get(b"W").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(num).unwrap_or(1.0))
    } else if let Some(Object::Array(b)) = dict.get(b"Border").ok().and_then(|o| deref(doc, o)) {
        if b.is_empty() {
            Some(0.0)
        } else {
            b.get(2).and_then(|o| deref(doc, o).or(Some(o))).and_then(num)
        }
    } else {
        None
    };
    raw.map(|mut w| {
        if !w.is_finite() || w < 0.0 {
            w = 0.0;
        }
        if w > 0.0 {
            let nr = normalize_rect(rect);
            let max_w = (nr[2] - nr[0]) / 2.0;
            let max_h = (nr[3] - nr[1]) / 2.0;
            if max_w > 0.0 && max_h > 0.0 && (w > max_w || w > max_h) {
                w = 1.0;
            }
        }
        w
    })
}

/// Legacy `/Border [rx, ry, w]` horizontal and vertical corner radii (Item 19).
fn annot_border_radii(doc: &Document, dict: &lopdf::Dictionary) -> (f64, f64) {
    if let Some(Object::Array(b)) = dict.get(b"Border").ok().and_then(|o| deref(doc, o)) {
        if b.len() >= 3 {
            let rx = b[0].as_float().map(|v| v as f64).or_else(|_| b[0].as_i64().map(|v| v as f64)).unwrap_or(0.0);
            let ry = b[1].as_float().map(|v| v as f64).or_else(|_| b[1].as_i64().map(|v| v as f64)).unwrap_or(0.0);
            if rx.is_finite() && ry.is_finite() && rx > 0.0 && ry > 0.0 {
                return (rx, ry);
            }
        }
    }
    (0.0, 0.0)
}

/// Normalize a 4-point `/QuadPoints` quad into `[ul, ur, ll, lr]` order
/// regardless of producer ordering, while preserving rotated/vertical baselines.
fn normalize_quad_for_markup(q: [(f64, f64); 4]) -> [(f64, f64); 4] {
    let e01 = (q[1].0 - q[0].0, q[1].1 - q[0].1);
    let e23 = (q[3].0 - q[2].0, q[3].1 - q[2].1);
    let dot = e01.0 * e23.0 + e01.1 * e23.1;
    let (a, b) = if dot < 0.0 {
        ((q[0], q[1]), (q[3], q[2]))
    } else {
        ((q[0], q[1]), (q[2], q[3]))
    };
    let ay = (a.0.1 + a.1.1) * 0.5;
    let by = (b.0.1 + b.1.1) * 0.5;
    if (ay - by).abs() > 1e-4 && ay < by {
        [b.0, b.1, a.0, a.1]
    } else {
        [a.0, a.1, b.0, b.1]
    }
}

/// Order a 4-point quad as a non-self-intersecting convex polygon ring around its centroid.
fn highlight_quad_ring(q: [(f64, f64); 4]) -> [(f64, f64); 4] {
    let cx = (q[0].0 + q[1].0 + q[2].0 + q[3].0) * 0.25;
    let cy = (q[0].1 + q[1].1 + q[2].1 + q[3].1) * 0.25;
    let mut pts = q;
    pts.sort_by(|a, b| {
        let aa = (a.1 - cy).atan2(a.0 - cx);
        let ba = (b.1 - cy).atan2(b.0 - cx);
        aa.partial_cmp(&ba).unwrap_or(std::cmp::Ordering::Equal)
    });
    pts
}

/// Build a rounded-rectangle polygon when `/Border [rx, ry, w]` supplies positive corner radii.
fn rounded_rect_poly(
    r: [f64; 4],
    rx: f64,
    ry: f64,
    dev: &impl Fn(f64, f64) -> (f64, f64),
) -> Vec<(f64, f64)> {
    let rx = rx.min((r[2] - r[0]) * 0.5);
    let ry = ry.min((r[3] - r[1]) * 0.5);
    if rx <= 1e-3 || ry <= 1e-3 {
        return vec![dev(r[0], r[1]), dev(r[2], r[1]), dev(r[2], r[3]), dev(r[0], r[3])];
    }
    const SEG: usize = 6;
    let corners = [
        (r[2] - rx, r[1] + ry, -std::f64::consts::FRAC_PI_2, 0.0),
        (r[2] - rx, r[3] - ry, 0.0, std::f64::consts::FRAC_PI_2),
        (r[0] + rx, r[3] - ry, std::f64::consts::FRAC_PI_2, std::f64::consts::PI),
        (r[0] + rx, r[1] + ry, std::f64::consts::PI, 3.0 * std::f64::consts::FRAC_PI_2),
    ];
    let mut pts = Vec::with_capacity(4 * (SEG + 1));
    for (cx, cy, a0, a1) in corners {
        for i in 0..=SEG {
            let t = a0 + (a1 - a0) * (i as f64 / SEG as f64);
            pts.push(dev(cx + rx * t.cos(), cy + ry * t.sin()));
        }
    }
    pts
}

/// Synthesize a basic appearance for annotation types that lack an `/AP` stream.
///
/// Only shapes the file actually specifies are drawn: Square/Circle from `/Rect`,
/// Line from `/L` (with `/LE` endings), Ink from `/InkList`, Polygon/PolyLine
/// from `/Vertices`, the text markup types from `/QuadPoints`, Caret as an
/// insertion wedge, Stamp as its `/Name` wording in a box, and a Widget's field
/// value from `/V` and `/DA` (§12.7.2 Table 218).
///
/// Everything else — Link, FileAttachment, Sound, Movie, Screen, and any
/// of the above missing its defining geometry — draws NOTHING. A crude wrong
/// shape is worse than an absent one: a bare `/Rect` outline is
/// indistinguishable from a Square annotation and asserts a geometry the file
/// never gave. In particular Link must never draw chrome of its own (§12.5.6.5
/// leaves the border to `/Border`, honoured only inside a real `/AP`).
/// `/Rect` inset by HALF the border width, so a stroke laid on the result stays
/// inside the annotation: §8.4.3.2 centres a pen on its path, and a ring laid on
/// `/Rect` itself puts `bw/2` of the border outside. Collapses to the plain rect
/// when the inset would invert it.
fn border_inset_rect(rect: [f64; 4], bw: f64) -> [f64; 4] {
    let r = normalize_rect(rect);
    let i = bw / 2.0;
    let inset = [r[0] + i, r[1] + i, r[2] - i, r[3] - i];
    if inset[2] > inset[0] && inset[3] > inset[1] {
        inset
    } else {
        r
    }
}

/// The rectangle a FreeText annotation's text is laid out in: §12.5.6.6 Table
/// 174's `/RD`, "the numerical differences between ... the Rect entry of the
/// annotation and a rectangle contained within that rectangle. The inner
/// rectangle is where the annotation's text should be displayed."
///
/// Distinct from Table 177's `/RD` in [`shape_rect`], which bounds the SHAPE.
/// Applied to the already border-inset box, since the text sits inside the
/// border. A malformed value is ignored, as for the shape form.
fn free_text_rect(doc: &Document, dict: &lopdf::Dictionary, boxed: [f64; 4]) -> [f64; 4] {
    let rd = match dict
        .get(b"RD")
        .ok()
        .and_then(|o| finite_coords(doc, o))
        .filter(|v| v.len() >= 4 && v.iter().all(|n| *n >= 0.0))
    {
        Some(v) => v,
        None => return boxed,
    };
    let inset = [boxed[0] + rd[0], boxed[1] + rd[3], boxed[2] - rd[2], boxed[3] - rd[1]];
    if inset[2] > inset[0] && inset[3] > inset[1] {
        inset
    } else {
        boxed
    }
}

/// The rectangle a Square/Circle annotation's shape actually occupies.
///
/// §12.5.6.8 Table 177: `/RD` gives "the numerical differences between two
/// rectangles: the `Rect` entry of the annotation and the actual boundaries of
/// the underlying square or circle", as differences in the left, top, right and
/// bottom coordinates. It exists precisely so a shape with a wide border still
/// fits inside `/Rect`, and it was not read anywhere in this crate — so an
/// annotation carrying one was drawn oversized, out to the full `/Rect`.
///
/// Absent `/RD`, the shape is inset by HALF the border width instead: §8.4.3.2
/// centres a stroke on its path, so a path laid on `/Rect` itself puts half the
/// border outside the annotation.
///
/// A malformed `/RD` — negative, non-finite, or wider than the rect — is
/// ignored rather than clamped: it would grow the shape beyond `/Rect` or
/// collapse it, and the plain rect is the better-defined answer.
///
/// This is Table 177's `/RD` and applies ONLY to Square and Circle. §12.5.6.6
/// Table 174 defines a `/RD` for FreeText with different semantics — it insets
/// the TEXT AREA, not the shape boundary — so routing FreeText through here
/// would use a text inset as a border inset.
fn shape_rect(doc: &Document, dict: &lopdf::Dictionary, rect: [f64; 4], bw: f64) -> [f64; 4] {
    let r = normalize_rect(rect);
    let rd = dict
        .get(b"RD")
        .ok()
        .and_then(|o| finite_coords(doc, o))
        .filter(|v| v.len() >= 4 && v.iter().all(|n| *n >= 0.0));
    let [dl, dt, dr, db] = match rd {
        // Table 177 orders the differences left, top, right, bottom. Top is a
        // difference from the TOP edge, so it comes off r[3].
        Some(v) => [v[0], v[1], v[2], v[3]],
        // /RD bounds the shape BORDER AND ALL, so it is never combined with the
        // stroke inset — one or the other.
        None => return border_inset_rect(r, bw),
    };
    let inset = [r[0] + dl, r[1] + db, r[2] - dr, r[3] - dt];
    if inset[2] > inset[0] && inset[3] > inset[1] {
        inset
    } else {
        r
    }
}
