//! The compute pipelines, and the one descriptor set they all share.
//!
//! # One layout, one descriptor set, written once
//!
//! Every shader declares the same two bindings — the activation arena at 0, the weights
//! at 1 — and the same [`Push`] block. So there is one descriptor set layout, one
//! pipeline layout, one descriptor set, and after setup nothing is ever rebound: a layer
//! is `vkCmdBindPipeline` plus `vkCmdPushConstants` plus `vkCmdDispatch`.
//!
//! That is only possible because a tensor is an *element offset* into the arena rather
//! than its own buffer. Binding per-tensor would mean a descriptor set per layer, 350 of
//! them for U^2-Netp, a pool to allocate them from, and `minStorageBufferOffsetAlignment`
//! to respect — all to express something a `u32` already says.
//!
//! # Lazy per-pipeline compilation
//!
//! Pipelines are compiled on first dispatch for each [`Kind`] rather than eagerly at device
//! start-up. Loading Gemma 4 only compiles the shaders Gemma 4 actually records instead of
//! compiling all 57 pipelines (Zipformer, Whisper, Supertonic, OCR, CLIP, Maia). Errors name the
//! exact shader (`create_compute_pipelines(<name>): <vk::Result>`), and a failure compiling the
//! optional `conv_point_int4_dot` shader automatically disables `int_dot` and falls back to the
//! portable `conv_point_int4` pipeline.
//!
//! # SPIR-V is linked in, not shipped
//!
//! `build.rs` compiles `shaders/*.comp` into `OUT_DIR` (the Gradle `compileShaders`
//! output is the fallback) and fails if `glslc` is missing or a shader fails, so these
//! `include_bytes!` cannot silently become stubs.
//! An asset can be absent at run time; a `&'static [u8]` cannot.

use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex, OnceLock};

use ash::vk;

use crate::nets::Kind;

use super::context::Context;
use super::pipeline_extra::{
    shader_slot, CAUSAL_CUM_AVG, CONCAT_W, CONV_POINT_INT4_DOT, CONV_POINT_Q2K, CONV_Q2K, QUANTIZE,
    QUANTIZE_BLOCKS, REL_POS_SKEW, SIMPLE_DOWNSAMPLE, SIMPLE_UPSAMPLE, SLICE_POSITIONS,
    TRANSPOSE_HW,
};
use super::segment::Segment;

const CONV: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv.comp.spv"));
const CONV_TRANSPOSE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv_transpose.comp.spv"));
const MAXPOOL: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/maxpool.comp.spv"));
const AVGPOOL: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/avgpool.comp.spv"));
const RESIZE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/resize.comp.spv"));
const RESIZE_NEAREST: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/resize_nearest.comp.spv"));
const GAP: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/gap.comp.spv"));
const ADD: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/add.comp.spv"));
const MUL_BCAST: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/mul_bcast.comp.spv"));
const AFFINE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/affine.comp.spv"));
const LAYERNORM: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/layernorm.comp.spv"));
const INSTANCENORM: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/instancenorm.comp.spv"));
const RMSNORM: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/rmsnorm.comp.spv"));
const ATTN_SCORES: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/attn_scores.comp.spv"));
const SOFTMAX: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/softmax.comp.spv"));
const SOFTMAX_CAUSAL: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/softmax_causal.comp.spv"));
const SOFTMAX_PREFIX: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/softmax_prefix.comp.spv"));
const CACHE_WRITE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/cache_write.comp.spv"));
const SOFTCAP: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/softcap.comp.spv"));
const ACTIVATE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/activate.comp.spv"));
const GATED_ACTIVATE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/gated_activate.comp.spv"));
const MUL_SCALAR: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/mul_scalar.comp.spv"));
const CLAMP: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/clamp.comp.spv"));
const ATTN_APPLY: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/attn_apply.comp.spv"));
const ATTN_SCORES_RELATIVE: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/attn_scores_relative.comp.spv"));
const ATTN_APPLY_RELATIVE: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/attn_apply_relative.comp.spv"));
const ATTN_SCORES_BANDED: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/attn_scores_banded.comp.spv"));
const ATTN_APPLY_BANDED: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/attn_apply_banded.comp.spv"));
const EMBED: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/embed.comp.spv"));
const MUL: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/mul.comp.spv"));
const CONV_POINT: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv_point.comp.spv"));
const CONV_INT8: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv_int8.comp.spv"));
const CONV_POINT_INT8: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/conv_point_int8.comp.spv"));
const CONSTANT: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/constant.comp.spv"));
const ADD_BCAST: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/add_bcast.comp.spv"));
const ROTARY: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/rotary.comp.spv"));
const ATTN_SCORES_CACHED: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/attn_scores_cached.comp.spv"));
const ATTN_APPLY_CACHED: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/attn_apply_cached.comp.spv"));
const CONV_VEC_INT8: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv_vec_int8.comp.spv"));
const CONV_VEC_INT4: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv_vec_int4.comp.spv"));
const CONV_POINT_INT4: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/conv_point_int4.comp.spv"));
const CONV_VEC_Q2K: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv_vec_q2k.comp.spv"));
const ARGMAX: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/argmax.comp.spv"));
const ARGMAX_FOLD: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/argmax_fold.comp.spv"));
const TOPK: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/topk.comp.spv"));

