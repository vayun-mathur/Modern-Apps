#![forbid(unsafe_code)]
//! Linux classic BPF (`sock_filter`) instruction definitions, seccomp ABI constants,
//! and static bytecode validation.
//!
//! All types and constants match the Linux UAPI headers (`<linux/filter.h>`,
//! `<linux/seccomp.h>`, `<linux/audit.h>`). No C code or external generator is used.

use core::fmt;

// Modern-Apps targets (aarch64, armeabi-v7a, x86_64) are all little-endian, so
// seccomp_data.args[n] low 32 bits live at offset 16 + 8*n and high 32 bits at +4.
#[cfg(not(target_endian = "little"))]
compile_error!("ma_seccomp requires a little-endian target");

/// Maximum number of instructions permitted in a single classic BPF program by Linux.
pub const BPF_MAXINSNS: usize = 4096;

/// Fixed compile-time capacity for compiled `ma_seccomp` programs (well above the ~350-instruction
/// ceiling across all supported architectures and capability profiles).
pub(crate) const MAX_COMPILED_INSNS: usize = 1024;

/// Fixed-capacity, stack-allocated buffer for `Copy` items (`#![forbid(unsafe_code)]`, zero heap).
#[derive(Clone, Copy, Debug)]
pub(crate) struct FixedBuf<T: Copy, const N: usize> {
    data: [T; N],
    len: usize,
}

impl<T: Copy, const N: usize> FixedBuf<T, N> {
    pub(crate) const fn new(fill: T) -> Self {
        Self { data: [fill; N], len: 0 }
    }

    pub(crate) fn push(&mut self, value: T) -> bool {
        if let Some(slot) = self.data.get_mut(self.len) {
            *slot = value;
            self.len += 1;
            true
        } else {
            false
        }
    }

    pub(crate) fn as_slice(&self) -> &[T] {
        self.data.get(..self.len).unwrap_or(&[])
    }

    pub(crate) fn as_mut_slice(&mut self) -> &mut [T] {
        self.data.get_mut(..self.len).unwrap_or(&mut [])
    }

    pub(crate) fn last_mut(&mut self) -> Option<&mut T> {
        let idx = self.len.checked_sub(1)?;
        self.data.get_mut(idx)
    }

    #[cfg(all(target_os = "android", not(test)))]
    pub(crate) const fn len(&self) -> usize {
        self.len
    }
}

/// Size in bytes of `struct seccomp_data` passed to seccomp-BPF filters.
pub const SECCOMP_DATA_SIZE: u32 = 64;

/// Byte offset of `seccomp_data.nr` (`int`).
pub const OFFSET_NR: u32 = 0;

/// Byte offset of `seccomp_data.arch` (`__u32`).
pub const OFFSET_ARCH: u32 = 4;

/// Byte offset of the low 32 bits of `seccomp_data.args[idx]` on little-endian targets.
#[must_use]
pub const fn offset_arg_lo(idx: u32) -> u32 {
    16 + idx * 8
}

/// Byte offset of the high 32 bits of `seccomp_data.args[idx]` on little-endian targets.
#[must_use]
pub const fn offset_arg_hi(idx: u32) -> u32 {
    16 + idx * 8 + 4
}

// ---- Linux cBPF instruction classes & opcodes (<linux/bpf_common.h>) ----

/// Load into accumulator `A`.
pub const BPF_LD: u16 = 0x00;
/// ALU operation on accumulator `A`.
pub const BPF_ALU: u16 = 0x04;
/// Jump instruction class.
pub const BPF_JMP: u16 = 0x05;
/// Return instruction class.
pub const BPF_RET: u16 = 0x06;

/// 32-bit word load size modifier.
pub const BPF_W: u16 = 0x00;
/// Absolute packet/data offset load mode.
pub const BPF_ABS: u16 = 0x20;

/// Immediate operand `k` source modifier.
pub const BPF_K: u16 = 0x00;

/// ALU bitwise AND (`A &= k`).
pub const BPF_AND: u16 = 0x50;

