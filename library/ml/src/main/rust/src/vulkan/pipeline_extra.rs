use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex, OnceLock};

use ash::vk;

use crate::nets::{Kind, Push};

use super::context::Context;
use super::pipeline::{Cleanup, ShaderSpec, Shaders, SHADERS, SHADER_COUNT};
use super::pipeline_packed::PACKED_SHADERS;

/// Map a plan [`Kind`] to its slot in [`SHADERS`] and [`Shaders::slots`].
pub(crate) const fn shader_slot(kind: Kind) -> usize {
    match kind {
        Kind::Conv => 0,
        Kind::ConvTranspose => 1,
        Kind::MaxPool => 2,
        Kind::AvgPool => 3,
        Kind::Resize => 4,
        Kind::ResizeNearest => 5,
        Kind::GlobalAvgPool => 6,
        Kind::Add => 7,
        Kind::MulBroadcast => 8,
        Kind::Affine => 9,
        Kind::LayerNorm => 10,
        Kind::InstanceNorm => 11,
        Kind::AttnScores => 12,
        Kind::Softmax => 13,
        Kind::AttnApply => 14,
        Kind::AttnScoresRelative => 15,
        Kind::AttnApplyRelative => 16,
        Kind::AttnScoresBanded => 17,
        Kind::AttnApplyBanded => 18,
        Kind::Embed => 19,
        Kind::ConvInt8 => 20,
        Kind::ConvPoint => 21,
        Kind::ConvPointInt8 => 22,
        Kind::Mul => 23,
        Kind::Constant => 24,
        Kind::AddBroadcast => 25,
        Kind::Rotary => 26,
        Kind::AttnScoresCached => 27,
        Kind::AttnApplyCached => 28,
        Kind::ConvVecInt8 => 29,
        Kind::SoftmaxCausal => 30,
        Kind::RmsNorm => 31,
        Kind::SoftmaxPrefix => 32,
        Kind::CacheWrite => 33,
        Kind::Softcap => 34,
        Kind::Activate => 35,
        Kind::GatedActivate => 36,
        Kind::ConvVecInt4 => 37,
        Kind::ConvPointInt4 => 38,
        Kind::MulScalar => 39,
        Kind::Clamp => 40,
        Kind::ConvVecQ2K => 41,
        Kind::ConvPointQ2K => 42,
        Kind::ConvQ2K => 43,
        Kind::Quantize => 44,
        Kind::Argmax => 45,
        Kind::ArgmaxFold => 46,
        Kind::TopK => 47,
        Kind::QuantizeBlocks => 48,
        Kind::RelPosSkew => 49,
        Kind::CausalCumAvg => 50,
        Kind::SimpleDownsample => 51,
        Kind::SimpleUpsample => 52,
        Kind::TransposeHW => 53,
        Kind::SlicePositions => 54,
        Kind::ConcatW => 55,
        Kind::ConvPointInt4Dot => 56,
    }
}

// Extra SPIR-V blobs kept here so `pipeline.rs` stays comfortably under the 500-line Rust limit.
pub(crate) const QUANTIZE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/quantize.comp.spv"));
pub(crate) const CONV_POINT_Q2K: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/conv_point_q2k.comp.spv"));
pub(crate) const CONV_Q2K: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/conv_q2k.comp.spv"));
pub(crate) const QUANTIZE_BLOCKS: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/quantize_blocks.comp.spv"));
pub(crate) const REL_POS_SKEW: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/rel_pos_skew.comp.spv"));
pub(crate) const CAUSAL_CUM_AVG: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/causal_cum_avg.comp.spv"));
pub(crate) const SIMPLE_DOWNSAMPLE: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/simple_downsample.comp.spv"));
pub(crate) const SIMPLE_UPSAMPLE: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/simple_upsample.comp.spv"));
pub(crate) const TRANSPOSE_HW: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/transpose_hw.comp.spv"));
pub(crate) const SLICE_POSITIONS: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/slice_positions.comp.spv"));
pub(crate) const CONCAT_W: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/concat_w.comp.spv"));
/// Declares `DotProductKHR`, so it is built only on a device that enabled the extension and
/// automatically falls back to `conv_point_int4` if the driver rejects pipeline creation.
pub(crate) const CONV_POINT_INT4_DOT: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/conv_point_int4_dot.comp.spv"));
/// Conservative pure Vulkan 1.0/1.1 fallback for `Kind::RmsNorm` (zero subgroup ops, zero 16-bit
/// storage/arithmetic, single binding per descriptor). Used automatically if a driver rejects
/// `rmsnorm.comp`, or when `MODELRUNNER_RMSNORM_SAFE=1` / `debug.modelrunner.rmsnorm_safe=1` is set.
pub(crate) const RMSNORM_SAFE: &[u8] =
    include_bytes!(concat!(env!("OUT_DIR"), "/rmsnorm_safe.comp.spv"));

