#![forbid(unsafe_code)]
//! Pure-Rust video track support for `communicate_rtc`: H.264 Constrained Baseline (`42e01f`) +
//! VP8 codec negotiation, Annex-B SPS/PPS caching & access-unit normalization, CVO rotation
//! (`urn:3gpp:video-orientation`), bounded incoming video queue, and JNI frame wire packing.

use std::collections::VecDeque;
use std::time::{Duration, Instant};

use str0m::bwe::Bitrate;
use str0m::format::Codec;
use str0m::media::{MediaData, Mid, Pt};
use str0m::rtp::VideoOrientation;
use str0m::{Rtc, RtcConfig};

/// Maximum buffered incoming decoded-ready video frames before shedding stale frames.
pub const VIDEO_QUEUE_CAPACITY: usize = 32;

/// Fixed big-endian header size (bytes) for packed JNI video frames.
pub const VIDEO_HEADER_LEN: usize = 12;

/// Bit flag in packed header byte 1 indicating a keyframe (IDR / VP8 intra frame).
pub const FLAG_KEYFRAME: u8 = 0x01;

const PT_H264_CB_MODE1: u8 = 108;
const PT_H264_CB_MODE1_RTX: u8 = 109;
const PT_H264_CB_MODE0: u8 = 124;
const PT_H264_CB_MODE0_RTX: u8 = 120;
const PT_H264_BL_MODE1: u8 = 127;
const PT_H264_BL_MODE1_RTX: u8 = 121;

const H264_PROFILE_CONSTRAINED_BASELINE: u32 = 0x42_E0_1F;
const H264_PROFILE_BASELINE: u32 = 0x42_00_1F;

const NALU_TYPE_MASK: u8 = 0x1F;
const NALU_IDR: u8 = 5;
const NALU_SPS: u8 = 7;
const NALU_PPS: u8 = 8;
const ANNEX_B_START_CODE: [u8; 4] = [0x00, 0x00, 0x00, 0x01];

const INITIAL_BWE_KBPS: u64 = 800;
const AUTO_PLI_MIN_INTERVAL: Duration = Duration::from_millis(500);

/// Negotiated primary video codec for a session.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum NegotiatedVideoCodec {
    /// Video codec not negotiated or video disabled.
    Unknown = 0,
    /// H.264 (AVC) Constrained Baseline / Baseline (RFC 6184, Annex-B access units).
    H264 = 1,
    /// VP8 (RFC 7741).
    Vp8 = 2,
}

impl NegotiatedVideoCodec {
    /// Convert a raw `u8` wire/JNI tag into [`NegotiatedVideoCodec`].
    #[must_use]
    pub fn from_u8(v: u8) -> Self {
        match v {
            1 => Self::H264,
            2 => Self::Vp8,
            _ => Self::Unknown,
        }
    }
}

/// One assembled incoming video frame ready for Android `MediaCodec` decoding.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VideoFrame {
    /// Negotiated codec of [`Self::data`].
    pub codec: NegotiatedVideoCodec,
    /// `true` for an H.264 IDR access unit or VP8 intra keyframe.
    pub is_keyframe: bool,
    /// RTP 90 kHz media timestamp.
    pub timestamp_90khz: u64,
    /// Clockwise rotation in degrees (`0`, `90`, `180`, or `270`) from RTP CVO.
    pub rotation_deg: u16,
    /// Complete Annex-B H.264 access unit (with SPS/PPS before IDR) or raw VP8 frame.
    pub data: Vec<u8>,
}

/// Bounded FIFO queue for assembled incoming video frames.
#[derive(Debug, Default)]
pub struct IncomingVideoQueue {
    frames: VecDeque<VideoFrame>,
    dropped: u64,
}

impl IncomingVideoQueue {
    /// Create an empty bounded video queue.
    #[must_use]
    pub fn new() -> Self {
        Self { frames: VecDeque::with_capacity(VIDEO_QUEUE_CAPACITY), dropped: 0 }
    }

