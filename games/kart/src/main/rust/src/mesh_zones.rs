//! Static 3D PBR track geometry for the new transformation & trick zones:
//! - `UnderwaterZone`: shimmering wet-stone road overlay + glowing aqua entry/exit water portals
//! - `AntiGravZone`: steep banked emissive cyan/violet energy guardrails + chevron strips
//! - `BouncePad`: glowing octagonal spring launch deck with bright outer ring
//! - `SpeedBumpStrip`: undulating high-contrast rumble humps across the road
//! - `RailGrind`: elevated glowing golden/cyan grind rail supported by sleek pylons

use crate::mesh::{box_at, quad_pbr, KartVertex};
use crate::pbr_atlas::AtlasTile;
use crate::track::Track;

/// Emit static PBR geometry for all transformation & trick zones on `track`.
pub fn build_zones_mesh(out: &mut Vec<KartVertex>, track: &Track) {
    build_underwater_zones(out, track);
    build_anti_grav_zones(out, track);
    build_bounce_pads(out, track);
    build_speed_bumps(out, track);
    build_rail_grinds(out, track);
}

fn build_underwater_zones(out: &mut Vec<KartVertex>, track: &Track) {
    let hw = track.half_width;
    let caustic_mat = [0.22, 0.72, 0.14, 3.0]; // animated caustics (tex_flag == 3.0)
    let portal_mat = [0.18, 0.85, 0.85, 0.0];
    let aqua = [0.26, 0.82, 0.96];
    let portal_col = [0.18, 0.92, 1.00];

    for zone in &track.zones.underwater_zones {
        // Shimmering wet caustic cobblestone road surface overlay.
        let step = 8.0f32;
        let mut s = zone.start_s;
        while s < zone.end_s {
            let s1 = (s + step).min(zone.end_s);
            let p0 = track.point_at(s);
            let p1 = track.point_at(s1);
            quad_pbr(
                out,
                [p0.x - p0.nx * hw, p0.y + 0.03, p0.z - p0.nz * hw],
                [p0.x + p0.nx * hw, p0.y + 0.03, p0.z + p0.nz * hw],
                [p1.x - p1.nx * hw, p1.y + 0.03, p1.z - p1.nz * hw],
                [p1.x + p1.nx * hw, p1.y + 0.03, p1.z + p1.nz * hw],
                aqua,
                AtlasTile::UnderwaterCaustic,
                caustic_mat,
            );
            s = s1;
        }
        // Entry and exit glowing water curtain arches.
        for edge_s in [zone.start_s, zone.end_s] {
            let p = track.point_at(edge_s);
            let span = hw + 1.0;
            for side in [-1.0f32, 1.0] {
                box_at(
                    out,
                    [p.x + p.nx * side * span, p.y, p.z + p.nz * side * span],
                    [0.75, 5.2, 0.75],
                    portal_col,
                );
            }
            quad_pbr(
                out,
                [p.x - p.nx * span, p.y + 4.4, p.z - p.nz * span],
                [p.x + p.nx * span, p.y + 4.4, p.z + p.nz * span],
                [p.x - p.nx * span, p.y + 5.2, p.z - p.nz * span],
                [p.x + p.nx * span, p.y + 5.2, p.z + p.nz * span],
                portal_col,
                AtlasTile::UnderwaterCaustic,
                portal_mat,
            );
        }
    }
}

fn build_anti_grav_zones(out: &mut Vec<KartVertex>, track: &Track) {
    let rail_lat = track.half_width + 0.9;
    let neon_mat = [0.16, 0.85, 1.10, 1.0];
    let cyan = [0.12, 0.92, 1.00];
    let magenta = [0.96, 0.24, 0.88];

    for zone in &track.zones.anti_grav_zones {
        let step = 6.0f32;
        let mut s = zone.start_s;
        let mut idx = 0usize;
        while s < zone.end_s {
            let s1 = (s + step).min(zone.end_s);
            let p0 = track.point_at(s);
            let p1 = track.point_at(s1);
            let rail_col = if idx % 2 == 0 { cyan } else { magenta };
            for side in [-1.0f32, 1.0] {
                let b0 =
                    [p0.x + p0.nx * side * rail_lat, p0.y + 0.35, p0.z + p0.nz * side * rail_lat];
                let b1 =
                    [p1.x + p1.nx * side * rail_lat, p1.y + 0.35, p1.z + p1.nz * side * rail_lat];
                let t0 = [b0[0], p0.y + 1.35, b0[2]];
                let t1 = [b1[0], p1.y + 1.35, b1[2]];
                quad_pbr(out, b0, b1, t0, t1, rail_col, AtlasTile::NeonGrid, neon_mat);
            }
            s = s1;
            idx += 1;
        }
    }
}

