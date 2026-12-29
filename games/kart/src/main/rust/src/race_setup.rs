//! Seat spawning, arena AI target selection, moving-hazard checks, and ranking for [`Race`].

use crate::build_parts::{GameMode, ItemRule, KartBuild, RaceConfig, DRIVERS};
use crate::items::{AiDriver, HeldItem, ItemBox, ItemSlot};
use crate::mesh_yuu_driver::YuuDriverTraits;
use crate::physics::{DriveInput, KartBody};
use crate::race::{Race, Seat, RACE_LAPS};
use crate::track::Track;

/// Iconic Scraplanders roster order used when filling AI grid slots.
const ICONIC_ROSTER_ORDER: [u8; DRIVERS.len()] = [0, 5, 4, 3, 1, 2, 13, 7, 6, 8, 11, 9, 10, 12, 14];

/// Select `count` distinct Scraplanders driver ids (`0..15`), excluding every id in `excluded`.
pub(crate) fn pick_ai_driver_ids(excluded: &[u8], count: usize, seed: usize) -> Vec<u8> {
    let mut picked = Vec::with_capacity(count);
    let len = ICONIC_ROSTER_ORDER.len();
    let offset = seed % len;
    for step in 0..len {
        if picked.len() >= count {
            break;
        }
        let id = ICONIC_ROSTER_ORDER[(offset + step) % len];
        if !excluded.contains(&id) && !picked.contains(&id) {
            picked.push(id);
        }
    }
    picked
}

impl Race {
    pub(crate) fn spawn_item_boxes(track: &Track, config: RaceConfig) -> Vec<ItemBox> {
        let mut boxes = Vec::new();
        if config.item_rule == ItemRule::NoItems || config.mode == GameMode::TimeTrials {
            return boxes;
        }
        let lane_span =
            if track.is_arena { 12.0 } else { (track.half_width * 0.48).clamp(3.2, 4.6) };
        for (row_idx, &row_s) in track.box_rows.iter().enumerate() {
            // Strategic Double Item Boxes: outside high-risk/high-value line or center alternating by row.
            let double_col = match row_idx % 3 {
                0 => 1, // center lane
                1 => 2, // outer-right high-value line
                _ => 0, // outer-left high-value line
            };
            for (col_idx, lane) in [-lane_span, 0.0, lane_span].into_iter().enumerate() {
                let is_double = col_idx == double_col;
                boxes.push(ItemBox { track_s: row_s, lane, is_double, respawn_left: 0.0 });
            }
        }
        // Bonus strategic Double Item Boxes rewarding split-path branches!
        if !track.is_arena {
            for branch in &track.splits {
                let mid_s = track.wrap_s(0.5 * (branch.start_s + branch.end_s));
                if let Some(lat) = branch.lateral_at(mid_s) {
                    boxes.push(ItemBox {
                        track_s: mid_s,
                        lane: lat,
                        is_double: true,
                        respawn_left: 0.0,
                    });
                }
            }
        }
        boxes
    }
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn spawn_seat(
        id: String,
        grid_idx: usize,
        grid_size: usize,
        track: &Track,
        build: KartBuild,
        yuu: Option<YuuDriverTraits>,
        ai: Option<AiDriver>,
        mode: GameMode,
    ) -> Seat {
        let mut kart = if track.is_arena {
            let angle = 2.0 * std::f32::consts::PI * (grid_idx as f32 / grid_size.max(1) as f32);
            let r = track.arena_radius * 0.55;
            let mut k = KartBody::spawn_on(track, 0.0, 0.0);
            k.x = r * angle.cos();
            k.z = r * angle.sin();
            k.y = 0.0;
            k.yaw = (-k.x).atan2(k.z);
            k
        } else {
            let lane = crate::race::grid_lane(grid_idx, grid_size);
            let ahead = 8.0 + (grid_idx as f32) * 5.0;
            KartBody::spawn_on(track, ahead, lane)
        };
        kart.stats = build.stats();
        let primary = if mode == GameMode::TimeTrials {
            ItemSlot::new(HeldItem::TripleMushroom)
        } else {
            ItemSlot::default()
        };
        Seat {
            id,
            kart,
            build,
            input: DriveInput::default(),
            item_held: false,
            item_back_held: false,
            trailing: false,
            primary,
            secondary: ItemSlot::default(),
            balloons: 3,
            battle_score: 0,
            yuu,
            ai,
        }
    }

