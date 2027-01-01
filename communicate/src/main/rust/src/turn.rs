#![forbid(unsafe_code)]
//! Pure-Rust RFC 5766 / RFC 8656 TURN relay client (UDP + TCP + OS-TLS bridged TURNS).
//!
//! Supports `Allocate` (with RFC 5389 401 `REALM`/`NONCE` long-term MD5+HMAC-SHA1 auth),
//! periodic `Refresh`, `CreatePermission`, `ChannelBind` (`0x4000..=0x7FFF` 4-byte `ChannelData`),
//! and `Send`/`Data` indications fallback. Zero Rust TLS crates: `turns:` relays connect over
//! Android's OS `SSLSocket` with SNI verification bridged via local loopback TCP.

use std::collections::HashMap;
use std::io::{ErrorKind, Read, Write};
use std::net::{SocketAddr, TcpStream, ToSocketAddrs, UdpSocket};
use std::time::{Duration, Instant};

use rand::RngExt;

pub use crate::turn_wire::{
    build_allocate_request, build_channel_bind_request, build_create_permission_request,
    build_refresh_request, build_send_indication, decode_channel_data, encode_channel_data,
    encode_rfc4571_frame, parse_turn_message, parse_turn_url, TurnAuthContext, TurnMessage,
    TurnServerConfig, TurnStreamFramer, TurnTransport,
};
use crate::turn_wire::{CHANNEL_MAX, CHANNEL_MIN, DEFAULT_LIFETIME_SECS, MSG_ALLOCATE_ERR};

const PERMISSION_REFRESH_SECS: u64 = 240;

/// Relayed peer datagram unwrapped by [`TurnClient`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TurnPeerPacket {
    /// Remote peer address that sent this datagram to our relay.
    pub peer: SocketAddr,
    /// Raw RTP/DTLS/STUN datagram bytes from `peer`.
    pub data: Vec<u8>,
}

enum TurnLink {
    Udp { server_addr: SocketAddr },
    Tcp { stream: TcpStream, framer: TurnStreamFramer },
}

struct PeerBinding {
    channel: u16,
    confirmed: bool,
    last_bound: Instant,
}

/// Active TURN relay allocation managing permissions, `ChannelBind`, and periodic `Refresh`.
pub struct TurnClient {
    link: TurnLink,
    relayed_addr: SocketAddr,
    auth: Option<TurnAuthContext>,
    lifetime_secs: u32,
    last_refresh: Instant,
    next_channel: u16,
    peers: HashMap<SocketAddr, PeerBinding>,
    channel_to_peer: HashMap<u16, SocketAddr>,
    pending_binds: HashMap<[u8; 12], SocketAddr>,
}

impl TurnClient {
    /// Allocate on the first reachable TURN server from `servers` within `budget`.
    #[must_use]
    pub fn allocate_first(
        udp_socket: &UdpSocket,
        servers: &[TurnServerConfig],
        budget: Duration,
    ) -> Option<Self> {
        let deadline = Instant::now() + budget;
        for srv in servers {
            let remaining = deadline.saturating_duration_since(Instant::now());
            if remaining.is_zero() {
                break;
            }
            let Some((transport, host_port)) = parse_turn_url(&srv.url) else {
                continue;
            };
            let is_v6 = udp_socket.local_addr().is_ok_and(|a| a.is_ipv6());
            let Ok(mut addrs) = host_port.to_socket_addrs() else {
                continue;
            };
            let Some(addr) =
                addrs.find(|a| a.is_ipv6() == is_v6 || transport == TurnTransport::Tcp)
            else {
                continue;
            };
            let attempt_budget = remaining.min(Duration::from_millis(1_500));
            let res = match transport {
                TurnTransport::Udp => Self::allocate_udp(
                    udp_socket,
                    addr,
                    &srv.username,
                    &srv.password,
                    attempt_budget,
                ),
                TurnTransport::Tcp => {
                    Self::allocate_tcp(addr, &srv.username, &srv.password, attempt_budget)
                }
                TurnTransport::Tls => {
                    // Direct `turns:` URIs are bridged to local TCP by Kotlin's `TurnTlsProxy`.
                    continue;
                }
            };
            if let Ok(client) = res {
                return Some(client);
            }
        }
        None
    }

