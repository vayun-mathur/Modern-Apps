//! Frame renderer: EGL surface, glow program, VAO/VBO uploads, draw + present.
//!
//! The GLES twin of [`crate::vulkan::renderer::KartRenderer`]: `new` brings
//! up EGL, loads glow from `eglGetProcAddress`, compiles/links the program,
//! creates the track + dynamic [`MeshBuffer`]s and uploads the static mesh
//! skeleton, sets viewport + `clear_color(SKY)` + depth `LESS` + cull off;
//! `draw` clears, sets the three uniforms 1:1 for
//! `KartUbo{view_proj,sun_dir,cam_pos}`, draws both meshes, then
//! `swap_buffers` (no fences — the swap is the present). `resize` re-creates
//! the EGL surface on the same context (GL objects survive); `destroy` frees
//! GL objects then tears down EGL. The track mesh uploads once per race via
//! [`Self::upload_track`], exactly like Vulkan.

use crate::gles::buffers::{self, MeshBuffer};
use crate::gles::egl::Egl;
use crate::gles::shaders::{
    self, U_ATLAS, U_CAM_POS, U_FOG_DENSITY, U_SKY_COLOR, U_SUN_DIR, U_TIME, U_UNDERWATER,
    U_VIEW_PROJ,
};
use crate::mesh::KartVertex;
use crate::pbr_atlas::{self, ATLAS_SIZE};
use crate::split_screen::{ViewportPass, ViewportRect, SPLIT_BG_COLOR};
use glow::HasContext as _;

/// Static track mesh budget: circuits with ramps/mag rails/zones/props stay comfortably under 192k verts.
pub const TRACK_VERT_CAP: usize = 196_608;
#[cfg(test)]
mod renderer_tests;
/// Dynamic mesh budget per frame: skybox + 8 glTF/procedural karts + shadows + 512 particles + items.
pub const DYNAMIC_VERT_CAP: usize = 65_536;

/// Sky clear color, shared with the Vulkan clear value and `kart_gles.frag`.
pub const SKY: [f32; 3] = [0.45, 0.68, 0.94];

/// Fixed sun direction (normalized on upload — mirrors the Vulkan UBO fill).
const SUN_DIR: [f32; 3] = [0.35, -1.0, 0.45];

/// Everything needed to draw one GLES frame.
pub struct GlesRenderer {
    /// EGL display/surface/context (RAII; owns the presentation surface).
    egl: Egl,
    /// glow context (function pointers loaded via `eglGetProcAddress`).
    gl: glow::Context,
    /// Linked `kart_gles` program.
    program: glow::Program,
    /// `uViewProj` uniform location.
    u_view_proj: glow::UniformLocation,
    /// `uSunDir` uniform location.
    u_sun_dir: glow::UniformLocation,
    /// `uCamPos` uniform location.
    u_cam_pos: glow::UniformLocation,
    /// `uSkyColor` uniform location.
    u_sky_color: glow::UniformLocation,
    /// `uTime` uniform location.
    u_time: glow::UniformLocation,
    /// `uUnderwater` uniform location.
    u_underwater: glow::UniformLocation,
    /// `uFogDensity` uniform location.
    u_fog_density: glow::UniformLocation,
    /// `uAtlas` sampler uniform location (unit 0).
    u_atlas: glow::UniformLocation,
    /// Procedural 512×512 RGBA8 PBR texture atlas.
    atlas_tex: glow::Texture,
    /// Static track VAO/VBO (re-uploaded per race).
    track: MeshBuffer,
    /// Per-frame dynamic VAO/VBO (skybox, karts, items, shadows, particles).
    dynamic: MeshBuffer,
    /// Current surface width.
    pub width: u32,
    /// Current surface height.
    pub height: u32,
    /// True once [`Self::destroy`] ran (idempotence guard for `Drop`).
    destroyed: bool,
}

