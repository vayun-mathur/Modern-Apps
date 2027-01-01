#![forbid(unsafe_code)]
//! Authenticated RFC 5389/8445 ICE STUN Binding helpers and [`SfuEvent`] JNI wire packing.

use std::net::{IpAddr, SocketAddr};

use hmac::{Hmac, KeyInit, Mac};
use rand::RngExt;
use sha1::Sha1;

use crate::sfu_crypto::RatchetCounter;
use crate::sfu_proto::DemuxId;

type HmacSha1 = Hmac<Sha1>;

const STUN_BINDING_REQUEST: u16 = 0x0001;
const STUN_BINDING_SUCCESS: u16 = 0x0101;
const STUN_MAGIC_COOKIE: u32 = 0x2112_A442;

/// High-level lifecycle / participant event emitted by [`crate::sfu_session::SfuSession`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SfuEvent {
    /// ICE connected and SFU admitted this client.
    Joined {
        /// SFU-assigned local `demux_id`.
        demux_id: DemuxId,
        /// Conference era identifier.
        era_id: String,
    },
    /// Remote participant roster changed.
    ParticipantsChanged {
        /// Number of remote participants currently in the call.
        count: u32,
    },
    /// SFU notified active speaker change.
    SpeakerChanged {
        /// Active speaker's `demux_id`.
        demux_id: DemuxId,
    },
    /// Received and installed a remote participant's E2EE media key.
    PeerMediaKey {
        /// Remote sender's `demux_id`.
        demux_id: DemuxId,
        /// Installed ratchet generation (`key_id`).
        ratchet_counter: RatchetCounter,
    },
    /// Session ended or SFU removed the client.
    Left {
        /// Reason string.
        reason: String,
    },
    /// Non-fatal or fatal protocol error.
    Error {
        /// Human-readable error detail.
        message: String,
    },
}

/// Pack an [`SfuEvent`] into compact big-endian bytes for JNI transport.
#[must_use]
pub fn pack_sfu_event(ev: &SfuEvent) -> Vec<u8> {
    let mut out = Vec::with_capacity(32);
    match ev {
        SfuEvent::Joined { demux_id, era_id } => {
            out.push(1);
            out.extend_from_slice(&demux_id.to_be_bytes());
            push_len_str(&mut out, era_id);
        }
        SfuEvent::ParticipantsChanged { count } => {
            out.push(2);
            out.extend_from_slice(&count.to_be_bytes());
        }
        SfuEvent::SpeakerChanged { demux_id } => {
            out.push(3);
            out.extend_from_slice(&demux_id.to_be_bytes());
        }
        SfuEvent::PeerMediaKey { demux_id, ratchet_counter } => {
            out.push(4);
            out.extend_from_slice(&demux_id.to_be_bytes());
            out.push(*ratchet_counter);
        }
        SfuEvent::Left { reason } => {
            out.push(5);
            push_len_str(&mut out, reason);
        }
        SfuEvent::Error { message } => {
            out.push(6);
            push_len_str(&mut out, message);
        }
    }
    out
}

fn push_len_str(out: &mut Vec<u8>, s: &str) {
    let b = s.as_bytes();
    let len = u16::try_from(b.len()).unwrap_or(u16::MAX);
    let slice = b.get(..usize::from(len)).unwrap_or(b);
    out.extend_from_slice(&(slice.len() as u16).to_be_bytes());
    out.extend_from_slice(slice);
}

/// Build an RFC 8445 ICE STUN Binding Request with `USERNAME`, `PRIORITY`, `USE-CANDIDATE`,
/// `MESSAGE-INTEGRITY` (HMAC-SHA1 keyed by `remote_pwd`), and `FINGERPRINT` (CRC-32).
#[must_use]
pub fn build_ice_binding_request(
    tx_id: &[u8; 12],
    remote_ufrag: &str,
    local_ufrag: &str,
    remote_pwd: &str,
) -> Vec<u8> {
    let mut attrs = Vec::with_capacity(64);
    let username = format!("{remote_ufrag}:{local_ufrag}");
    push_stun_attr(&mut attrs, 0x0006, username.as_bytes());
    push_stun_attr(&mut attrs, 0x0024, &0x6E00_1EFFu32.to_be_bytes());
    push_stun_attr(&mut attrs, 0x0025, &[]);
    finalize_stun_with_integrity(STUN_BINDING_REQUEST, tx_id, &attrs, remote_pwd.as_bytes())
}

