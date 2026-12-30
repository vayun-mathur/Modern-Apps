//! Frame renderer: command pool, per-frame fences, UBO + mesh upload, draw.
//!
//! One in-flight frame at a time (the render thread ticks at 60 Hz and waits
//! on the fence before re-recording, so no frame ever overtakes another).
//! The track mesh uploads once per race; karts/shells/boxes re-upload every
//! frame from [`crate::race`] transforms. View-projection comes from the
//! chase camera with the surface pre-rotation prepended.
use crate::mesh::KartVertex;
use crate::pbr_atlas;
use crate::split_screen::{ViewportPass, ViewportRect, MAX_SPLIT_PLAYERS, SPLIT_BG_COLOR};
use crate::vulkan::buffers::{AllocatedBuffer, KartUbo, KartVkVertex};
use crate::vulkan::context::VulkanContext;
use crate::vulkan::pipeline::Pipelines;
use crate::vulkan::swapchain::Swapchain;
use crate::vulkan::texture::AtlasTexture;
use ash::vk;
use std::mem;

/// Static track mesh budget: circuits with ramps/mag rails/zones/props stay comfortably under 192k verts.
const TRACK_VERT_CAP: usize = 196_608;
/// Dynamic mesh budget per frame: skybox + 8 glTF/procedural karts + shadows + 512 particles + items.
const DYNAMIC_VERT_CAP: usize = 65_536;

/// Everything needed to draw one frame.
pub struct KartRenderer {
    /// Vulkan context (owns instance/device/surface).
    pub ctx: VulkanContext,
    /// Swapchain + depth + render pass + framebuffers.
    pub swap: Swapchain,
    /// Procedural 512×512 PBR texture atlas (`binding 1`).
    pub atlas: AtlasTexture,
    /// Graphics pipelines (opaque + alpha) & UBO/sampler descriptor sets.
    pub pipes: Pipelines,
    /// Static track vertex buffer (re-uploaded per race).
    pub track_buf: AllocatedBuffer,
    /// Per-frame dynamic vertex buffer (karts, shells, boxes).
    pub dyn_buf: AllocatedBuffer,
    /// Per-viewport uniform buffers (up to 4 split-screen cameras).
    pub ubo_bufs: Vec<AllocatedBuffer>,
    /// Command pool (graphics family).
    pub pool: vk::CommandPool,
    /// One reusable command buffer.
    pub cmd: vk::CommandBuffer,
    /// Frame fence (signalled when the GPU finishes the frame).
    pub fence: vk::Fence,
    /// Image-acquired + render-finished semaphores.
    pub sem_acquire: vk::Semaphore,
    /// Image-acquired + render-finished semaphores.
    pub sem_render: vk::Semaphore,
    /// Current surface width.
    pub width: u32,
    /// Current surface height.
    pub height: u32,
    /// True once [`Self::destroy`] ran (idempotence guard for `Drop`).
    destroyed: bool,
}

