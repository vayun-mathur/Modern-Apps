#![forbid(unsafe_code)]
//! End-to-end pure-Rust WebRTC tests: loopback `str0m` ↔ `str0m` UDP calls (Opus + PCMU +
//! RFC 4733 DTMF + `dimpl` DTLS 1.2 + SRTP), STUN Binding, G.711 + 48↔8 kHz resampling,
//! adaptive jitter buffer + PLC, and malformed packet/SDP safety.

use std::net::{Ipv4Addr, SocketAddr, UdpSocket};
use std::thread;
use std::time::{Duration, Instant};

use communicate_rtc::cert::generate_self_signed_p256_cert;
use communicate_rtc::dtmf::{char_to_dtmf_event, dtmf_event_to_char};
use communicate_rtc::engine::{NegotiatedCodec, PulledAudio, RtcAudioSession, SessionConfig};
use communicate_rtc::g711::{
    decode_alaw, decode_alaw_sample, decode_ulaw, decode_ulaw_sample, downsample_48k_to_8k,
    encode_alaw, encode_alaw_sample, encode_ulaw, encode_ulaw_sample, le_bytes_to_pcm16,
    pcm16_to_le_bytes, upsample_8k_to_48k, FRAME_SAMPLES_48K, FRAME_SAMPLES_8K,
};
use communicate_rtc::jitter::{
    AdaptiveJitterBuffer, FrameCodec, PcmPlc, PopOutcome, MAX_QUEUE_FRAMES, MAX_TARGET_FRAMES,
    MIN_TARGET_FRAMES,
};
use communicate_rtc::stun::{
    build_binding_request, gather_srflx, parse_binding_response, parse_stun_server_host_port,
};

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

fn loopback_config(allowed: Option<Vec<NegotiatedCodec>>) -> SessionConfig {
    SessionConfig {
        stun_urls: Vec::new(),
        loopback_only: true,
        allowed_codecs: allowed,
        enable_video: false,
        allowed_video_codecs: None,
    }
}

#[test]
fn self_signed_p256_cert_generates_unique_der() {
    let c1 = generate_self_signed_p256_cert();
    let c2 = generate_self_signed_p256_cert();
    assert!(c1.is_some());
    assert!(c2.is_some());
    if let (Some(a), Some(b)) = (c1, c2) {
        assert!(!a.certificate.is_empty());
        assert!(!a.private_key.is_empty());
        assert_ne!(a.certificate, b.certificate);
        assert_ne!(a.private_key, b.private_key);
    }
}

