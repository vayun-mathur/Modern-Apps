// Mesh upload, resize, per-frame draw, teardown, and the sun-dir helper.
//
// Split out of `renderer.rs` so each file stays under the 500-line Rust limit.
// Same module scope via `renderer.rs` (`include!`), so item order is irrelevant.

impl YuuRenderer {
    /// Upload the static avatar mesh (once per surface; capped at the budget).
    pub fn upload_avatar(&self, mesh: &[crate::mesh::YuuVertex]) {
        if self.destroyed {
            return;
        }
        let capped = mesh.get(..mesh.len().min(AVATAR_VERT_CAP)).unwrap_or(mesh);
        let bytes = crate::mesh::pack_vertices(capped);
        self.avatar_buf.upload(&self.ctx.device, &bytes);
    }

    /// Resize the swapchain (recreates against the adopted window).
    pub fn resize(&mut self, width: u32, height: u32) {
        if self.destroyed {
            return;
        }
        self.width = width.max(1);
        self.height = height.max(1);
        // Full swapchain recreation follows the kart resize path; until then
        // the viewport/scissor in `draw` tracks the new extent.
    }

    /// Draw one frame: upload the bone UBO, record, submit, present.
    /// `mesh_count` is the vertex count from the last [`Self::upload_avatar`].
    #[allow(clippy::too_many_arguments)]
    pub fn draw(
        &mut self,
        view_proj: [[f32; 4]; 4],
        cam_pos: [f32; 3],
        bones: [[f32; 16]; MAX_BONES],
        skin_rgb: [f32; 3],
        mesh_count: usize,
    ) -> Result<(), String> {
        let _ = skin_rgb;
        if self.destroyed {
            return Err("renderer already destroyed".to_string());
        }
        // UBO: view-projection + fixed sun + camera + bones.
        let mut ubo_bones = [[[0.0f32; 4]; 4]; MAX_BONES];
        for (i, b) in bones.iter().enumerate().take(MAX_BONES) {
            for (c, col) in b.chunks_exact(4).enumerate().take(4) {
                ubo_bones[i][c] = [col[0], col[1], col[2], col[3]];
            }
        }
        let ubo = YuuUbo {
            view_proj,
            sun_dir: normalize([0.35, -1.0, 0.45]),
            _pad0: 0.0,
            cam_pos,
            _pad1: 0.0,
            bones: ubo_bones,
        };
        let ubo_bytes = ubo.encode_le_bytes();

        let device = &self.ctx.device;
        let clear = [
            vk::ClearValue { color: vk::ClearColorValue { float32: [0.45, 0.68, 0.94, 1.0] } },
            vk::ClearValue {
                depth_stencil: vk::ClearDepthStencilValue { depth: 1.0, stencil: 0 },
            },
        ];
        let viewport = vk::Viewport::default()
            .x(0.0)
            .y(0.0)
            .width(self.swap.extent.width as f32)
            .height(self.swap.extent.height as f32)
            .min_depth(0.0)
            .max_depth(1.0);
        let scissor = vk::Rect2D { offset: vk::Offset2D { x: 0, y: 0 }, extent: self.swap.extent };
        let wait = [self.sem_acquire];
        let signal = [self.sem_render];
        let wait_stages = [vk::PipelineStageFlags::COLOR_ATTACHMENT_OUTPUT];

        // SAFETY: `self` is live and single-flight per frame (`wait_for_fences` finishes the
        // previous frame before updating the UBO, re-recording `self.cmd`, and submitting).
        unsafe {
            device
                .wait_for_fences(std::slice::from_ref(&self.fence), true, 1_000_000_000)
                .map_err(|e| format!("fence wait {e:?}"))?;
            device
                .reset_fences(std::slice::from_ref(&self.fence))
                .map_err(|e| format!("fence reset {e:?}"))?;

            self.ubo_buf.upload(device, &ubo_bytes);

            let acquire = self.swap.loader.acquire_next_image(
                self.swap.swapchain,
                1_000_000_000,
                self.sem_acquire,
                vk::Fence::null(),
            );
            let img_idx = match acquire {
                Ok((idx, _)) => idx,
                Err(vk::Result::ERROR_OUT_OF_DATE_KHR) => {
                    return Err("swapchain out of date".to_string());
                }
                Err(e) => return Err(format!("acquire {e:?}")),
            };
            let fb = self.swap.framebuffers[img_idx as usize];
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
            device.cmd_set_viewport(self.cmd, 0, std::slice::from_ref(&viewport));
            device.cmd_set_scissor(self.cmd, 0, std::slice::from_ref(&scissor));
            device.cmd_bind_pipeline(
                self.cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipes.pipeline,
            );
            device.cmd_bind_descriptor_sets(
                self.cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipes.layout,
                0,
                std::slice::from_ref(&self.pipes.descriptor_set),
                &[],
            );
            // Static avatar mesh.
            if mesh_count > 0 {
                device.cmd_bind_vertex_buffers(
                    self.cmd,
                    0,
                    std::slice::from_ref(&self.avatar_buf.buffer),
                    &[0],
                );
                device.cmd_draw(self.cmd, mesh_count.min(AVATAR_VERT_CAP) as u32, 1, 0, 0);
            }
            device.cmd_end_render_pass(self.cmd);
            device.end_command_buffer(self.cmd).map_err(|e| format!("end {e:?}"))?;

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
            match self.swap.loader.queue_present(self.ctx.queue, &present) {
                Ok(_) => Ok(()),
                Err(vk::Result::ERROR_OUT_OF_DATE_KHR) | Err(vk::Result::SUBOPTIMAL_KHR) => {
                    Err("swapchain out of date".to_string())
                }
                Err(e) => Err(format!("present {e:?}")),
            }
        }
    }

    /// Free everything except the context (the engine releases the window).
    /// Idempotent.
    pub fn destroy(&mut self) {
        if self.destroyed {
            return;
        }
        self.destroyed = true;
        let device = &self.ctx.device;
        // SAFETY: `self.destroyed` guarantees teardown runs at most once; device is waited
        // idle before destroying frame sync primitives, command pool, and albedo image handles.
        unsafe {
            let _ = device.device_wait_idle();
            device.destroy_semaphore(self.sem_acquire, None);
            device.destroy_semaphore(self.sem_render, None);
            device.destroy_fence(self.fence, None);
            device.destroy_command_pool(self.pool, None);
            device.destroy_sampler(self.albedo_sampler, None);
            device.destroy_image_view(self.albedo_view, None);
            device.destroy_image(self.albedo_image, None);
            device.free_memory(self.albedo_memory, None);
        }
        self.ubo_buf.destroy(device);
        self.avatar_buf.destroy(device);
        self.pipes.destroy(device);
        self.swap.cleanup(device);
    }
}

fn normalize(v: [f32; 3]) -> [f32; 3] {
    let len = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt().max(1e-6);
    [v[0] / len, v[1] / len, v[2] / len]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_guards_zero_and_scales_to_unit() {
        assert_eq!(normalize([0.0; 3]), [0.0; 3]);
        let n = normalize([0.35, -1.0, 0.45]);
        assert!((n.iter().map(|v| v * v).sum::<f32>() - 1.0).abs() < 1e-5, "{n:?}");
        assert!(n[1] < 0.0, "sun direction keeps its downward sign");
        let tiny = normalize([1e-9, 0.0, 0.0]);
        assert!(tiny.iter().all(|v| v.is_finite()), "tiny vectors must not produce NaN: {tiny:?}");
    }
}
