//! OpenPGP (RFC 9580) for SecureMail, via rPGP.
//!
//! Suite: Ed25519 signing primary + X25519 encryption subkey (the same suite
//! the app previously generated with BouncyCastle), AES-256 session keys,
//! SHA-512 digests. Keys cross the JNI boundary as ASCII armor; ciphertext
//! crosses as raw PGP/MIME bytes (armored only for SMTP federation, which the
//! app does with [`to_armored_message`]).
//!
//! The relay server never sees plaintext or private keys — it routes opaque
//! blobs by recipient address, exactly like the FindFamily relay routes opaque
//! ciphertext by userid.

use pgp::armor::Dearmor;
use pgp::composed::{
    ArmorOptions, Deserializable, EncryptionCaps, KeyType, Message, MessageBuilder,
    SecretKeyParamsBuilder, SignedPublicKey, SignedSecretKey, SubkeyParamsBuilder,
};
use pgp::crypto::hash::HashAlgorithm;
use pgp::crypto::sym::SymmetricKeyAlgorithm;
use pgp::types::{KeyDetails, Password};
use rand08::rngs::OsRng;

/// Upper bound on an untrusted public/secret key blob (1 MiB).
const MAX_KEY_BYTES: usize = 1024 * 1024;
/// Upper bound on decrypted/decompressed or dearmored payload bytes (64 MiB),
/// guarding against OpenPGP compressed-packet decompression bombs.
const MAX_PAYLOAD_BYTES: usize = 64 * 1024 * 1024;

fn is_subkey_revoked(sub: &pgp::composed::SignedPublicSubKey) -> bool {
    sub.signatures.iter().any(|sig| sig.typ() == Some(pgp::packet::SignatureType::SubkeyRevocation))
}

fn read_bounded<R: std::io::Read>(reader: R, max_bytes: usize) -> Option<Vec<u8>> {
    use std::io::Read;
    let mut out = Vec::new();
    reader.take((max_bytes as u64).saturating_add(1)).read_to_end(&mut out).ok()?;
    if out.len() > max_bytes {
        return None;
    }
    Some(out)
}

/// Generate an Ed25519 primary + X25519 encryption subkey for `user_id`.
/// Returns (armoredSecret, armoredPublic, fingerprintHex).
pub fn pgp_generate(user_id: &str, passphrase: &str) -> Option<(String, String, String)> {
    let rng = OsRng;
    let mut params = SecretKeyParamsBuilder::default();
    params
        .key_type(KeyType::Ed25519)
        .can_certify(false)
        .can_sign(true)
        .primary_user_id(user_id.to_string())
        .passphrase(Some(passphrase.to_string()))
        .preferred_symmetric_algorithms(std::iter::once(SymmetricKeyAlgorithm::AES256).collect())
        .preferred_hash_algorithms(std::iter::once(HashAlgorithm::Sha512).collect())
        .preferred_compression_algorithms(std::iter::empty().collect())
        .subkeys(vec![SubkeyParamsBuilder::default()
            .key_type(KeyType::X25519)
            .can_encrypt(EncryptionCaps::All)
            .passphrase(Some(passphrase.to_string()))
            .build()
            .ok()?]);
    let secret = params.build().ok()?.generate(rng).ok()?;
    let public = secret.to_public_key();
    let fingerprint = hex_upper(secret.fingerprint().as_bytes());
    Some((
        secret.to_armored_string(ArmorOptions::default()).ok()?,
        public.to_armored_string(ArmorOptions::default()).ok()?,
        fingerprint,
    ))
}

/// Fingerprint (uppercase hex, no spaces) of an armored public key.
pub fn pgp_fingerprint(armored_public: &str) -> Option<String> {
    if armored_public.len() > MAX_KEY_BYTES {
        return None;
    }
    let (key, _) = SignedPublicKey::from_string(armored_public).ok()?;
    Some(hex_upper(key.fingerprint().as_bytes()))
}

