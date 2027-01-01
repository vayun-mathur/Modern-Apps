#![forbid(unsafe_code)]
//! Phase D tests: Signal Group Call SFU HTTP v2 proto, `DemuxId | LayerId` routing,
//! X25519 DHE-SRTP hop encryption, per-frame AES-256-GCM ratcheting E2EE, MRP reliability,
//! multi-speaker PCM mixing, and full mock UDP SFU loopback join/send/receive/mix/leave.

use std::error::Error;
use std::net::{SocketAddr, UdpSocket};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

use communicate_rtc::sfu_audio::{
    le_bytes_to_pcm16, mix_pcm16_streams, pack_pulled_sfu_audio, pcm16_to_le_bytes,
    ParticipantAudioRouter, PulledSfuAudio, SFU_AUDIO_TAG_MIXED_PCM, SFU_AUDIO_TAG_OPUS_BATCH,
};
use communicate_rtc::sfu_crypto::{
    derive_sfu_hop_keys, encode_rtp_header, random_bytes_32, FrameCryptoContext, RtpHeader,
    SfuSrtpHop,
};
use communicate_rtc::sfu_mrp::{
    decode_device_to_device, decode_device_to_sfu, decode_sfu_to_device, encode_device_to_device,
    encode_device_to_sfu, encode_sfu_to_device, DeviceToDeviceBody, DeviceToDeviceMessage,
    DeviceToSfuMessage, MrpHeader, MrpStream, SfuToDeviceMessage,
};
use communicate_rtc::sfu_proto::{
    build_sfu_auth_header, decode_join_response_json, decode_peek_response_json,
    encode_join_request_json, encode_join_response_json, sfu_participants_url, sha256_hex,
    split_ssrc, ssrc_for_demux_layer, GroupMemberInfo, GroupMemberMap, JoinRequest, JoinResponse,
    PeekDeviceInfo, SfuClientStatus, LAYER_AUDIO, LAYER_DATA, LAYER_VIDEO_BASE,
};
use communicate_rtc::sfu_session::{SfuEvent, SfuSession, SFU_PT_DATA, SFU_PT_PCM16};
use communicate_rtc::sfu_stun::{build_ice_binding_success, parse_stun_binding_request_tx};
use communicate_rtc::signal_call::generate_ephemeral_x25519;

type TestResult = Result<(), Box<dyn Error>>;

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

