//! JNI bindings for certificates, protobuf records, and test-fixture helpers
//! on `com.vayunmathur.communicate.service.SignalCryptoNative`.

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jbyteArray, jint, jlong};
use jni_bridge::jni_fn;

use crate::jni_crypto::{encode_keypair, finish_framed, read_bytes, read_opt_string, read_string};
use crate::{
    crypto_ops, decode_bytes_list, push_i32, push_i64, push_len_bytes, record_ops, SignalError,
};

jni_fn! {
    /// Parse a serialized sealed-sender `SenderCertificate`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeParseSenderCertificate -> jbyteArray;
    (_class: JClass<'l>, cert_bytes: JByteArray<'l>) |env| {
        let res = (|| {
            let cb = read_bytes(env, &cert_bytes)?;
            let parsed = record_ops::parse_sender_certificate(&cb)?;
            let exp = i64::try_from(parsed.expiration)
                .map_err(|_| SignalError::general("certificate expiration overflow"))?;
            let mut out = Vec::with_capacity(13 + parsed.serialized.len());
            push_len_bytes(&mut out, &parsed.serialized)?;
            push_i64(&mut out, exp);
            out.push(u8::from(parsed.includes_e164));
            Ok(out)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Build a serialized `PlaintextContent` carrying a `DecryptionErrorMessage`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeBuildDecryptionErrorPlaintext -> jbyteArray;
    (
        _class: JClass<'l>,
        original_content: JByteArray<'l>,
        envelope_type: jint,
        timestamp_ms: jlong,
        sender_device: jint,
    ) |env| {
        let res = (|| {
            let orig = read_bytes(env, &original_content)?;
            let etype = u8::try_from(envelope_type)
                .map_err(|_| SignalError::invalid_arg("envelopeType out of u8 range"))?;
            let ts = u64::try_from(timestamp_ms)
                .map_err(|_| SignalError::invalid_arg("negative timestamp"))?;
            let dev = u32::try_from(sender_device)
                .map_err(|_| SignalError::invalid_arg("negative senderDevice"))?;
            record_ops::build_decryption_error_plaintext(&orig, etype, ts, dev)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Parse header fields from a serialized `PreKeySignalMessage`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeParsePreKeyMessageHeader -> jbyteArray;
    (_class: JClass<'l>, ciphertext: JByteArray<'l>) |env| {
        let res = (|| {
            let ct = read_bytes(env, &ciphertext)?;
            let hdr = record_ops::parse_pre_key_message_header(&ct)?;
            let mut out = Vec::with_capacity(16);
            push_i32(&mut out, i32::from_ne_bytes(hdr.registration_id.to_ne_bytes()));
            push_i32(&mut out, i32::from_ne_bytes(hdr.signed_pre_key_id.to_ne_bytes()));
            push_i32(
                &mut out,
                hdr.pre_key_id
                    .map_or(-1, |id| i32::from_ne_bytes(id.to_ne_bytes())),
            );
            push_i32(&mut out, i32::try_from(hdr.identity_key_size).unwrap_or(0));
            Ok(out)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Check whether a serialized `SessionRecord` has an active sender chain.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeSessionHasSenderChain -> jbyteArray;
    (_class: JClass<'l>, record: JByteArray<'l>) |env| {
        let res = (|| {
            let rec = read_bytes(env, &record)?;
            Ok(vec![u8::from(record_ops::session_has_sender_chain(&rec)?)])
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Extract the remote registration id from a serialized `SessionRecord`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeSessionRemoteRegistrationId -> jbyteArray;
    (_class: JClass<'l>, record: JByteArray<'l>) |env| {
        let res = (|| {
            let rec = read_bytes(env, &record)?;
            let reg = record_ops::session_remote_registration_id(&rec)?;
            Ok(i32::from_ne_bytes(reg.to_ne_bytes()).to_be_bytes().to_vec())
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Archive the current state of a serialized `SessionRecord`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeArchiveSessionRecord -> jbyteArray;
    (_class: JClass<'l>, record: JByteArray<'l>) |env| {
        let res = (|| {
            let rec = read_bytes(env, &record)?;
            record_ops::archive_session_record(&rec)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Build a canonical serialized `PreKeyRecord`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeBuildPreKeyRecord -> jbyteArray;
    (_class: JClass<'l>, id: jint, pub33: JByteArray<'l>, priv32: JByteArray<'l>) |env| {
        let res = (|| {
            let p = read_bytes(env, &pub33)?;
            let s = read_bytes(env, &priv32)?;
            record_ops::build_pre_key_record(u32::from_ne_bytes(id.to_ne_bytes()), &p, &s)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Build a canonical serialized `SignedPreKeyRecord`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeBuildSignedPreKeyRecord -> jbyteArray;
    (
        _class: JClass<'l>,
        id: jint,
        timestamp_ms: jlong,
        pub33: JByteArray<'l>,
        priv32: JByteArray<'l>,
        sig: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let p = read_bytes(env, &pub33)?;
            let s = read_bytes(env, &priv32)?;
            let sg = read_bytes(env, &sig)?;
            let ts = u64::try_from(timestamp_ms)
                .map_err(|_| SignalError::invalid_arg("negative timestamp"))?;
            record_ops::build_signed_pre_key_record(
                u32::from_ne_bytes(id.to_ne_bytes()),
                ts,
                &p,
                &s,
                &sg,
            )
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Extract the serialized 33-byte public key from a `SignedPreKeyRecord`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeSignedPreKeyRecordPublicKey -> jbyteArray;
    (_class: JClass<'l>, record: JByteArray<'l>) |env| {
        let res = (|| {
            let rec = read_bytes(env, &record)?;
            record_ops::signed_pre_key_record_public_key(&rec)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Build a canonical serialized `KyberPreKeyRecord`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeBuildKyberPreKeyRecord -> jbyteArray;
    (
        _class: JClass<'l>,
        id: jint,
        timestamp_ms: jlong,
        pub1569: JByteArray<'l>,
        secret: JByteArray<'l>,
        sig: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let p = read_bytes(env, &pub1569)?;
            let s = read_bytes(env, &secret)?;
            let sg = read_bytes(env, &sig)?;
            let ts = u64::try_from(timestamp_ms)
                .map_err(|_| SignalError::invalid_arg("negative timestamp"))?;
            record_ops::build_kyber_pre_key_record(
                u32::from_ne_bytes(id.to_ne_bytes()),
                ts,
                &p,
                &s,
                &sg,
            )
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Test helper: generate zkgroup `ServerSecretParams` + `ServerPublicParams`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeTestGenerateServerSecretParams -> jbyteArray;
    (_class: JClass<'l>) |env| {
        let res = crypto_ops::test_generate_server_secret_params().and_then(|kp| encode_keypair(&kp));
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Test helper: issue an `AuthCredentialWithPniResponse`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeTestIssueAuthCredentialWithPni -> jbyteArray;
    (
        _class: JClass<'l>,
        server_secret: JByteArray<'l>,
        aci: JString<'l>,
        pni: JString<'l>,
        redemption_time_seconds: jlong,
    ) |env| {
        let res = (|| {
            let sec = read_bytes(env, &server_secret)?;
            let a = read_string(env, &aci)?;
            let p = read_string(env, &pni)?;
            let ts = u64::try_from(redemption_time_seconds)
                .map_err(|_| SignalError::invalid_arg("negative redemptionTimeSeconds"))?;
            crypto_ops::test_issue_auth_credential_with_pni(&sec, &a, &p, ts)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Test helper: issue a `SenderCertificate` chained to a trust root private key.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeTestCreateSenderCertificate -> jbyteArray;
    (
        _class: JClass<'l>,
        trust_priv32: JByteArray<'l>,
        key_id: jint,
        sender_uuid: JString<'l>,
        sender_e164: JString<'l>,
        sender_device_id: jint,
        sender_pub33: JByteArray<'l>,
        expiration_ms: jlong,
    ) |env| {
        let res = (|| {
            let tp = read_bytes(env, &trust_priv32)?;
            let su = read_string(env, &sender_uuid)?;
            let se = read_opt_string(env, &sender_e164)?;
            let sp = read_bytes(env, &sender_pub33)?;
            let dev = u8::try_from(sender_device_id)
                .map_err(|_| SignalError::invalid_arg("device id out of u8 range"))?;
            let exp = u64::try_from(expiration_ms)
                .map_err(|_| SignalError::invalid_arg("negative expiration"))?;
            record_ops::test_create_sender_certificate(
                &tp,
                u32::from_ne_bytes(key_id.to_ne_bytes()),
                &su,
                se.as_deref(),
                dev,
                &sp,
                exp,
            )
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Test helper: validate a `SenderCertificate` against encoded trust root public keys.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeTestValidateSenderCertificate -> jbyteArray;
    (
        _class: JClass<'l>,
        cert_bytes: JByteArray<'l>,
        trust_roots_encoded: JByteArray<'l>,
        timestamp_ms: jlong,
    ) |env| {
        let res = (|| {
            let cb = read_bytes(env, &cert_bytes)?;
            let roots_raw = read_bytes(env, &trust_roots_encoded)?;
            let roots = decode_bytes_list(&roots_raw)?;
            let ts = u64::try_from(timestamp_ms)
                .map_err(|_| SignalError::invalid_arg("negative timestamp"))?;
            let ok = record_ops::test_validate_sender_certificate(&cb, &roots, ts)?;
            Ok(vec![u8::from(ok)])
        })();
        finish_framed(env, res)
    }
}
