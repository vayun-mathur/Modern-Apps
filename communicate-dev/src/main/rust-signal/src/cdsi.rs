//! Sans-I/O CDSI SGX DCAP attestation and `Noise_NKhfs_25519+Kyber1024_ChaChaPoly_SHA256` session.
//!
//! Kotlin drives the WebSocket transport over `:library:network`'s `WebSocketClient`
//! (`wss://cdsi.signal.org/v1/{mrenclave}/discovery`) and passes binary frames here for
//! pure-Rust SGX attestation verification, Noise handshake completion, and protobuf
//! request/response encryption and decoding.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, SystemTime};

use attest::client_connection::ClientConnection;
use attest::enclave::Handshake;
use attest::proto::cdsi::{ClientRequest, ClientResponse};
use libsignal_core::{Aci, Pni, E164};
use prost::Message as _;
use uuid::Uuid;

use crate::SignalError;

/// Length of one CDSI response triple: 8-byte BE E164 + 16-byte PNI + 16-byte ACI.
const CDSI_TRIPLE_LEN: usize = 40;
/// Maximum concurrent open CDSI sessions kept in the handle table.
const MAX_OPEN_SESSIONS: usize = 32;

enum CdsiSession {
    Handshaking(Box<Handshake>),
    Connected(ClientConnection),
}

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static SESSIONS: LazyLock<Mutex<HashMap<i64, CdsiSession>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

/// One discovered Signal account from a CDSI lookup.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CdsiEntry {
    /// Phone number formatted as `+<digits>`.
    pub e164: String,
    /// ACI UUID string, or `None` when withheld / unregistered.
    pub aci: Option<String>,
    /// PNI UUID string, or `None` when unregistered.
    pub pni: Option<String>,
}

/// Decoded and merged CDSI lookup response.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CdsiParsedResponse {
    /// Discovered entries.
    pub entries: Vec<CdsiEntry>,
    /// Continuation token returned by the enclave (empty if absent in this chunk).
    pub token: Vec<u8>,
    /// Rate-limit permits reported by the enclave.
    pub debug_permits_used: i32,
}

/// Production CDSI enclave MRENCLAVE hex string from libsignal `v0.101.2`.
pub fn enclave_id_prod_hex() -> String {
    hex::encode(attest::constants::ENCLAVE_ID_CDSI_PROD)
}

fn alloc_handle() -> i64 {
    loop {
        let h = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
        if h > 0 {
            return h;
        }
    }
}

/// Verify the server's SGX DCAP `ClientHandshakeStart` attestation message and produce the
/// client's initial post-quantum Noise handshake request alongside an opaque session handle.
pub fn handshake_start(
    attestation_msg: &[u8],
    current_time_secs: u64,
    mrenclave_override: Option<&[u8]>,
    advisories_override: Option<&[&str]>,
) -> Result<(i64, Vec<u8>), SignalError> {
    let mrenclave = mrenclave_override.unwrap_or(attest::constants::ENCLAVE_ID_CDSI_PROD);
    let current_time = SystemTime::UNIX_EPOCH + Duration::from_secs(current_time_secs);
    let handshake = match advisories_override {
        Some(adv) => attest::cds2::new_handshake_with_advisories(
            mrenclave,
            attestation_msg,
            current_time,
            adv,
        ),
        None => attest::cds2::new_handshake(mrenclave, attestation_msg, current_time),
    }
    .map_err(|e| SignalError::general(format!("CDSI SGX attestation failed: {e}")))?;

    let initial_request = handshake.initial_request().to_vec();
    let handle = alloc_handle();
    let mut map =
        SESSIONS.lock().map_err(|_| SignalError::general("CDSI session lock poisoned"))?;
    if map.len() >= MAX_OPEN_SESSIONS {
        return Err(SignalError::general("too many concurrent CDSI sessions"));
    }
    let _ = map.insert(handle, CdsiSession::Handshaking(Box::new(handshake)));
    Ok((handle, initial_request))
}

/// Complete the Noise handshake with the server's handshake response frame.
pub fn handshake_finish(handle: i64, server_response: &[u8]) -> Result<(), SignalError> {
    let mut map =
        SESSIONS.lock().map_err(|_| SignalError::general("CDSI session lock poisoned"))?;
    let session = map
        .remove(&handle)
        .ok_or_else(|| SignalError::invalid_arg("unknown CDSI session handle"))?;
    let CdsiSession::Handshaking(hs) = session else {
        let _ = map.insert(handle, session);
        return Err(SignalError::invalid_arg("CDSI session already connected"));
    };
    let conn = hs
        .complete(server_response)
        .map_err(|e| SignalError::general(format!("CDSI Noise handshake finish failed: {e}")))?;
    let _ = map.insert(handle, CdsiSession::Connected(conn));
    Ok(())
}

fn encode_e164s(e164s: &[String]) -> Result<Vec<u8>, SignalError> {
    let mut out = Vec::with_capacity(e164s.len().saturating_mul(8));
    for raw in e164s {
        let parsed: E164 = raw
            .parse()
            .map_err(|e| SignalError::invalid_arg(format!("invalid E.164 '{raw}': {e}")))?;
        out.extend_from_slice(&parsed.to_be_bytes());
    }
    Ok(out)
}

