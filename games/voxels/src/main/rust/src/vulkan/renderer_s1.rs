impl VulkanRenderer {
    /// Builds the renderer on an existing Vulkan context.
    ///
    /// # Safety
    /// `ctx` must own live Vulkan handles, and this must run on the thread that will own the renderer.
    pub unsafe fn new(ctx: VulkanContext, width: u32, height: u32) -> Result<Self, String> {
        let swapchain = Swapchain::new(&ctx, width.max(1), height.max(1))?;
        let ubo_size = std::mem::size_of::<UboData>() as u64;
        let instance = ctx.instance.clone();
        let device = ctx.device.clone();
        let phys = ctx.physical_device;
        let pool_info = vk::CommandPoolCreateInfo::default()
            .flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER)
            .queue_family_index(ctx.queue_family_index);
        let command_pool =
            device.create_command_pool(&pool_info, None).map_err(|e| format!("pool {e:?}"))?;
        let atlas_pixels = crate::texture_atlas::load_atlas_bin();
        let atlas = unsafe {
            TextureAtlas::new(&instance, &device, phys, command_pool, ctx.queue, &atlas_pixels)?
        };
        let entity_pixels = crate::texture_atlas::load_entity_atlas_bin();
        let entity_atlas = unsafe {
            TextureAtlas::new_sized(
                crate::texture_atlas::TextureUpload {
                    instance: &instance,
                    device: &device,
                    phys,
                    command_pool,
                    queue: ctx.queue,
                },
                crate::texture_atlas::ENTITY_ATLAS_W,
                crate::texture_atlas::ENTITY_ATLAS_H,
                &entity_pixels,
            )?
        };
        // Dynamic host-visible buffers for the per-frame mob mesh.
        let entity_vbuf = unsafe {
            AllocatedBuffer::new(
                &instance,
                &device,
                phys,
                (MAX_ENTITY_VERTS * std::mem::size_of::<VulkanVertex>()) as u64,
                vk::BufferUsageFlags::VERTEX_BUFFER,
                vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT,
            )?
        };
        let entity_ibuf = unsafe {
            AllocatedBuffer::new(
                &instance,
                &device,
                phys,
                (MAX_ENTITY_INDICES * 4) as u64,
                vk::BufferUsageFlags::INDEX_BUFFER,
                vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT,
            )?
        };
        let shadow = unsafe { crate::vulkan::shadow::ShadowMap::new(&instance, &device, phys)? };
        let postfx = unsafe {
            crate::vulkan::postfx::PostFx::new(
                &instance,
                &device,
                phys,
                &swapchain,
                vk::Format::D32_SFLOAT,
            )?
        };
        let ubo_buffer = unsafe {
            AllocatedBuffer::new(
                &instance,
                &device,
                phys,
                ubo_size,
                vk::BufferUsageFlags::UNIFORM_BUFFER,
                vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT,
            )?
        };
        let pipelines = unsafe {
            Pipelines::new(
                &device,
                crate::vulkan::pipeline::PipelineDeps {
                    render_pass: postfx.main_rp,
                    shadow_render_pass: shadow.render_pass,
                    composite_rp: swapchain.render_pass,
                    post_rp: postfx.post_rp,
                    post_desc_layout: postfx.desc_layout,
                    ubo_buffer: ubo_buffer.buffer,
                    ubo_size,
                    atlas_view: atlas.view,
                    atlas_sampler: atlas.sampler,
                    shadow_view: shadow.view,
                    shadow_sampler: shadow.sampler,
                    entity_view: entity_atlas.view,
                    entity_sampler: entity_atlas.sampler,
                },
            )?
        };
        let alloc_info = vk::CommandBufferAllocateInfo::default()
            .command_pool(command_pool)
            .level(vk::CommandBufferLevel::PRIMARY)
            .command_buffer_count(swapchain.images.len() as u32);
        let command_buffers =
            device.allocate_command_buffers(&alloc_info).map_err(|e| format!("alloc cmd {e:?}"))?;
        let sem_info = vk::SemaphoreCreateInfo::default();
        let fence_info = vk::FenceCreateInfo::default().flags(vk::FenceCreateFlags::SIGNALED);
        let mut image_available = Vec::new();
        let mut render_finished = Vec::new();
        let mut in_flight_fences = Vec::new();
        for _ in 0..swapchain.images.len() {
            image_available
                .push(device.create_semaphore(&sem_info, None).map_err(|e| format!("sem {e:?}"))?);
            render_finished
                .push(device.create_semaphore(&sem_info, None).map_err(|e| format!("sem {e:?}"))?);
            in_flight_fences
                .push(device.create_fence(&fence_info, None).map_err(|e| format!("fence {e:?}"))?);
        }
        let img_count = swapchain.images.len();
        let query_pool = device
            .create_query_pool(
                &vk::QueryPoolCreateInfo::default()
                    .query_type(vk::QueryType::TIMESTAMP)
                    .query_count(img_count as u32 * 5),
                None,
            )
            .map_err(|e| format!("query pool {e:?}"))?;
        let ts_period = ctx.device_properties.limits.timestamp_period;
        Ok(Self {
            ctx,
            swapchain,
            atlas,
            entity_atlas,
            entity_vbuf,
            entity_ibuf,
            entity_index_count: 0,
            shadow,
            postfx,
            pipelines,
            command_pool,
            command_buffers,
            image_available,
            render_finished,
            in_flight_fences,
            ubo_buffer,
            ubo_data: UboData::default(),
            queued_meshes: HashMap::new(),
            gpu_meshes: HashMap::new(),
            current_frame: 0,
            frame_count: 0,
            width,
            height,
            query_pool,
            ts_period,
            ts_written: vec![false; img_count],
            pass_ms: [0.0; 4],
            drawn_sections: 0,
            dim: 0,
            suspended: false,
        })
    }
    /// Rebuilds the swapchain at a new size.
    ///
    /// # Safety
    /// Must be called from the thread that owns the renderer, with no frames in flight beyond what the call itself synchronises.
    pub unsafe fn resize(&mut self, width: u32, height: u32) -> Result<(), String> {
        if width == 0 || height == 0 || self.suspended {
            return Ok(());
        }
        self.ctx.device.device_wait_idle().map_err(|e| format!("wait {e:?}"))?;
        self.swapchain.cleanup(&self.ctx.device);
        unsafe { self.build_swapchain(width, height) }
    }
    // (Re)creates the swapchain and everything sized by it on the current surface.
    unsafe fn build_swapchain(&mut self, width: u32, height: u32) -> Result<(), String> {
        self.swapchain = Swapchain::new(&self.ctx, width.max(1), height.max(1))?;
        unsafe {
            self.postfx.resize(
                &self.ctx.instance,
                &self.ctx.device,
                self.ctx.physical_device,
                &self.swapchain,
            )?;
        }
        self.width = width;
        self.height = height;
        unsafe {
            self.ctx.device.free_command_buffers(self.command_pool, &self.command_buffers);
        }
        let alloc_info = vk::CommandBufferAllocateInfo::default()
            .command_pool(self.command_pool)
            .level(vk::CommandBufferLevel::PRIMARY)
            .command_buffer_count(self.swapchain.images.len() as u32);
        self.command_buffers = unsafe { self.ctx.device.allocate_command_buffers(&alloc_info) }
            .map_err(|e| format!("alloc resize {e:?}"))?;
        Ok(())
    }
    /// The window is being destroyed: drop the swapchain and surface, keep everything else.
    ///
    /// # Safety
    /// Must be called before the native window is released, from the thread that owns the renderer.
    pub unsafe fn suspend(&mut self) {
        if self.suspended {
            return;
        }
        unsafe {
            self.ctx.device.device_wait_idle().ok();
            self.swapchain.cleanup(&self.ctx.device);
            self.ctx.drop_surface();
        }
        self.suspended = true;
    }
    /// A new window arrived after `suspend`: bind it and rebuild only the swapchain. Meshes, textures
    /// and pipelines are reused, so resuming costs milliseconds instead of re-meshing the world.
    ///
    /// # Safety
    /// `window` must be a live, acquired `ANativeWindow` that outlives the renderer's use of it.
    pub unsafe fn resume(
        &mut self,
        window: *mut crate::vulkan::context::ANativeWindow,
        width: u32,
        height: u32,
    ) -> Result<(), String> {
        if !self.suspended {
            return Ok(());
        }
        unsafe {
            self.ctx.replace_surface(window)?;
            self.build_swapchain(width, height)?;
        }
        self.suspended = false;
        Ok(())
    }
    /// Queues a meshed section for upload.
    ///
    /// # Safety
    /// Must be called from the thread that owns the renderer.
    pub unsafe fn enqueue_mesh(
        &mut self,
        chunk_x: i32,
        sec_y: i32,
        chunk_z: i32,
        mesh: Option<MeshData>,
    ) {
        self.queued_meshes.insert((chunk_x, sec_y, chunk_z), mesh);
    }
    // Destroy all chunk meshes (used when switching dimensions — mesh keys are per chunk coord).
    /// Destroys every uploaded chunk mesh.
    ///
    /// # Safety
    /// Must be called from the thread that owns the renderer, and the device must be idle or made idle by this call before handles are destroyed.
    pub unsafe fn clear_meshes(&mut self) {
        self.ctx.device.device_wait_idle().ok();
        for (_, mut m) in self.gpu_meshes.drain() {
            m.vertex_buffer.destroy(&self.ctx.device);
            m.index_buffer.destroy(&self.ctx.device);
            if let Some(mut wb) = m.water_vertex_buffer.take() {
                wb.destroy(&self.ctx.device);
            }
            if let Some(mut wb) = m.water_index_buffer.take() {
                wb.destroy(&self.ctx.device);
            }
        }
        self.queued_meshes.clear();
    }
    // Replace the mob mesh for this frame (host-visible buffers, clamped to capacity).
    /// Copies the entity mesh into the host-visible buffers.
    ///
    /// # Safety
    /// Must be called from the thread that owns the renderer, and the buffers must not be in use by an in-flight frame.
    pub unsafe fn upload_entity_mesh(&mut self, verts: &[VulkanVertex], indices: &[u32]) {
        let nv = verts.len().min(MAX_ENTITY_VERTS);
        let ni = indices.len().min(MAX_ENTITY_INDICES);
        if nv == 0 || ni == 0 {
            self.entity_index_count = 0;
            return;
        }
        let vbytes = std::slice::from_raw_parts(
            verts.as_ptr() as *const u8,
            nv * std::mem::size_of::<VulkanVertex>(),
        );
        let ibytes = std::slice::from_raw_parts(indices.as_ptr() as *const u8, ni * 4);
        self.entity_vbuf.upload(&self.ctx.device, vbytes);
        self.entity_ibuf.upload(&self.ctx.device, ibytes);
        self.entity_index_count = ni as u32;
    }
    /// Uploads up to `budget` queued section meshes, nearest to chunk (`cx`, `cz`) first so the
    /// ground around the player fills in before the horizon.
    ///
    /// # Safety
    /// Must be called from the thread that owns the renderer; all Vulkan handles in `self` must be valid.
    pub unsafe fn process_pending_uploads(
        &mut self,
        cx: i32,
        cz: i32,
        budget: usize,
    ) -> Result<(), String> {
        let mut processed = 0;
        let mut keys: Vec<_> = self.queued_meshes.keys().copied().collect();
        keys.sort_by_key(|k| (k.0 - cx).pow(2) + (k.2 - cz).pow(2));
        for key in keys {
            if processed >= budget {
                break;
            }
            if let Some(opt) = self.queued_meshes.remove(&key) {
                if let Some(mut old) = self.gpu_meshes.remove(&key) {
                    self.ctx.device.device_wait_idle().ok();
                    old.vertex_buffer.destroy(&self.ctx.device);
                    old.index_buffer.destroy(&self.ctx.device);
                    if let Some(mut wb) = old.water_vertex_buffer.take() {
                        wb.destroy(&self.ctx.device);
                    }
                    if let Some(mut wb) = old.water_index_buffer.take() {
                        wb.destroy(&self.ctx.device);
                    }
                }
                if let Some(mesh) = opt {
                    if mesh.is_empty() {
                        processed += 1;
                        continue;
                    }
                    let vbytes = unsafe {
                        std::slice::from_raw_parts(
                            mesh.vertices.as_ptr() as *const u8,
                            mesh.vertices.len() * std::mem::size_of::<VulkanVertex>(),
                        )
                    };
                    let ibytes = unsafe {
                        std::slice::from_raw_parts(
                            mesh.indices.as_ptr() as *const u8,
                            mesh.indices.len() * 4,
                        )
                    };
                    let instance = self.ctx.instance.clone();
                    let device = self.ctx.device.clone();
                    let phys = self.ctx.physical_device;
                    let vb = AllocatedBuffer::new(
                        &instance,
                        &device,
                        phys,
                        vbytes.len() as u64,
                        vk::BufferUsageFlags::VERTEX_BUFFER,
                        vk::MemoryPropertyFlags::HOST_VISIBLE
                            | vk::MemoryPropertyFlags::HOST_COHERENT,
                    )?;
                    vb.upload(&device, vbytes);
                    let ib = AllocatedBuffer::new(
                        &instance,
                        &device,
                        phys,
                        ibytes.len() as u64,
                        vk::BufferUsageFlags::INDEX_BUFFER,
                        vk::MemoryPropertyFlags::HOST_VISIBLE
                            | vk::MemoryPropertyFlags::HOST_COHERENT,
                    )?;
                    ib.upload(&device, ibytes);
                    // Water surface buffers (optional).
                    let (mut wvb, mut wib, mut wcount) = (None, None, 0u32);
                    if !mesh.water_vertices.is_empty() {
                        let wvbytes = unsafe {
                            std::slice::from_raw_parts(
                                mesh.water_vertices.as_ptr() as *const u8,
                                mesh.water_vertices.len() * std::mem::size_of::<VulkanVertex>(),
                            )
                        };
                        let wibytes = unsafe {
                            std::slice::from_raw_parts(
                                mesh.water_indices.as_ptr() as *const u8,
                                mesh.water_indices.len() * 4,
                            )
                        };
                        let w_v = AllocatedBuffer::new(
                            &instance,
                            &device,
                            phys,
                            wvbytes.len() as u64,
                            vk::BufferUsageFlags::VERTEX_BUFFER,
                            vk::MemoryPropertyFlags::HOST_VISIBLE
                                | vk::MemoryPropertyFlags::HOST_COHERENT,
                        )?;
                        w_v.upload(&device, wvbytes);
                        let w_i = AllocatedBuffer::new(
                            &instance,
                            &device,
                            phys,
                            wibytes.len() as u64,
                            vk::BufferUsageFlags::INDEX_BUFFER,
                            vk::MemoryPropertyFlags::HOST_VISIBLE
                                | vk::MemoryPropertyFlags::HOST_COHERENT,
                        )?;
                        w_i.upload(&device, wibytes);
                        wvb = Some(w_v);
                        wib = Some(w_i);
                        wcount = mesh.water_indices.len() as u32;
                    }
                    self.gpu_meshes.insert(
                        key,
                        ChunkGpuMesh {
                            vertex_buffer: vb,
                            index_buffer: ib,
                            index_count: mesh.indices.len() as u32,
                            water_vertex_buffer: wvb,
                            water_index_buffer: wib,
                            water_index_count: wcount,
                        },
                    );
                }
                processed += 1;
            }
        }
        Ok(())
    }
}
include!("renderer_s1_i1.rs");
