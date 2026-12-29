//! Procedural kart sub-parts: spinning/folding Anti-Grav wheels, Underwater
//! rear propeller, deployed Glider Wings, rear spoiler, and orbiting/trailed items.

use crate::build_parts::{ChassisKind, GliderKind, TireKind};
use crate::items::HeldItem;
use crate::mesh::{box_at, darken, KartVertex};
use crate::mesh_kart::{emit_box, emit_box_pbr, KartMeshSpec};

pub(crate) fn emit_spoiler<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    stretch: f32,
    star: bool,
) {
    let wing_col = if star { [1.0, 0.96, 0.35] } else { [0.94, 0.94, 0.96] };
    emit_box(out, put, [0.0, 1.08, -1.10 * stretch], [1.68, 0.14, 0.42], wing_col);
    emit_box(out, put, [-0.55, 0.78, -1.05 * stretch], [0.16, 0.32, 0.24], [0.16, 0.16, 0.18]);
    emit_box(out, put, [0.55, 0.78, -1.05 * stretch], [0.16, 0.32, 0.24], [0.16, 0.16, 0.18]);
}

pub(crate) fn emit_glider<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    kind: GliderKind,
    color: [f32; 3],
    accent: [f32; 3],
) {
    emit_box(out, put, [-0.50, 1.55, -0.35], [0.10, 1.05, 0.10], [0.22, 0.22, 0.26]);
    emit_box(out, put, [0.50, 1.55, -0.35], [0.10, 1.05, 0.10], [0.22, 0.22, 0.26]);
    match kind {
        GliderKind::AeroWing => {
            emit_box(out, put, [0.0, 2.55, -0.25], [4.2, 0.16, 1.45], color);
            emit_box(out, put, [0.0, 2.66, 0.20], [2.4, 0.12, 0.55], accent);
        }
        GliderKind::Parafoil => {
            emit_box(out, put, [0.0, 2.65, -0.30], [3.6, 0.22, 1.55], color);
            emit_box(out, put, [-1.9, 2.38, -0.30], [0.65, 0.28, 1.45], accent);
            emit_box(out, put, [1.9, 2.38, -0.30], [0.65, 0.28, 1.45], accent);
        }
        GliderKind::StarKite => {
            emit_box(out, put, [0.0, 2.60, -0.20], [3.8, 0.16, 1.10], color);
            emit_box(out, put, [0.0, 2.62, -0.20], [1.4, 0.18, 2.40], accent);
        }
    }
}

pub(crate) fn emit_held_attachments(out: &mut Vec<KartVertex>, spec: &KartMeshSpec) {
    if spec.primary_charges == 0 {
        return;
    }
    if matches!(spec.primary_item, HeldItem::TripleDiscs | HeldItem::TripleSeekers) {
        let is_seeker = spec.primary_item == HeldItem::TripleSeekers;
        let col = if is_seeker { [0.94, 0.18, 0.18] } else { [0.16, 0.84, 0.34] };
        let rim = if is_seeker { [1.0, 0.76, 0.12] } else { [0.96, 0.98, 0.96] };
        let n = spec.primary_charges.min(3);
        for k in 0..n {
            let a = spec.ticks as f32 * 0.08 + k as f32 * 2.094;
            let ox = spec.x + a.cos() * 2.15;
            let oz = spec.z + a.sin() * 2.15;
            box_at(out, [ox, spec.y + 0.24, oz], [0.76, 0.16, 0.76], rim);
            box_at(out, [ox, spec.y + 0.40, oz], [0.58, 0.28, 0.58], col);
        }
    } else if spec.trailing && spec.primary_item.can_trail() {
        let (fx, fz) = (spec.yaw.sin(), -spec.yaw.cos());
        let tx = spec.x - fx * 2.35;
        let tz = spec.z - fz * 2.35;
        match spec.primary_item {
            HeldItem::SeekerDrone => {
                box_at(out, [tx, spec.y + 0.28, tz], [0.78, 0.30, 0.86], [0.94, 0.18, 0.18]);
                box_at(out, [tx, spec.y + 0.56, tz], [0.30, 0.18, 0.30], [1.0, 0.76, 0.12]);
            }
            HeldItem::SlimePod => {
                box_at(out, [tx, spec.y + 0.16, tz], [0.84, 0.22, 0.84], [0.98, 0.88, 0.12]);
                box_at(out, [tx, spec.y + 0.38, tz], [0.56, 0.42, 0.56], [0.98, 0.88, 0.12]);
            }
            _ => {
                box_at(out, [tx, spec.y + 0.22, tz], [0.88, 0.18, 0.88], [0.96, 0.98, 0.96]);
                box_at(out, [tx, spec.y + 0.40, tz], [0.68, 0.26, 0.68], [0.16, 0.84, 0.34]);
            }
        }
    }
}

