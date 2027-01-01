#![forbid(unsafe_code)]
//! Pure-Rust cryptographic provider for `str0m` + `dimpl` (DTLS 1.2 + SRTP + STUN HMAC).
//!
//! Uses only `RustCrypto` (`aes`, `aes-gcm`, `ctr`, `hmac`, `sha1`, `sha2`, `p256`) and
//! `dimpl` with `features = ["rust-crypto"]` (zero C/C++/ASM dependencies).

use std::fmt;
use std::sync::Arc;
use std::time::Instant;

use aes::cipher::{Array, BlockCipherEncrypt, KeyInit};
use aes::{Aes128, Aes256};
use aes_gcm::aead::{Aead, Payload};
use aes_gcm::{Aes128Gcm, Aes256Gcm, Nonce};
use ctr::cipher::{KeyIvInit, StreamCipher};
use hmac::{Hmac, Mac};
use sha1::{Digest, Sha1};
use sha2::Sha256;
use str0m_proto::crypto::dtls::{
    DtlsCert, DtlsImplError, DtlsInstance, DtlsOutput, DtlsProvider, ProtocolVersion,
};
use str0m_proto::crypto::{
    AeadAes128Gcm, AeadAes128GcmCipher, AeadAes256Gcm, AeadAes256GcmCipher, Aes128CmSha1_80Cipher,
    CryptoError, CryptoProvider, DtlsVersion, Sha1HmacProvider, Sha1Provider, Sha256Provider,
    SrtpProvider, SupportedAeadAes128Gcm, SupportedAeadAes256Gcm, SupportedAes128CmSha1_80,
};

use crate::cert;

type Aes128Ctr = ctr::Ctr128BE<Aes128>;
type HmacSha1 = Hmac<Sha1>;

/// Build the pure-Rust [`CryptoProvider`] for `str0m`.
#[must_use]
pub fn pure_rust_provider() -> CryptoProvider {
    static SRTP: PureRustSrtpProvider = PureRustSrtpProvider;
    static SHA1_HMAC: PureRustSha1HmacProvider = PureRustSha1HmacProvider;
    static SHA1: PureRustSha1Provider = PureRustSha1Provider;
    static SHA256: PureRustSha256Provider = PureRustSha256Provider;
    static DTLS: PureRustDtlsProvider = PureRustDtlsProvider;

    CryptoProvider {
        srtp_provider: &SRTP,
        sha1_hmac_provider: &SHA1_HMAC,
        sha1_provider: &SHA1,
        sha256_provider: &SHA256,
        dtls_provider: &DTLS,
    }
}

// ============================================================================
// DTLS Provider (dimpl rust-crypto)
// ============================================================================

#[derive(Debug)]
struct PureRustDtlsProvider;

impl DtlsProvider for PureRustDtlsProvider {
    fn generate_certificate(&self) -> Option<DtlsCert> {
        cert::generate_self_signed_p256_cert()
    }

    fn new_dtls(
        &self,
        cert: &DtlsCert,
        now: Instant,
        dtls_version: DtlsVersion,
        mtu: Option<usize>,
    ) -> Result<Box<dyn DtlsInstance>, CryptoError> {
        let dimpl_cert = dimpl::DtlsCertificate {
            certificate: cert.certificate.clone(),
            private_key: cert.private_key.clone(),
        };
        let mut builder = dimpl::Config::builder().use_server_cookie(false);
        if let Some(mtu_val) = mtu {
            builder = builder.mtu(mtu_val);
        }
        let config = builder
            .build()
            .map_err(|e| CryptoError::Other(format!("dimpl config creation failed: {e}")))?;
        let config = Arc::new(config);
        let dtls = match dtls_version {
            DtlsVersion::Dtls12 => dimpl::Dtls::new_12(config, dimpl_cert, now),
            DtlsVersion::Dtls13 => dimpl::Dtls::new_13(config, dimpl_cert, now),
            DtlsVersion::Auto => dimpl::Dtls::new_auto(config, dimpl_cert, now),
            _ => {
                return Err(CryptoError::Other(format!(
                    "Unsupported DTLS version: {dtls_version}"
                )));
            }
        };
        Ok(Box::new(PureRustDtlsInstance { dtls }))
    }
}