/// Unconditional relative jump (`pc += k`).
pub const BPF_JA: u16 = 0x00;
/// Jump if `A == k`.
pub const BPF_JEQ: u16 = 0x10;
/// Jump if `A > k` (unsigned).
pub const BPF_JGT: u16 = 0x20;
/// Jump if `A >= k` (unsigned).
pub const BPF_JGE: u16 = 0x30;
/// Jump if `(A & k) != 0`.
pub const BPF_JSET: u16 = 0x40;

// ---- Linux `AUDIT_ARCH_*` constants (<linux/audit.h>, <linux/elf-em.h>) ----

/// `AUDIT_ARCH_AARCH64` (`EM_AARCH64 | __AUDIT_ARCH_64BIT | __AUDIT_ARCH_LE`).
pub const AUDIT_ARCH_AARCH64: u32 = 0xC000_00B7;

/// `AUDIT_ARCH_ARM` (`EM_ARM | __AUDIT_ARCH_LE`).
pub const AUDIT_ARCH_ARM: u32 = 0x4000_0028;

/// `AUDIT_ARCH_X86_64` (`EM_X86_64 | __AUDIT_ARCH_64BIT | __AUDIT_ARCH_LE`).
pub const AUDIT_ARCH_X86_64: u32 = 0xC000_003E;

// ---- Linux `SECCOMP_RET_*` return actions (<linux/seccomp.h>) ----

/// Immediately terminate the entire process with `SIGSYS` (unblockable/uncatchable).
pub const SECCOMP_RET_KILL_PROCESS: u32 = 0x8000_0000;

/// Deliver a synchronous `SIGSYS` with `si_syscall` populated (kills if unhandled).
pub const SECCOMP_RET_TRAP: u32 = 0x0003_0000;

/// Fail the syscall with an `errno` encoded in the low 16 bits.
pub const SECCOMP_RET_ERRNO_BASE: u32 = 0x0005_0000;

/// Linux `EACCES` ("Permission denied") errno constant (`<asm-generic/errno-base.h>`),
/// identical across `aarch64`, `arm`, and `x86_64`.
pub const ERRNO_EACCES: u32 = 13;

/// Fail the syscall with `EACCES` (`SECCOMP_RET_ERRNO_BASE | ERRNO_EACCES`) without
/// executing the kernel syscall handler or raising `SIGSYS`. Used for offline `App`
/// network-socket restrictions (`APP_NET_SOCKETS` and addressed `sendto`/`recvfrom`).
pub const SECCOMP_RET_ERRNO_EACCES: u32 = SECCOMP_RET_ERRNO_BASE | ERRNO_EACCES;

/// Linux `EINVAL` ("Invalid argument") errno constant (`<asm-generic/errno-base.h>`),
/// identical across `aarch64`, `arm`, and `x86_64`.
pub const ERRNO_EINVAL: u32 = 22;

/// Fail the syscall with `EINVAL` (`SECCOMP_RET_ERRNO_BASE | ERRNO_EINVAL`) without
/// executing the kernel syscall handler or raising `SIGSYS`. Used for unlisted
/// `prctl(2)` options so benign feature probes degrade cleanly.
pub const SECCOMP_RET_ERRNO_EINVAL: u32 = SECCOMP_RET_ERRNO_BASE | ERRNO_EINVAL;

/// Linux `ENOTTY` ("Inappropriate ioctl for device") errno constant
/// (`<asm-generic/errno-base.h>`), identical across `aarch64`, `arm`, and `x86_64`.
pub const ERRNO_ENOTTY: u32 = 25;

/// Fail the syscall with `ENOTTY` (`SECCOMP_RET_ERRNO_BASE | ERRNO_ENOTTY`) without
/// executing the kernel syscall handler or raising `SIGSYS`. Used for denied `App`
/// `ioctl(2)` commands so vendor libraries probing unsupported filesystem or device
/// ioctls take their built-in fallback cleanly.
pub const SECCOMP_RET_ERRNO_ENOTTY: u32 = SECCOMP_RET_ERRNO_BASE | ERRNO_ENOTTY;

/// Linux `ENOSYS` ("Function not implemented") errno constant (`<asm-generic/errno.h>`),
/// identical across `aarch64`, `arm`, and `x86_64`.
pub const ERRNO_ENOSYS: u32 = 38;

