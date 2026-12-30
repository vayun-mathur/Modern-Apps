//! TLS 1.3 handshake state transitions and post-handshake `KeyUpdate` handling.

use crate::cipher::{self, TrafficCipher};
use crate::client::{HandshakeStatus, State, TlsClient};
use crate::error::TlsError;
use crate::kex::KeyExchangeKeyPair;
use crate::wire::{
    self, ClientHelloParams, CONTENT_HANDSHAKE, HS_CERTIFICATE, HS_CERTIFICATE_REQUEST,
    HS_CERTIFICATE_VERIFY, HS_ENCRYPTED_EXTENSIONS, HS_FINISHED, HS_KEY_UPDATE,
    HS_NEW_SESSION_TICKET, HS_SERVER_HELLO, MAX_HANDSHAKE_LEN, MAX_PLAINTEXT_LEN, VERSION_TLS_1_2,
};
use subtle::ConstantTimeEq;

impl TlsClient {
    pub(crate) fn finish_client_auth(
        &mut self,
        cert_msg: &[u8],
        scheme: u16,
        signature: &[u8],
    ) -> Result<HandshakeStatus, TlsError> {
        self.maybe_queue_ccs();
        self.encrypt_and_queue(CONTENT_HANDSHAKE, cert_msg)?;
        let cv_msg = wire::encode_certificate_verify(scheme, signature)?;
        self.transcript.update(&cv_msg);
        self.encrypt_and_queue(CONTENT_HANDSHAKE, &cv_msg)?;
        self.send_client_finished()?;
        self.state = State::Connected;
        self.process_records()
    }

    pub(crate) fn pump_handshake(&mut self) -> Result<(), TlsError> {
        let buf = std::mem::take(&mut self.in_hs_buf);
        let mut offset = 0usize;
        let res = self.pump_handshake_slice(&buf, &mut offset);
        if let Some(rem) = buf.get(offset..) {
            if !rem.is_empty() {
                self.in_hs_buf.extend_from_slice(rem);
            }
        }
        res
    }

    fn pump_handshake_slice(&mut self, buf: &[u8], offset: &mut usize) -> Result<(), TlsError> {
        loop {
            let Some(hdr_end) = offset.checked_add(4) else {
                return Err(TlsError::RecordOverflow);
            };
            let Some(hdr) = buf.get(*offset..hdr_end) else {
                return Ok(());
            };
            let [msg_type, b0, b1, b2]: [u8; 4] =
                hdr.try_into().map_err(|_| TlsError::DecodeError("short handshake header"))?;
            let body_len = (usize::from(b0) << 16) | (usize::from(b1) << 8) | usize::from(b2);
            if body_len > MAX_HANDSHAKE_LEN {
                return Err(TlsError::RecordOverflow);
            }
            let end = hdr_end.checked_add(body_len).ok_or(TlsError::RecordOverflow)?;
            let Some(raw_msg) = buf.get(*offset..end) else {
                return Ok(());
            };
            let body =
                raw_msg.get(4..).ok_or(TlsError::DecodeError("handshake body slice error"))?;
            *offset = end;
            let has_trailing = *offset < buf.len();
            self.handle_handshake_msg(msg_type, raw_msg, body, has_trailing)?;
            if matches!(self.state, State::AwaitClientSignature { .. }) {
                return Ok(());
            }
        }
    }

    fn handle_handshake_msg(
        &mut self,
        msg_type: u8,
        raw_msg: &[u8],
        body: &[u8],
        has_trailing: bool,
    ) -> Result<(), TlsError> {
        match (&self.state, msg_type) {
            (State::AwaitServerHello { hrr_received }, HS_SERVER_HELLO) => {
                let was_hrr = *hrr_received;
                self.on_server_hello(was_hrr, raw_msg, body, has_trailing)
            }
            (State::AwaitEncryptedExtensions, HS_ENCRYPTED_EXTENSIONS) => {
                wire::parse_encrypted_extensions(body)?;
                self.transcript.update(raw_msg);
                self.state = State::AwaitCertOrCertReq;
                Ok(())
            }
            (State::AwaitCertOrCertReq, HS_CERTIFICATE_REQUEST) => {
                let req = wire::parse_certificate_request(body)?;
                self.transcript.update(raw_msg);
                self.cert_request = Some(req);
                self.state = State::AwaitCertificate;
                Ok(())
            }
            (State::AwaitCertOrCertReq | State::AwaitCertificate, HS_CERTIFICATE) => {
                wire::parse_certificate(body)?;
                self.transcript.update(raw_msg);
                self.state = State::AwaitCertificateVerify;
                Ok(())
            }
            (State::AwaitCertificateVerify, HS_CERTIFICATE_VERIFY) => {
                let _ = wire::parse_certificate_verify(body)?;
                self.transcript.update(raw_msg);
                self.state = State::AwaitServerFinished;
                Ok(())
            }
            (State::AwaitServerFinished, HS_FINISHED) => {
                self.on_server_finished(raw_msg, body, has_trailing)
            }
            (State::Connected, HS_NEW_SESSION_TICKET) => Ok(()),
            (State::Connected, HS_KEY_UPDATE) => self.on_key_update(body, has_trailing),
            _ => Err(TlsError::UnexpectedMessage("handshake message out of order")),
        }
    }

