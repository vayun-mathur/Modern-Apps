#![forbid(unsafe_code)]
//! Layer 1 verification: exhaustive cBPF VM proof across all 3 architectures
//! (`aarch64`, `arm`, `x86_64`) and all profiles (`Offline`, `Network`,
//! `Network+BT+VPN+USB+Camera`, `KillOnViolation`, `IsolatedWorker`).

use ma_seccomp::bpf::{
    validate_program, AUDIT_ARCH_AARCH64, AUDIT_ARCH_ARM, AUDIT_ARCH_X86_64, BPF_MAXINSNS,
    SECCOMP_RET_ALLOW, SECCOMP_RET_ERRNO_EACCES, SECCOMP_RET_ERRNO_EAFNOSUPPORT,
    SECCOMP_RET_ERRNO_EINVAL, SECCOMP_RET_ERRNO_ENOSYS, SECCOMP_RET_ERRNO_ENOTTY,
    SECCOMP_RET_KILL_PROCESS, SECCOMP_RET_TRAP,
};
use ma_seccomp::ioctl::{
    is_app_ioctl_allowed, IOCTL_FIBMAP, IOCTL_FIGETBSZ, IOCTL_TIOCLINUX, IOCTL_TIOCSTI,
    IOCTL_TUN_CMD16_HI, IOCTL_TUN_CMD16_LO,
};
use ma_seccomp::policy::{
    AF_BLUETOOTH, AF_INET, AF_INET6, AF_NETLINK, AF_UNIX, APP_ALLOWED_PRCTL_OPS, CLONE_NEWCGROUP,
    CLONE_NEWIPC, CLONE_NEWNET, CLONE_NEWNS, CLONE_NEWPID, CLONE_NEWTIME, CLONE_NEWUSER,
    CLONE_NEWUTS, PROT_EXEC, PR_GET_NAME, PR_SET_PTRACER, PR_SET_VMA,
};
use ma_seccomp::vm::{run, SeccompData};
use ma_seccomp::{compile_filter, DenyAction, PolicyFlags, SeccompArch, SeccompProfile};
use std::collections::BTreeSet;

fn run_ok(program: &[ma_seccomp::SockFilter], data: SeccompData) -> Result<(u32, usize), String> {
    run(program, data).map_err(|e| format!("VM error for {data:?}: {e:?}"))
}

fn compile_ok(
    arch: SeccompArch,
    profile: SeccompProfile,
) -> Result<Vec<ma_seccomp::SockFilter>, String> {
    let prog = compile_filter(arch, profile)
        .map_err(|e| format!("compile failed for {arch:?}/{profile:?}: {e}"))?;
    validate_program(&prog).map_err(|e| format!("validate failed: {e}"))?;
    if prog.len() > BPF_MAXINSNS {
        return Err(format!("program too large: {}", prog.len()));
    }
    Ok(prog)
}

