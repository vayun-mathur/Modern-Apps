#![forbid(unsafe_code)]
//! End-to-end pure-Rust WebRTC video tests: loopback `str0m` ↔ `str0m` audio + H.264 Constrained
//! Baseline (STAP-A SPS/PPS + FU-A multi-MTU IDR + P-frame + CVO rotation + RTCP PLI round-trip +
//! TWCC/BWE), VP8 multi-packet round-trip, trickle ICE, and video helper/wire-format safety.

use std::thread;
use std::time::{Duration, Instant};

use communicate_rtc::engine::{NegotiatedCodec, PulledAudio, RtcAudioSession, SessionConfig};
use communicate_rtc::video::{
    annex_b_has_idr, degrees_to_orientation, orientation_to_degrees, pack_video_frame,
    split_annex_b_nalus, unpack_video_frame, IncomingVideoQueue, NegotiatedVideoCodec, VideoFrame,
    VIDEO_QUEUE_CAPACITY,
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

fn video_loopback_config(allowed_video: Option<Vec<NegotiatedVideoCodec>>) -> SessionConfig {
    SessionConfig {
        stun_urls: Vec::new(),
        loopback_only: true,
        enable_video: true,
        allowed_video_codecs: allowed_video,
        ..SessionConfig::default()
    }
}

/// Build a synthetic Annex-B H.264 Constrained Baseline (`42e01f`) SPS + PPS + large IDR frame
/// (~3 KB so `H264Packetizer` must use STAP-A for SPS/PPS and FU-A fragmentation for IDR).
fn build_synthetic_h264_idr(payload_len: usize, seed: u8) -> Vec<u8> {
    let sps: [u8; 9] = [0x67, 0x42, 0xE0, 0x1F, 0xDA, 0x01, 0x40, 0x16, 0xE8];
    let pps: [u8; 4] = [0x68, 0xCE, 0x38, 0x80];
    let mut au = Vec::with_capacity(12 + sps.len() + pps.len() + 1 + payload_len);
    au.extend_from_slice(&[0x00, 0x00, 0x00, 0x01]);
    au.extend_from_slice(&sps);
    au.extend_from_slice(&[0x00, 0x00, 0x00, 0x01]);
    au.extend_from_slice(&pps);
    au.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x65]); // IDR NALU type 5
    for i in 0..payload_len {
        au.push(seed.wrapping_add((i % 251) as u8));
    }
    au
}

/// Build a synthetic Annex-B H.264 P-frame (non-IDR slice NALU type 1).
fn build_synthetic_h264_pframe(payload_len: usize, seed: u8) -> Vec<u8> {
    let mut au = Vec::with_capacity(5 + payload_len);
    au.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x41]); // non-IDR slice type 1
    for i in 0..payload_len {
        au.push(seed.wrapping_add((i % 239) as u8));
    }
    au
}

fn strip_candidates(sdp: &str) -> String {
    let mut out = String::with_capacity(sdp.len());
    for line in sdp.lines() {
        if !line.starts_with("a=candidate:") {
            out.push_str(line);
            out.push_str("\r\n");
        }
    }
    out
}