    fn on_server_hello(
        &mut self,
        hrr_received: bool,
        raw_msg: &[u8],
        body: &[u8],
        has_trailing: bool,
    ) -> Result<(), TlsError> {
        let sh = wire::parse_server_hello(body)?;
        if sh.session_id_echo.as_slice() != self.session_id.as_slice() {
            return Err(TlsError::DecodeError("ServerHello session_id mismatch"));
        }
        if !self.config.cipher_suites.contains(&sh.cipher_suite) {
            return Err(TlsError::UnsupportedCipherSuite(sh.cipher_suite.to_u16()));
        }
        if has_trailing {
            return Err(TlsError::UnexpectedMessage("trailing bytes after ServerHello"));
        }
        if sh.is_hrr {
            return self.on_hello_retry_request(hrr_received, raw_msg, sh);
        }

        if hrr_received && self.suite != Some(sh.cipher_suite) {
            return Err(TlsError::UnexpectedMessage("ServerHello cipher suite changed after HRR"));
        }
        let alg = sh.cipher_suite.hash_alg();
        self.suite = Some(sh.cipher_suite);
        self.transcript.lock_alg(alg);
        self.transcript.update(raw_msg);

        let (group, peer_pub) =
            sh.key_share.ok_or(TlsError::DecodeError("ServerHello missing key_share"))?;
        let kex = self.kex.take().ok_or(TlsError::InvalidState("missing client kex"))?;
        if kex.group() != group {
            return Err(TlsError::UnsupportedGroup(group.to_u16()));
        }
        let dh_shared = kex.diffie_hellman(&peer_pub)?;
        let hs_secret = cipher::handshake_secret(alg, &dh_shared)?;
        let ch_sh_hash = self.transcript.current_hash(alg)?;
        let (c_hs, s_hs) = cipher::handshake_traffic_secrets(alg, &hs_secret, &ch_sh_hash)?;

        self.read_cipher = Some(TrafficCipher::from_traffic_secret(sh.cipher_suite, &s_hs)?);
        self.write_cipher = Some(TrafficCipher::from_traffic_secret(sh.cipher_suite, &c_hs)?);
        self.handshake_secret = Some(hs_secret);
        self.client_hs_secret = Some(c_hs);
        self.server_hs_secret = Some(s_hs);
        self.state = State::AwaitEncryptedExtensions;
        Ok(())
    }

    fn on_hello_retry_request(
        &mut self,
        hrr_received: bool,
        raw_msg: &[u8],
        sh: wire::ParsedServerHello,
    ) -> Result<(), TlsError> {
        if hrr_received {
            return Err(TlsError::UnexpectedMessage("second HelloRetryRequest"));
        }
        let group = sh.hrr_group.ok_or(TlsError::DecodeError("HRR missing key_share group"))?;
        if !self.config.supported_groups.contains(&group) {
            return Err(TlsError::UnsupportedGroup(group.to_u16()));
        }
        if self.kex.as_ref().map(KeyExchangeKeyPair::group) == Some(group) {
            return Err(TlsError::UnexpectedMessage("HRR requested already-offered group"));
        }
        self.suite = Some(sh.cipher_suite);
        self.transcript.replace_with_message_hash(sh.cipher_suite.hash_alg())?;
        self.transcript.update(raw_msg);

        let new_kex = KeyExchangeKeyPair::generate(group)?;
        let ch2 = wire::encode_client_hello(&ClientHelloParams {
            random: &self.client_random,
            session_id: &self.session_id,
            cipher_suites: &self.config.cipher_suites,
            server_name: self.config.server_name.as_deref(),
            supported_groups: &self.config.supported_groups,
            key_share: (new_kex.group(), new_kex.public_key_bytes()),
            cookie: sh.cookie.as_deref(),
        })?;
        if ch2.len() > MAX_PLAINTEXT_LEN {
            return Err(TlsError::RecordOverflow);
        }
        self.kex = Some(new_kex);
        self.transcript.update(&ch2);
        self.maybe_queue_ccs();
        let rec = wire::encode_record(CONTENT_HANDSHAKE, VERSION_TLS_1_2, &ch2)?;
        self.out_buf.extend_from_slice(&rec);
        self.state = State::AwaitServerHello { hrr_received: true };
        Ok(())
    }