#[test]
fn sfu_join_v2_proto_peek_ssrc_routing_and_member_map() -> TestResult {
    assert_eq!(
        sfu_participants_url("https://sfu.voip.signal.org/"),
        "https://sfu.voip.signal.org/v2/conference/participants"
    );
    let auth = build_sfu_auth_header(b"alice-uuid:secret-token").ok_or("missing auth")?;
    assert!(auth.starts_with("Basic "));
    assert!(build_sfu_auth_header(&[]).is_none());

    let demux = 0x1234_5670u32;
    assert_eq!(split_ssrc(ssrc_for_demux_layer(demux, LAYER_AUDIO)), (demux, LAYER_AUDIO));
    assert_eq!(split_ssrc(ssrc_for_demux_layer(demux, LAYER_DATA)), (demux, LAYER_DATA));
    assert_eq!(
        split_ssrc(ssrc_for_demux_layer(demux, LAYER_VIDEO_BASE)),
        (demux, LAYER_VIDEO_BASE)
    );

    let req = JoinRequest {
        ice_ufrag: "ufrag123".to_owned(),
        ice_pwd: "pwd123456789012345678901".to_owned(),
        dhe_public_key: [0xAB; 32],
        hkdf_extra_info: vec![0x01, 0x02, 0x03],
        requires_svc: false,
        admin_passkey: None,
    };
    let req_json = String::from_utf8(encode_join_request_json(&req))?;
    assert!(req_json.contains("\"iceUfrag\":\"ufrag123\""));
    assert!(req_json.contains("\"dhePublicKey\":"));
    assert!(req_json.contains("\"hkdfExtraInfo\":\"010203\""));

    let addr: SocketAddr = "127.0.0.1:4433".parse()?;
    let resp = JoinResponse {
        era_id: "era-abc-123".to_owned(),
        demux_id: 0x0010_0020,
        udp_addresses: vec![addr],
        tcp_addresses: vec![],
        tls_addresses: vec![addr],
        tls_hostname: Some("sfu.voip.signal.org".to_owned()),
        server_ice_ufrag: "srvUfrag".to_owned(),
        server_ice_pwd: "srvPwd987654321098765432".to_owned(),
        server_dhe_public_key: [0xCD; 32],
        call_creator: Some("deadbeef".to_owned()),
        client_status: SfuClientStatus::Active,
    };
    let decoded = decode_join_response_json(&encode_join_response_json(&resp))?;
    assert_eq!(decoded, resp);

    let ct = b"zkgroup-uuid-ciphertext-bob".to_vec();
    let opaque = sha256_hex(&ct);
    let peek_json = format!(
        r#"{{"conferenceId":"era-1","maxDevices":40,"creator":"{opaque}","participants":[{{"demuxId":32,"opaqueUserId":"{opaque}","requiresSvc":false}}]}}"#
    );
    let peek = decode_peek_response_json(peek_json.as_bytes())?;
    assert_eq!(peek.era_id.as_deref(), Some("era-1"));
    assert_eq!(peek.devices.len(), 1);

    let mut map = GroupMemberMap::new();
    let bob_aci = [0x42u8; 16];
    map.set_members(&[GroupMemberInfo { aci_uuid: bob_aci, uuid_ciphertext: ct }]);
    map.upsert_participant(32, Some(opaque));
    assert_eq!(map.participant(32).and_then(|p| p.aci_uuid), Some(bob_aci));

    assert!(decode_join_response_json(b"{not-json").is_err());
    assert!(decode_peek_response_json(&[0xFF, 0xFE, 0x00]).is_err());
    Ok(())
}

#[test]
fn sfu_dhe_srtp_hop_encryption_replay_and_roc_rollover() -> TestResult {
    let (cli_sec, cli_pub) = generate_ephemeral_x25519();
    let (srv_sec, srv_pub) = generate_ephemeral_x25519();
    let extra = b"extra-hkdf-context";

    let cli_keys = derive_sfu_hop_keys(&cli_sec, &srv_pub, extra)?;
    let srv_keys = derive_sfu_hop_keys(&srv_sec, &cli_pub, extra)?;
    assert_eq!(cli_keys, srv_keys);
    assert!(derive_sfu_hop_keys(&cli_sec, &[0u8; 32], extra).is_err());

    let mut client = SfuSrtpHop::new_client(&cli_keys);
    let mut server = SfuSrtpHop::new_server(&srv_keys);

    let ssrc = ssrc_for_demux_layer(0x2000, LAYER_AUDIO);
    for (idx, seq) in [65534u16, 65535, 0, 1].into_iter().enumerate() {
        let hdr = encode_rtp_header(&RtpHeader {
            marker: false,
            payload_type: 111,
            sequence_number: seq,
            timestamp: (idx as u32) * 960,
            ssrc,
            header_len: 12,
        });
        let plain = format!("opus-pkt-{seq}").into_bytes();
        let protected = client.tx.protect_rtp(&hdr, &plain)?;
        assert_ne!(protected.get(12..), Some(plain.as_slice()));

        let mut tampered = protected.clone();
        if let Some(b) = tampered.get_mut(1) {
            *b ^= 0x01;
        }
        assert!(server.rx.unprotect_rtp(&tampered).is_err());

        let (rx_hdr, rx_plain) = server.rx.unprotect_rtp(&protected)?;
        assert_eq!(rx_hdr.sequence_number, seq);
        assert_eq!(rx_plain, plain);
        assert!(server.rx.unprotect_rtp(&protected).is_err());
    }
    Ok(())
}

