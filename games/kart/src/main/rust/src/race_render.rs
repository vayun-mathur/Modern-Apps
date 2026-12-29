//! Render-state, camera, telemetry, and dynamic obstacle queries for [`Race`].

use crate::build_parts::{GameMode, KartBuild};
use crate::ghost::GhostFrame;
use crate::items::{BlastRing, HeldItem, ShellKind};
use crate::mesh_yuu_driver::YuuDriverTraits;
use crate::race::{Race, CAM_DIST, CAM_HEIGHT, CAM_LOOK_AHEAD, RACE_LAPS};

/// Per-seat dynamic chase-camera juice (smooth boost FOV punch, Anti-Grav roll, drift sway, shake).
#[derive(Debug, Clone, Copy)]
pub struct CameraJuice {
    /// Smoothed vertical FOV in degrees (`60.0°` normal → `72.0°` boost punch).
    pub fov_deg: f32,
    /// Smoothed camera roll in radians (follows banked / 90° Anti-Gravity wall-rides + drift lean).
    pub roll_rad: f32,
    /// Smoothed lateral drift counter-sway in metres.
    pub sway: f32,
    /// Smoothed airborne ramp pitch lift in metres.
    pub air_pitch: f32,
    /// Decaying hit micro-shake amplitude (`0..1`).
    pub shake: f32,
    /// Smoothed underwater caustic/fog factor (`0..1`).
    pub underwater_blend: f32,
}

impl Default for CameraJuice {
    fn default() -> Self {
        Self {
            fov_deg: 60.0,
            roll_rad: 0.0,
            sway: 0.0,
            air_pitch: 0.0,
            shake: 0.0,
            underwater_blend: 0.0,
        }
    }
}

/// Complete camera frame for one viewport pass (position, target, rolled up vector, FOV, underwater).
#[derive(Debug, Clone, Copy)]
pub struct CameraFrame {
    /// Camera world eye position.
    pub pos: [f32; 3],
    /// Camera world look-at point.
    pub look: [f32; 3],
    /// Camera rolled up direction (unit vector).
    pub up: [f32; 3],
    /// Vertical field of view in degrees (`60°..72°`).
    pub fov_deg: f32,
    /// Underwater caustic/fog tint factor (`0.0..1.0`).
    pub underwater: f32,
}

/// Per-frame visual state of one kart for `mesh_kart::build_kart_mesh`.
#[derive(Debug, Clone, Copy)]
#[allow(missing_docs)]
pub struct KartRenderState {
    pub x: f32,
    pub y: f32,
    pub z: f32,
    pub surface_y: f32,
    pub air_height: f32,
    pub yaw: f32,
    pub seat: usize,
    pub ai: bool,
    pub build: KartBuild,
    pub spin: f32,
    pub boost: bool,
    pub drift_tier: u8,
    pub star: bool,
    pub steer: f32,
    pub gliding: bool,
    pub in_mag_zone: bool,
    pub mag_bank: f32,
    pub wheel_spin: f32,
    pub wheel_fold: f32,
    pub propeller_fold: f32,
    pub propeller_spin: f32,
    pub susp_pitch: f32,
    pub susp_roll: f32,
    pub underwater: bool,
    pub grinding_rail: bool,
    pub shrunk: bool,
    pub bullet: bool,
    pub phantom: bool,
    pub trick_anim: f32,
    pub balloons: u8,
    pub show_balloons: bool,
    pub primary_item: HeldItem,
    pub primary_charges: u8,
    pub trailing: bool,
    pub is_ghost: bool,
    pub yuu: Option<YuuDriverTraits>,
    pub driver_pose: crate::driver_anim::DriverAnimPose,
}

