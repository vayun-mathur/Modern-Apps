#![forbid(unsafe_code)]
//! Phase C tests: pure-Rust TURN/TURNS relay (UDP 401 auth -> Allocate -> `CreatePermission` ->
//! `ChannelBind` -> relayed RTP round-trip + TCP/TLS stream framing), Signal V4 protobuf +
//! identity-key-bound X25519/HKDF-SHA256 key agreement, `DataChannel` protobuf codec + seqnum
//! filtering, and end-to-end loopback Signal 1:1 call (V4 Offer/Answer + trickle ICE + Opus +
//! H.264 video + SCTP `DataChannel` control messages).

use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, UdpSocket};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

use communicate_rtc::engine::{NegotiatedCodec, PulledAudio, RtcAudioSession, SessionConfig};
use communicate_rtc::signal_call::{
    decode_answer_v4, decode_ice_candidate, decode_offer_v4, derive_v4_srtp_keys, encode_answer_v4,
    encode_ice_candidate_v3, encode_offer_v4, generate_ephemeral_x25519, ConnectionParametersV4,
    SignalVideoCodecType,
};
use communicate_rtc::signal_dc::{
    decode_data_message, encode_data_message, pack_dc_event, unpack_dc_event, DataChannelEvent,
    IncomingDataChannelQueue, SignalDataMessage, SignalDataPayload, SignalHangupType,
};
use communicate_rtc::turn::{
    build_allocate_request, decode_channel_data, encode_channel_data, encode_rfc4571_frame,
    parse_turn_message, parse_turn_url, TurnAuthContext, TurnClient, TurnServerConfig,
    TurnStreamFramer, TurnTransport,
};
use communicate_rtc::video::{annex_b_has_idr, NegotiatedVideoCodec};

const MAGIC_COOKIE: u32 = 0x2112_A442;

fn wait_until(timeout: Duration, mut pred: impl FnMut() -> bool) -> bool {
    let deadline = Instant::now() + timeout;
    while Instant::now() < deadline {
        if pred() {
            return true;
        }
        thread::sleep(Duration::from_millis(10));
    }
    pred()
}

fn push_attr(attrs: &mut Vec<u8>, ty: u16, val: &[u8]) {
    attrs.extend_from_slice(&ty.to_be_bytes());
    let len = u16::try_from(val.len()).unwrap_or(u16::MAX);
    attrs.extend_from_slice(&len.to_be_bytes());
    attrs.extend_from_slice(val);
    let pad = (4 - (val.len() % 4)) % 4;
    attrs.resize(attrs.len() + pad, 0);
}

fn push_xor_addr(attrs: &mut Vec<u8>, ty: u16, addr: SocketAddr) {
    if let IpAddr::V4(v4) = addr.ip() {
        let xport = addr.port() ^ ((MAGIC_COOKIE >> 16) as u16);
        let mut octets = v4.octets();
        for (o, c) in octets.iter_mut().zip(MAGIC_COOKIE.to_be_bytes()) {
            *o ^= c;
        }
        let mut val = [0u8; 8];
        val[1] = 0x01;
        val[2..4].copy_from_slice(&xport.to_be_bytes());
        val[4..8].copy_from_slice(&octets);
        push_attr(attrs, ty, &val);
    }
}

fn finish_stun(msg_type: u16, tx_id: &[u8; 12], attrs: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(20 + attrs.len());
    out.extend_from_slice(&msg_type.to_be_bytes());
    let len = u16::try_from(attrs.len()).unwrap_or(u16::MAX);
    out.extend_from_slice(&len.to_be_bytes());
    out.extend_from_slice(&MAGIC_COOKIE.to_be_bytes());
    out.extend_from_slice(tx_id);
    out.extend_from_slice(attrs);
    out
}

fn find_attr(pkt: &[u8], want: u16) -> Option<&[u8]> {
    if pkt.len() < 20 {
        return None;
    }
    let msg_len = usize::from(u16::from_be_bytes([*pkt.get(2)?, *pkt.get(3)?]));
    let end = (20 + msg_len).min(pkt.len());
    let mut off = 20usize;
    while off + 4 <= end {
        let ty = u16::from_be_bytes([*pkt.get(off)?, *pkt.get(off + 1)?]);
        let len = usize::from(u16::from_be_bytes([*pkt.get(off + 2)?, *pkt.get(off + 3)?]));
        let val = pkt.get(off + 4..off + 4 + len)?;
        if ty == want {
            return Some(val);
        }
        off += 4 + ((len + 3) & !3);
    }
    None
}