#[test]
fn sfu_per_frame_ratcheting_e2ee_join_ratchet_and_leave_rekey() -> TestResult {
    let alice_demux = 0x0010;
    let bob_demux = 0x0020;
    let initial_secret = random_bytes_32();

    let mut alice = FrameCryptoContext::new(alice_demux, initial_secret);
    let mut bob = FrameCryptoContext::new(bob_demux, random_bytes_32());
    let mut charlie = FrameCryptoContext::new(0x0030, random_bytes_32());

    let (r0, s0) = alice.send_state();
    bob.add_receive_key(alice_demux, r0, s0);
    charlie.add_receive_key(alice_demux, r0, s0);

    let f1 = alice.encrypt_frame(b"hello-group-1")?;
    assert_eq!(bob.decrypt_frame(alice_demux, &f1)?, b"hello-group-1");
    assert!(bob.decrypt_frame(0x0090, &f1).is_err());

    let (r1, _s1) = alice.advance_send_ratchet();
    let (r2, _s2) = alice.advance_send_ratchet();
    assert_eq!(r1, 1);
    assert_eq!(r2, 2);
    let f2 = alice.encrypt_frame(b"after-join-ratchet")?;
    assert_eq!(bob.decrypt_frame(alice_demux, &f2)?, b"after-join-ratchet");

    let (r_new, s_new) = alice.reset_send_ratchet(random_bytes_32());
    assert_eq!(r_new, 0);
    bob.add_receive_key(alice_demux, r_new, s_new);

    let f3 = alice.encrypt_frame(b"post-charlie-secret")?;
    assert_eq!(bob.decrypt_frame(alice_demux, &f3)?, b"post-charlie-secret");
    assert!(charlie.decrypt_frame(alice_demux, &f3).is_err());
    Ok(())
}

#[test]
fn sfu_mrp_reliability_retransmit_ack_ooo_reassembly_and_proto() -> TestResult {
    let t0 = Instant::now();
    let mut tx = MrpStream::new();
    let mut rx = MrpStream::new();

    let s1 = tx.enqueue_send(b"pkt-1".to_vec(), t0)?;
    let s2 = tx.enqueue_send(b"pkt-2".to_vec(), t0)?;
    assert_eq!((s1, s2), (1, 2));
    assert_eq!(tx.pending_unacked_count(), 2);

    let initial = tx.poll_transmits(t0);
    assert_eq!(initial.len(), 2);
    let p0 = initial.first().ok_or("missing p0")?;
    let p1 = initial.get(1).ok_or("missing p1")?;

    assert!(tx.poll_transmits(t0 + Duration::from_millis(10)).is_empty());
    assert_eq!(tx.poll_transmits(t0 + Duration::from_millis(60)).len(), 2);

    assert!(rx.receive(&p1.0, p1.1.clone())?.is_empty());
    let d_in = rx.receive(&p0.0, p0.1.clone())?;
    assert_eq!(d_in, vec![b"pkt-1".to_vec(), b"pkt-2".to_vec()]);

    let ack = rx.take_ack().ok_or("missing ack")?;
    assert_eq!(ack.ack_num, Some(3));
    let _ = tx.receive(&ack, Vec::new())?;
    assert_eq!(tx.pending_unacked_count(), 0);

    let h1 = MrpHeader { seqnum: Some(3), ack_num: None, num_packets: Some(2) };
    let h2 = MrpHeader { seqnum: Some(4), ack_num: None, num_packets: None };
    assert!(rx.receive(&h1, b"partA-".to_vec())?.is_empty());
    assert_eq!(rx.receive(&h2, b"partB".to_vec())?, vec![b"partA-partB".to_vec()]);

    let sfu_msg = SfuToDeviceMessage {
        speaker_demux_id: Some(0x40),
        joined_or_left_devices: Some(vec![PeekDeviceInfo {
            demux_id: 0x40,
            opaque_user_id: Some("abcd".to_owned()),
            requires_svc: true,
        }]),
        current_demux_ids: Some(vec![0x20, 0x40]),
        removed: false,
        mrp_header: Some(MrpHeader { seqnum: Some(7), ack_num: None, num_packets: None }),
        content: Some(vec![1, 2, 3]),
    };
    assert_eq!(decode_sfu_to_device(&encode_sfu_to_device(&sfu_msg))?, sfu_msg);

    let d2s = DeviceToSfuMessage {
        leave: true,
        mrp_header: Some(MrpHeader { seqnum: None, ack_num: Some(8), num_packets: None }),
        content: None,
    };
    assert_eq!(decode_device_to_sfu(&encode_device_to_sfu(&d2s))?, d2s);

    let d2d = DeviceToDeviceMessage {
        group_id: vec![9, 8, 7],
        body: DeviceToDeviceBody::MediaKey {
            ratchet_counter: 3,
            secret: [0x55; 32],
            demux_id: 0x20,
        },
    };
    assert_eq!(decode_device_to_device(&encode_device_to_device(&d2d))?, d2d);
    Ok(())
}

