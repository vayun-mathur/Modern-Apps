#![forbid(unsafe_code)]
//! Pure-Rust seccomp-BPF bytecode compiler.
//!
//! Compiles a [`SeccompArch`] + [`SeccompProfile`] into a validated, compact
//! `Vec<SockFilter>` using:
//! 1. Single-architecture lock (`AUDIT_ARCH_*` mismatch -> `SECCOMP_RET_KILL_PROCESS`).
//! 2. Inline argument-filtered handlers (`socket`, `socketpair`, `clone` for `App`;
//!    Binder-only `ioctl` and W^X `mmap`/`mprotect` for `IsolatedWorker`).
//! 3. Contiguous-range coalescing + balanced binary search tree over the explicit
//!    unconditional syscall allowlist (`O(log R)` comparisons per syscall).
//! 4. Post-emission static verification via [`crate::bpf::validate_program`].

use crate::bpf::{
    offset_arg_hi, offset_arg_lo, FilterError, SockFilter, OFFSET_ARCH, OFFSET_NR,
    SECCOMP_RET_ALLOW, SECCOMP_RET_ERRNO_EACCES, SECCOMP_RET_ERRNO_EAFNOSUPPORT,
    SECCOMP_RET_ERRNO_EINVAL, SECCOMP_RET_ERRNO_ENOSYS, SECCOMP_RET_ERRNO_ENOTTY,
    SECCOMP_RET_KILL_PROCESS,
};
use crate::ioctl::{
    app_denied_cmd16_ranges, APP_DENIED_EXACT_IOCTLS, IOCTL_BINDER_TYPE_SHIFTED, IOCTL_CMD16_MASK,
    IOCTL_TYPE_MASK,
};
use crate::ir::{Builder, LabelId, Target};
use crate::policy::{
    PolicyFlags, SeccompArch, SeccompProfile, AF_UNIX, APP_ALLOWED_PRCTL_OPS, CLONE_NAMESPACE_MASK,
    PROT_EXEC,
};

/// Coalesce a sorted, strictly increasing slice of syscall numbers into inclusive `[lo, hi]` runs.
fn coalesce_ranges(syscalls: &[u32]) -> Result<Vec<(u32, u32)>, FilterError> {
    let mut sorted = syscalls.to_vec();
    sorted.sort_unstable();

    let mut ranges: Vec<(u32, u32)> = Vec::new();
    for nr in sorted {
        match ranges.last_mut() {
            Some((_, hi)) if nr == *hi => return Err(FilterError::DuplicateSyscall(nr)),
            Some((_, hi)) if nr == hi.saturating_add(1) => *hi = nr,
            _ => ranges.push((nr, nr)),
        }
    }
    Ok(ranges)
}

/// Emit a balanced binary search tree over sorted contiguous `[lo, hi]` ranges.
///
/// Assumes accumulator `A` currently holds `seccomp_data.nr`.
fn emit_range_bst(b: &mut Builder, ranges: &[(u32, u32)], allow: LabelId, deny: LabelId) {
    let len = ranges.len();
    if len == 0 {
        b.ja(deny);
        return;
    }
    if len == 1 {
        if let Some(&(lo, hi)) = ranges.first() {
            if lo == hi {
                b.jeq(lo, Target::Label(allow), Target::Label(deny));
            } else {
                // `A >= lo` -> fall through to `A > hi ? deny : allow`
                b.jge(lo, Target::Next, Target::Label(deny));
                b.jgt(hi, Target::Label(deny), Target::Label(allow));
            }
        }
        return;
    }

    let mid = len / 2;
    let Some((left, right)) = ranges.split_at_checked(mid) else {
        b.ja(deny);
        return;
    };
    let Some(&(pivot, _)) = right.first() else {
        b.ja(deny);
        return;
    };

    let right_label = b.new_label();
    // If A >= pivot, jump to right_label; else fall through into left subtree.
    b.jge(pivot, Target::Label(right_label), Target::Next);
    emit_range_bst(b, left, allow, deny);
    b.bind(right_label);
    emit_range_bst(b, right, allow, deny);
}