    /// Enqueue an assembled video frame, shedding the oldest non-keyframe (or oldest frame)
    /// when full so decoder latency stays bounded.
    pub fn push(&mut self, frame: VideoFrame) {
        if self.frames.len() >= VIDEO_QUEUE_CAPACITY {
            if let Some(idx) = self.frames.iter().position(|f| !f.is_keyframe) {
                let _ = self.frames.remove(idx);
            } else {
                let _ = self.frames.pop_front();
            }
            self.dropped = self.dropped.saturating_add(1);
        }
        self.frames.push_back(frame);
    }

    /// Pop the next video frame in arrival order.
    pub fn pop(&mut self) -> Option<VideoFrame> {
        self.frames.pop_front()
    }

    /// Number of queued frames awaiting decode.
    #[must_use]
    pub fn len(&self) -> usize {
        self.frames.len()
    }

    /// True when no frames are queued.
    #[must_use]
    pub fn is_empty(&self) -> bool {
        self.frames.is_empty()
    }

    /// Total frames shed due to queue overflow.
    #[must_use]
    pub fn dropped(&self) -> u64 {
        self.dropped
    }
}

/// Convert clockwise rotation degrees (`0`/`90`/`180`/`270`) to `str0m` RTP CVO orientation.
#[must_use]
pub fn degrees_to_orientation(deg: u16) -> VideoOrientation {
    let quarter_turns = ((deg % 360) + 45) / 90 % 4;
    match quarter_turns {
        1 => VideoOrientation::Deg90,
        2 => VideoOrientation::Deg180,
        3 => VideoOrientation::Deg270,
        _ => VideoOrientation::Deg0,
    }
}

/// Convert an optional `str0m` RTP CVO orientation to clockwise degrees (`0`/`90`/`180`/`270`).
#[must_use]
pub fn orientation_to_degrees(orientation: Option<VideoOrientation>) -> u16 {
    match orientation {
        Some(VideoOrientation::Deg90) => 90,
        Some(VideoOrientation::Deg180) => 180,
        Some(VideoOrientation::Deg270) => 270,
        Some(VideoOrientation::Deg0) | None => 0,
    }
}

/// Register H.264 Constrained Baseline (`42e01f`), H.264 Baseline (`42001f`), VP8, and TWCC BWE
/// on a `str0m` [`RtcConfig`].
pub(crate) fn configure_video_codecs(
    mut builder: RtcConfig,
    allowed: Option<&[NegotiatedVideoCodec]>,
) -> RtcConfig {
    let allow = |c: NegotiatedVideoCodec| allowed.is_none_or(|list| list.contains(&c));

    if allow(NegotiatedVideoCodec::H264) {
        builder.codec_config().add_h264(
            PT_H264_CB_MODE1.into(),
            Some(PT_H264_CB_MODE1_RTX.into()),
            true,
            H264_PROFILE_CONSTRAINED_BASELINE,
        );
        builder.codec_config().add_h264(
            PT_H264_CB_MODE0.into(),
            Some(PT_H264_CB_MODE0_RTX.into()),
            false,
            H264_PROFILE_CONSTRAINED_BASELINE,
        );
        builder.codec_config().add_h264(
            PT_H264_BL_MODE1.into(),
            Some(PT_H264_BL_MODE1_RTX.into()),
            true,
            H264_PROFILE_BASELINE,
        );
    }

    if allow(NegotiatedVideoCodec::Vp8) {
        builder = builder.enable_vp8(true);
    }

    builder.enable_bwe(Some(Bitrate::kbps(INITIAL_BWE_KBPS)))
}

/// Select the preferred negotiated transmit video payload type for `mid`.
pub(crate) fn select_tx_video_pt(rtc: &Rtc, mid: Mid) -> Option<(Pt, NegotiatedVideoCodec)> {
    let media = rtc.media(mid)?;
    let remote_pts = media.remote_pts();
    let mut vp8_fallback: Option<(Pt, NegotiatedVideoCodec)> = None;

    for pt in remote_pts {
        if let Some(param) = rtc.codec_config().find(|p| p.pt() == *pt) {
            match param.spec().codec {
                Codec::H264 => return Some((*pt, NegotiatedVideoCodec::H264)),
                Codec::Vp8 if vp8_fallback.is_none() => {
                    vp8_fallback = Some((*pt, NegotiatedVideoCodec::Vp8));
                }
                _ => {}
            }
        }
    }
    vp8_fallback
}