/// Per-seat telemetry snapshot for the HUD and minimap.
#[derive(Debug, Clone)]
#[allow(missing_docs)]
pub struct SeatTelemetry {
    pub player: String,
    pub seat: usize,
    pub human: bool,
    pub finished: bool,
    pub lap: u32,
    pub progress: f32,
    pub place: usize,
    pub speed_kmh: u32,
    pub item: &'static str,
    pub secondary_item: &'static str,
    pub item_charges: u8,
    pub drift_charge: f32,
    pub drift_tier: u8,
    pub boost: bool,
    pub star: bool,
    pub wrong_way: bool,
    pub coins: u8,
    pub balloons: u8,
    pub battle_score: i32,
    pub battle_time_left_ms: u64,
    pub gliding: bool,
    pub in_mag_zone: bool,
    pub drafting: bool,
    pub bullet: bool,
    pub phantom: bool,
    pub shrunk: bool,
    pub mirrored: bool,
    pub look_back: bool,
    pub placement_hidden: bool,
    pub sfx_events: u32,
    pub mx: f32,
    pub mz: f32,
}

impl Race {
    /// Standings: `(seat id, lap, 0..1 lap progress)`, leaders first.
    pub fn standings(&self) -> Vec<(String, u32, f32)> {
        self.telemetry().into_iter().map(|t| (t.player, t.lap, t.progress)).collect()
    }

    /// Consume and return accumulated SFX event flags since the last call.
    pub fn take_sfx_events(&mut self) -> u32 {
        let flags = self.sfx_events;
        self.sfx_events = 0;
        flags
    }

    /// Full ordered telemetry snapshot for HUD, minimap, and SFX.
    pub fn telemetry(&self) -> Vec<SeatTelemetry> {
        let order = self.ranked_indices();
        let battle_ms = (self.battle_time_left * 1000.0).round().max(0.0) as u64;
        order
            .into_iter()
            .enumerate()
            .map(|(idx, si)| {
                let s = &self.seats[si];
                let (mx, mz) = self.track.normalize_minimap(s.kart.x, s.kart.z);
                SeatTelemetry {
                    player: s.id.clone(),
                    seat: si,
                    human: s.ai.is_none(),
                    finished: if self.config.mode.is_battle() {
                        self.finished
                    } else {
                        s.kart.lap >= RACE_LAPS
                    },
                    lap: s.kart.lap.min(RACE_LAPS),
                    progress: crate::race::track_lap_fraction(&self.track, &s.kart).clamp(0.0, 1.0),
                    place: idx + 1,
                    speed_kmh: s.kart.speed_kmh(),
                    item: s.primary.item.as_str(),
                    secondary_item: s.secondary.item.as_str(),
                    item_charges: s.primary.charges,
                    drift_charge: s.kart.drift_charge_ratio(),
                    drift_tier: s.kart.drift_tier,
                    boost: s.kart.boost_left > 0.0,
                    star: s.kart.star_left > 0.0,
                    wrong_way: s.kart.wrong_way,
                    coins: s.kart.coins,
                    balloons: s.balloons,
                    battle_score: s.battle_score,
                    battle_time_left_ms: battle_ms,
                    gliding: s.kart.gliding,
                    in_mag_zone: s.kart.in_mag_zone,
                    drafting: s.kart.draft_charge > 0.2,
                    bullet: s.kart.bullet_left > 0.0,
                    phantom: s.kart.phantom_left > 0.0,
                    shrunk: s.kart.shrunk_left > 0.0,
                    mirrored: self.track.mirrored,
                    look_back: s.input.look_back,
                    placement_hidden: self.is_placement_hidden(si),
                    sfx_events: if si == self.cam_seat { self.sfx_events } else { 0 },
                    mx,
                    mz,
                }
            })
            .collect()
    }

    /// Winner once finished.
    pub fn winner(&self) -> Option<String> {
        if !self.finished {
            return None;
        }
        self.standings().first().map(|(id, _, _)| id.clone())
    }

