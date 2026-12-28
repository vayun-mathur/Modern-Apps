//! Pooled GPU particle system (`MAX_PARTICLES = 512`) rendered as camera-facing
//! alpha/emissive billboards in both Vulkan and GLES 3.0.
//!
//! Covers:
//! - 3-Tier drift sparks (Tier 1 Blue, Tier 2 Orange, Tier 3 Purple streaks)
//! - Boost exhaust flames (Mushroom / Mini-Turbo / Pad / Spin-Boost)
//! - Underwater water-entry splash & rising translucent bubbles
//! - Anti-Gravity cyan hover-thruster trail arcs under folded wheels
//! - Rail-grind golden/cyan spark showers
//! - Coin pickup sparkles & shell/bomb explosion shockwaves

use crate::mesh::KartVertex;
use crate::pbr_atlas::AtlasTile;
use glam::Vec3;

/// Hard pool ceiling so dynamic billboard vertex count stays bounded (`<= 3,072` verts).
pub const MAX_PARTICLES: usize = 512;

/// Visual VFX category for one pooled particle.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ParticleKind {
    /// Drift rear-tire spark (Blue / Orange / Purple).
    DriftSpark,
    /// Exhaust flame puff during any speed boost.
    BoostFlame,
    /// Water-entry/exit splash droplet.
    WaterSplash,
    /// Rising buoyant translucent bubble underwater.
    Bubble,
    /// Cyan hover-thruster arc beneath folded Anti-Grav wheels.
    HoverArc,
    /// Golden/cyan spark shower while grinding an elevated rail.
    GrindSpark,
    /// Golden sparkle burst on coin pickup.
    CoinSparkle,
    /// Expanding radial shockwave burst on shell/bomb blast.
    ExplosionShockwave,
}

/// One live particle in the fixed-size pool.
#[derive(Debug, Clone, Copy)]
pub struct Particle {
    /// World position.
    pub pos: [f32; 3],
    /// World velocity in m/s.
    pub vel: [f32; 3],
    /// RGB tint.
    pub color: [f32; 3],
    /// Half-size in metres.
    pub size: f32,
    /// Seconds elapsed since spawn.
    pub age: f32,
    /// Total lifetime in seconds.
    pub max_age: f32,
    /// Vertical gravity (`< 0` rises upward like underwater bubbles).
    pub gravity: f32,
    /// Emissive glow boost fed into `mat.z`.
    pub emissive: f32,
    /// VFX kind.
    pub kind: ParticleKind,
}

/// Fixed-capacity pooled particle simulator + camera-facing billboard emitter.
#[derive(Debug, Clone)]
pub struct ParticlePool {
    particles: Vec<Particle>,
    rng: u64,
}

impl Default for ParticlePool {
    fn default() -> Self {
        Self::new()
    }
}

impl ParticlePool {
    /// Create an empty pool with `MAX_PARTICLES` capacity pre-reserved.
    pub fn new() -> Self {
        Self { particles: Vec::with_capacity(MAX_PARTICLES), rng: 0x9E37_79B9_7F4A_7C15 }
    }

    /// Number of currently live particles (`<= MAX_PARTICLES`).
    pub fn len(&self) -> usize {
        self.particles.len()
    }

    /// True when no particles are live.
    pub fn is_empty(&self) -> bool {
        self.particles.is_empty()
    }

    /// Clear all live particles.
    pub fn clear(&mut self) {
        self.particles.clear();
    }

    fn next_f32(&mut self) -> f32 {
        self.rng = self
            .rng
            .wrapping_mul(6_364_136_223_846_793_005)
            .wrapping_add(1_442_695_040_888_963_407);
        ((self.rng >> 40) as u32) as f32 / (1u32 << 24) as f32
    }

    fn signed_rand(&mut self) -> f32 {
        self.next_f32() * 2.0 - 1.0
    }

    /// Push one particle, evicting the oldest when the pool reaches `MAX_PARTICLES`.
    pub fn push(&mut self, p: Particle) {
        if self.particles.len() >= MAX_PARTICLES {
            let _ = self.particles.remove(0);
        }
        self.particles.push(p);
    }

    /// Advance all particles by `dt` seconds and drop expired ones.
    pub fn tick(&mut self, dt: f32) {
        let dt = dt.clamp(0.0, 0.25);
        self.particles.retain_mut(|p| {
            p.age += dt;
            if p.age >= p.max_age {
                return false;
            }
            p.vel[1] -= p.gravity * dt;
            p.pos[0] += p.vel[0] * dt;
            p.pos[1] += p.vel[1] * dt;
            p.pos[2] += p.vel[2] * dt;
            true
        });
    }

