#![forbid(unsafe_code)]
//! Per-participant SFU audio jitter buffering and multi-speaker 48 kHz PCM16 saturating mixer.

use std::collections::HashMap;
use std::time::{Duration, Instant};

use crate::g711::FRAME_SAMPLES_48K;
use crate::jitter::{AdaptiveJitterBuffer, FrameCodec, PcmPlc, PopOutcome};
use crate::sfu_proto::DemuxId;

const STALE_PARTICIPANT_TIMEOUT: Duration = Duration::from_secs(10);
const MAX_PARTICIPANTS: usize = 32;

/// JNI tag for a mixed 48 kHz mono 16-bit LE PCM frame (`tag=2 || pcm_le_bytes`).
pub const SFU_AUDIO_TAG_MIXED_PCM: u8 = 2;
/// JNI tag for a multi-participant Opus batch (`tag=4 || count:u8 || [demux:u32 BE, kind:u8, len:u16 BE, data]*`).
pub const SFU_AUDIO_TAG_OPUS_BATCH: u8 = 4;
/// Opus batch entry kind: valid Opus payload.
pub const SFU_OPUS_ENTRY_PACKET: u8 = 1;
/// Opus batch entry kind: missing slot (invoke per-participant PLC).
pub const SFU_OPUS_ENTRY_MISSING: u8 = 3;

/// One participant's popped Opus playout slot for per-stream decoding & mixing on Android.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParticipantOpusSlot {
    /// Remote participant's `demux_id`.
    pub demux_id: DemuxId,
    /// `Some(opus_bytes)` when a packet arrived, or `None` for packet-loss concealment.
    pub opus: Option<Vec<u8>>,
}

/// Output of one 20 ms playout pull from [`ParticipantAudioRouter`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PulledSfuAudio {
    /// Pre-mixed 48 kHz mono 16-bit LE PCM bytes (ready for `AudioTrack`).
    MixedPcm16(Vec<u8>),
    /// Per-participant jitter-buffered Opus frames (decoded per-demux via `OpusMediaCodec` then mixed).
    OpusBatch(Vec<ParticipantOpusSlot>),
}

