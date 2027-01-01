//! Comprehensive unit tests for `communicate_signal_pq`: all 33+ Signal protocol, zkgroup,
//! record, malformed-input safety, and sans-I/O CDSI SGX attestation operations.

#![forbid(unsafe_code)]

use std::error::Error;

use communicate_signal_pq::cdsi;
use communicate_signal_pq::crypto_ops;
use communicate_signal_pq::protocol_ops::{self, PreKeyBundleInput, StoreViews};
use communicate_signal_pq::record_ops;
use communicate_signal_pq::{decode_bytes_list, push_len_bytes, StatusCode};
use libsignal_protocol::{
    GenericSignedPreKey as _, IdentityKey, IdentityKeyPair, InMemSignalProtocolStore, KeyPair,
    KyberPreKeyId, KyberPreKeyRecord, KyberPreKeyStore as _, PreKeyId, PreKeyRecord,
    PreKeyStore as _, PrivateKey, PublicKey, SignedPreKeyId, SignedPreKeyRecord,
    SignedPreKeyStore as _, Timestamp,
};
use prost::Message as _;

type TestResult = Result<(), Box<dyn Error>>;

const ALICE_ACI: &str = "3f0e5a2c-1111-2222-3333-444455556666";
const ALICE_PNI: &str = "PNI:3f0e5a2c-1111-2222-3333-444455557777";
const BOB_ACI: &str = "7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff";
const DIST_ID: &str = "11111111-2222-3333-4444-555555555555";
const FIXED_TIME_MS: u64 = 1_700_000_000_000;
const FIXED_CERT_EXPIRY_MS: u64 = 1_700_086_400_000;
const FIXED_REDEMPTION_SEC: u64 = 1_699_920_000;

fn err(msg: impl Into<String>) -> Box<dyn Error> {
    Box::new(std::io::Error::other(msg.into()))
}

#[test]
fn key_gen_sign_verify_raw_bytes_kyber_and_alternate_identity() -> TestResult {
    let id = crypto_ops::generate_identity_key_pair();
    assert_eq!(id.public_key.len(), 33);
    assert_eq!(id.private_key.len(), 32);

    let ec = crypto_ops::generate_ec_key_pair();
    assert_eq!(ec.public_key.len(), 33);
    assert_eq!(ec.private_key.len(), 32);

    let msg = b"pure-rust-libsignal-payload";
    let sig = crypto_ops::ec_sign(&ec.private_key, msg).map_err(|e| err(e.message))?;
    assert_eq!(sig.len(), 64);
    assert!(crypto_ops::ec_verify(&ec.public_key, false, msg, &sig).map_err(|e| err(e.message))?);

    let raw32 = crypto_ops::ec_raw_public_key_bytes(&ec.public_key).map_err(|e| err(e.message))?;
    assert_eq!(raw32.len(), 32);
    assert!(crypto_ops::ec_verify(&raw32, true, msg, &sig).map_err(|e| err(e.message))?);
    assert!(!crypto_ops::ec_verify(&raw32, true, b"tampered", &sig).map_err(|e| err(e.message))?);

    let kyber = crypto_ops::generate_kyber1024_key_pair();
    assert_eq!(kyber.public_key.len(), 1569);
    assert_eq!(kyber.public_key.first().copied(), Some(0x08));
    assert!(!kyber.private_key.is_empty());

    let pni = crypto_ops::generate_identity_key_pair();
    let aci = crypto_ops::generate_identity_key_pair();
    let alt_sig =
        crypto_ops::sign_alternate_identity(&pni.public_key, &pni.private_key, &aci.public_key)
            .map_err(|e| err(e.message))?;
    assert!(crypto_ops::verify_alternate_identity(&pni.public_key, &aci.public_key, &alt_sig)
        .map_err(|e| err(e.message))?);
    assert!(!crypto_ops::verify_alternate_identity(&pni.public_key, &id.public_key, &alt_sig)
        .map_err(|e| err(e.message))?);
    Ok(())
}

