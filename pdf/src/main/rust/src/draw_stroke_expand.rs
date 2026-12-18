/// Full user-space PDF §8.4.3 stroke-to-fill outline expansion.
///
/// Used in three places that cannot rely on a scalar-scaled `Prim::Stroke`:
/// 1. Anisotropic or skewed CTMs (where horizontal and vertical stroke widths
///    and dashes scale differently, and round caps become ellipses);
/// 2. Pattern strokes (`paint_pattern_stroke`), which clip the pattern to the
///    true stroked outline (dashes, caps, joins, miter limit, closed joins);
/// 3. Tiling pattern cells containing dashed/styled strokes before BBox clipping.
///
/// All emitted contours are oriented counter-clockwise (positive shoelace area)
/// so overlapping segment/join/cap polygons union cleanly under the nonzero
/// winding rule without double-darkening translucent strokes.

const MAX_EXPANDED_STROKE_CONTOURS: usize = 16_384;

/// True when `ctm` is non-uniformly scaled or skewed (off-orthogonal axes).
pub(crate) fn ctm_is_anisotropic(ctm: &Mat) -> bool {
    let sx = ctm[0].hypot(ctm[1]);
    let sy = ctm[2].hypot(ctm[3]);
    if !sx.is_finite() || !sy.is_finite() || sx <= 1e-9 || sy <= 1e-9 {
        return false;
    }
    let max_s = sx.max(sy);
    if (sx - sy).abs() > 1e-3 * max_s {
        return true;
    }
    let dot = (ctm[0] * ctm[2] + ctm[1] * ctm[3]).abs();
    dot > 1e-3 * sx * sy
}

/// Normalize a PDF dash pattern: odd-length arrays are doubled per §8.4.3.6;
/// empty or all-zero patterns become solid (empty).
pub(crate) fn normalized_dash_pattern(raw: &[f64]) -> Vec<f64> {
    if raw.is_empty() || raw.iter().any(|&v| !v.is_finite() || v < 0.0) {
        return Vec::new();
    }
    let mut d: Vec<f64> = raw.to_vec();
    if d.len() % 2 == 1 {
        let cl = d.clone();
        d.extend(cl);
    }
    let sum: f64 = d.iter().sum();
    if d.len() >= 2 && sum > 1e-9 && sum.is_finite() {
        d
    } else {
        Vec::new()
    }
}

/// Whether dash phase `phase` starts on an "on" (ink) segment of `dash` (already
/// even-length and positive-sum). Solid (empty `dash`) is always on.
pub(crate) fn dash_starts_on(dash: &[f64], phase: f64) -> bool {
    if dash.len() < 2 {
        return true;
    }
    let period: f64 = dash.iter().sum();
    if !(period > 1e-9 && period.is_finite()) {
        return true;
    }
    let mut p = if phase.is_finite() { phase.rem_euclid(period) } else { 0.0 };
    for (i, &seg) in dash.iter().enumerate() {
        if p < seg || (p == 0.0 && seg == 0.0) {
            return i % 2 == 0;
        }
        p -= seg;
    }
    true
}

fn orient_ccw_f64(mut poly: Vec<(f64, f64)>) -> Vec<(f64, f64)> {
    if shoelace_area(&poly) < 0.0 {
        poly.reverse();
    }
    poly
}

fn circle_contour(cx: f64, cy: f64, r: f64, segs: usize) -> Vec<(f64, f64)> {
    (0..segs)
        .map(|i| {
            let a = i as f64 / segs as f64 * std::f64::consts::TAU;
            (cx + r * a.cos(), cy + r * a.sin())
        })
        .collect()
}