/// Mix multiple 16-bit mono PCM speaker frames into a single output frame using saturating `i32`
/// summation (zero wrap-around distortion; handles unequal lengths cleanly).
#[must_use]
pub fn mix_pcm16_streams(streams: &[&[i16]]) -> Vec<i16> {
    let max_len = streams.iter().map(|s| s.len()).max().unwrap_or(0);
    if max_len == 0 {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(max_len);
    for idx in 0..max_len {
        let mut acc: i32 = 0;
        for stream in streams {
            if let Some(&sample) = stream.get(idx) {
                acc = acc.saturating_add(i32::from(sample));
            }
        }
        let clamped = acc.clamp(i32::from(i16::MIN), i32::from(i16::MAX)) as i16;
        out.push(clamped);
    }
    out
}

/// Convert little-endian PCM16 bytes into `i16` samples.
#[must_use]
pub fn le_bytes_to_pcm16(bytes: &[u8]) -> Vec<i16> {
    bytes
        .chunks_exact(2)
        .filter_map(|c| <[u8; 2]>::try_from(c).ok().map(i16::from_le_bytes))
        .collect()
}

/// Convert `i16` samples into little-endian PCM16 bytes.
#[must_use]
pub fn pcm16_to_le_bytes(samples: &[i16]) -> Vec<u8> {
    let mut out = Vec::with_capacity(samples.len() * 2);
    for &s in samples {
        out.extend_from_slice(&s.to_le_bytes());
    }
    out
}

/// Pack [`PulledSfuAudio`] into the compact JNI byte buffer format.
#[must_use]
pub fn pack_pulled_sfu_audio(pulled: &PulledSfuAudio) -> Vec<u8> {
    match pulled {
        PulledSfuAudio::MixedPcm16(pcm) => {
            let mut out = Vec::with_capacity(1 + pcm.len());
            out.push(SFU_AUDIO_TAG_MIXED_PCM);
            out.extend_from_slice(pcm);
            out
        }
        PulledSfuAudio::OpusBatch(slots) => {
            let count = slots.len().min(usize::from(u8::MAX));
            let mut out = Vec::with_capacity(2 + count * 64);
            out.push(SFU_AUDIO_TAG_OPUS_BATCH);
            out.push(count as u8);
            for slot in slots.iter().take(count) {
                out.extend_from_slice(&slot.demux_id.to_be_bytes());
                match &slot.opus {
                    Some(data) => {
                        let len = u16::try_from(data.len()).unwrap_or(u16::MAX);
                        let slice = data.get(..usize::from(len)).unwrap_or(data);
                        out.push(SFU_OPUS_ENTRY_PACKET);
                        out.extend_from_slice(&(slice.len() as u16).to_be_bytes());
                        out.extend_from_slice(slice);
                    }
                    None => {
                        out.push(SFU_OPUS_ENTRY_MISSING);
                        out.extend_from_slice(&0u16.to_be_bytes());
                    }
                }
            }
            out
        }
    }
}

#[derive(Debug)]
struct ParticipantStream {
    is_pcm16: bool,
    jitter: AdaptiveJitterBuffer,
    plc: PcmPlc,
    last_rx: Instant,
}

/// Routes incoming decrypted audio frames into per-participant jitter buffers and pulls mixed PCM
/// (or multi-participant Opus batches) for single-`AudioTrack` playout.
#[derive(Debug, Default)]
pub struct ParticipantAudioRouter {
    streams: HashMap<DemuxId, ParticipantStream>,
}

impl ParticipantAudioRouter {
    /// Create an empty audio router.
    #[must_use]
    pub fn new() -> Self {
        Self::default()
    }

    /// Push a decrypted incoming audio frame for `demux_id` (`is_pcm16 == false` => raw Opus).
    pub fn push_frame(
        &mut self,
        demux_id: DemuxId,
        seq16: u16,
        arrival_ms: i64,
        is_pcm16: bool,
        payload: Vec<u8>,
        now: Instant,
    ) {
        if !self.streams.contains_key(&demux_id) && self.streams.len() >= MAX_PARTICIPANTS {
            return;
        }
        let stream = self.streams.entry(demux_id).or_insert_with(|| ParticipantStream {
            is_pcm16,
            jitter: AdaptiveJitterBuffer::new(),
            plc: PcmPlc::new(FRAME_SAMPLES_48K),
            last_rx: now,
        });
        stream.is_pcm16 = is_pcm16;
        stream.last_rx = now;
        stream.jitter.push(seq16, arrival_ms, FrameCodec::Opus, payload);
    }

    /// Remove a participant's jitter buffer when they leave.
    pub fn remove_participant(&mut self, demux_id: DemuxId) {
        let _ = self.streams.remove(&demux_id);
    }

    /// Pull one 20 ms playout slot across all active remote participants.
    pub fn pull_mixed(&mut self, now: Instant) -> Option<PulledSfuAudio> {
        self.streams
            .retain(|_, s| now.saturating_duration_since(s.last_rx) <= STALE_PARTICIPANT_TIMEOUT);
        if self.streams.is_empty() {
            return None;
        }
        let mut pcm_frames: Vec<Vec<i16>> = Vec::new();
        let mut opus_slots: Vec<ParticipantOpusSlot> = Vec::new();

        for (&demux_id, stream) in &mut self.streams {
            match stream.jitter.pop() {
                PopOutcome::Buffering => {}
                PopOutcome::Packet(pkt) => {
                    if stream.is_pcm16 {
                        let samples = le_bytes_to_pcm16(&pkt.payload);
                        stream.plc.observe_valid(&samples);
                        pcm_frames.push(samples);
                    } else {
                        opus_slots.push(ParticipantOpusSlot { demux_id, opus: Some(pkt.payload) });
                    }
                }
                PopOutcome::Missing => {
                    if stream.is_pcm16 {
                        pcm_frames.push(stream.plc.conceal());
                    } else {
                        opus_slots.push(ParticipantOpusSlot { demux_id, opus: None });
                    }
                }
            }
        }

        if !pcm_frames.is_empty() {
            let refs: Vec<&[i16]> = pcm_frames.iter().map(Vec::as_slice).collect();
            let mixed = mix_pcm16_streams(&refs);
            return Some(PulledSfuAudio::MixedPcm16(pcm16_to_le_bytes(&mixed)));
        }
        if !opus_slots.is_empty() {
            return Some(PulledSfuAudio::OpusBatch(opus_slots));
        }
        None
    }

    /// Number of active remote audio streams currently tracked.
    #[must_use]
    pub fn active_stream_count(&self) -> usize {
        self.streams.len()
    }
}
