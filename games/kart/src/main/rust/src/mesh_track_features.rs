//! Static 3D track feature geometry: Jump Ramps, Glider Pads, Mag-Track glowing
//! energy rails, Prism Rainbow tiles, and Battle Arena colosseum decks.

use crate::mesh::{box_at, darken, quad, KartVertex};
use crate::track::Track;

/// Iridescent rainbow road color for segment `i` on Prism Rainbow.
pub fn rainbow_road_color(i: usize) -> [f32; 3] {
    let t = (i as f32) * 0.35;
    [0.52 + 0.44 * t.sin(), 0.52 + 0.44 * (t + 2.094).sin(), 0.52 + 0.44 * (t + 4.188).sin()]
}

/// Emit elevated Jump Trick Ramps (orange) and Glider Launch Pads (bright cyan).
pub fn build_ramps_mesh(out: &mut Vec<KartVertex>, track: &Track) {
    for ramp in &track.ramps {
        let s0 = track.advance(ramp.track_s, -ramp.length * 0.5);
        let s1 = track.advance(ramp.track_s, ramp.length * 0.5);
        let p0 = track.point_at(s0);
        let p1 = track.point_at(s1);
        let hw = ramp.width * 0.5;
        let l0 = ramp.lane - hw;
        let l1 = ramp.lane + hw;
        let top_col = if ramp.is_glider { [0.12, 0.86, 1.00] } else { [1.00, 0.64, 0.10] };
        let trim_col = if ramp.is_glider { [0.96, 0.98, 1.00] } else { [1.00, 0.92, 0.24] };
        let a = [p0.x + p0.nx * l0, p0.y + 0.06, p0.z + p0.nz * l0];
        let b = [p0.x + p0.nx * l1, p0.y + 0.06, p0.z + p0.nz * l1];
        let c = [p1.x + p1.nx * l0, p1.y + ramp.height, p1.z + p1.nz * l0];
        let d = [p1.x + p1.nx * l1, p1.y + ramp.height, p1.z + p1.nz * l1];
        let c_bot = [p1.x + p1.nx * l0, p1.y, p1.z + p1.nz * l0];
        let d_bot = [p1.x + p1.nx * l1, p1.y, p1.z + p1.nz * l1];
        let ramp_tile = if ramp.is_glider {
            crate::pbr_atlas::AtlasTile::BoostChevron
        } else {
            crate::pbr_atlas::AtlasTile::SteelGrating
        };
        let ramp_mat =
            if ramp.is_glider { [0.18, 0.82, 0.85, 2.0] } else { [0.30, 0.65, 0.45, 1.0] };
        crate::mesh::quad_pbr(out, a, b, c, d, top_col, ramp_tile, ramp_mat);
        quad(out, c_bot, d_bot, c, d, darken(top_col, 0.65));
        // Bright launch lip stripe.
        let s_lip = track.advance(s1, -1.6);
        let pl = track.point_at(s_lip);
        let y_lip = pl.y + ramp.height * 0.82;
        crate::mesh::quad_mat(
            out,
            [pl.x + pl.nx * l0, y_lip + 0.05, pl.z + pl.nz * l0],
            [pl.x + pl.nx * l1, y_lip + 0.05, pl.z + pl.nz * l1],
            [c[0], c[1] + 0.05, c[2]],
            [d[0], d[1] + 0.05, d[2]],
            trim_col,
            [0.20, 0.75, 0.90, 0.0],
        );
    }
}

/// Emit glowing cyan anti-gravity energy rails flanking every [`crate::track::MagZone`].
pub fn build_mag_zones_mesh(out: &mut Vec<KartVertex>, track: &Track) {
    let glow = [0.14, 0.82, 1.00];
    let rail_lat = track.half_width + 0.8;
    for zone in &track.mag_zones {
        let step = 4.0f32;
        let mut s = zone.start_s;
        while s < zone.end_s {
            let s_next = (s + step).min(zone.end_s);
            let p0 = track.point_at(s);
            let p1 = track.point_at(s_next);
            for side in [-1.0f32, 1.0] {
                let b0 =
                    [p0.x + p0.nx * side * rail_lat, p0.y + 0.25, p0.z + p0.nz * side * rail_lat];
                let b1 =
                    [p1.x + p1.nx * side * rail_lat, p1.y + 0.25, p1.z + p1.nz * side * rail_lat];
                let t0 = [b0[0], p0.y + 0.85, b0[2]];
                let t1 = [b1[0], p1.y + 0.85, b1[2]];
                crate::mesh::quad_mat(out, b0, b1, t0, t1, glow, [0.18, 0.80, 1.05, 0.0]);
            }
            s = s_next;
        }
    }
}

/// Build an open circular 3D Battle Arena deck, outer walls, center monument, and pads.
pub fn build_arena_mesh(out: &mut Vec<KartVertex>, track: &Track) {
    let r = track.arena_radius;
    let segs = 32usize;
    let rings = 4usize;
    let theme = track.theme;

    // Concentric radial court rings.
    for ring in 0..rings {
        let r0 = r * (ring as f32 / rings as f32);
        let r1 = r * ((ring + 1) as f32 / rings as f32);
        for i in 0..segs {
            let a0 = 2.0 * std::f32::consts::PI * (i as f32 / segs as f32);
            let a1 = 2.0 * std::f32::consts::PI * ((i + 1) as f32 / segs as f32);
            let (s0, c0) = a0.sin_cos();
            let (s1, c1) = a1.sin_cos();
            let col = if (ring + i) % 2 == 0 { theme.asphalt } else { theme.asphalt_alt };
            quad(
                out,
                [c0 * r0, 0.0, s0 * r0],
                [c0 * r1, 0.0, s0 * r1],
                [c1 * r0, 0.0, s1 * r0],
                [c1 * r1, 0.0, s1 * r1],
                col,
            );
        }
    }

    // Glowing perimeter arena wall + decorative stadium pylons.
    let wall_h = 3.2;
    for i in 0..segs {
        let a0 = 2.0 * std::f32::consts::PI * (i as f32 / segs as f32);
        let a1 = 2.0 * std::f32::consts::PI * ((i + 1) as f32 / segs as f32);
        let (s0, c0) = a0.sin_cos();
        let (s1, c1) = a1.sin_cos();
        let col = if i % 2 == 0 { theme.curb_a } else { theme.curb_b };
        quad(
            out,
            [c0 * r, 0.0, s0 * r],
            [c1 * r, 0.0, s1 * r],
            [c0 * r, wall_h, s0 * r],
            [c1 * r, wall_h, s1 * r],
            col,
        );
        if i % 4 == 0 {
            let pr = r + 4.5;
            box_at(out, [c0 * pr, 0.0, s0 * pr], [2.4, 9.0, 2.4], theme.prop_primary);
            box_at(out, [c0 * pr, 9.0, s0 * pr], [3.2, 1.4, 3.2], theme.prop_secondary);
        }
    }

    // Center court landmark sculpture (decorative non-blocking spire).
    box_at(out, [0.0, 0.0, 0.0], [5.5, 0.4, 5.5], theme.curb_a);
    box_at(out, [0.0, 0.4, 0.0], [3.2, 0.4, 3.2], theme.stripe);

    // Arena boost pads & jump ramps.
    for pad in &track.boost_pads {
        let p = track.point_at(pad.track_s);
        box_at(out, [p.x, 0.05, p.z], [pad.width, 0.08, pad.length * 0.6], [0.12, 0.92, 1.0]);
    }
    build_ramps_mesh(out, track);
}
