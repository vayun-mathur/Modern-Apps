pub(crate) fn lookup_jni<'l>(
    env: &mut Env<'l>,
    handle: jlong,
    key_hi: jlong,
    key_lo: jlong,
) -> JDoubleArray<'l> {
    let Some(reader) = HANDLES.get(handle) else {
        return JDoubleArray::null();
    };
    let key = ((key_hi as u64 as u128) << 64) | (key_lo as u64 as u128);
    match reader.lookup(key) {
        Some((lat, lon, acc, alt)) => {
            let Ok(arr) = env.new_double_array(4) else {
                return JDoubleArray::null();
            };
            if arr.set_region(env, 0, &[lat, lon, acc, alt]).is_err() {
                return JDoubleArray::null();
            }
            arr
        }
        None => JDoubleArray::null(),
    }
}

pub(crate) fn close_jni(handle: jlong) {
    HANDLES.remove(handle);
}

/// `lookup(handle, keyHi, keyLo) -> double[4]` (`[lat, lon, accuracyMeters, altitudeMeters]`),
/// or null for an unknown key. The key is 128 bits split across two longs: a 48-bit WiFi MAC
/// leaves `keyHi` zero, an 84-bit cell key does not. A negative accuracy means the store had
/// none; a NaN altitude means the same (all kind-1 stores, and cell records generally).
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_networklocation_WpsStoreNative_lookup<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    key_hi: jlong,
    key_lo: jlong,
) -> JDoubleArray<'l> {
    env.with_env(|env| Ok::<_, jni::errors::Error>(lookup_jni(env, handle, key_hi, key_lo)))
        .resolve::<jni::errors::LogErrorAndDefault>()
}

/// `close(handle)` — frees the reader, its mapping and its dup'd fd. Safe to call with 0.
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_networklocation_WpsStoreNative_close<'l>(
    _env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
) {
    close_jni(handle);
}
