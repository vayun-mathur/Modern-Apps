//! Batch satellite propagation, sky-arc track sampling, and 7-day visible-pass
//! prediction over `Sgp4Model`.

use std::f64::consts::PI;

use crate::satellites::{SatElements, Sgp4Model, ELEMENT_STRIDE};
use crate::satellites_topo::MIN_PER_DAY;

pub const PROPAGATE_STRIDE: usize = 10;
pub const TRACK_STRIDE: usize = 5;
pub const PASS_STRIDE: usize = 5;

/// Batch propagate `N` satellites at Julian Date `jd`. Returns `10 * N` doubles:
/// `[az, alt, ra, dec, slant_range_km, altitude_km, speed_km_s, sunlit, visible, est_mag, ...]`.
pub fn batch_propagate_satellites(
    elements: &[f64],
    jd: f64,
    lat_rad: f64,
    lon_rad: f64,
    alt_km: f64,
) -> Vec<f64> {
    let n = elements.len() / ELEMENT_STRIDE;
    let mut out = Vec::with_capacity(n * PROPAGATE_STRIDE);
    for i in 0..n {
        let slice = &elements[i * ELEMENT_STRIDE..(i + 1) * ELEMENT_STRIDE];
        if let Some(el) = SatElements::from_slice(slice) {
            let model = Sgp4Model::new(el);
            if let Some(st) = model.topocentric_at(jd, lat_rad, lon_rad, alt_km) {
                out.extend_from_slice(&[
                    st.az_rad,
                    st.alt_rad,
                    st.ra_rad,
                    st.dec_rad,
                    st.slant_range_km,
                    st.altitude_km,
                    st.speed_km_s,
                    if st.sunlit { 1.0 } else { 0.0 },
                    if st.visible { 1.0 } else { 0.0 },
                    st.est_mag,
                ]);
                continue;
            }
        }
        out.extend_from_slice(&[f64::NAN; PROPAGATE_STRIDE]);
    }
    out
}

/// Sample one satellite's sky arc from `center_jd - before_min` to `center_jd + after_min`.
/// Returns `5 * (steps + 1)` doubles: `[jd, az_rad, alt_rad, ra_rad, dec_rad, ...]`.
#[allow(clippy::too_many_arguments)]
pub fn satellite_track(
    element: &[f64],
    center_jd: f64,
    lat_rad: f64,
    lon_rad: f64,
    alt_km: f64,
    before_min: f64,
    after_min: f64,
    steps: usize,
) -> Vec<f64> {
    let el = match SatElements::from_slice(element) {
        Some(e) => e,
        None => return Vec::new(),
    };
    let model = Sgp4Model::new(el);
    let steps = steps.clamp(2, 240);
    let start_jd = center_jd - before_min / MIN_PER_DAY;
    let span_days = (before_min + after_min) / MIN_PER_DAY;
    let mut out = Vec::with_capacity((steps + 1) * TRACK_STRIDE);
    for i in 0..=steps {
        let jd = start_jd + span_days * (i as f64 / steps as f64);
        if let Some(st) = model.topocentric_at(jd, lat_rad, lon_rad, alt_km) {
            out.extend_from_slice(&[jd, st.az_rad, st.alt_rad, st.ra_rad, st.dec_rad]);
        }
    }
    out
}

