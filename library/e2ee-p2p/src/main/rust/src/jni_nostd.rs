//! `#![no_std]` raw `JNIEnv` vtable shim for Android `libe2ee_pqc.so`.
//!
//! Exports all 8 `Java_com_vayunmathur_e2ee_PqcNative_*` functions using stack-allocated
//! fixed buffers for keys/ciphertexts/signatures and zero-copy `GetByteArrayElements` +
//! `ReleaseByteArrayElements(JNI_ABORT)` (via an RAII `ByteArrayGuard`) for arbitrary-length
//! ML-DSA messages.
//!
//! Every `JNINativeInterface` vtable slot index below is verified at compile time on host
//! against `jni::sys::JNINativeInterface_` via `core::mem::offset_of!`.
//!
//! All raw `JNIEnv` vtable lookups and ABI calls live inside the audited `RawJniEnv` helper.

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

/// Validated non-null JNI `jbyteArray` handle passed by ART for the current native invocation.
#[derive(Copy, Clone)]
struct JniByteArray(JByteArray);

impl JniByteArray {
    /// Wrap a raw JNI `jbyteArray` argument, returning `None` if null.
    ///
    /// # Safety
    /// `arr` must be either null or a live `jbyteArray` handle passed by ART for this native call.
    unsafe fn from_raw(arr: JByteArray) -> Option<Self> {
        (!arr.is_null()).then_some(Self(arr))
    }
}

/// RAII guard for a JNI local reference that calls `DeleteLocalRef` on `Drop` unless transferred
/// back to ART via `into_raw`.
struct LocalRefGuard {
    env: RawJniEnv,
    obj: JObject,
}

impl LocalRefGuard {
    fn new(env: RawJniEnv, obj: JObject) -> Option<Self> {
        (!obj.is_null()).then_some(Self { env, obj })
    }

    fn into_raw(self) -> JObject {
        let obj = self.obj;
        core::mem::forget(self);
        obj
    }
}

impl Drop for LocalRefGuard {
    fn drop(&mut self) {
        self.env.delete_local_ref(self.obj);
    }
}

/// RAII guard over `GetByteArrayElements` that always calls `ReleaseByteArrayElements(JNI_ABORT)`
/// on `Drop` (read-only borrow; never copies back).
struct ByteArrayGuard {
    env: RawJniEnv,
    arr: JByteArray,
    elems: *mut jbyte,
    len: usize,
    release: ReleaseByteArrayElementsFn,
}

impl ByteArrayGuard {
    fn as_slice(&self) -> &[u8] {
        // SAFETY: `elems` is a live JNI byte buffer of `len` bytes until `Drop` releases it.
        unsafe { core::slice::from_raw_parts(self.elems.cast::<u8>(), self.len) }
    }
}

impl Drop for ByteArrayGuard {
    fn drop(&mut self) {
        // SAFETY: `elems` was acquired from `GetByteArrayElements` on `(self.env.0, self.arr)`
        // and is released exactly once here with `JNI_ABORT`.
        unsafe { (self.release)(self.env.0, self.arr, self.elems, JNI_ABORT) };
    }
}

/// Audited wrapper over ART's thread-local `JNIEnv*` pointer.
///
/// Invariant: `self.0` and `*self.0` (the `JNINativeInterface` vtable) are both non-null and live
/// for the duration of the enclosing native JNI call.
#[derive(Copy, Clone)]
struct RawJniEnv(*mut JniEnv);

impl RawJniEnv {
    /// Validate `env` and its `JNINativeInterface` vtable once at the JNI boundary.
    ///
    /// # Safety
    /// `env` must be either null or a live ART `JNIEnv*` for the current native invocation.
    unsafe fn from_raw(env: *mut JniEnv) -> Option<Self> {
        // SAFETY: Caller guarantees `env` is null or a live ART `JNIEnv*` for this native call.
        (!env.is_null() && unsafe { !(*env).is_null() }).then_some(Self(env))
    }

    /// Look up a compile-time-verified `JNINativeInterface` vtable slot as function pointer `F`.
    ///
    /// # Safety
    /// `slot` must be a JNI 1.1/1.2 index verified via `offset_of!` in `jni_bridge`, and `F` must
    /// match that slot's exact `extern "system"` signature.
    #[inline(always)]
    unsafe fn slot<F: Copy>(&self, slot: usize) -> Option<F> {
        const { assert!(core::mem::size_of::<F>() == core::mem::size_of::<*const c_void>()) };
        // SAFETY: `self.0` and `*self.0` are non-null (struct invariant); `slot` is verified.
        unsafe {
            let fp = *(*self.0).add(slot);
            (!fp.is_null()).then(|| core::mem::transmute_copy::<*const c_void, F>(&fp))
        }
    }

