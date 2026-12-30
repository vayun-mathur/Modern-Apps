//! Seed corpus builders, deterministic `SplitMix64` mutator, and in-process mock TLS 1.3 server
//! supporting `tests/fuzz_tls.rs`.

use watch_tls::cipher::{self, CipherSuite, TrafficCipher, TranscriptHash};
use watch_tls::client::{HandshakeStatus, TlsClient, TlsConfig};
use watch_tls::error::{
    ALERT_CLOSE_NOTIFY, ALERT_LEVEL_FATAL, ALERT_LEVEL_WARNING, ALERT_USER_CANCELED,
};
use watch_tls::kex::{KeyExchangeKeyPair, NamedGroup};
use watch_tls::wire::{
    self, Reader, Writer, CONTENT_ALERT, CONTENT_APPLICATION_DATA, CONTENT_CHANGE_CIPHER_SPEC,
    CONTENT_HANDSHAKE, EXT_COOKIE, EXT_KEY_SHARE, EXT_SIGNATURE_ALGORITHMS, EXT_SUPPORTED_VERSIONS,
    HRR_RANDOM, HS_CERTIFICATE, HS_CERTIFICATE_REQUEST, HS_CERTIFICATE_VERIFY,
    HS_ENCRYPTED_EXTENSIONS, HS_FINISHED, HS_KEY_UPDATE, HS_NEW_SESSION_TICKET, HS_SERVER_HELLO,
    SIG_ECDSA_SECP256R1_SHA256, SIG_RSA_PSS_RSAE_SHA256, VERSION_TLS_1_2, VERSION_TLS_1_3,
};

pub const DEFAULT_FUZZ_ITERS: usize = 5_000;
const MAX_MUTATED_LEN: usize = 20_480;
const INTERESTING_BYTES: [u8; 14] =
    [0x00, 0x01, 0x02, 0x03, 0x04, 0x14, 0x15, 0x16, 0x17, 0x40, 0x7F, 0x80, 0xFE, 0xFF];
const INTERESTING_U16: [u16; 10] = [0, 1, 2, 4, 5, 16_384, 16_385, 16_640, 16_641, u16::MAX];

/// Deterministic `SplitMix64` PRNG (zero external dependencies).
pub struct SplitMix64(pub u64);

