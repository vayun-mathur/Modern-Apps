#![forbid(unsafe_code)]
//! Pure-Rust Signal Group Call SFU session facade & lifecycle management.

use std::collections::VecDeque;
use std::io::{ErrorKind, Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream, UdpSocket};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use crate::sfu_audio::{ParticipantAudioRouter, PulledSfuAudio};
use crate::sfu_crypto::{
    derive_sfu_hop_keys, random_bytes_32, FrameCryptoContext, MediaSecret, RatchetCounter,
    SfuSrtpHop,
};
use crate::sfu_proto::{
    build_sfu_auth_header, decode_join_response_json, encode_join_request_json, DemuxId,
    GroupMemberInfo, JoinRequest, JoinResponse, SfuClientStatus,
};
use crate::sfu_stun::random_ice_token;
pub use crate::sfu_stun::{pack_sfu_event, SfuEvent};
use crate::sfu_worker::{push_event, run_sfu_loop, WorkerInit};
use crate::signal_call::generate_ephemeral_x25519;
use crate::turn_wire::{encode_rfc4571_frame, TurnStreamFramer};

/// RTP payload type for RFC 7587 Opus audio.
pub const SFU_PT_OPUS: u8 = 111;
/// RTP payload type for raw 48 kHz mono 16-bit LE PCM (loopback/mixing).
pub const SFU_PT_PCM16: u8 = 112;
/// RTP payload type for Signal Group Call RTP data (MRP / `DeviceToSfu` / `DeviceToDevice`).
pub const SFU_PT_DATA: u8 = 120;

pub(crate) enum SfuTransport {
    Udp { socket: UdpSocket, peer: SocketAddr },
    Tcp { stream: TcpStream, framer: TurnStreamFramer },
}

impl SfuTransport {
    pub(crate) fn send(&mut self, bytes: &[u8]) {
        match self {
            Self::Udp { socket, peer } => {
                let _ = socket.send_to(bytes, *peer);
            }
            Self::Tcp { stream, .. } => {
                if let Some(framed) = encode_rfc4571_frame(bytes) {
                    let _ = stream.write_all(&framed);
                }
            }
        }
    }

    pub(crate) fn recv_all(&mut self, out: &mut Vec<(Vec<u8>, SocketAddr)>) {
        match self {
            Self::Udp { socket, .. } => {
                let mut buf = [0u8; 2048];
                loop {
                    match socket.recv_from(&mut buf) {
                        Ok((n, from)) if n > 0 => {
                            if let Some(pkt) = buf.get(..n) {
                                out.push((pkt.to_vec(), from));
                            }
                        }
                        _ => break,
                    }
                }
            }
            Self::Tcp { stream, framer } => {
                let peer =
                    stream.peer_addr().unwrap_or_else(|_| SocketAddr::from(([127, 0, 0, 1], 0)));
                let mut buf = [0u8; 4096];
                loop {
                    match stream.read(&mut buf) {
                        Ok(0) => break,
                        Ok(n) => {
                            if let Some(chunk) = buf.get(..n) {
                                framer.push(chunk);
                            }
                        }
                        Err(e) if e.kind() == ErrorKind::WouldBlock => break,
                        Err(_) => break,
                    }
                }
                while let Some(frame) = framer.next_frame() {
                    out.push((frame, peer));
                }
            }
        }
    }
}

pub(crate) fn open_sfu_transport(
    join: &JoinResponse,
    tls_proxy_tcp_addr: Option<&str>,
    loopback_only: bool,
) -> Result<SfuTransport, String> {
    if let Some(&udp_peer) = join.udp_addresses.first() {
        let bind_ip = match (loopback_only, udp_peer.is_ipv6()) {
            (true, false) => IpAddr::V4(Ipv4Addr::LOCALHOST),
            (true, true) => IpAddr::V6(std::net::Ipv6Addr::LOCALHOST),
            (false, false) => IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            (false, true) => IpAddr::V6(std::net::Ipv6Addr::UNSPECIFIED),
        };
        let sock = UdpSocket::bind(SocketAddr::new(bind_ip, 0))
            .map_err(|e| format!("SFU UDP bind failed: {e}"))?;
        let _ = sock.set_nonblocking(true);
        return Ok(SfuTransport::Udp { socket: sock, peer: udp_peer });
    }
    let tcp_target = tls_proxy_tcp_addr
        .and_then(|s| s.parse::<SocketAddr>().ok())
        .or_else(|| join.tcp_addresses.first().copied())
        .ok_or_else(|| "JoinResponse provided no reachable UDP/TCP/TLS SFU endpoint".to_owned())?;
    let stream = TcpStream::connect_timeout(&tcp_target, Duration::from_secs(3))
        .map_err(|e| format!("SFU TCP connect failed: {e}"))?;
    let _ = stream.set_nodelay(true);
    let _ = stream.set_nonblocking(true);
    Ok(SfuTransport::Tcp { stream, framer: TurnStreamFramer::default() })
}

