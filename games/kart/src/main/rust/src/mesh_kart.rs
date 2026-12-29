//! Procedural 3D kart mesh builder reflecting all 16 drivers (15 Scraplanders
//! species + My Yuu), 4 chassis bodies, 4 tire sets, 3 deployed gliders, 3-tier
//! drift sparks (Blue/Orange/Purple), balloons, orbiting triple shells, trailed
//! shields, and Ghost/Missile/Star effects.

use crate::build_parts::{ChassisKind, KartBuild};
use crate::items::HeldItem;
use crate::mesh::{box_at, darken, KartVertex, AI_DARKEN, KART_COLORS};
use crate::mesh_kart_parts::{
    emit_glider, emit_held_attachments, emit_spoiler, emit_underwater_propeller, emit_wheels,
};
use crate::mesh_scrap_drivers::build_scrap_driver_mesh;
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
    /// Current Mag-Track / Anti-Gravity bank angle in radians.
    pub mag_bank: f32,
    /// Wheel spin angle in radians.
    pub wheel_spin: f32,
    /// Anti-Gravity wheel fold factor (`0.0 = road`, `1.0 = 90° horizontal hover-disc`).
    pub wheel_fold: f32,
    /// Underwater rear propeller unfold factor (`0.0 = stowed`, `1.0 = deployed`).
    pub propeller_fold: f32,
    /// Underwater rear propeller spin angle in radians.
    pub propeller_spin: f32,
    /// Suspension pitch angle in radians.
    pub susp_pitch: f32,
    /// Suspension roll angle in radians.
    pub susp_roll: f32,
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
    /// Articulated per-frame driver & steering-wheel pose from [`crate::driver_anim`].
    pub driver_pose: crate::driver_anim::DriverAnimPose,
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
            mag_bank: 0.0,
            wheel_spin: 0.0,
            wheel_fold: 0.0,
            propeller_fold: 0.0,
            propeller_spin: 0.0,
            susp_pitch: 0.0,
            susp_roll: 0.0,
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
            driver_pose: crate::driver_anim::DriverAnimPose::default(),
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
    let total_roll = spec.mag_bank + spec.susp_roll;
    let total_pitch = spec.susp_pitch;
    let (cr, sr) = (total_roll.cos(), total_roll.sin());
    let (cp, sp) = (total_pitch.cos(), total_pitch.sin());
    let put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        // Apply suspension/bank roll around Z and pitch around X (identity when 0).
        let (rx_l, ry_l) = (lx * cr - ly * sr, lx * sr + ly * cr);
        let (ry_p, rz_p) = (ry_l * cp - lz * sp, ry_l * sp + lz * cp);
        [
            spec.x + (rx * rx_l + fx * rz_p) * scale,
            spec.y + ry_p * scale,
            spec.z + (rz * rx_l + fz * rz_p) * scale,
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
    let chassis_key = match spec.build.chassis().kind {
        ChassisKind::ClassicKart => "kart_classic",
        ChassisKind::TurboBike => "kart_bike",
        ChassisKind::DuneBuggy => "kart_buggy",
        ChassisKind::AeroRacer => "kart_aero",
    };
    let root_xform = glam::Mat4::from_translation(glam::Vec3::new(spec.x, spec.y, spec.z))
        * glam::Mat4::from_rotation_y(-yaw)
        * glam::Mat4::from_rotation_z(total_roll)
        * glam::Mat4::from_rotation_x(total_pitch)
        * glam::Mat4::from_scale(glam::Vec3::new(scale, scale, scale * stretch));
    let glb_anim = crate::glb_render::GlbAnimState {
        wheel_spin: spec.wheel_spin,
        steer: spec.steer,
        wheel_fold: spec.wheel_fold.max(if spec.in_mag_zone { 1.0 } else { 0.0 }),
        propeller_fold: spec.propeller_fold,
        propeller_spin: spec.propeller_spin,
        gliding: spec.gliding,
        driver_pose: spec.driver_pose,
        tint: color,
        extra_emissive: if spec.star { 0.65 } else { 0.0 },
    };
    let used_glb_chassis = crate::glb_loader::with_registered_glb(chassis_key, |model| {
        crate::glb_render::emit_glb_model(out, model, root_xform, glb_anim);
    })
    .is_some();

    // Chassis body geometry by ChassisKind (procedural glossy clearcoat fallback when no `.glb` is bundled).
    if !used_glb_chassis {
        match spec.build.chassis().kind {
            ChassisKind::ClassicKart => {
                emit_box_pbr(
                    out,
                    &put,
                    [0.0, 0.30, -0.05],
                    [1.62, 0.50, 2.30 * stretch],
                    color,
                    [0.22, 0.80, 0.0, 0.0],
                );
                emit_box_pbr(
                    out,
                    &put,
                    [0.0, 0.28, 1.32 * stretch],
                    [1.10, 0.34, 0.65],
                    darken(color, 0.92),
                    [0.24, 0.78, 0.0, 0.0],
                );
                emit_spoiler(out, &put, stretch, spec.star);
            }
            ChassisKind::TurboBike => {
                emit_box_pbr(
                    out,
                    &put,
                    [0.0, 0.34, 0.0],
                    [0.88, 0.58, 2.55 * stretch],
                    color,
                    [0.20, 0.82, 0.0, 0.0],
                );
                emit_box_pbr(
                    out,
                    &put,
                    [0.0, 0.66, 1.10 * stretch],
                    [0.76, 0.42, 0.72],
                    darken(color, 0.85),
                    [0.22, 0.78, 0.0, 0.0],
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
                emit_box_pbr(
                    out,
                    &put,
                    [0.0, 0.38, -0.05],
                    [1.74, 0.46, 2.25 * stretch],
                    color,
                    [0.34, 0.55, 0.0, 0.0],
                );
                let cage = [0.22, 0.24, 0.28];
                emit_box(out, &put, [-0.62, 0.82, -0.35], [0.14, 0.92, 0.14], cage);
                emit_box(out, &put, [0.62, 0.82, -0.35], [0.14, 0.92, 0.14], cage);
                emit_box(out, &put, [0.0, 1.68, -0.35], [1.38, 0.14, 0.95], cage);
            }
            ChassisKind::AeroRacer => {
                emit_box_pbr(
                    out,
                    &put,
                    [0.0, 0.26, 0.05],
                    [1.68, 0.38, 2.65 * stretch],
                    color,
                    [0.18, 0.88, 0.0, 0.0],
                );
                emit_box_pbr(
                    out,
                    &put,
                    [0.0, 0.24, 1.56 * stretch],
                    [1.85, 0.18, 0.42],
                    [0.95, 0.96, 0.98],
                    [0.20, 0.85, 0.0, 0.0],
                );
                emit_spoiler(out, &put, stretch * 1.08, spec.star);
            }
        }
    }

    // Driver cockpit figure: `.glb` asset when bundled, else custom 3D Yuu or Scraplanders species.
    let used_glb_driver = !spec.build.is_yuu()
        && crate::glb_loader::with_registered_glb(driver.name, |model| {
            let seat_offset = if used_glb_chassis {
                glam::Vec3::new(0.0, 0.24, 0.10)
            } else {
                glam::Vec3::new(0.0, 0.72, -0.10)
            };
            let drv_xform = root_xform * glam::Mat4::from_translation(seat_offset);
            crate::glb_render::emit_glb_model(
                out,
                model,
                drv_xform,
                crate::glb_render::GlbAnimState { tint: [1.0, 1.0, 1.0], ..glb_anim },
            );
        })
        .is_some();
    if !used_glb_driver {
        if let Some(yuu_traits) = spec.yuu.or_else(|| {
            if spec.build.is_yuu() {
                Some(YuuDriverTraits::default())
            } else {
                None
            }
        }) {
            build_yuu_driver_mesh(
                out,
                &put,
                &yuu_traits,
                spec.is_ghost,
                spec.steer,
                spec.driver_pose,
            );
        } else {
            build_scrap_driver_mesh(out, &put, driver, spec.is_ghost, spec.steer, spec.driver_pose);
        }
    }

    // Procedural wheels + Anti-Grav 90° hover-disc fold + Underwater spinning propeller.
    if !used_glb_chassis {
        emit_wheels(out, &put, &spec, stretch);
        if spec.propeller_fold > 0.04 {
            emit_underwater_propeller(out, &put, stretch, spec.propeller_fold, spec.propeller_spin);
        }
    }

    // Deployed 3D Glider Wings overhead when airborne off a Glider Pad!
    if spec.gliding && !used_glb_chassis {
        emit_glider(
            out,
            &put,
            spec.build.glider().kind,
            spec.build.glider().color,
            spec.build.glider().accent,
        );
    }

    // Sleek exhaust nozzle core ember (layered translucent plasma plumes rendered by `particles.rs`).
    if spec.boost || spec.star {
        let flicker = 0.80 + 0.28 * ((spec.ticks as f32 * 0.9).sin().abs());
        let core_col = if spec.star { [1.0, 0.98, 0.55] } else { [0.85, 0.98, 1.0] };
        let ember_mat = [0.12, 0.25, 1.85, 0.0];
        for ex in [-0.36f32, 0.36] {
            emit_box_pbr(
                out,
                &put,
                [ex, 0.42, -1.36 * stretch],
                [0.10, 0.10, 0.22 * flicker],
                core_col,
                ember_mat,
            );
        }
    }

    // Tight glowing rear-tire horseshoe contact glow (curved spark needles rendered by `particles.rs`).
    if spec.drift_tier > 0 {
        let spark_col = match spec.drift_tier {
            1 => [0.16, 0.85, 1.0],
            2 => [1.0, 0.57, 0.08],
            _ => [0.84, 0.23, 1.0],
        };
        let pulse = 0.10 + 0.04 * ((spec.ticks as f32 * 0.7).sin().abs());
        let spark_mat = [0.14, 0.35, 1.75, 0.0];
        for sx in [-0.90f32, 0.90] {
            emit_box_pbr(
                out,
                &put,
                [sx, 0.06, -1.16 * stretch],
                [pulse, 0.06, 0.34],
                spark_col,
                spark_mat,
            );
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

pub(crate) fn emit_box<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) {
    emit_box_pbr(out, put, center, size, color, [0.46, 0.26, 0.0, 0.0]);
}

pub(crate) fn emit_box_pbr<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
    mat: [f32; 4],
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
    crate::mesh::quad_mat(out, t0, t1, t2, t3, color, mat);
    crate::mesh::quad_mat(out, b2, b3, t2, t3, darken(color, 0.90), mat);
    crate::mesh::quad_mat(out, b1, b0, t1, t0, darken(color, 0.85), mat);
    crate::mesh::quad_mat(out, b0, b2, t0, t2, darken(color, 0.76), mat);
    crate::mesh::quad_mat(out, b3, b1, t3, t1, darken(color, 0.76), mat);
}

fn star_rainbow_color(ticks: u64) -> [f32; 3] {
    let t = ticks as f32 * 0.25;
    [0.55 + 0.45 * t.sin(), 0.55 + 0.45 * (t + 2.094).sin(), 0.55 + 0.45 * (t + 4.188).sin()]
}