/// Build an RFC 8445 ICE STUN Binding Success Response with `XOR-MAPPED-ADDRESS`,
/// `MESSAGE-INTEGRITY`, and `FINGERPRINT`.
#[must_use]
pub fn build_ice_binding_success(tx_id: &[u8; 12], peer: SocketAddr, local_pwd: &str) -> Vec<u8> {
    let mut attrs = Vec::with_capacity(48);
    if let IpAddr::V4(v4) = peer.ip() {
        let mut val = [0u8; 8];
        val[1] = 0x01;
        let xport = peer.port() ^ ((STUN_MAGIC_COOKIE >> 16) as u16);
        val[2..4].copy_from_slice(&xport.to_be_bytes());
        let mut oct = v4.octets();
        for (o, c) in oct.iter_mut().zip(STUN_MAGIC_COOKIE.to_be_bytes()) {
            *o ^= c;
        }
        val[4..8].copy_from_slice(&oct);
        push_stun_attr(&mut attrs, 0x0020, &val);
    }
    finalize_stun_with_integrity(STUN_BINDING_SUCCESS, tx_id, &attrs, local_pwd.as_bytes())
}

fn finalize_stun_with_integrity(
    msg_type: u16,
    tx_id: &[u8; 12],
    attrs: &[u8],
    key: &[u8],
) -> Vec<u8> {
    let len_with_mi = (attrs.len() + 24) as u16;
    let mut pkt = Vec::with_capacity(20 + attrs.len() + 32);
    pkt.extend_from_slice(&msg_type.to_be_bytes());
    pkt.extend_from_slice(&len_with_mi.to_be_bytes());
    pkt.extend_from_slice(&STUN_MAGIC_COOKIE.to_be_bytes());
    pkt.extend_from_slice(tx_id);
    pkt.extend_from_slice(attrs);
    let mut mac_bytes = [0u8; 20];
    if let Ok(mut mac) = HmacSha1::new_from_slice(key) {
        mac.update(&pkt);
        mac_bytes.copy_from_slice(&mac.finalize().into_bytes());
    }
    push_stun_attr(&mut pkt, 0x0008, &mac_bytes);
    let final_len = (pkt.len() - 20 + 8) as u16;
    if let Some(len_slot) = pkt.get_mut(2..4) {
        len_slot.copy_from_slice(&final_len.to_be_bytes());
    }
    let fp = crc32_ieee(&pkt) ^ 0x5354_554E;
    push_stun_attr(&mut pkt, 0x8028, &fp.to_be_bytes());
    pkt
}

fn push_stun_attr(buf: &mut Vec<u8>, ty: u16, val: &[u8]) {
    buf.extend_from_slice(&ty.to_be_bytes());
    let len = u16::try_from(val.len()).unwrap_or(u16::MAX);
    let slice = val.get(..usize::from(len)).unwrap_or(val);
    buf.extend_from_slice(&(slice.len() as u16).to_be_bytes());
    buf.extend_from_slice(slice);
    let pad = (4 - (slice.len() % 4)) % 4;
    buf.resize(buf.len() + pad, 0);
}

/// True when `pkt` is a STUN Binding Success Response matching `expected_tx`.
#[must_use]
pub fn is_stun_binding_success(pkt: &[u8], expected_tx: &[u8; 12]) -> bool {
    pkt.get(0..2) == Some(STUN_BINDING_SUCCESS.to_be_bytes().as_slice())
        && pkt.get(4..8) == Some(STUN_MAGIC_COOKIE.to_be_bytes().as_slice())
        && pkt.get(8..20) == Some(expected_tx.as_slice())
}

/// Extract the 12-byte transaction ID from an inbound STUN Binding Request, if valid.
#[must_use]
pub fn parse_stun_binding_request_tx(pkt: &[u8]) -> Option<[u8; 12]> {
    if pkt.get(0..2) != Some(STUN_BINDING_REQUEST.to_be_bytes().as_slice())
        || pkt.get(4..8) != Some(STUN_MAGIC_COOKIE.to_be_bytes().as_slice())
    {
        return None;
    }
    pkt.get(8..20)?.try_into().ok()
}

fn crc32_ieee(data: &[u8]) -> u32 {
    let mut crc = 0xFFFF_FFFFu32;
    for &b in data {
        crc ^= u32::from(b);
        for _ in 0..8 {
            crc = if (crc & 1) != 0 { (crc >> 1) ^ 0xEDB8_8320 } else { crc >> 1 };
        }
    }
    !crc
}

pub(crate) fn random_tx_id() -> [u8; 12] {
    let mut out = [0u8; 12];
    rand::rng().fill(&mut out);
    out
}

pub(crate) fn random_ice_token(len: usize) -> String {
    const ALPHABET: &[u8] = b"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    let mut rng = rand::rng();
    (0..len)
        .map(|_| ALPHABET.get(rng.random_range(0..ALPHABET.len())).copied().unwrap_or(b'a') as char)
        .collect()
}
