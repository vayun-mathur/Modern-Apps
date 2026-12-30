//! TLS 1.3 cipher suites, transcript hashing, HKDF key schedule, AEAD record ciphers,
//! and RFC 8446 §7.5 / RFC 5705 keying-material export.

use crate::error::TlsError;
use aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes128Gcm, Aes256Gcm};
use chacha20poly1305::ChaCha20Poly1305;
use hkdf::Hkdf;
use hmac::{Hmac, Mac};
use sha2::{Digest, Sha256, Sha384};
use subtle::ConstantTimeEq;

/// Supported TLS 1.3 cipher suites (RFC 8446 Appendix B.4).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CipherSuite {
    /// `TLS_AES_128_GCM_SHA256` (`0x1301`).
    TlsAes128GcmSha256,
    /// `TLS_AES_256_GCM_SHA384` (`0x1302`).
    TlsAes256GcmSha384,
    /// `TLS_CHACHA20_POLY1305_SHA256` (`0x1303`).
    TlsChacha20Poly1305Sha256,
}

impl CipherSuite {
    /// Wire ID for `TLS_AES_128_GCM_SHA256`.
    pub const ID_AES_128_GCM_SHA256: u16 = 0x1301;
    /// Wire ID for `TLS_AES_256_GCM_SHA384`.
    pub const ID_AES_256_GCM_SHA384: u16 = 0x1302;
    /// Wire ID for `TLS_CHACHA20_POLY1305_SHA256`.
    pub const ID_CHACHA20_POLY1305_SHA256: u16 = 0x1303;

    /// Converts a 16-bit TLS cipher suite ID into a supported [`CipherSuite`].
    pub fn from_u16(id: u16) -> Option<Self> {
        match id {
            Self::ID_AES_128_GCM_SHA256 => Some(Self::TlsAes128GcmSha256),
            Self::ID_AES_256_GCM_SHA384 => Some(Self::TlsAes256GcmSha384),
            Self::ID_CHACHA20_POLY1305_SHA256 => Some(Self::TlsChacha20Poly1305Sha256),
            _ => None,
        }
    }

    /// Returns the 16-bit wire cipher suite ID.
    pub fn to_u16(self) -> u16 {
        match self {
            Self::TlsAes128GcmSha256 => Self::ID_AES_128_GCM_SHA256,
            Self::TlsAes256GcmSha384 => Self::ID_AES_256_GCM_SHA384,
            Self::TlsChacha20Poly1305Sha256 => Self::ID_CHACHA20_POLY1305_SHA256,
        }
    }

    /// Returns the hash algorithm paired with this cipher suite.
    pub fn hash_alg(self) -> HashAlg {
        match self {
            Self::TlsAes128GcmSha256 | Self::TlsChacha20Poly1305Sha256 => HashAlg::Sha256,
            Self::TlsAes256GcmSha384 => HashAlg::Sha384,
        }
    }

    /// AEAD symmetric key length in bytes.
    pub fn key_len(self) -> usize {
        match self {
            Self::TlsAes128GcmSha256 => 16,
            Self::TlsAes256GcmSha384 | Self::TlsChacha20Poly1305Sha256 => 32,
        }
    }
}

/// Hash algorithm used for the TLS 1.3 transcript and HKDF schedule.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HashAlg {
    /// SHA-256 (32-byte digest).
    Sha256,
    /// SHA-384 (48-byte digest).
    Sha384,
}

impl HashAlg {
    /// Digest length in bytes.
    pub fn digest_len(self) -> usize {
        match self {
            Self::Sha256 => 32,
            Self::Sha384 => 48,
        }
    }

    /// Computes `Hash(data)`.
    pub fn hash(self, data: &[u8]) -> Vec<u8> {
        match self {
            Self::Sha256 => Sha256::digest(data).to_vec(),
            Self::Sha384 => Sha384::digest(data).to_vec(),
        }
    }

    /// Computes `Hash("")`.
    pub fn empty_hash(self) -> Vec<u8> {
        self.hash(&[])
    }
}

