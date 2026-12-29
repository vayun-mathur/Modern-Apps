//! Projectile & hazard simulation: Green/Red/Blue shells, Slip Peels, and Blast Bombs.

use crate::items::{
    Banana, BlastBomb, Shell, ShellKind, BANANA_RADIUS, BLAST_RADIUS, BLUE_SHELL_SPEED,
    RED_SHELL_SPEED, SHELL_SPEED,
};
use crate::physics::{KartBody, HIT_RADIUS};
use crate::track::{self, Track};

/// Outcome of ticking shells: `(victim_seat, attacker_seat, exploded_pos_if_blue)`.
#[derive(Debug, Clone, Copy)]
pub struct ShellHit {
    /// Kart index struck.
    pub victim: usize,
    /// Kart index that fired the shell.
    pub attacker: usize,
    /// Optional blast center for Blue Leader Shell area explosion.
    pub blast_pos: Option<[f32; 3]>,
}

/// Tick all live shells (Green bouncing, Red homing, Blue Leader Striker).
pub fn tick_shells_full(
    shells: &mut Vec<Shell>,
    karts: &[KartBody],
    leader_seat: usize,
    track: &Track,
    dt: f32,
) -> Vec<ShellHit> {
    let mut hits = Vec::new();
    shells.retain_mut(|s| {
        s.life -= dt;
        if s.life <= 0.0 {
            return false;
        }
        s.grace = (s.grace - dt).max(0.0);

        match s.kind {
            ShellKind::SkyStriker => {
                let (tx, tz) = if let Some(leader) = karts.get(leader_seat) {
                    let dist = (leader.x - s.x).hypot(leader.z - s.z);
                    if dist < 40.0 || track.is_arena {
                        (leader.x, leader.z)
                    } else {
                        let p = track.point_at(track.advance(s.track_s, 18.0));
                        (p.x, p.z)
                    }
                } else {
                    let p = track.point_at(track.advance(s.track_s, 18.0));
                    (p.x, p.z)
                };
                let desired = (tx - s.x).atan2(-(tz - s.z));
                s.yaw += track::wrap_angle(desired - s.yaw).clamp(-7.5 * dt, 7.5 * dt);
            }
            ShellKind::SeekerDrone => {
                let mut best: Option<(f32, f32, f32)> = None;
                for (i, k) in karts.iter().enumerate() {
                    if i == s.owner && s.grace > 0.0 {
                        continue;
                    }
                    let ds = if track.is_arena {
                        10.0
                    } else {
                        track.signed_delta_s(s.track_s, k.track_s)
                    };
                    if ds > -2.0 && ds < 95.0 {
                        let d = (k.x - s.x).hypot(k.z - s.z);
                        if best.is_none_or(|(bd, _, _)| d < bd) {
                            best = Some((d, k.x, k.z));
                        }
                    }
                }
                let (tx, tz) = match best {
                    Some((_, kx, kz)) => (kx, kz),
                    None => {
                        let p = track.point_at(track.advance(s.track_s, 14.0));
                        (p.x, p.z)
                    }
                };
                let desired = (tx - s.x).atan2(-(tz - s.z));
                s.yaw += track::wrap_angle(desired - s.yaw).clamp(-5.2 * dt, 5.2 * dt);
            }
            ShellKind::BumperDisc => {}
        }

        let speed = match s.kind {
            ShellKind::SkyStriker => BLUE_SHELL_SPEED,
            ShellKind::SeekerDrone => RED_SHELL_SPEED,
            ShellKind::BumperDisc => SHELL_SPEED,
        };
        s.x += s.yaw.sin() * speed * dt;
        s.z += -s.yaw.cos() * speed * dt;

        if track.is_arena {
            let r = s.x.hypot(s.z);
            let wall = track.arena_radius - 2.0;
            if r > wall && r > 1e-4 {
                if s.kind == ShellKind::BumperDisc && s.bounces_left > 0 {
                    s.bounces_left -= 1;
                    let (nx, nz) = (s.x / r, s.z / r);
                    s.x = nx * wall;
                    s.z = nz * wall;
                    let (fx, fz) = (s.yaw.sin(), -s.yaw.cos());
                    let vn = fx * nx + fz * nz;
                    s.yaw = (fx - 2.0 * vn * nx).atan2(-(fz - 2.0 * vn * nz));
                } else {
                    return false;
                }
            }
            s.y = 0.0;
        } else {
            let p = track.point_at(s.track_s);
            let along = (s.x - p.x) * p.tx + (s.z - p.z) * p.tz;
            s.track_s = track.advance(s.track_s, along);
            if track.is_point_to_point() && s.track_s >= track.length - 0.5 {
                return false;
            }
            let p_now = track.point_at(s.track_s);
            let lat = track::lateral(s.x, s.z, &p_now);
            let surf = track::sample_road_surface(track, s.track_s, lat, 2);
            s.y = surf.surface_y + if s.kind == ShellKind::SkyStriker { 0.8 } else { 0.0 };
            let wall_min = surf.min_lat + 2.0;
            let wall_max = surf.max_lat - 2.0;
            if s.kind == ShellKind::BumperDisc && (lat < wall_min || lat > wall_max) {
                if s.bounces_left == 0 {
                    return false;
                }
                s.bounces_left -= 1;
                let excess = lat - lat.clamp(wall_min, wall_max);
                s.x -= p_now.nx * excess;
                s.z -= p_now.nz * excess;
                let (fx, fz) = (s.yaw.sin(), -s.yaw.cos());
                let vn = fx * p_now.nx + fz * p_now.nz;
                s.yaw = (fx - 2.0 * vn * p_now.nx).atan2(-(fz - 2.0 * vn * p_now.nz));
            }
        }

        if s.kind == ShellKind::SkyStriker {
            if let Some(leader) = karts.get(leader_seat) {
                if (leader.x - s.x).hypot(leader.z - s.z) < HIT_RADIUS * 1.4 {
                    let center = [leader.x, leader.y, leader.z];
                    for (i, k) in karts.iter().enumerate() {
                        if (k.x - center[0]).hypot(k.z - center[2]) <= BLAST_RADIUS {
                            hits.push(ShellHit {
                                victim: i,
                                attacker: s.owner,
                                blast_pos: Some(center),
                            });
                        }
                    }
                    return false;
                }
            }
            return true;
        }

        for (i, k) in karts.iter().enumerate() {
            if i == s.owner && s.grace > 0.0 {
                continue;
            }
            if (k.x - s.x).hypot(k.z - s.z) < HIT_RADIUS {
                hits.push(ShellHit { victim: i, attacker: s.owner, blast_pos: None });
                return false;
            }
        }
        true
    });
    hits
}

