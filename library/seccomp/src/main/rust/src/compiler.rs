#![forbid(unsafe_code)]
//! Pure-Rust seccomp-BPF bytecode compiler.
//!
//! Compiles a [`SeccompArch`] + [`SeccompProfile`] into validated, compact classic BPF
//! bytecode using fixed-capacity stack buffers (zero heap allocations):
//! 1. Single-architecture lock (`AUDIT_ARCH_*` mismatch -> `SECCOMP_RET_KILL_PROCESS`).
//! 2. Inline argument-filtered handlers (`socket`, `socketpair`, `clone`, `prctl`, `ioctl`,
//!    and offline `sendto`/`recvfrom` for `App`).
//! 3. Contiguous-range coalescing + balanced binary search tree over the explicit
//!    unconditional syscall allowlist (`O(log R)` comparisons per syscall).
//! 4. Post-emission static verification via [`crate::bpf::validate_program`].

use crate::bpf::{
    offset_arg_hi, offset_arg_lo, FilterError, FixedBuf, SockFilter, MAX_COMPILED_INSNS,
    OFFSET_ARCH, OFFSET_NR, SECCOMP_RET_ALLOW, SECCOMP_RET_ERRNO_EACCES,
    SECCOMP_RET_ERRNO_EAFNOSUPPORT, SECCOMP_RET_ERRNO_EINVAL, SECCOMP_RET_ERRNO_ENOSYS,
    SECCOMP_RET_ERRNO_ENOTTY, SECCOMP_RET_KILL_PROCESS,
};
use crate::ioctl::{app_denied_cmd16_ranges_buf, APP_DENIED_EXACT_IOCTLS, IOCTL_CMD16_MASK};
use crate::ir::{Builder, LabelId, Target};
use crate::policy::{
    PolicyFlags, SeccompArch, SeccompProfile, AF_UNIX, APP_ALLOWED_PRCTL_OPS, CLONE_NAMESPACE_MASK,
};

const MAX_SYSCALLS: usize = 512;
const MAX_RANGES: usize = 256;

/// Sort a small slice of syscall numbers in place without pulling `core::slice::sort` (driftsort).
/// Input tables are already sorted with at most 9 capability-gated syscalls appended, so insertion
/// sort runs in near-linear time.
fn insertion_sort_u32(slice: &mut [u32]) {
    let mut i = 1usize;
    while i < slice.len() {
        let Some(&key) = slice.get(i) else {
            break;
        };
        let mut j = i;
        while j > 0 {
            let Some(&prev) = slice.get(j - 1) else {
                break;
            };
            if prev <= key {
                break;
            }
            if let Some(dst) = slice.get_mut(j) {
                *dst = prev;
            }
            j -= 1;
        }
        if let Some(dst) = slice.get_mut(j) {
            *dst = key;
        }
        i += 1;
    }
}

