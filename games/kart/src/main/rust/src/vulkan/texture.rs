//! Vulkan PBR texture atlas image, view, and sampler (`512 × 512` linear RGBA8).

use crate::pbr_atlas::ATLAS_SIZE;
use crate::vulkan::context::VulkanContext;
use ash::vk;

/// Owned Vulkan texture resources for the procedural PBR atlas (`binding = 1`).
pub struct AtlasTexture {
    /// Device image (`512 × 512`, `R8G8B8A8_UNORM`).
    pub image: vk::Image,
    /// Host-visible coherent backing memory.
    pub memory: vk::DeviceMemory,
    /// 2D image view.
    pub view: vk::ImageView,
    /// Linear clamped sampler.
    pub sampler: vk::Sampler,
}

impl AtlasTexture {
    /// Allocate, upload `pixels` (`ATLAS_SIZE * ATLAS_SIZE * 4` bytes), transition to
    /// `SHADER_READ_ONLY_OPTIMAL`, and create the view + sampler.
    pub fn new(ctx: &VulkanContext, pixels: &[u8]) -> Result<Self, String> {
        const EXPECTED: usize = ATLAS_SIZE * ATLAS_SIZE * 4;
        if pixels.len() != EXPECTED {
            return Err(format!("atlas: expected {EXPECTED} bytes, got {}", pixels.len()));
        }
        let device = &ctx.device;
        let img_info = vk::ImageCreateInfo::default()
            .image_type(vk::ImageType::TYPE_2D)
            .format(vk::Format::R8G8B8A8_UNORM)
            .extent(vk::Extent3D { width: ATLAS_SIZE as u32, height: ATLAS_SIZE as u32, depth: 1 })
            .mip_levels(1)
            .array_layers(1)
            .samples(vk::SampleCountFlags::TYPE_1)
            .tiling(vk::ImageTiling::LINEAR)
            .usage(vk::ImageUsageFlags::SAMPLED)
            .sharing_mode(vk::SharingMode::EXCLUSIVE)
            .initial_layout(vk::ImageLayout::PREINITIALIZED);
        let wanted = vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
        // SAFETY: `ctx` is a live `VulkanContext`; image, memory allocation, and binding satisfy
        // `mem_reqs` on `ctx.device`.
        let (image, memory) = unsafe {
            let image =
                device.create_image(&img_info, None).map_err(|e| format!("atlas img {e:?}"))?;
            let mem_reqs = device.get_image_memory_requirements(image);
            let mem_props = ctx.instance.get_physical_device_memory_properties(ctx.physical_device);
            let mem_type = (0..mem_props.memory_type_count)
                .find(|&i| {
                    (mem_reqs.memory_type_bits & (1 << i)) != 0
                        && mem_props
                            .memory_types
                            .get(i as usize)
                            .is_some_and(|t| t.property_flags.contains(wanted))
                })
                .ok_or_else(|| "atlas: no host-visible memory type".to_string())?;
            let memory = device
                .allocate_memory(
                    &vk::MemoryAllocateInfo::default()
                        .allocation_size(mem_reqs.size)
                        .memory_type_index(mem_type),
                    None,
                )
                .map_err(|e| format!("atlas alloc {e:?}"))?;
            device.bind_image_memory(image, memory, 0).map_err(|e| format!("atlas bind {e:?}"))?;
            (image, memory)
        };

        write_linear_image(device, image, memory, pixels)?;
        transition_to_shader_read(ctx, image)?;

        let view_info = vk::ImageViewCreateInfo::default()
            .image(image)
            .view_type(vk::ImageViewType::TYPE_2D)
            .format(vk::Format::R8G8B8A8_UNORM)
            .subresource_range(vk::ImageSubresourceRange {
                aspect_mask: vk::ImageAspectFlags::COLOR,
                base_mip_level: 0,
                level_count: 1,
                base_array_layer: 0,
                layer_count: 1,
            });
        let sampler_info = vk::SamplerCreateInfo::default()
            .mag_filter(vk::Filter::LINEAR)
            .min_filter(vk::Filter::LINEAR)
            .address_mode_u(vk::SamplerAddressMode::CLAMP_TO_EDGE)
            .address_mode_v(vk::SamplerAddressMode::CLAMP_TO_EDGE)
            .address_mode_w(vk::SamplerAddressMode::CLAMP_TO_EDGE);
        // SAFETY: `image` is a valid bound image on `device` in `SHADER_READ_ONLY_OPTIMAL`.
        let (view, sampler) = unsafe {
            let view = device
                .create_image_view(&view_info, None)
                .map_err(|e| format!("atlas view {e:?}"))?;
            let sampler = device
                .create_sampler(&sampler_info, None)
                .map_err(|e| format!("atlas sampler {e:?}"))?;
            (view, sampler)
        };
        Ok(Self { image, memory, view, sampler })
    }

