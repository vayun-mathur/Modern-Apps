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
        let context = Context::new(window)?;
        log_info("Renderer::new: creating swapchain");
        let swapchain = Swapchain::new(&context, width, height)?;
        let atlas_set = AtlasSet::new(&context.device)?;
        // Before any pipeline is created, so the very first launch's twelve compiles are the ones
        // that get recorded. Its own subdirectory of `cache_dir`, not `cache_dir` itself: the tile
        // range cache deletes every *file* in its directory when the archive origin changes
        // (`tile::cache::RangeCache::invalidate_on_origin_change`), so a blob there would be wiped
        // by an unrelated archive republish and read as a random cold start. That deletion is
        // `remove_file`, which does not recurse into a subdirectory.
        let cache_path = cache_dir.join("pipeline");
        let mut pipeline_cache = ShaderCache::open(
            &context.instance,
            context.physical_device,
            &context.device,
            Some(&cache_path),
        );
        log_info("Renderer::new: creating pipelines");
        let pipelines = Pipelines::new(
            &context.device,
            swapchain.render_pass,
            swapchain.samples,
            Some(atlas_set.layout),
            pipeline_cache.handle(),
        )?;
        log_info("Renderer::new: creating command pool and frames");

        let pool_info = vk::CommandPoolCreateInfo::default()
            .queue_family_index(context.queue_family_index)
            // Each frame's buffer is re-recorded every frame, so it must be individually
            // resettable rather than requiring a whole-pool reset.
            .flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER);
        let command_pool = context
            .device
            .create_command_pool(&pool_info, None)
            .map_err(|e| format!("create_command_pool {e:?}"))?;
        // The glyph atlas is a process-global built from the bundled fonts; upload
        // it now so every symbol draw can bind it. Failure is non-fatal: labels
        // simply don't draw until a build with working fonts (see fonts_staged).
        // Logging goes through eprintln: bridge::log needs `__android_log_write`,
        // which links on device but not on the host test binary.
        let (glyph_atlas, glyph_set) = unsafe {
            match super::upload::try_upload_glyph_atlas(&context, &atlas_set, command_pool) {
                Ok((image, set)) => (Some(image), Some(set)),
                Err(e) => {
                    eprintln!("glyph atlas upload skipped: {e}");
                    (None, None)
                }
            }
        };
        // The POI sprite sheet, on the same terms: a failure costs icons, not the map.
        // It takes the second of the two sets `AtlasSet` sizes its pool for.
        let (sprite_atlas, sprite_set) = unsafe {
            match super::upload::try_upload_sprite_atlas(&context, &atlas_set, command_pool) {
                Ok((image, set)) => (Some(image), Some(set)),
                Err(e) => {
                    eprintln!("sprite atlas upload skipped: {e}");
                    (None, None)
                }
            }
        };

        let allocate = vk::CommandBufferAllocateInfo::default()
            .command_pool(command_pool)
            .level(vk::CommandBufferLevel::PRIMARY)
            .command_buffer_count(FRAMES_IN_FLIGHT as u32);
        let command_buffers = context
            .device
            .allocate_command_buffers(&allocate)
            .map_err(|e| format!("allocate_command_buffers {e:?}"))?;

        let mut frames = Vec::with_capacity(FRAMES_IN_FLIGHT);
        for &command_buffer in &command_buffers {
            // Created signalled, so the first frame does not wait on a fence nothing has
            // submitted to.
            let fence_info = vk::FenceCreateInfo::default().flags(vk::FenceCreateFlags::SIGNALED);
            let semaphore_info = vk::SemaphoreCreateInfo::default();
            frames.push(Frame {
                command_buffer,
                in_flight: context
                    .device
                    .create_fence(&fence_info, None)
                    .map_err(|e| format!("create_fence {e:?}"))?,
                image_available: context
                    .device
                    .create_semaphore(&semaphore_info, None)
                    .map_err(|e| format!("create_semaphore {e:?}"))?,
                render_finished: context
                    .device
                    .create_semaphore(&semaphore_info, None)
                    .map_err(|e| format!("create_semaphore {e:?}"))?,
            });
        }

        // Read the extent before the swapchain moves into the struct: the surface may have
        // given us a different size than we asked for.
        let width = swapchain.extent.width;
        let height = swapchain.extent.height;

        // The overlay geometry, uploaded once and never touched again. Unlike the
        // atlases this is not optional: it is 32 bytes of vertices, and a device that
        // cannot allocate that cannot draw a tile either.
        let quad = Quad {
            vertices: Buffer::upload(
                &context.instance,
                context.physical_device,
                &context.device,
                vk::BufferUsageFlags::VERTEX_BUFFER,
                &QUAD_VERTICES,
            )?,
            indices: Buffer::upload(
                &context.instance,
                context.physical_device,
                &context.device,
                vk::BufferUsageFlags::INDEX_BUFFER,
                &QUAD_INDICES,
            )?,
        };

        // The offscreen id-buffer pass for tap picking. Self-contained and format-stable, so it is
        // built once here and survives swapchain rebuilds (only its target is resized).
        log_info("Renderer::new: creating pick pass and uploading atlases");
        let pick = Pick::new(&context, pipeline_cache.handle())?;
        // Everything that compiles a shader has now run once. On a cold cache this is the write
        // that makes every later launch cheap; on a warm one the blob has not grown and this does
        // nothing.
        pipeline_cache.persist(&context.device);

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
        // SAFETY: uploading fresh GPU buffers; the old ones retired above.
        let buffers = unsafe { self.upload_route_buffers(mesh)? };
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
        // SAFETY: uploading fresh GPU buffers; the old ones retired above.
        let buffers = unsafe { self.upload_route_buffers(mesh)? };
        self.rail_lines = Some(buffers);
        Ok(())
    }

    /// Upload a [`RouteMesh`] into GPU [`RouteBuffers`], shared by the route
    /// and rail-lines slots. On failure the vertices are destroyed and the
    /// slot stays cleared rather than half-set.
    ///
    /// # Safety: call only after retiring the slot's previous buffers — a
    /// command buffer submitted last frame may still be reading them.
    unsafe fn upload_route_buffers(&self, mesh: &RouteMesh) -> Result<RouteBuffers, String> {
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
