/// True Bezier path emission (wire v14) and `PathOp` geometry helpers.
///
/// Whenever a PDF fill or stroke path contains any `PathOp::Cubic`, we emit
/// `Prim::FillPath` / `Prim::StrokePath` directly from the CTM-transformed
/// `PathOp`s so Skia rasterizes smooth curves at arbitrary zoom (6x-40x)
/// without polyline pre-flattening. Simple polygon/line paths continue using
/// `Prim::Fill` / `Prim::Stroke` for full compatibility.

#[inline]
pub(crate) fn path_ops_have_cubic(ops: &[PathOp]) -> bool {
    ops.iter().any(|op| matches!(op, PathOp::Cubic(..)))
}

/// Transform every coordinate in `ops` through affine matrix `m`. Returns
/// `None` if any transformed coordinate is non-finite.
pub(crate) fn transform_path_ops(ops: &[PathOp], m: &Mat) -> Option<Vec<PathOp>> {
    let mut out = Vec::with_capacity(ops.len());
    for op in ops {
        match *op {
            PathOp::Move(x, y) => {
                let (dx, dy) = transform(m, x as f64, y as f64);
                if !(dx.is_finite() && dy.is_finite()) {
                    return None;
                }
                out.push(PathOp::Move(dx as f32, dy as f32));
            }
            PathOp::Line(x, y) => {
                let (dx, dy) = transform(m, x as f64, y as f64);
                if !(dx.is_finite() && dy.is_finite()) {
                    return None;
                }
                out.push(PathOp::Line(dx as f32, dy as f32));
            }
            PathOp::Cubic(x1, y1, x2, y2, x3, y3) => {
                let (a, b) = transform(m, x1 as f64, y1 as f64);
                let (c, d) = transform(m, x2 as f64, y2 as f64);
                let (e, f) = transform(m, x3 as f64, y3 as f64);
                if !(a.is_finite()
                    && b.is_finite()
                    && c.is_finite()
                    && d.is_finite()
                    && e.is_finite()
                    && f.is_finite())
                {
                    return None;
                }
                out.push(PathOp::Cubic(a as f32, b as f32, c as f32, d as f32, e as f32, f as f32));
            }
            PathOp::Close => out.push(PathOp::Close),
        }
    }
    Some(out)
}

/// Split a flat `PathOp` stream into per-subpath slices starting at each `Move`.
fn split_path_op_subpaths(ops: &[PathOp]) -> Vec<&[PathOp]> {
    let mut out = Vec::new();
    let mut start: Option<usize> = None;
    for (i, op) in ops.iter().enumerate() {
        if matches!(op, PathOp::Move(..)) {
            if let Some(s) = start {
                out.push(&ops[s..i]);
            }
            start = Some(i);
        }
    }
    if let Some(s) = start {
        out.push(&ops[s..]);
    }
    out
}

/// If `sp` is a degenerate zero-length subpath (all coordinates within 1e-6 of
/// its `Move` origin), returns `Some((fx, fy, has_close, has_seg))`.
fn subpath_is_degenerate(sp: &[PathOp]) -> Option<(f32, f32, bool, bool)> {
    let PathOp::Move(fx, fy) = *sp.first()? else {
        return None;
    };
    let mut has_close = false;
    let mut has_seg = false;
    let same = |x: f32, y: f32| (x - fx).abs() < 1e-6 && (y - fy).abs() < 1e-6;
    for op in &sp[1..] {
        match *op {
            PathOp::Move(..) => break,
            PathOp::Line(x, y) => {
                has_seg = true;
                if !same(x, y) {
                    return None;
                }
            }
            PathOp::Cubic(x1, y1, x2, y2, x3, y3) => {
                has_seg = true;
                if !(same(x1, y1) && same(x2, y2) && same(x3, y3)) {
                    return None;
                }
            }
            PathOp::Close => has_close = true,
        }
    }
    Some((fx, fy, has_close, has_seg))
}

/// Exact 4-cubic Bezier approximation of a circle of radius `r` around `(cx, cy)`.
fn bezier_circle_ops(cx: f32, cy: f32, r: f32) -> Vec<PathOp> {
    const KAPPA: f32 = 0.552_284_8;
    let k = r * KAPPA;
    vec![
        PathOp::Move(cx + r, cy),
        PathOp::Cubic(cx + r, cy + k, cx + k, cy + r, cx, cy + r),
        PathOp::Cubic(cx - k, cy + r, cx - r, cy + k, cx - r, cy),
        PathOp::Cubic(cx - r, cy - k, cx - k, cy - r, cx, cy - r),
        PathOp::Cubic(cx + k, cy - r, cx + r, cy - k, cx + r, cy),
        PathOp::Close,
    ]
}

