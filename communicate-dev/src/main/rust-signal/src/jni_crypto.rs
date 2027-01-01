//! JNI bindings for key-generation, `XEdDSA`, safety numbers, and `GroupsV2` zkgroup ops
//! on `com.vayunmathur.communicate.service.SignalCryptoNative`.

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jlong};
use jni::Env;
use jni_bridge::jni_fn;

use crate::{crypto_ops, frame_err, frame_ok, push_len_bytes, SignalError};

pub(crate) fn read_bytes<'l>(
    env: &mut Env<'l>,
    arr: &JByteArray<'l>,
) -> Result<Vec<u8>, SignalError> {
    if arr.is_null() {
        return Err(SignalError::invalid_arg("null byte array"));
    }
    env.convert_byte_array(arr)
        .map_err(|e| SignalError::invalid_arg(format!("byte array read failed: {e}")))
}

pub(crate) fn read_opt_bytes<'l>(
    env: &mut Env<'l>,
    arr: &JByteArray<'l>,
) -> Result<Option<Vec<u8>>, SignalError> {
    if arr.is_null() {
        return Ok(None);
    }
    read_bytes(env, arr).map(Some)
}

pub(crate) fn read_string<'l>(env: &mut Env<'l>, s: &JString<'l>) -> Result<String, SignalError> {
    if s.is_null() {
        return Err(SignalError::invalid_arg("null string"));
    }
    s.try_to_string(env).map_err(|e| SignalError::invalid_arg(format!("string read failed: {e}")))
}

pub(crate) fn read_opt_string<'l>(
    env: &mut Env<'l>,
    s: &JString<'l>,
) -> Result<Option<String>, SignalError> {
    if s.is_null() {
        return Ok(None);
    }
    read_string(env, s).map(Some)
}

pub(crate) fn finish_framed(
    env: &mut Env<'_>,
    res: Result<Vec<u8>, SignalError>,
) -> jni::errors::Result<jbyteArray> {
    let framed = match res {
        Ok(payload) => frame_ok(&payload),
        Err(err) => frame_err(&err),
    };
    Ok(env.byte_array_from_slice(&framed)?.into_raw())
}

pub(crate) fn encode_keypair(kp: &crypto_ops::KeyPairBytes) -> Result<Vec<u8>, SignalError> {
    let mut out = Vec::with_capacity(8 + kp.public_key.len() + kp.private_key.len());
    push_len_bytes(&mut out, &kp.public_key)?;
    push_len_bytes(&mut out, &kp.private_key)?;
    Ok(out)
}

jni_fn! {
    /// Generate a fresh Signal `IdentityKeyPair`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeGenerateIdentityKeyPair -> jbyteArray;
    (_class: JClass<'l>) |env| {
        let kp = crypto_ops::generate_identity_key_pair();
        finish_framed(env, encode_keypair(&kp))
    }
}

jni_fn! {
    /// Generate a fresh Curve25519 key pair.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeGenerateEcKeyPair -> jbyteArray;
    (_class: JClass<'l>) |env| {
        let kp = crypto_ops::generate_ec_key_pair();
        finish_framed(env, encode_keypair(&kp))
    }
}

