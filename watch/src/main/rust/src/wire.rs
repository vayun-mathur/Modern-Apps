//! TLS 1.3 handshake message encoders and parsers (RFC 8446).

pub use crate::codec::*;

use crate::cipher::CipherSuite;
use crate::error::TlsError;
use crate::kex::NamedGroup;
use std::collections::HashSet;

const CLIENT_SIGNATURE_ALGORITHMS: [u16; 9] = [
    SIG_ECDSA_SECP256R1_SHA256,
    SIG_ECDSA_SECP384R1_SHA384,
    SIG_ECDSA_SECP521R1_SHA512,
    SIG_RSA_PSS_RSAE_SHA256,
    SIG_RSA_PSS_RSAE_SHA384,
    SIG_RSA_PSS_RSAE_SHA512,
    SIG_RSA_PKCS1_SHA256,
    SIG_RSA_PKCS1_SHA384,
    SIG_RSA_PKCS1_SHA512,
];

/// Parameters for encoding a TLS 1.3 `ClientHello`.
pub struct ClientHelloParams<'a> {
    /// 32-byte client random.
    pub random: &'a [u8; 32],
    /// 32-byte middlebox-compatibility legacy session ID.
    pub session_id: &'a [u8; 32],
    /// Offered cipher suites in preference order.
    pub cipher_suites: &'a [CipherSuite],
    /// Optional server hostname (included as SNI only if valid DNS name).
    pub server_name: Option<&'a str>,
    /// Supported ECDH named groups in preference order.
    pub supported_groups: &'a [NamedGroup],
    /// Key-share group and serialized public key bytes.
    pub key_share: (NamedGroup, &'a [u8]),
    /// Optional cookie echoed after a `HelloRetryRequest`.
    pub cookie: Option<&'a [u8]>,
}

/// Encodes a complete `ClientHello` handshake message (including 4-byte header).
pub fn encode_client_hello(params: &ClientHelloParams<'_>) -> Result<Vec<u8>, TlsError> {
    let mut body = Writer::new();
    body.write_u16(VERSION_TLS_1_2);
    body.write_bytes(params.random);
    body.write_vec_u8(params.session_id)?;

    let mut suites = Writer::new();
    for &cs in params.cipher_suites {
        suites.write_u16(cs.to_u16());
    }
    body.write_vec_u16(&suites.into_vec())?;
    body.write_vec_u8(&[0u8])?;

    let mut exts = Writer::new();
    if let Some(host) = params.server_name {
        if is_valid_sni_hostname(host) {
            let mut sni_list = Writer::new();
            sni_list.write_u8(0);
            sni_list.write_vec_u16(host.as_bytes())?;
            let mut sni_ext = Writer::new();
            sni_ext.write_vec_u16(&sni_list.into_vec())?;
            write_extension(&mut exts, EXT_SERVER_NAME, &sni_ext.into_vec())?;
        }
    }

    let mut sv = Writer::new();
    sv.write_vec_u8(&VERSION_TLS_1_3.to_be_bytes())?;
    write_extension(&mut exts, EXT_SUPPORTED_VERSIONS, &sv.into_vec())?;

    let mut groups_inner = Writer::new();
    for &g in params.supported_groups {
        groups_inner.write_u16(g.to_u16());
    }
    let mut groups_ext = Writer::new();
    groups_ext.write_vec_u16(&groups_inner.into_vec())?;
    write_extension(&mut exts, EXT_SUPPORTED_GROUPS, &groups_ext.into_vec())?;

    let mut sig_inner = Writer::new();
    for &alg in &CLIENT_SIGNATURE_ALGORITHMS {
        sig_inner.write_u16(alg);
    }
    let mut sig_ext = Writer::new();
    sig_ext.write_vec_u16(&sig_inner.into_vec())?;
    write_extension(&mut exts, EXT_SIGNATURE_ALGORITHMS, &sig_ext.into_vec())?;

    let mut ks_entry = Writer::new();
    ks_entry.write_u16(params.key_share.0.to_u16());
    ks_entry.write_vec_u16(params.key_share.1)?;
    let mut ks_ext = Writer::new();
    ks_ext.write_vec_u16(&ks_entry.into_vec())?;
    write_extension(&mut exts, EXT_KEY_SHARE, &ks_ext.into_vec())?;

    if let Some(cookie) = params.cookie {
        let mut ck = Writer::new();
        ck.write_vec_u16(cookie)?;
        write_extension(&mut exts, EXT_COOKIE, &ck.into_vec())?;
    }

    body.write_vec_u16(&exts.into_vec())?;
    wrap_handshake(HS_CLIENT_HELLO, &body.into_vec())
}