/// Coalesce a slice of syscall numbers into sorted, strictly increasing inclusive `[lo, hi]` runs.
fn coalesce_ranges<const R: usize>(
    syscalls: &[u32],
) -> Result<FixedBuf<(u32, u32), R>, FilterError> {
    let mut sorted: FixedBuf<u32, MAX_SYSCALLS> = FixedBuf::new(0);
    for &nr in syscalls {
        if !sorted.push(nr) {
            return Err(FilterError::TooManyInstructions(MAX_SYSCALLS));
        }
    }
    insertion_sort_u32(sorted.as_mut_slice());

    let mut ranges: FixedBuf<(u32, u32), R> = FixedBuf::new((0, 0));
    for &nr in sorted.as_slice() {
        match ranges.last_mut() {
            Some((_, hi)) if nr == *hi => return Err(FilterError::DuplicateSyscall(nr)),
            Some((_, hi)) if nr == hi.saturating_add(1) => *hi = nr,
            _ => {
                if !ranges.push((nr, nr)) {
                    return Err(FilterError::TooManyInstructions(R));
                }
            }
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
    let prctl_ranges = coalesce_ranges::<32>(APP_ALLOWED_PRCTL_OPS)?;
    let skip = b.new_label();
    let einval = b.new_label();
    b.jeq(arch.prctl_nr(), Target::Next, Target::Label(skip));
    if arch.is_64bit() {
        b.ld_abs(offset_arg_hi(0));
        b.jeq(0, Target::Next, Target::Label(einval));
    }
    b.ld_abs(offset_arg_lo(0));
    emit_range_bst(b, prctl_ranges.as_slice(), allow, einval);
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
    let denied_ranges = app_denied_cmd16_ranges_buf(flags);
    emit_range_bst(b, denied_ranges.as_slice(), enotty, allow);
    b.bind(enotty);
    b.ret_k(SECCOMP_RET_ERRNO_ENOTTY);
    b.bind(skip);
}

/// Compile a seccomp-BPF program into a fixed-capacity stack buffer (zero heap allocations).
pub(crate) fn compile_filter_into(
    arch: SeccompArch,
    profile: SeccompProfile,
    out: &mut FixedBuf<SockFilter, MAX_COMPILED_INSNS>,
) -> Result<(), FilterError> {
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
    }

    b.bind(allow);
    b.ret_k(SECCOMP_RET_ALLOW);

    b.bind(deny);
    b.ret_k(profile.deny_action().seccomp_ret());

    b.finish_into(out)
}

/// Compile a seccomp-BPF program for the given architecture and profile.
///
/// The returned program is guaranteed to pass [`validate_program`] and enforce:
/// - Rule 1: `AUDIT_ARCH` mismatch -> `SECCOMP_RET_KILL_PROCESS`
/// - Rule 2: Explicit syscall allowlist (`App`: `APP_HARD_DENY` and `x86_64` x32 ABI ->
///   `profile.deny_action()`, every other unlisted syscall -> `SECCOMP_RET_ERRNO(ENOSYS)`)
/// - Rule 3: `App`: `socket(domain, ...)` restricted to profile's allowed domains;
///   `socketpair(domain, ...)` restricted to `AF_UNIX`
/// - Rule 4: `App`: `clone(flags, ...)` rejects all `CLONE_NEW*` namespace bits;
///   `prctl(option, ...)` restricted to `APP_ALLOWED_PRCTL_OPS`; `ioctl` filtered by command/caps
#[cfg(not(all(target_os = "android", not(test))))]
pub fn compile_filter(
    arch: SeccompArch,
    profile: SeccompProfile,
) -> Result<Vec<SockFilter>, FilterError> {
    let mut buf = FixedBuf::new(SockFilter::stmt(0, 0));
    compile_filter_into(arch, profile, &mut buf)?;
    Ok(buf.as_slice().to_vec())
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
    let mut allow_nrs: FixedBuf<u32, MAX_SYSCALLS> = FixedBuf::new(0);
    for &nr in base {
        if !allow_nrs.push(nr) {
            return Err(FilterError::TooManyInstructions(MAX_SYSCALLS));
        }
    }
    if flags.allows_network_sockets() {
        for &nr in net_socks {
            if !allow_nrs.push(nr) {
                return Err(FilterError::TooManyInstructions(MAX_SYSCALLS));
            }
        }
        if !allow_nrs.push(arch.sendto_nr()) || !allow_nrs.push(arch.recvfrom_nr()) {
            return Err(FilterError::TooManyInstructions(MAX_SYSCALLS));
        }
    }

    let allow_ranges = coalesce_ranges::<MAX_RANGES>(allow_nrs.as_slice())?;
    let hard_deny_ranges = coalesce_ranges::<128>(arch.app_hard_deny_syscalls())?;
    let offline_net_ranges = if flags.allows_network_sockets() {
        FixedBuf::new((0, 0))
    } else {
        coalesce_ranges::<32>(net_socks)?
    };
    let mut conditional: FixedBuf<u32, 16> = FixedBuf::new(0);
    let _ = conditional.push(arch.ioctl_nr());
    let _ = conditional.push(arch.socket_nr());
    let _ = conditional.push(arch.socketpair_nr());
    let _ = conditional.push(arch.clone_nr());
    let _ = conditional.push(arch.prctl_nr());
    if !flags.allows_network_sockets() {
        let _ = conditional.push(arch.sendto_nr());
        let _ = conditional.push(arch.recvfrom_nr());
    }
    check_disjoint_ranges(
        allow_ranges.as_slice(),
        hard_deny_ranges.as_slice(),
        conditional.as_slice(),
    )?;
    check_disjoint_ranges(
        allow_ranges.as_slice(),
        offline_net_ranges.as_slice(),
        conditional.as_slice(),
    )?;
    check_disjoint_ranges(hard_deny_ranges.as_slice(), offline_net_ranges.as_slice(), &[])?;

    // Rule 2: Hot-path balanced range BST over effective unconditional allowlist.
    // Emit a local ALLOW return right after the allow-BST so every BST branch delta
    // stays well below classic BPF's u8::MAX (255) conditional jump limit.
    let allow_hot = b.new_label();
    let cond_check = b.new_label();
    emit_range_bst(b, allow_ranges.as_slice(), allow_hot, cond_check);
    b.bind(allow_hot);
    b.ret_k(SECCOMP_RET_ALLOW);

    // Conditional handlers run on allow-BST miss (accumulator A still holds nr).
    b.bind(cond_check);
    emit_app_ioctl_check(b, arch, flags, allow);
    let eafnosupport = b.new_label();
    let domains = flags.allowed_socket_domains_buf();
    emit_socket_check(b, arch, arch.socket_nr(), domains.as_slice(), allow, eafnosupport);
    emit_socket_check(b, arch, arch.socketpair_nr(), &[AF_UNIX], allow, eafnosupport);
    emit_clone_namespace_check(b, arch, allow, deny);
    emit_prctl_check(b, arch, allow)?;
    if !flags.allows_network_sockets() {
        let eacces = b.new_label();
        let after_offline_net = b.new_label();
        emit_null_addr_socket_check(b, arch, arch.sendto_nr(), allow, eacces);
        emit_null_addr_socket_check(b, arch, arch.recvfrom_nr(), allow, eacces);
        emit_range_bst(b, offline_net_ranges.as_slice(), eacces, after_offline_net);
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
    emit_range_bst(b, hard_deny_ranges.as_slice(), deny, enosys);

    b.bind(eafnosupport);
    b.ret_k(SECCOMP_RET_ERRNO_EAFNOSUPPORT);

    b.bind(enosys);
    b.ret_k(SECCOMP_RET_ERRNO_ENOSYS);
    Ok(())
}
