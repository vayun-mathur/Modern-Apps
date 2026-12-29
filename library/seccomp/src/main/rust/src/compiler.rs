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
    offset_arg_hi, offset_arg_lo, validate_program, FilterError, SockFilter, BPF_JEQ, BPF_JGE,
    BPF_JGT, BPF_JMP, BPF_JSET, BPF_K, OFFSET_ARCH, OFFSET_NR, SECCOMP_RET_ALLOW,
    SECCOMP_RET_ERRNO_EINVAL, SECCOMP_RET_ERRNO_ENOSYS, SECCOMP_RET_KILL_PROCESS,
};
use crate::policy::{
    PolicyFlags, SeccompArch, SeccompProfile, AF_UNIX, APP_ALLOWED_PRCTL_OPS, CLONE_NAMESPACE_MASK,
    IOCTL_BINDER_TYPE_SHIFTED, IOCTL_TYPE_MASK, PROT_EXEC,
};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct LabelId(usize);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Target {
    Next,
    Label(LabelId),
}

#[derive(Clone, Copy, Debug)]
enum Ir {
    LdAbs(u32),
    AluAndK(u32),
    Branch { op: u16, k: u32, jt: Target, jf: Target },
    Ja(LabelId),
    RetK(u32),
    Bind(LabelId),
}

struct Builder {
    ir: Vec<Ir>,
    next_label: usize,
}

impl Builder {
    fn new() -> Self {
        Self { ir: Vec::with_capacity(256), next_label: 0 }
    }

    fn new_label(&mut self) -> LabelId {
        let id = LabelId(self.next_label);
        self.next_label += 1;
        id
    }

    fn bind(&mut self, label: LabelId) {
        self.ir.push(Ir::Bind(label));
    }

    fn ld_abs(&mut self, offset: u32) {
        self.ir.push(Ir::LdAbs(offset));
    }

    fn alu_and_k(&mut self, mask: u32) {
        self.ir.push(Ir::AluAndK(mask));
    }

    fn jeq(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JEQ | BPF_K, k, jt, jf });
    }

    fn jge(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JGE | BPF_K, k, jt, jf });
    }

    fn jgt(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JGT | BPF_K, k, jt, jf });
    }

    fn jset(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JSET | BPF_K, k, jt, jf });
    }

    fn ja(&mut self, target: LabelId) {
        self.ir.push(Ir::Ja(target));
    }

    fn ret_k(&mut self, action: u32) {
        self.ir.push(Ir::RetK(action));
    }

    fn finish(self) -> Result<Vec<SockFilter>, FilterError> {
        let mut label_pcs: Vec<Option<usize>> = vec![None; self.next_label];
        let mut pc: usize = 0;
        for item in &self.ir {
            match *item {
                Ir::Bind(LabelId(id)) => {
                    if let Some(slot) = label_pcs.get_mut(id) {
                        *slot = Some(pc);
                    }
                }
                Ir::LdAbs(_) | Ir::AluAndK(_) | Ir::Branch { .. } | Ir::Ja(_) | Ir::RetK(_) => {
                    pc += 1;
                }
            }
        }

        let mut out = Vec::with_capacity(pc);
        let mut cur_pc: usize = 0;
        for item in self.ir {
            match item {
                Ir::Bind(_) => {}
                Ir::LdAbs(off) => {
                    out.push(SockFilter::ld_abs(off));
                    cur_pc += 1;
                }
                Ir::AluAndK(mask) => {
                    out.push(SockFilter::alu_and_k(mask));
                    cur_pc += 1;
                }
                Ir::RetK(action) => {
                    out.push(SockFilter::ret_k(action));
                    cur_pc += 1;
                }
                Ir::Ja(label) => {
                    let target_pc = resolve_label(&label_pcs, label)?;
                    let delta = compute_delta(cur_pc, target_pc)?;
                    let k = u32::try_from(delta)
                        .map_err(|_| FilterError::JumpOutOfRange { pc: cur_pc, delta })?;
                    out.push(SockFilter::ja(k));
                    cur_pc += 1;
                }
                Ir::Branch { op, k, jt, jf } => {
                    let jt_off = resolve_branch_offset(&label_pcs, cur_pc, jt)?;
                    let jf_off = resolve_branch_offset(&label_pcs, cur_pc, jf)?;
                    out.push(SockFilter::jump(op, k, jt_off, jf_off));
                    cur_pc += 1;
                }
            }
        }

        validate_program(&out)?;
        Ok(out)
    }
}