/// Split an Annex-B byte stream into raw NALU slices (without start codes).
///
/// Handles both 3-byte (`00 00 01`) and 4-byte (`00 00 00 01`) start codes safely without panicking.
/// If no start code is found and `data` is non-empty, returns `vec![data]`.
#[must_use]
pub fn split_annex_b_nalus(data: &[u8]) -> Vec<&[u8]> {
    if data.is_empty() {
        return Vec::new();
    }
    let mut starts: Vec<(usize, usize)> = Vec::new();
    let mut i = 0usize;
    let len = data.len();
    while i + 2 < len {
        let b0 = data.get(i).copied().unwrap_or(1);
        let b1 = data.get(i + 1).copied().unwrap_or(1);
        let b2 = data.get(i + 2).copied().unwrap_or(1);
        if b0 == 0 && b1 == 0 {
            if b2 == 1 {
                starts.push((i, 3));
                i += 3;
                continue;
            }
            if b2 == 0 && data.get(i + 3).copied() == Some(1) {
                starts.push((i, 4));
                i += 4;
                continue;
            }
        }
        i += 1;
    }

    if starts.is_empty() {
        return vec![data];
    }

    let mut nalus = Vec::with_capacity(starts.len());
    for (idx, &(pos, sc_len)) in starts.iter().enumerate() {
        let nalu_start = pos.saturating_add(sc_len);
        let nalu_end = starts.get(idx + 1).map_or(len, |&(next_pos, _)| next_pos);
        if let Some(slice) = data.get(nalu_start..nalu_end) {
            if !slice.is_empty() {
                nalus.push(slice);
            }
        }
    }
    nalus
}

/// Returns `true` if `data` contains an H.264 IDR slice NALU (type 5).
#[must_use]
pub fn annex_b_has_idr(data: &[u8]) -> bool {
    split_annex_b_nalus(data)
        .into_iter()
        .any(|nalu| nalu.first().is_some_and(|&b| (b & NALU_TYPE_MASK) == NALU_IDR))
}

/// Stateful per-session receiver assembler for H.264 Annex-B parameter sets & automatic PLI pacing.
#[derive(Debug, Default)]
pub(crate) struct VideoRxState {
    cached_sps: Option<Vec<u8>>,
    cached_pps: Option<Vec<u8>>,
    last_auto_pli: Option<Instant>,
}

impl VideoRxState {
    /// Convert an incoming `str0m` video [`MediaData`] into an assembled [`VideoFrame`].
    ///
    /// For H.264, caches SPS (type 7) and PPS (type 8) NALUs across frames, omits config-only
    /// packets from the decode queue, and prepends cached SPS/PPS before any IDR access unit that
    /// lacks inline parameter sets.
    pub(crate) fn process_media_data(&mut self, data: &MediaData) -> Option<VideoFrame> {
        let codec = match data.params.spec().codec {
            Codec::H264 => NegotiatedVideoCodec::H264,
            Codec::Vp8 => NegotiatedVideoCodec::Vp8,
            _ => return None,
        };
        let rotation_deg = orientation_to_degrees(data.ext_vals.video_orientation);
        let timestamp_90khz = data.time.numer();

        match codec {
            NegotiatedVideoCodec::H264 => {
                let (au_bytes, is_keyframe) =
                    self.normalize_h264(&data.data, data.is_keyframe())?;
                Some(VideoFrame {
                    codec,
                    is_keyframe,
                    timestamp_90khz,
                    rotation_deg,
                    data: au_bytes,
                })
            }
            NegotiatedVideoCodec::Vp8 => {
                if data.data.is_empty() {
                    return None;
                }
                let is_keyframe =
                    data.is_keyframe() || data.data.first().is_some_and(|&b| (b & 0x01) == 0);
                Some(VideoFrame {
                    codec,
                    is_keyframe,
                    timestamp_90khz,
                    rotation_deg,
                    data: data.data.to_vec(),
                })
            }
            NegotiatedVideoCodec::Unknown => None,
        }
    }

