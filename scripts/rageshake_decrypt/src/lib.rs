#![forbid(unsafe_code)]

//! MARSPQC1 (FIPS 203 ML-KEM-768 + SHA-256 KDF + AES-256-GCM) encryption and
//! decryption for Rageshake reports.
//!
//! Wire format of `payload.enc`:
//! ```text
//! [8B magic "MARSPQC1"][4B BE encapLen][encap][12B AES-GCM IV][ciphertext || 16B GCM tag]
//! ```
//! Matches `RageshakeEncryption.kt` + `Pqc.encryptTo` + `E2ee.aesEncrypt` byte-for-byte.

pub mod zip_io;

use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Nonce};
use rand::rngs::SysRng;
use rand_core::TryRng;
use sha2::{Digest, Sha256};

/// 8-byte ASCII magic header on every encrypted Rageshake payload.
pub const MAGIC: &[u8; 8] = b"MARSPQC1";
const IV_LEN: usize = 12;
const GCM_TAG_LEN: usize = 16;

/// Compute the 16-char lowercase hex recipient key ID: `SHA-256(pub_der)[..8]`.
pub fn key_id(pub_der: &[u8]) -> String {
    let digest = Sha256::digest(pub_der);
    hex::encode(&digest[..8])
}

/// Generate a fresh ML-KEM-768 keypair in `:library:e2ee-p2p` DER format.
/// Returns `(pub_der, priv_der, key_id)`.
pub fn generate_keypair() -> (Vec<u8>, Vec<u8>, String) {
    let (pub_der, priv_der) = e2ee_pqc::mlkem_keygen_der();
    let id = key_id(&pub_der);
    (pub_der, priv_der, id)
}

/// Encrypt `plaintext` to `recipient_pub_der` using the MARSPQC1 wire format.
pub fn encrypt_payload(plaintext: &[u8], recipient_pub_der: &[u8]) -> Result<Vec<u8>, String> {
    let (encap, key) = e2ee_pqc::mlkem_encaps_der(recipient_pub_der)
        .ok_or_else(|| "ML-KEM-768 encapsulation failed (invalid public key DER)".to_string())?;
    let key_arr: [u8; 32] =
        key.try_into().map_err(|_| "ML-KEM-768 shared secret length != 32".to_string())?;
    let mut iv = [0u8; IV_LEN];
    SysRng.try_fill_bytes(&mut iv).map_err(|e| format!("OS RNG failure: {e}"))?;

    let cipher = Aes256Gcm::new(&key_arr.into());
    let nonce = Nonce::from(iv);
    let ct = cipher
        .encrypt(&nonce, plaintext)
        .map_err(|_| "AES-256-GCM encryption failed".to_string())?;

    let encap_len =
        u32::try_from(encap.len()).map_err(|_| "encapsulation length overflow".to_string())?;
    let mut out = Vec::with_capacity(MAGIC.len() + 4 + encap.len() + IV_LEN + ct.len());
    out.extend_from_slice(MAGIC);
    out.extend_from_slice(&encap_len.to_be_bytes());
    out.extend_from_slice(&encap);
    out.extend_from_slice(&iv);
    out.extend_from_slice(&ct);
    Ok(out)
}

/// Decrypt a MARSPQC1 `payload.enc` blob with `recipient_priv_der`.
pub fn decrypt_payload(blob: &[u8], recipient_priv_der: &[u8]) -> Result<Vec<u8>, String> {
    if blob.len() < MAGIC.len() + 4 {
        return Err(format!("encrypted payload too short ({} bytes)", blob.len()));
    }
    if &blob[..MAGIC.len()] != MAGIC {
        return Err("missing MARSPQC1 magic header".to_string());
    }
    let len_bytes: [u8; 4] = blob[MAGIC.len()..MAGIC.len() + 4]
        .try_into()
        .map_err(|_| "truncated encap length".to_string())?;
    let encap_len = u32::from_be_bytes(len_bytes) as usize;
    let encap_start = MAGIC.len() + 4;
    let encap_end =
        encap_start.checked_add(encap_len).ok_or_else(|| "encap length overflow".to_string())?;
    if encap_end > blob.len() {
        return Err(format!(
            "encapsulation length {encap_len} exceeds payload size {}",
            blob.len() - encap_start
        ));
    }
    let encap = &blob[encap_start..encap_end];
    let aes_blob = &blob[encap_end..];
    if aes_blob.len() < IV_LEN + GCM_TAG_LEN {
        return Err(format!("AES-GCM payload too short ({} bytes)", aes_blob.len()));
    }

    let key = e2ee_pqc::mlkem_decaps_der(recipient_priv_der, encap)
        .ok_or_else(|| "ML-KEM-768 decapsulation failed (bad key or ciphertext)".to_string())?;
    let key_arr: [u8; 32] =
        key.try_into().map_err(|_| "ML-KEM-768 shared secret length != 32".to_string())?;
    let cipher = Aes256Gcm::new(&key_arr.into());
    let iv_arr: [u8; IV_LEN] =
        aes_blob[..IV_LEN].try_into().map_err(|_| "invalid AES-GCM IV length".to_string())?;
    let nonce = Nonce::from(iv_arr);
    let ct = &aes_blob[IV_LEN..];

    cipher.decrypt(&nonce, ct).map_err(|_| {
        "AES-256-GCM authentication failed (wrong key or tampered payload)".to_string()
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip_and_tamper_detection() {
        let (pub_der, priv_der, id) = generate_keypair();
        assert_eq!(id.len(), 16);
        let msg = b"hello post-quantum rageshake report payload";
        let enc = encrypt_payload(msg, &pub_der).expect("encrypt");
        assert!(enc.starts_with(MAGIC));

        let dec = decrypt_payload(&enc, &priv_der).expect("decrypt");
        assert_eq!(dec, msg);

        // Flip a ciphertext bit -> GCM authentication must fail.
        let mut tampered = enc.clone();
        let last = tampered.len() - 1;
        tampered[last] ^= 0x01;
        assert!(decrypt_payload(&tampered, &priv_der).is_err());

        // Wrong private key -> GCM authentication must fail.
        let (_, other_priv, _) = generate_keypair();
        assert!(decrypt_payload(&enc, &other_priv).is_err());
    }
}
