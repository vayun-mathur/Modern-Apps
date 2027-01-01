#![forbid(unsafe_code)]
//! RFC 5389 / RFC 5766 / RFC 8656 TURN wire framing, long-term MD5+HMAC-SHA1 credentials,
//! `ChannelData` (`0x4000..=0x7FFF`), RFC 4571 framing, and TCP/TLS stream deframing.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};

use hmac::{Hmac, KeyInit, Mac};
use md5::{Digest as Md5Digest, Md5};
use rand::RngExt;
use sha1::Sha1;

type HmacSha1 = Hmac<Sha1>;

pub(crate) const STUN_MAGIC_COOKIE: u32 = 0x2112_A442;
pub(crate) const STUN_HEADER_LEN: usize = 20;

pub(crate) const MSG_ALLOCATE_REQ: u16 = 0x0003;
pub(crate) const MSG_ALLOCATE_OK: u16 = 0x0103;
pub(crate) const MSG_ALLOCATE_ERR: u16 = 0x0113;
pub(crate) const MSG_REFRESH_REQ: u16 = 0x0004;
pub(crate) const MSG_REFRESH_OK: u16 = 0x0104;
pub(crate) const MSG_SEND_IND: u16 = 0x0016;
pub(crate) const MSG_DATA_IND: u16 = 0x0017;
pub(crate) const MSG_CREATE_PERM_REQ: u16 = 0x0008;
pub(crate) const MSG_CREATE_PERM_OK: u16 = 0x0108;
pub(crate) const MSG_CHANNEL_BIND_REQ: u16 = 0x0009;
pub(crate) const MSG_CHANNEL_BIND_OK: u16 = 0x0109;

const ATTR_USERNAME: u16 = 0x0006;
const ATTR_MESSAGE_INTEGRITY: u16 = 0x0008;
const ATTR_ERROR_CODE: u16 = 0x0009;
const ATTR_CHANNEL_NUMBER: u16 = 0x000C;
const ATTR_LIFETIME: u16 = 0x000D;
const ATTR_XOR_PEER_ADDRESS: u16 = 0x0012;
const ATTR_DATA: u16 = 0x0013;
const ATTR_REALM: u16 = 0x0014;
const ATTR_NONCE: u16 = 0x0015;
const ATTR_XOR_RELAYED_ADDRESS: u16 = 0x0016;
const ATTR_REQUESTED_TRANSPORT: u16 = 0x0019;
const ATTR_XOR_MAPPED_ADDRESS: u16 = 0x0020;

const PROTO_UDP: u8 = 17;
pub(crate) const CHANNEL_MIN: u16 = 0x4000;
pub(crate) const CHANNEL_MAX: u16 = 0x7FFF;
pub(crate) const DEFAULT_LIFETIME_SECS: u32 = 600;

/// Transport protocol parsed from a TURN/TURNS URI.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TurnTransport {
    /// TURN over UDP (`turn:host:port` or `?transport=udp`).
    Udp,
    /// TURN over TCP (`turn:host:port?transport=tcp`).
    Tcp,
    /// TURNS over TLS (`turns:host:port`).
    Tls,
}

/// Configuration for one TURN/TURNS relay server.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TurnServerConfig {
    /// Server URI (e.g. `turn:1.2.3.4:3478?transport=udp` or `turn:127.0.0.1:12345?transport=tcp`).
    pub url: String,
    /// Long-term TURN username.
    pub username: String,
    /// Long-term TURN password / credential.
    pub password: String,
}

/// Long-term credential context negotiated from a TURN 401/438 challenge.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TurnAuthContext {
    /// Long-term TURN username.
    pub username: String,
    /// Long-term TURN password.
    pub password: String,
    /// Server-provided `REALM`.
    pub realm: String,
    /// Server-provided `NONCE`.
    pub nonce: String,
}

impl TurnAuthContext {
    /// Compute RFC 5389 §15.4 long-term credential key `MD5(username ":" realm ":" password)`.
    #[must_use]
    pub fn long_term_key(&self) -> [u8; 16] {
        let mut hasher = Md5::new();
        hasher.update(self.username.as_bytes());
        hasher.update(b":");
        hasher.update(self.realm.as_bytes());
        hasher.update(b":");
        hasher.update(self.password.as_bytes());
        hasher.finalize().into()
    }
}