/// Running handshake transcript hash.
///
/// Tracks both SHA-256 and SHA-384 until the server selects a cipher suite,
/// then locks to that suite's hash algorithm.
pub struct TranscriptHash {
    state: TranscriptState,
}

enum TranscriptState {
    Both(Box<Sha256>, Box<Sha384>),
    Sha256(Box<Sha256>),
    Sha384(Box<Sha384>),
}

impl Default for TranscriptHash {
    fn default() -> Self {
        Self::new()
    }
}

impl TranscriptHash {
    /// Creates an empty transcript tracking both SHA-256 and SHA-384.
    pub fn new() -> Self {
        Self { state: TranscriptState::Both(Box::new(Sha256::new()), Box::new(Sha384::new())) }
    }

    /// Appends raw handshake message bytes to the running transcript.
    pub fn update(&mut self, data: &[u8]) {
        match &mut self.state {
            TranscriptState::Both(h256, h384) => {
                h256.update(data);
                h384.update(data);
            }
            TranscriptState::Sha256(h) => h.update(data),
            TranscriptState::Sha384(h) => h.update(data),
        }
    }

    /// Locks the transcript to `alg` once `ServerHello` selects the cipher suite.
    pub fn lock_alg(&mut self, alg: HashAlg) {
        let next = match (&self.state, alg) {
            (TranscriptState::Both(h256, _), HashAlg::Sha256) => {
                Some(TranscriptState::Sha256(h256.clone()))
            }
            (TranscriptState::Both(_, h384), HashAlg::Sha384) => {
                Some(TranscriptState::Sha384(h384.clone()))
            }
            _ => None,
        };
        if let Some(s) = next {
            self.state = s;
        }
    }

    /// Replaces the `ClientHello1` transcript with a synthetic `message_hash`
    /// handshake message per RFC 8446 §4.4.1 upon receiving `HelloRetryRequest`.
    pub fn replace_with_message_hash(&mut self, alg: HashAlg) -> Result<(), TlsError> {
        let ch1_hash = self.current_hash(alg)?;
        let hash_len = u8::try_from(ch1_hash.len())
            .map_err(|_| TlsError::CryptoError("invalid hash length"))?;
        let header = [254u8, 0, 0, hash_len];
        match alg {
            HashAlg::Sha256 => {
                let mut h = Box::new(Sha256::new());
                h.update(header);
                h.update(&ch1_hash);
                self.state = TranscriptState::Sha256(h);
            }
            HashAlg::Sha384 => {
                let mut h = Box::new(Sha384::new());
                h.update(header);
                h.update(&ch1_hash);
                self.state = TranscriptState::Sha384(h);
            }
        }
        Ok(())
    }

    /// Clones and finalizes the transcript digest for `alg` without mutating state.
    pub fn current_hash(&self, alg: HashAlg) -> Result<Vec<u8>, TlsError> {
        match (&self.state, alg) {
            (TranscriptState::Both(h256, _), HashAlg::Sha256)
            | (TranscriptState::Sha256(h256), HashAlg::Sha256) => {
                Ok(h256.as_ref().clone().finalize().to_vec())
            }
            (TranscriptState::Both(_, h384), HashAlg::Sha384)
            | (TranscriptState::Sha384(h384), HashAlg::Sha384) => {
                Ok(h384.as_ref().clone().finalize().to_vec())
            }
            _ => Err(TlsError::InvalidState("transcript hash algorithm mismatch")),
        }
    }
}

/// Computes `HKDF-Extract(salt, ikm)` under `alg`.
pub fn hkdf_extract(alg: HashAlg, salt: &[u8], ikm: &[u8]) -> Vec<u8> {
    match alg {
        HashAlg::Sha256 => Hkdf::<Sha256>::extract(Some(salt), ikm).0.to_vec(),
        HashAlg::Sha384 => Hkdf::<Sha384>::extract(Some(salt), ikm).0.to_vec(),
    }
}

