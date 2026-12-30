//! Pure sans-I/O TLS 1.3 (RFC 8446) client state machine and record layer.

use crate::cipher::{self, CipherSuite, TrafficCipher, TranscriptHash};
use crate::error::{TlsError, ALERT_CLOSE_NOTIFY, ALERT_LEVEL_WARNING, ALERT_USER_CANCELED};
use crate::kex::{KeyExchangeKeyPair, NamedGroup};
use crate::wire::{
    self, ClientHelloParams, ParsedCertRequest, CONTENT_ALERT, CONTENT_APPLICATION_DATA,
    CONTENT_CHANGE_CIPHER_SPEC, CONTENT_HANDSHAKE, MAX_CIPHERTEXT_LEN, MAX_HANDSHAKE_LEN,
    MAX_PLAINTEXT_LEN, SIG_RSA_PSS_RSAE_SHA256, SIG_RSA_PSS_RSAE_SHA384, SIG_RSA_PSS_RSAE_SHA512,
    VERSION_TLS_1_0, VERSION_TLS_1_2,
};

const MAX_CCS_RECORDS: u8 = 4;
const MAX_HANDSHAKE_BUF_LEN: usize = MAX_HANDSHAKE_LEN + 4 + MAX_PLAINTEXT_LEN;
const MAX_PAUSED_RECORD_BUF_LEN: usize = MAX_HANDSHAKE_LEN + MAX_CIPHERTEXT_LEN + 5;

/// Configuration for a [`TlsClient`] connection.
#[derive(Debug, Clone)]
pub struct TlsConfig {
    /// Optional server hostname (sent as SNI only if a valid DNS name).
    pub server_name: Option<String>,
    /// Optional DER-encoded X.509 client certificate for mutual TLS.
    pub client_cert_der: Option<Vec<u8>>,
    /// Client signature schemes supported by the external signer, in preference order.
    pub client_sig_schemes: Vec<u16>,
    /// Initial ECDH group offered in `ClientHello1`'s `key_share`.
    pub offered_group: NamedGroup,
    /// All ECDH groups advertised in `supported_groups`.
    pub supported_groups: Vec<NamedGroup>,
    /// Cipher suites advertised in `ClientHello`.
    pub cipher_suites: Vec<CipherSuite>,
}

impl Default for TlsConfig {
    fn default() -> Self {
        Self {
            server_name: None,
            client_cert_der: None,
            client_sig_schemes: vec![
                SIG_RSA_PSS_RSAE_SHA256,
                SIG_RSA_PSS_RSAE_SHA384,
                SIG_RSA_PSS_RSAE_SHA512,
            ],
            offered_group: NamedGroup::X25519,
            supported_groups: vec![NamedGroup::X25519, NamedGroup::Secp256r1],
            cipher_suites: vec![
                CipherSuite::TlsAes128GcmSha256,
                CipherSuite::TlsAes256GcmSha384,
                CipherSuite::TlsChacha20Poly1305Sha256,
            ],
        }
    }
}

/// Progress indicator returned by [`TlsClient::feed_inbound`] and [`TlsClient::provide_client_signature`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum HandshakeStatus {
    /// Handshake is still in progress; drain outbound records and feed more peer bytes.
    InProgress,
    /// Server requested a client certificate; caller must sign `input` with `scheme`
    /// and pass the signature to [`TlsClient::provide_client_signature`].
    NeedsClientSignature {
        /// TLS `SignatureScheme` code point (e.g. `0x0804` for `rsa_pss_rsae_sha256`).
        scheme: u16,
        /// Exact `CertificateVerify` signing content per RFC 8446 §4.4.3.
        input: Vec<u8>,
    },
    /// Handshake is complete and application data / key export are available.
    Complete,
}