#[test]
fn sfu_multi_speaker_pcm_mixer_and_audio_router() -> TestResult {
    let spk1 = [10_000i16, 25_000, -25_000, 0];
    let spk2 = [5_000i16, 20_000, -20_000, 1234];
    let spk3 = [-2_000i16, 1_000, -1_000, -234];
    let mixed = mix_pcm16_streams(&[&spk1, &spk2, &spk3]);
    assert_eq!(mixed, vec![13_000, i16::MAX, i16::MIN, 1_000]);

    let now = Instant::now();
    let mut router = ParticipantAudioRouter::new();
    let f1 = pcm16_to_le_bytes(&[1000i16; 960]);
    let f2 = pcm16_to_le_bytes(&[2000i16; 960]);
    for seq in 1u16..=3 {
        router.push_frame(0x20, seq, i64::from(seq) * 20, true, f1.clone(), now);
        router.push_frame(0x30, seq, i64::from(seq) * 20, true, f2.clone(), now);
    }
    let pulled = router.pull_mixed(now).ok_or("missing mixed pcm")?;
    let packed = pack_pulled_sfu_audio(&pulled);
    assert_eq!(packed.first(), Some(&SFU_AUDIO_TAG_MIXED_PCM));
    let PulledSfuAudio::MixedPcm16(bytes) = pulled else {
        return Err("expected MixedPcm16".into());
    };
    let samples = le_bytes_to_pcm16(&bytes);
    assert_eq!(samples.len(), 960);
    assert_eq!(samples.first(), Some(&3000));

    let mut opus_router = ParticipantAudioRouter::new();
    for seq in 1u16..=3 {
        opus_router.push_frame(0x40, seq, i64::from(seq) * 20, false, vec![0xFC, seq as u8], now);
    }
    let batch = opus_router.pull_mixed(now).ok_or("missing opus batch")?;
    let batch_packed = pack_pulled_sfu_audio(&batch);
    assert_eq!(batch_packed.first(), Some(&SFU_AUDIO_TAG_OPUS_BATCH));
    assert_eq!(batch_packed.get(1), Some(&1));
    Ok(())
}