#[test]
fn exhaustive_app_4way_dispatch_all_arches_and_profiles() -> Result<(), String> {
    let flag_sets = [
        PolicyFlags::OFFLINE,
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_BLUETOOTH),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_VPN),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_USB),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_CAMERA),
        PolicyFlags::from_bits_truncate(
            PolicyFlags::ALLOW_NET
                | PolicyFlags::ALLOW_BLUETOOTH
                | PolicyFlags::ALLOW_VPN
                | PolicyFlags::ALLOW_USB
                | PolicyFlags::ALLOW_CAMERA,
        ),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NETLINK),
        PolicyFlags::from_bits_truncate(
            PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH | PolicyFlags::KILL_ON_VIOLATION,
        ),
    ];

    for arch in SeccompArch::ALL {
        let base: BTreeSet<u32> = arch.app_unconditional_syscalls().iter().copied().collect();
        let net_socks: BTreeSet<u32> = arch.app_net_socket_syscalls().iter().copied().collect();
        let hard_deny: BTreeSet<u32> = arch.app_hard_deny_syscalls().iter().copied().collect();
        let cond = [
            arch.ioctl_nr(),
            arch.socket_nr(),
            arch.socketpair_nr(),
            arch.clone_nr(),
            arch.prctl_nr(),
            arch.sendto_nr(),
            arch.recvfrom_nr(),
        ];
        for nr in cond {
            assert!(!base.contains(&nr));
            assert!(!net_socks.contains(&nr));
            assert!(!hard_deny.contains(&nr));
        }
        assert!(base.is_disjoint(&net_socks));
        assert!(base.is_disjoint(&hard_deny));
        assert!(net_socks.is_disjoint(&hard_deny));

        for flags in flag_sets {
            let prog = compile_ok(arch, SeccompProfile::App(flags))?;
            let expected_deny = flags.deny_action().seccomp_ret();
            assert!(prog.len() <= 450, "{arch:?} {flags:?} too large: {}", prog.len());
            let mut max_steps = 0usize;
            for nr in 0..=1024u32 {
                let args = if nr == arch.ioctl_nr() {
                    [3, 0x0000_5413, 0, 0, 0, 0] // TIOCGWINSZ (benign TTY query)
                } else if nr == arch.socket_nr() || nr == arch.socketpair_nr() {
                    [u64::from(AF_UNIX), 0, 0, 0, 0, 0]
                } else if nr == arch.prctl_nr() {
                    [u64::from(PR_GET_NAME), 0, 0, 0, 0, 0]
                } else {
                    [0; 6]
                };
                let (ret, steps) =
                    run_ok(&prog, SeccompData::with_args(arch.audit_arch(), nr, args))?;
                max_steps = max_steps.max(steps);
                let is_allowed = base.contains(&nr)
                    || (flags.allows_network_sockets() && net_socks.contains(&nr))
                    || nr == arch.ioctl_nr()
                    || nr == arch.socket_nr()
                    || nr == arch.socketpair_nr()
                    || nr == arch.clone_nr()
                    || nr == arch.prctl_nr()
                    || nr == arch.sendto_nr()
                    || nr == arch.recvfrom_nr();
                let expected = if is_allowed {
                    SECCOMP_RET_ALLOW
                } else if !flags.allows_network_sockets() && net_socks.contains(&nr) {
                    SECCOMP_RET_ERRNO_EACCES
                } else if hard_deny.contains(&nr) {
                    expected_deny
                } else {
                    SECCOMP_RET_ERRNO_ENOSYS
                };
                assert_eq!(ret, expected, "arch={arch:?} flags={flags:?} nr={nr}");
            }
            assert!(max_steps <= 40, "arch={arch:?} max_steps={max_steps}");
            for nr in 0x000F_0000u32..=0x000F_0010u32 {
                let (ret, _) = run_ok(&prog, SeccompData::new(arch.audit_arch(), nr))?;
                let expected =
                    if arch == SeccompArch::Arm && (nr == 0x000F_0002 || nr == 0x000F_0005) {
                        SECCOMP_RET_ALLOW
                    } else {
                        SECCOMP_RET_ERRNO_ENOSYS
                    };
                assert_eq!(ret, expected, "arch={arch:?} arm-private nr=0x{nr:x}");
            }
            for nr in 0x4000_0000u32..=0x4000_0200u32 {
                let (ret, _) = run_ok(&prog, SeccompData::new(arch.audit_arch(), nr))?;
                let expected = if arch == SeccompArch::X86_64 {
                    expected_deny
                } else {
                    SECCOMP_RET_ERRNO_ENOSYS
                };
                assert_eq!(ret, expected, "arch={arch:?} x32 nr=0x{nr:x}");
            }
        }
    }
    Ok(())
}

#[test]
fn exhaustive_prctl_opcode_allowlist_and_einval_rejection() -> Result<(), String> {
    let allowed: BTreeSet<u32> = APP_ALLOWED_PRCTL_OPS.iter().copied().collect();
    let high_ops = [
        0x4155_5856u32, // PR_GET_AUXV
        0x5356_4D40,
        PR_SET_VMA,
        0x5356_4D42,
        0x5961_6D60,
        PR_SET_PTRACER,
        0x5961_6D62,
        0xFFFF_FFFF,
    ];

    for arch in SeccompArch::ALL {
        let app_trap = compile_ok(arch, SeccompProfile::App(PolicyFlags::OFFLINE))?;
        let app_kill = compile_ok(
            arch,
            SeccompProfile::App(PolicyFlags::from_bits_truncate(
                PolicyFlags::ALLOW_NET | PolicyFlags::KILL_ON_VIOLATION,
            )),
        )?;
        let worker = compile_ok(arch, SeccompProfile::IsolatedWorker(DenyAction::Trap))?;

        for op in (0..=100u32).chain(high_ops) {
            let data = SeccompData::with_args(
                arch.audit_arch(),
                arch.prctl_nr(),
                [u64::from(op), 0, 0, 0, 0, 0],
            );
            let expected =
                if allowed.contains(&op) { SECCOMP_RET_ALLOW } else { SECCOMP_RET_ERRNO_EINVAL };
            assert_eq!(run_ok(&app_trap, data)?.0, expected, "arch={arch:?} prctl(0x{op:x})");
            assert_eq!(run_ok(&app_kill, data)?.0, expected, "arch={arch:?} kill prctl(0x{op:x})");
            assert_eq!(
                run_ok(&worker, data)?.0,
                SECCOMP_RET_TRAP,
                "IsolatedWorker must hard-deny prctl(0x{op:x})"
            );
        }

        if arch.is_64bit() {
            let smuggled = (1u64 << 32) | u64::from(PR_GET_NAME);
            let data = SeccompData::with_args(
                arch.audit_arch(),
                arch.prctl_nr(),
                [smuggled, 0, 0, 0, 0, 0],
            );
            assert_eq!(
                run_ok(&app_trap, data)?.0,
                SECCOMP_RET_ERRNO_EINVAL,
                "upper-32-bit prctl smuggling must return EINVAL on {arch:?}"
            );
        }
    }
    Ok(())
}