/// Split a polyline into dashed runs in user space. Returns `(runs, is_closed_solid)`.
fn split_into_dash_runs(
    pts: &[(f64, f64)],
    closed: bool,
    dash: &[f64],
    phase: f64,
) -> (Vec<Vec<(f64, f64)>>, bool) {
    if dash.len() < 2 {
        return (vec![pts.to_vec()], closed);
    }
    let period: f64 = dash.iter().sum();
    if !(period > 1e-9 && period.is_finite()) {
        return (vec![pts.to_vec()], closed);
    }
    let mut rem_phase = if phase.is_finite() { phase.rem_euclid(period) } else { 0.0 };
    let mut idx = 0usize;
    while idx < dash.len() && rem_phase >= dash[idx] && dash[idx] > 0.0 {
        rem_phase -= dash[idx];
        idx = (idx + 1) % dash.len();
    }
    let mut on = idx % 2 == 0;
    let mut left = (dash[idx] - rem_phase).max(0.0);

    let mut runs: Vec<Vec<(f64, f64)>> = Vec::new();
    let mut cur: Vec<(f64, f64)> = if on { vec![pts[0]] } else { Vec::new() };
    let mut steps = 0usize;
    const MAX_DASH_STEPS: usize = 32_768;

    for seg in pts.windows(2) {
        let (x0, y0) = seg[0];
        let (x1, y1) = seg[1];
        let dx = x1 - x0;
        let dy = y1 - y0;
        let seg_len = dx.hypot(dy);
        if seg_len < 1e-9 {
            continue;
        }
        let mut pos = 0.0;
        while pos < seg_len - 1e-9 && steps < MAX_DASH_STEPS {
            steps += 1;
            let remain = seg_len - pos;
            if left <= 1e-9 {
                if on && !cur.is_empty() {
                    runs.push(std::mem::take(&mut cur));
                }
                idx = (idx + 1) % dash.len();
                on = idx % 2 == 0;
                left = dash[idx];
                if on {
                    let t = pos / seg_len;
                    cur.push((x0 + dx * t, y0 + dy * t));
                }
                continue;
            }
            let take = remain.min(left);
            pos += take;
            left -= take;
            let t = (pos / seg_len).min(1.0);
            let pt = (x0 + dx * t, y0 + dy * t);
            if on {
                if cur.is_empty() {
                    let t0 = ((pos - take) / seg_len).max(0.0);
                    cur.push((x0 + dx * t0, y0 + dy * t0));
                }
                cur.push(pt);
            }
            if left <= 1e-9 {
                if on && !cur.is_empty() {
                    runs.push(std::mem::take(&mut cur));
                }
                idx = (idx + 1) % dash.len();
                on = idx % 2 == 0;
                left = dash[idx];
                if on && pos < seg_len - 1e-9 {
                    cur.push(pt);
                }
            }
        }
        if steps >= MAX_DASH_STEPS {
            break;
        }
    }
    if on && !cur.is_empty() {
        runs.push(cur);
    }
    (runs, false)
}

fn push_join_contour(
    out: &mut Vec<Vec<(f64, f64)>>,
    vx: f64,
    vy: f64,
    t0: (f64, f64),
    t1: (f64, f64),
    hw: f64,
    join: u8,
    miter_limit: f64,
) {
    // Left normals of incoming (t0) and outgoing (t1) unit tangents.
    let cross = t0.0 * t1.1 - t0.1 * t1.0;
    let dot = (t0.0 * t1.0 + t0.1 * t1.1).clamp(-1.0, 1.0);
    if cross.abs() < 1e-6 && dot > 0.0 {
        return; // Collinear forward continuation
    }
    if join == 1 {
        // Round join: disk centered at vertex.
        out.push(orient_ccw_f64(circle_contour(vx, vy, hw, 16)));
        return;
    }
    // Outer side: for left turn (cross > 0), outer normal is RIGHT (-n_left);
    // for right turn (cross < 0), outer normal is LEFT (+n_left).
    let sign = if cross > 0.0 { -1.0 } else { 1.0 };
    let n0 = (-t0.1 * sign * hw, t0.0 * sign * hw);
    let n1 = (-t1.1 * sign * hw, t1.0 * sign * hw);
    let p0 = (vx + n0.0, vy + n0.1);
    let p1 = (vx + n1.0, vy + n1.1);
    if join == 0 {
        // Miter join (§8.4.3.5): miter_len / line_width = 1 / sin(theta / 2),
        // where cos(theta) = -dot (angle between reversed incoming and outgoing).
        // Equivalently sin(theta / 2) = sqrt((1 + dot) / 2).
        let sin_half = ((1.0 + dot) * 0.5).max(0.0).sqrt();
        if sin_half > 1e-6 && (1.0 / sin_half) <= miter_limit.max(1.0) {
            // Intersect p0 + s * t0 with p1 + u * t1.
            let denom = t0.0 * t1.1 - t0.1 * t1.0;
            if denom.abs() > 1e-9 {
                let rx = p1.0 - p0.0;
                let ry = p1.1 - p0.1;
                let s = (rx * t1.1 - ry * t1.0) / denom;
                let mx = p0.0 + s * t0.0;
                let my = p0.1 + s * t0.1;
                if mx.is_finite() && my.is_finite() {
                    out.push(orient_ccw_f64(vec![(vx, vy), p0, (mx, my), p1]));
                    return;
                }
            }
        }
    }
    // Bevel join (join == 2 or miter fallback).
    out.push(orient_ccw_f64(vec![(vx, vy), p0, p1]));
}

fn push_cap_contour(
    out: &mut Vec<Vec<(f64, f64)>>,
    px: f64,
    py: f64,
    dir: (f64, f64), // unit outward tangent away from segment
    hw: f64,
    cap: u8,
) {
    match cap {
        1 => {
            // Round cap: semicircle/disk at endpoint.
            out.push(orient_ccw_f64(circle_contour(px, py, hw, 16)));
        }
        2 => {
            // Projecting square cap: extend by hw along outward dir.
            let nx = -dir.1 * hw;
            let ny = dir.0 * hw;
            let ex = dir.0 * hw;
            let ey = dir.1 * hw;
            out.push(orient_ccw_f64(vec![
                (px + nx, py + ny),
                (px + ex + nx, py + ey + ny),
                (px + ex - nx, py + ey - ny),
                (px - nx, py - ny),
            ]));
        }
        _ => {} // Butt cap: flush at endpoint.
    }
}

