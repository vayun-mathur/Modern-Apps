#![forbid(unsafe_code)]
//! Pure-Rust Signal 1:1 calling wire layer: `RingRTC` `signaling.proto` V4 protobuf codec
//! (`Offer`, `Answer`, `ConnectionParametersV4`, `IceCandidateV3`), identity-key-bound V4
//! X25519 + HKDF-SHA256 SRTP key agreement, and SDP synthesis for `str0m`.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};

use hkdf::Hkdf;
use rand::RngExt;
use sha2::Sha256;
use x25519_dalek::{PublicKey, StaticSecret};

use crate::proto_wire::{
    read_len_delimited, read_tag, read_varint, skip_field, write_bytes_field, write_varint_field,
};

const V4_HKDF_INFO_PREFIX: &[u8] = b"Signal_Calling_20200807_SignallingDH_SRTPKey_KDF";
const V4_PQ_HKDF_INFO_PREFIX: &[u8] = b"Signal_Calling_20200807_SignallingDH_SRTPKey_KDF_PQ";

/// `RingRTC` `signaling.VideoCodecType` enum values.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u32)]
pub enum SignalVideoCodecType {
    /// VP8 (`8`).
    Vp8 = 8,
    /// VP9 (`9`).
    Vp9 = 9,
    /// H.264 Constrained Baseline (`40`).
    H264ConstrainedBaseline = 40,
    /// H.264 Constrained High (`46`).
    H264ConstrainedHigh = 46,
    /// H.265 / HEVC (`47`).
    H265 = 47,
}

impl SignalVideoCodecType {
    /// Convert a wire protobuf enum value into [`SignalVideoCodecType`].
    #[must_use]
    pub fn from_u32(v: u32) -> Option<Self> {
        match v {
            8 => Some(Self::Vp8),
            9 => Some(Self::Vp9),
            40 => Some(Self::H264ConstrainedBaseline),
            46 => Some(Self::H264ConstrainedHigh),
            47 => Some(Self::H265),
            _ => None,
        }
    }
}

/// `RingRTC` `signaling.ConnectionParametersV4` protobuf message.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct ConnectionParametersV4 {
    /// 32-byte X25519 ephemeral public key for V4 SRTP key agreement.
    pub public_key: Option<Vec<u8>>,
    /// ICE username fragment (`a=ice-ufrag`).
    pub ice_ufrag: Option<String>,
    /// ICE password (`a=ice-pwd`).
    pub ice_pwd: Option<String>,
    /// Receiver's requested maximum receive bitrate in bps.
    pub max_bitrate_bps: Option<u64>,
    /// Video codecs the sender can encode.
    pub encode_only_video_codecs: Vec<SignalVideoCodecType>,
    /// Video codecs the sender can decode.
    pub decode_only_video_codecs: Vec<SignalVideoCodecType>,
}

/// `RingRTC` `signaling.IceCandidate` protobuf message.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SignalIceCandidate {
    /// Added ICE candidate SDP attribute (`candidate:...`).
    pub added_v3_sdp: Option<String>,
    /// Optional removed candidate address (`ip`, `port`).
    pub removed: Option<SocketAddr>,
}

/// Derived Signal V4 `AEAD_AES_256_GCM` SRTP master keys and salts (caller + callee).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SignalSrtpKeys {
    /// Caller-to-callee 32-byte AES-256-GCM master key.
    pub offer_key: [u8; 32],
    /// Caller-to-callee 12-byte salt.
    pub offer_salt: [u8; 12],
    /// Callee-to-caller 32-byte AES-256-GCM master key.
    pub answer_key: [u8; 32],
    /// Callee-to-caller 12-byte salt.
    pub answer_salt: [u8; 12],
}

impl SignalSrtpKeys {
    /// Pack into `str0m` keying-material layout:
    /// `[offer_key(32) || answer_key(32) || offer_salt(12) || answer_salt(12)]`.
    #[must_use]
    pub fn to_str0m_keying_material(&self) -> [u8; 88] {
        let mut out = [0u8; 88];
        out[0..32].copy_from_slice(&self.offer_key);
        out[32..64].copy_from_slice(&self.answer_key);
        out[64..76].copy_from_slice(&self.offer_salt);
        out[76..88].copy_from_slice(&self.answer_salt);
        out
    }
}

/// Generate a fresh X25519 ephemeral keypair `(secret_32, public_32)`.
#[must_use]
pub fn generate_ephemeral_x25519() -> ([u8; 32], [u8; 32]) {
    let mut raw = [0u8; 32];
    rand::rng().fill(&mut raw);
    let secret = StaticSecret::from(raw);
    let public = PublicKey::from(&secret);
    (secret.to_bytes(), public.to_bytes())
}

