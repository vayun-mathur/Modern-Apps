#![cfg_attr(all(target_os = "android", not(test)), no_std)]
//! ML-KEM-768 + ML-DSA-65 for e2ee-p2p, replacing Bouncy Castle.
//!
//! Crypto: `fips203` (FIPS 203 ML-KEM) and `fips204` (FIPS 204 ML-DSA).
//! Keys cross the JNI/storage boundary as **DER**, byte-compatible with the
//! previously-deployed Bouncy Castle encoding so existing Office E2EE bundles and
//! stored identities keep working:
//!   - public keys: standard X.509 SubjectPublicKeyInfo (fixed 22-byte prefix + raw key)
//!   - private keys: PKCS#8 whose privateKey is BC's `SEQUENCE { seed, expandedKey }`
//!     ("both" form). We parse the expanded key (always the trailing bytes) and, when
//!     generating, re-emit the exact seed+expanded structure.
//!
//! Android release builds compile as `#![no_std]` using pure stack buffers, Bionic
//! `getrandom(2)` for OS entropy, and a minimal raw `JNIEnv` vtable shim (`jni_nostd`)
//! so `libe2ee_pqc.so` links zero Rust `libstd`/unwinder/`jni` overhead.

use fips203::ml_kem_768;
use fips203::traits::{Decaps, Encaps, KeyGen as KemKeyGen, SerDes as KemSerDes};
use fips204::ml_dsa_65;
use fips204::traits::{KeyGen as DsaKeyGen, SerDes as DsaSerDes, Signer, Verifier};

#[cfg(all(target_os = "android", not(test)))]
mod android_runtime;

#[cfg(not(all(target_os = "android", not(test))))]
mod host_rng {
    use rand::rngs::SysRng;

    pub(crate) fn fill_checked(dst: &mut [u8]) -> Result<(), ()> {
        use rand_core::TryRng;
        if SysRng.try_fill_bytes(dst).is_err() {
            debug_assert!(false, "SysRng is infallible");
            return Err(());
        }
        Ok(())
    }

    pub(crate) struct HostSysRng;

    impl fips203::RngCore for HostSysRng {
        fn next_u32(&mut self) -> u32 {
            let mut buf = [0u8; 4];
            self.fill_bytes(&mut buf);
            u32::from_le_bytes(buf)
        }

        fn next_u64(&mut self) -> u64 {
            let mut buf = [0u8; 8];
            self.fill_bytes(&mut buf);
            u64::from_le_bytes(buf)
        }

        fn fill_bytes(&mut self, dest: &mut [u8]) {
            let _ = fill_checked(dest);
        }

        fn try_fill_bytes(&mut self, dest: &mut [u8]) -> Result<(), fips203::RngError> {
            let _ = fill_checked(dest);
            Ok(())
        }
    }

    impl fips203::CryptoRng for HostSysRng {}
}

#[cfg(all(target_os = "android", not(test)))]
fn sys_fill_checked(dst: &mut [u8]) -> Result<(), ()> {
    android_runtime::getrandom_fill(dst)
}

#[cfg(not(all(target_os = "android", not(test))))]
fn sys_fill_checked(dst: &mut [u8]) -> Result<(), ()> {
    host_rng::fill_checked(dst)
}

#[cfg(all(target_os = "android", not(test)))]
fn os_rng() -> android_runtime::OsGetrandomRng {
    android_runtime::OsGetrandomRng
}

#[cfg(not(all(target_os = "android", not(test))))]
fn os_rng() -> host_rng::HostSysRng {
    host_rng::HostSysRng
}

// ---- ML-KEM-768 sizes ----
pub(crate) const KEM_EK: usize = 1184; // encapsulation (public) key
pub(crate) const KEM_DK: usize = 2400; // decapsulation (private, expanded) key
pub(crate) const KEM_CT: usize = 1088; // ciphertext
const KEM_SEED: usize = 64; // d || z
/// FindFamily share-link seed: the 32 bytes that travel in the URL fragment.
pub const LINK_SEED: usize = 32;
pub(crate) const SHARED_KEY_LEN: usize = 32;

// ---- ML-DSA-65 sizes ----
pub(crate) const DSA_PK: usize = 1952;
pub(crate) const DSA_SK: usize = 4032; // expanded secret key
const DSA_SEED: usize = 32; // xi
pub(crate) const DSA_SIG: usize = 3309;

