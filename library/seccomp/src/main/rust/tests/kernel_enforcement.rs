#![allow(unsafe_code)]
//! Layer 2 verification: real Linux kernel seccomp-BPF enforcement proof.
//!
//! Forks isolated child processes, installs the actual compiled BPF filter via
//! `seccomp(SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &prog)`, and
//! asserts:
//! - allowed syscalls execute normally (`exit 0`)
//! - disallowed syscalls and forbidden arguments are killed by the kernel with `SIGSYS`
//! - `SECCOMP_FILTER_FLAG_TSYNC` atomically enforces the filter on threads that
//!   already existed before installation.

#![cfg(target_os = "linux")]

use ma_seccomp::policy::{AF_BLUETOOTH, AF_INET, AF_INET6, AF_NETLINK, AF_UNIX, CLONE_NEWUSER};
use ma_seccomp::{
    compile_filter, install_current_process, install_program_unchecked_once, DenyAction,
    InstallOutcome, PolicyFlags, SeccompArch, SeccompProfile,
};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

const AF_PACKET: libc::c_int = 17;
const AF_ALG: libc::c_int = 38;
const AF_VSOCK: libc::c_int = 40;
const AF_QIPCRTR: libc::c_int = 42;
const TIOCSTI: libc::c_ulong = 0x5412;

#[derive(Debug, PartialEq, Eq)]
enum ChildExit {
    Exited(i32),
    Signaled(i32),
}

fn run_in_fork<F: FnOnce()>(child_fn: F) -> Result<ChildExit, String> {
    // SAFETY: Single-threaded fork inside each test function (or dedicated child
    // that immediately installs seccomp and calls `_exit`).
    let pid = unsafe { libc::fork() };
    if pid < 0 {
        return Err(format!("fork failed: {}", std::io::Error::last_os_error()));
    }
    if pid == 0 {
        child_fn();
        // SAFETY: `_exit` terminates the child immediately without running parent destructors.
        unsafe { libc::_exit(0) };
    }

    let mut status: libc::c_int = 0;
    loop {
        // SAFETY: Waiting on the valid child `pid` we just forked.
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
        Err(format!("unexpected child wait status: 0x{status:x}"))
    }
}

fn install_in_child(profile: SeccompProfile) {
    let Some(arch) = SeccompArch::current_target() else {
        // SAFETY: Child abort with distinct status code.
        unsafe { libc::_exit(91) };
    };
    let Ok(prog) = compile_filter(arch, profile) else {
        // SAFETY: Child abort with distinct status code.
        unsafe { libc::_exit(92) };
    };
    if install_program_unchecked_once(&prog).is_err() {
        // SAFETY: Child abort with distinct status code.
        unsafe { libc::_exit(93) };
    }
}

#[test]
fn kernel_allows_permitted_syscalls_under_offline_and_network_profiles() -> Result<(), String> {
    let exit_offline = run_in_fork(|| {
        install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
        // SAFETY: Calling allowed basic Linux syscalls (`getpid`, `clock_gettime`, `mmap`/`munmap`, `socket(AF_UNIX)`).
        unsafe {
            let pid = libc::getpid();
            if pid <= 0 {
                libc::_exit(10);
            }
            let mut ts = libc::timespec { tv_sec: 0, tv_nsec: 0 };
            if libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut ts) != 0 {
                libc::_exit(11);
            }
            let ptr = libc::mmap(
                core::ptr::null_mut(),
                4096,
                libc::PROT_READ | libc::PROT_WRITE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                -1,
                0,
            );
            if ptr == libc::MAP_FAILED {
                libc::_exit(12);
            }
            if libc::munmap(ptr, 4096) != 0 {
                libc::_exit(13);
            }
            let fd = libc::socket(AF_UNIX as libc::c_int, libc::SOCK_STREAM, 0);
            if fd < 0 {
                libc::_exit(14);
            }
            let _ = libc::close(fd);

            let mut sv = [-1i32; 2];
            if libc::socketpair(AF_UNIX as libc::c_int, libc::SOCK_STREAM, 0, sv.as_mut_ptr()) != 0
            {
                libc::_exit(15);
            }
            let _ = libc::close(sv[0]);
            let _ = libc::close(sv[1]);
        }
    })?;
    assert_eq!(exit_offline, ChildExit::Exited(0));

    let exit_net = run_in_fork(|| {
        let flags = PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET);
        install_in_child(SeccompProfile::App(flags));
        // SAFETY: Calling allowed network socket domains under ALLOW_NET profile.
        unsafe {
            for &domain in &[AF_UNIX, AF_INET, AF_INET6, AF_NETLINK] {
                let ty = if domain == AF_NETLINK { libc::SOCK_RAW } else { libc::SOCK_DGRAM };
                let fd = libc::socket(domain as libc::c_int, ty, 0);
                if fd >= 0 {
                    let _ = libc::close(fd);
                }
            }
        }
    })?;
    assert_eq!(exit_net, ChildExit::Exited(0));
    Ok(())
}

