// Mobs: simple entities with wander/chase AI, gravity + block collision, and skinned box-model
// rendering into the entity atlas (see texture_atlas::load_entity_atlas_bin / build_entity_atlas.py).
use crate::texture_atlas::{ENTITY_ATLAS_W, ENTITY_CELL};
use crate::vulkan::buffers::Vertex;
use crate::world::block::Id;
use glam::Vec3;

const ATLAS: f32 = ENTITY_ATLAS_W as f32;
const CELL: f32 = ENTITY_CELL as f32;
const PX: f32 = 1.0 / 16.0; // one skin pixel in blocks

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum MobKind {
    Pig,
    Cow,
    Sheep,
    Chicken,
    Creeper,
    Zombie,
    Villager,
    Dragon,
    Wither,
    Blaze,
    WitherSkeleton,
    Shulker,
    Ghast,
}

impl MobKind {
    /// Every kind, for exhaustive checks over loot and spawning.
    pub const ALL: [MobKind; 13] = [
        MobKind::Pig,
        MobKind::Cow,
        MobKind::Sheep,
        MobKind::Chicken,
        MobKind::Creeper,
        MobKind::Zombie,
        MobKind::Villager,
        MobKind::Dragon,
        MobKind::Wither,
        MobKind::Blaze,
        MobKind::WitherSkeleton,
        MobKind::Shulker,
        MobKind::Ghast,
    ];
}

// A model part: an axis-aligned box textured from the skin.
struct Part {
    size: [f32; 3], // pixels (w, h, d)
    pos: [f32; 3],  // centre in blocks, feet at y=0, y up
    uv: [f32; 2],   // skin-space origin (pixels)
    x_rot: f32,     // static rotation about X (radians) around `pos`
    leg: f32,       // walk-swing phase sign (0 = not animated); rotates about the part's top
}

const fn p(size: [f32; 3], pos: [f32; 3], uv: [f32; 2], x_rot: f32, leg: f32) -> Part {
    Part { size, pos, uv, x_rot, leg }
}
const HP: f32 = std::f32::consts::FRAC_PI_2;

// Quadruped (pig/cow/sheep): head, laid-down body, four legs.
static QUAD: &[Part] = &[
    p([8., 8., 8.], [0.0, 0.70, -0.44], [0., 0.], 0.0, 0.0),
    p([10., 16., 8.], [0.0, 0.56, 0.06], [28., 8.], HP, 0.0),
    p([4., 6., 4.], [-0.16, 0.1875, -0.22], [0., 16.], 0.0, 1.0),
    p([4., 6., 4.], [0.16, 0.1875, -0.22], [0., 16.], 0.0, -1.0),
    p([4., 6., 4.], [-0.16, 0.1875, 0.28], [0., 16.], 0.0, -1.0),
    p([4., 6., 4.], [0.16, 0.1875, 0.28], [0., 16.], 0.0, 1.0),
];
// Biped (zombie): head, body, two legs, two arms.
static BIPED: &[Part] = &[
    p([8., 8., 8.], [0.0, 1.50, 0.0], [0., 0.], 0.0, 0.0),
    p([8., 12., 4.], [0.0, 1.125, 0.0], [16., 16.], 0.0, 0.0),
    p([4., 12., 4.], [-0.125, 0.375, 0.0], [0., 16.], 0.0, 1.0),
    p([4., 12., 4.], [0.125, 0.375, 0.0], [0., 16.], 0.0, -1.0),
    p([4., 12., 4.], [-0.375, 1.125, 0.0], [40., 16.], 0.0, -1.0),
    p([4., 12., 4.], [0.375, 1.125, 0.0], [40., 16.], 0.0, 1.0),
];
// Creeper: head, tall body, four short legs.
static CREEPER: &[Part] = &[
    p([8., 8., 8.], [0.0, 1.375, 0.0], [0., 0.], 0.0, 0.0),
    p([8., 12., 4.], [0.0, 0.75, 0.0], [16., 16.], 0.0, 0.0),
    p([4., 6., 4.], [-0.125, 0.1875, -0.125], [0., 16.], 0.0, 1.0),
    p([4., 6., 4.], [0.125, 0.1875, -0.125], [0., 16.], 0.0, -1.0),
    p([4., 6., 4.], [-0.125, 0.1875, 0.125], [0., 16.], 0.0, -1.0),
    p([4., 6., 4.], [0.125, 0.1875, 0.125], [0., 16.], 0.0, 1.0),
];
// Ender Dragon: a large flyer — head, body, two broad wings, tail. Uniform purple skin.
static DRAGON: &[Part] = &[
    p([12., 10., 16.], [0.0, 3.1, -1.9], [0., 0.], 0.0, 0.0), // head
    p([16., 14., 26.], [0.0, 2.8, 0.4], [0., 0.], 0.0, 0.0),  // body
    p([40., 3., 20.], [-1.7, 3.3, 0.3], [0., 0.], 0.0, 1.0),  // left wing (flaps)
    p([40., 3., 20.], [1.7, 3.3, 0.3], [0., 0.], 0.0, -1.0),  // right wing
    p([8., 8., 24.], [0.0, 2.9, 2.2], [0., 0.], 0.0, 0.0),    // tail
];

