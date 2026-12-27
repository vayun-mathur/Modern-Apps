//! The race: multi-track circuits, speed classes, seats, laps, items, AI, and chase cam.
//!
//! The Kotlin loop owns the tick cadence (one `tick_and_render` per frame);
//! this module owns everything inside it. AI seats (`ai-N`) mirror the
//! placeholder's shape (`playerIds` humans first, then AI), so standings JSON
//! reads the same whichever engine backs the race.

use crate::items::{
    deal_item_weighted, tick_bananas, tick_shells_on, AiDriver, Banana, HeldItem, ItemBox, Shell,
    BANANA_LIFE, BOX_RADIUS, BOX_RESPAWN, SHELL_LIFE,
};
use crate::physics::{resolve_kart_collisions, DriveInput, KartBody, SpeedClass};
use crate::track::{self, Track};

/// Laps per race. Mirrors the placeholder and the ViewModel's `RACE_LAPS`.
pub const RACE_LAPS: u32 = 3;
/// AI seats per race. Mirrors the placeholder's `aiCount = 3`.
pub const AI_COUNT: usize = 3;
/// Maximum seats (humans + AI). Mirrors the controller protocol's 8.
pub const MAX_SEATS: usize = 8;
/// Chase-cam base distance behind the kart in metres.
pub const CAM_DIST: f32 = 9.0;
/// Chase-cam height above the track in metres.
pub const CAM_HEIGHT: f32 = 4.2;
/// Chase-cam look-ahead in front of the kart in metres.
pub const CAM_LOOK_AHEAD: f32 = 7.0;

/// One seat: a human's latest input, or an AI driver.
pub struct Seat {
    /// Seat id: a human player id or `ai-N`.
    pub id: String,
    /// The body on track.
    pub kart: KartBody,
    /// Latest human input (ignored for AI seats).
    pub input: DriveInput,
    /// Item button state last tick: the rising-edge latch for firing.
    pub item_held: bool,
    /// What this seat is holding.
    pub held: HeldItem,
    /// The AI brain, present for `ai-N` seats only.
    pub ai: Option<AiDriver>,
}

/// Per-frame visual state of one kart for `mesh::build_kart_mesh`.
#[derive(Debug, Clone, Copy)]
#[allow(missing_docs)]
pub struct KartRenderState {
    pub x: f32,
    pub y: f32,
    pub z: f32,
    pub yaw: f32,
    pub seat: usize,
    pub ai: bool,
    pub spin: f32,
    pub boost: bool,
    pub drift_tier: u8,
    pub star: bool,
    pub steer: f32,
}

/// Per-seat telemetry snapshot for the HUD and minimap.
#[derive(Debug, Clone)]
#[allow(missing_docs)]
pub struct SeatTelemetry {
    pub player: String,
    pub lap: u32,
    pub progress: f32,
    pub place: usize,
    pub speed_kmh: u32,
    pub item: &'static str,
    pub drift_charge: f32,
    pub drift_tier: u8,
    pub boost: bool,
    pub star: bool,
    pub wrong_way: bool,
    pub mx: f32,
    pub mz: f32,
}

/// The whole race. Tick with [`Race::tick`]; read with [`Race::standings`] / [`Race::telemetry`].
pub struct Race {
    /// Active 3D circuit.
    pub track: Track,
    /// Engine speed class (50cc / 100cc / 150cc).
    pub speed_class: SpeedClass,
    seats: Vec<Seat>,
    boxes: Vec<ItemBox>,
    shells: Vec<Shell>,
    bananas: Vec<Banana>,
    /// Ticks since race start (at 60 Hz: 3600 is one minute).
    pub ticks: u64,
    /// True once any kart has finished `RACE_LAPS`.
    pub finished: bool,
    /// Seat index the chase camera follows (the local human, else seat 0).
    pub cam_seat: usize,
}

impl Race {
    /// New race on Sunset Oval at 100cc (compatibility helper).
    pub fn new(human_ids: &[String]) -> Self {
        Self::new_configured(human_ids, 0, SpeedClass::Cc100)
    }