/// Parsed inbound TURN/STUN message.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TurnMessage {
    /// Successful `Allocate` response carrying the server-allocated relay address.
    AllocateSuccess {
        /// Matching 12-byte STUN transaction ID.
        tx_id: [u8; 12],
        /// Allocated relayed transport address (`XOR-RELAYED-ADDRESS`).
        relayed_addr: SocketAddr,
        /// Optional server-reflexive address (`XOR-MAPPED-ADDRESS`).
        mapped_addr: Option<SocketAddr>,
        /// Allocation lifetime in seconds.
        lifetime_secs: u32,
    },
    /// Successful `Refresh` response.
    RefreshSuccess {
        /// Matching 12-byte STUN transaction ID.
        tx_id: [u8; 12],
        /// Updated allocation lifetime in seconds.
        lifetime_secs: u32,
    },
    /// Successful `CreatePermission` response.
    CreatePermissionSuccess {
        /// Matching 12-byte STUN transaction ID.
        tx_id: [u8; 12],
    },
    /// Successful `ChannelBind` response.
    ChannelBindSuccess {
        /// Matching 12-byte STUN transaction ID.
        tx_id: [u8; 12],
    },
    /// Error response (commonly 401 Unauthorized or 438 Stale Nonce).
    ErrorResponse {
        /// Matching 12-byte STUN transaction ID.
        tx_id: [u8; 12],
        /// STUN error message type (`0x0113`, `0x0114`, etc.).
        msg_type: u16,
        /// Numeric STUN error code (e.g. `401`, `438`).
        code: u16,
        /// Optional server `REALM`.
        realm: Option<String>,
        /// Optional server `NONCE`.
        nonce: Option<String>,
    },
    /// Relayed peer datagram delivered in a `Data` indication (`0x0017`).
    DataIndication {
        /// Originating remote peer address (`XOR-PEER-ADDRESS`).
        peer: SocketAddr,
        /// Raw peer datagram payload (`DATA`).
        data: Vec<u8>,
    },
}

/// Parse a `turn:` or `turns:` URI into `(transport, "host:port")`.
#[must_use]
pub fn parse_turn_url(url: &str) -> Option<(TurnTransport, String)> {
    let trimmed = url.trim();
    let (default_transport, default_port, rest) = if let Some(r) = trimmed.strip_prefix("turns:") {
        (TurnTransport::Tls, 5349u16, r)
    } else {
        (TurnTransport::Udp, 3478u16, trimmed.strip_prefix("turn:")?)
    };
    let rest = rest.trim_start_matches("//");
    let mut parts = rest.splitn(2, '?');
    let authority = parts.next()?.trim();
    if authority.is_empty() {
        return None;
    }
    let query = parts.next().unwrap_or("");
    let mut transport = default_transport;
    for pair in query.split('&') {
        let mut kv = pair.splitn(2, '=');
        if kv.next().is_some_and(|k| k.eq_ignore_ascii_case("transport")) {
            if let Some(v) = kv.next() {
                if v.eq_ignore_ascii_case("tcp") && default_transport != TurnTransport::Tls {
                    transport = TurnTransport::Tcp;
                } else if v.eq_ignore_ascii_case("udp") && default_transport != TurnTransport::Tls {
                    transport = TurnTransport::Udp;
                }
            }
        }
    }
    let host_port = if authority.starts_with('[') {
        if authority.contains("]:") {
            authority.to_owned()
        } else {
            format!("{authority}:{default_port}")
        }
    } else if authority.contains(':') {
        authority.to_owned()
    } else {
        format!("{authority}:{default_port}")
    };
    Some((transport, host_port))
}

/// Build an RFC 5766 `Allocate` request (optionally signed with long-term credentials).
#[must_use]
pub fn build_allocate_request(tx_id: &[u8; 12], auth: Option<&TurnAuthContext>) -> Vec<u8> {
    let mut attrs = Vec::with_capacity(96);
    push_attr(&mut attrs, ATTR_REQUESTED_TRANSPORT, &[PROTO_UDP, 0, 0, 0]);
    push_attr(&mut attrs, ATTR_LIFETIME, &DEFAULT_LIFETIME_SECS.to_be_bytes());
    finish_stun_message(MSG_ALLOCATE_REQ, tx_id, attrs, auth)
}

/// Build an RFC 5766 `Refresh` request (`lifetime_secs = 0` deallocates).
#[must_use]
pub fn build_refresh_request(
    tx_id: &[u8; 12],
    lifetime_secs: u32,
    auth: Option<&TurnAuthContext>,
) -> Vec<u8> {
    let mut attrs = Vec::with_capacity(64);
    push_attr(&mut attrs, ATTR_LIFETIME, &lifetime_secs.to_be_bytes());
    finish_stun_message(MSG_REFRESH_REQ, tx_id, attrs, auth)
}