pub(crate) enum State {
    AwaitServerHello { hrr_received: bool },
    AwaitEncryptedExtensions,
    AwaitCertOrCertReq,
    AwaitCertificate,
    AwaitCertificateVerify,
    AwaitServerFinished,
    AwaitClientSignature { cert_msg: Vec<u8>, scheme: u16, input: Vec<u8> },
    Connected,
    Closed,
    Failed,
}

/// Pure sans-I/O TLS 1.3 client state machine.
pub struct TlsClient {
    pub(crate) config: TlsConfig,
    pub(crate) state: State,
    pub(crate) client_random: [u8; 32],
    pub(crate) session_id: [u8; 32],
    pub(crate) kex: Option<KeyExchangeKeyPair>,
    pub(crate) suite: Option<CipherSuite>,
    pub(crate) transcript: TranscriptHash,
    pub(crate) handshake_secret: Option<Vec<u8>>,
    pub(crate) client_hs_secret: Option<Vec<u8>>,
    pub(crate) server_hs_secret: Option<Vec<u8>>,
    pub(crate) client_app_secret: Option<Vec<u8>>,
    pub(crate) server_app_secret: Option<Vec<u8>>,
    pub(crate) exporter_master_secret: Option<Vec<u8>>,
    pub(crate) read_cipher: Option<TrafficCipher>,
    pub(crate) write_cipher: Option<TrafficCipher>,
    pub(crate) cert_request: Option<ParsedCertRequest>,
    pub(crate) ccs_sent: bool,
    pub(crate) ccs_received: u8,
    pub(crate) peer_closed: bool,
    pub(crate) in_record_buf: Vec<u8>,
    pub(crate) in_hs_buf: Vec<u8>,
    pub(crate) out_buf: Vec<u8>,
    pub(crate) app_read_buf: Vec<u8>,
}

impl TlsClient {
    /// Creates a new TLS 1.3 client and queues the initial `ClientHello` record.
    pub fn new(config: TlsConfig) -> Result<Self, TlsError> {
        if config.cipher_suites.is_empty() || config.supported_groups.is_empty() {
            return Err(TlsError::InvalidInput("empty cipher suites or supported groups"));
        }
        if !config.supported_groups.contains(&config.offered_group) {
            return Err(TlsError::InvalidInput("offered_group not in supported_groups"));
        }
        let mut client_random = [0u8; 32];
        let mut session_id = [0u8; 32];
        getrandom::fill(&mut client_random).map_err(|_| TlsError::RngFailed)?;
        getrandom::fill(&mut session_id).map_err(|_| TlsError::RngFailed)?;
        let kex = KeyExchangeKeyPair::generate(config.offered_group)?;

        let ch = wire::encode_client_hello(&ClientHelloParams {
            random: &client_random,
            session_id: &session_id,
            cipher_suites: &config.cipher_suites,
            server_name: config.server_name.as_deref(),
            supported_groups: &config.supported_groups,
            key_share: (kex.group(), kex.public_key_bytes()),
            cookie: None,
        })?;

        let mut transcript = TranscriptHash::new();
        transcript.update(&ch);
        let out_buf = wire::encode_record(CONTENT_HANDSHAKE, VERSION_TLS_1_0, &ch)?;

        Ok(Self {
            config,
            state: State::AwaitServerHello { hrr_received: false },
            client_random,
            session_id,
            kex: Some(kex),
            suite: None,
            transcript,
            handshake_secret: None,
            client_hs_secret: None,
            server_hs_secret: None,
            client_app_secret: None,
            server_app_secret: None,
            exporter_master_secret: None,
            read_cipher: None,
            write_cipher: None,
            cert_request: None,
            ccs_sent: false,
            ccs_received: 0,
            peer_closed: false,
            in_record_buf: Vec::new(),
            in_hs_buf: Vec::new(),
            out_buf,
            app_read_buf: Vec::new(),
        })
    }

