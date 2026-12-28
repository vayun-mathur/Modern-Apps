//! Full MK8D race & battle simulation: 8-racer grid, 4 game modes, double item
//! slots, coins, moving hazards, ghost recording/playback, rear-view camera, and SFX events.

use crate::build_parts::{GameMode, KartBuild, RaceConfig, YUU_DRIVER_ID};
use crate::ghost::GhostTrack;
use crate::items::{
    deal_item_with_rule, tick_bananas_full, tick_bombs, tick_shells_full, AiDriver, Banana,
    BlastBomb, BlastRing, ItemBox, ItemSlot, Shell, BOX_RADIUS, BOX_RESPAWN,
};
use crate::items_ai::ai_should_fire;
use crate::mesh_yuu_driver::YuuDriverTraits;
use crate::physics::{
    resolve_kart_collisions, tick_slipstream, DriveAssists, DriveInput, KartBody, RocketStart,
    SpeedClass,
};
use crate::split_screen::MAX_SPLIT_PLAYERS;
use crate::track::{self, Track};

/// Laps per standard race.
pub const RACE_LAPS: u32 = 3;
/// Default AI seats filling up to an 8-racer grid alongside 1 human.
pub const AI_COUNT: usize = 7;
/// Maximum seats (8-racer grid).
pub const MAX_SEATS: usize = 8;
/// Battle mode round duration in seconds (90s).
pub const BATTLE_DURATION_SECS: f32 = 90.0;
/// Chase-cam base distance behind the kart in metres.
pub const CAM_DIST: f32 = 9.0;
/// Chase-cam height above the track in metres.
pub const CAM_HEIGHT: f32 = 4.2;
/// Chase-cam look-ahead in front of the kart in metres.
pub const CAM_LOOK_AHEAD: f32 = 7.0;

/// SFX event bitflags emitted in telemetry for procedural Android audio.
pub const SFX_COIN: u32 = 1 << 0;
/// Boost whoosh SFX flag.
pub const SFX_BOOST: u32 = 1 << 1;
/// Item box pickup roulette SFX flag.
pub const SFX_ITEM: u32 = 1 << 2;
/// Shell / hazard impact SFX flag.
pub const SFX_SHELL_HIT: u32 = 1 << 3;
/// Sonic Horn blast SFX flag.
pub const SFX_HORN: u32 = 1 << 4;
/// Storm Zap lightning SFX flag.
pub const SFX_LIGHTNING: u32 = 1 << 5;
/// Jump trick / spin boost chime SFX flag.
pub const SFX_TRICK: u32 = 1 << 6;

/// One collectible spinning coin on track or in arena.
#[derive(Debug, Clone)]
pub struct LiveCoin {
    /// World X, Y, Z.
    pub x: f32,
    /// World Y.
    pub y: f32,
    /// World Z.
    pub z: f32,
    /// Seconds until respawn after pickup.
    pub respawn_left: f32,
}

/// One seat: human or AI racer with build, double item slots, and battle stats.
pub struct Seat {
    /// Seat id: human player id or `ai-N`.
    pub id: String,
    /// Physics body.
    pub kart: KartBody,
    /// Visual + physics build (driver, chassis, tires, glider).
    pub build: KartBuild,
    /// Latest human input.
    pub input: DriveInput,
    /// Item button rising-edge latch.
    pub item_held: bool,
    /// Back-throw rising-edge latch.
    pub item_back_held: bool,
    /// True while trailing primary item behind the kart as a rear shield.
    pub trailing: bool,
    /// Primary held item slot.
    pub primary: ItemSlot,
    /// Secondary (next) held item slot.
    pub secondary: ItemSlot,
    /// Remaining balloons in Balloon Battle (`3` at start).
    pub balloons: u8,
    /// Score in Balloon Battle (hits) or Coin Runners (coins).
    pub battle_score: i32,
    /// Optional custom 3D Yuu avatar traits behind the wheel.
    pub yuu: Option<YuuDriverTraits>,
    /// AI brain, present for AI seats only.
    pub ai: Option<AiDriver>,
}

pub use crate::race_render::{KartRenderState, SeatTelemetry};