#[test]
fn loopback_udp_opus_and_dtmf_roundtrip() {
    let offerer = RtcAudioSession::start(loopback_config(None));
    let answerer = RtcAudioSession::start(loopback_config(None));
    assert!(offerer.is_ok() && answerer.is_ok());
    let (Ok(offerer), Ok(answerer)) = (offerer, answerer) else {
        return;
    };

    let offer_sdp = offerer.create_offer();
    assert!(offer_sdp.is_ok());
    let Ok(offer_sdp) = offer_sdp else { return };
    assert!(offer_sdp.contains("UDP/TLS/RTP/SAVPF"));
    assert!(offer_sdp.contains("opus/48000/2"));
    assert!(offer_sdp.contains("PCMU/8000"));
    assert!(offer_sdp.contains("PCMA/8000"));
    assert!(offer_sdp.contains("telephone-event/48000"));
    assert!(offer_sdp.contains("a=candidate:"));

    let answer_sdp = answerer.set_remote_offer_create_answer(offer_sdp);
    assert!(answer_sdp.is_ok());
    let Ok(answer_sdp) = answer_sdp else { return };
    assert!(offerer.set_remote_answer(answer_sdp).is_ok());

    assert!(
        wait_until(Duration::from_secs(5), || {
            offerer.is_connected() && answerer.is_connected()
        }),
        "ICE + dimpl DTLS 1.2 handshake did not complete over loopback UDP"
    );
    assert_eq!(offerer.negotiated_codec(), NegotiatedCodec::Opus);
    assert_eq!(answerer.negotiated_codec(), NegotiatedCodec::Opus);

    // Send 8 synthetic Opus frames offerer -> answerer and verify SRTP round-trip.
    let sent_payloads: Vec<Vec<u8>> =
        (0u8..8).map(|i| vec![0xF8, 0xFF, 0xFE, 0x10 + i, 0x20 + i, 0x30 + i]).collect();
    for payload in &sent_payloads {
        assert!(offerer.push_outgoing_audio(payload.clone(), false).is_ok());
        thread::sleep(Duration::from_millis(20));
    }

    let mut received_opus = Vec::new();
    let got_audio = wait_until(Duration::from_secs(3), || {
        for _ in 0..16 {
            match answerer.pull_incoming_audio() {
                Some(PulledAudio::Opus(bytes)) => received_opus.push(bytes),
                Some(PulledAudio::MissingOpus | PulledAudio::Pcm48(_)) | None => break,
            }
        }
        received_opus.len() >= 4
    });
    assert!(got_audio, "expected >=4 SRTP Opus frames, got {}", received_opus.len());
    for pkt in &received_opus {
        assert!(sent_payloads.contains(pkt), "unexpected payload: {pkt:?}");
    }

    // RFC 4733 DTMF round-trip ("15*#") offerer -> answerer.
    assert!(offerer.send_dtmf("15*#").is_ok());
    let mut received_dtmf = Vec::new();
    let got_dtmf = wait_until(Duration::from_secs(3), || {
        received_dtmf.extend(answerer.take_received_dtmf());
        received_dtmf.len() >= 4
    });
    assert!(got_dtmf, "expected 4 DTMF digits, received: {received_dtmf:?}");
    assert_eq!(received_dtmf.get(..4), Some([1u8, 5, 10, 11].as_slice()));

    // Verify mute suppresses outgoing audio.
    offerer.set_muted(true);
    let marker_payload = vec![0xF8, 0xAA, 0xBB, 0xCC, 0xDD];
    for _ in 0..5 {
        assert!(offerer.push_outgoing_audio(marker_payload.clone(), false).is_ok());
        thread::sleep(Duration::from_millis(15));
    }
    thread::sleep(Duration::from_millis(100));
    for _ in 0..16 {
        match answerer.pull_incoming_audio() {
            Some(PulledAudio::Opus(bytes)) => {
                assert_ne!(bytes, marker_payload, "muted sender must not transmit audio");
            }
            Some(PulledAudio::MissingOpus | PulledAudio::Pcm48(_)) | None => break,
        }
    }

    offerer.close();
    answerer.close();
}

#[test]
fn loopback_udp_pcmu_pcm48_and_dtmf_roundtrip() {
    let pcmu_only = Some(vec![NegotiatedCodec::Pcmu]);
    let offerer = RtcAudioSession::start(loopback_config(pcmu_only.clone()));
    let answerer = RtcAudioSession::start(loopback_config(pcmu_only));
    assert!(offerer.is_ok() && answerer.is_ok());
    let (Ok(offerer), Ok(answerer)) = (offerer, answerer) else {
        return;
    };

    let offer_res = offerer.create_offer();
    assert!(offer_res.is_ok(), "create_offer failed: {offer_res:?}");
    let Ok(offer_sdp) = offer_res else { return };
    let answer_res = answerer.set_remote_offer_create_answer(offer_sdp);
    assert!(answer_res.is_ok(), "create_answer failed: {answer_res:?}");
    let Ok(answer_sdp) = answer_res else { return };
    assert!(offerer.set_remote_answer(answer_sdp).is_ok());

    assert!(wait_until(Duration::from_secs(5), || {
        offerer.is_connected() && answerer.is_connected()
    }));
    assert_eq!(offerer.negotiated_codec(), NegotiatedCodec::Pcmu);
    assert_eq!(answerer.negotiated_codec(), NegotiatedCodec::Pcmu);

    // Push 10 frames of a 500 Hz 48 kHz mono sine wave; Rust resamples 48->8 kHz, encodes
    // PCMU, encrypts via SRTP, decrypts, decodes PCMU, and upsamples 8->48 kHz.
    for frame_idx in 0..10usize {
        let mut pcm48 = Vec::with_capacity(FRAME_SAMPLES_48K);
        for s in 0..FRAME_SAMPLES_48K {
            let t = ((frame_idx * FRAME_SAMPLES_48K + s) as f32) / 48_000.0;
            let v = (f32::sin(2.0 * std::f32::consts::PI * 500.0 * t) * 12_000.0) as i16;
            pcm48.push(v);
        }
        assert!(offerer.push_outgoing_audio(pcm16_to_le_bytes(&pcm48), true).is_ok());
        thread::sleep(Duration::from_millis(20));
    }

    let mut received_pcm_frames = Vec::new();
    let got_pcm = wait_until(Duration::from_secs(3), || {
        if let Some(PulledAudio::Pcm48(bytes)) = answerer.pull_incoming_audio() {
            if bytes.len() == FRAME_SAMPLES_48K * 2 {
                let pcm = le_bytes_to_pcm16(&bytes);
                if pcm.iter().any(|&s| s != 0) {
                    received_pcm_frames.push(pcm);
                }
            }
        }
        received_pcm_frames.len() >= 4
    });
    assert!(got_pcm, "expected >=4 decoded PCMU->48k PCM frames");
    let peak = received_pcm_frames.iter().flatten().map(|s| i32::from(*s).abs()).max().unwrap_or(0);
    assert!(peak > 6_000, "decoded PCMU sine wave should retain strong amplitude, got peak={peak}");

    // RFC 4733 8 kHz DTMF round-trip on PCMU call.
    assert!(offerer.send_dtmf("90").is_ok());
    let mut rx_dtmf = Vec::new();
    assert!(wait_until(Duration::from_secs(3), || {
        rx_dtmf.extend(answerer.take_received_dtmf());
        rx_dtmf.len() >= 2
    }));
    assert_eq!(rx_dtmf.get(..2), Some([9u8, 0].as_slice()));

    offerer.close();
    answerer.close();
}

