#![forbid(unsafe_code)]
//! Public session API for the pure-Rust `str0m` + `dimpl` WebRTC audio + video + TURN + Signal V4 engine.

use std::collections::VecDeque;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, UdpSocket};
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU8, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use std::thread::{self, JoinHandle};

use crate::driver::SessionDriver;
use crate::g711::{self, decode_alaw, decode_ulaw, pcm16_to_le_bytes, upsample_8k_to_48k};
use crate::jitter::{AdaptiveJitterBuffer, FrameCodec, PcmPlc, PopOutcome};
use crate::signal_call::{encode_ice_candidate_v3, SignalSrtpKeys};
use crate::signal_dc::{
    encode_data_message, DataChannelEvent, IncomingDataChannelQueue, SignalDataMessage,
};
use crate::stun;
use crate::turn::TurnServerConfig;
use crate::video::{IncomingVideoQueue, NegotiatedVideoCodec, VideoFrame};

/// Negotiated primary audio codec for a session.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum NegotiatedCodec {
    /// Codec not yet negotiated.
    Unknown = 0,
    /// Opus 48 kHz (encoded/decoded via Android OS `MediaCodec`).
    Opus = 1,
    /// ITU-T G.711 μ-law 8 kHz (encoded/decoded in pure Rust).
    Pcmu = 2,
    /// ITU-T G.711 A-law 8 kHz (encoded/decoded in pure Rust).
    Pcma = 3,
}

impl NegotiatedCodec {
    /// Convert raw `u8` tag back to [`NegotiatedCodec`].
    #[must_use]
    pub fn from_u8(v: u8) -> Self {
        match v {
            1 => Self::Opus,
            2 => Self::Pcmu,
            3 => Self::Pcma,
            _ => Self::Unknown,
        }
    }
}

/// One incoming audio frame ready for playout by the caller.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PulledAudio {
    /// Raw RFC 7587 Opus payload (caller decodes via `MediaCodec`).
    Opus(Vec<u8>),
    /// Ready-to-play 48 kHz mono 16-bit LE PCM bytes (decoded from G.711 or PLC).
    Pcm48(Vec<u8>),
    /// Missing Opus frame (caller should run Opus/PCM fade-out concealment).
    MissingOpus,
}

/// Configuration for creating a [`RtcAudioSession`].
#[derive(Debug, Clone)]
pub struct SessionConfig {
    /// STUN URLs (e.g. `["stun:stun.l.google.com:19302"]`); empty disables STUN gathering.
    pub stun_urls: Vec<String>,
    /// TURN/TURNS relay servers (UDP or TCP / OS-TLS bridged local TCP).
    pub turn_servers: Vec<TurnServerConfig>,
    /// Privacy mode: emit only TURN `typ relay` candidates and drop non-relayed peer traffic.
    pub use_relay_only: bool,
    /// Bind directly to `127.0.0.1:0` (used for deterministic loopback tests).
    pub loopback_only: bool,
    /// Optional audio codec filter (`None` offers Opus + PCMU + PCMA + CN).
    pub allowed_codecs: Option<Vec<NegotiatedCodec>>,
    /// When `true`, offer/accept a bidirectional video m-line (H.264 Constrained Baseline + VP8)
    /// and enable TWCC bandwidth estimation.
    pub enable_video: bool,
    /// Optional video codec filter (`None` offers H.264 Constrained Baseline + VP8 when video is on).
    pub allowed_video_codecs: Option<Vec<NegotiatedVideoCodec>>,
    /// When `true`, include an SCTP `DataChannel` (`signal-data`) in offers.
    pub enable_data_channel: bool,
    /// Disable DTLS fingerprint verification (for Signal V4 peers without SDP fingerprints).
    pub disable_fingerprint_verification: bool,
}

impl Default for SessionConfig {
    fn default() -> Self {
        Self {
            stun_urls: vec!["stun:stun.l.google.com:19302".to_owned()],
            turn_servers: Vec::new(),
            use_relay_only: false,
            loopback_only: false,
            allowed_codecs: None,
            enable_video: false,
            allowed_video_codecs: None,
            enable_data_channel: false,
            disable_fingerprint_verification: false,
        }
    }
}