/// Complete live race or battle simulation.
pub struct Race {
    /// Active 3D circuit or Battle Arena.
    pub track: Track,
    /// Engine speed class.
    pub speed_class: SpeedClass,
    /// Active configuration (mode, difficulty, item rules, assists, build).
    pub config: RaceConfig,
    pub(crate) seats: Vec<Seat>,
    pub(crate) boxes: Vec<ItemBox>,
    pub(crate) shells: Vec<Shell>,
    pub(crate) bananas: Vec<Banana>,
    pub(crate) bombs: Vec<BlastBomb>,
    pub(crate) blasts: Vec<BlastRing>,
    pub(crate) coins: Vec<LiveCoin>,
    /// Recorded ghost keyframes (Time Trials).
    pub recorded_ghost: GhostTrack,
    /// Loaded personal-best ghost for translucent 3D playback (Time Trials).
    pub playback_ghost: GhostTrack,
    /// Remaining seconds in Battle Mode.
    pub battle_time_left: f32,
    /// Accumulated SFX event bitmask since last read.
    pub sfx_events: u32,
    /// Ticks since race start (at 60 Hz).
    pub ticks: u64,
    /// True once race or timed battle finishes.
    pub finished: bool,
    /// Number of simultaneous split-screen human players (`1..=4`).
    pub human_count: usize,
    /// Tick when the first human crossed the finish line in split-screen mode.
    pub first_human_finish_tick: Option<u64>,
    /// Seat index the primary chase camera follows.
    pub cam_seat: usize,
}

impl Race {
    /// New 8-racer race on Sunset Oval at 100cc.
    pub fn new(human_ids: &[String]) -> Self {
        Self::new_configured(human_ids, 0, SpeedClass::Cc100)
    }

    /// New 8-racer race on `track_id` at `speed_class`.
    pub fn new_configured(human_ids: &[String], track_id: usize, speed_class: SpeedClass) -> Self {
        Self::new_with_config(
            human_ids,
            RaceConfig { track_id, speed_class, ..Default::default() },
            GhostTrack::default(),
        )
    }

    /// New race or battle using full [`RaceConfig`] and optional Time Trials ghost.
    pub fn new_with_config(
        human_ids: &[String],
        config: RaceConfig,
        playback_ghost: GhostTrack,
    ) -> Self {
        Self::new_with_config_and_yuus(
            human_ids,
            config,
            playback_ghost,
            &[None; MAX_SPLIT_PLAYERS],
        )
    }

    /// New race or battle with full [`RaceConfig`], optional ghost, and per-seat Yuu avatars (`P1..P4`).
    pub fn new_with_config_and_yuus(
        human_ids: &[String],
        config: RaceConfig,
        playback_ghost: GhostTrack,
        seat_yuus: &[Option<YuuDriverTraits>; MAX_SPLIT_PLAYERS],
    ) -> Self {
        let track = track::track_by_id_mirrored(config.track_id, config.speed_class.is_mirrored());
        let humans = if config.mode == GameMode::TimeTrials {
            human_ids.len().min(1)
        } else {
            human_ids.len().min(MAX_SEATS)
        };
        let ai =
            if config.mode == GameMode::TimeTrials { 0 } else { AI_COUNT.min(MAX_SEATS - humans) };
        let mut seats = Vec::with_capacity(humans + ai);
        let grid = (humans + ai).max(1);
        let mut used_drivers: Vec<u8> = Vec::with_capacity(MAX_SEATS);
        for (i, id) in human_ids.iter().take(humans).enumerate() {
            let mut build = if i == 0 {
                config.player_build
            } else {
                let d_id =
                    crate::race_setup::pick_ai_driver_ids(&used_drivers, 1, config.track_id + i)
                        .into_iter()
                        .next()
                        .unwrap_or((i % crate::build_parts::DRIVERS.len()) as u8);
                KartBuild::for_ai_with_driver(d_id, i)
            };
            let mut yuu = seat_yuus.get(i).copied().flatten();
            if i == 0 && build.is_yuu() && yuu.is_none() {
                yuu = Some(YuuDriverTraits::default());
            } else if i > 0 && yuu.is_some() {
                build.driver_id = YUU_DRIVER_ID;
            }
            if !build.is_yuu() {
                used_drivers.push(build.driver_id);
            }
            seats.push(Self::spawn_seat(
                id.clone(),
                i,
                grid,
                &track,
                build,
                yuu,
                None,
                config.mode,
            ));
        }
        let ai_drivers = crate::race_setup::pick_ai_driver_ids(&used_drivers, ai, config.track_id);
        for n in 0..ai {
            let i = humans + n;
            let driver_id = ai_drivers.get(n).copied().unwrap_or(n as u8);
            let build = KartBuild::for_ai_with_driver(driver_id, n);
            let driver = AiDriver::with_difficulty(n, ai.max(1), config.ai_difficulty);
            seats.push(Self::spawn_seat(
                format!("ai-{n}"),
                i,
                grid,
                &track,
                build,
                None,
                Some(driver),
                config.mode,
            ));
        }

        let boxes = Self::spawn_item_boxes(&track, config);
        let coins = Self::spawn_live_coins(&track);
        Self {
            track,
            speed_class: config.speed_class,
            config,
            seats,
            boxes,
            shells: Vec::new(),
            bananas: Vec::new(),
            bombs: Vec::new(),
            blasts: Vec::new(),
            coins,
            recorded_ghost: GhostTrack::default(),
            playback_ghost,
            battle_time_left: BATTLE_DURATION_SECS,
            sfx_events: 0,
            ticks: 0,
            finished: false,
            human_count: humans.clamp(1, MAX_SPLIT_PLAYERS),
            first_human_finish_tick: None,
            cam_seat: 0,
        }
    }