    /// Free sampler, image view, image, and backing memory.
    pub fn destroy(&mut self, device: &ash::Device) {
        // SAFETY: All four handles were created on `device`; called once during
        // `KartRenderer::destroy` after `device_wait_idle`.
        unsafe {
            device.destroy_sampler(self.sampler, None);
            device.destroy_image_view(self.view, None);
            device.destroy_image(self.image, None);
            device.free_memory(self.memory, None);
        }
    }
}

fn write_linear_image(
    device: &ash::Device,
    image: vk::Image,
    memory: vk::DeviceMemory,
    pixels: &[u8],
) -> Result<(), String> {
    let row_bytes = ATLAS_SIZE * 4;
    let subresource = vk::ImageSubresource {
        aspect_mask: vk::ImageAspectFlags::COLOR,
        mip_level: 0,
        array_layer: 0,
    };
    // SAFETY: `image` is a live linear 2D color image bound to host-visible coherent `memory` on
    // `device`; `pixels` has `ATLAS_SIZE * row_bytes` bytes and `row_pitch >= row_bytes`.
    unsafe {
        let layout = device.get_image_subresource_layout(image, subresource);
        let row_pitch = layout.row_pitch as usize;
        if row_pitch < row_bytes {
            return Err(format!("atlas: row_pitch {row_pitch} < {row_bytes}"));
        }
        let base = device
            .map_memory(memory, 0, layout.size, vk::MemoryMapFlags::empty())
            .map_err(|e| format!("atlas map {e:?}"))?
            .cast::<u8>();
        let dst_base = base.add(layout.offset as usize);
        for (row, src_row) in pixels.chunks_exact(row_bytes).take(ATLAS_SIZE).enumerate() {
            std::ptr::copy_nonoverlapping(
                src_row.as_ptr(),
                dst_base.add(row * row_pitch),
                row_bytes,
            );
        }
        device.unmap_memory(memory);
    }
    Ok(())
}

fn transition_to_shader_read(ctx: &VulkanContext, image: vk::Image) -> Result<(), String> {
    let device = &ctx.device;
    let pool_info = vk::CommandPoolCreateInfo::default()
        .queue_family_index(ctx.queue_family_index)
        .flags(vk::CommandPoolCreateFlags::TRANSIENT);
    let barrier = vk::ImageMemoryBarrier::default()
        .old_layout(vk::ImageLayout::PREINITIALIZED)
        .new_layout(vk::ImageLayout::SHADER_READ_ONLY_OPTIMAL)
        .src_access_mask(vk::AccessFlags::HOST_WRITE)
        .dst_access_mask(vk::AccessFlags::SHADER_READ)
        .image(image)
        .subresource_range(vk::ImageSubresourceRange {
            aspect_mask: vk::ImageAspectFlags::COLOR,
            base_mip_level: 0,
            level_count: 1,
            base_array_layer: 0,
            layer_count: 1,
        });
    // SAFETY: `ctx` is a live `VulkanContext` on the render thread; the transient command buffer
    // is waited on via `fence` before freeing the command buffer, pool, and fence.
    unsafe {
        let pool = device
            .create_command_pool(&pool_info, None)
            .map_err(|e| format!("atlas pool {e:?}"))?;
        let cmds = device
            .allocate_command_buffers(
                &vk::CommandBufferAllocateInfo::default()
                    .command_pool(pool)
                    .level(vk::CommandBufferLevel::PRIMARY)
                    .command_buffer_count(1),
            )
            .map_err(|e| format!("atlas cmd {e:?}"))?;
        let Some(&cmd) = cmds.first() else {
            device.destroy_command_pool(pool, None);
            return Err("atlas: no command buffer".into());
        };
        device
            .begin_command_buffer(
                cmd,
                &vk::CommandBufferBeginInfo::default()
                    .flags(vk::CommandBufferUsageFlags::ONE_TIME_SUBMIT),
            )
            .map_err(|e| format!("atlas begin {e:?}"))?;
        device.cmd_pipeline_barrier(
            cmd,
            vk::PipelineStageFlags::HOST,
            vk::PipelineStageFlags::FRAGMENT_SHADER,
            vk::DependencyFlags::empty(),
            &[],
            &[],
            std::slice::from_ref(&barrier),
        );
        device.end_command_buffer(cmd).map_err(|e| format!("atlas end {e:?}"))?;
        let fence = device
            .create_fence(&vk::FenceCreateInfo::default(), None)
            .map_err(|e| format!("atlas fence {e:?}"))?;
        device
            .queue_submit(
                ctx.queue,
                std::slice::from_ref(
                    &vk::SubmitInfo::default().command_buffers(std::slice::from_ref(&cmd)),
                ),
                fence,
            )
            .map_err(|e| format!("atlas submit {e:?}"))?;
        device
            .wait_for_fences(std::slice::from_ref(&fence), true, 1_000_000_000)
            .map_err(|e| format!("atlas wait {e:?}"))?;
        device.destroy_fence(fence, None);
        device.free_command_buffers(pool, &[cmd]);
        device.destroy_command_pool(pool, None);
    }
    Ok(())
}
