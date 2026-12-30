//! Deterministic fuzz harness and regression tests for `watch_tls` (TLS 1.3).
//!
//! Exposes libFuzzer/`cargo-fuzz`-ready entry points (`fuzz_one`, `fuzz_one_records`,
//! `fuzz_one_handshake`, `fuzz_one_client_state_machine`) driven by a zero-dependency
//! `SplitMix64` mutator over real TLS 1.3 seed frames. Iteration count defaults to
//! `5_000` and can be overridden with the `FUZZ_ITERS` environment variable.

mod fuzz_tls_support;

use fuzz_tls_support::{
    build_sh_body, enc_record, fuzz_iters, mutate, parse_client_hello_rec, seed_handshake_bodies,
    seed_record_streams, MockServer, SplitMix64,
};
use watch_tls::cipher::{CipherSuite, TrafficCipher};
use watch_tls::client::{HandshakeStatus, TlsClient, TlsConfig};
use watch_tls::error::TlsError;
use watch_tls::kex::{KeyExchangeKeyPair, NamedGroup};
use watch_tls::wire::{
    self, Reader, CONTENT_ALERT, CONTENT_APPLICATION_DATA, CONTENT_CHANGE_CIPHER_SPEC,
    CONTENT_HANDSHAKE, HS_CERTIFICATE, HS_CERTIFICATE_REQUEST, HS_CERTIFICATE_VERIFY,
    HS_ENCRYPTED_EXTENSIONS, HS_FINISHED, HS_KEY_UPDATE, HS_NEW_SESSION_TICKET, HS_SERVER_HELLO,
    MAX_HANDSHAKE_LEN, MAX_PLAINTEXT_LEN, SIG_RSA_PSS_RSAE_SHA256, VERSION_TLS_1_2,
};

type TestResult = Result<(), Box<dyn std::error::Error>>;

fn parse_all_handshake_bodies(body: &[u8]) {
    let _ = wire::parse_server_hello(body);
    let _ = wire::parse_encrypted_extensions(body);
    let _ = wire::parse_certificate_request(body);
    let _ = wire::parse_certificate(body);
    let _ = wire::parse_certificate_verify(body);
    let _ = wire::parse_key_update(body);
}

/// Fuzzes low-level TLS record framing, byte reader/writer, SNI validation, and AEAD decryption.
pub fn fuzz_one_records(data: &[u8]) {
    let mut r = Reader::new(data);
    while r.remaining() >= 5 {
        let (Ok(ct), Ok(ver), Ok(p)) = (r.read_u8(), r.read_u16(), r.read_vec_u16()) else {
            break;
        };
        let _ = wire::encode_record(ct, ver, p);
        let _ = wire::wrap_handshake(ct, p);
    }
    let _ = r.finish();
    let mut r2 = Reader::new(data);
    let _ = (r2.read_vec_u8(), r2.read_vec_u24());
    if let Ok(s) = std::str::from_utf8(data) {
        let _ = wire::is_valid_sni_hostname(s);
    }
    if let Some((aad, ct)) = data.split_at_checked(5) {
        let suite = match aad.first().copied().unwrap_or(0) % 3 {
            0 => CipherSuite::TlsAes128GcmSha256,
            1 => CipherSuite::TlsAes256GcmSha384,
            _ => CipherSuite::TlsChacha20Poly1305Sha256,
        };
        let sec = [0x42u8; 48];
        if let Some(s) = sec.get(..suite.hash_alg().digest_len()) {
            if let Ok(mut tc) = TrafficCipher::from_traffic_secret(suite, s) {
                let _ = tc.decrypt(aad, ct);
            }
        }
    }
}

/// Fuzzes all TLS 1.3 handshake body decoders and ECDH peer key-share validation.
pub fn fuzz_one_handshake(data: &[u8]) {
    parse_all_handshake_bodies(data);
    if let Some(body) = data.get(4..) {
        parse_all_handshake_bodies(body);
    }
    if data.len() == 32 || data.len() <= 4 {
        if let Ok(kp) = KeyExchangeKeyPair::from_raw_secret(NamedGroup::X25519, &[0x11u8; 32]) {
            let _ = kp.diffie_hellman(data);
        }
    }
    if data.len() == 65 && data.first() == Some(&0x04) {
        if let Ok(kp) = KeyExchangeKeyPair::from_raw_secret(NamedGroup::Secp256r1, &[0x22u8; 32]) {
            let _ = kp.diffie_hellman(data);
        }
    }
}