#[test]
fn exhaustive_offline_socket_trim() -> Result<(), String> {
    for arch in SeccompArch::ALL {
        let offline = compile_ok(arch, SeccompProfile::App(PolicyFlags::OFFLINE))?;
        let offline_kill = compile_ok(
            arch,
            SeccompProfile::App(PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION)),
        )?;
        let worker = compile_ok(arch, SeccompProfile::IsolatedWorker(DenyAction::Trap))?;
        let net = compile_ok(
            arch,
            SeccompProfile::App(PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET)),
        )?;
        let bt = compile_ok(
            arch,
            SeccompProfile::App(PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_BLUETOOTH)),
        )?;

        // Server/batch sockets (including legacy `accept`): EACCES offline, allowed with
        // ALLOW_NET or ALLOW_BLUETOOTH, hard-denied (TRAP) in IsolatedWorker.
        let accept_nr = match arch {
            SeccompArch::Aarch64 => 202,
            SeccompArch::Arm => 285,
            SeccompArch::X86_64 => 43,
        };
        assert!(
            arch.app_net_socket_syscalls().contains(&accept_nr),
            "legacy accept ({accept_nr}) must be in APP_NET_SOCKETS for {arch:?}"
        );
        for &nr in arch.app_net_socket_syscalls() {
            let data = SeccompData::new(arch.audit_arch(), nr);
            assert_eq!(
                run_ok(&offline, data)?.0,
                SECCOMP_RET_ERRNO_EACCES,
                "offline nr={nr} {arch:?}"
            );
            assert_eq!(
                run_ok(&offline_kill, data)?.0,
                SECCOMP_RET_ERRNO_EACCES,
                "offline_kill nr={nr} {arch:?}"
            );
            assert_eq!(run_ok(&worker, data)?.0, SECCOMP_RET_TRAP, "worker nr={nr} {arch:?}");
            assert_eq!(run_ok(&net, data)?.0, SECCOMP_RET_ALLOW, "net nr={nr} {arch:?}");
            assert_eq!(run_ok(&bt, data)?.0, SECCOMP_RET_ALLOW, "bt nr={nr} {arch:?}");
        }

        // sendto/recvfrom: offline allows NULL peer addr (args[4]==0) only; non-NULL returns EACCES.
        for nr in [arch.sendto_nr(), arch.recvfrom_nr()] {
            let null_addr = SeccompData::with_args(arch.audit_arch(), nr, [3, 0, 16, 0, 0, 0]);
            let non_null = SeccompData::with_args(arch.audit_arch(), nr, [3, 0, 16, 0, 0x1000, 16]);
            assert_eq!(run_ok(&offline, null_addr)?.0, SECCOMP_RET_ALLOW);
            assert_eq!(run_ok(&offline, non_null)?.0, SECCOMP_RET_ERRNO_EACCES);
            assert_eq!(run_ok(&offline_kill, non_null)?.0, SECCOMP_RET_ERRNO_EACCES);
            assert_eq!(run_ok(&worker, non_null)?.0, SECCOMP_RET_TRAP);
            assert_eq!(run_ok(&net, non_null)?.0, SECCOMP_RET_ALLOW);
            assert_eq!(run_ok(&bt, non_null)?.0, SECCOMP_RET_ALLOW);
            if arch.is_64bit() {
                let hi_only =
                    SeccompData::with_args(arch.audit_arch(), nr, [3, 0, 16, 0, 1u64 << 32, 16]);
                assert_eq!(run_ok(&offline, hi_only)?.0, SECCOMP_RET_ERRNO_EACCES);
            }
        }
    }
    Ok(())
}

#[test]
fn exhaustive_wrong_audit_arch_always_kills_process() -> Result<(), String> {
    let all_arches = [
        0u32,
        1,
        0x4000_0003,
        AUDIT_ARCH_ARM,
        AUDIT_ARCH_AARCH64,
        AUDIT_ARCH_X86_64,
        0xC000_00F3,
        0x4000_00F3,
        0x0000_0028,
        0xFFFF_FFFF,
    ];
    let profiles = [
        SeccompProfile::App(PolicyFlags::OFFLINE),
        SeccompProfile::App(PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET)),
        SeccompProfile::IsolatedWorker(DenyAction::Trap),
        SeccompProfile::IsolatedWorker(DenyAction::KillProcess),
    ];
    for arch in SeccompArch::ALL {
        for profile in profiles {
            let prog = compile_ok(arch, profile)?;
            for &wrong in &all_arches {
                if wrong == arch.audit_arch() {
                    continue;
                }
                let (ret, steps) = run_ok(&prog, SeccompData::new(wrong, 0))?;
                assert_eq!(ret, SECCOMP_RET_KILL_PROCESS);
                assert_eq!(steps, 3);
            }
        }
    }
    Ok(())
}

