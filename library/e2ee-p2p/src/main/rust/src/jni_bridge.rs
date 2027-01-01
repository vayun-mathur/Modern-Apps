//! JNI surface for `com.vayunmathur.e2ee.PqcNative`. All keys cross as DER bytes.
//!
//! Host/test builds use the `jni` crate (`std_jni`) and verify every raw JNI vtable slot
//! index at compile time via `core::mem::offset_of!(JNINativeInterface_, ...)`. Android
//! release builds use the `#![no_std]` raw `JNIEnv` vtable shim in `crate::jni_nostd`.

/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `FindClass`.
pub(crate) const SLOT_FIND_CLASS: usize = 6;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `ExceptionClear`.
pub(crate) const SLOT_EXCEPTION_CLEAR: usize = 17;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `DeleteLocalRef`.
pub(crate) const SLOT_DELETE_LOCAL_REF: usize = 23;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `GetArrayLength`.
pub(crate) const SLOT_GET_ARRAY_LENGTH: usize = 171;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `NewObjectArray`.
pub(crate) const SLOT_NEW_OBJECT_ARRAY: usize = 172;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `SetObjectArrayElement`.
pub(crate) const SLOT_SET_OBJECT_ARRAY_ELEMENT: usize = 174;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `NewByteArray`.
pub(crate) const SLOT_NEW_BYTE_ARRAY: usize = 176;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `GetByteArrayElements`.
pub(crate) const SLOT_GET_BYTE_ARRAY_ELEMENTS: usize = 184;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `ReleaseByteArrayElements`.
pub(crate) const SLOT_RELEASE_BYTE_ARRAY_ELEMENTS: usize = 192;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `GetByteArrayRegion`.
pub(crate) const SLOT_GET_BYTE_ARRAY_REGION: usize = 200;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `SetByteArrayRegion`.
pub(crate) const SLOT_SET_BYTE_ARRAY_REGION: usize = 208;
/// Standard JNI 1.2 `JNINativeInterface` vtable slot for `ExceptionCheck`.
pub(crate) const SLOT_EXCEPTION_CHECK: usize = 228;

#[cfg(not(all(target_os = "android", not(test))))]
mod std_jni {
    use super::{
        SLOT_DELETE_LOCAL_REF, SLOT_EXCEPTION_CHECK, SLOT_EXCEPTION_CLEAR, SLOT_FIND_CLASS,
        SLOT_GET_ARRAY_LENGTH, SLOT_GET_BYTE_ARRAY_ELEMENTS, SLOT_GET_BYTE_ARRAY_REGION,
        SLOT_NEW_BYTE_ARRAY, SLOT_NEW_OBJECT_ARRAY, SLOT_RELEASE_BYTE_ARRAY_ELEMENTS,
        SLOT_SET_BYTE_ARRAY_REGION, SLOT_SET_OBJECT_ARRAY_ELEMENT,
    };
    use crate::*;
    use jni::errors::ErrorPolicy;
    use jni::objects::{JByteArray, JClass};
    use jni::sys::{jboolean, jbyteArray, jobjectArray, JNINativeInterface_};
    use jni::{Env, EnvUnowned};
    use std::ptr::null_mut;

