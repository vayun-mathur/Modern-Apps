#[cfg_attr(not(test), allow(dead_code))]
pub(crate) fn synthesize_annotation_appearance(
    doc: &Document,
    dict: &lopdf::Dictionary,
    rect: [f64; 4],
    base: &Mat,
    prims: &mut Vec<Prim>,
) {
    synthesize_annotation_appearance_on_page(
        doc,
        dict,
        rect,
        base,
        rotation_from_base(base),
        false,
        prims,
    );
}

fn synthesize_annotation_appearance_on_page(
    doc: &Document,
    dict: &lopdf::Dictionary,
    rect: [f64; 4],
    base: &Mat,
    page_rot: i64,
    text_only: bool,
    prims: &mut Vec<Prim>,
) {
    let subtype = match dict.get(b"Subtype").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(|o| o.as_name().ok()) {
        Some(s) => s.to_vec(),
        None => return,
    };
    let ca = dict
        .get(b"CA")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .unwrap_or(1.0)
        .clamp(0.0, 1.0);
    let stroke = markup_color(doc, dict, b"C");
    let fill = markup_color(doc, dict, b"IC");
    let bw_opt = annot_border_width_opt(doc, dict, rect);
    // Item 19: FreeText/Widget/general annotations default missing /BS+/Border to 0
    // (Acrobat/pdf.js), while geometric stroke shapes default to 1.0.
    let bw = match subtype.as_slice() {
        b"FreeText" | b"Widget" => bw_opt.unwrap_or(0.0),
        _ => bw_opt.unwrap_or(1.0),
    };
    let has_border = bw > 0.0;
    let dev = |x: f64, y: f64| -> (f64, f64) { transform(base, x, y) };
    let scale = ((base[0]*base[0]+base[1]*base[1]).sqrt() + (base[2]*base[2]+base[3]*base[3]).sqrt()) / 2.0;

    let gs = GraphicsState {
        ctm: *base,
        line_width: bw.max(0.5),
        alpha_fill: ca,
        alpha_stroke: ca,
        ..Default::default()
    };

    if text_only && !matches!(subtype.as_slice(), b"FreeText" | b"Stamp" | b"Widget") {
        return;
    }

    // QuadPoints (text markup): 8 numbers per quad.
    let quads: Vec<[(f64,f64);4]> = dict.get(b"QuadPoints").ok()
        .and_then(|o| finite_coords(doc, o))
        .map(|v| {
            v.chunks_exact(8).map(|q| [(q[0],q[1]),(q[2],q[3]),(q[4],q[5]),(q[6],q[7])]).collect()
        }).unwrap_or_default();

    match subtype.as_slice() {
        b"Square" => {
            let sr = shape_rect(doc, dict, rect, bw);
            let (rx, ry) = annot_border_radii(doc, dict);
            let poly = rounded_rect_poly(sr, rx, ry, &dev);
            if let Some(f) = fill { emit_fill(prims, std::slice::from_ref(&poly), apply_alpha_to_argb(f, ca), false, 1.0, BlendMode::Normal); }
            if let Some(s) = stroke.filter(|_| has_border) {
                let mut ring = poly.clone(); ring.push(poly[0]);
                let mut sgs = gs.clone(); sgs.stroke = s;
                let d = annot_border_dash(doc, dict);
                if !d.is_empty() { sgs.dash = d; }
                emit_stroke(prims, std::slice::from_ref(&ring), &sgs);
            }
        }
        b"Circle" => {
            // Approximate the inscribed ellipse with a polygon, inscribed in the
            // /RD- or border-inset rect rather than the full /Rect (§12.5.6.8).
            let sr = shape_rect(doc, dict, rect, bw);
            let (cx, cy) = ((sr[0]+sr[2])/2.0, (sr[1]+sr[3])/2.0);
            let (rx, ry) = ((sr[2]-sr[0]).abs()/2.0, (sr[3]-sr[1]).abs()/2.0);
            let poly: Vec<(f64,f64)> = (0..48).map(|i| {
                let t = i as f64 / 48.0 * std::f64::consts::TAU;
                dev(cx + rx*t.cos(), cy + ry*t.sin())
            }).collect();
            if let Some(f) = fill { emit_fill(prims, std::slice::from_ref(&poly), apply_alpha_to_argb(f, ca), false, 1.0, BlendMode::Normal); }
            if let Some(s) = stroke.filter(|_| has_border) {
                let mut ring = poly.clone(); ring.push(poly[0]);
                let mut sgs = gs.clone(); sgs.stroke = s;
                let d = annot_border_dash(doc, dict);
                if !d.is_empty() { sgs.dash = d; }
                emit_stroke(prims, std::slice::from_ref(&ring), &sgs);
            }
        }
        b"Line" => {
            let l_arr: Option<Vec<f64>> = dict.get(b"L").ok().and_then(|o| finite_coords(doc, o));
            if let Some(n) = l_arr {
                if n.len() >= 4 {
                    let (p0, p1) = ((n[0], n[1]), (n[2], n[3]));
                    let seg = vec![dev(p0.0, p0.1), dev(p1.0, p1.1)];
                    let mut sgs = gs.clone(); sgs.stroke = stroke.unwrap_or(0xFF00_0000);
                    let d = annot_border_dash(doc, dict);
                    if !d.is_empty() { sgs.dash = d; }
                    emit_stroke(prims, std::slice::from_ref(&seg), &sgs);
                    // §12.5.6.7: /LE is [startStyle endStyle] and each ending
                    // points OUTWARD along the line, so the start ending's
                    // direction is p1 -> p0 and the end ending's is p0 -> p1.
                    let (dx, dy) = (p1.0 - p0.0, p1.1 - p0.1);
                    let len = (dx * dx + dy * dy).sqrt();
                    if len > 1e-6 {
                        let u = (dx / len, dy / len);
                        let le: Vec<Vec<u8>> = dict
                            .get(b"LE")
                            .ok()
                            .and_then(|o| deref(doc, o))
                            .and_then(|o| o.as_array().ok())
                            .map(|a| a.iter().filter_map(|o| o.as_name().ok().map(|n| n.to_vec())).collect())
                            .unwrap_or_default();
                        let le_size = (bw.max(1.0) * 4.0).clamp(4.0, 24.0);
                        if let Some(s) = le.first() {
                            emit_line_ending(prims, base, p0, (-u.0, -u.1), s, le_size, &sgs, fill, ca);
                        }
                        if let Some(s) = le.get(1) {
                            emit_line_ending(prims, base, p1, u, s, le_size, &sgs, fill, ca);
                        }
                    }
                }
            }
        }
        b"Ink" => {
            if let Some(Object::Array(paths)) = dict.get(b"InkList").ok().and_then(|o| deref(doc, o)) {
                let mut sgs = gs.clone(); sgs.stroke = stroke.unwrap_or(0xFF00_0000);
                let d = annot_border_dash(doc, dict);
                if !d.is_empty() { sgs.dash = d; }
                for p in paths {
                    let n = match finite_coords(doc, p) {
                        Some(n) => n,
                        None => continue,
                    };
                    let pts: Vec<(f64,f64)> = n.chunks_exact(2).map(|c| dev(c[0], c[1])).collect();
                    if pts.len() >= 2 { emit_stroke(prims, std::slice::from_ref(&pts), &sgs); }
                }
            }
        }
        b"Highlight" => {
            let color = stroke.unwrap_or(0xFFFF_FF00); // default yellow
            if quads.is_empty() {
                // §12.5.6.10 makes /QuadPoints required, so this is malformed
                // input. The /Rect is still kept as the fallback region, unlike
                // Polygon (which draws nothing without /Vertices) and unlike the
                // sibling markup types below: a fill is well defined for ANY
                // region, and §12.5.2 already makes /Rect the area the annotation
                // occupies, so it claims nothing new. Underline and StrikeOut
                // need a quad to locate a BASELINE, which a /Rect cannot supply
                // at all — hence they draw nothing and this does not.
                let poly = vec![dev(rect[0],rect[1]), dev(rect[2],rect[1]), dev(rect[2],rect[3]), dev(rect[0],rect[3])];
                emit_fill(prims, std::slice::from_ref(&poly), apply_alpha_to_argb(color, ca), false, 1.0, BlendMode::Multiply);
            } else {
                // §12.5.6.10 orders the vertices UL, UR, LL, LR — a "Z", not a
                // ring — so traversing them in file order self-intersects into a
                // bow-tie. Reorder to UL, UR, LR, LL. Kept as a quad rather than
                // its bbox so rotated/skewed text quads stay correct.
                //
                // Over the primitive cap the loop simply stops. The previous
                // fallback swapped to axis-aligned bbox rects instead, which both
                // emitted the same number of primitives it was trying to avoid
                // AND drew the wrong shape for rotated text.
                for q in &quads {
                    if prims.len() >= MAX_PRIMITIVES {
                        break;
                    }
                    let ring = highlight_quad_ring(*q);
                    let poly: Vec<(f64,f64)> = ring.iter().map(|&(x,y)| dev(x,y)).collect();
                    emit_fill(prims, std::slice::from_ref(&poly), apply_alpha_to_argb(color, ca), false, 1.0, BlendMode::Multiply);
                }
            }
        }
        b"Underline" | b"StrikeOut" | b"Squiggly" => {
            let color = stroke.unwrap_or(0xFF00_0000);
            let mut sgs = gs.clone(); sgs.stroke = color;
            let d = annot_border_dash(doc, dict);
            if !d.is_empty() { sgs.dash = d; }
            if subtype != b"Squiggly" {
                sgs.line_width = (bw.max(1.0)) / scale.max(1e-6); // ~1px device
            }
            let t = if subtype == b"StrikeOut" { 0.5 } else { 0.10 };
            for q in &quads {
                if prims.len() >= MAX_PRIMITIVES {
                    break;
                }
                let nq = normalize_quad_for_markup(*q);
                let (ul, ur, ll, lr) = (nq[0], nq[1], nq[2], nq[3]);
                // Baseline-parallel start/end, lifted off the bottom edge.
                let a = (ll.0 + (ul.0 - ll.0) * t, ll.1 + (ul.1 - ll.1) * t);
                let b = (lr.0 + (ur.0 - lr.0) * t, lr.1 + (ur.1 - lr.1) * t);
                if subtype == b"Squiggly" {
                    // Zig-zag between the rule line and a line 8% of the quad
                    // height above it, so the wave follows the text direction.
                    let up = ((ul.0 - ll.0) * 0.08, (ul.1 - ll.1) * 0.08);
                    let mut zig: Vec<(f64, f64)> = Vec::with_capacity(9);
                    for i in 0..=8 {
                        let f = i as f64 / 8.0;
                        let (x, y) = (a.0 + (b.0 - a.0) * f, a.1 + (b.1 - a.1) * f);
                        let (x, y) = if i % 2 == 0 { (x, y) } else { (x + up.0, y + up.1) };
                        zig.push(dev(x, y));
                    }
                    emit_stroke(prims, std::slice::from_ref(&zig), &sgs);
                } else {
                    let seg = vec![dev(a.0, a.1), dev(b.0, b.1)];
                    emit_stroke(prims, std::slice::from_ref(&seg), &sgs);
                }
            }
        }
        b"Polygon" | b"PolyLine" => {
            // §12.5.6.9: the shape IS /Vertices. Without it there is no shape, so
            // draw nothing rather than the /Rect outline the old code fell back
            // to — a rectangle is indistinguishable from a Square annotation and
            // claims a geometry the file never gave.
            if let Some(n) = dict.get(b"Vertices").ok().and_then(|o| finite_coords(doc, o)) {
                let pts: Vec<(f64,f64)> = n.chunks_exact(2).map(|c| dev(c[0], c[1])).collect();
                if pts.len() >= 2 {
                    let closed = subtype == b"Polygon";
                    // /IC is the interior colour and only a closed Polygon has an
                    // interior; on a PolyLine it colours the line endings, so it
                    // must not become the stroke colour (§12.5.6.9).
                    if closed {
                        if let Some(f) = fill {
                            emit_fill(prims, std::slice::from_ref(&pts), apply_alpha_to_argb(f, ca), false, 1.0, BlendMode::Normal);
                        }
                    }
                    if let Some(s) = stroke {
                        let mut ring = pts.clone();
                        if closed { ring.push(pts[0]); }
                        let mut sgs = gs.clone(); sgs.stroke = s;
                        let d = annot_border_dash(doc, dict);
                        if !d.is_empty() { sgs.dash = d; }
                        emit_stroke(prims, std::slice::from_ref(&ring), &sgs);
                    }
                }
            }
        }
        b"Caret" => {
            // §12.5.6.11: a caret marks a text insertion point. Synthesize the
            // upward wedge, which says "inserted here"; the old /Rect outline was
            // indistinguishable from a Square annotation.
            let r = normalize_rect(rect);
            if r[2] - r[0] > 0.0 && r[3] - r[1] > 0.0 {
                let tri = vec![dev(r[0], r[1]), dev((r[0] + r[2]) / 2.0, r[3]), dev(r[2], r[1])];
                let col = stroke.unwrap_or(0xFF00_0000);
                emit_fill(prims, std::slice::from_ref(&tri), apply_alpha_to_argb(col, ca), false, 1.0, BlendMode::Normal);
            }
        }
        b"Stamp" => {
            // §12.5.6.12: /Name selects a standard stamp whose artwork we do not
            // ship. Drawing the stamp's own wording inside its border conveys
            // what the stamp says. With no /Name there is nothing defensible to
            // draw, so draw nothing — the old /Rect outline read as a Square.
            let label = dict
                .get(b"Name")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_name().ok())
                .map(stamp_label)
                .unwrap_or_default();
            let r = normalize_rect(rect);
            let (rw, rh) = (r[2] - r[0], r[3] - r[1]);
            if !label.is_empty() && rw > 0.0 && rh > 0.0 {
                let col = stroke.unwrap_or(0xFFFF_0000); // Acrobat's stamps are red
                let poly = vec![dev(r[0], r[1]), dev(r[2], r[1]), dev(r[2], r[3]), dev(r[0], r[3])];
                let mut ring = poly.clone(); ring.push(poly[0]);
                let mut sgs = gs.clone(); sgs.stroke = col;
                emit_stroke(prims, std::slice::from_ref(&ring), &sgs);
                // `emit_annot_text` advances 0.5em per character, so size the
                // text to fit the box on both axes.
                let n = label.chars().count().max(1) as f64;
                let size = (rh * 0.55).min(rw * 0.85 / (0.5 * n)).max(1.0);
                let (px, py) = dev(
                    r[0] + (rw - n * size * 0.5).max(0.0) / 2.0,
                    r[1] + (rh - size) / 2.0,
                );
                emit_annot_text(prims, px as f32, py as f32, (size * scale) as f32, apply_alpha_to_argb(col, ca), &label);
            }
        }
        b"FreeText" => {
            // Item 8b (§12.5.6.6): /C is the FreeText background fill color (with
            // /IC fallback), /DA provides font size & text/border color, and /Q
            // controls alignment (0 left, 1 center, 2 right) with word-wrapping.
            let r = border_inset_rect(rect, bw);
            let da_raw = dict
                .get(b"DA")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_str().ok());
            let da = da_raw.map(crate::forms::parse_da).unwrap_or_default();
            let bg_color = stroke.or(fill);
            let border_color = if da_raw.is_some() { Some(da.argb) } else { stroke.or(Some(0xFF00_0000)) };
            if !text_only {
                let poly = vec![dev(r[0],r[1]), dev(r[2],r[1]), dev(r[2],r[3]), dev(r[0],r[3])];
                if let Some(f) = bg_color {
                    emit_fill(prims, std::slice::from_ref(&poly), apply_alpha_to_argb(f, ca), false, 1.0, BlendMode::Normal);
                }
                if let Some(s) = border_color.filter(|_| has_border) {
                    let mut ring = poly.clone(); ring.push(poly[0]);
                    let mut sgs = gs.clone(); sgs.stroke = s;
                    let d = annot_border_dash(doc, dict);
                    if !d.is_empty() { sgs.dash = d; }
                    emit_stroke(prims, std::slice::from_ref(&ring), &sgs);
                }
            }
            let text = dict
                .get(b"Contents")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| match o { Object::String(b, _) => Some(decode_pdf_text(b)), _ => None })
                .unwrap_or_default();
            if !text.is_empty() {
                let t = free_text_rect(doc, dict, r);
                let box_w = (t[2] - t[0]).max(1.0);
                let box_h = (t[3] - t[1]).max(1.0);
                let size = if da.size > 0.0 {
                    da.size
                } else if da_raw.is_some() {
                    // Explicit `0 Tf` auto-size: fit box height cleanly.
                    (box_h * 0.6).clamp(6.0, 14.0)
                } else {
                    12.0
                };
                let quadding = dict
                    .get(b"Q")
                    .ok()
                    .and_then(|o| deref(doc, o).or(Some(o)))
                    .and_then(num)
                    .unwrap_or(0.0) as i64;
                let char_w = size * 0.5;
                let max_chars = ((box_w - 4.0) / char_w).floor().max(1.0) as usize;
                let normalized = text.replace("\r\n", "\n");
                let mut lines: Vec<String> = Vec::new();
                for para in normalized.split(['\n', '\r']).filter(|l| !l.is_empty()) {
                    let mut cur = String::new();
                    for word in para.split(' ') {
                        if cur.is_empty() {
                            cur.push_str(word);
                        } else if cur.chars().count() + 1 + word.chars().count() <= max_chars {
                            cur.push(' ');
                            cur.push_str(word);
                        } else {
                            lines.push(std::mem::take(&mut cur));
                            cur.push_str(word);
                        }
                    }
                    if !cur.is_empty() {
                        lines.push(cur);
                    }
                }
                let text_argb = apply_alpha_to_argb(da.argb, ca);
                let dsize = (size * scale) as f32;
                let mut y = t[3] - size; // top-down in page space
                for line in lines {
                    if prims.len() >= MAX_PRIMITIVES || y < t[1] { break; }
                    let line_w = line.chars().count() as f64 * char_w;
                    let lx = match quadding {
                        1 => t[0] + ((box_w - line_w) * 0.5).max(2.0),
                        2 => t[0] + (box_w - line_w - 2.0).max(2.0),
                        _ => t[0] + 2.0,
                    };
                    let (px, py) = dev(lx, y);
                    emit_annot_text(prims, px as f32, py as f32, dsize, text_argb, &line);
                    y -= size * 1.2;
                }
            }
        }
        b"Text" => {
            // Sticky-note marker. This is the one place where "draw nothing
            // rather than a crude shape" inverts, so the reasoning is worth
            // recording: the rule exists because a synthesized shape must not
            // assert geometry the file never gave (the /Rect outline that read as
            // a Square) or hide content already on the page (the redaction fill,
            // the translucent wash). A Text annotation is neither. §12.5.6.4
            // makes it an ICON at /Rect that "shall not scale with the page" —
            // position IS its whole geometry and the file always gives it, and a
            // marker asserts only "a comment is here", which is true. Drawing
            // nothing loses that fact entirely, and nothing else in the page view
            // surfaces it.
            //
            // What was wrong was the execution, in two ways, both fixed here:
            //   * `s` came from the rect WIDTH alone, so a wide, short /Rect got
            //     a marker up to 18pt tall over a rect a fraction of that,
            //     spilling onto the text below;
            //   * an unconditional hard-black ring, which is the highest-contrast
            //     mark available and read as an authored black box rather than
            //     viewer chrome.
            // The 12pt floor on each axis stays: §12.5.6.4's icon "shall not
            // scale with the page", and producers do write a zero-size /Rect and
            // rely on the viewer's fixed icon size, so clamping strictly to a
            // degenerate rect would make those notes vanish.
            //
            // Table 172's /Name (Comment, Key, Note, Help, ...) is still ignored,
            // deliberately: we ship none of that artwork, and inventing a
            // distinct crude glyph per name IS the failure mode the rule is
            // about. One neutral marker says only what we actually know.
            // §7.9.5 lets a /Rect be given by any two diagonally opposite
            // corners and `read_rect` does not reorder them, so anchor on the
            // NORMALIZED rect as the Caret and Stamp arms do. Anchoring on the
            // raw one put the marker below an inverted rect's real box, over
            // unrelated page content — the sizing already used `.abs()`, so only
            // the anchor was missing the same treatment.
            let r = normalize_rect(rect);
            let s = 18.0_f64
                .min((r[2] - r[0]).max(12.0))
                .min((r[3] - r[1]).max(12.0));
            let (x0, y1) = (r[0], r[3]);
            let poly = vec![dev(x0, y1 - s), dev(x0 + s, y1 - s), dev(x0 + s, y1), dev(x0, y1)];
            let col = stroke.or(fill).unwrap_or(0xFFFF_E000); // note yellow
            emit_fill(prims, std::slice::from_ref(&poly), apply_alpha_to_argb(col, ca), false, 1.0, BlendMode::Normal);
        }
        b"Redact" => {
            // §12.5.6.24: a redaction is not applied until apply_redactions runs,
            // so before that the annotation only MARKS the region. Outline it in
            // /C (default red) and draw no interior at all.
            //
            // /IC is deliberately NOT painted here. Table 187 defines it as "the
            // interior colour with which to fill the redacted region AFTER the
            // affected content has been removed" — it is the post-application
            // art, alongside /RO and /OverlayText. Filling with it while the
            // content is still there hides the very text the user has to read to
            // check the mark, which is the same "wash over the page" failure the
            // rest of this function exists to avoid.
            // The ring is inset by half the border width for the same §8.4.3.2
            // reason as Square: a path on /Rect leaves half the pen outside the
            // annotation. Table 187 defines no /RD for Redact, so there is no
            // author-supplied inset to honour here.
            let r = border_inset_rect(rect, bw);
            let poly = vec![dev(r[0],r[1]), dev(r[2],r[1]), dev(r[2],r[3]), dev(r[0],r[3])];
            let mut ring = poly.clone(); ring.push(poly[0]);
            let mut sgs = gs.clone();
            sgs.stroke = stroke.unwrap_or(0xFFFF_0000);
            let d = annot_border_dash(doc, dict);
            if !d.is_empty() { sgs.dash = d; }
            emit_stroke(prims, std::slice::from_ref(&ring), &sgs);
        }
        b"Widget" => {
            render_widget_value(doc, dict, rect, base, page_rot, text_only, prims);
        }
        _ => {}
    }
}