fn emit_socket_check(
    b: &mut Builder,
    arch: SeccompArch,
    syscall_nr: u32,
    allowed_domains: &[u32],
    allow: LabelId,
    deny: LabelId,
) {
    let skip = b.new_label();
    b.jeq(syscall_nr, Target::Next, Target::Label(skip));
    if arch.is_64bit() {
        b.ld_abs(offset_arg_hi(0));
        b.jeq(0, Target::Next, Target::Label(deny));
    }
    b.ld_abs(offset_arg_lo(0));
    for (i, &domain) in allowed_domains.iter().enumerate() {
        let is_last = i + 1 == allowed_domains.len();
        let jf = if is_last { Target::Label(deny) } else { Target::Next };
        b.jeq(domain, Target::Label(allow), jf);
    }
    if allowed_domains.is_empty() {
        b.ja(deny);
    }
    b.bind(skip);
}

fn emit_clone_namespace_check(b: &mut Builder, arch: SeccompArch, allow: LabelId, deny: LabelId) {
    let skip = b.new_label();
    b.jeq(arch.clone_nr(), Target::Next, Target::Label(skip));
    b.ld_abs(offset_arg_lo(0));
    b.jset(CLONE_NAMESPACE_MASK, Target::Label(deny), Target::Label(allow));
    b.bind(skip);
}

/// Filter `prctl(option, ...)` to [`APP_ALLOWED_PRCTL_OPS`]; unlisted options
/// return `SECCOMP_RET_ERRNO(EINVAL)` without executing the kernel handler.
fn emit_prctl_check(b: &mut Builder, arch: SeccompArch, allow: LabelId) -> Result<(), FilterError> {
    let prctl_ranges = coalesce_ranges(APP_ALLOWED_PRCTL_OPS)?;
    let skip = b.new_label();
    let einval = b.new_label();
    b.jeq(arch.prctl_nr(), Target::Next, Target::Label(skip));
    if arch.is_64bit() {
        b.ld_abs(offset_arg_hi(0));
        b.jeq(0, Target::Next, Target::Label(einval));
    }
    b.ld_abs(offset_arg_lo(0));
    emit_range_bst(b, &prctl_ranges, allow, einval);
    b.bind(einval);
    b.ret_k(SECCOMP_RET_ERRNO_EINVAL);
    b.bind(skip);
    Ok(())
}

/// On offline apps, restrict `sendto`/`recvfrom` to NULL peer address (`args[4] == 0`),
/// permitting connected-socket `send()`/`recv()` (Android `InputChannel` and `LocalSocket`)
/// while denying addressed datagram `sendto`/`recvfrom` with `SECCOMP_RET_ERRNO(EACCES)`.
fn emit_null_addr_socket_check(
    b: &mut Builder,
    arch: SeccompArch,
    syscall_nr: u32,
    allow: LabelId,
    deny: LabelId,
) {
    let skip = b.new_label();
    b.jeq(syscall_nr, Target::Next, Target::Label(skip));
    if arch.is_64bit() {
        b.ld_abs(offset_arg_hi(4));
        b.jeq(0, Target::Next, Target::Label(deny));
    }
    b.ld_abs(offset_arg_lo(4));
    b.jeq(0, Target::Label(allow), Target::Label(deny));
    b.bind(skip);
}

/// Filter `ioctl(fd, cmd, arg)` in the `App` profile; denied exact commands, denied
/// `cmd16` ranges, and ungated capability ranges return `SECCOMP_RET_ERRNO(ENOTTY)`
/// without executing the kernel handler.
fn emit_app_ioctl_check(b: &mut Builder, arch: SeccompArch, flags: PolicyFlags, allow: LabelId) {
    let skip = b.new_label();
    let enotty = b.new_label();
    b.jeq(arch.ioctl_nr(), Target::Next, Target::Label(skip));
    b.ld_abs(offset_arg_lo(1));
    for &cmd in APP_DENIED_EXACT_IOCTLS {
        b.jeq(cmd, Target::Label(enotty), Target::Next);
    }
    b.alu_and_k(IOCTL_CMD16_MASK);
    let denied_ranges = app_denied_cmd16_ranges(flags);
    emit_range_bst(b, &denied_ranges, enotty, allow);
    b.bind(enotty);
    b.ret_k(SECCOMP_RET_ERRNO_ENOTTY);
    b.bind(skip);
}

fn emit_binder_ioctl_check(b: &mut Builder, arch: SeccompArch, allow: LabelId, deny: LabelId) {
    let skip = b.new_label();
    b.jeq(arch.ioctl_nr(), Target::Next, Target::Label(skip));
    // Linux kernel sys_ioctl reads cmd as unsigned int (low 32 bits); C callers may
    // sign-extend negative int requests like _IOWR('b', ...) into the upper 32 bits.
    b.ld_abs(offset_arg_lo(1));
    b.alu_and_k(IOCTL_TYPE_MASK);
    b.jeq(IOCTL_BINDER_TYPE_SHIFTED, Target::Label(allow), Target::Label(deny));
    b.bind(skip);
}

