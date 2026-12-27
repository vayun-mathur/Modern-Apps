//! 18 Clean-Room MK8D Items, Double Item Slots, Trailing Shields, and Item Deal Tables.

use crate::build_parts::ItemRule;

pub use crate::items_ai::{
    effective_pace, rubber_boost, AiDriver, AI_PACE, AI_PACE_MAX, RUBBER_GAIN, RUBBER_STEP,
};
pub use crate::items_sim::{
    tick_bananas, tick_bananas_full, tick_bombs, tick_shells, tick_shells_full, tick_shells_on,
    ShellHit,
};

/// Seconds before a grabbed item box respawns.
pub const BOX_RESPAWN: f32 = 6.5;
/// Green shell travel speed in m/s.
pub const SHELL_SPEED: f32 = 52.0;
/// Red homing shell travel speed in m/s.
pub const RED_SHELL_SPEED: f32 = 50.0;
/// Leader Striker (Blue Shell) travel speed in m/s.
pub const BLUE_SHELL_SPEED: f32 = 68.0;
/// Shell lifetime in seconds before fizzling.
pub const SHELL_LIFE: f32 = 8.0;
/// Leader Striker (Blue Shell) max lifetime.
pub const BLUE_SHELL_LIFE: f32 = 16.0;
/// Banana hazard lifetime in seconds.
pub const BANANA_LIFE: f32 = 25.0;
/// Blast Bomb fuse duration before detonating.
pub const BOMB_FUSE: f32 = 2.6;
/// Blast Bomb / Blue Shell blast radius in metres.
pub const BLAST_RADIUS: f32 = 8.5;
/// Sonic Horn radial shockwave radius in metres.
pub const SONIC_HORN_RADIUS: f32 = 11.5;
/// Item-box grab radius in metres.
pub const BOX_RADIUS: f32 = 3.6;
/// Banana hit radius in metres.
pub const BANANA_RADIUS: f32 = 2.0;

/// All 18 clean-room race & battle items.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum HeldItem {
    /// Empty slot.
    #[default]
    None,
    /// Single speed boost.
    Mushroom,
    /// 3 speed boost charges.
    TripleMushroom,
    /// Rapid unlimited boosts for 6 seconds.
    GoldenMushroom,
    /// Straight wall-bouncing projectile.
    GreenShell,
    /// 3 orbiting green shells.
    TripleGreen,
    /// Homing projectile targeting rival ahead.
    RedShell,
    /// 3 orbiting homing red shells.
    TripleRed,
    /// Leader Striker (Blue Shell): races down track to blast 1st place.
    BlueShell,
    /// Dropped Slip Peel hazard.
    Banana,
    /// 3 trailing/deployable Slip Peels.
    TripleBanana,
    /// Arc-thrown Blast Bomb with timed explosion radius.
    Bomb,
    /// Sonic Horn shockwave destroying hazards & incoming Blue Shells.
    SonicHorn,
    /// Storm Zap (Lightning): shrinks & slows all rivals.
    Lightning,
    /// Turbo Missile (Bullet): high-speed autopilot surge.
    Bullet,
    /// Invincibility Star.
    Star,
    /// Coin Pack (+2 instant coins).
    CoinPack,
    /// Phantom Cloak: steals rival item & grants brief intangibility.
    Phantom,
}

impl HeldItem {
    /// Wire token emitted in HUD telemetry JSON.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::None => "none",
            Self::Mushroom => "mushroom",
            Self::TripleMushroom => "triple_mushroom",
            Self::GoldenMushroom => "golden_mushroom",
            Self::GreenShell => "green_shell",
            Self::TripleGreen => "triple_green",
            Self::RedShell => "red_shell",
            Self::TripleRed => "triple_red",
            Self::BlueShell => "blue_shell",
            Self::Banana => "banana",
            Self::TripleBanana => "triple_banana",
            Self::Bomb => "bomb",
            Self::SonicHorn => "sonic_horn",
            Self::Lightning => "lightning",
            Self::Bullet => "bullet",
            Self::Star => "star",
            Self::CoinPack => "coin_pack",
            Self::Phantom => "phantom",
        }
    }

    /// Initial charge count when dealt into a slot.
    pub fn initial_charges(self) -> u8 {
        match self {
            Self::None => 0,
            Self::TripleMushroom | Self::TripleGreen | Self::TripleRed | Self::TripleBanana => 3,
            _ => 1,
        }
    }

    /// True if this item can be trailed behind the kart as a rear shield.
    pub fn can_trail(self) -> bool {
        matches!(self, Self::GreenShell | Self::RedShell | Self::Banana)
    }
}

