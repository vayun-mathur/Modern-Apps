//! Item firing, Double Item Slot management, trailing rear shields, Sonic Horn
//! counter-play (destroying incoming Blue Leader Shells!), coins, and moving hazards.

use crate::build_parts::GameMode;
use crate::items::{
    deal_double_item_pair, deal_item_for_distance, Banana, BlastBomb, BlastRing, HeldItem,
    ItemSlot, Shell, ShellKind, BANANA_LIFE, BLUE_SHELL_LIFE, BOMB_FUSE, BOX_RADIUS, BOX_RESPAWN,
    SHELL_LIFE, SONIC_HORN_RADIUS,
};
use crate::physics::{GOLDEN_BOOST_WINDOW, MAX_RACE_COINS};
use crate::race::{
    LiveCoin, Race, SFX_BOOST, SFX_COIN, SFX_HORN, SFX_ITEM, SFX_LIGHTNING, SFX_SHELL_HIT,
};

impl Race {
    /// Check item-box collision for seat `si` and deal placement + distance-weighted single/double items.
    pub(crate) fn try_pickup_item_box(
        &mut self,
        si: usize,
        pos: usize,
        leader_seat: usize,
        kx: f32,
        kz: f32,
    ) {
        let needs_item = self.seats[si].primary.is_empty() || self.seats[si].secondary.is_empty();
        if !needs_item {
            return;
        }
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
        let Some(is_double) = picked else {
            return;
        };
        let rank_1based = pos + 1;
        let dist_m = if si == leader_seat {
            0.0
        } else {
            crate::race_setup::distance_behind_first_m(
                &self.track,
                &self.seats[leader_seat].kart,
                &self.seats[si].kart,
            )
        };
        let elapsed_s = self.ticks as f32 / 60.0;
        let roll =
            self.ticks.wrapping_mul(37).wrapping_add(si as u64 * 23).wrapping_add(pos as u64 * 11);
        let has_coin = self.seats[si].primary.item == HeldItem::KadoToken;
        if is_double {
            let (first, second) =
                deal_double_item_pair(rank_1based, dist_m, elapsed_s, roll, self.config.item_rule);
            let first_eff = if has_coin && first == HeldItem::KadoToken {
                deal_item_for_distance(
                    rank_1based,
                    dist_m,
                    elapsed_s,
                    roll.wrapping_add(7),
                    self.config.item_rule,
                    true,
                )
            } else {
                first
            };
            self.grant_item(si, first_eff);
            self.grant_item(si, second);
        } else {
            let item = deal_item_for_distance(
                rank_1based,
                dist_m,
                elapsed_s,
                roll,
                self.config.item_rule,
                has_coin,
            );
            self.grant_item(si, item);
        }
    }

    /// Deal an item into seat `si`'s double-slot inventory (primary first, then secondary).
    pub(crate) fn grant_item(&mut self, si: usize, item: HeldItem) {
        if item == HeldItem::None {
            return;
        }
        if let Some(seat) = self.seats.get_mut(si) {
            if seat.primary.is_empty() {
                seat.primary = ItemSlot::new(item);
            } else if seat.secondary.is_empty() {
                seat.secondary = ItemSlot::new(item);
            }
            if si == self.cam_seat {
                self.sfx_events |= SFX_ITEM;
            }
        }
    }

    /// Shift secondary item into primary when primary empties.
    pub(crate) fn shift_slots(&mut self, si: usize) {
        if let Some(seat) = self.seats.get_mut(si) {
            if seat.primary.is_empty() && !seat.secondary.is_empty() {
                seat.primary = seat.secondary;
                seat.secondary = ItemSlot::default();
            }
        }
    }

    /// Consume one charge of seat `si`'s primary item and shift secondary if depleted.
    fn consume_primary(&mut self, si: usize) {
        if let Some(seat) = self.seats.get_mut(si) {
            seat.primary.charges = seat.primary.charges.saturating_sub(1);
            if seat.primary.charges == 0 {
                seat.primary = ItemSlot::default();
            }
        }
        self.shift_slots(si);
    }