fn emit_no_prot_exec_check(
    b: &mut Builder,
    syscall_nr: u32,
    prot_arg_idx: u32,
    allow: LabelId,
    deny: LabelId,
) {
    let skip = b.new_label();
    b.jeq(syscall_nr, Target::Next, Target::Label(skip));
    b.ld_abs(offset_arg_lo(prot_arg_idx));
    b.jset(PROT_EXEC, Target::Label(deny), Target::Label(allow));
    b.bind(skip);
}

/// Compile a seccomp-BPF program for the given architecture and profile.
///
/// The returned program is guaranteed to pass [`validate_program`] and enforce:
/// - Rule 1: `AUDIT_ARCH` mismatch -> `SECCOMP_RET_KILL_PROCESS`
/// - Rule 2: Explicit syscall allowlist (`App`: `APP_HARD_DENY` and `x86_64` x32 ABI ->
///   `profile.deny_action()`, every other unlisted syscall -> `SECCOMP_RET_ERRNO(ENOSYS)`;
///   `IsolatedWorker`: every unlisted syscall -> `profile.deny_action()`)
/// - Rule 3: `App`: `socket(domain, ...)` restricted to profile's allowed domains;
///   `socketpair(domain, ...)` restricted to `AF_UNIX`
/// - Rule 4: `App`: `clone(flags, ...)` rejects all `CLONE_NEW*` namespace bits
/// - Rule 5: `IsolatedWorker`: Binder-only `ioctl`, no `PROT_EXEC` on `mmap`/`mprotect`,
///   no `socket`/`openat`/`execve`/`clone`
pub fn compile_filter(
    arch: SeccompArch,
    profile: SeccompProfile,
) -> Result<Vec<SockFilter>, FilterError> {
    let mut b = Builder::new();
    let allow = b.new_label();
    let deny = b.new_label();

    // Rule 1: Single-architecture lock (inline KILL_PROCESS so offset is always 1).
    let arch_ok = b.new_label();
    b.ld_abs(OFFSET_ARCH);
    b.jeq(arch.audit_arch(), Target::Label(arch_ok), Target::Next);
    b.ret_k(SECCOMP_RET_KILL_PROCESS);
    b.bind(arch_ok);

    // Load syscall number into accumulator A.
    b.ld_abs(OFFSET_NR);

    match profile {
        SeccompProfile::App(flags) => {
            emit_app_policy(&mut b, arch, flags, allow, deny)?;
        }
        SeccompProfile::IsolatedWorker(_) => {
            emit_isolated_worker_policy(&mut b, arch, allow, deny)?;
        }
    }

    b.bind(allow);
    b.ret_k(SECCOMP_RET_ALLOW);

    b.bind(deny);
    b.ret_k(profile.deny_action().seccomp_ret());

    b.finish()
}

fn range_contains(ranges: &[(u32, u32)], nr: u32) -> bool {
    ranges.iter().any(|&(lo, hi)| nr >= lo && nr <= hi)
}

fn check_disjoint_ranges(
    allow: &[(u32, u32)],
    other: &[(u32, u32)],
    conditional: &[u32],
) -> Result<(), FilterError> {
    for &nr in conditional {
        if range_contains(allow, nr) || range_contains(other, nr) {
            return Err(FilterError::DuplicateSyscall(nr));
        }
    }
    for &(lo, hi) in other {
        for nr in lo..=hi {
            if range_contains(allow, nr) {
                return Err(FilterError::DuplicateSyscall(nr));
            }
        }
    }
    Ok(())
}

/// x32 ABI syscall bit on `x86_64` (`__X32_SYSCALL_BIT`); all `nr >= X32_SYSCALL_BIT` are
/// hard-denied on `x86_64`.
const X32_SYSCALL_BIT: u32 = 0x4000_0000;