pub(crate) type SignalOfferReply = mpsc::Sender<Result<(Vec<u8>, [u8; 32]), String>>;
pub(crate) type SignalAnswerReply = mpsc::Sender<Result<(Vec<u8>, SignalSrtpKeys), String>>;

pub(crate) enum Command {
    CreateOffer(mpsc::Sender<Result<String, String>>),
    SetRemoteAnswer(String, mpsc::Sender<Result<(), String>>),
    SetRemoteOfferCreateAnswer(String, mpsc::Sender<Result<String, String>>),
    AddIceCandidate(String, mpsc::Sender<Result<(), String>>),
    CreateSignalOfferV4 {
        max_bitrate_bps: u64,
        reply: SignalOfferReply,
    },
    AcceptSignalOfferV4 {
        offer_opaque: Vec<u8>,
        local_identity_key: Vec<u8>,
        remote_identity_key: Vec<u8>,
        max_bitrate_bps: u64,
        reply: SignalAnswerReply,
    },
    AcceptSignalAnswerV4 {
        answer_opaque: Vec<u8>,
        local_identity_key: Vec<u8>,
        remote_identity_key: Vec<u8>,
        reply: mpsc::Sender<Result<SignalSrtpKeys, String>>,
    },
    AddSignalIceCandidate(Vec<u8>, mpsc::Sender<Result<(), String>>),
    SendDataChannel(Vec<u8>, mpsc::Sender<Result<(), String>>),
    PushAudio {
        payload: Vec<u8>,
        is_pcm48: bool,
    },
    PushVideo {
        data: Vec<u8>,
        timestamp_90khz: u64,
        is_keyframe: bool,
        rotation_deg: u16,
    },
    RequestRemoteKeyframe,
    SendDtmf(String),
    Close,
}

pub(crate) struct SharedState {
    pub(crate) muted: AtomicBool,
    pub(crate) video_enabled: AtomicBool,
    pub(crate) connected: AtomicBool,
    pub(crate) dc_open: AtomicBool,
    pub(crate) codec: AtomicU8,
    pub(crate) video_codec: AtomicU8,
    pub(crate) keyframe_requested: AtomicBool,
    pub(crate) egress_bitrate_bps: AtomicI64,
    pub(crate) jitter: Mutex<AdaptiveJitterBuffer>,
    pub(crate) plc: Mutex<PcmPlc>,
    pub(crate) upsample_prev: Mutex<i16>,
    pub(crate) received_dtmf: Mutex<Vec<u8>>,
    pub(crate) incoming_video: Mutex<IncomingVideoQueue>,
    pub(crate) local_candidates: Mutex<VecDeque<String>>,
    pub(crate) dc_events: Mutex<IncomingDataChannelQueue>,
    pub(crate) relayed_addr: Mutex<Option<SocketAddr>>,
}

/// Pure-Rust WebRTC audio + video + `DataChannel` session backed by `str0m` + `dimpl`.
pub struct RtcAudioSession {
    cmd_tx: mpsc::Sender<Command>,
    shared: Arc<SharedState>,
    worker: Mutex<Option<JoinHandle<()>>>,
}

/// Alias emphasizing audio+video capability of [`RtcAudioSession`].
pub type RtcSession = RtcAudioSession;

impl RtcAudioSession {
    /// Spawn a new session with its own UDP socket and dedicated sans-I/O driver thread.
    pub fn start(config: SessionConfig) -> Result<Self, String> {
        let bind_ip =
            if config.loopback_only { Ipv4Addr::LOCALHOST } else { Ipv4Addr::UNSPECIFIED };
        let socket =
            UdpSocket::bind((bind_ip, 0)).map_err(|e| format!("failed to bind UDP socket: {e}"))?;
        let bound_port =
            socket.local_addr().map_err(|e| format!("failed to read local UDP addr: {e}"))?.port();
        let host_ip =
            if config.loopback_only { Ipv4Addr::LOCALHOST } else { stun::discover_local_ipv4() };
        let local_host_addr = SocketAddr::new(IpAddr::V4(host_ip), bound_port);

        let shared = Arc::new(SharedState {
            muted: AtomicBool::new(false),
            video_enabled: AtomicBool::new(config.enable_video),
            connected: AtomicBool::new(false),
            dc_open: AtomicBool::new(false),
            codec: AtomicU8::new(NegotiatedCodec::Unknown as u8),
            video_codec: AtomicU8::new(NegotiatedVideoCodec::Unknown as u8),
            keyframe_requested: AtomicBool::new(false),
            egress_bitrate_bps: AtomicI64::new(-1),
            jitter: Mutex::new(AdaptiveJitterBuffer::new()),
            plc: Mutex::new(PcmPlc::default()),
            upsample_prev: Mutex::new(0),
            received_dtmf: Mutex::new(Vec::new()),
            incoming_video: Mutex::new(IncomingVideoQueue::new()),
            local_candidates: Mutex::new(VecDeque::new()),
            dc_events: Mutex::new(IncomingDataChannelQueue::default()),
            relayed_addr: Mutex::new(None),
        });

        let (cmd_tx, cmd_rx) = mpsc::channel();
        let worker_shared = Arc::clone(&shared);
        let handle = thread::Builder::new()
            .name("communicate-rtc".to_owned())
            .spawn(move || {
                let mut driver = SessionDriver::new(socket, local_host_addr, config, worker_shared);
                driver.run(cmd_rx);
            })
            .map_err(|e| format!("failed to spawn rtc thread: {e}"))?;

        Ok(Self { cmd_tx, shared, worker: Mutex::new(Some(handle)) })
    }

