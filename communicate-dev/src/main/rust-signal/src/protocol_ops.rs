//! Stateful Signal protocol operations (PQXDH, Double Ratchet, SPQR, Sender Keys, Sealed Sender).

use std::time::SystemTime;

use libsignal_core::{DeviceId, ProtocolAddress};
use libsignal_protocol::{
    create_sender_key_distribution_message, group_decrypt, group_encrypt, kem,
    message_decrypt_prekey, message_decrypt_signal, message_encrypt, process_prekey_bundle,
    process_sender_key_distribution_message, sealed_sender_decrypt_to_usmc, sealed_sender_encrypt,
    CiphertextMessageType, IdentityKey, IdentityKeyStore, KyberPreKeyId, KyberPreKeyStore,
    PreKeyBundle, PreKeyId, PreKeySignalMessage, PreKeyStore, PublicKey, SenderCertificate,
    SenderKeyDistributionMessage, SenderKeyStore, SessionStore, SignalMessage, SignedPreKeyId,
    SignedPreKeyStore, Timestamp,
};
use rand::rngs::OsRng;
use rand::TryRngCore as _;
use uuid::Uuid;

use crate::{SignalError, StatusCode};

/// Sentinel `ciphertext_type` returned by sealed-sender encryption (matches `SignalE2E.SEALED_SENDER_TYPE`).
pub const SEALED_SENDER_TYPE: i32 = -1;

/// Result of encrypting a DM, group, or sealed-sender message.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EncryptedMessageData {
    /// Ciphertext message type (`CiphertextMessageType as u8`, or `-1` for sealed sender).
    pub ciphertext_type: i32,
    /// Remote registration id for the session (`0` for group messages).
    pub remote_registration_id: u32,
    /// Serialized ciphertext bytes.
    pub data: Vec<u8>,
}

/// Result of decrypting a sealed-sender envelope.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SealedDecryptData {
    /// Decrypted padded inner message bytes.
    pub padded_message: Vec<u8>,
    /// Authenticated sender UUID string from the validated `SenderCertificate`.
    pub sender_uuid: String,
    /// Authenticated sender device id.
    pub sender_device_id: u32,
}

/// Input parameters for [`run_process_pre_key_bundle`].
pub struct PreKeyBundleInput<'a> {
    /// Peer registration id.
    pub registration_id: u32,
    /// Optional one-time EC pre-key id and serialized 33-byte public key.
    pub pre_key: Option<(u32, &'a [u8])>,
    /// Peer signed pre-key id.
    pub signed_pre_key_id: u32,
    /// Peer signed pre-key serialized 33-byte public key.
    pub signed_pre_key_public: &'a [u8],
    /// `XEdDSA` signature over `signed_pre_key_public`.
    pub signed_pre_key_signature: &'a [u8],
    /// Peer serialized 33-byte identity public key.
    pub identity_key: &'a [u8],
    /// Peer Kyber-1024 pre-key id.
    pub kyber_pre_key_id: u32,
    /// Peer Kyber-1024 serialized 1569-byte public key.
    pub kyber_pre_key_public: &'a [u8],
    /// `XEdDSA` signature over `kyber_pre_key_public`.
    pub kyber_pre_key_signature: &'a [u8],
}

/// Borrowed view of all six Signal protocol stores passed to stateful protocol operations.
pub struct StoreViews<'a> {
    /// Session store.
    pub session: &'a mut dyn SessionStore,
    /// Identity key store.
    pub identity: &'a mut dyn IdentityKeyStore,
    /// One-time EC pre-key store.
    pub pre_key: &'a mut dyn PreKeyStore,
    /// Signed EC pre-key store.
    pub signed_pre_key: &'a dyn SignedPreKeyStore,
    /// Kyber pre-key store.
    pub kyber_pre_key: &'a mut dyn KyberPreKeyStore,
    /// Group sender-key store.
    pub sender_key: &'a mut dyn SenderKeyStore,
}

fn parse_device_id(id: u32) -> Result<DeviceId, SignalError> {
    let byte = u8::try_from(id)
        .map_err(|_| SignalError::invalid_arg(format!("device id out of range: {id}")))?;
    DeviceId::try_from(byte)
        .map_err(|_| SignalError::invalid_arg(format!("invalid device id: {id}")))
}

fn make_address(aci: &str, device_id: u32) -> Result<ProtocolAddress, SignalError> {
    Ok(ProtocolAddress::new(aci.to_owned(), parse_device_id(device_id)?))
}