#[test]
fn loopback_udp_audio_plus_h264_video_cvo_pli_and_bwe() {
    let offerer = RtcAudioSession::start(video_loopback_config(None));
    let answerer = RtcAudioSession::start(video_loopback_config(None));
    assert!(offerer.is_ok() && answerer.is_ok());
    let (Ok(offerer), Ok(answerer)) = (offerer, answerer) else {
        return;
    };

    let offer_res = offerer.create_offer();
    assert!(offer_res.is_ok(), "create_offer failed: {offer_res:?}");
    let Ok(offer_sdp) = offer_res else { return };
    assert!(offer_sdp.contains("m=audio "));
    assert!(offer_sdp.contains("m=video "));
    assert!(offer_sdp.contains("H264/90000"));
    assert!(offer_sdp.contains("profile-level-id=42e01f"));
    assert!(offer_sdp.contains("VP8/90000"));
    assert!(offer_sdp.contains("nack pli"));
    assert!(offer_sdp.contains("ccm fir"));
    assert!(offer_sdp.contains("transport-cc"));
    assert!(offer_sdp.contains("urn:3gpp:video-orientation"));

    let answer_res = answerer.set_remote_offer_create_answer(offer_sdp);
    assert!(answer_res.is_ok(), "set_remote_offer_create_answer failed: {answer_res:?}");
    let Ok(answer_sdp) = answer_res else { return };
    assert!(offerer.set_remote_answer(answer_sdp).is_ok());

    assert!(
        wait_until(Duration::from_secs(5), || {
            offerer.is_connected() && answerer.is_connected()
        }),
        "ICE + dimpl DTLS 1.2 handshake did not complete for audio+video call"
    );
    assert_eq!(offerer.negotiated_codec(), NegotiatedCodec::Opus);
    assert_eq!(answerer.negotiated_codec(), NegotiatedCodec::Opus);
    assert_eq!(offerer.negotiated_video_codec(), NegotiatedVideoCodec::H264);
    assert_eq!(answerer.negotiated_video_codec(), NegotiatedVideoCodec::H264);

    // Send audio alongside video so both m-lines operate concurrently over one bundled SRTP path.
    let opus_pkt = vec![0xF8, 0xFF, 0xFE, 0x42, 0x43, 0x44];
    for _ in 0..4 {
        assert!(offerer.push_outgoing_audio(opus_pkt.clone(), false).is_ok());
        thread::sleep(Duration::from_millis(15));
    }

    // Send a multi-MTU SPS+PPS+IDR keyframe with 90° CVO rotation, then a P-frame with 270° CVO.
    let idr = build_synthetic_h264_idr(3_200, 0x33);
    let pframe = build_synthetic_h264_pframe(600, 0x77);
    assert!(offerer.push_outgoing_video(idr.clone(), 90_000, true, 90).is_ok());
    thread::sleep(Duration::from_millis(33));
    assert!(offerer.push_outgoing_video(pframe.clone(), 93_000, false, 270).is_ok());

    let mut received_video = Vec::new();
    let got_video = wait_until(Duration::from_secs(4), || {
        while let Some(frame) = answerer.pull_incoming_video() {
            received_video.push(frame);
        }
        received_video.len() >= 2
    });
    assert!(got_video, "expected >=2 reassembled H.264 frames, got {}", received_video.len());

    let first = received_video.first();
    assert!(first.is_some());
    if let Some(f0) = first {
        assert_eq!(f0.codec, NegotiatedVideoCodec::H264);
        assert!(f0.is_keyframe, "first frame must be detected as IDR keyframe");
        assert_eq!(f0.rotation_deg, 90);
        assert_eq!(f0.timestamp_90khz, 90_000);
        let nalus = split_annex_b_nalus(&f0.data);
        let types: Vec<u8> = nalus.iter().filter_map(|n| n.first().map(|b| b & 0x1F)).collect();
        assert!(types.contains(&7), "reassembled IDR should contain SPS (type 7), got {types:?}");
        assert!(types.contains(&8), "reassembled IDR should contain PPS (type 8), got {types:?}");
        assert!(types.contains(&5), "reassembled IDR should contain IDR (type 5), got {types:?}");
        assert!(annex_b_has_idr(&f0.data));
        assert_eq!(f0.data, idr, "multi-MTU H.264 IDR access unit must reassemble byte-exact");
    }

    let second = received_video.get(1);
    assert!(second.is_some());
    if let Some(f1) = second {
        assert_eq!(f1.codec, NegotiatedVideoCodec::H264);
        assert!(!f1.is_keyframe, "second frame must be non-keyframe P-frame");
        assert_eq!(f1.rotation_deg, 270);
        assert_eq!(f1.timestamp_90khz, 93_000);
        assert_eq!(f1.data, pframe);
    }

    // Verify audio arrived concurrently too.
    let mut got_audio = false;
    let _ = wait_until(Duration::from_secs(2), || {
        for _ in 0..16 {
            match answerer.pull_incoming_audio() {
                Some(PulledAudio::Opus(bytes)) if bytes == opus_pkt => {
                    got_audio = true;
                    break;
                }
                Some(PulledAudio::Opus(_)) => {}
                Some(PulledAudio::MissingOpus | PulledAudio::Pcm48(_)) | None => break,
            }
        }
        got_audio
    });
    assert!(got_audio, "concurrent Opus audio should arrive alongside H.264 video");

    // Verify RTCP PLI keyframe request round-trip: answerer requests -> offerer polls true once.
    assert!(!offerer.poll_keyframe_request());
    assert!(answerer.request_remote_keyframe().is_ok());
    assert!(
        wait_until(Duration::from_secs(3), || offerer.poll_keyframe_request()),
        "offerer should observe RTCP PLI keyframe request from answerer"
    );
    assert!(!offerer.poll_keyframe_request(), "keyframe request flag must clear atomically");

    // Verify BWE / TWCC egress bitrate estimate surfaces (> 0 bps) when BWE is enabled.
    assert!(
        wait_until(Duration::from_secs(2), || offerer.egress_bitrate_bps() > 0),
        "expected positive TWCC BWE estimate on video sender, got {}",
        offerer.egress_bitrate_bps()
    );

    // Verify set_video_enabled(false) suppresses outgoing video frames.
    offerer.set_video_enabled(false);
    let paused_frame = build_synthetic_h264_pframe(200, 0xEE);
    assert!(offerer.push_outgoing_video(paused_frame, 99_000, false, 0).is_ok());
    thread::sleep(Duration::from_millis(100));
    assert!(answerer.pull_incoming_video().is_none(), "paused video must not transmit");

    offerer.close();
    answerer.close();
}