    /// Returns `true` if a JNI exception was pending, clearing it before returning.
    fn clear_pending_exception(&self) -> bool {
        // SAFETY: Slots 228 (`ExceptionCheck`) and 17 (`ExceptionClear`) are verified in `jni_bridge`.
        unsafe {
            let Some(check_fn) = self.slot::<ExceptionCheckFn>(SLOT_EXCEPTION_CHECK) else {
                return false;
            };
            if check_fn(self.0) == 0 {
                return false;
            }
            if let Some(clear_fn) = self.slot::<ExceptionClearFn>(SLOT_EXCEPTION_CLEAR) {
                clear_fn(self.0);
            }
            true
        }
    }

    fn delete_local_ref(&self, obj: JObject) {
        if obj.is_null() {
            return;
        }
        // SAFETY: Slot 23 (`DeleteLocalRef`) is verified in `jni_bridge`; `obj` is a live local ref.
        unsafe {
            if let Some(del_fn) = self.slot::<DeleteLocalRefFn>(SLOT_DELETE_LOCAL_REF) {
                del_fn(self.0, obj);
            }
        }
    }

    fn array_len(&self, arr: JniByteArray) -> Option<jsize> {
        // SAFETY: Slot 171 (`GetArrayLength`) is verified in `jni_bridge`; `arr` is non-null.
        let len = unsafe { self.slot::<GetArrayLengthFn>(SLOT_GET_ARRAY_LENGTH)?(self.0, arr.0) };
        (len >= 0).then_some(len)
    }

    fn read_byte_region(&self, arr: JniByteArray, start: jsize, buf: &mut [u8]) -> bool {
        if buf.is_empty() {
            return true;
        }
        let Ok(len) = jsize::try_from(buf.len()) else {
            return false;
        };
        // SAFETY: Slot 200 (`GetByteArrayRegion`) is verified in `jni_bridge`; caller bounds-checked
        // `[start..start + len)` and `buf` has `len` writable bytes.
        let called = unsafe {
            let Some(get_fn) = self.slot::<GetByteArrayRegionFn>(SLOT_GET_BYTE_ARRAY_REGION) else {
                return false;
            };
            get_fn(self.0, arr.0, start, len, buf.as_mut_ptr().cast::<jbyte>());
            true
        };
        called && !self.clear_pending_exception()
    }

    /// Read an exact `N`-byte Java `byte[]` into a stack array. Returns `None` on length mismatch.
    fn read_exact_bytes<const N: usize>(&self, arr: JniByteArray) -> Option<[u8; N]> {
        let len = self.array_len(arr)?;
        if (len as usize) != N {
            return None;
        }
        let mut buf = [0u8; N];
        self.read_byte_region(arr, 0, &mut buf).then_some(buf)
    }

    /// Read the trailing `N` bytes of a Java `byte[]` (length `>= N`) into a stack array.
    fn read_trailing_bytes<const N: usize>(&self, arr: JniByteArray) -> Option<[u8; N]> {
        let len = self.array_len(arr)? as usize;
        let start = jsize::try_from(len.checked_sub(N)?).ok()?;
        let mut buf = [0u8; N];
        self.read_byte_region(arr, start, &mut buf).then_some(buf)
    }

    /// Borrow an arbitrary-length Java `byte[]` as `&[u8]` without allocating in Rust, releasing
    /// via `ByteArrayGuard::drop` (`ReleaseByteArrayElements(JNI_ABORT)`).
    fn with_byte_slice<R>(&self, arr: JniByteArray, f: impl FnOnce(&[u8]) -> R) -> Option<R> {
        let len = self.array_len(arr)?;
        if len == 0 {
            return Some(f(&[]));
        }
        // SAFETY: Slots 184/192 (`GetByteArrayElements`/`ReleaseByteArrayElements`) are verified
        // in `jni_bridge`; non-null `elems` is owned by `ByteArrayGuard` until drop.
        let (elems, release) = unsafe {
            let get_fn = self.slot::<GetByteArrayElementsFn>(SLOT_GET_BYTE_ARRAY_ELEMENTS)?;
            let rel_fn =
                self.slot::<ReleaseByteArrayElementsFn>(SLOT_RELEASE_BYTE_ARRAY_ELEMENTS)?;
            (get_fn(self.0, arr.0, null_mut()), rel_fn)
        };
        if elems.is_null() {
            let _ = self.clear_pending_exception();
            return None;
        }
        let guard = ByteArrayGuard { env: *self, arr: arr.0, elems, len: len as usize, release };
        Some(f(guard.as_slice()))
    }