    pub(crate) fn tick_moving_hazards(&mut self) {
        let hazards = self.moving_hazard_positions();
        let mut struck = Vec::new();
        for (hx, _, hz, r) in hazards {
            for (si, s) in self.seats.iter().enumerate() {
                if (s.kart.x - hx).hypot(s.kart.z - hz) < r + 0.8 {
                    struck.push(si);
                }
            }
        }
        for si in struck {
            self.record_combat_hit(si, si);
        }
    }

    pub(crate) fn arena_ai_target(&self, si: usize) -> Option<(f32, f32)> {
        let me = self.seats.get(si)?;
        if self.config.mode == GameMode::CoinRunners {
            return self
                .coins
                .iter()
                .filter(|c| c.respawn_left <= 0.0)
                .min_by(|a, b| {
                    let da = (a.x - me.kart.x).hypot(a.z - me.kart.z);
                    let db = (b.x - me.kart.x).hypot(b.z - me.kart.z);
                    da.partial_cmp(&db).unwrap_or(std::cmp::Ordering::Equal)
                })
                .map(|c| (c.x, c.z));
        }
        self.seats
            .iter()
            .enumerate()
            .filter(|(i, _)| *i != si)
            .min_by(|(_, a), (_, b)| {
                let da = (a.kart.x - me.kart.x).hypot(a.kart.z - me.kart.z);
                let db = (b.kart.x - me.kart.x).hypot(b.kart.z - me.kart.z);
                da.partial_cmp(&db).unwrap_or(std::cmp::Ordering::Equal)
            })
            .map(|(_, s)| (s.kart.x, s.kart.z))
    }

    pub(crate) fn ranked_indices(&self) -> Vec<usize> {
        let mut order: Vec<usize> = (0..self.seats.len()).collect();
        if self.config.mode.is_battle() {
            order.sort_by(|&a, &b| {
                self.seats[b]
                    .battle_score
                    .cmp(&self.seats[a].battle_score)
                    .then_with(|| self.seats[b].balloons.cmp(&self.seats[a].balloons))
            });
        } else {
            order.sort_by(|&a, &b| {
                track_progress_key(&self.track, &self.seats[b].kart)
                    .partial_cmp(&track_progress_key(&self.track, &self.seats[a].kart))
                    .unwrap_or(std::cmp::Ordering::Equal)
            });
        }
        order
    }

    pub(crate) fn check_split_finish(&mut self) {
        if self.config.mode.is_battle() || self.human_count <= 1 {
            return;
        }
        let humans_done =
            self.seats.iter().filter(|s| s.ai.is_none()).all(|s| s.kart.lap >= RACE_LAPS);
        let grace_done =
            self.first_human_finish_tick.is_some_and(|t| self.ticks.saturating_sub(t) >= 600);
        if humans_done || grace_done {
            self.finished = true;
        }
    }

    /// True when seat `si` is currently inside an active final-stretch [`crate::track::HiddenPlacementZone`].
    /// Always `false` in Battle Arenas, Time Trials, or once the racer has crossed the finish line.
    pub(crate) fn is_placement_hidden(&self, si: usize) -> bool {
        if self.track.is_arena
            || self.config.mode.is_battle()
            || self.config.mode == GameMode::TimeTrials
        {
            return false;
        }
        let Some(s) = self.seats.get(si) else {
            return false;
        };
        if s.kart.lap >= RACE_LAPS {
            return false;
        }
        self.track.in_hidden_placement_zone(s.kart.track_s, s.kart.lap, RACE_LAPS)
    }