#[test]
fn mock_udp_sfu_loopback_join_audio_mixing_and_leave() -> TestResult {
    let sfu_sock = UdpSocket::bind("127.0.0.1:0")?;
    sfu_sock.set_nonblocking(true)?;
    let sfu_addr = sfu_sock.local_addr()?;

    let (srv_sec, srv_pub) = generate_ephemeral_x25519();
    let local_demux = 0x0010u32;
    let peer_a_demux = 0x0020u32;
    let peer_b_demux = 0x0030u32;

    let session = SfuSession::create("local-aci".to_owned(), vec![1, 2, 3, 4], true)?;
    let (_auth, join_req_bytes) = session.build_join_request(b"local-aci:zkgroup-proof-token")?;
    assert!(!join_req_bytes.is_empty());

    let hop_keys =
        derive_sfu_hop_keys(&srv_sec, session.dhe_public_key(), session.hkdf_extra_info())?;

    let join_resp = JoinResponse {
        era_id: "era-loopback-1".to_owned(),
        demux_id: local_demux,
        udp_addresses: vec![sfu_addr],
        tcp_addresses: vec![],
        tls_addresses: vec![],
        tls_hostname: None,
        server_ice_ufrag: "mockSfuU".to_owned(),
        server_ice_pwd: "mockSfuPwd01234567890123".to_owned(),
        server_dhe_public_key: srv_pub,
        call_creator: None,
        client_status: SfuClientStatus::Active,
    };

    let stop_sfu = Arc::new(AtomicBool::new(false));
    let client_audio_received = Arc::new(AtomicBool::new(false));
    let leave_received = Arc::new(AtomicBool::new(false));

    let stop_bg = Arc::clone(&stop_sfu);
    let audio_rx_bg = Arc::clone(&client_audio_received);
    let leave_rx_bg = Arc::clone(&leave_received);

    let sfu_thread = thread::spawn(move || {
        let mut srv_hop = SfuSrtpHop::new_server(&hop_keys);
        let mut peer_a_fc = FrameCryptoContext::new(peer_a_demux, random_bytes_32());
        let mut peer_b_fc = FrameCryptoContext::new(peer_b_demux, random_bytes_32());
        let mut injected = false;
        let mut buf = [0u8; 2048];
        let mut srv_seq = 1u16;

        while !stop_bg.load(Ordering::Acquire) {
            if let Ok((n, from)) = sfu_sock.recv_from(&mut buf) {
                let Some(pkt) = buf.get(..n) else { continue };
                if let Some(tx_id) = parse_stun_binding_request_tx(pkt) {
                    let resp = build_ice_binding_success(&tx_id, from, "mockSfuPwd01234567890123");
                    let _ = sfu_sock.send_to(&resp, from);
                    if !injected {
                        injected = true;
                        inject_mock_sfu_traffic(
                            &sfu_sock,
                            from,
                            &mut srv_hop,
                            &mut srv_seq,
                            peer_a_demux,
                            &mut peer_a_fc,
                            peer_b_demux,
                            &mut peer_b_fc,
                        );
                    }
                } else if let Ok((hdr, pt)) = srv_hop.rx.unprotect_rtp(pkt) {
                    let (src_demux, layer) = split_ssrc(hdr.ssrc);
                    if layer == LAYER_AUDIO && src_demux == local_demux {
                        if let Ok(plain) = peer_a_fc.decrypt_frame(local_demux, &pt) {
                            if plain == b"client-opus-frame" {
                                audio_rx_bg.store(true, Ordering::Release);
                            }
                        }
                    } else if layer == LAYER_DATA {
                        if let Ok(d2d) = decode_device_to_device(&pt) {
                            match d2d.body {
                                DeviceToDeviceBody::MediaKey {
                                    ratchet_counter,
                                    secret,
                                    demux_id,
                                } => {
                                    peer_a_fc.add_receive_key(demux_id, ratchet_counter, secret);
                                }
                                DeviceToDeviceBody::Leaving { .. } => {
                                    leave_rx_bg.store(true, Ordering::Release);
                                }
                                DeviceToDeviceBody::Heartbeat { .. } => {}
                            }
                        } else if let Ok(d2s) = decode_device_to_sfu(&pt) {
                            if d2s.leave {
                                leave_rx_bg.store(true, Ordering::Release);
                            }
                        }
                    }
                }
            } else {
                thread::sleep(Duration::from_millis(5));
            }
        }
    });

    session.apply_join_response(&encode_join_response_json(&join_resp), None)?;
    assert!(wait_until(Duration::from_secs(3), || session.is_joined()));

    for _ in 0..5 {
        session.push_audio(b"client-opus-frame".to_vec(), false)?;
        thread::sleep(Duration::from_millis(15));
    }
    assert!(wait_until(Duration::from_secs(3), || client_audio_received.load(Ordering::Acquire)));

    let mut got_mixed = false;
    let deadline = Instant::now() + Duration::from_secs(3);
    while Instant::now() < deadline {
        if let Some(PulledSfuAudio::MixedPcm16(bytes)) = session.pull_mixed_audio() {
            let samples = le_bytes_to_pcm16(&bytes);
            if samples.len() == 960 && samples.first() == Some(&2000) {
                got_mixed = true;
                break;
            }
        }
        thread::sleep(Duration::from_millis(10));
    }
    assert!(got_mixed, "expected mixed PCM16 sample 2000 (1200 + 800)");

    session.leave();
    assert!(wait_until(Duration::from_secs(3), || leave_received.load(Ordering::Acquire)));

    let mut events = Vec::new();
    while let Some(ev) = session.poll_event() {
        events.push(ev);
    }
    assert!(events.iter().any(|e| matches!(e, SfuEvent::Joined { demux_id: 0x0010, .. })));
    assert!(events.iter().any(|e| matches!(e, SfuEvent::ParticipantsChanged { count: 2 })));
    assert!(events.iter().any(|e| matches!(e, SfuEvent::SpeakerChanged { demux_id: 0x0020 })));
    assert!(events.iter().any(|e| matches!(e, SfuEvent::Left { .. })));

    session.close();
    stop_sfu.store(true, Ordering::Release);
    let _ = sfu_thread.join();
    Ok(())
}

