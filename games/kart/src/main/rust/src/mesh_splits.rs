//! 3D geometry for branching [`SplitBranch`] road decks, Point-to-Point sequential
//! Lap-Gate arches & Finish gantries, and dynamic lap-evolving holographic barriers,
//! open-branch arrows, and Lap-3 Overdrive boost pads.

use crate::mesh::{box_at, darken, quad, KartVertex, BOOST_PAD_A, BOOST_PAD_B, WALL_HEIGHT};
use crate::mesh_track_features::rainbow_road_color;
use crate::track::{SplitBranch, Track};

/// Emit static 3D road decks, curbs, guardrails, bridge supports, boost chevrons,
/// and glowing entry split-arrows for every [`SplitBranch`] on `track`.
pub fn build_split_branches_mesh(out: &mut Vec<KartVertex>, track: &Track) {
    let step = if track.is_point_to_point() { 7.0 } else { 5.5 };
    for (b_idx, branch) in track.splits.iter().enumerate() {
        let span = branch.end_s - branch.start_s;
        if span <= 1.0 {
            continue;
        }
        let segs = (span / step).ceil().max(8.0) as usize;
        let hw = branch.width * 0.5;
        let curb_w = 0.85;
        let is_gated = branch.is_lap_gated();

        for i in 0..segs {
            let u0 = i as f32 / segs as f32;
            let u1 = (i + 1) as f32 / segs as f32;
            let s0 = branch.start_s + span * u0;
            let s1 = branch.start_s + span * u1;
            let p0 = track.point_at(s0);
            let p1 = track.point_at(s1);
            let b0 = branch.sample_with_point(&p0, u0);
            let b1 = branch.sample_with_point(&p1, u1);
            let biome = track.biome_at(s0);

            // Slightly brighter/tinted deck so forks read unmistakably from both chase cam and overview!
            let road_col = if biome.rainbow_road {
                rainbow_road_color(i + b_idx * 7)
            } else if is_gated {
                let tint = if i % 2 == 0 { [0.16, 0.34, 0.44] } else { [0.20, 0.40, 0.52] };
                mix3(biome.asphalt, tint, 0.45)
            } else if i % 2 == 0 {
                mix3(biome.asphalt, biome.curb_a, 0.14)
            } else {
                mix3(biome.asphalt_alt, biome.curb_a, 0.10)
            };

            let y0 = b0.y + 0.03;
            let y1 = b1.y + 0.03;
            quad(
                out,
                [b0.x - p0.nx * hw, y0, b0.z - p0.nz * hw],
                [b0.x + p0.nx * hw, y0, b0.z + p0.nz * hw],
                [b1.x - p1.nx * hw, y1, b1.z - p1.nz * hw],
                [b1.x + p1.nx * hw, y1, b1.z + p1.nz * hw],
                road_col,
            );

            // Center dashed stripe.
            if i % 2 == 0 {
                let sw = 0.24;
                let stripe_col = if is_gated { [0.18, 0.96, 0.88] } else { biome.stripe };
                quad(
                    out,
                    [b0.x - p0.nx * sw, y0 + 0.03, b0.z - p0.nz * sw],
                    [b0.x + p0.nx * sw, y0 + 0.03, b0.z + p0.nz * sw],
                    [b1.x - p1.nx * sw, y1 + 0.03, b1.z - p1.nz * sw],
                    [b1.x + p1.nx * sw, y1 + 0.03, b1.z + p1.nz * sw],
                    stripe_col,
                );
            }

            // Rumble curbs on both edges of the split road.
            let curb_col = if i % 2 == 0 { biome.curb_a } else { biome.curb_b };
            for side in [-1.0f32, 1.0] {
                let c0 = hw;
                let c1 = hw + curb_w;
                quad(
                    out,
                    [b0.x + p0.nx * side * c0, y0 + 0.02, b0.z + p0.nz * side * c0],
                    [b0.x + p0.nx * side * c1, y0 + 0.02, b0.z + p0.nz * side * c1],
                    [b1.x + p1.nx * side * c0, y1 + 0.02, b1.z + p1.nz * side * c0],
                    [b1.x + p1.nx * side * c1, y1 + 0.02, b1.z + p1.nz * side * c1],
                    curb_col,
                );
            }

            // Guardrail along the outer separated span + bridge support struts when elevated!
            if b0.profile > 0.35 && b1.profile > 0.35 {
                let side_sign = if branch.lateral_offset >= 0.0 { 1.0 } else { -1.0 };
                let wall_lat = hw + curb_w + 0.3;
                let w0 =
                    [b0.x + p0.nx * side_sign * wall_lat, y0, b0.z + p0.nz * side_sign * wall_lat];
                let w1 =
                    [b1.x + p1.nx * side_sign * wall_lat, y1, b1.z + p1.nz * side_sign * wall_lat];
                quad(
                    out,
                    w0,
                    w1,
                    [w0[0], y0 + WALL_HEIGHT * 0.9, w0[2]],
                    [w1[0], y1 + WALL_HEIGHT * 0.9, w1[2]],
                    curb_col,
                );
            }

            if b0.elev > 1.2 && i % 4 == 0 {
                let support_h = b0.elev + 0.4;
                let pillar_col = darken(biome.asphalt, 0.72);
                box_at(out, [b0.x, p0.y - 0.3, b0.z], [1.6, support_h, 1.6], pillar_col);
            }
        }

        // Built-in mid-span boost pad chevron on branches with `has_boost`.
        if branch.has_boost {
            emit_branch_boost_pad(out, track, branch);
        }

        // Glowing directional fork beacon at the split entrance (`u = 0.05`).
        emit_fork_arrow_beacon(out, track, branch);
    }
}

