#![allow(unsafe_code)]
//! Layer 2 verification for seccomp tightenings on the real Linux kernel:
//! 1. `prctl(option, ...)` opcode allowlist (`ALLOW` vs `errno == EINVAL`, no `SIGSYS`)
//! 2. Unlisted OEM/AOSP/future syscalls (`kcmp`, `rseq`, `set_robust_list`, `futex_waitv`,
//!    `pkey_alloc`, `map_shadow_stack`, `cachestat`, `lsm_get_self_attr`, `clone3`,
//!    `mlock`/`munlock`, `ioprio_*`, `sched_setparam`/`sched_setattr`, `pidfd_*`, `landlock_*`,
//!    `fchownat`, `*xattrat`, `sync`/`syncfs`, `setpgid`, `vmsplice`/`tee`, `io_*`, `userfaultfd`,
//!    `sendfile`, `copy_file_range`, `sched_setscheduler`, `setsid`, and future Android 18+
//!    syscalls `500`/`999`) -> `ENOSYS` in `App` (`SIGSYS` in `IsolatedWorker`)
//! 3. Offline socket syscall trim (`bind`/`listen`/`accept`/`accept4`/`recvmmsg`/`sendmmsg` and
//!    addressed `recvfrom`/`sendto` -> `errno == EACCES`; connected `recv`/`send` and
//!    `ALLOW_NET`/`ALLOW_BLUETOOTH` -> ok)
//! 4. Exploit-only syscalls (`bpf`, `ptrace`, `unshare`, `setns`, `process_vm_writev`,
//!    `execveat`, `keyctl`, `io_uring_setup`, `mount`, `mknodat`, etc.) -> `SIGSYS`
//! 5. `ioctl(2)` command/capability filter: denied `App` ioctls -> `errno == ENOTTY` (no `SIGSYS`,
//!    intercepted before kernel `EBADF`); `IsolatedWorker` non-Binder ioctls -> `SIGSYS`.

#![cfg(target_os = "linux")]

use ma_seccomp::ioctl::{IOCTL_FIBMAP, IOCTL_TIOCLINUX, IOCTL_TIOCSTI};
use ma_seccomp::policy::{AF_UNIX, PR_GET_DUMPABLE, PR_GET_NAME, PR_GET_NO_NEW_PRIVS};
use ma_seccomp::{
    compile_filter, install_program_unchecked_once, DenyAction, PolicyFlags, SeccompArch,
    SeccompProfile,
};

const PR_SET_KEEPCAPS: libc::c_int = 8;
const PR_GET_TIMERSLACK: libc::c_int = 30;
const PR_SET_MM: libc::c_int = 35;
const PR_GET_AUXV: libc::c_int = 0x4155_5856;

#[derive(Debug, PartialEq, Eq)]
enum ChildExit {
    Exited(i32),
    Signaled(i32),
}

