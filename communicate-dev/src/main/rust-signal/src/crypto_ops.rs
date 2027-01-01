//! Pure key-generation, `XEdDSA` signing/verification, safety numbers, and `GroupsV2` zkgroup ops.

use base64::Engine as _;
use libsignal_core::{Aci, Pni, ServiceId};
use libsignal_protocol::{
    kem, Fingerprint, IdentityKey, IdentityKeyPair, KeyPair, PrivateKey, PublicKey,
};
use rand::rngs::OsRng;
use rand::TryRngCore as _;
use zkgroup::auth::AuthCredentialWithPniResponse;
use zkgroup::groups::{GroupMasterKey, GroupSecretParams, UuidCiphertext};
use zkgroup::{
    deserialize as zk_deserialize, serialize as zk_serialize, RandomnessBytes, ServerPublicParams,
    ServerSecretParams,
};

use crate::SignalError;

const SAFETY_ITERATIONS: u32 = 5200;
const SAFETY_VERSION: u32 = 2;

/// Serialized public/private key pair returned by key-generation operations.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct KeyPairBytes {
    /// Serialized public key bytes (33B for EC, 1569B for Kyber-1024).
    pub public_key: Vec<u8>,
    /// Serialized private/secret key bytes.
    pub private_key: Vec<u8>,
}

/// Derived `GroupsV2` secret params and 32-byte group identifier.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GroupParamsBytes {
    /// Serialized `GroupSecretParams`.
    pub secret_params: Vec<u8>,
    /// 32-byte `GroupIdentifier`.
    pub group_identifier: Vec<u8>,
}

pub(crate) fn fill_random<const N: usize>() -> Result<[u8; N], SignalError> {
    let mut buf = [0u8; N];
    OsRng
        .try_fill_bytes(&mut buf)
        .map_err(|e| SignalError::general(format!("OS RNG failed: {e}")))?;
    Ok(buf)
}

pub(crate) fn parse_aci(s: &str) -> Result<Aci, SignalError> {
    let trimmed = s.trim();
    if let Some(aci) = Aci::parse_from_service_id_string(trimmed) {
        return Ok(aci);
    }
    let stripped =
        trimmed.strip_prefix("ACI:").or_else(|| trimmed.strip_prefix("aci:")).unwrap_or(trimmed);
    let uuid = uuid::Uuid::parse_str(stripped)
        .map_err(|e| SignalError::invalid_arg(format!("invalid ACI '{s}': {e}")))?;
    Ok(Aci::from(uuid))
}

pub(crate) fn parse_pni(s: &str) -> Result<Pni, SignalError> {
    let trimmed = s.trim();
    if let Some(pni) = Pni::parse_from_service_id_string(trimmed) {
        return Ok(pni);
    }
    let stripped =
        trimmed.strip_prefix("PNI:").or_else(|| trimmed.strip_prefix("pni:")).unwrap_or(trimmed);
    let uuid = uuid::Uuid::parse_str(stripped)
        .map_err(|e| SignalError::invalid_arg(format!("invalid PNI '{s}': {e}")))?;
    Ok(Pni::from(uuid))
}

/// Generate a fresh Signal `IdentityKeyPair`.
pub fn generate_identity_key_pair() -> KeyPairBytes {
    let mut rng = OsRng.unwrap_err();
    let kp = IdentityKeyPair::generate(&mut rng);
    KeyPairBytes {
        public_key: kp.public_key().serialize().to_vec(),
        private_key: kp.private_key().serialize().to_vec(),
    }
}

/// Generate a fresh Curve25519 `KeyPair`.
pub fn generate_ec_key_pair() -> KeyPairBytes {
    let mut rng = OsRng.unwrap_err();
    let kp = KeyPair::generate(&mut rng);
    KeyPairBytes {
        public_key: kp.public_key.serialize().to_vec(),
        private_key: kp.private_key.serialize().to_vec(),
    }
}