impl KartRenderer {
    /// Create from a live Vulkan context at `width` x `height`. Fails cleanly.
    pub fn new(ctx: VulkanContext, width: u32, height: u32) -> Result<Self, String> {
        let swap = Swapchain::new(&ctx, width, height)?;
        let ubo_size = mem::size_of::<KartUbo>() as u64;
        let mut ubo_bufs = Vec::with_capacity(MAX_SPLIT_PLAYERS);
        for _ in 0..MAX_SPLIT_PLAYERS {
            ubo_bufs.push(AllocatedBuffer::new(
                &ctx.instance,
                &ctx.device,
                ctx.physical_device,
                ubo_size,
                vk::BufferUsageFlags::UNIFORM_BUFFER,
            )?);
        }
        let ubo_handles: Vec<vk::Buffer> = ubo_bufs.iter().map(|b| b.buffer).collect();
        let atlas_pixels = pbr_atlas::generate_pbr_atlas();
        let atlas = AtlasTexture::new(&ctx, &atlas_pixels)?;
        let pipes = Pipelines::new(
            &ctx.device,
            swap.render_pass,
            &ubo_handles,
            ubo_size,
            atlas.sampler,
            atlas.view,
        )?;
        let vert_size = (mem::size_of::<KartVkVertex>() * TRACK_VERT_CAP) as u64;
        let track_buf = AllocatedBuffer::new(
            &ctx.instance,
            &ctx.device,
            ctx.physical_device,
            vert_size,
            vk::BufferUsageFlags::VERTEX_BUFFER,
        )?;
        let dyn_size = (mem::size_of::<KartVkVertex>() * DYNAMIC_VERT_CAP) as u64;
        let dyn_buf = AllocatedBuffer::new(
            &ctx.instance,
            &ctx.device,
            ctx.physical_device,
            dyn_size,
            vk::BufferUsageFlags::VERTEX_BUFFER,
        )?;
        let pool_info = vk::CommandPoolCreateInfo::default()
            .queue_family_index(ctx.queue_family_index)
            .flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER);
        // SAFETY: `ctx.device` is a live Vulkan logical device on the render thread.
        let (pool, cmd, fence, sem_acquire, sem_render) = unsafe {
            let pool = ctx
                .device
                .create_command_pool(&pool_info, None)
                .map_err(|e| format!("pool {e:?}"))?;
            let alloc_info = vk::CommandBufferAllocateInfo::default()
                .command_pool(pool)
                .level(vk::CommandBufferLevel::PRIMARY)
                .command_buffer_count(1);
            let cmds = ctx
                .device
                .allocate_command_buffers(&alloc_info)
                .map_err(|e| format!("cmd {e:?}"))?;
            let cmd = cmds.first().copied().ok_or_else(|| "cmd: empty allocation".to_string())?;
            let fence = ctx
                .device
                .create_fence(
                    &vk::FenceCreateInfo::default().flags(vk::FenceCreateFlags::SIGNALED),
                    None,
                )
                .map_err(|e| format!("fence {e:?}"))?;
            let sem_acquire = ctx
                .device
                .create_semaphore(&vk::SemaphoreCreateInfo::default(), None)
                .map_err(|e| format!("sem {e:?}"))?;
            let sem_render = ctx
                .device
                .create_semaphore(&vk::SemaphoreCreateInfo::default(), None)
                .map_err(|e| format!("sem {e:?}"))?;
            (pool, cmd, fence, sem_acquire, sem_render)
        };
        let width = swap.extent.width;
        let height = swap.extent.height;
        Ok(Self {
            ctx,
            swap,
            atlas,
            pipes,
            track_buf,
            dyn_buf,
            ubo_bufs,
            pool,
            cmd,
            fence,
            sem_acquire,
            sem_render,
            width,
            height,
            destroyed: false,
        })
    }

    /// Upload the static track mesh (once per race; capped at the budget).
    pub fn upload_track(&self, mesh: &[KartVertex]) {
        let n = mesh.len().min(TRACK_VERT_CAP);
        let bytes = crate::renderer::pack_vertices_le(mesh.get(..n).unwrap_or(&[]));
        self.track_buf.upload(&self.ctx.device, &bytes);
        // Remember the count via the buffer's user: stored alongside the UBO
        // update below (see draw: track_count is passed per frame).
    }

    /// Draw one single-camera frame (delegates to [`Self::draw_views`]).
    #[allow(clippy::too_many_arguments)]
    pub fn draw(
        &mut self,
        view_proj: [[f32; 4]; 4],
        cam_pos: [f32; 3],
        sky_color: [f32; 3],
        track_count: usize,
        dynamic: &[KartVertex],
    ) -> Result<(), String> {
        let pass = ViewportPass {
            rect: ViewportRect {
                x: 0,
                y: 0,
                width: self.swap.extent.width.max(1),
                height: self.swap.extent.height.max(1),
                seat: 0,
            },
            view_proj,
            cam_pos,
            time: 0.0,
            underwater: 0.0,
        };
        self.draw_views(&[pass], sky_color, track_count, dynamic, dynamic.len())
    }

    /// Draw 1–4 split-screen viewports inside one render pass (opaque + alpha shadows/particles).
    pub fn draw_views(
        &mut self,
        passes: &[ViewportPass],
        sky_color: [f32; 3],
        track_count: usize,
        dynamic: &[KartVertex],
        opaque_count: usize,
    ) -> Result<(), String> {
        if passes.is_empty() {
            return Ok(());
        }
        let device = &self.ctx.device;
        // SAFETY: `self.fence` is a live fence on `device`; waiting ensures the previous frame's
        // buffers and command buffer are idle before re-uploading or re-recording.
        unsafe {
            device
                .wait_for_fences(std::slice::from_ref(&self.fence), true, 1_000_000_000)
                .map_err(|e| format!("fence wait {e:?}"))?;
            device
                .reset_fences(std::slice::from_ref(&self.fence))
                .map_err(|e| format!("fence reset {e:?}"))?;
        }

        let sun_dir = normalize([0.35, -1.0, 0.45]);
        let view_count = passes.len().min(self.ubo_bufs.len());
        for (pass, ubo_buf) in passes.iter().zip(self.ubo_bufs.iter()).take(view_count) {
            let ubo = KartUbo {
                view_proj: pass.view_proj,
                sun_dir,
                time: pass.time,
                cam_pos: pass.cam_pos,
                underwater: pass.underwater,
                sky_color,
                fog_density: 0.0036,
            };
            ubo_buf.upload(device, &ubo.to_le_bytes());
        }
        let n = dynamic.len().min(DYNAMIC_VERT_CAP);
        let opq = opaque_count.min(n);
        let alpha_n = n.saturating_sub(opq);
        let dyn_bytes = crate::renderer::pack_vertices_le(dynamic.get(..n).unwrap_or(&[]));
        self.dyn_buf.upload(device, &dyn_bytes);

        let bg = if view_count > 1 { SPLIT_BG_COLOR } else { sky_color };
        let clear = [
            vk::ClearValue { color: vk::ClearColorValue { float32: [bg[0], bg[1], bg[2], 1.0] } },
            vk::ClearValue { depth_stencil: vk::ClearDepthStencilValue { depth: 1.0, stencil: 0 } },
        ];
        // SAFETY: All swapchain, pipeline, buffer, descriptor, command-buffer, semaphore, and
        // fence handles belong to `device`, and the fence wait above guarantees exclusive use.
        unsafe {
            let (img_idx, _) = self
                .swap
                .loader
                .acquire_next_image(
                    self.swap.swapchain,
                    1_000_000_000,
                    self.sem_acquire,
                    vk::Fence::null(),
                )
                .map_err(|e| format!("acquire {e:?}"))?;
            let fb = *self
                .swap
                .framebuffers
                .get(img_idx as usize)
                .ok_or_else(|| format!("invalid swapchain image index {img_idx}"))?;
            device
                .reset_command_buffer(self.cmd, vk::CommandBufferResetFlags::empty())
                .map_err(|e| format!("reset cmd {e:?}"))?;
            let begin = vk::CommandBufferBeginInfo::default();
            device.begin_command_buffer(self.cmd, &begin).map_err(|e| format!("begin {e:?}"))?;
            let rp = vk::RenderPassBeginInfo::default()
                .render_pass(self.swap.render_pass)
                .framebuffer(fb)
                .render_area(vk::Rect2D {
                    offset: vk::Offset2D { x: 0, y: 0 },
                    extent: self.swap.extent,
                })
                .clear_values(&clear);
            device.cmd_begin_render_pass(self.cmd, &rp, vk::SubpassContents::INLINE);
            device.cmd_bind_pipeline(
                self.cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipes.pipeline,
            );

            for (pass, desc_set) in
                passes.iter().zip(self.pipes.descriptor_sets.iter()).take(view_count)
            {
                let rect = pass.rect;
                let scissor = vk::Rect2D {
                    offset: vk::Offset2D { x: rect.x as i32, y: rect.y as i32 },
                    extent: vk::Extent2D { width: rect.width.max(1), height: rect.height.max(1) },
                };
                if view_count > 1 {
                    let clear_atts = [
                        vk::ClearAttachment {
                            aspect_mask: vk::ImageAspectFlags::COLOR,
                            color_attachment: 0,
                            clear_value: vk::ClearValue {
                                color: vk::ClearColorValue {
                                    float32: [sky_color[0], sky_color[1], sky_color[2], 1.0],
                                },
                            },
                        },
                        vk::ClearAttachment {
                            aspect_mask: vk::ImageAspectFlags::DEPTH,
                            color_attachment: 0,
                            clear_value: vk::ClearValue {
                                depth_stencil: vk::ClearDepthStencilValue {
                                    depth: 1.0,
                                    stencil: 0,
                                },
                            },
                        },
                    ];
                    let clear_rect =
                        vk::ClearRect { rect: scissor, base_array_layer: 0, layer_count: 1 };
                    device.cmd_clear_attachments(
                        self.cmd,
                        &clear_atts,
                        std::slice::from_ref(&clear_rect),
                    );
                }
                let viewport = vk::Viewport::default()
                    .x(rect.x as f32)
                    .y(rect.y as f32)
                    .width(rect.width.max(1) as f32)
                    .height(rect.height.max(1) as f32)
                    .min_depth(0.0)
                    .max_depth(1.0);
                device.cmd_set_viewport(self.cmd, 0, std::slice::from_ref(&viewport));
                device.cmd_set_scissor(self.cmd, 0, std::slice::from_ref(&scissor));
                device.cmd_bind_descriptor_sets(
                    self.cmd,
                    vk::PipelineBindPoint::GRAPHICS,
                    self.pipes.layout,
                    0,
                    std::slice::from_ref(desc_set),
                    &[],
                );
                device.cmd_bind_pipeline(
                    self.cmd,
                    vk::PipelineBindPoint::GRAPHICS,
                    self.pipes.pipeline,
                );
                if track_count > 0 {
                    device.cmd_bind_vertex_buffers(
                        self.cmd,
                        0,
                        std::slice::from_ref(&self.track_buf.buffer),
                        &[0],
                    );
                    device.cmd_draw(self.cmd, track_count.min(TRACK_VERT_CAP) as u32, 1, 0, 0);
                }
                if opq > 0 {
                    device.cmd_bind_vertex_buffers(
                        self.cmd,
                        0,
                        std::slice::from_ref(&self.dyn_buf.buffer),
                        &[0],
                    );
                    device.cmd_draw(self.cmd, opq as u32, 1, 0, 0);
                }
                if alpha_n > 0 {
                    device.cmd_bind_pipeline(
                        self.cmd,
                        vk::PipelineBindPoint::GRAPHICS,
                        self.pipes.alpha_pipeline,
                    );
                    device.cmd_bind_vertex_buffers(
                        self.cmd,
                        0,
                        std::slice::from_ref(&self.dyn_buf.buffer),
                        &[0],
                    );
                    device.cmd_draw(self.cmd, alpha_n as u32, 1, opq as u32, 0);
                }
            }
            device.cmd_end_render_pass(self.cmd);
            device.end_command_buffer(self.cmd).map_err(|e| format!("end {e:?}"))?;

            let wait = [self.sem_acquire];
            let signal = [self.sem_render];
            let wait_stages = [vk::PipelineStageFlags::COLOR_ATTACHMENT_OUTPUT];
            let submit = vk::SubmitInfo::default()
                .wait_semaphores(&wait)
                .wait_dst_stage_mask(&wait_stages)
                .command_buffers(std::slice::from_ref(&self.cmd))
                .signal_semaphores(&signal);
            device
                .queue_submit(self.ctx.queue, std::slice::from_ref(&submit), self.fence)
                .map_err(|e| format!("submit {e:?}"))?;
            let present = vk::PresentInfoKHR::default()
                .wait_semaphores(&signal)
                .swapchains(std::slice::from_ref(&self.swap.swapchain))
                .image_indices(std::slice::from_ref(&img_idx));
            self.swap
                .loader
                .queue_present(self.ctx.queue, &present)
                .map_err(|e| format!("present {e:?}"))?;
        }
        Ok(())
    }

    /// Free everything except the context (the engine releases the window). Idempotent.
    pub fn destroy(&mut self) {
        if self.destroyed {
            return;
        }
        self.destroyed = true;
        let device = &self.ctx.device;
        // SAFETY: `device` owns all synchronization and command-pool handles; `device_wait_idle`
        // finishes all in-flight GPU work before freeing child resources, and `destroyed` guards
        // against double-free.
        unsafe {
            let _ = device.device_wait_idle();
            device.destroy_semaphore(self.sem_acquire, None);
            device.destroy_semaphore(self.sem_render, None);
            device.destroy_fence(self.fence, None);
            device.destroy_command_pool(self.pool, None);
        }
        for ubo in &mut self.ubo_bufs {
            ubo.destroy(device);
        }
        self.dyn_buf.destroy(device);
        self.track_buf.destroy(device);
        self.pipes.destroy(device);
        self.atlas.destroy(device);
        self.swap.cleanup(device);
    }
}

impl Drop for KartRenderer {
    fn drop(&mut self) {
        self.destroy();
    }
}

fn normalize(v: [f32; 3]) -> [f32; 3] {
    let len = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt().max(1e-6);
    [v[0] / len, v[1] / len, v[2] / len]
}

#[cfg(test)]
mod renderer_tests;