    /// Feeds raw bytes received from the transport into the TLS state machine.
    pub fn feed_inbound(&mut self, data: &[u8]) -> Result<HandshakeStatus, TlsError> {
        if matches!(self.state, State::Failed) {
            return Err(TlsError::InvalidState("session previously failed"));
        }
        if matches!(self.state, State::Closed) {
            return Ok(self.current_status());
        }
        if matches!(self.state, State::AwaitClientSignature { .. })
            && self.in_record_buf.len().saturating_add(data.len()) > MAX_PAUSED_RECORD_BUF_LEN
        {
            self.state = State::Failed;
            return Err(TlsError::RecordOverflow);
        }
        self.in_record_buf.extend_from_slice(data);
        let res = self.process_records();
        if res.is_err() {
            self.state = State::Failed;
        }
        res
    }

    /// Completes client authentication with the external signature over `NeedsClientSignature.input`.
    pub fn provide_client_signature(
        &mut self,
        signature: &[u8],
    ) -> Result<HandshakeStatus, TlsError> {
        let (cert_msg, scheme) = match std::mem::replace(&mut self.state, State::Failed) {
            State::AwaitClientSignature { cert_msg, scheme, .. } => (cert_msg, scheme),
            other => {
                self.state = other;
                return Err(TlsError::InvalidState("not awaiting client signature"));
            }
        };
        let res = self.finish_client_auth(&cert_msg, scheme, signature);
        if res.is_err() {
            self.state = State::Failed;
        }
        res
    }

    /// Encrypts application data (splitting at 16 KiB boundaries) into the outbound buffer.
    pub fn write_app_data(&mut self, data: &[u8]) -> Result<(), TlsError> {
        if !matches!(self.state, State::Connected) {
            return Err(TlsError::InvalidState("write_app_data requires Connected state"));
        }
        for chunk in data.chunks(MAX_PLAINTEXT_LEN) {
            self.encrypt_and_queue(CONTENT_APPLICATION_DATA, chunk)?;
        }
        Ok(())
    }

    /// Initiates a post-handshake TLS 1.3 `KeyUpdate` (RFC 8446 §4.6.3).
    pub fn request_key_update(&mut self, request_peer_update: bool) -> Result<(), TlsError> {
        if !matches!(self.state, State::Connected) {
            return Err(TlsError::InvalidState("request_key_update requires Connected state"));
        }
        let ku = wire::encode_key_update(request_peer_update)?;
        self.encrypt_and_queue(CONTENT_HANDSHAKE, &ku)?;
        self.rotate_client_write_key()
    }

    /// Queues a `close_notify` alert record and transitions to `Closed`.
    pub fn close_notify(&mut self) -> Result<(), TlsError> {
        if matches!(self.state, State::Closed | State::Failed) {
            return Ok(());
        }
        let alert = [ALERT_LEVEL_WARNING, ALERT_CLOSE_NOTIFY];
        if self.write_cipher.is_some() {
            self.encrypt_and_queue(CONTENT_ALERT, &alert)?;
        } else {
            let rec = wire::encode_record(CONTENT_ALERT, VERSION_TLS_1_2, &alert)?;
            self.out_buf.extend_from_slice(&rec);
        }
        self.state = State::Closed;
        Ok(())
    }

    /// Exports keying material per RFC 8446 §7.5 / RFC 5705.
    pub fn export_keying_material(
        &self,
        label: &[u8],
        context: Option<&[u8]>,
        length: usize,
    ) -> Result<Vec<u8>, TlsError> {
        let suite = self.suite.ok_or(TlsError::InvalidState("handshake not complete"))?;
        let exporter = self
            .exporter_master_secret
            .as_deref()
            .ok_or(TlsError::InvalidState("exporter_master_secret not derived"))?;
        cipher::export_keying_material(suite.hash_alg(), exporter, label, context, length)
    }

    /// Returns the raw `exporter_master_secret` once derived (for test verification).
    pub fn exporter_master_secret(&self) -> Option<&[u8]> {
        self.exporter_master_secret.as_deref()
    }

    /// Returns the negotiated cipher suite once selected by `ServerHello`.
    pub fn negotiated_cipher_suite(&self) -> Option<CipherSuite> {
        self.suite
    }

