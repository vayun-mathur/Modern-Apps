//! Certificate parsing, message header inspection, and protobuf record operations.

use libsignal_core::DeviceId;
use libsignal_protocol::{
    kem, CiphertextMessageType, DecryptionErrorMessage, GenericSignedPreKey as _, KeyPair,
    KyberPreKeyId, KyberPreKeyRecord, PlaintextContent, PreKeyId, PreKeyRecord,
    PreKeySignalMessage, PrivateKey, PublicKey, SenderCertificate, ServerCertificate,
    SessionRecord, SignedPreKeyId, SignedPreKeyRecord, Timestamp,
};
use rand::rngs::OsRng;
use rand::TryRngCore as _;

use crate::{SignalError, StatusCode};

/// Parsed fields of a sealed-sender delivery certificate.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedCertData {
    /// Canonical serialized certificate bytes.
    pub serialized: Vec<u8>,
    /// Expiration timestamp in epoch milliseconds.
    pub expiration: u64,
    /// Whether the certificate embeds a sender E.164 phone number.
    pub includes_e164: bool,
}

/// Header fields extracted from a serialized `PreKeySignalMessage`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PreKeyHeaderData {
    /// Sender's registration id.
    pub registration_id: u32,
    /// Recipient's signed pre-key id referenced by the message.
    pub signed_pre_key_id: u32,
    /// Optional recipient one-time pre-key id.
    pub pre_key_id: Option<u32>,
    /// Serialized length of the sender's identity key (33 bytes).
    pub identity_key_size: usize,
}

