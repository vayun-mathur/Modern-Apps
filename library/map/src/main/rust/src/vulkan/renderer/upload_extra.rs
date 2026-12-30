use super::quad::Quad;
use super::upload_pool::UploadPool;
use super::{Frame, Renderer, RouteBuffers, TransientBuffers, FRAMES_IN_FLIGHT};
use crate::overlay::RouteMesh;
use crate::vulkan::buffers::{Buffer, ScratchRing};
use crate::vulkan::cache::ShaderCache;
use crate::vulkan::context::{ANativeWindow, Context};
use crate::vulkan::images::AtlasSet;
use crate::vulkan::pick::Pick;
use crate::vulkan::pipeline::Pipelines;
use crate::vulkan::renderer::quad::{QUAD_INDICES, QUAD_VERTICES};
use crate::vulkan::swapchain::Swapchain;
use ash::vk;
use std::cell::Cell;
use std::collections::{HashMap, HashSet};

impl Renderer {
    /// # Safety
    ///
    /// `window` must be an acquired `ANativeWindow`; the renderer releases it on drop.
    pub unsafe fn new(
        window: *mut ANativeWindow,
        width: u32,
        height: u32,
        cache_dir: &std::path::Path,
    ) -> Result<Renderer, String> {
        use crate::bridge::log::log_info;
        log_info("Renderer::new: creating Vulkan context");
        // SAFETY: caller upholds that `window` is a valid acquired `ANativeWindow`
        // transferred to `Renderer`.
        let context = unsafe { Context::new(window) }?;
        log_info("Renderer::new: creating swapchain");
        let mut init = InitGuard {
            device: context.device.clone(),
            swapchain: None,
            atlas_set: None,
            pipeline_cache: None,
            pipelines: None,
            command_pool: None,
            glyph_atlas: None,
            sprite_atlas: None,
            frames: Vec::new(),
            quad_v: None,
            quad_i: None,
        };
        init.swapchain = Some(Swapchain::new(&context, width, height)?);
        init.atlas_set = Some(AtlasSet::new(&context.device)?);
        let cache_path = cache_dir.join("pipeline");
        init.pipeline_cache = Some(ShaderCache::open(
            &context.instance,
            context.physical_device,
            &context.device,
            Some(&cache_path),
        ));
        log_info("Renderer::new: creating pipelines");
        let (render_pass, samples) = {
            let sc = init.swapchain.as_ref().expect("set above");
            (sc.render_pass, sc.samples)
        };
        let atlas_layout = init.atlas_set.as_ref().expect("set above").layout;
        let cache_handle = init.pipeline_cache.as_ref().expect("set above").handle();
        init.pipelines = Some(Pipelines::new(
            &context.device,
            render_pass,
            samples,
            Some(atlas_layout),
            cache_handle,
        )?);
        log_info("Renderer::new: creating command pool and frames");

        let pool_info = vk::CommandPoolCreateInfo::default()
            .queue_family_index(context.queue_family_index)
            .flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER);
        // SAFETY: `context.device` is live and `context.queue_family_index` is the graphics
        // queue family selected by `Context::new`; every created handle is owned by `init`
        // or destroyed immediately on partial-allocation failure.
        let command_pool = unsafe {
            let pool = context
                .device
                .create_command_pool(&pool_info, None)
                .map_err(|e| format!("create_command_pool {e:?}"))?;
            init.command_pool = Some(pool);
            let allocate = vk::CommandBufferAllocateInfo::default()
                .command_pool(pool)
                .level(vk::CommandBufferLevel::PRIMARY)
                .command_buffer_count(FRAMES_IN_FLIGHT as u32);
            let command_buffers = context
                .device
                .allocate_command_buffers(&allocate)
                .map_err(|e| format!("allocate_command_buffers {e:?}"))?;
            for &command_buffer in &command_buffers {
                let fence_info =
                    vk::FenceCreateInfo::default().flags(vk::FenceCreateFlags::SIGNALED);
                let semaphore_info = vk::SemaphoreCreateInfo::default();
                let in_flight = context
                    .device
                    .create_fence(&fence_info, None)
                    .map_err(|e| format!("create_fence {e:?}"))?;
                let image_available = match context.device.create_semaphore(&semaphore_info, None) {
                    Ok(s) => s,
                    Err(e) => {
                        context.device.destroy_fence(in_flight, None);
                        return Err(format!("create_semaphore {e:?}"));
                    }
                };
                let render_finished = match context.device.create_semaphore(&semaphore_info, None) {
                    Ok(s) => s,
                    Err(e) => {
                        context.device.destroy_semaphore(image_available, None);
                        context.device.destroy_fence(in_flight, None);
                        return Err(format!("create_semaphore {e:?}"));
                    }
                };
                init.frames.push(Frame {
                    command_buffer,
                    in_flight,
                    image_available,
                    render_finished,
                });
            }
            pool
        };
        let (glyph_atlas, glyph_set) = {
            let atlas_set = init.atlas_set.as_ref().expect("set above");
            match super::upload::try_upload_glyph_atlas(&context, atlas_set, command_pool) {
                Ok((image, set)) => (Some(image), Some(set)),
                Err(e) => {
                    eprintln!("glyph atlas upload skipped: {e}");
                    (None, None)
                }
            }
        };
        init.glyph_atlas = glyph_atlas;
        let (sprite_atlas, sprite_set) = {
            let atlas_set = init.atlas_set.as_ref().expect("set above");
            match super::upload::try_upload_sprite_atlas(&context, atlas_set, command_pool) {
                Ok((image, set)) => (Some(image), Some(set)),
                Err(e) => {
                    eprintln!("sprite atlas upload skipped: {e}");
                    (None, None)
                }
            }
        };
        init.sprite_atlas = sprite_atlas;

