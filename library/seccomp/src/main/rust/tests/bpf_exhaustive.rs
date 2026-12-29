#![forbid(unsafe_code)]
//! Layer 1 verification: exhaustive cBPF VM proof across all 3 architectures
//! (`aarch64`, `arm`, `x86_64`) and all profiles (`Offline`, `Network`,
//! `Network+BT`, `KillOnViolation`, `IsolatedWorker`).

use ma_seccomp::bpf::{
    validate_program, AUDIT_ARCH_AARCH64, AUDIT_ARCH_ARM, AUDIT_ARCH_X86_64, BPF_MAXINSNS,
    SECCOMP_RET_ALLOW, SECCOMP_RET_ERRNO_ENOSYS, SECCOMP_RET_KILL_PROCESS, SECCOMP_RET_TRAP,
};
use ma_seccomp::policy::{
    AF_BLUETOOTH, AF_INET, AF_INET6, AF_NETLINK, AF_UNIX, CLONE_NEWCGROUP, CLONE_NEWIPC,
    CLONE_NEWNET, CLONE_NEWNS, CLONE_NEWPID, CLONE_NEWTIME, CLONE_NEWUSER, CLONE_NEWUTS, PROT_EXEC,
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
fn exhaustive_app_syscall_allowlist_all_arches_and_profiles() -> Result<(), String> {
    let flag_sets = [
        PolicyFlags::OFFLINE,
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH),
        PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NETLINK),
        PolicyFlags::from_bits_truncate(
            PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH | PolicyFlags::KILL_ON_VIOLATION,
        ),
    ];

    for arch in SeccompArch::ALL {
        let unconditional: BTreeSet<u32> =
            arch.app_unconditional_syscalls().iter().copied().collect();
        let soft_deny: BTreeSet<u32> =
            arch.app_soft_deny_enosys_syscalls().iter().copied().collect();
        assert!(!unconditional.contains(&arch.socket_nr()));
        assert!(!unconditional.contains(&arch.socketpair_nr()));
        assert!(!unconditional.contains(&arch.clone_nr()));
        assert!(!soft_deny.contains(&arch.socket_nr()));
        assert!(!soft_deny.contains(&arch.socketpair_nr()));
        assert!(!soft_deny.contains(&arch.clone_nr()));
        assert!(unconditional.is_disjoint(&soft_deny), "allow and soft-deny overlap on {arch:?}");
        for flags in flag_sets {
            let profile = SeccompProfile::App(flags);
            let prog = compile_ok(arch, profile)?;
            let expected_deny = flags.deny_action().seccomp_ret();
            assert!(prog.len() < 256, "{arch:?} {flags:?} too large: {}", prog.len());
            let mut max_steps = 0usize;
            for nr in 0..=1024u32 {
                let args = if nr == arch.socket_nr() || nr == arch.socketpair_nr() {
                    [u64::from(AF_UNIX), 0, 0, 0, 0, 0]
                } else {
                    [0; 6]
                };
                let (ret, steps) =
                    run_ok(&prog, SeccompData::with_args(arch.audit_arch(), nr, args))?;
                max_steps = max_steps.max(steps);
                let is_allowed = unconditional.contains(&nr)
                    || nr == arch.socket_nr()
                    || nr == arch.socketpair_nr()
                    || nr == arch.clone_nr();
                let expected = if is_allowed {
                    SECCOMP_RET_ALLOW
                } else if soft_deny.contains(&nr) {
                    SECCOMP_RET_ERRNO_ENOSYS
                } else {
                    expected_deny
                };
                assert_eq!(ret, expected, "arch={arch:?} flags={flags:?} nr={nr}");
            }
            assert!(max_steps <= 30, "arch={arch:?} max_steps={max_steps}");
            for nr in 0x000F_0000u32..=0x000F_0010u32 {
                let (ret, _) = run_ok(&prog, SeccompData::new(arch.audit_arch(), nr))?;
                let expected =
                    if arch == SeccompArch::Arm && (nr == 0x000F_0002 || nr == 0x000F_0005) {
                        SECCOMP_RET_ALLOW
                    } else {
                        expected_deny
                    };
                assert_eq!(ret, expected, "arch={arch:?} arm-private nr=0x{nr:x}");
            }
            for nr in 0x4000_0000u32..=0x4000_0200u32 {
                let (ret, _) = run_ok(&prog, SeccompData::new(arch.audit_arch(), nr))?;
                assert_eq!(ret, expected_deny, "arch={arch:?} x32 nr=0x{nr:x}");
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
        0x4000_0003, // AUDIT_ARCH_I386
        AUDIT_ARCH_ARM,
        AUDIT_ARCH_AARCH64,
        AUDIT_ARCH_X86_64,
        0xC000_00F3, // AUDIT_ARCH_RISCV64
        0x4000_00F3, // AUDIT_ARCH_RISCV32
        0x0000_0028, // AUDIT_ARCH_ARMEB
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
                // Even with an otherwise-allowed syscall number, wrong arch MUST KILL_PROCESS.
                let (ret, steps) = run_ok(&prog, SeccompData::new(wrong, 0))?;
                assert_eq!(
                    ret, SECCOMP_RET_KILL_PROCESS,
                    "arch={arch:?} wrong_arch=0x{wrong:08x} must KILL_PROCESS"
                );
                assert_eq!(steps, 3, "arch mismatch must terminate immediately at instruction 3");
            }
        }
    }
    Ok(())
}

