#![cfg_attr(not(all(target_os = "android", not(test))), forbid(unsafe_code))]
#![cfg_attr(all(target_os = "android", not(test)), allow(unsafe_code))]
//! JNI surface for `com.vayunmathur.library.seccomp.SeccompNative`.
//!
//! Host/test builds delegate to `jni_bridge` (`jni_fn!` / `jni_direct!`). Android release builds
//! use a minimal `#![no_std]` raw `JNIEnv` vtable shim (`NewStringUTF`, `GetStringUTFChars`,
//! `ReleaseStringUTFChars`) with fixed stack buffers so `libma_seccomp.so` links zero Rust
//! `libstd`/`alloc` code.

use crate::{InstallError, PolicyFlags, SeccompProfile};

/// Profile id for [`SeccompProfile::App`].
const PROFILE_APP: i32 = 0;

/// Return code: filter installed successfully across all threads (`TSYNC`).
const RC_INSTALLED: i32 = 0;
/// Return code: filter was already installed (idempotent no-op).
const RC_ALREADY_INSTALLED: i32 = 1;
/// Return code: unknown profile id passed from Kotlin.
const RC_INVALID_PROFILE: i32 = -1001;
/// Return code: unsupported target architecture.
const RC_UNSUPPORTED_ARCH: i32 = -1002;
/// Return code: BPF program compilation/validation error.
const RC_COMPILE_ERROR: i32 = -1003;
/// Return code: TSYNC failed on a sibling thread.
const RC_TSYNC_THREAD_FAILED: i32 = -1004;

/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `NewStringUTF`.
const SLOT_NEW_STRING_UTF: usize = 167;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `GetStringUTFChars`.
const SLOT_GET_STRING_UTF_CHARS: usize = 169;
/// Standard JNI 1.1 `JNINativeInterface` vtable slot for `ReleaseStringUTFChars`.
const SLOT_RELEASE_STRING_UTF_CHARS: usize = 170;

fn decode_profile(profile: i32, flags: i32) -> Option<SeccompProfile> {
    let policy_flags = PolicyFlags::from_bits_truncate(u32::from_ne_bytes(flags.to_ne_bytes()));
    match profile {
        PROFILE_APP => Some(SeccompProfile::App(policy_flags)),
        _ => None,
    }
}

fn map_install_error(err: InstallError) -> i32 {
    match err {
        InstallError::UnsupportedArchitecture => RC_UNSUPPORTED_ARCH,
        InstallError::InvalidProgram(_) | InstallError::LengthOverflow(_) => RC_COMPILE_ERROR,
        InstallError::NoNewPrivsFailed(errno) | InstallError::SeccompSyscallFailed(errno) => {
            if errno > 0 {
                -errno
            } else {
                -1
            }
        }
        InstallError::TsyncThreadFailed(_) => RC_TSYNC_THREAD_FAILED,
    }
}

#[cfg(not(all(target_os = "android", not(test))))]
mod std_jni {
    use super::{
        decode_profile, map_install_error, RC_ALREADY_INSTALLED, RC_COMPILE_ERROR, RC_INSTALLED,
        RC_INVALID_PROFILE, RC_UNSUPPORTED_ARCH, SLOT_GET_STRING_UTF_CHARS, SLOT_NEW_STRING_UTF,
        SLOT_RELEASE_STRING_UTF_CHARS,
    };
    use crate::{
        compile_filter, install_current_process_with_landlock_and_trap, landlock, InstallOutcome,
        LandlockConfig, SeccompArch, SeccompProfile,
    };
    use jni::objects::{JClass, JString};
    use jni::sys::{jboolean, jint, jstring, JNINativeInterface_};
    use jni_bridge::{jni_direct, jni_fn};