/// One compute shader's diagnostic name and embedded SPIR-V bytes.
#[derive(Clone, Copy)]
pub(crate) struct ShaderSpec {
    pub(crate) name: &'static str,
    pub(crate) spirv: &'static [u8],
}

/// Total compute shader slots: 56 portable shaders + 1 optional `conv_point_int4_dot`.
pub(crate) const SHADER_COUNT: usize = 57;

/// Every shader, indexed by [`shader_slot`].
pub(crate) const SHADERS: [ShaderSpec; SHADER_COUNT] = [
    ShaderSpec { name: "conv", spirv: CONV },
    ShaderSpec { name: "conv_transpose", spirv: CONV_TRANSPOSE },
    ShaderSpec { name: "maxpool", spirv: MAXPOOL },
    ShaderSpec { name: "avgpool", spirv: AVGPOOL },
    ShaderSpec { name: "resize", spirv: RESIZE },
    ShaderSpec { name: "resize_nearest", spirv: RESIZE_NEAREST },
    ShaderSpec { name: "gap", spirv: GAP },
    ShaderSpec { name: "add", spirv: ADD },
    ShaderSpec { name: "mul_bcast", spirv: MUL_BCAST },
    ShaderSpec { name: "affine", spirv: AFFINE },
    ShaderSpec { name: "layernorm", spirv: LAYERNORM },
    ShaderSpec { name: "instancenorm", spirv: INSTANCENORM },
    ShaderSpec { name: "attn_scores", spirv: ATTN_SCORES },
    ShaderSpec { name: "softmax", spirv: SOFTMAX },
    ShaderSpec { name: "attn_apply", spirv: ATTN_APPLY },
    ShaderSpec { name: "attn_scores_relative", spirv: ATTN_SCORES_RELATIVE },
    ShaderSpec { name: "attn_apply_relative", spirv: ATTN_APPLY_RELATIVE },
    ShaderSpec { name: "attn_scores_banded", spirv: ATTN_SCORES_BANDED },
    ShaderSpec { name: "attn_apply_banded", spirv: ATTN_APPLY_BANDED },
    ShaderSpec { name: "embed", spirv: EMBED },
    ShaderSpec { name: "conv_int8", spirv: CONV_INT8 },
    ShaderSpec { name: "conv_point", spirv: CONV_POINT },
    ShaderSpec { name: "conv_point_int8", spirv: CONV_POINT_INT8 },
    ShaderSpec { name: "mul", spirv: MUL },
    ShaderSpec { name: "constant", spirv: CONSTANT },
    ShaderSpec { name: "add_bcast", spirv: ADD_BCAST },
    ShaderSpec { name: "rotary", spirv: ROTARY },
    ShaderSpec { name: "attn_scores_cached", spirv: ATTN_SCORES_CACHED },
    ShaderSpec { name: "attn_apply_cached", spirv: ATTN_APPLY_CACHED },
    ShaderSpec { name: "conv_vec_int8", spirv: CONV_VEC_INT8 },
    ShaderSpec { name: "softmax_causal", spirv: SOFTMAX_CAUSAL },
    ShaderSpec { name: "rmsnorm", spirv: RMSNORM },
    ShaderSpec { name: "softmax_prefix", spirv: SOFTMAX_PREFIX },
    ShaderSpec { name: "cache_write", spirv: CACHE_WRITE },
    ShaderSpec { name: "softcap", spirv: SOFTCAP },
    ShaderSpec { name: "activate", spirv: ACTIVATE },
    ShaderSpec { name: "gated_activate", spirv: GATED_ACTIVATE },
    ShaderSpec { name: "conv_vec_int4", spirv: CONV_VEC_INT4 },
    ShaderSpec { name: "conv_point_int4", spirv: CONV_POINT_INT4 },
    ShaderSpec { name: "mul_scalar", spirv: MUL_SCALAR },
    ShaderSpec { name: "clamp", spirv: CLAMP },
    ShaderSpec { name: "conv_vec_q2k", spirv: CONV_VEC_Q2K },
    ShaderSpec { name: "conv_point_q2k", spirv: CONV_POINT_Q2K },
    ShaderSpec { name: "conv_q2k", spirv: CONV_Q2K },
    ShaderSpec { name: "quantize", spirv: QUANTIZE },
    ShaderSpec { name: "argmax", spirv: ARGMAX },
    ShaderSpec { name: "argmax_fold", spirv: ARGMAX_FOLD },
    ShaderSpec { name: "topk", spirv: TOPK },
    ShaderSpec { name: "quantize_blocks", spirv: QUANTIZE_BLOCKS },
    ShaderSpec { name: "rel_pos_skew", spirv: REL_POS_SKEW },
    ShaderSpec { name: "causal_cum_avg", spirv: CAUSAL_CUM_AVG },
    ShaderSpec { name: "simple_downsample", spirv: SIMPLE_DOWNSAMPLE },
    ShaderSpec { name: "simple_upsample", spirv: SIMPLE_UPSAMPLE },
    ShaderSpec { name: "transpose_hw", spirv: TRANSPOSE_HW },
    ShaderSpec { name: "slice_positions", spirv: SLICE_POSITIONS },
    ShaderSpec { name: "concat_w", spirv: CONCAT_W },
    ShaderSpec { name: "conv_point_int4_dot", spirv: CONV_POINT_INT4_DOT },
];