/// Derive `RingRTC` V4 identity-key-bound SRTP keys via X25519 + HKDF-SHA256.
///
/// Matches `signalapp/ringrtc` `negotiate_srtp_keys`:
/// `HKDF-SHA256(salt = 0^32, ikm = X25519(local, remote), info = prefix || caller_ik || callee_ik)`
/// expanding to `offer_key(32) || offer_salt(12) || answer_key(32) || answer_salt(12)`.
/// When `pq_shared_secret` is `Some`, mixes it into the IKM under a distinct domain separator.
pub fn derive_v4_srtp_keys(
    local_ephemeral_secret: &[u8; 32],
    remote_ephemeral_public: &[u8],
    caller_identity_key: &[u8],
    callee_identity_key: &[u8],
    pq_shared_secret: Option<&[u8]>,
) -> Result<SignalSrtpKeys, String> {
    let remote_arr: [u8; 32] = remote_ephemeral_public
        .try_into()
        .map_err(|_| "Signal V4 remote public key must be 32 bytes".to_owned())?;
    let secret = StaticSecret::from(*local_ephemeral_secret);
    let remote_pub = PublicKey::from(remote_arr);
    let shared = secret.diffie_hellman(&remote_pub);
    if !shared.was_contributory() {
        return Err("Signal V4 X25519 shared secret was non-contributory".to_owned());
    }

    let salt = [0u8; 32];
    let (ikm, prefix) = match pq_shared_secret {
        Some(pq) if !pq.is_empty() => {
            let mut combined = Vec::with_capacity(32 + pq.len());
            combined.extend_from_slice(shared.as_bytes());
            combined.extend_from_slice(pq);
            (combined, V4_PQ_HKDF_INFO_PREFIX)
        }
        _ => (shared.as_bytes().to_vec(), V4_HKDF_INFO_PREFIX),
    };

    let mut info =
        Vec::with_capacity(prefix.len() + caller_identity_key.len() + callee_identity_key.len());
    info.extend_from_slice(prefix);
    info.extend_from_slice(caller_identity_key);
    info.extend_from_slice(callee_identity_key);

    let hkdf = Hkdf::<Sha256>::new(Some(&salt), &ikm);
    let mut okm = [0u8; 88];
    hkdf.expand(&info, &mut okm).map_err(|_| "Signal V4 HKDF expand failed".to_owned())?;

    let mut offer_key = [0u8; 32];
    let mut offer_salt = [0u8; 12];
    let mut answer_key = [0u8; 32];
    let mut answer_salt = [0u8; 12];
    offer_key.copy_from_slice(&okm[0..32]);
    offer_salt.copy_from_slice(&okm[32..44]);
    answer_key.copy_from_slice(&okm[44..76]);
    answer_salt.copy_from_slice(&okm[76..88]);

    Ok(SignalSrtpKeys { offer_key, offer_salt, answer_key, answer_salt })
}

/// Encode `signaling.Offer { v4 }` protobuf opaque bytes.
#[must_use]
pub fn encode_offer_v4(v4: &ConnectionParametersV4) -> Vec<u8> {
    let inner = encode_connection_params_v4(v4);
    let mut out = Vec::with_capacity(inner.len() + 4);
    write_bytes_field(&mut out, 4, &inner);
    out
}

/// Decode `signaling.Offer { v4 }` protobuf opaque bytes.
pub fn decode_offer_v4(bytes: &[u8]) -> Result<ConnectionParametersV4, String> {
    decode_wrapped_v4(bytes, "Offer")
}

/// Encode `signaling.Answer { v4 }` protobuf opaque bytes.
#[must_use]
pub fn encode_answer_v4(v4: &ConnectionParametersV4) -> Vec<u8> {
    let inner = encode_connection_params_v4(v4);
    let mut out = Vec::with_capacity(inner.len() + 4);
    write_bytes_field(&mut out, 4, &inner);
    out
}

/// Decode `signaling.Answer { v4 }` protobuf opaque bytes.
pub fn decode_answer_v4(bytes: &[u8]) -> Result<ConnectionParametersV4, String> {
    decode_wrapped_v4(bytes, "Answer")
}

/// Encode `signaling.IceCandidate { added_V3: { sdp } }` protobuf opaque bytes.
#[must_use]
pub fn encode_ice_candidate_v3(sdp_candidate: &str) -> Vec<u8> {
    let normalized = sdp_candidate.trim().strip_prefix("a=").unwrap_or(sdp_candidate.trim());
    let mut v3 = Vec::with_capacity(normalized.len() + 4);
    write_bytes_field(&mut v3, 1, normalized.as_bytes());
    let mut out = Vec::with_capacity(v3.len() + 4);
    write_bytes_field(&mut out, 2, &v3);
    out
}

/// Decode `signaling.IceCandidate` protobuf opaque bytes.
pub fn decode_ice_candidate(bytes: &[u8]) -> Result<SignalIceCandidate, String> {
    let mut pos = 0usize;
    let mut added_v3_sdp = None;
    let mut removed = None;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (2, 2) => {
                let sub = read_len_delimited(bytes, &mut pos)?;
                added_v3_sdp = decode_ice_v3(sub)?;
            }
            (3, 2) => {
                let sub = read_len_delimited(bytes, &mut pos)?;
                removed = decode_socket_addr(sub)?;
            }
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(SignalIceCandidate { added_v3_sdp, removed })
}