    /// Spawn rear-tire drift sparks colored by mini-turbo tier (`1 = Blue`, `2 = Orange`, `3 = Purple`).
    pub fn spawn_drift_sparks(&mut self, pos: [f32; 3], yaw: f32, tier: u8) {
        if tier == 0 {
            return;
        }
        let color = match tier {
            1 => [0.18, 0.84, 1.00],
            2 => [1.00, 0.56, 0.10],
            _ => [0.88, 0.24, 1.00],
        };
        let (fx, fz) = (yaw.sin(), -yaw.cos());
        let (rx, rz) = (-fz, fx);
        for side in [-0.90f32, 0.90] {
            let sx = pos[0] + rx * side - fx * 1.15;
            let sy = pos[1] + 0.18;
            let sz = pos[2] + rz * side - fz * 1.15;
            let spread = self.signed_rand() * 2.4;
            let up = 2.0 + self.next_f32() * 2.8;
            let max_age = 0.28 + self.next_f32() * 0.14;
            self.push(Particle {
                pos: [sx, sy, sz],
                vel: [
                    -fx * 5.5 + rx * (side * 1.8 + spread),
                    up,
                    -fz * 5.5 + rz * (side * 1.8 + spread),
                ],
                color,
                size: 0.22 + 0.08 * tier as f32,
                age: 0.0,
                max_age,
                gravity: 12.0,
                emissive: 1.4,
                kind: ParticleKind::DriftSpark,
            });
        }
    }

    /// Spawn bright exhaust flames behind a boosting kart.
    pub fn spawn_boost_flame(&mut self, pos: [f32; 3], yaw: f32, is_star: bool) {
        let (fx, fz) = (yaw.sin(), -yaw.cos());
        let (rx, rz) = (-fz, fx);
        let color = if is_star { [1.0, 0.96, 0.35] } else { [1.0, 0.48, 0.08] };
        for side in [-0.36f32, 0.36] {
            let jx = self.signed_rand() * 0.12;
            let vy = 0.8 + self.next_f32() * 1.1;
            let size = 0.36 + self.next_f32() * 0.18;
            let max_age = 0.22 + self.next_f32() * 0.10;
            self.push(Particle {
                pos: [
                    pos[0] + rx * (side + jx) - fx * 1.55,
                    pos[1] + 0.46,
                    pos[2] + rz * (side + jx) - fz * 1.55,
                ],
                vel: [-fx * 8.0 + rx * jx * 3.0, vy, -fz * 8.0 + rz * jx * 3.0],
                color,
                size,
                age: 0.0,
                max_age,
                gravity: -1.5,
                emissive: 1.6,
                kind: ParticleKind::BoostFlame,
            });
        }
    }

    /// Spawn a water-entry splash burst when diving into or exiting an UnderwaterZone.
    pub fn spawn_water_splash(&mut self, pos: [f32; 3]) {
        for _ in 0..14 {
            let a = self.next_f32() * std::f32::consts::TAU;
            let spd = 2.5 + self.next_f32() * 4.5;
            let vy = 4.5 + self.next_f32() * 4.2;
            let size = 0.34 + self.next_f32() * 0.24;
            let max_age = 0.45 + self.next_f32() * 0.25;
            self.push(Particle {
                pos: [pos[0] + a.cos() * 0.8, pos[1] + 0.3, pos[2] + a.sin() * 0.8],
                vel: [a.cos() * spd, vy, a.sin() * spd],
                color: [0.68, 0.94, 1.0],
                size,
                age: 0.0,
                max_age,
                gravity: 16.0,
                emissive: 0.45,
                kind: ParticleKind::WaterSplash,
            });
        }
    }

    /// Spawn a rising buoyant translucent bubble behind an underwater propeller.
    pub fn spawn_underwater_bubble(&mut self, pos: [f32; 3], yaw: f32) {
        let (fx, fz) = (yaw.sin(), -yaw.cos());
        let (rx, rz) = (-fz, fx);
        let side = self.signed_rand() * 0.8;
        let vy = 2.2 + self.next_f32() * 1.6;
        let size = 0.20 + self.next_f32() * 0.16;
        let max_age = 0.85 + self.next_f32() * 0.45;
        self.push(Particle {
            pos: [pos[0] + rx * side - fx * 1.4, pos[1] + 0.55, pos[2] + rz * side - fz * 1.4],
            vel: [rx * side * 0.6, vy, rz * side * 0.6],
            color: [0.76, 0.96, 1.0],
            size,
            age: 0.0,
            max_age,
            gravity: -2.4,
            emissive: 0.35,
            kind: ParticleKind::Bubble,
        });
    }