#[test]
fn exhaustive_socket_domain_restrictions() -> Result<(), String> {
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

    for arch in SeccompArch::ALL {
        for &(flags, expected_domains) in cases {
            let prog = compile_ok(arch, SeccompProfile::App(flags))?;
            let allowed_set: BTreeSet<u32> = expected_domains.iter().copied().collect();

            for domain in 0..=64u32 {
                let (ret, _) = run_ok(
                    &prog,
                    SeccompData::with_args(
                        arch.audit_arch(),
                        arch.socket_nr(),
                        [u64::from(domain), 1, 0, 0, 0, 0],
                    ),
                )?;
                let expected = if allowed_set.contains(&domain) {
                    SECCOMP_RET_ALLOW
                } else {
                    SECCOMP_RET_TRAP
                };
                assert_eq!(ret, expected, "socket(domain={domain}) arch={arch:?} flags={flags:?}");

                // socketpair() must ONLY allow AF_UNIX regardless of network/BT flags.
                let (sp_ret, _) = run_ok(
                    &prog,
                    SeccompData::with_args(
                        arch.audit_arch(),
                        arch.socketpair_nr(),
                        [u64::from(domain), 1, 0, 0, 0, 0],
                    ),
                )?;
                let sp_expected =
                    if domain == AF_UNIX { SECCOMP_RET_ALLOW } else { SECCOMP_RET_TRAP };
                assert_eq!(
                    sp_ret, sp_expected,
                    "socketpair(domain={domain}) arch={arch:?} flags={flags:?}"
                );
            }

            // On 64-bit architectures, non-zero upper 32 bits in domain must be denied.
            if arch.is_64bit() {
                let smuggled = (1u64 << 32) | u64::from(AF_UNIX);
                let (ret, _) = run_ok(
                    &prog,
                    SeccompData::with_args(
                        arch.audit_arch(),
                        arch.socket_nr(),
                        [smuggled, 1, 0, 0, 0, 0],
                    ),
                )?;
                assert_eq!(ret, SECCOMP_RET_TRAP, "upper-32-bit smuggling must be denied");
            }
        }
    }
    Ok(())
}

#[test]
fn exhaustive_clone_namespace_block() -> Result<(), String> {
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
    // Typical bionic pthread_create clone flags (no CLONE_NEW* bits).
    let normal_thread_flags: u64 = 0x003D_0F00;

    for arch in SeccompArch::ALL {
        let prog = compile_ok(arch, SeccompProfile::App(PolicyFlags::OFFLINE))?;

        let (ok_ret, _) = run_ok(
            &prog,
            SeccompData::with_args(
                arch.audit_arch(),
                arch.clone_nr(),
                [normal_thread_flags, 0, 0, 0, 0, 0],
            ),
        )?;
        assert_eq!(ok_ret, SECCOMP_RET_ALLOW, "normal pthread clone must be allowed on {arch:?}");

        for &bit in &ns_bits {
            let (ret_solo, _) = run_ok(
                &prog,
                SeccompData::with_args(
                    arch.audit_arch(),
                    arch.clone_nr(),
                    [u64::from(bit), 0, 0, 0, 0, 0],
                ),
            )?;
            assert_eq!(ret_solo, SECCOMP_RET_TRAP, "clone(0x{bit:x}) must be denied on {arch:?}");

            let (ret_mixed, _) = run_ok(
                &prog,
                SeccompData::with_args(
                    arch.audit_arch(),
                    arch.clone_nr(),
                    [normal_thread_flags | u64::from(bit), 0, 0, 0, 0, 0],
                ),
            )?;
            assert_eq!(
                ret_mixed, SECCOMP_RET_TRAP,
                "clone(normal | 0x{bit:x}) must be denied on {arch:?}"
            );
        }
    }
    Ok(())
}