/// Encrypt a 1:1 DM message for `(recipient_aci, recipient_device_id)`.
pub fn run_encrypt_dm(
    own_aci: &str,
    own_device_id: u32,
    recipient_aci: &str,
    recipient_device_id: u32,
    padded_plaintext: &[u8],
    session_store: &mut dyn SessionStore,
    identity_store: &mut dyn IdentityKeyStore,
) -> Result<EncryptedMessageData, SignalError> {
    let local = make_address(own_aci, own_device_id)?;
    let remote = make_address(recipient_aci, recipient_device_id)?;
    let mut rng = OsRng.unwrap_err();
    let msg = futures_executor::block_on(message_encrypt(
        padded_plaintext,
        &remote,
        &local,
        session_store,
        identity_store,
        SystemTime::now(),
        &mut rng,
    ))
    .map_err(|e| SignalError::from_protocol(&e))?;

    let remote_reg_id = futures_executor::block_on(session_store.load_session(&remote))
        .map_err(|e| SignalError::from_protocol(&e))?
        .and_then(|rec| rec.remote_registration_id().ok())
        .unwrap_or(0);

    Ok(EncryptedMessageData {
        ciphertext_type: i32::from(msg.message_type() as u8),
        remote_registration_id: remote_reg_id,
        data: msg.serialize().to_vec(),
    })
}

/// Decrypt a 1:1 DM message (`PreKeySignalMessage` when `is_pre_key`, else `SignalMessage`).
pub fn run_decrypt_dm(
    own_aci: &str,
    own_device_id: u32,
    sender_aci: &str,
    sender_device_id: u32,
    is_pre_key: bool,
    ciphertext: &[u8],
    stores: &mut StoreViews<'_>,
) -> Result<Vec<u8>, SignalError> {
    let local = make_address(own_aci, own_device_id)?;
    let remote = make_address(sender_aci, sender_device_id)?;
    let mut rng = OsRng.unwrap_err();
    if is_pre_key {
        let msg = PreKeySignalMessage::try_from(ciphertext)
            .map_err(|e| SignalError::from_protocol(&e))?;
        futures_executor::block_on(message_decrypt_prekey(
            &msg,
            &remote,
            &local,
            stores.session,
            stores.identity,
            stores.pre_key,
            stores.signed_pre_key,
            stores.kyber_pre_key,
            &mut rng,
        ))
        .map_err(|e| SignalError::from_protocol(&e))
    } else {
        let msg =
            SignalMessage::try_from(ciphertext).map_err(|e| SignalError::from_protocol(&e))?;
        futures_executor::block_on(message_decrypt_signal(
            &msg,
            &remote,
            &local,
            stores.session,
            stores.identity,
            &mut rng,
        ))
        .map_err(|e| SignalError::from_protocol(&e))
    }
}

/// Process a fetched peer `PreKeyBundle` to establish a PQXDH session.
pub fn run_process_pre_key_bundle(
    own_aci: &str,
    own_device_id: u32,
    recipient_aci: &str,
    recipient_device_id: u32,
    input: &PreKeyBundleInput<'_>,
    session_store: &mut dyn SessionStore,
    identity_store: &mut dyn IdentityKeyStore,
) -> Result<(), SignalError> {
    let local = make_address(own_aci, own_device_id)?;
    let device_id = parse_device_id(recipient_device_id)?;
    let remote = ProtocolAddress::new(recipient_aci.to_owned(), device_id);
    let pre_key = match input.pre_key {
        Some((id, bytes)) => {
            let pk = PublicKey::deserialize(bytes)
                .map_err(|e| SignalError::invalid_arg(format!("invalid EC pre-key: {e}")))?;
            Some((PreKeyId::from(id), pk))
        }
        None => None,
    };
    let signed_pub = PublicKey::deserialize(input.signed_pre_key_public)
        .map_err(|e| SignalError::invalid_arg(format!("invalid signed pre-key: {e}")))?;
    let kyber_pub = kem::PublicKey::deserialize(input.kyber_pre_key_public)
        .map_err(|e| SignalError::invalid_arg(format!("invalid Kyber pre-key: {e}")))?;
    let id_key = IdentityKey::decode(input.identity_key)
        .map_err(|e| SignalError::invalid_arg(format!("invalid identity key: {e}")))?;

    let bundle = PreKeyBundle::new(
        input.registration_id,
        device_id,
        pre_key,
        SignedPreKeyId::from(input.signed_pre_key_id),
        signed_pub,
        input.signed_pre_key_signature.to_vec(),
        KyberPreKeyId::from(input.kyber_pre_key_id),
        kyber_pub,
        input.kyber_pre_key_signature.to_vec(),
        id_key,
    )
    .map_err(|e| SignalError::from_protocol(&e))?;

    let mut rng = OsRng.unwrap_err();
    futures_executor::block_on(process_prekey_bundle(
        &remote,
        &local,
        session_store,
        identity_store,
        &bundle,
        SystemTime::now(),
        &mut rng,
    ))
    .map_err(|e| SignalError::from_protocol(&e))
}