#[test]
fn exhaustive_socket_domain_and_clone_restrictions() -> Result<(), String> {
    let cases: &[(PolicyFlags, &[u32])] = &[
        (PolicyFlags::OFFLINE, &[AF_UNIX]),
        (PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NETLINK), &[AF_UNIX, AF_NETLINK]),
        (
            PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET),
            &[AF_UNIX, AF_INET, AF_INET6, AF_NETLINK],
        ),
        (PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_BLUETOOTH), &[AF_UNIX, AF_BLUETOOTH]),
        (
            PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH),
            &[AF_UNIX, AF_INET, AF_INET6, AF_NETLINK, AF_BLUETOOTH],
        ),
    ];
    let ns_bits = [
        CLONE_NEWTIME,
        CLONE_NEWNS,
        CLONE_NEWCGROUP,
        CLONE_NEWUTS,
        CLONE_NEWIPC,
        CLONE_NEWUSER,
        CLONE_NEWPID,
        CLONE_NEWNET,
    ];
    let normal_thread_flags: u64 = 0x003D_0F00;

    for arch in SeccompArch::ALL {
        for &(flags, expected_domains) in cases {
            let prog = compile_ok(arch, SeccompProfile::App(flags))?;
            let allowed_set: BTreeSet<u32> = expected_domains.iter().copied().collect();
            for domain in 0..=64u32 {
                let s_data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.socket_nr(),
                    [u64::from(domain), 1, 0, 0, 0, 0],
                );
                let expected = if allowed_set.contains(&domain) {
                    SECCOMP_RET_ALLOW
                } else {
                    SECCOMP_RET_ERRNO_EAFNOSUPPORT
                };
                assert_eq!(run_ok(&prog, s_data)?.0, expected);

                let sp_data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.socketpair_nr(),
                    [u64::from(domain), 1, 0, 0, 0, 0],
                );
                let sp_expected = if domain == AF_UNIX {
                    SECCOMP_RET_ALLOW
                } else {
                    SECCOMP_RET_ERRNO_EAFNOSUPPORT
                };
                assert_eq!(run_ok(&prog, sp_data)?.0, sp_expected);
            }
            if arch.is_64bit() {
                let smuggled = (1u64 << 32) | u64::from(AF_UNIX);
                let data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.socket_nr(),
                    [smuggled, 1, 0, 0, 0, 0],
                );
                assert_eq!(run_ok(&prog, data)?.0, SECCOMP_RET_ERRNO_EAFNOSUPPORT);
            }
        }

        let prog = compile_ok(arch, SeccompProfile::App(PolicyFlags::OFFLINE))?;
        let ok_clone = SeccompData::with_args(
            arch.audit_arch(),
            arch.clone_nr(),
            [normal_thread_flags, 0, 0, 0, 0, 0],
        );
        assert_eq!(run_ok(&prog, ok_clone)?.0, SECCOMP_RET_ALLOW);
        for &bit in &ns_bits {
            let solo = SeccompData::with_args(
                arch.audit_arch(),
                arch.clone_nr(),
                [u64::from(bit), 0, 0, 0, 0, 0],
            );
            let mixed = SeccompData::with_args(
                arch.audit_arch(),
                arch.clone_nr(),
                [normal_thread_flags | u64::from(bit), 0, 0, 0, 0, 0],
            );
            assert_eq!(run_ok(&prog, solo)?.0, SECCOMP_RET_TRAP);
            assert_eq!(run_ok(&prog, mixed)?.0, SECCOMP_RET_TRAP);
        }
    }
    Ok(())
}