struct PureRustDtlsInstance {
    dtls: dimpl::Dtls,
}

impl fmt::Debug for PureRustDtlsInstance {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("PureRustDtlsInstance").finish()
    }
}

impl DtlsInstance for PureRustDtlsInstance {
    fn set_active(&mut self, active: bool) {
        self.dtls.set_active(active);
    }

    fn handle_packet(&mut self, packet: &[u8]) -> Result<(), DtlsImplError> {
        self.dtls.handle_packet(packet)
    }

    fn poll_output<'a>(&mut self, buf: &'a mut [u8]) -> DtlsOutput<'a> {
        self.dtls.poll_output(buf)
    }

    fn handle_timeout(&mut self, now: Instant) -> Result<(), DtlsImplError> {
        self.dtls.handle_timeout(now)
    }

    fn send_application_data(&mut self, data: &[u8]) -> Result<usize, DtlsImplError> {
        self.dtls.send_application_data(data)
    }

    fn is_active(&self) -> bool {
        self.dtls.is_active()
    }

    fn protocol_version(&self) -> Option<ProtocolVersion> {
        self.dtls.protocol_version()
    }

    fn is_closing(&self) -> bool {
        self.dtls.is_closing()
    }

    fn is_closed(&self) -> bool {
        self.dtls.is_closed()
    }

    fn close(&mut self) -> Result<(), DtlsImplError> {
        self.dtls.close()
    }
}

// ============================================================================
// SHA-1 / SHA-1-HMAC / SHA-256 Providers
// ============================================================================

#[derive(Debug)]
struct PureRustSha1Provider;

impl Sha1Provider for PureRustSha1Provider {
    fn sha1(&self, data: &[u8]) -> [u8; 20] {
        Sha1::digest(data).into()
    }
}

#[derive(Debug)]
struct PureRustSha1HmacProvider;

impl Sha1HmacProvider for PureRustSha1HmacProvider {
    fn sha1_hmac(&self, key: &[u8], payloads: &[&[u8]]) -> [u8; 20] {
        let Ok(mut mac) = HmacSha1::new_from_slice(key) else {
            return [0u8; 20];
        };
        for payload in payloads {
            mac.update(payload);
        }
        let bytes = mac.finalize().into_bytes();
        let mut output = [0u8; 20];
        output.copy_from_slice(&bytes);
        output
    }
}

#[derive(Debug)]
struct PureRustSha256Provider;

impl Sha256Provider for PureRustSha256Provider {
    fn sha256(&self, data: &[u8]) -> [u8; 32] {
        let mut hasher = Sha256::new();
        hasher.update(data);
        hasher.finalize().into()
    }
}

// ============================================================================
// SRTP Cipher Providers
// ============================================================================

struct PureRustAes128CmSha1_80Cipher {
    key: [u8; 16],
}

impl fmt::Debug for PureRustAes128CmSha1_80Cipher {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("PureRustAes128CmSha1_80Cipher").finish()
    }
}

impl Aes128CmSha1_80Cipher for PureRustAes128CmSha1_80Cipher {
    fn encrypt(
        &mut self,
        iv: &[u8; 16],
        input: &[u8],
        output: &mut [u8],
    ) -> Result<(), CryptoError> {
        let Some(dst) = output.get_mut(..input.len()) else {
            return Err(CryptoError::Other("SRTP output buffer too small".into()));
        };
        let mut cipher = Aes128Ctr::new(&self.key.into(), iv.into());
        dst.copy_from_slice(input);
        cipher.apply_keystream(dst);
        Ok(())
    }

    fn decrypt(
        &mut self,
        iv: &[u8; 16],
        input: &[u8],
        output: &mut [u8],
    ) -> Result<(), CryptoError> {
        self.encrypt(iv, input, output)
    }
}