/// Fuzzes the `TlsClient` state machine with raw, session-matched, and fragmented peer streams.
pub fn fuzz_one_client_state_machine(data: &[u8]) {
    let Ok(mut client) = TlsClient::new(TlsConfig::default()) else {
        return;
    };
    let ch_rec = client.drain_outbound();
    match data.first().copied().unwrap_or(0) % 3 {
        0 => {
            let _ = client.feed_inbound(data);
        }
        1 if data.len() >= 76 => {
            let mut patched = data.to_vec();
            if let Some((_, sid, _)) = parse_client_hello_rec(&ch_rec) {
                if let Some(slot) = patched.get_mut(44..76) {
                    slot.copy_from_slice(&sid);
                }
            }
            let _ = client.feed_inbound(&patched);
        }
        _ => {
            let step = 1 + (usize::from(data.last().copied().unwrap_or(0)) % 13);
            for chunk in data.chunks(step) {
                if client.feed_inbound(chunk).is_err() {
                    break;
                }
            }
        }
    }
    let _ = (client.drain_outbound(), client.drain_app_data(), client.close_notify());
}

/// Top-level libFuzzer/`cargo-fuzz`-compatible entry point exercising all `watch_tls` parsers.
pub fn fuzz_one(data: &[u8]) {
    fuzz_one_records(data);
    fuzz_one_handshake(data);
    fuzz_one_client_state_machine(data);
}

#[test]
fn fuzz_tls_records_and_handshake() {
    let mut corpus = seed_handshake_bodies();
    corpus.extend(seed_record_streams());
    for seed in &corpus {
        fuzz_one_records(seed);
        fuzz_one_handshake(seed);
    }
    let mut rng = SplitMix64(0x544C_5331_335F_5248);
    for _ in 0..fuzz_iters() {
        let sample = mutate(&mut rng, &corpus);
        fuzz_one_records(&sample);
        fuzz_one_handshake(&sample);
    }
}

#[test]
fn fuzz_tls_client_state_machine() {
    let corpus = seed_record_streams();
    for seed in &corpus {
        fuzz_one(seed);
    }
    let mut rng = SplitMix64(0x544C_5331_335F_534D);
    for _ in 0..fuzz_iters() {
        let sample = mutate(&mut rng, &corpus);
        fuzz_one_client_state_machine(&sample);
    }
}

#[test]
fn fuzz_tls_encrypted_handshake_and_post_handshake() {
    let hs_corpus = seed_handshake_bodies();
    let mut rng = SplitMix64(0x544C_5331_335F_454E);
    let sub_iters = (fuzz_iters() / 10).max(200);
    let hs_types = [
        HS_ENCRYPTED_EXTENSIONS,
        HS_CERTIFICATE_REQUEST,
        HS_CERTIFICATE,
        HS_CERTIFICATE_VERIFY,
        HS_FINISHED,
        HS_NEW_SESSION_TICKET,
        HS_KEY_UPDATE,
    ];
    let suites = [
        CipherSuite::TlsAes128GcmSha256,
        CipherSuite::TlsAes256GcmSha384,
        CipherSuite::TlsChacha20Poly1305Sha256,
    ];

    for i in 0..sub_iters {
        let suite = suites.get(i % 3).copied().unwrap_or(CipherSuite::TlsAes128GcmSha256);
        let Some(mut mh) = MockServer::after_server_hello(TlsConfig::default(), suite) else {
            continue;
        };
        let body = mutate(&mut rng, &hs_corpus);
        let ct = match rng.next_usize(5) {
            0 => CONTENT_HANDSHAKE,
            1 => CONTENT_ALERT,
            2 => CONTENT_APPLICATION_DATA,
            3 => CONTENT_CHANGE_CIPHER_SPEC,
            _ => rng.next_u8(),
        };
        let payload = if ct == CONTENT_HANDSHAKE && rng.next_u8() & 1 == 0 {
            let t = hs_types.get(rng.next_usize(hs_types.len())).copied().unwrap_or(rng.next_u8());
            wire::wrap_handshake(t, &body).unwrap_or(body)
        } else {
            body
        };
        let p = payload.get(..payload.len().min(MAX_PLAINTEXT_LEN)).unwrap_or(&[]);
        let _ = mh.client.feed_inbound(&enc_record(&mut mh.srv_hs, ct, p));
    }

    let mtls_cfg = TlsConfig {
        client_cert_der: Some(vec![0x30, 0x82, 0x00, 0x04, 0xDE, 0xAD, 0xBE, 0xEF]),
        client_sig_schemes: vec![SIG_RSA_PSS_RSAE_SHA256],
        ..TlsConfig::default()
    };
    for i in 0..sub_iters {
        let cfg = if i % 2 == 0 { TlsConfig::default() } else { mtls_cfg.clone() };
        let Some(ms) = MockServer::after_server_hello(cfg, CipherSuite::TlsAes128GcmSha256) else {
            continue;
        };
        let Some((mut client, mut srv_app)) = ms.finish_connected(i % 2 == 1) else {
            continue;
        };
        let body = mutate(&mut rng, &hs_corpus);
        let ct = match rng.next_usize(4) {
            0 => CONTENT_HANDSHAKE,
            1 => CONTENT_APPLICATION_DATA,
            2 => CONTENT_ALERT,
            _ => rng.next_u8(),
        };
        let payload = if ct == CONTENT_HANDSHAKE && rng.next_u8() & 1 == 0 {
            let t = if rng.next_u8() & 1 == 0 { HS_KEY_UPDATE } else { HS_NEW_SESSION_TICKET };
            wire::wrap_handshake(t, &body).unwrap_or(body)
        } else {
            body
        };
        let p = payload.get(..payload.len().min(MAX_PLAINTEXT_LEN)).unwrap_or(&[]);
        let _ = client.feed_inbound(&enc_record(&mut srv_app, ct, p));
        let _ = (client.drain_app_data(), client.write_app_data(b"ping"));
        let _ = client.export_keying_material(b"adb-label\0", None, 32);
        let _ = client.export_keying_material(b"adb-label\0", None, 0);
        let _ = client.export_keying_material(b"adb-label\0", None, usize::MAX);
        let _ = (client.request_key_update(false), client.close_notify());
    }
}