fn resolve_label(label_pcs: &[Option<usize>], label: LabelId) -> Result<usize, FilterError> {
    label_pcs.get(label.0).copied().flatten().ok_or(FilterError::UnboundLabel)
}

fn compute_delta(cur_pc: usize, target_pc: usize) -> Result<usize, FilterError> {
    let next_pc = cur_pc.saturating_add(1);
    target_pc
        .checked_sub(next_pc)
        .ok_or(FilterError::TargetOutOfBounds { pc: cur_pc, target: target_pc })
}

fn resolve_branch_offset(
    label_pcs: &[Option<usize>],
    cur_pc: usize,
    target: Target,
) -> Result<u8, FilterError> {
    match target {
        Target::Next => Ok(0),
        Target::Label(label) => {
            let target_pc = resolve_label(label_pcs, label)?;
            let delta = compute_delta(cur_pc, target_pc)?;
            u8::try_from(delta).map_err(|_| FilterError::JumpOutOfRange { pc: cur_pc, delta })
        }
    }
}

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
/// while hard-denying addressed datagram `sendto`/`recvfrom`.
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
/// - Rule 2: Explicit syscall allowlist (everything unlisted -> `profile.deny_action()`)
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
    soft_deny: &[(u32, u32)],
    conditional: &[u32],
) -> Result<(), FilterError> {
    for &nr in conditional {
        if range_contains(allow, nr) || range_contains(soft_deny, nr) {
            return Err(FilterError::DuplicateSyscall(nr));
        }
    }
    for &(lo, hi) in soft_deny {
        for nr in lo..=hi {
            if range_contains(allow, nr) {
                return Err(FilterError::DuplicateSyscall(nr));
            }
        }
    }
    Ok(())
}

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
    let mlock = arch.app_mlock_syscalls();
    let mut allow_nrs = Vec::with_capacity(base.len() + net_socks.len() + mlock.len() + 2);
    allow_nrs.extend_from_slice(base);
    if flags.allows_network_sockets() {
        allow_nrs.extend_from_slice(net_socks);
        allow_nrs.push(arch.sendto_nr());
        allow_nrs.push(arch.recvfrom_nr());
    }
    if flags.allows_mlock() {
        allow_nrs.extend_from_slice(mlock);
    }

    let allow_ranges = coalesce_ranges(&allow_nrs)?;
    let soft_ranges = coalesce_ranges(arch.app_soft_deny_enosys_syscalls())?;
    let mut conditional =
        vec![arch.socket_nr(), arch.socketpair_nr(), arch.clone_nr(), arch.prctl_nr()];
    if !flags.allows_network_sockets() {
        conditional.push(arch.sendto_nr());
        conditional.push(arch.recvfrom_nr());
    }
    check_disjoint_ranges(&allow_ranges, &soft_ranges, &conditional)?;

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
    let domains = flags.allowed_socket_domains();
    emit_socket_check(b, arch, arch.socket_nr(), &domains, allow, deny);
    emit_socket_check(b, arch, arch.socketpair_nr(), &[AF_UNIX], allow, deny);
    emit_clone_namespace_check(b, arch, allow, deny);
    emit_prctl_check(b, arch, allow)?;
    if !flags.allows_network_sockets() {
        emit_null_addr_socket_check(b, arch, arch.sendto_nr(), allow, deny);
        emit_null_addr_socket_check(b, arch, arch.recvfrom_nr(), allow, deny);
    }

    // Soft-deny tier: verified cold-path probes return ENOSYS without running kernel handlers.
    let soft_deny_ret = b.new_label();
    emit_range_bst(b, &soft_ranges, soft_deny_ret, deny);

    b.bind(soft_deny_ret);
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