/// Encode and Noise-encrypt a CDSI `ClientRequest` frame.
pub fn encrypt_request(
    handle: i64,
    prev_e164s: &[String],
    new_e164s: &[String],
    token: &[u8],
) -> Result<Vec<u8>, SignalError> {
    let req = ClientRequest {
        aci_uak_pairs: Vec::new(),
        prev_e164s: encode_e164s(prev_e164s)?,
        new_e164s: encode_e164s(new_e164s)?,
        discard_e164s: Vec::new(),
        token: token.to_vec(),
        token_ack: false,
    };
    encrypt_client_request(handle, &req)
}

/// Encode and Noise-encrypt the CDSI `token_ack = true` request frame.
pub fn encrypt_token_ack(handle: i64) -> Result<Vec<u8>, SignalError> {
    let req = ClientRequest { token_ack: true, ..Default::default() };
    encrypt_client_request(handle, &req)
}

fn encrypt_client_request(handle: i64, req: &ClientRequest) -> Result<Vec<u8>, SignalError> {
    let plaintext = req.encode_to_vec();
    let mut map =
        SESSIONS.lock().map_err(|_| SignalError::general("CDSI session lock poisoned"))?;
    let session = map
        .get_mut(&handle)
        .ok_or_else(|| SignalError::invalid_arg("unknown CDSI session handle"))?;
    let CdsiSession::Connected(conn) = session else {
        return Err(SignalError::invalid_arg("CDSI handshake not finished"));
    };
    conn.send(&plaintext)
        .map_err(|e| SignalError::general(format!("CDSI Noise encrypt failed: {e}")))
}

/// Noise-decrypt a single incoming CDSI binary WebSocket frame into raw `ClientResponse` protobuf bytes.
pub fn decrypt_response(handle: i64, encrypted_frame: &[u8]) -> Result<Vec<u8>, SignalError> {
    let mut map =
        SESSIONS.lock().map_err(|_| SignalError::general("CDSI session lock poisoned"))?;
    let session = map
        .get_mut(&handle)
        .ok_or_else(|| SignalError::invalid_arg("unknown CDSI session handle"))?;
    let CdsiSession::Connected(conn) = session else {
        return Err(SignalError::invalid_arg("CDSI handshake not finished"));
    };
    conn.recv(encrypted_frame)
        .map_err(|e| SignalError::general(format!("CDSI Noise decrypt failed: {e}")))
}

/// Decode and merge one or more decrypted `ClientResponse` protobuf frames.
pub fn parse_client_responses(frames: &[Vec<u8>]) -> Result<CdsiParsedResponse, SignalError> {
    let mut merged = ClientResponse::default();
    for frame in frames {
        merged
            .merge(frame.as_slice())
            .map_err(|e| SignalError::general(format!("CDSI ClientResponse decode failed: {e}")))?;
    }
    if merged.e164_pni_aci_triples.len() % CDSI_TRIPLE_LEN != 0 {
        return Err(SignalError::general(format!(
            "invalid CDSI triples byte length {}",
            merged.e164_pni_aci_triples.len()
        )));
    }
    let mut entries = Vec::with_capacity(merged.e164_pni_aci_triples.len() / CDSI_TRIPLE_LEN);
    for chunk in merged.e164_pni_aci_triples.chunks_exact(CDSI_TRIPLE_LEN) {
        let e164_bytes: [u8; 8] = chunk
            .get(0..8)
            .and_then(|s| s.try_into().ok())
            .ok_or_else(|| SignalError::general("triple e164 slice error"))?;
        let pni_bytes: [u8; 16] = chunk
            .get(8..24)
            .and_then(|s| s.try_into().ok())
            .ok_or_else(|| SignalError::general("triple pni slice error"))?;
        let aci_bytes: [u8; 16] = chunk
            .get(24..40)
            .and_then(|s| s.try_into().ok())
            .ok_or_else(|| SignalError::general("triple aci slice error"))?;
        let Some(e164) = E164::from_be_bytes(e164_bytes) else {
            continue;
        };
        let pni_uuid = Uuid::from_bytes(pni_bytes);
        let aci_uuid = Uuid::from_bytes(aci_bytes);
        let pni = (!pni_uuid.is_nil()).then(|| Pni::from(pni_uuid).service_id_string());
        let aci = (!aci_uuid.is_nil()).then(|| Aci::from(aci_uuid).service_id_string());
        entries.push(CdsiEntry { e164: e164.to_string(), aci, pni });
    }
    Ok(CdsiParsedResponse {
        entries,
        token: merged.token,
        debug_permits_used: merged.debug_permits_used,
    })
}

/// Remove and drop a CDSI session handle (idempotent).
pub fn close_session(handle: i64) {
    if let Ok(mut map) = SESSIONS.lock() {
        let _ = map.remove(&handle);
    }
}