const MAX_OUTGOING_AUDIO: usize = 32;

pub(crate) struct OutgoingAudio {
    pub(crate) data: Vec<u8>,
    pub(crate) is_pcm16: bool,
}

pub(crate) enum ControlCmd {
    SetMembers(Vec<GroupMemberInfo>),
    AddPeerKey(DemuxId, RatchetCounter, MediaSecret),
    MuteChanged,
    Leave,
}

pub(crate) struct SharedState {
    pub(crate) muted: AtomicBool,
    pub(crate) joined: AtomicBool,
    pub(crate) stop: AtomicBool,
    pub(crate) local_demux_id: AtomicU32,
    pub(crate) outgoing_audio: Mutex<VecDeque<OutgoingAudio>>,
    pub(crate) audio_router: Mutex<ParticipantAudioRouter>,
    pub(crate) events: Mutex<VecDeque<SfuEvent>>,
    pub(crate) cmds: Mutex<VecDeque<ControlCmd>>,
    pub(crate) media_key_snapshot: Mutex<(RatchetCounter, MediaSecret)>,
}

/// Pure-Rust Signal Group Call SFU session.
pub struct SfuSession {
    group_id: Vec<u8>,
    loopback_only: bool,
    local_ice_ufrag: String,
    local_ice_pwd: String,
    dhe_secret: [u8; 32],
    dhe_public: [u8; 32],
    hkdf_extra_info: [u8; 32],
    initial_media_secret: MediaSecret,
    shared: Arc<SharedState>,
    worker: Mutex<Option<JoinHandle<()>>>,
}

impl SfuSession {
    /// Create a new SFU session with fresh ICE credentials, X25519 DHE keypair, and media secret.
    pub fn create(
        _local_aci: String,
        group_id: Vec<u8>,
        loopback_only: bool,
    ) -> Result<Self, String> {
        let (dhe_secret, dhe_public) = generate_ephemeral_x25519();
        let hkdf_extra_info = random_bytes_32();
        let initial_media_secret = random_bytes_32();
        let shared = Arc::new(SharedState {
            muted: AtomicBool::new(false),
            joined: AtomicBool::new(false),
            stop: AtomicBool::new(false),
            local_demux_id: AtomicU32::new(0),
            outgoing_audio: Mutex::new(VecDeque::new()),
            audio_router: Mutex::new(ParticipantAudioRouter::new()),
            events: Mutex::new(VecDeque::new()),
            cmds: Mutex::new(VecDeque::new()),
            media_key_snapshot: Mutex::new((0, initial_media_secret)),
        });
        Ok(Self {
            group_id,
            loopback_only,
            local_ice_ufrag: random_ice_token(8),
            local_ice_pwd: random_ice_token(24),
            dhe_secret,
            dhe_public,
            hkdf_extra_info,
            initial_media_secret,
            shared,
            worker: Mutex::new(None),
        })
    }

    /// Build the SFU HTTP v2 Join `Authorization` header and JSON body for Kotlin `NetworkClient`.
    pub fn build_join_request(&self, membership_proof: &[u8]) -> Result<(String, Vec<u8>), String> {
        let auth = build_sfu_auth_header(membership_proof)
            .ok_or_else(|| "invalid or empty zkgroup membership proof".to_owned())?;
        let req = JoinRequest {
            ice_ufrag: self.local_ice_ufrag.clone(),
            ice_pwd: self.local_ice_pwd.clone(),
            dhe_public_key: self.dhe_public,
            hkdf_extra_info: self.hkdf_extra_info.to_vec(),
            requires_svc: false,
            admin_passkey: None,
        };
        Ok((auth, encode_join_request_json(&req)))
    }

    /// Apply the SFU HTTP v2 Join response JSON, derive DHE-SRTP hop keys, and start the call loop.
    pub fn apply_join_response(
        &self,
        response_json: &[u8],
        tls_proxy_tcp_addr: Option<&str>,
    ) -> Result<(), String> {
        let join = decode_join_response_json(response_json)?;
        if join.client_status == SfuClientStatus::Blocked {
            push_event(&self.shared, SfuEvent::Left { reason: "BLOCKED".to_owned() });
            return Err("SFU join blocked".to_owned());
        }
        let hop_keys = derive_sfu_hop_keys(
            &self.dhe_secret,
            &join.server_dhe_public_key,
            &self.hkdf_extra_info,
        )?;
        let transport = open_sfu_transport(&join, tls_proxy_tcp_addr, self.loopback_only)?;
        self.shared.local_demux_id.store(join.demux_id, Ordering::Release);

        let mut guard = self.worker.lock().map_err(|_| "worker lock poisoned".to_owned())?;
        if guard.is_some() {
            return Err("SFU session already joined".to_owned());
        }
        let ctx = WorkerInit {
            group_id: self.group_id.clone(),
            local_ufrag: self.local_ice_ufrag.clone(),
            local_pwd: self.local_ice_pwd.clone(),
            join,
            hop: SfuSrtpHop::new_client(&hop_keys),
            frame_crypto: FrameCryptoContext::new(
                self.shared.local_demux_id.load(Ordering::Acquire),
                self.initial_media_secret,
            ),
            transport,
            shared: Arc::clone(&self.shared),
        };
        let handle = thread::Builder::new()
            .name("sfu-session".to_owned())
            .spawn(move || run_sfu_loop(ctx))
            .map_err(|e| format!("failed to spawn SFU worker: {e}"))?;
        *guard = Some(handle);
        Ok(())
    }