// Fixed DER prefixes captured from Bouncy Castle 1.85 (see testvectors/).
// SubjectPublicKeyInfo prefix = SEQ, AlgId(OID), BIT STRING header (+unused=00).
const KEM_PUB_PREFIX: [u8; 22] = [
    0x30, 0x82, 0x04, 0xb2, 0x30, 0x0b, 0x06, 0x09, 0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x04,
    0x02, 0x03, 0x82, 0x04, 0xa1, 0x00,
];
const DSA_PUB_PREFIX: [u8; 22] = [
    0x30, 0x82, 0x07, 0xb2, 0x30, 0x0b, 0x06, 0x09, 0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x03,
    0x12, 0x03, 0x82, 0x07, 0xa1, 0x00,
];
// PKCS#8 prefix up to (and including) the seed OCTET STRING header.
const KEM_PRIV_PREFIX: [u8; 30] = [
    0x30, 0x82, 0x09, 0xbe, 0x02, 0x01, 0x00, 0x30, 0x0b, 0x06, 0x09, 0x60, 0x86, 0x48, 0x01, 0x65,
    0x03, 0x04, 0x04, 0x02, 0x04, 0x82, 0x09, 0xaa, 0x30, 0x82, 0x09, 0xa6, 0x04, 0x40,
];
const KEM_PRIV_MID: [u8; 4] = [0x04, 0x82, 0x09, 0x60]; // expandedKey OCTET STRING header
const DSA_PRIV_PREFIX: [u8; 30] = [
    0x30, 0x82, 0x0f, 0xfe, 0x02, 0x01, 0x00, 0x30, 0x0b, 0x06, 0x09, 0x60, 0x86, 0x48, 0x01, 0x65,
    0x03, 0x04, 0x03, 0x12, 0x04, 0x82, 0x0f, 0xea, 0x30, 0x82, 0x0f, 0xe6, 0x04, 0x20,
];
const DSA_PRIV_MID: [u8; 4] = [0x04, 0x82, 0x0f, 0xc0];

pub(crate) const KEM_PUB_DER_LEN: usize = KEM_PUB_PREFIX.len() + KEM_EK;
pub(crate) const KEM_PRIV_DER_LEN: usize =
    KEM_PRIV_PREFIX.len() + KEM_SEED + KEM_PRIV_MID.len() + KEM_DK;
pub(crate) const DSA_PUB_DER_LEN: usize = DSA_PUB_PREFIX.len() + DSA_PK;
pub(crate) const DSA_PRIV_DER_LEN: usize =
    DSA_PRIV_PREFIX.len() + DSA_SEED + DSA_PRIV_MID.len() + DSA_SK;

// ---------- DER helpers (fixed layouts) ----------

fn write_kem_pub(raw: &[u8; KEM_EK]) -> [u8; KEM_PUB_DER_LEN] {
    let mut out = [0u8; KEM_PUB_DER_LEN];
    out[..KEM_PUB_PREFIX.len()].copy_from_slice(&KEM_PUB_PREFIX);
    out[KEM_PUB_PREFIX.len()..].copy_from_slice(raw);
    out
}

fn write_dsa_pub(raw: &[u8; DSA_PK]) -> [u8; DSA_PUB_DER_LEN] {
    let mut out = [0u8; DSA_PUB_DER_LEN];
    out[..DSA_PUB_PREFIX.len()].copy_from_slice(&DSA_PUB_PREFIX);
    out[DSA_PUB_PREFIX.len()..].copy_from_slice(raw);
    out
}

fn write_kem_priv(seed: &[u8; KEM_SEED], expanded: &[u8; KEM_DK]) -> [u8; KEM_PRIV_DER_LEN] {
    let mut out = [0u8; KEM_PRIV_DER_LEN];
    let p = KEM_PRIV_PREFIX.len();
    let s = p + KEM_SEED;
    let m = s + KEM_PRIV_MID.len();
    out[..p].copy_from_slice(&KEM_PRIV_PREFIX);
    out[p..s].copy_from_slice(seed);
    out[s..m].copy_from_slice(&KEM_PRIV_MID);
    out[m..].copy_from_slice(expanded);
    out
}

