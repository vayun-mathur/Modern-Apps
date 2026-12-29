#![allow(unsafe_code)]
//! Narrowly isolated Linux kernel installation boundary for seccomp-BPF.
//!
//! This is the ONLY module in `ma_seccomp` permitted to use `unsafe`. All BPF
//! construction, syscall allowlists, policy flags, and static validation live in
//! `#![forbid(unsafe_code)]` modules.

use crate::bpf::{validate_program, FilterError, SockFilter};
use core::fmt;
use std::sync::atomic::{AtomicBool, Ordering};

const PR_SET_NO_NEW_PRIVS: libc::c_int = 38;
const SECCOMP_SET_MODE_FILTER: libc::c_uint = 1;
const SECCOMP_FILTER_FLAG_TSYNC: libc::c_uint = 1;

static INSTALLED: AtomicBool = AtomicBool::new(false);

/// Linux kernel `struct sock_fprog` passed to `seccomp(SECCOMP_SET_MODE_FILTER, ...)`.
#[repr(C)]
struct SockFprog {
    len: u16,
    filter: *const SockFilter,
}

/// Outcome of attempting to install a seccomp-BPF filter in the current process.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum InstallOutcome {
    /// Filter was freshly installed across all threads via `SECCOMP_FILTER_FLAG_TSYNC`.
    Installed {
        /// Number of BPF instructions loaded into the kernel.
        instruction_count: usize,
    },
    /// Process-wide idempotency guard indicated a filter was already installed.
    AlreadyInstalled,
}

/// Errors returned while installing a seccomp-BPF filter into the Linux kernel.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum InstallError {
    /// Program failed static validation before reaching the kernel.
    InvalidProgram(FilterError),
    /// Program length did not fit into `sock_fprog.len` (`u16`).
    LengthOverflow(usize),
    /// Current target architecture has no compiled policy.
    UnsupportedArchitecture,
    /// `prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)` failed with the given `errno`.
    NoNewPrivsFailed(i32),
    /// `seccomp(SECCOMP_SET_MODE_FILTER, TSYNC, ...)` failed with the given `errno`.
    SeccompSyscallFailed(i32),
    /// `SECCOMP_FILTER_FLAG_TSYNC` failed to synchronize the sibling thread with this TID.
    TsyncThreadFailed(i32),
}

impl fmt::Display for InstallError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match *self {
            Self::InvalidProgram(err) => write!(f, "invalid BPF program: {err}"),
            Self::LengthOverflow(len) => write!(f, "BPF length {len} exceeds u16::MAX"),
            Self::UnsupportedArchitecture => f.write_str("unsupported target architecture"),
            Self::NoNewPrivsFailed(errno) => {
                write!(f, "prctl(PR_SET_NO_NEW_PRIVS) failed with errno {errno}")
            }
            Self::SeccompSyscallFailed(errno) => {
                write!(f, "seccomp(SET_MODE_FILTER, TSYNC) failed with errno {errno}")
            }
            Self::TsyncThreadFailed(tid) => {
                write!(f, "seccomp TSYNC failed to sync thread tid={tid}")
            }
        }
    }
}

/// Whether [`install_once`] has already installed a filter in this process.
#[must_use]
pub(crate) fn is_installed() -> bool {
    INSTALLED.load(Ordering::Acquire)
}

/// Install a validated BPF program into the current process and all existing threads
/// atomically via `SECCOMP_FILTER_FLAG_TSYNC`, guarded by a process-wide idempotency flag.
pub fn install_once(program: &[SockFilter]) -> Result<InstallOutcome, InstallError> {
    if INSTALLED.load(Ordering::Acquire) {
        return Ok(InstallOutcome::AlreadyInstalled);
    }
    install_program_unchecked_once(program)?;
    INSTALLED.store(true, Ordering::Release);
    Ok(InstallOutcome::Installed { instruction_count: program.len() })
}

/// Install a validated BPF program directly without touching the process-wide `Once` flag.
///
/// Used both by [`install_once`] and by forked kernel-enforcement tests that exercise
/// multiple profiles in isolated child processes.
pub fn install_program_unchecked_once(program: &[SockFilter]) -> Result<(), InstallError> {
    validate_program(program).map_err(InstallError::InvalidProgram)?;
    let len =
        u16::try_from(program.len()).map_err(|_| InstallError::LengthOverflow(program.len()))?;

    // SAFETY: `prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)` takes scalar integer arguments only,
    // is idempotent, and is required by Linux before an unprivileged process may attach a
    // seccomp-BPF filter.
    let prctl_rc = unsafe { libc::prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) };
    if prctl_rc != 0 {
        return Err(InstallError::NoNewPrivsFailed(last_errno()));
    }

    let prog = SockFprog { len, filter: program.as_ptr() };

    // SAFETY: `prog` is a valid `#[repr(C)]` `struct sock_fprog` whose `filter` pointer
    // points to `program` (a live slice of `len` valid `SockFilter` elements) for the
    // entire duration of the synchronous `SYS_seccomp` kernel call; the kernel copies
    // the instructions before returning.
    let rc = unsafe {
        libc::syscall(
            libc::SYS_seccomp,
            SECCOMP_SET_MODE_FILTER,
            SECCOMP_FILTER_FLAG_TSYNC,
            core::ptr::addr_of!(prog),
        )
    };

    if rc == 0 {
        return Ok(());
    }
    if rc > 0 {
        let tid = i32::try_from(rc).unwrap_or(i32::MAX);
        return Err(InstallError::TsyncThreadFailed(tid));
    }
    Err(InstallError::SeccompSyscallFailed(last_errno()))
}

fn last_errno() -> i32 {
    std::io::Error::last_os_error().raw_os_error().unwrap_or(-1)
}