    /// Perform RFC 5766 UDP `Allocate` (with 401 credential retry) over `socket`.
    pub fn allocate_udp(
        socket: &UdpSocket,
        server_addr: SocketAddr,
        username: &str,
        password: &str,
        budget: Duration,
    ) -> Result<Self, String> {
        let prev_timeout = socket.read_timeout().ok().flatten();
        let deadline = Instant::now() + budget;
        let res = Self::allocate_udp_inner(socket, server_addr, username, password, deadline);
        let _ = socket.set_read_timeout(prev_timeout);
        res
    }

    fn allocate_udp_inner(
        socket: &UdpSocket,
        server_addr: SocketAddr,
        username: &str,
        password: &str,
        deadline: Instant,
    ) -> Result<Self, String> {
        let mut auth: Option<TurnAuthContext> = None;
        let mut recv_buf = [0u8; 1500];
        for _round in 0..3 {
            let mut tx_id = [0u8; 12];
            rand::rng().fill(&mut tx_id);
            let req = build_allocate_request(&tx_id, auth.as_ref());
            let _ = socket.send_to(&req, server_addr);

            let slice_end = (Instant::now() + Duration::from_millis(450)).min(deadline);
            while Instant::now() < slice_end {
                let rem = slice_end.saturating_duration_since(Instant::now());
                let _ = socket.set_read_timeout(Some(rem.max(Duration::from_millis(5))));
                let Ok((n, from)) = socket.recv_from(&mut recv_buf) else {
                    break;
                };
                if from != server_addr {
                    continue;
                }
                let Some(pkt) = recv_buf.get(..n) else {
                    continue;
                };
                match parse_turn_message(pkt) {
                    Some(TurnMessage::AllocateSuccess {
                        tx_id: rx_tx,
                        relayed_addr,
                        lifetime_secs,
                        ..
                    }) if rx_tx == tx_id => {
                        return Ok(Self::new_allocated(
                            TurnLink::Udp { server_addr },
                            relayed_addr,
                            auth,
                            lifetime_secs,
                        ));
                    }
                    Some(TurnMessage::ErrorResponse {
                        tx_id: rx_tx,
                        msg_type: MSG_ALLOCATE_ERR,
                        code: 401 | 438,
                        realm: Some(realm),
                        nonce: Some(nonce),
                    }) if rx_tx == tx_id => {
                        auth = Some(TurnAuthContext {
                            username: username.to_owned(),
                            password: password.to_owned(),
                            realm,
                            nonce,
                        });
                        break;
                    }
                    Some(TurnMessage::ErrorResponse { tx_id: rx_tx, code, .. })
                        if rx_tx == tx_id =>
                    {
                        return Err(format!("TURN Allocate rejected with error {code}"));
                    }
                    _ => {}
                }
            }
        }
        Err("TURN UDP Allocate timed out".to_owned())
    }