    /// Update the known group membership roster for ACI <-> `demux_id` resolution.
    pub fn set_group_members(&self, members: Vec<GroupMemberInfo>) -> Result<(), String> {
        let mut cmds = self.shared.cmds.lock().map_err(|_| "cmd lock poisoned".to_owned())?;
        cmds.push_back(ControlCmd::SetMembers(members));
        Ok(())
    }

    /// Install a remote participant's E2EE sender media key.
    pub fn add_peer_media_key(
        &self,
        demux_id: DemuxId,
        ratchet_counter: RatchetCounter,
        secret: MediaSecret,
    ) {
        if let Ok(mut cmds) = self.shared.cmds.lock() {
            cmds.push_back(ControlCmd::AddPeerKey(demux_id, ratchet_counter, secret));
        }
    }

    /// Mute or unmute local outgoing audio and trigger an immediate heartbeat sync.
    pub fn set_muted(&self, muted: bool) {
        self.shared.muted.store(muted, Ordering::Release);
        if let Ok(mut cmds) = self.shared.cmds.lock() {
            cmds.push_back(ControlCmd::MuteChanged);
        }
    }

    /// Enqueue one local 20 ms encoded Opus (or 48 kHz PCM16) audio frame for E2EE + SRTP send.
    pub fn push_audio(&self, data: Vec<u8>, is_pcm16: bool) -> Result<(), String> {
        if data.is_empty() {
            return Ok(());
        }
        let mut q =
            self.shared.outgoing_audio.lock().map_err(|_| "audio lock poisoned".to_owned())?;
        while q.len() >= MAX_OUTGOING_AUDIO {
            let _ = q.pop_front();
        }
        q.push_back(OutgoingAudio { data, is_pcm16 });
        Ok(())
    }

    /// Pull the next 20 ms mixed PCM16 (or per-participant Opus batch) frame for `AudioTrack`.
    #[must_use]
    pub fn pull_mixed_audio(&self) -> Option<PulledSfuAudio> {
        self.shared.audio_router.lock().ok()?.pull_mixed(Instant::now())
    }

    /// Pop the next lifecycle/roster/speaker event, or `None` if queue is empty.
    #[must_use]
    pub fn poll_event(&self) -> Option<SfuEvent> {
        self.shared.events.lock().ok()?.pop_front()
    }

    /// True once ICE has connected and SFU admission succeeded.
    #[must_use]
    pub fn is_joined(&self) -> bool {
        self.shared.joined.load(Ordering::Acquire)
    }

    /// Local `demux_id` assigned by SFU (`0` before join response).
    #[must_use]
    pub fn local_demux_id(&self) -> DemuxId {
        self.shared.local_demux_id.load(Ordering::Acquire)
    }

    /// Local X25519 DHE public key bytes (32 B).
    #[must_use]
    pub const fn dhe_public_key(&self) -> &[u8; 32] {
        &self.dhe_public
    }

    /// Local HKDF extra info bytes (32 B).
    #[must_use]
    pub const fn hkdf_extra_info(&self) -> &[u8; 32] {
        &self.hkdf_extra_info
    }

    /// Current local `(ratchet_counter, secret)` for signaling distribution / tests.
    #[must_use]
    pub fn local_media_key(&self) -> (RatchetCounter, MediaSecret) {
        self.shared.media_key_snapshot.lock().map(|g| *g).unwrap_or((0, self.initial_media_secret))
    }

    /// Send reliable Leave + Leaving notifications and stop media transmission.
    pub fn leave(&self) {
        if let Ok(mut cmds) = self.shared.cmds.lock() {
            cmds.push_back(ControlCmd::Leave);
        }
    }

    /// Stop the worker thread and release sockets cleanly (idempotent).
    pub fn close(&self) {
        self.shared.stop.store(true, Ordering::Release);
        if let Ok(mut guard) = self.worker.lock() {
            if let Some(handle) = guard.take() {
                let _ = handle.join();
            }
        }
    }
}

impl Drop for SfuSession {
    fn drop(&mut self) {
        self.close();
    }
}