/// Create a serialized `SenderKeyDistributionMessage` for a group distribution id.
pub fn run_create_sender_key_distribution(
    own_aci: &str,
    own_device_id: u32,
    distribution_id: &str,
    sender_key_store: &mut dyn SenderKeyStore,
) -> Result<Vec<u8>, SignalError> {
    let local = make_address(own_aci, own_device_id)?;
    let uuid = Uuid::parse_str(distribution_id)
        .map_err(|e| SignalError::invalid_arg(format!("invalid distribution id: {e}")))?;
    let mut rng = OsRng.unwrap_err();
    let skdm = futures_executor::block_on(create_sender_key_distribution_message(
        &local,
        uuid,
        sender_key_store,
        &mut rng,
    ))
    .map_err(|e| SignalError::from_protocol(&e))?;
    Ok(skdm.serialized().to_vec())
}

/// Process a peer's serialized `SenderKeyDistributionMessage`.
pub fn run_process_sender_key_distribution(
    sender_aci: &str,
    sender_device_id: u32,
    skdm_bytes: &[u8],
    sender_key_store: &mut dyn SenderKeyStore,
) -> Result<(), SignalError> {
    let sender = make_address(sender_aci, sender_device_id)?;
    let skdm = SenderKeyDistributionMessage::try_from(skdm_bytes)
        .map_err(|e| SignalError::from_protocol(&e))?;
    futures_executor::block_on(process_sender_key_distribution_message(
        &sender,
        &skdm,
        sender_key_store,
    ))
    .map_err(|e| SignalError::from_protocol(&e))
}

/// Encrypt a group message using our Sender Key for `distribution_id`.
pub fn run_encrypt_group(
    own_aci: &str,
    own_device_id: u32,
    distribution_id: &str,
    padded_plaintext: &[u8],
    sender_key_store: &mut dyn SenderKeyStore,
) -> Result<EncryptedMessageData, SignalError> {
    let local = make_address(own_aci, own_device_id)?;
    let uuid = Uuid::parse_str(distribution_id)
        .map_err(|e| SignalError::invalid_arg(format!("invalid distribution id: {e}")))?;
    let mut rng = OsRng.unwrap_err();
    let msg = futures_executor::block_on(group_encrypt(
        sender_key_store,
        &local,
        uuid,
        padded_plaintext,
        &mut rng,
    ))
    .map_err(|e| SignalError::from_protocol(&e))?;
    Ok(EncryptedMessageData {
        ciphertext_type: i32::from(CiphertextMessageType::SenderKey as u8),
        remote_registration_id: 0,
        data: msg.serialized().to_vec(),
    })
}

/// Decrypt a group Sender Key ciphertext from `(sender_aci, sender_device_id)`.
pub fn run_decrypt_group(
    sender_aci: &str,
    sender_device_id: u32,
    ciphertext: &[u8],
    sender_key_store: &mut dyn SenderKeyStore,
) -> Result<Vec<u8>, SignalError> {
    let sender = make_address(sender_aci, sender_device_id)?;
    futures_executor::block_on(group_decrypt(ciphertext, sender_key_store, &sender))
        .map_err(|e| SignalError::from_protocol(&e))
}

