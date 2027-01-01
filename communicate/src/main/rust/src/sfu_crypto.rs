#![forbid(unsafe_code)]
//! Signal Group Call SFU hop encryption (X25519 DHE + HKDF-SHA256 -> RFC 7714 `AEAD_AES_128_GCM`
//! SRTP, non-DTLS) and re-exports of per-frame E2EE media encryption (`sfu_frame_crypto`).

use std::collections::HashMap;

use aes::Aes128;
use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes128Gcm, Nonce};
use ctr::cipher::{KeyIvInit, StreamCipher};
use hkdf::Hkdf;
use rand::RngExt;
use sha2::Sha256;
use x25519_dalek::{PublicKey, StaticSecret};

pub use crate::sfu_frame_crypto::{FrameCounter, FrameCryptoContext, MediaSecret, RatchetCounter};

type Aes128Ctr = ctr::Ctr128BE<Aes128>;

const SFU_DHE_HKDF_INFO: &[u8] = b"Signal_Group_Call_20211105_SignallingDH_SRTPKey_KDF";
const GCM_TAG_LEN: usize = 16;

/// Single-direction `AEAD_AES_128_GCM` SRTP master key (16 B) and salt (12 B).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SfuSrtpKey {
    /// 16-byte AES-128 master key.
    pub key: [u8; 16],
    /// 12-byte master salt.
    pub salt: [u8; 12],
}

/// Bidirectional SFU hop SRTP master keys derived from X25519 DHE + HKDF-SHA256.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SfuHopKeys {
    /// Client-to-SFU SRTP master key & salt.
    pub client: SfuSrtpKey,
    /// SFU-to-client SRTP master key & salt.
    pub server: SfuSrtpKey,
}

/// Generate a fresh 32-byte random secret (X25519 or E2EE media secret).
#[must_use]
pub fn random_bytes_32() -> [u8; 32] {
    let mut out = [0u8; 32];
    rand::rng().fill(&mut out);
    out
}

/// Derive Signal Group Call SFU hop SRTP keys via X25519 + HKDF-SHA256.
///
/// `HKDF-SHA256(salt = 0^32, ikm = X25519(local, remote), info = SFU_DHE_HKDF_INFO || extra)`
/// expanding to `client_key(16) || client_salt(12) || server_key(16) || server_salt(12)`.
pub fn derive_sfu_hop_keys(
    local_secret: &[u8; 32],
    remote_public: &[u8; 32],
    hkdf_extra_info: &[u8],
) -> Result<SfuHopKeys, String> {
    let secret = StaticSecret::from(*local_secret);
    let remote = PublicKey::from(*remote_public);
    let shared = secret.diffie_hellman(&remote);
    if !shared.was_contributory() {
        return Err("SFU X25519 shared secret was non-contributory".to_owned());
    }
    let salt = [0u8; 32];
    let mut info = Vec::with_capacity(SFU_DHE_HKDF_INFO.len() + hkdf_extra_info.len());
    info.extend_from_slice(SFU_DHE_HKDF_INFO);
    info.extend_from_slice(hkdf_extra_info);

    let hkdf = Hkdf::<Sha256>::new(Some(&salt), shared.as_bytes());
    let mut okm = [0u8; 56];
    hkdf.expand(&info, &mut okm).map_err(|_| "SFU DHE HKDF expand failed".to_owned())?;

    let mut ck = [0u8; 16];
    let mut cs = [0u8; 12];
    let mut sk = [0u8; 16];
    let mut ss = [0u8; 12];
    ck.copy_from_slice(&okm[0..16]);
    cs.copy_from_slice(&okm[16..28]);
    sk.copy_from_slice(&okm[28..44]);
    ss.copy_from_slice(&okm[44..56]);
    Ok(SfuHopKeys {
        client: SfuSrtpKey { key: ck, salt: cs },
        server: SfuSrtpKey { key: sk, salt: ss },
    })
}

/// Parsed RFC 3550 RTP fixed header fields.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RtpHeader {
    /// Marker bit (`M`).
    pub marker: bool,
    /// 7-bit RTP payload type (`PT`).
    pub payload_type: u8,
    /// 16-bit RTP sequence number.
    pub sequence_number: u16,
    /// 32-bit RTP timestamp.
    pub timestamp: u32,
    /// 32-bit SSRC (`DemuxId | LayerId`).
    pub ssrc: u32,
    /// Total header length in bytes (including CSRCs and optional extension).
    pub header_len: usize,
}