impl GlesRenderer {
    /// Create from a live window at `width` x `height`. Fails cleanly (the
    /// caller logs and keeps the placeholder) rather than panicking.
    ///
    /// # Safety
    /// `window` must be a live `ANativeWindow` adopted from the JNI surface
    /// (the caller acquired it via `ANativeWindow_acquire`); ownership moves
    /// to the engine, exactly as on the Vulkan path.
    pub unsafe fn new(
        window: *mut crate::vulkan::context::ANativeWindow,
        width: u32,
        height: u32,
    ) -> Result<Self, String> {
        // SAFETY: Caller guarantees `window` is a live adopted `ANativeWindow`.
        let egl = unsafe { Egl::new(window)? };
        // Validate the loader BEFORE the first real GL call: glow loads
        // lazily, so a null entry point only explodes inside the driver
        // (SIGSEGV in libGLES_mali, no EGL error). Fail to Err here and the
        // caller keeps the placeholder instead of crashing.
        for name in [
            "glCreateShader",
            "glShaderSource",
            "glCompileShader",
            "glCreateProgram",
            "glLinkProgram",
            "glGenBuffers",
            "glBindBuffer",
            "glBufferData",
            "glGenVertexArrays",
            "glBindVertexArray",
            "glViewport",
            "glScissor",
            "glEnable",
            "glDisable",
            "glClearColor",
            "glClear",
            "glGenTextures",
            "glBindTexture",
            "glTexImage2D",
            "glTexParameteri",
            "glActiveTexture",
            "glBlendFunc",
            "glDepthMask",
        ] {
            egl.require_proc(name)?;
        }
        // SAFETY: `egl` has an active ES 3.0 context on this thread and required entry points
        // were verified non-null above.
        let gl =
            unsafe { glow::Context::from_loader_function(|name| egl.proc_address(name).cast()) };
        let program = shaders::compile_program(&gl)?;
        crate::gles::egl::step_log("program compiled+linked");
        let pixels = pbr_atlas::generate_pbr_atlas();
        let sz = ATLAS_SIZE as i32;
        // SAFETY: `gl` is the current ES 3.0 context and `program` was just linked on it;
        // `pixels` holds `ATLAS_SIZE * ATLAS_SIZE * 4` RGBA8 bytes.
        let (
            u_view_proj,
            u_sun_dir,
            u_cam_pos,
            u_sky_color,
            u_time,
            u_underwater,
            u_fog_density,
            u_atlas,
            atlas_tex,
        ) = unsafe {
            let locate = |name: &str| -> Result<glow::UniformLocation, String> {
                gl.get_uniform_location(program, name)
                    .ok_or_else(|| format!("missing uniform {name}"))
            };
            let u_view_proj = locate(U_VIEW_PROJ)?;
            let u_sun_dir = locate(U_SUN_DIR)?;
            let u_cam_pos = locate(U_CAM_POS)?;
            let u_sky_color = locate(U_SKY_COLOR)?;
            let u_time = locate(U_TIME)?;
            let u_underwater = locate(U_UNDERWATER)?;
            let u_fog_density = locate(U_FOG_DENSITY)?;
            let u_atlas = locate(U_ATLAS)?;
            crate::gles::egl::step_log("uniforms located");

            let tex = gl.create_texture().map_err(|e| format!("glGenTextures atlas: {e}"))?;
            gl.bind_texture(glow::TEXTURE_2D, Some(tex));
            gl.tex_parameter_i32(glow::TEXTURE_2D, glow::TEXTURE_MIN_FILTER, glow::LINEAR as i32);
            gl.tex_parameter_i32(glow::TEXTURE_2D, glow::TEXTURE_MAG_FILTER, glow::LINEAR as i32);
            gl.tex_parameter_i32(
                glow::TEXTURE_2D,
                glow::TEXTURE_WRAP_S,
                glow::CLAMP_TO_EDGE as i32,
            );
            gl.tex_parameter_i32(
                glow::TEXTURE_2D,
                glow::TEXTURE_WRAP_T,
                glow::CLAMP_TO_EDGE as i32,
            );
            gl.pixel_store_i32(glow::UNPACK_ALIGNMENT, 1);
            gl.tex_image_2d(
                glow::TEXTURE_2D,
                0,
                glow::RGBA8 as i32,
                sz,
                sz,
                0,
                glow::RGBA,
                glow::UNSIGNED_BYTE,
                Some(&pixels),
            );
            gl.bind_texture(glow::TEXTURE_2D, None);
            (
                u_view_proj,
                u_sun_dir,
                u_cam_pos,
                u_sky_color,
                u_time,
                u_underwater,
                u_fog_density,
                u_atlas,
                tex,
            )
        };
        crate::gles::egl::step_log("pbr atlas texture uploaded");
        let track = MeshBuffer::new(&gl)?;
        crate::gles::egl::step_log("track MeshBuffer created");
        let dynamic = MeshBuffer::new(&gl)?;
        crate::gles::egl::step_log("dynamic MeshBuffer created");
        let renderer = Self {
            egl,
            gl,
            program,
            u_view_proj,
            u_sun_dir,
            u_cam_pos,
            u_sky_color,
            u_time,
            u_underwater,
            u_fog_density,
            u_atlas,
            atlas_tex,
            track,
            dynamic,
            width: width.max(1),
            height: height.max(1),
            destroyed: false,
        };
        renderer.apply_state();
        Ok(renderer)
    }

