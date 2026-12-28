//! Per-biome Skybox Dome (horizon gradient, clouds, sun halo, starfield) and
//! grounded soft radial contact shadows for karts, wheels, and items.

use crate::mesh::KartVertex;
use crate::pbr_atlas::AtlasTile;

/// Skybox dome radius in metres (inside the 1500m far clip plane, bypasses fog).
const SKY_RADIUS: f32 = 920.0;
/// Azimuthal segments around the sky dome.
const SKY_SEGS: usize = 16;

/// Emit a per-biome sky dome centered on `cam_pos` (unlit, fog bypassed via `mat.w = -1.0`).
pub fn build_skybox_dome(
    out: &mut Vec<KartVertex>,
    cam_pos: [f32; 3],
    sky_color: [f32; 3],
    underwater: f32,
    ticks: u64,
) {
    let lum = sky_color[0] * 0.299 + sky_color[1] * 0.587 + sky_color[2] * 0.114;
    let is_night = lum < 0.26;
    let is_sunset = sky_color[0] > sky_color[2] + 0.18;

    let base_horizon = if underwater > 0.5 {
        [0.06, 0.36, 0.58]
    } else if is_night {
        [
            (sky_color[0] * 1.9 + 0.06).min(1.0),
            (sky_color[1] * 1.7 + 0.04).min(1.0),
            (sky_color[2] * 1.6 + 0.14).min(1.0),
        ]
    } else if is_sunset {
        [
            (sky_color[0] * 1.08).min(1.0),
            (sky_color[1] * 1.12).min(1.0),
            (sky_color[2] * 1.25).min(1.0),
        ]
    } else {
        [
            (sky_color[0] * 0.65 + 0.35).min(1.0),
            (sky_color[1] * 0.72 + 0.28).min(1.0),
            (sky_color[2] * 0.85 + 0.15).min(1.0),
        ]
    };

    let zenith = if underwater > 0.5 {
        [0.02, 0.18, 0.36]
    } else if is_night {
        [sky_color[0] * 0.35, sky_color[1] * 0.35, (sky_color[2] * 0.55 + 0.04).min(1.0)]
    } else {
        [sky_color[0] * 0.55, sky_color[1] * 0.72, (sky_color[2] * 1.06).min(1.0)]
    };

    let nadir = [base_horizon[0] * 0.45, base_horizon[1] * 0.45, base_horizon[2] * 0.50];

    // 4 elevation rings: below horizon -> horizon -> mid-sky -> high -> zenith cap.
    let rings: [(f32, [f32; 3]); 5] = [
        (-0.22, nadir),
        (0.02, base_horizon),
        (0.26, sky_color),
        (0.58, lerp3(sky_color, zenith, 0.62)),
        (1.00, zenith),
    ];

    let t_drift = ticks as f32 * 0.0004;
    for r_idx in 0..4 {
        let (e0, c0_base) = rings[r_idx];
        let (e1, c1_base) = rings[r_idx + 1];
        let (y0, rad0) = (e0 * SKY_RADIUS, (1.0 - e0 * e0).max(0.0).sqrt() * SKY_RADIUS);
        let (y1, rad1) = (e1 * SKY_RADIUS, (1.0 - e1 * e1).max(0.0).sqrt() * SKY_RADIUS);
        for seg in 0..SKY_SEGS {
            let a0 = std::f32::consts::TAU * (seg as f32 / SKY_SEGS as f32);
            let a1 = std::f32::consts::TAU * ((seg + 1) as f32 / SKY_SEGS as f32);
            let p00 = [cam_pos[0] + a0.cos() * rad0, cam_pos[1] + y0, cam_pos[2] + a0.sin() * rad0];
            let p10 = [cam_pos[0] + a1.cos() * rad0, cam_pos[1] + y0, cam_pos[2] + a1.sin() * rad0];
            let p01 = [cam_pos[0] + a0.cos() * rad1, cam_pos[1] + y1, cam_pos[2] + a0.sin() * rad1];
            let p11 = [cam_pos[0] + a1.cos() * rad1, cam_pos[1] + y1, cam_pos[2] + a1.sin() * rad1];

            // Subtle cloud puff brightening on daytime mid-ring (r_idx == 1 or 2).
            let c00 = sky_accent(c0_base, a0 + t_drift, e0, is_night, is_sunset);
            let c10 = sky_accent(c0_base, a1 + t_drift, e0, is_night, is_sunset);
            let c01 = sky_accent(c1_base, a0 + t_drift, e1, is_night, is_sunset);
            let c11 = sky_accent(c1_base, a1 + t_drift, e1, is_night, is_sunset);

            out.push(KartVertex::sky(p00, c00));
            out.push(KartVertex::sky(p10, c10));
            out.push(KartVertex::sky(p01, c01));
            out.push(KartVertex::sky(p01, c01));
            out.push(KartVertex::sky(p10, c10));
            out.push(KartVertex::sky(p11, c11));
        }
    }

    // Sun halo disc (day/sunset) or twinkling starfield diamonds (night/space tracks).
    if is_night && underwater < 0.5 {
        emit_starfield(out, cam_pos, ticks);
    } else if underwater < 0.5 {
        emit_sun_disc(out, cam_pos, is_sunset);
    }
}