    // Compile-time proof that the raw `no_std` Android vtable indices match `jni-sys` / `<jni.h>`.
    const _: () = {
        let ptr_size = core::mem::size_of::<usize>();
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.NewStringUTF)
                == SLOT_NEW_STRING_UTF * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.GetStringUTFChars)
                == SLOT_GET_STRING_UTF_CHARS * ptr_size
        );
        assert!(
            core::mem::offset_of!(JNINativeInterface_, v1_1.ReleaseStringUTFChars)
                == SLOT_RELEASE_STRING_UTF_CHARS * ptr_size
        );
    };

    jni_fn! {
        /// Enforce optional Linux Landlock filesystem restrictions (for `App` profile), register
        /// the optional async-signal-safe `SIGSYS` forensic recorder at `trap_path`, and atomically
        /// install the compiled seccomp-BPF filter for `(profile, flags)` across all threads.
        Java_com_vayunmathur_library_seccomp_SeccompNative_nativeInstall -> jint;
        (
            _class: JClass<'l>,
            profile: jint,
            flags: jint,
            trap_path: JString<'l>,
            writable_paths_newline: JString<'l>,
            allow_shared_storage: jboolean,
        ) |env| {
            let Some(decoded) = decode_profile(profile, flags) else {
                return Ok(RC_INVALID_PROFILE);
            };
            let path_opt: Option<String> = if trap_path.is_null() {
                None
            } else {
                let s = trap_path.try_to_string(env)?;
                if s.is_empty() { None } else { Some(s) }
            };
            let landlock_cfg = if matches!(decoded, SeccompProfile::App(_)) {
                let writable_paths: Vec<String> = if writable_paths_newline.is_null() {
                    Vec::new()
                } else {
                    writable_paths_newline
                        .try_to_string(env)?
                        .lines()
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(ToOwned::to_owned)
                        .collect()
                };
                Some(LandlockConfig {
                    writable_paths,
                    allow_shared_storage,
                })
            } else {
                None
            };
            let rc = match install_current_process_with_landlock_and_trap(
                decoded,
                path_opt.as_deref(),
                landlock_cfg.as_ref(),
            ) {
                Ok(InstallOutcome::Installed { .. }) => RC_INSTALLED,
                Ok(InstallOutcome::AlreadyInstalled) => RC_ALREADY_INSTALLED,
                Err(err) => map_install_error(err),
            };
            Ok(rc)
        }
    }

    jni_direct! {
        /// Return the probed Linux Landlock ABI version (`0` when unsupported or not installed).
        Java_com_vayunmathur_library_seccomp_SeccompNative_nativeLandlockAbi -> jint;
        (_class: JClass<'l>) {
            jint::try_from(landlock::current_abi()).unwrap_or(jint::MAX)
        }
    }

    jni_direct! {
        /// Return whether Linux Landlock filesystem sandboxing is actively enforced (`true` or `false`).
        Java_com_vayunmathur_library_seccomp_SeccompNative_nativeLandlockEnforced -> jboolean;
        (_class: JClass<'l>) {
            landlock::is_enforced()
        }
    }

    jni_direct! {
        /// Return the exact BPF instruction count for `(profile, flags)` on this target, or `< 0`.
        Java_com_vayunmathur_library_seccomp_SeccompNative_nativeFilterInstructionCount -> jint;
        (_class: JClass<'l>, profile: jint, flags: jint) {
            let Some(decoded) = decode_profile(profile, flags) else {
                return RC_INVALID_PROFILE;
            };
            let Some(arch) = SeccompArch::current_target() else {
                return RC_UNSUPPORTED_ARCH;
            };
            match compile_filter(arch, decoded) {
                Ok(prog) => jint::try_from(prog.len()).unwrap_or(RC_COMPILE_ERROR),
                Err(_) => RC_COMPILE_ERROR,
            }
        }
    }

    jni_fn! {
        /// Return the target architecture name compiled into this `.so` (`aarch64`, `arm`, `x86_64`).
        Java_com_vayunmathur_library_seccomp_SeccompNative_nativeCurrentArchName -> jstring;
        (_class: JClass<'l>) |env| {
            let name = SeccompArch::current_target().map_or("unsupported", SeccompArch::name);
            let jstr = env.new_string(name)?;
            Ok(jstr.into_raw())
        }
    }
}

#[cfg(not(all(target_os = "android", not(test))))]
pub use std_jni::*;

#[cfg(all(target_os = "android", not(test)))]
mod nostd_jni {
    use super::{
        decode_profile, map_install_error, RC_ALREADY_INSTALLED, RC_COMPILE_ERROR, RC_INSTALLED,
        RC_INVALID_PROFILE, RC_UNSUPPORTED_ARCH, SLOT_GET_STRING_UTF_CHARS, SLOT_NEW_STRING_UTF,
        SLOT_RELEASE_STRING_UTF_CHARS,
    };
    use crate::bpf::{FixedBuf, SockFilter, MAX_COMPILED_INSNS};
    use crate::compiler::compile_filter_into;
    use crate::trap::MAX_TRAP_PATH_LEN;
    use crate::{
        install_current_process_iter, landlock, InstallOutcome, SeccompArch, SeccompProfile,
    };
    use core::ffi::{c_char, c_void, CStr};

    const MAX_WRITABLE_PATHS_BYTES: usize = 8192;

    /// Opaque JNI object handle (`jobject` / `jclass` / `jstring`).
    #[repr(C)]
    pub struct JObjectOpaque {
        _private: [u8; 0],
    }