fn write_extension(out: &mut Writer, ext_type: u16, data: &[u8]) -> Result<(), TlsError> {
    out.write_u16(ext_type);
    out.write_vec_u16(data)
}

/// Parsed fields of a `ServerHello` or `HelloRetryRequest`.
pub struct ParsedServerHello {
    /// `true` when `random == HRR_RANDOM`.
    pub is_hrr: bool,
    /// Echoed `legacy_session_id`.
    pub session_id_echo: Vec<u8>,
    /// Selected cipher suite.
    pub cipher_suite: CipherSuite,
    /// Selected key share `(group, server_public_key)` for normal `ServerHello`.
    pub key_share: Option<(NamedGroup, Vec<u8>)>,
    /// Requested retry group for `HelloRetryRequest`.
    pub hrr_group: Option<NamedGroup>,
    /// Optional retry cookie for `HelloRetryRequest`.
    pub cookie: Option<Vec<u8>>,
}

/// Parses a `ServerHello` or `HelloRetryRequest` handshake body.
pub fn parse_server_hello(body: &[u8]) -> Result<ParsedServerHello, TlsError> {
    let mut r = Reader::new(body);
    let legacy_ver = r.read_u16()?;
    if legacy_ver != VERSION_TLS_1_2 {
        return Err(TlsError::UnsupportedVersion(legacy_ver));
    }
    let random = r.read_bytes(32)?;
    let is_hrr = random == HRR_RANDOM;
    let session_id_echo = r.read_vec_u8()?.to_vec();
    let cs_id = r.read_u16()?;
    let cipher_suite =
        CipherSuite::from_u16(cs_id).ok_or(TlsError::UnsupportedCipherSuite(cs_id))?;
    if r.read_u8()? != 0 {
        return Err(TlsError::DecodeError("non-zero ServerHello compression"));
    }

    let exts_bytes = r.read_vec_u16()?;
    r.finish()?;

    let mut ext_r = Reader::new(exts_bytes);
    let mut seen = HashSet::new();
    let mut negotiated_tls13 = false;
    let mut key_share = None;
    let mut hrr_group = None;
    let mut cookie = None;

    while !ext_r.is_empty() {
        let ext_type = ext_r.read_u16()?;
        let ext_data = ext_r.read_vec_u16()?;
        if !seen.insert(ext_type) {
            return Err(TlsError::DecodeError("duplicate ServerHello extension"));
        }
        let mut er = Reader::new(ext_data);
        match ext_type {
            EXT_SUPPORTED_VERSIONS => {
                let ver = er.read_u16()?;
                er.finish()?;
                if ver != VERSION_TLS_1_3 {
                    return Err(TlsError::UnsupportedVersion(ver));
                }
                negotiated_tls13 = true;
            }
            EXT_KEY_SHARE => {
                let gid = er.read_u16()?;
                let group = NamedGroup::from_u16(gid).ok_or(TlsError::UnsupportedGroup(gid))?;
                if is_hrr {
                    er.finish()?;
                    hrr_group = Some(group);
                } else {
                    let pub_bytes = er.read_vec_u16()?.to_vec();
                    er.finish()?;
                    key_share = Some((group, pub_bytes));
                }
            }
            EXT_COOKIE if is_hrr => {
                let c = er.read_vec_u16()?.to_vec();
                er.finish()?;
                if c.is_empty() {
                    return Err(TlsError::DecodeError("empty HRR cookie"));
                }
                cookie = Some(c);
            }
            _ => {}
        }
    }

    if !negotiated_tls13 {
        return Err(TlsError::UnsupportedVersion(legacy_ver));
    }
    Ok(ParsedServerHello { is_hrr, session_id_echo, cipher_suite, key_share, hrr_group, cookie })
}

/// Validates framing of an `EncryptedExtensions` handshake body.
pub fn parse_encrypted_extensions(body: &[u8]) -> Result<(), TlsError> {
    let mut r = Reader::new(body);
    let exts_bytes = r.read_vec_u16()?;
    r.finish()?;
    let mut er = Reader::new(exts_bytes);
    let mut seen = HashSet::new();
    while !er.is_empty() {
        let ext_type = er.read_u16()?;
        let _ = er.read_vec_u16()?;
        if !seen.insert(ext_type) {
            return Err(TlsError::DecodeError("duplicate EncryptedExtensions entry"));
        }
    }
    Ok(())
}

/// Parsed fields of a TLS 1.3 `CertificateRequest`.
pub struct ParsedCertRequest {
    /// Opaque context echoed back in client `Certificate`.
    pub context: Vec<u8>,
    /// Server-accepted client signature schemes from `signature_algorithms`.
    pub sig_algorithms: Vec<u16>,
}