#[test]
fn safety_number_and_zkgroup_full_round_trip() -> TestResult {
    let alice = crypto_ops::generate_identity_key_pair();
    let bob = crypto_ops::generate_identity_key_pair();
    let sn_a =
        crypto_ops::compute_safety_number(ALICE_ACI, &alice.public_key, BOB_ACI, &bob.public_key)
            .map_err(|e| err(e.message))?;
    let sn_b =
        crypto_ops::compute_safety_number(BOB_ACI, &bob.public_key, ALICE_ACI, &alice.public_key)
            .map_err(|e| err(e.message))?;
    assert_eq!(sn_a.len(), 60);
    assert_eq!(sn_a, sn_b);

    let master_key = [7u8; 32];
    let params = crypto_ops::derive_group_secret_params(&master_key).map_err(|e| err(e.message))?;
    assert_eq!(params.group_identifier.len(), 32);
    assert!(!params.secret_params.is_empty());

    let ct_uuid = crypto_ops::zk_encrypt_service_id(&params.secret_params, ALICE_ACI)
        .map_err(|e| err(e.message))?;
    let dec_uuid = crypto_ops::zk_decrypt_group_uuid(&params.secret_params, &ct_uuid)
        .map_err(|e| err(e.message))?;
    assert_eq!(dec_uuid.as_deref(), Some("<ACI:3f0e5a2c-1111-2222-3333-444455556666>"));

    let blob = b"secret-group-title";
    let ct_blob = crypto_ops::zk_encrypt_group_blob(&params.secret_params, blob)
        .map_err(|e| err(e.message))?;
    let dec_blob = crypto_ops::zk_decrypt_group_blob(&params.secret_params, &ct_blob)
        .map_err(|e| err(e.message))?;
    assert_eq!(dec_blob, blob);

    let server_kp = crypto_ops::test_generate_server_secret_params().map_err(|e| err(e.message))?;
    let cred = crypto_ops::test_issue_auth_credential_with_pni(
        &server_kp.private_key,
        ALICE_ACI,
        ALICE_PNI,
        FIXED_REDEMPTION_SEC,
    )
    .map_err(|e| err(e.message))?;
    let authz = crypto_ops::zk_build_group_auth(
        &server_kp.public_key,
        &params.secret_params,
        ALICE_ACI,
        ALICE_PNI,
        FIXED_REDEMPTION_SEC,
        &cred,
    )
    .map_err(|e| err(e.message))?;
    assert!(!authz.is_empty());
    Ok(())
}

#[test]
fn certificates_and_records_round_trip() -> TestResult {
    let trust = crypto_ops::generate_ec_key_pair();
    let id = crypto_ops::generate_identity_key_pair();
    let cert_bytes = record_ops::test_create_sender_certificate(
        &trust.private_key,
        1,
        ALICE_ACI,
        None,
        1,
        &id.public_key,
        FIXED_CERT_EXPIRY_MS,
    )
    .map_err(|e| err(e.message))?;

    let parsed = record_ops::parse_sender_certificate(&cert_bytes).map_err(|e| err(e.message))?;
    assert_eq!(parsed.expiration, FIXED_CERT_EXPIRY_MS);
    assert!(!parsed.includes_e164);
    assert_eq!(parsed.serialized, cert_bytes);
    assert!(record_ops::test_validate_sender_certificate(
        &cert_bytes,
        &[trust.public_key],
        FIXED_TIME_MS,
    )
    .map_err(|e| err(e.message))?);

    let ec = crypto_ops::generate_ec_key_pair();
    let pk_rec = record_ops::build_pre_key_record(5, &ec.public_key, &ec.private_key)
        .map_err(|e| err(e.message))?;
    assert!(!pk_rec.is_empty());

    let sig = crypto_ops::ec_sign(&id.private_key, &ec.public_key).map_err(|e| err(e.message))?;
    let spk_rec = record_ops::build_signed_pre_key_record(
        6,
        FIXED_TIME_MS,
        &ec.public_key,
        &ec.private_key,
        &sig,
    )
    .map_err(|e| err(e.message))?;
    assert_eq!(
        record_ops::signed_pre_key_record_public_key(&spk_rec).map_err(|e| err(e.message))?,
        ec.public_key
    );

    let kyber = crypto_ops::generate_kyber1024_key_pair();
    let ksig =
        crypto_ops::ec_sign(&id.private_key, &kyber.public_key).map_err(|e| err(e.message))?;
    let krec = record_ops::build_kyber_pre_key_record(
        7,
        FIXED_TIME_MS,
        &kyber.public_key,
        &kyber.private_key,
        &ksig,
    )
    .map_err(|e| err(e.message))?;
    assert!(!krec.is_empty());

    let archived_empty = record_ops::archive_session_record(&[]).map_err(|e| err(e.message))?;
    assert!(!record_ops::session_has_sender_chain(&archived_empty).map_err(|e| err(e.message))?);
    Ok(())
}

