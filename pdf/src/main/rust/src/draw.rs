use crate::*;

/// Nesting depth allowed for expanding a Type 3 CharProc.
///
/// This shares the interpreter's single `depth` counter with form XObjects, so it
/// must match the `depth < 10` guard in the `Do` arm ([`MAX_GROUP_DEPTH`]) rather
/// than [`MAX_PATTERN_RECURSION`]. It was gated on the latter (4), which is the
/// SOFT-MASK expansion cap and is deliberately low for reasons `interpret.rs`
/// documents — an unmetered mask branches unbounded. Borrowing it here meant two
/// subsystems capped the same counter at different depths: an annotation appearance
/// enters at depth 1, so just three nested form XObjects inside one exhausted the
/// Type 3 budget and every glyph of the run vanished, unsearchable as well as
/// unpainted, while a plain form at the same depth carried on to 10.
const MAX_TYPE3_DEPTH: u32 = MAX_GROUP_DEPTH;

/// Everything on `Prim::Text` is derived from unvalidated file input (`Tf`, `Tz`,
/// `/Widths`, the CTM), and a non-finite value can survive even validated operands:
/// `f64 as f32` saturates to infinity above ~3.4e38. It cannot be left to the
/// consumer, because Kotlin's `coerceIn`/`coerceAtLeast` are comparisons and every
/// comparison against NaN is false — it passes straight through the clamp into
/// `Paint`, and the glyph silently disappears rather than being visibly wrong.
fn finite_or_zero(v: f32) -> f32 {
    if v.is_finite() {
        v
    } else {
        0.0
    }
}

pub(crate) fn cubic_bezier(
    p0: (f64, f64),
    p1: (f64, f64),
    p2: (f64, f64),
    p3: (f64, f64),
    t: f64,
) -> (f64, f64) {
    let u = 1.0 - t;
    let w0 = u * u * u;
    let w1 = 3.0 * u * u * t;
    let w2 = 3.0 * u * t * t;
    let w3 = t * t * t;
    (w0 * p0.0 + w1 * p1.0 + w2 * p2.0 + w3 * p3.0, w0 * p0.1 + w1 * p1.1 + w2 * p2.1 + w3 * p3.1)
}

// old emit_fill removed - replaced by alpha-aware version

pub(crate) fn emit_stroke(prims: &mut Vec<Prim>, subpaths: &[Vec<(f64, f64)>], gs: &GraphicsState) {
    // Compatibility entry point for callers/tests without explicit user-space
    // paths or closure flags: a 1-point subpath is treated as closed so legacy
    // degenerate-dot tests (`vec![(5.0, 7.0)]`) stay exact.
    let closed_flags: Vec<bool> = subpaths.iter().map(|sp| sp.len() == 1).collect();
    emit_stroke_ex(prims, subpaths, None, &closed_flags, gs);
}