fn emit_branch_boost_pad(out: &mut Vec<KartVertex>, track: &Track, branch: &SplitBranch) {
    let span = branch.end_s - branch.start_s;
    let pad_len = (span * 0.14).clamp(12.0, 22.0);
    let mid_s = (branch.start_s + branch.end_s) * 0.5;
    let hw_pad = (branch.width * 0.32).clamp(2.2, 4.2);
    let stripes = 4usize;
    let seg_len = pad_len / stripes as f32;
    for k in 0..stripes {
        let sa = (mid_s - pad_len * 0.5 + k as f32 * seg_len).clamp(branch.start_s, branch.end_s);
        let sb = (sa + seg_len * 0.84).clamp(branch.start_s, branch.end_s);
        let (Some(ba), Some(bb)) = (branch.sample_at(track, sa), branch.sample_at(track, sb))
        else {
            continue;
        };
        let pa = track.point_at(sa);
        let pb = track.point_at(sb);
        let col = if k % 2 == 0 { BOOST_PAD_A } else { BOOST_PAD_B };
        quad(
            out,
            [ba.x - pa.nx * hw_pad, ba.y + 0.08, ba.z - pa.nz * hw_pad],
            [ba.x + pa.nx * hw_pad, ba.y + 0.08, ba.z + pa.nz * hw_pad],
            [bb.x - pb.nx * hw_pad, bb.y + 0.08, bb.z - pb.nz * hw_pad],
            [bb.x + pb.nx * hw_pad, bb.y + 0.08, bb.z + pb.nz * hw_pad],
            col,
        );
    }
}

fn emit_fork_arrow_beacon(out: &mut Vec<KartVertex>, track: &Track, branch: &SplitBranch) {
    let s_entry = branch.start_s + (branch.end_s - branch.start_s) * 0.06;
    let Some(bs) = branch.sample_at(track, s_entry) else {
        return;
    };
    let p = track.point_at(s_entry);
    let side = if branch.lateral_offset >= 0.0 { 1.0 } else { -1.0 };
    let post_lat = bs.center_lat + side * (bs.half_width + 1.4);
    let px = p.x + p.nx * post_lat;
    let pz = p.z + p.nz * post_lat;
    let glow = if branch.is_lap_gated() { [0.98, 0.72, 0.14] } else { [0.14, 0.96, 0.98] };
    box_at(out, [px, bs.y, pz], [0.85, 5.4, 0.85], [0.22, 0.25, 0.34]);
    box_at(out, [px, bs.y + 4.4, pz], [2.4, 1.3, 2.4], glow);
}

