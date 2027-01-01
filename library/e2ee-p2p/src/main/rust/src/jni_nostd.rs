//! `#![no_std]` raw `JNIEnv` vtable shim for Android `libe2ee_pqc.so`.
//!
//! Exports all 8 `Java_com_vayunmathur_e2ee_PqcNative_*` functions using stack-allocated
//! fixed buffers for keys/ciphertexts/signatures and zero-copy `GetByteArrayElements` +
//! `ReleaseByteArrayElements(JNI_ABORT)` for arbitrary-length ML-DSA messages.
//!
//! Every `JNINativeInterface` vtable slot index below is verified at compile time on host
//! against `jni::sys::JNINativeInterface_` via `core::mem::offset_of!`.

use crate::jni_bridge::{
    SLOT_DELETE_LOCAL_REF, SLOT_EXCEPTION_CHECK, SLOT_EXCEPTION_CLEAR, SLOT_FIND_CLASS,
    SLOT_GET_ARRAY_LENGTH, SLOT_GET_BYTE_ARRAY_ELEMENTS, SLOT_GET_BYTE_ARRAY_REGION,
    SLOT_NEW_BYTE_ARRAY, SLOT_NEW_OBJECT_ARRAY, SLOT_RELEASE_BYTE_ARRAY_ELEMENTS,
    SLOT_SET_BYTE_ARRAY_REGION, SLOT_SET_OBJECT_ARRAY_ELEMENT,
};
use crate::{
    mldsa_keygen_raw, mldsa_sign_from_sk, mldsa_verify_from_parts, mlkem_decaps_from_parts,
    mlkem_encaps_from_ek, mlkem_keygen_raw, mlkem_link_pub_from_seed_raw, mlkem_link_seed_new_raw,
    DSA_PK, DSA_SIG, DSA_SK, KEM_CT, KEM_DK, KEM_EK, LINK_SEED,
};
use core::ffi::{c_char, c_void};
use core::ptr::null_mut;

/// JNI `Release*ArrayElements` mode: free copy buffer without copying back (read-only access).
const JNI_ABORT: jint = 2;

/// Opaque JNI object handle (`jobject` / `jclass` / `jarray` / `jbyteArray` / `jobjectArray`).
#[repr(C)]
pub struct JObjectOpaque {
    _private: [u8; 0],
}

/// Raw JNI `jobject` reference pointer.
pub type JObject = *mut JObjectOpaque;
/// Raw JNI `jclass` reference pointer.
pub type JClass = *mut JObjectOpaque;
/// Raw JNI `jbyteArray` reference pointer.
pub type JByteArray = *mut JObjectOpaque;
/// Raw JNI `jobjectArray` reference pointer.
pub type JObjectArray = *mut JObjectOpaque;
/// Raw JNI `JNIEnv` table pointer (`const struct JNINativeInterface*` in `<jni.h>`).
pub type JniEnv = *const *const c_void;

/// Raw JNI `jboolean` (`0` = `JNI_FALSE`, `1` = `JNI_TRUE`).
#[allow(non_camel_case_types)]
pub type jboolean = u8;
/// Raw JNI `jbyte` (8-bit signed integer).
#[allow(non_camel_case_types)]
pub type jbyte = i8;
/// Raw JNI `jint` (32-bit signed integer).
#[allow(non_camel_case_types)]
pub type jint = i32;
/// Raw JNI `jsize` (32-bit signed integer).
#[allow(non_camel_case_types)]
pub type jsize = jint;

type FindClassFn = unsafe extern "system" fn(*mut JniEnv, *const c_char) -> JClass;
type ExceptionClearFn = unsafe extern "system" fn(*mut JniEnv);
type DeleteLocalRefFn = unsafe extern "system" fn(*mut JniEnv, JObject);
type GetArrayLengthFn = unsafe extern "system" fn(*mut JniEnv, JObject) -> jsize;
type NewObjectArrayFn =
    unsafe extern "system" fn(*mut JniEnv, jsize, JClass, JObject) -> JObjectArray;
type SetObjectArrayElementFn = unsafe extern "system" fn(*mut JniEnv, JObjectArray, jsize, JObject);
type NewByteArrayFn = unsafe extern "system" fn(*mut JniEnv, jsize) -> JByteArray;
type GetByteArrayElementsFn =
    unsafe extern "system" fn(*mut JniEnv, JByteArray, *mut jboolean) -> *mut jbyte;
type ReleaseByteArrayElementsFn =
    unsafe extern "system" fn(*mut JniEnv, JByteArray, *mut jbyte, jint);