    // Compile-time proof that every raw `no_std` Android vtable index matches `jni-sys` / `<jni.h>`.
    const _: () = {
        let ptr_size = core::mem::size_of::<usize>();
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.FindClass)
                == SLOT_FIND_CLASS * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.ExceptionClear)
                == SLOT_EXCEPTION_CLEAR * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.DeleteLocalRef)
                == SLOT_DELETE_LOCAL_REF * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.GetArrayLength)
                == SLOT_GET_ARRAY_LENGTH * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.NewObjectArray)
                == SLOT_NEW_OBJECT_ARRAY * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.SetObjectArrayElement)
                == SLOT_SET_OBJECT_ARRAY_ELEMENT * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.NewByteArray)
                == SLOT_NEW_BYTE_ARRAY * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.GetByteArrayElements)
                == SLOT_GET_BYTE_ARRAY_ELEMENTS * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.ReleaseByteArrayElements)
                == SLOT_RELEASE_BYTE_ARRAY_ELEMENTS * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.GetByteArrayRegion)
                == SLOT_GET_BYTE_ARRAY_REGION * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.SetByteArrayRegion)
                == SLOT_SET_BYTE_ARRAY_REGION * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_2.ExceptionCheck)
                == SLOT_EXCEPTION_CHECK * ptr_size
        );
    };

    /// Silent JNI error policy returning `T::default()` without formatting `jni::errors::Error`
    /// via `log::error!`.
    struct SilentDefault;

    impl<T: Default, E> ErrorPolicy<T, E> for SilentDefault {
        type Captures<'unowned_env_local: 'native_method, 'native_method> = ();

        fn on_error<'unowned_env_local: 'native_method, 'native_method>(
            _env: &mut Env<'unowned_env_local>,
            _cap: &mut Self::Captures<'unowned_env_local, 'native_method>,
            _err: E,
        ) -> jni::errors::Result<T> {
            Ok(T::default())
        }

        fn on_panic<'unowned_env_local: 'native_method, 'native_method>(
            _env: &mut Env<'unowned_env_local>,
            _cap: &mut Self::Captures<'unowned_env_local, 'native_method>,
            _payload: Box<dyn std::any::Any + Send + 'static>,
        ) -> jni::errors::Result<T> {
            Ok(T::default())
        }

        fn on_internal_jni_error<'unowned_env_local: 'native_method, 'native_method>(
            _cap: &mut Self::Captures<'unowned_env_local, 'native_method>,
            _err: jni::errors::Error,
        ) -> T {
            T::default()
        }

        fn on_internal_panic<'unowned_env_local: 'native_method, 'native_method>(
            _cap: &mut Self::Captures<'unowned_env_local, 'native_method>,
            _payload: Box<dyn std::any::Any + Send + 'static>,
        ) -> T {
            T::default()
        }
    }

    fn bytes_in(env: &Env, arr: &JByteArray) -> Option<Vec<u8>> {
        env.convert_byte_array(arr).ok()
    }
    fn bytes_in2(env: &Env, a: &JByteArray, b: &JByteArray) -> Option<(Vec<u8>, Vec<u8>)> {
        Some((bytes_in(env, a)?, bytes_in(env, b)?))
    }
    fn bytes_in3(
        env: &Env,
        a: &JByteArray,
        b: &JByteArray,
        c: &JByteArray,
    ) -> Option<(Vec<u8>, Vec<u8>, Vec<u8>)> {
        Some((bytes_in(env, a)?, bytes_in(env, b)?, bytes_in(env, c)?))
    }
    fn bytes_out(env: &mut Env, data: &[u8]) -> jbyteArray {
        env.byte_array_from_slice(data).map(|a| a.into_raw()).unwrap_or(null_mut())
    }
    fn pair_out(env: &mut Env, a: &[u8], b: &[u8]) -> jobjectArray {
        let arr = match env.new_object_type_array::<JByteArray>(2, JByteArray::null()) {
            Ok(v) => v,
            Err(_) => return null_mut(),
        };
        let ja = match env.byte_array_from_slice(a) {
            Ok(v) => v,
            Err(_) => return null_mut(),
        };
        let jb = match env.byte_array_from_slice(b) {
            Ok(v) => v,
            Err(_) => return null_mut(),
        };
        if arr.set_element(env, 0, &ja).is_err() || arr.set_element(env, 1, &jb).is_err() {
            return null_mut();
        }
        arr.into_raw()
    }
    fn pair_result(env: &mut Env, r: Option<(Vec<u8>, Vec<u8>)>) -> jobjectArray {
        match r {
            Some((a, b)) => pair_out(env, &a, &b),
            None => null_mut(),
        }
    }
    fn bytes_result(env: &mut Env, r: Option<Vec<u8>>) -> jbyteArray {
        match r {
            Some(v) => bytes_out(env, &v),
            None => null_mut(),
        }
    }
    fn run_pair(
        mut env: EnvUnowned,
        f: impl FnOnce(&mut Env) -> Option<(Vec<u8>, Vec<u8>)>,
    ) -> jobjectArray {
        env.with_env(|env| -> jni::errors::Result<jobjectArray> {
            let r = f(env);
            Ok(pair_result(env, r))
        })
        .resolve::<SilentDefault>()
    }
    fn run_bytes(mut env: EnvUnowned, f: impl FnOnce(&mut Env) -> Option<Vec<u8>>) -> jbyteArray {
        env.with_env(|env| -> jni::errors::Result<jbyteArray> {
            let r = f(env);
            Ok(bytes_result(env, r))
        })
        .resolve::<SilentDefault>()
    }
    fn run_bool(mut env: EnvUnowned, f: impl FnOnce(&Env) -> bool) -> jboolean {
        env.with_env(|env| -> jni::errors::Result<jboolean> { Ok(f(env)) })
            .resolve::<SilentDefault>()
    }

    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemKeygen<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
    ) -> jobjectArray {
        run_pair(env, |_| Some(mlkem_keygen_der()))
    }
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemLinkKeygen<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
    ) -> jobjectArray {
        run_pair(env, |_| {
            let s = mlkem_link_seed_new();
            mlkem_link_keygen_from_seed(&s).map(|(p, _)| (s.to_vec(), p))
        })
    }
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemLinkPubFromSeed<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
        seed: JByteArray<'l>,
    ) -> jbyteArray {
        run_bytes(env, |e| {
            bytes_in(e, &seed).and_then(|s| mlkem_link_keygen_from_seed(&s).map(|(p, _)| p))
        })
    }
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaKeygen<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
    ) -> jobjectArray {
        run_pair(env, |_| Some(mldsa_keygen_der()))
    }
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemEncaps<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
        pub_der: JByteArray<'l>,
    ) -> jobjectArray {
        run_pair(env, |e| bytes_in(e, &pub_der).and_then(|d| mlkem_encaps_der(&d)))
    }
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMlkemDecaps<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
        priv_der: JByteArray<'l>,
        ct: JByteArray<'l>,
    ) -> jbyteArray {
        run_bytes(env, |e| bytes_in2(e, &priv_der, &ct).and_then(|(d, c)| mlkem_decaps_der(&d, &c)))
    }
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaSign<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
        priv_der: JByteArray<'l>,
        msg: JByteArray<'l>,
    ) -> jbyteArray {
        run_bytes(env, |e| bytes_in2(e, &priv_der, &msg).and_then(|(d, m)| mldsa_sign_der(&d, &m)))
    }
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_e2ee_PqcNative_nativeMldsaVerify<'l>(
        env: EnvUnowned<'l>,
        _c: JClass<'l>,
        pub_der: JByteArray<'l>,
        msg: JByteArray<'l>,
        sig: JByteArray<'l>,
    ) -> jboolean {
        run_bool(env, |e| {
            bytes_in3(e, &pub_der, &msg, &sig).is_some_and(|(d, m, s)| mldsa_verify_der(&d, &m, &s))
        })
    }
}

#[cfg(not(all(target_os = "android", not(test))))]
#[allow(unused_imports)]
pub use std_jni::*;

#[cfg(all(target_os = "android", not(test)))]
#[allow(unused_imports)]
pub use crate::jni_nostd::*;