    fn new_byte_array_ref(&self, data: &[u8]) -> Option<LocalRefGuard> {
        let len = jsize::try_from(data.len()).ok()?;
        // SAFETY: Slot 176 (`NewByteArray`) is verified in `jni_bridge`.
        let raw = unsafe { self.slot::<NewByteArrayFn>(SLOT_NEW_BYTE_ARRAY)?(self.0, len) };
        let Some(arr) = LocalRefGuard::new(*self, raw) else {
            let _ = self.clear_pending_exception();
            return None;
        };
        if !data.is_empty() {
            // SAFETY: Slot 208 (`SetByteArrayRegion`) is verified in `jni_bridge`; `data` has `len` bytes.
            unsafe {
                let set_fn = self.slot::<SetByteArrayRegionFn>(SLOT_SET_BYTE_ARRAY_REGION)?;
                set_fn(self.0, arr.obj, 0, len, data.as_ptr().cast::<jbyte>());
            }
            if self.clear_pending_exception() {
                return None;
            }
        }
        Some(arr)
    }

    /// Allocate a Java `byte[]` copied from `data`, returning `None` on error (clearing exceptions).
    fn new_byte_array(&self, data: &[u8]) -> Option<JByteArray> {
        self.new_byte_array_ref(data).map(LocalRefGuard::into_raw)
    }

    fn set_object_array_element(
        &self,
        set_fn: SetObjectArrayElementFn,
        arr: &LocalRefGuard,
        index: jsize,
        elem: LocalRefGuard,
    ) -> bool {
        // SAFETY: `set_fn` is slot 174 (`SetObjectArrayElement`); `arr` and `elem` are live local refs.
        unsafe { set_fn(self.0, arr.obj, index, elem.obj) };
        drop(elem);
        !self.clear_pending_exception()
    }

