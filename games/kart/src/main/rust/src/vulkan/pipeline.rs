//! Graphics pipeline: opaque PBR + alpha-blended shadow/particle pipelines for the kart world.
//!
//! Culling is off: the shader's Vulkan Y flip inverts winding (the same
//! fix as games/voxels, where BACK culled everything to black).
use ash::vk;

const KART_VERT_SPV: &[u8] =
    include_bytes!(concat!(env!("CARGO_MANIFEST_DIR"), "/../../../build/spirv/kart.vert.spv"));
const KART_FRAG_SPV: &[u8] =
    include_bytes!(concat!(env!("CARGO_MANIFEST_DIR"), "/../../../build/spirv/kart.frag.spv"));

pub use gpu_support::spv_words;

#[cfg(test)]
mod pipeline_tests;

/// Pipeline + layout + per-viewport UBO/sampler descriptor sets (up to 4 split-screen views).
pub struct Pipelines {
    /// Pipeline layout (one UBO + PBR atlas sampler set).
    pub layout: vk::PipelineLayout,
    /// Opaque stylized PBR graphics pipeline (depth write on, blend off).
    pub pipeline: vk::Pipeline,
    /// Alpha-blended pipeline for grounded soft radial shadows & GPU particle billboards.
    pub alpha_pipeline: vk::Pipeline,
    /// Descriptor set layout (`binding 0` = UBO, `binding 1` = PBR texture atlas sampler).
    pub descriptor_set_layout: vk::DescriptorSetLayout,
    /// Descriptor pool (`MAX_SPLIT_PLAYERS` sets).
    pub descriptor_pool: vk::DescriptorPool,
    /// Primary descriptor set (viewport 0).
    pub descriptor_set: vk::DescriptorSet,
    /// Per-viewport descriptor sets (`0..4`, each bound to its own UBO + shared atlas).
    pub descriptor_sets: Vec<vk::DescriptorSet>,
}