pub(crate) fn emit_wheels<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    spec: &KartMeshSpec,
    stretch: f32,
) {
    let (w_scale_x, w_scale_y, wheel_col) = match spec.build.tires().kind {
        TireKind::Standard => (1.0, 1.0, [0.10, 0.10, 0.12]),
        TireKind::Monster => (1.35, 1.48, [0.14, 0.13, 0.12]),
        TireKind::Slick => (1.32, 0.92, [0.08, 0.08, 0.10]),
        TireKind::MiniRoller => (0.76, 0.72, [0.18, 0.46, 0.88]),
    };
    let fold = spec.wheel_fold.max(if spec.in_mag_zone { 1.0 } else { 0.0 }).clamp(0.0, 1.0);
    let hover_col = [0.16, 0.88, 1.0];
    let final_wheel = [
        wheel_col[0] * (1.0 - fold) + hover_col[0] * fold,
        wheel_col[1] * (1.0 - fold) + hover_col[1] * fold,
        wheel_col[2] * (1.0 - fold) + hover_col[2] * fold,
    ];
    let wheel_mat = [0.75 * (1.0 - fold) + 0.16 * fold, 0.12 + 0.76 * fold, fold * 1.10, 0.0];
    let steer_shift = spec.steer.clamp(-1.0, 1.0) * 0.12;
    let is_bike = spec.build.chassis().kind == ChassisKind::TurboBike;
    let wheels: &[(f32, f32, bool)] = if is_bike {
        &[(0.0, -0.95, false), (0.0, 0.98, true)]
    } else {
        &[(-0.88, -0.82, false), (0.88, -0.82, false), (-0.84, 0.88, true), (0.84, 0.88, true)]
    };
    for &(wx, wz, is_front) in wheels {
        let base_w = (if is_front { 0.38 } else { 0.48 }) * w_scale_x;
        let base_h = (if is_front { 0.48 } else { 0.56 }) * w_scale_y;
        let sx = base_w * (1.0 - fold) + (base_h * 1.25) * fold;
        let sy = base_h * (1.0 - fold) + 0.22 * fold;
        let sz = 0.50 * w_scale_y * (1.0 + fold * 0.25);
        let lx = wx + if is_front { steer_shift } else { 0.0 } + wx.signum() * fold * 0.12;
        let ly = fold * 0.14;
        let lz = wz * stretch;
        emit_box_pbr(out, put, [lx, ly, lz], [sx, sy, sz], final_wheel, wheel_mat);
        if fold < 0.5 {
            let rim_off = spec.wheel_spin.sin() * (base_h * 0.18);
            let hub_x = lx + wx.signum() * (sx * 0.52);
            emit_box_pbr(
                out,
                put,
                [hub_x, base_h * 0.45 + rim_off, lz],
                [0.06, 0.16 * w_scale_y, 0.16 * w_scale_y],
                darken([0.85, 0.88, 0.94], 0.92),
                [0.24, 0.72, 0.0, 0.0],
            );
        }
    }
}

pub(crate) fn emit_underwater_propeller<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    stretch: f32,
    fold: f32,
    spin: f32,
) {
    let f = fold.clamp(0.0, 1.0);
    let pz = -1.36 * stretch - 0.25 * f;
    let py = 0.48 + 0.10 * f;
    emit_box_pbr(
        out,
        put,
        [0.0, py, pz],
        [0.34 * f, 0.34 * f, 0.42 * f],
        [0.76, 0.82, 0.88],
        [0.22, 0.85, 0.15, 0.0],
    );
    let (s, c) = spin.sin_cos();
    let blade_len = 0.56 * f;
    let blade_mat = [0.20, 0.82, 0.55, 0.0];
    let blade_col = [0.20, 0.94, 1.0];
    emit_box_pbr(
        out,
        put,
        [c * blade_len * 0.45, py + s * blade_len * 0.45, pz - 0.24 * f],
        [0.16 * f + c.abs() * blade_len, 0.16 * f + s.abs() * blade_len, 0.08 * f],
        blade_col,
        blade_mat,
    );
    emit_box_pbr(
        out,
        put,
        [-c * blade_len * 0.45, py - s * blade_len * 0.45, pz - 0.24 * f],
        [0.16 * f + c.abs() * blade_len, 0.16 * f + s.abs() * blade_len, 0.08 * f],
        blade_col,
        blade_mat,
    );
}