    /// Returns `true` if the peer sent `close_notify`.
    pub fn is_peer_closed(&self) -> bool {
        self.peer_closed
    }

    /// Returns `true` if the handshake has completed and the session is open.
    pub fn is_connected(&self) -> bool {
        matches!(self.state, State::Connected)
    }

    /// Drains all queued outgoing TLS record bytes.
    pub fn drain_outbound(&mut self) -> Vec<u8> {
        std::mem::take(&mut self.out_buf)
    }

    /// Drains all decrypted inbound application data bytes.
    pub fn drain_app_data(&mut self) -> Vec<u8> {
        std::mem::take(&mut self.app_read_buf)
    }

    pub(crate) fn current_status(&self) -> HandshakeStatus {
        match &self.state {
            State::AwaitClientSignature { scheme, input, .. } => {
                HandshakeStatus::NeedsClientSignature { scheme: *scheme, input: input.clone() }
            }
            State::Connected | State::Closed => HandshakeStatus::Complete,
            _ => HandshakeStatus::InProgress,
        }
    }

    pub(crate) fn process_records(&mut self) -> Result<HandshakeStatus, TlsError> {
        let buf = std::mem::take(&mut self.in_record_buf);
        let mut offset = 0usize;
        let res = self.process_record_slice(&buf, &mut offset);
        if let Some(rem) = buf.get(offset..) {
            if !rem.is_empty() {
                self.in_record_buf.extend_from_slice(rem);
            }
        }
        res
    }

    fn process_record_slice(
        &mut self,
        buf: &[u8],
        offset: &mut usize,
    ) -> Result<HandshakeStatus, TlsError> {
        loop {
            if matches!(
                self.state,
                State::AwaitClientSignature { .. } | State::Closed | State::Failed
            ) {
                return Ok(self.current_status());
            }
            let Some(hdr_end) = offset.checked_add(5) else {
                return Err(TlsError::RecordOverflow);
            };
            let Some(header_slice) = buf.get(*offset..hdr_end) else {
                return Ok(self.current_status());
            };
            let header: [u8; 5] = header_slice
                .try_into()
                .map_err(|_| TlsError::DecodeError("short record header"))?;
            let content_type = header[0];
            let rec_len = usize::from(u16::from_be_bytes([header[3], header[4]]));
            let max_len =
                if self.read_cipher.is_some() { MAX_CIPHERTEXT_LEN } else { MAX_PLAINTEXT_LEN };
            if rec_len > max_len {
                return Err(TlsError::RecordOverflow);
            }
            let end = hdr_end.checked_add(rec_len).ok_or(TlsError::RecordOverflow)?;
            let Some(payload) = buf.get(hdr_end..end) else {
                return Ok(self.current_status());
            };
            *offset = end;
            self.handle_record(content_type, &header, payload)?;
        }
    }

    fn append_handshake_fragment(&mut self, fragment: &[u8]) -> Result<(), TlsError> {
        if fragment.is_empty() {
            return Err(TlsError::DecodeError("empty handshake fragment"));
        }
        if self.in_hs_buf.len().saturating_add(fragment.len()) > MAX_HANDSHAKE_BUF_LEN {
            return Err(TlsError::RecordOverflow);
        }
        self.in_hs_buf.extend_from_slice(fragment);
        self.pump_handshake()
    }