/// Encrypt a 1:1 message inside a Sealed Sender v1 envelope.
pub fn run_sealed_sender_encrypt(
    recipient_aci: &str,
    recipient_device_id: u32,
    padded_plaintext: &[u8],
    sender_cert_bytes: &[u8],
    session_store: &mut dyn SessionStore,
    identity_store: &mut dyn IdentityKeyStore,
) -> Result<EncryptedMessageData, SignalError> {
    let remote = make_address(recipient_aci, recipient_device_id)?;
    let sender_cert = SenderCertificate::deserialize(sender_cert_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid SenderCertificate: {e}")))?;
    let mut rng = OsRng.unwrap_err();
    let data = futures_executor::block_on(sealed_sender_encrypt(
        &remote,
        &sender_cert,
        padded_plaintext,
        session_store,
        identity_store,
        SystemTime::now(),
        &mut rng,
    ))
    .map_err(|e| SignalError::from_protocol(&e))?;

    let remote_reg_id = futures_executor::block_on(session_store.load_session(&remote))
        .map_err(|e| SignalError::from_protocol(&e))?
        .and_then(|rec| rec.remote_registration_id().ok())
        .unwrap_or(0);

    Ok(EncryptedMessageData {
        ciphertext_type: SEALED_SENDER_TYPE,
        remote_registration_id: remote_reg_id,
        data,
    })
}

/// Decrypt a Sealed Sender v1/v2 envelope, validating the embedded `SenderCertificate`
/// against any key in `trust_roots` at `timestamp_ms`.
pub fn run_sealed_sender_decrypt(
    own_aci: &str,
    own_device_id: u32,
    ciphertext: &[u8],
    trust_roots: &[Vec<u8>],
    timestamp_ms: u64,
    stores: &mut StoreViews<'_>,
) -> Result<SealedDecryptData, SignalError> {
    let local_device = parse_device_id(own_device_id)?;
    let local_addr = ProtocolAddress::new(own_aci.to_owned(), local_device);
    let usmc =
        futures_executor::block_on(sealed_sender_decrypt_to_usmc(ciphertext, stores.identity))
            .map_err(|e| SignalError::from_protocol(&e))?;

    let sender = usmc.sender().map_err(|e| SignalError::from_protocol(&e))?;
    let ts = Timestamp::from_epoch_millis(timestamp_ms);
    let mut cert_valid = false;
    for root_bytes in trust_roots {
        let root = PublicKey::deserialize(root_bytes)
            .map_err(|e| SignalError::invalid_arg(format!("invalid trust root: {e}")))?;
        if sender.validate(&root, ts).unwrap_or(false) {
            cert_valid = true;
            break;
        }
    }
    if !cert_valid {
        return Err(SignalError::new(
            StatusCode::Error,
            "sealed sender certificate trust root validation failed",
        ));
    }

    let sender_uuid = sender.sender_uuid().map_err(|e| SignalError::from_protocol(&e))?.to_owned();
    let sender_device = sender.sender_device_id().map_err(|e| SignalError::from_protocol(&e))?;
    if sender_uuid == own_aci && sender_device == local_device {
        return Err(SignalError::general("sealed sender self-send rejected"));
    }

    let remote_addr = ProtocolAddress::new(sender_uuid.clone(), sender_device);
    let msg_type = usmc.msg_type().map_err(|e| SignalError::from_protocol(&e))?;
    let contents = usmc.contents().map_err(|e| SignalError::from_protocol(&e))?;
    let mut rng = OsRng.unwrap_err();

    let padded_message = match msg_type {
        CiphertextMessageType::Whisper => {
            let msg =
                SignalMessage::try_from(contents).map_err(|e| SignalError::from_protocol(&e))?;
            futures_executor::block_on(message_decrypt_signal(
                &msg,
                &remote_addr,
                &local_addr,
                stores.session,
                stores.identity,
                &mut rng,
            ))
            .map_err(|e| SignalError::from_protocol(&e))?
        }
        CiphertextMessageType::PreKey => {
            let msg = PreKeySignalMessage::try_from(contents)
                .map_err(|e| SignalError::from_protocol(&e))?;
            futures_executor::block_on(message_decrypt_prekey(
                &msg,
                &remote_addr,
                &local_addr,
                stores.session,
                stores.identity,
                stores.pre_key,
                stores.signed_pre_key,
                stores.kyber_pre_key,
                &mut rng,
            ))
            .map_err(|e| SignalError::from_protocol(&e))?
        }
        CiphertextMessageType::SenderKey => {
            futures_executor::block_on(group_decrypt(contents, stores.sender_key, &remote_addr))
                .map_err(|e| SignalError::from_protocol(&e))?
        }
        CiphertextMessageType::Plaintext => {
            libsignal_protocol::PlaintextContent::try_from(contents)
                .map_err(|e| SignalError::from_protocol(&e))?
                .body()
                .to_vec()
        }
    };

    Ok(SealedDecryptData {
        padded_message,
        sender_uuid,
        sender_device_id: u32::from(u8::from(sender_device)),
    })
}