#[test]
fn regression_oversized_handshake_header_rejected_immediately() -> TestResult {
    for len in [0x00FF_FFFFusize, MAX_HANDSHAKE_LEN + 1] {
        let mut client = TlsClient::new(TlsConfig::default())?;
        let _ = client.drain_outbound();
        let rec = [
            CONTENT_HANDSHAKE,
            0x03,
            0x03,
            0x00,
            0x04,
            HS_SERVER_HELLO,
            ((len >> 16) & 0xFF) as u8,
            ((len >> 8) & 0xFF) as u8,
            (len & 0xFF) as u8,
        ];
        assert_eq!(client.feed_inbound(&rec), Err(TlsError::RecordOverflow));
    }
    Ok(())
}

#[test]
fn regression_empty_handshake_fragment_rejected() -> TestResult {
    let mut client = TlsClient::new(TlsConfig::default())?;
    let _ = client.drain_outbound();
    assert_eq!(
        client.feed_inbound(&[CONTENT_HANDSHAKE, 0x03, 0x03, 0x00, 0x00]),
        Err(TlsError::DecodeError("empty handshake fragment"))
    );
    let mut mh =
        MockServer::after_server_hello(TlsConfig::default(), CipherSuite::TlsAes128GcmSha256)
            .ok_or("mock ServerHello failed")?;
    let empty_enc = enc_record(&mut mh.srv_hs, CONTENT_HANDSHAKE, &[]);
    assert_eq!(
        mh.client.feed_inbound(&empty_enc),
        Err(TlsError::DecodeError("empty handshake fragment"))
    );
    Ok(())
}

#[test]
fn regression_ccs_flood_rejected() -> TestResult {
    let mut client = TlsClient::new(TlsConfig::default())?;
    let _ = client.drain_outbound();
    let flood: Vec<u8> = [CONTENT_CHANGE_CIPHER_SPEC, 0x03, 0x03, 0x00, 0x01, 0x01].repeat(10);
    assert_eq!(
        client.feed_inbound(&flood),
        Err(TlsError::UnexpectedMessage("too many ChangeCipherSpec records"))
    );
    Ok(())
}

#[test]
fn regression_hrr_oversized_cookie_rejected() -> TestResult {
    let mut client = TlsClient::new(TlsConfig::default())?;
    let (_, sid, _) = parse_client_hello_rec(&client.drain_outbound()).ok_or("parse CH failed")?;
    let cookie = vec![0xCCu8; 16_300];
    let body = build_sh_body(
        &sid,
        CipherSuite::TlsAes128GcmSha256,
        true,
        NamedGroup::Secp256r1,
        &[],
        Some(&cookie),
    );
    let msg = wire::wrap_handshake(HS_SERVER_HELLO, &body)?;
    let mut stream = Vec::new();
    for chunk in msg.chunks(10_000) {
        stream.extend_from_slice(&wire::encode_record(CONTENT_HANDSHAKE, VERSION_TLS_1_2, chunk)?);
    }
    assert_eq!(client.feed_inbound(&stream), Err(TlsError::RecordOverflow));
    Ok(())
}

#[test]
fn regression_paused_client_sig_record_buf_bounded() -> TestResult {
    let cfg = TlsConfig {
        client_cert_der: Some(vec![0x30, 0x82, 0x00, 0x04, 0xDE, 0xAD, 0xBE, 0xEF]),
        client_sig_schemes: vec![SIG_RSA_PSS_RSAE_SHA256],
        ..TlsConfig::default()
    };
    let mut ms = MockServer::after_server_hello(cfg, CipherSuite::TlsAes128GcmSha256)
        .ok_or("mock ServerHello failed")?;
    let status = ms.send_server_flight(true).ok_or("server flight failed")?;
    assert!(matches!(status, HandshakeStatus::NeedsClientSignature { .. }));
    let oversized = vec![0u8; MAX_HANDSHAKE_LEN + 20_000];
    assert_eq!(ms.client.feed_inbound(&oversized), Err(TlsError::RecordOverflow));
    Ok(())
}
