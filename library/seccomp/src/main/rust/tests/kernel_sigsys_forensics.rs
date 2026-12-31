#![allow(unsafe_code)]
//! Layer 2 verification: real Linux kernel `SIGSYS` forensic trap recording proof.
//!
//! Forks isolated child processes, installs the real seccomp-BPF filter together with
//! the async-signal-safe `SIGSYS` forensic handler pointed at a temp file, and proves:
//! 1. Disallowed `SYS_bpf` STILL kills the child with `SIGSYS` (`WTERMSIG == SIGSYS`)
//!    AND persists `arch=`, `syscall=<SYS_bpf>`, `si_arch=0x...`, `pc=0x...`,
//!    `profile=0`, `flags=0x0`.
//! 2. Disallowed `clone(CLONE_NEWUSER | SIGCHLD, 0x1234, ...)` STILL kills the child with
//!    `SIGSYS` AND persists `syscall=<SYS_clone>` with exact `arg0=0x10000011` and `arg1=0x1234`.
//! 3. A pre-existing `SA_SIGINFO` `SIGSYS` handler (simulating Android `debuggerd`)
//!    is chained with the exact original `si_syscall`, BOTH files are written, and the
//!    child STILL terminates with `SIGSYS` even when the chained handler returns.
//! 4. `KILL_ON_VIOLATION` (`SECCOMP_RET_KILL_PROCESS`) skips installing the `SIGSYS`
//!    handler and kills immediately with `SIGSYS` without writing a trap file.

#![cfg(target_os = "linux")]

use core::cell::UnsafeCell;
use ma_seccomp::policy::CLONE_NEWUSER;
use ma_seccomp::{install_program_with_trap_unchecked, PolicyFlags, SeccompArch, SeccompProfile};
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};

struct SyncPathBuf(UnsafeCell<[u8; 512]>);
// SAFETY: Written only in the single-threaded forked child before `sigaction` registers the handler.
unsafe impl Sync for SyncPathBuf {}

static TEST_SEQ: AtomicUsize = AtomicUsize::new(0);
static CHAIN_PATH_LEN: AtomicUsize = AtomicUsize::new(0);
static CHAIN_PATH_BUF: SyncPathBuf = SyncPathBuf(UnsafeCell::new([0u8; 512]));

#[derive(Debug, PartialEq, Eq)]
enum ChildExit {
    Exited(i32),
    Signaled(i32),
}

fn unique_temp_path(label: &str) -> PathBuf {
    let seq = TEST_SEQ.fetch_add(1, Ordering::Relaxed);
    let pid = std::process::id();
    std::env::temp_dir().join(format!("ma_seccomp_sigsys_{label}_{pid}_{seq}.txt"))
}

fn run_in_fork<F: FnOnce()>(child_fn: F) -> Result<ChildExit, String> {
    // SAFETY: Single-threaded fork inside each test; child installs seccomp and dies or `_exit`s.
    let pid = unsafe { libc::fork() };
    if pid < 0 {
        return Err(format!("fork failed: {}", std::io::Error::last_os_error()));
    }
    if pid == 0 {
        child_fn();
        // SAFETY: Immediate exit without running parent destructors.
        unsafe { libc::_exit(0) };
    }

    let mut status: libc::c_int = 0;
    loop {
        // SAFETY: Waiting on valid child PID we forked.
        let waited = unsafe { libc::waitpid(pid, &mut status, 0) };
        if waited == pid {
            break;
        }
        if waited < 0 {
            let err = std::io::Error::last_os_error();
            if err.raw_os_error() == Some(libc::EINTR) {
                continue;
            }
            return Err(format!("waitpid failed: {err}"));
        }
    }

    if libc::WIFEXITED(status) {
        Ok(ChildExit::Exited(libc::WEXITSTATUS(status)))
    } else if libc::WIFSIGNALED(status) {
        Ok(ChildExit::Signaled(libc::WTERMSIG(status)))
    } else {
        Err(format!("unexpected wait status: 0x{status:x}"))
    }
}