/// Emit a filled path: uses true Bezier `Prim::FillPath` whenever `path_ops`
/// contains any `PathOp::Cubic` (keeping all subpaths/holes together in one
/// path), and preserves legacy `Prim::Fill` for pure polygon paths.
pub(crate) fn emit_fill_with_ops(
    prims: &mut Vec<Prim>,
    subpaths: &[Vec<(f64, f64)>],
    path_ops: &[PathOp],
    argb: u32,
    even_odd: bool,
    alpha_fill: f64,
    blend: BlendMode,
) {
    if !path_ops_have_cubic(path_ops) {
        emit_fill(prims, subpaths, argb, even_odd, alpha_fill, blend);
        return;
    }
    if prims.len() >= MAX_PRIMITIVES {
        return;
    }
    let mut ops = Vec::with_capacity(path_ops.len());
    for sp in split_path_op_subpaths(path_ops) {
        let has_seg = sp.iter().any(|op| matches!(op, PathOp::Line(..) | PathOp::Cubic(..)));
        if has_seg {
            ops.extend_from_slice(sp);
        }
    }
    if !ops.is_empty() {
        prims.push(Prim::FillPath {
            ops,
            argb: apply_alpha_to_argb(argb, alpha_fill),
            even_odd,
            blend_mode: blend as u8,
        });
    }
}

/// Emit a stroked path: uses true Bezier `Prim::StrokePath` whenever `path_ops`
/// contains any `PathOp::Cubic` and the CTM is isotropic (or hairline `0 w`),
/// preserving degenerate zero-length round-cap dot handling, hairline, negative
/// line-width `abs()`, dash normalization, and `PathOp::Close`. Anisotropic
/// non-hairline strokes and pure polyline paths delegate to `emit_stroke_ex`.
pub(crate) fn emit_stroke_with_ops(
    prims: &mut Vec<Prim>,
    subpaths: &[Vec<(f64, f64)>],
    subpaths_user: Option<&[Vec<(f64, f64)>]>,
    closed_flags: &[bool],
    path_ops: &[PathOp],
    gs: &GraphicsState,
) {
    let ctm = &gs.ctm;
    let lw = if gs.line_width.is_finite() { gs.line_width.abs() } else { 1.0 };
    let is_hairline = lw == 0.0;
    let is_aniso = !is_hairline && ctm_is_anisotropic(ctm);
    if !path_ops_have_cubic(path_ops) || is_aniso {
        emit_stroke_ex(prims, subpaths, subpaths_user, closed_flags, gs);
        return;
    }

    let sx = (ctm[0] * ctm[0] + ctm[1] * ctm[1]).sqrt();
    let sy = (ctm[2] * ctm[2] + ctm[3] * ctm[3]).sqrt();
    let scale = (sx + sy) * 0.5;
    let norm_dash = normalized_dash_pattern(&gs.dash);
    let dash_array: Vec<f32> =
        norm_dash.iter().map(|d| finite_or_zero((d * scale) as f32)).collect();
    let dash_phase = finite_or_zero((gs.dash_phase * scale) as f32);
    let argb = apply_alpha_to_argb(gs.stroke, gs.alpha_stroke);
    let blend_mode = gs.blend_mode as u8;
    let miter_limit =
        if gs.miter_limit.is_finite() { gs.miter_limit.max(1.0) as f32 } else { 10.0 };
    let width = if is_hairline { 0.0 } else { ((lw * scale) as f32).max(1e-4) };
    let dot_radius = if is_hairline { 0.5 } else { ((lw * scale * 0.5) as f32).max(0.05) };

    let mut stroke_ops: Vec<PathOp> = Vec::with_capacity(path_ops.len());
    for sp in split_path_op_subpaths(path_ops) {
        if prims.len() >= MAX_PRIMITIVES {
            break;
        }
        if let Some((fx, fy, has_close, has_seg)) = subpath_is_degenerate(sp) {
            if gs.line_cap == 1
                && (has_close || has_seg)
                && dash_starts_on(&norm_dash, gs.dash_phase)
            {
                if !stroke_ops.is_empty() && prims.len() < MAX_PRIMITIVES {
                    prims.push(Prim::StrokePath {
                        ops: std::mem::take(&mut stroke_ops),
                        argb,
                        width,
                        line_cap: gs.line_cap,
                        line_join: gs.line_join,
                        miter_limit,
                        dash_array: dash_array.clone(),
                        dash_phase,
                        blend_mode,
                        hairline: is_hairline,
                    });
                }
                if prims.len() < MAX_PRIMITIVES {
                    prims.push(Prim::FillPath {
                        ops: bezier_circle_ops(fx, fy, dot_radius),
                        argb,
                        even_odd: false,
                        blend_mode,
                    });
                }
            }
            continue;
        }
        stroke_ops.extend_from_slice(sp);
    }

    if !stroke_ops.is_empty() && prims.len() < MAX_PRIMITIVES {
        prims.push(Prim::StrokePath {
            ops: stroke_ops,
            argb,
            width,
            line_cap: gs.line_cap,
            line_join: gs.line_join,
            miter_limit,
            dash_array,
            dash_phase,
            blend_mode,
            hairline: is_hairline,
        });
    }
}

