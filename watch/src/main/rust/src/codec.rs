//! Bounds-checked TLS byte reader/writer, wire constants, and record framing.

use crate::error::TlsError;

/// TLS record content type: `change_cipher_spec` (20).
pub const CONTENT_CHANGE_CIPHER_SPEC: u8 = 20;
/// TLS record content type: `alert` (21).
pub const CONTENT_ALERT: u8 = 21;
/// TLS record content type: `handshake` (22).
pub const CONTENT_HANDSHAKE: u8 = 22;
/// TLS record content type: `application_data` (23).
pub const CONTENT_APPLICATION_DATA: u8 = 23;

/// Legacy record version used for initial `ClientHello` (`0x0301`).
pub const VERSION_TLS_1_0: u16 = 0x0301;
/// Legacy version used in TLS 1.3 records and `ClientHello`/`ServerHello` (`0x0303`).
pub const VERSION_TLS_1_2: u16 = 0x0303;
/// TLS 1.3 version code point in `supported_versions` (`0x0304`).
pub const VERSION_TLS_1_3: u16 = 0x0304;

/// Handshake type: `client_hello` (1).
pub const HS_CLIENT_HELLO: u8 = 1;
/// Handshake type: `server_hello` (2).
pub const HS_SERVER_HELLO: u8 = 2;
/// Handshake type: `new_session_ticket` (4).
pub const HS_NEW_SESSION_TICKET: u8 = 4;
/// Handshake type: `encrypted_extensions` (8).
pub const HS_ENCRYPTED_EXTENSIONS: u8 = 8;
/// Handshake type: `certificate` (11).
pub const HS_CERTIFICATE: u8 = 11;
/// Handshake type: `certificate_request` (13).
pub const HS_CERTIFICATE_REQUEST: u8 = 13;
/// Handshake type: `certificate_verify` (15).
pub const HS_CERTIFICATE_VERIFY: u8 = 15;
/// Handshake type: `finished` (20).
pub const HS_FINISHED: u8 = 20;
/// Handshake type: `key_update` (24).
pub const HS_KEY_UPDATE: u8 = 24;

/// Maximum TLS 1.3 plaintext record fragment length (RFC 8446 §5.1).
pub const MAX_PLAINTEXT_LEN: usize = 16_384;
/// Maximum TLS 1.3 ciphertext record payload length (RFC 8446 §5.2).
pub const MAX_CIPHERTEXT_LEN: usize = 16_384 + 256;
/// Maximum buffered TLS 1.3 handshake message body length (64 KiB).
///
/// Caps handshake reassembly memory so a malicious peer advertising a 16 MiB
/// 24-bit handshake length cannot trigger unbounded allocation.
pub const MAX_HANDSHAKE_LEN: usize = 65_536;

/// Extension: `server_name` (`0x0000`).
pub const EXT_SERVER_NAME: u16 = 0x0000;
/// Extension: `supported_groups` (`0x000a`).
pub const EXT_SUPPORTED_GROUPS: u16 = 0x000a;
/// Extension: `signature_algorithms` (`0x000d`).
pub const EXT_SIGNATURE_ALGORITHMS: u16 = 0x000d;
/// Extension: `supported_versions` (`0x002b`).
pub const EXT_SUPPORTED_VERSIONS: u16 = 0x002b;
/// Extension: `cookie` (`0x002c`).
pub const EXT_COOKIE: u16 = 0x002c;
/// Extension: `key_share` (`0x0033`).
pub const EXT_KEY_SHARE: u16 = 0x0033;