    /// Upload the static track mesh (once per race; capped at the budget).
    pub fn upload_track(&mut self, mesh: &[KartVertex]) {
        buffers::upload_track_mesh(&self.gl, &mut self.track, mesh);
    }

    /// Draw one single-camera frame (delegates to [`Self::draw_views`]).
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
                width: self.width.max(1),
                height: self.height.max(1),
                seat: 0,
            },
            view_proj,
            cam_pos,
            time: 0.0,
            underwater: 0.0,
        };
        self.draw_views(&[pass], sky_color, track_count, dynamic, dynamic.len())
    }

    /// Draw 1–4 split-screen viewports (opaque PBR + alpha-blended shadows/particles) and swap.
    pub fn draw_views(
        &mut self,
        passes: &[ViewportPass],
        sky_color: [f32; 3],
        track_count: usize,
        dynamic: &[KartVertex],
        opaque_count: usize,
    ) -> Result<(), String> {
        let _ = track_count;
        if passes.is_empty() {
            return Ok(());
        }
        buffers::upload_dynamic_mesh(&self.gl, &mut self.dynamic, dynamic);
        let opq = opaque_count.min(self.dynamic.count);
        let alpha_n = self.dynamic.count.saturating_sub(opq);
        let sun = normalize(SUN_DIR);
        let multi = passes.len() > 1;
        // SAFETY: `self.gl` is the current ES 3.0 context on the render thread; all program,
        // texture, uniform, and VAO handles belong to `self.gl`.
        unsafe {
            self.gl.disable(glow::SCISSOR_TEST);
            let bg = if multi { SPLIT_BG_COLOR } else { sky_color };
            self.gl.clear_color(bg[0], bg[1], bg[2], 1.0);
            self.gl.clear(glow::COLOR_BUFFER_BIT | glow::DEPTH_BUFFER_BIT);
            if multi {
                self.gl.enable(glow::SCISSOR_TEST);
            }
            self.gl.use_program(Some(self.program));
            self.gl.active_texture(glow::TEXTURE0);
            self.gl.bind_texture(glow::TEXTURE_2D, Some(self.atlas_tex));
            self.gl.uniform_1_i32(Some(&self.u_atlas), 0);
            self.gl.uniform_3_f32(Some(&self.u_sun_dir), sun[0], sun[1], sun[2]);
            self.gl.uniform_3_f32(
                Some(&self.u_sky_color),
                sky_color[0],
                sky_color[1],
                sky_color[2],
            );
            self.gl.uniform_1_f32(Some(&self.u_fog_density), 0.0036);
            for pass in passes {
                let r = pass.rect;
                let gl_y = r.to_gl_y(self.height) as i32;
                self.gl.viewport(r.x as i32, gl_y, r.width.max(1) as i32, r.height.max(1) as i32);
                if multi {
                    self.gl.scissor(
                        r.x as i32,
                        gl_y,
                        r.width.max(1) as i32,
                        r.height.max(1) as i32,
                    );
                    self.gl.clear_color(sky_color[0], sky_color[1], sky_color[2], 1.0);
                    self.gl.clear(glow::COLOR_BUFFER_BIT | glow::DEPTH_BUFFER_BIT);
                }
                let flat = flatten(&pass.view_proj);
                self.gl.uniform_matrix_4_f32_slice(Some(&self.u_view_proj), false, &flat);
                self.gl.uniform_3_f32(
                    Some(&self.u_cam_pos),
                    pass.cam_pos[0],
                    pass.cam_pos[1],
                    pass.cam_pos[2],
                );
                self.gl.uniform_1_f32(Some(&self.u_time), pass.time);
                self.gl.uniform_1_f32(Some(&self.u_underwater), pass.underwater);
                self.gl.disable(glow::BLEND);
                self.gl.depth_mask(true);
                self.track.draw(&self.gl);
                self.dynamic.draw_range(&self.gl, 0, opq);
                if alpha_n > 0 {
                    self.gl.enable(glow::BLEND);
                    self.gl.blend_func(glow::SRC_ALPHA, glow::ONE_MINUS_SRC_ALPHA);
                    self.gl.depth_mask(false);
                    self.dynamic.draw_range(&self.gl, opq, alpha_n);
                    self.gl.depth_mask(true);
                    self.gl.disable(glow::BLEND);
                }
            }
            self.gl.bind_texture(glow::TEXTURE_2D, None);
            self.gl.use_program(None);
            if multi {
                self.gl.disable(glow::SCISSOR_TEST);
                self.gl.viewport(0, 0, self.width as i32, self.height as i32);
            }
        }
        self.egl.swap_buffers()
    }

    /// Re-create the EGL surface at the new size on the same context (GL
    /// objects survive, so no re-upload). On failure the caller drops the
    /// renderer and the placeholder covers, as on Vulkan.
    ///
    /// # Safety
    /// `window` must be the live adopted `ANativeWindow`; render thread only.
    pub unsafe fn resize(
        &mut self,
        window: *mut crate::vulkan::context::ANativeWindow,
        width: u32,
        height: u32,
    ) -> Result<(), String> {
        self.width = width.max(1);
        self.height = height.max(1);
        // SAFETY: Caller guarantees `window` is the live adopted `ANativeWindow`.
        unsafe { self.egl.resize(window)? };
        self.apply_state();
        Ok(())
    }

    /// Surface pre-rotation: GLES has no swapchain `currentTransform`, so the
    /// identity (no aspect swap, no Z rotation) — the box is landscape-native.
    pub fn pre_rotation(&self) -> (bool, f32) {
        (false, 0.0)
    }

    /// Free program + VAO/VBOs, then tear down EGL. Idempotent; the engine
    /// releases the window itself.
    pub fn destroy(&mut self) {
        if self.destroyed {
            return;
        }
        self.destroyed = true;
        // SAFETY: `self.gl` is the current ES 3.0 context on the render thread and `destroyed`
        // prevents double-free; child mesh buffers are freed before `self.egl.teardown()`.
        unsafe {
            self.gl.use_program(None);
            self.gl.bind_texture(glow::TEXTURE_2D, None);
            self.gl.delete_texture(self.atlas_tex);
            self.gl.delete_program(self.program);
        }
        self.dynamic.destroy(&self.gl);
        self.track.destroy(&self.gl);
        self.egl.teardown();
    }

    /// Viewport + fixed GL state: depth test `LESS` (matches the Vulkan
    /// pipeline), cull off (matches `CULL_NONE` — winding is as authored
    /// since the GLES shaders carry no Y flip).
    fn apply_state(&self) {
        // SAFETY: `self.gl` is the current ES 3.0 context on the render thread.
        unsafe {
            self.gl.viewport(0, 0, self.width as i32, self.height as i32);
            self.gl.enable(glow::DEPTH_TEST);
            self.gl.depth_func(glow::LESS);
            self.gl.disable(glow::CULL_FACE);
        }
    }
}

impl Drop for GlesRenderer {
    fn drop(&mut self) {
        self.destroy();
    }
}

/// Column-major flatten for `uniform_matrix_4_f32_slice(transpose=false)`:
/// the `[[f32; 4]; 4]` from [`crate::engine::view_proj_for`] is already
/// `to_cols_array_2d`, so concatenation preserves column order.
fn flatten(m: &[[f32; 4]; 4]) -> [f32; 16] {
    let mut out = [0.0f32; 16];
    for (col, column) in m.iter().enumerate() {
        for (row, v) in column.iter().enumerate() {
            out[col * 4 + row] = *v;
        }
    }
    out
}

/// Normalize the fixed sun direction (mirrors the Vulkan UBO fill).
fn normalize(v: [f32; 3]) -> [f32; 3] {
    let len = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt().max(1e-6);
    [v[0] / len, v[1] / len, v[2] / len]
}