struct PureRustAeadAes128GcmCipher {
    cipher: Aes128Gcm,
}

impl fmt::Debug for PureRustAeadAes128GcmCipher {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("PureRustAeadAes128GcmCipher").finish()
    }
}

impl AeadAes128GcmCipher for PureRustAeadAes128GcmCipher {
    fn encrypt(
        &mut self,
        iv: &[u8; AeadAes128Gcm::IV_LEN],
        aad: &[u8],
        input: &[u8],
        output: &mut [u8],
    ) -> Result<(), CryptoError> {
        if aad.len() < 12 {
            return Err(CryptoError::Other("SRTP AAD shorter than 12 octets".into()));
        }
        let nonce = Nonce::from(*iv);
        let ct = self
            .cipher
            .encrypt(&nonce, Payload { msg: input, aad })
            .map_err(|e| CryptoError::Other(format!("AES-128-GCM encrypt failed: {e:?}")))?;
        let Some(dst) = output.get_mut(..ct.len()) else {
            return Err(CryptoError::Other("SRTP output buffer too small".into()));
        };
        dst.copy_from_slice(&ct);
        Ok(())
    }

    fn decrypt(
        &mut self,
        iv: &[u8; AeadAes128Gcm::IV_LEN],
        aads: &[&[u8]],
        input: &[u8],
        output: &mut [u8],
    ) -> Result<usize, CryptoError> {
        if input.len() < AeadAes128Gcm::TAG_LEN {
            return Err(CryptoError::Other("SRTP ciphertext shorter than tag".into()));
        }
        let nonce = Nonce::from(*iv);
        let aad_buf: Vec<u8>;
        let aad = match aads {
            [single] => *single,
            _ => {
                aad_buf = aads.concat();
                &aad_buf
            }
        };
        let pt = self
            .cipher
            .decrypt(&nonce, Payload { msg: input, aad })
            .map_err(|e| CryptoError::Other(format!("AES-128-GCM decrypt failed: {e:?}")))?;
        let Some(dst) = output.get_mut(..pt.len()) else {
            return Err(CryptoError::Other("SRTP output buffer too small".into()));
        };
        dst.copy_from_slice(&pt);
        Ok(pt.len())
    }
}

struct PureRustAeadAes256GcmCipher {
    cipher: Aes256Gcm,
}

impl fmt::Debug for PureRustAeadAes256GcmCipher {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("PureRustAeadAes256GcmCipher").finish()
    }
}

impl AeadAes256GcmCipher for PureRustAeadAes256GcmCipher {
    fn encrypt(
        &mut self,
        iv: &[u8; AeadAes256Gcm::IV_LEN],
        aad: &[u8],
        input: &[u8],
        output: &mut [u8],
    ) -> Result<(), CryptoError> {
        if aad.len() < 12 {
            return Err(CryptoError::Other("SRTP AAD shorter than 12 octets".into()));
        }
        let nonce = Nonce::from(*iv);
        let ct = self
            .cipher
            .encrypt(&nonce, Payload { msg: input, aad })
            .map_err(|e| CryptoError::Other(format!("AES-256-GCM encrypt failed: {e:?}")))?;
        let Some(dst) = output.get_mut(..ct.len()) else {
            return Err(CryptoError::Other("SRTP output buffer too small".into()));
        };
        dst.copy_from_slice(&ct);
        Ok(())
    }

    fn decrypt(
        &mut self,
        iv: &[u8; AeadAes256Gcm::IV_LEN],
        aads: &[&[u8]],
        input: &[u8],
        output: &mut [u8],
    ) -> Result<usize, CryptoError> {
        if input.len() < AeadAes256Gcm::TAG_LEN {
            return Err(CryptoError::Other("SRTP ciphertext shorter than tag".into()));
        }
        let nonce = Nonce::from(*iv);
        let aad_buf: Vec<u8>;
        let aad = match aads {
            [single] => *single,
            _ => {
                aad_buf = aads.concat();
                &aad_buf
            }
        };
        let pt = self
            .cipher
            .decrypt(&nonce, Payload { msg: input, aad })
            .map_err(|e| CryptoError::Other(format!("AES-256-GCM decrypt failed: {e:?}")))?;
        let Some(dst) = output.get_mut(..pt.len()) else {
            return Err(CryptoError::Other("SRTP output buffer too small".into()));
        };
        dst.copy_from_slice(&pt);
        Ok(pt.len())
    }
}

