//! Renderer seam: which GPU backend drew the frame.
//!
//! Vulkan wins where drivers exist (64-bit phones); GLES covers Vulkan-less
//! boxes (ONN 4K, Mali-G31). Split out of `engine.rs` along module lines so
//! neither file trips the 500-line Rust gate. `engine.rs` owns the race, the
//! lifecycle, and the tick; this module owns the backend dispatch.

use crate::gles::renderer::GlesRenderer;
use crate::mesh::KartVertex;
use crate::split_screen::ViewportPass;
use crate::vulkan::renderer::KartRenderer;
#[cfg(test)]
mod renderer_tests;

/// Which GPU backend drew the frame. `create_renderer` tries Vulkan first,
/// falls back to GLES, and fails only when both fail.
pub enum Renderer {
    /// Vulkan path (`ash` loaded): instance + swapchain + pipeline.
    /// Boxed so the enum stays pointer-sized (both renderers are large).
    Vulkan(Box<KartRenderer>),
    /// GLES 3.0 path (`glow` + `khronos-egl`): EGL surface + GL program.
    /// Boxed for the same reason as the Vulkan variant.
    Gles(Box<GlesRenderer>),
}

impl Renderer {
    /// Current surface width (either backend).
    pub fn width(&self) -> u32 {
        match self {
            Self::Vulkan(r) => r.width,
            Self::Gles(r) => r.width,
        }
    }

    /// Current surface height (either backend).
    pub fn height(&self) -> u32 {
        match self {
            Self::Vulkan(r) => r.height,
            Self::Gles(r) => r.height,
        }
    }

    /// Surface pre-rotation for [`crate::engine::view_proj_for`]: the
    /// swapchain's `currentTransform` on Vulkan, identity on GLES
    /// (landscape-native box).
    pub fn pre_rotation(&self) -> (bool, f32) {
        match self {
            Self::Vulkan(r) => r.swap.pre_rotation(),
            Self::Gles(r) => r.pre_rotation(),
        }
    }

    /// Upload the static track mesh (once per race; capped per backend).
    pub fn upload_track(&mut self, mesh: &[KartVertex]) {
        match self {
            Self::Vulkan(r) => r.upload_track(mesh),
            Self::Gles(r) => r.upload_track(mesh),
        }
    }

    /// Draw one frame. `track_count` is the vertex count from the last
    /// [`Self::upload_track`].
    pub fn draw(
        &mut self,
        view_proj: [[f32; 4]; 4],
        cam_pos: [f32; 3],
        sky_color: [f32; 3],
        track_count: usize,
        dynamic: &[KartVertex],
    ) -> Result<(), String> {
        match self {
            Self::Vulkan(r) => r.draw(view_proj, cam_pos, sky_color, track_count, dynamic),
            Self::Gles(r) => r.draw(view_proj, cam_pos, sky_color, track_count, dynamic),
        }
    }

    /// Draw 1–4 split-screen viewports into the swapchain/EGL surface.
    pub fn draw_views(
        &mut self,
        passes: &[ViewportPass],
        sky_color: [f32; 3],
        track_count: usize,
        dynamic: &[KartVertex],
        opaque_count: usize,
    ) -> Result<(), String> {
        match self {
            Self::Vulkan(r) => r.draw_views(passes, sky_color, track_count, dynamic, opaque_count),
            Self::Gles(r) => r.draw_views(passes, sky_color, track_count, dynamic, opaque_count),
        }
    }

    /// Free everything except the window (the engine releases that itself).
    pub fn destroy(&mut self) {
        match self {
            Self::Vulkan(r) => r.destroy(),
            Self::Gles(r) => r.destroy(),
        }
    }

    /// Tear down the Vulkan instance + device. No-op on GLES (the EGL
    /// display/context teardown already happened in [`Self::destroy`]).
    pub fn destroy_context(&mut self) {
        if let Self::Vulkan(r) = self {
            r.ctx.destroy();
        }
    }

    /// Build the winning backend for `window`: GLES-first on 32-bit (where a
    /// `libvulkan.so` loader stub with no driver behind it SIGSEGVs inside
    /// `create_instance` instead of returning an error — no `Result` can
    /// catch that, so never touch the stub unless GLES itself fails),
    /// Vulkan-first on 64-bit. `Err` only when both backends fail.
    ///
    /// # Safety
    /// `window` must be a live adopted `ANativeWindow`; ownership stays with
    /// the engine (released on destroy), as on the Vulkan path.
    pub unsafe fn select(
        window: *mut crate::vulkan::context::ANativeWindow,
        width: i32,
        height: i32,
        state_width: u32,
        state_height: u32,
    ) -> Result<Self, String> {
        let try_gles = || {
            // SAFETY: Caller guarantees `window` is a live adopted `ANativeWindow`.
            unsafe { GlesRenderer::new(window, state_width, state_height) }
                .map(|r| Self::Gles(Box::new(r)))
        };
        let try_vk = || {
            // SAFETY: Caller guarantees `window` is a live adopted `ANativeWindow`.
            unsafe { crate::engine::try_vulkan(window, width, height, state_width, state_height) }
        };
        #[cfg(target_pointer_width = "32")]
        {
            match try_gles() {
                Ok(r) => {
                    crate::engine::log_backend("GLES");
                    Ok(r)
                }
                Err(gles_err) => match try_vk() {
                    Ok(r) => {
                        crate::engine::log_backend(&format!(
                            "Vulkan (GLES init failed: {gles_err})"
                        ));
                        Ok(r)
                    }
                    Err(vulkan_err) => {
                        Err(format!("no renderer (GLES: {gles_err}; Vulkan: {vulkan_err})"))
                    }
                },
            }
        }
        #[cfg(not(target_pointer_width = "32"))]
        {
            match try_vk() {
                Ok(r) => {
                    crate::engine::log_backend("Vulkan");
                    Ok(r)
                }
                Err(vulkan_err) => match try_gles() {
                    Ok(r) => {
                        crate::engine::log_backend(&format!(
                            "GLES (Vulkan init failed: {vulkan_err})"
                        ));
                        Ok(r)
                    }
                    Err(gles_err) => {
                        Err(format!("no renderer (Vulkan: {vulkan_err}; GLES: {gles_err})"))
                    }
                },
            }
        }
    }
}

/// Pack stylized PBR [`KartVertex`] slices into tight little-endian GPU bytes (`60` bytes/vertex).
pub(crate) fn pack_vertices_le(mesh: &[KartVertex]) -> Vec<u8> {
    let mut out = Vec::with_capacity(std::mem::size_of_val(mesh));
    for v in mesh {
        let mut bytes = [0u8; 60];
        let floats = [
            v.pos[0],
            v.pos[1],
            v.pos[2],
            v.normal[0],
            v.normal[1],
            v.normal[2],
            v.color[0],
            v.color[1],
            v.color[2],
            v.uv[0],
            v.uv[1],
            v.mat[0],
            v.mat[1],
            v.mat[2],
            v.mat[3],
        ];
        for (chunk, f) in bytes.chunks_exact_mut(4).zip(floats) {
            chunk.copy_from_slice(&f.to_le_bytes());
        }
        out.extend_from_slice(&bytes);
    }
    out
}