type GetByteArrayRegionFn =
    unsafe extern "system" fn(*mut JniEnv, JByteArray, jsize, jsize, *mut jbyte);
type SetByteArrayRegionFn =
    unsafe extern "system" fn(*mut JniEnv, JByteArray, jsize, jsize, *const jbyte);
type ExceptionCheckFn = unsafe extern "system" fn(*mut JniEnv) -> jboolean;

unsafe fn vtable_slot(env: *mut JniEnv, slot: usize) -> Option<*const c_void> {
    if env.is_null() {
        return None;
    }
    // SAFETY: Caller passes ART's live `JNIEnv*` pointer for this native invocation.
    let vtable = unsafe { *env };
    if vtable.is_null() {
        return None;
    }
    // SAFETY: `slot` is a JNI 1.1/1.2 index verified at compile time via `offset_of!`.
    let fp = unsafe { *vtable.add(slot) };
    (!fp.is_null()).then_some(fp)
}

/// Returns `true` if a JNI exception was pending, clearing it before returning.
unsafe fn clear_pending_exception(env: *mut JniEnv) -> bool {
    let Some(check_fp) = (unsafe { vtable_slot(env, SLOT_EXCEPTION_CHECK) }) else {
        return false;
    };
    // SAFETY: Slot 228 is `ExceptionCheck`.
    let check_fn: ExceptionCheckFn = unsafe { core::mem::transmute(check_fp) };
    if unsafe { check_fn(env) } == 0 {
        return false;
    }
    if let Some(clear_fp) = unsafe { vtable_slot(env, SLOT_EXCEPTION_CLEAR) } {
        // SAFETY: Slot 17 is `ExceptionClear`.
        let clear_fn: ExceptionClearFn = unsafe { core::mem::transmute(clear_fp) };
        unsafe { clear_fn(env) };
    }
    true
}

unsafe fn delete_local_ref(env: *mut JniEnv, obj: JObject) {
    if obj.is_null() {
        return;
    }
    if let Some(fp) = unsafe { vtable_slot(env, SLOT_DELETE_LOCAL_REF) } {
        // SAFETY: Slot 23 is `DeleteLocalRef`.
        let del_fn: DeleteLocalRefFn = unsafe { core::mem::transmute(fp) };
        unsafe { del_fn(env, obj) };
    }
}

unsafe fn get_array_length(env: *mut JniEnv, arr: JByteArray) -> Option<jsize> {
    if arr.is_null() {
        return None;
    }
    let fp = unsafe { vtable_slot(env, SLOT_GET_ARRAY_LENGTH) }?;
    // SAFETY: Slot 171 is `GetArrayLength`.
    let len_fn: GetArrayLengthFn = unsafe { core::mem::transmute(fp) };
    let len = unsafe { len_fn(env, arr) };
    (len >= 0).then_some(len)
}

unsafe fn read_byte_region(
    env: *mut JniEnv,
    arr: JByteArray,
    start: jsize,
    buf: &mut [u8],
) -> bool {
    if buf.is_empty() {
        return true;
    }
    let Ok(len) = jsize::try_from(buf.len()) else {
        return false;
    };
    let Some(fp) = (unsafe { vtable_slot(env, SLOT_GET_BYTE_ARRAY_REGION) }) else {
        return false;
    };
    // SAFETY: Slot 200 is `GetByteArrayRegion`; caller verified `[start..start+len)` is in bounds.
    let get_fn: GetByteArrayRegionFn = unsafe { core::mem::transmute(fp) };
    unsafe { get_fn(env, arr, start, len, buf.as_mut_ptr().cast::<jbyte>()) };
    !unsafe { clear_pending_exception(env) }
}

/// Read an exact `N`-byte Java `byte[]` into a stack array. Returns `None` on null or length mismatch.
unsafe fn read_exact_bytes<const N: usize>(env: *mut JniEnv, arr: JByteArray) -> Option<[u8; N]> {
    let len = unsafe { get_array_length(env, arr) }?;
    if (len as usize) != N {
        return None;
    }
    let mut buf = [0u8; N];
    unsafe { read_byte_region(env, arr, 0, &mut buf) }.then_some(buf)
}

/// Read the trailing `N` bytes of a Java `byte[]` (length `>= N`) into a stack array.
unsafe fn read_trailing_bytes<const N: usize>(
    env: *mut JniEnv,
    arr: JByteArray,
) -> Option<[u8; N]> {
    let len = unsafe { get_array_length(env, arr) }?;
    let len_usize = len as usize;
    if len_usize < N {
        return None;
    }
    let start = jsize::try_from(len_usize - N).ok()?;
    let mut buf = [0u8; N];
    unsafe { read_byte_region(env, arr, start, &mut buf) }.then_some(buf)
}