#[test]
fn exhaustive_hard_deny_exploit_syscalls_all_arches() -> Result<(), String> {
    let denied_aarch64: &[u32] = &[
        33, 39, 40, 41, 51, 60, 89, 92, 97, 104, 105, 106, 112, 116, 117, 142, 143, 144, 145, 146,
        147, 149, 151, 152, 159, 161, 162, 170, 171, 217, 218, 219, 224, 225, 241, 266, 268, 271,
        273, 280, 281, 294, 425, 426, 427, 428, 429, 430, 431, 432, 433, 442, 443,
    ];
    let denied_x86_64: &[u32] = &[
        101, 103, 105, 106, 113, 114, 116, 117, 119, 122, 123, 133, 135, 155, 159, 161, 163, 164,
        165, 166, 167, 168, 169, 170, 171, 175, 176, 179, 227, 246, 248, 249, 250, 259, 272, 298,
        305, 308, 311, 313, 320, 321, 322, 425, 426, 427, 428, 429, 430, 431, 432, 433, 442, 443,
    ];
    let denied_arm: &[u32] = &[
        14, 21, 23, 26, 46, 51, 52, 61, 70, 71, 74, 79, 81, 87, 88, 103, 115, 121, 124, 128, 129,
        131, 136, 138, 139, 164, 170, 203, 204, 206, 208, 210, 213, 214, 215, 216, 218, 262, 309,
        310, 311, 324, 337, 347, 364, 372, 375, 377, 379, 386, 387, 401, 404, 405, 425, 426, 427,
        428, 429, 430, 431, 432, 433, 442, 443,
    ];
    for (arch, denied_list) in [
        (SeccompArch::Aarch64, denied_aarch64),
        (SeccompArch::X86_64, denied_x86_64),
        (SeccompArch::Arm, denied_arm),
    ] {
        assert_eq!(arch.app_hard_deny_syscalls(), denied_list);
        let all_caps = PolicyFlags::from_bits_truncate(
            PolicyFlags::ALLOW_NET
                | PolicyFlags::ALLOW_BLUETOOTH
                | PolicyFlags::ALLOW_VPN
                | PolicyFlags::ALLOW_USB
                | PolicyFlags::ALLOW_CAMERA,
        );
        let all_caps_kill =
            PolicyFlags::from_bits_truncate(all_caps.bits() | PolicyFlags::KILL_ON_VIOLATION);
        let prog_trap = compile_ok(arch, SeccompProfile::App(all_caps))?;
        let prog_kill = compile_ok(arch, SeccompProfile::App(all_caps_kill))?;
        for &nr in denied_list {
            let data = SeccompData::new(arch.audit_arch(), nr);
            assert_eq!(
                run_ok(&prog_trap, data)?.0,
                SECCOMP_RET_TRAP,
                "syscall nr={nr} must be hard-denied (TRAP) on {arch:?}"
            );
            assert_eq!(
                run_ok(&prog_kill, data)?.0,
                SECCOMP_RET_KILL_PROCESS,
                "syscall nr={nr} must be hard-denied (KILL_PROCESS) on {arch:?}"
            );
        }
    }
    Ok(())
}

#[test]
fn exhaustive_oem_and_future_unlisted_syscalls_enosys_app_only() -> Result<(), String> {
    // Representative OEM vendor probes (Samsung Exynos Xclipse `kcmp`, ARMv9.4 `pkey_*` /
    // `map_shadow_stack` / `rseq` / `futex2`), AOSP fallback probes (`clone3`, `mlock`,
    // `set_robust_list`, `cachestat`, `lsm_get_self_attr`, `mbind`, `process_mrelease`,
    // `*xattr*`), and arbitrary future Android 18+ syscalls (`467`, `500`, `999`, `10_000`).
    let probes_aarch64: &[u32] = &[
        0, 5, 30, 54, 55, 71, 76, 81, 91, 99, 118, 154, 228, 232, 235, 236, 237, 270, 272, 282,
        288, 289, 290, 293, 434, 435, 444, 447, 448, 449, 451, 453, 454, 455, 456, 459, 463, 466,
        467, 500, 999, 10_000,
    ];
    let probes_x86_64: &[u32] = &[
        27, 40, 93, 109, 126, 142, 149, 162, 188, 206, 237, 238, 239, 251, 260, 273, 275, 310, 312,
        323, 329, 330, 331, 334, 434, 435, 444, 447, 448, 449, 451, 453, 454, 455, 456, 459, 463,
        466, 467, 500, 999, 10_000,
    ];
    let probes_arm: &[u32] = &[
        36, 57, 95, 150, 154, 185, 187, 207, 219, 226, 243, 314, 319, 320, 321, 325, 338, 340, 376,
        378, 388, 394, 395, 396, 398, 434, 435, 444, 448, 449, 451, 453, 454, 455, 456, 459, 463,
        466, 467, 500, 999, 10_000,
    ];
    for (arch, probes) in [
        (SeccompArch::Aarch64, probes_aarch64),
        (SeccompArch::X86_64, probes_x86_64),
        (SeccompArch::Arm, probes_arm),
    ] {
        let app_trap = compile_ok(arch, SeccompProfile::App(PolicyFlags::OFFLINE))?;
        let app_kill = compile_ok(
            arch,
            SeccompProfile::App(PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION)),
        )?;
        let worker_trap = compile_ok(arch, SeccompProfile::IsolatedWorker(DenyAction::Trap))?;
        let worker_kill =
            compile_ok(arch, SeccompProfile::IsolatedWorker(DenyAction::KillProcess))?;
        for &nr in probes {
            let data = SeccompData::new(arch.audit_arch(), nr);
            assert_eq!(run_ok(&app_trap, data)?.0, SECCOMP_RET_ERRNO_ENOSYS, "{arch:?} nr={nr}");
            assert_eq!(run_ok(&app_kill, data)?.0, SECCOMP_RET_ERRNO_ENOSYS, "{arch:?} nr={nr}");
            assert_eq!(run_ok(&worker_trap, data)?.0, SECCOMP_RET_TRAP, "{arch:?} nr={nr}");
            assert_eq!(run_ok(&worker_kill, data)?.0, SECCOMP_RET_KILL_PROCESS, "{arch:?} nr={nr}");
        }
    }
    Ok(())
}