/// Descriptors in one set: the arena, the weights as fp16, the weights as words, the step params.
///
/// Named so the pool size and the write count cannot drift apart from the layout above.
const BINDINGS: u32 = 5;

/// `local_size_x` in `shaders/common.glsl`. A dispatch covers `ceil(invocations / this)`
/// workgroups, and each shader bails on the over-dispatched tail.
pub const WORKGROUP: u32 = 64;

/// The largest workgroup count per dimension the Vulkan spec *guarantees*
/// (`maxComputeWorkGroupCount`).
///
/// U^2-Netp's widest layer needs 102,400 workgroups, so a 1D dispatch would exceed this on
/// any device at the guaranteed minimum. `run::Net::record` splits the count across x and y
/// and `global_index()` in `shaders/common.glsl` flattens it back. Using the guaranteed
/// floor unconditionally rather than querying the device keeps one code path.
pub const MAX_WORKGROUPS_PER_DIM: u32 = 65_535;

/// Lazy compute pipeline cache and the two layouts every net shares.
///
/// One per **device**, not one per net. Nothing here depends on a net's buffers: a pipeline is
/// its SPIR-V and its pipeline layout, and every net declares the same five bindings and the same
/// [`Push`] block. Each shader slot compiles on first use via `OnceLock`, and [`Shaders::destroy`]
/// tears down only the pipelines that were actually created.
pub struct Shaders {
    /// Shared by all of them, so a bind never invalidates push constants.
    pub layout: vk::PipelineLayout,
    /// What every net's descriptor sets are allocated from. Sets allocated from one layout are
    /// compatible with a pipeline built against an identical one, which is what lets this be
    /// shared while the sets that point at each net's arena stay per-net.
    pub(crate) descriptor_layout: vk::DescriptorSetLayout,
    /// Live `int8_dot` flag shared with [`Context`]; flips to `false` on compile/runtime fallback.
    pub(crate) int_dot: Arc<AtomicBool>,
    /// True when this device uses the `ML_PACKED_FP16` fallback shader set (`PACKED_SHADERS`).
    pub(crate) packed_fp16: bool,
    /// Lazily opened `VkPipelineCache` seeded from disk and persisted in [`Shaders::destroy`].
    pub(crate) cache: Mutex<Option<(vk::PipelineCache, Vec<u8>)>>,
    /// Per-shader lazy pipeline cache, indexed by [`shader_slot`].
    pub(crate) slots: Box<[OnceLock<Result<vk::Pipeline, String>>]>,
    /// Conservative pure-Vulkan-1.0 fallback for `Kind::RmsNorm` (`rmsnorm_safe.comp`), lazily
    /// compiled if `rmsnorm` fails pipeline creation or `MODELRUNNER_RMSNORM_SAFE=1` is set.
    pub(crate) rmsnorm_safe: OnceLock<Result<vk::Pipeline, String>>,
    /// Force `rmsnorm_safe` directly when set (populated from `MODELRUNNER_RMSNORM_SAFE=1` /
    /// `debug.modelrunner.rmsnorm_safe=1`, or by unit tests).
    pub(crate) force_rmsnorm_safe: AtomicBool,
}