/// Computes `HKDF-Expand-Label(secret, label, context, length)` per RFC 8446 §7.1.
pub fn hkdf_expand_label(
    alg: HashAlg,
    secret: &[u8],
    label: &[u8],
    context: &[u8],
    length: usize,
) -> Result<Vec<u8>, TlsError> {
    let len_u16 = u16::try_from(length)
        .map_err(|_| TlsError::InvalidInput("HKDF-Expand-Label length exceeds u16"))?;
    let full_label_len = 6usize
        .checked_add(label.len())
        .and_then(|n| u8::try_from(n).ok())
        .ok_or(TlsError::InvalidInput("HKDF label too long"))?;
    let ctx_len =
        u8::try_from(context.len()).map_err(|_| TlsError::InvalidInput("HKDF context too long"))?;

    let mut info = Vec::with_capacity(2 + 1 + usize::from(full_label_len) + 1 + context.len());
    info.extend_from_slice(&len_u16.to_be_bytes());
    info.push(full_label_len);
    info.extend_from_slice(b"tls13 ");
    info.extend_from_slice(label);
    info.push(ctx_len);
    info.extend_from_slice(context);

    let mut out = vec![0u8; length];
    match alg {
        HashAlg::Sha256 => {
            let hk = Hkdf::<Sha256>::from_prk(secret)
                .map_err(|_| TlsError::CryptoError("invalid HKDF-SHA256 PRK"))?;
            hk.expand(&info, &mut out)
                .map_err(|_| TlsError::CryptoError("HKDF-SHA256 expand length invalid"))?;
        }
        HashAlg::Sha384 => {
            let hk = Hkdf::<Sha384>::from_prk(secret)
                .map_err(|_| TlsError::CryptoError("invalid HKDF-SHA384 PRK"))?;
            hk.expand(&info, &mut out)
                .map_err(|_| TlsError::CryptoError("HKDF-SHA384 expand length invalid"))?;
        }
    }
    Ok(out)
}

/// Computes `Derive-Secret(secret, label, transcript_hash)` per RFC 8446 §7.1.
pub fn derive_secret(
    alg: HashAlg,
    secret: &[u8],
    label: &[u8],
    transcript_hash: &[u8],
) -> Result<Vec<u8>, TlsError> {
    hkdf_expand_label(alg, secret, label, transcript_hash, alg.digest_len())
}

/// Computes `Derive-Secret(secret, label, "")` using `Hash("")`.
pub fn derive_secret_empty(alg: HashAlg, secret: &[u8], label: &[u8]) -> Result<Vec<u8>, TlsError> {
    let empty = alg.empty_hash();
    derive_secret(alg, secret, label, &empty)
}

/// Computes `HMAC(key, data)` under `alg`.
pub fn hmac_sign(alg: HashAlg, key: &[u8], data: &[u8]) -> Result<Vec<u8>, TlsError> {
    match alg {
        HashAlg::Sha256 => {
            let mut mac = <Hmac<Sha256> as KeyInit>::new_from_slice(key)
                .map_err(|_| TlsError::CryptoError("HMAC-SHA256 init failed"))?;
            mac.update(data);
            Ok(mac.finalize().into_bytes().to_vec())
        }
        HashAlg::Sha384 => {
            let mut mac = <Hmac<Sha384> as KeyInit>::new_from_slice(key)
                .map_err(|_| TlsError::CryptoError("HMAC-SHA384 init failed"))?;
            mac.update(data);
            Ok(mac.finalize().into_bytes().to_vec())
        }
    }
}

/// Verifies `HMAC(key, data) == expected` in constant time.
pub fn hmac_verify(alg: HashAlg, key: &[u8], data: &[u8], expected: &[u8]) -> Result<(), TlsError> {
    let actual = hmac_sign(alg, key, data)?;
    if actual.len() == expected.len() && bool::from(actual.as_slice().ct_eq(expected)) {
        Ok(())
    } else {
        Err(TlsError::FinishedVerifyFailed)
    }
}