fn decode_xor_v4(val: &[u8]) -> Option<SocketAddr> {
    if val.len() < 8 || *val.get(1)? != 0x01 {
        return None;
    }
    let port = u16::from_be_bytes([*val.get(2)?, *val.get(3)?]) ^ ((MAGIC_COOKIE >> 16) as u16);
    let mut octets: [u8; 4] = val.get(4..8)?.try_into().ok()?;
    for (o, c) in octets.iter_mut().zip(MAGIC_COOKIE.to_be_bytes()) {
        *o ^= c;
    }
    Some(SocketAddr::new(IpAddr::V4(Ipv4Addr::from(octets)), port))
}

#[test]
fn mock_udp_turn_server_401_auth_permission_channelbind_and_relayed_rtp_roundtrip() {
    assert_eq!(
        parse_turn_url("turns:turn.signal.org:443?transport=tcp"),
        Some((TurnTransport::Tls, "turn.signal.org:443".to_owned()))
    );
    assert_eq!(
        parse_turn_url("turn:127.0.0.1:3478?transport=tcp"),
        Some((TurnTransport::Tcp, "127.0.0.1:3478".to_owned()))
    );
    assert_eq!(
        parse_turn_url("turn:127.0.0.1:3478?transport=udp"),
        Some((TurnTransport::Udp, "127.0.0.1:3478".to_owned()))
    );

    let Ok(turn_sock) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) else { return };
    let Ok(relay_sock) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) else { return };
    let Ok(peer_sock) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) else { return };
    let Ok(turn_addr) = turn_sock.local_addr() else { return };
    let Ok(relayed_addr) = relay_sock.local_addr() else { return };
    let Ok(peer_addr) = peer_sock.local_addr() else { return };

    let _ = turn_sock.set_read_timeout(Some(Duration::from_millis(20)));
    let _ = relay_sock.set_read_timeout(Some(Duration::from_millis(20)));
    let _ = peer_sock.set_read_timeout(Some(Duration::from_secs(2)));

    let stop = Arc::new(AtomicBool::new(false));
    let saw_401 = Arc::new(AtomicBool::new(false));
    let saw_perm = Arc::new(AtomicBool::new(false));
    let saw_bind = Arc::new(AtomicBool::new(false));
    let saw_channel_data = Arc::new(AtomicBool::new(false));

    let stop_srv = Arc::clone(&stop);
    let saw_401_srv = Arc::clone(&saw_401);
    let saw_perm_srv = Arc::clone(&saw_perm);
    let saw_bind_srv = Arc::clone(&saw_bind);
    let saw_cd_srv = Arc::clone(&saw_channel_data);

    let server_thread = thread::spawn(move || {
        let mut client_addr: Option<SocketAddr> = None;
        let mut ch_to_peer: HashMap<u16, SocketAddr> = HashMap::new();
        let mut peer_to_ch: HashMap<SocketAddr, u16> = HashMap::new();
        let mut buf = [0u8; 2048];
        while !stop_srv.load(Ordering::Relaxed) {
            if let Ok((n, from)) = turn_sock.recv_from(&mut buf) {
                if let Some(pkt) = buf.get(..n) {
                    if let Some((ch, payload)) = decode_channel_data(pkt) {
                        saw_cd_srv.store(true, Ordering::Release);
                        if let Some(&dst) = ch_to_peer.get(&ch) {
                            let _ = relay_sock.send_to(payload, dst);
                        }
                    } else if let (Some(h), Some(tx_slice)) = (pkt.get(0..2), pkt.get(8..20)) {
                        let Ok(h_arr) = <[u8; 2]>::try_from(h) else { continue };
                        let msg_type = u16::from_be_bytes(h_arr);
                        let Ok(tx_id) = <[u8; 12]>::try_from(tx_slice) else { continue };
                        match msg_type {
                            0x0003 => {
                                // Require long-term credential auth on first Allocate.
                                if find_attr(pkt, 0x0008).is_none() {
                                    saw_401_srv.store(true, Ordering::Release);
                                    let mut attrs = Vec::new();
                                    push_attr(&mut attrs, 0x0009, &[0, 0, 4, 1]);
                                    push_attr(&mut attrs, 0x0014, b"signal.test");
                                    push_attr(&mut attrs, 0x0015, b"nonce-42");
                                    let resp = finish_stun(0x0113, &tx_id, &attrs);
                                    let _ = turn_sock.send_to(&resp, from);
                                } else {
                                    client_addr = Some(from);
                                    let mut attrs = Vec::new();
                                    push_xor_addr(&mut attrs, 0x0016, relayed_addr);
                                    push_xor_addr(&mut attrs, 0x0020, from);
                                    push_attr(&mut attrs, 0x000D, &600u32.to_be_bytes());
                                    let resp = finish_stun(0x0103, &tx_id, &attrs);
                                    let _ = turn_sock.send_to(&resp, from);
                                }
                            }
                            0x0008 => {
                                saw_perm_srv.store(true, Ordering::Release);
                                let resp = finish_stun(0x0108, &tx_id, &[]);
                                let _ = turn_sock.send_to(&resp, from);
                            }
                            0x0009 => {
                                saw_bind_srv.store(true, Ordering::Release);
                                if let (Some(ch_b), Some(peer_b)) =
                                    (find_attr(pkt, 0x000C), find_attr(pkt, 0x0012))
                                {
                                    if let Ok(ch_arr) =
                                        <[u8; 2]>::try_from(ch_b.get(..2).unwrap_or(&[]))
                                    {
                                        let ch = u16::from_be_bytes(ch_arr);
                                        if let Some(p) = decode_xor_v4(peer_b) {
                                            let _ = ch_to_peer.insert(ch, p);
                                            let _ = peer_to_ch.insert(p, ch);
                                        }
                                    }
                                }
                                let resp = finish_stun(0x0109, &tx_id, &[]);
                                let _ = turn_sock.send_to(&resp, from);
                            }
                            0x0016 => {
                                if let (Some(peer_b), Some(data)) =
                                    (find_attr(pkt, 0x0012), find_attr(pkt, 0x0013))
                                {
                                    if let Some(p) = decode_xor_v4(peer_b) {
                                        let _ = relay_sock.send_to(data, p);
                                    }
                                }
                            }
                            _ => {}
                        }
                    }
                }
            }
            if let Ok((n, from_peer)) = relay_sock.recv_from(&mut buf) {
                if let (Some(cli), Some(payload)) = (client_addr, buf.get(..n)) {
                    if let Some(&ch) = peer_to_ch.get(&from_peer) {
                        let cd = encode_channel_data(ch, payload, false);
                        let _ = turn_sock.send_to(&cd, cli);
                    } else {
                        let mut attrs = Vec::new();
                        push_xor_addr(&mut attrs, 0x0012, from_peer);
                        push_attr(&mut attrs, 0x0013, payload);
                        let ind = finish_stun(0x0017, &[7u8; 12], &attrs);
                        let _ = turn_sock.send_to(&ind, cli);
                    }
                }
            }
        }
    });

    // Allocate over UDP and verify 401 -> auth -> CreatePermission -> ChannelBind -> RTP round-trip.
    let Ok(client_sock) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) else { return };
    let alloc = TurnClient::allocate_udp(
        &client_sock,
        turn_addr,
        "alice",
        "secret",
        Duration::from_secs(2),
    );
    assert!(alloc.is_ok(), "TURN UDP allocate failed: {:?}", alloc.as_ref().err());
    let Ok(mut client) = alloc else {
        stop.store(true, Ordering::Release);
        return;
    };
    assert_eq!(client.relayed_addr(), relayed_addr);
    assert!(saw_401.load(Ordering::Acquire), "must complete 401 REALM/NONCE auth challenge");

    // First send triggers CreatePermission + ChannelBind and relays via Send indication.
    let rtp_pkt_1 = vec![0x80, 0x6F, 0x00, 0x01, 0x00, 0x00, 0x03, 0xC0, 0xDE, 0xAD, 0xBE, 0xEF];
    client.send_to_peer(&client_sock, peer_addr, &rtp_pkt_1);

    let mut rx = [0u8; 256];
    let recv1 = peer_sock.recv_from(&mut rx);
    assert!(recv1.is_ok());
    if let Ok((n, from)) = recv1 {
        assert_eq!(from, relayed_addr);
        assert_eq!(rx.get(..n), Some(rtp_pkt_1.as_slice()));
    }

    // Drain ChannelBindSuccess on client_sock so subsequent sends use 4-byte ChannelData framing!
    let _ = client_sock.set_read_timeout(Some(Duration::from_millis(200)));
    assert!(
        wait_until(Duration::from_secs(2), || {
            if let Ok((n, _)) = client_sock.recv_from(&mut rx) {
                if let Some(pkt) = rx.get(..n) {
                    let _ = client.handle_incoming(pkt);
                }
            }
            client.is_channel_bound(peer_addr)
        }),
        "ChannelBind should confirm for peer"
    );
    assert!(saw_perm.load(Ordering::Acquire));
    assert!(saw_bind.load(Ordering::Acquire));

    // Second send must flow via 4-byte ChannelData, and peer reply must return via ChannelData.
    let rtp_pkt_2 = vec![0x80, 0x6F, 0x00, 0x02, 0x00, 0x00, 0x07, 0x80, 0xCA, 0xFE, 0xBA, 0xBE];
    client.send_to_peer(&client_sock, peer_addr, &rtp_pkt_2);
    let recv2 = peer_sock.recv_from(&mut rx);
    assert!(recv2.is_ok());
    if let Ok((n, _)) = recv2 {
        assert_eq!(rx.get(..n), Some(rtp_pkt_2.as_slice()));
    }
    assert!(saw_channel_data.load(Ordering::Acquire), "bound peer must transmit via ChannelData");

    // Peer sends RTP reply to relayed_addr -> client unwraps TurnPeerPacket cleanly!
    let reply_rtp = vec![0x80, 0x6F, 0x00, 0x03, 0x11, 0x22, 0x33, 0x44];
    let _ = peer_sock.send_to(&reply_rtp, relayed_addr);
    let mut unwrapped = None;
    assert!(wait_until(Duration::from_secs(2), || {
        if let Ok((n, _)) = client_sock.recv_from(&mut rx) {
            if let Some(pkt) = rx.get(..n) {
                unwrapped = client.handle_incoming(pkt);
            }
        }
        unwrapped.is_some()
    }));
    if let Some(pkt) = unwrapped {
        assert_eq!(pkt.peer, peer_addr);
        assert_eq!(pkt.data, reply_rtp);
    }

    // Verify TCP/TURNS stream framing (fragmented STUN + 4-byte-padded ChannelData + RFC 4571).
    let auth = TurnAuthContext {
        username: "u".to_owned(),
        password: "p".to_owned(),
        realm: "r".to_owned(),
        nonce: "n".to_owned(),
    };
    let stun_frame = build_allocate_request(&[5u8; 12], Some(&auth));
    let cd_frame = encode_channel_data(0x4001, &[1, 2, 3, 4, 5], true); // 4+5 -> padded to 12 bytes
    assert_eq!(cd_frame.len(), 12);
    let mut framer = TurnStreamFramer::default();
    let mut combined = stun_frame.clone();
    combined.extend_from_slice(&cd_frame);
    for chunk in combined.chunks(7) {
        framer.push(chunk);
    }
    assert_eq!(framer.next_frame(), Some(stun_frame));
    let f2 = framer.next_frame();
    assert!(f2.is_some());
    if let Some(raw_cd) = f2 {
        assert_eq!(decode_channel_data(&raw_cd), Some((0x4001, &[1, 2, 3, 4, 5][..])));
    }
    assert_eq!(encode_rfc4571_frame(&[0xAA, 0xBB]), Some(vec![0x00, 0x02, 0xAA, 0xBB]));
    assert_eq!(parse_turn_message(&[]), None);

    stop.store(true, Ordering::Release);
    let _ = server_thread.join();
}