impl Pipelines {
    /// Build opaque + alpha-blend pipelines against the swapchain's render pass.
    pub fn new(
        device: &ash::Device,
        render_pass: vk::RenderPass,
        ubo_buffers: &[vk::Buffer],
        ubo_size: u64,
        atlas_sampler: vk::Sampler,
        atlas_view: vk::ImageView,
    ) -> Result<Self, String> {
        let count = ubo_buffers.len().max(1) as u32;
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
                .descriptor_count(count),
            vk::DescriptorPoolSize::default()
                .ty(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
                .descriptor_count(count),
        ];
        let img_info = vk::DescriptorImageInfo::default()
            .sampler(atlas_sampler)
            .image_view(atlas_view)
            .image_layout(vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL);
        let vert_words = spv_words(KART_VERT_SPV);
        let frag_words = spv_words(KART_FRAG_SPV);
        let entry = c"main";
        let binding = crate::vulkan::buffers::KartVkVertex::binding_description();
        let attrs = crate::vulkan::buffers::KartVkVertex::attribute_descriptions();
        let vi = vk::PipelineVertexInputStateCreateInfo::default()
            .vertex_binding_descriptions(std::slice::from_ref(&binding))
            .vertex_attribute_descriptions(&attrs);
        let ia = vk::PipelineInputAssemblyStateCreateInfo::default()
            .topology(vk::PrimitiveTopology::TRIANGLE_LIST);
        let vp_state =
            vk::PipelineViewportStateCreateInfo::default().viewport_count(1).scissor_count(1);
        let raster = vk::PipelineRasterizationStateCreateInfo::default()
            .polygon_mode(vk::PolygonMode::FILL)
            .cull_mode(vk::CullModeFlags::NONE)
            .front_face(vk::FrontFace::COUNTER_CLOCKWISE)
            .line_width(1.0);
        let ms = vk::PipelineMultisampleStateCreateInfo::default()
            .rasterization_samples(vk::SampleCountFlags::TYPE_1);
        let ds_opaque = vk::PipelineDepthStencilStateCreateInfo::default()
            .depth_test_enable(true)
            .depth_write_enable(true)
            .depth_compare_op(vk::CompareOp::LESS);
        let ds_alpha = vk::PipelineDepthStencilStateCreateInfo::default()
            .depth_test_enable(true)
            .depth_write_enable(false)
            .depth_compare_op(vk::CompareOp::LESS_OR_EQUAL);
        let att_opaque = vk::PipelineColorBlendAttachmentState::default()
            .color_write_mask(vk::ColorComponentFlags::RGBA)
            .blend_enable(false);
        let att_alpha = vk::PipelineColorBlendAttachmentState::default()
            .color_write_mask(vk::ColorComponentFlags::RGBA)
            .blend_enable(true)
            .src_color_blend_factor(vk::BlendFactor::SRC_ALPHA)
            .dst_color_blend_factor(vk::BlendFactor::ONE_MINUS_SRC_ALPHA)
            .color_blend_op(vk::BlendOp::ADD)
            .src_alpha_blend_factor(vk::BlendFactor::ONE)
            .dst_alpha_blend_factor(vk::BlendFactor::ONE_MINUS_SRC_ALPHA)
            .alpha_blend_op(vk::BlendOp::ADD);
        let cb_opaque = vk::PipelineColorBlendStateCreateInfo::default()
            .attachments(std::slice::from_ref(&att_opaque));
        let cb_alpha = vk::PipelineColorBlendStateCreateInfo::default()
            .attachments(std::slice::from_ref(&att_alpha));
        let dyn_states = [vk::DynamicState::VIEWPORT, vk::DynamicState::SCISSOR];
        let dyn_state = vk::PipelineDynamicStateCreateInfo::default().dynamic_states(&dyn_states);

        // SAFETY: `device`, `render_pass`, `ubo_buffers`, `atlas_sampler`, and `atlas_view`
        // are live handles from the owning `VulkanContext`; SPIR-V word buffers are aligned and
        // live across module creation, and both shader modules are destroyed right after pipeline creation.
        unsafe {
            let dsl = device
                .create_descriptor_set_layout(
                    &vk::DescriptorSetLayoutCreateInfo::default().bindings(&bindings),
                    None,
                )
                .map_err(|e| format!("dsl {e:?}"))?;
            let layout_slice = [dsl];
            let layout = device
                .create_pipeline_layout(
                    &vk::PipelineLayoutCreateInfo::default().set_layouts(&layout_slice),
                    None,
                )
                .map_err(|e| format!("layout {e:?}"))?;
            let pool = device
                .create_descriptor_pool(
                    &vk::DescriptorPoolCreateInfo::default()
                        .pool_sizes(&pool_sizes)
                        .max_sets(count),
                    None,
                )
                .map_err(|e| format!("pool {e:?}"))?;
            let set_layouts = vec![dsl; count as usize];
            let sets = device
                .allocate_descriptor_sets(
                    &vk::DescriptorSetAllocateInfo::default()
                        .descriptor_pool(pool)
                        .set_layouts(&set_layouts),
                )
                .map_err(|e| format!("alloc {e:?}"))?;
            for (&set, &ubo_buffer) in sets.iter().zip(ubo_buffers.iter()) {
                let buf_info = vk::DescriptorBufferInfo::default()
                    .buffer(ubo_buffer)
                    .offset(0)
                    .range(ubo_size);
                let writes = [
                    vk::WriteDescriptorSet::default()
                        .dst_set(set)
                        .dst_binding(0)
                        .descriptor_type(vk::DescriptorType::UNIFORM_BUFFER)
                        .buffer_info(std::slice::from_ref(&buf_info)),
                    vk::WriteDescriptorSet::default()
                        .dst_set(set)
                        .dst_binding(1)
                        .descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
                        .image_info(std::slice::from_ref(&img_info)),
                ];
                device.update_descriptor_sets(&writes, &[]);
            }
            let set = sets.first().copied().ok_or_else(|| "alloc returned 0 sets".to_string())?;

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
            let pi_opaque = vk::GraphicsPipelineCreateInfo::default()
                .stages(&stages)
                .vertex_input_state(&vi)
                .input_assembly_state(&ia)
                .viewport_state(&vp_state)
                .rasterization_state(&raster)
                .multisample_state(&ms)
                .depth_stencil_state(&ds_opaque)
                .color_blend_state(&cb_opaque)
                .dynamic_state(&dyn_state)
                .layout(layout)
                .render_pass(render_pass)
                .subpass(0);
            let pi_alpha = vk::GraphicsPipelineCreateInfo::default()
                .stages(&stages)
                .vertex_input_state(&vi)
                .input_assembly_state(&ia)
                .viewport_state(&vp_state)
                .rasterization_state(&raster)
                .multisample_state(&ms)
                .depth_stencil_state(&ds_alpha)
                .color_blend_state(&cb_alpha)
                .dynamic_state(&dyn_state)
                .layout(layout)
                .render_pass(render_pass)
                .subpass(0);
            let infos = [pi_opaque, pi_alpha];
            let pipes = device
                .create_graphics_pipelines(vk::PipelineCache::null(), &infos, None)
                .map_err(|(_, e)| format!("pipe {e:?}"))?;
            device.destroy_shader_module(vert_mod, None);
            device.destroy_shader_module(frag_mod, None);
            let pipeline =
                pipes.first().copied().ok_or_else(|| "missing opaque pipe".to_string())?;
            let alpha_pipeline =
                pipes.get(1).copied().ok_or_else(|| "missing alpha pipe".to_string())?;
            Ok(Self {
                layout,
                pipeline,
                alpha_pipeline,
                descriptor_set_layout: dsl,
                descriptor_pool: pool,
                descriptor_set: set,
                descriptor_sets: sets,
            })
        }
    }

    /// Free pipelines, layout, pool, set layout.
    pub fn destroy(&mut self, device: &ash::Device) {
        // SAFETY: All handles were created on `device`; called once during `KartRenderer::destroy`
        // after `device_wait_idle`.
        unsafe {
            device.destroy_pipeline(self.alpha_pipeline, None);
            device.destroy_pipeline(self.pipeline, None);
            device.destroy_pipeline_layout(self.layout, None);
            device.destroy_descriptor_pool(self.descriptor_pool, None);
            device.destroy_descriptor_set_layout(self.descriptor_set_layout, None);
        }
    }
}
