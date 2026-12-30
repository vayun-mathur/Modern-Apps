//! Safe (`#![forbid(unsafe_code)]`) JNI bridge for `com.vayunmathur.watch.platform.WatchTlsNative`.

#![allow(non_snake_case)]

use crate::client::{HandshakeStatus, TlsClient, TlsConfig};
use jni::objects::{JByteArray, JClass, JIntArray, JString};
use jni::sys::{jbyteArray, jint, jlong, jstring};
use jni::Env;
use jni_bridge::jni_fn;
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

/// Status code: handshake in progress.
const STATUS_IN_PROGRESS: jint = 0;
/// Status code: handshake paused awaiting client certificate signature.
const STATUS_NEEDS_SIGNATURE: jint = 1;
/// Status code: handshake complete and open for application data.
const STATUS_COMPLETE: jint = 2;
/// Status code: peer sent `close_notify`.
const STATUS_PEER_CLOSED: jint = 3;
/// Status code: operation failed (check `nativeLastError`).
const STATUS_ERROR: jint = -1;

struct SessionEntry {
    client: TlsClient,
    last_error: Option<String>,
    pending_sig: Option<(u16, Vec<u8>)>,
}

struct SessionStore {
    next_id: i64,
    sessions: HashMap<i64, SessionEntry>,
}

static STORE: OnceLock<Mutex<SessionStore>> = OnceLock::new();

fn lock_store() -> std::sync::MutexGuard<'static, SessionStore> {
    let mutex =
        STORE.get_or_init(|| Mutex::new(SessionStore { next_id: 1, sessions: HashMap::new() }));
    match mutex.lock() {
        Ok(guard) => guard,
        Err(poisoned) => poisoned.into_inner(),
    }
}

fn with_entry<T>(handle: jlong, fallback: T, f: impl FnOnce(&mut SessionEntry) -> T) -> T {
    let mut store = lock_store();
    match store.sessions.get_mut(&handle) {
        Some(entry) => f(entry),
        None => fallback,
    }
}

fn opt_bytes_in(env: &Env, arr: &JByteArray<'_>) -> Option<Vec<u8>> {
    if arr.is_null() {
        return None;
    }
    env.convert_byte_array(arr).ok()
}

fn opt_string_in(env: &Env, s: &JString<'_>) -> Option<String> {
    if s.is_null() {
        return None;
    }
    s.try_to_string(env).ok().filter(|v| !v.is_empty())
}

fn opt_u16s_in(env: &Env, arr: &JIntArray<'_>) -> Option<Vec<u16>> {
    if arr.is_null() {
        return None;
    }
    let len = arr.len(env).ok()?;
    let mut buf = vec![0i32; len];
    if arr.get_region(env, 0, &mut buf).is_err() {
        return None;
    }
    let mut out = Vec::with_capacity(buf.len());
    for v in buf {
        if let Ok(code) = u16::try_from(v) {
            out.push(code);
        }
    }
    Some(out)
}

fn bytes_out(env: &mut Env, data: &[u8]) -> jbyteArray {
    match env.byte_array_from_slice(data) {
        Ok(arr) => arr.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn map_status(entry: &mut SessionEntry, res: Result<HandshakeStatus, crate::TlsError>) -> jint {
    match res {
        Ok(HandshakeStatus::InProgress) => {
            entry.pending_sig = None;
            STATUS_IN_PROGRESS
        }
        Ok(HandshakeStatus::NeedsClientSignature { scheme, input }) => {
            entry.pending_sig = Some((scheme, input));
            STATUS_NEEDS_SIGNATURE
        }
        Ok(HandshakeStatus::Complete) => {
            entry.pending_sig = None;
            if entry.client.is_peer_closed() {
                STATUS_PEER_CLOSED
            } else {
                STATUS_COMPLETE
            }
        }
        Err(err) => {
            entry.pending_sig = None;
            entry.last_error = Some(err.to_string());
            STATUS_ERROR
        }
    }
}

jni_fn! {
    /// Creates a TLS 1.3 client session and queues its initial `ClientHello`.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeCreate -> jlong;
    (
        _class: JClass<'l>,
        jHost: JString<'l>,
        jClientCertDer: JByteArray<'l>,
        jClientSigSchemes: JIntArray<'l>,
    ) |env| {
        let mut config = TlsConfig {
            server_name: opt_string_in(env, &jHost),
            client_cert_der: opt_bytes_in(env, &jClientCertDer).filter(|b| !b.is_empty()),
            ..TlsConfig::default()
        };
        if let Some(schemes) = opt_u16s_in(env, &jClientSigSchemes).filter(|s| !s.is_empty()) {
            config.client_sig_schemes = schemes;
        }
        let Ok(client) = TlsClient::new(config) else {
            return Ok(0);
        };
        let mut store = lock_store();
        let id = store.next_id;
        store.next_id = store.next_id.saturating_add(1);
        let _ = store.sessions.insert(
            id,
            SessionEntry { client, last_error: None, pending_sig: None },
        );
        Ok(id)
    }
}

jni_fn! {
    /// Feeds raw bytes from the transport socket into the TLS state machine.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeFeedInbound -> jint;
    (_class: JClass<'l>, handle: jlong, jData: JByteArray<'l>) |env| {
        let Some(bytes) = opt_bytes_in(env, &jData) else {
            return Ok(STATUS_ERROR);
        };
        Ok(with_entry(handle, STATUS_ERROR, |entry| {
            let res = entry.client.feed_inbound(&bytes);
            map_status(entry, res)
        }))
    }
}

jni_fn! {
    /// Returns the TLS signature scheme requested for client authentication, or -1.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativePendingSigScheme -> jint;
    (_class: JClass<'l>, handle: jlong) |env| {
        let _ = env;
        Ok(with_entry(handle, -1, |entry| {
            entry.pending_sig.as_ref().map_or(-1, |(scheme, _)| i32::from(*scheme))
        }))
    }
}

jni_fn! {
    /// Returns the exact bytes to sign for client `CertificateVerify`, or `null`.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativePendingSigInput -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let data = with_entry(handle, None, |entry| {
            entry.pending_sig.as_ref().map(|(_, input)| input.clone())
        });
        Ok(match data {
            Some(bytes) => bytes_out(env, &bytes),
            None => std::ptr::null_mut(),
        })
    }
}