/// Signature scheme: `ecdsa_secp256r1_sha256` (`0x0403`).
pub const SIG_ECDSA_SECP256R1_SHA256: u16 = 0x0403;
/// Signature scheme: `ecdsa_secp384r1_sha384` (`0x0503`).
pub const SIG_ECDSA_SECP384R1_SHA384: u16 = 0x0503;
/// Signature scheme: `ecdsa_secp521r1_sha512` (`0x0603`).
pub const SIG_ECDSA_SECP521R1_SHA512: u16 = 0x0603;
/// Signature scheme: `rsa_pss_rsae_sha256` (`0x0804`).
pub const SIG_RSA_PSS_RSAE_SHA256: u16 = 0x0804;
/// Signature scheme: `rsa_pss_rsae_sha384` (`0x0805`).
pub const SIG_RSA_PSS_RSAE_SHA384: u16 = 0x0805;
/// Signature scheme: `rsa_pss_rsae_sha512` (`0x0806`).
pub const SIG_RSA_PSS_RSAE_SHA512: u16 = 0x0806;
/// Signature scheme: `rsa_pkcs1_sha256` (`0x0401`, X.509 cert chains).
pub const SIG_RSA_PKCS1_SHA256: u16 = 0x0401;
/// Signature scheme: `rsa_pkcs1_sha384` (`0x0501`, X.509 cert chains).
pub const SIG_RSA_PKCS1_SHA384: u16 = 0x0501;
/// Signature scheme: `rsa_pkcs1_sha512` (`0x0601`, X.509 cert chains).
pub const SIG_RSA_PKCS1_SHA512: u16 = 0x0601;

/// Magic `ServerHello.random` identifying a `HelloRetryRequest` (RFC 8446 §4.1.3).
pub const HRR_RANDOM: [u8; 32] = [
    0xCF, 0x21, 0xAD, 0x74, 0xE5, 0x9A, 0x61, 0x11, 0xBE, 0x1D, 0x8C, 0x02, 0x1E, 0x65, 0xB8, 0x91,
    0xC2, 0xA2, 0x11, 0x16, 0x7A, 0xBB, 0x8C, 0x5E, 0x07, 0x9E, 0x09, 0xE2, 0xC8, 0xA8, 0x33, 0x9C,
];

/// Bounds-checked big-endian TLS byte reader.
pub struct Reader<'a> {
    buf: &'a [u8],
}

impl<'a> Reader<'a> {
    /// Wraps `buf` for sequential parsing.
    pub fn new(buf: &'a [u8]) -> Self {
        Self { buf }
    }

    /// Returns `true` if all bytes have been consumed.
    pub fn is_empty(&self) -> bool {
        self.buf.is_empty()
    }

    /// Returns the number of unconsumed bytes.
    pub fn remaining(&self) -> usize {
        self.buf.len()
    }

    /// Reads an exact `len`-byte slice or fails with `DecodeError`.
    pub fn read_bytes(&mut self, len: usize) -> Result<&'a [u8], TlsError> {
        let (head, tail) =
            self.buf.split_at_checked(len).ok_or(TlsError::DecodeError("unexpected EOF"))?;
        self.buf = tail;
        Ok(head)
    }

    /// Reads one `u8`.
    pub fn read_u8(&mut self) -> Result<u8, TlsError> {
        let bytes = self.read_bytes(1)?;
        bytes.first().copied().ok_or(TlsError::DecodeError("unexpected EOF"))
    }

    /// Reads one big-endian `u16`.
    pub fn read_u16(&mut self) -> Result<u16, TlsError> {
        let bytes = self.read_bytes(2)?;
        let arr: [u8; 2] = bytes.try_into().map_err(|_| TlsError::DecodeError("unexpected EOF"))?;
        Ok(u16::from_be_bytes(arr))
    }

    /// Reads one big-endian 24-bit unsigned integer.
    pub fn read_u24(&mut self) -> Result<usize, TlsError> {
        let bytes = self.read_bytes(3)?;
        let [b0, b1, b2]: [u8; 3] =
            bytes.try_into().map_err(|_| TlsError::DecodeError("unexpected EOF"))?;
        Ok((usize::from(b0) << 16) | (usize::from(b1) << 8) | usize::from(b2))
    }

    /// Reads a `u8`-length-prefixed byte vector.
    pub fn read_vec_u8(&mut self) -> Result<&'a [u8], TlsError> {
        let len = usize::from(self.read_u8()?);
        self.read_bytes(len)
    }

    /// Reads a `u16`-length-prefixed byte vector.
    pub fn read_vec_u16(&mut self) -> Result<&'a [u8], TlsError> {
        let len = usize::from(self.read_u16()?);
        self.read_bytes(len)
    }

    /// Reads a `u24`-length-prefixed byte vector.
    pub fn read_vec_u24(&mut self) -> Result<&'a [u8], TlsError> {
        let len = self.read_u24()?;
        self.read_bytes(len)
    }

    /// Fails with `DecodeError` if trailing unparsed bytes remain.
    pub fn finish(&self) -> Result<(), TlsError> {
        if self.buf.is_empty() {
            Ok(())
        } else {
            Err(TlsError::DecodeError("trailing bytes"))
        }
    }
}