#[test]
fn loopback_udp_vp8_video_roundtrip() {
    let vp8_only = Some(vec![NegotiatedVideoCodec::Vp8]);
    let offerer = RtcAudioSession::start(video_loopback_config(vp8_only.clone()));
    let answerer = RtcAudioSession::start(video_loopback_config(vp8_only));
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
    assert_eq!(offerer.negotiated_video_codec(), NegotiatedVideoCodec::Vp8);
    assert_eq!(answerer.negotiated_video_codec(), NegotiatedVideoCodec::Vp8);

    // Synthetic VP8 keyframe (bit 0 == 0, multi-MTU > 1500 bytes) + VP8 inter-frame (bit 0 == 1).
    let mut vp8_kf = vec![0x10u8, 0x00, 0x00, 0x9D, 0x01, 0x2A, 0x80, 0x02, 0xE0, 0x01];
    vp8_kf.resize(2_400, 0x5A);
    let mut vp8_inter = vec![0x11u8, 0x00, 0x00];
    vp8_inter.resize(300, 0xA5);

    assert!(offerer.push_outgoing_video(vp8_kf.clone(), 180_000, true, 180).is_ok());
    thread::sleep(Duration::from_millis(33));
    assert!(offerer.push_outgoing_video(vp8_inter.clone(), 183_000, false, 0).is_ok());

    let mut received = Vec::new();
    let ok = wait_until(Duration::from_secs(4), || {
        while let Some(f) = answerer.pull_incoming_video() {
            received.push(f);
        }
        received.len() >= 2
    });
    assert!(ok, "expected >=2 VP8 frames, got {}", received.len());
    if let Some(f0) = received.first() {
        assert_eq!(f0.codec, NegotiatedVideoCodec::Vp8);
        assert!(f0.is_keyframe);
        assert_eq!(f0.rotation_deg, 180);
        assert_eq!(f0.data, vp8_kf);
    }
    if let Some(f1) = received.get(1) {
        assert_eq!(f1.codec, NegotiatedVideoCodec::Vp8);
        assert!(!f1.is_keyframe);
        assert_eq!(f1.data, vp8_inter);
    }

    offerer.close();
    answerer.close();
}