/// Build an RFC 5766 `CreatePermission` request for `peer`.
#[must_use]
pub fn build_create_permission_request(
    tx_id: &[u8; 12],
    peer: SocketAddr,
    auth: Option<&TurnAuthContext>,
) -> Vec<u8> {
    let mut attrs = Vec::with_capacity(64);
    push_xor_address_attr(&mut attrs, ATTR_XOR_PEER_ADDRESS, peer, tx_id);
    finish_stun_message(MSG_CREATE_PERM_REQ, tx_id, attrs, auth)
}

/// Build an RFC 5766 `ChannelBind` request binding `channel` (`0x4000..=0x7FFF`) to `peer`.
#[must_use]
pub fn build_channel_bind_request(
    tx_id: &[u8; 12],
    channel: u16,
    peer: SocketAddr,
    auth: Option<&TurnAuthContext>,
) -> Vec<u8> {
    let mut attrs = Vec::with_capacity(72);
    let ch = channel.to_be_bytes();
    push_attr(&mut attrs, ATTR_CHANNEL_NUMBER, &[ch[0], ch[1], 0, 0]);
    push_xor_address_attr(&mut attrs, ATTR_XOR_PEER_ADDRESS, peer, tx_id);
    finish_stun_message(MSG_CHANNEL_BIND_REQ, tx_id, attrs, auth)
}

/// Build an RFC 5766 `Send` indication carrying `data` for `peer`.
#[must_use]
pub fn build_send_indication(peer: SocketAddr, data: &[u8]) -> Vec<u8> {
    let mut tx_id = [0u8; 12];
    rand::rng().fill(&mut tx_id);
    let mut attrs = Vec::with_capacity(32 + data.len());
    push_xor_address_attr(&mut attrs, ATTR_XOR_PEER_ADDRESS, peer, &tx_id);
    push_attr(&mut attrs, ATTR_DATA, data);
    finish_stun_message(MSG_SEND_IND, &tx_id, attrs, None)
}

/// Encode an RFC 5766 `ChannelData` message (`0x4000..=0x7FFF`), padded to 4 bytes on TCP/TLS.
#[must_use]
pub fn encode_channel_data(channel: u16, data: &[u8], pad_for_stream: bool) -> Vec<u8> {
    let len_u16 = u16::try_from(data.len()).unwrap_or(u16::MAX);
    let payload = data.get(..usize::from(len_u16)).unwrap_or(data);
    let pad = if pad_for_stream { (4 - (payload.len() % 4)) % 4 } else { 0 };
    let mut out = Vec::with_capacity(4 + payload.len() + pad);
    out.extend_from_slice(&channel.to_be_bytes());
    out.extend_from_slice(&len_u16.to_be_bytes());
    out.extend_from_slice(payload);
    out.resize(out.len() + pad, 0);
    out
}

/// Decode an RFC 5766 `ChannelData` message into `(channel_number, payload)`.
#[must_use]
pub fn decode_channel_data(packet: &[u8]) -> Option<(u16, &[u8])> {
    let header = packet.get(..4)?;
    let channel = u16::from_be_bytes([*header.first()?, *header.get(1)?]);
    if !(CHANNEL_MIN..=CHANNEL_MAX).contains(&channel) {
        return None;
    }
    let len = usize::from(u16::from_be_bytes([*header.get(2)?, *header.get(3)?]));
    let payload = packet.get(4..4usize.checked_add(len)?)?;
    Some((channel, payload))
}

/// Encode an RFC 4571 2-byte big-endian length-prefixed frame (for stream bridges).
#[must_use]
pub fn encode_rfc4571_frame(payload: &[u8]) -> Option<Vec<u8>> {
    let len = u16::try_from(payload.len()).ok()?;
    let mut out = Vec::with_capacity(2 + payload.len());
    out.extend_from_slice(&len.to_be_bytes());
    out.extend_from_slice(payload);
    Some(out)
}

