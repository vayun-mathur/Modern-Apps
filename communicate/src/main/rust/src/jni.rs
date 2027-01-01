#![forbid(unsafe_code)]
//! JNI surface for `com.vayunmathur.communicate.data.call.CommunicateRtcNative`.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring};
use jni_bridge::jni_fn;

use crate::engine::{NegotiatedCodec, PulledAudio, RtcAudioSession, SessionConfig};

const RC_OK: jint = 0;
const RC_INVALID_HANDLE: jint = -1;
const RC_OPERATION_FAILED: jint = -2;

const PULLED_TAG_OPUS: u8 = 1;
const PULLED_TAG_PCM48: u8 = 2;
const PULLED_TAG_MISSING_OPUS: u8 = 3;

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static SESSIONS: OnceLock<Mutex<HashMap<i64, Arc<RtcAudioSession>>>> = OnceLock::new();

fn registry() -> &'static Mutex<HashMap<i64, Arc<RtcAudioSession>>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn lookup(handle: jlong) -> Option<Arc<RtcAudioSession>> {
    registry().lock().ok()?.get(&handle).cloned()
}

jni_fn! {
    /// Create a new pure-Rust WebRTC audio session. Returns a positive handle, or `0` on failure.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeCreateSession -> jlong;
    (_class: JClass<'l>, stun_urls_newline: JString<'l>, loopback_only: jboolean) |env| {
        let stun_urls: Vec<String> = if stun_urls_newline.is_null() {
            Vec::new()
        } else {
            stun_urls_newline
                .try_to_string(env)?
                .lines()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
                .collect()
        };
        let config = SessionConfig {
            stun_urls,
            loopback_only,
            allowed_codecs: None,
        };
        let Ok(session) = RtcAudioSession::start(config) else {
            return Ok(0);
        };
        let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
        if let Ok(mut map) = registry().lock() {
            let _ = map.insert(handle, Arc::new(session));
            Ok(handle)
        } else {
            Ok(0)
        }
    }
}

jni_fn! {
    /// Gather candidates and produce a complete SDP offer string (or `null` on error).
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeCreateOffer -> jstring;
    (_class: JClass<'l>, handle: jlong) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(std::ptr::null_mut());
        };
        match session.create_offer() {
            Ok(sdp) => Ok(env.new_string(sdp)?.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    }
}

jni_fn! {
    /// Apply a remote SDP answer to an existing session. Returns `0` on success.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSetRemoteAnswer -> jint;
    (_class: JClass<'l>, handle: jlong, sdp: JString<'l>) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if sdp.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let sdp_str = sdp.try_to_string(env)?;
        match session.set_remote_answer(sdp_str) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Apply a remote SDP offer and produce a complete SDP answer string (or `null` on error).
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSetRemoteOfferCreateAnswer -> jstring;
    (_class: JClass<'l>, handle: jlong, remote_sdp: JString<'l>) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(std::ptr::null_mut());
        };
        if remote_sdp.is_null() {
            return Ok(std::ptr::null_mut());
        }
        let sdp_str = remote_sdp.try_to_string(env)?;
        match session.set_remote_offer_create_answer(sdp_str) {
            Ok(answer) => Ok(env.new_string(answer)?.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    }
}

jni_fn! {
    /// Add a remote trickle ICE candidate line. Returns `0` on success.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeAddIceCandidate -> jint;
    (_class: JClass<'l>, handle: jlong, candidate: JString<'l>) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if candidate.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let cand_str = candidate.try_to_string(env)?;
        match session.add_ice_candidate(cand_str) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Push one outgoing 20 ms audio frame (Opus bytes when `is_pcm48 == false`, else 48 kHz LE PCM).
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativePushOutgoingAudio -> jint;
    (_class: JClass<'l>, handle: jlong, data: JByteArray<'l>, is_pcm48: jboolean) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if data.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let bytes = env.convert_byte_array(&data)?;
        match session.push_outgoing_audio(bytes, is_pcm48) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Pull the next 20 ms incoming audio frame, prefixed with a 1-byte codec tag
    /// (`1 = Opus`, `2 = PCM48`, `3 = MissingOpus`), or `null` when buffering.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativePullIncomingAudio -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(std::ptr::null_mut());
        };
        let Some(pulled) = session.pull_incoming_audio() else {
            return Ok(std::ptr::null_mut());
        };
        let mut tagged = match pulled {
            PulledAudio::Opus(payload) => {
                let mut out = Vec::with_capacity(1 + payload.len());
                out.push(PULLED_TAG_OPUS);
                out.extend_from_slice(&payload);
                out
            }
            PulledAudio::Pcm48(pcm) => {
                let mut out = Vec::with_capacity(1 + pcm.len());
                out.push(PULLED_TAG_PCM48);
                out.extend_from_slice(&pcm);
                out
            }
            PulledAudio::MissingOpus => vec![PULLED_TAG_MISSING_OPUS],
        };
        let arr = env.byte_array_from_slice(&tagged)?;
        tagged.clear();
        Ok(arr.into_raw())
    }
}

jni_fn! {
    /// Queue RFC 4733 DTMF digits (`0-9`, `*`, `#`, `A-D`). Returns `0` on success.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSendDtmf -> jint;
    (_class: JClass<'l>, handle: jlong, digits: JString<'l>) |env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if digits.is_null() {
            return Ok(RC_OK);
        }
        let d = digits.try_to_string(env)?;
        match session.send_dtmf(&d) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Mute or unmute outgoing audio on a session. Returns `0` on success.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSetMuted -> jint;
    (_class: JClass<'l>, handle: jlong, muted: jboolean) |_env| {
        let Some(session) = lookup(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        session.set_muted(muted);
        Ok(RC_OK)
    }
}

jni_fn! {
    /// Return the negotiated primary audio codec (`0=Unknown, 1=Opus, 2=PCMU, 3=PCMA`).
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeNegotiatedCodec -> jint;
    (_class: JClass<'l>, handle: jlong) |_env| {
        let Some(session) = lookup(handle) else {
            return Ok(jint::from(NegotiatedCodec::Unknown as u8));
        };
        Ok(jint::from(session.negotiated_codec() as u8))
    }
}

jni_fn! {
    /// Return `true` once ICE + DTLS have connected.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeIsConnected -> jboolean;
    (_class: JClass<'l>, handle: jlong) |_env| {
        let Some(session) = lookup(handle) else {
            return Ok(false);
        };
        Ok(session.is_connected())
    }
}

jni_fn! {
    /// Close a session and release its UDP socket and driver thread. Returns `0` on success.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeCloseSession -> jint;
    (_class: JClass<'l>, handle: jlong) |_env| {
        let removed = registry().lock().ok().and_then(|mut m| m.remove(&handle));
        if let Some(session) = removed {
            session.close();
            Ok(RC_OK)
        } else {
            Ok(RC_INVALID_HANDLE)
        }
    }
}
