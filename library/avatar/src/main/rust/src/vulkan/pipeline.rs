//! Graphics pipeline: one skinned textured pipeline for the avatar.
//!
//! The Yuu shader takes skinned vertices plus a single UBO (view-projection +
//! sun + camera + bone matrices) and one albedo sampler, so the layout is one
//! descriptor set with a uniform buffer and a combined image sampler. Culling
//! is off: the shader's Vulkan Y flip inverts winding (same fix as
//! games/voxels and games/kart, where BACK culled everything to black).
use ash::vk;

const YUU_VERT_SPV: &[u8] = include_bytes!(concat!(
    env!("CARGO_MANIFEST_DIR"),
    "/../../../build/spirv/yuu_avatar.vert.spv"
));
const YUU_FRAG_SPV: &[u8] = include_bytes!(concat!(
    env!("CARGO_MANIFEST_DIR"),
    "/../../../build/spirv/yuu_avatar.frag.spv"
));

/// Convert SPIR-V bytes to aligned words for `create_shader_module`.
///
/// `include_bytes!` is align-1; reinterpreting its bytes as `u32` is UB
/// (misaligned word loads fault on ARM), so decode little-endian words into
/// an aligned `Vec` safely. Trailing bytes of a non-multiple-of-4 input are
/// dropped, as SPIR-V is always a whole number of words.
pub fn spv_words(spv: &[u8]) -> Vec<u32> {
    spv.chunks_exact(4)
        .filter_map(|chunk| <[u8; 4]>::try_from(chunk).ok().map(u32::from_le_bytes))
        .collect()
}

#[cfg(test)]
mod pipeline_tests;

/// Pipeline + layout + the UBO/sampler descriptor set.
pub struct Pipelines {
    /// Pipeline layout (UBO + sampler set).
    pub layout: vk::PipelineLayout,
    /// The avatar graphics pipeline.
    pub pipeline: vk::Pipeline,
    /// Descriptor set layout (binding 0 = UBO, binding 1 = sampler).
    pub descriptor_set_layout: vk::DescriptorSetLayout,
    /// Descriptor pool (one set).
    pub descriptor_pool: vk::DescriptorPool,
    /// The allocated set (UBO bound at creation; sampler bound on upload).
    pub descriptor_set: vk::DescriptorSet,
    /// Idempotence guard for [`Self::destroy`].
    destroyed: bool,
}