impl SplitMix64 {
    pub fn next_u64(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    pub fn next_usize(&mut self, bound: usize) -> usize {
        if bound == 0 {
            0
        } else {
            (self.next_u64() as usize) % bound
        }
    }

    pub fn next_u8(&mut self) -> u8 {
        (self.next_u64() & 0xFF) as u8
    }
}

pub fn fuzz_iters() -> usize {
    std::env::var("FUZZ_ITERS")
        .ok()
        .and_then(|s| s.parse::<usize>().ok())
        .filter(|&n| n > 0)
        .unwrap_or(DEFAULT_FUZZ_ITERS)
}

pub fn build_sh_body(
    sid: &[u8],
    suite: CipherSuite,
    is_hrr: bool,
    group: NamedGroup,
    srv_pub: &[u8],
    cookie: Option<&[u8]>,
) -> Vec<u8> {
    let mut b = Writer::new();
    b.write_u16(VERSION_TLS_1_2);
    b.write_bytes(if is_hrr { &HRR_RANDOM } else { &[0x5Au8; 32] });
    let _ = b.write_vec_u8(sid);
    b.write_u16(suite.to_u16());
    b.write_u8(0);
    let mut exts = Writer::new();
    exts.write_u16(EXT_SUPPORTED_VERSIONS);
    let _ = exts.write_vec_u16(&VERSION_TLS_1_3.to_be_bytes());
    let mut ks = Writer::new();
    ks.write_u16(group.to_u16());
    if !is_hrr {
        let _ = ks.write_vec_u16(srv_pub);
    }
    exts.write_u16(EXT_KEY_SHARE);
    let _ = exts.write_vec_u16(&ks.into_vec());
    if let Some(c) = cookie {
        let mut ck = Writer::new();
        let _ = ck.write_vec_u16(c);
        exts.write_u16(EXT_COOKIE);
        let _ = exts.write_vec_u16(&ck.into_vec());
    }
    let _ = b.write_vec_u16(&exts.into_vec());
    b.into_vec()
}

pub fn build_cert_req(ctx: &[u8], schemes: &[u16]) -> Vec<u8> {
    let mut sigs = Writer::new();
    for &s in schemes {
        sigs.write_u16(s);
    }
    let mut se = Writer::new();
    let _ = se.write_vec_u16(&sigs.into_vec());
    let mut exts = Writer::new();
    exts.write_u16(EXT_SIGNATURE_ALGORITHMS);
    let _ = exts.write_vec_u16(&se.into_vec());
    let mut b = Writer::new();
    let _ = b.write_vec_u8(ctx);
    let _ = b.write_vec_u16(&exts.into_vec());
    b.into_vec()
}

pub fn build_cert() -> Vec<u8> {
    let mut list = Writer::new();
    let _ = list.write_vec_u24(&[0x30, 0x82, 0x00, 0x04, 0x01, 0x02, 0x03, 0x04]);
    let _ = list.write_vec_u16(&[]);
    let mut b = Writer::new();
    let _ = b.write_vec_u8(&[]);
    let _ = b.write_vec_u24(&list.into_vec());
    b.into_vec()
}

pub fn build_cv(scheme: u16) -> Vec<u8> {
    let mut b = Writer::new();
    b.write_u16(scheme);
    let _ = b.write_vec_u16(&[0xABu8; 64]);
    b.into_vec()
}

pub fn enc_record(cipher: &mut TrafficCipher, inner_type: u8, payload: &[u8]) -> Vec<u8> {
    let mut inner = Vec::with_capacity(payload.len().saturating_add(1));
    inner.extend_from_slice(payload);
    inner.push(inner_type);
    let ct_len = u16::try_from(inner.len().saturating_add(16)).unwrap_or(u16::MAX);
    let hdr = [CONTENT_APPLICATION_DATA, 0x03, 0x03, (ct_len >> 8) as u8, (ct_len & 0xFF) as u8];
    let mut out = Vec::with_capacity(5usize.saturating_add(usize::from(ct_len)));
    out.extend_from_slice(&hdr);
    if let Ok(ct) = cipher.encrypt(&hdr, &inner) {
        out.extend_from_slice(&ct);
    }
    out
}

pub fn seed_handshake_bodies() -> Vec<Vec<u8>> {
    let sid = [0x11u8; 32];
    let x_pub = KeyExchangeKeyPair::from_raw_secret(NamedGroup::X25519, &[7u8; 32])
        .map(|k| k.public_key_bytes().to_vec())
        .unwrap_or_default();
    let p_pub = KeyExchangeKeyPair::from_raw_secret(NamedGroup::Secp256r1, &[9u8; 32])
        .map(|k| k.public_key_bytes().to_vec())
        .unwrap_or_default();
    vec![
        build_sh_body(
            &sid,
            CipherSuite::TlsAes128GcmSha256,
            false,
            NamedGroup::X25519,
            &x_pub,
            None,
        ),
        build_sh_body(
            &sid,
            CipherSuite::TlsAes256GcmSha384,
            false,
            NamedGroup::Secp256r1,
            &p_pub,
            None,
        ),
        build_sh_body(
            &sid,
            CipherSuite::TlsChacha20Poly1305Sha256,
            true,
            NamedGroup::Secp256r1,
            &[],
            Some(b"retry-cookie-1234"),
        ),
        vec![0x00, 0x00],
        vec![0x00, 0x06, 0x00, 0x10, 0x00, 0x02, 0x01, 0x02],
        build_cert_req(b"ctx", &[SIG_RSA_PSS_RSAE_SHA256, SIG_ECDSA_SECP256R1_SHA256]),
        build_cert(),
        build_cv(SIG_RSA_PSS_RSAE_SHA256),
        vec![0x42u8; 32],
        vec![0x24u8; 48],
        vec![0x00, 0x00, 0x0E, 0x10, 0x11, 0x22, 0x33, 0x44, 0x00, 0x00, 0x02, 0xAA, 0xBB],
        vec![0u8],
        vec![1u8],
    ]
}

pub fn seed_record_streams() -> Vec<Vec<u8>> {
    let bodies = seed_handshake_bodies();
    let wrap = |t: u8, b: &[u8]| wire::wrap_handshake(t, b).unwrap_or_default();
    let rec = |ct: u8, p: &[u8]| wire::encode_record(ct, VERSION_TLS_1_2, p).unwrap_or_default();
    let mut seeds = Vec::new();
    if let Some(sh) = bodies.first() {
        let sh_msg = wrap(HS_SERVER_HELLO, sh);
        let sh_rec = rec(CONTENT_HANDSHAKE, &sh_msg);
        seeds.push(sh_rec.clone());
        let mid = sh_msg.len() / 2;
        if let (Some(a), Some(b)) = (sh_msg.get(..mid), sh_msg.get(mid..)) {
            let mut frag = rec(CONTENT_HANDSHAKE, a);
            frag.extend_from_slice(&rec(CONTENT_CHANGE_CIPHER_SPEC, &[1]));
            frag.extend_from_slice(&rec(CONTENT_HANDSHAKE, b));
            seeds.push(frag);
        }
        let mut multi = sh_rec;
        multi.extend_from_slice(&rec(CONTENT_CHANGE_CIPHER_SPEC, &[1]));
        multi.extend_from_slice(&rec(CONTENT_ALERT, &[ALERT_LEVEL_WARNING, ALERT_CLOSE_NOTIFY]));
        seeds.push(multi);
    }
    for (idx, hs_type) in [
        (2usize, HS_SERVER_HELLO),
        (3, HS_ENCRYPTED_EXTENSIONS),
        (5, HS_CERTIFICATE_REQUEST),
        (6, HS_CERTIFICATE),
        (7, HS_CERTIFICATE_VERIFY),
        (8, HS_FINISHED),
        (10, HS_NEW_SESSION_TICKET),
        (12, HS_KEY_UPDATE),
    ] {
        if let Some(b) = bodies.get(idx) {
            seeds.push(rec(CONTENT_HANDSHAKE, &wrap(hs_type, b)));
        }
    }
    seeds.extend([
        rec(CONTENT_CHANGE_CIPHER_SPEC, &[1]),
        rec(CONTENT_ALERT, &[ALERT_LEVEL_WARNING, ALERT_CLOSE_NOTIFY]),
        rec(CONTENT_ALERT, &[ALERT_LEVEL_WARNING, ALERT_USER_CANCELED]),
        rec(CONTENT_ALERT, &[ALERT_LEVEL_FATAL, 40]),
        rec(CONTENT_APPLICATION_DATA, &[0xDE; 32]),
        vec![],
        vec![CONTENT_HANDSHAKE, 0x03, 0x03],
        vec![CONTENT_HANDSHAKE, 0x03, 0x03, 0x00, 0x00],
        vec![CONTENT_HANDSHAKE, 0x03, 0x03, 0x40, 0x01, 0x00],
        vec![CONTENT_APPLICATION_DATA, 0x03, 0x03, 0xFF, 0xFF, 0x00],
        vec![CONTENT_HANDSHAKE, 0x03, 0x03, 0x00, 0x04, HS_SERVER_HELLO, 0xFF, 0xFF, 0xFF],
    ]);
    seeds
}

pub fn mutate(rng: &mut SplitMix64, corpus: &[Vec<u8>]) -> Vec<u8> {
    let mut out = corpus.get(rng.next_usize(corpus.len())).cloned().unwrap_or_default();
    for _ in 0..(1 + rng.next_usize(4)) {
        match rng.next_usize(7) {
            0 if !out.is_empty() => {
                let i = rng.next_usize(out.len());
                if let Some(b) = out.get_mut(i) {
                    *b ^= 1u8 << (rng.next_u8() & 7);
                }
            }
            1 if !out.is_empty() => {
                let i = rng.next_usize(out.len());
                let v = INTERESTING_BYTES
                    .get(rng.next_usize(INTERESTING_BYTES.len()))
                    .copied()
                    .unwrap_or(0);
                if let Some(b) = out.get_mut(i) {
                    *b = v;
                }
            }
            2 if out.len() >= 2 => {
                let i = rng.next_usize(out.len() - 1);
                let v = INTERESTING_U16
                    .get(rng.next_usize(INTERESTING_U16.len()))
                    .copied()
                    .unwrap_or(0)
                    .to_be_bytes();
                if let Some(s) = out.get_mut(i..i + 2) {
                    s.copy_from_slice(&v);
                }
            }
            3 if !out.is_empty() => {
                let s = rng.next_usize(out.len());
                let d = 1 + rng.next_usize((out.len() - s).min(32));
                let _ = out.drain(s..s + d);
            }
            4 if out.len() < MAX_MUTATED_LEN => {
                let pos = rng.next_usize(out.len() + 1);
                let add = 1 + rng.next_usize(16);
                let fill = rng.next_u8();
                let extra: Vec<u8> = (0..add)
                    .map(|_| if rng.next_u8() & 1 == 0 { rng.next_u8() } else { fill })
                    .collect();
                let _ = out.splice(pos..pos, extra);
            }
            5 => {
                let other = corpus.get(rng.next_usize(corpus.len())).map_or(&[][..], Vec::as_slice);
                out.truncate(rng.next_usize(out.len() + 1));
                if let Some(tail) = other.get(rng.next_usize(other.len() + 1)..) {
                    let take = tail.len().min(MAX_MUTATED_LEN.saturating_sub(out.len()));
                    if let Some(s) = tail.get(..take) {
                        out.extend_from_slice(s);
                    }
                }
            }
            _ => out.truncate(rng.next_usize(out.len() + 1)),
        }
    }
    out.truncate(MAX_MUTATED_LEN);
    out
}

pub fn parse_client_hello_rec(rec: &[u8]) -> Option<(Vec<u8>, [u8; 32], Vec<u8>)> {
    let raw_ch = rec.get(5..)?.to_vec();
    let mut r = Reader::new(raw_ch.get(4..)?);
    let _ = (r.read_u16().ok()?, r.read_bytes(32).ok()?);
    let sid: [u8; 32] = r.read_vec_u8().ok()?.try_into().ok()?;
    let _ = (r.read_vec_u16().ok()?, r.read_vec_u8().ok()?);
    let mut er = Reader::new(r.read_vec_u16().ok()?);
    let mut ks_pub = Vec::new();
    while !er.is_empty() {
        let (et, ed) = (er.read_u16().ok()?, er.read_vec_u16().ok()?);
        if et == EXT_KEY_SHARE {
            let mut lr = Reader::new(Reader::new(ed).read_vec_u16().ok()?);
            let _ = lr.read_u16().ok()?;
            ks_pub = lr.read_vec_u16().ok()?.to_vec();
        }
    }
    Some((raw_ch, sid, ks_pub))
}

/// Minimal in-process TLS 1.3 mock server for driving encrypted handshake and post-handshake states.
pub struct MockServer {
    pub client: TlsClient,
    pub srv_hs: TrafficCipher,
    hs_secret: Vec<u8>,
    s_hs: Vec<u8>,
    transcript: TranscriptHash,
    suite: CipherSuite,
}

impl MockServer {
    pub fn after_server_hello(config: TlsConfig, suite: CipherSuite) -> Option<Self> {
        let mut client = TlsClient::new(config).ok()?;
        let (raw_ch, sid, cli_pub) = parse_client_hello_rec(&client.drain_outbound())?;
        let srv_kex =
            KeyExchangeKeyPair::from_raw_secret(NamedGroup::X25519, &[0x33u8; 32]).ok()?;
        let srv_pub = srv_kex.public_key_bytes().to_vec();
        let dh = srv_kex.diffie_hellman(&cli_pub).ok()?;
        let sh_body = build_sh_body(&sid, suite, false, NamedGroup::X25519, &srv_pub, None);
        let sh_msg = wire::wrap_handshake(HS_SERVER_HELLO, &sh_body).ok()?;
        let sh_rec = wire::encode_record(CONTENT_HANDSHAKE, VERSION_TLS_1_2, &sh_msg).ok()?;
        let _ = client.feed_inbound(&sh_rec).ok()?;
        let alg = suite.hash_alg();
        let mut transcript = TranscriptHash::new();
        transcript.lock_alg(alg);
        transcript.update(&raw_ch);
        transcript.update(&sh_msg);
        let hs_secret = cipher::handshake_secret(alg, &dh).ok()?;
        let (_, s_hs) =
            cipher::handshake_traffic_secrets(alg, &hs_secret, &transcript.current_hash(alg).ok()?)
                .ok()?;
        let srv_hs = TrafficCipher::from_traffic_secret(suite, &s_hs).ok()?;
        Some(Self { client, srv_hs, hs_secret, s_hs, transcript, suite })
    }