/// Parse an RFC 5389/5766 STUN/TURN message safely without panicking on malformed input.
#[must_use]
pub fn parse_turn_message(packet: &[u8]) -> Option<TurnMessage> {
    if packet.len() < STUN_HEADER_LEN {
        return None;
    }
    let msg_type = u16::from_be_bytes([*packet.first()?, *packet.get(1)?]);
    let msg_len = usize::from(u16::from_be_bytes([*packet.get(2)?, *packet.get(3)?]));
    let cookie =
        u32::from_be_bytes([*packet.get(4)?, *packet.get(5)?, *packet.get(6)?, *packet.get(7)?]);
    if cookie != STUN_MAGIC_COOKIE {
        return None;
    }
    let tx_id: [u8; 12] = packet.get(8..20)?.try_into().ok()?;
    let attrs_end = STUN_HEADER_LEN.checked_add(msg_len)?.min(packet.len());

    let mut relayed_addr = None;
    let mut mapped_addr = None;
    let mut peer_addr = None;
    let mut data_bytes = None;
    let mut lifetime_secs = DEFAULT_LIFETIME_SECS;
    let mut error_code = None;
    let mut realm = None;
    let mut nonce = None;

    let mut offset = STUN_HEADER_LEN;
    while offset + 4 <= attrs_end {
        let attr_type = u16::from_be_bytes([*packet.get(offset)?, *packet.get(offset + 1)?]);
        let attr_len =
            usize::from(u16::from_be_bytes([*packet.get(offset + 2)?, *packet.get(offset + 3)?]));
        let val_start = offset + 4;
        let val_end = val_start.checked_add(attr_len)?;
        if val_end > attrs_end {
            break;
        }
        let val = packet.get(val_start..val_end)?;
        match attr_type {
            ATTR_XOR_RELAYED_ADDRESS => relayed_addr = decode_xor_address(val, &tx_id),
            ATTR_XOR_MAPPED_ADDRESS => mapped_addr = decode_xor_address(val, &tx_id),
            ATTR_XOR_PEER_ADDRESS => peer_addr = decode_xor_address(val, &tx_id),
            ATTR_DATA => data_bytes = Some(val.to_vec()),
            ATTR_LIFETIME if val.len() >= 4 => {
                let b: [u8; 4] = val.get(..4)?.try_into().ok()?;
                lifetime_secs = u32::from_be_bytes(b);
            }
            ATTR_ERROR_CODE if val.len() >= 4 => {
                error_code = Some(u16::from(*val.get(2)? & 0x07) * 100 + u16::from(*val.get(3)?));
            }
            ATTR_REALM => realm = std::str::from_utf8(val).ok().map(ToOwned::to_owned),
            ATTR_NONCE => nonce = std::str::from_utf8(val).ok().map(ToOwned::to_owned),
            _ => {}
        }
        let padded = (attr_len + 3) & !3;
        offset = val_start.checked_add(padded)?;
    }

    match msg_type {
        MSG_ALLOCATE_OK => Some(TurnMessage::AllocateSuccess {
            tx_id,
            relayed_addr: relayed_addr?,
            mapped_addr,
            lifetime_secs,
        }),
        MSG_REFRESH_OK => Some(TurnMessage::RefreshSuccess { tx_id, lifetime_secs }),
        MSG_CREATE_PERM_OK => Some(TurnMessage::CreatePermissionSuccess { tx_id }),
        MSG_CHANNEL_BIND_OK => Some(TurnMessage::ChannelBindSuccess { tx_id }),
        MSG_DATA_IND => Some(TurnMessage::DataIndication { peer: peer_addr?, data: data_bytes? }),
        t if (t & 0x0110) == 0x0110 => Some(TurnMessage::ErrorResponse {
            tx_id,
            msg_type: t,
            code: error_code.unwrap_or(500),
            realm,
            nonce,
        }),
        _ => None,
    }
}

/// Incremental RFC 5766 §11.5 TCP/TLS TURN stream deframer (STUN + 4-byte-padded `ChannelData`).
#[derive(Debug, Default)]
pub struct TurnStreamFramer {
    buf: Vec<u8>,
}

impl TurnStreamFramer {
    /// Append newly received bytes from a TCP or OS-TLS socket.
    pub fn push(&mut self, bytes: &[u8]) {
        if self.buf.len().saturating_add(bytes.len()) <= 256 * 1024 {
            self.buf.extend_from_slice(bytes);
        } else {
            self.buf.clear();
        }
    }

    /// Pop the next complete STUN or `ChannelData` frame, or `None` if more bytes are needed.
    pub fn next_frame(&mut self) -> Option<Vec<u8>> {
        let top2 = *self.buf.first()? & 0xC0;
        let frame_len = match top2 {
            0x00 if self.buf.len() >= STUN_HEADER_LEN => {
                let body = usize::from(u16::from_be_bytes([*self.buf.get(2)?, *self.buf.get(3)?]));
                STUN_HEADER_LEN.checked_add(body)?
            }
            0x40 if self.buf.len() >= 4 => {
                let body = usize::from(u16::from_be_bytes([*self.buf.get(2)?, *self.buf.get(3)?]));
                4usize.checked_add((body + 3) & !3)?
            }
            0x00 | 0x40 => return None,
            _ => {
                let _ = self.buf.remove(0);
                return None;
            }
        };
        if self.buf.len() < frame_len {
            return None;
        }
        Some(self.buf.drain(..frame_len).collect())
    }
}

