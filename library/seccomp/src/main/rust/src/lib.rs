#![deny(unsafe_code)]
//! Pure-Rust seccomp-BPF explicit syscall allowlist for Modern-Apps.
//!
//! Emits Linux classic BPF (`struct sock_filter`) bytecode directly with zero C
//! dependencies and installs it across all process threads atomically via
//! `seccomp(SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, ...)`.
//!
//! All bytecode construction, syscall tables, policy rules, static validation,
//! and the reference cBPF VM simulator are `#![forbid(unsafe_code)]`. Only
//! [`install`] uses `unsafe` for the `prctl(2)` and `seccomp(2)` kernel boundary.

pub mod bpf;
pub mod compiler;
pub mod install;
pub mod jni;
pub mod policy;
pub mod syscalls_aarch64;
pub mod syscalls_arm;
pub mod syscalls_x86_64;
pub mod vm;

pub use bpf::{validate_program, FilterError, SockFilter, BPF_MAXINSNS};
pub use compiler::compile_filter;
pub use install::{install_once, install_program_unchecked_once, InstallError, InstallOutcome};
pub use policy::{DenyAction, PolicyFlags, SeccompArch, SeccompProfile};

/// Compile and atomically install `profile` for the current binary's architecture
/// across all threads in the process via `SECCOMP_FILTER_FLAG_TSYNC`.
pub fn install_current_process(profile: SeccompProfile) -> Result<InstallOutcome, InstallError> {
    let arch = SeccompArch::current_target().ok_or(InstallError::UnsupportedArchitecture)?;
    let program = compile_filter(arch, profile).map_err(InstallError::InvalidProgram)?;
    install_once(&program)
}