        let (width, height) = {
            let sc = init.swapchain.as_ref().expect("set above");
            (sc.extent.width, sc.extent.height)
        };

        init.quad_v = Some(Buffer::upload(
            &context.instance,
            context.physical_device,
            &context.device,
            vk::BufferUsageFlags::VERTEX_BUFFER,
            &QUAD_VERTICES,
        )?);
        init.quad_i = Some(Buffer::upload(
            &context.instance,
            context.physical_device,
            &context.device,
            vk::BufferUsageFlags::INDEX_BUFFER,
            &QUAD_INDICES,
        )?);

        log_info("Renderer::new: creating pick pass and uploading atlases");
        let pick = Pick::new(&context, cache_handle)?;
        let mut pipeline_cache = init.pipeline_cache.take().expect("set above");
        pipeline_cache.persist(&context.device);
        let swapchain = init.swapchain.take().expect("set above");
        let atlas_set = init.atlas_set.take().expect("set above");
        let pipelines = init.pipelines.take().expect("set above");
        let command_pool = init.command_pool.take().expect("set above");
        let glyph_atlas = init.glyph_atlas.take();
        let sprite_atlas = init.sprite_atlas.take();
        let frames = std::mem::take(&mut init.frames);
        let quad = Quad {
            vertices: init.quad_v.take().expect("set above"),
            indices: init.quad_i.take().expect("set above"),
        };
        drop(init);

        Ok(Renderer {
            context,
            swapchain,
            pipelines,
            atlas_set,
            glyph_atlas,
            glyph_set,
            sprite_atlas,
            sprite_set,
            moon_color: None,
            moon_dem: None,
            moon_ring: None,
            body_params: crate::body_params::BodyParams::MOON,
            moon_pool: None,
            moon_set: None,
            command_pool,
            frames,
            frame_index: 0,
            tiles: HashMap::new(),
            retiring: Vec::new(),
            pipeline_cache,
            transients: Vec::new(),
            scratch: (0..FRAMES_IN_FLIGHT).map(|_| ScratchRing::default()).collect(),
            window,
            width,
            height,
            needs_rebuild: false,
            submitted_draws: Cell::new(0),
            step_times: std::cell::RefCell::new(crate::timing::StepTimes::new()),
            placed: std::cell::RefCell::new(Vec::new()),
            last_accept_ids: std::cell::RefCell::new(None),
            scratch_draws: Vec::new(),
            scratch_ordered: Vec::new(),
            scratch_resident: HashSet::new(),
            scratch_tile_alpha: HashMap::new(),
            scratch_deferred_symbols: Vec::new(),
            upload_pool: UploadPool::new(),
            suppression: HashMap::new(),
            suppression_residency: 0,
            suppression_had_unsettled: true,
            suppression_epoch: Cell::new(0),
            placement_cache: std::cell::RefCell::new(None),
            overlays: Vec::new(),
            marker_epoch: 0,
            state_epoch: Cell::new(0),
            residency_epoch: Cell::new(0),
            placement_version: Cell::new(0),
            last_frame_version: None,
            quad,
            selected_region: None,
            route: None,
            rail_lines: None,
            traffic_colors: HashMap::new(),
            traffic_enabled: false,
            pick,
            last_camera: None,
            moon_retiring: Vec::new(),
        })
    }
}