    /// Raw JNI `jclass` reference pointer.
    pub type JClass = *mut JObjectOpaque;
    /// Raw JNI `jstring` reference pointer.
    pub type JString = *mut JObjectOpaque;
    /// Raw JNI `JNIEnv` table pointer (`const struct JNINativeInterface*` in C `<jni.h>`).
    pub type JniEnv = *const *const c_void;
    /// Raw JNI `jint` (32-bit signed integer).
    #[allow(non_camel_case_types)]
    pub type jint = i32;
    /// Raw JNI `jboolean` (`0` = `JNI_FALSE`, `1` = `JNI_TRUE`).
    #[allow(non_camel_case_types)]
    pub type jboolean = u8;

    type NewStringUtfFn =
        unsafe extern "system" fn(env: *mut JniEnv, utf: *const c_char) -> JString;
    type GetStringUtfCharsFn = unsafe extern "system" fn(
        env: *mut JniEnv,
        str_obj: JString,
        is_copy: *mut jboolean,
    ) -> *const c_char;
    type ReleaseStringUtfCharsFn =
        unsafe extern "system" fn(env: *mut JniEnv, str_obj: JString, chars: *const c_char);

    unsafe fn vtable_slot(env: *mut JniEnv, slot: usize) -> Option<*const c_void> {
        if env.is_null() {
            return None;
        }
        // SAFETY: Caller passes ART's live `JNIEnv*` pointer for this native invocation.
        let vtable = unsafe { *env };
        if vtable.is_null() {
            return None;
        }
        // SAFETY: `slot` is one of the JNI 1.1 `JNINativeInterface` indices (167, 169, 170)
        // verified at compile time against `jni-sys::JNINativeInterface_`.
        let fp = unsafe { *vtable.add(slot) };
        if fp.is_null() {
            return None;
        }
        Some(fp)
    }

    unsafe fn new_string_utf(env: *mut JniEnv, utf: &CStr) -> JString {
        // SAFETY: `env` is a valid `JNIEnv*` supplied by ART.
        let Some(fp) = (unsafe { vtable_slot(env, SLOT_NEW_STRING_UTF) }) else {
            return core::ptr::null_mut();
        };
        // SAFETY: Slot 167 is `NewStringUTF` in `<jni.h>` / `JNINativeInterface`.
        let func: NewStringUtfFn = unsafe { core::mem::transmute(fp) };
        // SAFETY: `utf` is a NUL-terminated UTF-8 C string literal and `env` is valid.
        unsafe { func(env, utf.as_ptr()) }
    }

    /// Copy UTF-8 bytes from a Java `String` into `buf`, releasing the JNI string immediately
    /// before returning the byte length copied (`0` if null, invalid UTF-8, or oversized).
    unsafe fn copy_jstring_utf(env: *mut JniEnv, jstr: JString, buf: &mut [u8]) -> usize {
        if jstr.is_null() {
            return 0;
        }
        // SAFETY: `env` is a valid `JNIEnv*` supplied by ART.
        let Some(get_fp) = (unsafe { vtable_slot(env, SLOT_GET_STRING_UTF_CHARS) }) else {
            return 0;
        };
        // SAFETY: `env` is a valid `JNIEnv*` supplied by ART.
        let Some(rel_fp) = (unsafe { vtable_slot(env, SLOT_RELEASE_STRING_UTF_CHARS) }) else {
            return 0;
        };
        // SAFETY: Slot 169 is `GetStringUTFChars`.
        let get_fn: GetStringUtfCharsFn = unsafe { core::mem::transmute(get_fp) };
        // SAFETY: Slot 170 is `ReleaseStringUTFChars`.
        let rel_fn: ReleaseStringUtfCharsFn = unsafe { core::mem::transmute(rel_fp) };

        // SAFETY: `env` and `jstr` are valid JNI handles; `is_copy` may be NULL per JNI spec.
        let chars = unsafe { get_fn(env, jstr, core::ptr::null_mut()) };
        if chars.is_null() {
            return 0;
        }

        // SAFETY: `GetStringUTFChars` returns a NUL-terminated Modified UTF-8 C string that
        // remains valid until `ReleaseStringUTFChars` below.
        let bytes = unsafe { CStr::from_ptr(chars) }.to_bytes();
        let copied = if bytes.len() <= buf.len() && core::str::from_utf8(bytes).is_ok() {
            if let Some(dst) = buf.get_mut(..bytes.len()) {
                dst.copy_from_slice(bytes);
                bytes.len()
            } else {
                0
            }
        } else {
            0
        };

        // SAFETY: Releases the exact buffer returned by `GetStringUTFChars` above.
        unsafe { rel_fn(env, jstr, chars) };
        copied
    }

