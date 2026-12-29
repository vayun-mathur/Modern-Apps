#![forbid(unsafe_code)]
//! Exact Linux classic BPF virtual machine simulator for exhaustive filter verification.
//!
//! Evaluates `SockFilter` programs against synthetic `SeccompData` packets using the
//! exact semantics of Linux's `sk_run_filter` / `__bpf_prog_run` for `BPF_LD`, `BPF_ALU`,
//! `BPF_JMP`, and `BPF_RET`.

use crate::bpf::{
    SockFilter, BPF_ABS, BPF_ALU, BPF_AND, BPF_JA, BPF_JEQ, BPF_JGE, BPF_JGT, BPF_JMP, BPF_JSET,
    BPF_K, BPF_LD, BPF_RET, BPF_W,
};

/// Rust mirror of Linux's `struct seccomp_data` passed to every seccomp-BPF filter.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SeccompData {
    /// System call number (`nr`).
    pub nr: u32,
    /// `AUDIT_ARCH_*` value identifying the calling ABI.
    pub arch: u32,
    /// CPU instruction pointer at syscall entry.
    pub instruction_pointer: u64,
    /// Up to 6 syscall register arguments.
    pub args: [u64; 6],
}

impl SeccompData {
    /// Construct a `SeccompData` with zeroed arguments and instruction pointer.
    #[must_use]
    pub const fn new(arch: u32, nr: u32) -> Self {
        Self { nr, arch, instruction_pointer: 0, args: [0; 6] }
    }

    /// Construct a `SeccompData` with explicit syscall arguments.
    #[must_use]
    pub const fn with_args(arch: u32, nr: u32, args: [u64; 6]) -> Self {
        Self { nr, arch, instruction_pointer: 0, args }
    }

    /// Read a little-endian 32-bit word from the exact `struct seccomp_data` layout.
    fn load_u32(self, offset: u32) -> Result<u32, VmError> {
        let low32 = |v: u64| u32::try_from(v & 0xFFFF_FFFF).unwrap_or(0);
        let high32 = |v: u64| u32::try_from(v >> 32).unwrap_or(0);
        match offset {
            0 => Ok(self.nr),
            4 => Ok(self.arch),
            8 => Ok(low32(self.instruction_pointer)),
            12 => Ok(high32(self.instruction_pointer)),
            16 => Ok(low32(self.args[0])),
            20 => Ok(high32(self.args[0])),
            24 => Ok(low32(self.args[1])),
            28 => Ok(high32(self.args[1])),
            32 => Ok(low32(self.args[2])),
            36 => Ok(high32(self.args[2])),
            40 => Ok(low32(self.args[3])),
            44 => Ok(high32(self.args[3])),
            48 => Ok(low32(self.args[4])),
            52 => Ok(high32(self.args[4])),
            56 => Ok(low32(self.args[5])),
            60 => Ok(high32(self.args[5])),
            _ => Err(VmError::OutOfBoundsLoad(offset)),
        }
    }
}

/// Errors encountered while simulating a classic BPF program.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum VmError {
    /// Program counter stepped past the end without executing `BPF_RET`.
    FellOffEnd,
    /// Load offset was outside `struct seccomp_data` or misaligned.
    OutOfBoundsLoad(u32),
    /// Instruction opcode is unsupported by this simulator.
    UnsupportedOpcode(u16),
}

/// Execute `program` on `data`, returning `(seccomp_ret_action, steps_executed)`.
pub fn run(program: &[SockFilter], data: SeccompData) -> Result<(u32, usize), VmError> {
    let mut pc: usize = 0;
    let mut acc: u32 = 0;
    let mut steps: usize = 0;

    while let Some(&insn) = program.get(pc) {
        steps += 1;
        match insn.code {
            c if c == (BPF_LD | BPF_W | BPF_ABS) => {
                acc = data.load_u32(insn.k)?;
                pc += 1;
            }
            c if c == (BPF_ALU | BPF_AND | BPF_K) => {
                acc &= insn.k;
                pc += 1;
            }
            c if c == (BPF_JMP | BPF_JA) => {
                pc = pc.saturating_add(1).saturating_add(insn.k as usize);
            }
            c if c == (BPF_JMP | BPF_JEQ | BPF_K) => {
                let off = if acc == insn.k { insn.jt } else { insn.jf };
                pc = pc.saturating_add(1).saturating_add(usize::from(off));
            }
            c if c == (BPF_JMP | BPF_JGT | BPF_K) => {
                let off = if acc > insn.k { insn.jt } else { insn.jf };
                pc = pc.saturating_add(1).saturating_add(usize::from(off));
            }
            c if c == (BPF_JMP | BPF_JGE | BPF_K) => {
                let off = if acc >= insn.k { insn.jt } else { insn.jf };
                pc = pc.saturating_add(1).saturating_add(usize::from(off));
            }
            c if c == (BPF_JMP | BPF_JSET | BPF_K) => {
                let off = if (acc & insn.k) != 0 { insn.jt } else { insn.jf };
                pc = pc.saturating_add(1).saturating_add(usize::from(off));
            }
            c if c == (BPF_RET | BPF_K) => {
                return Ok((insn.k, steps));
            }
            other => return Err(VmError::UnsupportedOpcode(other)),
        }
    }

    Err(VmError::FellOffEnd)
}