    /// Seat count (humans + AI).
    pub fn seat_count(&self) -> usize {
        self.seats.len()
    }

    /// Feed one human sample. AI seats and out-of-range seats are ignored.
    pub fn set_input(&mut self, seat: usize, input: DriveInput) {
        if let Some(s) = self.seats.get_mut(seat) {
            if s.ai.is_none() {
                s.input = input;
            }
        }
    }

    /// Apply Rocket Start launch result to seat `seat`.
    pub fn trigger_rocket_start(&mut self, seat: usize, result: RocketStart) {
        if let Some(s) = self.seats.get_mut(seat) {
            s.kart.apply_rocket_start(result);
            if result == RocketStart::Perfect && seat == self.cam_seat {
                self.sfx_events |= SFX_BOOST;
            }
        }
    }

    /// Compatibility helper: fire primary item forward.
    pub fn fire_item(&mut self, si: usize) {
        self.fire_item_dir(si, false);
    }

    /// Index of the seat with this id.
    pub fn seat_of(&self, id: &str) -> Option<usize> {
        self.seats.iter().position(|s| s.id == id)
    }

    /// Advance one tick of `dt` seconds.
    pub fn tick(&mut self, dt: f32) {
        let dt = dt.clamp(0.0, 0.25);
        self.ticks += 1;

        if self.config.mode.is_battle() {
            self.battle_time_left = (self.battle_time_left - dt).max(0.0);
            if self.battle_time_left <= 0.0 {
                self.finished = true;
            }
        }
        for b in &mut self.boxes {
            if b.respawn_left > 0.0 {
                b.respawn_left = (b.respawn_left - dt).max(0.0);
            }
        }
        self.blasts.retain_mut(|r| {
            r.time_left -= dt;
            r.time_left > 0.0
        });

        let order = self.ranked_indices();
        let leader_seat = order.first().copied().unwrap_or(0);
        let leader_progress = self
            .seats
            .get(leader_seat)
            .map(|s| track_progress_key(&self.track, &s.kart))
            .unwrap_or(0.0);
        let seat_count = self.seats.len();

        for (pos, &si) in order.iter().enumerate() {
            let arena_target = if self.track.is_arena { self.arena_ai_target(si) } else { None };
            let (control, fire_fwd, fire_back, kx, kz, prev_boost, prev_trick) = {
                let seat = &mut self.seats[si];
                let mut control = if let Some(ai) = &mut seat.ai {
                    let mut c = if self.track.is_arena {
                        ai.control_arena(&seat.kart, arena_target, self.speed_class, self.ticks)
                    } else {
                        let deficit = leader_progress - track_progress_key(&self.track, &seat.kart);
                        ai.control_on(
                            &self.track,
                            &seat.kart,
                            deficit.max(0.0),
                            self.speed_class,
                            &self.bananas,
                        )
                    };
                    c.item = ai_should_fire(
                        &self.track,
                        &seat.kart,
                        seat.primary.item,
                        pos,
                        self.config.mode,
                        &self.shells,
                        self.ticks,
                    );
                    c
                } else {
                    seat.input
                };
                // Trailing rear shield when holding item_hold; fire on release or tap.
                let trail_capable = seat.primary.item.can_trail() && !seat.primary.is_empty();
                seat.trailing = control.item_hold && trail_capable;
                let fire_fwd = control.item && !seat.item_held && !seat.trailing;
                let fire_back = control.item_back && !seat.item_back_held;
                seat.item_held = control.item;
                seat.item_back_held = control.item_back;
                control.item = false;
                control.item_back = false;
                (
                    control,
                    fire_fwd,
                    fire_back,
                    seat.kart.x,
                    seat.kart.z,
                    seat.kart.boost_left,
                    seat.kart.trick_done,
                )
            };

            let assists = if self.seats[si].ai.is_none() {
                DriveAssists {
                    auto_accel: self.config.auto_accel,
                    smart_steer: self.config.smart_steer,
                }
            } else {
                DriveAssists::default()
            };
            {
                let seat = &mut self.seats[si];
                seat.kart.tick_with_assists(&self.track, self.speed_class, &control, assists, dt);
                if si < self.human_count || si == self.cam_seat {
                    if seat.kart.boost_left > prev_boost + 0.1 {
                        self.sfx_events |= SFX_BOOST;
                    }
                    if seat.kart.trick_done && !prev_trick {
                        self.sfx_events |= SFX_TRICK;
                    }
                }
                if !self.config.mode.is_battle() && seat.kart.lap >= RACE_LAPS {
                    if self.human_count <= 1 {
                        self.finished = true;
                    } else if seat.ai.is_none() && self.first_human_finish_tick.is_none() {
                        self.first_human_finish_tick = Some(self.ticks);
                    }
                }
            }
            if fire_back {
                self.fire_item_dir(si, true);
            } else if fire_fwd {
                self.fire_item_dir(si, false);
            }

            // Item box pickup (Double Item Box fills both slots!).
            let needs_item =
                self.seats[si].primary.is_empty() || self.seats[si].secondary.is_empty();
            if needs_item {
                let mut picked: Option<bool> = None;
                for b in &mut self.boxes {
                    if b.respawn_left > 0.0 {
                        continue;
                    }
                    let p = self.track.point_at(b.track_s);
                    let bx = p.x + p.nx * b.lane;
                    let bz = p.z + p.nz * b.lane;
                    if (kx - bx).hypot(kz - bz) < BOX_RADIUS {
                        picked = Some(b.is_double);
                        b.respawn_left = BOX_RESPAWN;
                        break;
                    }
                }
                if let Some(is_double) = picked {
                    let count = if is_double { 2 } else { 1 };
                    for k in 0..count {
                        let roll = self
                            .ticks
                            .wrapping_mul(37)
                            .wrapping_add(si as u64 * 23)
                            .wrapping_add(k * 59);
                        let item =
                            deal_item_with_rule(pos, seat_count, roll, self.config.item_rule);
                        self.grant_item(si, item);
                    }
                }
            }
        }

        // Pack collisions (with Mag-Track Spin Boosts!) & Slipstream drafting.
        let mut bodies: Vec<KartBody> = self.seats.iter().map(|s| s.kart.clone()).collect();
        let spin_boosted = resolve_kart_collisions(&mut bodies);
        let drafted = tick_slipstream(&mut bodies, dt);
        for (seat, body) in self.seats.iter_mut().zip(bodies) {
            seat.kart = body;
        }
        if spin_boosted.contains(&self.cam_seat) || drafted.contains(&self.cam_seat) {
            self.sfx_events |= SFX_TRICK;
        }

        // Coins, moving hazards, trailed shields, shells, bananas, and blast bombs.
        self.tick_coins(dt);
        self.tick_moving_hazards();
        self.intercept_trailing_shields();

        let karts: Vec<KartBody> = self.seats.iter().map(|s| s.kart.clone()).collect();
        for hit in tick_shells_full(&mut self.shells, &karts, leader_seat, &self.track, dt) {
            if let Some(center) = hit.blast_pos {
                self.blasts.push(BlastRing {
                    x: center[0],
                    y: center[1] + 0.6,
                    z: center[2],
                    max_radius: 9.0,
                    time_left: 0.55,
                    duration: 0.55,
                    color: [0.16, 0.56, 1.0],
                });
            }
            self.record_combat_hit(hit.victim, hit.attacker);
        }
        for (victim, attacker) in tick_bananas_full(&mut self.bananas, &karts, dt) {
            self.record_combat_hit(victim, attacker);
        }
        let (bomb_hits, bomb_blasts) = tick_bombs(&mut self.bombs, &karts, dt);
        for center in bomb_blasts {
            self.blasts.push(BlastRing {
                x: center[0],
                y: center[1] + 0.6,
                z: center[2],
                max_radius: 8.5,
                time_left: 0.50,
                duration: 0.50,
                color: [1.0, 0.52, 0.10],
            });
        }
        for (victim, attacker) in bomb_hits {
            self.record_combat_hit(victim, attacker);
        }

        // Split-screen multiplayer finish + Time Trials ghost recording.
        self.check_split_finish();
        if self.config.mode == GameMode::TimeTrials {
            if let Some(s) = self.seats.first() {
                self.recorded_ghost
                    .record_tick(self.ticks, s.kart.x, s.kart.y, s.kart.z, s.kart.yaw);
            }
        }
    }
}

#[cfg(test)]
pub(crate) use crate::race_setup::progress_key;
pub(crate) use crate::race_setup::{grid_lane, track_lap_fraction, track_progress_key};

#[cfg(test)]
mod race_tests;