/// Borrow an arbitrary-length Java `byte[]` as `&[u8]` without allocating in Rust, releasing
/// immediately with `JNI_ABORT` after `f` returns.
unsafe fn with_byte_array_slice<R>(
    env: *mut JniEnv,
    arr: JByteArray,
    f: impl FnOnce(&[u8]) -> R,
) -> Option<R> {
    let len = unsafe { get_array_length(env, arr) }?;
    if len == 0 {
        return Some(f(&[]));
    }
    let get_fp = unsafe { vtable_slot(env, SLOT_GET_BYTE_ARRAY_ELEMENTS) }?;
    let rel_fp = unsafe { vtable_slot(env, SLOT_RELEASE_BYTE_ARRAY_ELEMENTS) }?;
    // SAFETY: Slots 184/192 are `GetByteArrayElements`/`ReleaseByteArrayElements`.
    let get_fn: GetByteArrayElementsFn = unsafe { core::mem::transmute(get_fp) };
    let rel_fn: ReleaseByteArrayElementsFn = unsafe { core::mem::transmute(rel_fp) };

    let elems = unsafe { get_fn(env, arr, null_mut()) };
    if elems.is_null() {
        let _ = unsafe { clear_pending_exception(env) };
        return None;
    }
    // SAFETY: `elems` is non-null and valid for `len as usize` bytes until `ReleaseByteArrayElements`.
    let slice = unsafe { core::slice::from_raw_parts(elems.cast::<u8>(), len as usize) };
    let res = f(slice);
    unsafe { rel_fn(env, arr, elems, JNI_ABORT) };
    Some(res)
}

unsafe fn bytes_out(env: *mut JniEnv, data: &[u8]) -> JByteArray {
    let Ok(len) = jsize::try_from(data.len()) else {
        return null_mut();
    };
    let Some(new_fp) = (unsafe { vtable_slot(env, SLOT_NEW_BYTE_ARRAY) }) else {
        return null_mut();
    };
    // SAFETY: Slot 176 is `NewByteArray`.
    let new_fn: NewByteArrayFn = unsafe { core::mem::transmute(new_fp) };
    let arr = unsafe { new_fn(env, len) };
    if arr.is_null() {
        let _ = unsafe { clear_pending_exception(env) };
        return null_mut();
    }
    if !data.is_empty() {
        let Some(set_fp) = (unsafe { vtable_slot(env, SLOT_SET_BYTE_ARRAY_REGION) }) else {
            unsafe { delete_local_ref(env, arr) };
            return null_mut();
        };
        // SAFETY: Slot 208 is `SetByteArrayRegion`.
        let set_fn: SetByteArrayRegionFn = unsafe { core::mem::transmute(set_fp) };
        unsafe { set_fn(env, arr, 0, len, data.as_ptr().cast::<jbyte>()) };
        if unsafe { clear_pending_exception(env) } {
            unsafe { delete_local_ref(env, arr) };
            return null_mut();
        }
    }
    arr
}

