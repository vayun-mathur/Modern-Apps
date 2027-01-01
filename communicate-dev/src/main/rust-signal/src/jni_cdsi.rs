//! JNI bindings for sans-I/O CDSI SGX attestation and Noise session operations
//! on `com.vayunmathur.communicate.service.SignalCryptoNative`.

use jni::objects::{JByteArray, JClass};
use jni::sys::{jbyteArray, jlong};
use jni_bridge::jni_fn;

use crate::jni_crypto::{finish_framed, read_bytes, read_opt_bytes};
use crate::{cdsi, decode_bytes_list, push_i32, push_i64, push_len_bytes, SignalError};

fn decode_utf8_list(raw: &[u8]) -> Result<Vec<String>, SignalError> {
    decode_bytes_list(raw)?
        .into_iter()
        .map(|b| {
            String::from_utf8(b)
                .map_err(|e| SignalError::invalid_arg(format!("invalid UTF-8 string in list: {e}")))
        })
        .collect()
}

jni_fn! {
    /// Return the production CDSI enclave MRENCLAVE hex string (`v0.101.2`).
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiEnclaveIdProdHex -> jbyteArray;
    (_class: JClass<'l>) |env| {
        finish_framed(env, Ok(cdsi::enclave_id_prod_hex().into_bytes()))
    }
}

jni_fn! {
    /// Start a sans-I/O CDSI SGX attestation + Noise handshake.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiHandshakeStart -> jbyteArray;
    (_class: JClass<'l>, attestation_msg: JByteArray<'l>, current_time_secs: jlong) |env| {
        let res = (|| {
            let msg = read_bytes(env, &attestation_msg)?;
            let secs = u64::try_from(current_time_secs)
                .map_err(|_| SignalError::invalid_arg("negative currentTimeSecs"))?;
            let (handle, init_req) = cdsi::handshake_start(&msg, secs, None, None)?;
            let mut out = Vec::with_capacity(12 + init_req.len());
            push_i64(&mut out, handle);
            push_len_bytes(&mut out, &init_req)?;
            Ok(out)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Finish a sans-I/O CDSI Noise handshake with the server's response frame.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiHandshakeFinish -> jbyteArray;
    (_class: JClass<'l>, handle: jlong, server_response: JByteArray<'l>) |env| {
        let res = (|| {
            let resp = read_bytes(env, &server_response)?;
            cdsi::handshake_finish(handle, &resp)?;
            Ok(Vec::new())
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Encrypt a CDSI `ClientRequest` frame over an established Noise session.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiEncryptRequest -> jbyteArray;
    (
        _class: JClass<'l>,
        handle: jlong,
        prev_e164s_encoded: JByteArray<'l>,
        new_e164s_encoded: JByteArray<'l>,
        token: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let prev = decode_utf8_list(&read_bytes(env, &prev_e164s_encoded)?)?;
            let fresh = decode_utf8_list(&read_bytes(env, &new_e164s_encoded)?)?;
            let tok = read_opt_bytes(env, &token)?.unwrap_or_default();
            cdsi::encrypt_request(handle, &prev, &fresh, &tok)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Encrypt a CDSI `token_ack = true` request frame over an established Noise session.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiEncryptTokenAck -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        finish_framed(env, cdsi::encrypt_token_ack(handle))
    }
}

jni_fn! {
    /// Decrypt one incoming CDSI binary WebSocket frame into raw `ClientResponse` protobuf bytes.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiDecryptResponse -> jbyteArray;
    (_class: JClass<'l>, handle: jlong, encrypted_frame: JByteArray<'l>) |env| {
        let res = (|| {
            let frame = read_bytes(env, &encrypted_frame)?;
            cdsi::decrypt_response(handle, &frame)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Decode and merge decrypted `ClientResponse` protobuf frames into structured entries + token.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiParseResponses -> jbyteArray;
    (_class: JClass<'l>, frames_encoded: JByteArray<'l>) |env| {
        let res = (|| {
            let frames = decode_bytes_list(&read_bytes(env, &frames_encoded)?)?;
            let parsed = cdsi::parse_client_responses(&frames)?;
            let mut out = Vec::new();
            push_len_bytes(&mut out, &parsed.token)?;
            push_i32(&mut out, parsed.debug_permits_used);
            push_i32(
                &mut out,
                i32::try_from(parsed.entries.len())
                    .map_err(|_| SignalError::general("too many CDSI entries"))?,
            );
            for entry in &parsed.entries {
                push_len_bytes(&mut out, entry.e164.as_bytes())?;
                push_len_bytes(&mut out, entry.aci.as_deref().unwrap_or("").as_bytes())?;
                push_len_bytes(&mut out, entry.pni.as_deref().unwrap_or("").as_bytes())?;
            }
            Ok(out)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Close and release a CDSI session handle.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCdsiClose;
    (_class: JClass<'l>, handle: jlong) |_env| {
        cdsi::close_session(handle);
        Ok(())
    }
}