    /// Fire seat `si`'s primary item (`backward = true` fires behind or drops directly).
    pub fn fire_item_dir(&mut self, si: usize, backward: bool) {
        let Some(seat) = self.seats.get(si) else {
            return;
        };
        // Golden Turbo active window: pressing item triggers free boost without consuming slot!
        if seat.kart.golden_boost_left > 0.0 {
            self.seats[si].kart.boost_now();
            self.seats[si].kart.xform.item_throw_timer = 0.42;
            self.seats[si].kart.xform.item_throw_back = backward;
            if si == self.cam_seat {
                self.sfx_events |= SFX_BOOST;
            }
            return;
        }
        let item = seat.primary.item;
        if item == HeldItem::None || seat.primary.charges == 0 {
            return;
        }
        self.seats[si].kart.xform.item_throw_timer = 0.42;
        self.seats[si].kart.xform.item_throw_back = backward;
        let seat = &self.seats[si];
        let (x, y, z, yaw, s) =
            (seat.kart.x, seat.kart.y, seat.kart.z, seat.kart.yaw, seat.kart.track_s);
        let fire_yaw = if backward { yaw + std::f32::consts::PI } else { yaw };
        let (fx, fz) = (fire_yaw.sin(), -fire_yaw.cos());
        let (bfx, bfz) = (yaw.sin(), -yaw.cos());

        match item {
            HeldItem::None => {}
            HeldItem::TurboCell | HeldItem::TripleTurbo => {
                self.seats[si].kart.boost_now();
                if si == self.cam_seat {
                    self.sfx_events |= SFX_BOOST;
                }
                self.consume_primary(si);
            }
            HeldItem::OverdriveCore => {
                self.seats[si].kart.golden_boost_left = GOLDEN_BOOST_WINDOW;
                self.seats[si].kart.boost_now();
                if si == self.cam_seat {
                    self.sfx_events |= SFX_BOOST;
                }
                self.consume_primary(si);
            }
            HeldItem::BumperDisc | HeldItem::TripleDiscs => {
                self.shells.push(Shell {
                    owner: si,
                    x: x + fx * 3.0,
                    y,
                    z: z + fz * 3.0,
                    yaw: fire_yaw,
                    track_s: s,
                    homing: false,
                    kind: ShellKind::BumperDisc,
                    bounces_left: 3,
                    life: SHELL_LIFE,
                    grace: 0.45,
                });
                self.consume_primary(si);
            }
            HeldItem::SeekerDrone | HeldItem::TripleSeekers => {
                let kind = if backward { ShellKind::BumperDisc } else { ShellKind::SeekerDrone };
                self.shells.push(Shell {
                    owner: si,
                    x: x + fx * 3.0,
                    y,
                    z: z + fz * 3.0,
                    yaw: fire_yaw,
                    track_s: s,
                    homing: !backward,
                    kind,
                    bounces_left: 0,
                    life: SHELL_LIFE,
                    grace: 0.45,
                });
                self.consume_primary(si);
            }
            HeldItem::SkyStriker => {
                self.shells.push(Shell {
                    owner: si,
                    x: x + bfx * 3.5,
                    y: y + 0.8,
                    z: z + bfz * 3.5,
                    yaw,
                    track_s: s,
                    homing: true,
                    kind: ShellKind::SkyStriker,
                    bounces_left: 0,
                    life: BLUE_SHELL_LIFE,
                    grace: 0.6,
                });
                self.consume_primary(si);
            }
            HeldItem::SlimePod | HeldItem::TripleSlime => {
                self.bananas.push(Banana {
                    owner: si,
                    x: x - bfx * 3.2,
                    y,
                    z: z - bfz * 3.2,
                    life: BANANA_LIFE,
                    grace: 0.75,
                });
                self.consume_primary(si);
            }
            HeldItem::SparkMine => {
                let throw_speed = if backward { -8.0 } else { 32.0 };
                self.bombs.push(BlastBomb {
                    owner: si,
                    x: x + bfx * if backward { -3.0 } else { 2.5 },
                    y: y + 1.0,
                    z: z + bfz * if backward { -3.0 } else { 2.5 },
                    vx: bfx * throw_speed,
                    vy: if backward { 4.0 } else { 10.5 },
                    vz: bfz * throw_speed,
                    fuse: BOMB_FUSE,
                    grace: 0.65,
                });
                self.consume_primary(si);
            }
            HeldItem::ShockRing => {
                self.trigger_sonic_horn(si, x, y, z);
                self.consume_primary(si);
            }
            HeldItem::EmpPulse => {
                for (i, other) in self.seats.iter_mut().enumerate() {
                    if i != si && other.kart.zap_shrink() && self.config.mode.is_battle() {
                        other.balloons = other.balloons.saturating_sub(1);
                    }
                }
                if self.config.mode == GameMode::BalloonBattle {
                    self.seats[si].battle_score += 1;
                }
                self.sfx_events |= SFX_LIGHTNING;
                self.consume_primary(si);
            }
            HeldItem::RocketPod => {
                self.seats[si].kart.activate_bullet();
                if si == self.cam_seat {
                    self.sfx_events |= SFX_BOOST;
                }
                self.consume_primary(si);
            }
            HeldItem::SolarPrism => {
                self.seats[si].kart.activate_star();
                if si == self.cam_seat {
                    self.sfx_events |= SFX_BOOST;
                }
                self.consume_primary(si);
            }
            HeldItem::KadoToken => {
                let cap =
                    if self.config.mode == GameMode::CoinRunners { 99 } else { MAX_RACE_COINS };
                self.seats[si].kart.add_coins(2, cap);
                if self.config.mode == GameMode::CoinRunners {
                    self.seats[si].battle_score = self.seats[si].kart.coins as i32;
                }
                if si == self.cam_seat {
                    self.sfx_events |= SFX_COIN;
                }
                self.consume_primary(si);
            }
            HeldItem::SootCloud => {
                self.seats[si].kart.activate_phantom();
                self.consume_primary(si);
                // Steal a held item from the first rival carrying one.
                let mut stolen = HeldItem::None;
                for (i, other) in self.seats.iter_mut().enumerate() {
                    if i != si && !other.primary.is_empty() {
                        stolen = other.primary.item;
                        other.primary = other.secondary;
                        other.secondary = ItemSlot::default();
                        break;
                    }
                }
                if stolen != HeldItem::None {
                    self.grant_item(si, stolen);
                }
            }
        }
    }

