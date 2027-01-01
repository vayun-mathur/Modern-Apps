#![forbid(unsafe_code)]
//! Signal Group Call SFU HTTP v2 wire codecs, `DemuxId | LayerId` SSRC routing, and
//! `GroupMemberInfo` ACI <-> `opaque_user_id` <-> `demux_id` mapping.

use std::collections::HashMap;
use std::net::SocketAddr;

use sha2::{Digest, Sha256};

pub use crate::sfu_json::{base64_encode, hex_decode, hex_encode};
use crate::sfu_json::{parse_json, push_json_str, JsonVal};

/// Device demultiplexing identifier assigned by the SFU (`0` is reserved/invalid).
pub type DemuxId = u32;

/// Bitmask clearing the 4-bit layer slot (`demux_id` values have a 16-SSRC stride).
pub const DEMUX_ID_MASK: u32 = !0x0F;

/// Audio stream layer offset within a participant's 16-SSRC block.
pub const LAYER_AUDIO: u8 = 0;
/// RTP data (MRP / device-to-device / control) layer offset.
pub const LAYER_DATA: u8 = 1;
/// Base video simulcast layer offset.
pub const LAYER_VIDEO_BASE: u8 = 2;

/// Compose an RTP SSRC from a participant's `demux_id` and `layer_id` (`0..=15`).
#[must_use]
pub const fn ssrc_for_demux_layer(demux_id: DemuxId, layer_id: u8) -> u32 {
    (demux_id & DEMUX_ID_MASK) | ((layer_id & 0x0F) as u32)
}

/// Split an RTP SSRC into `(demux_id, layer_id)`.
#[must_use]
pub const fn split_ssrc(ssrc: u32) -> (DemuxId, u8) {
    (ssrc & DEMUX_ID_MASK, (ssrc & 0x0F) as u8)
}

/// True when `demux_id` is a valid non-zero participant identifier.
#[must_use]
pub const fn is_valid_demux_id(demux_id: DemuxId) -> bool {
    demux_id != 0
}

/// Group member identity supplied by the app (`ACI` UUID + group-scoped `UuidCiphertext`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GroupMemberInfo {
    /// 16-byte big-endian ACI UUID.
    pub aci_uuid: [u8; 16],
    /// zkgroup `UuidCiphertext` bytes within this group.
    pub uuid_ciphertext: Vec<u8>,
}

/// Tracked remote participant in a Signal group call.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParticipantInfo {
    /// SFU-assigned demux identifier.
    pub demux_id: DemuxId,
    /// Resolved 16-byte ACI UUID, when present in [`GroupMemberMap`].
    pub aci_uuid: Option<[u8; 16]>,
    /// SFU-facing `hex(sha256(uuid_ciphertext))` token, if known.
    pub opaque_user_id: Option<String>,
    /// Latest reported audio mute state.
    pub audio_muted: bool,
    /// Latest reported video mute state.
    pub video_muted: bool,
}

/// Maps `opaque_user_id = hex(sha256(uuid_ciphertext))` -> `aci_uuid` and tracks live `demux_id`s.
#[derive(Debug, Default, Clone)]
pub struct GroupMemberMap {
    opaque_to_aci: HashMap<String, [u8; 16]>,
    participants: HashMap<DemuxId, ParticipantInfo>,
}

impl GroupMemberMap {
    /// Create an empty member map.
    #[must_use]
    pub fn new() -> Self {
        Self::default()
    }

    /// Replace the known group membership roster and re-resolve any already-joined `demux_id`s.
    pub fn set_members(&mut self, members: &[GroupMemberInfo]) {
        self.opaque_to_aci.clear();
        for m in members {
            let opaque = sha256_hex(&m.uuid_ciphertext);
            let _ = self.opaque_to_aci.insert(opaque, m.aci_uuid);
        }
        for p in self.participants.values_mut() {
            if p.aci_uuid.is_none() {
                if let Some(opaque) = &p.opaque_user_id {
                    p.aci_uuid = self.opaque_to_aci.get(opaque).copied();
                }
            }
        }
    }

    /// Resolve an SFU `opaque_user_id` hex string to a 16-byte ACI UUID.
    #[must_use]
    pub fn resolve_opaque(&self, opaque_user_id: &str) -> Option<[u8; 16]> {
        self.opaque_to_aci.get(&opaque_user_id.to_ascii_lowercase()).copied()
    }

