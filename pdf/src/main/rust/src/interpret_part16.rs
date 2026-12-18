/// Sutherland-Hodgman polygon clip against axis-aligned rectangle `[x0, y0, x1, y1]`.
pub(crate) fn clip_polygon_to_rect(poly: &[(f64, f64)], rect: [f64; 4]) -> Vec<(f64, f64)> {
    let mut cur = poly.to_vec();
    if cur.len() < 3 {
        return Vec::new();
    }
    let edges: [(
        fn((f64, f64), [f64; 4]) -> bool,
        fn((f64, f64), (f64, f64), [f64; 4]) -> (f64, f64),
    ); 4] = [
        (
            |p, r| p.0 >= r[0],
            |a, b, r| {
                let t = if (b.0 - a.0).abs() > 1e-12 { (r[0] - a.0) / (b.0 - a.0) } else { 0.0 };
                (r[0], a.1 + t * (b.1 - a.1))
            },
        ),
        (
            |p, r| p.0 <= r[2],
            |a, b, r| {
                let t = if (b.0 - a.0).abs() > 1e-12 { (r[2] - a.0) / (b.0 - a.0) } else { 0.0 };
                (r[2], a.1 + t * (b.1 - a.1))
            },
        ),
        (
            |p, r| p.1 >= r[1],
            |a, b, r| {
                let t = if (b.1 - a.1).abs() > 1e-12 { (r[1] - a.1) / (b.1 - a.1) } else { 0.0 };
                (a.0 + t * (b.0 - a.0), r[1])
            },
        ),
        (
            |p, r| p.1 <= r[3],
            |a, b, r| {
                let t = if (b.1 - a.1).abs() > 1e-12 { (r[3] - a.1) / (b.1 - a.1) } else { 0.0 };
                (a.0 + t * (b.0 - a.0), r[3])
            },
        ),
    ];
    for (inside, intersect) in edges {
        if cur.is_empty() {
            break;
        }
        let mut next = Vec::with_capacity(cur.len() + 2);
        let mut s = *cur.last().unwrap();
        for &e in &cur {
            let s_in = inside(s, rect);
            let e_in = inside(e, rect);
            if e_in {
                if !s_in {
                    next.push(intersect(s, e, rect));
                }
                next.push(e);
            } else if s_in {
                next.push(intersect(s, e, rect));
            }
            s = e;
        }
        cur = next;
    }
    if cur.len() < 3 {
        Vec::new()
    } else {
        cur
    }
}

/// Prepare tiling-pattern cell primitives for `rasterize_pattern_cell` by
/// expanding strokes (preserving dashes, caps, joins, miter, closed joins)
/// and clipping all fills to `/BBox` (`color` #16).
pub(crate) fn clip_tiling_cell_prims_to_bbox(prims: &[Prim], bbox: [f64; 4]) -> Option<Vec<Prim>> {
    let rect = normalize_rect(bbox);
    let mut out = Vec::with_capacity(prims.len());
    for p in prims {
        match p {
            Prim::Fill { argb, even_odd, contours, blend } => {
                if *blend != BlendMode::Normal {
                    return None;
                }
                let clipped: Vec<Vec<(f32, f32)>> = contours
                    .iter()
                    .filter_map(|c| {
                        let pts64: Vec<(f64, f64)> =
                            c.iter().map(|&(x, y)| (x as f64, y as f64)).collect();
                        let cl = clip_polygon_to_rect(&pts64, rect);
                        if cl.len() >= 3 {
                            Some(cl.into_iter().map(|(x, y)| (x as f32, y as f32)).collect())
                        } else {
                            None
                        }
                    })
                    .collect();
                if !clipped.is_empty() {
                    out.push(Prim::Fill {
                        argb: *argb,
                        even_odd: *even_odd,
                        contours: clipped,
                        blend: BlendMode::Normal,
                    });
                }
            }
            Prim::Stroke { argb, width, dash, dash_phase, cap, join, miter, pts, blend } => {
                if *blend != BlendMode::Normal {
                    return None;
                }
                let (miter_val, closed) = decode_stroke_miter(*miter);
                let pts64: Vec<(f64, f64)> =
                    pts.iter().map(|&(x, y)| (x as f64, y as f64)).collect();
                let dash64: Vec<f64> = dash.iter().map(|&d| d as f64).collect();
                let eff_w = if *width == 0.0 { 0.7 } else { (*width as f64).max(0.1) };
                let expanded = expand_stroke_to_fill_user_space(
                    &pts64,
                    closed,
                    eff_w,
                    &dash64,
                    *dash_phase as f64,
                    *cap,
                    *join,
                    miter_val as f64,
                    &IDENTITY,
                );
                let clipped: Vec<Vec<(f32, f32)>> = expanded
                    .into_iter()
                    .filter_map(|c| {
                        let cl = clip_polygon_to_rect(&c, rect);
                        if cl.len() >= 3 {
                            Some(cl.into_iter().map(|(x, y)| (x as f32, y as f32)).collect())
                        } else {
                            None
                        }
                    })
                    .collect();
                if !clipped.is_empty() {
                    out.push(Prim::Fill {
                        argb: *argb,
                        even_odd: false,
                        contours: clipped,
                        blend: BlendMode::Normal,
                    });
                }
            }
            _ => return None,
        }
    }
    Some(out)
}