fn assert_enosys(rc: libc::c_long, code: i32) {
    if rc != -1 || std::io::Error::last_os_error().raw_os_error() != Some(libc::ENOSYS) {
        // SAFETY: Child failure exit with distinct code per probe.
        unsafe { libc::_exit(code) };
    }
}

#[test]
fn kernel_soft_denies_cold_path_probes_with_enosys() -> Result<(), String> {
    let profiles = [
        SeccompProfile::App(PolicyFlags::OFFLINE),
        SeccompProfile::App(PolicyFlags::from_bits_truncate(
            PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH | PolicyFlags::KILL_ON_VIOLATION,
        )),
    ];

    for profile in profiles {
        let outcome = run_in_fork(|| {
            install_in_child(profile);
            // SAFETY: Intentionally invoking soft-denied cold-path probe syscalls with
            // invalid arguments (which would return EBADF/EFAULT if kernel ran them).
            // Receiving ENOSYS proves seccomp intercepted them before kernel execution.
            unsafe {
                let empty = b"\0";
                assert_enosys(libc::syscall(libc::SYS_fchown, -1, 0, 0), 30);
                assert_enosys(libc::syscall(libc::SYS_process_vm_readv, 0, 0, 0, 0, 0, 0), 31);
                assert_enosys(libc::syscall(libc::SYS_mincore, 0, 0, 0), 32);
                assert_enosys(libc::syscall(libc::SYS_capset, 0, 0), 33);
                assert_enosys(libc::syscall(libc::SYS_splice, -1, 0, -1, 0, 0, 0), 34);
                assert_enosys(
                    libc::syscall(libc::SYS_getxattr, empty.as_ptr(), empty.as_ptr(), 0, 0),
                    35,
                );
                assert_enosys(
                    libc::syscall(libc::SYS_lgetxattr, empty.as_ptr(), empty.as_ptr(), 0, 0),
                    36,
                );
                assert_enosys(libc::syscall(libc::SYS_fgetxattr, -1, empty.as_ptr(), 0, 0), 37);
                assert_enosys(
                    libc::syscall(libc::SYS_setxattr, empty.as_ptr(), empty.as_ptr(), 0, 0, 0),
                    38,
                );
                assert_enosys(
                    libc::syscall(libc::SYS_lsetxattr, empty.as_ptr(), empty.as_ptr(), 0, 0, 0),
                    39,
                );
                assert_enosys(libc::syscall(libc::SYS_fsetxattr, -1, empty.as_ptr(), 0, 0, 0), 40);
                assert_enosys(libc::syscall(libc::SYS_listxattr, empty.as_ptr(), 0, 0), 41);
                assert_enosys(libc::syscall(libc::SYS_llistxattr, empty.as_ptr(), 0, 0), 42);
                assert_enosys(libc::syscall(libc::SYS_flistxattr, -1, 0, 0), 43);
                assert_enosys(
                    libc::syscall(libc::SYS_removexattr, empty.as_ptr(), empty.as_ptr()),
                    44,
                );
                assert_enosys(
                    libc::syscall(libc::SYS_lremovexattr, empty.as_ptr(), empty.as_ptr()),
                    45,
                );
                assert_enosys(libc::syscall(libc::SYS_fremovexattr, -1, empty.as_ptr()), 46);
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Exited(0),
            "all soft-denied cold-path probes must return -1/ENOSYS without SIGSYS under {profile:?}"
        );
    }
    Ok(())
}

#[test]
fn kernel_kills_disallowed_high_risk_syscalls_with_sigsys() -> Result<(), String> {
    let cases: &[(&str, fn())] = &[
        ("bpf", || {
            // SAFETY: Intentionally invoking disallowed `SYS_bpf` to prove kernel SIGSYS kill.
            unsafe {
                let _ = libc::syscall(libc::SYS_bpf, 0, 0, 0);
            }
        }),
        ("unshare", || {
            // SAFETY: Intentionally invoking disallowed `SYS_unshare` to prove kernel SIGSYS kill.
            unsafe {
                let _ = libc::syscall(libc::SYS_unshare, CLONE_NEWUSER);
            }
        }),
        ("ptrace", || {
            // SAFETY: Intentionally invoking disallowed `SYS_ptrace` to prove kernel SIGSYS kill.
            unsafe {
                let _ = libc::syscall(libc::SYS_ptrace, 0, 0, 0, 0);
            }
        }),
        ("perf_event_open", || {
            // SAFETY: Intentionally invoking disallowed `SYS_perf_event_open`.
            unsafe {
                let _ = libc::syscall(libc::SYS_perf_event_open, 0, 0, -1, -1, 0);
            }
        }),
        ("io_uring_setup", || {
            // SAFETY: Intentionally invoking disallowed `SYS_io_uring_setup`.
            unsafe {
                let _ = libc::syscall(libc::SYS_io_uring_setup, 1, 0);
            }
        }),
        ("process_vm_writev", || {
            // SAFETY: Intentionally invoking disallowed `SYS_process_vm_writev`.
            unsafe {
                let _ = libc::syscall(libc::SYS_process_vm_writev, 0, 0, 0, 0, 0, 0);
            }
        }),
        ("setns", || {
            // SAFETY: Intentionally invoking disallowed `SYS_setns`.
            unsafe {
                let _ = libc::syscall(libc::SYS_setns, -1, 0);
            }
        }),
        ("keyctl", || {
            // SAFETY: Intentionally invoking disallowed `SYS_keyctl`.
            unsafe {
                let _ = libc::syscall(libc::SYS_keyctl, 0, 0, 0, 0, 0);
            }
        }),
        ("execveat", || {
            // SAFETY: Intentionally invoking disallowed `SYS_execveat`.
            unsafe {
                let _ = libc::syscall(libc::SYS_execveat, -1, 0, 0, 0, 0);
            }
        }),
    ];

    let net_bt =
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH);
    for &(name, invoke) in cases {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(net_bt));
            invoke();
            // SAFETY: Reachable only if kernel failed to block the syscall.
            unsafe { libc::_exit(77) };
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "disallowed syscall `{name}` must be killed with SIGSYS by the Linux kernel"
        );
    }
    Ok(())
}