#[allow(clippy::too_many_arguments)]
fn inject_mock_sfu_traffic(
    sfu_sock: &UdpSocket,
    from: SocketAddr,
    srv_hop: &mut SfuSrtpHop,
    srv_seq: &mut u16,
    peer_a_demux: u32,
    peer_a_fc: &mut FrameCryptoContext,
    peer_b_demux: u32,
    peer_b_fc: &mut FrameCryptoContext,
) {
    let roster = encode_sfu_to_device(&SfuToDeviceMessage {
        speaker_demux_id: Some(peer_a_demux),
        joined_or_left_devices: Some(vec![
            PeekDeviceInfo { demux_id: peer_a_demux, opaque_user_id: None, requires_svc: false },
            PeekDeviceInfo { demux_id: peer_b_demux, opaque_user_id: None, requires_svc: false },
        ]),
        ..Default::default()
    });
    let hdr = encode_rtp_header(&RtpHeader {
        marker: true,
        payload_type: SFU_PT_DATA,
        sequence_number: *srv_seq,
        timestamp: 0,
        ssrc: ssrc_for_demux_layer(0, LAYER_DATA),
        header_len: 12,
    });
    *srv_seq += 1;
    if let Ok(srtp) = srv_hop.tx.protect_rtp(&hdr, &roster) {
        let _ = sfu_sock.send_to(&srtp, from);
    }

    for (demux, fc) in [(peer_a_demux, &*peer_a_fc), (peer_b_demux, &*peer_b_fc)] {
        let (rc, sec) = fc.send_state();
        let mk = encode_device_to_device(&DeviceToDeviceMessage {
            group_id: vec![1, 2, 3, 4],
            body: DeviceToDeviceBody::MediaKey {
                ratchet_counter: rc,
                secret: sec,
                demux_id: demux,
            },
        });
        let hdr = encode_rtp_header(&RtpHeader {
            marker: true,
            payload_type: SFU_PT_DATA,
            sequence_number: *srv_seq,
            timestamp: 0,
            ssrc: ssrc_for_demux_layer(demux, LAYER_DATA),
            header_len: 12,
        });
        *srv_seq += 1;
        if let Ok(srtp) = srv_hop.tx.protect_rtp(&hdr, &mk) {
            let _ = sfu_sock.send_to(&srtp, from);
        }
    }

    let pcm_a = pcm16_to_le_bytes(&[1200i16; 960]);
    let pcm_b = pcm16_to_le_bytes(&[800i16; 960]);
    for fseq in 1u16..=3 {
        for (demux, fc, pcm) in
            [(peer_a_demux, &mut *peer_a_fc, &pcm_a), (peer_b_demux, &mut *peer_b_fc, &pcm_b)]
        {
            if let Ok(e2ee) = fc.encrypt_frame(pcm) {
                let hdr = encode_rtp_header(&RtpHeader {
                    marker: false,
                    payload_type: SFU_PT_PCM16,
                    sequence_number: fseq,
                    timestamp: u32::from(fseq) * 960,
                    ssrc: ssrc_for_demux_layer(demux, LAYER_AUDIO),
                    header_len: 12,
                });
                if let Ok(srtp) = srv_hop.tx.protect_rtp(&hdr, &e2ee) {
                    let _ = sfu_sock.send_to(&srtp, from);
                }
            }
        }
    }
}
