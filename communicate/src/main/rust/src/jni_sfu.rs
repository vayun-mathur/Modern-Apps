#![forbid(unsafe_code)]
//! JNI surface for pure-Rust Signal Group Call SFU sessions on
//! `com.vayunmathur.communicate.data.call.CommunicateRtcNative`.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong};
use jni_bridge::jni_fn;

use crate::jni::{RC_INVALID_HANDLE, RC_OK, RC_OPERATION_FAILED};
use crate::sfu_audio::pack_pulled_sfu_audio;
use crate::sfu_proto::GroupMemberInfo;
use crate::sfu_session::{pack_sfu_event, SfuSession};

static NEXT_SFU_HANDLE: AtomicI64 = AtomicI64::new(1);
static SFU_SESSIONS: OnceLock<Mutex<HashMap<i64, Arc<SfuSession>>>> = OnceLock::new();

fn sfu_registry() -> &'static Mutex<HashMap<i64, Arc<SfuSession>>> {
    SFU_SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn lookup_sfu(handle: jlong) -> Option<Arc<SfuSession>> {
    sfu_registry().lock().ok()?.get(&handle).cloned()
}

fn register_sfu(session: SfuSession) -> jlong {
    let handle = NEXT_SFU_HANDLE.fetch_add(1, Ordering::Relaxed);
    if let Ok(mut map) = sfu_registry().lock() {
        let _ = map.insert(handle, Arc::new(session));
        handle
    } else {
        0
    }
}

/// Unpack binary member list: `[count:u32 BE] [aci_uuid:16B | ct_len:u16 BE | ct_bytes]*`.
fn unpack_group_members(raw: &[u8]) -> Result<Vec<GroupMemberInfo>, String> {
    let Some(count_arr) = raw.get(..4).and_then(|s| <[u8; 4]>::try_from(s).ok()) else {
        return Ok(Vec::new());
    };
    let count = u32::from_be_bytes(count_arr) as usize;
    let mut pos = 4usize;
    let mut out = Vec::with_capacity(count.min(256));
    for _ in 0..count {
        let uuid_end = pos.checked_add(16).ok_or_else(|| "member uuid overflow".to_owned())?;
        let uuid_slice =
            raw.get(pos..uuid_end).ok_or_else(|| "truncated member uuid".to_owned())?;
        let aci_uuid: [u8; 16] =
            uuid_slice.try_into().map_err(|_| "invalid member uuid".to_owned())?;
        pos = uuid_end;
        let len_end = pos.checked_add(2).ok_or_else(|| "member len overflow".to_owned())?;
        let len_arr: [u8; 2] = raw
            .get(pos..len_end)
            .and_then(|s| s.try_into().ok())
            .ok_or_else(|| "truncated member len".to_owned())?;
        let ct_len = usize::from(u16::from_be_bytes(len_arr));
        pos = len_end;
        let ct_end = pos.checked_add(ct_len).ok_or_else(|| "member ct overflow".to_owned())?;
        let ct_slice = raw.get(pos..ct_end).ok_or_else(|| "truncated member ct".to_owned())?;
        pos = ct_end;
        out.push(GroupMemberInfo { aci_uuid, uuid_ciphertext: ct_slice.to_vec() });
    }
    Ok(out)
}

jni_fn! {
    /// Create a new Signal Group Call SFU session. Returns handle > 0 or `0` on error.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuCreate -> jlong;
    (
        _class: JClass<'l>,
        local_aci: JString<'l>,
        group_id: JByteArray<'l>,
        loopback_only: jboolean
    ) |env| {
        let aci = if local_aci.is_null() {
            String::new()
        } else {
            local_aci.try_to_string(env)?
        };
        let gid = if group_id.is_null() {
            Vec::new()
        } else {
            env.convert_byte_array(&group_id)?
        };
        let Ok(session) = SfuSession::create(aci, gid, loopback_only) else {
            return Ok(0);
        };
        Ok(register_sfu(session))
    }
}