/// One inventory slot holding an item and remaining charges.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ItemSlot {
    /// Active item kind.
    pub item: HeldItem,
    /// Remaining uses (`1` or `3` for triples).
    pub charges: u8,
}

impl ItemSlot {
    /// Construct a fresh slot with default charges.
    pub fn new(item: HeldItem) -> Self {
        Self { item, charges: item.initial_charges() }
    }

    /// True when empty.
    pub fn is_empty(self) -> bool {
        self.item == HeldItem::None || self.charges == 0
    }
}

/// A pickup box on the track (single or double).
#[derive(Debug, Clone)]
pub struct ItemBox {
    /// Arc position of the box.
    pub track_s: f32,
    /// Lane offset in metres.
    pub lane: f32,
    /// True for a Double Item Box (fills both slots at once).
    pub is_double: bool,
    /// Seconds until it comes back after being taken.
    pub respawn_left: f32,
}

/// Shell projectile flavor.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ShellKind {
    /// Straight wall-bouncing green shell.
    Green,
    /// Homing red shell locking onto rival ahead.
    Red,
    /// Leader Striker (Blue Shell) hunting 1st place down the centerline.
    BlueLeader,
}

/// A live shell projectile.
#[derive(Debug, Clone)]
pub struct Shell {
    /// Who fired it (immune during grace).
    pub owner: usize,
    /// World X.
    pub x: f32,
    /// World Y.
    pub y: f32,
    /// World Z.
    pub z: f32,
    /// Heading yaw.
    pub yaw: f32,
    /// Arc position along the track.
    pub track_s: f32,
    /// True for Red/Blue homing behavior.
    pub homing: bool,
    /// Specific shell flavor.
    pub kind: ShellKind,
    /// Remaining outer-wall bounces (Green Shells).
    pub bounces_left: u8,
    /// Seconds left before fizzling.
    pub life: f32,
    /// Grace timer for owner.
    pub grace: f32,
}

/// A dropped Slip Peel (Banana) hazard sitting on the road.
#[derive(Debug, Clone)]
pub struct Banana {
    /// Who dropped it.
    pub owner: usize,
    /// World X.
    pub x: f32,
    /// World Y.
    pub y: f32,
    /// World Z.
    pub z: f32,
    /// Seconds left before despawning.
    pub life: f32,
    /// Grace timer for dropper.
    pub grace: f32,
}

/// An arc-thrown Blast Bomb with timed explosion radius.
#[derive(Debug, Clone)]
pub struct BlastBomb {
    /// Who threw it.
    pub owner: usize,
    /// World X.
    pub x: f32,
    /// World Y.
    pub y: f32,
    /// World Z.
    pub z: f32,
    /// Horizontal velocity X.
    pub vx: f32,
    /// Vertical velocity Y.
    pub vy: f32,
    /// Horizontal velocity Z.
    pub vz: f32,
    /// Seconds remaining until detonation.
    pub fuse: f32,
    /// Grace timer for thrower.
    pub grace: f32,
}

/// Visual blast effect ring (Blue Shell / Blast Bomb / Sonic Horn).
#[derive(Debug, Clone)]
pub struct BlastRing {
    /// World center X.
    pub x: f32,
    /// World center Y.
    pub y: f32,
    /// World center Z.
    pub z: f32,
    /// Maximum radius in metres.
    pub max_radius: f32,
    /// Remaining visual duration in seconds.
    pub time_left: f32,
    /// Total duration.
    pub duration: f32,
    /// Ring RGB color.
    pub color: [f32; 3],
}