/// Normalize a public key (binary WKD record or armor) to canonical armor.
/// Returns None when the input is not a parseable OpenPGP public key.
pub fn pgp_normalize_key(input: &[u8]) -> Option<String> {
    use pgp::composed::Deserializable as _;
    if input.len() > MAX_KEY_BYTES {
        return None;
    }
    let key = if is_probably_armor(input) {
        let text = std::str::from_utf8(input).ok()?;
        let (key, _) = SignedPublicKey::from_string(text).ok()?;
        key
    } else {
        SignedPublicKey::from_bytes(input).ok()?
    };
    key.to_armored_string(ArmorOptions::default()).ok()
}

pub(crate) fn is_probably_armor(input: &[u8]) -> bool {
    let trimmed = input.trim_ascii_start();
    trimmed.starts_with(b"-----BEGIN PGP")
}

/// Encrypt `plaintext` to one recipient's armored public key. Returns raw
/// (unarmored) PGP bytes for the relay wire.
pub fn pgp_encrypt(armored_public: &str, plaintext: &[u8]) -> Option<Vec<u8>> {
    pgp_encrypt_signed(armored_public, None, plaintext)
}

/// Encrypt + sign: as [`pgp_encrypt`], additionally signing with the sender's
/// secret key (`(armored_secret, passphrase)`). Returns raw PGP bytes.
pub fn pgp_encrypt_signed(
    armored_public: &str,
    signer: Option<(&str, &str)>,
    plaintext: &[u8],
) -> Option<Vec<u8>> {
    if armored_public.len() > MAX_KEY_BYTES || plaintext.len() > MAX_PAYLOAD_BYTES {
        return None;
    }
    let mut rng = OsRng;
    let (public, _) = SignedPublicKey::from_string(armored_public).ok()?;
    // Pick a non-revoked, encryption-capable subkey (external GPG/Proton keys may
    // list a signing/auth or revoked subkey first); fall back to the first
    // non-revoked subkey if no binding signature declares key flags. Never fall
    // back to a revoked subkey.
    let subkey = public
        .public_subkeys
        .iter()
        .find(|s| {
            let can_encrypt = s.signatures.iter().any(|sig| {
                let flags = sig.key_flags();
                flags.encrypt_comms() || flags.encrypt_storage()
            });
            !is_subkey_revoked(s) && can_encrypt
        })
        .or_else(|| public.public_subkeys.iter().find(|s| !is_subkey_revoked(s)))?;
    let mut builder = MessageBuilder::from_bytes("message.txt", plaintext.to_vec())
        .seipd_v1(&mut rng, SymmetricKeyAlgorithm::AES256);
    // Parse the signer first: builder.sign() borrows the secret key for the
    // builder's lifetime, so it must outlive the if-let scope.
    let signer_key: Option<SignedSecretKey> = match signer {
        Some((armored_secret, _)) => Some(SignedSecretKey::from_string(armored_secret).ok()?.0),
        None => None,
    };
    if let (Some(key), Some((_, passphrase))) = (&signer_key, signer) {
        // packet::SecretKey implements SigningKey; the primary is Ed25519.
        builder.sign(&key.primary_key, Password::from(passphrase), HashAlgorithm::Sha512);
    }
    builder.encrypt_to_key(&mut rng, subkey).ok()?;
    builder.to_vec(rng).ok()
}

/// Decrypt raw PGP bytes with an armored secret key + passphrase. Returns the
/// literal payload. Signature verification is a separate pass (see below).
pub fn pgp_decrypt(armored_secret: &str, passphrase: &str, ciphertext: &[u8]) -> Option<Vec<u8>> {
    pgp_decrypt_verify(armored_secret, passphrase, ciphertext, None).map(|(p, _)| p)
}

