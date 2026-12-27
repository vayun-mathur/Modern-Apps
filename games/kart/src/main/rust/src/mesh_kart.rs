//! Procedural 3D kart mesh builder reflecting all 8 drivers, 4 chassis bodies,
//! 4 tire sets, 3 deployed gliders, 3-tier drift sparks (Blue/Orange/Purple),
//! balloons, orbiting triple shells, trailed shields, and Ghost/Missile/Star effects.

use crate::build_parts::{ChassisKind, GliderKind, KartBuild, TireKind};
use crate::items::HeldItem;
use crate::mesh::{box_at, darken, quad, KartVertex, AI_DARKEN, KART_COLORS};
use crate::mesh_yuu_driver::{build_yuu_driver_mesh, YuuDriverTraits};

/// Placement, build, and live animation state for one kart.
#[derive(Clone, Copy, Debug)]
pub struct KartMeshSpec {
    /// World X, Y, Z.
    pub x: f32,
    /// World Y.
    pub y: f32,
    /// World Z.
    pub z: f32,
    /// Heading in radians.
    pub yaw: f32,
    /// Seat index (color fallback).
    pub seat: usize,
    /// True for AI karts.
    pub ai: bool,
    /// Selected driver + vehicle parts.
    pub build: KartBuild,
    /// Extra spin-out yaw in radians.
    pub spin: f32,
    /// Active speed boost.
    pub boost: bool,
    /// Drift mini-turbo tier (`0 = none`, `1 = Blue`, `2 = Orange`, `3 = Purple`).
    pub drift_tier: u8,
    /// Invincibility Star rainbow shimmer.
    pub star: bool,
    /// Visual front-wheel steering `-1..1`.
    pub steer: f32,
    /// True while glider wings are deployed overhead.
    pub gliding: bool,
    /// True while inside a banked Mag-Track section.
    pub in_mag_zone: bool,
    /// True while shrunk by Storm Zap.
    pub shrunk: bool,
    /// True while transformed into Turbo Missile.
    pub bullet: bool,
    /// True while intangible under Phantom Cloak.
    pub phantom: bool,
    /// Mid-air jump trick spin timer (`0..=0.6`).
    pub trick_anim: f32,
    /// Remaining balloons in Balloon Battle (`0..=3`).
    pub balloons: u8,
    /// Whether to render Battle Mode balloons.
    pub show_balloons: bool,
    /// Primary held item (for orbiting triple shells / trailed shield).
    pub primary_item: HeldItem,
    /// Primary item charge count.
    pub primary_charges: u8,
    /// True while trailing primary item behind the kart.
    pub trailing: bool,
    /// True for translucent-look Time Trials Ghost Kart.
    pub is_ghost: bool,
    /// Optional custom 3D Yuu avatar traits behind the wheel.
    pub yuu: Option<YuuDriverTraits>,
    /// Frame tick counter for animations.
    pub ticks: u64,
}

impl Default for KartMeshSpec {
    fn default() -> Self {
        Self {
            x: 0.0,
            y: 0.0,
            z: 0.0,
            yaw: 0.0,
            seat: 0,
            ai: false,
            build: KartBuild::default(),
            spin: 0.0,
            boost: false,
            drift_tier: 0,
            star: false,
            steer: 0.0,
            gliding: false,
            in_mag_zone: false,
            shrunk: false,
            bullet: false,
            phantom: false,
            trick_anim: 0.0,
            balloons: 3,
            show_balloons: false,
            primary_item: HeldItem::None,
            primary_charges: 0,
            trailing: false,
            is_ghost: false,
            yuu: None,
            ticks: 0,
        }
    }
}

