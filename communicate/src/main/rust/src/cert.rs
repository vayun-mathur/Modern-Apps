#![forbid(unsafe_code)]
//! Pure-Rust self-signed ECDSA P-256 X.509 v3 DER certificate generator for DTLS.

use std::time::{SystemTime, UNIX_EPOCH};

use p256::ecdsa::signature::Signer;
use p256::ecdsa::{DerSignature, SigningKey};
use p256::elliptic_curve::Generate;
use p256::pkcs8::EncodePrivateKey;
use rand::RngExt;
use str0m_proto::crypto::dtls::DtlsCert;

/// Generate a fresh self-signed ECDSA P-256 X.509 v3 DER certificate and PKCS#8
/// private key for a DTLS peer.
#[must_use]
pub fn generate_self_signed_p256_cert() -> Option<DtlsCert> {
    let mut rng = rand::rng();
    let signing_key = SigningKey::generate_from_rng(&mut rng);
    let pkcs8_der = signing_key.to_pkcs8_der().ok()?;
    let pub_point = signing_key.verifying_key().to_sec1_point(false);
    let pub_bytes = pub_point.as_bytes();

    // Unique positive 16-byte serial number (RFC 5280 §4.1.2.2 + browser compat).
    let mut serial = [0u8; 16];
    rng.fill(&mut serial);
    serial[0] = (serial[0] & 0x7F) | 0x01;

    let now_secs =
        SystemTime::now().duration_since(UNIX_EPOCH).map_or(1_735_689_600, |d| d.as_secs());
    let not_before = format_utc_time(now_secs.saturating_sub(86_400));
    let not_after = format_utc_time(now_secs.saturating_add(365 * 86_400));

    // OIDs: ecdsa-with-SHA256, id-ecPublicKey, prime256v1, commonName.
    const OID_ECDSA_SHA256: &[u8] = &[0x06, 0x08, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x04, 0x03, 0x02];
    const OID_EC_PUBLIC_KEY: &[u8] = &[0x06, 0x07, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x02, 0x01];
    const OID_PRIME256V1: &[u8] = &[0x06, 0x08, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x03, 0x01, 0x07];
    const OID_COMMON_NAME: &[u8] = &[0x06, 0x03, 0x55, 0x04, 0x03];

    let sig_alg = der_tlv(0x30, OID_ECDSA_SHA256);

    let mut cn_attr = Vec::with_capacity(32);
    cn_attr.extend_from_slice(OID_COMMON_NAME);
    cn_attr.extend_from_slice(&der_tlv(0x0C, b"CommunicateRTC"));
    let name = der_tlv(0x30, &der_tlv(0x31, &der_tlv(0x30, &cn_attr)));

    let mut validity_inner = Vec::with_capacity(32);
    validity_inner.extend_from_slice(&der_tlv(0x17, not_before.as_bytes()));
    validity_inner.extend_from_slice(&der_tlv(0x17, not_after.as_bytes()));
    let validity = der_tlv(0x30, &validity_inner);

    let mut spki_alg_inner = Vec::with_capacity(20);
    spki_alg_inner.extend_from_slice(OID_EC_PUBLIC_KEY);
    spki_alg_inner.extend_from_slice(OID_PRIME256V1);
    let spki_alg = der_tlv(0x30, &spki_alg_inner);
    let mut spki_inner = Vec::with_capacity(spki_alg.len() + pub_bytes.len() + 8);
    spki_inner.extend_from_slice(&spki_alg);
    spki_inner.extend_from_slice(&der_bit_string(pub_bytes));
    let spki = der_tlv(0x30, &spki_inner);

    let mut tbs_inner = Vec::with_capacity(256);
    tbs_inner.extend_from_slice(&der_tlv(0xA0, &der_tlv(0x02, &[0x02])));
    tbs_inner.extend_from_slice(&der_tlv(0x02, &serial));
    tbs_inner.extend_from_slice(&sig_alg);
    tbs_inner.extend_from_slice(&name);
    tbs_inner.extend_from_slice(&validity);
    tbs_inner.extend_from_slice(&name);
    tbs_inner.extend_from_slice(&spki);
    let tbs = der_tlv(0x30, &tbs_inner);

    let sig: DerSignature = signing_key.sign(&tbs);
    let sig_bits = der_bit_string(sig.as_bytes());

    let mut cert_inner = Vec::with_capacity(tbs.len() + sig_alg.len() + sig_bits.len());
    cert_inner.extend_from_slice(&tbs);
    cert_inner.extend_from_slice(&sig_alg);
    cert_inner.extend_from_slice(&sig_bits);
    let certificate = der_tlv(0x30, &cert_inner);

    Some(DtlsCert { certificate, private_key: pkcs8_der.as_bytes().to_vec() })
}

fn der_tlv(tag: u8, value: &[u8]) -> Vec<u8> {
    let len = value.len();
    let mut out = Vec::with_capacity(len + 6);
    out.push(tag);
    if len < 0x80 {
        out.push(u8::try_from(len).unwrap_or(0));
    } else if len <= 0xFF {
        out.push(0x81);
        out.push(u8::try_from(len).unwrap_or(0));
    } else {
        out.push(0x82);
        let hi = u8::try_from((len >> 8) & 0xFF).unwrap_or(0);
        let lo = u8::try_from(len & 0xFF).unwrap_or(0);
        out.push(hi);
        out.push(lo);
    }
    out.extend_from_slice(value);
    out
}

fn der_bit_string(bytes: &[u8]) -> Vec<u8> {
    let mut payload = Vec::with_capacity(bytes.len() + 1);
    payload.push(0x00);
    payload.extend_from_slice(bytes);
    der_tlv(0x03, &payload)
}

/// Convert a Unix timestamp (seconds) into ASN.1 `UTCTime` (`YYMMDDHHMMSSZ`).
fn format_utc_time(unix_secs: u64) -> String {
    let days = (unix_secs / 86_400) as i64;
    let rem = unix_secs % 86_400;
    let hour = rem / 3_600;
    let min = (rem % 3_600) / 60;
    let sec = rem % 60;

    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let y = (yoe as i64) + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = y + i64::from(m <= 2);
    let yy = year.rem_euclid(100);
    format!("{yy:02}{m:02}{d:02}{hour:02}{min:02}{sec:02}Z")
}