    /// Spawn glowing cyan hover-thruster trail arcs beneath folded Anti-Gravity wheels.
    pub fn spawn_hover_arc(&mut self, pos: [f32; 3], yaw: f32) {
        let (fx, fz) = (yaw.sin(), -yaw.cos());
        let (rx, rz) = (-fz, fx);
        for &(lx, lz) in &[(-0.92f32, -0.80f32), (0.92, -0.80)] {
            let vy = 0.35 + self.next_f32() * 0.4;
            let size = 0.30 + self.next_f32() * 0.12;
            self.push(Particle {
                pos: [pos[0] + rx * lx + fx * lz, pos[1] + 0.22, pos[2] + rz * lx + fz * lz],
                vel: [-fx * 3.0, vy, -fz * 3.0],
                color: [0.14, 0.92, 1.0],
                size,
                age: 0.0,
                max_age: 0.26,
                gravity: 0.5,
                emissive: 1.5,
                kind: ParticleKind::HoverArc,
            });
        }
    }

    /// Spawn golden/cyan spark showers while grinding an elevated rail.
    pub fn spawn_grind_sparks(&mut self, pos: [f32; 3], yaw: f32) {
        let (fx, fz) = (yaw.sin(), -yaw.cos());
        let (rx, rz) = (-fz, fx);
        for i in 0..2 {
            let side = if i == 0 { -1.0 } else { 1.0 };
            let col = if i == 0 { [1.0, 0.86, 0.20] } else { [0.22, 0.96, 1.0] };
            let jitter = self.signed_rand() * 2.5;
            let vy = 3.0 + self.next_f32() * 2.8;
            let size = 0.24 + self.next_f32() * 0.10;
            let max_age = 0.30 + self.next_f32() * 0.12;
            self.push(Particle {
                pos: [pos[0] - fx * 0.4, pos[1] + 0.08, pos[2] - fz * 0.4],
                vel: [
                    -fx * 6.5 + rx * (side * 2.8 + jitter),
                    vy,
                    -fz * 6.5 + rz * (side * 2.8 + jitter),
                ],
                color: col,
                size,
                age: 0.0,
                max_age,
                gravity: 15.0,
                emissive: 1.6,
                kind: ParticleKind::GrindSpark,
            });
        }
    }

    /// Spawn golden sparkle burst when picking up a coin.
    pub fn spawn_coin_sparkles(&mut self, pos: [f32; 3]) {
        for i in 0..8 {
            let a = std::f32::consts::TAU * (i as f32 / 8.0);
            let vy = 3.2 + self.next_f32() * 1.8;
            self.push(Particle {
                pos: [pos[0], pos[1] + 0.9, pos[2]],
                vel: [a.cos() * 3.4, vy, a.sin() * 3.4],
                color: [1.0, 0.90, 0.20],
                size: 0.26,
                age: 0.0,
                max_age: 0.42,
                gravity: 6.5,
                emissive: 1.5,
                kind: ParticleKind::CoinSparkle,
            });
        }
    }

    /// Spawn a fiery/electric shockwave burst for shell & Blast Bomb explosions.
    pub fn spawn_explosion_shockwave(&mut self, pos: [f32; 3], color: [f32; 3]) {
        for i in 0..16 {
            let a = std::f32::consts::TAU * (i as f32 / 16.0);
            let spd = 6.0 + self.next_f32() * 5.0;
            let vy = 2.5 + self.next_f32() * 4.5;
            let size = 0.55 + self.next_f32() * 0.35;
            let max_age = 0.48 + self.next_f32() * 0.16;
            self.push(Particle {
                pos: [pos[0], pos[1] + 0.7, pos[2]],
                vel: [a.cos() * spd, vy, a.sin() * spd],
                color,
                size,
                age: 0.0,
                max_age,
                gravity: 9.0,
                emissive: 1.8,
                kind: ParticleKind::ExplosionShockwave,
            });
        }
    }