    /// Step pooled GPU particles and dynamic per-seat chase-camera juice at 60 Hz.
    pub(crate) fn tick_vfx_and_camera_juice(&mut self, dt: f32) {
        self.particles.tick(dt);
        let ticks = self.ticks;
        for (si, s) in self.seats.iter().enumerate() {
            let pos = [s.kart.x, s.kart.y, s.kart.z];
            let visual_yaw = s.kart.yaw + s.kart.drift_slip_angle;
            if s.kart.drift_tier > 0 && ticks % 2 == 0 {
                self.particles.spawn_drift_sparks(pos, visual_yaw, s.kart.drift_tier);
            }
            if (s.kart.boost_left > 0.0 || s.kart.star_left > 0.0) && ticks % 2 == 0 {
                self.particles.spawn_boost_flame(pos, visual_yaw, s.kart.star_left > 0.0);
            }
            if s.kart.xform.water_splash_event {
                self.particles.spawn_water_splash(pos);
            }
            if s.kart.xform.underwater && ticks % 5 == 0 {
                self.particles.spawn_underwater_bubble(pos, s.kart.yaw);
            }
            if s.kart.xform.wheel_fold > 0.45 && ticks % 3 == 0 {
                self.particles.spawn_hover_arc(pos, s.kart.yaw);
            }
            if s.kart.xform.grinding_rail && ticks % 2 == 0 {
                self.particles.spawn_grind_sparks(pos, s.kart.yaw);
            }
            if s.kart.xform.trick_event && (si < self.human_count || si == self.cam_seat) {
                self.sfx_events |= crate::race::SFX_TRICK;
            }

            if let Some(cj) = self.cam_juice.get_mut(si) {
                let boosting = s.kart.boost_left > 0.0
                    || s.kart.star_left > 0.0
                    || s.kart.bullet_left > 0.0
                    || s.kart.xform.grinding_rail;
                let target_fov = if boosting { 72.0 } else { 60.0 };
                let target_roll = s.kart.mag_bank * 0.62
                    + if s.kart.drift_tier > 0 { s.kart.steer_visual * 0.08 } else { 0.0 };
                let target_sway =
                    if s.kart.drift_tier > 0 { -s.kart.steer_visual * 1.15 } else { 0.0 };
                let target_air = (s.kart.air_height * 0.22).clamp(0.0, 2.2);
                let target_uw = if s.kart.xform.underwater { 1.0 } else { 0.0 };
                let k = (8.0 * dt).min(1.0);
                cj.fov_deg += (target_fov - cj.fov_deg) * k;
                cj.roll_rad += (target_roll - cj.roll_rad) * (6.5 * dt).min(1.0);
                cj.sway += (target_sway - cj.sway) * k;
                cj.air_pitch += (target_air - cj.air_pitch) * k;
                cj.underwater_blend += (target_uw - cj.underwater_blend) * (5.0 * dt).min(1.0);
                cj.shake = (cj.shake - dt * 2.4).max(0.0);
            }
        }
        self.tick_driver_anims(dt);
    }

    /// Elevation-aware chase camera with Rear-View / Look Back toggle for `cam_seat`.
    pub fn camera(&self) -> ([f32; 3], [f32; 3]) {
        self.camera_for(self.cam_seat)
    }

    /// Elevation-aware chase camera for any human seat `seat_idx` (`0..4`) in split-screen.
    pub fn camera_for(&self, seat_idx: usize) -> ([f32; 3], [f32; 3]) {
        let f = self.camera_frame_for(seat_idx);
        (f.pos, f.look)
    }