/// Scan forward up to `max_days` to find upcoming passes above `min_el_deg`.
/// Returns `5 * K` doubles: `[rise_jd, max_el_jd, max_el_deg, set_jd, is_sunlit_visible, ...]`.
#[allow(clippy::too_many_arguments)]
pub fn next_satellite_passes(
    element: &[f64],
    start_jd: f64,
    lat_rad: f64,
    lon_rad: f64,
    alt_km: f64,
    max_days: f64,
    min_el_deg: f64,
    max_passes: usize,
) -> Vec<f64> {
    let el = match SatElements::from_slice(element) {
        Some(e) => e,
        None => return Vec::new(),
    };
    let model = Sgp4Model::new(el);
    if model.is_geostationary() || max_passes == 0 || max_days <= 0.0 {
        return Vec::new();
    }

    let min_el_rad = min_el_deg.to_radians();
    let step_min = if model.period_min() < 225.0 { 1.0 } else { 5.0 };
    let total_steps = ((max_days * MIN_PER_DAY) / step_min).ceil() as usize;
    let step_days = step_min / MIN_PER_DAY;

    let alt_at = |jd: f64| -> f64 {
        model.topocentric_at(jd, lat_rad, lon_rad, alt_km).map(|s| s.alt_rad).unwrap_or(-PI)
    };

    let mut passes: Vec<[f64; PASS_STRIDE]> = Vec::new();
    let mut visible_count = 0usize;
    let mut prev_jd = start_jd;
    let start_alt = alt_at(prev_jd);
    let mut in_pass = start_alt >= min_el_rad;
    let mut pass_rise_jd = prev_jd;
    let mut best_jd = prev_jd;
    let mut best_alt = start_alt;

    for i in 1..=total_steps {
        let jd = start_jd + i as f64 * step_days;
        let alt = alt_at(jd);
        if !in_pass && alt >= min_el_rad {
            pass_rise_jd = bisect_crossing(&alt_at, prev_jd, jd, min_el_rad);
            best_jd = jd;
            best_alt = alt;
            in_pass = true;
        } else if in_pass {
            if alt > best_alt {
                best_alt = alt;
                best_jd = jd;
            }
            if alt < min_el_rad {
                let pass_set_jd = bisect_crossing(&alt_at, prev_jd, jd, min_el_rad);
                let lo = (best_jd - step_days).max(pass_rise_jd);
                let hi = (best_jd + step_days).min(pass_set_jd);
                let (peak_jd, peak_alt) = golden_max(&alt_at, lo, hi);
                let is_vis = pass_is_sunlit_visible(
                    &model,
                    pass_rise_jd,
                    peak_jd,
                    pass_set_jd,
                    lat_rad,
                    lon_rad,
                    alt_km,
                );
                if is_vis {
                    visible_count += 1;
                }
                passes.push([
                    pass_rise_jd,
                    peak_jd,
                    peak_alt.to_degrees(),
                    pass_set_jd,
                    if is_vis { 1.0 } else { 0.0 },
                ]);
                in_pass = false;
                if passes.len() >= max_passes && visible_count >= max_passes.min(3) {
                    break;
                }
            }
        }
        prev_jd = jd;
    }

    let selected = select_passes(&passes, max_passes);
    let mut out = Vec::with_capacity(selected.len() * PASS_STRIDE);
    for p in selected {
        out.extend_from_slice(&p);
    }
    out
}

fn select_passes(passes: &[[f64; PASS_STRIDE]], max_passes: usize) -> Vec<[f64; PASS_STRIDE]> {
    if passes.len() <= max_passes {
        return passes.to_vec();
    }
    let mut chosen_idx = Vec::with_capacity(max_passes);
    let vis_slots = max_passes / 2 + 1;
    for (idx, p) in passes.iter().enumerate() {
        if p[4] >= 0.5 && chosen_idx.len() < vis_slots {
            chosen_idx.push(idx);
        }
    }
    for idx in 0..passes.len() {
        if chosen_idx.len() >= max_passes {
            break;
        }
        if !chosen_idx.contains(&idx) {
            chosen_idx.push(idx);
        }
    }
    chosen_idx.sort_unstable();
    chosen_idx.into_iter().map(|i| passes[i]).collect()
}

fn bisect_crossing(alt_at: &impl Fn(f64) -> f64, mut a: f64, mut b: f64, target: f64) -> f64 {
    let fa = alt_at(a) - target;
    for _ in 0..16 {
        let mid = 0.5 * (a + b);
        let fm = alt_at(mid) - target;
        if (fa < 0.0 && fm < 0.0) || (fa >= 0.0 && fm >= 0.0) {
            a = mid;
        } else {
            b = mid;
        }
    }
    0.5 * (a + b)
}

fn golden_max(alt_at: &impl Fn(f64) -> f64, mut a: f64, mut b: f64) -> (f64, f64) {
    let inv_phi = 0.6180339887498949;
    let mut c = b - inv_phi * (b - a);
    let mut d = a + inv_phi * (b - a);
    let mut fc = alt_at(c);
    let mut fd = alt_at(d);
    for _ in 0..18 {
        if fc < fd {
            a = c;
            c = d;
            fc = fd;
            d = a + inv_phi * (b - a);
            fd = alt_at(d);
        } else {
            b = d;
            d = c;
            fd = fc;
            c = b - inv_phi * (b - a);
            fc = alt_at(c);
        }
    }
    let best_jd = 0.5 * (a + b);
    (best_jd, alt_at(best_jd))
}

fn pass_is_sunlit_visible(
    model: &Sgp4Model,
    rise_jd: f64,
    peak_jd: f64,
    set_jd: f64,
    lat_rad: f64,
    lon_rad: f64,
    alt_km: f64,
) -> bool {
    let samples = [rise_jd, 0.5 * (rise_jd + peak_jd), peak_jd, 0.5 * (peak_jd + set_jd), set_jd];
    samples.iter().any(|&jd| {
        model.topocentric_at(jd, lat_rad, lon_rad, alt_km).map(|s| s.visible).unwrap_or(false)
    })
}