#[derive(Debug)]
struct SupportedAes128Cm;
impl SupportedAes128CmSha1_80 for SupportedAes128Cm {
    fn create_cipher(&self, key: [u8; 16], _encrypt: bool) -> Box<dyn Aes128CmSha1_80Cipher> {
        Box::new(PureRustAes128CmSha1_80Cipher { key })
    }
}

#[derive(Debug)]
struct SupportedAes128Gcm;
impl SupportedAeadAes128Gcm for SupportedAes128Gcm {
    fn create_cipher(&self, key: [u8; 16], _encrypt: bool) -> Box<dyn AeadAes128GcmCipher> {
        Box::new(PureRustAeadAes128GcmCipher { cipher: Aes128Gcm::new(&key.into()) })
    }
}

#[derive(Debug)]
struct SupportedAes256Gcm;
impl SupportedAeadAes256Gcm for SupportedAes256Gcm {
    fn create_cipher(&self, key: [u8; 32], _encrypt: bool) -> Box<dyn AeadAes256GcmCipher> {
        Box::new(PureRustAeadAes256GcmCipher { cipher: Aes256Gcm::new(&key.into()) })
    }
}

#[derive(Debug)]
struct PureRustSrtpProvider;

impl SrtpProvider for PureRustSrtpProvider {
    fn aes_128_cm_sha1_80(&self) -> &'static dyn SupportedAes128CmSha1_80 {
        &SupportedAes128Cm
    }

    fn aead_aes_128_gcm(&self) -> &'static dyn SupportedAeadAes128Gcm {
        &SupportedAes128Gcm
    }

    fn aead_aes_256_gcm(&self) -> &'static dyn SupportedAeadAes256Gcm {
        &SupportedAes256Gcm
    }

    fn srtp_aes_128_ecb_round(&self, key: &[u8], input: &[u8], output: &mut [u8]) {
        let Ok(key_arr) = <&[u8; 16]>::try_from(key) else {
            return;
        };
        let Ok(in_arr) = <&[u8; 16]>::try_from(input) else {
            return;
        };
        let Some((out1, rest)) = output.split_at_mut_checked(16) else {
            return;
        };
        let Some(out2) = rest.get_mut(..16) else {
            return;
        };
        let cipher = Aes128::new(&Array::from(*key_arr));
        let mut block1 = Array::from(*in_arr);
        cipher.encrypt_block(&mut block1);
        out1.copy_from_slice(&block1);
        let mut block2 = Array::from([0x10u8; 16]);
        cipher.encrypt_block(&mut block2);
        out2.copy_from_slice(&block2);
    }

    fn srtp_aes_256_ecb_round(&self, key: &[u8], input: &[u8], output: &mut [u8]) {
        let Ok(key_arr) = <&[u8; 32]>::try_from(key) else {
            return;
        };
        let Ok(in_arr) = <&[u8; 16]>::try_from(input) else {
            return;
        };
        let Some((out1, rest)) = output.split_at_mut_checked(16) else {
            return;
        };
        let Some(out2) = rest.get_mut(..16) else {
            return;
        };
        let cipher = Aes256::new(&Array::from(*key_arr));
        let mut block1 = Array::from(*in_arr);
        cipher.encrypt_block(&mut block1);
        out1.copy_from_slice(&block1);
        let mut block2 = Array::from([0x10u8; 16]);
        cipher.encrypt_block(&mut block2);
        out2.copy_from_slice(&block2);
    }
}
