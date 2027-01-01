#![forbid(unsafe_code)]
//! Pure-Rust RFC 5389 STUN Binding client for ICE server-reflexive candidate gathering.

use std::io::ErrorKind;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, ToSocketAddrs, UdpSocket};
use std::time::{Duration, Instant};

use rand::RngExt;

const STUN_BINDING_REQUEST: u16 = 0x0001;
const STUN_BINDING_SUCCESS: u16 = 0x0101;
const STUN_MAGIC_COOKIE: u32 = 0x2112_A442;
const STUN_HEADER_LEN: usize = 20;
const ATTR_MAPPED_ADDRESS: u16 = 0x0001;
const ATTR_XOR_MAPPED_ADDRESS: u16 = 0x0020;

/// Parse a STUN server URL (`stun:host:port`, `stun:host`, `host:port`) into `host:port`.
#[must_use]
pub fn parse_stun_server_host_port(url: &str) -> Option<String> {
    let trimmed = url.trim();
    if trimmed.is_empty() {
        return None;
    }
    let without_scheme = trimmed
        .strip_prefix("stun:")
        .or_else(|| trimmed.strip_prefix("stuns:"))
        .unwrap_or(trimmed)
        .trim_start_matches("//");
    // Strip optional query params like `?transport=udp`.
    let authority = without_scheme.split('?').next().unwrap_or("").trim();
    if authority.is_empty() {
        return None;
    }
    // IPv6 literal `[::1]:3478` or `[::1]`
    if authority.starts_with('[') {
        if authority.contains("]:") {
            return Some(authority.to_owned());
        }
        return Some(format!("{authority}:3478"));
    }
    if authority.contains(':') {
        Some(authority.to_owned())
    } else {
        Some(format!("{authority}:3478"))
    }
}

/// Build a 20-byte RFC 5389 STUN Binding Request with the given 12-byte transaction ID.
#[must_use]
pub fn build_binding_request(tx_id: &[u8; 12]) -> [u8; STUN_HEADER_LEN] {
    let mut buf = [0u8; STUN_HEADER_LEN];
    buf[0..2].copy_from_slice(&STUN_BINDING_REQUEST.to_be_bytes());
    buf[2..4].copy_from_slice(&0u16.to_be_bytes());
    buf[4..8].copy_from_slice(&STUN_MAGIC_COOKIE.to_be_bytes());
    buf[8..20].copy_from_slice(tx_id);
    buf
}

/// Parse an RFC 5389 STUN Binding Success Response, verifying the magic cookie and
/// `expected_tx_id`, and extracting `XOR-MAPPED-ADDRESS` (or `MAPPED-ADDRESS` fallback).
#[must_use]
pub fn parse_binding_response(packet: &[u8], expected_tx_id: &[u8; 12]) -> Option<SocketAddr> {
    if packet.len() < STUN_HEADER_LEN {
        return None;
    }
    let msg_type = u16::from_be_bytes([*packet.first()?, *packet.get(1)?]);
    if msg_type != STUN_BINDING_SUCCESS {
        return None;
    }
    let msg_len = usize::from(u16::from_be_bytes([*packet.get(2)?, *packet.get(3)?]));
    let cookie =
        u32::from_be_bytes([*packet.get(4)?, *packet.get(5)?, *packet.get(6)?, *packet.get(7)?]);
    if cookie != STUN_MAGIC_COOKIE {
        return None;
    }
    if packet.get(8..20)? != expected_tx_id.as_slice() {
        return None;
    }
    let attrs_end = STUN_HEADER_LEN.checked_add(msg_len)?.min(packet.len());
    let mut offset = STUN_HEADER_LEN;
    let mut fallback_mapped: Option<SocketAddr> = None;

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
            ATTR_XOR_MAPPED_ADDRESS => {
                if let Some(addr) = decode_address_attr(val, true, expected_tx_id) {
                    return Some(addr);
                }
            }
            ATTR_MAPPED_ADDRESS if fallback_mapped.is_none() => {
                fallback_mapped = decode_address_attr(val, false, expected_tx_id);
            }
            _ => {}
        }
        // Attributes are padded to 4-byte boundaries (RFC 5389 §15).
        let padded = (attr_len + 3) & !3;
        offset = val_start.checked_add(padded)?;
    }

    fallback_mapped
}