fn emit_app_policy(
    b: &mut Builder,
    arch: SeccompArch,
    flags: PolicyFlags,
    allow: LabelId,
    deny: LabelId,
) -> Result<(), FilterError> {
    // Build effective unconditional allowlist from base + capability-gated tables.
    let base = arch.app_unconditional_syscalls();
    let net_socks = arch.app_net_socket_syscalls();
    let mut allow_nrs = Vec::with_capacity(base.len() + net_socks.len() + 2);
    allow_nrs.extend_from_slice(base);
    if flags.allows_network_sockets() {
        allow_nrs.extend_from_slice(net_socks);
        allow_nrs.push(arch.sendto_nr());
        allow_nrs.push(arch.recvfrom_nr());
    }

    let allow_ranges = coalesce_ranges(&allow_nrs)?;
    let hard_deny_ranges = coalesce_ranges(arch.app_hard_deny_syscalls())?;
    let offline_net_ranges =
        if flags.allows_network_sockets() { Vec::new() } else { coalesce_ranges(net_socks)? };
    let mut conditional = vec![
        arch.ioctl_nr(),
        arch.socket_nr(),
        arch.socketpair_nr(),
        arch.clone_nr(),
        arch.prctl_nr(),
    ];
    if !flags.allows_network_sockets() {
        conditional.push(arch.sendto_nr());
        conditional.push(arch.recvfrom_nr());
    }
    check_disjoint_ranges(&allow_ranges, &hard_deny_ranges, &conditional)?;
    check_disjoint_ranges(&allow_ranges, &offline_net_ranges, &conditional)?;
    check_disjoint_ranges(&hard_deny_ranges, &offline_net_ranges, &[])?;

    // Rule 2: Hot-path balanced range BST over effective unconditional allowlist.
    // Emit a local ALLOW return right after the allow-BST so every BST branch delta
    // stays well below classic BPF's u8::MAX (255) conditional jump limit.
    let allow_hot = b.new_label();
    let cond_check = b.new_label();
    emit_range_bst(b, &allow_ranges, allow_hot, cond_check);
    b.bind(allow_hot);
    b.ret_k(SECCOMP_RET_ALLOW);

    // Conditional handlers run on allow-BST miss (accumulator A still holds nr).
    b.bind(cond_check);
    emit_app_ioctl_check(b, arch, flags, allow);
    let eafnosupport = b.new_label();
    let domains = flags.allowed_socket_domains();
    emit_socket_check(b, arch, arch.socket_nr(), &domains, allow, eafnosupport);
    emit_socket_check(b, arch, arch.socketpair_nr(), &[AF_UNIX], allow, eafnosupport);
    emit_clone_namespace_check(b, arch, allow, deny);
    emit_prctl_check(b, arch, allow)?;
    if !flags.allows_network_sockets() {
        let eacces = b.new_label();
        let after_offline_net = b.new_label();
        emit_null_addr_socket_check(b, arch, arch.sendto_nr(), allow, eacces);
        emit_null_addr_socket_check(b, arch, arch.recvfrom_nr(), allow, eacces);
        emit_range_bst(b, &offline_net_ranges, eacces, after_offline_net);
        b.bind(eacces);
        b.ret_k(SECCOMP_RET_ERRNO_EACCES);
        b.bind(after_offline_net);
    }

    // Hard-deny tier: exploit-only / privilege-escalation / container-escape syscalls
    // (plus x32 ABI syscalls on x86_64) return `deny` (TRAP / KILL_PROCESS).
    // Every other unlisted syscall defaults to ENOSYS without running any kernel handler.
    if arch == SeccompArch::X86_64 {
        b.jge(X32_SYSCALL_BIT, Target::Label(deny), Target::Next);
    }
    let enosys = b.new_label();
    emit_range_bst(b, &hard_deny_ranges, deny, enosys);

    b.bind(eafnosupport);
    b.ret_k(SECCOMP_RET_ERRNO_EAFNOSUPPORT);

    b.bind(enosys);
    b.ret_k(SECCOMP_RET_ERRNO_ENOSYS);
    Ok(())
}

fn emit_isolated_worker_policy(
    b: &mut Builder,
    arch: SeccompArch,
    allow: LabelId,
    deny: LabelId,
) -> Result<(), FilterError> {
    // Rule 5: Binder-only ioctl and W^X (no PROT_EXEC) on mmap/mprotect.
    emit_binder_ioctl_check(b, arch, allow, deny);
    emit_no_prot_exec_check(b, arch.mmap_nr(), 2, allow, deny);
    emit_no_prot_exec_check(b, arch.mprotect_nr(), 2, allow, deny);

    let ranges = coalesce_ranges(arch.isolated_worker_unconditional_syscalls())?;
    emit_range_bst(b, &ranges, allow, deny);
    Ok(())
}