jni_fn! {
    /// Build Signal SFU HTTP v2 Join request: returns `[auth_len:u32 BE || auth_utf8 || json_body]`.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuBuildJoinRequest -> jbyteArray;
    (_class: JClass<'l>, handle: jlong, membership_proof: JByteArray<'l>) |env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(std::ptr::null_mut());
        };
        if membership_proof.is_null() {
            return Ok(std::ptr::null_mut());
        }
        let proof = env.convert_byte_array(&membership_proof)?;
        let Ok((auth, body)) = session.build_join_request(&proof) else {
            return Ok(std::ptr::null_mut());
        };
        let auth_bytes = auth.as_bytes();
        let auth_len = u32::try_from(auth_bytes.len()).unwrap_or(0);
        let mut packed = Vec::with_capacity(4 + auth_bytes.len() + body.len());
        packed.extend_from_slice(&auth_len.to_be_bytes());
        packed.extend_from_slice(auth_bytes);
        packed.extend_from_slice(&body);
        Ok(env.byte_array_from_slice(&packed)?.into_raw())
    }
}

jni_fn! {
    /// Apply Signal SFU HTTP v2 Join response JSON and start the SFU media/ICE loop.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuApplyJoinResponse -> jint;
    (
        _class: JClass<'l>,
        handle: jlong,
        response_json: JByteArray<'l>,
        tls_proxy_addr: JString<'l>
    ) |env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if response_json.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let json = env.convert_byte_array(&response_json)?;
        let proxy = if tls_proxy_addr.is_null() {
            None
        } else {
            let s = tls_proxy_addr.try_to_string(env)?;
            if s.trim().is_empty() { None } else { Some(s) }
        };
        match session.apply_join_response(&json, proxy.as_deref()) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Update the known group membership roster (`[count:u32 BE][uuid:16B, ct_len:u16 BE, ct]*`).
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuSetGroupMembers -> jint;
    (_class: JClass<'l>, handle: jlong, packed_members: JByteArray<'l>) |env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if packed_members.is_null() {
            return Ok(RC_OK);
        }
        let raw = env.convert_byte_array(&packed_members)?;
        let Ok(members) = unpack_group_members(&raw) else {
            return Ok(RC_OPERATION_FAILED);
        };
        match session.set_group_members(members) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Mute or unmute outgoing SFU audio.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuSetMuted -> jint;
    (_class: JClass<'l>, handle: jlong, muted: jboolean) |_env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        session.set_muted(muted);
        Ok(RC_OK)
    }
}

jni_fn! {
    /// Push one local 20 ms Opus (or PCM16 when `is_pcm16 == true`) audio frame to the SFU.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuPushAudio -> jint;
    (_class: JClass<'l>, handle: jlong, data: JByteArray<'l>, is_pcm16: jboolean) |env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        if data.is_null() {
            return Ok(RC_OPERATION_FAILED);
        }
        let bytes = env.convert_byte_array(&data)?;
        match session.push_audio(bytes, is_pcm16) {
            Ok(()) => Ok(RC_OK),
            Err(_) => Ok(RC_OPERATION_FAILED),
        }
    }
}

jni_fn! {
    /// Pull next 20 ms mixed PCM16 (tag 2) or multi-participant Opus batch (tag 4), or `null`.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuPullMixedAudio -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(std::ptr::null_mut());
        };
        let Some(pulled) = session.pull_mixed_audio() else {
            return Ok(std::ptr::null_mut());
        };
        let packed = pack_pulled_sfu_audio(&pulled);
        Ok(env.byte_array_from_slice(&packed)?.into_raw())
    }
}

jni_fn! {
    /// Poll the next packed SFU event (`Joined`, `ParticipantsChanged`, `SpeakerChanged`, `Left`, …).
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuPollEvent -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(std::ptr::null_mut());
        };
        let Some(ev) = session.poll_event() else {
            return Ok(std::ptr::null_mut());
        };
        let packed = pack_sfu_event(&ev);
        Ok(env.byte_array_from_slice(&packed)?.into_raw())
    }
}

jni_fn! {
    /// Send SFU Leave + Leaving messages and stop outgoing media.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuLeave -> jint;
    (_class: JClass<'l>, handle: jlong) |_env| {
        let Some(session) = lookup_sfu(handle) else {
            return Ok(RC_INVALID_HANDLE);
        };
        session.leave();
        Ok(RC_OK)
    }
}

jni_fn! {
    /// Close an SFU session, join its worker thread, and release its handle.
    Java_com_vayunmathur_communicate_data_call_CommunicateRtcNative_nativeSfuClose -> jint;
    (_class: JClass<'l>, handle: jlong) |_env| {
        let removed = sfu_registry().lock().ok().and_then(|mut m| m.remove(&handle));
        if let Some(session) = removed {
            session.close();
            Ok(RC_OK)
        } else {
            Ok(RC_INVALID_HANDLE)
        }
    }
}