// Wither: a floating three-headed boss (central + two side heads on a ribcage body).
static WITHER: &[Part] = &[
    p([8., 8., 8.], [0.0, 2.6, 0.0], [0., 0.], 0.0, 0.0), // central head
    p([6., 6., 6.], [-0.55, 2.4, 0.0], [0., 0.], 0.0, 0.0), // left head
    p([6., 6., 6.], [0.55, 2.4, 0.0], [0., 0.], 0.0, 0.0), // right head
    p([4., 14., 4.], [0.0, 1.7, 0.0], [0., 0.], 0.0, 0.0), // spine
    p([18., 3., 3.], [0.0, 2.0, 0.0], [0., 0.], 0.0, 0.0), // ribs
];

// Blaze: a floating head ringed by spinning rods (no legs). Uniform procedural skin.
static BLAZE: &[Part] = &[
    p([8., 8., 8.], [0.0, 1.4, 0.0], [0., 0.], 0.0, 0.0), // head
    p([2., 8., 2.], [-0.2, 0.9, -0.2], [0., 0.], 0.0, 1.0),
    p([2., 8., 2.], [0.2, 0.9, 0.2], [0., 0.], 0.0, -1.0),
    p([2., 8., 2.], [0.2, 0.9, -0.2], [0., 0.], 0.0, -1.0),
    p([2., 8., 2.], [-0.2, 0.9, 0.2], [0., 0.], 0.0, 1.0),
];

// Ghast: a big floating pale body with nine dangling tentacles. Uniform white skin.
static GHAST: &[Part] = &[
    p([16., 16., 16.], [0.0, 2.0, 0.0], [0., 0.], 0.0, 0.0), // body
    p([2., 10., 2.], [-0.4, 0.6, -0.4], [0., 0.], 0.0, 1.0),
    p([2., 10., 2.], [0.0, 0.6, -0.4], [0., 0.], 0.0, -1.0),
    p([2., 10., 2.], [0.4, 0.6, -0.4], [0., 0.], 0.0, 1.0),
    p([2., 10., 2.], [-0.4, 0.6, 0.0], [0., 0.], 0.0, -1.0),
    p([2., 10., 2.], [0.4, 0.6, 0.0], [0., 0.], 0.0, 1.0),
    p([2., 10., 2.], [-0.4, 0.6, 0.4], [0., 0.], 0.0, -1.0),
    p([2., 10., 2.], [0.0, 0.6, 0.4], [0., 0.], 0.0, 1.0),
    p([2., 10., 2.], [0.4, 0.6, 0.4], [0., 0.], 0.0, -1.0),
];

// Shulker: a stationary boxy End-city turret — a thick shell with a small head peeking out.
static SHULKER: &[Part] = &[
    p([12., 8., 12.], [0.0, 0.25, 0.0], [0., 0.], 0.0, 0.0), // shell base
    p([8., 8., 8.], [0.0, 0.75, 0.0], [0., 0.], 0.0, 0.0),   // shell lid
    p([6., 6., 6.], [0.0, 0.65, 0.0], [0., 0.], 0.0, 0.0),   // head peeking out
];

// Chicken: small body, head, two thin legs.
static CHICKEN: &[Part] = &[
    p([6., 8., 6.], [0.0, 0.38, 0.0], [0., 9.], 0.0, 0.0),
    p([4., 6., 3.], [0.0, 0.62, -0.18], [0., 0.], 0.0, 0.0),
    p([2., 5., 2.], [-0.09, 0.15, 0.0], [26., 2.], 0.0, 1.0),
    p([2., 5., 2.], [0.09, 0.15, 0.0], [26., 2.], 0.0, -1.0),
];