fn new_inmem_store(
    id_pub: &[u8],
    id_priv: &[u8],
    reg_id: u32,
) -> Result<InMemSignalProtocolStore, Box<dyn Error>> {
    let ikp = IdentityKeyPair::new(IdentityKey::decode(id_pub)?, PrivateKey::deserialize(id_priv)?);
    Ok(InMemSignalProtocolStore::new(ikp, reg_id)?)
}

fn decrypt_dm_inmem(
    own_aci: &str,
    sender_aci: &str,
    is_pre_key: bool,
    ct: &[u8],
    store: &mut InMemSignalProtocolStore,
) -> Result<Vec<u8>, communicate_signal_pq::SignalError> {
    let mut views = StoreViews {
        session: &mut store.session_store,
        identity: &mut store.identity_store,
        pre_key: &mut store.pre_key_store,
        signed_pre_key: &store.signed_pre_key_store,
        kyber_pre_key: &mut store.kyber_pre_key_store,
        sender_key: &mut store.sender_key_store,
    };
    protocol_ops::run_decrypt_dm(own_aci, 1, sender_aci, 1, is_pre_key, ct, &mut views)
}

#[test]
fn two_party_pqxdh_ratchet_group_sealed_sender_and_untrusted_identity() -> TestResult {
    let alice_id = crypto_ops::generate_identity_key_pair();
    let bob_id = crypto_ops::generate_identity_key_pair();
    let mut alice_store = new_inmem_store(&alice_id.public_key, &alice_id.private_key, 1001)?;
    let mut bob_store = new_inmem_store(&bob_id.public_key, &bob_id.private_key, 2002)?;

    // Bob's pre-keys
    let bob_pk = crypto_ops::generate_ec_key_pair();
    let bob_spk = crypto_ops::generate_ec_key_pair();
    let bob_spk_sig = crypto_ops::ec_sign(&bob_id.private_key, &bob_spk.public_key)
        .map_err(|e| err(e.message))?;
    let bob_kyber = crypto_ops::generate_kyber1024_key_pair();
    let bob_kyber_sig = crypto_ops::ec_sign(&bob_id.private_key, &bob_kyber.public_key)
        .map_err(|e| err(e.message))?;

    let pk_rec = PreKeyRecord::new(
        PreKeyId::from(10),
        &KeyPair::new(
            PublicKey::deserialize(&bob_pk.public_key)?,
            PrivateKey::deserialize(&bob_pk.private_key)?,
        ),
    );
    let spk_rec = SignedPreKeyRecord::new(
        SignedPreKeyId::from(20),
        Timestamp::from_epoch_millis(FIXED_TIME_MS),
        &KeyPair::new(
            PublicKey::deserialize(&bob_spk.public_key)?,
            PrivateKey::deserialize(&bob_spk.private_key)?,
        ),
        &bob_spk_sig,
    );
    let krec_bytes = record_ops::build_kyber_pre_key_record(
        30,
        FIXED_TIME_MS,
        &bob_kyber.public_key,
        &bob_kyber.private_key,
        &bob_kyber_sig,
    )
    .map_err(|e| err(e.message))?;
    let krec = KyberPreKeyRecord::deserialize(&krec_bytes)?;

    futures_executor::block_on(bob_store.save_pre_key(PreKeyId::from(10), &pk_rec))?;
    futures_executor::block_on(bob_store.save_signed_pre_key(SignedPreKeyId::from(20), &spk_rec))?;
    futures_executor::block_on(bob_store.save_kyber_pre_key(KyberPreKeyId::from(30), &krec))?;

    let bundle = PreKeyBundleInput {
        registration_id: 2002,
        pre_key: Some((10, &bob_pk.public_key)),
        signed_pre_key_id: 20,
        signed_pre_key_public: &bob_spk.public_key,
        signed_pre_key_signature: &bob_spk_sig,
        identity_key: &bob_id.public_key,
        kyber_pre_key_id: 30,
        kyber_pre_key_public: &bob_kyber.public_key,
        kyber_pre_key_signature: &bob_kyber_sig,
    };

    protocol_ops::run_process_pre_key_bundle(
        ALICE_ACI,
        1,
        BOB_ACI,
        1,
        &bundle,
        &mut alice_store.session_store,
        &mut alice_store.identity_store,
    )
    .map_err(|e| err(e.message))?;

    // Encrypt DM (PreKeySignalMessage) + parse header + build DecryptionErrorMessage
    let m1 = b"hello-pqxdh-spqr";
    let enc1 = protocol_ops::run_encrypt_dm(
        ALICE_ACI,
        1,
        BOB_ACI,
        1,
        m1,
        &mut alice_store.session_store,
        &mut alice_store.identity_store,
    )
    .map_err(|e| err(e.message))?;
    assert_eq!(enc1.remote_registration_id, 2002);
    let hdr = record_ops::parse_pre_key_message_header(&enc1.data).map_err(|e| err(e.message))?;
    assert_eq!(hdr.registration_id, 1001);
    assert_eq!(hdr.signed_pre_key_id, 20);
    assert_eq!(hdr.pre_key_id, Some(10));
    assert_eq!(hdr.identity_key_size, 33);

    let err_pt = record_ops::build_decryption_error_plaintext(
        &enc1.data,
        u8::try_from(enc1.ciphertext_type)?,
        FIXED_TIME_MS,
        1,
    )
    .map_err(|e| err(e.message))?;
    assert!(!err_pt.is_empty());

    // Bob decrypts PreKeySignalMessage, replies with Whisper SignalMessage
    let dec1 = decrypt_dm_inmem(BOB_ACI, ALICE_ACI, true, &enc1.data, &mut bob_store)
        .map_err(|e| err(e.message))?;
    assert_eq!(dec1, m1);

    let m2 = b"bob-reply-double-ratchet";
    let enc2 = protocol_ops::run_encrypt_dm(
        BOB_ACI,
        1,
        ALICE_ACI,
        1,
        m2,
        &mut bob_store.session_store,
        &mut bob_store.identity_store,
    )
    .map_err(|e| err(e.message))?;
    let dec2 = decrypt_dm_inmem(ALICE_ACI, BOB_ACI, false, &enc2.data, &mut alice_store)
        .map_err(|e| err(e.message))?;
    assert_eq!(dec2, m2);

    // Group Sender Keys
    let skdm = protocol_ops::run_create_sender_key_distribution(
        ALICE_ACI,
        1,
        DIST_ID,
        &mut alice_store.sender_key_store,
    )
    .map_err(|e| err(e.message))?;
    protocol_ops::run_process_sender_key_distribution(
        ALICE_ACI,
        1,
        &skdm,
        &mut bob_store.sender_key_store,
    )
    .map_err(|e| err(e.message))?;
    let g_enc = protocol_ops::run_encrypt_group(
        ALICE_ACI,
        1,
        DIST_ID,
        b"group-secret",
        &mut alice_store.sender_key_store,
    )
    .map_err(|e| err(e.message))?;
    let g_dec =
        protocol_ops::run_decrypt_group(ALICE_ACI, 1, &g_enc.data, &mut bob_store.sender_key_store)
            .map_err(|e| err(e.message))?;
    assert_eq!(g_dec, b"group-secret");

    // Sealed Sender encrypt + decrypt
    let trust = crypto_ops::generate_ec_key_pair();
    let alice_cert = record_ops::test_create_sender_certificate(
        &trust.private_key,
        1,
        ALICE_ACI,
        None,
        1,
        &alice_id.public_key,
        FIXED_CERT_EXPIRY_MS,
    )
    .map_err(|e| err(e.message))?;
    let s_enc = protocol_ops::run_sealed_sender_encrypt(
        BOB_ACI,
        1,
        b"sealed-payload",
        &alice_cert,
        &mut alice_store.session_store,
        &mut alice_store.identity_store,
    )
    .map_err(|e| err(e.message))?;
    assert_eq!(s_enc.ciphertext_type, protocol_ops::SEALED_SENDER_TYPE);
    let mut bob_views = StoreViews {
        session: &mut bob_store.session_store,
        identity: &mut bob_store.identity_store,
        pre_key: &mut bob_store.pre_key_store,
        signed_pre_key: &bob_store.signed_pre_key_store,
        kyber_pre_key: &mut bob_store.kyber_pre_key_store,
        sender_key: &mut bob_store.sender_key_store,
    };
    let s_dec = protocol_ops::run_sealed_sender_decrypt(
        BOB_ACI,
        1,
        &s_enc.data,
        &[trust.public_key],
        FIXED_TIME_MS,
        &mut bob_views,
    )
    .map_err(|e| err(e.message))?;
    assert_eq!(s_dec.padded_message, b"sealed-payload");
    assert_eq!(s_dec.sender_uuid, ALICE_ACI);
    assert_eq!(s_dec.sender_device_id, 1);

    // UntrustedIdentityException propagation
    let wrong_bob = crypto_ops::generate_identity_key_pair();
    let wrong_bundle = PreKeyBundleInput { identity_key: &wrong_bob.public_key, ..bundle };
    let untrusted = protocol_ops::run_process_pre_key_bundle(
        ALICE_ACI,
        1,
        BOB_ACI,
        1,
        &wrong_bundle,
        &mut alice_store.session_store,
        &mut alice_store.identity_store,
    );
    match untrusted {
        Err(e) => {
            assert_eq!(e.status, StatusCode::UntrustedIdentity);
            assert_eq!(e.message, BOB_ACI);
        }
        Ok(()) => return Err(err("expected UntrustedIdentity error")),
    }
    Ok(())
}

