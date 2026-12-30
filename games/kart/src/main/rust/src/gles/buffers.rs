//! VAO/VBO pairs: the static track upload plus the per-frame dynamic mesh.
//!
//! Mirrors `vulkan/buffers.rs` through GL instead of `ash`: `pos@0 (3f) +
//! color@1 (3f)`, stride 24 (the [`crate::mesh::KartVertex`] layout),
//! `STATIC_DRAW` storage sized to the caps, `DrawArrays(TRIANGLES)`.
//! `upload_track` re-sizes the store once per race; `upload_dynamic` re-sizes
//! every frame from the race transforms. No mesh budget increase (the sweep is
//! already modest for the 2 GB box).

use crate::gles::renderer::{DYNAMIC_VERT_CAP, TRACK_VERT_CAP};
use crate::mesh::KartVertex;
use glow::HasContext as _;
#[cfg(test)]
mod buffers_tests;

/// One VAO + VBO pair: vertex layout bound once, store re-sized per upload.
pub struct MeshBuffer {
    /// Vertex array (layout recorded at creation).
    vao: glow::VertexArray,
    /// Vertex buffer (store re-sized on every upload).
    vbo: glow::Buffer,
    /// Vertices in the last upload (the draw count).
    pub count: usize,
}

impl MeshBuffer {
    /// Create VAO+VBO and record the stylized PBR `KartVertex` layout (stride 60).
    pub fn new(gl: &glow::Context) -> Result<Self, String> {
        let stride = std::mem::size_of::<KartVertex>() as i32;
        // SAFETY: `gl` was loaded for the current EGL context on the render thread; all attribute
        // offsets and stride come from `KartVertex`.
        let (vao, vbo) = unsafe {
            let vao = gl.create_vertex_array().map_err(|e| format!("glGenVertexArrays: {e}"))?;
            let vbo = gl.create_buffer().map_err(|e| format!("glGenBuffers: {e}"))?;
            gl.bind_vertex_array(Some(vao));
            gl.bind_buffer(glow::ARRAY_BUFFER, Some(vbo));
            // Stylized PBR layout (stride 60): pos@0, normal@1, color@2, uv@3, mat@4.
            gl.enable_vertex_attrib_array(0);
            gl.vertex_attrib_pointer_f32(
                0,
                3,
                glow::FLOAT,
                false,
                stride,
                std::mem::offset_of!(KartVertex, pos) as i32,
            );
            gl.enable_vertex_attrib_array(1);
            gl.vertex_attrib_pointer_f32(
                1,
                3,
                glow::FLOAT,
                false,
                stride,
                std::mem::offset_of!(KartVertex, normal) as i32,
            );
            gl.enable_vertex_attrib_array(2);
            gl.vertex_attrib_pointer_f32(
                2,
                3,
                glow::FLOAT,
                false,
                stride,
                std::mem::offset_of!(KartVertex, color) as i32,
            );
            gl.enable_vertex_attrib_array(3);
            gl.vertex_attrib_pointer_f32(
                3,
                2,
                glow::FLOAT,
                false,
                stride,
                std::mem::offset_of!(KartVertex, uv) as i32,
            );
            gl.enable_vertex_attrib_array(4);
            gl.vertex_attrib_pointer_f32(
                4,
                4,
                glow::FLOAT,
                false,
                stride,
                std::mem::offset_of!(KartVertex, mat) as i32,
            );
            gl.bind_buffer(glow::ARRAY_BUFFER, None);
            gl.bind_vertex_array(None);
            (vao, vbo)
        };
        Ok(Self { vao, vbo, count: 0 })
    }

    /// Re-size the store and upload `mesh` (capped by the caller).
    pub fn upload(&mut self, gl: &glow::Context, mesh: &[KartVertex]) {
        let bytes = bytes_of(mesh);
        // SAFETY: `self.vbo` belongs to `gl` on the render thread and `bytes` is a valid byte slice.
        unsafe {
            gl.bind_buffer(glow::ARRAY_BUFFER, Some(self.vbo));
            gl.buffer_data_u8_slice(glow::ARRAY_BUFFER, &bytes, glow::STATIC_DRAW);
            gl.bind_buffer(glow::ARRAY_BUFFER, None);
        }
        self.count = mesh.len();
    }

    /// Draw the last upload as `TRIANGLES`.
    pub fn draw(&self, gl: &glow::Context) {
        self.draw_range(gl, 0, self.count);
    }

    /// Draw a sub-range `[first..first+count]` of the last upload as `TRIANGLES`.
    pub fn draw_range(&self, gl: &glow::Context, first: usize, count: usize) {
        if count == 0 || first >= self.count {
            return;
        }
        let n = count.min(self.count - first);
        // SAFETY: `self.vao` belongs to `gl` and `first..first+n` lies within the last upload.
        unsafe {
            gl.bind_vertex_array(Some(self.vao));
            gl.draw_arrays(glow::TRIANGLES, first as i32, n as i32);
            gl.bind_vertex_array(None);
        }
    }

    /// Free VAO + VBO.
    pub fn destroy(&mut self, gl: &glow::Context) {
        // SAFETY: `self.vbo` and `self.vao` were created on `gl`; called once during teardown.
        unsafe {
            gl.delete_buffer(self.vbo);
            gl.delete_vertex_array(self.vao);
        }
        self.count = 0;
    }
}

/// Packed little-endian bytes of a vertex slice (`60`-byte `KartVertex` layout).
fn bytes_of(mesh: &[KartVertex]) -> Vec<u8> {
    crate::renderer::pack_vertices_le(mesh)
}

/// Upload the static track mesh (once per race; capped at `TRACK_VERT_CAP`).
pub fn upload_track_mesh(gl: &glow::Context, buf: &mut MeshBuffer, mesh: &[KartVertex]) {
    let n = mesh.len().min(TRACK_VERT_CAP);
    buf.upload(gl, mesh.get(..n).unwrap_or(&[]));
}

/// Upload the per-frame dynamic mesh (capped at `DYNAMIC_VERT_CAP`).
pub fn upload_dynamic_mesh(gl: &glow::Context, buf: &mut MeshBuffer, mesh: &[KartVertex]) {
    let n = mesh.len().min(DYNAMIC_VERT_CAP);
    buf.upload(gl, mesh.get(..n).unwrap_or(&[]));
}
