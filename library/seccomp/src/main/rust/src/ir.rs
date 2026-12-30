#![forbid(unsafe_code)]
//! Symbolic classic BPF intermediate representation (`Ir`) and forward-jump assembler.
//!
//! Resolves symbolic [`LabelId`] targets to exact `u8`/`u32` classic BPF relative
//! offsets and runs [`crate::bpf::validate_program`] before returning bytecode.

use crate::bpf::{
    validate_program, FilterError, SockFilter, BPF_JEQ, BPF_JGE, BPF_JGT, BPF_JMP, BPF_JSET, BPF_K,
};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct LabelId(usize);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Target {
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

pub(crate) struct Builder {
    ir: Vec<Ir>,
    next_label: usize,
}

impl Builder {
    pub(crate) fn new() -> Self {
        Self { ir: Vec::with_capacity(256), next_label: 0 }
    }

    pub(crate) fn new_label(&mut self) -> LabelId {
        let id = LabelId(self.next_label);
        self.next_label += 1;
        id
    }

    pub(crate) fn bind(&mut self, label: LabelId) {
        self.ir.push(Ir::Bind(label));
    }

    pub(crate) fn ld_abs(&mut self, offset: u32) {
        self.ir.push(Ir::LdAbs(offset));
    }

    pub(crate) fn alu_and_k(&mut self, mask: u32) {
        self.ir.push(Ir::AluAndK(mask));
    }

    pub(crate) fn jeq(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JEQ | BPF_K, k, jt, jf });
    }

    pub(crate) fn jge(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JGE | BPF_K, k, jt, jf });
    }

    pub(crate) fn jgt(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JGT | BPF_K, k, jt, jf });
    }

    pub(crate) fn jset(&mut self, k: u32, jt: Target, jf: Target) {
        self.ir.push(Ir::Branch { op: BPF_JMP | BPF_JSET | BPF_K, k, jt, jf });
    }

    pub(crate) fn ja(&mut self, target: LabelId) {
        self.ir.push(Ir::Ja(target));
    }

    pub(crate) fn ret_k(&mut self, action: u32) {
        self.ir.push(Ir::RetK(action));
    }

    pub(crate) fn finish(self) -> Result<Vec<SockFilter>, FilterError> {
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