/// Emit glowing sequential checkpoint Lap-Gate arches at `s = L/3` (`Lap 2/3`) and
/// `s = 2L/3` (`Lap 3/3`), plus the checkered Finish gantry at `s = L` for Point-to-Point courses.
pub fn build_point_to_point_gates(out: &mut Vec<KartVertex>, track: &Track) {
    if !track.is_point_to_point() {
        return;
    }
    emit_checkpoint_gate(out, track, track.length / 3.0, [0.14, 0.94, 1.00], [1.00, 0.86, 0.22]);
    emit_checkpoint_gate(
        out,
        track,
        track.length * 2.0 / 3.0,
        [1.00, 0.26, 0.84],
        [1.00, 0.88, 0.24],
    );
    emit_finish_gantry(out, track);
}

fn emit_checkpoint_gate(
    out: &mut Vec<KartVertex>,
    track: &Track,
    s: f32,
    primary: [f32; 3],
    accent: [f32; 3],
) {
    let p = track.point_at(s);
    let span = track.half_width + 1.8;
    let pillar_h = 8.4;
    let beam_h = 1.8;
    for side in [-1.0f32, 1.0] {
        let px = p.x + p.nx * side * span;
        let pz = p.z + p.nz * side * span;
        box_at(out, [px, p.y, pz], [1.2, pillar_h, 1.2], [0.22, 0.24, 0.32]);
        box_at(out, [px, p.y + pillar_h * 0.5, pz], [1.45, 1.2, 1.45], primary);
        box_at(out, [px, p.y + pillar_h, pz], [1.6, 0.9, 1.6], accent);
    }
    let y0 = p.y + pillar_h - beam_h;
    let y1 = p.y + pillar_h;
    let segs = 6usize;
    for i in 0..segs {
        let f0 = -span + (2.0 * span) * (i as f32 / segs as f32);
        let f1 = -span + (2.0 * span) * ((i + 1) as f32 / segs as f32);
        let col = if i % 2 == 0 { primary } else { accent };
        for d in [-0.55f32, 0.55] {
            quad(
                out,
                [p.x + p.nx * f0 + p.tx * d, y0, p.z + p.nz * f0 + p.tz * d],
                [p.x + p.nx * f1 + p.tx * d, y0, p.z + p.nz * f1 + p.tz * d],
                [p.x + p.nx * f0 + p.tx * d, y1, p.z + p.nz * f0 + p.tz * d],
                [p.x + p.nx * f1 + p.tx * d, y1, p.z + p.nz * f1 + p.tz * d],
                col,
            );
        }
    }
    // Glowing road threshold stripe right under the Lap Gate.
    let hw = track.half_width;
    let p_a = track.point_at((s - 2.0).max(0.0));
    let p_b = track.point_at((s + 2.0).min(track.length));
    quad(
        out,
        [p_a.x - p_a.nx * hw, p_a.y + 0.05, p_a.z - p_a.nz * hw],
        [p_a.x + p_a.nx * hw, p_a.y + 0.05, p_a.z + p_a.nz * hw],
        [p_b.x - p_b.nx * hw, p_b.y + 0.05, p_b.z - p_b.nz * hw],
        [p_b.x + p_b.nx * hw, p_b.y + 0.05, p_b.z + p_b.nz * hw],
        primary,
    );
}

fn emit_finish_gantry(out: &mut Vec<KartVertex>, track: &Track) {
    let s = (track.length - 4.0).max(0.0);
    let p = track.point_at(s);
    let span = track.half_width + 2.0;
    let pillar_h = 9.0;
    let banner_h = 2.0;
    let gold = [1.00, 0.84, 0.16];
    for side in [-1.0f32, 1.0] {
        let px = p.x + p.nx * side * span;
        let pz = p.z + p.nz * side * span;
        box_at(out, [px, p.y, pz], [1.3, pillar_h, 1.3], [0.92, 0.92, 0.95]);
        box_at(out, [px, p.y + pillar_h, pz], [1.9, 1.0, 1.9], gold);
    }
    let y0 = p.y + pillar_h - banner_h;
    let y1 = p.y + pillar_h;
    let segs = 10usize;
    for i in 0..segs {
        let f0 = -span + (2.0 * span) * (i as f32 / segs as f32);
        let f1 = -span + (2.0 * span) * ((i + 1) as f32 / segs as f32);
        let col = if i % 2 == 0 { [0.96, 0.96, 0.98] } else { [0.08, 0.08, 0.10] };
        for d in [-0.6f32, 0.6] {
            quad(
                out,
                [p.x + p.nx * f0 + p.tx * d, y0, p.z + p.nz * f0 + p.tz * d],
                [p.x + p.nx * f1 + p.tx * d, y0, p.z + p.nz * f1 + p.tz * d],
                [p.x + p.nx * f0 + p.tx * d, y1, p.z + p.nz * f0 + p.tz * d],
                [p.x + p.nx * f1 + p.tx * d, y1, p.z + p.nz * f1 + p.tz * d],
                col,
            );
        }
    }
}