    /// Gather host + STUN + TURN candidates (`GATHER_ONCE`) and generate a complete SDP offer.
    pub fn create_offer(&self) -> Result<String, String> {
        self.call_driver(Command::CreateOffer)
    }

    /// Apply a remote SDP answer to the pending offer.
    pub fn set_remote_answer(&self, sdp: String) -> Result<(), String> {
        self.call_driver(|tx| Command::SetRemoteAnswer(sdp, tx))
    }

    /// Gather candidates, apply a remote SDP offer, and return the complete SDP answer.
    pub fn set_remote_offer_create_answer(&self, remote_sdp: String) -> Result<String, String> {
        self.call_driver(|tx| Command::SetRemoteOfferCreateAnswer(remote_sdp, tx))
    }

    /// Add a trickle ICE candidate line (`candidate:...` or `a=candidate:...`).
    pub fn add_ice_candidate(&self, candidate: String) -> Result<(), String> {
        self.call_driver(|tx| Command::AddIceCandidate(candidate, tx))
    }

    /// Create an opaque Signal `signaling.Offer { v4 }` protobuf and return `(opaque, ephemeral_pub)`.
    pub fn create_signal_v4_offer(
        &self,
        max_bitrate_bps: u64,
    ) -> Result<(Vec<u8>, [u8; 32]), String> {
        self.call_driver(|reply| Command::CreateSignalOfferV4 { max_bitrate_bps, reply })
    }

    /// Accept a Signal `signaling.Offer { v4 }` with identity keys and return `(answer_opaque, keys)`.
    pub fn accept_signal_v4_offer_create_answer(
        &self,
        offer_opaque: &[u8],
        local_identity_key: &[u8],
        remote_identity_key: &[u8],
        max_bitrate_bps: u64,
    ) -> Result<(Vec<u8>, SignalSrtpKeys), String> {
        self.call_driver(|reply| Command::AcceptSignalOfferV4 {
            offer_opaque: offer_opaque.to_vec(),
            local_identity_key: local_identity_key.to_vec(),
            remote_identity_key: remote_identity_key.to_vec(),
            max_bitrate_bps,
            reply,
        })
    }

    /// Accept a Signal `signaling.Answer { v4 }` with identity keys and return derived V4 keys.
    pub fn accept_signal_v4_answer(
        &self,
        answer_opaque: &[u8],
        local_identity_key: &[u8],
        remote_identity_key: &[u8],
    ) -> Result<SignalSrtpKeys, String> {
        self.call_driver(|reply| Command::AcceptSignalAnswerV4 {
            answer_opaque: answer_opaque.to_vec(),
            local_identity_key: local_identity_key.to_vec(),
            remote_identity_key: remote_identity_key.to_vec(),
            reply,
        })
    }

    /// Add a remote Signal opaque `signaling.IceCandidate` protobuf blob.
    pub fn add_signal_ice_candidate(&self, opaque: Vec<u8>) -> Result<(), String> {
        self.call_driver(|tx| Command::AddSignalIceCandidate(opaque, tx))
    }