impl MobKind {
    pub fn cell(self) -> u32 {
        match self {
            MobKind::Pig => 0,
            MobKind::Cow => 1,
            MobKind::Sheep => 2,
            MobKind::Chicken => 3,
            MobKind::Creeper => 4,
            MobKind::Zombie => 5,
            MobKind::Villager => 6,
            MobKind::Dragon => 7,
            MobKind::Wither => 8,
            MobKind::Blaze => 9,
            MobKind::WitherSkeleton => 10,
            MobKind::Shulker => 11,
            MobKind::Ghast => 12,
        }
    }
    /// Inverse of [`cell`] for reconstructing a mob kind off the wire; unknown tags fall back to Pig.
    pub fn from_cell(c: u32) -> MobKind {
        MobKind::ALL.get(c as usize).copied().unwrap_or(MobKind::Pig)
    }
    pub fn hostile(self) -> bool {
        matches!(
            self,
            MobKind::Creeper
                | MobKind::Zombie
                | MobKind::Dragon
                | MobKind::Wither
                | MobKind::Blaze
                | MobKind::WitherSkeleton
                | MobKind::Shulker
                | MobKind::Ghast
        )
    }
    pub fn is_boss(self) -> bool {
        matches!(self, MobKind::Dragon | MobKind::Wither)
    }
    pub fn flies(self) -> bool {
        matches!(self, MobKind::Dragon | MobKind::Wither | MobKind::Ghast)
    }
    // Procedurally-skinned mobs sample their cell centre uniformly (no real texture map).
    pub fn uniform_skin(self) -> bool {
        matches!(
            self,
            MobKind::Dragon
                | MobKind::Wither
                | MobKind::Blaze
                | MobKind::WitherSkeleton
                | MobKind::Shulker
                | MobKind::Ghast
        )
    }
    pub fn max_health(self) -> f32 {
        match self {
            MobKind::Dragon => 200.0,
            MobKind::Wither => 150.0,
            // Matcha rebalances hostiles away from vanilla's flat 20: creepers are chunkier than skeletons,
            // and a ghast is a big fragile balloon rather than a tank.
            MobKind::Shulker => 30.0,
            MobKind::Ghast => 12.0,
            MobKind::Zombie | MobKind::Villager | MobKind::Blaze => 20.0,
            MobKind::Creeper => 16.0,
            MobKind::WitherSkeleton => 14.0,
            MobKind::Chicken => 4.0,
            _ => 10.0,
        }
    }
    pub fn height(self) -> f32 {
        match self {
            MobKind::Dragon => 4.0,
            MobKind::Ghast => 4.0,
            MobKind::Wither => 3.2,
            MobKind::WitherSkeleton => 2.4,
            MobKind::Zombie | MobKind::Villager => 1.9,
            MobKind::Blaze => 1.8,
            MobKind::Creeper => 1.6,
            MobKind::Shulker => 1.0,
            MobKind::Chicken => 0.7,
            _ => 0.9,
        }
    }
    pub fn hit_radius(self) -> f32 {
        match self {
            MobKind::Dragon => 2.2,
            MobKind::Ghast => 2.0,
            MobKind::Wither => 1.3,
            MobKind::Shulker => 0.55,
            _ => 0.45,
        }
    }
    pub fn contact_damage(self) -> f32 {
        match self {
            MobKind::Zombie => 4.0,
            MobKind::Dragon => 7.0,
            MobKind::Wither => 6.0,
            MobKind::Blaze | MobKind::WitherSkeleton => 5.0,
            MobKind::Shulker => 4.0,
            _ => 0.0,
        }
    }
    // Item ids dropped on death (auto-collected into the inventory).
    pub fn loot(self) -> &'static [Id] {
        match self {
            // Livestock give up raw meat (1118); it has to be cooked in a furnace before it feeds you.
            MobKind::Pig => &[1118],
            MobKind::Cow => &[1033, 1118],
            MobKind::Sheep => &[1118],
            MobKind::Chicken => &[1118, 1045],
            MobKind::Creeper => &[1034],
            MobKind::Zombie => &[1027],
            MobKind::Villager => &[],
            MobKind::Dragon => &[85, 25, 25],
            MobKind::Wither => &[1083, 1051, 1051],
            MobKind::Blaze => &[1053],
            MobKind::WitherSkeleton => &[1053, 1050],
            MobKind::Shulker => &[89, 1087],
            MobKind::Ghast => &[1034, 1034],
        }
    }
    // Matcha makes zombies notably fast; they're the pressure mob, so they out-run a walking player.
    fn speed(self) -> f32 {
        match self {
            MobKind::Chicken => 1.6,
            MobKind::Creeper => 1.5,
            MobKind::Zombie => 2.0,
            MobKind::Blaze => 1.4,
            MobKind::WitherSkeleton => 1.8,
            MobKind::Shulker => 0.0,
            MobKind::Villager => 0.9,
            _ => 1.15,
        }
    }
    fn parts(self) -> &'static [Part] {
        match self {
            MobKind::Pig | MobKind::Cow | MobKind::Sheep => QUAD,
            MobKind::Zombie | MobKind::Villager | MobKind::WitherSkeleton => BIPED,
            MobKind::Creeper => CREEPER,
            MobKind::Chicken => CHICKEN,
            MobKind::Dragon => DRAGON,
            MobKind::Wither => WITHER,
            MobKind::Blaze => BLAZE,
            MobKind::Shulker => SHULKER,
            MobKind::Ghast => GHAST,
        }
    }
}