#[test]
fn cdsi_golden_sgx_attestation_and_response_parse() -> TestResult {
    let prod_hex = cdsi::enclave_id_prod_hex();
    assert_eq!(prod_hex.len(), 64);

    let mrenclave =
        include_bytes!("../../../../../third_party/libsignal/attest/tests/data/cdsi.mrenclave");
    let attestation_msg = include_bytes!(
        "../../../../../third_party/libsignal/attest/tests/data/cdsi.handshakestart"
    );
    let timestamp = u64::from_be_bytes(*include_bytes!(
        "../../../../../third_party/libsignal/attest/tests/data/cdsi.timestamp"
    ));
    let advisories_raw =
        include_bytes!("../../../../../third_party/libsignal/attest/tests/data/cdsi.advisories");
    let advisories_vec: Vec<String> = advisories_raw
        .split(|&b| b == b'\n')
        .map(|a| String::from_utf8(a.to_vec()))
        .collect::<Result<_, _>>()?;
    let advisories_refs: Vec<&str> = advisories_vec.iter().map(String::as_str).collect();

    let (handle, init_req) =
        cdsi::handshake_start(attestation_msg, timestamp, Some(mrenclave), Some(&advisories_refs))
            .map_err(|e| err(e.message))?;
    assert!(handle > 0);
    assert!(!init_req.is_empty());
    cdsi::close_session(handle);

    // Response parsing round-trip (40-byte triple: 8B E164 + 16B PNI + 16B ACI)
    let mut triple = Vec::with_capacity(40);
    triple.extend_from_slice(&18_005_550_101_u64.to_be_bytes());
    triple.extend_from_slice(&[0x11u8; 16]);
    triple.extend_from_slice(&[0x22u8; 16]);
    let resp_bytes = attest::proto::cdsi::ClientResponse {
        e164_pni_aci_triples: triple,
        token: b"tok-1".to_vec(),
        debug_permits_used: 3,
    }
    .encode_to_vec();
    let parsed = cdsi::parse_client_responses(&[resp_bytes]).map_err(|e| err(e.message))?;
    assert_eq!(parsed.token, b"tok-1");
    assert_eq!(parsed.debug_permits_used, 3);
    assert_eq!(parsed.entries.len(), 1);
    let first = parsed.entries.first().ok_or_else(|| err("missing entry"))?;
    assert_eq!(first.e164, "+18005550101");
    assert!(first.aci.is_some());
    assert!(first.pni.is_some());
    Ok(())
}