#[test]
fn exhaustive_high_risk_syscalls_denied() -> Result<(), String> {
    let denied_aarch64: &[u32] = &[
        0, 1, 2, 3, 4, // io_setup..io_getevents
        30, 31, // ioprio_set/get
        33, // mknodat
        39, 40, // umount2, mount
        41, // pivot_root
        54, // fchownat
        60, // quotactl
        75, 77, // vmsplice, tee
        89, // acct
        92, // personality
        97, // unshare
        104, 105, 106, // kexec_load, init_module, delete_module
        117, // ptrace
        142, // reboot
        217, 218, 219, // add_key, request_key, keyctl
        224, 225, // swapon, swapoff
        230, 231, // mlockall, munlockall
        241, // perf_event_open
        268, // setns
        271, // process_vm_writev
        273, // finit_module
        280, // bpf
        281, // execveat
        284, // mlock2
        425, 426, 427, // io_uring_*
        435, // clone3
        438, // pidfd_getfd
        463, 464, 465, 466, // *xattrat
    ];

    let denied_x86_64: &[u32] = &[
        101, // ptrace
        133, // mknod
        135, // personality
        151, 152, // mlockall, munlockall
        155, // pivot_root
        163, // acct
        165, 166, // mount, umount2
        167, 168, // swapon, swapoff
        169, // reboot
        175, 176, // init_module, delete_module
        179, // quotactl
        206, 207, 208, 209, 210, // io_setup..io_cancel
        246, // kexec_load
        248, 249, 250, // add_key, request_key, keyctl
        251, 252, // ioprio_set/get
        259, 260, // mknodat, fchownat
        272, // unshare
        276, 278, // tee, vmsplice
        298, // perf_event_open
        308, // setns
        311, // process_vm_writev
        313, // finit_module
        321, // bpf
        322, // execveat
        325, // mlock2
        425, 426, 427, // io_uring_*
        435, // clone3
        438, // pidfd_getfd
        463, 464, 465, 466, // *xattrat
    ];

    let denied_arm: &[u32] = &[
        21, 26, 51, 52, 87, 88, // mount, ptrace, acct, umount2, swapon, swapoff
        115, 128, 129, 131, 136, // reboot, init_module, delete_module, quotactl, personality
        152, 153, // mlockall, munlockall
        218, // pivot_root
        243, 244, 245, 246, 247, // io_setup..io_cancel
        309, 310, 311, // add_key, request_key, keyctl
        314, 315, // ioprio_set/get
        324, 325, // mknodat, fchownat
        337, // unshare
        342, 343, // tee, vmsplice
        347, // kexec_load
        364, // perf_event_open
        375, // setns
        377, // process_vm_writev
        379, // finit_module
        386, // bpf
        387, // execveat
        390, // mlock2
        425, 426, 427, // io_uring_*
        435, // clone3
        438, // pidfd_getfd
        463, 464, 465, 466, // *xattrat
    ];

    for (arch, denied_list) in [
        (SeccompArch::Aarch64, denied_aarch64),
        (SeccompArch::X86_64, denied_x86_64),
        (SeccompArch::Arm, denied_arm),
    ] {
        let flags =
            PolicyFlags::from_bits_truncate(PolicyFlags::ALLOW_NET | PolicyFlags::ALLOW_BLUETOOTH);
        let prog = compile_ok(arch, SeccompProfile::App(flags))?;
        for &nr in denied_list {
            let (ret, _) = run_ok(&prog, SeccompData::new(arch.audit_arch(), nr))?;
            assert_eq!(
                ret, SECCOMP_RET_TRAP,
                "high-risk syscall nr={nr} MUST be hard-denied on {arch:?}"
            );
        }
    }
    Ok(())
}

