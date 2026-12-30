#![allow(unsafe_code)]
//! Layer 2 verification for the 4 seccomp tightenings on the real Linux kernel:
//! 1. `prctl(option, ...)` opcode allowlist (`ALLOW` vs `errno == EINVAL`, no `SIGSYS`)
//! 2. `userfaultfd`, `sendfile`, `copy_file_range`, `sched_setscheduler`, `setsid` -> `ENOSYS`
//! 3. Offline socket syscall trim (`bind`/`listen`/`accept4`/`recvmmsg`/`sendmmsg` and
//!    addressed `recvfrom`/`sendto` -> `SIGSYS`; connected `recv`/`send` and `ALLOW_NET` -> ok)
//! 4. `mlock`/`munlock` scoped to `ALLOW_MLOCK`, and dropped unused syscalls -> `SIGSYS`.

#![cfg(target_os = "linux")]

use ma_seccomp::ioctl::{IOCTL_FIBMAP, IOCTL_TIOCLINUX, IOCTL_TIOCSTI};
use ma_seccomp::policy::{AF_UNIX, PR_GET_DUMPABLE, PR_GET_NAME, PR_GET_NO_NEW_PRIVS};
use ma_seccomp::{
    compile_filter, install_program_unchecked_once, PolicyFlags, SeccompArch, SeccompProfile,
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
fn kernel_soft_denies_new_enosys_tier_syscalls() -> Result<(), String> {
    let outcome = run_in_fork(|| {
        install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
        // SAFETY: Calling soft-denied syscalls with arguments that would return EBADF/EINVAL/EPERM
        // if executed by the kernel; receiving ENOSYS proves seccomp intercepted them first.
        unsafe {
            assert_errno(libc::syscall(libc::SYS_userfaultfd, 0), libc::ENOSYS, 30);
            assert_errno(libc::syscall(libc::SYS_sendfile, -1, -1, 0, 0), libc::ENOSYS, 31);
            assert_errno(
                libc::syscall(libc::SYS_copy_file_range, -1, 0, -1, 0, 0, 0),
                libc::ENOSYS,
                32,
            );
            assert_errno(libc::syscall(libc::SYS_sched_setscheduler, 0, 0, 0), libc::ENOSYS, 33);
            assert_errno(libc::syscall(libc::SYS_setsid), libc::ENOSYS, 34);
        }
    })?;
    assert_eq!(outcome, ChildExit::Exited(0));
    Ok(())
}

#[test]
fn kernel_scopes_mlock_and_munlock_to_allow_mlock_flag() -> Result<(), String> {
    // Without ALLOW_MLOCK: both mlock and munlock MUST kill with SIGSYS.
    let no_mlock_cases: &[(&str, fn())] = &[
        ("mlock", || {
            // SAFETY: Intentionally invoking disallowed SYS_mlock without ALLOW_MLOCK.
            unsafe {
                let _ = libc::syscall(libc::SYS_mlock, 0usize, 0usize);
            }
        }),
        ("munlock", || {
            // SAFETY: Intentionally invoking disallowed SYS_munlock without ALLOW_MLOCK.
            unsafe {
                let _ = libc::syscall(libc::SYS_munlock, 0usize, 0usize);
            }
        }),
    ];
    for &(label, invoke) in no_mlock_cases {
        let outcome = run_in_fork(|| {
            let flags = PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET);
            install_in_child(SeccompProfile::App(flags));
            invoke();
            // SAFETY: Reachable only if kernel failed to block mlock/munlock.
            unsafe { libc::_exit(77) };
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "{label} without ALLOW_MLOCK must kill with SIGSYS"
        );
    }

    // With ALLOW_MLOCK: mlock and munlock execute cleanly on a real mapped page.
    let ok = run_in_fork(|| {
        let flags = PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_MLOCK);
        install_in_child(SeccompProfile::App(flags));
        // SAFETY: Mapping one anonymous page and locking/unlocking it under ALLOW_MLOCK.
        unsafe {
            let ptr = libc::mmap(
                core::ptr::null_mut(),
                4096,
                libc::PROT_READ | libc::PROT_WRITE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                -1,
                0,
            );
            if ptr == libc::MAP_FAILED {
                libc::_exit(40);
            }
            if libc::mlock(ptr, 4096) != 0 {
                libc::_exit(41);
            }
            if libc::munlock(ptr, 4096) != 0 {
                libc::_exit(42);
            }
            let _ = libc::munmap(ptr, 4096);
        }
    })?;
    assert_eq!(ok, ChildExit::Exited(0));
    Ok(())
}

