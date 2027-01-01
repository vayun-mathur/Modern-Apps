#![forbid(unsafe_code)]
//! Adaptive audio jitter buffer with RFC 3550 EWMA delay adaptation and smooth fade-out PLC.

use std::collections::BTreeMap;

/// Duration of one standard voice frame in milliseconds.
pub const FRAME_DURATION_MS: u32 = 20;
/// Minimum adaptive playout target depth (40 ms = 2 frames).
pub const MIN_TARGET_FRAMES: usize = 2;
/// Maximum adaptive playout target depth (200 ms = 10 frames).
pub const MAX_TARGET_FRAMES: usize = 10;
/// Hard queue cap (320 ms = 16 frames) to bound latency on bursts.
pub const MAX_QUEUE_FRAMES: usize = 16;

/// Codec identity tagged on buffered packets.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FrameCodec {
    /// Raw RFC 7587 Opus payload (decoded via Android `MediaCodec`).
    Opus,
    /// ITU-T G.711 μ-law (`PCMU`).
    Pcmu,
    /// ITU-T G.711 A-law (`PCMA`).
    Pcma,
}

/// One queued RTP audio packet.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BufferedPacket {
    /// Codec of `payload`.
    pub codec: FrameCodec,
    /// Encoded RTP payload bytes.
    pub payload: Vec<u8>,
}

/// Outcome of popping the next 20 ms playout slot from [`AdaptiveJitterBuffer`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PopOutcome {
    /// Buffer is still pre-filling initial frames; caller should wait.
    Buffering,
    /// Next in-order packet ready for decoding/playout.
    Packet(BufferedPacket),
    /// Expected sequence slot did not arrive in time; caller should invoke PLC.
    Missing,
}

/// Adaptive audio jitter buffer handling 16-bit RTP sequence wraparound, out-of-order
/// delivery, RFC 3550 EWMA jitter estimation, and bounded latency shedding.
#[derive(Debug)]
pub struct AdaptiveJitterBuffer {
    queue: BTreeMap<i64, BufferedPacket>,
    started: bool,
    next_play_seq: Option<i64>,
    last_ext_seq: Option<i64>,
    last_arrival_ms: Option<i64>,
    last_packet_time_ms: Option<i64>,
    jitter_ms: f64,
    target_frames: usize,
    dropped_late: u64,
    dropped_overflow: u64,
    concealed_frames: u64,
}

impl Default for AdaptiveJitterBuffer {
    fn default() -> Self {
        Self::new()
    }
}

impl AdaptiveJitterBuffer {
    /// Create a fresh jitter buffer starting at the minimum 40 ms target delay.
    #[must_use]
    pub fn new() -> Self {
        Self {
            queue: BTreeMap::new(),
            started: false,
            next_play_seq: None,
            last_ext_seq: None,
            last_arrival_ms: None,
            last_packet_time_ms: None,
            jitter_ms: 0.0,
            target_frames: MIN_TARGET_FRAMES,
            dropped_late: 0,
            dropped_overflow: 0,
            concealed_frames: 0,
        }
    }

    /// Push a received RTP audio packet with its 16-bit sequence number and monotonic
    /// arrival time in milliseconds.
    pub fn push(&mut self, seq16: u16, arrival_ms: i64, codec: FrameCodec, payload: Vec<u8>) {
        let ext_seq = self.unwrap_seq(seq16);
        self.update_jitter(ext_seq, arrival_ms);

        if let Some(play_seq) = self.next_play_seq {
            if ext_seq < play_seq {
                // Arrived after its playout slot already passed.
                self.dropped_late = self.dropped_late.saturating_add(1);
                return;
            }
        }

        let _ = self.queue.insert(ext_seq, BufferedPacket { codec, payload });
        self.enforce_max_depth();
    }

    /// Pop the next 20 ms playout slot.
    pub fn pop(&mut self) -> PopOutcome {
        if !self.started {
            if self.queue.len() < self.target_frames {
                return PopOutcome::Buffering;
            }
            let Some(&first_seq) = self.queue.keys().next() else {
                return PopOutcome::Buffering;
            };
            self.started = true;
            self.next_play_seq = Some(first_seq);
        }

        let Some(expected) = self.next_play_seq else {
            return PopOutcome::Buffering;
        };

        if let Some(pkt) = self.queue.remove(&expected) {
            self.next_play_seq = Some(expected + 1);
            return PopOutcome::Packet(pkt);
        }

        // If the queue is empty, report a missing frame (PLC) without letting
        // `next_play_seq` drift infinitely far ahead during silence/DTX pauses.
        if let Some(&oldest) = self.queue.keys().next() {
            if oldest > expected {
                let gap = oldest - expected;
                if gap > i64::try_from(MAX_QUEUE_FRAMES).unwrap_or(16) {
                    // Large discontinuity (e.g. DTX/silence suppression or SSRC reset): resync.
                    self.next_play_seq = Some(oldest);
                    if let Some(pkt) = self.queue.remove(&oldest) {
                        self.next_play_seq = Some(oldest + 1);
                        return PopOutcome::Packet(pkt);
                    }
                }
                self.next_play_seq = Some(expected + 1);
                self.concealed_frames = self.concealed_frames.saturating_add(1);
                return PopOutcome::Missing;
            }
        }

        self.concealed_frames = self.concealed_frames.saturating_add(1);
        PopOutcome::Missing
    }

    /// Reset all queued packets and estimator state (e.g. on codec switch or reconnect).
    pub fn reset(&mut self) {
        self.queue.clear();
        self.started = false;
        self.next_play_seq = None;
        self.last_ext_seq = None;
        self.last_arrival_ms = None;
        self.last_packet_time_ms = None;
        self.jitter_ms = 0.0;
        self.target_frames = MIN_TARGET_FRAMES;
    }