unsafe fn pair_out(env: *mut JniEnv, a: &[u8], b: &[u8]) -> JObjectArray {
    let Some(find_fp) = (unsafe { vtable_slot(env, SLOT_FIND_CLASS) }) else {
        return null_mut();
    };
    let Some(new_obj_fp) = (unsafe { vtable_slot(env, SLOT_NEW_OBJECT_ARRAY) }) else {
        return null_mut();
    };
    let Some(set_elem_fp) = (unsafe { vtable_slot(env, SLOT_SET_OBJECT_ARRAY_ELEMENT) }) else {
        return null_mut();
    };
    // SAFETY: Slots 6, 172, 174 are `FindClass`, `NewObjectArray`, `SetObjectArrayElement`.
    let find_fn: FindClassFn = unsafe { core::mem::transmute(find_fp) };
    let new_obj_fn: NewObjectArrayFn = unsafe { core::mem::transmute(new_obj_fp) };
    let set_elem_fn: SetObjectArrayElementFn = unsafe { core::mem::transmute(set_elem_fp) };

    let byte_arr_cls = unsafe { find_fn(env, c"[B".as_ptr()) };
    if byte_arr_cls.is_null() {
        let _ = unsafe { clear_pending_exception(env) };
        return null_mut();
    }
    let arr = unsafe { new_obj_fn(env, 2, byte_arr_cls, null_mut()) };
    unsafe { delete_local_ref(env, byte_arr_cls) };
    if arr.is_null() {
        let _ = unsafe { clear_pending_exception(env) };
        return null_mut();
    }

    let ja = unsafe { bytes_out(env, a) };
    if ja.is_null() {
        unsafe { delete_local_ref(env, arr) };
        return null_mut();
    }
    let jb = unsafe { bytes_out(env, b) };
    if jb.is_null() {
        unsafe {
            delete_local_ref(env, ja);
            delete_local_ref(env, arr);
        }
        return null_mut();
    }

    unsafe { set_elem_fn(env, arr, 0, ja) };
    unsafe { delete_local_ref(env, ja) };
    if unsafe { clear_pending_exception(env) } {
        unsafe {
            delete_local_ref(env, jb);
            delete_local_ref(env, arr);
        }
        return null_mut();
    }
    unsafe { set_elem_fn(env, arr, 1, jb) };
    unsafe { delete_local_ref(env, jb) };
    if unsafe { clear_pending_exception(env) } {
        unsafe { delete_local_ref(env, arr) };
        return null_mut();
    }
    arr
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemKeygen(
    env: *mut JniEnv,
    _c: JClass,
) -> JObjectArray {
    let Some((pub_der, priv_der)) = mlkem_keygen_raw() else {
        return null_mut();
    };
    unsafe { pair_out(env, &pub_der, &priv_der) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemLinkKeygen(
    env: *mut JniEnv,
    _c: JClass,
) -> JObjectArray {
    let Some(seed) = mlkem_link_seed_new_raw() else {
        return null_mut();
    };
    let pub_der = mlkem_link_pub_from_seed_raw(&seed);
    unsafe { pair_out(env, &seed, &pub_der) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemLinkPubFromSeed(
    env: *mut JniEnv,
    _c: JClass,
    seed: JByteArray,
) -> JByteArray {
    let Some(seed_arr) = (unsafe { read_exact_bytes::<LINK_SEED>(env, seed) }) else {
        return null_mut();
    };
    let pub_der = mlkem_link_pub_from_seed_raw(&seed_arr);
    unsafe { bytes_out(env, &pub_der) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaKeygen(
    env: *mut JniEnv,
    _c: JClass,
) -> JObjectArray {
    let Some((pub_der, priv_der)) = mldsa_keygen_raw() else {
        return null_mut();
    };
    unsafe { pair_out(env, &pub_der, &priv_der) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemEncaps(
    env: *mut JniEnv,
    _c: JClass,
    pub_der: JByteArray,
) -> JObjectArray {
    let Some(ek_raw) = (unsafe { read_trailing_bytes::<KEM_EK>(env, pub_der) }) else {
        return null_mut();
    };
    let Some((ct, key)) = mlkem_encaps_from_ek(ek_raw) else {
        return null_mut();
    };
    unsafe { pair_out(env, &ct, &key) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemDecaps(
    env: *mut JniEnv,
    _c: JClass,
    priv_der: JByteArray,
    ct: JByteArray,
) -> JByteArray {
    let Some(dk_raw) = (unsafe { read_trailing_bytes::<KEM_DK>(env, priv_der) }) else {
        return null_mut();
    };
    let Some(ct_raw) = (unsafe { read_exact_bytes::<KEM_CT>(env, ct) }) else {
        return null_mut();
    };
    let Some(key) = mlkem_decaps_from_parts(dk_raw, ct_raw) else {
        return null_mut();
    };
    unsafe { bytes_out(env, &key) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaSign(
    env: *mut JniEnv,
    _c: JClass,
    priv_der: JByteArray,
    msg: JByteArray,
) -> JByteArray {
    let Some(sk_raw) = (unsafe { read_trailing_bytes::<DSA_SK>(env, priv_der) }) else {
        return null_mut();
    };
    let sig_opt = unsafe { with_byte_array_slice(env, msg, |m| mldsa_sign_from_sk(sk_raw, m)) };
    let Some(Some(sig)) = sig_opt else {
        return null_mut();
    };
    unsafe { bytes_out(env, &sig) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaVerify(
    env: *mut JniEnv,
    _c: JClass,
    pub_der: JByteArray,
    msg: JByteArray,
    sig: JByteArray,
) -> jboolean {
    let Some(pk_raw) = (unsafe { read_trailing_bytes::<DSA_PK>(env, pub_der) }) else {
        return 0;
    };
    let Some(sig_raw) = (unsafe { read_exact_bytes::<DSA_SIG>(env, sig) }) else {
        return 0;
    };
    let ok = unsafe {
        with_byte_array_slice(env, msg, |m| {
            mldsa_verify_from_parts(pk_raw, m, sig_raw).unwrap_or(false)
        })
    }
    .unwrap_or(false);
    jboolean::from(ok)
}