impl Pipelines {
    /// Build against the swapchain's render pass, binding `ubo_buffer`.
    /// `sampler`, `image_view` may be null when no albedo is uploaded yet —
    /// the set is updated by [`Self::bind_albedo`] once the texture exists.
    pub fn new(
        device: &ash::Device,
        render_pass: vk::RenderPass,
        ubo_buffer: vk::Buffer,
        ubo_size: u64,
    ) -> Result<Self, String> {
        let bindings = [
            vk::DescriptorSetLayoutBinding::default()
                .binding(0)
                .descriptor_type(vk::DescriptorType::UNIFORM_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::VERTEX | vk::ShaderStageFlags::FRAGMENT),
            vk::DescriptorSetLayoutBinding::default()
                .binding(1)
                .descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::FRAGMENT),
        ];
        let pool_sizes = [
            vk::DescriptorPoolSize::default()
                .ty(vk::DescriptorType::UNIFORM_BUFFER)
                .descriptor_count(1),
            vk::DescriptorPoolSize::default()
                .ty(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
                .descriptor_count(1),
        ];
        let buf_info =
            vk::DescriptorBufferInfo::default().buffer(ubo_buffer).offset(0).range(ubo_size);
        let vert_words = spv_words(YUU_VERT_SPV);
        let frag_words = spv_words(YUU_FRAG_SPV);
        let entry = c"main";
        let binding = crate::vulkan::buffers::YuuVkVertex::binding_description();
        let attrs = crate::vulkan::buffers::YuuVkVertex::attribute_descriptions();
        let vi = vk::PipelineVertexInputStateCreateInfo::default()
            .vertex_binding_descriptions(std::slice::from_ref(&binding))
            .vertex_attribute_descriptions(&attrs);
        let ia = vk::PipelineInputAssemblyStateCreateInfo::default()
            .topology(vk::PrimitiveTopology::TRIANGLE_LIST);
        let vp_state =
            vk::PipelineViewportStateCreateInfo::default().viewport_count(1).scissor_count(1);
        // CULL_NONE: the shader's Y flip inverts winding; BACK culled everything.
        let raster = vk::PipelineRasterizationStateCreateInfo::default()
            .polygon_mode(vk::PolygonMode::FILL)
            .cull_mode(vk::CullModeFlags::NONE)
            .front_face(vk::FrontFace::COUNTER_CLOCKWISE)
            .line_width(1.0);
        let ms = vk::PipelineMultisampleStateCreateInfo::default()
            .rasterization_samples(vk::SampleCountFlags::TYPE_1);
        let ds = vk::PipelineDepthStencilStateCreateInfo::default()
            .depth_test_enable(true)
            .depth_write_enable(true)
            .depth_compare_op(vk::CompareOp::LESS);
        let att = vk::PipelineColorBlendAttachmentState::default()
            .color_write_mask(vk::ColorComponentFlags::RGBA)
            .blend_enable(false);
        let cb = vk::PipelineColorBlendStateCreateInfo::default()
            .attachments(std::slice::from_ref(&att));
        let dyn_states = [vk::DynamicState::VIEWPORT, vk::DynamicState::SCISSOR];
        let dyn_state = vk::PipelineDynamicStateCreateInfo::default().dynamic_states(&dyn_states);
        // SAFETY: `device`, `render_pass`, and `ubo_buffer` are live handles from the owning
        // `VulkanContext`; SPIR-V word buffers are aligned and live across module creation.
        unsafe {
            let dsl = device
                .create_descriptor_set_layout(
                    &vk::DescriptorSetLayoutCreateInfo::default().bindings(&bindings),
                    None,
                )
                .map_err(|e| format!("dsl {e:?}"))?;
            let layouts = [dsl];
            let layout = device
                .create_pipeline_layout(
                    &vk::PipelineLayoutCreateInfo::default().set_layouts(&layouts),
                    None,
                )
                .map_err(|e| format!("layout {e:?}"))?;
            let pool = device
                .create_descriptor_pool(
                    &vk::DescriptorPoolCreateInfo::default().pool_sizes(&pool_sizes).max_sets(1),
                    None,
                )
                .map_err(|e| format!("pool {e:?}"))?;
            let sets = device
                .allocate_descriptor_sets(
                    &vk::DescriptorSetAllocateInfo::default()
                        .descriptor_pool(pool)
                        .set_layouts(&layouts),
                )
                .map_err(|e| format!("alloc {e:?}"))?;
            let set = sets[0];
            let writes = [vk::WriteDescriptorSet::default()
                .dst_set(set)
                .dst_binding(0)
                .descriptor_type(vk::DescriptorType::UNIFORM_BUFFER)
                .buffer_info(std::slice::from_ref(&buf_info))];
            device.update_descriptor_sets(&writes, &[]);

            let vert_mod = device
                .create_shader_module(
                    &vk::ShaderModuleCreateInfo::default().code(&vert_words),
                    None,
                )
                .map_err(|e| format!("mod {e:?}"))?;
            let frag_mod = device
                .create_shader_module(
                    &vk::ShaderModuleCreateInfo::default().code(&frag_words),
                    None,
                )
                .map_err(|e| format!("mod {e:?}"))?;
            let stages = [
                vk::PipelineShaderStageCreateInfo::default()
                    .stage(vk::ShaderStageFlags::VERTEX)
                    .module(vert_mod)
                    .name(entry),
                vk::PipelineShaderStageCreateInfo::default()
                    .stage(vk::ShaderStageFlags::FRAGMENT)
                    .module(frag_mod)
                    .name(entry),
            ];
            let pi = vk::GraphicsPipelineCreateInfo::default()
                .stages(&stages)
                .vertex_input_state(&vi)
                .input_assembly_state(&ia)
                .viewport_state(&vp_state)
                .rasterization_state(&raster)
                .multisample_state(&ms)
                .depth_stencil_state(&ds)
                .color_blend_state(&cb)
                .dynamic_state(&dyn_state)
                .layout(layout)
                .render_pass(render_pass)
                .subpass(0);
            let pipes = device
                .create_graphics_pipelines(
                    vk::PipelineCache::null(),
                    std::slice::from_ref(&pi),
                    None,
                )
                .map_err(|(_, e)| format!("pipe {e:?}"))?;
            device.destroy_shader_module(vert_mod, None);
            device.destroy_shader_module(frag_mod, None);
            Ok(Self {
                layout,
                pipeline: pipes[0],
                descriptor_set_layout: dsl,
                descriptor_pool: pool,
                descriptor_set: set,
                destroyed: false,
            })
        }
    }

    /// Bind the albedo texture to the sampler slot (after upload).
    pub fn bind_albedo(
        &self,
        device: &ash::Device,
        sampler: vk::Sampler,
        image_view: vk::ImageView,
    ) {
        if self.destroyed {
            return;
        }
        let img_info = vk::DescriptorImageInfo::default()
            .sampler(sampler)
            .image_view(image_view)
            .image_layout(vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL);
        let writes = [vk::WriteDescriptorSet::default()
            .dst_set(self.descriptor_set)
            .dst_binding(1)
            .descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
            .image_info(std::slice::from_ref(&img_info))];
        // SAFETY: `device`, `sampler`, `image_view`, and `self.descriptor_set` are live
        // handles from the same `VulkanContext` and not in use by an active draw.
        unsafe { device.update_descriptor_sets(&writes, &[]) };
    }

    /// Free pipeline, layout, pool, set layout. Idempotent.
    pub fn destroy(&mut self, device: &ash::Device) {
        if self.destroyed {
            return;
        }
        self.destroyed = true;
        // SAFETY: `self.destroyed` ensures each handle is destroyed at most once on `device`
        // after the GPU is idle.
        unsafe {
            device.destroy_pipeline(self.pipeline, None);
            device.destroy_pipeline_layout(self.layout, None);
            device.destroy_descriptor_pool(self.descriptor_pool, None);
            device.destroy_descriptor_set_layout(self.descriptor_set_layout, None);
        }
    }
}