#[test]
fn trickle_ice_connects_when_candidates_exchanged_out_of_band() {
    let offerer = RtcAudioSession::start(video_loopback_config(None));
    let answerer = RtcAudioSession::start(video_loopback_config(None));
    assert!(offerer.is_ok() && answerer.is_ok());
    let (Ok(offerer), Ok(answerer)) = (offerer, answerer) else {
        return;
    };

    let offer_res = offerer.create_offer();
    assert!(offer_res.is_ok(), "create_offer failed: {offer_res:?}");
    let Ok(full_offer) = offer_res else { return };
    let offer_cands = offerer.poll_local_ice_candidates();
    assert!(!offer_cands.is_empty(), "offerer should expose local candidates via poll");
    assert!(offerer.poll_local_ice_candidates().is_empty(), "second poll should drain empty");

    // Exchange candidate-less SDP first (pure trickle ICE mode).
    let stripped_offer = strip_candidates(&full_offer);
    assert!(!stripped_offer.contains("a=candidate:"));

    let answer_res = answerer.set_remote_offer_create_answer(stripped_offer);
    assert!(answer_res.is_ok(), "create_answer failed: {answer_res:?}");
    let Ok(full_answer) = answer_res else { return };
    let answer_cands = answerer.poll_local_ice_candidates();
    assert!(!answer_cands.is_empty(), "answerer should expose local candidates via poll");

    let stripped_answer = strip_candidates(&full_answer);
    assert!(offerer.set_remote_answer(stripped_answer).is_ok());

    // Deliver candidates via trickle ICE (testing both bare `candidate:...` and `a=candidate:...`).
    for cand in &offer_cands {
        assert!(answerer.add_ice_candidate(cand.clone()).is_ok());
    }
    for cand in &answer_cands {
        assert!(offerer.add_ice_candidate(format!("a={cand}")).is_ok());
    }

    assert!(
        wait_until(Duration::from_secs(5), || {
            offerer.is_connected() && answerer.is_connected()
        }),
        "trickle ICE candidates should establish DTLS-SRTP connection"
    );

    offerer.close();
    answerer.close();
}

#[test]
fn video_wire_packing_cvo_and_queue_overflow_safety() {
    for deg in [0u16, 90, 180, 270] {
        assert_eq!(orientation_to_degrees(Some(degrees_to_orientation(deg))), deg);
    }
    assert_eq!(orientation_to_degrees(None), 0);

    let frame = VideoFrame {
        codec: NegotiatedVideoCodec::H264,
        is_keyframe: true,
        timestamp_90khz: 0x0102_0304_0506_0708,
        rotation_deg: 270,
        data: vec![0x00, 0x00, 0x00, 0x01, 0x65, 0xAA, 0xBB],
    };
    let packed = pack_video_frame(&frame);
    assert_eq!(unpack_video_frame(&packed), Some(frame));

    // Malformed / truncated / unknown-codec buffers return None cleanly.
    assert_eq!(unpack_video_frame(&[]), None);
    assert_eq!(unpack_video_frame(&[1u8; 11]), None);
    assert_eq!(unpack_video_frame(&[0u8; 16]), None);
    assert_eq!(unpack_video_frame(&[99u8; 16]), None);

    // Bounded queue sheds non-keyframes first when overflowing.
    let mut q = IncomingVideoQueue::new();
    q.push(VideoFrame {
        codec: NegotiatedVideoCodec::H264,
        is_keyframe: true,
        timestamp_90khz: 1,
        rotation_deg: 0,
        data: vec![1],
    });
    for i in 2..=(VIDEO_QUEUE_CAPACITY as u64 + 5) {
        q.push(VideoFrame {
            codec: NegotiatedVideoCodec::H264,
            is_keyframe: false,
            timestamp_90khz: i,
            rotation_deg: 0,
            data: vec![2],
        });
    }
    assert_eq!(q.len(), VIDEO_QUEUE_CAPACITY);
    assert_eq!(q.dropped(), 5);
    assert_eq!(
        q.pop().map(|f| f.timestamp_90khz),
        Some(1),
        "keyframe should be preserved over delta"
    );
}