    /// Register or update a live remote participant by `demux_id`.
    pub fn upsert_participant(&mut self, demux_id: DemuxId, opaque_user_id: Option<String>) {
        if !is_valid_demux_id(demux_id) {
            return;
        }
        let aci = opaque_user_id.as_deref().and_then(|o| self.resolve_opaque(o));
        let entry = self.participants.entry(demux_id).or_insert_with(|| ParticipantInfo {
            demux_id,
            aci_uuid: aci,
            opaque_user_id: opaque_user_id.clone(),
            audio_muted: false,
            video_muted: true,
        });
        if opaque_user_id.is_some() {
            entry.opaque_user_id = opaque_user_id;
        }
        if aci.is_some() {
            entry.aci_uuid = aci;
        }
    }

    /// Update mute flags for an active participant (inserting it if unknown).
    pub fn update_mute(&mut self, demux_id: DemuxId, audio_muted: bool, video_muted: bool) {
        if !is_valid_demux_id(demux_id) {
            return;
        }
        let entry = self.participants.entry(demux_id).or_insert_with(|| ParticipantInfo {
            demux_id,
            aci_uuid: None,
            opaque_user_id: None,
            audio_muted,
            video_muted,
        });
        entry.audio_muted = audio_muted;
        entry.video_muted = video_muted;
    }

    /// Remove a participant that left the group call.
    pub fn remove_participant(&mut self, demux_id: DemuxId) -> Option<ParticipantInfo> {
        self.participants.remove(&demux_id)
    }

    /// Look up a participant by `demux_id`.
    #[must_use]
    pub fn participant(&self, demux_id: DemuxId) -> Option<&ParticipantInfo> {
        self.participants.get(&demux_id)
    }

    /// Current remote participant count.
    #[must_use]
    pub fn participant_count(&self) -> usize {
        self.participants.len()
    }

    /// All currently tracked remote `demux_id`s.
    #[must_use]
    pub fn participant_demux_ids(&self) -> Vec<DemuxId> {
        self.participants.keys().copied().collect()
    }
}

/// Client join status returned by Signal SFU HTTP v2 `/v2/conference/participants`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SfuClientStatus {
    /// Active participant permitted to send/receive media immediately.
    Active,
    /// Waiting for admin approval (call links).
    Pending,
    /// Denied admission by the SFU.
    Blocked,
}

impl SfuClientStatus {
    fn from_wire(s: &str) -> Self {
        match s {
            "ACTIVE" => Self::Active,
            "BLOCKED" => Self::Blocked,
            _ => Self::Pending,
        }
    }

    const fn as_wire(self) -> &'static str {
        match self {
            Self::Active => "ACTIVE",
            Self::Pending => "PENDING",
            Self::Blocked => "BLOCKED",
        }
    }
}

/// Signal SFU HTTP v2 `PUT /v2/conference/participants` request payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct JoinRequest {
    /// Client ICE username fragment.
    pub ice_ufrag: String,
    /// Client ICE password.
    pub ice_pwd: String,
    /// Client 32-byte X25519 ephemeral public key for DHE-SRTP hop encryption.
    pub dhe_public_key: [u8; 32],
    /// Extra HKDF context info shared with the SFU.
    pub hkdf_extra_info: Vec<u8>,
    /// Whether this client requests SVC video layering.
    pub requires_svc: bool,
    /// Optional call-link admin passkey.
    pub admin_passkey: Option<Vec<u8>>,
}

/// Signal SFU HTTP v2 `PUT /v2/conference/participants` response payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct JoinResponse {
    /// Current conference era identifier (`conferenceId`).
    pub era_id: String,
    /// SFU-assigned local `demuxId`.
    pub demux_id: DemuxId,
    /// SFU direct UDP media endpoints.
    pub udp_addresses: Vec<SocketAddr>,
    /// SFU TCP media endpoints.
    pub tcp_addresses: Vec<SocketAddr>,
    /// SFU TLS media endpoints (bridged via Kotlin OS-TLS `TurnTlsProxy`).
    pub tls_addresses: Vec<SocketAddr>,
    /// Optional TLS SNI hostname for `tls_addresses`.
    pub tls_hostname: Option<String>,
    /// SFU ICE username fragment.
    pub server_ice_ufrag: String,
    /// SFU ICE password.
    pub server_ice_pwd: String,
    /// SFU 32-byte X25519 ephemeral public key.
    pub server_dhe_public_key: [u8; 32],
    /// Optional opaque call creator id.
    pub call_creator: Option<String>,
    /// Admission status (`ACTIVE`, `PENDING`, `BLOCKED`).
    pub client_status: SfuClientStatus,
}

/// Per-device info returned by SFU HTTP v2 Peek (`GET /v2/conference/participants`) or MRP.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PeekDeviceInfo {
    /// Participant `demuxId`.
    pub demux_id: DemuxId,
    /// Opaque SHA-256 hex user identifier.
    pub opaque_user_id: Option<String>,
    /// Whether this participant requires SVC.
    pub requires_svc: bool,
}