fn assert_errno(rc: libc::c_long, expected_errno: i32, code: i32) {
    if rc != -1 || std::io::Error::last_os_error().raw_os_error() != Some(expected_errno) {
        // SAFETY: Child failure exit with distinct code per probe.
        unsafe { libc::_exit(code) };
    }
}

#[test]
fn kernel_enforces_socket_domain_and_clone_namespace_restrictions() -> Result<(), String> {
    // Offline profile must return -1 / EAFNOSUPPORT (not SIGSYS) for AF_INET, AF_INET6,
    // AF_NETLINK, AF_PACKET, AF_BLUETOOTH, AF_VSOCK, and AF_QIPCRTR, and for non-AF_UNIX
    // socketpair().
    for &(label, domain) in &[
        ("offline AF_INET", AF_INET as libc::c_int),
        ("offline AF_INET6", AF_INET6 as libc::c_int),
        ("offline AF_NETLINK", AF_NETLINK as libc::c_int),
        ("offline AF_PACKET", AF_PACKET),
        ("offline AF_BLUETOOTH", AF_BLUETOOTH as libc::c_int),
        ("offline AF_VSOCK", AF_VSOCK),
        ("offline AF_QIPCRTR", AF_QIPCRTR),
    ] {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
            // SAFETY: Calling disallowed socket/socketpair domain under Offline profile;
            // EAFNOSUPPORT proves seccomp blocked socket creation without SIGSYS.
            unsafe {
                assert_errno(
                    libc::syscall(libc::SYS_socket, domain, libc::SOCK_DGRAM, 0),
                    libc::EAFNOSUPPORT,
                    50,
                );
                let mut sv = [-1i32; 2];
                assert_errno(
                    libc::syscall(
                        libc::SYS_socketpair,
                        domain,
                        libc::SOCK_STREAM,
                        0,
                        sv.as_mut_ptr(),
                    ),
                    libc::EAFNOSUPPORT,
                    51,
                );
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Exited(0),
            "{label} must return -1/EAFNOSUPPORT without SIGSYS"
        );
    }

    // Network profile (no BT) must return -1 / EAFNOSUPPORT for AF_PACKET, AF_ALG,
    // AF_VSOCK, AF_QIPCRTR, and AF_BLUETOOTH.
    let net_only = PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET);
    for &(label, domain) in &[
        ("net AF_PACKET", AF_PACKET),
        ("net AF_ALG", AF_ALG),
        ("net AF_VSOCK", AF_VSOCK),
        ("net AF_QIPCRTR", AF_QIPCRTR),
        ("net AF_BLUETOOTH", AF_BLUETOOTH as libc::c_int),
    ] {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(net_only));
            // SAFETY: Calling disallowed socket domain under ALLOW_NET profile.
            unsafe {
                assert_errno(
                    libc::syscall(libc::SYS_socket, domain, libc::SOCK_RAW, 0),
                    libc::EAFNOSUPPORT,
                    52,
                );
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Exited(0),
            "{label} must return -1/EAFNOSUPPORT without SIGSYS"
        );
    }

    // clone(CLONE_NEWUSER) must be killed with SIGSYS even under ALLOW_NET.
    let clone_outcome = run_in_fork(|| {
        install_in_child(SeccompProfile::App(net_only));
        // SAFETY: Intentionally invoking `clone` with `CLONE_NEWUSER` namespace flag.
        unsafe {
            let _ = libc::syscall(
                libc::SYS_clone,
                libc::c_ulong::from(CLONE_NEWUSER) | libc::SIGCHLD as libc::c_ulong,
                0usize,
                0usize,
                0usize,
                0usize,
            );
            libc::_exit(77);
        }
    })?;
    assert_eq!(
        clone_outcome,
        ChildExit::Signaled(libc::SIGSYS),
        "clone(CLONE_NEWUSER) must be killed with SIGSYS"
    );

    // KILL_ON_VIOLATION (SECCOMP_RET_KILL_PROCESS) must terminate with SIGSYS.
    let kill_flags = PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION);
    let kill_outcome = run_in_fork(|| {
        install_in_child(SeccompProfile::App(kill_flags));
        // SAFETY: Intentionally invoking disallowed `SYS_bpf` under KILL_PROCESS mode.
        unsafe {
            let _ = libc::syscall(libc::SYS_bpf, 0, 0, 0);
            libc::_exit(77);
        }
    })?;
    assert_eq!(kill_outcome, ChildExit::Signaled(libc::SIGSYS));
    Ok(())
}

