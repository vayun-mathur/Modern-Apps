#![forbid(unsafe_code)]
//! Symbolic classic BPF intermediate representation (`Ir`) and forward-jump assembler.
//!
//! Resolves symbolic [`LabelId`] targets to exact `u8`/`u32` classic BPF relative
//! offsets and runs [`crate::bpf::validate_program`] before returning bytecode.
//! Uses fixed-capacity stack storage only (zero heap allocations).

use crate::bpf::{
    validate_program, FilterError, FixedBuf, SockFilter, BPF_JEQ, BPF_JGE, BPF_JGT, BPF_JMP,
    BPF_JSET, BPF_K, MAX_COMPILED_INSNS,
};

const MAX_IR_ITEMS: usize = 1024;
const MAX_LABELS: usize = 512;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct LabelId(u16);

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
    ir: FixedBuf<Ir, MAX_IR_ITEMS>,
    next_label: usize,
    overflowed: bool,
}

impl Builder {
    pub(crate) const fn new() -> Self {
        Self { ir: FixedBuf::new(Ir::RetK(0)), next_label: 0, overflowed: false }
    }

    fn push_ir(&mut self, item: Ir) {
        if !self.ir.push(item) {
            self.overflowed = true;
        }
    }

    pub(crate) fn new_label(&mut self) -> LabelId {
        let id = self.next_label;
        self.next_label = self.next_label.saturating_add(1);
        if id >= MAX_LABELS {
            self.overflowed = true;
            return LabelId(u16::MAX);
        }
        LabelId(u16::try_from(id).unwrap_or(u16::MAX))
    }

    pub(crate) fn bind(&mut self, label: LabelId) {
        self.push_ir(Ir::Bind(label));
    }

    pub(crate) fn ld_abs(&mut self, offset: u32) {
        self.push_ir(Ir::LdAbs(offset));
    }

    pub(crate) fn alu_and_k(&mut self, mask: u32) {
        self.push_ir(Ir::AluAndK(mask));
    }

    pub(crate) fn jeq(&mut self, k: u32, jt: Target, jf: Target) {
        self.push_ir(Ir::Branch { op: BPF_JMP | BPF_JEQ | BPF_K, k, jt, jf });
    }

    pub(crate) fn jge(&mut self, k: u32, jt: Target, jf: Target) {
        self.push_ir(Ir::Branch { op: BPF_JMP | BPF_JGE | BPF_K, k, jt, jf });
    }

    pub(crate) fn jgt(&mut self, k: u32, jt: Target, jf: Target) {
        self.push_ir(Ir::Branch { op: BPF_JMP | BPF_JGT | BPF_K, k, jt, jf });
    }

    pub(crate) fn jset(&mut self, k: u32, jt: Target, jf: Target) {
        self.push_ir(Ir::Branch { op: BPF_JMP | BPF_JSET | BPF_K, k, jt, jf });
    }

    pub(crate) fn ja(&mut self, target: LabelId) {
        self.push_ir(Ir::Ja(target));
    }

    pub(crate) fn ret_k(&mut self, action: u32) {
        self.push_ir(Ir::RetK(action));
    }

    pub(crate) fn finish_into(
        self,
        out: &mut FixedBuf<SockFilter, MAX_COMPILED_INSNS>,
    ) -> Result<(), FilterError> {
        if self.overflowed {
            return Err(FilterError::TooManyInstructions(MAX_IR_ITEMS));
        }

        let mut label_pcs: [Option<usize>; MAX_LABELS] = [None; MAX_LABELS];
        let mut pc: usize = 0;
        for item in self.ir.as_slice() {
            match *item {
                Ir::Bind(LabelId(id)) => {
                    if let Some(slot) = label_pcs.get_mut(usize::from(id)) {
                        *slot = Some(pc);
                    }
                }
                Ir::LdAbs(_) | Ir::AluAndK(_) | Ir::Branch { .. } | Ir::Ja(_) | Ir::RetK(_) => {
                    pc += 1;
                }
            }
        }
        if pc > MAX_COMPILED_INSNS {
            return Err(FilterError::TooManyInstructions(pc));
        }

        let mut cur_pc: usize = 0;
        for &item in self.ir.as_slice() {
            match item {
                Ir::Bind(_) => {}
                Ir::LdAbs(off) => {
                    if !out.push(SockFilter::ld_abs(off)) {
                        return Err(FilterError::TooManyInstructions(MAX_COMPILED_INSNS));
                    }
                    cur_pc += 1;
                }
                Ir::AluAndK(mask) => {
                    if !out.push(SockFilter::alu_and_k(mask)) {
                        return Err(FilterError::TooManyInstructions(MAX_COMPILED_INSNS));
                    }
                    cur_pc += 1;
                }
                Ir::RetK(action) => {
                    if !out.push(SockFilter::ret_k(action)) {
                        return Err(FilterError::TooManyInstructions(MAX_COMPILED_INSNS));
                    }
                    cur_pc += 1;
                }
                Ir::Ja(label) => {
                    let target_pc = resolve_label(&label_pcs, label)?;
                    let delta = compute_delta(cur_pc, target_pc)?;
                    let k = u32::try_from(delta)
                        .map_err(|_| FilterError::JumpOutOfRange { pc: cur_pc, delta })?;
                    if !out.push(SockFilter::ja(k)) {
                        return Err(FilterError::TooManyInstructions(MAX_COMPILED_INSNS));
                    }
                    cur_pc += 1;
                }
                Ir::Branch { op, k, jt, jf } => {
                    let jt_off = resolve_branch_offset(&label_pcs, cur_pc, jt)?;
                    let jf_off = resolve_branch_offset(&label_pcs, cur_pc, jf)?;
                    if !out.push(SockFilter::jump(op, k, jt_off, jf_off)) {
                        return Err(FilterError::TooManyInstructions(MAX_COMPILED_INSNS));
                    }
                    cur_pc += 1;
                }
            }
        }

        validate_program(out.as_slice())
    }
}

fn resolve_label(label_pcs: &[Option<usize>], label: LabelId) -> Result<usize, FilterError> {
    label_pcs.get(usize::from(label.0)).copied().flatten().ok_or(FilterError::UnboundLabel)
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