/// Compatibility wrapper returning victim indices.
pub fn tick_shells_on(
    shells: &mut Vec<Shell>,
    karts: &[KartBody],
    track: &Track,
    dt: f32,
) -> Vec<usize> {
    tick_shells_full(shells, karts, 0, track, dt).into_iter().map(|h| h.victim).collect()
}

/// Compatibility wrapper ticking shells on Sunset Oval.
pub fn tick_shells(shells: &mut Vec<Shell>, karts: &[KartBody], dt: f32) -> Vec<usize> {
    let track = track::track_by_id(0);
    tick_shells_on(shells, karts, &track, dt)
}

/// Tick all dropped Slip Peels (Bananas); returns `(victim, owner)`.
pub fn tick_bananas_full(
    bananas: &mut Vec<Banana>,
    karts: &[KartBody],
    dt: f32,
) -> Vec<(usize, usize)> {
    let mut hits = Vec::new();
    bananas.retain_mut(|b| {
        b.life -= dt;
        if b.life <= 0.0 {
            return false;
        }
        b.grace = (b.grace - dt).max(0.0);
        for (i, k) in karts.iter().enumerate() {
            if i == b.owner && b.grace > 0.0 {
                continue;
            }
            if (k.x - b.x).hypot(k.z - b.z) < BANANA_RADIUS {
                hits.push((i, b.owner));
                return false;
            }
        }
        true
    });
    hits
}

/// Compatibility wrapper returning slipped kart indices.
pub fn tick_bananas(bananas: &mut Vec<Banana>, karts: &[KartBody], dt: f32) -> Vec<usize> {
    tick_bananas_full(bananas, karts, dt).into_iter().map(|(v, _)| v).collect()
}

/// Tick Blast Bombs: arc flight, ground settle, proximity or fuse detonation.
pub fn tick_bombs(
    bombs: &mut Vec<BlastBomb>,
    karts: &[KartBody],
    dt: f32,
) -> (Vec<(usize, usize)>, Vec<[f32; 3]>) {
    let mut hits = Vec::new();
    let mut blasts = Vec::new();
    bombs.retain_mut(|b| {
        b.fuse -= dt;
        b.grace = (b.grace - dt).max(0.0);
        b.x += b.vx * dt;
        b.z += b.vz * dt;
        b.vy -= 22.0 * dt;
        b.y = (b.y + b.vy * dt).max(0.0);
        if b.y <= 0.01 {
            b.vx *= 0.85;
            b.vz *= 0.85;
            b.vy = 0.0;
        }
        let touched = karts.iter().enumerate().any(|(i, k)| {
            !(i == b.owner && b.grace > 0.0) && (k.x - b.x).hypot(k.z - b.z) < HIT_RADIUS
        });
        if b.fuse <= 0.0 || touched {
            let center = [b.x, b.y, b.z];
            blasts.push(center);
            for (i, k) in karts.iter().enumerate() {
                if (k.x - b.x).hypot(k.z - b.z) <= BLAST_RADIUS {
                    hits.push((i, b.owner));
                }
            }
            return false;
        }
        true
    });
    (hits, blasts)
}