/// Fail the syscall with `ENOSYS` (`SECCOMP_RET_ERRNO_BASE | ERRNO_ENOSYS`) without
/// executing the kernel syscall handler or raising `SIGSYS`.
pub const SECCOMP_RET_ERRNO_ENOSYS: u32 = SECCOMP_RET_ERRNO_BASE | ERRNO_ENOSYS;

/// Linux `EAFNOSUPPORT` ("Address family not supported by protocol") errno constant
/// (`<asm-generic/errno.h>`), identical across `aarch64`, `arm`, and `x86_64`.
pub const ERRNO_EAFNOSUPPORT: u32 = 97;

/// Fail the syscall with `EAFNOSUPPORT` (`SECCOMP_RET_ERRNO_BASE | ERRNO_EAFNOSUPPORT`)
/// without executing the kernel syscall handler or raising `SIGSYS`. Used for disallowed
/// `socket(2)` / `socketpair(2)` address families in the `App` profile.
pub const SECCOMP_RET_ERRNO_EAFNOSUPPORT: u32 = SECCOMP_RET_ERRNO_BASE | ERRNO_EAFNOSUPPORT;

/// Allow the syscall to execute normally.
pub const SECCOMP_RET_ALLOW: u32 = 0x7FFF_0000;

/// Linux kernel `struct sock_filter` (8 bytes, exact C ABI).
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SockFilter {
    /// Classic BPF opcode.
    pub code: u16,
    /// Relative jump offset when the condition is true (`0` = next instruction).
    pub jt: u8,
    /// Relative jump offset when the condition is false (`0` = next instruction).
    pub jf: u8,
    /// Generic 32-bit immediate operand (`k`).
    pub k: u32,
}

impl SockFilter {
    /// Construct a non-branching BPF statement (`BPF_STMT`).
    #[must_use]
    pub const fn stmt(code: u16, k: u32) -> Self {
        Self { code, jt: 0, jf: 0, k }
    }

    /// Construct a conditional BPF jump (`BPF_JUMP`).
    #[must_use]
    pub const fn jump(code: u16, k: u32, jt: u8, jf: u8) -> Self {
        Self { code, jt, jf, k }
    }

    /// Load a 32-bit word from `seccomp_data` at byte offset `offset`.
    #[must_use]
    pub const fn ld_abs(offset: u32) -> Self {
        Self::stmt(BPF_LD | BPF_W | BPF_ABS, offset)
    }

    /// Bitwise AND accumulator `A` with immediate `mask`.
    #[must_use]
    pub const fn alu_and_k(mask: u32) -> Self {
        Self::stmt(BPF_ALU | BPF_AND | BPF_K, mask)
    }

    /// Return an immediate seccomp action (`SECCOMP_RET_*`).
    #[must_use]
    pub const fn ret_k(action: u32) -> Self {
        Self::stmt(BPF_RET | BPF_K, action)
    }

    /// Unconditional forward jump by `offset` instructions.
    #[must_use]
    pub const fn ja(offset: u32) -> Self {
        Self::stmt(BPF_JMP | BPF_JA, offset)
    }
}

/// Errors encountered while compiling or validating a seccomp-BPF program.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FilterError {
    /// Program contains zero instructions.
    EmptyProgram,
    /// Program exceeds Linux's `BPF_MAXINSNS` (4096) instruction cap.
    TooManyInstructions(usize),
    /// A conditional jump offset exceeded `u8::MAX` (255).
    JumpOutOfRange {
        /// Instruction index of the branch.
        pc: usize,
        /// Requested relative offset.
        delta: usize,
    },
    /// A jump target landed at or past the end of the program.
    TargetOutOfBounds {
        /// Instruction index of the branch.
        pc: usize,
        /// Computed target instruction index.
        target: usize,
    },
    /// A `BPF_LD | BPF_W | BPF_ABS` offset was misaligned or outside `seccomp_data`.
    InvalidLoadOffset {
        /// Instruction index of the load.
        pc: usize,
        /// Invalid byte offset.
        offset: u32,
    },
    /// An instruction opcode is outside the subset emitted and allowed by this crate.
    UnsupportedOpcode {
        /// Instruction index.
        pc: usize,
        /// Raw opcode value.
        code: u16,
    },
    /// Final instruction is not a `BPF_RET | BPF_K` terminator.
    MissingTerminalReturn,
    /// A symbolic label referenced by an instruction was never bound.
    UnboundLabel,
    /// Duplicate syscall number detected in an allowlist table.
    DuplicateSyscall(u32),
}