/// Encode a minimal 12-byte RFC 3550 RTP header.
#[must_use]
pub fn encode_rtp_header(hdr: &RtpHeader) -> [u8; 12] {
    let mut out = [0u8; 12];
    out[0] = 0x80; // V=2, P=0, X=0, CC=0
    out[1] = (if hdr.marker { 0x80 } else { 0 }) | (hdr.payload_type & 0x7F);
    out[2..4].copy_from_slice(&hdr.sequence_number.to_be_bytes());
    out[4..8].copy_from_slice(&hdr.timestamp.to_be_bytes());
    out[8..12].copy_from_slice(&hdr.ssrc.to_be_bytes());
    out
}

/// Parse an RFC 3550 RTP header safely without panicking on truncated/malformed input.
pub fn parse_rtp_header(pkt: &[u8]) -> Result<RtpHeader, String> {
    let fixed: [u8; 12] = pkt
        .get(..12)
        .and_then(|s| s.try_into().ok())
        .ok_or_else(|| "RTP packet shorter than 12 bytes".to_owned())?;
    let b0 = fixed[0];
    if (b0 >> 6) != 2 {
        return Err("invalid RTP version".to_owned());
    }
    let has_ext = (b0 & 0x10) != 0;
    let cc = usize::from(b0 & 0x0F);
    let mut header_len = 12 + cc * 4;
    if header_len > pkt.len() {
        return Err("truncated RTP CSRC list".to_owned());
    }
    if has_ext {
        let ext_end = header_len.checked_add(4).ok_or_else(|| "RTP ext overflow".to_owned())?;
        let ext_hdr: [u8; 4] = pkt
            .get(header_len..ext_end)
            .and_then(|s| s.try_into().ok())
            .ok_or_else(|| "truncated RTP ext".to_owned())?;
        let words = usize::from(u16::from_be_bytes([ext_hdr[2], ext_hdr[3]]));
        header_len =
            ext_end.checked_add(words * 4).ok_or_else(|| "RTP ext len overflow".to_owned())?;
        if header_len > pkt.len() {
            return Err("truncated RTP extension payload".to_owned());
        }
    }
    let b1 = fixed[1];
    Ok(RtpHeader {
        marker: (b1 & 0x80) != 0,
        payload_type: b1 & 0x7F,
        sequence_number: u16::from_be_bytes([fixed[2], fixed[3]]),
        timestamp: u32::from_be_bytes([fixed[4], fixed[5], fixed[6], fixed[7]]),
        ssrc: u32::from_be_bytes([fixed[8], fixed[9], fixed[10], fixed[11]]),
        header_len,
    })
}

#[derive(Debug, Default, Clone)]
struct SsrcReplayState {
    initialized: bool,
    roc: u32,
    highest_seq: u16,
    replay_mask: u64,
}

impl SsrcReplayState {
    fn estimate_roc(&self, seq: u16) -> u32 {
        if !self.initialized {
            return 0;
        }
        let s_l = self.highest_seq;
        if s_l < 0x8000 {
            if seq > s_l.wrapping_add(0x8000) {
                self.roc.saturating_sub(1)
            } else {
                self.roc
            }
        } else if s_l.wrapping_sub(0x8000) > seq {
            self.roc.wrapping_add(1)
        } else {
            self.roc
        }
    }

    fn is_replay(&self, roc: u32, seq: u16) -> bool {
        if !self.initialized {
            return false;
        }
        let idx = (u64::from(roc) << 16) | u64::from(seq);
        let top = (u64::from(self.roc) << 16) | u64::from(self.highest_seq);
        if idx > top {
            return false;
        }
        let diff = top - idx;
        if diff >= 64 {
            return true;
        }
        (self.replay_mask & (1u64 << diff)) != 0
    }

    fn record(&mut self, roc: u32, seq: u16) {
        let idx = (u64::from(roc) << 16) | u64::from(seq);
        if !self.initialized {
            self.initialized = true;
            self.roc = roc;
            self.highest_seq = seq;
            self.replay_mask = 1;
            return;
        }
        let top = (u64::from(self.roc) << 16) | u64::from(self.highest_seq);
        if idx > top {
            let shift = idx - top;
            self.replay_mask = if shift >= 64 { 1 } else { (self.replay_mask << shift) | 1 };
            self.roc = roc;
            self.highest_seq = seq;
        } else {
            let diff = top - idx;
            if diff < 64 {
                self.replay_mask |= 1u64 << diff;
            }
        }
    }
}

/// RFC 7714 `AEAD_AES_128_GCM` SRTP hop cipher for one direction (encrypt or decrypt).
pub struct SfuSrtpDirection {
    cipher: Aes128Gcm,
    session_salt: [u8; 12],
    ssrc_states: HashMap<u32, SsrcReplayState>,
}

impl SfuSrtpDirection {
    /// Derive RFC 3711 §4.3.1 SRTP session key & salt from `master` key/salt.
    #[must_use]
    pub fn new(master: &SfuSrtpKey) -> Self {
        let mut session_key = [0u8; 16];
        srtp_kdf(&master.key, &master.salt, 0x00, &mut session_key);
        let mut session_salt = [0u8; 12];
        srtp_kdf(&master.key, &master.salt, 0x02, &mut session_salt);
        Self {
            cipher: Aes128Gcm::new(&session_key.into()),
            session_salt,
            ssrc_states: HashMap::new(),
        }
    }

