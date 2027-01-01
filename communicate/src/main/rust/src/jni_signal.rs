#![forbid(unsafe_code)]
//! JNI surface for TURN/relay-only configuration and Signal 1:1 V4 signaling + SCTP `DataChannel`.

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong};
use jni_bridge::jni_fn;

use crate::engine::{RtcAudioSession, SessionConfig};
use crate::jni::{
    lookup, parse_lines, register_session, RC_INVALID_HANDLE, RC_OK, RC_OPERATION_FAILED,
};
use crate::signal_dc::pack_dc_event;
use crate::turn::TurnServerConfig;

/// Parse newline-delimited TURN rows of the form `url\tusername\tpassword`.
fn parse_turn_specs(raw: &str) -> Vec<TurnServerConfig> {
    raw.lines()
        .filter_map(|line| {
            let mut parts = line.splitn(3, '\t');
            let url = parts.next()?.trim();
            if url.is_empty() {
                return None;
            }
            let username = parts.next().unwrap_or("").to_owned();
            let password = parts.next().unwrap_or("").to_owned();
            Some(TurnServerConfig { url: url.to_owned(), username, password })
        })
        .collect()
}

jni_fn! {
    /// Create a WebRTC session with STUN, TURN/TURNS (tab-separated lines), relay-only privacy
    /// mode, video, SCTP `DataChannel`, and optional Signal V4 fingerprint bypass.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeCreateSessionFull -> jlong;
    (
        _class: JClass<'l>,
        stun_urls_newline: JString<'l>,
        turn_specs_newline: JString<'l>,
        loopback_only: jboolean,
        enable_video: jboolean,
        use_relay_only: jboolean,
        enable_data_channel: jboolean,
        disable_fingerprint_verification: jboolean
    ) |env| {
        let stun_urls = if stun_urls_newline.is_null() {
            Vec::new()
        } else {
            parse_lines(&stun_urls_newline.try_to_string(env)?)
        };
        let turn_servers = if turn_specs_newline.is_null() {
            Vec::new()
        } else {
            parse_turn_specs(&turn_specs_newline.try_to_string(env)?)
        };
        let config = SessionConfig {
            stun_urls,
            turn_servers,
            use_relay_only,
            loopback_only,
            allowed_codecs: None,
            enable_video,
            allowed_video_codecs: None,
            enable_data_channel,
            disable_fingerprint_verification,
        };
        let Ok(session) = RtcAudioSession::start(config) else {
            return Ok(0);
        };
        Ok(register_session(session))
    }
}

jni_fn! {
    /// Create an opaque `RingRTC` `signaling.Offer { v4 }` protobuf for a Signal 1:1 call.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeCreateSignalOfferV4 -> jbyteArray;
    (_class: JClass<'l>, handle: jlong, max_bitrate_bps: jlong) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(std::ptr::null_mut());
        };
        let bps = u64::try_from(max_bitrate_bps).unwrap_or(0);
        match session.create_signal_v4_offer(bps) {
            Ok((opaque, _pub_key)) => Ok(env.byte_array_from_slice(&opaque)?.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    }
}

jni_fn! {
    /// Accept an opaque `RingRTC` `signaling.Offer { v4 }` with identity keys and return opaque
    /// `signaling.Answer { v4 }` bytes.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeAcceptSignalOfferCreateAnswerV4 -> jbyteArray;
    (
        _class: JClass<'l>,
        handle: jlong,
        offer_opaque: JByteArray<'l>,
        local_identity_key: JByteArray<'l>,
        remote_identity_key: JByteArray<'l>,
        max_bitrate_bps: jlong
    ) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(std::ptr::null_mut());
        };
        if offer_opaque.is_null() || local_identity_key.is_null() || remote_identity_key.is_null() {
            return Ok(std::ptr::null_mut());
        }
        let offer = env.convert_byte_array(&offer_opaque)?;
        let local_ik = env.convert_byte_array(&local_identity_key)?;
        let remote_ik = env.convert_byte_array(&remote_identity_key)?;
        let bps = u64::try_from(max_bitrate_bps).unwrap_or(0);
        match session.accept_signal_v4_offer_create_answer(&offer, &local_ik, &remote_ik, bps) {
            Ok((answer, _keys)) => Ok(env.byte_array_from_slice(&answer)?.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    }
}

jni_fn! {
    /// Accept an opaque `RingRTC` `signaling.Answer { v4 }` with identity keys. Returns `0` on success.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeAcceptSignalAnswerV4 -> jint;
    (
        _class: JClass<'l>,
        handle: jlong,
        answer_opaque: JByteArray<'l>,
        local_identity_key: JByteArray<'l>,
        remote_identity_key: JByteArray<'l>
    ) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if answer_opaque.is_null() || local_identity_key.is_null() || remote_identity_key.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let answer = env.convert_byte_array(&answer_opaque)?;
        let local_ik = env.convert_byte_array(&local_identity_key)?;
        let remote_ik = env.convert_byte_array(&remote_identity_key)?;
        match session.accept_signal_v4_answer(&answer, &local_ik, &remote_ik) {
            Ok(_keys) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Add a remote Signal opaque `signaling.IceCandidate` protobuf blob. Returns `0` on success.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeAddSignalIceCandidate -> jint;
    (_class: JClass<'l>, handle: jlong, opaque: JByteArray<'l>) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if opaque.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let bytes = env.convert_byte_array(&opaque)?;
        match session.add_signal_ice_candidate(bytes) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Drain newly gathered local ICE candidates packed as length-prefixed (`u32 BE` + opaque
    /// `signaling.IceCandidate` bytes) concatenated in one byte array, or `null` when empty.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativePollSignalIceCandidates -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(std::ptr::null_mut());
        };
        let blobs = session.poll_signal_local_ice_candidates();
        if blobs.is_empty() {
            return Ok(std::ptr::null_mut());
        }
        let total: usize = blobs.iter().map(|b| 4 + b.len()).sum();
        let mut packed = Vec::with_capacity(total);
        for blob in blobs {
            let len = u32::try_from(blob.len()).unwrap_or(0);
            packed.extend_from_slice(&len.to_be_bytes());
            packed.extend_from_slice(&blob);
        }
        Ok(env.byte_array_from_slice(&packed)?.into_raw())
    }
}

jni_fn! {
    /// Send an encoded `RingRTC` `rtp_data.Message` protobuf over the SCTP `DataChannel`.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSendSignalDataMessage -> jint;
    (_class: JClass<'l>, handle: jlong, encoded: JByteArray<'l>) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if encoded.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let bytes = env.convert_byte_array(&encoded)?;
        match session.send_signal_dc_raw(bytes) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Poll the next packed Signal `DataChannel` event (see `signal_dc::pack_dc_event`), or `null`.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativePollSignalDataEvent -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(std::ptr::null_mut());
        };
        let Some(ev) = session.poll_signal_dc_event() else {
            return Ok(std::ptr::null_mut());
        };
        let packed = pack_dc_event(&ev);
        Ok(env.byte_array_from_slice(&packed)?.into_raw())
    }
}

jni_fn! {
    /// True once the Signal SCTP `DataChannel` has opened.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeIsDataChannelOpen -> jboolean;
    (_class: JClass<'l>, handle: jlong) |_env| {
        let Some(session) = lookup(handle) else {
            return Ok(false);
        };
        Ok(session.is_data_channel_open())
    }
}