jni_fn! {
    /// Supplies the client `CertificateVerify` signature and completes the handshake.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeProvideClientSignature -> jint;
    (_class: JClass<'l>, handle: jlong, jSig: JByteArray<'l>) |env| {
        let Some(sig) = opt_bytes_in(env, &jSig) else {
            return Ok(STATUS_ERROR);
        };
        Ok(with_entry(handle, STATUS_ERROR, |entry| {
            let res = entry.client.provide_client_signature(&sig);
            map_status(entry, res)
        }))
    }
}

jni_fn! {
    /// Drains all pending encrypted/plaintext outbound TLS records, or returns `null`.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeDrainOutbound -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let out = with_entry(handle, Vec::new(), |entry| entry.client.drain_outbound());
        Ok(if out.is_empty() { std::ptr::null_mut() } else { bytes_out(env, &out) })
    }
}

jni_fn! {
    /// Drains all decrypted inbound application bytes, or returns `null`.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeDrainAppData -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let out = with_entry(handle, Vec::new(), |entry| entry.client.drain_app_data());
        Ok(if out.is_empty() { std::ptr::null_mut() } else { bytes_out(env, &out) })
    }
}

jni_fn! {
    /// Encrypts outbound application data into the session's outbound buffer.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeWriteAppData -> jint;
    (_class: JClass<'l>, handle: jlong, jData: JByteArray<'l>) |env| {
        let Some(data) = opt_bytes_in(env, &jData) else {
            return Ok(STATUS_ERROR);
        };
        Ok(with_entry(handle, STATUS_ERROR, |entry| match entry.client.write_app_data(&data) {
            Ok(()) => 0,
            Err(err) => {
                entry.last_error = Some(err.to_string());
                STATUS_ERROR
            }
        }))
    }
}

jni_fn! {
    /// Exports RFC 8446 §7.5 / RFC 5705 keying material using raw label bytes.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeExportKeyingMaterial -> jbyteArray;
    (
        _class: JClass<'l>,
        handle: jlong,
        jLabel: JByteArray<'l>,
        jContext: JByteArray<'l>,
        length: jint,
    ) |env| {
        let Some(label) = opt_bytes_in(env, &jLabel) else {
            return Ok(std::ptr::null_mut());
        };
        let Ok(len) = usize::try_from(length) else {
            return Ok(std::ptr::null_mut());
        };
        let context = opt_bytes_in(env, &jContext);
        let exported = with_entry(handle, None, |entry| {
            match entry.client.export_keying_material(&label, context.as_deref(), len) {
                Ok(bytes) => Some(bytes),
                Err(err) => {
                    entry.last_error = Some(err.to_string());
                    None
                }
            }
        });
        Ok(match exported {
            Some(bytes) => bytes_out(env, &bytes),
            None => std::ptr::null_mut(),
        })
    }
}

jni_fn! {
    /// Queues a `close_notify` alert and returns all remaining outbound bytes, or `null`.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeCloseNotify -> jbyteArray;
    (_class: JClass<'l>, handle: jlong) |env| {
        let out = with_entry(handle, Vec::new(), |entry| {
            if let Err(err) = entry.client.close_notify() {
                entry.last_error = Some(err.to_string());
            }
            entry.client.drain_outbound()
        });
        Ok(if out.is_empty() { std::ptr::null_mut() } else { bytes_out(env, &out) })
    }
}

jni_fn! {
    /// Returns the last error description recorded on `handle`, or `null`.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeLastError -> jstring;
    (_class: JClass<'l>, handle: jlong) |env| {
        let msg = with_entry(handle, None, |entry| entry.last_error.clone());
        Ok(match msg {
            Some(s) => env.new_string(s).map_or(std::ptr::null_mut(), jni::objects::JString::into_raw),
            None => std::ptr::null_mut(),
        })
    }
}

jni_fn! {
    /// Destroys a session handle and releases its Rust state.
    Java_com_vayunmathur_watch_platform_WatchTlsNative_nativeDestroy;
    (_class: JClass<'l>, handle: jlong) |env| {
        let _ = env;
        let mut store = lock_store();
        let _ = store.sessions.remove(&handle);
        Ok(())
    }
}