impl fmt::Display for FilterError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match *self {
            Self::EmptyProgram => f.write_str("seccomp BPF program is empty"),
            Self::TooManyInstructions(n) => {
                write!(f, "seccomp BPF program has {n} instructions (max {BPF_MAXINSNS})")
            }
            Self::JumpOutOfRange { pc, delta } => {
                write!(f, "BPF jump at pc={pc} has offset {delta} > 255")
            }
            Self::TargetOutOfBounds { pc, target } => {
                write!(f, "BPF jump at pc={pc} targets out-of-bounds pc={target}")
            }
            Self::InvalidLoadOffset { pc, offset } => {
                write!(f, "BPF load at pc={pc} uses invalid seccomp_data offset {offset}")
            }
            Self::UnsupportedOpcode { pc, code } => {
                write!(f, "BPF instruction at pc={pc} has unsupported opcode 0x{code:04x}")
            }
            Self::MissingTerminalReturn => {
                f.write_str("seccomp BPF program does not end with BPF_RET")
            }
            Self::UnboundLabel => f.write_str("seccomp BPF IR referenced an unbound label"),
            Self::DuplicateSyscall(nr) => {
                write!(f, "duplicate syscall number {nr} in allowlist")
            }
        }
    }
}

/// Statically validate a compiled seccomp-BPF program before handing it to the kernel.
///
/// Mirrors the kernel's `seccomp_check_filter` invariants:
/// - non-empty and `<= BPF_MAXINSNS`
/// - every opcode is within our pure cBPF subset
/// - every `LD_ABS` offset is 4-byte aligned and `< SECCOMP_DATA_SIZE`
/// - every jump target stays strictly forward and inside `0..program.len()`
/// - final instruction is `BPF_RET | BPF_K`
pub fn validate_program(program: &[SockFilter]) -> Result<(), FilterError> {
    let len = program.len();
    if len == 0 {
        return Err(FilterError::EmptyProgram);
    }
    if len > BPF_MAXINSNS {
        return Err(FilterError::TooManyInstructions(len));
    }

    let Some(last) = program.last() else {
        return Err(FilterError::EmptyProgram);
    };
    if last.code != (BPF_RET | BPF_K) {
        return Err(FilterError::MissingTerminalReturn);
    }

    for (pc, insn) in program.iter().enumerate() {
        match insn.code {
            c if c == (BPF_LD | BPF_W | BPF_ABS) => {
                if insn.k >= SECCOMP_DATA_SIZE || (insn.k % 4) != 0 {
                    return Err(FilterError::InvalidLoadOffset { pc, offset: insn.k });
                }
            }
            c if c == (BPF_ALU | BPF_AND | BPF_K) || c == (BPF_RET | BPF_K) => {}
            c if c == (BPF_JMP | BPF_JA) => {
                let target = pc.saturating_add(1).saturating_add(insn.k as usize);
                if target >= len {
                    return Err(FilterError::TargetOutOfBounds { pc, target });
                }
            }
            c if c == (BPF_JMP | BPF_JEQ | BPF_K)
                || c == (BPF_JMP | BPF_JGT | BPF_K)
                || c == (BPF_JMP | BPF_JGE | BPF_K)
                || c == (BPF_JMP | BPF_JSET | BPF_K) =>
            {
                let t_target = pc.saturating_add(1).saturating_add(usize::from(insn.jt));
                let f_target = pc.saturating_add(1).saturating_add(usize::from(insn.jf));
                if t_target >= len {
                    return Err(FilterError::TargetOutOfBounds { pc, target: t_target });
                }
                if f_target >= len {
                    return Err(FilterError::TargetOutOfBounds { pc, target: f_target });
                }
            }
            code => return Err(FilterError::UnsupportedOpcode { pc, code }),
        }
    }

    Ok(())
}