#[test]
fn exhaustive_isolated_worker_policy() -> Result<(), String> {
    for arch in SeccompArch::ALL {
        let prog = compile_ok(arch, SeccompProfile::IsolatedWorker(DenyAction::Trap))?;
        let unconditional: BTreeSet<u32> =
            arch.isolated_worker_unconditional_syscalls().iter().copied().collect();
        for nr in 0..=1024u32 {
            let args = if nr == arch.ioctl_nr() {
                [0, 0xFFFF_FFFF_C030_6201u64, 0, 0, 0, 0]
            } else if nr == arch.mmap_nr() || nr == arch.mprotect_nr() {
                [0, 4096, 3, 0, 0, 0]
            } else {
                [0; 6]
            };
            let (ret, _) = run_ok(&prog, SeccompData::with_args(arch.audit_arch(), nr, args))?;
            let is_allowed = unconditional.contains(&nr)
                || nr == arch.ioctl_nr()
                || nr == arch.mmap_nr()
                || nr == arch.mprotect_nr();
            assert_eq!(ret, if is_allowed { SECCOMP_RET_ALLOW } else { SECCOMP_RET_TRAP });
        }
        for ioc_type in 0..=255u32 {
            let cmd = 0xC030_0001u32 | (ioc_type << 8);
            let data = SeccompData::with_args(
                arch.audit_arch(),
                arch.ioctl_nr(),
                [3, u64::from(cmd), 0, 0, 0, 0],
            );
            let expected =
                if ioc_type == u32::from(b'b') { SECCOMP_RET_ALLOW } else { SECCOMP_RET_TRAP };
            assert_eq!(run_ok(&prog, data)?.0, expected);
        }
        for nr in [arch.mmap_nr(), arch.mprotect_nr()] {
            for prot in 0..=15u32 {
                let data = SeccompData::with_args(
                    arch.audit_arch(),
                    nr,
                    [0, 4096, u64::from(prot), 0, 0, 0],
                );
                let expected =
                    if (prot & PROT_EXEC) != 0 { SECCOMP_RET_TRAP } else { SECCOMP_RET_ALLOW };
                assert_eq!(run_ok(&prog, data)?.0, expected);
            }
        }
    }
    Ok(())
}