fn sky_accent(base: [f32; 3], az: f32, elev: f32, is_night: bool, is_sunset: bool) -> [f32; 3] {
    if !(0.12..=0.65).contains(&elev) {
        return base;
    }
    let wave = ((az * 3.0).sin() * 0.5 + (az * 5.0 + 1.1).cos() * 0.5).max(0.0);
    if is_night {
        // Subtle purple/cyan cosmic nebula band.
        let neb = wave * 0.16;
        [
            (base[0] + neb * 0.65).min(1.0),
            (base[1] + neb * 0.25).min(1.0),
            (base[2] + neb * 0.95).min(1.0),
        ]
    } else {
        let cloud_col = if is_sunset { [1.0, 0.84, 0.64] } else { [0.98, 0.99, 1.0] };
        lerp3(base, cloud_col, wave * 0.28)
    }
}

fn emit_sun_disc(out: &mut Vec<KartVertex>, cam_pos: [f32; 3], is_sunset: bool) {
    // Matches -SUN_DIR = [-0.35, 1.0, -0.45] normalized.
    let dir = glam::Vec3::new(-0.35, 0.72, -0.45).normalize();
    let center = glam::Vec3::from_array(cam_pos) + dir * (SKY_RADIUS * 0.88);
    let right = dir.cross(glam::Vec3::Y).normalize_or_zero();
    let up = right.cross(dir).normalize_or_zero();
    let r = if is_sunset { 62.0 } else { 46.0 };
    let col = if is_sunset { [1.0, 0.82, 0.42] } else { [1.0, 0.98, 0.86] };
    let a = (center - right * r - up * r).to_array();
    let b = (center + right * r - up * r).to_array();
    let c = (center - right * r + up * r).to_array();
    let d = (center + right * r + up * r).to_array();
    for p in [a, b, c, c, b, d] {
        out.push(KartVertex::sky(p, col));
    }
}

fn emit_starfield(out: &mut Vec<KartVertex>, cam_pos: [f32; 3], ticks: u64) {
    for i in 0..24u32 {
        let az = i as f32 * 2.399_963;
        let el = 0.22 + ((i * 7 + 3) % 13) as f32 * 0.052;
        let dir = glam::Vec3::new(az.cos() * el.cos(), el.sin(), az.sin() * el.cos()).normalize();
        let center = glam::Vec3::from_array(cam_pos) + dir * (SKY_RADIUS * 0.86);
        let right = dir.cross(glam::Vec3::Y).try_normalize().unwrap_or(glam::Vec3::X);
        let up = right.cross(dir).normalize_or_zero();
        let twinkle = 0.65 + 0.35 * (ticks as f32 * 0.05 + i as f32).sin();
        let r = 6.5 * twinkle;
        let col = [0.92 * twinkle, 0.95 * twinkle, 1.0 * twinkle];
        let a = (center - right * r - up * r).to_array();
        let b = (center + right * r - up * r).to_array();
        let c = (center - right * r + up * r).to_array();
        let d = (center + right * r + up * r).to_array();
        for p in [a, b, c, c, b, d] {
            out.push(KartVertex::sky(p, col));
        }
    }
}

fn lerp3(a: [f32; 3], b: [f32; 3], t: f32) -> [f32; 3] {
    [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t]
}