    fn handle_record(
        &mut self,
        content_type: u8,
        header: &[u8; 5],
        payload: &[u8],
    ) -> Result<(), TlsError> {
        match content_type {
            CONTENT_CHANGE_CIPHER_SPEC => {
                if matches!(self.state, State::Connected) {
                    return Err(TlsError::UnexpectedMessage("CCS after handshake"));
                }
                if payload != [1u8] {
                    return Err(TlsError::DecodeError("invalid ChangeCipherSpec payload"));
                }
                if self.ccs_received >= MAX_CCS_RECORDS {
                    return Err(TlsError::UnexpectedMessage("too many ChangeCipherSpec records"));
                }
                self.ccs_received = self.ccs_received.saturating_add(1);
                Ok(())
            }
            CONTENT_ALERT => self.handle_alert(payload),
            CONTENT_HANDSHAKE => {
                if self.read_cipher.is_some() {
                    return Err(TlsError::UnexpectedMessage(
                        "plaintext handshake after key switch",
                    ));
                }
                self.append_handshake_fragment(payload)
            }
            CONTENT_APPLICATION_DATA => {
                let cipher = self
                    .read_cipher
                    .as_mut()
                    .ok_or(TlsError::UnexpectedMessage("ciphertext before key derivation"))?;
                let mut inner = cipher.decrypt(header, payload)?;
                while inner.last() == Some(&0u8) {
                    let _ = inner.pop();
                }
                let inner_type =
                    inner.pop().ok_or(TlsError::DecodeError("empty TLS inner plaintext"))?;
                if inner.len() > MAX_PLAINTEXT_LEN {
                    return Err(TlsError::RecordOverflow);
                }
                match inner_type {
                    CONTENT_HANDSHAKE => self.append_handshake_fragment(&inner),
                    CONTENT_APPLICATION_DATA => {
                        if !matches!(self.state, State::Connected) {
                            return Err(TlsError::UnexpectedMessage("app data before Connected"));
                        }
                        self.app_read_buf.extend_from_slice(&inner);
                        Ok(())
                    }
                    CONTENT_ALERT => self.handle_alert(&inner),
                    _ => Err(TlsError::UnexpectedMessage("unknown inner content type")),
                }
            }
            _ => Err(TlsError::UnexpectedMessage("unknown record content type")),
        }
    }

    fn handle_alert(&mut self, payload: &[u8]) -> Result<(), TlsError> {
        let [level, description]: [u8; 2] =
            payload.try_into().map_err(|_| TlsError::DecodeError("invalid alert length"))?;
        if description == ALERT_CLOSE_NOTIFY {
            self.peer_closed = true;
            self.state = State::Closed;
            Ok(())
        } else if level == ALERT_LEVEL_WARNING && description == ALERT_USER_CANCELED {
            // RFC 8446 §6.1: `user_canceled` warning is non-fatal (JSSE sends it right before
            // `close_notify` on `SSLSocket.close()`); ignore and continue processing.
            Ok(())
        } else {
            Err(TlsError::PeerAlert { level, description })
        }
    }

    pub(crate) fn maybe_queue_ccs(&mut self) {
        if !self.ccs_sent {
            self.out_buf.extend_from_slice(&[
                CONTENT_CHANGE_CIPHER_SPEC,
                0x03,
                0x03,
                0x00,
                0x01,
                0x01,
            ]);
            self.ccs_sent = true;
        }
    }

    pub(crate) fn encrypt_and_queue(
        &mut self,
        inner_type: u8,
        plaintext: &[u8],
    ) -> Result<(), TlsError> {
        if plaintext.len() > MAX_PLAINTEXT_LEN {
            return Err(TlsError::RecordOverflow);
        }
        let mut inner = Vec::with_capacity(plaintext.len() + 1);
        inner.extend_from_slice(plaintext);
        inner.push(inner_type);

        let ct_len = u16::try_from(inner.len() + 16).map_err(|_| TlsError::RecordOverflow)?;
        let header =
            [CONTENT_APPLICATION_DATA, 0x03, 0x03, (ct_len >> 8) as u8, (ct_len & 0xff) as u8];
        let cipher =
            self.write_cipher.as_mut().ok_or(TlsError::InvalidState("missing write cipher"))?;
        let ciphertext = cipher.encrypt(&header, &inner)?;
        self.out_buf.extend_from_slice(&header);
        self.out_buf.extend_from_slice(&ciphertext);
        Ok(())
    }
}