    pub fn send_server_flight(&mut self, request_cert: bool) -> Option<HandshakeStatus> {
        let alg = self.suite.hash_alg();
        let mut flight = Vec::new();
        for (t, b) in [
            (HS_ENCRYPTED_EXTENSIONS, vec![0u8, 0]),
            (HS_CERTIFICATE_REQUEST, build_cert_req(b"ctx", &[SIG_RSA_PSS_RSAE_SHA256])),
            (HS_CERTIFICATE, build_cert()),
            (HS_CERTIFICATE_VERIFY, build_cv(SIG_RSA_PSS_RSAE_SHA256)),
        ] {
            if t == HS_CERTIFICATE_REQUEST && !request_cert {
                continue;
            }
            let msg = wire::wrap_handshake(t, &b).ok()?;
            self.transcript.update(&msg);
            flight.extend_from_slice(&msg);
        }
        let vd =
            cipher::finished_verify_data(alg, &self.s_hs, &self.transcript.current_hash(alg).ok()?)
                .ok()?;
        let fin = wire::encode_finished(&vd).ok()?;
        self.transcript.update(&fin);
        flight.extend_from_slice(&fin);
        let rec = enc_record(&mut self.srv_hs, CONTENT_HANDSHAKE, &flight);
        self.client.feed_inbound(&rec).ok()
    }

    pub fn finish_connected(mut self, request_cert: bool) -> Option<(TlsClient, TrafficCipher)> {
        let status = self.send_server_flight(request_cert)?;
        if matches!(status, HandshakeStatus::NeedsClientSignature { .. }) {
            let _ = self.client.provide_client_signature(&[0x55u8; 64]).ok()?;
        }
        let alg = self.suite.hash_alg();
        let app = cipher::app_and_exporter_secrets(
            alg,
            &self.hs_secret,
            &self.transcript.current_hash(alg).ok()?,
        )
        .ok()?;
        let srv_app = TrafficCipher::from_traffic_secret(self.suite, &app.server_app).ok()?;
        let _ = self.client.drain_outbound();
        Some((self.client, srv_app))
    }
}