    /// Enforce optional Linux Landlock filesystem restrictions (for `App` profile), register
    /// the optional async-signal-safe `SIGSYS` forensic recorder at `trap_path`, and atomically
    /// install the compiled seccomp-BPF filter for `(profile, flags)` across all threads.
    ///
    /// # Safety
    /// Must only be invoked by the Android runtime (`ART`) with a valid `JNIEnv*` and JNI string
    /// handles matching `SeccompNative.nativeInstall`.
    #[no_mangle]
    pub unsafe extern "system" fn Java_com_vayunmathur_library_seccomp_SeccompNative_nativeInstall(
        env: *mut JniEnv,
        _class: JClass,
        profile: jint,
        flags: jint,
        trap_path: JString,
        writable_paths_newline: JString,
        allow_shared_storage: jboolean,
    ) -> jint {
        let Some(decoded) = decode_profile(profile, flags) else {
            return RC_INVALID_PROFILE;
        };

        let mut trap_buf = [0u8; MAX_TRAP_PATH_LEN];
        // SAFETY: `env` and `trap_path` are JNI arguments provided by ART.
        let trap_len = unsafe { copy_jstring_utf(env, trap_path, &mut trap_buf) };
        let path_opt = trap_buf
            .get(..trap_len)
            .and_then(|s| core::str::from_utf8(s).ok())
            .filter(|s| !s.is_empty());

        let mut writable_buf = [0u8; MAX_WRITABLE_PATHS_BYTES];
        let writable_len = if matches!(decoded, SeccompProfile::App(_)) {
            // SAFETY: `env` and `writable_paths_newline` are JNI arguments provided by ART.
            unsafe { copy_jstring_utf(env, writable_paths_newline, &mut writable_buf) }
        } else {
            0
        };
        let writable_str = writable_buf
            .get(..writable_len)
            .and_then(|s| core::str::from_utf8(s).ok())
            .unwrap_or("");
        let landlock_cfg = matches!(decoded, SeccompProfile::App(_)).then(|| {
            let paths = writable_str.lines().map(str::trim).filter(|line| !line.is_empty());
            (paths, allow_shared_storage != 0)
        });

        match install_current_process_iter(decoded, path_opt, landlock_cfg) {
            Ok(InstallOutcome::Installed { .. }) => RC_INSTALLED,
            Ok(InstallOutcome::AlreadyInstalled) => RC_ALREADY_INSTALLED,
            Err(err) => map_install_error(err),
        }
    }

    /// Return the probed Linux Landlock ABI version (`0` when unsupported or not installed).
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_library_seccomp_SeccompNative_nativeLandlockAbi(
        _env: *mut JniEnv,
        _class: JClass,
    ) -> jint {
        jint::try_from(landlock::current_abi()).unwrap_or(jint::MAX)
    }

    /// Return whether Linux Landlock filesystem sandboxing is actively enforced (`1` or `0`).
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_library_seccomp_SeccompNative_nativeLandlockEnforced(
        _env: *mut JniEnv,
        _class: JClass,
    ) -> jboolean {
        u8::from(landlock::is_enforced())
    }

    /// Return the exact BPF instruction count for `(profile, flags)` on this target, or `< 0`.
    #[no_mangle]
    pub extern "system" fn Java_com_vayunmathur_library_seccomp_SeccompNative_nativeFilterInstructionCount(
        _env: *mut JniEnv,
        _class: JClass,
        profile: jint,
        flags: jint,
    ) -> jint {
        let Some(decoded) = decode_profile(profile, flags) else {
            return RC_INVALID_PROFILE;
        };
        let Some(arch) = SeccompArch::current_target() else {
            return RC_UNSUPPORTED_ARCH;
        };
        let mut prog: FixedBuf<SockFilter, MAX_COMPILED_INSNS> =
            FixedBuf::new(SockFilter::stmt(0, 0));
        match compile_filter_into(arch, decoded, &mut prog) {
            Ok(()) => jint::try_from(prog.len()).unwrap_or(RC_COMPILE_ERROR),
            Err(_) => RC_COMPILE_ERROR,
        }
    }

    /// Return the target architecture name compiled into this `.so` (`aarch64`, `arm`, `x86_64`).
    ///
    /// # Safety
    /// Must only be invoked by the Android runtime (`ART`) with a valid `JNIEnv*`.
    #[no_mangle]
    pub unsafe extern "system" fn Java_com_vayunmathur_library_seccomp_SeccompNative_nativeCurrentArchName(
        env: *mut JniEnv,
        _class: JClass,
    ) -> JString {
        let name: &CStr = match SeccompArch::current_target() {
            Some(SeccompArch::Aarch64) => c"aarch64",
            Some(SeccompArch::Arm) => c"arm",
            Some(SeccompArch::X86_64) => c"x86_64",
            None => c"unsupported",
        };
        // SAFETY: `env` is a valid `JNIEnv*` and `name` is a static ASCII C string literal.
        unsafe { new_string_utf(env, name) }
    }
}

#[cfg(all(target_os = "android", not(test)))]
pub use nostd_jni::*;