/// Decrypt + verify: as [`pgp_decrypt`], additionally verifying an embedded
/// signature against `verifier` (armored sender public key). Returns
/// (payload, signer_fingerprint_hex_or_empty). Unsigned messages verify
/// cleanly with an empty fingerprint (accepted, not rejected); tampered
/// signatures fail the whole call (None).
pub fn pgp_decrypt_verify(
    armored_secret: &str,
    passphrase: &str,
    ciphertext: &[u8],
    verifier: Option<&str>,
) -> Option<(Vec<u8>, String)> {
    if armored_secret.len() > MAX_KEY_BYTES || ciphertext.len() > MAX_PAYLOAD_BYTES {
        return None;
    }
    let (secret, _) = SignedSecretKey::from_string(armored_secret).ok()?;
    let msg = Message::from_bytes(ciphertext).ok()?;
    let mut decrypted = msg.decrypt(&Password::from(passphrase), &secret).ok()?;
    // External OpenPGP clients (GPG, ProtonMail) commonly wrap signed packets
    // inside a Compressed Data packet. Decompress (bounded) before checking
    // signedness so a tampered signature inside a compressed payload cannot
    // bypass verify().
    let mut depth = 0u8;
    while decrypted.is_compressed() {
        if depth >= 4 {
            return None;
        }
        decrypted = decrypted.decompress().ok()?;
        depth += 1;
    }
    // Signedness is structural: an unsigned message decrypts to Literal and
    // must NOT attempt verify() (it bails "message was not signed"). Only
    // Signed messages go through verification; a failed check there means
    // tamper and fails the whole call.
    let is_signed = matches!(decrypted, Message::Signed { .. });
    // Drain the literal first with a hard size bound (guards against
    // compressed-packet decompression bombs): verify() requires the message
    // read to the end.
    let payload = read_bounded(&mut decrypted, MAX_PAYLOAD_BYTES)?;
    if !is_signed {
        return Some((payload, String::new()));
    }
    let fingerprint = match verifier {
        Some(armored_public) => {
            if armored_public.len() > MAX_KEY_BYTES {
                return None;
            }
            let (public, _) = SignedPublicKey::from_string(armored_public).ok()?;
            // Try the primary first, then each non-revoked subkey (sender may
            // sign with either; ours always signs with the Ed25519 primary).
            let mut candidates: Vec<&dyn pgp::types::VerifyingKey> = vec![&public.primary_key];
            for sub in &public.public_subkeys {
                if !is_subkey_revoked(sub) {
                    candidates.push(&sub.key);
                }
            }
            let mut matched: Option<String> = None;
            for key in candidates {
                if decrypted.verify(key).is_ok() {
                    matched = Some(hex_upper(key.fingerprint().as_bytes()));
                    break;
                }
            }
            matched?
        }
        // No verifier key supplied: is the message signed at all? A signed
        // message without a key to check against stays unverified (empty),
        // which callers render as "signature not verified" — accepted.
        None => String::new(),
    };
    Some((payload, fingerprint))
}

/// Binary detached signature over `data` with the Ed25519 primary (SHA-512).
/// Returns the raw signature packet (used for relay SUB authentication).
pub fn pgp_sign_detached(armored_secret: &str, passphrase: &str, data: &[u8]) -> Option<Vec<u8>> {
    use pgp::composed::DetachedSignature;
    use pgp::ser::Serialize;
    let (secret, _) = SignedSecretKey::from_string(armored_secret).ok()?;
    DetachedSignature::sign_binary_data(
        OsRng,
        &secret.primary_key,
        &Password::from(passphrase),
        HashAlgorithm::Sha512,
        data,
    )
    .ok()?
    .to_bytes()
    .ok()
}

/// Armor raw PGP bytes as a `PGP MESSAGE` block (for SMTP federation).
pub fn to_armored_message(raw: &[u8]) -> Option<String> {
    use base64::Engine;
    // RFC 9580 §6 armor framing: header, base64 body at 64-col, CRC24 footer.
    let mut out = String::from("-----BEGIN PGP MESSAGE-----\n\n");
    let b64 = base64::engine::general_purpose::STANDARD.encode(raw);
    for chunk in b64.as_bytes().chunks(64) {
        out.push_str(std::str::from_utf8(chunk).ok()?);
        out.push('\n');
    }
    out.push('=');
    out.push_str(&base64::engine::general_purpose::STANDARD.encode(crc24(raw)));
    out.push_str("\n-----END PGP MESSAGE-----\n");
    Some(out)
}