pub struct Mob {
    pub kind: MobKind,
    pub pos: Vec3,
    pub vel: Vec3,
    pub yaw: f32,
    pub health: f32,
    pub attack_cd: f32,
    pub fuse: f32, // creeper explosion timer
    target_yaw: f32,
    wander: f32,
    anim: f32,
    on_ground: bool,
    rng: u32,
    /// Villagers only: which trade table this one keeps. Drawn from the spawn seed, so it's stable for
    /// the mob's lifetime even though mobs aren't saved.
    pub profession: u8,
    /// This individual's rolled stats, so two zombies aren't interchangeable.
    pub max_health: f32,
    pub speed: f32,
    pub elite: bool,
    /// Radius the mob refuses to come inside, set by the engine each tick. Anubis pushes the undead
    /// back; everything else leaves this at zero.
    pub repelled: f32,
    /// Sheep only: its coat has already been taken.
    pub sheared: bool,
}

/// Per-spawn stat jitter. Matcha retunes mobs by type; this adds variation *within* a type so an
/// encounter isn't fully predictable, plus a rare elite that reads as visibly dangerous.
pub struct Variation {
    pub health: f32,
    pub speed: f32,
    pub elite: bool,
}

const ELITE_CHANCE: f32 = 0.07;
const ELITE_HEALTH: f32 = 1.9;
const ELITE_SPEED: f32 = 1.15;
/// Jitter bounds, as a fraction either side of the type's base stat.
const HEALTH_JITTER: f32 = 0.15;
const SPEED_JITTER: f32 = 0.10;

/// Roll one mob's stats from its spawn seed. Bosses are excluded: a set-piece fight has to be the
/// same fight every time.
pub fn roll_variation(kind: MobKind, seed: u32) -> Variation {
    let base_health = kind.max_health();
    let base_speed = kind.speed();
    if kind.is_boss() {
        return Variation { health: base_health, speed: base_speed, elite: false };
    }
    let mut s = seed | 1;
    let hj = 1.0 + (xorshift(&mut s) * 2.0 - 1.0) * HEALTH_JITTER;
    let sj = 1.0 + (xorshift(&mut s) * 2.0 - 1.0) * SPEED_JITTER;
    // Only things that fight the player can be elite; an elite cow is just a confusing cow.
    let elite = kind.hostile() && xorshift(&mut s) < ELITE_CHANCE;
    Variation {
        health: base_health * hj * if elite { ELITE_HEALTH } else { 1.0 },
        speed: base_speed * sj * if elite { ELITE_SPEED } else { 1.0 },
        elite,
    }
}

fn xorshift(s: &mut u32) -> f32 {
    let mut x = *s;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    *s = x;
    (x >> 8) as f32 / 16_777_216.0 // [0,1)
}

/// The world queries a mob's physics needs, both understanding slab and stair geometry:
/// whether a point is inside solid material, and how high the surface under a column is.
pub struct Terrain<'a> {
    pub solid: &'a dyn Fn(f32, f32, f32) -> bool,
    /// (x, z, ceiling) -> the highest surface at or below `ceiling` in that column.
    pub surface: &'a dyn Fn(f32, f32, f32) -> Option<f32>,
}

include!("entity_s1.rs");