#[test]
fn malformed_and_truncated_inputs_never_panic() -> TestResult {
    let inputs: [&[u8]; 5] = [&[], &[0], &[0x05, 1, 2], &[0xff; 17], &[0xde, 0xad, 0xbe, 0xef]];
    for junk in inputs {
        assert!(crypto_ops::ec_sign(junk, b"msg").is_err());
        assert!(crypto_ops::ec_verify(junk, false, b"msg", junk).is_err());
        assert!(crypto_ops::ec_verify(junk, true, b"msg", junk).is_err());
        assert!(crypto_ops::ec_raw_public_key_bytes(junk).is_err());
        assert!(crypto_ops::verify_alternate_identity(junk, junk, junk).is_err());
        assert!(crypto_ops::compute_safety_number("bad", junk, "bad", junk).is_err());
        assert!(crypto_ops::derive_group_secret_params(junk).is_err());
        assert!(crypto_ops::zk_encrypt_service_id(junk, ALICE_ACI).is_err());
        assert!(crypto_ops::zk_encrypt_group_blob(junk, b"hi").is_err());
        assert!(crypto_ops::zk_decrypt_group_blob(junk, junk).is_err());
        assert!(crypto_ops::zk_decrypt_group_uuid(junk, junk).is_err());
        assert!(record_ops::parse_sender_certificate(junk).is_err());
        assert!(record_ops::parse_pre_key_message_header(junk).is_err());
        assert!(record_ops::signed_pre_key_record_public_key(junk).is_err());
        assert!(record_ops::build_pre_key_record(1, junk, junk).is_err());
        assert!(record_ops::build_kyber_pre_key_record(1, 0, junk, junk, junk).is_err());
        assert!(cdsi::handshake_start(junk, 1_700_000_000, None, None).is_err());
        assert!(cdsi::handshake_finish(999_999, junk).is_err());
        assert!(cdsi::decrypt_response(999_999, junk).is_err());
    }

    // List codec round-trip + truncation checks
    let mut encoded = Vec::new();
    push_len_bytes(&mut encoded, b"alpha").map_err(|e| err(e.message))?;
    push_len_bytes(&mut encoded, b"beta").map_err(|e| err(e.message))?;
    assert_eq!(
        decode_bytes_list(&encoded).map_err(|e| err(e.message))?,
        vec![b"alpha".to_vec(), b"beta".to_vec()]
    );
    assert!(decode_bytes_list(&[0, 0, 0, 10, 1, 2]).is_err());
    assert!(decode_bytes_list(&[0, 1]).is_err());
    Ok(())
}