#[test]
fn signal_v4_protobuf_key_agreement_and_datachannel_roundtrip() {
    let (alice_sk, alice_pk) = generate_ephemeral_x25519();
    let (bob_sk, bob_pk) = generate_ephemeral_x25519();
    let alice_ik = [0x05u8; 33];
    let bob_ik = [0x06u8; 33];

    // ConnectionParametersV4 Offer & Answer protobuf round-trip.
    let offer_v4 = ConnectionParametersV4 {
        public_key: Some(alice_pk.to_vec()),
        ice_ufrag: Some("ufragA".to_owned()),
        ice_pwd: Some("passwordA12345678901234".to_owned()),
        max_bitrate_bps: Some(2_500_000),
        encode_only_video_codecs: vec![
            SignalVideoCodecType::H264ConstrainedBaseline,
            SignalVideoCodecType::Vp8,
        ],
        decode_only_video_codecs: vec![SignalVideoCodecType::H264ConstrainedBaseline],
    };
    let offer_bytes = encode_offer_v4(&offer_v4);
    assert_eq!(decode_offer_v4(&offer_bytes), Ok(offer_v4));

    let answer_v4 = ConnectionParametersV4 {
        public_key: Some(bob_pk.to_vec()),
        ice_ufrag: Some("ufragB".to_owned()),
        ice_pwd: Some("passwordB12345678901234".to_owned()),
        max_bitrate_bps: Some(1_800_000),
        encode_only_video_codecs: vec![SignalVideoCodecType::H264ConstrainedBaseline],
        decode_only_video_codecs: vec![SignalVideoCodecType::H264ConstrainedBaseline],
    };
    let answer_bytes = encode_answer_v4(&answer_v4);
    assert_eq!(decode_answer_v4(&answer_bytes), Ok(answer_v4));

    // IceCandidate V3 round-trip.
    let cand_str = "candidate:1 1 udp 2122260223 127.0.0.1 55555 typ host";
    let cand_opaque = encode_ice_candidate_v3(cand_str);
    let decoded_cand = decode_ice_candidate(&cand_opaque);
    assert!(decoded_cand.is_ok());
    if let Ok(c) = decoded_cand {
        assert_eq!(c.added_v3_sdp.as_deref(), Some(cand_str));
    }

    // Exact RingRTC V4 HKDF-SHA256 key agreement: caller and callee derive identical SRTP keys.
    let k_alice = derive_v4_srtp_keys(&alice_sk, &bob_pk, &alice_ik, &bob_ik, None);
    let k_bob = derive_v4_srtp_keys(&bob_sk, &alice_pk, &alice_ik, &bob_ik, None);
    assert!(k_alice.is_ok() && k_bob.is_ok());
    assert_eq!(k_alice, k_bob);

    // Identity-key binding: flipping one identity byte produces distinct keys.
    let mut wrong_ik = bob_ik;
    wrong_ik[10] ^= 0xFF;
    let k_wrong = derive_v4_srtp_keys(&alice_sk, &bob_pk, &alice_ik, &wrong_ik, None);
    assert_ne!(k_alice, k_wrong);

    // Optional PQ KEM shared secret mixes symmetrically and distinctly.
    let pq = [0x99u8; 32];
    let k_pq_a = derive_v4_srtp_keys(&alice_sk, &bob_pk, &alice_ik, &bob_ik, Some(&pq));
    let k_pq_b = derive_v4_srtp_keys(&bob_sk, &alice_pk, &alice_ik, &bob_ik, Some(&pq));
    assert_eq!(k_pq_a, k_pq_b);
    assert_ne!(k_pq_a, k_alice);

    // Non-contributory all-zero X25519 key and truncated inputs are rejected safely.
    assert!(derive_v4_srtp_keys(&alice_sk, &[0u8; 32], &alice_ik, &bob_ik, None).is_err());
    assert!(derive_v4_srtp_keys(&alice_sk, &[1u8; 16], &alice_ik, &bob_ik, None).is_err());
    assert!(decode_offer_v4(&[]).is_err());
    assert!(decode_data_message(&[0xFF, 0xFF, 0xFF]).is_err());

    // DataChannel control messages protobuf round-trip + JNI event pack/unpack + seqnum filter.
    let msgs = vec![
        SignalDataMessage {
            seqnum: Some(1),
            payload: SignalDataPayload::Connected { call_id: 99 },
        },
        SignalDataMessage { seqnum: Some(2), payload: SignalDataPayload::Accepted { call_id: 99 } },
        SignalDataMessage {
            seqnum: Some(3),
            payload: SignalDataPayload::SenderStatus {
                call_id: 99,
                video_enabled: true,
                screen_sharing: true,
                audio_enabled: Some(true),
            },
        },
        SignalDataMessage {
            seqnum: Some(4),
            payload: SignalDataPayload::ReceiverStatus { call_id: 99, max_bitrate_bps: 1_200_000 },
        },
        SignalDataMessage {
            seqnum: Some(5),
            payload: SignalDataPayload::Hangup {
                call_id: 99,
                hangup_type: SignalHangupType::Declined,
                device_id: 2,
            },
        },
    ];
    let mut queue = IncomingDataChannelQueue::default();
    for msg in &msgs {
        let encoded = encode_data_message(msg);
        assert_eq!(decode_data_message(&encoded), Ok(msg.clone()));
        queue.push_raw_message(&encoded);
    }
    // Duplicate/stale seqnum (seqnum=3 <= 5) must be ignored.
    if let Some(stale) = msgs.get(2) {
        queue.push_raw_message(&encode_data_message(stale));
    }

    let mut events = Vec::new();
    while let Some(ev) = queue.pop() {
        let packed = pack_dc_event(&ev);
        assert_eq!(unpack_dc_event(&packed), Some(ev.clone()));
        events.push(ev);
    }
    assert_eq!(events.len(), 5);
}

