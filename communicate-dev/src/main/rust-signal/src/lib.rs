//! Pure-Rust Signal protocol, `GroupsV2` zkgroup, and sans-I/O CDSI SGX attestation JNI crate
//! for `:communicate-dev`.

#![forbid(unsafe_code)]

pub mod cdsi;
pub mod crypto_ops;
mod jni_cdsi;
mod jni_crypto;
mod jni_protocol;
mod jni_records;
mod jni_store;
pub mod protocol_ops;
pub mod record_ops;

/// Status code prefix on framed JNI responses (`[status_u8, payload...]`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum StatusCode {
    /// Operation succeeded; remaining bytes are the operation-specific payload.
    Ok = 0,
    /// Peer presented an untrusted identity key (payload: UTF-8 peer name).
    UntrustedIdentity = 1,
    /// Requested pre-key, signed pre-key, or Kyber pre-key id was missing/invalid.
    InvalidKeyId = 2,
    /// No active session exists for the peer address.
    NoSession = 3,
    /// Last-resort Kyber pre-key base key was replayed.
    ReusedBaseKey = 4,
    /// Caller supplied malformed or out-of-range arguments.
    IllegalArgument = 5,
    /// General cryptographic, protocol, or attestation failure.
    Error = 6,
    /// CDSI server rejected the continuation token.
    CdsiInvalidToken = 7,
}

/// Typed error returned by pure-Rust Signal operations before framing across JNI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SignalError {
    /// Wire status code mapped to a Kotlin exception class by `SignalCryptoNative`.
    pub status: StatusCode,
    /// Human-readable diagnostic message (or peer name for [`StatusCode::UntrustedIdentity`]).
    pub message: String,
}

impl SignalError {
    /// Construct an error with an explicit [`StatusCode`] and diagnostic message.
    pub fn new(status: StatusCode, message: impl Into<String>) -> Self {
        Self { status, message: message.into() }
    }

    /// Construct an [`StatusCode::IllegalArgument`] error.
    pub fn invalid_arg(message: impl Into<String>) -> Self {
        Self::new(StatusCode::IllegalArgument, message)
    }

    /// Construct a general [`StatusCode::Error`] error.
    pub fn general(message: impl Into<String>) -> Self {
        Self::new(StatusCode::Error, message)
    }

    /// Map a [`libsignal_protocol::SignalProtocolError`] onto our typed status codes.
    pub fn from_protocol(err: &libsignal_protocol::SignalProtocolError) -> Self {
        use libsignal_protocol::SignalProtocolError as E;
        match err {
            E::UntrustedIdentity(addr) => {
                Self::new(StatusCode::UntrustedIdentity, addr.name().to_owned())
            }
            E::InvalidPreKeyId | E::InvalidSignedPreKeyId | E::InvalidKyberPreKeyId => {
                Self::new(StatusCode::InvalidKeyId, err.to_string())
            }
            E::SessionNotFound(_) => Self::new(StatusCode::NoSession, err.to_string()),
            E::InvalidArgument(msg) => Self::new(StatusCode::IllegalArgument, msg.clone()),
            _ => Self::new(StatusCode::Error, err.to_string()),
        }
    }
}

/// Frame a successful raw payload as `[StatusCode::Ok, payload...]`.
pub fn frame_ok(payload: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(1 + payload.len());
    out.push(StatusCode::Ok as u8);
    out.extend_from_slice(payload);
    out
}

/// Frame a typed [`SignalError`] as `[status_u8, utf8_message...]`.
pub fn frame_err(err: &SignalError) -> Vec<u8> {
    let msg = err.message.as_bytes();
    let mut out = Vec::with_capacity(1 + msg.len());
    out.push(err.status as u8);
    out.extend_from_slice(msg);
    out
}

/// Append a 4-byte big-endian length prefix followed by `bytes` to `buf`.
pub fn push_len_bytes(buf: &mut Vec<u8>, bytes: &[u8]) -> Result<(), SignalError> {
    let len = u32::try_from(bytes.len())
        .map_err(|_| SignalError::invalid_arg("payload exceeds u32::MAX bytes"))?;
    buf.extend_from_slice(&len.to_be_bytes());
    buf.extend_from_slice(bytes);
    Ok(())
}

/// Append a 4-byte big-endian signed integer to `buf`.
pub fn push_i32(buf: &mut Vec<u8>, value: i32) {
    buf.extend_from_slice(&value.to_be_bytes());
}

/// Append an 8-byte big-endian signed integer to `buf`.
pub fn push_i64(buf: &mut Vec<u8>, value: i64) {
    buf.extend_from_slice(&value.to_be_bytes());
}

/// Decode a sequence of `[u32_be_len, bytes...]` chunks from `input`.
pub fn decode_bytes_list(mut input: &[u8]) -> Result<Vec<Vec<u8>>, SignalError> {
    let mut items = Vec::new();
    while !input.is_empty() {
        let len_bytes: [u8; 4] = input
            .get(..4)
            .and_then(|s| s.try_into().ok())
            .ok_or_else(|| SignalError::invalid_arg("truncated list length prefix"))?;
        let len = usize::try_from(u32::from_be_bytes(len_bytes))
            .map_err(|_| SignalError::invalid_arg("list element length overflow"))?;
        input = input.get(4..).ok_or_else(|| SignalError::invalid_arg("truncated list body"))?;
        let elem =
            input.get(..len).ok_or_else(|| SignalError::invalid_arg("truncated list element"))?;
        items.push(elem.to_vec());
        input = input.get(len..).ok_or_else(|| SignalError::invalid_arg("truncated list tail"))?;
    }
    Ok(items)
}
