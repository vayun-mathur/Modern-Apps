#![forbid(unsafe_code)]
//! JNI surface for `com.vayunmathur.library.seccomp.SeccompNative`.

use crate::{
    compile_filter, install_current_process_with_landlock_and_trap, landlock, DenyAction,
    InstallError, InstallOutcome, LandlockConfig, PolicyFlags, SeccompArch, SeccompProfile,
};
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring};
use jni_bridge::jni_fn;

/// Profile id for [`SeccompProfile::App`].
const PROFILE_APP: jint = 0;
/// Profile id for [`SeccompProfile::IsolatedWorker`].
const PROFILE_ISOLATED_WORKER: jint = 1;

/// Return code: filter installed successfully across all threads (`TSYNC`).
const RC_INSTALLED: jint = 0;
/// Return code: filter was already installed (idempotent no-op).
const RC_ALREADY_INSTALLED: jint = 1;
/// Return code: unknown profile id passed from Kotlin.
const RC_INVALID_PROFILE: jint = -1001;
/// Return code: unsupported target architecture.
const RC_UNSUPPORTED_ARCH: jint = -1002;
/// Return code: BPF program compilation/validation error.
const RC_COMPILE_ERROR: jint = -1003;
/// Return code: TSYNC failed on a sibling thread.
const RC_TSYNC_THREAD_FAILED: jint = -1004;

fn decode_profile(profile: jint, flags: jint) -> Option<SeccompProfile> {
    let policy_flags = PolicyFlags::from_bits_truncate(u32::from_ne_bytes(flags.to_ne_bytes()));
    match profile {
        PROFILE_APP => Some(SeccompProfile::App(policy_flags)),
        PROFILE_ISOLATED_WORKER => {
            let deny = if (policy_flags.bits() & PolicyFlags::KILL_ON_VIOLATION) != 0 {
                DenyAction::KillProcess
            } else {
                DenyAction::Trap
            };
            Some(SeccompProfile::IsolatedWorker(deny))
        }
        _ => None,
    }
}

fn map_install_error(err: InstallError) -> jint {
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

jni_fn! {
    /// Return the probed Linux Landlock ABI version (`0` when unsupported or not installed).
    Java_com_vayunmathur_library_seccomp_SeccompNative_nativeLandlockAbi -> jint;
    (_class: JClass<'l>) |_env| {
        Ok(jint::try_from(landlock::current_abi()).unwrap_or(jint::MAX))
    }
}

jni_fn! {
    /// Return whether Linux Landlock filesystem sandboxing is actively enforced (`true` or `false`).
    Java_com_vayunmathur_library_seccomp_SeccompNative_nativeLandlockEnforced -> jboolean;
    (_class: JClass<'l>) |_env| {
        Ok(landlock::is_enforced())
    }
}

jni_fn! {
    /// Return the exact BPF instruction count for `(profile, flags)` on this target, or `< 0`.
    Java_com_vayunmathur_library_seccomp_SeccompNative_nativeFilterInstructionCount -> jint;
    (_class: JClass<'l>, profile: jint, flags: jint) |_env| {
        let Some(decoded) = decode_profile(profile, flags) else {
            return Ok(RC_INVALID_PROFILE);
        };
        let Some(arch) = SeccompArch::current_target() else {
            return Ok(RC_UNSUPPORTED_ARCH);
        };
        match compile_filter(arch, decoded) {
            Ok(prog) => Ok(jint::try_from(prog.len()).unwrap_or(RC_COMPILE_ERROR)),
            Err(_) => Ok(RC_COMPILE_ERROR),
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
