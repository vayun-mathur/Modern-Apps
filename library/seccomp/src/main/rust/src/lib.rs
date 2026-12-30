#![deny(unsafe_code)]
//! Pure-Rust seccomp-BPF explicit syscall allowlist for Modern-Apps.
//!
//! Emits Linux classic BPF (`struct sock_filter`) bytecode directly with zero C
//! dependencies and installs it across all process threads atomically via
//! `seccomp(SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, ...)`.
//!
//! All bytecode construction, syscall tables, policy rules, static validation,
//! and the reference cBPF VM simulator are `#![forbid(unsafe_code)]`. Only
//! [`install`] and [`trap`] use `unsafe` for the `prctl(2)`/`seccomp(2)` and
//! `sigaction(2)`/`SIGSYS` kernel boundary.

pub mod bpf;
pub mod compiler;
pub mod install;
pub mod ioctl;
mod ir;
pub mod jni;
pub mod policy;
pub mod syscalls_aarch64;
pub mod syscalls_arm;
pub mod syscalls_x86_64;
pub mod trap;
pub mod vm;

pub use bpf::{validate_program, FilterError, SockFilter, BPF_MAXINSNS};
pub use compiler::compile_filter;
pub use install::{install_once, install_program_unchecked_once, InstallError, InstallOutcome};
pub use policy::{DenyAction, PolicyFlags, SeccompArch, SeccompProfile};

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
    if install::is_installed() {
        return Ok(InstallOutcome::AlreadyInstalled);
    }
    let arch = SeccompArch::current_target().ok_or(InstallError::UnsupportedArchitecture)?;
    let program = compile_filter(arch, profile).map_err(InstallError::InvalidProgram)?;
    maybe_install_trap_handler(profile, trap_path);
    install_once(&program)
}

/// Compile and install `profile` (with optional `SIGSYS` forensic recorder at `trap_path`)
/// without touching the process-wide `Once` guard. Used by forked kernel tests.
pub fn install_program_with_trap_unchecked(
    profile: SeccompProfile,
    trap_path: Option<&str>,
) -> Result<(), InstallError> {
    let arch = SeccompArch::current_target().ok_or(InstallError::UnsupportedArchitecture)?;
    let program = compile_filter(arch, profile).map_err(InstallError::InvalidProgram)?;
    maybe_install_trap_handler(profile, trap_path);
    install_program_unchecked_once(&program)
}

fn maybe_install_trap_handler(profile: SeccompProfile, trap_path: Option<&str>) {
    if let (SeccompProfile::App(flags), Some(path)) = (profile, trap_path) {
        if flags.deny_action() == DenyAction::Trap {
            let _ = trap::install_sigsys_forensic_handler(path, 0, flags.bits());
        }
    }
}
