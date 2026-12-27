//! Yuu avatar trait parsing and color/scale helpers for `kart_engine`.
//!
//! Mirrors `:library:avatar`'s `YuuTraits` fields (camelCase + snake_case JSON
//! aliases) so a player's sculpted Yuu sits behind the wheel in 3D.

use serde::{Deserialize, Serialize};

/// Subset of `YuuFaceConfig` JSON traits rendered inside the kart cockpit.
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
pub struct YuuDriverTraits {
    /// Face shape index `0..7`.
    #[serde(default, alias = "faceShape")]
    pub face_shape: i32,
    /// ARGB skin tone color.
    #[serde(default, alias = "skinTone")]
    pub skin_tone: u64,
    /// Ear size `0..1`.
    #[serde(default = "half", alias = "earSize")]
    pub ear_size: f32,
    /// Body height `0..1`.
    #[serde(default = "half", alias = "bodyHeight")]
    pub body_height: f32,
    /// Body weight `0..1`.
    #[serde(default = "half", alias = "bodyWeight")]
    pub body_weight: f32,
    /// Hair style index `0..11`.
    #[serde(default, alias = "hairStyle")]
    pub hair_style: i32,
    /// ARGB hair color.
    #[serde(default, alias = "hairColor")]
    pub hair_color: u64,
    /// Eye style index `0..11`.
    #[serde(default, alias = "eyeStyle")]
    pub eye_style: i32,
    /// ARGB eye iris color.
    #[serde(default, alias = "eyeColor")]
    pub eye_color: u64,
    /// Brow style index `0..7`.
    #[serde(default, alias = "browStyle")]
    pub brow_style: i32,
    /// ARGB brow color.
    #[serde(default, alias = "browColor")]
    pub brow_color: u64,
    /// Mouth style index `0..11`.
    #[serde(default, alias = "mouthStyle")]
    pub mouth_style: i32,
    /// ARGB mouth color.
    #[serde(default, alias = "mouthColor")]
    pub mouth_color: u64,
    /// Glasses style (`0` = none, `1..=6` = styles).
    #[serde(default, alias = "glassesStyle")]
    pub glasses_style: i32,
    /// ARGB glasses frame color.
    #[serde(default, alias = "glassesColor")]
    pub glasses_color: u64,
    /// Facial hair style (`0` = none, `1..=5` = styles).
    #[serde(default, alias = "beardStyle")]
    pub beard_style: i32,
    /// Headwear style (`0` = none, `1..=5` = styles).
    #[serde(default, alias = "hatStyle")]
    pub hat_style: i32,
    /// ARGB headwear color.
    #[serde(default, alias = "hatColor")]
    pub hat_color: u64,
    /// Outfit style (`0` = Tee, `1` = Hoodie, `2` = Jacket, `3` = Jersey).
    #[serde(default, alias = "outfitStyle")]
    pub outfit_style: i32,
    /// ARGB primary shirt color.
    #[serde(default, alias = "shirtColor")]
    pub shirt_color: u64,
    /// ARGB accent/trim color.
    #[serde(default, alias = "accentColor")]
    pub accent_color: u64,
}

fn half() -> f32 {
    0.5
}

impl Default for YuuDriverTraits {
    fn default() -> Self {
        Self {
            face_shape: 0,
            skin_tone: 0xFFE8_B48A,
            ear_size: 0.5,
            body_height: 0.5,
            body_weight: 0.5,
            hair_style: 1,
            hair_color: 0xFF2B_2B2B,
            eye_style: 0,
            eye_color: 0xFF2B_2B2B,
            brow_style: 0,
            brow_color: 0xFF2B_2B2B,
            mouth_style: 0,
            mouth_color: 0xFFB3_4A4A,
            glasses_style: 0,
            glasses_color: 0xFF26_2A30,
            beard_style: 0,
            hat_style: 0,
            hat_color: 0xFFD9_443E,
            outfit_style: 0,
            shirt_color: 0xFF38_7AD6,
            accent_color: 0xFFF0_F2F7,
        }
    }
}

impl YuuDriverTraits {
    /// Parse a `YuuFaceConfig` JSON string; returns `None` if blank or invalid.
    pub fn from_config_json(json: &str) -> Option<Self> {
        let trimmed = json.trim();
        if trimmed.is_empty() || !trimmed.starts_with('{') {
            return None;
        }
        serde_json::from_str(trimmed).ok()
    }

    /// Skin RGB `0..=1`.
    pub fn skin_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.skin_tone, [0.91, 0.71, 0.54])
    }

    /// Hair RGB `0..=1`.
    pub fn hair_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.hair_color, [0.17, 0.17, 0.17])
    }

    /// Eye iris RGB `0..=1`.
    pub fn eye_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.eye_color, [0.18, 0.14, 0.11])
    }

    /// Eyebrow RGB `0..=1`.
    pub fn brow_rgb(&self) -> [f32; 3] {
        if self.brow_color != 0 {
            argb_to_rgb(self.brow_color, [0.17, 0.13, 0.09])
        } else {
            self.hair_rgb()
        }
    }

    /// Mouth RGB `0..=1`.
    pub fn mouth_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.mouth_color, [0.70, 0.29, 0.29])
    }

    /// Glasses frame RGB `0..=1`.
    pub fn glasses_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.glasses_color, [0.16, 0.17, 0.20])
    }

    /// Headwear primary RGB `0..=1`.
    pub fn hat_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.hat_color, [0.85, 0.27, 0.25])
    }

    /// Primary outfit shirt RGB `0..=1`.
    pub fn shirt_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.shirt_color, [0.22, 0.48, 0.84])
    }

    /// Outfit collar/accent RGB `0..=1`.
    pub fn accent_rgb(&self) -> [f32; 3] {
        argb_to_rgb(self.accent_color, [0.94, 0.95, 0.97])
    }

    /// Head non-uniform scale from `face_shape` (matching `:library:avatar`).
    pub fn head_scale(&self) -> [f32; 3] {
        match self.face_shape.rem_euclid(8) {
            1 => [0.95, 1.0, 0.95],
            2 => [1.08, 0.96, 0.96],
            3 => [1.05, 1.0, 1.0],
            4 => [0.92, 1.08, 0.94],
            5 => [1.10, 1.0, 1.0],
            6 => [1.02, 0.98, 1.0],
            7 => [1.12, 0.94, 1.0],
            _ => [1.0, 1.0, 1.0],
        }
    }
}

fn argb_to_rgb(argb: u64, fallback: [f32; 3]) -> [f32; 3] {
    if argb == 0 {
        return fallback;
    }
    let r = ((argb >> 16) & 0xFF) as f32 / 255.0;
    let g = ((argb >> 8) & 0xFF) as f32 / 255.0;
    let b = (argb & 0xFF) as f32 / 255.0;
    [r, g, b]
}