fn build_bounce_pads(out: &mut Vec<KartVertex>, track: &Track) {
    let pad_mat = [0.18, 0.80, 0.95, 1.0];
    let rim_col = [1.00, 0.86, 0.14];
    let core_col = [0.16, 0.96, 0.72];

    for pad in &track.zones.bounce_pads {
        let p = track.point_at(pad.s);
        let cx = p.x + p.nx * pad.lateral;
        let cz = p.z + p.nz * pad.lateral;
        let r = pad.radius * 0.82;
        let ri = r * 0.62;
        let y_rim = p.y + 0.16;
        let y_core = p.y + 0.24;
        // Outer golden spring ring & glowing teal center quad.
        quad_pbr(
            out,
            [cx - p.nx * r - p.tx * r, y_rim, cz - p.nz * r - p.tz * r],
            [cx + p.nx * r - p.tx * r, y_rim, cz + p.nz * r - p.tz * r],
            [cx - p.nx * r + p.tx * r, y_rim, cz - p.nz * r + p.tz * r],
            [cx + p.nx * r + p.tx * r, y_rim, cz + p.nz * r + p.tz * r],
            rim_col,
            AtlasTile::NeonGrid,
            pad_mat,
        );
        quad_pbr(
            out,
            [cx - p.nx * ri - p.tx * ri, y_core, cz - p.nz * ri - p.tz * ri],
            [cx + p.nx * ri - p.tx * ri, y_core, cz + p.nz * ri - p.tz * ri],
            [cx - p.nx * ri + p.tx * ri, y_core, cz - p.nz * ri + p.tz * ri],
            [cx + p.nx * ri + p.tx * ri, y_core, cz + p.nz * ri + p.tz * ri],
            core_col,
            AtlasTile::BoostChevron,
            [0.18, 0.85, 1.15, 2.0],
        );
    }
}

fn build_speed_bumps(out: &mut Vec<KartVertex>, track: &Track) {
    let hw = track.half_width * 0.88;
    let bump_mat = [0.38, 0.45, 0.35, 1.0];

    for strip in &track.zones.speed_bumps {
        let count = strip.count.max(1);
        let span = (strip.end_s - strip.start_s).max(1.0);
        let seg = span / count as f32;
        for k in 0..count {
            let s_mid = strip.start_s + (k as f32 + 0.5) * seg;
            let sa = (s_mid - seg * 0.34).max(strip.start_s);
            let sb = (s_mid + seg * 0.34).min(strip.end_s);
            let pa = track.point_at(sa);
            let pm = track.point_at(s_mid);
            let pb = track.point_at(sb);
            let col = if k % 2 == 0 { [1.0, 0.72, 0.14] } else { [0.98, 0.94, 0.30] };
            let crest = 0.42;
            quad_pbr(
                out,
                [pa.x - pa.nx * hw, pa.y + 0.04, pa.z - pa.nz * hw],
                [pa.x + pa.nx * hw, pa.y + 0.04, pa.z + pa.nz * hw],
                [pm.x - pm.nx * hw, pm.y + crest, pm.z - pm.nz * hw],
                [pm.x + pm.nx * hw, pm.y + crest, pm.z + pm.nz * hw],
                col,
                AtlasTile::Kerb,
                bump_mat,
            );
            quad_pbr(
                out,
                [pm.x - pm.nx * hw, pm.y + crest, pm.z - pm.nz * hw],
                [pm.x + pm.nx * hw, pm.y + crest, pm.z + pm.nz * hw],
                [pb.x - pb.nx * hw, pb.y + 0.04, pb.z - pb.nz * hw],
                [pb.x + pb.nx * hw, pb.y + 0.04, pb.z + pb.nz * hw],
                col,
                AtlasTile::Kerb,
                bump_mat,
            );
        }
    }
}

fn build_rail_grinds(out: &mut Vec<KartVertex>, track: &Track) {
    let rail_mat = [0.15, 0.90, 1.15, 1.0];
    let rail_col = [1.00, 0.86, 0.22];
    let pylon_col = [0.22, 0.26, 0.34];
    let half_r = 0.32;

    for rail in &track.zones.rail_grinds {
        let step = 6.0f32;
        let mut s = rail.start_s;
        let mut seg_i = 0usize;
        while s < rail.end_s {
            let s1 = (s + step).min(rail.end_s);
            let p0 = track.point_at(s);
            let p1 = track.point_at(s1);
            let x0 = p0.x + p0.nx * rail.lateral;
            let z0 = p0.z + p0.nz * rail.lateral;
            let x1 = p1.x + p1.nx * rail.lateral;
            let z1 = p1.z + p1.nz * rail.lateral;
            let y0 = p0.y + rail.height;
            let y1 = p1.y + rail.height;
            let col = if seg_i % 2 == 0 { rail_col } else { [0.20, 0.94, 1.00] };
            // Top glowing beam surface.
            quad_pbr(
                out,
                [x0 - p0.nx * half_r, y0, z0 - p0.nz * half_r],
                [x0 + p0.nx * half_r, y0, z0 + p0.nz * half_r],
                [x1 - p1.nx * half_r, y1, z1 - p1.nz * half_r],
                [x1 + p1.nx * half_r, y1, z1 + p1.nz * half_r],
                col,
                AtlasTile::SteelGrating,
                rail_mat,
            );
            // Support pylon every 3rd segment (and at start/end).
            if seg_i % 3 == 0 || s1 >= rail.end_s {
                box_at(out, [x0, p0.y, z0], [0.35, rail.height, 0.35], pylon_col);
            }
            s = s1;
            seg_i += 1;
        }
    }
}