#[test]
fn g711_ulaw_alaw_and_resample_roundtrip() {
    // Edge values must not overflow or panic.
    for sample in [i16::MIN, -16_384, -1_024, -1, 0, 1, 1_024, 16_384, i16::MAX] {
        let u = decode_ulaw_sample(encode_ulaw_sample(sample));
        let a = decode_alaw_sample(encode_alaw_sample(sample));
        if i32::from(sample).abs() > 256 {
            assert_eq!(sample.signum(), u.signum());
            assert_eq!(sample.signum(), a.signum());
        }
    }

    // 400 Hz tone at 8 kHz: verify SNR > 30 dB for both μ-law and A-law.
    let pcm8: Vec<i16> = (0..FRAME_SAMPLES_8K)
        .map(|i| {
            let t = (i as f64) / 8_000.0;
            (f64::sin(2.0 * std::f64::consts::PI * 400.0 * t) * 16_000.0) as i16
        })
        .collect();
    let dec_u = decode_ulaw(&encode_ulaw(&pcm8));
    let dec_a = decode_alaw(&encode_alaw(&pcm8));
    assert_eq!(dec_u.len(), FRAME_SAMPLES_8K);
    assert_eq!(dec_a.len(), FRAME_SAMPLES_8K);

    let snr_db = |orig: &[i16], rec: &[i16]| -> f64 {
        let sig: f64 = orig.iter().map(|&s| f64::from(s).powi(2)).sum();
        let err: f64 =
            orig.iter().zip(rec.iter()).map(|(&a, &b)| (f64::from(a) - f64::from(b)).powi(2)).sum();
        10.0 * (sig / err.max(1.0)).log10()
    };
    assert!(snr_db(&pcm8, &dec_u) > 30.0);
    assert!(snr_db(&pcm8, &dec_a) > 30.0);

    // 48 kHz -> 8 kHz -> 48 kHz multi-frame round-trip.
    let pcm48: Vec<i16> = (0..FRAME_SAMPLES_48K * 2)
        .map(|i| {
            let t = (i as f64) / 48_000.0;
            (f64::sin(2.0 * std::f64::consts::PI * 300.0 * t) * 10_000.0) as i16
        })
        .collect();
    let mut down = Vec::new();
    let mut up = Vec::new();
    let mut prev = 0i16;
    let mut reconstructed = Vec::new();
    for frame in pcm48.chunks_exact(FRAME_SAMPLES_48K) {
        downsample_48k_to_8k(frame, &mut down);
        assert_eq!(down.len(), FRAME_SAMPLES_8K);
        upsample_8k_to_48k(&down, &mut prev, &mut up);
        assert_eq!(up.len(), FRAME_SAMPLES_48K);
        reconstructed.extend_from_slice(&up);
    }
    assert_eq!(reconstructed.len(), pcm48.len());
    let peak = reconstructed.iter().map(|&s| i32::from(s).abs()).max().unwrap_or(0);
    assert!(peak > 9_000 && peak < 11_000, "unexpected resampled peak {peak}");
}