/// Parses a `CertificateRequest` handshake body.
pub fn parse_certificate_request(body: &[u8]) -> Result<ParsedCertRequest, TlsError> {
    let mut r = Reader::new(body);
    let context = r.read_vec_u8()?.to_vec();
    let exts_bytes = r.read_vec_u16()?;
    r.finish()?;
    let mut er = Reader::new(exts_bytes);
    let mut sig_algorithms = Vec::new();
    let mut seen = HashSet::new();
    while !er.is_empty() {
        let ext_type = er.read_u16()?;
        let ext_data = er.read_vec_u16()?;
        if !seen.insert(ext_type) {
            return Err(TlsError::DecodeError("duplicate CertificateRequest extension"));
        }
        if ext_type == EXT_SIGNATURE_ALGORITHMS {
            let mut sr = Reader::new(ext_data);
            let list = sr.read_vec_u16()?;
            sr.finish()?;
            if list.is_empty() || list.len() % 2 != 0 {
                return Err(TlsError::DecodeError("invalid signature_algorithms list"));
            }
            let mut lr = Reader::new(list);
            while !lr.is_empty() {
                sig_algorithms.push(lr.read_u16()?);
            }
        }
    }
    if sig_algorithms.is_empty() {
        return Err(TlsError::DecodeError("CertificateRequest missing signature_algorithms"));
    }
    Ok(ParsedCertRequest { context, sig_algorithms })
}

/// Structurally validates a server `Certificate` handshake body.
pub fn parse_certificate(body: &[u8]) -> Result<(), TlsError> {
    let mut r = Reader::new(body);
    let _ctx = r.read_vec_u8()?;
    let list_bytes = r.read_vec_u24()?;
    r.finish()?;
    let mut lr = Reader::new(list_bytes);
    while !lr.is_empty() {
        let cert_data = lr.read_vec_u24()?;
        if cert_data.is_empty() {
            return Err(TlsError::DecodeError("empty certificate entry"));
        }
        let exts = lr.read_vec_u16()?;
        let mut er = Reader::new(exts);
        while !er.is_empty() {
            let _ = er.read_u16()?;
            let _ = er.read_vec_u16()?;
        }
    }
    Ok(())
}

/// Parses a `CertificateVerify` handshake body into `(scheme, signature)`.
pub fn parse_certificate_verify(body: &[u8]) -> Result<(u16, Vec<u8>), TlsError> {
    let mut r = Reader::new(body);
    let scheme = r.read_u16()?;
    let sig = r.read_vec_u16()?.to_vec();
    r.finish()?;
    if sig.is_empty() {
        return Err(TlsError::DecodeError("empty CertificateVerify signature"));
    }
    Ok((scheme, sig))
}

/// Encodes a client `Certificate` handshake message (with 4-byte header).
pub fn encode_certificate(context: &[u8], cert_der: Option<&[u8]>) -> Result<Vec<u8>, TlsError> {
    let mut body = Writer::new();
    body.write_vec_u8(context)?;
    let mut list = Writer::new();
    if let Some(der) = cert_der {
        if der.is_empty() {
            return Err(TlsError::InvalidInput("empty client certificate DER"));
        }
        list.write_vec_u24(der)?;
        list.write_vec_u16(&[])?;
    }
    body.write_vec_u24(&list.into_vec())?;
    wrap_handshake(HS_CERTIFICATE, &body.into_vec())
}

/// Encodes a client `CertificateVerify` handshake message (with 4-byte header).
pub fn encode_certificate_verify(scheme: u16, signature: &[u8]) -> Result<Vec<u8>, TlsError> {
    if signature.is_empty() {
        return Err(TlsError::InvalidInput("empty client signature"));
    }
    let mut body = Writer::new();
    body.write_u16(scheme);
    body.write_vec_u16(signature)?;
    wrap_handshake(HS_CERTIFICATE_VERIFY, &body.into_vec())
}

/// Encodes a `Finished` handshake message (with 4-byte header).
pub fn encode_finished(verify_data: &[u8]) -> Result<Vec<u8>, TlsError> {
    wrap_handshake(HS_FINISHED, verify_data)
}

/// Encodes a `KeyUpdate` handshake message (with 4-byte header).
pub fn encode_key_update(request_update: bool) -> Result<Vec<u8>, TlsError> {
    let flag = if request_update { 1u8 } else { 0u8 };
    wrap_handshake(HS_KEY_UPDATE, &[flag])
}

/// Parses a `KeyUpdate` handshake body, returning `request_update`.
pub fn parse_key_update(body: &[u8]) -> Result<bool, TlsError> {
    let mut r = Reader::new(body);
    let flag = r.read_u8()?;
    r.finish()?;
    match flag {
        0 => Ok(false),
        1 => Ok(true),
        _ => Err(TlsError::DecodeError("invalid KeyUpdate request_update value")),
    }
}