#[test]
fn exhaustive_app_ioctl_filtering_all_arches_and_caps() -> Result<(), String> {
    let always_denied: &[(&str, u64)] = &[
        ("TIOCSTI", u64::from(IOCTL_TIOCSTI)),
        ("TIOCSTI upper-32 smuggled", (1u64 << 32) | u64::from(IOCTL_TIOCSTI)),
        ("TIOCLINUX", u64::from(IOCTL_TIOCLINUX)),
        ("KVM_GET_API_VERSION", 0x0000_AE00),
        ("KVM_CREATE_VM", 0x0000_AE01),
        ("VHOST_GET_FEATURES", 0xFFFF_FFFF_8008_AF00),
        ("VHOST_SET_OWNER", 0x0000_AF01),
        ("BLKROSET", 0x0000_125D),
        ("BLKGETSIZE", 0x0000_1260),
        ("BLKGETSIZE64", 0x8008_1272),
        ("LOOP_SET_FD", 0x0000_4C00),
        ("LOOP_GET_STATUS64", 0x0000_4C05),
        ("LOOP_CTL_GET_FREE", 0x0000_4C82),
        ("DM_VERSION", 0xFFFF_FFFF_C138_FD00),
        ("SG_IO", 0x0000_2285),
        ("CDROMEJECT", 0x0000_5309),
        ("PPPIOCGFLAGS", 0x8004_745A),
        ("FDCLRPRM", 0x0000_0241),
        ("FS_IOC_SETFLAGS (64-bit)", 0x4008_6602),
        ("FS_IOC_SETFLAGS (32-bit)", 0x4004_6602),
        ("FS_IOC_FIEMAP", 0xFFFF_FFFF_C020_660B),
        ("EXT4_IOC_RESIZE_FS", 0x4008_6610),
        ("EXT4_IOC_SHUTDOWN", 0x8004_587D),
        ("FS_IOC_SET_ENCRYPTION_POLICY", 0x800C_6613),
        ("F2FS_IOC_GARBAGE_COLLECT", 0x4004_F506),
        ("F2FS_IOC_WRITE_CHECKPOINT", 0x0000_F507),
        ("F2FS_IOC_SET_PIN_FILE (Samsung libsqlite)", 0x4004_F50D),
        ("F2FS_IOC_RESIZE_FS", 0x4008_F510),
        ("F2FS_IOC_SEC_TRIM_FILE (Samsung libsqlite)", 0x4018_F514),
        ("F2FS_IOC_CHECK_ENCRYPTED_DATA_IS_ZERO (Samsung libsqlite)", 0x8004_F528),
        ("F2FS_IOC_CHECK_ENCRYPTED_DATA_IS_ZERO (sign-extended)", 0xFFFF_FFFF_8004_F528),
        ("FIBMAP", u64::from(IOCTL_FIBMAP)),
        ("FIGETBSZ", u64::from(IOCTL_FIGETBSZ)),
    ];

    let always_allowed: &[(&str, u64)] = &[
        ("BINDER_WRITE_READ", 0xFFFF_FFFF_C030_6201),
        ("DMA_BUF_IOCTL_SYNC", 0x4008_6200),
        ("DRM_IOCTL_VERSION", 0xC040_6400),
        ("KGSL_IOCTL_DEVICE_GETPROPERTY", 0xC010_0902),
        ("Mali KBASE 0x80", 0xC008_8000),
        ("Mali KBASE 0x82", 0xC010_8201),
        ("PowerVR 0x67", 0xC020_6700),
        ("ashmem 0x77", 0x4100_7701),
        ("sync 0x3E", 0x4004_3E00),
        ("UFFDIO_API", 0xC018_AA3F),
        ("SIOCGIFADDR", 0x0000_8915),
        ("TCGETS", 0x0000_5401),
        ("TIOCGWINSZ", 0x0000_5413),
        ("TIOCSWINSZ", 0x0000_5414),
        ("FIONREAD", 0x0000_541B),
        ("FIONBIO", 0x0000_5421),
        ("TIOCGPTN", 0x8004_5430),
        ("FIOCLEX", 0x0000_5451),
        ("FS_IOC_GETFLAGS (64-bit)", 0x8008_6601),
        ("FS_IOC_GETFLAGS (32-bit)", 0x8004_6601),
        ("FS_IOC_ENABLE_VERITY", 0x4080_6685),
        ("FS_IOC_MEASURE_VERITY", 0xC004_6686),
        ("FS_IOC_READ_VERITY_METADATA", 0xC028_6687),
        ("F2FS_IOC_GET_FEATURES", 0x8004_F50C),
        ("F2FS_IOC_START_ATOMIC_WRITE", 0x0000_F501),
        ("F2FS_IOC_COMMIT_ATOMIC_WRITE", 0x0000_F502),
        ("F2FS_IOC_ABORT_ATOMIC_WRITE", 0x0000_F505),
    ];

    let all_caps = PolicyFlags::from_bits_truncate(
        PolicyFlags::ALLOW_NET
            | PolicyFlags::ALLOW_BLUETOOTH
            | PolicyFlags::ALLOW_VPN
            | PolicyFlags::ALLOW_USB
            | PolicyFlags::ALLOW_CAMERA,
    );
    let kill_offline = PolicyFlags::from_bits_truncate(PolicyFlags::KILL_ON_VIOLATION);

    let cap_combos = [
        PolicyFlags::OFFLINE,
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_VPN),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_USB),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_CAMERA),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_VPN | PolicyFlags::ALLOW_USB),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_USB | PolicyFlags::ALLOW_CAMERA),
        all_caps,
    ];

    for arch in SeccompArch::ALL {
        let prog_offline = compile_ok(arch, SeccompProfile::App(PolicyFlags::OFFLINE))?;
        let prog_all = compile_ok(arch, SeccompProfile::App(all_caps))?;
        let prog_kill = compile_ok(arch, SeccompProfile::App(kill_offline))?;
        let prog_worker_trap = compile_ok(arch, SeccompProfile::IsolatedWorker(DenyAction::Trap))?;
        let prog_worker_kill =
            compile_ok(arch, SeccompProfile::IsolatedWorker(DenyAction::KillProcess))?;

        for &(label, cmd) in always_denied {
            let data =
                SeccompData::with_args(arch.audit_arch(), arch.ioctl_nr(), [3, cmd, 0, 0, 0, 0]);
            assert_eq!(
                run_ok(&prog_offline, data)?.0,
                SECCOMP_RET_ERRNO_ENOTTY,
                "{arch:?} offline {label}"
            );
            assert_eq!(
                run_ok(&prog_all, data)?.0,
                SECCOMP_RET_ERRNO_ENOTTY,
                "{arch:?} all_caps {label}"
            );
            assert_eq!(
                run_ok(&prog_kill, data)?.0,
                SECCOMP_RET_ERRNO_ENOTTY,
                "{arch:?} kill {label}"
            );
            assert_eq!(
                run_ok(&prog_worker_trap, data)?.0,
                SECCOMP_RET_TRAP,
                "{arch:?} worker_trap {label}"
            );
            assert_eq!(
                run_ok(&prog_worker_kill, data)?.0,
                SECCOMP_RET_KILL_PROCESS,
                "{arch:?} worker_kill {label}"
            );
        }

        for &(label, cmd) in always_allowed {
            let data =
                SeccompData::with_args(arch.audit_arch(), arch.ioctl_nr(), [3, cmd, 0, 0, 0, 0]);
            assert_eq!(
                run_ok(&prog_offline, data)?.0,
                SECCOMP_RET_ALLOW,
                "{arch:?} offline {label}"
            );
            assert_eq!(run_ok(&prog_all, data)?.0, SECCOMP_RET_ALLOW, "{arch:?} all_caps {label}");
        }

        // Capability-gated ioctls: TUN, USBDEVFS, VIDIOC across every capability combination.
        let tun_cmds: &[u64] =
            &[0x4004_54C8, 0x4004_54CA, 0xFFFF_FFFF_8004_54D2, 0x0000_54E3, 0x0000_54E5];
        let usb_cmds: &[u64] = &[0xC018_5500, 0xC018_5502, 0x0000_5514, 0x8004_551A];
        let vid_cmds: &[u64] = &[0xFFFF_FFFF_8068_5600, 0xC0D0_5605, 0x4004_5612];

        for flags in cap_combos {
            let prog = compile_ok(arch, SeccompProfile::App(flags))?;
            for &cmd in tun_cmds {
                let data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.ioctl_nr(),
                    [3, cmd, 0, 0, 0, 0],
                );
                let expected =
                    if flags.allows_vpn() { SECCOMP_RET_ALLOW } else { SECCOMP_RET_ERRNO_ENOTTY };
                assert_eq!(run_ok(&prog, data)?.0, expected, "{arch:?} {flags:?} TUN 0x{cmd:x}");
            }
            for &cmd in usb_cmds {
                let data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.ioctl_nr(),
                    [3, cmd, 0, 0, 0, 0],
                );
                let expected =
                    if flags.allows_usb() { SECCOMP_RET_ALLOW } else { SECCOMP_RET_ERRNO_ENOTTY };
                assert_eq!(run_ok(&prog, data)?.0, expected, "{arch:?} {flags:?} USB 0x{cmd:x}");
            }
            for &cmd in vid_cmds {
                let data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.ioctl_nr(),
                    [3, cmd, 0, 0, 0, 0],
                );
                let expected = if flags.allows_camera() {
                    SECCOMP_RET_ALLOW
                } else {
                    SECCOMP_RET_ERRNO_ENOTTY
                };
                assert_eq!(run_ok(&prog, data)?.0, expected, "{arch:?} {flags:?} VID 0x{cmd:x}");
            }

            // Exhaustive 65,536-entry sweep over all `(type << 8) | nr` values against reference oracle.
            for cmd16 in 0..=0xFFFFu32 {
                let data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.ioctl_nr(),
                    [3, u64::from(cmd16), 0, 0, 0, 0],
                );
                let expected = if is_app_ioctl_allowed(cmd16, flags) {
                    SECCOMP_RET_ALLOW
                } else {
                    SECCOMP_RET_ERRNO_ENOTTY
                };
                assert_eq!(
                    run_ok(&prog, data)?.0,
                    expected,
                    "{arch:?} {flags:?} cmd16=0x{cmd16:04x}"
                );
            }
            // Boundary checks right around TUN range (0x54C7 allowed, 0x54C8..=0x54E5 gated, 0x54E6 allowed).
            for (cmd16, gated) in [
                (IOCTL_TUN_CMD16_LO - 1, false),
                (IOCTL_TUN_CMD16_LO, true),
                (IOCTL_TUN_CMD16_HI, true),
                (IOCTL_TUN_CMD16_HI + 1, false),
            ] {
                let data = SeccompData::with_args(
                    arch.audit_arch(),
                    arch.ioctl_nr(),
                    [3, u64::from(cmd16), 0, 0, 0, 0],
                );
                let expected = if !gated || flags.allows_vpn() {
                    SECCOMP_RET_ALLOW
                } else {
                    SECCOMP_RET_ERRNO_ENOTTY
                };
                assert_eq!(run_ok(&prog, data)?.0, expected);
            }
        }
    }
    Ok(())
}