/// Emit a grounded soft radial contact shadow quad right above `surface_y` (alpha pass).
///
/// Scales and fades softly with `altitude` so karts & airborne items always look
/// grounded above the road rather than floating.
#[allow(clippy::too_many_arguments)]
pub fn emit_contact_shadow(
    out: &mut Vec<KartVertex>,
    x: f32,
    surface_y: f32,
    z: f32,
    yaw: f32,
    half_width: f32,
    half_length: f32,
    altitude: f32,
) {
    let alt = altitude.max(0.0);
    let fade = (1.0 / (1.0 + alt * 0.28)).clamp(0.16, 1.0);
    let opacity = 0.58 * fade;
    let expand = 1.0 + (alt * 0.06).min(0.45);
    let hw = half_width * expand;
    let hl = half_length * expand;
    let (fx, fz) = (yaw.sin(), -yaw.cos());
    let (rx, rz) = (-fz, fx);
    let y = surface_y + 0.04;

    let p00 = [x - rx * hw - fx * hl, y, z - rz * hw - fz * hl];
    let p10 = [x + rx * hw - fx * hl, y, z + rz * hw - fz * hl];
    let p01 = [x - rx * hw + fx * hl, y, z - rz * hw + fz * hl];
    let p11 = [x + rx * hw + fx * hl, y, z + rz * hw + fz * hl];

    let uv00 = AtlasTile::SoftSprite.uv(0.0, 0.0);
    let uv10 = AtlasTile::SoftSprite.uv(1.0, 0.0);
    let uv01 = AtlasTile::SoftSprite.uv(0.0, 1.0);
    let uv11 = AtlasTile::SoftSprite.uv(1.0, 1.0);

    out.push(KartVertex::shadow(p00, uv00, opacity));
    out.push(KartVertex::shadow(p10, uv10, opacity));
    out.push(KartVertex::shadow(p01, uv01, opacity));
    out.push(KartVertex::shadow(p01, uv01, opacity));
    out.push(KartVertex::shadow(p10, uv10, opacity));
    out.push(KartVertex::shadow(p11, uv11, opacity));
}

/// Emit soft contact shadows under a kart chassis plus grounded wheel contact patches.
pub fn emit_kart_shadows(
    out: &mut Vec<KartVertex>,
    x: f32,
    surface_y: f32,
    z: f32,
    yaw: f32,
    altitude: f32,
    shrunk: bool,
) {
    let sc = if shrunk { 0.62 } else { 1.0 };
    emit_contact_shadow(out, x, surface_y, z, yaw, 1.45 * sc, 1.95 * sc, altitude);
    if altitude < 0.35 {
        let (fx, fz) = (yaw.sin(), -yaw.cos());
        let (rx, rz) = (-fz, fx);
        for &(lx, lz) in &[(-0.88f32, -0.82f32), (0.88, -0.82), (-0.84, 0.88), (0.84, 0.88)] {
            let wx = x + (rx * lx + fx * lz) * sc;
            let wz = z + (rz * lx + fz * lz) * sc;
            emit_contact_shadow(
                out,
                wx,
                surface_y + 0.005,
                wz,
                yaw,
                0.44 * sc,
                0.48 * sc,
                altitude,
            );
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn skybox_emits_unlit_dome_with_day_sun_and_night_stars() {
        let mut day = Vec::new();
        build_skybox_dome(&mut day, [0.0, 5.0, 0.0], [0.45, 0.68, 0.94], 0.0, 10);
        assert_eq!(day.len() % 3, 0);
        assert!(day.len() >= SKY_SEGS * 4 * 6 + 6);
        assert!(day.iter().all(|v| (v.mat[3] - (-1.0)).abs() < 1e-5));

        let mut night = Vec::new();
        build_skybox_dome(&mut night, [0.0, 5.0, 0.0], [0.04, 0.03, 0.14], 0.0, 10);
        assert!(night.len() > day.len(), "night sky adds starfield quads");
    }

    #[test]
    fn contact_shadow_fades_with_altitude_and_stays_grounded() {
        let mut low = Vec::new();
        let mut high = Vec::new();
        emit_contact_shadow(&mut low, 0.0, 2.0, 0.0, 0.0, 1.4, 1.9, 0.0);
        emit_contact_shadow(&mut high, 0.0, 2.0, 0.0, 0.0, 1.4, 1.9, 6.0);
        assert_eq!(low.len(), 6);
        assert!((low[0].pos[1] - 2.04).abs() < 1e-4);
        assert!(low[0].mat[0] > high[0].mat[0], "higher altitude fades shadow");
        assert!((low[0].mat[3] - (-2.0)).abs() < 1e-5);
    }
}