    /// New race on `track_id` at `speed_class`: `human_ids` take the front grid,
    /// AI fills the rest up to `MAX_SEATS`.
    pub fn new_configured(human_ids: &[String], track_id: usize, speed_class: SpeedClass) -> Self {
        let track = track::track_by_id(track_id);
        let humans = human_ids.len().min(MAX_SEATS);
        let ai = AI_COUNT.min(MAX_SEATS - humans);
        let mut seats = Vec::with_capacity(humans + ai);
        let grid = (humans + ai).max(1);
        for (i, id) in human_ids.iter().take(humans).enumerate() {
            let lane = grid_lane(i, grid);
            let ahead = 8.0 + (i as f32) * 6.0;
            seats.push(Seat {
                id: id.clone(),
                kart: KartBody::spawn_on(&track, ahead, lane),
                input: DriveInput::default(),
                item_held: false,
                held: HeldItem::None,
                ai: None,
            });
        }
        for n in 0..ai {
            let i = humans + n;
            let lane = grid_lane(i, grid);
            let ahead = 8.0 + (i as f32) * 6.0;
            seats.push(Seat {
                id: format!("ai-{n}"),
                kart: KartBody::spawn_on(&track, ahead, lane),
                input: DriveInput::default(),
                item_held: false,
                held: HeldItem::None,
                ai: Some(AiDriver::new(n, ai.max(1))),
            });
        }
        // Populate 3-box rows across the track at each configured row station.
        let mut boxes = Vec::with_capacity(track.box_rows.len() * 3);
        let lane_span = (track.half_width * 0.48).clamp(3.2, 4.6);
        for &row_s in &track.box_rows {
            for lane in [-lane_span, 0.0, lane_span] {
                boxes.push(ItemBox { track_s: row_s, lane, respawn_left: 0.0 });
            }
        }
        Self {
            track,
            speed_class,
            seats,
            boxes,
            shells: Vec::new(),
            bananas: Vec::new(),
            ticks: 0,
            finished: false,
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

    /// Index of the seat with this id, if it is racing.
    pub fn seat_of(&self, id: &str) -> Option<usize> {
        self.seats.iter().position(|s| s.id == id)
    }

    /// Advance one tick of `dt` seconds: karts, boxes, collisions, shells, bananas, laps.
    pub fn tick(&mut self, dt: f32) {
        let dt = dt.clamp(0.0, 0.25);
        self.ticks += 1;
        for b in &mut self.boxes {
            if b.respawn_left > 0.0 {
                b.respawn_left = (b.respawn_left - dt).max(0.0);
            }
        }

        let track_len = self.track.length;
        let mut order: Vec<usize> = (0..self.seats.len()).collect();
        order.sort_by(|&a, &b| {
            progress_key(track_len, &self.seats[b].kart)
                .partial_cmp(&progress_key(track_len, &self.seats[a].kart))
                .unwrap_or(std::cmp::Ordering::Equal)
        });
        let leader_progress =
            order.first().map(|&si| progress_key(track_len, &self.seats[si].kart)).unwrap_or(0.0);

        let seat_count = self.seats.len();
        for (pos, &si) in order.iter().enumerate() {
            let (control, should_fire, held_item, kx, kz) = {
                let seat = &mut self.seats[si];
                let mut control = if let Some(ai) = &mut seat.ai {
                    let deficit = leader_progress - progress_key(track_len, &seat.kart);
                    let mut c = ai.control_on(
                        &self.track,
                        &seat.kart,
                        deficit.max(0.0),
                        self.speed_class,
                        &self.bananas,
                    );
                    c.item = ai_should_fire(&self.track, seat, pos, self.ticks);
                    c
                } else {
                    seat.input
                };
                let fire = control.item && !seat.item_held;
                seat.item_held = control.item;
                control.item = false;
                (control, fire, seat.held, seat.kart.x, seat.kart.z)
            };
            {
                let seat = &mut self.seats[si];
                seat.kart.tick_on(&self.track, self.speed_class, &control, dt);
                if seat.kart.lap >= RACE_LAPS {
                    self.finished = true;
                }
            }
            if should_fire {
                self.fire_item(si);
            }
            if held_item == HeldItem::None {
                for b in &mut self.boxes {
                    if b.respawn_left > 0.0 {
                        continue;
                    }
                    let p = self.track.point_at(b.track_s);
                    let bx = p.x + p.nx * b.lane;
                    let bz = p.z + p.nz * b.lane;
                    if (kx - bx).hypot(kz - bz) < BOX_RADIUS {
                        let roll = self.ticks.wrapping_mul(37).wrapping_add(si as u64 * 23);
                        self.seats[si].held = deal_item_weighted(pos, seat_count, roll);
                        b.respawn_left = BOX_RESPAWN;
                        break;
                    }
                }
            }
        }

        // Elastic kart-to-kart collisions & Star ramming.
        let mut bodies: Vec<KartBody> = self.seats.iter().map(|s| s.kart.clone()).collect();
        resolve_kart_collisions(&mut bodies);
        for (seat, body) in self.seats.iter_mut().zip(bodies) {
            seat.kart = body;
        }

        let karts: Vec<KartBody> = self.seats.iter().map(|s| s.kart.clone()).collect();
        for hit in tick_shells_on(&mut self.shells, &karts, &self.track, dt) {
            if let Some(s) = self.seats.get_mut(hit) {
                s.kart.spin();
            }
        }
        for hit in tick_bananas(&mut self.bananas, &karts, dt) {
            if let Some(s) = self.seats.get_mut(hit) {
                s.kart.spin();
            }
        }
    }

    /// Fire seat `si`'s held item (no-op when empty).
    fn fire_item(&mut self, si: usize) {
        let seat = match self.seats.get_mut(si) {
            Some(s) => s,
            None => return,
        };
        match seat.held {
            HeldItem::None => {}
            HeldItem::Mushroom => {
                seat.kart.boost_now();
                seat.held = HeldItem::None;
            }
            HeldItem::GreenShell => {
                let (x, y, z, yaw, s) =
                    (seat.kart.x, seat.kart.y, seat.kart.z, seat.kart.yaw, seat.kart.track_s);
                self.shells.push(Shell {
                    owner: si,
                    x: x + yaw.sin() * 3.0,
                    y,
                    z: z - yaw.cos() * 3.0,
                    yaw,
                    track_s: s,
                    homing: false,
                    bounces_left: 2,
                    life: SHELL_LIFE,
                    grace: 0.5,
                });
                seat.held = HeldItem::None;
            }
            HeldItem::RedShell => {
                let (x, y, z, yaw, s) =
                    (seat.kart.x, seat.kart.y, seat.kart.z, seat.kart.yaw, seat.kart.track_s);
                self.shells.push(Shell {
                    owner: si,
                    x: x + yaw.sin() * 3.0,
                    y,
                    z: z - yaw.cos() * 3.0,
                    yaw,
                    track_s: s,
                    homing: true,
                    bounces_left: 0,
                    life: SHELL_LIFE,
                    grace: 0.5,
                });
                seat.held = HeldItem::None;
            }
            HeldItem::Banana => {
                let (x, y, z, yaw) = (seat.kart.x, seat.kart.y, seat.kart.z, seat.kart.yaw);
                self.bananas.push(Banana {
                    owner: si,
                    x: x - yaw.sin() * 3.2,
                    y,
                    z: z + yaw.cos() * 3.2,
                    life: BANANA_LIFE,
                    grace: 0.8,
                });
                seat.held = HeldItem::None;
            }
            HeldItem::Star => {
                seat.kart.activate_star();
                seat.held = HeldItem::None;
            }
        }
    }

    /// Standings: `(seat id, lap, 0..1 lap progress)`, leaders first.
    pub fn standings(&self) -> Vec<(String, u32, f32)> {
        self.telemetry().into_iter().map(|t| (t.player, t.lap, t.progress)).collect()
    }

    /// Full ordered telemetry snapshot for the HUD & minimap.
    pub fn telemetry(&self) -> Vec<SeatTelemetry> {
        let len = self.track.length;
        let mut ranked: Vec<(usize, f32)> =
            self.seats.iter().enumerate().map(|(i, s)| (i, progress_key(len, &s.kart))).collect();
        ranked.sort_by(|a, b| b.1.partial_cmp(&a.1).unwrap_or(std::cmp::Ordering::Equal));
        ranked
            .into_iter()
            .enumerate()
            .map(|(idx, (si, _))| {
                let s = &self.seats[si];
                let (mx, mz) = self.track.normalize_minimap(s.kart.x, s.kart.z);
                SeatTelemetry {
                    player: s.id.clone(),
                    lap: s.kart.lap.min(RACE_LAPS),
                    progress: lap_fraction(len, &s.kart).clamp(0.0, 1.0),
                    place: idx + 1,
                    speed_kmh: s.kart.speed_kmh(),
                    item: s.held.as_str(),
                    drift_charge: s.kart.drift_charge_ratio(),
                    drift_tier: s.kart.drift_tier,
                    boost: s.kart.boost_left > 0.0,
                    star: s.kart.star_left > 0.0,
                    wrong_way: s.kart.wrong_way,
                    mx,
                    mz,
                }
            })
            .collect()
    }

    /// Winner once finished: the first across the line.
    pub fn winner(&self) -> Option<String> {
        if !self.finished {
            return None;
        }
        self.standings().first().map(|(id, _, _)| id.clone())
    }

    /// Elevation-aware dynamic chase camera for the followed kart.
    pub fn camera(&self) -> ([f32; 3], [f32; 3]) {
        let seat = self.seats.get(self.cam_seat).or(self.seats.first());
        match seat {
            None => ([0.0, 8.0, 20.0], [0.0, 0.0, 0.0]),
            Some(s) => {
                let (fx, fz) = (s.kart.yaw.sin(), -s.kart.yaw.cos());
                let boost_pull =
                    if s.kart.boost_left > 0.0 || s.kart.star_left > 0.0 { 1.3 } else { 0.0 };
                let dist = CAM_DIST + boost_pull;
                let pos = [s.kart.x - fx * dist, s.kart.y + CAM_HEIGHT, s.kart.z - fz * dist];
                let look = [
                    s.kart.x + fx * CAM_LOOK_AHEAD,
                    s.kart.y + 1.0,
                    s.kart.z + fz * CAM_LOOK_AHEAD,
                ];
                (pos, look)
            }
        }
    }

    /// Kart world transforms: `(x, z, yaw, is_ai)` (compatibility helper).
    pub fn kart_transforms(&self) -> Vec<(f32, f32, f32, bool)> {
        self.seats.iter().map(|s| (s.kart.x, s.kart.z, s.kart.yaw, s.ai.is_some())).collect()
    }

    /// Rich per-kart render states for the 3D renderer.
    pub fn kart_render_states(&self) -> Vec<KartRenderState> {
        self.seats
            .iter()
            .enumerate()
            .map(|(seat, s)| KartRenderState {
                x: s.kart.x,
                y: s.kart.y,
                z: s.kart.z,
                yaw: s.kart.yaw,
                seat,
                ai: s.ai.is_some(),
                spin: if s.kart.spin_left > 0.0 { s.kart.spin_left * 7.0 } else { 0.0 },
                boost: s.kart.boost_left > 0.0,
                drift_tier: s.kart.drift_tier,
                star: s.kart.star_left > 0.0,
                steer: s.kart.steer_visual,
            })
            .collect()
    }

    /// Live shell render states: `(x, y, z, homing)`.
    pub fn shell_render_states(&self) -> Vec<(f32, f32, f32, bool)> {
        self.shells.iter().map(|s| (s.x, s.y, s.z, s.homing)).collect()
    }

    /// Live shell 2D positions (compatibility helper).
    pub fn shell_positions(&self) -> Vec<(f32, f32)> {
        self.shells.iter().map(|s| (s.x, s.z)).collect()
    }

    /// Live banana hazard 3D positions.
    pub fn banana_positions(&self) -> Vec<(f32, f32, f32)> {
        self.bananas.iter().map(|b| (b.x, b.y, b.z)).collect()
    }

    /// Live item-box 3D positions.
    pub fn box_positions_3d(&self) -> Vec<(f32, f32, f32)> {
        self.boxes
            .iter()
            .filter(|b| b.respawn_left <= 0.0)
            .map(|b| {
                let p = self.track.point_at(b.track_s);
                (p.x + p.nx * b.lane, p.y, p.z + p.nz * b.lane)
            })
            .collect()
    }

    /// Live item-box 2D positions (compatibility helper).
    pub fn box_positions(&self) -> Vec<(f32, f32)> {
        self.box_positions_3d().into_iter().map(|(x, _, z)| (x, z)).collect()
    }
}

/// Smart AI item usage decision.
fn ai_should_fire(track: &Track, seat: &Seat, pos: usize, ticks: u64) -> bool {
    match seat.held {
        HeldItem::None => false,
        HeldItem::Star => true,
        HeldItem::Mushroom => {
            let p = track.point_at(seat.kart.track_s);
            track::heading_error(seat.kart.yaw, &p).abs() < 0.14
        }
        HeldItem::RedShell | HeldItem::GreenShell => pos > 0 && ticks % 45 == 0,
        HeldItem::Banana => ticks % 90 == 0,
    }
}

fn lap_fraction(track_len: f32, k: &KartBody) -> f32 {
    let frac = k.track_s / track_len;
    if !k.passed_half && frac >= 0.5 {
        frac - 1.0
    } else {
        frac
    }
}

fn progress_key(track_len: f32, k: &KartBody) -> f32 {
    k.lap as f32 + lap_fraction(track_len, k)
}

fn grid_lane(i: usize, _grid: usize) -> f32 {
    if i % 2 == 0 {
        -3.0
    } else {
        3.0
    }
}

#[cfg(test)]
mod race_tests;
