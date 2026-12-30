//! RFC 8448 §3 key-schedule test vector and unit tests for `watch_tls`.

use watch_tls::cipher::{self, CipherSuite, HashAlg, TrafficCipher, TranscriptHash};
use watch_tls::kex::{KeyExchangeKeyPair, NamedGroup};
use watch_tls::wire::{self, ClientHelloParams, Reader, Writer};
use watch_tls::TlsError;

type TestResult = Result<(), Box<dyn std::error::Error>>;

fn hex_decode(s: &str) -> Result<Vec<u8>, String> {
    if s.len() % 2 != 0 {
        return Err("odd hex length".to_string());
    }
    let mut out = Vec::with_capacity(s.len() / 2);
    let bytes = s.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        let pair =
            std::str::from_utf8(bytes.get(i..i + 2).ok_or("slice")?).map_err(|e| e.to_string())?;
        let val = u8::from_str_radix(pair, 16).map_err(|e| e.to_string())?;
        out.push(val);
        i += 2;
    }
    Ok(out)
}

#[test]
fn rfc8448_section3_key_schedule_and_exporter() -> TestResult {
    let alg = HashAlg::Sha256;

    let early = cipher::early_secret(alg);
    assert_eq!(
        early,
        hex_decode("33ad0a1c607ec03b09e6cd9893680ce210adf300aa1f2660e1b22e10f170f92a")?
    );

    let derived_early = cipher::derive_secret_empty(alg, &early, b"derived")?;
    assert_eq!(
        derived_early,
        hex_decode("6f2615a108c702c5678f54fc9dbab69716c076189c48250cebeac3576c3611ba")?
    );

    // RFC 8448 §3 X25519 shared secret
    let dh_shared = hex_decode("8bd4054fb55b9d63fdfbacf9f04b9f0d35e6d63f537563efd46272900f89492d")?;
    let hs_secret = cipher::handshake_secret(alg, &dh_shared)?;
    assert_eq!(
        hs_secret,
        hex_decode("1dc826e93606aa6fdc0aadc12f741b01046aa6b99f691ed221a9f0ca043fbeac")?
    );

    let ch_sh_hash =
        hex_decode("860c06edc07858ee8e78f0e7428c58edd6b43f2ca3e6e95f02ed063cf0e1cad8")?;
    let (c_hs, s_hs) = cipher::handshake_traffic_secrets(alg, &hs_secret, &ch_sh_hash)?;
    assert_eq!(
        c_hs,
        hex_decode("b3eddb126e067f35a780b3abf45e2d8f3b1a950738f52e9600746a0e27a55a21")?
    );
    assert_eq!(
        s_hs,
        hex_decode("b67b7d690cc16c4e75e54213cb2d37b4e9c912bcded9105d42befd59d391ad38")?
    );

    // RFC 8448 §3 server handshake key & iv
    let s_hs_key = cipher::hkdf_expand_label(alg, &s_hs, b"key", &[], 16)?;
    let s_hs_iv = cipher::hkdf_expand_label(alg, &s_hs, b"iv", &[], 12)?;
    assert_eq!(s_hs_key, hex_decode("3fce516009c21727d0f2e4e86ee403bc")?);
    assert_eq!(s_hs_iv, hex_decode("5d313eb2671276ee13000b30")?);

    // RFC 8448 §3 transcript through server Finished -> master, app traffic, exporter secrets
    let srv_fin_hash =
        hex_decode("9608102a0f1ccc6db6250b7b7e417b1a000eaada3daae4777a7686c9ff83df13")?;
    let app = cipher::app_and_exporter_secrets(alg, &hs_secret, &srv_fin_hash)?;
    assert_eq!(
        app.client_app,
        hex_decode("9e40646ce79a7f9dc05af8889bce6552875afa0b06df0087f792ebb7c17504a5")?
    );
    assert_eq!(
        app.server_app,
        hex_decode("a11af9f05531f856ad47116b45a950328204b4f44bfb6b3a4b4f1f3fcb631643")?
    );
    assert_eq!(
        app.exporter,
        hex_decode("fe22f881176eda18eb8f44529e6792c50c9a3f89452f68d8ae311b4309d3cf50")?
    );

    // Trailing NUL in "adb-label\0" must be preserved as a distinct label byte.
    let ekm_with_nul =
        cipher::export_keying_material(alg, &app.exporter, b"adb-label\0", None, 64)?;
    let ekm_no_nul = cipher::export_keying_material(alg, &app.exporter, b"adb-label", None, 64)?;
    assert_eq!(ekm_with_nul.len(), 64);
    assert_ne!(ekm_with_nul, ekm_no_nul);
    Ok(())
}