#[test]
fn adaptive_jitter_buffer_reorder_wrap_loss_and_burst() {
    let mut jb = AdaptiveJitterBuffer::new();
    assert_eq!(jb.target_frames(), MIN_TARGET_FRAMES);
    assert_eq!(jb.target_delay_ms(), 40);

    // Reordering across 16-bit sequence wraparound (65534, 65535, 0, 1).
    jb.push(65_534, 0, FrameCodec::Opus, vec![1]);
    assert_eq!(jb.pop(), PopOutcome::Buffering);
    jb.push(0, 40, FrameCodec::Opus, vec![3]);
    jb.push(65_535, 25, FrameCodec::Opus, vec![2]);
    jb.push(1, 60, FrameCodec::Opus, vec![4]);

    for expected in [1u8, 2, 3, 4] {
        let popped = jb.pop();
        assert_eq!(
            popped,
            PopOutcome::Packet(communicate_rtc::jitter::BufferedPacket {
                codec: FrameCodec::Opus,
                payload: vec![expected],
            })
        );
    }

    // Missing packet triggers Missing outcome, then next packet plays cleanly.
    jb.push(3, 100, FrameCodec::Opus, vec![6]); // seq 2 missing
    assert_eq!(jb.pop(), PopOutcome::Missing);
    assert_eq!(jb.concealed_frames(), 1);
    assert_eq!(
        jb.pop(),
        PopOutcome::Packet(communicate_rtc::jitter::BufferedPacket {
            codec: FrameCodec::Opus,
            payload: vec![6],
        })
    );

    // Late packet for already-played slot is dropped.
    jb.push(2, 120, FrameCodec::Opus, vec![5]);
    assert_eq!(jb.dropped_late(), 1);

    // High network jitter adapts playout delay upward within 40..=200 ms.
    let mut jb_high = AdaptiveJitterBuffer::new();
    for i in 0u16..30 {
        let jitter_spike = if i % 2 == 0 { 0 } else { 140 };
        jb_high.push(i, i64::from(i) * 20 + jitter_spike, FrameCodec::Opus, vec![0]);
    }
    assert!(jb_high.target_frames() > MIN_TARGET_FRAMES);
    assert!(jb_high.target_frames() <= MAX_TARGET_FRAMES);
    assert!(jb_high.len() <= MAX_QUEUE_FRAMES);
    assert!(jb_high.dropped_overflow() > 0);

    // Smooth fade-out PLC decays monotonically to silence after 5 losses.
    let mut plc = PcmPlc::new(16);
    plc.observe_valid(&[10_000i16; 16]);
    let mut prev_energy = i64::MAX;
    for _ in 0..5 {
        let f = plc.conceal();
        let energy: i64 = f.iter().map(|&s| i64::from(s).abs()).sum();
        assert!(energy < prev_energy);
        assert!(energy > 0);
        prev_energy = energy;
    }
    let sixth = plc.conceal();
    assert!(sixth.iter().all(|&s| s == 0));
}