#[test]
fn exhaustive_soft_deny_enosys_probes_app_only() -> Result<(), String> {
    let probes_aarch64: &[u32] = &[5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 55, 76, 91, 232, 270];
    let probes_x86_64: &[u32] =
        &[27, 93, 126, 188, 189, 190, 191, 192, 193, 194, 195, 196, 197, 198, 199, 275, 310];
    let probes_arm: &[u32] =
        &[95, 185, 207, 219, 226, 227, 228, 229, 230, 231, 232, 233, 234, 235, 236, 237, 340, 376];

    for (arch, probes) in [
        (SeccompArch::Aarch64, probes_aarch64),
        (SeccompArch::X86_64, probes_x86_64),
        (SeccompArch::Arm, probes_arm),
    ] {
        assert_eq!(arch.app_soft_deny_enosys_syscalls(), probes);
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
            assert_eq!(run_ok(&app_trap, data)?.0, SECCOMP_RET_ERRNO_ENOSYS);
            assert_eq!(run_ok(&app_kill, data)?.0, SECCOMP_RET_ERRNO_ENOSYS);
            assert_eq!(run_ok(&worker_trap, data)?.0, SECCOMP_RET_TRAP);
            assert_eq!(run_ok(&worker_kill, data)?.0, SECCOMP_RET_KILL_PROCESS);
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

        // Exhaustively check 0..=1024 with safe arguments for conditional syscalls.
        for nr in 0..=1024u32 {
            let args = if nr == arch.ioctl_nr() {
                // BINDER_WRITE_READ (_IOWR('b', 1, ...)), sign-extended like C int on LP64.
                [0, 0xFFFF_FFFF_C030_6201u64, 0, 0, 0, 0]
            } else if nr == arch.mmap_nr() || nr == arch.mprotect_nr() {
                [0, 4096, 3 /* PROT_READ | PROT_WRITE */, 0, 0, 0]
            } else {
                [0; 6]
            };
            let (ret, _) = run_ok(&prog, SeccompData::with_args(arch.audit_arch(), nr, args))?;
            let is_allowed = unconditional.contains(&nr)
                || nr == arch.ioctl_nr()
                || nr == arch.mmap_nr()
                || nr == arch.mprotect_nr();
            let expected = if is_allowed { SECCOMP_RET_ALLOW } else { SECCOMP_RET_TRAP };
            assert_eq!(ret, expected, "IsolatedWorker arch={arch:?} nr={nr}");
        }

        // socket() must be denied for EVERY domain 0..=64.
        for domain in 0..=64u32 {
            let (ret, _) = run_ok(
                &prog,
                SeccompData::with_args(
                    arch.audit_arch(),
                    arch.socket_nr(),
                    [u64::from(domain), 1, 0, 0, 0, 0],
                ),
            )?;
            assert_eq!(ret, SECCOMP_RET_TRAP, "IsolatedWorker must deny socket({domain})");
        }

        // ioctl() must allow ONLY Binder type byte ('b' == 0x62) across all 256 ioctl types.
        for ioc_type in 0..=255u32 {
            let cmd = 0xC030_0001u32 | (ioc_type << 8);
            let (ret, _) = run_ok(
                &prog,
                SeccompData::with_args(
                    arch.audit_arch(),
                    arch.ioctl_nr(),
                    [3, u64::from(cmd), 0, 0, 0, 0],
                ),
            )?;
            let expected =
                if ioc_type == u32::from(b'b') { SECCOMP_RET_ALLOW } else { SECCOMP_RET_TRAP };
            assert_eq!(ret, expected, "IsolatedWorker ioctl type=0x{ioc_type:02x} on {arch:?}");
        }

        // mmap / mprotect must deny any call with PROT_EXEC bit set and allow without it.
        for &nr in &[arch.mmap_nr(), arch.mprotect_nr()] {
            for prot in 0..=15u32 {
                let (ret, _) = run_ok(
                    &prog,
                    SeccompData::with_args(
                        arch.audit_arch(),
                        nr,
                        [0, 4096, u64::from(prot), 0, 0, 0],
                    ),
                )?;
                let expected =
                    if (prot & PROT_EXEC) != 0 { SECCOMP_RET_TRAP } else { SECCOMP_RET_ALLOW };
                assert_eq!(ret, expected, "IsolatedWorker nr={nr} prot=0x{prot:x} on {arch:?}");
            }
        }
    }
    Ok(())
}