/// Signal SFU HTTP v2 Peek response (`GET /v2/conference/participants`).
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct PeekResponse {
    /// Conference era ID.
    pub era_id: Option<String>,
    /// Maximum device capacity.
    pub max_devices: Option<u32>,
    /// Opaque user id of the call creator.
    pub creator: Option<String>,
    /// Currently joined devices.
    pub devices: Vec<PeekDeviceInfo>,
    /// Devices pending admission.
    pub pending_devices: Vec<PeekDeviceInfo>,
}

/// Build the SFU HTTP v2 participants endpoint URL (`<sfu_base>/v2/conference/participants`).
#[must_use]
pub fn sfu_participants_url(sfu_base_url: &str) -> String {
    format!("{}/v2/conference/participants", sfu_base_url.trim_end_matches('/'))
}

/// Build the `Authorization: Basic ...` header from a Signal zkgroup membership proof.
#[must_use]
pub fn build_sfu_auth_header(membership_proof: &[u8]) -> Option<String> {
    if membership_proof.is_empty() {
        return None;
    }
    let creds = if let Ok(token) = std::str::from_utf8(membership_proof) {
        let uuid = token.split(':').next().unwrap_or("");
        format!("{uuid}:{token}").into_bytes()
    } else {
        let b64 = base64_encode(membership_proof);
        format!(":{b64}").into_bytes()
    };
    Some(format!("Basic {}", base64_encode(&creds)))
}

/// Compute lowercase hex SHA-256 of `data` (Signal SFU `OpaqueUserId` encoding).
#[must_use]
pub fn sha256_hex(data: &[u8]) -> String {
    hex_encode(&Sha256::digest(data))
}

/// Encode a Signal SFU HTTP v2 [`JoinRequest`] as compact JSON bytes.
#[must_use]
pub fn encode_join_request_json(req: &JoinRequest) -> Vec<u8> {
    let mut out = String::with_capacity(256);
    out.push('{');
    if let Some(passkey) = &req.admin_passkey {
        out.push_str("\"adminPasskey\":\"");
        out.push_str(&base64_encode(passkey));
        out.push_str("\",");
    }
    out.push_str("\"iceUfrag\":");
    push_json_str(&mut out, &req.ice_ufrag);
    out.push_str(",\"icePwd\":");
    push_json_str(&mut out, &req.ice_pwd);
    out.push_str(",\"dhePublicKey\":\"");
    out.push_str(&hex_encode(&req.dhe_public_key));
    out.push_str("\",\"hkdfExtraInfo\":\"");
    out.push_str(&hex_encode(&req.hkdf_extra_info));
    out.push_str("\",\"requiresSvc\":");
    out.push_str(if req.requires_svc { "true" } else { "false" });
    out.push('}');
    out.into_bytes()
}

/// Encode a [`JoinResponse`] as Signal SFU HTTP v2 JSON bytes.
#[must_use]
pub fn encode_join_response_json(resp: &JoinResponse) -> Vec<u8> {
    let mut out = String::with_capacity(384);
    out.push_str("{\"demuxId\":");
    out.push_str(&resp.demux_id.to_string());
    out.push_str(",\"conferenceId\":");
    push_json_str(&mut out, &resp.era_id);
    out.push_str(",\"udpAddresses\":");
    push_addr_array(&mut out, &resp.udp_addresses);
    out.push_str(",\"tcpAddresses\":");
    push_addr_array(&mut out, &resp.tcp_addresses);
    out.push_str(",\"tlsAddresses\":");
    push_addr_array(&mut out, &resp.tls_addresses);
    if let Some(host) = &resp.tls_hostname {
        out.push_str(",\"hostname\":");
        push_json_str(&mut out, host);
    }
    out.push_str(",\"iceUfrag\":");
    push_json_str(&mut out, &resp.server_ice_ufrag);
    out.push_str(",\"icePwd\":");
    push_json_str(&mut out, &resp.server_ice_pwd);
    out.push_str(",\"dhePublicKey\":\"");
    out.push_str(&hex_encode(&resp.server_dhe_public_key));
    out.push('"');
    if let Some(creator) = &resp.call_creator {
        out.push_str(",\"callCreator\":");
        push_json_str(&mut out, creator);
    }
    out.push_str(",\"clientStatus\":\"");
    out.push_str(resp.client_status.as_wire());
    out.push_str("\"}");
    out.into_bytes()
}