impl Shaders {
    /// Build the shared descriptor-set and pipeline layouts. Individual compute pipelines compile
    /// lazily on first dispatch via [`Shaders::for_kind`].
    pub fn new(context: &Context) -> Result<Shaders, String> {
        let device = &context.device;
        let bindings = [
            vk::DescriptorSetLayoutBinding::default()
                .binding(0)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::COMPUTE),
            vk::DescriptorSetLayoutBinding::default()
                .binding(1)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::COMPUTE),
            // The weights again, viewed as 32-bit words so int8 tensors can be unpacked
            // without `VK_KHR_8bit_storage`. Same buffer as binding 1; see `common.glsl`.
            vk::DescriptorSetLayoutBinding::default()
                .binding(2)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::COMPUTE),
            // The weights a third time, as `uvec4`.
            vk::DescriptorSetLayoutBinding::default()
                .binding(4)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::COMPUTE),
            // Per-step values the host rewrites without re-recording.
            vk::DescriptorSetLayoutBinding::default()
                .binding(3)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::COMPUTE),
        ];
        let push_range = vk::PushConstantRange::default()
            .stage_flags(vk::ShaderStageFlags::COMPUTE)
            .offset(0)
            .size(std::mem::size_of::<Push>() as u32);
        let mut cleanup = Cleanup::new(device);

        // SAFETY: `device` is live, the layout structs borrow live slices for the calls, and
        // `cleanup` destroys partial creations on error; `Shaders::destroy` frees both on teardown.
        let (descriptor_layout, layout) = unsafe {
            let descriptor_layout = device
                .create_descriptor_set_layout(
                    &vk::DescriptorSetLayoutCreateInfo::default().bindings(&bindings),
                    None,
                )
                .map_err(|e| format!("create_descriptor_set_layout {e:?}"))?;
            cleanup.descriptor_layout = Some(descriptor_layout);

            let layout = device
                .create_pipeline_layout(
                    &vk::PipelineLayoutCreateInfo::default()
                        .set_layouts(std::slice::from_ref(&descriptor_layout))
                        .push_constant_ranges(std::slice::from_ref(&push_range)),
                    None,
                )
                .map_err(|e| format!("create_pipeline_layout {e:?}"))?;
            cleanup.layout = Some(layout);
            (descriptor_layout, layout)
        };

        let slots =
            (0..SHADER_COUNT).map(|_| OnceLock::new()).collect::<Vec<_>>().into_boxed_slice();
        cleanup.disarm();
        Ok(Shaders {
            layout,
            descriptor_layout,
            int_dot: Arc::clone(&context.int_dot_enabled),
            packed_fp16: context.packed_fp16,
            cache: Mutex::new(None),
            slots,
            rmsnorm_safe: OnceLock::new(),
            force_rmsnorm_safe: std::sync::atomic::AtomicBool::new(
                crate::knobs::get("rmsnorm_safe").as_deref() == Some("1"),
            ),
        })
    }

    fn spec_for(&self, slot: usize) -> ShaderSpec {
        if self.packed_fp16 {
            PACKED_SHADERS[slot]
        } else {
            SHADERS[slot]
        }
    }

    /// The pipeline a plan's [`Kind`] wants, compiling only that shader on first use.
    ///
    /// When `kind` is [`Kind::ConvPointInt4Dot`] and `int_dot` is enabled, a driver failure in
    /// `create_compute_pipelines` automatically disables `int_dot` and falls back to the portable
    /// `conv_point_int4` pipeline.
    pub fn for_kind(&self, device: &ash::Device, kind: Kind) -> Result<vk::Pipeline, String> {
        let was_dot = self.int_dot.load(Ordering::Acquire);
        let result = self.resolve_with(kind, |name, spirv| self.compile_one(device, name, spirv));
        if was_dot && !self.int_dot.load(Ordering::Acquire) {
            super::context::disable_int_dot_process_wide();
        }
        result
    }

    /// Core lazy resolution + `int_dot` fallback logic, abstracted over `compile` for unit tests.
    pub(crate) fn resolve_with<F>(&self, kind: Kind, mut compile: F) -> Result<vk::Pipeline, String>
    where
        F: FnMut(&'static str, &'static [u8]) -> Result<vk::Pipeline, String>,
    {
        if kind == Kind::ConvPointInt4Dot {
            if !self.packed_fp16 && self.int_dot.load(Ordering::Acquire) {
                let dot_slot = shader_slot(Kind::ConvPointInt4Dot);
                let spec = SHADERS[dot_slot];
                match self.slots[dot_slot].get_or_init(|| compile(spec.name, spec.spirv)) {
                    Ok(pipeline) if *pipeline != vk::Pipeline::null() => return Ok(*pipeline),
                    Ok(_) => {
                        self.int_dot.store(false, Ordering::Release);
                    }
                    Err(err) => {
                        crate::timing!(
                            "disabling int8_dot after {err}; falling back to conv_point_int4"
                        );
                        self.int_dot.store(false, Ordering::Release);
                    }
                }
            }
            let fallback_slot = shader_slot(Kind::ConvPointInt4);
            let spec = self.spec_for(fallback_slot);
            return self.slots[fallback_slot]
                .get_or_init(|| compile(spec.name, spec.spirv))
                .clone();
        }
        if kind == Kind::RmsNorm {
            if self.force_rmsnorm_safe.load(Ordering::Acquire) {
                return self
                    .rmsnorm_safe
                    .get_or_init(|| compile("rmsnorm_safe", RMSNORM_SAFE))
                    .clone();
            }
            let slot = shader_slot(Kind::RmsNorm);
            let spec = self.spec_for(slot);
            match self.slots[slot].get_or_init(|| compile(spec.name, spec.spirv)) {
                Ok(pipeline) if *pipeline != vk::Pipeline::null() => return Ok(*pipeline),
                Ok(_) => {
                    crate::timing::log_android(
                        5,
                        "rmsnorm pipeline returned null; falling back to rmsnorm_safe",
                    );
                }
                Err(err) => {
                    crate::timing::log_android(
                        5,
                        &format!("rmsnorm pipeline failed ({err}); falling back to rmsnorm_safe"),
                    );
                }
            }
            return self.rmsnorm_safe.get_or_init(|| compile("rmsnorm_safe", RMSNORM_SAFE)).clone();
        }
        let slot = shader_slot(kind);
        let spec = self.spec_for(slot);
        self.slots[slot].get_or_init(|| compile(spec.name, spec.spirv)).clone()
    }

    /// Compile one SPIR-V module into a compute pipeline, lazily opening the on-disk pipeline cache.
    fn compile_one(
        &self,
        device: &ash::Device,
        name: &str,
        spirv: &[u8],
    ) -> Result<vk::Pipeline, String> {
        let cache = {
            let mut guard = self.cache.lock().unwrap_or_else(|e| e.into_inner());
            let entry = guard.get_or_insert_with(|| super::pipeline_cache::open(device));
            entry.0
        };
        let started = std::time::Instant::now();
        let pipeline = compute_pipeline(device, self.layout, cache, name, spirv)?;
        crate::timing!(
            "compiled pipeline {name} in {:.1} ms",
            started.elapsed().as_secs_f64() * 1000.0
        );
        Ok(pipeline)
    }

    /// Count of successfully created pipelines currently cached (for tests & diagnostics).
    #[cfg(test)]
    pub(crate) fn compiled_count(&self) -> usize {
        let base = self
            .slots
            .iter()
            .filter(|slot| matches!(slot.get(), Some(Ok(p)) if *p != vk::Pipeline::null()))
            .count();
        let safe = usize::from(
            matches!(self.rmsnorm_safe.get(), Some(Ok(p)) if *p != vk::Pipeline::null()),
        );
        base + safe
    }

    /// Construct an empty device-free `Shaders` table for unit tests of lazy resolution & fallback.
    #[cfg(test)]
    pub(crate) fn empty_for_test(int_dot: bool) -> Shaders {
        Self::empty_for_test_with_mode(int_dot, false)
    }

    #[cfg(test)]
    pub(crate) fn empty_for_test_with_mode(int_dot: bool, packed_fp16: bool) -> Shaders {
        Shaders {
            layout: vk::PipelineLayout::null(),
            descriptor_layout: vk::DescriptorSetLayout::null(),
            int_dot: Arc::new(std::sync::atomic::AtomicBool::new(int_dot && !packed_fp16)),
            packed_fp16,
            cache: Mutex::new(None),
            slots: (0..SHADER_COUNT)
                .map(|_| OnceLock::new())
                .collect::<Vec<_>>()
                .into_boxed_slice(),
            rmsnorm_safe: OnceLock::new(),
            force_rmsnorm_safe: std::sync::atomic::AtomicBool::new(false),
        }
    }

    /// Destroy all lazily compiled pipelines, the pipeline cache, and both layouts.
    ///
    /// Called only from `Context::drop` after `wait_idle()`.
    pub(crate) fn destroy(&self, device: &ash::Device) {
        if let Some((cache, seed)) = self.cache.lock().unwrap_or_else(|e| e.into_inner()).take() {
            super::pipeline_cache::close(device, cache, &seed);
        }
        // SAFETY: `Context::drop` already waited for the device to go idle and every `Net`
        // holding an `Arc<Context>` has already dropped, so nothing references these handles.
        unsafe {
            for slot in self.slots.iter() {
                if let Some(Ok(pipeline)) = slot.get() {
                    if *pipeline != vk::Pipeline::null() {
                        device.destroy_pipeline(*pipeline, None);
                    }
                }
            }
            if let Some(Ok(pipeline)) = self.rmsnorm_safe.get() {
                if *pipeline != vk::Pipeline::null() {
                    device.destroy_pipeline(*pipeline, None);
                }
            }
            device.destroy_pipeline_layout(self.layout, None);
            device.destroy_descriptor_set_layout(self.descriptor_layout, None);
        }
    }
}