/// Parse a serialized sealed-sender `SenderCertificate`.
pub fn parse_sender_certificate(cert_bytes: &[u8]) -> Result<ParsedCertData, SignalError> {
    let cert = SenderCertificate::deserialize(cert_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid SenderCertificate: {e}")))?;
    let serialized = cert.serialized().map_err(|e| SignalError::from_protocol(&e))?.to_vec();
    let expiration = cert.expiration().map_err(|e| SignalError::from_protocol(&e))?.epoch_millis();
    let includes_e164 = cert.sender_e164().map_err(|e| SignalError::from_protocol(&e))?.is_some();
    Ok(ParsedCertData { serialized, expiration, includes_e164 })
}

/// Build a serialized `PlaintextContent` carrying a `DecryptionErrorMessage`.
pub fn build_decryption_error_plaintext(
    original_content: &[u8],
    envelope_type: u8,
    timestamp_ms: u64,
    sender_device: u32,
) -> Result<Vec<u8>, SignalError> {
    let msg_type = CiphertextMessageType::try_from(envelope_type).map_err(|_| {
        SignalError::invalid_arg(format!("invalid ciphertext type {envelope_type}"))
    })?;
    let err_msg = DecryptionErrorMessage::for_original(
        original_content,
        msg_type,
        Timestamp::from_epoch_millis(timestamp_ms),
        sender_device,
    )
    .map_err(|e| SignalError::from_protocol(&e))?;
    let plaintext = PlaintextContent::from(err_msg);
    Ok(plaintext.serialized().to_vec())
}

/// Parse header fields from a serialized `PreKeySignalMessage`.
pub fn parse_pre_key_message_header(ciphertext: &[u8]) -> Result<PreKeyHeaderData, SignalError> {
    let msg = PreKeySignalMessage::try_from(ciphertext)
        .map_err(|e| SignalError::invalid_arg(format!("invalid PreKeySignalMessage: {e}")))?;
    Ok(PreKeyHeaderData {
        registration_id: msg.registration_id(),
        signed_pre_key_id: u32::from(msg.signed_pre_key_id()),
        pre_key_id: msg.pre_key_id().map(u32::from),
        identity_key_size: msg.identity_key().serialize().len(),
    })
}

/// Return true if `record_bytes` deserializes to a `SessionRecord` with an active sender chain.
pub fn session_has_sender_chain(record_bytes: &[u8]) -> Result<bool, SignalError> {
    if record_bytes.is_empty() {
        return Ok(false);
    }
    let record = SessionRecord::deserialize(record_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid SessionRecord: {e}")))?;
    record
        .has_usable_sender_chain(
            std::time::SystemTime::now(),
            libsignal_protocol::SessionUsabilityRequirements::empty(),
        )
        .map_err(|e| SignalError::from_protocol(&e))
}

/// Extract the remote registration id from a serialized `SessionRecord`.
pub fn session_remote_registration_id(record_bytes: &[u8]) -> Result<u32, SignalError> {
    let record = SessionRecord::deserialize(record_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid SessionRecord: {e}")))?;
    record.remote_registration_id().map_err(|e| SignalError::from_protocol(&e))
}

/// Archive the current state of a serialized `SessionRecord` (or create a fresh empty one).
pub fn archive_session_record(record_bytes: &[u8]) -> Result<Vec<u8>, SignalError> {
    let mut record = if record_bytes.is_empty() {
        SessionRecord::new_fresh()
    } else {
        SessionRecord::deserialize(record_bytes)
            .map_err(|e| SignalError::invalid_arg(format!("invalid SessionRecord: {e}")))?
    };
    record.archive_current_state().map_err(|e| SignalError::from_protocol(&e))?;
    record.serialize().map_err(|e| SignalError::from_protocol(&e))
}

/// Build a canonical serialized `PreKeyRecord` protobuf.
pub fn build_pre_key_record(id: u32, pub33: &[u8], priv32: &[u8]) -> Result<Vec<u8>, SignalError> {
    let pub_key = PublicKey::deserialize(pub33)
        .map_err(|e| SignalError::invalid_arg(format!("invalid pre-key public key: {e}")))?;
    let priv_key = PrivateKey::deserialize(priv32)
        .map_err(|e| SignalError::invalid_arg(format!("invalid pre-key private key: {e}")))?;
    let kp = KeyPair::new(pub_key, priv_key);
    PreKeyRecord::new(PreKeyId::from(id), &kp)
        .serialize()
        .map_err(|e| SignalError::from_protocol(&e))
}

/// Build a canonical serialized `SignedPreKeyRecord` protobuf.
pub fn build_signed_pre_key_record(
    id: u32,
    timestamp_ms: u64,
    pub33: &[u8],
    priv32: &[u8],
    signature: &[u8],
) -> Result<Vec<u8>, SignalError> {
    let pub_key = PublicKey::deserialize(pub33)
        .map_err(|e| SignalError::invalid_arg(format!("invalid signed pre-key public: {e}")))?;
    let priv_key = PrivateKey::deserialize(priv32)
        .map_err(|e| SignalError::invalid_arg(format!("invalid signed pre-key private: {e}")))?;
    let kp = KeyPair::new(pub_key, priv_key);
    SignedPreKeyRecord::new(
        SignedPreKeyId::from(id),
        Timestamp::from_epoch_millis(timestamp_ms),
        &kp,
        signature,
    )
    .serialize()
    .map_err(|e| SignalError::from_protocol(&e))
}

/// Extract the serialized 33-byte public key from a `SignedPreKeyRecord`.
pub fn signed_pre_key_record_public_key(record_bytes: &[u8]) -> Result<Vec<u8>, SignalError> {
    let rec = SignedPreKeyRecord::deserialize(record_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid SignedPreKeyRecord: {e}")))?;
    let pub_key = rec.public_key().map_err(|e| SignalError::from_protocol(&e))?;
    Ok(pub_key.serialize().to_vec())
}

/// Build a canonical serialized `KyberPreKeyRecord` protobuf.
pub fn build_kyber_pre_key_record(
    id: u32,
    timestamp_ms: u64,
    pub1569: &[u8],
    secret: &[u8],
    signature: &[u8],
) -> Result<Vec<u8>, SignalError> {
    let pub_key = kem::PublicKey::deserialize(pub1569)
        .map_err(|e| SignalError::invalid_arg(format!("invalid Kyber public key: {e}")))?;
    let sec_key = kem::SecretKey::deserialize(secret)
        .map_err(|e| SignalError::invalid_arg(format!("invalid Kyber secret key: {e}")))?;
    let kp = kem::KeyPair::new(pub_key, sec_key);
    KyberPreKeyRecord::new(
        KyberPreKeyId::from(id),
        Timestamp::from_epoch_millis(timestamp_ms),
        &kp,
        signature,
    )
    .serialize()
    .map_err(|e| SignalError::from_protocol(&e))
}

/// Create a signed `SenderCertificate` chained to a trust root private key (for unit tests).
pub fn test_create_sender_certificate(
    trust_priv32: &[u8],
    key_id: u32,
    sender_uuid: &str,
    sender_e164: Option<&str>,
    sender_device_id: u8,
    sender_pub33: &[u8],
    expiration_ms: u64,
) -> Result<Vec<u8>, SignalError> {
    let trust_priv = PrivateKey::deserialize(trust_priv32)
        .map_err(|e| SignalError::invalid_arg(format!("invalid trust private key: {e}")))?;
    let sender_pub = PublicKey::deserialize(sender_pub33)
        .map_err(|e| SignalError::invalid_arg(format!("invalid sender public key: {e}")))?;
    let device_id = DeviceId::try_from(sender_device_id)
        .map_err(|_| SignalError::invalid_arg("invalid sender device id"))?;
    let mut rng = OsRng.unwrap_err();
    let server_kp = KeyPair::generate(&mut rng);
    let server_cert = ServerCertificate::new(key_id, server_kp.public_key, &trust_priv, &mut rng)
        .map_err(|e| SignalError::from_protocol(&e))?;
    let sender_cert = SenderCertificate::new(
        sender_uuid.to_owned(),
        sender_e164.map(ToOwned::to_owned),
        sender_pub,
        device_id,
        Timestamp::from_epoch_millis(expiration_ms),
        server_cert,
        &server_kp.private_key,
        &mut rng,
    )
    .map_err(|e| SignalError::from_protocol(&e))?;
    sender_cert.serialized().map(<[u8]>::to_vec).map_err(|e| SignalError::from_protocol(&e))
}

/// Validate a serialized `SenderCertificate` against any trust root at `timestamp_ms`.
pub fn test_validate_sender_certificate(
    cert_bytes: &[u8],
    trust_roots: &[Vec<u8>],
    timestamp_ms: u64,
) -> Result<bool, SignalError> {
    let cert = SenderCertificate::deserialize(cert_bytes)
        .map_err(|e| SignalError::new(StatusCode::IllegalArgument, format!("invalid cert: {e}")))?;
    let ts = Timestamp::from_epoch_millis(timestamp_ms);
    for root_bytes in trust_roots {
        let root = PublicKey::deserialize(root_bytes)
            .map_err(|e| SignalError::invalid_arg(format!("invalid trust root: {e}")))?;
        if cert.validate(&root, ts).unwrap_or(false) {
            return Ok(true);
        }
    }
    Ok(false)
}