/// Build one detailed 3D kart mesh from `spec` into `out`.
pub fn build_kart_mesh(out: &mut Vec<KartVertex>, spec: KartMeshSpec) {
    let scale = if spec.shrunk { 0.58 } else { 1.0 };
    let yaw =
        spec.yaw + spec.spin + if spec.trick_anim > 0.0 { spec.trick_anim * 10.5 } else { 0.0 };
    let (fx, fz) = (yaw.sin(), -yaw.cos());
    let (rx, rz) = (-fz, fx);
    let put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        [
            spec.x + (rx * lx + fx * lz) * scale,
            spec.y + ly * scale,
            spec.z + (rz * lx + fz * lz) * scale,
        ]
    };

    // Turbo Missile (Bullet) torpedo morph!
    if spec.bullet {
        let body = [0.12, 0.14, 0.18];
        emit_box(out, &put, [0.0, 0.40, 0.0], [1.9, 1.35, 3.6], body);
        emit_box(out, &put, [0.0, 0.55, 1.95], [1.3, 1.0, 0.9], [0.96, 0.96, 0.98]);
        emit_box(out, &put, [0.0, 0.55, -2.0], [1.1, 0.9, 0.9], [1.0, 0.52, 0.08]);
        return;
    }

    let driver = spec.build.driver();
    let mut color = if spec.is_ghost {
        [0.64, 0.92, 1.0]
    } else if spec.star {
        star_rainbow_color(spec.ticks)
    } else if spec.phantom {
        [0.78, 0.84, 0.98]
    } else {
        KART_COLORS[spec.seat % KART_COLORS.len()]
    };
    if spec.ai && !spec.star && !spec.is_ghost {
        color = darken(color, AI_DARKEN);
    }
    let stretch = if spec.boost || spec.star { 1.10 } else { 1.0 };

    // Chassis body geometry by ChassisKind.
    match spec.build.chassis().kind {
        ChassisKind::ClassicKart => {
            emit_box(out, &put, [0.0, 0.30, -0.05], [1.62, 0.50, 2.30 * stretch], color);
            emit_box(
                out,
                &put,
                [0.0, 0.28, 1.32 * stretch],
                [1.10, 0.34, 0.65],
                darken(color, 0.92),
            );
            emit_spoiler(out, &put, stretch, spec.star);
        }
        ChassisKind::TurboBike => {
            emit_box(out, &put, [0.0, 0.34, 0.0], [0.88, 0.58, 2.55 * stretch], color);
            emit_box(
                out,
                &put,
                [0.0, 0.66, 1.10 * stretch],
                [0.76, 0.42, 0.72],
                darken(color, 0.85),
            );
            emit_box(
                out,
                &put,
                [0.0, 0.92, 0.85 * stretch],
                [1.28, 0.14, 0.18],
                [0.85, 0.88, 0.92],
            );
        }
        ChassisKind::DuneBuggy => {
            emit_box(out, &put, [0.0, 0.38, -0.05], [1.74, 0.46, 2.25 * stretch], color);
            // Roll-cage bars above cockpit.
            let cage = [0.22, 0.24, 0.28];
            emit_box(out, &put, [-0.62, 0.82, -0.35], [0.14, 0.92, 0.14], cage);
            emit_box(out, &put, [0.62, 0.82, -0.35], [0.14, 0.92, 0.14], cage);
            emit_box(out, &put, [0.0, 1.68, -0.35], [1.38, 0.14, 0.95], cage);
        }
        ChassisKind::AeroRacer => {
            emit_box(out, &put, [0.0, 0.26, 0.05], [1.68, 0.38, 2.65 * stretch], color);
            emit_box(
                out,
                &put,
                [0.0, 0.24, 1.56 * stretch],
                [1.85, 0.18, 0.42],
                [0.95, 0.96, 0.98],
            );
            emit_spoiler(out, &put, stretch * 1.08, spec.star);
        }
    }

    // Driver cockpit figure: custom sculpted 3D Yuu avatar or standard helmeted driver.
    if let Some(yuu_traits) =
        spec.yuu
            .or_else(|| if spec.build.is_yuu() { Some(YuuDriverTraits::default()) } else { None })
    {
        build_yuu_driver_mesh(out, &put, &yuu_traits, spec.is_ghost, spec.steer);
    } else {
        let suit = if spec.is_ghost { [0.50, 0.80, 0.96] } else { driver.suit };
        let helmet = if spec.is_ghost { [0.82, 0.96, 1.0] } else { driver.helmet };
        emit_box(out, &put, [0.0, 0.80, -0.15], [0.76, 0.52, 0.68], suit);
        emit_box(out, &put, [0.0, 1.30, -0.10], [0.58, 0.48, 0.58], helmet);
        emit_box(out, &put, [0.0, 1.44, 0.18], [0.46, 0.18, 0.10], [0.10, 0.16, 0.28]);
    }

    // Tire geometry by TireKind (and glowing blue mag-wheels inside Mag-Track zones!).
    let (w_scale_x, w_scale_y, wheel_col) = match spec.build.tires().kind {
        TireKind::Standard => (1.0, 1.0, [0.10, 0.10, 0.12]),
        TireKind::Monster => (1.35, 1.48, [0.14, 0.13, 0.12]),
        TireKind::Slick => (1.32, 0.92, [0.08, 0.08, 0.10]),
        TireKind::MiniRoller => (0.76, 0.72, [0.18, 0.46, 0.88]),
    };
    let final_wheel = if spec.in_mag_zone { [0.16, 0.86, 1.0] } else { wheel_col };
    let steer_shift = spec.steer.clamp(-1.0, 1.0) * 0.10;
    let is_bike = spec.build.chassis().kind == ChassisKind::TurboBike;
    let wheels: &[(f32, f32, bool)] = if is_bike {
        &[(0.0, -0.95, false), (0.0, 0.98, true)]
    } else {
        &[(-0.88, -0.82, false), (0.88, -0.82, false), (-0.84, 0.88, true), (0.84, 0.88, true)]
    };
    for &(wx, wz, is_front) in wheels {
        let sx = (if is_front { 0.38 } else { 0.48 }) * w_scale_x * scale;
        let sy = (if is_front { 0.48 } else { 0.56 }) * w_scale_y * scale;
        let c = put(wx + if is_front { steer_shift } else { 0.0 }, 0.0, wz * stretch);
        box_at(out, c, [sx, sy, 0.50 * w_scale_y * scale], final_wheel);
    }

    // Deployed 3D Glider Wings overhead when airborne off a Glider Pad!
    if spec.gliding {
        emit_glider(
            out,
            &put,
            spec.build.glider().kind,
            spec.build.glider().color,
            spec.build.glider().accent,
        );
    }

    // Boost exhaust flames.
    if spec.boost || spec.star {
        let flicker = 0.75 + 0.35 * ((spec.ticks as f32 * 0.9).sin().abs());
        let flame = if spec.star { [1.0, 0.95, 0.35] } else { [1.0, 0.54, 0.10] };
        for ex in [-0.36f32, 0.36] {
            box_at(out, put(ex, 0.36, -1.45 * stretch), [0.28, 0.28, 0.65 * flicker], flame);
        }
    }

    // 3-Tier Drift Sparks: Tier 1 Blue -> Tier 2 Orange -> Tier 3 Purple Ultra!
    if spec.drift_tier > 0 {
        let spark_col = match spec.drift_tier {
            1 => [0.16, 0.82, 1.0],
            2 => [1.0, 0.56, 0.08],
            _ => [0.84, 0.22, 1.0],
        };
        let pulse = 0.24 + 0.16 * ((spec.ticks as f32 * 0.7).sin().abs());
        for sx in [-0.90f32, 0.90] {
            box_at(out, put(sx, 0.12, -1.25 * stretch), [pulse, pulse, pulse * 1.4], spark_col);
        }
    }

    // Balloon Battle balloons floating behind the kart.
    if spec.show_balloons && spec.balloons > 0 {
        let offsets = [-0.55f32, 0.0, 0.55];
        let cols = [[0.96, 0.22, 0.26], [0.22, 0.76, 0.98], [0.98, 0.84, 0.16]];
        for b in 0..(spec.balloons.min(3) as usize) {
            let bob = 2.05 + 0.15 * ((spec.ticks as f32 * 0.12 + b as f32).sin());
            box_at(out, put(offsets[b], bob, -1.35), [0.46, 0.56, 0.46], cols[b]);
        }
    }

    // Orbiting Triple Shells / Trailed Rear Shield visuals.
    emit_held_attachments(out, &spec);
}