/// Sign `message` using `XEdDSA` with a 32-byte Curve25519 private key.
pub fn ec_sign(priv32: &[u8], message: &[u8]) -> Result<Vec<u8>, SignalError> {
    let priv_key = PrivateKey::deserialize(priv32)
        .map_err(|e| SignalError::invalid_arg(format!("invalid EC private key: {e}")))?;
    let mut rng = OsRng.unwrap_err();
    let sig = priv_key
        .calculate_signature(message, &mut rng)
        .map_err(|e| SignalError::general(format!("EC sign failed: {e}")))?;
    Ok(sig.into_vec())
}

/// Verify an `XEdDSA` signature over `message`.
pub fn ec_verify(
    pub_bytes: &[u8],
    is_raw32: bool,
    message: &[u8],
    sig64: &[u8],
) -> Result<bool, SignalError> {
    let pub_key = if is_raw32 {
        let raw: [u8; 32] = pub_bytes
            .try_into()
            .map_err(|_| SignalError::invalid_arg("raw EC public key must be 32 bytes"))?;
        PublicKey::from_djb_public_key_bytes(&raw)
            .map_err(|e| SignalError::invalid_arg(format!("invalid raw EC public key: {e}")))?
    } else {
        PublicKey::deserialize(pub_bytes)
            .map_err(|e| SignalError::invalid_arg(format!("invalid EC public key: {e}")))?
    };
    Ok(pub_key.verify_signature(message, sig64))
}

/// Strip the `0x05` DJB prefix from a serialized 33-byte EC public key.
pub fn ec_raw_public_key_bytes(serialized: &[u8]) -> Result<Vec<u8>, SignalError> {
    let pub_key = PublicKey::deserialize(serialized)
        .map_err(|e| SignalError::invalid_arg(format!("invalid EC public key: {e}")))?;
    Ok(pub_key.public_key_bytes().to_vec())
}

