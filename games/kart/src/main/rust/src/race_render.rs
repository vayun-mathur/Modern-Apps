//! Render-state, camera, telemetry, and dynamic obstacle queries for [`Race`].

use crate::build_parts::{GameMode, KartBuild};
use crate::ghost::GhostFrame;
use crate::items::{BlastRing, HeldItem, ShellKind};
use crate::mesh_yuu_driver::YuuDriverTraits;
use crate::race::{Race, CAM_DIST, CAM_HEIGHT, CAM_LOOK_AHEAD, RACE_LAPS};

/// Per-frame visual state of one kart for `mesh_kart::build_kart_mesh`.
#[derive(Debug, Clone, Copy)]
#[allow(missing_docs)]
pub struct KartRenderState {
    pub x: f32,
    pub y: f32,
    pub z: f32,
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

    /// Elevation-aware chase camera with Rear-View / Look Back toggle for `cam_seat`.
    pub fn camera(&self) -> ([f32; 3], [f32; 3]) {
        self.camera_for(self.cam_seat)
    }

    /// Elevation-aware chase camera for any human seat `seat_idx` (`0..4`) in split-screen.
    pub fn camera_for(&self, seat_idx: usize) -> ([f32; 3], [f32; 3]) {
        let seat = self.seats.get(seat_idx).or(self.seats.first());
        match seat {
            None => ([0.0, 8.0, 20.0], [0.0, 0.0, 0.0]),
            Some(s) => {
                let (fx, fz) = (s.kart.yaw.sin(), -s.kart.yaw.cos());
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
                let pos = [
                    s.kart.x - fx * dist * dir,
                    s.kart.y + CAM_HEIGHT + if s.kart.gliding { 1.2 } else { 0.0 },
                    s.kart.z - fz * dist * dir,
                ];
                let look = [
                    s.kart.x + fx * CAM_LOOK_AHEAD * dir,
                    s.kart.y + 1.0,
                    s.kart.z + fz * CAM_LOOK_AHEAD * dir,
                ];
                (pos, look)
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
                yaw: s.kart.yaw,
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
            })
            .collect();
        if self.config.mode == GameMode::TimeTrials {
            if let Some(GhostFrame { x, y, z, yaw }) = self.playback_ghost.sample_at(self.ticks) {
                states.push(KartRenderState {
                    x,
                    y,
                    z,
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