#[test]
fn kernel_enforces_isolated_worker_restrictions() -> Result<(), String> {
    // Allowed: getpid + non-exec mmap + non-exec mprotect.
    let ok = run_in_fork(|| {
        install_in_child(SeccompProfile::IsolatedWorker(DenyAction::Trap));
        // SAFETY: Allowed IsolatedWorker syscalls without PROT_EXEC.
        unsafe {
            let _ = libc::getpid();
            let ptr = libc::mmap(
                core::ptr::null_mut(),
                4096,
                libc::PROT_READ | libc::PROT_WRITE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                -1,
                0,
            );
            if ptr == libc::MAP_FAILED {
                libc::_exit(20);
            }
            if libc::mprotect(ptr, 4096, libc::PROT_READ) != 0 {
                libc::_exit(21);
            }
            let _ = libc::munmap(ptr, 4096);
        }
    })?;
    assert_eq!(ok, ChildExit::Exited(0));

    // Denied: openat, socket(AF_UNIX), mmap(PROT_EXEC), mprotect(PROT_EXEC), non-Binder ioctl.
    let blocked: &[(&str, fn())] = &[
        ("openat", || {
            // SAFETY: Intentionally invoking disallowed `SYS_openat` under IsolatedWorker.
            unsafe {
                let path = b"/dev/null\0";
                let _ =
                    libc::syscall(libc::SYS_openat, libc::AT_FDCWD, path.as_ptr(), libc::O_RDONLY);
            }
        }),
        ("socket(AF_UNIX)", || {
            // SAFETY: Intentionally invoking disallowed `SYS_socket` under IsolatedWorker.
            unsafe {
                let _ = libc::syscall(libc::SYS_socket, AF_UNIX, libc::SOCK_STREAM, 0);
            }
        }),
        ("mmap(PROT_EXEC)", || {
            // SAFETY: Intentionally requesting PROT_EXEC under IsolatedWorker.
            unsafe {
                let _ = libc::mmap(
                    core::ptr::null_mut(),
                    4096,
                    libc::PROT_READ | libc::PROT_EXEC,
                    libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                    -1,
                    0,
                );
            }
        }),
        ("mprotect(PROT_EXEC)", || {
            // SAFETY: Mapping RW then requesting PROT_EXEC via mprotect under IsolatedWorker.
            unsafe {
                let ptr = libc::mmap(
                    core::ptr::null_mut(),
                    4096,
                    libc::PROT_READ | libc::PROT_WRITE,
                    libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                    -1,
                    0,
                );
                if ptr != libc::MAP_FAILED {
                    let _ = libc::mprotect(ptr, 4096, libc::PROT_READ | libc::PROT_EXEC);
                }
            }
        }),
        ("ioctl(TIOCSTI)", || {
            // SAFETY: Intentionally invoking non-Binder ioctl under IsolatedWorker.
            unsafe {
                let _ = libc::syscall(libc::SYS_ioctl, 0, TIOCSTI, 0);
            }
        }),
        ("fchown", || {
            // SAFETY: IsolatedWorker must hard-deny fchown with SIGSYS (no ENOSYS soft-deny).
            unsafe {
                let _ = libc::syscall(libc::SYS_fchown, -1, 0, 0);
            }
        }),
        ("process_vm_readv", || {
            // SAFETY: IsolatedWorker must hard-deny process_vm_readv with SIGSYS.
            unsafe {
                let _ = libc::syscall(libc::SYS_process_vm_readv, 0, 0, 0, 0, 0, 0);
            }
        }),
        ("splice", || {
            // SAFETY: IsolatedWorker must hard-deny splice with SIGSYS.
            unsafe {
                let _ = libc::syscall(libc::SYS_splice, -1, 0, -1, 0, 0, 0);
            }
        }),
        ("getxattr", || {
            // SAFETY: IsolatedWorker must hard-deny getxattr with SIGSYS.
            unsafe {
                let empty = b"\0";
                let _ = libc::syscall(libc::SYS_getxattr, empty.as_ptr(), empty.as_ptr(), 0, 0);
            }
        }),
        ("clone3", || {
            // SAFETY: IsolatedWorker must hard-deny clone3 with SIGSYS (no ENOSYS soft-deny).
            unsafe {
                let _ = libc::syscall(libc::SYS_clone3, 0usize, 0usize);
            }
        }),
        ("mlock", || {
            // SAFETY: IsolatedWorker must hard-deny mlock with SIGSYS (no ENOSYS soft-deny).
            unsafe {
                let _ = libc::syscall(libc::SYS_mlock, 0usize, 0usize);
            }
        }),
        ("bind", || {
            // SAFETY: IsolatedWorker must hard-deny bind with SIGSYS (no EACCES soft-deny).
            unsafe {
                let _ = libc::syscall(libc::SYS_bind, -1, 0usize, 0usize);
            }
        }),
        ("accept", || {
            // SAFETY: IsolatedWorker must hard-deny accept with SIGSYS.
            unsafe {
                let _ = libc::syscall(libc::SYS_accept, -1, 0usize, 0usize);
            }
        }),
        ("kcmp", || {
            // SAFETY: IsolatedWorker must hard-deny kcmp with SIGSYS (no ENOSYS fallback).
            unsafe {
                let _ = libc::syscall(libc::SYS_kcmp, 0, 0, 0, 0, 0);
            }
        }),
        ("rseq", || {
            // SAFETY: IsolatedWorker must hard-deny rseq with SIGSYS (no ENOSYS fallback).
            unsafe {
                let _ = libc::syscall(libc::SYS_rseq, 0usize, 0, 0, 0);
            }
        }),
        ("future_syscall_500", || {
            // SAFETY: IsolatedWorker must hard-deny future unlisted syscalls with SIGSYS.
            unsafe {
                let _ = libc::syscall(500);
            }
        }),
    ];

    for &(label, invoke) in blocked {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::IsolatedWorker(DenyAction::Trap));
            invoke();
            // SAFETY: Reachable only if kernel failed to block the syscall.
            unsafe { libc::_exit(77) };
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "IsolatedWorker must kill `{label}` with SIGSYS"
        );
    }
    Ok(())
}