fn run_in_fork<F: FnOnce()>(child_fn: F) -> Result<ChildExit, String> {
    // SAFETY: Single-threaded fork inside each test; child immediately installs seccomp and `_exit`s.
    let pid = unsafe { libc::fork() };
    if pid < 0 {
        return Err(format!("fork failed: {}", std::io::Error::last_os_error()));
    }
    if pid == 0 {
        child_fn();
        // SAFETY: Immediate child exit without running parent destructors.
        unsafe { libc::_exit(0) };
    }
    let mut status: libc::c_int = 0;
    loop {
        // SAFETY: Waiting on the valid child pid we just forked.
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

fn install_in_child(profile: SeccompProfile) {
    let Some(arch) = SeccompArch::current_target() else {
        // SAFETY: Distinct failure code.
        unsafe { libc::_exit(91) };
    };
    let Ok(prog) = compile_filter(arch, profile) else {
        // SAFETY: Distinct failure code.
        unsafe { libc::_exit(92) };
    };
    if install_program_unchecked_once(&prog).is_err() {
        // SAFETY: Distinct failure code.
        unsafe { libc::_exit(93) };
    }
}

fn assert_errno(rc: libc::c_long, expected_errno: i32, exit_code: i32) {
    if rc != -1 || std::io::Error::last_os_error().raw_os_error() != Some(expected_errno) {
        // SAFETY: Distinct failure code per check.
        unsafe { libc::_exit(exit_code) };
    }
}

#[test]
fn kernel_prctl_allows_listed_ops_and_returns_einval_for_unlisted() -> Result<(), String> {
    let outcome = run_in_fork(|| {
        install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
        // SAFETY: Invoking allowed and disallowed prctl options under the active seccomp filter.
        unsafe {
            let mut name = [0u8; 16];
            if libc::prctl(PR_GET_NAME as libc::c_int, name.as_mut_ptr(), 0, 0, 0) != 0 {
                libc::_exit(10);
            }
            if libc::prctl(PR_GET_DUMPABLE as libc::c_int, 0, 0, 0, 0) < 0 {
                libc::_exit(11);
            }
            if libc::prctl(PR_GET_NO_NEW_PRIVS as libc::c_int, 0, 0, 0, 0) != 1 {
                libc::_exit(12);
            }

            // Unlisted options MUST return -1 / EINVAL without raising SIGSYS.
            assert_errno(
                libc::c_long::from(libc::prctl(PR_SET_KEEPCAPS, 1, 0, 0, 0)),
                libc::EINVAL,
                20,
            );
            assert_errno(libc::c_long::from(libc::prctl(PR_SET_MM, 0, 0, 0, 0)), libc::EINVAL, 21);
            assert_errno(
                libc::c_long::from(libc::prctl(PR_GET_TIMERSLACK, 0, 0, 0, 0)),
                libc::EINVAL,
                22,
            );
            assert_errno(
                libc::c_long::from(libc::prctl(PR_GET_AUXV, 0, 0, 0, 0)),
                libc::EINVAL,
                23,
            );
        }
    })?;
    assert_eq!(outcome, ChildExit::Exited(0));
    Ok(())
}

#[test]
fn kernel_soft_denies_aosp_probe_and_fallback_syscalls_with_enosys() -> Result<(), String> {
    #[cfg(target_arch = "x86_64")]
    const SYS_IO_PGETEVENTS: libc::c_long = 333;
    #[cfg(target_arch = "aarch64")]
    const SYS_IO_PGETEVENTS: libc::c_long = 292;
    #[cfg(target_arch = "arm")]
    const SYS_IO_PGETEVENTS: libc::c_long = 399;
    const SYS_FUTEX_WAITV: libc::c_long = 449;
    const SYS_CACHESTAT: libc::c_long = 451;
    const SYS_MAP_SHADOW_STACK: libc::c_long = 453;
    const SYS_LSM_GET_SELF_ATTR: libc::c_long = 459;
    const SYS_SETXATTRAT: libc::c_long = 463;
    const SYS_GETXATTRAT: libc::c_long = 464;
    const SYS_LISTXATTRAT: libc::c_long = 465;
    const SYS_REMOVEXATTRAT: libc::c_long = 466;
    const SYS_FUTURE_500: libc::c_long = 500;
    const SYS_FUTURE_999: libc::c_long = 999;

    for flags in
        [PolicyFlags::OFFLINE, PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION)]
    {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(flags));
            // SAFETY: Calling unlisted OEM/AOSP/future syscalls with arguments that would return
            // EBADF/EINVAL/EFAULT/EPERM if executed by the kernel; receiving ENOSYS
            // proves seccomp intercepted them before kernel execution without SIGSYS.
            unsafe {
                assert_errno(libc::syscall(libc::SYS_kcmp, 0, 0, 0, 0, 0), libc::ENOSYS, 21);
                assert_errno(libc::syscall(libc::SYS_rseq, 0usize, 0, 0, 0), libc::ENOSYS, 22);
                assert_errno(
                    libc::syscall(libc::SYS_set_robust_list, 0usize, 0usize),
                    libc::ENOSYS,
                    23,
                );
                assert_errno(
                    libc::syscall(SYS_FUTEX_WAITV, 0usize, 0, 0, 0usize, 0),
                    libc::ENOSYS,
                    24,
                );
                assert_errno(libc::syscall(libc::SYS_pkey_alloc, 0, 0), libc::ENOSYS, 25);
                assert_errno(
                    libc::syscall(SYS_MAP_SHADOW_STACK, 0usize, 0usize, 0),
                    libc::ENOSYS,
                    26,
                );
                assert_errno(libc::syscall(SYS_CACHESTAT, -1, 0usize, 0usize, 0), libc::ENOSYS, 27);
                assert_errno(
                    libc::syscall(SYS_LSM_GET_SELF_ATTR, 0, 0usize, 0usize, 0),
                    libc::ENOSYS,
                    28,
                );
                assert_errno(libc::syscall(SYS_FUTURE_500), libc::ENOSYS, 29);
                assert_errno(libc::syscall(SYS_FUTURE_999), libc::ENOSYS, 67);
                assert_errno(libc::syscall(libc::SYS_userfaultfd, 0), libc::ENOSYS, 30);
                assert_errno(libc::syscall(libc::SYS_sendfile, -1, -1, 0, 0), libc::ENOSYS, 31);
                assert_errno(
                    libc::syscall(libc::SYS_copy_file_range, -1, 0, -1, 0, 0, 0),
                    libc::ENOSYS,
                    32,
                );
                assert_errno(
                    libc::syscall(libc::SYS_sched_setscheduler, 0, 0, 0),
                    libc::ENOSYS,
                    33,
                );
                assert_errno(libc::syscall(libc::SYS_setsid), libc::ENOSYS, 34);
                assert_errno(libc::syscall(libc::SYS_clone3, 0usize, 0usize), libc::ENOSYS, 35);
                assert_errno(libc::syscall(libc::SYS_ioprio_set, 0, 0, 0), libc::ENOSYS, 36);
                assert_errno(libc::syscall(libc::SYS_ioprio_get, 0, 0), libc::ENOSYS, 37);
                assert_errno(libc::syscall(libc::SYS_sched_setparam, 0, 0usize), libc::ENOSYS, 38);
                assert_errno(
                    libc::syscall(libc::SYS_sched_setattr, 0, 0usize, 0),
                    libc::ENOSYS,
                    39,
                );
                assert_errno(libc::syscall(libc::SYS_mlock, 0usize, 0usize), libc::ENOSYS, 40);
                assert_errno(libc::syscall(libc::SYS_munlock, 0usize, 0usize), libc::ENOSYS, 41);
                assert_errno(libc::syscall(libc::SYS_mlock2, 0usize, 0usize, 0), libc::ENOSYS, 42);
                assert_errno(libc::syscall(libc::SYS_mlockall, 0), libc::ENOSYS, 43);
                assert_errno(libc::syscall(libc::SYS_munlockall), libc::ENOSYS, 44);
                assert_errno(libc::syscall(libc::SYS_pidfd_open, 0, 0), libc::ENOSYS, 45);
                assert_errno(
                    libc::syscall(libc::SYS_pidfd_send_signal, -1, 0, 0usize, 0),
                    libc::ENOSYS,
                    46,
                );
                assert_errno(libc::syscall(libc::SYS_pidfd_getfd, -1, -1, 0), libc::ENOSYS, 47);
                assert_errno(
                    libc::syscall(libc::SYS_landlock_create_ruleset, 0usize, 0usize, 0),
                    libc::ENOSYS,
                    48,
                );
                assert_errno(
                    libc::syscall(libc::SYS_landlock_add_rule, -1, 0, 0usize, 0),
                    libc::ENOSYS,
                    49,
                );
                assert_errno(
                    libc::syscall(libc::SYS_landlock_restrict_self, -1, 0),
                    libc::ENOSYS,
                    50,
                );
                assert_errno(
                    libc::syscall(libc::SYS_fchownat, -1, 0usize, 0, 0, 0),
                    libc::ENOSYS,
                    51,
                );
                assert_errno(libc::syscall(libc::SYS_sync), libc::ENOSYS, 52);
                assert_errno(libc::syscall(libc::SYS_syncfs, -1), libc::ENOSYS, 53);
                assert_errno(libc::syscall(libc::SYS_setpgid, 0, 0), libc::ENOSYS, 54);
                assert_errno(
                    libc::syscall(libc::SYS_vmsplice, -1, 0usize, 0usize, 0),
                    libc::ENOSYS,
                    55,
                );
                assert_errno(libc::syscall(libc::SYS_tee, -1, -1, 0usize, 0), libc::ENOSYS, 56);
                assert_errno(libc::syscall(libc::SYS_io_setup, 0, 0usize), libc::ENOSYS, 57);
                assert_errno(libc::syscall(libc::SYS_io_destroy, 0usize), libc::ENOSYS, 58);
                assert_errno(
                    libc::syscall(libc::SYS_io_submit, 0usize, 0, 0usize),
                    libc::ENOSYS,
                    59,
                );
                assert_errno(
                    libc::syscall(libc::SYS_io_cancel, 0usize, 0usize, 0usize),
                    libc::ENOSYS,
                    60,
                );
                assert_errno(
                    libc::syscall(libc::SYS_io_getevents, 0usize, 0, 0, 0usize, 0usize),
                    libc::ENOSYS,
                    61,
                );
                assert_errno(
                    libc::syscall(SYS_IO_PGETEVENTS, 0usize, 0, 0, 0usize, 0usize, 0usize),
                    libc::ENOSYS,
                    62,
                );
                assert_errno(
                    libc::syscall(SYS_SETXATTRAT, -1, 0usize, 0, 0usize, 0usize, 0usize),
                    libc::ENOSYS,
                    63,
                );
                assert_errno(
                    libc::syscall(SYS_GETXATTRAT, -1, 0usize, 0, 0usize, 0usize, 0usize),
                    libc::ENOSYS,
                    64,
                );
                assert_errno(
                    libc::syscall(SYS_LISTXATTRAT, -1, 0usize, 0, 0usize, 0usize),
                    libc::ENOSYS,
                    65,
                );
                assert_errno(
                    libc::syscall(SYS_REMOVEXATTRAT, -1, 0usize, 0, 0usize),
                    libc::ENOSYS,
                    66,
                );
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Exited(0),
            "all AOSP probe/fallback syscalls must return ENOSYS under App({flags:?})"
        );
    }

    // IsolatedWorker MUST still hard-deny these probes (and OEM/future syscalls) with SIGSYS.
    for &(label, sys_nr) in &[
        ("kcmp", libc::SYS_kcmp),
        ("rseq", libc::SYS_rseq),
        ("clone3", libc::SYS_clone3),
        ("mlock", libc::SYS_mlock),
        ("pidfd_open", libc::SYS_pidfd_open),
        ("landlock_create_ruleset", libc::SYS_landlock_create_ruleset),
        ("future_500", SYS_FUTURE_500),
        ("future_999", SYS_FUTURE_999),
    ] {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::IsolatedWorker(DenyAction::Trap));
            // SAFETY: Intentionally invoking disallowed probe under IsolatedWorker.
            unsafe {
                let _ = libc::syscall(sys_nr, 0usize, 0usize, 0usize);
                libc::_exit(77);
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "IsolatedWorker must hard-deny `{label}` with SIGSYS"
        );
    }
    Ok(())
}