    /// Returns `true` when packet discontinuity warrants an automatic RTCP PLI request
    /// (rate-limited to at most once every 500 ms).
    pub(crate) fn should_auto_request_keyframe(&mut self, contiguous: bool, now: Instant) -> bool {
        if contiguous {
            return false;
        }
        let due = self
            .last_auto_pli
            .is_none_or(|prev| now.saturating_duration_since(prev) >= AUTO_PLI_MIN_INTERVAL);
        if due {
            self.last_auto_pli = Some(now);
        }
        due
    }

    fn normalize_h264(&mut self, raw: &[u8], hint_keyframe: bool) -> Option<(Vec<u8>, bool)> {
        let nalus = split_annex_b_nalus(raw);
        if nalus.is_empty() {
            return None;
        }

        let mut has_sps = false;
        let mut has_pps = false;
        let mut has_idr = false;
        let mut has_vcl = false;

        for &nalu in &nalus {
            let Some(&hdr) = nalu.first() else {
                continue;
            };
            match hdr & NALU_TYPE_MASK {
                NALU_SPS => {
                    self.cached_sps = Some(nalu.to_vec());
                    has_sps = true;
                }
                NALU_PPS => {
                    self.cached_pps = Some(nalu.to_vec());
                    has_pps = true;
                }
                NALU_IDR => {
                    has_idr = true;
                    has_vcl = true;
                }
                1..=4 => {
                    has_vcl = true;
                }
                _ => {}
            }
        }

        if !has_vcl {
            return None;
        }

        let is_keyframe = hint_keyframe || has_idr;
        let extra_sps = if is_keyframe && !has_sps { self.cached_sps.as_deref() } else { None };
        let extra_pps = if is_keyframe && !has_pps { self.cached_pps.as_deref() } else { None };

        let extra_len = extra_sps.map_or(0, |s| 4 + s.len()) + extra_pps.map_or(0, |p| 4 + p.len());
        let body_len: usize = nalus.iter().map(|n| 4 + n.len()).sum();
        let mut out = Vec::with_capacity(extra_len + body_len);

        if let Some(sps) = extra_sps {
            out.extend_from_slice(&ANNEX_B_START_CODE);
            out.extend_from_slice(sps);
        }
        if let Some(pps) = extra_pps {
            out.extend_from_slice(&ANNEX_B_START_CODE);
            out.extend_from_slice(pps);
        }
        for &nalu in &nalus {
            out.extend_from_slice(&ANNEX_B_START_CODE);
            out.extend_from_slice(nalu);
        }
        Some((out, is_keyframe))
    }
}

/// Pack a [`VideoFrame`] into the 12-byte big-endian JNI wire format:
/// `[codec:u8][flags:u8][rotation_deg:u16 BE][timestamp_90khz:u64 BE][payload...]`.
#[must_use]
pub fn pack_video_frame(frame: &VideoFrame) -> Vec<u8> {
    let mut out = Vec::with_capacity(VIDEO_HEADER_LEN + frame.data.len());
    out.push(frame.codec as u8);
    out.push(if frame.is_keyframe { FLAG_KEYFRAME } else { 0 });
    out.extend_from_slice(&frame.rotation_deg.to_be_bytes());
    out.extend_from_slice(&frame.timestamp_90khz.to_be_bytes());
    out.extend_from_slice(&frame.data);
    out
}

/// Unpack a 12-byte-header JNI wire buffer back into a [`VideoFrame`], or `None` if malformed.
#[must_use]
pub fn unpack_video_frame(buf: &[u8]) -> Option<VideoFrame> {
    let header = buf.get(..VIDEO_HEADER_LEN)?;
    let codec = NegotiatedVideoCodec::from_u8(*header.first()?);
    if codec == NegotiatedVideoCodec::Unknown {
        return None;
    }
    let flags = *header.get(1)?;
    let rot_bytes: [u8; 2] = header.get(2..4)?.try_into().ok()?;
    let ts_bytes: [u8; 8] = header.get(4..12)?.try_into().ok()?;
    let payload = buf.get(VIDEO_HEADER_LEN..)?.to_vec();
    Some(VideoFrame {
        codec,
        is_keyframe: (flags & FLAG_KEYFRAME) != 0,
        timestamp_90khz: u64::from_be_bytes(ts_bytes),
        rotation_deg: u16::from_be_bytes(rot_bytes),
        data: payload,
    })
}
