use ash::vk;

const PICK_VERT: &[u8] =
    include_bytes!(concat!(env!("CARGO_MANIFEST_DIR"), "/../../../build/spirv/pick.vert.spv"));
const PICK_FRAG: &[u8] =
    include_bytes!(concat!(env!("CARGO_MANIFEST_DIR"), "/../../../build/spirv/pick.frag.spv"));

/// Build the pick pipeline: position-only unit quad, no blend (an integer attachment cannot
/// blend), no depth or stencil, writing the slot id.
pub(super) fn build_pipeline(
    device: &ash::Device,
    cache: vk::PipelineCache,
    render_pass: vk::RenderPass,
    layout: vk::PipelineLayout,
) -> Result<vk::Pipeline, String> {
    let (vert, frag) = shader_pair(device, PICK_VERT, PICK_FRAG)?;

    let entry = c"main";
    let stages = [
        vk::PipelineShaderStageCreateInfo::default()
            .stage(vk::ShaderStageFlags::VERTEX)
            .module(vert)
            .name(entry),
        vk::PipelineShaderStageCreateInfo::default()
            .stage(vk::ShaderStageFlags::FRAGMENT)
            .module(frag)
            .name(entry),
    ];

    // The shared unit quad (`quad::QUAD_VERTICES`): three floats per vertex, of which the
    // shader reads the first two.
    let binding = vk::VertexInputBindingDescription::default()
        .binding(0)
        .stride(3 * std::mem::size_of::<f32>() as u32)
        .input_rate(vk::VertexInputRate::VERTEX);
    let attribute = vk::VertexInputAttributeDescription::default()
        .location(0)
        .binding(0)
        .format(vk::Format::R32G32_SFLOAT)
        .offset(0);
    let vertex_input = vk::PipelineVertexInputStateCreateInfo::default()
        .vertex_binding_descriptions(std::slice::from_ref(&binding))
        .vertex_attribute_descriptions(std::slice::from_ref(&attribute));
    let assembly = vk::PipelineInputAssemblyStateCreateInfo::default()
        .topology(vk::PrimitiveTopology::TRIANGLE_LIST);

    let dynamic_states = [vk::DynamicState::VIEWPORT, vk::DynamicState::SCISSOR];
    let dynamic = vk::PipelineDynamicStateCreateInfo::default().dynamic_states(&dynamic_states);
    let viewport_state =
        vk::PipelineViewportStateCreateInfo::default().viewport_count(1).scissor_count(1);

    let rasterization = vk::PipelineRasterizationStateCreateInfo::default()
        .polygon_mode(vk::PolygonMode::FILL)
        .cull_mode(vk::CullModeFlags::NONE)
        .front_face(vk::FrontFace::COUNTER_CLOCKWISE)
        .line_width(1.0);
    let multisample = vk::PipelineMultisampleStateCreateInfo::default()
        .rasterization_samples(vk::SampleCountFlags::TYPE_1);

    // No blend: the attachment is R32_UINT and integer attachments cannot blend. Write all
    // components (only R exists in the format).
    let blend_attachment = vk::PipelineColorBlendAttachmentState::default()
        .blend_enable(false)
        .color_write_mask(vk::ColorComponentFlags::RGBA);
    let blend = vk::PipelineColorBlendStateCreateInfo::default()
        .attachments(std::slice::from_ref(&blend_attachment));

    // The pass has no depth/stencil attachment, so this state is inert; provide a disabled one so
    // the pipeline is valid regardless.
    let depth_stencil = vk::PipelineDepthStencilStateCreateInfo::default()
        .depth_test_enable(false)
        .depth_write_enable(false)
        .stencil_test_enable(false);

    let info = vk::GraphicsPipelineCreateInfo::default()
        .stages(&stages)
        .vertex_input_state(&vertex_input)
        .input_assembly_state(&assembly)
        .viewport_state(&viewport_state)
        .rasterization_state(&rasterization)
        .multisample_state(&multisample)
        .depth_stencil_state(&depth_stencil)
        .color_blend_state(&blend)
        .dynamic_state(&dynamic)
        .layout(layout)
        .render_pass(render_pass)
        .subpass(0);

    // SAFETY: `cache`, `layout`, `render_pass`, `vert`, and `frag` belong to `device`;
    // shader modules are destroyed immediately after pipeline creation.
    let result = unsafe {
        let result = device.create_graphics_pipelines(cache, std::slice::from_ref(&info), None);
        device.destroy_shader_module(vert, None);
        device.destroy_shader_module(frag, None);
        result
    };
    result.map_err(|(_, e)| format!("pick create_graphics_pipelines {e:?}")).and_then(|pipelines| {
        pipelines
            .into_iter()
            .next()
            .ok_or_else(|| "pick create_graphics_pipelines returned no pipeline".to_string())
    })
}

fn spirv_words(spirv: &[u8]) -> Result<Vec<u32>, String> {
    if spirv.len() % 4 != 0 || spirv.len() < 20 {
        return Err(format!("{} bytes is not a SPIR-V module", spirv.len()));
    }
    let mut words = Vec::with_capacity(spirv.len() / 4);
    for chunk in spirv.chunks_exact(4) {
        if let Ok(arr) = <[u8; 4]>::try_from(chunk) {
            words.push(u32::from_le_bytes(arr));
        }
    }
    Ok(words)
}

fn shader_pair(
    device: &ash::Device,
    vert_spv: &[u8],
    frag_spv: &[u8],
) -> Result<(vk::ShaderModule, vk::ShaderModule), String> {
    let vert_words = spirv_words(vert_spv)?;
    let frag_words = spirv_words(frag_spv)?;
    let vert_info = vk::ShaderModuleCreateInfo::default().code(&vert_words);
    let frag_info = vk::ShaderModuleCreateInfo::default().code(&frag_words);
    // SAFETY: `vert_words` and `frag_words` hold valid aligned SPIR-V words for the calls.
    unsafe {
        let vert = device
            .create_shader_module(&vert_info, None)
            .map_err(|e| format!("pick create_shader_module {e:?}"))?;
        let frag = match device.create_shader_module(&frag_info, None) {
            Ok(m) => m,
            Err(e) => {
                device.destroy_shader_module(vert, None);
                return Err(format!("pick create_shader_module {e:?}"));
            }
        };
        Ok((vert, frag))
    }
}