/// Computes TLS 1.3 `Finished.verify_data` (RFC 8446 §4.4.4).
pub fn finished_verify_data(
    alg: HashAlg,
    traffic_secret: &[u8],
    transcript_hash: &[u8],
) -> Result<Vec<u8>, TlsError> {
    let finished_key = hkdf_expand_label(alg, traffic_secret, b"finished", &[], alg.digest_len())?;
    hmac_sign(alg, &finished_key, transcript_hash)
}

/// Computes the Early Secret `HKDF-Extract(0, 0)`.
pub fn early_secret(alg: HashAlg) -> Vec<u8> {
    let zeros = vec![0u8; alg.digest_len()];
    hkdf_extract(alg, &zeros, &zeros)
}

/// Computes the Handshake Secret from the ECDH shared secret.
pub fn handshake_secret(alg: HashAlg, dh_shared: &[u8]) -> Result<Vec<u8>, TlsError> {
    let early = early_secret(alg);
    let derived = derive_secret_empty(alg, &early, b"derived")?;
    Ok(hkdf_extract(alg, &derived, dh_shared))
}

/// Derives `(client_handshake_traffic_secret, server_handshake_traffic_secret)`.
pub fn handshake_traffic_secrets(
    alg: HashAlg,
    hs_secret: &[u8],
    ch_sh_hash: &[u8],
) -> Result<(Vec<u8>, Vec<u8>), TlsError> {
    let c_hs = derive_secret(alg, hs_secret, b"c hs traffic", ch_sh_hash)?;
    let s_hs = derive_secret(alg, hs_secret, b"s hs traffic", ch_sh_hash)?;
    Ok((c_hs, s_hs))
}

/// Application traffic secrets and exporter master secret derived after server `Finished`.
pub struct AppSecrets {
    /// `client_application_traffic_secret_0`.
    pub client_app: Vec<u8>,
    /// `server_application_traffic_secret_0`.
    pub server_app: Vec<u8>,
    /// `exporter_master_secret` (RFC 8446 §7.1 / §7.5).
    pub exporter: Vec<u8>,
}

/// Derives application traffic secrets and `exporter_master_secret` from
/// the Handshake Secret and transcript hash through server `Finished`.
pub fn app_and_exporter_secrets(
    alg: HashAlg,
    hs_secret: &[u8],
    server_finished_hash: &[u8],
) -> Result<AppSecrets, TlsError> {
    let derived = derive_secret_empty(alg, hs_secret, b"derived")?;
    let zeros = vec![0u8; alg.digest_len()];
    let master = hkdf_extract(alg, &derived, &zeros);
    let client_app = derive_secret(alg, &master, b"c ap traffic", server_finished_hash)?;
    let server_app = derive_secret(alg, &master, b"s ap traffic", server_finished_hash)?;
    let exporter = derive_secret(alg, &master, b"exp master", server_finished_hash)?;
    Ok(AppSecrets { client_app, server_app, exporter })
}

/// Rotates an application traffic secret per RFC 8446 §7.2 (`KeyUpdate`).
pub fn next_traffic_secret(alg: HashAlg, current_secret: &[u8]) -> Result<Vec<u8>, TlsError> {
    hkdf_expand_label(alg, current_secret, b"traffic upd", &[], alg.digest_len())
}

/// Exports keying material per RFC 8446 §7.5 / RFC 5705.
///
/// `label` is passed as raw bytes (preserving trailing NUL bytes such as `"adb-label\0"`).
/// When `context` is `None`, an empty context (`&[]`) is hashed per RFC 8446 §7.5.
pub fn export_keying_material(
    alg: HashAlg,
    exporter_master_secret: &[u8],
    label: &[u8],
    context: Option<&[u8]>,
    length: usize,
) -> Result<Vec<u8>, TlsError> {
    let derived = derive_secret_empty(alg, exporter_master_secret, label)?;
    let ctx_hash = alg.hash(context.unwrap_or(&[]));
    hkdf_expand_label(alg, &derived, b"exporter", &ctx_hash, length)
}

enum AeadKey {
    Aes128(Box<Aes128Gcm>),
    Aes256(Box<Aes256Gcm>),
    ChaCha20(Box<ChaCha20Poly1305>),
}