jni_fn! {
    /// Sign `message` with a 32-byte Curve25519 private key via `XEdDSA`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeEcSign -> jbyteArray;
    (_class: JClass<'l>, priv32: JByteArray<'l>, message: JByteArray<'l>) |env| {
        let res = (|| {
            let p = read_bytes(env, &priv32)?;
            let m = read_bytes(env, &message)?;
            crypto_ops::ec_sign(&p, &m)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Verify an `XEdDSA` signature over `message`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeEcVerify -> jbyteArray;
    (
        _class: JClass<'l>,
        pub_bytes: JByteArray<'l>,
        is_raw32: jboolean,
        message: JByteArray<'l>,
        sig64: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let pk = read_bytes(env, &pub_bytes)?;
            let m = read_bytes(env, &message)?;
            let s = read_bytes(env, &sig64)?;
            let ok = crypto_ops::ec_verify(&pk, is_raw32, &m, &s)?;
            Ok(vec![u8::from(ok)])
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Extract raw 32-byte public key bytes from a 33-byte serialized Curve25519 public key.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeEcRawPublicKeyBytes -> jbyteArray;
    (_class: JClass<'l>, serialized: JByteArray<'l>) |env| {
        let res = (|| {
            let s = read_bytes(env, &serialized)?;
            crypto_ops::ec_raw_public_key_bytes(&s)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Verify a PNI alternate-identity signature over an ACI identity key.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeVerifyAlternateIdentity -> jbyteArray;
    (
        _class: JClass<'l>,
        pni_id: JByteArray<'l>,
        aci_id: JByteArray<'l>,
        sig: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let pni = read_bytes(env, &pni_id)?;
            let aci = read_bytes(env, &aci_id)?;
            let s = read_bytes(env, &sig)?;
            let ok = crypto_ops::verify_alternate_identity(&pni, &aci, &s)?;
            Ok(vec![u8::from(ok)])
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Sign an ACI identity key under a PNI identity key pair.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeSignAlternateIdentity -> jbyteArray;
    (
        _class: JClass<'l>,
        pni_pub: JByteArray<'l>,
        pni_priv: JByteArray<'l>,
        aci_pub: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let pp = read_bytes(env, &pni_pub)?;
            let pk = read_bytes(env, &pni_priv)?;
            let ap = read_bytes(env, &aci_pub)?;
            crypto_ops::sign_alternate_identity(&pp, &pk, &ap)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Generate a Kyber-1024 KEM key pair.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeGenerateKyber1024KeyPair -> jbyteArray;
    (_class: JClass<'l>) |env| {
        let kp = crypto_ops::generate_kyber1024_key_pair();
        finish_framed(env, encode_keypair(&kp))
    }
}

jni_fn! {
    /// Compute the 60-digit Signal numeric safety number.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeComputeSafetyNumber -> jbyteArray;
    (
        _class: JClass<'l>,
        local_aci: JString<'l>,
        local_id: JByteArray<'l>,
        remote_aci: JString<'l>,
        remote_id: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let la = read_string(env, &local_aci)?;
            let li = read_bytes(env, &local_id)?;
            let ra = read_string(env, &remote_aci)?;
            let ri = read_bytes(env, &remote_id)?;
            Ok(crypto_ops::compute_safety_number(&la, &li, &ra, &ri)?.into_bytes())
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Derive `GroupsV2` `GroupSecretParams` and 32-byte `GroupIdentifier` from a master key.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeDeriveGroupSecretParams -> jbyteArray;
    (_class: JClass<'l>, master_key32: JByteArray<'l>) |env| {
        let res = (|| {
            let mk = read_bytes(env, &master_key32)?;
            let params = crypto_ops::derive_group_secret_params(&mk)?;
            let mut out = Vec::with_capacity(
                8 + params.secret_params.len() + params.group_identifier.len(),
            );
            push_len_bytes(&mut out, &params.secret_params)?;
            push_len_bytes(&mut out, &params.group_identifier)?;
            Ok(out)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Encrypt an ACI string into a `GroupsV2` `UuidCiphertext`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeZkEncryptServiceId -> jbyteArray;
    (_class: JClass<'l>, secret_params: JByteArray<'l>, aci: JString<'l>) |env| {
        let res = (|| {
            let sp = read_bytes(env, &secret_params)?;
            let a = read_string(env, &aci)?;
            crypto_ops::zk_encrypt_service_id(&sp, &a)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Encrypt a `GroupsV2` attribute blob.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeZkEncryptGroupBlob -> jbyteArray;
    (_class: JClass<'l>, secret_params: JByteArray<'l>, plaintext: JByteArray<'l>) |env| {
        let res = (|| {
            let sp = read_bytes(env, &secret_params)?;
            let pt = read_bytes(env, &plaintext)?;
            crypto_ops::zk_encrypt_group_blob(&sp, &pt)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Decrypt a `GroupsV2` attribute blob.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeZkDecryptGroupBlob -> jbyteArray;
    (_class: JClass<'l>, secret_params: JByteArray<'l>, ciphertext: JByteArray<'l>) |env| {
        let res = (|| {
            let sp = read_bytes(env, &secret_params)?;
            let ct = read_bytes(env, &ciphertext)?;
            crypto_ops::zk_decrypt_group_blob(&sp, &ct)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Decrypt a `GroupsV2` `UuidCiphertext` (`[1, utf8...]` for ACI or `[0]` for non-ACI).
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeZkDecryptGroupUuid -> jbyteArray;
    (_class: JClass<'l>, secret_params: JByteArray<'l>, uuid_ct: JByteArray<'l>) |env| {
        let res = (|| {
            let sp = read_bytes(env, &secret_params)?;
            let ct = read_bytes(env, &uuid_ct)?;
            match crypto_ops::zk_decrypt_group_uuid(&sp, &ct)? {
                Some(s) => {
                    let mut out = Vec::with_capacity(1 + s.len());
                    out.push(1);
                    out.extend_from_slice(s.as_bytes());
                    Ok(out)
                }
                None => Ok(vec![0]),
            }
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Build a `GroupsV2` Basic Authorization value.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeZkBuildGroupAuth -> jbyteArray;
    (
        _class: JClass<'l>,
        server_pub: JByteArray<'l>,
        secret_params: JByteArray<'l>,
        aci: JString<'l>,
        pni: JString<'l>,
        redemption_time_seconds: jlong,
        credential: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let spub = read_bytes(env, &server_pub)?;
            let sp = read_bytes(env, &secret_params)?;
            let a = read_string(env, &aci)?;
            let p = read_string(env, &pni)?;
            let c = read_bytes(env, &credential)?;
            let secs = u64::try_from(redemption_time_seconds)
                .map_err(|_| SignalError::invalid_arg("negative redemptionTimeSeconds"))?;
            Ok(crypto_ops::zk_build_group_auth(&spub, &sp, &a, &p, secs, &c)?.into_bytes())
        })();
        finish_framed(env, res)
    }
}