#[test]
fn kernel_enforces_offline_socket_trim_and_permits_under_allow_net() -> Result<(), String> {
    let blocked_offline: &[(&str, fn())] = &[
        ("bind", || {
            // SAFETY: Intentionally invoking disallowed SYS_bind on offline profile.
            unsafe {
                let _ = libc::syscall(libc::SYS_bind, -1, 0usize, 0usize);
            }
        }),
        ("listen", || {
            // SAFETY: Intentionally invoking disallowed SYS_listen on offline profile.
            unsafe {
                let _ = libc::syscall(libc::SYS_listen, -1, 1);
            }
        }),
        ("accept4", || {
            // SAFETY: Intentionally invoking disallowed SYS_accept4 on offline profile.
            unsafe {
                let _ = libc::syscall(libc::SYS_accept4, -1, 0usize, 0usize, 0);
            }
        }),
        ("recvmmsg", || {
            // SAFETY: Intentionally invoking disallowed SYS_recvmmsg on offline profile.
            unsafe {
                let _ = libc::syscall(libc::SYS_recvmmsg, -1, 0usize, 0usize, 0, 0usize);
            }
        }),
        ("sendmmsg", || {
            // SAFETY: Intentionally invoking disallowed SYS_sendmmsg on offline profile.
            unsafe {
                let _ = libc::syscall(libc::SYS_sendmmsg, -1, 0usize, 0usize, 0);
            }
        }),
        ("addressed recvfrom", || {
            // SAFETY: Intentionally invoking recvfrom with non-NULL src_addr on offline profile.
            unsafe {
                let mut buf = [0u8; 4];
                let mut addr = [0u8; 16];
                let mut alen: libc::socklen_t = 16;
                let _ = libc::syscall(
                    libc::SYS_recvfrom,
                    -1,
                    buf.as_mut_ptr(),
                    buf.len(),
                    0,
                    addr.as_mut_ptr(),
                    core::ptr::addr_of_mut!(alen),
                );
            }
        }),
        ("addressed sendto", || {
            // SAFETY: Intentionally invoking sendto with non-NULL dest_addr on offline profile.
            unsafe {
                let buf = [0u8; 4];
                let addr = [0u8; 16];
                let _ = libc::syscall(
                    libc::SYS_sendto,
                    -1,
                    buf.as_ptr(),
                    buf.len(),
                    0,
                    addr.as_ptr(),
                    addr.len(),
                );
            }
        }),
    ];

    for &(label, invoke) in blocked_offline {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
            invoke();
            // SAFETY: Reachable only if kernel failed to block the socket syscall.
            unsafe { libc::_exit(77) };
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "offline profile must kill `{label}` with SIGSYS"
        );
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

    // ALLOW_NET permits bind, listen, accept4, recvfrom, sendto, recvmmsg, sendmmsg
    // (kernel executes them and returns EBADF on fd=-1 rather than SIGSYS).
    let net_ok = run_in_fork(|| {
        let flags = PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET);
        install_in_child(SeccompProfile::App(flags));
        // SAFETY: Invoking allowed socket syscalls on invalid fd=-1 to confirm kernel reaches EBADF.
        unsafe {
            assert_errno(libc::syscall(libc::SYS_bind, -1, 0usize, 0usize), libc::EBADF, 60);
            assert_errno(libc::syscall(libc::SYS_listen, -1, 1), libc::EBADF, 61);
            assert_errno(libc::syscall(libc::SYS_accept4, -1, 0usize, 0usize, 0), libc::EBADF, 62);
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
                libc::syscall(libc::SYS_sendto, -1, 0usize, 0usize, 0, addr.as_ptr(), addr.len()),
                libc::EBADF,
                64,
            );
            assert_errno(
                libc::syscall(libc::SYS_recvmmsg, -1, 0usize, 0usize, 0, 0usize),
                libc::EBADF,
                65,
            );
            assert_errno(libc::syscall(libc::SYS_sendmmsg, -1, 0usize, 0usize, 0), libc::EBADF, 66);
        }
    })?;
    assert_eq!(net_ok, ChildExit::Exited(0));
    Ok(())
}