#[test]
fn kernel_tsync_propagates_filter_to_preexisting_thread_and_is_idempotent() -> Result<(), String> {
    let outcome = run_in_fork(|| {
        let ready = Arc::new(AtomicBool::new(false));
        let armed = Arc::new(AtomicBool::new(false));

        let ready_bg = Arc::clone(&ready);
        let armed_bg = Arc::clone(&armed);

        // Spawn background thread BEFORE seccomp installation.
        let handle = std::thread::spawn(move || {
            ready_bg.store(true, Ordering::Release);
            while !armed_bg.load(Ordering::Acquire) {
                core::hint::spin_loop();
            }
            // SAFETY: First call an allowed syscall (`getpid`), then invoke disallowed `SYS_bpf`.
            unsafe {
                let _ = libc::getpid();
                let _ = libc::syscall(libc::SYS_bpf, 0, 0, 0);
            }
        });

        while !ready.load(Ordering::Acquire) {
            core::hint::spin_loop();
        }

        // Install via `install_current_process` (uses TSYNC + process-wide Once guard).
        let first = install_current_process(SeccompProfile::App(PolicyFlags::OFFLINE));
        if !matches!(first, Ok(InstallOutcome::Installed { .. })) {
            // SAFETY: Distinct failure exit code if first install did not succeed.
            unsafe { libc::_exit(81) };
        }
        // Second call must be an idempotent AlreadyInstalled no-op.
        let second = install_current_process(SeccompProfile::App(PolicyFlags::OFFLINE));
        if second != Ok(InstallOutcome::AlreadyInstalled) {
            // SAFETY: Distinct failure exit code if idempotency guard failed.
            unsafe { libc::_exit(82) };
        }

        // Release pre-existing thread to execute disallowed syscall; TSYNC must kill it with SIGSYS.
        armed.store(true, Ordering::Release);
        let _ = handle.join();
        // SAFETY: Reachable only if TSYNC failed to propagate filter to background thread.
        unsafe { libc::_exit(77) };
    })?;

    assert_eq!(
        outcome,
        ChildExit::Signaled(libc::SIGSYS),
        "TSYNC must propagate seccomp filter to pre-existing background threads"
    );
    Ok(())
}
