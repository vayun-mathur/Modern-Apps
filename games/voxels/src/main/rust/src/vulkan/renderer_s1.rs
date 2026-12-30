impl VulkanRenderer {
    /// Builds the renderer on an existing Vulkan context.
    pub fn new(ctx: VulkanContext, width: u32, height: u32) -> Result<Self, String> {
        let swapchain = Swapchain::new(&ctx, width.max(1), height.max(1))?;
        let ubo_size = std::mem::size_of::<UboData>() as u64;
        let instance = ctx.instance.clone();
        let device = ctx.device.clone();
        let phys = ctx.physical_device;
        let pool_info = vk::CommandPoolCreateInfo::default()
            .flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER)
            .queue_family_index(ctx.queue_family_index);
        // SAFETY: `device` and `ctx.queue_family_index` belong to the live `VulkanContext`.
        let command_pool = unsafe {
            device.create_command_pool(&pool_info, None).map_err(|e| format!("pool {e:?}"))?
        };
        let atlas_pixels = crate::texture_atlas::load_atlas_bin();
        let atlas =
            TextureAtlas::new(&instance, &device, phys, command_pool, ctx.queue, &atlas_pixels)?;
        let entity_pixels = crate::texture_atlas::load_entity_atlas_bin();
        let entity_atlas = TextureAtlas::new_sized(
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
        )?;
        // Dynamic host-visible buffers for the per-frame mob mesh.
        let entity_vbuf = AllocatedBuffer::new(
            &instance,
            &device,
            phys,
            (MAX_ENTITY_VERTS * std::mem::size_of::<VulkanVertex>()) as u64,
            vk::BufferUsageFlags::VERTEX_BUFFER,
            vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT,
        )?;
        let entity_ibuf = AllocatedBuffer::new(
            &instance,
            &device,
            phys,
            (MAX_ENTITY_INDICES * 4) as u64,
            vk::BufferUsageFlags::INDEX_BUFFER,
            vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT,
        )?;
        let shadow = crate::vulkan::shadow::ShadowMap::new(&instance, &device, phys)?;
        let postfx = crate::vulkan::postfx::PostFx::new(
            &instance,
            &device,
            phys,
            &swapchain,
            vk::Format::D32_SFLOAT,
        )?;
        let ubo_buffer = AllocatedBuffer::new(
            &instance,
            &device,
            phys,
            ubo_size,
            vk::BufferUsageFlags::UNIFORM_BUFFER,
            vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT,
        )?;
        let pipelines = Pipelines::new(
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
        )?;
        let img_count = swapchain.images.len();
        let alloc_info = vk::CommandBufferAllocateInfo::default()
            .command_pool(command_pool)
            .level(vk::CommandBufferLevel::PRIMARY)
            .command_buffer_count(img_count as u32);
        let sem_info = vk::SemaphoreCreateInfo::default();
        let fence_info = vk::FenceCreateInfo::default().flags(vk::FenceCreateFlags::SIGNALED);
        let qp_info = vk::QueryPoolCreateInfo::default()
            .query_type(vk::QueryType::TIMESTAMP)
            .query_count(img_count as u32 * 5);
        // SAFETY: `device` and `command_pool` are live on the owning renderer thread.
        let (command_buffers, image_available, render_finished, in_flight_fences, query_pool) =
            unsafe {
                let command_buffers = device
                    .allocate_command_buffers(&alloc_info)
                    .map_err(|e| format!("alloc cmd {e:?}"))?;
                let mut image_available = Vec::with_capacity(img_count);
                let mut render_finished = Vec::with_capacity(img_count);
                let mut in_flight_fences = Vec::with_capacity(img_count);
                for _ in 0..img_count {
                    image_available.push(
                        device.create_semaphore(&sem_info, None).map_err(|e| format!("sem {e:?}"))?,
                    );
                    render_finished.push(
                        device.create_semaphore(&sem_info, None).map_err(|e| format!("sem {e:?}"))?,
                    );
                    in_flight_fences.push(
                        device.create_fence(&fence_info, None).map_err(|e| format!("fence {e:?}"))?,
                    );
                }
                let query_pool = device
                    .create_query_pool(&qp_info, None)
                    .map_err(|e| format!("query pool {e:?}"))?;
                (command_buffers, image_available, render_finished, in_flight_fences, query_pool)
            };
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
    pub fn resize(&mut self, width: u32, height: u32) -> Result<(), String> {
        if width == 0 || height == 0 || self.suspended {
            return Ok(());
        }
        self.ctx.wait_idle().map_err(|e| format!("wait {e:?}"))?;
        self.swapchain.cleanup(&self.ctx.device);
        self.build_swapchain(width, height)
    }

    // (Re)creates the swapchain and everything sized by it on the current surface.
    fn build_swapchain(&mut self, width: u32, height: u32) -> Result<(), String> {
        self.swapchain = Swapchain::new(&self.ctx, width.max(1), height.max(1))?;
        self.postfx.resize(
            &self.ctx.instance,
            &self.ctx.device,
            self.ctx.physical_device,
            &self.swapchain,
        )?;
        self.width = width;
        self.height = height;
        let alloc_info = vk::CommandBufferAllocateInfo::default()
            .command_pool(self.command_pool)
            .level(vk::CommandBufferLevel::PRIMARY)
            .command_buffer_count(self.swapchain.images.len() as u32);
        // SAFETY: Device is idle and `self.command_buffers` belong to `self.command_pool`.
        self.command_buffers = unsafe {
            self.ctx.device.free_command_buffers(self.command_pool, &self.command_buffers);
            self.ctx
                .device
                .allocate_command_buffers(&alloc_info)
                .map_err(|e| format!("alloc resize {e:?}"))?
        };
        Ok(())
    }

    /// The window is being destroyed: drop the swapchain and surface, keep everything else.
    pub fn suspend(&mut self) {
        if self.suspended {
            return;
        }
        self.ctx.wait_idle().ok();
        self.swapchain.cleanup(&self.ctx.device);
        self.ctx.drop_surface();
        self.suspended = true;
    }

    /// A new window arrived after `suspend`: bind it and rebuild only the swapchain. Meshes, textures
    /// and pipelines are reused, so resuming costs milliseconds instead of re-meshing the world.
    pub fn resume(
        &mut self,
        window: &crate::vulkan::context::NativeWindow,
        width: u32,
        height: u32,
    ) -> Result<(), String> {
        if !self.suspended {
            return Ok(());
        }
        self.ctx.replace_surface(window)?;
        self.build_swapchain(width, height)?;
        self.suspended = false;
        Ok(())
    }

    /// Queues a meshed section for upload.
    pub fn enqueue_mesh(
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
    pub fn clear_meshes(&mut self) {
        self.ctx.wait_idle().ok();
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
    pub fn upload_entity_mesh(&mut self, verts: &[VulkanVertex], indices: &[u32]) {
        let nv = verts.len().min(MAX_ENTITY_VERTS);
        let ni = indices.len().min(MAX_ENTITY_INDICES);
        if nv == 0 || ni == 0 {
            self.entity_index_count = 0;
            return;
        }
        self.entity_vbuf.upload_vertices(&self.ctx.device, &verts[..nv]);
        self.entity_ibuf.upload_indices(&self.ctx.device, &indices[..ni]);
        self.entity_index_count = ni as u32;
    }

    /// Uploads up to `budget` queued section meshes, nearest to chunk (`cx`, `cz`) first so the
    /// ground around the player fills in before the horizon.
    pub fn process_pending_uploads(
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
                    self.ctx.wait_idle().ok();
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
                    let instance = self.ctx.instance.clone();
                    let device = self.ctx.device.clone();
                    let phys = self.ctx.physical_device;
                    let vb = AllocatedBuffer::new(
                        &instance,
                        &device,
                        phys,
                        (mesh.vertices.len() * std::mem::size_of::<VulkanVertex>()) as u64,
                        vk::BufferUsageFlags::VERTEX_BUFFER,
                        vk::MemoryPropertyFlags::HOST_VISIBLE
                            | vk::MemoryPropertyFlags::HOST_COHERENT,
                    )?;
                    vb.upload_vertices(&device, &mesh.vertices);
                    let ib = AllocatedBuffer::new(
                        &instance,
                        &device,
                        phys,
                        (mesh.indices.len() * 4) as u64,
                        vk::BufferUsageFlags::INDEX_BUFFER,
                        vk::MemoryPropertyFlags::HOST_VISIBLE
                            | vk::MemoryPropertyFlags::HOST_COHERENT,
                    )?;
                    ib.upload_indices(&device, &mesh.indices);
                    // Water surface buffers (optional).
                    let (mut wvb, mut wib, mut wcount) = (None, None, 0u32);
                    if !mesh.water_vertices.is_empty() {
                        let w_v = AllocatedBuffer::new(
                            &instance,
                            &device,
                            phys,
                            (mesh.water_vertices.len() * std::mem::size_of::<VulkanVertex>())
                                as u64,
                            vk::BufferUsageFlags::VERTEX_BUFFER,
                            vk::MemoryPropertyFlags::HOST_VISIBLE
                                | vk::MemoryPropertyFlags::HOST_COHERENT,
                        )?;
                        w_v.upload_vertices(&device, &mesh.water_vertices);
                        let w_i = AllocatedBuffer::new(
                            &instance,
                            &device,
                            phys,
                            (mesh.water_indices.len() * 4) as u64,
                            vk::BufferUsageFlags::INDEX_BUFFER,
                            vk::MemoryPropertyFlags::HOST_VISIBLE
                                | vk::MemoryPropertyFlags::HOST_COHERENT,
                        )?;
                        w_i.upload_indices(&device, &mesh.water_indices);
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