    /// Full dynamic chase-camera frame (FOV punch, bank roll, drift sway, air pitch, hit shake).
    pub fn camera_frame_for(&self, seat_idx: usize) -> CameraFrame {
        let seat = self.seats.get(seat_idx).or(self.seats.first());
        match seat {
            None => CameraFrame {
                pos: [0.0, 8.0, 20.0],
                look: [0.0, 0.0, 0.0],
                up: [0.0, 1.0, 0.0],
                fov_deg: 60.0,
                underwater: 0.0,
            },
            Some(s) => {
                let cj = self.cam_juice.get(seat_idx).copied().unwrap_or_default();
                let (fx, fz) = (s.kart.yaw.sin(), -s.kart.yaw.cos());
                let (rx, rz) = (-fz, fx);
                let boost_pull = if s.kart.boost_left > 0.0
                    || s.kart.star_left > 0.0
                    || s.kart.bullet_left > 0.0
                {
                    1.4
                } else {
                    0.0
                };
                let dist = CAM_DIST + boost_pull;
                let dir = if s.input.look_back { -1.0 } else { 1.0 };
                let shake_t = self.ticks as f32 * 1.9;
                let sx = shake_t.sin() * cj.shake * 0.35;
                let sy = (shake_t * 1.37).cos() * cj.shake * 0.28;
                let pos = [
                    s.kart.x - fx * dist * dir + rx * cj.sway + rx * sx,
                    s.kart.y
                        + CAM_HEIGHT
                        + if s.kart.gliding { 1.2 } else { 0.0 }
                        + cj.air_pitch * 0.45
                        + sy,
                    s.kart.z - fz * dist * dir + rz * cj.sway + rz * sx,
                ];
                let look = [
                    s.kart.x + fx * CAM_LOOK_AHEAD * dir,
                    s.kart.y + 1.0 + cj.air_pitch * 0.25,
                    s.kart.z + fz * CAM_LOOK_AHEAD * dir,
                ];
                // Roll up-vector smoothly around the view forward axis during banked/90° Anti-Grav.
                let roll = cj.roll_rad * dir;
                let (sr, cr) = roll.sin_cos();
                let up = [rx * sr, cr, rz * sr];
                CameraFrame { pos, look, up, fov_deg: cj.fov_deg, underwater: cj.underwater_blend }
            }
        }
    }

    /// Kart world transforms (compatibility helper).
    pub fn kart_transforms(&self) -> Vec<(f32, f32, f32, bool)> {
        self.seats.iter().map(|s| (s.kart.x, s.kart.z, s.kart.yaw, s.ai.is_some())).collect()
    }

    /// Rich per-kart render states (plus Ghost Kart in Time Trials).
    pub fn kart_render_states(&self) -> Vec<KartRenderState> {
        let show_balloons = self.config.mode == GameMode::BalloonBattle;
        let mut states: Vec<KartRenderState> = self
            .seats
            .iter()
            .enumerate()
            .map(|(seat, s)| KartRenderState {
                x: s.kart.x,
                y: s.kart.y,
                z: s.kart.z,
                surface_y: (s.kart.y - s.kart.air_height - s.kart.hop_z),
                air_height: s.kart.air_height + s.kart.hop_z,
                yaw: s.kart.yaw + s.kart.drift_slip_angle,
                seat,
                ai: s.ai.is_some(),
                build: s.build,
                spin: if s.kart.spin_left > 0.0 { s.kart.spin_left * 7.0 } else { 0.0 },
                boost: s.kart.boost_left > 0.0,
                drift_tier: s.kart.drift_tier,
                star: s.kart.star_left > 0.0,
                steer: s.kart.steer_visual,
                gliding: s.kart.gliding,
                in_mag_zone: s.kart.in_mag_zone,
                mag_bank: s.kart.mag_bank,
                wheel_spin: s.kart.xform.wheel_spin,
                wheel_fold: s.kart.xform.wheel_fold,
                propeller_fold: s.kart.xform.propeller_fold,
                propeller_spin: s.kart.xform.propeller_spin,
                susp_pitch: s.kart.xform.susp_pitch,
                susp_roll: s.kart.xform.susp_roll,
                underwater: s.kart.xform.underwater,
                grinding_rail: s.kart.xform.grinding_rail,
                shrunk: s.kart.shrunk_left > 0.0,
                bullet: s.kart.bullet_left > 0.0,
                phantom: s.kart.phantom_left > 0.0,
                trick_anim: s.kart.trick_anim,
                balloons: s.balloons,
                show_balloons,
                primary_item: s.primary.item,
                primary_charges: s.primary.charges,
                trailing: s.trailing,
                is_ghost: false,
                yuu: s.yuu,
                driver_pose: s.kart.xform.driver_anim.pose,
            })
            .collect();
        if self.config.mode == GameMode::TimeTrials {
            if let Some(GhostFrame { x, y, z, yaw }) = self.playback_ghost.sample_at(self.ticks) {
                states.push(KartRenderState {
                    x,
                    y,
                    z,
                    surface_y: y,
                    air_height: 0.0,
                    yaw,
                    seat: 7,
                    ai: false,
                    build: self.config.player_build,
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
                    underwater: false,
                    grinding_rail: false,
                    shrunk: false,
                    bullet: false,
                    phantom: true,
                    trick_anim: 0.0,
                    balloons: 0,
                    show_balloons: false,
                    primary_item: HeldItem::None,
                    primary_charges: 0,
                    trailing: false,
                    is_ghost: true,
                    yuu: self.seats.first().and_then(|s| s.yuu),
                    driver_pose: crate::driver_anim::DriverAnimPose::default(),
                });
            }
        }
        states
    }