/// One net's descriptor sets, over the device-wide [`Shaders`].
pub struct Pipelines {
    context: Arc<Context>,
    shaders: Arc<Shaders>,
    /// One set per weights segment: arena at binding 0, that segment of the weights at 1 and 2.
    ///
    /// Almost always exactly one. A second appears only when the weights are larger than
    /// `maxStorageBufferRange` or `maxMemoryAllocationSize`. Every set points at the same arena;
    /// they differ in which block's buffer the weights descriptor names and its
    /// `(offset, range)`. See [`super::segment`].
    pub descriptor_sets: Vec<vk::DescriptorSet>,
    descriptor_pool: vk::DescriptorPool,
}

impl Pipelines {
    /// Point binding 0 at a different arena buffer, for [`super::run::Net::rebuild`].
    ///
    /// Only the arena moves: the weights are uploaded once and outlive any reshape, which is the
    /// whole reason rebuilding beats constructing a second net. The caller must have waited for
    /// the device to go idle first — a descriptor set may not be written while a command buffer
    /// that uses it is pending.
    ///
    /// Every segment's set is rewritten, because they all point at the same arena.
    pub fn rebind_arena(
        &self,
        device: &ash::Device,
        arena: vk::Buffer,
        arena_size: vk::DeviceSize,
    ) {
        let arena_info =
            vk::DescriptorBufferInfo::default().buffer(arena).offset(0).range(arena_size);
        let writes: Vec<_> = self
            .descriptor_sets
            .iter()
            .map(|&set| {
                vk::WriteDescriptorSet::default()
                    .dst_set(set)
                    .dst_binding(0)
                    .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                    .buffer_info(std::slice::from_ref(&arena_info))
            })
            .collect();
        // SAFETY: descriptor writes to sets this struct owns, against a buffer the caller keeps
        // alive. Nothing using them is pending, per the contract above.
        unsafe { device.update_descriptor_sets(&writes, &[]) };
    }

    /// Build the descriptor sets and point one per segment at `arena` and the weights
    /// buffer of that segment's block.
    pub fn new(
        context: &Arc<Context>,
        arena: vk::Buffer,
        arena_size: vk::DeviceSize,
        weights: &[vk::Buffer],
        params: vk::Buffer,
        segments: &[Segment],
    ) -> Result<Pipelines, String> {
        if segments.is_empty() {
            return Err("a net needs at least one weights segment".into());
        }
        let count = u32::try_from(segments.len()).map_err(|_| "too many weights segments")?;
        let arena_info =
            vk::DescriptorBufferInfo::default().buffer(arena).offset(0).range(arena_size);
        let params_info =
            vk::DescriptorBufferInfo::default().buffer(params).offset(0).range(vk::WHOLE_SIZE);
        let weight_infos = segments
            .iter()
            .map(|segment| {
                let buffer = weights.get(segment.block).copied().ok_or_else(|| {
                    format!("a segment in block {} of {}", segment.block, weights.len())
                })?;
                Ok(vk::DescriptorBufferInfo::default()
                    .buffer(buffer)
                    .offset(segment.base)
                    .range(segment.len))
            })
            .collect::<Result<Vec<_>, String>>()?;

        let shaders = context.shaders()?;
        let device = &context.device;
        let descriptor_layout = shaders.descriptor_layout;
        let mut cleanup = Cleanup::new(device);

        let pool_sizes = [vk::DescriptorPoolSize::default()
            .ty(vk::DescriptorType::STORAGE_BUFFER)
            .descriptor_count(BINDINGS * count)];
        let layouts = vec![descriptor_layout; segments.len()];
        // SAFETY: `device` is kept alive by `context`, every buffer handle in `arena_info`,
        // `params_info`, and `weight_infos` is live, and `cleanup` destroys the pool on any error.
        let (descriptor_pool, descriptor_sets) = unsafe {
            let descriptor_pool = device
                .create_descriptor_pool(
                    &vk::DescriptorPoolCreateInfo::default()
                        .max_sets(count)
                        .pool_sizes(&pool_sizes),
                    None,
                )
                .map_err(|e| format!("create_descriptor_pool {e:?}"))?;
            cleanup.descriptor_pool = Some(descriptor_pool);

            let descriptor_sets = device
                .allocate_descriptor_sets(
                    &vk::DescriptorSetAllocateInfo::default()
                        .descriptor_pool(descriptor_pool)
                        .set_layouts(&layouts),
                )
                .map_err(|e| format!("allocate_descriptor_sets {e:?}"))?;
            if descriptor_sets.len() != segments.len() {
                return Err(format!(
                    "allocate_descriptor_sets returned {} sets for {} segments",
                    descriptor_sets.len(),
                    segments.len()
                ));
            }

            let mut writes = Vec::with_capacity(segments.len() * BINDINGS as usize);
            for (set, info) in descriptor_sets.iter().zip(&weight_infos) {
                writes.push(
                    vk::WriteDescriptorSet::default()
                        .dst_set(*set)
                        .dst_binding(0)
                        .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                        .buffer_info(std::slice::from_ref(&arena_info)),
                );
                writes.push(
                    vk::WriteDescriptorSet::default()
                        .dst_set(*set)
                        .dst_binding(1)
                        .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                        .buffer_info(std::slice::from_ref(info)),
                );
                writes.push(
                    vk::WriteDescriptorSet::default()
                        .dst_set(*set)
                        .dst_binding(2)
                        .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                        .buffer_info(std::slice::from_ref(info)),
                );
                writes.push(
                    vk::WriteDescriptorSet::default()
                        .dst_set(*set)
                        .dst_binding(4)
                        .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                        .buffer_info(std::slice::from_ref(info)),
                );
                writes.push(
                    vk::WriteDescriptorSet::default()
                        .dst_set(*set)
                        .dst_binding(3)
                        .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                        .buffer_info(std::slice::from_ref(&params_info)),
                );
            }
            device.update_descriptor_sets(&writes, &[]);
            (descriptor_pool, descriptor_sets)
        };

        cleanup.disarm();
        Ok(Pipelines { context: Arc::clone(context), shaders, descriptor_sets, descriptor_pool })
    }