fn emit_spoiler<F: Fn(f32, f32, f32) -> [f32; 3]>(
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

fn emit_glider<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    kind: GliderKind,
    color: [f32; 3],
    accent: [f32; 3],
) {
    // Support struts from kart roof up to canopy.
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

fn emit_held_attachments(out: &mut Vec<KartVertex>, spec: &KartMeshSpec) {
    if spec.primary_charges == 0 {
        return;
    }
    if matches!(spec.primary_item, HeldItem::TripleGreen | HeldItem::TripleRed) {
        let col = if spec.primary_item == HeldItem::TripleRed {
            [0.94, 0.18, 0.18]
        } else {
            [0.22, 0.84, 0.30]
        };
        let n = spec.primary_charges.min(3);
        for k in 0..n {
            let a = spec.ticks as f32 * 0.08 + k as f32 * 2.094;
            let ox = spec.x + a.cos() * 2.15;
            let oz = spec.z + a.sin() * 2.15;
            box_at(out, [ox, spec.y + 0.35, oz], [0.65, 0.45, 0.65], col);
        }
    } else if spec.trailing && spec.primary_item.can_trail() {
        let (fx, fz) = (spec.yaw.sin(), -spec.yaw.cos());
        let col = match spec.primary_item {
            HeldItem::RedShell => [0.94, 0.18, 0.18],
            HeldItem::Banana => [0.98, 0.88, 0.12],
            _ => [0.22, 0.84, 0.30],
        };
        box_at(
            out,
            [spec.x - fx * 2.35, spec.y + 0.28, spec.z - fz * 2.35],
            [0.75, 0.55, 0.75],
            col,
        );
    }
}

fn emit_box<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) {
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (hx, sy, hz) = (size[0] * 0.5, size[1], size[2] * 0.5);
    let b0 = put(cx - hx, cy, cz - hz);
    let b1 = put(cx + hx, cy, cz - hz);
    let b2 = put(cx - hx, cy, cz + hz);
    let b3 = put(cx + hx, cy, cz + hz);
    let t0 = put(cx - hx, cy + sy, cz - hz);
    let t1 = put(cx + hx, cy + sy, cz - hz);
    let t2 = put(cx - hx, cy + sy, cz + hz);
    let t3 = put(cx + hx, cy + sy, cz + hz);
    quad(out, t0, t1, t2, t3, color);
    quad(out, b2, b3, t2, t3, darken(color, 0.90));
    quad(out, b1, b0, t1, t0, darken(color, 0.85));
    quad(out, b0, b2, t0, t2, darken(color, 0.76));
    quad(out, b3, b1, t3, t1, darken(color, 0.76));
}

fn star_rainbow_color(ticks: u64) -> [f32; 3] {
    let t = ticks as f32 * 0.25;
    [0.55 + 0.45 * t.sin(), 0.55 + 0.45 * (t + 2.094).sin(), 0.55 + 0.45 * (t + 4.188).sin()]
}