#[test]
fn kernel_enforces_offline_socket_trim_and_permits_under_allow_net() -> Result<(), String> {
    type SyscallProbe = (&'static str, fn() -> libc::c_long);
    let blocked_offline: &[SyscallProbe] = &[
        ("bind", || {
            // SAFETY: Calling SYS_bind on fd=-1 under offline profile; EACCES proves seccomp blocked it.
            unsafe { libc::syscall(libc::SYS_bind, -1, 0usize, 0usize) }
        }),
        ("listen", || {
            // SAFETY: Calling SYS_listen on fd=-1 under offline profile.
            unsafe { libc::syscall(libc::SYS_listen, -1, 1) }
        }),
        ("accept", || {
            // SAFETY: Calling SYS_accept on fd=-1 under offline profile.
            unsafe { libc::syscall(libc::SYS_accept, -1, 0usize, 0usize) }
        }),
        ("accept4", || {
            // SAFETY: Calling SYS_accept4 on fd=-1 under offline profile.
            unsafe { libc::syscall(libc::SYS_accept4, -1, 0usize, 0usize, 0) }
        }),
        ("recvmmsg", || {
            // SAFETY: Calling SYS_recvmmsg on fd=-1 under offline profile.
            unsafe { libc::syscall(libc::SYS_recvmmsg, -1, 0usize, 0usize, 0, 0usize) }
        }),
        ("sendmmsg", || {
            // SAFETY: Calling SYS_sendmmsg on fd=-1 under offline profile.
            unsafe { libc::syscall(libc::SYS_sendmmsg, -1, 0usize, 0usize, 0) }
        }),
        ("addressed recvfrom", || {
            // SAFETY: Calling recvfrom with non-NULL src_addr on fd=-1 under offline profile.
            unsafe {
                let mut buf = [0u8; 4];
                let mut addr = [0u8; 16];
                let mut alen: libc::socklen_t = 16;
                libc::syscall(
                    libc::SYS_recvfrom,
                    -1,
                    buf.as_mut_ptr(),
                    buf.len(),
                    0,
                    addr.as_mut_ptr(),
                    core::ptr::addr_of_mut!(alen),
                )
            }
        }),
        ("addressed sendto", || {
            // SAFETY: Calling sendto with non-NULL dest_addr on fd=-1 under offline profile.
            unsafe {
                let buf = [0u8; 4];
                let addr = [0u8; 16];
                libc::syscall(
                    libc::SYS_sendto,
                    -1,
                    buf.as_ptr(),
                    buf.len(),
                    0,
                    addr.as_ptr(),
                    addr.len(),
                )
            }
        }),
    ];

    for flags in
        [PolicyFlags::OFFLINE, PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION)]
    {
        for &(label, invoke) in blocked_offline {
            let outcome = run_in_fork(|| {
                install_in_child(SeccompProfile::App(flags));
                // EACCES on fd=-1 proves seccomp intercepted before kernel (which returns EBADF).
                assert_errno(invoke(), libc::EACCES, 55);
            })?;
            assert_eq!(
                outcome,
                ChildExit::Exited(0),
                "offline profile ({flags:?}) must return -1/EACCES for `{label}` without SIGSYS"
            );
        }
    }

    // Connected-socket AF_UNIX send()/recv() (args[4] == NULL) MUST still work offline
    // for Android InputChannel and LocalSocket.
    let offline_unix_ok = run_in_fork(|| {
        install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
        // SAFETY: Connected AF_UNIX socketpair using send()/recv() with NULL peer address.
        unsafe {
            let mut sv = [-1i32; 2];
            if libc::socketpair(AF_UNIX as libc::c_int, libc::SOCK_STREAM, 0, sv.as_mut_ptr()) != 0
            {
                libc::_exit(50);
            }
            let msg = b"hi";
            if libc::send(sv[0], msg.as_ptr().cast(), msg.len(), 0) != 2 {
                libc::_exit(51);
            }
            let mut out = [0u8; 2];
            if libc::recv(sv[1], out.as_mut_ptr().cast(), out.len(), 0) != 2 || out != *msg {
                libc::_exit(52);
            }
            let _ = libc::close(sv[0]);
            let _ = libc::close(sv[1]);
        }
    })?;
    assert_eq!(offline_unix_ok, ChildExit::Exited(0));

    // ALLOW_NET and ALLOW_BLUETOOTH permit bind, listen, accept, accept4, recvfrom, sendto,
    // recvmmsg, sendmmsg (kernel executes them and returns EBADF on fd=-1 rather than EACCES/SIGSYS).
    for cap_flag in [PolicyFlags::ALLOW_NET, PolicyFlags::ALLOW_BLUETOOTH] {
        let net_ok = run_in_fork(|| {
            let flags = PolicyFlags::from_bits_truncate(cap_flag);
            install_in_child(SeccompProfile::App(flags));
            // SAFETY: Invoking allowed socket syscalls on invalid fd=-1 to confirm kernel reaches EBADF.
            unsafe {
                assert_errno(libc::syscall(libc::SYS_bind, -1, 0usize, 0usize), libc::EBADF, 60);
                assert_errno(libc::syscall(libc::SYS_listen, -1, 1), libc::EBADF, 61);
                assert_errno(libc::syscall(libc::SYS_accept, -1, 0usize, 0usize), libc::EBADF, 67);
                assert_errno(
                    libc::syscall(libc::SYS_accept4, -1, 0usize, 0usize, 0),
                    libc::EBADF,
                    62,
                );
                let mut addr = [0u8; 16];
                let mut alen: libc::socklen_t = 16;
                assert_errno(
                    libc::syscall(
                        libc::SYS_recvfrom,
                        -1,
                        0usize,
                        0usize,
                        0,
                        addr.as_mut_ptr(),
                        core::ptr::addr_of_mut!(alen),
                    ),
                    libc::EBADF,
                    63,
                );
                assert_errno(
                    libc::syscall(
                        libc::SYS_sendto,
                        -1,
                        0usize,
                        0usize,
                        0,
                        addr.as_ptr(),
                        addr.len(),
                    ),
                    libc::EBADF,
                    64,
                );
                assert_errno(
                    libc::syscall(libc::SYS_recvmmsg, -1, 0usize, 0usize, 0, 0usize),
                    libc::EBADF,
                    65,
                );
                assert_errno(
                    libc::syscall(libc::SYS_sendmmsg, -1, 0usize, 0usize, 0),
                    libc::EBADF,
                    66,
                );
            }
        })?;
        assert_eq!(net_ok, ChildExit::Exited(0));
    }
    Ok(())
}