/// Per-direction TLS 1.3 AEAD record cipher with sequence-number nonce derivation.
pub struct TrafficCipher {
    key: AeadKey,
    iv: [u8; 12],
    seq: u64,
}

impl TrafficCipher {
    /// Derives the AEAD key and 12-byte IV from a TLS 1.3 traffic secret.
    pub fn from_traffic_secret(suite: CipherSuite, secret: &[u8]) -> Result<Self, TlsError> {
        let alg = suite.hash_alg();
        let key_bytes = hkdf_expand_label(alg, secret, b"key", &[], suite.key_len())?;
        let iv_vec = hkdf_expand_label(alg, secret, b"iv", &[], 12)?;
        let iv: [u8; 12] =
            iv_vec.try_into().map_err(|_| TlsError::CryptoError("invalid IV length"))?;
        let key = match suite {
            CipherSuite::TlsAes128GcmSha256 => {
                let c = Aes128Gcm::new_from_slice(&key_bytes)
                    .map_err(|_| TlsError::CryptoError("AES-128-GCM key init failed"))?;
                AeadKey::Aes128(Box::new(c))
            }
            CipherSuite::TlsAes256GcmSha384 => {
                let c = Aes256Gcm::new_from_slice(&key_bytes)
                    .map_err(|_| TlsError::CryptoError("AES-256-GCM key init failed"))?;
                AeadKey::Aes256(Box::new(c))
            }
            CipherSuite::TlsChacha20Poly1305Sha256 => {
                let c = ChaCha20Poly1305::new_from_slice(&key_bytes)
                    .map_err(|_| TlsError::CryptoError("ChaCha20-Poly1305 key init failed"))?;
                AeadKey::ChaCha20(Box::new(c))
            }
        };
        Ok(Self { key, iv, seq: 0 })
    }

    fn current_nonce(&self) -> [u8; 12] {
        let mut nonce = self.iv;
        let seq_bytes = self.seq.to_be_bytes();
        for (slot, &s) in nonce.iter_mut().skip(4).zip(seq_bytes.iter()) {
            *slot ^= s;
        }
        nonce
    }

    /// Encrypts one TLS 1.3 record inner plaintext with the 5-byte record header as AAD.
    pub fn encrypt(&mut self, aad: &[u8], plaintext: &[u8]) -> Result<Vec<u8>, TlsError> {
        if self.seq == u64::MAX {
            return Err(TlsError::SequenceOverflow);
        }
        let nonce = self.current_nonce();
        let payload = Payload { msg: plaintext, aad };
        let ciphertext = match &self.key {
            AeadKey::Aes128(c) => c.encrypt((&nonce).into(), payload),
            AeadKey::Aes256(c) => c.encrypt((&nonce).into(), payload),
            AeadKey::ChaCha20(c) => c.encrypt((&nonce).into(), payload),
        }
        .map_err(|_| TlsError::CryptoError("AEAD encrypt failed"))?;
        self.seq = self.seq.checked_add(1).ok_or(TlsError::SequenceOverflow)?;
        Ok(ciphertext)
    }

    /// Decrypts one TLS 1.3 ciphertext record with the 5-byte record header as AAD.
    pub fn decrypt(&mut self, aad: &[u8], ciphertext: &[u8]) -> Result<Vec<u8>, TlsError> {
        if self.seq == u64::MAX {
            return Err(TlsError::SequenceOverflow);
        }
        let nonce = self.current_nonce();
        let payload = Payload { msg: ciphertext, aad };
        let plaintext = match &self.key {
            AeadKey::Aes128(c) => c.decrypt((&nonce).into(), payload),
            AeadKey::Aes256(c) => c.decrypt((&nonce).into(), payload),
            AeadKey::ChaCha20(c) => c.decrypt((&nonce).into(), payload),
        }
        .map_err(|_| TlsError::BadRecordMac)?;
        self.seq = self.seq.checked_add(1).ok_or(TlsError::SequenceOverflow)?;
        Ok(plaintext)
    }
}