    fn on_server_finished(
        &mut self,
        raw_msg: &[u8],
        body: &[u8],
        has_trailing: bool,
    ) -> Result<(), TlsError> {
        let suite = self.suite.ok_or(TlsError::InvalidState("missing cipher suite"))?;
        let alg = suite.hash_alg();
        let s_hs = self
            .server_hs_secret
            .as_deref()
            .ok_or(TlsError::InvalidState("missing server_hs_secret"))?;
        let hs_secret = self
            .handshake_secret
            .as_deref()
            .ok_or(TlsError::InvalidState("missing handshake_secret"))?;

        let before_fin = self.transcript.current_hash(alg)?;
        let expected = cipher::finished_verify_data(alg, s_hs, &before_fin)?;
        if body.len() != expected.len() || !bool::from(body.ct_eq(&expected)) {
            return Err(TlsError::FinishedVerifyFailed);
        }
        if has_trailing {
            return Err(TlsError::UnexpectedMessage("trailing bytes after server Finished"));
        }

        self.transcript.update(raw_msg);
        let after_fin = self.transcript.current_hash(alg)?;
        let app = cipher::app_and_exporter_secrets(alg, hs_secret, &after_fin)?;
        self.read_cipher = Some(TrafficCipher::from_traffic_secret(suite, &app.server_app)?);
        self.client_app_secret = Some(app.client_app);
        self.server_app_secret = Some(app.server_app);
        self.exporter_master_secret = Some(app.exporter);

        if let Some(req) = self.cert_request.take() {
            let mutual_scheme = self
                .config
                .client_sig_schemes
                .iter()
                .copied()
                .find(|s| req.sig_algorithms.contains(s));
            if let (Some(cert_der), Some(scheme)) =
                (self.config.client_cert_der.as_deref(), mutual_scheme)
            {
                let cert_msg = wire::encode_certificate(&req.context, Some(cert_der))?;
                self.transcript.update(&cert_msg);
                let cert_hash = self.transcript.current_hash(alg)?;
                let mut input = Vec::with_capacity(64 + 34 + cert_hash.len());
                input.extend_from_slice(&[0x20u8; 64]);
                input.extend_from_slice(b"TLS 1.3, client CertificateVerify\0");
                input.extend_from_slice(&cert_hash);
                self.state = State::AwaitClientSignature { cert_msg, scheme, input };
                return Ok(());
            }
            self.maybe_queue_ccs();
            let empty_cert = wire::encode_certificate(&req.context, None)?;
            self.transcript.update(&empty_cert);
            self.encrypt_and_queue(CONTENT_HANDSHAKE, &empty_cert)?;
        } else {
            self.maybe_queue_ccs();
        }

        self.send_client_finished()?;
        self.state = State::Connected;
        Ok(())
    }

    pub(crate) fn send_client_finished(&mut self) -> Result<(), TlsError> {
        let suite = self.suite.ok_or(TlsError::InvalidState("missing cipher suite"))?;
        let alg = suite.hash_alg();
        let c_hs = self
            .client_hs_secret
            .as_deref()
            .ok_or(TlsError::InvalidState("missing client_hs_secret"))?;
        let hash = self.transcript.current_hash(alg)?;
        let verify_data = cipher::finished_verify_data(alg, c_hs, &hash)?;
        let fin_msg = wire::encode_finished(&verify_data)?;
        self.transcript.update(&fin_msg);
        self.encrypt_and_queue(CONTENT_HANDSHAKE, &fin_msg)?;

        let c_ap = self
            .client_app_secret
            .as_deref()
            .ok_or(TlsError::InvalidState("missing client_app_secret"))?;
        self.write_cipher = Some(TrafficCipher::from_traffic_secret(suite, c_ap)?);
        Ok(())
    }

    fn on_key_update(&mut self, body: &[u8], has_trailing: bool) -> Result<(), TlsError> {
        let request_update = wire::parse_key_update(body)?;
        if has_trailing {
            return Err(TlsError::UnexpectedMessage("trailing bytes after KeyUpdate"));
        }
        let suite = self.suite.ok_or(TlsError::InvalidState("missing cipher suite"))?;
        let alg = suite.hash_alg();
        let s_ap = self
            .server_app_secret
            .as_deref()
            .ok_or(TlsError::InvalidState("missing server_app_secret"))?;
        let next_s_ap = cipher::next_traffic_secret(alg, s_ap)?;
        self.read_cipher = Some(TrafficCipher::from_traffic_secret(suite, &next_s_ap)?);
        self.server_app_secret = Some(next_s_ap);

        if request_update {
            let reply = wire::encode_key_update(false)?;
            self.encrypt_and_queue(CONTENT_HANDSHAKE, &reply)?;
            self.rotate_client_write_key()?;
        }
        Ok(())
    }

    pub(crate) fn rotate_client_write_key(&mut self) -> Result<(), TlsError> {
        let suite = self.suite.ok_or(TlsError::InvalidState("missing cipher suite"))?;
        let alg = suite.hash_alg();
        let c_ap = self
            .client_app_secret
            .as_deref()
            .ok_or(TlsError::InvalidState("missing client_app_secret"))?;
        let next_c_ap = cipher::next_traffic_secret(alg, c_ap)?;
        self.write_cipher = Some(TrafficCipher::from_traffic_secret(suite, &next_c_ap)?);
        self.client_app_secret = Some(next_c_ap);
        Ok(())
    }
}