fn write_dsa_priv(seed: &[u8; DSA_SEED], expanded: &[u8; DSA_SK]) -> [u8; DSA_PRIV_DER_LEN] {
    let mut out = [0u8; DSA_PRIV_DER_LEN];
    let p = DSA_PRIV_PREFIX.len();
    let s = p + DSA_SEED;
    let m = s + DSA_PRIV_MID.len();
    out[..p].copy_from_slice(&DSA_PRIV_PREFIX);
    out[p..s].copy_from_slice(seed);
    out[s..m].copy_from_slice(&DSA_PRIV_MID);
    out[m..].copy_from_slice(expanded);
    out
}

/// Raw public key = the trailing `raw_len` bytes of the SPKI DER.
fn spki_raw(der: &[u8], raw_len: usize) -> Option<&[u8]> {
    if der.len() < raw_len {
        return None;
    }
    Some(&der[der.len() - raw_len..])
}

/// Expanded private key = the trailing `exp_len` bytes of the PKCS#8 DER
/// (true for BC's seed+expanded "both" form, where expandedKey is last).
#[cfg(not(all(target_os = "android", not(test))))]
fn pkcs8_expanded(der: &[u8], exp_len: usize) -> Option<&[u8]> {
    if der.len() < exp_len {
        return None;
    }
    Some(&der[der.len() - exp_len..])
}

fn to_arr<const N: usize>(s: &[u8]) -> Option<[u8; N]> {
    s.try_into().ok()
}

/// SP 800-56A single-step concatenation KDF with SHA-256 and empty OtherInfo —
/// exactly what Bouncy Castle's `KEMGenerateSpec(pub, "AES")` applies by default:
/// key = SHA-256(BE32(1) || Z) for the 32-byte AES-256 key.
fn concat_kdf_sha256_32(z: &[u8]) -> [u8; SHARED_KEY_LEN] {
    use sha2::{Digest, Sha256};
    let mut h = Sha256::new();
    h.update(1u32.to_be_bytes());
    h.update(z);
    h.finalize().into()
}

// ---------- ML-KEM-768 (no_std stack-allocated core) ----------

pub(crate) fn mlkem_keygen_raw() -> Option<([u8; KEM_PUB_DER_LEN], [u8; KEM_PRIV_DER_LEN])> {
    let mut d = [0u8; 32];
    let mut z = [0u8; 32];
    sys_fill_checked(&mut d).ok()?;
    sys_fill_checked(&mut z).ok()?;
    let (ek, dk) = ml_kem_768::KG::keygen_from_seed(d, z);
    let mut seed = [0u8; KEM_SEED];
    seed[..32].copy_from_slice(&d);
    seed[32..].copy_from_slice(&z);
    let pub_der = write_kem_pub(&ek.into_bytes());
    let priv_der = write_kem_priv(&seed, &dk.into_bytes());
    Some((pub_der, priv_der))
}

pub(crate) fn mlkem_encaps_from_ek(
    ek_raw: [u8; KEM_EK],
) -> Option<([u8; KEM_CT], [u8; SHARED_KEY_LEN])> {
    let ek = ml_kem_768::EncapsKey::try_from_bytes(ek_raw).ok()?;
    let mut rng = os_rng();
    let (ssk, ct) = ek.try_encaps_with_rng(&mut rng).ok()?;
    let key = concat_kdf_sha256_32(&ssk.into_bytes());
    Some((ct.into_bytes(), key))
}

pub(crate) fn mlkem_decaps_from_parts(
    dk_raw: [u8; KEM_DK],
    ct_raw: [u8; KEM_CT],
) -> Option<[u8; SHARED_KEY_LEN]> {
    let dk = ml_kem_768::DecapsKey::try_from_bytes(dk_raw).ok()?;
    let ct = ml_kem_768::CipherText::try_from_bytes(ct_raw).ok()?;
    let ssk = dk.try_decaps(&ct).ok()?;
    Some(concat_kdf_sha256_32(&ssk.into_bytes()))
}

// ---------- FindFamily link keys (ML-KEM only, seed-derived) ----------

/// Domain-separation string for link-seed expansion. **Wire format**: the browser
/// share page derives the same key from the same seed, so this string cannot change
/// without breaking every link already handed out.
const LINK_SEED_DOMAIN: &[u8] = b"ff-link-v1";

/// SHAKE256(LINK_SEED_DOMAIN || seed) -> 64 bytes, used as ML-KEM's `d || z`.
fn link_seed_expand(seed: &[u8]) -> [u8; KEM_SEED] {
    use shake::digest::{ExtendableOutput, Update, XofReader};
    let mut h = shake::Shake256::default();
    h.update(LINK_SEED_DOMAIN);
    h.update(seed);
    let mut out = [0u8; KEM_SEED];
    h.finalize_xof().read(&mut out);
    out
}

