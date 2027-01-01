#![cfg_attr(all(target_os = "android", not(test)), no_std)]
#![deny(unsafe_code)]
//! Pure-Rust seccomp-BPF explicit syscall allowlist for Modern-Apps.
//!
//! Emits Linux classic BPF (`struct sock_filter`) bytecode directly with zero C
//! dependencies and installs it across all process threads atomically via
//! `seccomp(SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, ...)`.
//!
//! Android release builds compile as `#![no_std]` with pure `core` + fixed-capacity
//! stack buffers (zero `libstd`, zero `alloc`, zero heap allocations, zero unwinder)
//! and a minimal raw `JNIEnv` vtable shim.
//!
//! All bytecode construction, syscall tables, policy rules, static validation,
//! and the reference cBPF VM simulator are `#![forbid(unsafe_code)]`. Only
//! [`install`], [`landlock`], [`trap`], and the Android `no_std` FFI shim in
//! [`jni`] use `unsafe` for the `prctl(2)`/`seccomp(2)`, `landlock_*(2)`,
//! `sigaction(2)`/`SIGSYS`, and raw JNI kernel/runtime boundaries.

pub mod bpf;
pub mod compiler;
pub mod install;
pub mod ioctl;
mod ir;
pub mod jni;
pub mod landlock;
pub mod policy;
pub mod syscalls_aarch64;
pub mod syscalls_arm;
pub mod syscalls_x86_64;
pub mod trap;
pub mod vm;

pub use bpf::{validate_program, FilterError, SockFilter, BPF_MAXINSNS};
#[cfg(not(all(target_os = "android", not(test))))]
pub use compiler::compile_filter;
pub use install::{install_once, install_program_unchecked_once, InstallError, InstallOutcome};
pub use landlock::{LandlockRule, LandlockStatus};
pub use policy::{DenyAction, PolicyFlags, SeccompArch, SeccompProfile};

use bpf::{FixedBuf, MAX_COMPILED_INSNS};

/// App-private writable directories and shared-storage gate for Landlock installation.
#[cfg(not(all(target_os = "android", not(test))))]
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct LandlockConfig {
    /// App-private writable directories (`dataDir`, `cacheDir`, `codeCacheDir`, etc.).
    pub writable_paths: Vec<String>,
    /// Whether `/storage`, `/sdcard`, and `/mnt` should be added to the Landlock ruleset.
    pub allow_shared_storage: bool,
}

/// Compile and atomically install `profile` for the current binary's architecture
/// across all threads in the process via `SECCOMP_FILTER_FLAG_TSYNC`.
pub fn install_current_process(profile: SeccompProfile) -> Result<InstallOutcome, InstallError> {
    install_current_process_with_trap(profile, None)
}

/// Compile and atomically install `profile` for the current binary's architecture,
/// registering the async-signal-safe `SIGSYS` forensic recorder at `trap_path` before
/// filter installation when `profile` is `App` with `DenyAction::Trap`.
pub fn install_current_process_with_trap(
    profile: SeccompProfile,
    trap_path: Option<&str>,
) -> Result<InstallOutcome, InstallError> {
    install_current_process_iter(profile, trap_path, None::<(core::iter::Empty<&str>, bool)>)
}

/// Enforce optional Linux Landlock filesystem restrictions **before** registering the
/// `SIGSYS` forensic recorder and atomically installing the seccomp-BPF filter across
/// all threads (`SECCOMP_FILTER_FLAG_TSYNC`).
///
/// Running Landlock first ensures `landlock_*` syscalls complete before seccomp locks
/// down the process (so seccomp never has to allow `landlock_*` afterward).
#[cfg(not(all(target_os = "android", not(test))))]
pub fn install_current_process_with_landlock_and_trap(
    profile: SeccompProfile,
    trap_path: Option<&str>,
    landlock_cfg: Option<&LandlockConfig>,
) -> Result<InstallOutcome, InstallError> {
    let landlock_iter = landlock_cfg
        .map(|cfg| (cfg.writable_paths.iter().map(String::as_str), cfg.allow_shared_storage));
    install_current_process_iter(profile, trap_path, landlock_iter)
}

/// Zero-allocation shared core for installing optional Landlock + `SIGSYS` forensic trap
/// recorder + compiled seccomp-BPF filter across all threads.
pub(crate) fn install_current_process_iter<'a>(
    profile: SeccompProfile,
    trap_path: Option<&str>,
    landlock_cfg: Option<(impl Iterator<Item = &'a str>, bool)>,
) -> Result<InstallOutcome, InstallError> {
    if install::is_installed() {
        return Ok(InstallOutcome::AlreadyInstalled);
    }
    let arch = SeccompArch::current_target().ok_or(InstallError::UnsupportedArchitecture)?;
    let mut program: FixedBuf<SockFilter, MAX_COMPILED_INSNS> =
        FixedBuf::new(SockFilter::stmt(0, 0));
    compiler::compile_filter_into(arch, profile, &mut program)
        .map_err(InstallError::InvalidProgram)?;
    if let (SeccompProfile::App(_), Some((paths, allow_shared))) = (profile, landlock_cfg) {
        let _ = landlock::install_android_once_iter(paths, allow_shared);
    }
    maybe_install_trap_handler(profile, trap_path);
    install_once(program.as_slice())
}

/// Compile and install `profile` (with optional `SIGSYS` forensic recorder at `trap_path`)
/// without touching the process-wide `Once` guard. Used by forked kernel tests.
pub fn install_program_with_trap_unchecked(
    profile: SeccompProfile,
    trap_path: Option<&str>,
) -> Result<(), InstallError> {
    let arch = SeccompArch::current_target().ok_or(InstallError::UnsupportedArchitecture)?;
    let mut program: FixedBuf<SockFilter, MAX_COMPILED_INSNS> =
        FixedBuf::new(SockFilter::stmt(0, 0));
    compiler::compile_filter_into(arch, profile, &mut program)
        .map_err(InstallError::InvalidProgram)?;
    maybe_install_trap_handler(profile, trap_path);
    install_program_unchecked_once(program.as_slice())
}

fn maybe_install_trap_handler(profile: SeccompProfile, trap_path: Option<&str>) {
    if let (SeccompProfile::App(flags), Some(path)) = (profile, trap_path) {
        if flags.deny_action() == DenyAction::Trap {
            let _ = trap::install_sigsys_forensic_handler(path, 0, flags.bits());
        }
    }
}