/// Decode a Signal SFU HTTP v2 [`JoinResponse`] from JSON bytes.
pub fn decode_join_response_json(bytes: &[u8]) -> Result<JoinResponse, String> {
    let root = parse_json(bytes)?;
    let obj = root.as_object().ok_or_else(|| "JoinResponse must be JSON object".to_owned())?;
    let demux_id = obj
        .get("demuxId")
        .and_then(JsonVal::as_u64)
        .and_then(|v| u32::try_from(v).ok())
        .filter(|&id| is_valid_demux_id(id))
        .ok_or_else(|| "JoinResponse missing valid demuxId".to_owned())?;
    let era_id = obj
        .get("conferenceId")
        .and_then(JsonVal::as_str)
        .ok_or_else(|| "JoinResponse missing conferenceId".to_owned())?
        .to_owned();
    let server_ice_ufrag = obj
        .get("iceUfrag")
        .and_then(JsonVal::as_str)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "JoinResponse missing iceUfrag".to_owned())?
        .to_owned();
    let server_ice_pwd = obj
        .get("icePwd")
        .and_then(JsonVal::as_str)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "JoinResponse missing icePwd".to_owned())?
        .to_owned();
    let dhe_hex = obj
        .get("dhePublicKey")
        .and_then(JsonVal::as_str)
        .ok_or_else(|| "JoinResponse missing dhePublicKey".to_owned())?;
    let server_dhe_public_key: [u8; 32] = hex_decode(dhe_hex)?
        .try_into()
        .map_err(|_| "JoinResponse dhePublicKey must be 32 bytes".to_owned())?;
    Ok(JoinResponse {
        era_id,
        demux_id,
        udp_addresses: parse_addr_array(obj.get("udpAddresses")),
        tcp_addresses: parse_addr_array(obj.get("tcpAddresses")),
        tls_addresses: parse_addr_array(obj.get("tlsAddresses")),
        tls_hostname: obj.get("hostname").and_then(JsonVal::as_str).map(ToOwned::to_owned),
        server_ice_ufrag,
        server_ice_pwd,
        server_dhe_public_key,
        call_creator: obj
            .get("callCreator")
            .and_then(JsonVal::as_str)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned),
        client_status: obj
            .get("clientStatus")
            .and_then(JsonVal::as_str)
            .map_or(SfuClientStatus::Active, SfuClientStatus::from_wire),
    })
}

/// Decode a Signal SFU HTTP v2 [`PeekResponse`] from JSON bytes.
pub fn decode_peek_response_json(bytes: &[u8]) -> Result<PeekResponse, String> {
    let root = parse_json(bytes)?;
    let obj = root.as_object().ok_or_else(|| "PeekResponse must be JSON object".to_owned())?;
    Ok(PeekResponse {
        era_id: obj.get("conferenceId").and_then(JsonVal::as_str).map(ToOwned::to_owned),
        max_devices: obj
            .get("maxDevices")
            .and_then(JsonVal::as_u64)
            .and_then(|v| u32::try_from(v).ok()),
        creator: obj.get("creator").and_then(JsonVal::as_str).map(ToOwned::to_owned),
        devices: parse_peek_devices(obj.get("participants")),
        pending_devices: parse_peek_devices(obj.get("pendingClients")),
    })
}

fn push_addr_array(out: &mut String, addrs: &[SocketAddr]) {
    out.push('[');
    for (idx, addr) in addrs.iter().enumerate() {
        if idx > 0 {
            out.push(',');
        }
        push_json_str(out, &addr.to_string());
    }
    out.push(']');
}

fn parse_addr_array(val: Option<&JsonVal>) -> Vec<SocketAddr> {
    let Some(JsonVal::Array(items)) = val else {
        return Vec::new();
    };
    items.iter().filter_map(JsonVal::as_str).filter_map(|s| s.parse::<SocketAddr>().ok()).collect()
}

fn parse_peek_devices(val: Option<&JsonVal>) -> Vec<PeekDeviceInfo> {
    let Some(JsonVal::Array(items)) = val else {
        return Vec::new();
    };
    let mut out = Vec::with_capacity(items.len());
    for item in items {
        let Some(obj) = item.as_object() else { continue };
        let Some(demux_id) =
            obj.get("demuxId").and_then(JsonVal::as_u64).and_then(|v| u32::try_from(v).ok())
        else {
            continue;
        };
        let opaque_user_id =
            obj.get("opaqueUserId").and_then(JsonVal::as_str).map(ToOwned::to_owned);
        let requires_svc = obj.get("requiresSvc").and_then(JsonVal::as_bool).unwrap_or(false);
        out.push(PeekDeviceInfo { demux_id, opaque_user_id, requires_svc });
    }
    out
}