/// Deterministic distance-weighted MK8D item table respecting [`ItemRule`].
pub fn deal_item_with_rule(
    position: usize,
    kart_count: usize,
    roll: u64,
    rule: ItemRule,
) -> HeldItem {
    match rule {
        ItemRule::NoItems => return HeldItem::None,
        ItemRule::ShellsOnly => {
            let b = (roll % 100) as usize;
            return if position == 0 {
                if b < 60 {
                    HeldItem::GreenShell
                } else {
                    HeldItem::TripleGreen
                }
            } else if position * 2 < kart_count {
                if b < 40 {
                    HeldItem::GreenShell
                } else if b < 75 {
                    HeldItem::RedShell
                } else {
                    HeldItem::TripleGreen
                }
            } else if b < 35 {
                HeldItem::TripleRed
            } else if b < 65 {
                HeldItem::RedShell
            } else if b < 85 {
                HeldItem::BlueShell
            } else {
                HeldItem::TripleGreen
            };
        }
        ItemRule::Frantic => {
            let pool = [
                HeldItem::TripleMushroom,
                HeldItem::GoldenMushroom,
                HeldItem::TripleRed,
                HeldItem::BlueShell,
                HeldItem::Bomb,
                HeldItem::SonicHorn,
                HeldItem::Lightning,
                HeldItem::Bullet,
                HeldItem::Star,
                HeldItem::Phantom,
            ];
            return pool[(roll as usize) % pool.len()];
        }
        ItemRule::Normal => {}
    }

    if kart_count <= 1 {
        return HeldItem::Mushroom;
    }
    let b = (roll % 100) as usize;
    if position == 0 {
        if b < 30 {
            HeldItem::Banana
        } else if b < 55 {
            HeldItem::CoinPack
        } else if b < 78 {
            HeldItem::GreenShell
        } else if b < 90 {
            HeldItem::SonicHorn
        } else {
            HeldItem::Mushroom
        }
    } else if position * 3 < kart_count {
        if b < 20 {
            HeldItem::RedShell
        } else if b < 36 {
            HeldItem::GreenShell
        } else if b < 50 {
            HeldItem::Mushroom
        } else if b < 62 {
            HeldItem::TripleBanana
        } else if b < 74 {
            HeldItem::Bomb
        } else if b < 84 {
            HeldItem::TripleGreen
        } else if b < 92 {
            HeldItem::SonicHorn
        } else {
            HeldItem::CoinPack
        }
    } else if position * 3 < kart_count * 2 {
        if b < 18 {
            HeldItem::TripleMushroom
        } else if b < 34 {
            HeldItem::RedShell
        } else if b < 48 {
            HeldItem::TripleRed
        } else if b < 60 {
            HeldItem::BlueShell
        } else if b < 72 {
            HeldItem::Phantom
        } else if b < 84 {
            HeldItem::Bomb
        } else if b < 92 {
            HeldItem::Star
        } else {
            HeldItem::GoldenMushroom
        }
    } else if b < 22 {
        HeldItem::Bullet
    } else if b < 42 {
        HeldItem::Star
    } else if b < 60 {
        HeldItem::GoldenMushroom
    } else if b < 76 {
        HeldItem::Lightning
    } else if b < 90 {
        HeldItem::TripleMushroom
    } else {
        HeldItem::BlueShell
    }
}

/// Default Normal-rule weighted item deal (compatibility wrapper).
pub fn deal_item_weighted(position: usize, kart_count: usize, roll: u64) -> HeldItem {
    deal_item_with_rule(position, kart_count, roll, ItemRule::Normal)
}

/// Simple position-based item deal (compatibility helper).
pub fn deal_item(position: usize, kart_count: usize) -> HeldItem {
    if kart_count <= 1 {
        return HeldItem::Mushroom;
    }
    if position * 2 >= kart_count {
        HeldItem::RedShell
    } else {
        HeldItem::Mushroom
    }
}

#[cfg(test)]
mod items_tests;