    /// Sonic Horn radial shockwave: spins nearby rivals AND destroys nearby shells,
    /// bananas, bombs, and incoming Leader Striker (Blue Shells)!
    fn trigger_sonic_horn(&mut self, owner: usize, x: f32, y: f32, z: f32) {
        self.seats[owner].kart.horn_pulse = 0.55;
        self.blasts.push(BlastRing {
            x,
            y: y + 0.5,
            z,
            max_radius: SONIC_HORN_RADIUS,
            time_left: 0.45,
            duration: 0.45,
            color: [1.0, 0.30, 0.18],
        });
        // Destroy incoming shells (including Blue Leader Shells!), bananas, and bombs!
        self.shells.retain(|sh| (sh.x - x).hypot(sh.z - z) > SONIC_HORN_RADIUS);
        self.bananas.retain(|b| (b.x - x).hypot(b.z - z) > SONIC_HORN_RADIUS);
        self.bombs.retain(|b| (b.x - x).hypot(b.z - z) > SONIC_HORN_RADIUS);
        // Spin nearby rivals!
        let mut hits = Vec::new();
        for (i, other) in self.seats.iter().enumerate() {
            if i != owner && (other.kart.x - x).hypot(other.kart.z - z) <= SONIC_HORN_RADIUS {
                hits.push(i);
            }
        }
        for victim in hits {
            self.record_combat_hit(victim, owner);
        }
        self.sfx_events |= SFX_HORN;
    }

    /// Check trailed rear shields: any shell hitting a trailed item destroys both safely!
    pub(crate) fn intercept_trailing_shields(&mut self) {
        let shields: Vec<(usize, f32, f32)> = self
            .seats
            .iter()
            .enumerate()
            .filter_map(|(i, s)| {
                if s.trailing && s.primary.item.can_trail() && !s.primary.is_empty() {
                    let (fx, fz) = (s.kart.yaw.sin(), -s.kart.yaw.cos());
                    Some((i, s.kart.x - fx * 2.4, s.kart.z - fz * 2.4))
                } else {
                    None
                }
            })
            .collect();
        if shields.is_empty() {
            return;
        }
        let mut broken = Vec::new();
        self.shells.retain(|sh| {
            for &(seat_idx, sx, sz) in &shields {
                if sh.owner == seat_idx && sh.grace > 0.0 {
                    continue;
                }
                if (sh.x - sx).hypot(sh.z - sz) < 2.2 {
                    broken.push(seat_idx);
                    return false;
                }
            }
            true
        });
        for idx in broken {
            self.consume_primary(idx);
            self.seats[idx].trailing = false;
            if idx == self.cam_seat {
                self.sfx_events |= SFX_SHELL_HIT;
            }
        }
    }