/// Extract exact embedded glyph outline contours in device space for `Tr 4..=7`
/// text clipping (`interp` #6).
pub(crate) fn extract_embedded_text_clip_contours(
    fi: &FontInfo,
    gs: &GraphicsState,
    text_matrix: &Mat,
    bytes: &[u8],
) -> Option<Vec<Vec<(f32, f32)>>> {
    if fi.glyph_program.is_none() || fi.t3.is_some() {
        return None;
    }
    let tfs = gs.font_size;
    let th = gs.h_scale;
    let trm = mat_mul(text_matrix, &gs.ctm);
    let vertical = fi.wmode == 1;
    let mut pen = 0.0_f64;
    let mut out: Vec<Vec<(f32, f32)>> = Vec::new();
    let mut any_code = false;
    let mut missing_outline_with_text = false;

    fi.for_each_code(bytes, |code, is_space| {
        any_code = true;
        let w0 = fi.width(code);
        let tx = w0 * tfs + gs.char_spacing + if is_space { gs.word_spacing } else { 0.0 };
        let glyph_advance_user = tx * th;
        let (place_x, place_y, advance) = if vertical {
            let cid = fi.to_cid(code);
            let (w1y, vx) = fi
                .vertical_metrics
                .get(&cid)
                .copied()
                .unwrap_or((fi.default_vertical.1, 0.5 * w0));
            let vy = fi.default_vertical.0;
            let extra = gs.char_spacing + if is_space { gs.word_spacing } else { 0.0 };
            (-vx * tfs * th, pen - vy * tfs + gs.rise, w1y * tfs - extra)
        } else {
            (pen, gs.rise, glyph_advance_user)
        };
        if let Some((contours, upm)) = crate::outlines::glyph_outline(fi, code) {
            let font_matrix: Mat = [1.0 / upm, 0.0, 0.0, 1.0 / upm, 0.0, 0.0];
            let scale_m: Mat = [tfs * th, 0.0, 0.0, tfs, 0.0, 0.0];
            let place = translate(place_x, place_y);
            let m1 = mat_mul(&scale_m, &mat_mul(&place, &trm));
            let glyph_ctm = mat_mul(&font_matrix, &m1);
            for c in contours {
                if c.len() >= 3 {
                    let dev: Vec<(f32, f32)> = c
                        .into_iter()
                        .map(|(gx, gy)| {
                            let (dx, dy) = transform(&glyph_ctm, gx, gy);
                            (dx as f32, dy as f32)
                        })
                        .collect();
                    if dev.iter().all(|(x, y)| x.is_finite() && y.is_finite()) {
                        out.push(dev);
                    }
                }
            }
        } else if !is_space {
            let mut s = String::new();
            fi.push_code(code, &mut s);
            if !s.trim().is_empty() {
                missing_outline_with_text = true;
            }
        }
        pen += advance;
    });

    if !any_code || (out.is_empty() && missing_outline_with_text) {
        return None;
    }
    Some(out)
}

#[cfg(test)]
fn stroke_outline_quads(subpaths: &[Vec<(f64, f64)>], hw: f64) -> Vec<Vec<(f64, f64)>> {
    let mut quads: Vec<Vec<(f64, f64)>> = Vec::new();
    for sp in subpaths {
        if sp.len() < 2 {
            continue;
        }
        for w in sp.windows(2) {
            let (x0, y0) = w[0];
            let (x1, y1) = w[1];
            let dx = x1 - x0;
            let dy = y1 - y0;
            let len = (dx * dx + dy * dy).sqrt();
            if len < 1e-9 {
                continue;
            }
            let nx = -dy / len * hw;
            let ny = dx / len * hw;
            quads.push(vec![
                (x0 + nx, y0 + ny),
                (x1 + nx, y1 + ny),
                (x1 - nx, y1 - ny),
                (x0 - nx, y0 - ny),
            ]);
        }
        for &(x, y) in sp.iter() {
            quads.push(vec![
                (x - hw, y - hw),
                (x + hw, y - hw),
                (x + hw, y + hw),
                (x - hw, y + hw),
            ]);
        }
    }
    quads
}