impl Renderer {
    /// Draw `mesh` as the navigation route, or take the route away with `None`.
    ///
    /// Pure state: a route arrives once and then does not change, so it has
    /// no business being an argument on [`render`](Self::render). Old buffers
    /// retire through the frames-in-flight grace queue; on upload failure the
    /// route is left cleared rather than half-set.
    pub fn set_route(&mut self, mesh: Option<&RouteMesh>) -> Result<(), String> {
        if let Some(previous) = self.route.take() {
            self.transients.push(TransientBuffers {
                vbuf: previous.vertices,
                ibuf: previous.indices,
                frames: FRAMES_IN_FLIGHT,
            });
        }
        self.bump_state();
        let Some(mesh) = mesh else { return Ok(()) };
        if mesh.indices.is_empty() {
            return Ok(());
        }
        let buffers = self.upload_route_buffers(mesh)?;
        self.route = Some(buffers);
        Ok(())
    }

    /// Draw `mesh` as the pack-driven rail-lines overlay, or take it away
    /// with `None`. Same mesh, grace queue and cleared-on-failure contract
    /// as [`set_route`](Self::set_route); a frame does nothing but draw.
    pub fn set_rail_lines(&mut self, mesh: Option<&RouteMesh>) -> Result<(), String> {
        if let Some(previous) = self.rail_lines.take() {
            self.transients.push(TransientBuffers {
                vbuf: previous.vertices,
                ibuf: previous.indices,
                frames: FRAMES_IN_FLIGHT,
            });
        }
        self.bump_state();
        let Some(mesh) = mesh else { return Ok(()) };
        if mesh.indices.is_empty() {
            return Ok(());
        }
        let buffers = self.upload_route_buffers(mesh)?;
        self.rail_lines = Some(buffers);
        Ok(())
    }

    /// Upload a [`RouteMesh`] into GPU [`RouteBuffers`], shared by the route
    /// and rail-lines slots. On failure the vertices are destroyed and the
    /// slot stays cleared rather than half-set.
    fn upload_route_buffers(&self, mesh: &RouteMesh) -> Result<RouteBuffers, String> {
        let vertices = Buffer::upload(
            &self.context.instance,
            self.context.physical_device,
            &self.context.device,
            vk::BufferUsageFlags::VERTEX_BUFFER,
            &mesh.vertices,
        )?;
        let indices = match Buffer::upload(
            &self.context.instance,
            self.context.physical_device,
            &self.context.device,
            vk::BufferUsageFlags::INDEX_BUFFER,
            &mesh.indices,
        ) {
            Ok(buffer) => buffer,
            Err(e) => {
                vertices.destroy(&self.context.device);
                return Err(e);
            }
        };
        Ok(RouteBuffers {
            placement: mesh.placement,
            vertices,
            indices,
            index_count: mesh.indices.len() as u32,
            segments: mesh.segments.clone(),
        })
    }
}

/// Destroys any Vulkan child objects created during `Renderer::new` if a later step fails,
/// before `Context::drop` destroys the `VkDevice`.
struct InitGuard {
    device: ash::Device,
    swapchain: Option<Swapchain>,
    atlas_set: Option<AtlasSet>,
    pipeline_cache: Option<ShaderCache>,
    pipelines: Option<Pipelines>,
    command_pool: Option<vk::CommandPool>,
    glyph_atlas: Option<crate::vulkan::images::SampledImage>,
    sprite_atlas: Option<crate::vulkan::images::SampledImage>,
    frames: Vec<Frame>,
    quad_v: Option<Buffer>,
    quad_i: Option<Buffer>,
}

impl Drop for InitGuard {
    fn drop(&mut self) {
        if let Some(b) = self.quad_i.take() {
            b.destroy(&self.device);
        }
        if let Some(b) = self.quad_v.take() {
            b.destroy(&self.device);
        }
        if let Some(img) = self.sprite_atlas.take() {
            img.destroy(&self.device);
        }
        if let Some(img) = self.glyph_atlas.take() {
            img.destroy(&self.device);
        }
        // SAFETY: `InitGuard` only runs on `Renderer::new` failure, before any frame has
        // been submitted; all handles belong to `self.device` and are destroyed at most once.
        unsafe {
            for f in self.frames.drain(..) {
                self.device.destroy_fence(f.in_flight, None);
                self.device.destroy_semaphore(f.image_available, None);
                self.device.destroy_semaphore(f.render_finished, None);
            }
            if let Some(pool) = self.command_pool.take() {
                self.device.destroy_command_pool(pool, None);
            }
        }
        if let Some(mut p) = self.pipelines.take() {
            p.destroy(&self.device);
        }
        if let Some(pc) = self.pipeline_cache.take() {
            pc.destroy(&self.device);
        }
        if let Some(a) = self.atlas_set.take() {
            a.destroy(&self.device);
        }
        if let Some(mut sc) = self.swapchain.take() {
            sc.destroy(&self.device);
        }
    }
}