    /// Apply combat hit (spin + coin drop + Balloon Battle scoring & respawn).
    pub(crate) fn record_combat_hit(&mut self, victim: usize, attacker: usize) {
        let hit =
            if let Some(s) = self.seats.get_mut(victim) { s.kart.spin_with_drop(3) } else { false };
        if !hit {
            return;
        }
        if victim == self.cam_seat || attacker == self.cam_seat {
            self.sfx_events |= SFX_SHELL_HIT;
        }
        if let Some(cj) = self.cam_juice.get_mut(victim) {
            cj.shake = 0.65;
        }
        if let Some(v) = self.seats.get(victim) {
            self.particles
                .spawn_explosion_shockwave([v.kart.x, v.kart.y, v.kart.z], [1.0, 0.42, 0.14]);
        }
        match self.config.mode {
            GameMode::BalloonBattle => {
                if attacker != victim {
                    if let Some(a) = self.seats.get_mut(attacker) {
                        a.battle_score += 1;
                    }
                }
                if let Some(v) = self.seats.get_mut(victim) {
                    v.balloons = v.balloons.saturating_sub(1);
                    if v.balloons == 0 {
                        v.balloons = 3;
                        v.battle_score = (v.battle_score - 1).max(0);
                    }
                }
            }
            GameMode::CoinRunners => {
                if let Some(v) = self.seats.get_mut(victim) {
                    v.battle_score = v.kart.coins as i32;
                }
            }
            _ => {}
        }
    }

    /// Tick collectible track/arena coins and award pickups.
    pub(crate) fn tick_coins(&mut self, dt: f32) {
        let cap = if self.config.mode == GameMode::CoinRunners { 99 } else { MAX_RACE_COINS };
        let respawn_t = if self.config.mode == GameMode::CoinRunners { 6.0 } else { 12.0 };
        for c in &mut self.coins {
            if c.respawn_left > 0.0 {
                c.respawn_left = (c.respawn_left - dt).max(0.0);
                continue;
            }
            for (si, seat) in self.seats.iter_mut().enumerate() {
                if (seat.kart.x - c.x).hypot(seat.kart.z - c.z) < 2.5 {
                    seat.kart.add_coins(1, cap);
                    if self.config.mode == GameMode::CoinRunners {
                        seat.battle_score = seat.kart.coins as i32;
                    }
                    c.respawn_left = respawn_t;
                    self.particles.spawn_coin_sparkles([c.x, c.y, c.z]);
                    if si == self.cam_seat {
                        self.sfx_events |= SFX_COIN;
                    }
                    break;
                }
            }
        }
    }

    /// Advance live shells, bananas, and blast bombs, emitting shockwave rings & GPU particles.
    pub(crate) fn tick_combat_projectiles(&mut self, leader_seat: usize, dt: f32) {
        let karts: Vec<crate::physics::KartBody> =
            self.seats.iter().map(|s| s.kart.clone()).collect();
        for hit in
            crate::items::tick_shells_full(&mut self.shells, &karts, leader_seat, &self.track, dt)
        {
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
                self.particles.spawn_explosion_shockwave(center, [0.16, 0.56, 1.0]);
            }
            self.record_combat_hit(hit.victim, hit.attacker);
        }
        for (victim, attacker) in crate::items::tick_bananas_full(&mut self.bananas, &karts, dt) {
            self.record_combat_hit(victim, attacker);
        }
        let (bomb_hits, bomb_blasts) = crate::items::tick_bombs(&mut self.bombs, &karts, dt);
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
            self.particles.spawn_explosion_shockwave(center, [1.0, 0.52, 0.10]);
        }
        for (victim, attacker) in bomb_hits {
            self.record_combat_hit(victim, attacker);
        }
    }

    /// Populate live coins from `track.coin_spawns`.
    pub(crate) fn spawn_live_coins(track: &crate::track::Track) -> Vec<LiveCoin> {
        track
            .coin_spawns
            .iter()
            .map(|c| LiveCoin { x: c.x, y: c.y, z: c.z, respawn_left: 0.0 })
            .collect()
    }
}