#[test]
fn loopback_signal_v4_1to1_call_audio_h264_video_and_datachannel_e2e() {
    let signal_cfg = || SessionConfig {
        stun_urls: Vec::new(),
        turn_servers: Vec::new(),
        use_relay_only: false,
        loopback_only: true,
        allowed_codecs: None,
        enable_video: true,
        allowed_video_codecs: None,
        enable_data_channel: true,
        disable_fingerprint_verification: true,
    };

    let caller_res = RtcAudioSession::start(signal_cfg());
    let callee_res = RtcAudioSession::start(signal_cfg());
    assert!(caller_res.is_ok() && callee_res.is_ok());
    let (Ok(caller), Ok(callee)) = (caller_res, callee_res) else { return };

    let caller_ik = [0x11u8; 33];
    let callee_ik = [0x22u8; 33];
    let call_id = 777_001u64;

    // 1. Caller creates opaque Signal V4 Offer and gathers opaque V3 ICE candidates.
    let offer_res = caller.create_signal_v4_offer(2_500_000);
    assert!(offer_res.is_ok(), "V4 offer failed: {offer_res:?}");
    let Ok((offer_opaque, _)) = offer_res else { return };
    let caller_cands = caller.poll_signal_local_ice_candidates();
    assert!(!caller_cands.is_empty());

    // 2. Callee accepts V4 Offer -> derives V4 keys -> returns opaque V4 Answer + ICE candidates.
    let answer_res = callee.accept_signal_v4_offer_create_answer(
        &offer_opaque,
        &callee_ik,
        &caller_ik,
        2_000_000,
    );
    assert!(answer_res.is_ok(), "V4 answer failed: {answer_res:?}");
    let Ok((answer_opaque, callee_keys)) = answer_res else { return };
    let callee_cands = callee.poll_signal_local_ice_candidates();
    assert!(!callee_cands.is_empty());

    // 3. Caller accepts V4 Answer -> derives matching V4 keys.
    let caller_keys = caller.accept_signal_v4_answer(&answer_opaque, &caller_ik, &callee_ik);
    assert_eq!(caller_keys, Ok(callee_keys));

    // 4. Exchange trickle opaque Signal ICE candidates in both directions.
    for cand in caller_cands {
        assert!(callee.add_signal_ice_candidate(cand).is_ok());
    }
    for cand in callee_cands {
        assert!(caller.add_signal_ice_candidate(cand).is_ok());
    }

    // 5. Wait for ICE + DTLS + SCTP DataChannel open on both ends.
    assert!(
        wait_until(Duration::from_secs(5), || {
            caller.is_connected()
                && callee.is_connected()
                && caller.is_data_channel_open()
                && callee.is_data_channel_open()
        }),
        "Signal V4 1:1 call should establish ICE + DTLS + SCTP DataChannel over loopback"
    );
    assert_eq!(caller.negotiated_codec(), NegotiatedCodec::Opus);
    assert_eq!(caller.negotiated_video_codec(), NegotiatedVideoCodec::H264);

    // 6. Exchange RingRTC DataChannel messages: Connected, Accepted, SenderStatus(video=true), Hangup.
    assert!(callee
        .send_signal_dc_message(&SignalDataMessage {
            seqnum: Some(1),
            payload: SignalDataPayload::Connected { call_id },
        })
        .is_ok());
    assert!(callee
        .send_signal_dc_message(&SignalDataMessage {
            seqnum: Some(2),
            payload: SignalDataPayload::Accepted { call_id },
        })
        .is_ok());
    assert!(callee
        .send_signal_dc_message(&SignalDataMessage {
            seqnum: Some(3),
            payload: SignalDataPayload::SenderStatus {
                call_id,
                video_enabled: true,
                screen_sharing: false,
                audio_enabled: Some(true),
            },
        })
        .is_ok());

    let mut caller_dc_events = Vec::new();
    assert!(
        wait_until(Duration::from_secs(4), || {
            while let Some(ev) = caller.poll_signal_dc_event() {
                caller_dc_events.push(ev);
            }
            caller_dc_events.iter().any(|e| matches!(e, DataChannelEvent::SenderStatus { .. }))
        }),
        "caller should receive Connected, Accepted, SenderStatus over SCTP DataChannel, got {caller_dc_events:?}"
    );
    assert!(caller_dc_events.contains(&DataChannelEvent::Connected { call_id }));
    assert!(caller_dc_events.contains(&DataChannelEvent::Accepted { call_id }));
    assert!(caller_dc_events.contains(&DataChannelEvent::SenderStatus {
        call_id,
        video_enabled: true,
        screen_sharing: false,
        audio_enabled: Some(true),
    }));

    // 7. Media audio (Opus) + H.264 video (multi-MTU IDR) concurrently over the Signal V4 call.
    let opus = vec![0xF8, 0xFF, 0xFE, 0x55, 0x66, 0x77];
    for _ in 0..4 {
        assert!(caller.push_outgoing_audio(opus.clone(), false).is_ok());
        thread::sleep(Duration::from_millis(15));
    }
    let mut idr = vec![
        0, 0, 0, 1, 0x67, 0x42, 0xE0, 0x1F, 0xDA, 0x01, 0x40, 0x16, 0xE8, 0, 0, 0, 1, 0x68, 0xCE,
        0x38, 0x80, 0, 0, 0, 1, 0x65,
    ];
    idr.resize(2_200, 0x5C);
    assert!(caller.push_outgoing_video(idr.clone(), 90_000, true, 90).is_ok());

    let mut got_audio = false;
    let mut got_video = false;
    assert!(wait_until(Duration::from_secs(4), || {
        for _ in 0..16 {
            match callee.pull_incoming_audio() {
                Some(PulledAudio::Opus(b)) if b == opus => {
                    got_audio = true;
                    break;
                }
                Some(PulledAudio::Opus(_)) => {}
                Some(PulledAudio::MissingOpus | PulledAudio::Pcm48(_)) | None => break,
            }
        }
        while let Some(v) = callee.pull_incoming_video() {
            if v.codec == NegotiatedVideoCodec::H264
                && v.is_keyframe
                && v.rotation_deg == 90
                && annex_b_has_idr(&v.data)
                && v.data == idr
            {
                got_video = true;
            }
        }
        got_audio && got_video
    }));

    // 8. Caller sends Hangup over DataChannel -> callee receives Hangup(Normal).
    assert!(caller
        .send_signal_dc_message(&SignalDataMessage {
            seqnum: Some(1),
            payload: SignalDataPayload::Hangup {
                call_id,
                hangup_type: SignalHangupType::Normal,
                device_id: 1,
            },
        })
        .is_ok());
    let mut got_hangup = false;
    assert!(wait_until(Duration::from_secs(3), || {
        while let Some(ev) = callee.poll_signal_dc_event() {
            if ev
                == (DataChannelEvent::Hangup {
                    call_id,
                    hangup_type: SignalHangupType::Normal,
                    device_id: 1,
                })
            {
                got_hangup = true;
            }
        }
        got_hangup
    }));

    caller.close();
    callee.close();
}