#[test]
fn kernel_kills_dropped_unused_syscalls_with_sigsys() -> Result<(), String> {
    let dropped: &[(&str, libc::c_long)] = &[
        ("landlock_create_ruleset", libc::SYS_landlock_create_ruleset),
        ("landlock_add_rule", libc::SYS_landlock_add_rule),
        ("landlock_restrict_self", libc::SYS_landlock_restrict_self),
        ("pidfd_open", libc::SYS_pidfd_open),
        ("pidfd_send_signal", libc::SYS_pidfd_send_signal),
        ("sync", libc::SYS_sync),
        ("syncfs", libc::SYS_syncfs),
        ("setpgid", libc::SYS_setpgid),
        ("sched_setparam", libc::SYS_sched_setparam),
        ("sched_setattr", libc::SYS_sched_setattr),
    ];
    let all_caps = PolicyFlags::from_bits_truncate(
        PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH | PolicyFlags::ALLOW_MLOCK,
    );
    for &(name, sys_nr) in dropped {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(all_caps));
            // SAFETY: Intentionally invoking dropped syscall to prove kernel SIGSYS kill.
            unsafe {
                let _ = libc::syscall(sys_nr, 0usize, 0usize, 0usize, 0usize);
                libc::_exit(77);
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "dropped syscall `{name}` must be killed with SIGSYS"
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

    // 1. Always-blocked + capability-gated ioctls MUST kill with SIGSYS under default OFFLINE.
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
        ("FIBMAP", libc::c_ulong::from(IOCTL_FIBMAP)),
        ("TUNSETIFF (no ALLOW_VPN)", TUNSETIFF),
        ("USBDEVFS_RESET (no ALLOW_USB)", USBDEVFS_RESET),
        ("VIDIOC_QUERYCAP (no ALLOW_CAMERA)", VIDIOC_QUERYCAP),
    ];
    for &(label, cmd) in blocked_without_caps {
        let outcome = run_in_fork(|| {
            install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
            // SAFETY: Intentionally invoking blocked ioctl on fd=-1 to prove seccomp SIGSYS kill.
            unsafe {
                let _ = libc::syscall(libc::SYS_ioctl, -1, cmd, 0usize);
                libc::_exit(77);
            }
        })?;
        assert_eq!(
            outcome,
            ChildExit::Signaled(libc::SIGSYS),
            "App profile without capability must kill ioctl `{label}` with SIGSYS"
        );
    }

    // 2. Benign TTY / fs-verity / FS_IOC_GETFLAGS ioctls MUST pass seccomp and return -1/EBADF on fd=-1.
    let benign_ok = run_in_fork(|| {
        install_in_child(SeccompProfile::App(PolicyFlags::OFFLINE));
        // SAFETY: Allowed ioctls on fd=-1 reach the kernel and fail with EBADF (not SIGSYS).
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

    // 3. Capability-gated ioctls reach the kernel (-1/EBADF) ONLY when their flag is granted.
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
            // SAFETY: Unrelated capability-gated ioctl must still be killed with SIGSYS.
            unsafe {
                let _ = libc::syscall(libc::SYS_ioctl, -1, denied_cmd, 0usize);
                libc::_exit(77);
            }
        })?;
        assert_eq!(
            denied_out,
            ChildExit::Signaled(libc::SIGSYS),
            "{label} must NOT permit unrelated gated ioctl"
        );
    }

    Ok(())
}