fn push_attr(attrs: &mut Vec<u8>, attr_type: u16, value: &[u8]) {
    let len_u16 = u16::try_from(value.len()).unwrap_or(u16::MAX);
    let slice = value.get(..usize::from(len_u16)).unwrap_or(value);
    attrs.extend_from_slice(&attr_type.to_be_bytes());
    attrs.extend_from_slice(&len_u16.to_be_bytes());
    attrs.extend_from_slice(slice);
    let pad = (4 - (slice.len() % 4)) % 4;
    attrs.resize(attrs.len() + pad, 0);
}

fn xor_ipv6_octets(octets: &mut [u8; 16], tx_id: &[u8; 12]) {
    let mut mask = [0u8; 16];
    mask[0..4].copy_from_slice(&STUN_MAGIC_COOKIE.to_be_bytes());
    mask[4..16].copy_from_slice(tx_id);
    for (o, m) in octets.iter_mut().zip(mask) {
        *o ^= m;
    }
}

fn push_xor_address_attr(attrs: &mut Vec<u8>, attr_type: u16, addr: SocketAddr, tx_id: &[u8; 12]) {
    let xport = addr.port() ^ ((STUN_MAGIC_COOKIE >> 16) as u16);
    let mut val = Vec::with_capacity(20);
    val.push(0);
    match addr.ip() {
        IpAddr::V4(v4) => {
            val.push(0x01);
            val.extend_from_slice(&xport.to_be_bytes());
            let mut octets = v4.octets();
            for (o, c) in octets.iter_mut().zip(STUN_MAGIC_COOKIE.to_be_bytes()) {
                *o ^= c;
            }
            val.extend_from_slice(&octets);
        }
        IpAddr::V6(v6) => {
            val.push(0x02);
            val.extend_from_slice(&xport.to_be_bytes());
            let mut octets = v6.octets();
            xor_ipv6_octets(&mut octets, tx_id);
            val.extend_from_slice(&octets);
        }
    }
    push_attr(attrs, attr_type, &val);
}

fn decode_xor_address(val: &[u8], tx_id: &[u8; 12]) -> Option<SocketAddr> {
    let family = *val.get(1)?;
    let port =
        u16::from_be_bytes([*val.get(2)?, *val.get(3)?]) ^ ((STUN_MAGIC_COOKIE >> 16) as u16);
    match family {
        0x01 => {
            let mut octets: [u8; 4] = val.get(4..8)?.try_into().ok()?;
            for (o, c) in octets.iter_mut().zip(STUN_MAGIC_COOKIE.to_be_bytes()) {
                *o ^= c;
            }
            Some(SocketAddr::new(IpAddr::V4(Ipv4Addr::from(octets)), port))
        }
        0x02 => {
            let mut octets: [u8; 16] = val.get(4..20)?.try_into().ok()?;
            xor_ipv6_octets(&mut octets, tx_id);
            Some(SocketAddr::new(IpAddr::V6(Ipv6Addr::from(octets)), port))
        }
        _ => None,
    }
}

fn finish_stun_message(
    msg_type: u16,
    tx_id: &[u8; 12],
    mut attrs: Vec<u8>,
    auth: Option<&TurnAuthContext>,
) -> Vec<u8> {
    if let Some(ctx) = auth {
        push_attr(&mut attrs, ATTR_USERNAME, ctx.username.as_bytes());
        push_attr(&mut attrs, ATTR_REALM, ctx.realm.as_bytes());
        push_attr(&mut attrs, ATTR_NONCE, ctx.nonce.as_bytes());
    }
    let extra = if auth.is_some() { 24usize } else { 0 };
    let len_u16 = u16::try_from(attrs.len().saturating_add(extra)).unwrap_or(u16::MAX);
    let mut msg = Vec::with_capacity(STUN_HEADER_LEN + attrs.len() + extra);
    msg.extend_from_slice(&msg_type.to_be_bytes());
    msg.extend_from_slice(&len_u16.to_be_bytes());
    msg.extend_from_slice(&STUN_MAGIC_COOKIE.to_be_bytes());
    msg.extend_from_slice(tx_id);
    msg.extend_from_slice(&attrs);
    if let Some(ctx) = auth {
        let key = ctx.long_term_key();
        let digest: [u8; 20] = HmacSha1::new_from_slice(&key).map_or([0u8; 20], |mut mac| {
            mac.update(&msg);
            mac.finalize().into_bytes().into()
        });
        push_attr(&mut msg, ATTR_MESSAGE_INTEGRITY, &digest);
    }
    msg
}