#[test]
fn sni_validation_excludes_ip_literals() -> TestResult {
    assert!(wire::is_valid_sni_hostname("example.com"));
    assert!(wire::is_valid_sni_hostname("watch-1.local."));
    assert!(!wire::is_valid_sni_hostname(""));
    assert!(!wire::is_valid_sni_hostname("192.168.1.42"));
    assert!(!wire::is_valid_sni_hostname("127.0.0.1"));
    assert!(!wire::is_valid_sni_hostname("::1"));
    assert!(!wire::is_valid_sni_hostname("fe80::1"));
    assert!(!wire::is_valid_sni_hostname("[::1]"));

    let ch_ip = wire::encode_client_hello(&ClientHelloParams {
        random: &[1u8; 32],
        session_id: &[2u8; 32],
        cipher_suites: &[CipherSuite::TlsAes128GcmSha256],
        server_name: Some("192.168.1.42"),
        supported_groups: &[NamedGroup::X25519],
        key_share: (NamedGroup::X25519, &[3u8; 32]),
        cookie: None,
    })?;
    // SNI extension must not contain the IP literal string.
    assert!(!ch_ip.windows(12).any(|w| w == b"192.168.1.42"));

    let ch_dns = wire::encode_client_hello(&ClientHelloParams {
        random: &[1u8; 32],
        session_id: &[2u8; 32],
        cipher_suites: &[CipherSuite::TlsAes128GcmSha256],
        server_name: Some("watch.example"),
        supported_groups: &[NamedGroup::X25519],
        key_share: (NamedGroup::X25519, &[3u8; 32]),
        cookie: None,
    })?;
    assert!(ch_dns.windows(13).any(|w| w == b"watch.example"));
    Ok(())
}

#[test]
fn kex_round_trip_and_zero_rejection() -> TestResult {
    for group in [NamedGroup::X25519, NamedGroup::Secp256r1] {
        let a = KeyExchangeKeyPair::generate(group)?;
        let b = KeyExchangeKeyPair::generate(group)?;
        let a_pub = a.public_key_bytes().to_vec();
        let b_pub = b.public_key_bytes().to_vec();
        assert_eq!(a_pub.len(), group.public_key_len());
        let s1 = a.diffie_hellman(&b_pub)?;
        let s2 = b.diffie_hellman(&a_pub)?;
        assert_eq!(s1, s2);
        assert_eq!(s1.len(), 32);
    }

    let x = KeyExchangeKeyPair::generate(NamedGroup::X25519)?;
    let err = x.diffie_hellman(&[0u8; 32]);
    assert_eq!(err, Err(TlsError::InvalidKeyShare));
    Ok(())
}

#[test]
fn traffic_cipher_round_trip_and_bad_mac() -> TestResult {
    for suite in [
        CipherSuite::TlsAes128GcmSha256,
        CipherSuite::TlsAes256GcmSha384,
        CipherSuite::TlsChacha20Poly1305Sha256,
    ] {
        let secret = vec![0x42u8; suite.hash_alg().digest_len()];
        let mut enc = TrafficCipher::from_traffic_secret(suite, &secret)?;
        let mut dec = TrafficCipher::from_traffic_secret(suite, &secret)?;
        let aad = [23u8, 3, 3, 0, 21];
        let pt = b"hello";
        let ct = enc.encrypt(&aad, pt)?;

        let mut tampered = ct.clone();
        if let Some(last) = tampered.last_mut() {
            *last ^= 0x01;
        }
        assert_eq!(dec.decrypt(&aad, &tampered), Err(TlsError::BadRecordMac));
        // Sequence number must not have advanced on failed decrypt.
        let out = dec.decrypt(&aad, &ct)?;
        assert_eq!(out, pt);
    }
    Ok(())
}

#[test]
fn reader_writer_bounds_and_transcript_hrr() -> TestResult {
    let mut w = Writer::new();
    w.write_u8(0x12);
    w.write_u16(0x3456);
    w.write_u24(0x01_0203)?;
    w.write_vec_u8(b"ab")?;
    let bytes = w.into_vec();

    let mut r = Reader::new(&bytes);
    assert_eq!(r.read_u8()?, 0x12);
    assert_eq!(r.read_u16()?, 0x3456);
    assert_eq!(r.read_u24()?, 0x01_0203);
    assert_eq!(r.read_vec_u8()?, b"ab");
    r.finish()?;
    assert!(r.read_u8().is_err());

    let mut t = TranscriptHash::new();
    t.update(b"client-hello-1");
    let expected_ch1 = HashAlg::Sha384.hash(b"client-hello-1");
    t.replace_with_message_hash(HashAlg::Sha384)?;
    let mut manual = Vec::new();
    manual.extend_from_slice(&[254u8, 0, 0, 48]);
    manual.extend_from_slice(&expected_ch1);
    assert_eq!(t.current_hash(HashAlg::Sha384)?, HashAlg::Sha384.hash(&manual));
    Ok(())
}