    fn call_driver<T>(
        &self,
        make: impl FnOnce(mpsc::Sender<Result<T, String>>) -> Command,
    ) -> Result<T, String> {
        let (tx, rx) = mpsc::channel();
        self.cmd_tx.send(make(tx)).map_err(|_| "rtc session closed".to_owned())?;
        rx.recv().map_err(|_| "rtc driver terminated".to_owned())?
    }

    /// Drain newly gathered local ICE candidate strings (`candidate:...`) for trickle ICE signaling.
    #[must_use]
    pub fn poll_local_ice_candidates(&self) -> Vec<String> {
        self.shared
            .local_candidates
            .lock()
            .map_or_else(|_| Vec::new(), |mut q| q.drain(..).collect())
    }

    /// Drain newly gathered local ICE candidates encoded as Signal `signaling.IceCandidate` blobs.
    #[must_use]
    pub fn poll_signal_local_ice_candidates(&self) -> Vec<Vec<u8>> {
        self.poll_local_ice_candidates().into_iter().map(|s| encode_ice_candidate_v3(&s)).collect()
    }

    /// Send a structured `RingRTC` `rtp_data.Message` over the SCTP `DataChannel`.
    pub fn send_signal_dc_message(&self, msg: &SignalDataMessage) -> Result<(), String> {
        self.send_signal_dc_raw(encode_data_message(msg))
    }

    /// Send raw protobuf bytes over the Signal SCTP `DataChannel` (queued until open if needed).
    pub fn send_signal_dc_raw(&self, encoded_proto: Vec<u8>) -> Result<(), String> {
        let (tx, rx) = mpsc::channel();
        self.cmd_tx
            .send(Command::SendDataChannel(encoded_proto, tx))
            .map_err(|_| "rtc session closed".to_owned())?;
        rx.recv().map_err(|_| "rtc driver terminated".to_owned())?
    }

    /// Poll the next inbound Signal SCTP `DataChannel` event, or `None` if empty.
    #[must_use]
    pub fn poll_signal_dc_event(&self) -> Option<DataChannelEvent> {
        self.shared.dc_events.lock().ok()?.pop()
    }

    /// True once the Signal SCTP `DataChannel` is open.
    #[must_use]
    pub fn is_data_channel_open(&self) -> bool {
        self.shared.dc_open.load(Ordering::Acquire)
    }

    /// Relayed TURN transport address allocated for this session, if any.
    #[must_use]
    pub fn relayed_addr(&self) -> Option<SocketAddr> {
        *self.shared.relayed_addr.lock().ok()?
    }

    /// Enqueue one outgoing 20 ms audio frame.
    pub fn push_outgoing_audio(&self, payload: Vec<u8>, is_pcm48: bool) -> Result<(), String> {
        if self.shared.muted.load(Ordering::Relaxed) {
            return Ok(());
        }
        self.cmd_tx
            .send(Command::PushAudio { payload, is_pcm48 })
            .map_err(|_| "rtc session closed".to_owned())
    }

    /// Pull the next 20 ms incoming audio frame from the adaptive jitter buffer.
    #[must_use]
    pub fn pull_incoming_audio(&self) -> Option<PulledAudio> {
        match self.shared.jitter.lock().ok()?.pop() {
            PopOutcome::Buffering => None,
            PopOutcome::Packet(pkt) => match pkt.codec {
                FrameCodec::Opus => Some(PulledAudio::Opus(pkt.payload)),
                FrameCodec::Pcmu | FrameCodec::Pcma => {
                    let pcm8 = if pkt.codec == FrameCodec::Pcmu {
                        decode_ulaw(&pkt.payload)
                    } else {
                        decode_alaw(&pkt.payload)
                    };
                    let mut pcm48 = Vec::with_capacity(g711::FRAME_SAMPLES_48K);
                    if let Ok(mut prev) = self.shared.upsample_prev.lock() {
                        upsample_8k_to_48k(&pcm8, &mut prev, &mut pcm48);
                    }
                    if let Ok(mut plc) = self.shared.plc.lock() {
                        plc.observe_valid(&pcm48);
                    }
                    Some(PulledAudio::Pcm48(pcm16_to_le_bytes(&pcm48)))
                }
            },
            PopOutcome::Missing => match self.negotiated_codec() {
                NegotiatedCodec::Opus => Some(PulledAudio::MissingOpus),
                NegotiatedCodec::Pcmu | NegotiatedCodec::Pcma => {
                    let concealed = self
                        .shared
                        .plc
                        .lock()
                        .map_or_else(|_| vec![0i16; g711::FRAME_SAMPLES_48K], |mut p| p.conceal());
                    Some(PulledAudio::Pcm48(pcm16_to_le_bytes(&concealed)))
                }
                NegotiatedCodec::Unknown => None,
            },
        }
    }