pub(crate) fn emit_stroke_ex(
    prims: &mut Vec<Prim>,
    subpaths: &[Vec<(f64, f64)>],
    subpaths_user: Option<&[Vec<(f64, f64)>]>,
    closed_flags: &[bool],
    gs: &GraphicsState,
) {
    let ctm = &gs.ctm;
    let sx = (ctm[0] * ctm[0] + ctm[1] * ctm[1]).sqrt();
    let sy = (ctm[2] * ctm[2] + ctm[3] * ctm[3]).sqrt();
    let scale = (sx + sy) / 2.0;
    let lw = if gs.line_width.is_finite() { gs.line_width.abs() } else { 1.0 };
    let is_hairline = lw == 0.0;
    let is_aniso = !is_hairline && ctm_is_anisotropic(ctm);
    let norm_dash = normalized_dash_pattern(&gs.dash);
    let dash: Vec<f32> = norm_dash.iter().map(|d| (d * scale) as f32).collect();
    let dash_phase = (gs.dash_phase * scale) as f32;
    let argb = apply_alpha_to_argb(gs.stroke, gs.alpha_stroke);
    let blend = gs.blend_mode;
    let miter_clamped = if gs.miter_limit.is_finite() { gs.miter_limit.max(1.0) } else { 10.0 };

    // Device-space dot radius for isotropic/hairline degenerate subpaths.
    // Hairline (0 w) uses 0.5 pt radius (1 pt diameter) so 0-width round-cap
    // stipple dots stay visible at 1x instead of collapsing to 0.05 pt.
    let dot_radius = if is_hairline { 0.5 } else { (lw * scale * 0.5).max(0.05) };

    for (idx, sp) in subpaths.iter().enumerate() {
        if prims.len() >= MAX_PRIMITIVES {
            break;
        }
        if sp.is_empty() {
            continue;
        }
        let closed = closed_flags.get(idx).copied().unwrap_or(false);
        let (fx, fy) = sp[0];
        if sp.iter().all(|&(x, y)| (x - fx).abs() < 1e-9 && (y - fy).abs() < 1e-9) {
            // §8.5.3.2: degenerate zero-length subpath paints a filled dot ONLY
            // with round caps AND only when closed (`m h S`) or >=2 coincident
            // vertices (`m l S`), never for a bare unclosed `x y m S`. Also
            // respect dash phase: if dash starts in a gap, paint nothing.
            if gs.line_cap == 1
                && (closed || sp.len() >= 2)
                && dash_starts_on(&norm_dash, gs.dash_phase)
            {
                const DOT_SEGMENTS: usize = 16;
                let circle: Vec<(f32, f32)> = if is_aniso {
                    if let Some((ux, uy)) =
                        subpaths_user.and_then(|u| u.get(idx)).and_then(|v| v.first()).copied()
                    {
                        let r = lw * 0.5;
                        (0..DOT_SEGMENTS)
                            .map(|i| {
                                let a = i as f64 / DOT_SEGMENTS as f64 * std::f64::consts::TAU;
                                let (dx, dy) = transform(ctm, ux + r * a.cos(), uy + r * a.sin());
                                (dx as f32, dy as f32)
                            })
                            .collect()
                    } else {
                        (0..DOT_SEGMENTS)
                            .map(|i| {
                                let a = i as f64 / DOT_SEGMENTS as f64 * std::f64::consts::TAU;
                                (
                                    (fx + dot_radius * a.cos()) as f32,
                                    (fy + dot_radius * a.sin()) as f32,
                                )
                            })
                            .collect()
                    }
                } else {
                    (0..DOT_SEGMENTS)
                        .map(|i| {
                            let a = i as f64 / DOT_SEGMENTS as f64 * std::f64::consts::TAU;
                            ((fx + dot_radius * a.cos()) as f32, (fy + dot_radius * a.sin()) as f32)
                        })
                        .collect()
                };
                prims.push(Prim::Fill { argb, even_odd: false, contours: vec![circle], blend });
            }
            continue;
        }
        if sp.len() >= 2 {
            // Non-uniform / skewed CTM with non-zero line width: expand stroke
            // geometry in user space and transform through the full CTM so
            // horizontal/vertical widths, dashes, and round caps match PDF §8.4.3.
            if is_aniso {
                if let Some(sp_u) = subpaths_user.and_then(|u| u.get(idx)) {
                    let expanded = expand_stroke_to_fill_user_space(
                        sp_u,
                        closed,
                        lw,
                        &norm_dash,
                        gs.dash_phase,
                        gs.line_cap,
                        gs.line_join,
                        miter_clamped,
                        ctm,
                    );
                    if !expanded.is_empty() {
                        let contours: Vec<Vec<(f32, f32)>> = expanded
                            .into_iter()
                            .filter(|c| c.len() >= 3)
                            .map(|c| c.into_iter().map(|(x, y)| (x as f32, y as f32)).collect())
                            .collect();
                        if !contours.is_empty() {
                            prims.push(Prim::Fill { argb, even_odd: false, contours, blend });
                            continue;
                        }
                    }
                }
            }
            let width = if is_hairline { 0.0 } else { ((lw * scale) as f32).max(1e-4) };
            let encoded_miter = encode_stroke_miter(miter_clamped as f32, closed);
            let pts: Vec<(f32, f32)> = sp.iter().map(|&(x, y)| (x as f32, y as f32)).collect();
            // Avoid u16::MAX wire truncation on huge single-subpath vector polylines
            // by splitting open paths into overlapping chunks of <= 65535 vertices.
            const MAX_WIRE_PTS: usize = u16::MAX as usize;
            if !closed && pts.len() > MAX_WIRE_PTS {
                let mut start = 0;
                while start + 1 < pts.len() && prims.len() < MAX_PRIMITIVES {
                    let end = (start + MAX_WIRE_PTS).min(pts.len());
                    prims.push(Prim::Stroke {
                        argb,
                        width,
                        dash: dash.clone(),
                        dash_phase,
                        cap: gs.line_cap,
                        join: gs.line_join,
                        miter: encoded_miter,
                        pts: pts[start..end].to_vec(),
                        blend,
                    });
                    if end == pts.len() {
                        break;
                    }
                    start = end - 1;
                }
            } else {
                prims.push(Prim::Stroke {
                    argb,
                    width,
                    dash: dash.clone(),
                    dash_phase,
                    cap: gs.line_cap,
                    join: gs.line_join,
                    miter: encoded_miter,
                    pts,
                    blend,
                });
            }
        }
    }
}

pub(crate) fn emit_fill(
    prims: &mut Vec<Prim>,
    subpaths: &[Vec<(f64, f64)>],
    argb: u32,
    even_odd: bool,
    alpha_fill: f64,
    blend: BlendMode,
) {
    let argb = apply_alpha_to_argb(argb, alpha_fill);
    // All subpaths of the path form ONE fill region so interior contours (glyph
    // counters / holes) are cut out by the winding rule, instead of being filled
    // in as separate solid polygons.
    let contours: Vec<Vec<(f32, f32)>> = subpaths
        .iter()
        .filter(|sp| sp.len() >= 3)
        .map(|sp| sp.iter().map(|&(x, y)| (x as f32, y as f32)).collect())
        .collect();
    if !contours.is_empty() {
        prims.push(Prim::Fill { argb, even_odd, contours, blend });
    }
}

/// Show `bytes` with no ambient resource dictionary — see [`show_string_in`],
/// which is what the interpreter calls.
///
/// `#[cfg(test)]` because the only remaining callers are test modules (here,
/// `golden_tests.rs` and `tests.rs`). It is kept rather than folded into them so
/// those files, which belong to other owners, did not have to change when
/// §9.6.5's Type 3 resource fallback added the `ambient_resources` parameter.
#[cfg(test)]
pub(crate) fn show_string(
    doc: &Document,
    prims: &mut Vec<Prim>,
    gs: &GraphicsState,
    fonts: &HashMap<Vec<u8>, FontInfo>,
    text_matrix: &Mat,
    bytes: &[u8],
    depth: u32,
) -> f64 {
    show_string_in(doc, prims, gs, fonts, text_matrix, bytes, depth, None)
}

include!("draw_part1.rs");
include!("draw_part2.rs");
include!("draw_part3.rs");
include!("draw_part4.rs");
include!("draw_stroke_expand.rs");
include!("draw_path_ops.rs");
