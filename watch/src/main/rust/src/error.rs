//! Error types and TLS alert constants for `watch_tls`.

use std::fmt;

/// TLS alert level: warning (RFC 8446 §6).
pub const ALERT_LEVEL_WARNING: u8 = 1;
/// TLS alert level: fatal (RFC 8446 §6).
pub const ALERT_LEVEL_FATAL: u8 = 2;
/// TLS alert description: `close_notify` (RFC 8446 §6.1).
pub const ALERT_CLOSE_NOTIFY: u8 = 0;
/// TLS alert description: `user_canceled` (RFC 8446 §6.1, non-fatal warning).
pub const ALERT_USER_CANCELED: u8 = 90;

/// Errors returned by the TLS 1.3 client state machine and crypto primitives.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TlsError {
    /// Operating system entropy source failed.
    RngFailed,
    /// Caller provided invalid arguments or configuration.
    InvalidInput(&'static str),
    /// Wire-format decoding error.
    DecodeError(&'static str),
    /// Unexpected TLS record or handshake message for the current state.
    UnexpectedMessage(&'static str),
    /// Server selected an unsupported or unoffered cipher suite.
    UnsupportedCipherSuite(u16),
    /// Server selected an unsupported or unoffered key-exchange group.
    UnsupportedGroup(u16),
    /// Server did not negotiate TLS 1.3 (`0x0304`).
    UnsupportedVersion(u16),
    /// Key exchange failed (invalid peer key share or weak shared secret).
    InvalidKeyShare,
    /// Cryptographic primitive failure (HKDF, HMAC, AEAD).
    CryptoError(&'static str),
    /// AEAD tag verification failed on an incoming TLS ciphertext record.
    BadRecordMac,
    /// Server `Finished` verify data did not match the handshake transcript.
    FinishedVerifyFailed,
    /// Peer sent a TLS alert other than `close_notify`.
    PeerAlert {
        /// Alert severity level (1 = warning, 2 = fatal).
        level: u8,
        /// Alert description code per RFC 8446 §6.2.
        description: u8,
    },
    /// Operation is invalid in the current connection state.
    InvalidState(&'static str),
    /// TLS record exceeded RFC 8446 length limits.
    RecordOverflow,
    /// Record sequence number exhausted (`2^64 - 1`).
    SequenceOverflow,
    /// Connection has already been closed.
    Closed,
}

impl fmt::Display for TlsError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::RngFailed => write!(f, "OS RNG failed"),
            Self::InvalidInput(msg) => write!(f, "invalid input: {msg}"),
            Self::DecodeError(msg) => write!(f, "TLS decode error: {msg}"),
            Self::UnexpectedMessage(msg) => write!(f, "unexpected TLS message: {msg}"),
            Self::UnsupportedCipherSuite(id) => write!(f, "unsupported cipher suite: 0x{id:04x}"),
            Self::UnsupportedGroup(id) => write!(f, "unsupported named group: 0x{id:04x}"),
            Self::UnsupportedVersion(v) => write!(f, "unsupported TLS version: 0x{v:04x}"),
            Self::InvalidKeyShare => write!(f, "invalid key share or weak ECDH shared secret"),
            Self::CryptoError(msg) => write!(f, "crypto error: {msg}"),
            Self::BadRecordMac => write!(f, "bad TLS record MAC"),
            Self::FinishedVerifyFailed => write!(f, "server Finished verification failed"),
            Self::PeerAlert { level, description } => {
                write!(f, "peer sent TLS alert level={level} description={description}")
            }
            Self::InvalidState(msg) => write!(f, "invalid TLS state: {msg}"),
            Self::RecordOverflow => write!(f, "TLS record length overflow"),
            Self::SequenceOverflow => write!(f, "TLS record sequence number overflow"),
            Self::Closed => write!(f, "TLS session is closed"),
        }
    }
}

impl std::error::Error for TlsError {}