    /// Step physics-driven articulated [`crate::driver_anim::DriverAnimPose`] for every racer.
    pub(crate) fn tick_driver_anims(&mut self, dt: f32) {
        let order = self.ranked_indices();
        let mut ranks = [1u8; crate::race::MAX_SEATS];
        for (pos, &si) in order.iter().enumerate() {
            if let Some(slot) = ranks.get_mut(si) {
                *slot = (pos + 1).min(8) as u8;
            }
        }
        let race_time = self.ticks as f32 / 60.0;
        let battle_done = self.config.mode.is_battle() && self.finished;
        for (si, s) in self.seats.iter_mut().enumerate() {
            let finished =
                battle_done || (!self.config.mode.is_battle() && s.kart.lap >= RACE_LAPS);
            let input = crate::driver_anim::DriverAnimInput {
                steer: s.kart.steer_visual,
                drift_dir: s.kart.xform.drift_dir,
                drift_slip: s.kart.drift_slip_angle,
                drift_tier: s.kart.drift_tier,
                speed: s.kart.speed,
                boost_timer: s.kart.boost_left.max(s.kart.star_left).max(s.kart.bullet_left),
                boost_pitch: s.kart.boost_pitch,
                airborne: s.kart.air_height > 0.12 || s.kart.gliding,
                trick_timer: s.kart.trick_anim,
                hit_timer: s.kart.spin_left,
                item_throw_timer: s.kart.xform.item_throw_timer,
                item_throw_back: s.kart.xform.item_throw_back,
                look_back: s.input.look_back,
                finished,
                rank: ranks.get(si).copied().unwrap_or(1),
                race_time,
            };
            let _ = s.kart.xform.driver_anim.update(input, dt);
        }
    }
}

pub(crate) fn lap_fraction(track_len: f32, k: &KartBody) -> f32 {
    let frac = k.track_s / track_len;
    if !k.passed_half && frac >= 0.5 {
        frac - 1.0
    } else {
        frac
    }
}

pub(crate) fn progress_key(track_len: f32, k: &KartBody) -> f32 {
    k.lap as f32 + lap_fraction(track_len, k)
}

/// Per-lap `0..=1` progress fraction for HUD display, handling both Circuits and Point-to-Point runs.
pub(crate) fn track_lap_fraction(track: &Track, k: &KartBody) -> f32 {
    if track.is_point_to_point() {
        if k.lap >= RACE_LAPS {
            return 1.0;
        }
        let total_laps = (k.track_s / track.length.max(1e-4)) * RACE_LAPS as f32;
        (total_laps - k.lap as f32).clamp(0.0, 1.0)
    } else {
        lap_fraction(track.length, k)
    }
}

/// Strictly monotonic race ranking key across both 3-lap Circuits and 3-part Point-to-Point runs.
pub(crate) fn track_progress_key(track: &Track, k: &KartBody) -> f32 {
    if track.is_point_to_point() {
        let base = (k.track_s / track.length.max(1e-4)) * RACE_LAPS as f32;
        if k.lap >= RACE_LAPS {
            RACE_LAPS as f32 + base
        } else {
            base
        }
    } else {
        progress_key(track.length, k)
    }
}

/// Real-world arc distance in metres that `racer` trails behind `leader` (clamped `>= 0.0`).
pub(crate) fn distance_behind_first_m(track: &Track, leader: &KartBody, racer: &KartBody) -> f32 {
    if track.is_arena {
        return (leader.x - racer.x).hypot(leader.z - racer.z).max(0.0);
    }
    let lap_len = if track.is_point_to_point() {
        track.length / (RACE_LAPS.max(1) as f32)
    } else {
        track.length
    };
    let delta_laps = track_progress_key(track, leader) - track_progress_key(track, racer);
    (delta_laps * lap_len).max(0.0)
}

pub(crate) fn grid_lane(i: usize, _grid: usize) -> f32 {
    if i % 2 == 0 {
        -3.0
    } else {
        3.0
    }
}