#[test]
fn relay_only_mode_emits_only_relayed_candidate_and_routes_through_turn() {
    let Ok(turn_sock) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) else { return };
    let Ok(relay_sock) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) else { return };
    let Ok(turn_addr) = turn_sock.local_addr() else { return };
    let Ok(relayed_addr) = relay_sock.local_addr() else { return };
    let _ = turn_sock.set_read_timeout(Some(Duration::from_millis(20)));
    let _ = relay_sock.set_read_timeout(Some(Duration::from_millis(20)));

    let stop = Arc::new(AtomicBool::new(false));
    let stop_srv = Arc::clone(&stop);
    let srv = thread::spawn(move || {
        let mut client_addr: Option<SocketAddr> = None;
        let mut ch_to_peer: HashMap<u16, SocketAddr> = HashMap::new();
        let mut peer_to_ch: HashMap<SocketAddr, u16> = HashMap::new();
        let mut buf = [0u8; 2048];
        while !stop_srv.load(Ordering::Relaxed) {
            if let Ok((n, from)) = turn_sock.recv_from(&mut buf) {
                if let Some(pkt) = buf.get(..n) {
                    if let Some((ch, payload)) = decode_channel_data(pkt) {
                        if let Some(&dst) = ch_to_peer.get(&ch) {
                            let _ = relay_sock.send_to(payload, dst);
                        }
                    } else if let (Some(h), Some(tx_slice)) = (pkt.get(0..2), pkt.get(8..20)) {
                        let Ok(h_arr) = <[u8; 2]>::try_from(h) else { continue };
                        let msg_type = u16::from_be_bytes(h_arr);
                        let Ok(tx_id) = <[u8; 12]>::try_from(tx_slice) else { continue };
                        match msg_type {
                            0x0003 => {
                                client_addr = Some(from);
                                let mut attrs = Vec::new();
                                push_xor_addr(&mut attrs, 0x0016, relayed_addr);
                                push_attr(&mut attrs, 0x000D, &600u32.to_be_bytes());
                                let _ =
                                    turn_sock.send_to(&finish_stun(0x0103, &tx_id, &attrs), from);
                            }
                            0x0008 => {
                                let _ = turn_sock.send_to(&finish_stun(0x0108, &tx_id, &[]), from);
                            }
                            0x0009 => {
                                if let (Some(ch_b), Some(peer_b)) =
                                    (find_attr(pkt, 0x000C), find_attr(pkt, 0x0012))
                                {
                                    if let Ok(ch_arr) =
                                        <[u8; 2]>::try_from(ch_b.get(..2).unwrap_or(&[]))
                                    {
                                        let ch = u16::from_be_bytes(ch_arr);
                                        if let Some(p) = decode_xor_v4(peer_b) {
                                            let _ = ch_to_peer.insert(ch, p);
                                            let _ = peer_to_ch.insert(p, ch);
                                        }
                                    }
                                }
                                let _ = turn_sock.send_to(&finish_stun(0x0109, &tx_id, &[]), from);
                            }
                            0x0016 => {
                                if let (Some(peer_b), Some(data)) =
                                    (find_attr(pkt, 0x0012), find_attr(pkt, 0x0013))
                                {
                                    if let Some(p) = decode_xor_v4(peer_b) {
                                        let _ = relay_sock.send_to(data, p);
                                    }
                                }
                            }
                            _ => {}
                        }
                    }
                }
            }
            if let Ok((n, from_peer)) = relay_sock.recv_from(&mut buf) {
                if let (Some(cli), Some(payload)) = (client_addr, buf.get(..n)) {
                    if let Some(&ch) = peer_to_ch.get(&from_peer) {
                        let _ = turn_sock.send_to(&encode_channel_data(ch, payload, false), cli);
                    } else {
                        let mut attrs = Vec::new();
                        push_xor_addr(&mut attrs, 0x0012, from_peer);
                        push_attr(&mut attrs, 0x0013, payload);
                        let _ = turn_sock.send_to(&finish_stun(0x0017, &[9u8; 12], &attrs), cli);
                    }
                }
            }
        }
    });

    let offerer = RtcAudioSession::start(SessionConfig {
        stun_urls: Vec::new(),
        turn_servers: vec![TurnServerConfig {
            url: format!("turn:{turn_addr}?transport=udp"),
            username: "u".to_owned(),
            password: "p".to_owned(),
        }],
        use_relay_only: true,
        loopback_only: true,
        ..SessionConfig::default()
    });
    let answerer = RtcAudioSession::start(SessionConfig {
        stun_urls: Vec::new(),
        loopback_only: true,
        ..SessionConfig::default()
    });
    assert!(offerer.is_ok() && answerer.is_ok());
    let (Ok(offerer), Ok(answerer)) = (offerer, answerer) else {
        stop.store(true, Ordering::Release);
        return;
    };

    let Ok(offer_sdp) = offerer.create_offer() else { return };
    assert_eq!(offerer.relayed_addr(), Some(relayed_addr));
    let cands = offerer.poll_local_ice_candidates();
    assert_eq!(cands.len(), 1, "relay-only mode must emit ONLY the relayed candidate");
    assert!(
        cands.first().is_some_and(|c| c.contains("typ relay")),
        "expected typ relay candidate, got: {cands:?}"
    );

    let Ok(answer_sdp) = answerer.set_remote_offer_create_answer(offer_sdp) else { return };
    assert!(offerer.set_remote_answer(answer_sdp).is_ok());

    assert!(
        wait_until(Duration::from_secs(5), || offerer.is_connected() && answerer.is_connected()),
        "relay-only session must complete ICE + DTLS-SRTP strictly via TURN relay"
    );

    offerer.close();
    answerer.close();
    stop.store(true, Ordering::Release);
    let _ = srv.join();
}