/// Verify a PNI alternate-identity signature over an ACI identity key.
pub fn verify_alternate_identity(
    pni_id_bytes: &[u8],
    aci_id_bytes: &[u8],
    sig: &[u8],
) -> Result<bool, SignalError> {
    let pni_id = IdentityKey::decode(pni_id_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid PNI identity key: {e}")))?;
    let aci_id = IdentityKey::decode(aci_id_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid ACI identity key: {e}")))?;
    pni_id
        .verify_alternate_identity(&aci_id, sig)
        .map_err(|e| SignalError::general(format!("verify_alternate_identity failed: {e}")))
}

/// Sign an ACI identity key as an alternate identity under a PNI identity key pair.
pub fn sign_alternate_identity(
    pni_pub33: &[u8],
    pni_priv32: &[u8],
    aci_pub33: &[u8],
) -> Result<Vec<u8>, SignalError> {
    let pni_pub = IdentityKey::decode(pni_pub33)
        .map_err(|e| SignalError::invalid_arg(format!("invalid PNI public key: {e}")))?;
    let pni_priv = PrivateKey::deserialize(pni_priv32)
        .map_err(|e| SignalError::invalid_arg(format!("invalid PNI private key: {e}")))?;
    let aci_pub = IdentityKey::decode(aci_pub33)
        .map_err(|e| SignalError::invalid_arg(format!("invalid ACI public key: {e}")))?;
    let ikp = IdentityKeyPair::new(pni_pub, pni_priv);
    let mut rng = OsRng.unwrap_err();
    ikp.sign_alternate_identity(&aci_pub, &mut rng)
        .map(Vec::from)
        .map_err(|e| SignalError::general(format!("sign_alternate_identity failed: {e}")))
}

/// Generate a Kyber-1024 KEM key pair (`0x08`-tagged public and secret serializations).
pub fn generate_kyber1024_key_pair() -> KeyPairBytes {
    let mut rng = OsRng.unwrap_err();
    let kp = kem::KeyPair::generate(kem::KeyType::Kyber1024, &mut rng);
    KeyPairBytes {
        public_key: kp.public_key.serialize().to_vec(),
        private_key: kp.secret_key.serialize().to_vec(),
    }
}

/// Compute the 60-digit Signal numeric safety number (v2, 5200 iterations).
pub fn compute_safety_number(
    local_aci: &str,
    local_id_key: &[u8],
    remote_aci: &str,
    remote_id_key: &[u8],
) -> Result<String, SignalError> {
    let local_bin = ServiceId::from(parse_aci(local_aci)?).service_id_binary();
    let remote_bin = ServiceId::from(parse_aci(remote_aci)?).service_id_binary();
    let local_key = IdentityKey::decode(local_id_key)
        .map_err(|e| SignalError::invalid_arg(format!("invalid local identity key: {e}")))?;
    let remote_key = IdentityKey::decode(remote_id_key)
        .map_err(|e| SignalError::invalid_arg(format!("invalid remote identity key: {e}")))?;
    let fp = Fingerprint::new(
        SAFETY_VERSION,
        SAFETY_ITERATIONS,
        &local_bin,
        &local_key,
        &remote_bin,
        &remote_key,
    )
    .map_err(|e| SignalError::general(format!("fingerprint computation failed: {e}")))?;
    fp.display_string().map_err(|e| SignalError::general(format!("fingerprint format failed: {e}")))
}

/// Derive `GroupsV2` `GroupSecretParams` and 32-byte `GroupIdentifier` from a 32-byte master key.
pub fn derive_group_secret_params(master_key32: &[u8]) -> Result<GroupParamsBytes, SignalError> {
    let mk_arr: [u8; 32] = master_key32
        .try_into()
        .map_err(|_| SignalError::invalid_arg("group master key must be 32 bytes"))?;
    let secret = GroupSecretParams::derive_from_master_key(GroupMasterKey::new(mk_arr));
    Ok(GroupParamsBytes {
        secret_params: zk_serialize(&secret),
        group_identifier: secret.get_group_identifier().to_vec(),
    })
}

/// Encrypt an ACI string into a `GroupsV2` `UuidCiphertext`.
pub fn zk_encrypt_service_id(
    secret_params_bytes: &[u8],
    aci: &str,
) -> Result<Vec<u8>, SignalError> {
    let params: GroupSecretParams = zk_deserialize(secret_params_bytes)
        .map_err(|_| SignalError::invalid_arg("invalid GroupSecretParams"))?;
    let service_id = ServiceId::from(parse_aci(aci)?);
    let ct = params.encrypt_service_id(service_id);
    Ok(zk_serialize(&ct))
}

/// Encrypt a `GroupsV2` attribute blob (e.g. group title).
pub fn zk_encrypt_group_blob(
    secret_params_bytes: &[u8],
    plaintext: &[u8],
) -> Result<Vec<u8>, SignalError> {
    let params: GroupSecretParams = zk_deserialize(secret_params_bytes)
        .map_err(|_| SignalError::invalid_arg("invalid GroupSecretParams"))?;
    let randomness: RandomnessBytes = fill_random()?;
    Ok(params.encrypt_blob(randomness, plaintext))
}

/// Decrypt a `GroupsV2` attribute blob.
pub fn zk_decrypt_group_blob(
    secret_params_bytes: &[u8],
    ciphertext: &[u8],
) -> Result<Vec<u8>, SignalError> {
    let params: GroupSecretParams = zk_deserialize(secret_params_bytes)
        .map_err(|_| SignalError::invalid_arg("invalid GroupSecretParams"))?;
    params
        .decrypt_blob(ciphertext)
        .map_err(|_| SignalError::general("group blob decryption failed"))
}

/// Decrypt a `GroupsV2` `UuidCiphertext`, returning `"<ACI:uuid>"` for ACI members or `None` for non-ACI.
pub fn zk_decrypt_group_uuid(
    secret_params_bytes: &[u8],
    uuid_ciphertext: &[u8],
) -> Result<Option<String>, SignalError> {
    let params: GroupSecretParams = zk_deserialize(secret_params_bytes)
        .map_err(|_| SignalError::invalid_arg("invalid GroupSecretParams"))?;
    let ct: UuidCiphertext = zk_deserialize(uuid_ciphertext)
        .map_err(|_| SignalError::invalid_arg("invalid UuidCiphertext"))?;
    let service_id = params
        .decrypt_service_id(ct)
        .map_err(|_| SignalError::general("uuid ciphertext decryption failed"))?;
    match service_id {
        ServiceId::Aci(aci) => Ok(Some(format!("<ACI:{}>", aci.service_id_string()))),
        ServiceId::Pni(_) => Ok(None),
    }
}

/// Build the `GroupsV2` Basic Authorization value (`base64(hex(publicParams):hex(presentation))`).
pub fn zk_build_group_auth(
    server_public_params: &[u8],
    secret_params_bytes: &[u8],
    aci: &str,
    pni: &str,
    redemption_time_seconds: u64,
    credential_bytes: &[u8],
) -> Result<String, SignalError> {
    let server_pub: ServerPublicParams = zk_deserialize(server_public_params)
        .map_err(|_| SignalError::invalid_arg("invalid ServerPublicParams"))?;
    let secret: GroupSecretParams = zk_deserialize(secret_params_bytes)
        .map_err(|_| SignalError::invalid_arg("invalid GroupSecretParams"))?;
    let parsed_aci = parse_aci(aci)?;
    let parsed_pni = parse_pni(pni)?;
    let response = AuthCredentialWithPniResponse::new(credential_bytes)
        .map_err(|_| SignalError::invalid_arg("invalid AuthCredentialWithPniResponse"))?;
    let credential = response
        .receive(
            &server_pub,
            parsed_aci,
            parsed_pni,
            zkgroup::Timestamp::from_epoch_seconds(redemption_time_seconds),
        )
        .map_err(|_| SignalError::general("zkgroup auth credential verification failed"))?;
    let randomness: RandomnessBytes = fill_random()?;
    let presentation = credential.present(&server_pub, &secret, randomness);
    let username = hex::encode(zk_serialize(&secret.get_public_params()));
    let password = hex::encode(zk_serialize(&presentation));
    let raw = format!("{username}:{password}");
    Ok(base64::engine::general_purpose::STANDARD.encode(raw.as_bytes()))
}

/// Generate a zkgroup `ServerSecretParams` and matching `ServerPublicParams` (for unit tests).
pub fn test_generate_server_secret_params() -> Result<KeyPairBytes, SignalError> {
    let randomness: RandomnessBytes = fill_random()?;
    let secret = ServerSecretParams::generate(randomness);
    Ok(KeyPairBytes {
        public_key: zk_serialize(&secret.get_public_params()),
        private_key: zk_serialize(&secret),
    })
}

/// Issue an `AuthCredentialWithPniResponse` from a `ServerSecretParams` (for unit tests).
pub fn test_issue_auth_credential_with_pni(
    server_secret_params: &[u8],
    aci: &str,
    pni: &str,
    redemption_time_seconds: u64,
) -> Result<Vec<u8>, SignalError> {
    let secret: ServerSecretParams = zk_deserialize(server_secret_params)
        .map_err(|_| SignalError::invalid_arg("invalid ServerSecretParams"))?;
    let parsed_aci = parse_aci(aci)?;
    let parsed_pni = parse_pni(pni)?;
    let randomness: RandomnessBytes = fill_random()?;
    let resp = zkgroup::auth::AuthCredentialWithPniZkcResponse::issue_credential(
        parsed_aci,
        parsed_pni,
        zkgroup::Timestamp::from_epoch_seconds(redemption_time_seconds),
        &secret,
        randomness,
    );
    Ok(zk_serialize(&resp))
}