    /// Emit camera-facing billboard quads into `out` (drawn in the alpha-blended tail pass).
    pub fn emit_billboards(&self, out: &mut Vec<KartVertex>, cam_pos: [f32; 3], cam_up: [f32; 3]) {
        let eye = Vec3::from_array(cam_pos);
        let up_hint = Vec3::from_array(cam_up).try_normalize().unwrap_or(Vec3::Y);
        let uv00 = AtlasTile::SoftSprite.uv(0.0, 0.0);
        let uv10 = AtlasTile::SoftSprite.uv(1.0, 0.0);
        let uv01 = AtlasTile::SoftSprite.uv(0.0, 1.0);
        let uv11 = AtlasTile::SoftSprite.uv(1.0, 1.0);

        for p in &self.particles {
            let life = (1.0 - p.age / p.max_age.max(1e-4)).clamp(0.0, 1.0);
            let alpha = match p.kind {
                ParticleKind::Bubble => life * 0.55,
                ParticleKind::WaterSplash => life * 0.78,
                _ => life * 0.92,
            };
            let r = p.size * (0.45 + 0.55 * life);
            let center = Vec3::from_array(p.pos);
            let to_cam = (eye - center).try_normalize().unwrap_or(Vec3::Z);
            let right = up_hint.cross(to_cam).try_normalize().unwrap_or(Vec3::X) * r;
            let up = to_cam.cross(right.normalize_or_zero()).normalize_or_zero() * r;

            let p00 = (center - right - up).to_array();
            let p10 = (center + right - up).to_array();
            let p01 = (center - right + up).to_array();
            let p11 = (center + right + up).to_array();

            out.push(KartVertex::particle(p00, p.color, uv00, alpha, p.emissive));
            out.push(KartVertex::particle(p10, p.color, uv10, alpha, p.emissive));
            out.push(KartVertex::particle(p01, p.color, uv01, alpha, p.emissive));
            out.push(KartVertex::particle(p01, p.color, uv01, alpha, p.emissive));
            out.push(KartVertex::particle(p10, p.color, uv10, alpha, p.emissive));
            out.push(KartVertex::particle(p11, p.color, uv11, alpha, p.emissive));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pool_enforces_max_capacity_and_ages_out_particles() {
        let mut pool = ParticlePool::new();
        for _ in 0..400 {
            pool.spawn_drift_sparks([0.0, 0.0, 0.0], 0.0, 3);
        }
        assert_eq!(pool.len(), MAX_PARTICLES);
        for _ in 0..60 {
            pool.tick(1.0 / 60.0);
        }
        assert!(pool.is_empty(), "all short-lived drift sparks should expire after 1s");
    }

    #[test]
    fn all_particle_kinds_emit_camera_facing_billboards_and_bubbles_rise() {
        let mut pool = ParticlePool::new();
        pool.spawn_drift_sparks([0.0, 0.0, 0.0], 0.0, 1);
        pool.spawn_boost_flame([0.0, 0.0, 0.0], 0.0, false);
        pool.spawn_water_splash([0.0, 0.0, 0.0]);
        pool.spawn_underwater_bubble([0.0, 1.0, 0.0], 0.0);
        pool.spawn_hover_arc([0.0, 0.0, 0.0], 0.0);
        pool.spawn_grind_sparks([0.0, 0.0, 0.0], 0.0);
        pool.spawn_coin_sparkles([0.0, 0.0, 0.0]);
        pool.spawn_explosion_shockwave([0.0, 0.0, 0.0], [1.0, 0.5, 0.1]);

        let before_bubble_y = pool
            .particles
            .iter()
            .find(|p| p.kind == ParticleKind::Bubble)
            .map(|p| p.pos[1])
            .unwrap_or(0.0);
        pool.tick(0.1);
        let after_bubble_y = pool
            .particles
            .iter()
            .find(|p| p.kind == ParticleKind::Bubble)
            .map(|p| p.pos[1])
            .unwrap_or(0.0);
        assert!(after_bubble_y > before_bubble_y, "underwater bubbles must rise buoyantly");

        let mut verts = Vec::new();
        pool.emit_billboards(&mut verts, [0.0, 4.0, 10.0], [0.0, 1.0, 0.0]);
        assert_eq!(verts.len(), pool.len() * 6);
        assert!(verts.iter().all(|v| (v.mat[3] - (-3.0)).abs() < 1e-5));
    }
}