/// Format a Vulkan shader/pipeline creation failure with the exact shader name.
pub(crate) fn format_pipeline_error(op: &str, name: &str, err: vk::Result) -> String {
    format!("{op}({name}): {err:?}")
}

pub(crate) fn compute_pipeline(
    device: &ash::Device,
    layout: vk::PipelineLayout,
    cache: vk::PipelineCache,
    name: &str,
    spirv: &[u8],
) -> Result<vk::Pipeline, String> {
    if spirv.len() % 4 != 0 || spirv.len() < 20 {
        return Err(format!("shader {name}: {} bytes is not a SPIR-V module", spirv.len()));
    }
    let mut words = Vec::with_capacity(spirv.len() / 4);
    for chunk in spirv.chunks_exact(4) {
        words.push(u32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]));
    }
    // SAFETY: `words` is a valid word-aligned SPIR-V slice, `layout`/`cache` belong to `device`,
    // and the temporary shader module is destroyed immediately after pipeline creation.
    unsafe {
        let module = device
            .create_shader_module(&vk::ShaderModuleCreateInfo::default().code(&words), None)
            .map_err(|e| format_pipeline_error("create_shader_module", name, e))?;
        let stage = vk::PipelineShaderStageCreateInfo::default()
            .stage(vk::ShaderStageFlags::COMPUTE)
            .module(module)
            .name(c"main");
        let info = vk::ComputePipelineCreateInfo::default().stage(stage).layout(layout);
        let result = device
            .create_compute_pipelines(cache, std::slice::from_ref(&info), None)
            .map_err(|(_, e)| format_pipeline_error("create_compute_pipelines", name, e))
            .and_then(|pipelines| {
                pipelines
                    .first()
                    .copied()
                    .ok_or_else(|| format!("create_compute_pipelines({name}): returned nothing"))
            });
        // The module is only needed while the pipeline is being created.
        device.destroy_shader_module(module, None);
        result
    }
}