    /// The pipeline layout every net binds through, owned by [`Shaders`].
    pub fn layout(&self) -> vk::PipelineLayout {
        self.shaders.layout
    }

    /// The pipeline a plan's [`Kind`] wants, compiling it lazily on first use.
    pub fn for_kind(&self, device: &ash::Device, kind: Kind) -> Result<vk::Pipeline, String> {
        self.shaders.for_kind(device, kind)
    }

    /// Pre-compile only the unique [`Kind`]s a plan dispatches before command recording begins.
    pub fn warm_kinds(
        &self,
        device: &ash::Device,
        kinds: impl IntoIterator<Item = Kind>,
    ) -> Result<(), String> {
        let mut seen = [false; SHADER_COUNT];
        for kind in kinds {
            let slot = shader_slot(kind);
            if !seen[slot] {
                seen[slot] = true;
                self.shaders.for_kind(device, kind)?;
            }
        }
        Ok(())
    }
}

impl Drop for Pipelines {
    fn drop(&mut self) {
        // SAFETY: `Net::drop` waits for the device to go idle before fields drop, and on early
        // return from `Net::with_window` nothing was submitted using these sets. The sets are
        // freed with their pool; pipelines and layouts belong to `Shaders`, which outlives every
        // net through the `Arc` above.
        unsafe {
            self.context.device.destroy_descriptor_pool(self.descriptor_pool, None);
        }
    }
}

/// Undoes a partially-built [`Pipelines`] on any early return.
pub(crate) struct Cleanup<'a> {
    pub(crate) device: &'a ash::Device,
    pub(crate) armed: bool,
    pub(crate) descriptor_layout: Option<vk::DescriptorSetLayout>,
    pub(crate) descriptor_pool: Option<vk::DescriptorPool>,
    pub(crate) layout: Option<vk::PipelineLayout>,
}

impl<'a> Cleanup<'a> {
    pub(crate) fn new(device: &'a ash::Device) -> Cleanup<'a> {
        Cleanup {
            device,
            armed: true,
            descriptor_layout: None,
            descriptor_pool: None,
            layout: None,
        }
    }

    pub(crate) fn disarm(&mut self) {
        self.armed = false;
    }
}

impl Drop for Cleanup<'_> {
    fn drop(&mut self) {
        if !self.armed {
            return;
        }
        // SAFETY: nothing has been submitted, so no command buffer references any of
        // these; and each is destroyed at most once because `disarm` is called on
        // success.
        unsafe {
            if let Some(layout) = self.layout {
                self.device.destroy_pipeline_layout(layout, None);
            }
            if let Some(pool) = self.descriptor_pool {
                self.device.destroy_descriptor_pool(pool, None);
            }
            if let Some(layout) = self.descriptor_layout {
                self.device.destroy_descriptor_set_layout(layout, None);
            }
        }
    }
}

#[cfg(test)]
#[path = "pipeline_tests.rs"]
mod pipeline_tests;

#[cfg(test)]
#[path = "rmsnorm_safe_tests.rs"]
mod rmsnorm_safe_tests;
