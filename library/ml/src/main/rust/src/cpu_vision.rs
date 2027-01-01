//! Pure-Rust CPU executor for fixed-shape CNN vision [`Plan`]s.
//!
//! Used as a crash-free fallback on GPUs whose Vulkan shader compiler aborts inside
//! `vkCreateComputePipelines` (e.g. Mali-G71 Bifrost `v1.r26p0` `SelectionDAGISel::CannotYetSelect`,
//! `#1047`), when Vulkan compute is unavailable, or when `MODELRUNNER_CPU_VISION=1` /
//! `debug.modelrunner.cpu_vision=1` is set.
//!
//! Covers every op emitted by `selfie`, `modnet`, `u2netp`, `scrfd`, `mobilefacenet`, and
//! `palm_detector` (`Conv`, `ConvPoint`, `ConvTranspose`, `MaxPool`, `AvgPool`, `GlobalAvgPool`,
//! `Resize`, `ResizeNearest`, `Add`, `MulBroadcast`, `Activate`, `InstanceNorm`, `Op::Copy`).
//! Weights are decoded from fp16 once at construction and the activation arena is reused across
//! frames with zero per-frame allocations; large convolutions parallelise across output channels
//! with `std::thread::scope`.

use crate::nets::{Binding, Kind, Op, Plan, Push};
use crate::preprocess::{self, Letterbox, Normalise};
use crate::weights::Weights;

/// Maximum worker threads for large CPU convolutions (matches typical big-core clusters).
const MAX_THREADS: usize = 4;
/// Minimum multiply-accumulates before spawning worker threads for a convolution.
const PARALLEL_MAC_FLOOR: usize = 131_072;

/// A compiled vision [`Plan`] ready to execute on the CPU without touching Vulkan.
pub struct CpuVisionNet {
    plan: Plan,
    normalise: Normalise,
    weights: Vec<f32>,
    arena: Vec<f32>,
    input_scratch: Vec<u16>,
}

impl CpuVisionNet {
    /// Validate that every op in `plan` is supported, decode `weights` from fp16 once, and
    /// allocate the reusable activation arena.
    pub fn new(plan: Plan, weights: &Weights, normalise: Normalise) -> Result<Self, String> {
        Self::from_data(plan, weights.data(), normalise)
    }

    /// Construct from raw fp16 `.maml` data bytes directly.
    pub fn from_data(plan: Plan, data: &[u8], normalise: Normalise) -> Result<Self, String> {
        for op in &plan.ops {
            if let Op::Dispatch { kind, .. } = op {
                if !supports_kind(*kind) {
                    return Err(format!("cpu vision executor does not support {kind:?}"));
                }
            }
        }
        if data.len() % 2 != 0 {
            return Err(format!("{} weight bytes is not a whole number of fp16", data.len()));
        }
        let decoded: Vec<f32> = data
            .chunks_exact(2)
            .map(|b| preprocess::f16_to_f32(u16::from_le_bytes([b[0], b[1]])))
            .collect();
        let input_elems: usize = plan.inputs.iter().map(|b| b.shape.len() as usize).sum();
        Ok(Self {
            arena: vec![0.0f32; plan.arena_elems as usize],
            weights: decoded,
            input_scratch: vec![0u16; input_elems],
            plan,
            normalise,
        })
    }

    /// Resize/normalise `pixels` (`ARGB_8888`), run the plan, and return the single output map.
    pub fn infer(&mut self, pixels: &[i32], width: u32, height: u32) -> Result<Vec<f32>, String> {
        let input = self.plan.input()?;
        let output = self.plan.output()?;
        preprocess::to_planar_f16(
            pixels,
            width,
            height,
            input.shape,
            &self.normalise,
            &mut self.input_scratch,
        )?;
        self.load_staged_input(input)?;
        self.execute()?;
        self.read_binding(output)
    }

    /// Letterbox `pixels` into the plan's input shape, run, and return every output map.
    pub fn infer_letterboxed(
        &mut self,
        pixels: &[i32],
        width: u32,
        height: u32,
        fit: &Letterbox,
    ) -> Result<Vec<Vec<f32>>, String> {
        let input = self.plan.input()?;
        if fit.shape() != input.shape {
            return Err(format!(
                "a letterbox of {:?} for a net built at {:?}",
                fit.shape(),
                input.shape
            ));
        }
        preprocess::to_letterboxed_f16(
            pixels,
            width,
            height,
            fit,
            &self.normalise,
            &mut self.input_scratch,
        )?;
        self.load_staged_input(input)?;
        self.execute()?;
        self.plan.outputs.iter().copied().map(|b| self.read_binding(b)).collect()
    }

