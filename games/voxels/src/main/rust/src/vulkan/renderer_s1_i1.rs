fn f32x4_bytes(v: [f32; 4]) -> [u8; 16] {
    let mut out = [0u8; 16];
    for (dst, f) in out.chunks_exact_mut(4).zip(v) {
        dst.copy_from_slice(&f.to_ne_bytes());
    }
    out
}

impl VulkanRenderer {
    /// Queued section meshes whose chunk lies within `r` chunks of (`cx`, `cz`).
    pub fn queued_near(&self, cx: i32, cz: i32, r: i32) -> usize {
        self.queued_meshes.keys().filter(|k| (k.0 - cx).abs() <= r && (k.2 - cz).abs() <= r).count()
    }
    /// Records and submits one frame.
    pub fn draw_frame(
        &mut self,
        cx: i32,
        cz: i32,
        upload_budget: usize,
    ) -> Result<bool, String> {
        if self.suspended {
            return Ok(false);
        }
        let device = self.ctx.device.clone();
        let fence = self.in_flight_fences[self.current_frame];
        let ts_base = (self.current_frame * 5) as u32;
        // Wait, but only reset the fence once an image was actually acquired: resetting it and then
        // bailing out on OUT_OF_DATE left a fence nothing would ever signal, and the next frame on
        // this slot waited on it forever.
        // SAFETY: `fence` and `self.query_pool` belong to `device` and are live; reading this
        // slot's query results happens immediately after its in-flight fence signals.
        unsafe {
            device
                .wait_for_fences(std::slice::from_ref(&fence), true, u64::MAX)
                .map_err(|e| format!("wait {e:?}"))?;
            if self.ts_written[self.current_frame] && self.ts_period > 0.0 {
                let mut ts = [0u64; 5];
                if device
                    .get_query_pool_results(
                        self.query_pool,
                        ts_base,
                        &mut ts,
                        vk::QueryResultFlags::TYPE_64,
                    )
                    .is_ok()
                {
                    let ms = |a: u64, b: u64| {
                        (b.wrapping_sub(a) as f64 * self.ts_period as f64 / 1_000_000.0) as f32
                    };
                    self.pass_ms =
                        [ms(ts[0], ts[1]), ms(ts[1], ts[2]), ms(ts[2], ts[3]), ms(ts[3], ts[4])];
                }
            }
        }
        self.drawn_sections = 0;
        let frustum = frustum_planes(Mat4::from_cols_array_2d(&self.ubo_data.view_proj));
        // SAFETY: Swapchain and sync primitives are live on `device`; the fence is reset only
        // after `acquire_next_image` succeeds so a bail-out never strands the slot unsignaled.
        let image_index = match unsafe {
            let acq = self.swapchain.loader.acquire_next_image(
                self.swapchain.swapchain,
                u64::MAX,
                self.image_available[self.current_frame],
                vk::Fence::null(),
            );
            if acq.is_ok() {
                device
                    .reset_fences(std::slice::from_ref(&fence))
                    .map_err(|e| format!("reset {e:?}"))?;
            }
            acq
        } {
            Ok((idx, _)) => idx,
            Err(vk::Result::ERROR_OUT_OF_DATE_KHR) => {
                if self.width > 0 && self.height > 0 {
                    self.resize(self.width, self.height)?;
                }
                return Ok(false);
            }
            Err(e) => return Err(format!("acquire {e:?}")),
        };
        self.process_pending_uploads(cx, cz, upload_budget)?;
        let cmd = self.command_buffers[image_index as usize];
        let begin_info = vk::CommandBufferBeginInfo::default()
            .flags(vk::CommandBufferUsageFlags::ONE_TIME_SUBMIT);
        // SAFETY: Every pipeline, render pass, framebuffer, descriptor set, query pool, and buffer
        // bound below belongs to `device` and remains alive until the frame fence completes.
        unsafe {
            device.begin_command_buffer(cmd, &begin_info).map_err(|e| format!("begin {e:?}"))?;
            device.cmd_reset_query_pool(cmd, self.query_pool, ts_base, 5);
            device.cmd_write_timestamp(
                cmd,
                vk::PipelineStageFlags::TOP_OF_PIPE,
                self.query_pool,
                ts_base,
            );
            // --- Shadow pass: render terrain depth from the sun into the shadow map. ---
            let sdim = crate::vulkan::shadow::SHADOW_DIM;
            let shadow_clear = vk::ClearValue {
                depth_stencil: vk::ClearDepthStencilValue { depth: 1.0, stencil: 0 },
            };
            let shadow_begin = vk::RenderPassBeginInfo::default()
                .render_pass(self.shadow.render_pass)
                .framebuffer(self.shadow.framebuffer)
                .render_area(vk::Rect2D {
                    offset: vk::Offset2D { x: 0, y: 0 },
                    extent: vk::Extent2D { width: sdim, height: sdim },
                })
                .clear_values(std::slice::from_ref(&shadow_clear));
            device.cmd_begin_render_pass(cmd, &shadow_begin, vk::SubpassContents::INLINE);
            let svp = vk::Viewport::default()
                .x(0.0)
                .y(0.0)
                .width(sdim as f32)
                .height(sdim as f32)
                .min_depth(0.0)
                .max_depth(1.0);
            let ssc = vk::Rect2D::default().extent(vk::Extent2D { width: sdim, height: sdim });
            device.cmd_set_viewport(cmd, 0, std::slice::from_ref(&svp));
            device.cmd_set_scissor(cmd, 0, std::slice::from_ref(&ssc));
            device.cmd_bind_descriptor_sets(
                cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipelines.layout,
                0,
                std::slice::from_ref(&self.pipelines.descriptor_set),
                &[],
            );
            device.cmd_bind_pipeline(
                cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipelines.shadow_pipeline,
            );
            {
                // Cull to the sun's orthographic shadow box (±90m), not a wide 160m circle: the box is
                // all the shadow map can hold, so anything outside it was being drawn only to be clipped.
                let light_frustum =
                    frustum_planes(Mat4::from_cols_array_2d(&self.ubo_data.light_view_proj));
                for ((cx, sec_y, cz), gpu_mesh) in self.gpu_meshes.iter() {
                    if gpu_mesh.index_count == 0 {
                        continue;
                    }
                    let mn = Vec3::new(*cx as f32 * 16.0, *sec_y as f32 * 16.0, *cz as f32 * 16.0);
                    if !aabb_in_frustum(&light_frustum, mn, mn + Vec3::splat(16.0)) {
                        continue;
                    }
                    let offs = [0u64];
                    device.cmd_bind_vertex_buffers(
                        cmd,
                        0,
                        std::slice::from_ref(&gpu_mesh.vertex_buffer.buffer),
                        &offs,
                    );
                    device.cmd_bind_index_buffer(
                        cmd,
                        gpu_mesh.index_buffer.buffer,
                        0,
                        vk::IndexType::UINT32,
                    );
                    device.cmd_draw_indexed(cmd, gpu_mesh.index_count, 1, 0, 0, 0);
                }
            }
            device.cmd_end_render_pass(cmd);
            device.cmd_write_timestamp(
                cmd,
                vk::PipelineStageFlags::BOTTOM_OF_PIPE,
                self.query_pool,
                ts_base + 1,
            ); // shadow done
            let ext = self.swapchain.extent;
            let hdr_clear = vk::ClearValue {
                color: vk::ClearColorValue {
                    float32: [
                        self.ubo_data.fog_color[0] * self.ubo_data.day_factor,
                        self.ubo_data.fog_color[1] * self.ubo_data.day_factor,
                        self.ubo_data.fog_color[2] * self.ubo_data.day_factor + 0.05,
                        1.0,
                    ],
                },
            };
            let depth_clear = vk::ClearValue {
                depth_stencil: vk::ClearDepthStencilValue { depth: 1.0, stencil: 0 },
            };
            let main_clears = [hdr_clear, depth_clear];
            // --- Main pass: render the world into the HDR offscreen target (linear HDR). ---
            let main_begin = vk::RenderPassBeginInfo::default()
                .render_pass(self.postfx.main_rp)
                .framebuffer(self.postfx.main_fb)
                .render_area(vk::Rect2D { offset: vk::Offset2D { x: 0, y: 0 }, extent: ext })
                .clear_values(&main_clears);
            device.cmd_begin_render_pass(cmd, &main_begin, vk::SubpassContents::INLINE);
            let viewport = vk::Viewport::default()
                .x(0.0)
                .y(0.0)
                .width(ext.width as f32)
                .height(ext.height as f32)
                .min_depth(0.0)
                .max_depth(1.0);
            let scissor = vk::Rect2D::default().extent(ext);
            device.cmd_set_viewport(cmd, 0, std::slice::from_ref(&viewport));
            device.cmd_set_scissor(cmd, 0, std::slice::from_ref(&scissor));
            device.cmd_bind_descriptor_sets(
                cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipelines.layout,
                0,
                std::slice::from_ref(&self.pipelines.descriptor_set),
                &[],
            );
            device.cmd_bind_pipeline(cmd, vk::PipelineBindPoint::GRAPHICS, self.pipelines.pipeline);
            for ((cx, sec_y, cz), gpu_mesh) in self.gpu_meshes.iter() {
                if gpu_mesh.index_count == 0 {
                    continue;
                }
                let mn = Vec3::new(*cx as f32 * 16.0, *sec_y as f32 * 16.0, *cz as f32 * 16.0);
                if !aabb_in_frustum(&frustum, mn, mn + Vec3::splat(16.0)) {
                    continue;
                }
                self.drawn_sections += 1;
                let offsets = [0u64];
                device.cmd_bind_vertex_buffers(
                    cmd,
                    0,
                    std::slice::from_ref(&gpu_mesh.vertex_buffer.buffer),
                    &offsets,
                );
                device.cmd_bind_index_buffer(
                    cmd,
                    gpu_mesh.index_buffer.buffer,
                    0,
                    vk::IndexType::UINT32,
                );
                device.cmd_draw_indexed(cmd, gpu_mesh.index_count, 1, 0, 0, 0);
            }
            // Mobs (opaque, depth-tested) using the entity atlas.
            if self.entity_index_count > 0 {
                device.cmd_bind_pipeline(
                    cmd,
                    vk::PipelineBindPoint::GRAPHICS,
                    self.pipelines.entity_pipeline,
                );
                let offs = [0u64];
                device.cmd_bind_vertex_buffers(
                    cmd,
                    0,
                    std::slice::from_ref(&self.entity_vbuf.buffer),
                    &offs,
                );
                device.cmd_bind_index_buffer(
                    cmd,
                    self.entity_ibuf.buffer,
                    0,
                    vk::IndexType::UINT32,
                );
                device.cmd_draw_indexed(cmd, self.entity_index_count, 1, 0, 0, 0);
            }
            // Sky + volumetric clouds only in the overworld; Nether/End use the flat fog clear colour.
            if self.dim == 0 {
                device.cmd_bind_pipeline(
                    cmd,
                    vk::PipelineBindPoint::GRAPHICS,
                    self.pipelines.sky_pipeline,
                );
                device.cmd_draw(cmd, 3, 1, 0, 0);
                device.cmd_bind_pipeline(
                    cmd,
                    vk::PipelineBindPoint::GRAPHICS,
                    self.pipelines.cloud_pipeline,
                );
                device.cmd_draw(cmd, 3, 1, 0, 0);
            }
            device.cmd_bind_pipeline(
                cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipelines.water_pipeline,
            );
            for ((cx, sec_y, cz), gpu_mesh) in self.gpu_meshes.iter() {
                if gpu_mesh.water_index_count == 0 {
                    continue;
                }
                let mn = Vec3::new(*cx as f32 * 16.0, *sec_y as f32 * 16.0, *cz as f32 * 16.0);
                if !aabb_in_frustum(&frustum, mn, mn + Vec3::splat(16.0)) {
                    continue;
                }
                if let (Some(wvb), Some(wib)) =
                    (&gpu_mesh.water_vertex_buffer, &gpu_mesh.water_index_buffer)
                {
                    let offsets = [0u64];
                    device.cmd_bind_vertex_buffers(
                        cmd,
                        0,
                        std::slice::from_ref(&wvb.buffer),
                        &offsets,
                    );
                    device.cmd_bind_index_buffer(cmd, wib.buffer, 0, vk::IndexType::UINT32);
                    device.cmd_draw_indexed(cmd, gpu_mesh.water_index_count, 1, 0, 0, 0);
                }
            }
            device.cmd_end_render_pass(cmd);
            device.cmd_write_timestamp(
                cmd,
                vk::PipelineStageFlags::BOTTOM_OF_PIPE,
                self.query_pool,
                ts_base + 2,
            ); // main (terrain+sky+water) done

            // --- Bloom: bright-pass then separable blur, at half resolution. ---
            let bext = self.postfx.bloom_extent;
            let bvp = vk::Viewport::default()
                .x(0.0)
                .y(0.0)
                .width(bext.width as f32)
                .height(bext.height as f32)
                .min_depth(0.0)
                .max_depth(1.0);
            let bsc = vk::Rect2D::default().extent(bext);
            let zero_clear =
                vk::ClearValue { color: vk::ClearColorValue { float32: [0.0, 0.0, 0.0, 1.0] } };
            let post_layout = self.pipelines.post_layout;
            let post_rp = self.postfx.post_rp;
            let post_pass = |fb: vk::Framebuffer,
                             pipe: vk::Pipeline,
                             dset: vk::DescriptorSet,
                             pc: [f32; 4]| {
                let bg = vk::RenderPassBeginInfo::default()
                    .render_pass(post_rp)
                    .framebuffer(fb)
                    .render_area(vk::Rect2D { offset: vk::Offset2D { x: 0, y: 0 }, extent: bext })
                    .clear_values(std::slice::from_ref(&zero_clear));
                device.cmd_begin_render_pass(cmd, &bg, vk::SubpassContents::INLINE);
                device.cmd_set_viewport(cmd, 0, std::slice::from_ref(&bvp));
                device.cmd_set_scissor(cmd, 0, std::slice::from_ref(&bsc));
                device.cmd_bind_pipeline(cmd, vk::PipelineBindPoint::GRAPHICS, pipe);
                device.cmd_bind_descriptor_sets(
                    cmd,
                    vk::PipelineBindPoint::GRAPHICS,
                    post_layout,
                    0,
                    std::slice::from_ref(&dset),
                    &[],
                );
                let bytes = f32x4_bytes(pc);
                device.cmd_push_constants(
                    cmd,
                    post_layout,
                    vk::ShaderStageFlags::FRAGMENT,
                    0,
                    &bytes,
                );
                device.cmd_draw(cmd, 3, 1, 0, 0);
                device.cmd_end_render_pass(cmd);
            };
            let (bw, bh) = (bext.width as f32, bext.height as f32);
            post_pass(
                self.postfx.bloom_a_fb,
                self.pipelines.bright_pipeline,
                self.postfx.bright_set,
                [0.0, 0.0, 0.0, 0.0],
            );
            post_pass(
                self.postfx.bloom_b_fb,
                self.pipelines.blur_pipeline,
                self.postfx.blur_h_set,
                [1.0 / bw, 0.0, 0.0, 0.0],
            );
            post_pass(
                self.postfx.bloom_a_fb,
                self.pipelines.blur_pipeline,
                self.postfx.blur_v_set,
                [0.0, 1.0 / bh, 0.0, 0.0],
            );
            device.cmd_write_timestamp(
                cmd,
                vk::PipelineStageFlags::BOTTOM_OF_PIPE,
                self.query_pool,
                ts_base + 3,
            ); // bloom done

            // --- Composite: FXAA + bloom add + tonemap -> swapchain. ---
            let comp_clears = [hdr_clear, depth_clear];
            let comp_begin = vk::RenderPassBeginInfo::default()
                .render_pass(self.swapchain.render_pass)
                .framebuffer(self.swapchain.framebuffers[image_index as usize])
                .render_area(vk::Rect2D { offset: vk::Offset2D { x: 0, y: 0 }, extent: ext })
                .clear_values(&comp_clears);
            device.cmd_begin_render_pass(cmd, &comp_begin, vk::SubpassContents::INLINE);
            device.cmd_set_viewport(cmd, 0, std::slice::from_ref(&viewport));
            device.cmd_set_scissor(cmd, 0, std::slice::from_ref(&scissor));
            device.cmd_bind_pipeline(
                cmd,
                vk::PipelineBindPoint::GRAPHICS,
                self.pipelines.composite_pipeline,
            );
            device.cmd_bind_descriptor_sets(
                cmd,
                vk::PipelineBindPoint::GRAPHICS,
                post_layout,
                0,
                std::slice::from_ref(&self.postfx.composite_set),
                &[],
            );
            let cpc = f32x4_bytes([1.0 / ext.width as f32, 1.0 / ext.height as f32, 0.6f32, 0.0]);
            device.cmd_push_constants(cmd, post_layout, vk::ShaderStageFlags::FRAGMENT, 0, &cpc);
            device.cmd_draw(cmd, 3, 1, 0, 0);
            device.cmd_end_render_pass(cmd);
            device.cmd_write_timestamp(
                cmd,
                vk::PipelineStageFlags::BOTTOM_OF_PIPE,
                self.query_pool,
                ts_base + 4,
            ); // composite done
            device.end_command_buffer(cmd).map_err(|e| format!("end {e:?}"))?;
        }
        self.ts_written[self.current_frame] = true;
        let wait_sem = [self.image_available[self.current_frame]];
        let wait_stages = [vk::PipelineStageFlags::COLOR_ATTACHMENT_OUTPUT];
        let signal_sem = [self.render_finished[self.current_frame]];
        let cmd_bufs = [self.command_buffers[image_index as usize]];
        let submit = vk::SubmitInfo::default()
            .wait_semaphores(&wait_sem)
            .wait_dst_stage_mask(&wait_stages)
            .command_buffers(&cmd_bufs)
            .signal_semaphores(&signal_sem);
        let swapchains = [self.swapchain.swapchain];
        let indices = [image_index];
        let present_info = vk::PresentInfoKHR::default()
            .wait_semaphores(&signal_sem)
            .swapchains(&swapchains)
            .image_indices(&indices);
        // SAFETY: Command buffer, semaphores, fence, queue, and swapchain belong to `self.ctx`.
        let present_res = unsafe {
            self.ctx
                .device
                .queue_submit(
                    self.ctx.queue,
                    std::slice::from_ref(&submit),
                    self.in_flight_fences[self.current_frame],
                )
                .map_err(|e| format!("submit {e:?}"))?;
            self.swapchain.loader.queue_present(self.ctx.queue, &present_info)
        };
        match present_res {
            Ok(_) | Err(vk::Result::ERROR_OUT_OF_DATE_KHR) | Err(vk::Result::SUBOPTIMAL_KHR) => {}
            Err(e) => return Err(format!("present {e:?}")),
        }
        self.current_frame = (self.current_frame + 1) % self.image_available.len();
        self.frame_count += 1;
        Ok(true)
    }
    /// Destroys the renderer and every Vulkan object it owns.
    pub fn destroy(&mut self) {
        self.ctx.wait_idle().ok();
        for (_, mut mesh) in self.gpu_meshes.drain() {
            mesh.vertex_buffer.destroy(&self.ctx.device);
            mesh.index_buffer.destroy(&self.ctx.device);
            if let Some(mut wb) = mesh.water_vertex_buffer.take() {
                wb.destroy(&self.ctx.device);
            }
            if let Some(mut wb) = mesh.water_index_buffer.take() {
                wb.destroy(&self.ctx.device);
            }
        }
        // SAFETY: Device is idle and every handle below was created on `self.ctx.device`.
        unsafe {
            for &sem in &self.image_available {
                self.ctx.device.destroy_semaphore(sem, None);
            }
            for &sem in &self.render_finished {
                self.ctx.device.destroy_semaphore(sem, None);
            }
            for &f in &self.in_flight_fences {
                self.ctx.device.destroy_fence(f, None);
            }
            self.ctx.device.destroy_command_pool(self.command_pool, None);
            self.ctx.device.destroy_query_pool(self.query_pool, None);
        }
        self.entity_vbuf.destroy(&self.ctx.device);
        self.entity_ibuf.destroy(&self.ctx.device);
        self.entity_atlas.destroy(&self.ctx.device);
        self.atlas.destroy(&self.ctx.device);
        self.shadow.destroy(&self.ctx.device);
        self.pipelines.destroy(&self.ctx.device);
        self.postfx.destroy(&self.ctx.device);
        self.ubo_buffer.destroy(&self.ctx.device);
        if !self.suspended {
            self.swapchain.cleanup(&self.ctx.device);
        }
    }
}