/// Expand one user-space subpath into CCW filled contours in user space, then
/// transform every vertex by `ctm` into device space.
#[allow(clippy::too_many_arguments)]
pub(crate) fn expand_stroke_to_fill_user_space(
    pts_user: &[(f64, f64)],
    closed: bool,
    line_width: f64,
    dash: &[f64],
    dash_phase: f64,
    cap: u8,
    join: u8,
    miter_limit: f64,
    ctm: &Mat,
) -> Vec<Vec<(f64, f64)>> {
    if pts_user.is_empty() || !line_width.is_finite() {
        return Vec::new();
    }
    let hw = line_width.abs() * 0.5;
    if hw <= 1e-9 {
        return Vec::new();
    }
    let norm_dash = normalized_dash_pattern(dash);
    let mut work_pts = pts_user.to_vec();
    if closed && work_pts.len() >= 2 {
        let first = work_pts[0];
        let last = *work_pts.last().unwrap();
        if (last.0 - first.0).abs() > 1e-9 || (last.1 - first.1).abs() > 1e-9 {
            work_pts.push(first);
        }
    }

    // Degenerate zero-length check.
    let (fx, fy) = work_pts[0];
    if work_pts.iter().all(|&(x, y)| (x - fx).abs() < 1e-9 && (y - fy).abs() < 1e-9) {
        if cap == 1 && (closed || work_pts.len() >= 2) && dash_starts_on(&norm_dash, dash_phase) {
            let circle = circle_contour(fx, fy, hw, 20);
            return vec![orient_ccw_f64(
                circle.into_iter().map(|(x, y)| transform(ctm, x, y)).collect(),
            )];
        }
        return Vec::new();
    }

    let (runs, solid_closed) = split_into_dash_runs(&work_pts, closed, &norm_dash, dash_phase);
    let mut user_contours: Vec<Vec<(f64, f64)>> = Vec::new();
    let miter = miter_limit.max(1.0);

    for run in runs {
        if user_contours.len() >= MAX_EXPANDED_STROKE_CONTOURS {
            break;
        }
        if run.len() == 1 {
            if cap == 1 {
                user_contours.push(orient_ccw_f64(circle_contour(run[0].0, run[0].1, hw, 16)));
            }
            continue;
        }
        // Build list of non-zero segments with unit tangents.
        let mut segs: Vec<((f64, f64), (f64, f64), (f64, f64))> = Vec::new();
        for w in run.windows(2) {
            let dx = w[1].0 - w[0].0;
            let dy = w[1].1 - w[0].1;
            let len = dx.hypot(dy);
            if len > 1e-9 {
                segs.push((w[0], w[1], (dx / len, dy / len)));
            }
        }
        if segs.is_empty() {
            if cap == 1 {
                user_contours.push(orient_ccw_f64(circle_contour(run[0].0, run[0].1, hw, 16)));
            }
            continue;
        }
        for &(p0, p1, t) in &segs {
            if user_contours.len() >= MAX_EXPANDED_STROKE_CONTOURS {
                break;
            }
            let nx = -t.1 * hw;
            let ny = t.0 * hw;
            user_contours.push(orient_ccw_f64(vec![
                (p0.0 + nx, p0.1 + ny),
                (p1.0 + nx, p1.1 + ny),
                (p1.0 - nx, p1.1 - ny),
                (p0.0 - nx, p0.1 - ny),
            ]));
        }
        // Interior joins.
        for i in 0..segs.len().saturating_sub(1) {
            if user_contours.len() >= MAX_EXPANDED_STROKE_CONTOURS {
                break;
            }
            let v = segs[i].1;
            push_join_contour(&mut user_contours, v.0, v.1, segs[i].2, segs[i + 1].2, hw, join, miter);
        }
        // Start/end: join if solid closed loop, caps otherwise.
        if solid_closed && segs.len() >= 2 {
            let last = segs[segs.len() - 1];
            let first = segs[0];
            push_join_contour(
                &mut user_contours,
                first.0.0,
                first.0.1,
                last.2,
                first.2,
                hw,
                join,
                miter,
            );
        } else {
            let first = segs[0];
            let last = segs[segs.len() - 1];
            push_cap_contour(&mut user_contours, first.0.0, first.0.1, (-first.2.0, -first.2.1), hw, cap);
            push_cap_contour(&mut user_contours, last.1.0, last.1.1, last.2, hw, cap);
        }
    }

    user_contours
        .into_iter()
        .map(|c| {
            let dev_c: Vec<(f64, f64)> = c.into_iter().map(|(x, y)| transform(ctm, x, y)).collect();
            orient_ccw_f64(dev_c)
        })
        .collect()
}
