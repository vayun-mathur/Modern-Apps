//! Time Trials ghost recorder, compact serializer, and 60 Hz interpolated playback.
//!
//! Samples the player's `(x, y, z, yaw)` at 10 Hz (every 6 ticks) during a Time
//! Trial run and interpolates smoothly between frames on playback to render a
//! translucent 3D Ghost Kart.

/// Ticks between recorded ghost keyframes (60 Hz / 6 = 10 Hz).
pub const GHOST_SAMPLE_STRIDE: u64 = 6;
/// Maximum stored keyframes (~5 minutes at 10 Hz) to bound memory & DataStore size.
pub const MAX_GHOST_FRAMES: usize = 3_000;

/// One sampled ghost transform keyframe.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct GhostFrame {
    /// World X.
    pub x: f32,
    /// World Y.
    pub y: f32,
    /// World Z.
    pub z: f32,
    /// Heading yaw in radians.
    pub yaw: f32,
}

/// Recorded or loaded ghost run.
#[derive(Debug, Clone, Default)]
pub struct GhostTrack {
    /// Keyframes sampled every [`GHOST_SAMPLE_STRIDE`] ticks.
    pub frames: Vec<GhostFrame>,
}

impl GhostTrack {
    /// Record one tick's kart transform if it falls on a sample stride.
    pub fn record_tick(&mut self, tick: u64, x: f32, y: f32, z: f32, yaw: f32) {
        if tick % GHOST_SAMPLE_STRIDE != 0 || self.frames.len() >= MAX_GHOST_FRAMES {
            return;
        }
        if x.is_finite() && y.is_finite() && z.is_finite() && yaw.is_finite() {
            self.frames.push(GhostFrame { x, y, z, yaw });
        }
    }

    /// Sample smoothly interpolated ghost transform at 60 Hz `tick`.
    pub fn sample_at(&self, tick: u64) -> Option<GhostFrame> {
        if self.frames.is_empty() {
            return None;
        }
        let idx = (tick / GHOST_SAMPLE_STRIDE) as usize;
        if idx >= self.frames.len() - 1 {
            return self.frames.last().copied();
        }
        let a = self.frames[idx];
        let b = self.frames[idx + 1];
        let frac = (tick % GHOST_SAMPLE_STRIDE) as f32 / GHOST_SAMPLE_STRIDE as f32;
        let dyaw = crate::track::wrap_angle(b.yaw - a.yaw);
        Some(GhostFrame {
            x: a.x + (b.x - a.x) * frac,
            y: a.y + (b.y - a.y) * frac,
            z: a.z + (b.z - a.z) * frac,
            yaw: a.yaw + dyaw * frac,
        })
    }

    /// Encode to a compact semicolon-separated string (`x,y,z,yaw;...`).
    pub fn encode(&self) -> String {
        let mut out = String::with_capacity(self.frames.len() * 24);
        for (i, f) in self.frames.iter().enumerate() {
            if i > 0 {
                out.push(';');
            }
            out.push_str(&format!("{:.2},{:.2},{:.2},{:.3}", f.x, f.y, f.z, f.yaw));
        }
        out
    }

    /// Decode from a compact string; ignores malformed tokens cleanly.
    pub fn decode(data: &str) -> Self {
        let mut frames = Vec::new();
        if data.trim().is_empty() {
            return Self { frames };
        }
        for tok in data.split(';').take(MAX_GHOST_FRAMES) {
            let mut parts = tok.split(',');
            let (Some(xs), Some(ys), Some(zs), Some(yaws)) =
                (parts.next(), parts.next(), parts.next(), parts.next())
            else {
                continue;
            };
            if let (Ok(x), Ok(y), Ok(z), Ok(yaw)) = (
                xs.trim().parse::<f32>(),
                ys.trim().parse::<f32>(),
                zs.trim().parse::<f32>(),
                yaws.trim().parse::<f32>(),
            ) {
                if x.is_finite() && y.is_finite() && z.is_finite() && yaw.is_finite() {
                    frames.push(GhostFrame { x, y, z, yaw });
                }
            }
        }
        Self { frames }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ghost_records_interpolates_and_roundtrips() {
        let mut g = GhostTrack::default();
        g.record_tick(0, 0.0, 0.0, 0.0, 0.0);
        g.record_tick(3, 99.0, 0.0, 0.0, 0.0); // ignored (not on stride)
        g.record_tick(6, 12.0, 2.0, -6.0, 0.6);
        assert_eq!(g.frames.len(), 2);

        let mid = g.sample_at(3).expect("mid sample");
        assert!((mid.x - 6.0).abs() < 1e-3);
        assert!((mid.y - 1.0).abs() < 1e-3);
        assert!((mid.z + 3.0).abs() < 1e-3);
        assert!((mid.yaw - 0.3).abs() < 1e-3);

        let encoded = g.encode();
        let decoded = GhostTrack::decode(&encoded);
        assert_eq!(decoded.frames.len(), 2);
        assert!((decoded.frames[1].x - 12.0).abs() < 0.02);
        assert!((decoded.frames[1].yaw - 0.6).abs() < 0.01);
    }

    #[test]
    fn ghost_decode_ignores_malformed_entries() {
        let g = GhostTrack::decode("bad;1.0,2.0,3.0,0.5;NaN,0,0,0;4,5,6");
        assert_eq!(g.frames.len(), 1);
        assert_eq!(g.frames[0].x, 1.0);
    }
}