    /// Perform RFC 5766 TCP `Allocate` (also used with OS-TLS bridged `turns:` relays).
    pub fn allocate_tcp(
        server_addr: SocketAddr,
        username: &str,
        password: &str,
        budget: Duration,
    ) -> Result<Self, String> {
        let deadline = Instant::now() + budget;
        let mut stream =
            TcpStream::connect_timeout(&server_addr, budget.min(Duration::from_secs(2)))
                .map_err(|e| format!("TURN TCP connect failed: {e}"))?;
        let _ = stream.set_nodelay(true);
        let mut framer = TurnStreamFramer::default();
        let mut auth: Option<TurnAuthContext> = None;
        let mut tmp = [0u8; 2048];

        for _round in 0..3 {
            let mut tx_id = [0u8; 12];
            rand::rng().fill(&mut tx_id);
            let req = build_allocate_request(&tx_id, auth.as_ref());
            stream.write_all(&req).map_err(|e| format!("TURN TCP write failed: {e}"))?;

            let mut got_challenge = false;
            while Instant::now() < deadline && !got_challenge {
                let rem = deadline.saturating_duration_since(Instant::now());
                let _ = stream.set_read_timeout(Some(rem.max(Duration::from_millis(10))));
                let n = match stream.read(&mut tmp) {
                    Ok(0) => return Err("TURN TCP closed during Allocate".to_owned()),
                    Ok(n) => n,
                    Err(e) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {
                        return Err("TURN TCP Allocate timed out".to_owned());
                    }
                    Err(e) => return Err(format!("TURN TCP read failed: {e}")),
                };
                if let Some(chunk) = tmp.get(..n) {
                    framer.push(chunk);
                }
                while let Some(frame) = framer.next_frame() {
                    match parse_turn_message(&frame) {
                        Some(TurnMessage::AllocateSuccess {
                            tx_id: rx_tx,
                            relayed_addr,
                            lifetime_secs,
                            ..
                        }) if rx_tx == tx_id => {
                            let _ = stream.set_nonblocking(true);
                            return Ok(Self::new_allocated(
                                TurnLink::Tcp { stream, framer },
                                relayed_addr,
                                auth,
                                lifetime_secs,
                            ));
                        }
                        Some(TurnMessage::ErrorResponse {
                            tx_id: rx_tx,
                            code: 401 | 438,
                            realm: Some(realm),
                            nonce: Some(nonce),
                            ..
                        }) if rx_tx == tx_id => {
                            auth = Some(TurnAuthContext {
                                username: username.to_owned(),
                                password: password.to_owned(),
                                realm,
                                nonce,
                            });
                            got_challenge = true;
                            break;
                        }
                        Some(TurnMessage::ErrorResponse { tx_id: rx_tx, code, .. })
                            if rx_tx == tx_id =>
                        {
                            return Err(format!("TURN TCP Allocate error {code}"));
                        }
                        _ => {}
                    }
                }
            }
        }
        Err("TURN TCP Allocate timed out".to_owned())
    }

    fn new_allocated(
        link: TurnLink,
        relayed_addr: SocketAddr,
        auth: Option<TurnAuthContext>,
        lifetime_secs: u32,
    ) -> Self {
        Self {
            link,
            relayed_addr,
            auth,
            lifetime_secs: lifetime_secs.max(60),
            last_refresh: Instant::now(),
            next_channel: CHANNEL_MIN,
            peers: HashMap::new(),
            channel_to_peer: HashMap::new(),
            pending_binds: HashMap::new(),
        }
    }

    /// Relayed transport address assigned by the TURN server (`typ relay`).
    #[must_use]
    pub fn relayed_addr(&self) -> SocketAddr {
        self.relayed_addr
    }

    /// True if `source` matches the UDP TURN server address (so the driver routes it here).
    #[must_use]
    pub fn is_udp_server(&self, source: SocketAddr) -> bool {
        matches!(self.link, TurnLink::Udp { server_addr } if server_addr == source)
    }

    /// True once `ChannelBind` has been confirmed for `peer`.
    #[must_use]
    pub fn is_channel_bound(&self, peer: SocketAddr) -> bool {
        self.peers.get(&peer).is_some_and(|b| b.confirmed)
    }

    /// Relay one outgoing datagram to `peer`, issuing `CreatePermission` + `ChannelBind` on first use.
    pub fn send_to_peer(&mut self, udp_socket: &UdpSocket, peer: SocketAddr, data: &[u8]) {
        let now = Instant::now();
        let needs_bind = self.peers.get(&peer).is_none_or(|b| {
            now.saturating_duration_since(b.last_bound).as_secs() >= PERMISSION_REFRESH_SECS
        });
        if needs_bind {
            let channel = self.peers.get(&peer).map_or_else(
                || {
                    let ch = self.next_channel;
                    self.next_channel = if ch >= CHANNEL_MAX { CHANNEL_MIN } else { ch + 1 };
                    ch
                },
                |b| b.channel,
            );
            let _ = self.channel_to_peer.insert(channel, peer);
            let confirmed = self.peers.get(&peer).is_some_and(|b| b.confirmed);
            let _ = self.peers.insert(peer, PeerBinding { channel, confirmed, last_bound: now });
            let mut perm_tx = [0u8; 12];
            let mut bind_tx = [0u8; 12];
            rand::rng().fill(&mut perm_tx);
            rand::rng().fill(&mut bind_tx);
            let _ = self.pending_binds.insert(bind_tx, peer);
            let perm_req = build_create_permission_request(&perm_tx, peer, self.auth.as_ref());
            let bind_req = build_channel_bind_request(&bind_tx, channel, peer, self.auth.as_ref());
            self.send_raw(udp_socket, &perm_req);
            self.send_raw(udp_socket, &bind_req);
        }

        let is_stream = matches!(self.link, TurnLink::Tcp { .. });
        let packet = match self.peers.get(&peer) {
            Some(b) if b.confirmed => encode_channel_data(b.channel, data, is_stream),
            _ => build_send_indication(peer, data),
        };
        self.send_raw(udp_socket, &packet);
    }

