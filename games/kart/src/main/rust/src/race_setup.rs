//! Seat spawning, arena AI target selection, moving-hazard checks, and ranking for [`Race`].

use crate::build_parts::{GameMode, KartBuild};
use crate::items::{AiDriver, HeldItem, ItemSlot};
use crate::physics::{DriveInput, KartBody};
use crate::race::{progress_key, Race, Seat};
use crate::track::Track;

impl Race {
    pub(crate) fn spawn_seat(
        id: String,
        grid_idx: usize,
        grid_size: usize,
        track: &Track,
        build: KartBuild,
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
            let len = self.track.length;
            order.sort_by(|&a, &b| {
                progress_key(len, &self.seats[b].kart)
                    .partial_cmp(&progress_key(len, &self.seats[a].kart))
                    .unwrap_or(std::cmp::Ordering::Equal)
            });
        }
        order
    }
}