    /// Current adaptive playout target depth in 20 ms frames (`2..=10`, i.e. 40 ms..200 ms).
    #[must_use]
    pub fn target_frames(&self) -> usize {
        self.target_frames
    }

    /// Current adaptive playout target delay in milliseconds (`40..=200`).
    #[must_use]
    pub fn target_delay_ms(&self) -> u32 {
        u32::try_from(self.target_frames).unwrap_or(u32::MAX).saturating_mul(FRAME_DURATION_MS)
    }

    /// Current RFC 3550 EWMA interarrival jitter estimate in milliseconds.
    #[must_use]
    pub fn jitter_ms(&self) -> f64 {
        self.jitter_ms
    }

    /// Number of packets currently queued.
    #[must_use]
    pub fn len(&self) -> usize {
        self.queue.len()
    }

    /// True when no packets are queued.
    #[must_use]
    pub fn is_empty(&self) -> bool {
        self.queue.is_empty()
    }

    /// Count of late packets dropped because their slot was already played.
    #[must_use]
    pub fn dropped_late(&self) -> u64 {
        self.dropped_late
    }

    /// Count of oldest packets shed due to queue overflow.
    #[must_use]
    pub fn dropped_overflow(&self) -> u64 {
        self.dropped_overflow
    }

    /// Count of missing slots filled via packet-loss concealment.
    #[must_use]
    pub fn concealed_frames(&self) -> u64 {
        self.concealed_frames
    }

    fn unwrap_seq(&mut self, seq16: u16) -> i64 {
        let Some(last) = self.last_ext_seq else {
            let ext = i64::from(seq16);
            self.last_ext_seq = Some(ext);
            return ext;
        };
        let last_low = (last.rem_euclid(65_536)) as u16;
        let delta = seq16.wrapping_sub(last_low) as i16;
        let candidate = last + i64::from(delta);
        if candidate > last {
            self.last_ext_seq = Some(candidate);
        }
        candidate
    }

    fn update_jitter(&mut self, ext_seq: i64, arrival_ms: i64) {
        let pkt_time_ms = ext_seq.saturating_mul(i64::from(FRAME_DURATION_MS));
        if let (Some(prev_arr), Some(prev_pkt)) = (self.last_arrival_ms, self.last_packet_time_ms) {
            let transit_delta = (arrival_ms - prev_arr) - (pkt_time_ms - prev_pkt);
            let abs_d = transit_delta.unsigned_abs() as f64;
            // RFC 3550 §6.4.1 EWMA: J(i) = J(i-1) + (|D(i-1,i)| - J(i-1)) / 16
            self.jitter_ms += (abs_d - self.jitter_ms) / 16.0;
            let desired_ms = (2.0 * self.jitter_ms + f64::from(FRAME_DURATION_MS)).ceil();
            let frames = (desired_ms / f64::from(FRAME_DURATION_MS)).ceil().max(0.0) as usize;
            self.target_frames = frames.clamp(MIN_TARGET_FRAMES, MAX_TARGET_FRAMES);
        }
        self.last_arrival_ms = Some(arrival_ms);
        self.last_packet_time_ms = Some(pkt_time_ms);
    }

    fn enforce_max_depth(&mut self) {
        while self.queue.len() > MAX_QUEUE_FRAMES {
            if let Some((&oldest_seq, _)) = self.queue.iter().next() {
                let _ = self.queue.remove(&oldest_seq);
                self.dropped_overflow = self.dropped_overflow.saturating_add(1);
                if let Some(play_seq) = self.next_play_seq {
                    if oldest_seq >= play_seq {
                        self.next_play_seq = Some(oldest_seq + 1);
                    }
                }
            } else {
                break;
            }
        }
    }
}

/// Smooth fade-out packet-loss concealment (PLC) for decoded 48 kHz mono 20 ms PCM frames.
#[derive(Debug)]
pub struct PcmPlc {
    last_frame: Vec<i16>,
    consecutive_losses: u32,
}

impl Default for PcmPlc {
    fn default() -> Self {
        Self::new(crate::g711::FRAME_SAMPLES_48K)
    }
}

impl PcmPlc {
    /// Create a PLC state sized for `frame_samples` mono PCM samples.
    #[must_use]
    pub fn new(frame_samples: usize) -> Self {
        Self { last_frame: vec![0; frame_samples], consecutive_losses: 0 }
    }

    /// Record a validly decoded frame so future losses can decay smoothly from it.
    pub fn observe_valid(&mut self, samples: &[i16]) {
        self.last_frame.clear();
        self.last_frame.extend_from_slice(samples);
        self.consecutive_losses = 0;
    }

    /// Synthesize a smooth fade-out concealment frame for one missing 20 ms slot.
    #[must_use]
    pub fn conceal(&mut self) -> Vec<i16> {
        self.consecutive_losses = self.consecutive_losses.saturating_add(1);
        let len = self.last_frame.len();
        if self.consecutive_losses > 5 {
            return vec![0; len];
        }
        // Exponential attenuation (0.75^k) with per-sample linear ramp to avoid clicks.
        let gain_start = 0.75_f32.powi(i32::try_from(self.consecutive_losses - 1).unwrap_or(5));
        let gain_end = gain_start * 0.75;
        let denom = len.max(1) as f32;
        let mut out = Vec::with_capacity(len);
        for (i, &sample) in self.last_frame.iter().enumerate() {
            let t = (i as f32) / denom;
            let gain = gain_start + (gain_end - gain_start) * t;
            let scaled = (f32::from(sample) * gain).round();
            let clamped = scaled.clamp(f32::from(i16::MIN), f32::from(i16::MAX)) as i16;
            out.push(clamped);
        }
        out
    }
}