#[test]
fn sigsys_forensic_handler_records_disallowed_bpf_and_still_kills_with_sigsys() -> Result<(), String>
{
    let trap_path = unique_temp_path("bpf");
    let _ = std::fs::remove_file(&trap_path);
    let path_str = trap_path.to_str().ok_or("non-utf8 temp path")?.to_owned();

    let outcome = run_in_fork(|| {
        if install_program_with_trap_unchecked(
            SeccompProfile::App(PolicyFlags::OFFLINE),
            Some(&path_str),
        )
        .is_err()
        {
            // SAFETY: Distinct failure code if installation failed.
            unsafe { libc::_exit(91) };
        }
        // SAFETY: Intentionally invoking disallowed `SYS_bpf` to trigger `SECCOMP_RET_TRAP`.
        unsafe {
            let _ = libc::syscall(libc::SYS_bpf, 0x1234usize, 0x5678usize, 0usize);
            libc::_exit(77);
        }
    })?;

    let content = std::fs::read_to_string(&trap_path)
        .map_err(|e| format!("forensic file missing at {}: {e}", trap_path.display()))?;
    let _ = std::fs::remove_file(&trap_path);

    assert_eq!(
        outcome,
        ChildExit::Signaled(libc::SIGSYS),
        "child must still terminate with SIGSYS; record={content:?}"
    );
    let arch = SeccompArch::current_target().ok_or("unsupported arch")?;
    let expected_arch = format!("arch={}", arch.name());
    let expected_syscall = format!("syscall={}", libc::SYS_bpf);
    let expected_si_arch = format!("si_arch=0x{:x}", arch.audit_arch());
    assert!(content.contains(&expected_arch), "missing {expected_arch} in {content:?}");
    assert!(content.contains(&expected_syscall), "missing {expected_syscall} in {content:?}");
    assert!(content.contains(&expected_si_arch), "missing {expected_si_arch} in {content:?}");
    assert!(content.contains("arg0=0x1234"), "missing arg0=0x1234 in {content:?}");
    assert!(content.contains("arg1=0x5678"), "missing arg1=0x5678 in {content:?}");
    assert!(content.contains("pc=0x"), "missing pc=0x... in {content:?}");
    assert!(!content.contains("pc=0x0 "), "pc must be non-zero in {content:?}");
    assert!(content.contains("profile=0"), "missing profile=0 in {content:?}");
    assert!(content.contains("flags=0x0"), "missing flags=0x0 in {content:?}");
    Ok(())
}

#[test]
fn sigsys_forensic_handler_records_clone_newuser_arg0_and_kills_with_sigsys() -> Result<(), String>
{
    let trap_path = unique_temp_path("clone_newuser");
    let _ = std::fs::remove_file(&trap_path);
    let path_str = trap_path.to_str().ok_or("non-utf8 temp path")?.to_owned();
    let net_flags = PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET);
    let clone_flags = libc::c_ulong::from(CLONE_NEWUSER) | libc::SIGCHLD as libc::c_ulong;

    let outcome = run_in_fork(|| {
        if install_program_with_trap_unchecked(SeccompProfile::App(net_flags), Some(&path_str))
            .is_err()
        {
            // SAFETY: Distinct failure code if installation failed.
            unsafe { libc::_exit(91) };
        }
        // SAFETY: Intentionally invoking disallowed `clone(CLONE_NEWUSER | SIGCHLD, 0x1234, ...)`.
        unsafe {
            let _ =
                libc::syscall(libc::SYS_clone, clone_flags, 0x1234usize, 0usize, 0usize, 0usize);
            libc::_exit(77);
        }
    })?;

    let content = std::fs::read_to_string(&trap_path)
        .map_err(|e| format!("forensic file missing at {}: {e}", trap_path.display()))?;
    let _ = std::fs::remove_file(&trap_path);

    assert_eq!(
        outcome,
        ChildExit::Signaled(libc::SIGSYS),
        "child must still terminate with SIGSYS; record={content:?}"
    );
    let expected_syscall = format!("syscall={}", libc::SYS_clone);
    let expected_arg0 = format!("arg0=0x{clone_flags:x}");
    assert!(content.contains(&expected_syscall), "missing {expected_syscall} in {content:?}");
    assert!(content.contains(&expected_arg0), "missing {expected_arg0} in {content:?}");
    assert!(content.contains("arg1=0x1234"), "missing arg1=0x1234 in {content:?}");
    assert!(content.contains("profile=0"), "missing profile=0 in {content:?}");
    assert!(content.contains("flags=0x1"), "missing flags=0x1 (ALLOW_NET) in {content:?}");
    Ok(())
}

#[repr(C)]
struct TestSigsysInfo {
    si_signo: libc::c_int,
    si_errno: libc::c_int,
    si_code: libc::c_int,
    call_addr: *const libc::c_void,
    syscall: libc::c_int,
    arch: libc::c_uint,
}

