//! Helpers extracted from `pipeline.rs` (file-length limit): the descriptor
//! setup and the post-processing pipelines for [`Pipelines::new`]. Both blocks
//! move verbatim, in the same order, with the same error paths.

use ash::vk;
use std::ffi::CStr;

use super::{BLUR_FRAG_SPV, BRIGHT_FRAG_SPV, COMPOSITE_FRAG_SPV, POST_VERT_SPV};

/// Creates the descriptor set layout, pipeline layout, descriptor pool and
/// the single descriptor set, writing the UBO and the three combined image
/// samplers into it.
#[allow(clippy::too_many_arguments)]
pub(super) fn create_descriptors(
    device: &ash::Device,
    ubo_buffer: vk::Buffer,
    ubo_size: u64,
    atlas_view: vk::ImageView,
    atlas_sampler: vk::Sampler,
    shadow_view: vk::ImageView,
    shadow_sampler: vk::Sampler,
    entity_view: vk::ImageView,
    entity_sampler: vk::Sampler,
) -> Result<
    (vk::DescriptorSetLayout, vk::PipelineLayout, vk::DescriptorPool, vk::DescriptorSet),
    String,
> {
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
        vk::DescriptorSetLayoutBinding::default()
            .binding(2)
            .descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
            .descriptor_count(1)
            .stage_flags(vk::ShaderStageFlags::FRAGMENT),
        vk::DescriptorSetLayoutBinding::default()
            .binding(3)
            .descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
            .descriptor_count(1)
            .stage_flags(vk::ShaderStageFlags::FRAGMENT),
    ];
    let pool_sizes = [
        vk::DescriptorPoolSize::default()
            .ty(vk::DescriptorType::UNIFORM_BUFFER)
            .descriptor_count(2),
        vk::DescriptorPoolSize::default()
            .ty(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
            .descriptor_count(6),
    ];
    let buf_info = vk::DescriptorBufferInfo::default().buffer(ubo_buffer).offset(0).range(ubo_size);
    let img_info = vk::DescriptorImageInfo::default()
        .image_layout(vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL)
        .image_view(atlas_view)
        .sampler(atlas_sampler);
    let shadow_info = vk::DescriptorImageInfo::default()
        .image_layout(vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL)
        .image_view(shadow_view)
        .sampler(shadow_sampler);
    let entity_info = vk::DescriptorImageInfo::default()
        .image_layout(vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL)
        .image_view(entity_view)
        .sampler(entity_sampler);
    // SAFETY: `device` and every buffer/view/sampler handle belong to the live VulkanContext on
    // the owning renderer thread.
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
                &vk::DescriptorPoolCreateInfo::default().pool_sizes(&pool_sizes).max_sets(2),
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
            vk::WriteDescriptorSet::default()
                .dst_set(set)
                .dst_binding(2)
                .descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
                .image_info(std::slice::from_ref(&shadow_info)),
            vk::WriteDescriptorSet::default()
                .dst_set(set)
                .dst_binding(3)
                .descriptor_type(vk::DescriptorType::COMBINED_IMAGE_SAMPLER)
                .image_info(std::slice::from_ref(&entity_info)),
        ];
        device.update_descriptor_sets(&writes, &[]);
        Ok((dsl, layout, pool, set))
    }
}

/// Creates the post pipeline layout and the bright, blur and composite
/// fullscreen pipelines, destroying their shader modules afterwards.
#[allow(clippy::too_many_arguments)]
pub(super) fn create_post_pipelines(
    device: &ash::Device,
    entry: &CStr,
    ia: &vk::PipelineInputAssemblyStateCreateInfo,
    vp_state: &vk::PipelineViewportStateCreateInfo,
    raster: &vk::PipelineRasterizationStateCreateInfo,
    ms: &vk::PipelineMultisampleStateCreateInfo,
    dyn_state: &vk::PipelineDynamicStateCreateInfo,
    post_desc_layout: vk::DescriptorSetLayout,
    post_rp: vk::RenderPass,
    composite_rp: vk::RenderPass,
) -> Result<(vk::PipelineLayout, vk::Pipeline, vk::Pipeline, vk::Pipeline), String> {
    // --- Post-processing pipelines (fullscreen): bloom bright/blur + FXAA composite. ---
    let push = vk::PushConstantRange::default()
        .stage_flags(vk::ShaderStageFlags::FRAGMENT)
        .offset(0)
        .size(16);
    let post_set_layouts = [post_desc_layout];
    let post_vert_mod = super::Pipelines::create_module(device, POST_VERT_SPV)?;
    let bright_mod = super::Pipelines::create_module(device, BRIGHT_FRAG_SPV)?;
    let blur_mod = super::Pipelines::create_module(device, BLUR_FRAG_SPV)?;
    let composite_mod = super::Pipelines::create_module(device, COMPOSITE_FRAG_SPV)?;
    let empty_vi = vk::PipelineVertexInputStateCreateInfo::default();
    let post_ds = vk::PipelineDepthStencilStateCreateInfo::default()
        .depth_test_enable(false)
        .depth_write_enable(false);
    let post_att = vk::PipelineColorBlendAttachmentState::default()
        .color_write_mask(vk::ColorComponentFlags::RGBA)
        .blend_enable(false);
    let post_cb = vk::PipelineColorBlendStateCreateInfo::default()
        .attachments(std::slice::from_ref(&post_att));
    // SAFETY: `device`, `post_desc_layout`, render passes, and temporary shader modules all belong
    // to the same live device; temporary modules are destroyed before returning.
    unsafe {
        let post_layout = device
            .create_pipeline_layout(
                &vk::PipelineLayoutCreateInfo::default()
                    .set_layouts(&post_set_layouts)
                    .push_constant_ranges(std::slice::from_ref(&push)),
                None,
            )
            .map_err(|e| format!("post layout {e:?}"))?;
        let mk_post =
            |frag: vk::ShaderModule, rp: vk::RenderPass| -> Result<vk::Pipeline, String> {
                let stages = [
                    vk::PipelineShaderStageCreateInfo::default()
                        .stage(vk::ShaderStageFlags::VERTEX)
                        .module(post_vert_mod)
                        .name(entry),
                    vk::PipelineShaderStageCreateInfo::default()
                        .stage(vk::ShaderStageFlags::FRAGMENT)
                        .module(frag)
                        .name(entry),
                ];
                let pi = vk::GraphicsPipelineCreateInfo::default()
                    .stages(&stages)
                    .vertex_input_state(&empty_vi)
                    .input_assembly_state(ia)
                    .viewport_state(vp_state)
                    .rasterization_state(raster)
                    .multisample_state(ms)
                    .depth_stencil_state(&post_ds)
                    .color_blend_state(&post_cb)
                    .dynamic_state(dyn_state)
                    .layout(post_layout)
                    .render_pass(rp)
                    .subpass(0);
                let p = device
                    .create_graphics_pipelines(
                        vk::PipelineCache::null(),
                        std::slice::from_ref(&pi),
                        None,
                    )
                    .map_err(|(_, e)| format!("post pipe {e:?}"))?;
                Ok(p[0])
            };
        let bright_pipeline = mk_post(bright_mod, post_rp)?;
        let blur_pipeline = mk_post(blur_mod, post_rp)?;
        let composite_pipeline = mk_post(composite_mod, composite_rp)?;
        device.destroy_shader_module(post_vert_mod, None);
        device.destroy_shader_module(bright_mod, None);
        device.destroy_shader_module(blur_mod, None);
        device.destroy_shader_module(composite_mod, None);
        Ok((post_layout, bright_pipeline, blur_pipeline, composite_pipeline))
    }
}