#[test]
fn kernel_hard_denies_exploit_only_syscalls_with_sigsys() -> Result<(), String> {
    const SYS_OPEN_TREE: libc::c_long = 428;
    const SYS_MOUNT_SETATTR: libc::c_long = 442;
    const SYS_QUOTACTL_FD: libc::c_long = 443;
    let exploit_only: &[(&str, libc::c_long)] = &[
        ("bpf", libc::SYS_bpf),
        ("perf_event_open", libc::SYS_perf_event_open),
        ("ptrace", libc::SYS_ptrace),
        ("process_vm_writev", libc::SYS_process_vm_writev),
        ("unshare", libc::SYS_unshare),
        ("setns", libc::SYS_setns),
        ("pivot_root", libc::SYS_pivot_root),
        ("chroot", libc::SYS_chroot),
        ("mount", libc::SYS_mount),
        ("umount2", libc::SYS_umount2),
        ("open_tree", SYS_OPEN_TREE),
        ("mount_setattr", SYS_MOUNT_SETATTR),
        ("execveat", libc::SYS_execveat),
        ("keyctl", libc::SYS_keyctl),
        ("add_key", libc::SYS_add_key),
        ("request_key", libc::SYS_request_key),
        ("io_uring_setup", libc::SYS_io_uring_setup),
        ("io_uring_enter", libc::SYS_io_uring_enter),
        ("io_uring_register", libc::SYS_io_uring_register),
        ("setuid", libc::SYS_setuid),
        ("setgid", libc::SYS_setgid),
        ("setgroups", libc::SYS_setgroups),
        ("settimeofday", libc::SYS_settimeofday),
        ("clock_settime", libc::SYS_clock_settime),
        ("sethostname", libc::SYS_sethostname),
        ("syslog", libc::SYS_syslog),
        ("init_module", libc::SYS_init_module),
        ("finit_module", libc::SYS_finit_module),
        ("delete_module", libc::SYS_delete_module),
        ("kexec_load", libc::SYS_kexec_load),
        ("reboot", libc::SYS_reboot),
        ("quotactl", libc::SYS_quotactl),
        ("quotactl_fd", SYS_QUOTACTL_FD),
        ("personality", libc::SYS_personality),
        ("mknodat", libc::SYS_mknodat),
    ];
    let all_caps = PolicyFlags::from_bits_truncate(
        PolicyFlags::ALLOW_NET
            | PolicyFlags::ALLOW_BLUETOOTH
            | PolicyFlags::ALLOW_VPN
            | PolicyFlags::ALLOW_USB
            | PolicyFlags::ALLOW_CAMERA,
    );
    for &(name, sys_nr) in exploit_only {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(all_caps));
            // SAFETY: Intentionally invoking exploit-only syscall to prove kernel SIGSYS kill.
            unsafe {
                let _ = libc::syscall(sys_nr, 0usize, 0usize, 0usize, 0usize);
                libc::_exit(77);
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "exploit-only syscall `{name}` must be killed with SIGSYS"
        );
    }
    Ok(())
}

