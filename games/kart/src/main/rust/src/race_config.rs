//! Game mode, AI difficulty, item rules, and complete race configuration.

use crate::build_parts::KartBuild;
use crate::physics::SpeedClass;

/// Playable game modes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum GameMode {
    /// 4-race Cup championship with cumulative points & trophies.
    #[default]
    GrandPrix,
    /// Custom VS race with configurable AI difficulty & item rules.
    VsRace,
    /// Solo 3-lap time attack with 3 Turbo Mushrooms & Ghost playback.
    TimeTrials,
    /// Arena Balloon Battle: start with 3 balloons, score hits on rivals.
    BalloonBattle,
    /// Arena Coin Runners: collect the most coins in a timed round.
    CoinRunners,
}

impl GameMode {
    /// Decode from JNI integer (`0..=4`).
    pub fn from_id(id: i32) -> Self {
        match id {
            1 => Self::VsRace,
            2 => Self::TimeTrials,
            3 => Self::BalloonBattle,
            4 => Self::CoinRunners,
            _ => Self::GrandPrix,
        }
    }

    /// True for arena battle modes.
    pub fn is_battle(self) -> bool {
        matches!(self, Self::BalloonBattle | Self::CoinRunners)
    }
}

/// AI skill tier for VS Race and general tuning.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum AiDifficulty {
    /// Relaxed AI pace and forgiving item usage.
    Easy,
    /// Standard balanced arcade AI.
    #[default]
    Normal,
    /// Aggressive racing lines, frequent drifting, sharp item timing.
    Hard,
}

impl AiDifficulty {
    /// Decode from JNI integer (`0..=2`).
    pub fn from_id(id: i32) -> Self {
        match id {
            0 => Self::Easy,
            2 => Self::Hard,
            _ => Self::Normal,
        }
    }

    /// Multiplier applied to AI pace.
    pub fn pace_mult(self) -> f32 {
        match self {
            Self::Easy => 0.88,
            Self::Normal => 1.00,
            Self::Hard => 1.09,
        }
    }
}

/// Item pool rules for VS Race & Battle modes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ItemRule {
    /// Standard distance-weighted MK8D item table.
    #[default]
    Normal,
    /// High-impact chaotic items across all positions.
    Frantic,
    /// Green, Triple Green, Red, Triple Red, and Leader Striker shells only.
    ShellsOnly,
    /// No item boxes spawn; pure driving skill.
    NoItems,
}

impl ItemRule {
    /// Decode from JNI integer (`0..=3`).
    pub fn from_id(id: i32) -> Self {
        match id {
            1 => Self::Frantic,
            2 => Self::ShellsOnly,
            3 => Self::NoItems,
            _ => Self::Normal,
        }
    }
}

/// Full configuration bundle for starting a race or battle session.
#[derive(Debug, Clone, Copy)]
pub struct RaceConfig {
    /// Course id (`0..16` for circuits, `16..18` for battle arenas).
    pub track_id: usize,
    /// Speed class (`50cc`, `100cc`, `150cc`, `Mirror 150cc`, `200cc`).
    pub speed_class: SpeedClass,
    /// Active game mode.
    pub mode: GameMode,
    /// AI skill level.
    pub ai_difficulty: AiDifficulty,
    /// Item rule set.
    pub item_rule: ItemRule,
    /// Auto-accelerate assist for local human driver.
    pub auto_accel: bool,
    /// Smart-steering boundary assist for local human driver.
    pub smart_steer: bool,
    /// Local player's customized driver + vehicle build.
    pub player_build: KartBuild,
}

impl Default for RaceConfig {
    fn default() -> Self {
        Self {
            track_id: 0,
            speed_class: SpeedClass::Cc100,
            mode: GameMode::GrandPrix,
            ai_difficulty: AiDifficulty::Normal,
            item_rule: ItemRule::Normal,
            auto_accel: false,
            smart_steer: false,
            player_build: KartBuild::default(),
        }
    }
}