fn encode_connection_params_v4(v4: &ConnectionParametersV4) -> Vec<u8> {
    let mut out = Vec::with_capacity(96);
    if let Some(pk) = &v4.public_key {
        write_bytes_field(&mut out, 1, pk);
    }
    if let Some(ufrag) = &v4.ice_ufrag {
        write_bytes_field(&mut out, 2, ufrag.as_bytes());
    }
    if let Some(pwd) = &v4.ice_pwd {
        write_bytes_field(&mut out, 3, pwd.as_bytes());
    }
    if let Some(bps) = v4.max_bitrate_bps {
        write_varint_field(&mut out, 5, bps);
    }
    for &codec in &v4.encode_only_video_codecs {
        let mut sub = Vec::with_capacity(4);
        write_varint_field(&mut sub, 1, u64::from(codec as u32));
        write_bytes_field(&mut out, 6, &sub);
    }
    for &codec in &v4.decode_only_video_codecs {
        let mut sub = Vec::with_capacity(4);
        write_varint_field(&mut sub, 1, u64::from(codec as u32));
        write_bytes_field(&mut out, 7, &sub);
    }
    out
}

fn decode_wrapped_v4(bytes: &[u8], kind: &str) -> Result<ConnectionParametersV4, String> {
    let mut pos = 0usize;
    let mut v4 = None;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        if field_num == 4 && wire_type == 2 {
            let sub = read_len_delimited(bytes, &mut pos)?;
            v4 = Some(decode_connection_params_v4(sub)?);
        } else {
            skip_field(bytes, &mut pos, wire_type)?;
        }
    }
    v4.ok_or_else(|| format!("Signal {kind} protobuf missing v4 ConnectionParametersV4"))
}

fn decode_connection_params_v4(bytes: &[u8]) -> Result<ConnectionParametersV4, String> {
    let mut out = ConnectionParametersV4::default();
    let mut pos = 0usize;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (1, 2) => out.public_key = Some(read_len_delimited(bytes, &mut pos)?.to_vec()),
            (2, 2) => {
                let s = std::str::from_utf8(read_len_delimited(bytes, &mut pos)?)
                    .map_err(|_| "invalid UTF-8 in ice_ufrag".to_owned())?;
                out.ice_ufrag = Some(s.to_owned());
            }
            (3, 2) => {
                let s = std::str::from_utf8(read_len_delimited(bytes, &mut pos)?)
                    .map_err(|_| "invalid UTF-8 in ice_pwd".to_owned())?;
                out.ice_pwd = Some(s.to_owned());
            }
            (5, 0) => out.max_bitrate_bps = Some(read_varint(bytes, &mut pos)?),
            (6, 2) => {
                let sub = read_len_delimited(bytes, &mut pos)?;
                if let Some(c) = decode_video_codec(sub)? {
                    out.encode_only_video_codecs.push(c);
                }
            }
            (7, 2) => {
                let sub = read_len_delimited(bytes, &mut pos)?;
                if let Some(c) = decode_video_codec(sub)? {
                    out.decode_only_video_codecs.push(c);
                }
            }
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(out)
}

fn decode_video_codec(bytes: &[u8]) -> Result<Option<SignalVideoCodecType>, String> {
    let mut pos = 0usize;
    let mut codec = None;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        if field_num == 1 && wire_type == 0 {
            let v = read_varint(bytes, &mut pos)?;
            if let Ok(u) = u32::try_from(v) {
                codec = SignalVideoCodecType::from_u32(u);
            }
        } else {
            skip_field(bytes, &mut pos, wire_type)?;
        }
    }
    Ok(codec)
}

fn decode_ice_v3(bytes: &[u8]) -> Result<Option<String>, String> {
    let mut pos = 0usize;
    let mut sdp = None;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        if field_num == 1 && wire_type == 2 {
            let s = std::str::from_utf8(read_len_delimited(bytes, &mut pos)?)
                .map_err(|_| "invalid UTF-8 in IceCandidateV3.sdp".to_owned())?;
            sdp = Some(s.to_owned());
        } else {
            skip_field(bytes, &mut pos, wire_type)?;
        }
    }
    Ok(sdp)
}

fn decode_socket_addr(bytes: &[u8]) -> Result<Option<SocketAddr>, String> {
    let mut pos = 0usize;
    let mut ip: Option<IpAddr> = None;
    let mut port: Option<u16> = None;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (1, 2) => {
                let raw = read_len_delimited(bytes, &mut pos)?;
                if let Ok(v4) = <[u8; 4]>::try_from(raw) {
                    ip = Some(IpAddr::V4(Ipv4Addr::from(v4)));
                } else if let Ok(v6) = <[u8; 16]>::try_from(raw) {
                    ip = Some(IpAddr::V6(Ipv6Addr::from(v6)));
                }
            }
            (2, 0) => {
                let p = read_varint(bytes, &mut pos)?;
                port = u16::try_from(p).ok();
            }
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(ip.zip(port).map(|(a, p)| SocketAddr::new(a, p)))
}