/// Stroke subpaths with a pattern (PatternType 1 tiling or PatternType 2 shading)
/// using full user-space stroke outline expansion (`color` #17).
pub(crate) fn paint_pattern_stroke(stroke: PatternStroke<'_>) {
    let PatternStroke {
        doc,
        pattern_id,
        pattern_obj,
        subpaths,
        subpaths_user,
        closed_flags,
        gs,
        pattern_base_ctm,
        cs_resources,
        prims,
        depth,
        clip_depth,
    } = stroke;
    if clip_depth >= MAX_CLIP_DEPTH || depth >= MAX_PATTERN_RECURSION || prims.len() >= MAX_PRIMITIVES {
        return;
    }
    let obj = match pattern_id.and_then(|id| doc.get_object(id).ok()).or(pattern_obj) {
        Some(o) => o,
        None => return,
    };
    let dict = match obj {
        Object::Dictionary(d) => d,
        Object::Stream(s) => &s.dict,
        _ => return,
    };
    let ptype = dict
        .get(b"PatternType")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .unwrap_or(0.0) as i64;
    let matrix = dict
        .get(b"Matrix")
        .ok()
        .and_then(|o| read_matrix_obj(deref(doc, o).unwrap_or(o)))
        .unwrap_or(IDENTITY);
    let pmat = mat_mul(&matrix, pattern_base_ctm);

    const MAX_STROKE_CONTOURS: usize = 8192;
    let lw = if gs.line_width.is_finite() { gs.line_width.abs() } else { 1.0 };
    let ctm = &gs.ctm;
    let sx = (ctm[0] * ctm[0] + ctm[1] * ctm[1]).sqrt();
    let sy = (ctm[2] * ctm[2] + ctm[3] * ctm[3]).sqrt();
    let avg_scale = ((sx + sy) * 0.5).max(1e-6);
    let eff_lw_user = if lw == 0.0 { 1.0 / avg_scale } else { lw };
    let miter = if gs.miter_limit.is_finite() { gs.miter_limit.max(1.0) } else { 10.0 };
    let norm_dash = normalized_dash_pattern(&gs.dash);

    let mut quads: Vec<Vec<(f64, f64)>> = Vec::new();
    for (idx, sp) in subpaths.iter().enumerate() {
        if quads.len() >= MAX_STROKE_CONTOURS {
            break;
        }
        let closed = closed_flags.get(idx).copied().unwrap_or(false);
        let expanded = if let Some(sp_u) = subpaths_user.and_then(|u| u.get(idx)) {
            expand_stroke_to_fill_user_space(
                sp_u,
                closed,
                eff_lw_user,
                &norm_dash,
                gs.dash_phase,
                gs.line_cap,
                gs.line_join,
                miter,
                ctm,
            )
        } else {
            let scaled_dash: Vec<f64> = norm_dash.iter().map(|d| d * avg_scale).collect();
            expand_stroke_to_fill_user_space(
                sp,
                closed,
                (lw * avg_scale).max(1.0),
                &scaled_dash,
                gs.dash_phase * avg_scale,
                gs.line_cap,
                gs.line_join,
                miter,
                &IDENTITY,
            )
        };
        for c in expanded {
            if quads.len() >= MAX_STROKE_CONTOURS {
                break;
            }
            quads.push(c);
        }
    }
    let stroke_bbox = polys_device_bbox(&quads).or_else(|| polys_device_bbox(subpaths));
    let mut path_ops: Vec<PathOp> = Vec::new();
    for quad in &quads {
        if quad.len() < 3 || shoelace_area(quad).abs() < 1e-4 {
            continue;
        }
        let mut q: Vec<(f64, f64)> = quad.clone();
        if shoelace_area(&q) < 0.0 {
            q.reverse();
        }
        path_ops.push(PathOp::Move(q[0].0 as f32, q[0].1 as f32));
        for &(x, y) in &q[1..] {
            path_ops.push(PathOp::Line(x as f32, y as f32));
        }
        path_ops.push(PathOp::Close);
    }
    if path_ops.is_empty() || prims.len() >= MAX_PRIMITIVES {
        return;
    }
    let pts: Vec<(f32, f32)> = quads
        .first()
        .map(|q| q.iter().map(|&(x, y)| (x as f32, y as f32)).collect())
        .unwrap_or_default();
    prims.push(Prim::ClipPush { even_odd: false, pts, path_ops: Some(path_ops) });
    if ptype == 2 {
        if let Some(shobj) = dict.get(b"Shading").ok().and_then(|o| deref(doc, o).or(Some(o))) {
            if let Some((ctm, w, h, data)) =
                rasterize_shading_as_pattern(doc, shobj, &pmat, cs_resources, 0, stroke_bbox)
            {
                if prims.len() < MAX_PRIMITIVES {
                    prims.push(Prim::Image {
                        ctm,
                        w,
                        h,
                        format: 0,
                        data,
                        alpha: gs.alpha_stroke as f32,
                        blend: gs.blend_mode,
                        interpolate: true,
                    });
                }
            }
        }
    } else if ptype == 1 {
        paint_tiling_pattern(TilingPattern {
            doc,
            obj,
            dict,
            pmat: &pmat,
            base_argb: gs.stroke,
            polys: &quads,
            prims,
            depth,
            alpha: gs.alpha_stroke as f32,
            blend: gs.blend_mode,
        });
    }
    prims.push(Prim::ClipPop);
}