    /// Run the plan over a single pre-normalised `[C, H, W]` input slice (used by parity tests).
    pub fn infer_raw(&mut self, values: &[f32]) -> Result<Vec<f32>, String> {
        let input = self.plan.input()?;
        let output = self.plan.output()?;
        let len = input.shape.len() as usize;
        if values.len() != len {
            return Err(format!("{} input values for {:?} ({len})", values.len(), input.shape));
        }
        let dst = slice_mut(&mut self.arena, input.at, len)?;
        for (d, &v) in dst.iter_mut().zip(values) {
            *d = preprocess::f16_to_f32(preprocess::f32_to_f16(v));
        }
        self.execute()?;
        self.read_binding(output)
    }

    pub fn output_size(&self) -> Result<(u32, u32), String> {
        let output = self.plan.output()?;
        Ok((output.shape.w, output.shape.h))
    }

    pub fn output_shapes(&self) -> &[Binding] {
        &self.plan.outputs
    }

    fn load_staged_input(&mut self, input: Binding) -> Result<(), String> {
        let len = input.shape.len() as usize;
        let dst = slice_mut(&mut self.arena, input.at, len)?;
        for (d, &h) in dst.iter_mut().zip(&self.input_scratch[..len]) {
            *d = preprocess::f16_to_f32(h);
        }
        Ok(())
    }

    fn read_binding(&self, binding: Binding) -> Result<Vec<f32>, String> {
        Ok(slice(&self.arena, binding.at, binding.shape.len() as usize)?.to_vec())
    }

    fn execute(&mut self) -> Result<(), String> {
        for (step, op) in self.plan.ops.iter().enumerate() {
            let result = match *op {
                Op::Copy { src, dst, elems } => copy_arena(&mut self.arena, src, dst, elems),
                Op::Dispatch { kind, push, .. } => {
                    dispatch(&mut self.arena, &self.weights, kind, &push)
                }
            };
            result.map_err(|e| format!("cpu step {step}: {e}"))?;
        }
        Ok(())
    }
}

fn supports_kind(kind: Kind) -> bool {
    matches!(
        kind,
        Kind::Conv
            | Kind::ConvPoint
            | Kind::ConvTranspose
            | Kind::MaxPool
            | Kind::AvgPool
            | Kind::GlobalAvgPool
            | Kind::Resize
            | Kind::ResizeNearest
            | Kind::Add
            | Kind::MulBroadcast
            | Kind::Activate
            | Kind::InstanceNorm
    )
}

fn slice(buf: &[f32], offset: u32, len: usize) -> Result<&[f32], String> {
    let start = offset as usize;
    let end = start.checked_add(len).ok_or("buffer offset overflow")?;
    buf.get(start..end).ok_or_else(|| format!("slice {start}..{end} past {}", buf.len()))
}

fn slice_mut(buf: &mut [f32], offset: u32, len: usize) -> Result<&mut [f32], String> {
    let start = offset as usize;
    let end = start.checked_add(len).ok_or("buffer offset overflow")?;
    let total = buf.len();
    buf.get_mut(start..end).ok_or_else(|| format!("slice {start}..{end} past {total}"))
}

fn copy_arena(arena: &mut [f32], src: u32, dst: u32, elems: u32) -> Result<(), String> {
    let len = elems as usize;
    let s = src as usize;
    let d = dst as usize;
    if s.checked_add(len).is_none_or(|e| e > arena.len())
        || d.checked_add(len).is_none_or(|e| e > arena.len())
    {
        return Err(format!("copy {s}+{len} -> {d} past {}", arena.len()));
    }
    arena.copy_within(s..s + len, d);
    Ok(())
}

fn dispatch(arena: &mut [f32], weights: &[f32], kind: Kind, p: &Push) -> Result<(), String> {
    match kind {
        Kind::ConvPoint => conv_point(arena, weights, p),
        Kind::Conv => conv(arena, weights, p),
        Kind::ConvTranspose => conv_transpose(arena, weights, p),
        Kind::MaxPool => max_pool(arena, p),
        Kind::AvgPool => avg_pool(arena, p),
        Kind::GlobalAvgPool => global_avg_pool(arena, p),
        Kind::Resize => resize(arena, p),
        Kind::ResizeNearest => resize_nearest(arena, p),
        Kind::Add => add(arena, p),
        Kind::MulBroadcast => mul_broadcast(arena, p),
        Kind::Activate => activate_op(arena, weights, p),
        Kind::InstanceNorm => instance_norm(arena, p),
        other => Err(format!("unsupported cpu vision op {other:?}")),
    }
}

include!("cpu_vision_ops.rs");

#[cfg(test)]
#[path = "cpu_vision_tests.rs"]
mod tests;