    /// Allocate a 2-element Java `byte[][]` holding `[a, b]`, returning `None` on error.
    fn new_byte_array_pair(&self, a: &[u8], b: &[u8]) -> Option<JObjectArray> {
        // SAFETY: Slots 6 (`FindClass`), 172 (`NewObjectArray`), and 174 (`SetObjectArrayElement`)
        // are verified in `jni_bridge`; `c"[B"` is a valid NUL-terminated JNI descriptor.
        let (arr_raw, set_fn) = unsafe {
            let find_fn = self.slot::<FindClassFn>(SLOT_FIND_CLASS)?;
            let new_obj_fn = self.slot::<NewObjectArrayFn>(SLOT_NEW_OBJECT_ARRAY)?;
            let set_fn = self.slot::<SetObjectArrayElementFn>(SLOT_SET_OBJECT_ARRAY_ELEMENT)?;
            let Some(byte_arr_cls) = LocalRefGuard::new(*self, find_fn(self.0, c"[B".as_ptr()))
            else {
                let _ = self.clear_pending_exception();
                return None;
            };
            let raw = new_obj_fn(self.0, 2, byte_arr_cls.obj, null_mut());
            (raw, set_fn)
        };
        let Some(arr) = LocalRefGuard::new(*self, arr_raw) else {
            let _ = self.clear_pending_exception();
            return None;
        };
        let ja = self.new_byte_array_ref(a)?;
        let jb = self.new_byte_array_ref(b)?;
        if !self.set_object_array_element(set_fn, &arr, 0, ja) {
            return None;
        }
        if !self.set_object_array_element(set_fn, &arr, 1, jb) {
            return None;
        }
        Some(arr.into_raw())
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemKeygen(
    env: *mut JniEnv,
    _c: JClass,
) -> JObjectArray {
    (|| {
        // SAFETY: ART passes a live `JNIEnv*` for the duration of this native call.
        let jni = unsafe { RawJniEnv::from_raw(env)? };
        let (pub_der, priv_der) = mlkem_keygen_raw()?;
        jni.new_byte_array_pair(&pub_der, &priv_der)
    })()
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemLinkKeygen(
    env: *mut JniEnv,
    _c: JClass,
) -> JObjectArray {
    (|| {
        // SAFETY: ART passes a live `JNIEnv*` for the duration of this native call.
        let jni = unsafe { RawJniEnv::from_raw(env)? };
        let seed = mlkem_link_seed_new_raw()?;
        let pub_der = mlkem_link_pub_from_seed_raw(&seed);
        jni.new_byte_array_pair(&seed, &pub_der)
    })()
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemLinkPubFromSeed(
    env: *mut JniEnv,
    _c: JClass,
    seed: JByteArray,
) -> JByteArray {
    (|| {
        // SAFETY: ART passes a live `JNIEnv*` and valid (or null) `jbyteArray` handle.
        let (jni, seed_arr) = unsafe { (RawJniEnv::from_raw(env)?, JniByteArray::from_raw(seed)?) };
        let seed_bytes = jni.read_exact_bytes::<LINK_SEED>(seed_arr)?;
        let pub_der = mlkem_link_pub_from_seed_raw(&seed_bytes);
        jni.new_byte_array(&pub_der)
    })()
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaKeygen(
    env: *mut JniEnv,
    _c: JClass,
) -> JObjectArray {
    (|| {
        // SAFETY: ART passes a live `JNIEnv*` for the duration of this native call.
        let jni = unsafe { RawJniEnv::from_raw(env)? };
        let (pub_der, priv_der) = mldsa_keygen_raw()?;
        jni.new_byte_array_pair(&pub_der, &priv_der)
    })()
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemEncaps(
    env: *mut JniEnv,
    _c: JClass,
    pub_der: JByteArray,
) -> JObjectArray {
    (|| {
        // SAFETY: ART passes a live `JNIEnv*` and valid (or null) `jbyteArray` handle.
        let (jni, pub_arr) =
            unsafe { (RawJniEnv::from_raw(env)?, JniByteArray::from_raw(pub_der)?) };
        let ek_raw = jni.read_trailing_bytes::<KEM_EK>(pub_arr)?;
        let (ct, key) = mlkem_encaps_from_ek(ek_raw)?;
        jni.new_byte_array_pair(&ct, &key)
    })()
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemDecaps(
    env: *mut JniEnv,
    _c: JClass,
    priv_der: JByteArray,
    ct: JByteArray,
) -> JByteArray {
    (|| {
        // SAFETY: ART passes a live `JNIEnv*` and valid (or null) `jbyteArray` handles.
        let (jni, priv_arr, ct_arr) = unsafe {
            (
                RawJniEnv::from_raw(env)?,
                JniByteArray::from_raw(priv_der)?,
                JniByteArray::from_raw(ct)?,
            )
        };
        let dk_raw = jni.read_trailing_bytes::<KEM_DK>(priv_arr)?;
        let ct_raw = jni.read_exact_bytes::<KEM_CT>(ct_arr)?;
        let key = mlkem_decaps_from_parts(dk_raw, ct_raw)?;
        jni.new_byte_array(&key)
    })()
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaSign(
    env: *mut JniEnv,
    _c: JClass,
    priv_der: JByteArray,
    msg: JByteArray,
) -> JByteArray {
    (|| {
        // SAFETY: ART passes a live `JNIEnv*` and valid (or null) `jbyteArray` handles.
        let (jni, priv_arr, msg_arr) = unsafe {
            (
                RawJniEnv::from_raw(env)?,
                JniByteArray::from_raw(priv_der)?,
                JniByteArray::from_raw(msg)?,
            )
        };
        let sk_raw = jni.read_trailing_bytes::<DSA_SK>(priv_arr)?;
        let sig = jni.with_byte_slice(msg_arr, |m| mldsa_sign_from_sk(sk_raw, m))??;
        jni.new_byte_array(&sig)
    })()
    .unwrap_or(null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaVerify(
    env: *mut JniEnv,
    _c: JClass,
    pub_der: JByteArray,
    msg: JByteArray,
    sig: JByteArray,
) -> jboolean {
    let ok = (|| {
        // SAFETY: ART passes a live `JNIEnv*` and valid (or null) `jbyteArray` handles.
        let (jni, pub_arr, msg_arr, sig_arr) = unsafe {
            (
                RawJniEnv::from_raw(env)?,
                JniByteArray::from_raw(pub_der)?,
                JniByteArray::from_raw(msg)?,
                JniByteArray::from_raw(sig)?,
            )
        };
        let pk_raw = jni.read_trailing_bytes::<DSA_PK>(pub_arr)?;
        let sig_raw = jni.read_exact_bytes::<DSA_SIG>(sig_arr)?;
        jni.with_byte_slice(msg_arr, |m| {
            mldsa_verify_from_parts(pk_raw, m, sig_raw).unwrap_or(false)
        })
    })()
    .unwrap_or(false);
    jboolean::from(ok)
}