extern "C" fn mock_debuggerd_handler(
    _signum: libc::c_int,
    info: *mut libc::siginfo_t,
    _ucontext: *mut libc::c_void,
) {
    // SAFETY: Async-signal-safe mock of Android `debuggerd_signal_handler` verifying it
    // receives the exact original `si_syscall`, writes a marker byte, and returns without
    // killing (proving our handler still guarantees `SIGSYS` termination afterward).
    unsafe {
        if CHAIN_PATH_LEN.load(Ordering::Acquire) == 0 || info.is_null() {
            return;
        }
        let s = &*(info.cast::<TestSigsysInfo>());
        let mode: libc::c_uint = 0o600;
        let fd = libc::openat(
            libc::AT_FDCWD,
            (*CHAIN_PATH_BUF.0.get()).as_ptr().cast::<libc::c_char>(),
            libc::O_WRONLY | libc::O_CREAT | libc::O_TRUNC | libc::O_CLOEXEC,
            mode,
        );
        if fd >= 0 {
            let marker: &[u8] = if i64::from(s.syscall) == libc::SYS_bpf {
                b"chained_ok\n"
            } else {
                b"chained_bad\n"
            };
            let _ = libc::write(fd, marker.as_ptr().cast::<libc::c_void>(), marker.len());
            let _ = libc::close(fd);
        }
    }
}

#[test]
fn sigsys_forensic_handler_chains_previous_siginfo_handler_and_still_terminates(
) -> Result<(), String> {
    let trap_path = unique_temp_path("chain_trap");
    let chain_path = unique_temp_path("chain_prev");
    let _ = std::fs::remove_file(&trap_path);
    let _ = std::fs::remove_file(&chain_path);
    let trap_str = trap_path.to_str().ok_or("non-utf8 trap path")?.to_owned();
    let chain_str = chain_path.to_str().ok_or("non-utf8 chain path")?.to_owned();

    let outcome = run_in_fork(|| {
        // SAFETY: Child-only setup installing a mock prior `SA_SIGINFO` `SIGSYS` handler
        // (analogous to Android's `debuggerd_signal_handler`) before `ma_seccomp` installs.
        unsafe {
            let bytes = chain_str.as_bytes();
            let dst = &mut *CHAIN_PATH_BUF.0.get();
            dst.fill(0);
            if let Some(prefix) = dst.get_mut(..bytes.len()) {
                prefix.copy_from_slice(bytes);
            }
            if let Some(nul) = dst.get_mut(bytes.len()) {
                *nul = 0;
            }
            CHAIN_PATH_LEN.store(bytes.len(), Ordering::Release);

            let mut prev_act: libc::sigaction = core::mem::zeroed();
            prev_act.sa_sigaction = mock_debuggerd_handler as *const () as libc::sighandler_t;
            prev_act.sa_flags = libc::SA_SIGINFO;
            let _ = libc::sigemptyset(core::ptr::addr_of_mut!(prev_act.sa_mask));
            if libc::sigaction(libc::SIGSYS, core::ptr::addr_of!(prev_act), core::ptr::null_mut())
                != 0
            {
                libc::_exit(90);
            }
        }

        if install_program_with_trap_unchecked(
            SeccompProfile::App(PolicyFlags::OFFLINE),
            Some(&trap_str),
        )
        .is_err()
        {
            // SAFETY: Distinct failure code.
            unsafe { libc::_exit(91) };
        }
        // SAFETY: Intentionally invoking disallowed `SYS_bpf`.
        unsafe {
            let _ = libc::syscall(libc::SYS_bpf, 0, 0, 0);
            libc::_exit(77);
        }
    })?;

    let trap_content = std::fs::read_to_string(&trap_path)
        .map_err(|e| format!("forensic file missing at {}: {e}", trap_path.display()))?;
    let chain_content = std::fs::read_to_string(&chain_path)
        .map_err(|e| format!("chained handler output missing at {}: {e}", chain_path.display()))?;
    let _ = std::fs::remove_file(&trap_path);
    let _ = std::fs::remove_file(&chain_path);

    assert_eq!(outcome, ChildExit::Signaled(libc::SIGSYS));
    assert!(trap_content.contains(&format!("syscall={}", libc::SYS_bpf)));
    assert_eq!(chain_content, "chained_ok\n");
    Ok(())
}

#[test]
fn kill_on_violation_mode_skips_sigsys_handler_and_kills_immediately() -> Result<(), String> {
    let trap_path = unique_temp_path("kill_mode");
    let _ = std::fs::remove_file(&trap_path);
    let path_str = trap_path.to_str().ok_or("non-utf8 temp path")?.to_owned();
    let kill_flags = PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION);

    let outcome = run_in_fork(|| {
        if install_program_with_trap_unchecked(SeccompProfile::App(kill_flags), Some(&path_str))
            .is_err()
        {
            // SAFETY: Distinct failure code.
            unsafe { libc::_exit(91) };
        }
        // SAFETY: Intentionally invoking disallowed `SYS_bpf` under `KILL_PROCESS` mode.
        unsafe {
            let _ = libc::syscall(libc::SYS_bpf, 0, 0, 0);
            libc::_exit(77);
        }
    })?;

    assert_eq!(outcome, ChildExit::Signaled(libc::SIGSYS));
    assert!(
        !trap_path.exists(),
        "KILL_ON_VIOLATION must not register SIGSYS trap recorder or write a trap file"
    );
    Ok(())
}