    /// Protect an RTP packet (encrypt payload, authenticate header as AAD, append 16-byte GCM tag).
    pub fn protect_rtp(&mut self, rtp_header: &[u8], payload: &[u8]) -> Result<Vec<u8>, String> {
        let hdr = parse_rtp_header(rtp_header)?;
        if hdr.header_len != rtp_header.len() {
            return Err("RTP header slice length mismatch".to_owned());
        }
        let state = self.ssrc_states.entry(hdr.ssrc).or_default();
        let roc = state.estimate_roc(hdr.sequence_number);
        let iv = build_srtp_gcm_iv(&self.session_salt, hdr.ssrc, roc, hdr.sequence_number);
        let ct = self
            .cipher
            .encrypt(&Nonce::from(iv), Payload { msg: payload, aad: rtp_header })
            .map_err(|_| "SRTP AES-128-GCM encrypt failed".to_owned())?;
        state.record(roc, hdr.sequence_number);
        let mut out = Vec::with_capacity(rtp_header.len() + ct.len());
        out.extend_from_slice(rtp_header);
        out.extend_from_slice(&ct);
        Ok(out)
    }

    /// Unprotect an SRTP packet (verify anti-replay + GCM tag, return parsed header and plaintext).
    pub fn unprotect_rtp(&mut self, packet: &[u8]) -> Result<(RtpHeader, Vec<u8>), String> {
        let hdr = parse_rtp_header(packet)?;
        let header_bytes =
            packet.get(..hdr.header_len).ok_or_else(|| "short SRTP hdr".to_owned())?;
        let ct = packet.get(hdr.header_len..).ok_or_else(|| "short SRTP payload".to_owned())?;
        if ct.len() < GCM_TAG_LEN {
            return Err("SRTP packet shorter than GCM tag".to_owned());
        }
        let state = self.ssrc_states.entry(hdr.ssrc).or_default();
        let roc = state.estimate_roc(hdr.sequence_number);
        if state.is_replay(roc, hdr.sequence_number) {
            return Err("replayed SRTP packet".to_owned());
        }
        let iv = build_srtp_gcm_iv(&self.session_salt, hdr.ssrc, roc, hdr.sequence_number);
        let pt = self
            .cipher
            .decrypt(&Nonce::from(iv), Payload { msg: ct, aad: header_bytes })
            .map_err(|_| "SRTP AES-128-GCM auth failed".to_owned())?;
        state.record(roc, hdr.sequence_number);
        Ok((hdr, pt))
    }
}

/// Bidirectional SFU hop SRTP engine (tx uses `client` keys, rx uses `server` keys).
pub struct SfuSrtpHop {
    /// Outgoing SRTP protection (`client` -> `sfu`).
    pub tx: SfuSrtpDirection,
    /// Incoming SRTP unprotection (`sfu` -> `client`).
    pub rx: SfuSrtpDirection,
}

impl SfuSrtpHop {
    /// Construct a client-side SFU hop cipher from derived [`SfuHopKeys`].
    #[must_use]
    pub fn new_client(keys: &SfuHopKeys) -> Self {
        Self { tx: SfuSrtpDirection::new(&keys.client), rx: SfuSrtpDirection::new(&keys.server) }
    }

    /// Construct a server-side SFU hop cipher (swapped directions; used by mock SFU tests).
    #[must_use]
    pub fn new_server(keys: &SfuHopKeys) -> Self {
        Self { tx: SfuSrtpDirection::new(&keys.server), rx: SfuSrtpDirection::new(&keys.client) }
    }
}

fn srtp_kdf(master_key: &[u8; 16], master_salt: &[u8; 12], label: u8, out: &mut [u8]) {
    let mut iv = [0u8; 16];
    iv[0..12].copy_from_slice(master_salt);
    iv[7] ^= label;
    out.fill(0);
    let mut cipher = Aes128Ctr::new(master_key.into(), &iv.into());
    cipher.apply_keystream(out);
}

fn build_srtp_gcm_iv(salt: &[u8; 12], ssrc: u32, roc: u32, seq: u16) -> [u8; 12] {
    let mut mask = [0u8; 12];
    mask[2..6].copy_from_slice(&ssrc.to_be_bytes());
    mask[6..10].copy_from_slice(&roc.to_be_bytes());
    mask[10..12].copy_from_slice(&seq.to_be_bytes());
    let mut iv = *salt;
    for (o, m) in iv.iter_mut().zip(mask) {
        *o ^= m;
    }
    iv
}
