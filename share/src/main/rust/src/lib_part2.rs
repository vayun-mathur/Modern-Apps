// File-transfer JNI entry points (part of `lib.rs` via `include!`).
//
// `ShareNative` file I/O: `nativeOpenFile` / `nativeWriteChunk` /
// `nativeCloseFile` / `nativeDrainReceived`. Split out of `lib.rs` to keep
// each file under the `rustFileLength` gate; shares `lib.rs` scope
// (`with_session`, `bytes_in`, `bytes_out`, `str_in`) textually.

// int nativeOpenFile(long handle, String fileName, long fileSize) -> 0 ok
jni_fn! { Java_com_vayunmathur_share_protocol_ShareNative_nativeOpenFile -> jint; (_cls: JClass<'l>, handle: jlong, jFileName: JString<'l>, fileSize: jlong) |env| {
    let name = str_in(env, &jFileName).unwrap_or_default();
    if name.is_empty() {
        return Ok(-1);
    }
    Ok(with_session(handle, -1, |s| s.open_file(&name, fileSize)))
} }

// int nativeWriteChunk(long handle, byte[] chunk) -> 0 ok
jni_fn! { Java_com_vayunmathur_share_protocol_ShareNative_nativeWriteChunk -> jint; (_cls: JClass<'l>, handle: jlong, jChunk: JByteArray<'l>) |env| {
    let bytes = match bytes_in(env, &jChunk) {
        Some(b) => b,
        None => return Ok(-1),
    };
    Ok(with_session(handle, -2, |s| s.write_chunk(&bytes)))
} }

/// int nativeCloseFile(long handle) -> 0 ok
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_share_protocol_ShareNative_nativeCloseFile<'l>(
    _env: EnvUnowned<'l>,
    _cls: JClass<'l>,
    handle: jlong,
) -> jint {
    with_session(handle, -1, Session::close_file)
}

// byte[] nativeDrainReceived(long handle) -> one received-chunk record, or null.
//
// Call after every `nativeFeedInbound` until it returns null. The record layout is
// fixed by `docs/specs/share-protocol-contract.md` §6; each call hands over one FILE `PayloadChunk`
// and drops it, so the session never accumulates a whole file.
jni_fn! { Java_com_vayunmathur_share_protocol_ShareNative_nativeDrainReceived -> jbyteArray; (_cls: JClass<'l>, handle: jlong) |env| {
    Ok(match with_session(handle, None, Session::drain_received) {
        Some(bytes) => bytes_out(env, &bytes),
        None => std::ptr::null_mut(),
    })
} }
