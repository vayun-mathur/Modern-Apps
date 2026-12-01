use crate::blessing::{Attunement, Passive};
use crate::item::{ActiveEffect, Effect};
use crate::world::{block::Block, ChunkMap};
use glam::{vec3, Vec3};

pub const MIN_MAX_HEALTH: f32 = 20.0; // 10 hearts floor (deaths never take you below this)
pub const CAP_MAX_HEALTH: f32 = 60.0; // 30 hearts cap (heart containers)

pub struct Player {
    pub pos: Vec3,
    pub vel: Vec3,
    pub yaw: f32,
    pub pitch: f32,
    pub on_ground: bool,
    pub flying: bool,
    pub elytra: bool,  // an elytra is equipped (gliding is possible)
    pub gliding: bool, // currently in an elytra glide (published for UI/animation)
    glide_armed: bool, // wings deployed: toggled with a mid-air jump tap
    prev_jump: bool,   // for edge-detecting jump taps
    glide_boost: f32,  // extra glide speed from a firework rocket (decays)
    jumps_left: u8,    // mid-air jumps remaining (Hyacinthus grants a second one)
    pub walk_dist: f32,
    pub sneaking: bool,
    // Attuned blessings, granting permanent passives.
    pub blessings: Attunement,
    // Survival state.
    pub health: f32,
    pub max_health: f32,
    pub absorption: f32,
    pub effects: Vec<ActiveEffect>,
    pub hurt_cd: f32,
    pub attack_cd: f32,
    pub eat_cd: f32,
    pub air_max_y: f32,
    pub dead: bool,
    /// Seconds since the last hit taken. Athena's shield only reforms once this runs out.
    pub combat_cd: f32,
}

/// Below this fraction of max health, Sekhmet's bloodrage kicks in.
pub const BLOODRAGE_AT: f32 = 0.3;
const BLOODRAGE_DAMAGE: f32 = 1.5;
const BLOODRAGE_RESIST: f32 = 0.7;
/// Athena's shield: how much it holds, how long after a hit it starts reforming, and how fast.
const DIVINITY_SHIELD: f32 = 8.0;
const DIVINITY_DELAY: f32 = 6.0;
const DIVINITY_REGEN: f32 = 2.0;
/// Camazotz returns this share of melee damage dealt as health.
pub const LIFESTEAL_SHARE: f32 = 0.15;

/// Damage taken on landing after falling from `peak` to `y`. Drops under the safe margin are free,
/// and Icarus removes it entirely. Swimming keeps `peak` pinned to the current height, which is how
/// a controlled descent avoids being treated as a fall.
fn landing_damage(peak: f32, y: f32, feather_fall: bool) -> f32 {
    if feather_fall {
        return 0.0;
    }
    let fall = peak - y;
    if fall > 3.5 {
        fall - 3.5
    } else {
        0.0
    }
}

include!("player_s1.rs");
include!("player_s2.rs");