/// Emit per-frame dynamic visuals for lap-evolving circuits:
/// - Closed lap-gated branches display a pulsing red-orange holographic energy barrier.
/// - Newly opened lap-gated branches display glowing neon-green open-gate chevrons.
/// - Lap-3 Overdrive boost pads ignite on the Final Lap (`current_lap >= 2`).
pub fn build_dynamic_lap_visuals(
    out: &mut Vec<KartVertex>,
    track: &Track,
    current_lap: u32,
    ticks: u64,
) {
    let pulse = 0.78 + 0.22 * ((ticks as f32) * 0.14).sin();
    for branch in &track.splits {
        if !branch.is_lap_gated() {
            continue;
        }
        let s_gate = branch.start_s + (branch.end_s - branch.start_s) * 0.14;
        let Some(bs) = branch.sample_at(track, s_gate) else {
            continue;
        };
        let p = track.point_at(s_gate);
        let hw = bs.half_width + 0.4;
        if branch.is_open_on_lap(current_lap) {
            // Glowing green-cyan holographic OPEN chevron above the entrance!
            let col = [0.14 * pulse, 0.98 * pulse, 0.56 * pulse];
            let y_top = bs.y + 4.4 + 0.35 * ((ticks as f32) * 0.12).sin();
            quad(
                out,
                [bs.x - p.nx * (hw * 0.65), y_top, bs.z - p.nz * (hw * 0.65)],
                [bs.x + p.nx * (hw * 0.65), y_top, bs.z + p.nz * (hw * 0.65)],
                [
                    bs.x - p.nx * (hw * 0.35) + p.tx * 1.4,
                    y_top + 1.1,
                    bs.z - p.nz * (hw * 0.35) + p.tz * 1.4,
                ],
                [
                    bs.x + p.nx * (hw * 0.35) + p.tx * 1.4,
                    y_top + 1.1,
                    bs.z + p.nz * (hw * 0.35) + p.tz * 1.4,
                ],
                col,
            );
        } else {
            // Glowing red-amber holographic BARRIER blocking the closed branch!
            let bar_col = [1.00 * pulse, 0.22 * pulse, 0.14 * pulse];
            for band in 0..2 {
                let y0 = bs.y + 0.4 + band as f32 * 1.4;
                let y1 = y0 + 0.85;
                quad(
                    out,
                    [bs.x - p.nx * hw, y0, bs.z - p.nz * hw],
                    [bs.x + p.nx * hw, y0, bs.z + p.nz * hw],
                    [bs.x - p.nx * hw, y1, bs.z - p.nz * hw],
                    [bs.x + p.nx * hw, y1, bs.z + p.nz * hw],
                    bar_col,
                );
            }
        }
    }

    // Lap-3 Overdrive boost pads (`lap_mask != 0b111`): glow magenta-gold when active!
    for pad in &track.boost_pads {
        if (pad.lap_mask & 0b111) == 0b111 || !pad.is_active_on_lap(current_lap) {
            continue;
        }
        let sa = track.advance(pad.track_s, -pad.length * 0.5);
        let sb = track.advance(pad.track_s, pad.length * 0.5);
        let pa = track.point_at(sa);
        let pb = track.point_at(sb);
        let hw = pad.width * 0.5;
        let (l0, l1) = (pad.lane - hw, pad.lane + hw);
        let col = [1.00 * pulse, 0.24 * pulse, 0.92 * pulse];
        quad(
            out,
            [pa.x + pa.nx * l0, pa.y + 0.08, pa.z + pa.nz * l0],
            [pa.x + pa.nx * l1, pa.y + 0.08, pa.z + pa.nz * l1],
            [pb.x + pb.nx * l0, pb.y + 0.08, pb.z + pb.nz * l0],
            [pb.x + pb.nx * l1, pb.y + 0.08, pb.z + pb.nz * l1],
            col,
        );
    }
}

fn mix3(a: [f32; 3], b: [f32; 3], t: f32) -> [f32; 3] {
    [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t]
}