    /// Live shell render states: `(x, y, z, kind)`.
    pub fn shell_render_states(&self) -> Vec<(f32, f32, f32, ShellKind)> {
        self.shells.iter().map(|s| (s.x, s.y, s.z, s.kind)).collect()
    }

    /// Live shell 2D positions (compatibility helper).
    pub fn shell_positions(&self) -> Vec<(f32, f32)> {
        self.shells.iter().map(|s| (s.x, s.z)).collect()
    }

    /// Live banana hazard 3D positions.
    pub fn banana_positions(&self) -> Vec<(f32, f32, f32)> {
        self.bananas.iter().map(|b| (b.x, b.y, b.z)).collect()
    }

    /// Live Blast Bomb 3D positions.
    pub fn bomb_positions(&self) -> Vec<(f32, f32, f32, f32)> {
        self.bombs.iter().map(|b| (b.x, b.y, b.z, b.fuse)).collect()
    }

    /// Live expanding Blast / Sonic Horn rings.
    pub fn blast_rings(&self) -> &[BlastRing] {
        &self.blasts
    }

    /// Live collectible coin 3D positions.
    pub fn coin_positions(&self) -> Vec<(f32, f32, f32)> {
        self.coins.iter().filter(|c| c.respawn_left <= 0.0).map(|c| (c.x, c.y, c.z)).collect()
    }

    /// Live moving track hazard 3D positions & radii (surging faster on Lap 3 when enabled).
    pub fn moving_hazard_positions(&self) -> Vec<(f32, f32, f32, f32)> {
        let t = self.ticks as f32 / 60.0;
        let surge = if self.track.lap_variant.lap3_hazard_surge
            && self.seats.iter().any(|s| s.kart.lap >= 2)
        {
            1.35
        } else {
            1.0
        };
        self.track
            .hazard_specs
            .iter()
            .map(|h| {
                let p = self.track.point_at(h.track_s);
                let lane = h.base_lane + (t * h.freq * surge + h.phase).sin() * h.amp;
                (p.x + p.nx * lane, p.y, p.z + p.nz * lane, h.radius)
            })
            .collect()
    }

    /// Live item-box 3D positions with double-box flag.
    pub fn box_positions_3d(&self) -> Vec<(f32, f32, f32, bool)> {
        self.boxes
            .iter()
            .filter(|b| b.respawn_left <= 0.0)
            .map(|b| {
                let p = self.track.point_at(b.track_s);
                (p.x + p.nx * b.lane, p.y, p.z + p.nz * b.lane, b.is_double)
            })
            .collect()
    }

    /// Live item-box 2D positions (compatibility helper).
    pub fn box_positions(&self) -> Vec<(f32, f32)> {
        self.box_positions_3d().into_iter().map(|(x, _, z, _)| (x, z)).collect()
    }
}