pub(crate) fn mlkem_link_seed_new_raw() -> Option<[u8; LINK_SEED]> {
    let mut seed = [0u8; LINK_SEED];
    sys_fill_checked(&mut seed).ok()?;
    Some(seed)
}

#[cfg(all(target_os = "android", not(test)))]
pub(crate) fn mlkem_link_pub_from_seed_raw(seed: &[u8; LINK_SEED]) -> [u8; KEM_PUB_DER_LEN] {
    let dz = link_seed_expand(seed);
    let mut d = [0u8; 32];
    let mut z = [0u8; 32];
    d.copy_from_slice(&dz[..32]);
    z.copy_from_slice(&dz[32..]);
    let (ek, _dk) = ml_kem_768::KG::keygen_from_seed(d, z);
    write_kem_pub(&ek.into_bytes())
}

// ---------- ML-DSA-65 (no_std stack-allocated core) ----------

pub(crate) fn mldsa_keygen_raw() -> Option<([u8; DSA_PUB_DER_LEN], [u8; DSA_PRIV_DER_LEN])> {
    let mut xi = [0u8; DSA_SEED];
    sys_fill_checked(&mut xi).ok()?;
    let (pk, sk) = ml_dsa_65::KG::keygen_from_seed(&xi);
    let pub_der = write_dsa_pub(&pk.into_bytes());
    let priv_der = write_dsa_priv(&xi, &sk.into_bytes());
    Some((pub_der, priv_der))
}

pub(crate) fn mldsa_sign_from_sk(sk_raw: [u8; DSA_SK], msg: &[u8]) -> Option<[u8; DSA_SIG]> {
    let sk = ml_dsa_65::PrivateKey::try_from_bytes(sk_raw).ok()?;
    let mut rng = os_rng();
    sk.try_sign_with_rng(&mut rng, msg, &[]).ok()
}

pub(crate) fn mldsa_verify_from_parts(
    pk_raw: [u8; DSA_PK],
    msg: &[u8],
    sig_raw: [u8; DSA_SIG],
) -> Option<bool> {
    let pk = ml_dsa_65::PublicKey::try_from_bytes(pk_raw).ok()?;
    Some(pk.verify(msg, &sig_raw, &[]))
}

/// Checked verify: `Err(())` is a parse error (bad key/signature encoding),
/// `Ok` carries the cryptographic validity. Distinguishes the C ABI's -1 from 0.
pub(crate) fn mldsa_verify_checked(pub_der: &[u8], msg: &[u8], sig: &[u8]) -> Result<bool, ()> {
    let raw = spki_raw(pub_der, DSA_PK).ok_or(())?;
    let pk_raw = to_arr::<DSA_PK>(raw).ok_or(())?;
    let sig_arr: [u8; DSA_SIG] = sig.try_into().map_err(|_| ())?;
    mldsa_verify_from_parts(pk_raw, msg, sig_arr).ok_or(())
}

/// Verify an ML-DSA-65 signature against an SPKI DER public key.
pub fn mldsa_verify_der(pub_der: &[u8], msg: &[u8], sig: &[u8]) -> bool {
    mldsa_verify_checked(pub_der, msg, sig).unwrap_or(false)
}

// ---------- Host / test / iOS Vec-returning API (`std`) ----------

#[cfg(test)]
fn spki_wrap(prefix: &[u8], raw: &[u8]) -> Vec<u8> {
    let mut v = Vec::with_capacity(prefix.len() + raw.len());
    v.extend_from_slice(prefix);
    v.extend_from_slice(raw);
    v
}

/// SP 800-56A single-step concatenation KDF with SHA-256 and empty OtherInfo —
/// arbitrary output length version used by host tests.
#[cfg(test)]
fn concat_kdf_sha256(z: &[u8], out_len: usize) -> Vec<u8> {
    use sha2::{Digest, Sha256};
    let mut out = Vec::with_capacity(out_len);
    let mut counter: u32 = 1;
    while out.len() < out_len {
        let mut h = Sha256::new();
        h.update(counter.to_be_bytes());
        h.update(z);
        out.extend_from_slice(&h.finalize());
        counter += 1;
    }
    out.truncate(out_len);
    out
}