#[test]
fn kernel_enforces_app_ioctl_restrictions_and_capability_gates() -> Result<(), String> {
    const KVM_GET_API_VERSION: libc::c_ulong = 0x0000_AE00;
    const VHOST_GET_FEATURES: libc::c_ulong = 0x8008_AF00;
    const BLKGETSIZE: libc::c_ulong = 0x0000_1260;
    const LOOP_GET_STATUS64: libc::c_ulong = 0x0000_4C05;
    const DM_VERSION: libc::c_ulong = 0xC138_FD00;
    const SG_IO: libc::c_ulong = 0x0000_2285;
    const FS_IOC_SETFLAGS_64: libc::c_ulong = 0x4008_6602;
    const FS_IOC_FIEMAP: libc::c_ulong = 0xC020_660B;
    const TUNSETIFF: libc::c_ulong = 0x4004_54CA;
    const USBDEVFS_RESET: libc::c_ulong = 0x0000_5514;
    const VIDIOC_QUERYCAP: libc::c_ulong = 0x8068_5600;
    const FIONREAD: libc::c_ulong = 0x0000_541B;
    const TIOCGWINSZ: libc::c_ulong = 0x0000_5413;
    const TCGETS: libc::c_ulong = 0x0000_5401;
    const FS_IOC_GETFLAGS_64: libc::c_ulong = 0x8008_6601;
    const FS_IOC_MEASURE_VERITY: libc::c_ulong = 0xC004_6686;
    const F2FS_IOC_GET_FEATURES: libc::c_ulong = 0x8004_F50C;
    const F2FS_IOC_GARBAGE_COLLECT: libc::c_ulong = 0x4004_F506;
    const F2FS_IOC_SET_PIN_FILE: libc::c_ulong = 0x4004_F50D;
    const F2FS_IOC_SEC_TRIM_FILE: libc::c_ulong = 0x4018_F514;
    const F2FS_IOC_CHECK_ENCRYPTED_DATA_IS_ZERO: libc::c_ulong = 0x8004_F528;

    // 1. Always-blocked + ungated capability ioctls MUST return -1 / ENOTTY without SIGSYS
    //    (proving seccomp intercepted them before the kernel ioctl handler, since fd=-1
    //    would otherwise return EBADF), under both default Trap and KILL_ON_VIOLATION.
    let blocked_without_caps: &[(&str, libc::c_ulong)] = &[
        ("TIOCSTI", libc::c_ulong::from(IOCTL_TIOCSTI)),
        ("TIOCLINUX", libc::c_ulong::from(IOCTL_TIOCLINUX)),
        ("KVM_GET_API_VERSION", KVM_GET_API_VERSION),
        ("VHOST_GET_FEATURES", VHOST_GET_FEATURES),
        ("BLKGETSIZE", BLKGETSIZE),
        ("LOOP_GET_STATUS64", LOOP_GET_STATUS64),
        ("DM_VERSION", DM_VERSION),
        ("SG_IO", SG_IO),
        ("FS_IOC_SETFLAGS", FS_IOC_SETFLAGS_64),
        ("FS_IOC_FIEMAP", FS_IOC_FIEMAP),
        ("F2FS_IOC_GARBAGE_COLLECT", F2FS_IOC_GARBAGE_COLLECT),
        ("F2FS_IOC_SET_PIN_FILE (Samsung libsqlite)", F2FS_IOC_SET_PIN_FILE),
        ("F2FS_IOC_SEC_TRIM_FILE (Samsung libsqlite)", F2FS_IOC_SEC_TRIM_FILE),
        (
            "F2FS_IOC_CHECK_ENCRYPTED_DATA_IS_ZERO (Samsung libsqlite)",
            F2FS_IOC_CHECK_ENCRYPTED_DATA_IS_ZERO,
        ),
        ("FIBMAP", libc::c_ulong::from(IOCTL_FIBMAP)),
        ("TUNSETIFF (no ALLOW_VPN)", TUNSETIFF),
        ("USBDEVFS_RESET (no ALLOW_USB)", USBDEVFS_RESET),
        ("VIDIOC_QUERYCAP (no ALLOW_CAMERA)", VIDIOC_QUERYCAP),
    ];
    for app_flags in
        [PolicyFlags::OFFLINE, PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION)]
    {
        for &(label, cmd) in blocked_without_caps {
            let outcome = run_in_fork(|| {
                install_in_child(SeccompProfile::App(app_flags));
                // SAFETY: Calling blocked ioctl on fd=-1; ENOTTY proves seccomp intercepted
                // before the kernel handler (which would return EBADF on fd=-1).
                unsafe {
                    assert_errno(libc::syscall(libc::SYS_ioctl, -1, cmd, 0usize), libc::ENOTTY, 80);
                }
            })?;
            assert_eq!(
                outcome,
                ChildExit::Exited(0),
                "App profile ({app_flags:?}) must return ENOTTY (not SIGSYS/EBADF) for `{label}`"
            );
        }
    }

    // 2. Benign TTY / fs-verity / FS_IOC_GETFLAGS ioctls MUST pass seccomp and return -1/EBADF on fd=-1.
    let benign_ok = run_in_fork(|| {
        install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
        // SAFETY: Allowed ioctls on fd=-1 reach the kernel and fail with EBADF (not ENOTTY/SIGSYS).
        unsafe {
            assert_errno(libc::syscall(libc::SYS_ioctl, -1, FIONREAD, 0usize), libc::EBADF, 70);
            assert_errno(libc::syscall(libc::SYS_ioctl, -1, TIOCGWINSZ, 0usize), libc::EBADF, 71);
            assert_errno(libc::syscall(libc::SYS_ioctl, -1, TCGETS, 0usize), libc::EBADF, 72);
            assert_errno(
                libc::syscall(libc::SYS_ioctl, -1, FS_IOC_GETFLAGS_64, 0usize),
                libc::EBADF,
                73,
            );
            assert_errno(
                libc::syscall(libc::SYS_ioctl, -1, FS_IOC_MEASURE_VERITY, 0usize),
                libc::EBADF,
                74,
            );
            assert_errno(
                libc::syscall(libc::SYS_ioctl, -1, F2FS_IOC_GET_FEATURES, 0usize),
                libc::EBADF,
                75,
            );
        }
    })?;
    assert_eq!(benign_ok, ChildExit::Exited(0));

    // 3. Capability-gated ioctls reach the kernel (-1/EBADF) ONLY when their flag is granted;
    //    unrelated gated ioctls return -1/ENOTTY without SIGSYS.
    let cap_cases: &[(&str, u32, libc::c_ulong, libc::c_ulong)] = &[
        ("ALLOW_VPN", PolicyFlags::ALLOW_VPN, TUNSETIFF, USBDEVFS_RESET),
        ("ALLOW_USB", PolicyFlags::ALLOW_USB, USBDEVFS_RESET, VIDIOC_QUERYCAP),
        ("ALLOW_CAMERA", PolicyFlags::ALLOW_CAMERA, VIDIOC_QUERYCAP, TUNSETIFF),
    ];
    for &(label, bit, allowed_cmd, denied_cmd) in cap_cases {
        let flags = PolicyFlags::from_bits_truncate(bit);
        let allowed_out = run_in_fork(|| {
            install_in_child(SeccompProfile::App(flags));
            // SAFETY: Capability-gated ioctl with flag set must pass seccomp and return EBADF on fd=-1.
            unsafe {
                assert_errno(
                    libc::syscall(libc::SYS_ioctl, -1, allowed_cmd, 0usize),
                    libc::EBADF,
                    75,
                );
            }
        })?;
        assert_eq!(
            allowed_out,
            ChildExit::Exited(0),
            "{label} must permit its gated ioctl (EBADF on fd=-1)"
        );

        let denied_out = run_in_fork(|| {
            install_in_child(SeccompProfile::App(flags));
            // SAFETY: Unrelated capability-gated ioctl must return ENOTTY (not EBADF/SIGSYS).
            unsafe {
                assert_errno(
                    libc::syscall(libc::SYS_ioctl, -1, denied_cmd, 0usize),
                    libc::ENOTTY,
                    76,
                );
            }
        })?;
        assert_eq!(
            denied_out,
            ChildExit::Exited(0),
            "{label} must return ENOTTY for unrelated gated ioctl"
        );
    }

    // 4. IsolatedWorker MUST still hard-deny non-Binder ioctls with SIGSYS (no ENOTTY tier).
    let worker_blocked: &[(&str, libc::c_ulong)] = &[
        ("TIOCSTI", libc::c_ulong::from(IOCTL_TIOCSTI)),
        ("F2FS_IOC_SET_PIN_FILE", F2FS_IOC_SET_PIN_FILE),
        ("F2FS_IOC_SEC_TRIM_FILE", F2FS_IOC_SEC_TRIM_FILE),
        ("F2FS_IOC_CHECK_ENCRYPTED_DATA_IS_ZERO", F2FS_IOC_CHECK_ENCRYPTED_DATA_IS_ZERO),
        ("FIONREAD", FIONREAD),
    ];
    for &(label, cmd) in worker_blocked {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::IsolatedWorker(DenyAction::Trap));
            // SAFETY: Intentionally invoking non-Binder ioctl under IsolatedWorker to prove SIGSYS.
            unsafe {
                let _ = libc::syscall(libc::SYS_ioctl, -1, cmd, 0usize);
                libc::_exit(77);
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "IsolatedWorker must hard-deny non-Binder ioctl `{label}` with SIGSYS"
        );
    }

    Ok(())
}