/// Transform font-space glyph `PathOp`s through `glyph_ctm` and emit true Bezier
/// `Prim::FillPath` / `Prim::StrokePath` primitives. Ready for `draw_part1.rs`
/// to call directly once `outlines::glyph_outline_ops` lands.
#[allow(dead_code, clippy::too_many_arguments)]
pub(crate) fn emit_glyph_path_ops(
    prims: &mut Vec<Prim>,
    ops: &[PathOp],
    glyph_ctm: &Mat,
    gs: &GraphicsState,
    has_fill: bool,
    has_stroke: bool,
    device_stroke_w: f32,
    device_dash: &[f32],
    device_dash_phase: f32,
) -> bool {
    let Some(dev_ops) = transform_path_ops(ops, glyph_ctm) else {
        return false;
    };
    let has_seg = dev_ops.iter().any(|op| matches!(op, PathOp::Line(..) | PathOp::Cubic(..)));
    if !has_seg || prims.len() >= MAX_PRIMITIVES {
        return false;
    }
    let blend_mode = gs.blend_mode as u8;
    if has_fill && has_stroke {
        prims.push(Prim::FillPath {
            ops: dev_ops.clone(),
            argb: apply_alpha_to_argb(gs.fill, gs.alpha_fill),
            even_odd: false,
            blend_mode,
        });
    } else if has_fill {
        prims.push(Prim::FillPath {
            ops: dev_ops,
            argb: apply_alpha_to_argb(gs.fill, gs.alpha_fill),
            even_odd: false,
            blend_mode,
        });
        return true;
    }
    if has_stroke && prims.len() < MAX_PRIMITIVES {
        let lw = if gs.line_width.is_finite() { gs.line_width.abs() } else { 1.0 };
        let is_hairline = lw == 0.0;
        let width = if is_hairline { 0.0 } else { device_stroke_w.abs().max(0.1) };
        let miter_limit =
            if gs.miter_limit.is_finite() { gs.miter_limit.max(1.0) as f32 } else { 10.0 };
        prims.push(Prim::StrokePath {
            ops: dev_ops,
            argb: apply_alpha_to_argb(gs.stroke, gs.alpha_stroke),
            width,
            line_cap: gs.line_cap,
            line_join: gs.line_join,
            miter_limit,
            dash_array: device_dash.to_vec(),
            dash_phase: device_dash_phase,
            blend_mode,
            hairline: is_hairline,
        });
    }
    true
}

/// Flatten `PathOp`s into `(subpaths, closed_flags)` for pattern-fill/stroke
/// clipping and host-side rasterizer tests.
pub(crate) fn flatten_path_ops_to_polys(ops: &[PathOp]) -> (Vec<Vec<(f64, f64)>>, Vec<bool>) {
    let mut subpaths: Vec<Vec<(f64, f64)>> = Vec::new();
    let mut closed_flags: Vec<bool> = Vec::new();
    let mut cur = (0.0_f64, 0.0_f64);
    let mut start = (0.0_f64, 0.0_f64);
    for op in ops {
        match *op {
            PathOp::Move(x, y) => {
                cur = (x as f64, y as f64);
                start = cur;
                subpaths.push(vec![cur]);
                closed_flags.push(false);
            }
            PathOp::Line(x, y) => {
                let pt = (x as f64, y as f64);
                if let Some(sp) = subpaths.last_mut() {
                    sp.push(pt);
                }
                cur = pt;
            }
            PathOp::Cubic(x1, y1, x2, y2, x3, y3) => {
                let p0 = cur;
                let p1 = (x1 as f64, y1 as f64);
                let p2 = (x2 as f64, y2 as f64);
                let p3 = (x3 as f64, y3 as f64);
                let steps = bezier_steps_for_flatness([p0, p1, p2, p3], 0.5);
                if let Some(sp) = subpaths.last_mut() {
                    for s in 1..=steps {
                        sp.push(cubic_bezier(p0, p1, p2, p3, s as f64 / steps as f64));
                    }
                }
                cur = p3;
            }
            PathOp::Close => {
                if let Some(flag) = closed_flags.last_mut() {
                    *flag = true;
                }
                if let Some(sp) = subpaths.last_mut() {
                    let dup = sp
                        .last()
                        .map(|&(px, py)| (px - start.0).abs() < 1e-6 && (py - start.1).abs() < 1e-6)
                        .unwrap_or(false);
                    if !dup {
                        sp.push(start);
                    }
                }
                cur = start;
            }
        }
    }
    (subpaths, closed_flags)
}

include!("draw_path_ops_tests.rs");