#[test]
fn stun_local_udp_binding_and_malformed_safety() {
    assert_eq!(
        parse_stun_server_host_port("stun:stun.l.google.com:19302"),
        Some("stun.l.google.com:19302".to_owned())
    );
    assert_eq!(
        parse_stun_server_host_port("stun:stun.example.com"),
        Some("stun.example.com:3478".to_owned())
    );
    assert_eq!(parse_stun_server_host_port(""), None);

    // Spin up a mock RFC 5389 STUN server on loopback and verify XOR-MAPPED-ADDRESS round-trip.
    let server_res = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0));
    assert!(server_res.is_ok(), "failed to bind mock STUN server");
    let Ok(server) = server_res else { return };
    let Ok(server_addr) = server.local_addr() else {
        return;
    };
    let _ = server.set_read_timeout(Some(Duration::from_secs(2)));
    let expected_mapped = SocketAddr::from((Ipv4Addr::new(203, 0, 113, 42), 54_321));

    let server_thread = thread::spawn(move || {
        let mut req = [0u8; 256];
        if let Ok((n, client)) = server.recv_from(&mut req) {
            if n >= 20 {
                let mut resp = [0u8; 32];
                resp[0..2].copy_from_slice(&0x0101u16.to_be_bytes());
                resp[2..4].copy_from_slice(&12u16.to_be_bytes());
                resp[4..8].copy_from_slice(&0x2112_A442u32.to_be_bytes());
                resp[8..20].copy_from_slice(&req[8..20]);
                // XOR-MAPPED-ADDRESS attribute (type 0x0020, len 8)
                resp[20..22].copy_from_slice(&0x0020u16.to_be_bytes());
                resp[22..24].copy_from_slice(&8u16.to_be_bytes());
                resp[24] = 0;
                resp[25] = 0x01; // IPv4
                let xport = 54_321u16 ^ 0x2112u16;
                resp[26..28].copy_from_slice(&xport.to_be_bytes());
                let xip = u32::from(Ipv4Addr::new(203, 0, 113, 42)) ^ 0x2112_A442u32;
                resp[28..32].copy_from_slice(&xip.to_be_bytes());
                let _ = server.send_to(&resp, client);
            }
        }
    });

    let Ok(client_sock) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) else {
        return;
    };
    let gathered =
        gather_srflx(&client_sock, &[format!("stun:{server_addr}")], Duration::from_secs(1));
    let _ = server_thread.join();
    assert_eq!(gathered, Some(expected_mapped));

    // Malformed / truncated / wrong-txid STUN packets must return None cleanly (zero panics).
    let tx_id = [0x11u8; 12];
    let req = build_binding_request(&tx_id);
    assert_eq!(parse_binding_response(&req, &tx_id), None);
    assert_eq!(parse_binding_response(&[], &tx_id), None);
    assert_eq!(parse_binding_response(&[0xFF; 5], &tx_id), None);
    assert_eq!(
        parse_binding_response(
            &[0x01, 0x01, 0xFF, 0xFF, 0x21, 0x12, 0xA4, 0x42, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
            &tx_id
        ),
        None
    );
}

#[test]
fn malformed_sdp_and_garbage_udp_never_panic() {
    let session_res = RtcAudioSession::start(loopback_config(None));
    assert!(session_res.is_ok(), "session start failed");
    let Ok(session) = session_res else { return };

    // Invalid SDP answer before offer, invalid remote offers, invalid candidates.
    assert!(session.set_remote_answer("not valid sdp".to_owned()).is_err());
    assert!(session.set_remote_offer_create_answer(String::new()).is_err());
    assert!(session.set_remote_offer_create_answer("v=0\r\nm=audio bogus".to_owned()).is_err());
    assert!(session.add_ice_candidate("candidate:garbage!!!".to_owned()).is_err());

    // Create a valid offer, then feed garbage answer and garbage UDP packets to its socket.
    let offer_res = session.create_offer();
    assert!(offer_res.is_ok(), "create_offer failed");
    let Ok(offer) = offer_res else { return };
    assert!(session.set_remote_answer("v=0\r\ngarbage".to_owned()).is_err());

    // Extract bound port from SDP candidate line and blast malformed packets at it.
    if let Some(cand_line) = offer.lines().find(|l| l.starts_with("a=candidate:")) {
        let parts: Vec<&str> = cand_line.split_whitespace().collect();
        if let (Some(ip), Some(port_s)) = (parts.get(4), parts.get(5)) {
            if let Ok(target) = format!("{ip}:{port_s}").parse::<SocketAddr>() {
                if let Ok(attacker) = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)) {
                    for pkt in [
                        &[][..],
                        &[0u8; 1],
                        &[0xFFu8; 12],
                        &[0x80u8, 0x6F, 0x00, 0x01],
                        &[0x16u8, 0xFE, 0xFD, 0x00, 0x00, 0x00],
                        &[0x00u8; 1500],
                    ] {
                        let _ = attacker.send_to(pkt, target);
                    }
                }
            }
        }
    }
    thread::sleep(Duration::from_millis(50));
    assert!(!session.is_connected());

    // DTMF character mapping sanity.
    for (ch, code) in [('0', 0), ('9', 9), ('*', 10), ('#', 11), ('a', 12), ('D', 15)] {
        assert_eq!(char_to_dtmf_event(ch), Some(code));
        assert_eq!(dtmf_event_to_char(code), Some(ch.to_ascii_uppercase()));
    }
    assert_eq!(char_to_dtmf_event('x'), None);

    session.close();
}