    /// Enqueue one outgoing encoded video frame (Annex-B H.264 or VP8) with 90 kHz RTP timestamp.
    pub fn push_outgoing_video(
        &self,
        data: Vec<u8>,
        timestamp_90khz: u64,
        is_keyframe: bool,
        rotation_deg: u16,
    ) -> Result<(), String> {
        if !self.shared.video_enabled.load(Ordering::Relaxed) || data.is_empty() {
            return Ok(());
        }
        self.cmd_tx
            .send(Command::PushVideo { data, timestamp_90khz, is_keyframe, rotation_deg })
            .map_err(|_| "rtc session closed".to_owned())
    }

    /// Pull the next assembled incoming video frame (Annex-B H.264 or VP8), or `None` if empty.
    #[must_use]
    pub fn pull_incoming_video(&self) -> Option<VideoFrame> {
        self.shared.incoming_video.lock().ok()?.pop()
    }

    /// Atomically consume any pending remote keyframe request (RTCP PLI or FIR).
    #[must_use]
    pub fn poll_keyframe_request(&self) -> bool {
        self.shared.keyframe_requested.swap(false, Ordering::AcqRel)
    }

    /// Latest TWCC/REMB egress bitrate estimate in bits/second, or `-1` if unavailable.
    #[must_use]
    pub fn egress_bitrate_bps(&self) -> i64 {
        self.shared.egress_bitrate_bps.load(Ordering::Relaxed)
    }

    /// Send an RTCP PLI (falling back to FIR) to request a keyframe from the remote video sender.
    pub fn request_remote_keyframe(&self) -> Result<(), String> {
        self.cmd_tx
            .send(Command::RequestRemoteKeyframe)
            .map_err(|_| "rtc session closed".to_owned())
    }

    /// Enable or pause outgoing video transmission.
    pub fn set_video_enabled(&self, enabled: bool) {
        self.shared.video_enabled.store(enabled, Ordering::Relaxed);
    }

    /// Current negotiated primary video codec.
    #[must_use]
    pub fn negotiated_video_codec(&self) -> NegotiatedVideoCodec {
        NegotiatedVideoCodec::from_u8(self.shared.video_codec.load(Ordering::Relaxed))
    }

    /// Enqueue one or more RFC 4733 DTMF digits (`0-9`, `*`, `#`, `A-D`).
    pub fn send_dtmf(&self, digits: &str) -> Result<(), String> {
        self.cmd_tx
            .send(Command::SendDtmf(digits.to_owned()))
            .map_err(|_| "rtc session closed".to_owned())
    }

    /// Mute or unmute outgoing audio transmission.
    pub fn set_muted(&self, muted: bool) {
        self.shared.muted.store(muted, Ordering::Relaxed);
    }

    /// Current negotiated primary audio codec.
    #[must_use]
    pub fn negotiated_codec(&self) -> NegotiatedCodec {
        NegotiatedCodec::from_u8(self.shared.codec.load(Ordering::Relaxed))
    }

    /// True once ICE + DTLS have connected and SRTP keys are active.
    #[must_use]
    pub fn is_connected(&self) -> bool {
        self.shared.connected.load(Ordering::Relaxed)
    }

    /// Drain all received RFC 4733 DTMF event codes (diagnostic/test helper).
    #[must_use]
    pub fn take_received_dtmf(&self) -> Vec<u8> {
        self.shared
            .received_dtmf
            .lock()
            .map_or_else(|_| Vec::new(), |mut v| std::mem::take(&mut *v))
    }

    /// Shut down the session and join its driver thread cleanly.
    pub fn close(&self) {
        let _ = self.cmd_tx.send(Command::Close);
        if let Ok(mut guard) = self.worker.lock() {
            if let Some(handle) = guard.take() {
                let _ = handle.join();
            }
        }
    }
}

impl Drop for RtcAudioSession {
    fn drop(&mut self) {
        self.close();
    }
}
