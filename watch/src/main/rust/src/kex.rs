//! Ephemeral ECDH key exchange for TLS 1.3 (`x25519` and `secp256r1`).

use crate::error::TlsError;
use p256::elliptic_curve::sec1::ToSec1Point;
use subtle::ConstantTimeEq;

/// Supported TLS 1.3 named key-exchange groups (RFC 8446 §4.2.7).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NamedGroup {
    /// X25519 (`0x001d`, RFC 7748).
    X25519,
    /// NIST P-256 / `secp256r1` (`0x0017`).
    Secp256r1,
}

impl NamedGroup {
    /// Wire code point for `X25519`.
    pub const CODE_X25519: u16 = 0x001d;
    /// Wire code point for `secp256r1`.
    pub const CODE_SECP256R1: u16 = 0x0017;

    /// Converts a wire `NamedGroup` value into a supported group.
    pub fn from_u16(value: u16) -> Option<Self> {
        match value {
            Self::CODE_X25519 => Some(Self::X25519),
            Self::CODE_SECP256R1 => Some(Self::Secp256r1),
            _ => None,
        }
    }

    /// Returns the 16-bit TLS wire code point.
    pub fn to_u16(self) -> u16 {
        match self {
            Self::X25519 => Self::CODE_X25519,
            Self::Secp256r1 => Self::CODE_SECP256R1,
        }
    }

    /// Expected byte length of the serialized public key share.
    pub fn public_key_len(self) -> usize {
        match self {
            Self::X25519 => 32,
            Self::Secp256r1 => 65,
        }
    }
}

/// An ephemeral client key-exchange keypair.
pub enum KeyExchangeKeyPair {
    /// X25519 ephemeral secret and 32-byte public key.
    X25519 {
        /// Private scalar.
        secret: x25519_dalek::StaticSecret,
        /// Encoded 32-byte public key.
        public: [u8; 32],
    },
    /// NIST P-256 ephemeral secret and 65-byte uncompressed SEC1 public key.
    Secp256r1 {
        /// Private scalar.
        secret: p256::SecretKey,
        /// Encoded 65-byte uncompressed SEC1 point (`0x04 || X || Y`).
        public: Vec<u8>,
    },
}

impl KeyExchangeKeyPair {
    /// Generates a fresh ephemeral keypair for `group` using OS entropy.
    pub fn generate(group: NamedGroup) -> Result<Self, TlsError> {
        match group {
            NamedGroup::X25519 => {
                let mut raw = [0u8; 32];
                getrandom::fill(&mut raw).map_err(|_| TlsError::RngFailed)?;
                Self::from_raw_secret(NamedGroup::X25519, &raw)
            }
            NamedGroup::Secp256r1 => {
                for _ in 0..64 {
                    let mut raw = [0u8; 32];
                    getrandom::fill(&mut raw).map_err(|_| TlsError::RngFailed)?;
                    if let Ok(kp) = Self::from_raw_secret(NamedGroup::Secp256r1, &raw) {
                        return Ok(kp);
                    }
                }
                Err(TlsError::RngFailed)
            }
        }
    }

    /// Constructs a keypair from raw 32-byte private key material (useful for test vectors).
    pub fn from_raw_secret(group: NamedGroup, raw: &[u8]) -> Result<Self, TlsError> {
        let bytes: [u8; 32] = raw.try_into().map_err(|_| TlsError::InvalidKeyShare)?;
        match group {
            NamedGroup::X25519 => {
                let secret = x25519_dalek::StaticSecret::from(bytes);
                let public = x25519_dalek::PublicKey::from(&secret).to_bytes();
                Ok(Self::X25519 { secret, public })
            }
            NamedGroup::Secp256r1 => {
                let secret =
                    p256::SecretKey::from_slice(&bytes).map_err(|_| TlsError::InvalidKeyShare)?;
                let point = secret.public_key().to_sec1_point(false);
                Ok(Self::Secp256r1 { secret, public: point.as_bytes().to_vec() })
            }
        }
    }

    /// Returns the named group of this keypair.
    pub fn group(&self) -> NamedGroup {
        match self {
            Self::X25519 { .. } => NamedGroup::X25519,
            Self::Secp256r1 { .. } => NamedGroup::Secp256r1,
        }
    }

    /// Returns the TLS `key_exchange` wire bytes for this public key.
    pub fn public_key_bytes(&self) -> &[u8] {
        match self {
            Self::X25519 { public, .. } => public.as_slice(),
            Self::Secp256r1 { public, .. } => public.as_slice(),
        }
    }

    /// Computes the ECDH shared secret with the peer's serialized public key.
    pub fn diffie_hellman(self, peer_public: &[u8]) -> Result<Vec<u8>, TlsError> {
        match self {
            Self::X25519 { secret, .. } => {
                let peer_bytes: [u8; 32] =
                    peer_public.try_into().map_err(|_| TlsError::InvalidKeyShare)?;
                let peer = x25519_dalek::PublicKey::from(peer_bytes);
                let shared = secret.diffie_hellman(&peer).to_bytes();
                // RFC 7748 §6.1 / RFC 8446 §7.4.2: reject the all-zero X25519 output.
                if bool::from(shared.ct_eq(&[0u8; 32])) {
                    return Err(TlsError::InvalidKeyShare);
                }
                Ok(shared.to_vec())
            }
            Self::Secp256r1 { secret, .. } => {
                if peer_public.len() != 65 || peer_public.first() != Some(&0x04) {
                    return Err(TlsError::InvalidKeyShare);
                }
                let peer = p256::PublicKey::from_sec1_bytes(peer_public)
                    .map_err(|_| TlsError::InvalidKeyShare)?;
                let shared =
                    p256::ecdh::diffie_hellman(secret.to_nonzero_scalar(), peer.as_affine());
                Ok(shared.raw_secret_bytes().to_vec())
            }
        }
    }
}