    /// Process one incoming TURN packet (UDP or framed TCP/TLS). Returns unwrapped peer data if any.
    pub fn handle_incoming(&mut self, packet: &[u8]) -> Option<TurnPeerPacket> {
        if let Some((ch, payload)) = decode_channel_data(packet) {
            let peer = *self.channel_to_peer.get(&ch)?;
            return Some(TurnPeerPacket { peer, data: payload.to_vec() });
        }
        match parse_turn_message(packet)? {
            TurnMessage::DataIndication { peer, data } => Some(TurnPeerPacket { peer, data }),
            TurnMessage::ChannelBindSuccess { tx_id } => {
                if let Some(peer) = self.pending_binds.remove(&tx_id) {
                    if let Some(binding) = self.peers.get_mut(&peer) {
                        binding.confirmed = true;
                    }
                }
                None
            }
            TurnMessage::RefreshSuccess { lifetime_secs, .. } => {
                if lifetime_secs >= 60 {
                    self.lifetime_secs = lifetime_secs;
                }
                None
            }
            TurnMessage::ErrorResponse { code: 438, realm: Some(r), nonce: Some(n), .. } => {
                if let Some(auth) = self.auth.as_mut() {
                    auth.realm = r;
                    auth.nonce = n;
                }
                None
            }
            _ => None,
        }
    }

    /// Drain any available packets from a TCP/TURNS relay stream without blocking.
    pub fn poll_tcp_incoming(&mut self) -> Vec<TurnPeerPacket> {
        let mut frames = Vec::new();
        if let TurnLink::Tcp { stream, framer } = &mut self.link {
            let mut tmp = [0u8; 4096];
            loop {
                match stream.read(&mut tmp) {
                    Ok(0) => break,
                    Ok(n) => {
                        if let Some(chunk) = tmp.get(..n) {
                            framer.push(chunk);
                        }
                    }
                    Err(e) if e.kind() == ErrorKind::WouldBlock => break,
                    Err(_) => break,
                }
            }
            while let Some(frame) = framer.next_frame() {
                frames.push(frame);
            }
        }
        frames.into_iter().filter_map(|f| self.handle_incoming(&f)).collect()
    }

    /// Send a periodic `Refresh` keepalive once half the allocation lifetime has elapsed.
    pub fn poll_refresh(&mut self, udp_socket: &UdpSocket, now: Instant) {
        let refresh_after = u64::from(self.lifetime_secs / 2).max(30);
        if now.saturating_duration_since(self.last_refresh).as_secs() < refresh_after {
            return;
        }
        self.last_refresh = now;
        let mut tx_id = [0u8; 12];
        rand::rng().fill(&mut tx_id);
        let req = build_refresh_request(&tx_id, DEFAULT_LIFETIME_SECS, self.auth.as_ref());
        self.send_raw(udp_socket, &req);
    }

    /// Deallocate cleanly (`Refresh` with lifetime `0`) on session teardown.
    pub fn deallocate(&mut self, udp_socket: &UdpSocket) {
        let mut tx_id = [0u8; 12];
        rand::rng().fill(&mut tx_id);
        let req = build_refresh_request(&tx_id, 0, self.auth.as_ref());
        self.send_raw(udp_socket, &req);
    }

    fn send_raw(&mut self, udp_socket: &UdpSocket, bytes: &[u8]) {
        match &mut self.link {
            TurnLink::Udp { server_addr } => {
                let _ = udp_socket.send_to(bytes, *server_addr);
            }
            TurnLink::Tcp { stream, .. } => {
                let _ = stream.write_all(bytes);
            }
        }
    }
}