fn decode_address_attr(val: &[u8], xor: bool, tx_id: &[u8; 12]) -> Option<SocketAddr> {
    let family = *val.get(1)?;
    let raw_port = u16::from_be_bytes([*val.get(2)?, *val.get(3)?]);
    let port = if xor { raw_port ^ ((STUN_MAGIC_COOKIE >> 16) as u16) } else { raw_port };
    match family {
        0x01 => {
            let b = val.get(4..8)?;
            let mut octets = [0u8; 4];
            octets.copy_from_slice(b);
            if xor {
                let cookie_bytes = STUN_MAGIC_COOKIE.to_be_bytes();
                for (o, c) in octets.iter_mut().zip(cookie_bytes) {
                    *o ^= c;
                }
            }
            Some(SocketAddr::new(IpAddr::V4(Ipv4Addr::from(octets)), port))
        }
        0x02 => {
            let b = val.get(4..20)?;
            let mut octets = [0u8; 16];
            octets.copy_from_slice(b);
            if xor {
                let mut mask = [0u8; 16];
                mask[0..4].copy_from_slice(&STUN_MAGIC_COOKIE.to_be_bytes());
                mask[4..16].copy_from_slice(tx_id);
                for (o, m) in octets.iter_mut().zip(mask) {
                    *o ^= m;
                }
            }
            Some(SocketAddr::new(IpAddr::V6(Ipv6Addr::from(octets)), port))
        }
        _ => None,
    }
}

/// Gather a server-reflexive (STUN) address using the already-bound media `socket`
/// within `total_budget`. Returns `None` cleanly if offline or all servers time out.
#[must_use]
pub fn gather_srflx(
    socket: &UdpSocket,
    stun_urls: &[String],
    total_budget: Duration,
) -> Option<SocketAddr> {
    if stun_urls.is_empty() {
        return None;
    }
    let is_v6 = socket.local_addr().is_ok_and(|a| a.is_ipv6());
    let mut servers = Vec::new();
    for url in stun_urls {
        let Some(host_port) = parse_stun_server_host_port(url) else {
            continue;
        };
        if let Ok(iter) = host_port.to_socket_addrs() {
            for addr in iter {
                if addr.is_ipv6() == is_v6 {
                    servers.push(addr);
                    break;
                }
            }
        }
    }
    if servers.is_empty() {
        return None;
    }

    let mut tx_id = [0u8; 12];
    rand::rng().fill(&mut tx_id);
    let request = build_binding_request(&tx_id);

    let prev_timeout = socket.read_timeout().ok().flatten();
    let deadline = Instant::now() + total_budget;
    let mut recv_buf = [0u8; 512];
    let mut result = None;

    for attempt in 0..3 {
        let now = Instant::now();
        if now >= deadline {
            break;
        }
        for &server in &servers {
            let _ = socket.send_to(&request, server);
        }
        let slice = Duration::from_millis(250 + attempt * 100);
        let wait_until = (now + slice).min(deadline);
        loop {
            let remaining = wait_until.saturating_duration_since(Instant::now());
            if remaining.is_zero() {
                break;
            }
            let _ = socket.set_read_timeout(Some(remaining.max(Duration::from_millis(5))));
            match socket.recv_from(&mut recv_buf) {
                Ok((n, _from)) => {
                    if let Some(pkt) = recv_buf.get(..n) {
                        if let Some(mapped) = parse_binding_response(pkt, &tx_id) {
                            result = Some(mapped);
                            break;
                        }
                    }
                }
                Err(e) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {
                    break;
                }
                Err(_) => break,
            }
        }
        if result.is_some() {
            break;
        }
    }

    let _ = socket.set_read_timeout(prev_timeout);
    result
}

/// Discover the preferred local non-loopback IPv4 address using a route-table UDP connect
/// (sends zero packets). Falls back to `127.0.0.1` when offline.
#[must_use]
pub fn discover_local_ipv4() -> Ipv4Addr {
    for probe in ["8.8.8.8:80", "1.1.1.1:80"] {
        if let Ok(sock) = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0)) {
            if sock.connect(probe).is_ok() {
                if let Ok(SocketAddr::V4(v4)) = sock.local_addr() {
                    if !v4.ip().is_unspecified() {
                        return *v4.ip();
                    }
                }
            }
        }
    }
    Ipv4Addr::LOCALHOST
}