/// OpenPGP CRC24 (RFC 9580 §6.1): polynomial 0x1864CFB, init 0xB704CE.
pub(crate) fn crc24(data: &[u8]) -> [u8; 3] {
    let mut crc: u32 = 0xB704CE;
    for &b in data {
        crc ^= (b as u32) << 16;
        for _ in 0..8 {
            crc <<= 1;
            if crc & 0x1000000 != 0 {
                crc ^= 0x1864CFB;
            }
        }
    }
    [(crc >> 16) as u8, (crc >> 8) as u8, crc as u8]
}

/// Dearmor any ASCII-armored input to raw bytes (key or message).
pub fn dearmor_any(armored: &str) -> Option<Vec<u8>> {
    let dearmor = Dearmor::new(armored.as_bytes());
    read_bounded(dearmor, MAX_PAYLOAD_BYTES)
}

pub(crate) fn hex_upper(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

// --- JNI-agnostic dispatch helpers (decision logic extracted from pgp_jni) ---
pub(crate) fn utf8_string(bytes: &[u8]) -> Option<String> {
    String::from_utf8(bytes.to_vec()).ok()
}
pub(crate) fn signer_option<'a>(secret: &'a str, pw: &'a str) -> Option<(&'a str, &'a str)> {
    if secret.is_empty() {
        None
    } else {
        Some((secret, pw))
    }
}
pub(crate) fn verifier_option(verifier: &str) -> Option<&str> {
    if verifier.is_empty() {
        None
    } else {
        Some(verifier)
    }
}
pub(crate) fn generate_from_bytes(uid: &[u8], pw: &[u8]) -> Option<(String, String, String)> {
    pgp_generate(&utf8_string(uid)?, &utf8_string(pw)?)
}
pub(crate) fn fingerprint_from_bytes(armor: &[u8]) -> Option<String> {
    pgp_fingerprint(&utf8_string(armor)?)
}
pub(crate) fn encrypt_from_bytes(armor: &[u8], plain: &[u8]) -> Option<Vec<u8>> {
    pgp_encrypt(&utf8_string(armor)?, plain)
}
pub(crate) fn decrypt_from_bytes(secret: &[u8], pw: &[u8], ct: &[u8]) -> Option<Vec<u8>> {
    pgp_decrypt(&utf8_string(secret)?, &utf8_string(pw)?, ct)
}
pub(crate) fn armor_from_bytes(raw: &[u8]) -> Option<String> {
    to_armored_message(raw)
}
pub(crate) fn encrypt_signed_from_bytes(
    recip: &[u8],
    secret: &[u8],
    pw: &[u8],
    plain: &[u8],
) -> Option<Vec<u8>> {
    let (r, s, p) = (utf8_string(recip)?, utf8_string(secret)?, utf8_string(pw)?);
    pgp_encrypt_signed(&r, signer_option(&s, &p), plain)
}
pub(crate) fn sign_detached_from_bytes(secret: &[u8], pw: &[u8], data: &[u8]) -> Option<Vec<u8>> {
    pgp_sign_detached(&utf8_string(secret)?, &utf8_string(pw)?, data)
}
pub(crate) fn decrypt_verify_from_bytes(
    secret: &[u8],
    pw: &[u8],
    ct: &[u8],
    verifier: &[u8],
) -> Option<(Vec<u8>, String)> {
    let (s, p, v) = (utf8_string(secret)?, utf8_string(pw)?, utf8_string(verifier)?);
    pgp_decrypt_verify(&s, &p, ct, verifier_option(&v))
}