/// Generate an ML-KEM keypair. Returns (spkiPubDer, pkcs8PrivDer).
#[cfg(not(all(target_os = "android", not(test))))]
pub fn mlkem_keygen_der() -> (Vec<u8>, Vec<u8>) {
    match mlkem_keygen_raw() {
        Some((pub_der, priv_der)) => (pub_der.to_vec(), priv_der.to_vec()),
        None => (Vec::new(), Vec::new()),
    }
}

/// Encapsulate to a recipient SPKI public key. Returns (ciphertext, sharedSecret[32]).
#[cfg(not(all(target_os = "android", not(test))))]
pub fn mlkem_encaps_der(pub_der: &[u8]) -> Option<(Vec<u8>, Vec<u8>)> {
    let raw = spki_raw(pub_der, KEM_EK)?;
    let (ct, key) = mlkem_encaps_from_ek(to_arr::<KEM_EK>(raw)?)?;
    Some((ct.to_vec(), key.to_vec()))
}

/// Decapsulate with a PKCS#8 private key. Returns sharedSecret[32].
#[cfg(not(all(target_os = "android", not(test))))]
pub fn mlkem_decaps_der(priv_der: &[u8], ct: &[u8]) -> Option<Vec<u8>> {
    let dk_raw = pkcs8_expanded(priv_der, KEM_DK)?;
    let key = mlkem_decaps_from_parts(to_arr::<KEM_DK>(dk_raw)?, to_arr::<KEM_CT>(ct)?)?;
    Some(key.to_vec())
}

/// Fresh random link seed.
#[cfg(not(all(target_os = "android", not(test))))]
pub fn mlkem_link_seed_new() -> [u8; LINK_SEED] {
    mlkem_link_seed_new_raw().unwrap_or([0u8; LINK_SEED])
}

/// Deterministically derive an ML-KEM keypair from a 32-byte link seed.
/// Returns (spkiPubDer, pkcs8PrivDer) in the same encoding as `mlkem_keygen_der`.
#[cfg(not(all(target_os = "android", not(test))))]
pub fn mlkem_link_keygen_from_seed(seed: &[u8]) -> Option<(Vec<u8>, Vec<u8>)> {
    if seed.len() != LINK_SEED {
        return None;
    }
    let dz = link_seed_expand(seed);
    let d: [u8; 32] = to_arr(&dz[..32])?;
    let z: [u8; 32] = to_arr(&dz[32..])?;
    let (ek, dk) = ml_kem_768::KG::keygen_from_seed(d, z);
    let pub_der = write_kem_pub(&ek.into_bytes());
    let priv_der = write_kem_priv(&dz, &dk.into_bytes());
    Some((pub_der.to_vec(), priv_der.to_vec()))
}

/// Generate an ML-DSA-65 keypair. Returns (spkiPubDer, pkcs8PrivDer).
#[cfg(not(all(target_os = "android", not(test))))]
pub fn mldsa_keygen_der() -> (Vec<u8>, Vec<u8>) {
    match mldsa_keygen_raw() {
        Some((pub_der, priv_der)) => (pub_der.to_vec(), priv_der.to_vec()),
        None => (Vec::new(), Vec::new()),
    }
}

/// Pure ML-DSA signature, empty context (matches BC's `Signature("ML-DSA")`).
#[cfg(not(all(target_os = "android", not(test))))]
pub fn mldsa_sign_der(priv_der: &[u8], msg: &[u8]) -> Option<Vec<u8>> {
    let sk_raw = pkcs8_expanded(priv_der, DSA_SK)?;
    let sig = mldsa_sign_from_sk(to_arr::<DSA_SK>(sk_raw)?, msg)?;
    Some(sig.to_vec())
}

// C ABI exports are consumed by Apple XCFramework (iOS) and desktop JVM Panama FFM;
// Android uses JNI (`jni_bridge` / `jni_nostd`) exclusively, so omit the 16 `#[no_mangle]`
// C exports (and `pqc_security_code`'s `format!`) from Android `.so` binaries.
#[cfg(not(target_os = "android"))]
mod c_bridge;
mod jni_bridge;
#[cfg(all(target_os = "android", not(test)))]
mod jni_nostd;

#[cfg(all(test, not(target_os = "android")))]
mod c_bridge_tests;
#[cfg(test)]
mod lib_tests;
#[cfg(test)]
mod tests;