/// Checked big-endian TLS byte writer.
#[derive(Default)]
pub struct Writer {
    buf: Vec<u8>,
}

impl Writer {
    /// Creates an empty writer.
    pub fn new() -> Self {
        Self { buf: Vec::new() }
    }

    /// Consumes the writer and returns the encoded bytes.
    pub fn into_vec(self) -> Vec<u8> {
        self.buf
    }

    /// Appends one `u8`.
    pub fn write_u8(&mut self, v: u8) {
        self.buf.push(v);
    }

    /// Appends one big-endian `u16`.
    pub fn write_u16(&mut self, v: u16) {
        self.buf.extend_from_slice(&v.to_be_bytes());
    }

    /// Appends one big-endian 24-bit integer.
    pub fn write_u24(&mut self, v: usize) -> Result<(), TlsError> {
        if v > 0x00ff_ffff {
            return Err(TlsError::InvalidInput("u24 length overflow"));
        }
        self.buf.push(((v >> 16) & 0xff) as u8);
        self.buf.push(((v >> 8) & 0xff) as u8);
        self.buf.push((v & 0xff) as u8);
        Ok(())
    }

    /// Appends raw bytes.
    pub fn write_bytes(&mut self, data: &[u8]) {
        self.buf.extend_from_slice(data);
    }

    /// Appends a `u8`-length-prefixed vector.
    pub fn write_vec_u8(&mut self, data: &[u8]) -> Result<(), TlsError> {
        let len =
            u8::try_from(data.len()).map_err(|_| TlsError::InvalidInput("u8 vector overflow"))?;
        self.write_u8(len);
        self.write_bytes(data);
        Ok(())
    }

    /// Appends a `u16`-length-prefixed vector.
    pub fn write_vec_u16(&mut self, data: &[u8]) -> Result<(), TlsError> {
        let len =
            u16::try_from(data.len()).map_err(|_| TlsError::InvalidInput("u16 vector overflow"))?;
        self.write_u16(len);
        self.write_bytes(data);
        Ok(())
    }

    /// Appends a `u24`-length-prefixed vector.
    pub fn write_vec_u24(&mut self, data: &[u8]) -> Result<(), TlsError> {
        self.write_u24(data.len())?;
        self.write_bytes(data);
        Ok(())
    }
}

/// Returns `true` if `host` is a valid DNS hostname suitable for SNI (RFC 6066 §3).
///
/// IPv4 and IPv6 literals are explicitly excluded.
pub fn is_valid_sni_hostname(host: &str) -> bool {
    let trimmed = host.strip_suffix('.').unwrap_or(host);
    if trimmed.is_empty() || trimmed.len() > 253 {
        return false;
    }
    if trimmed.parse::<std::net::IpAddr>().is_ok() {
        return false;
    }
    if trimmed.starts_with('[') || trimmed.contains(':') {
        return false;
    }
    trimmed.split('.').all(|label| {
        !label.is_empty()
            && label.len() <= 63
            && label.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    })
}

/// Wraps a handshake message body with its 4-byte TLS handshake header.
pub fn wrap_handshake(msg_type: u8, body: &[u8]) -> Result<Vec<u8>, TlsError> {
    let mut w = Writer::new();
    w.write_u8(msg_type);
    w.write_vec_u24(body)?;
    Ok(w.into_vec())
}

/// Encodes one TLS record header + payload.
pub fn encode_record(
    content_type: u8,
    legacy_version: u16,
    payload: &[u8],
) -> Result<Vec<u8>, TlsError> {
    if payload.len() > MAX_CIPHERTEXT_LEN {
        return Err(TlsError::RecordOverflow);
    }
    let mut w = Writer::new();
    w.write_u8(content_type);
    w.write_u16(legacy_version);
    w.write_vec_u16(payload)?;
    Ok(w.into_vec())
}
