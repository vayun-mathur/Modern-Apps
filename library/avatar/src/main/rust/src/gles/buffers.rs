//! VAO/VBO pairs: the static avatar upload plus the per-frame bone uniforms.
//!
//! Mirrors `vulkan/buffers.rs` through GL instead of `ash`: `pos@0 (3f) +
//! normal@1 (3f) + uv@2 (2f) + joints@3 (4f) + weights@4 (4f)`, stride 64 (the
//! [`crate::mesh::YuuVertex`] layout), `STATIC_DRAW` storage sized to the cap,
//! `DrawArrays(TRIANGLES)`. The mesh uploads once per surface; bones upload
//! per frame as uniforms.

use crate::gles::renderer::AVATAR_VERT_CAP;
use crate::mesh::{pack_vertices, YuuVertex};
use glow::HasContext as _;
use std::mem;

/// One VAO + VBO pair: vertex layout bound once, store re-sized per upload.
pub struct MeshBuffer {
    /// Vertex array (layout recorded at creation).
    vao: glow::VertexArray,
    /// Vertex buffer (store re-sized on every upload).
    vbo: glow::Buffer,
    /// Vertices in the last upload (the draw count).
    pub count: usize,
    /// Idempotence guard for [`Self::destroy`].
    destroyed: bool,
}

impl MeshBuffer {
    /// Create VAO+VBO and record the skinned layout.
    ///
    /// Stride/offsets derive from `YuuVertex` (`repr(C)`: 12+12+8+16+16 =
    /// 64 bytes) via `size_of`/`offset_of`, mirroring the Vulkan twin — never
    /// hardcode them. Must be called with the EGL context current on this
    /// thread.
    pub fn new(gl: &glow::Context) -> Result<Self, String> {
        let stride = mem::size_of::<YuuVertex>() as i32;
        let off_pos = mem::offset_of!(YuuVertex, pos) as i32;
        let off_normal = mem::offset_of!(YuuVertex, normal) as i32;
        let off_uv = mem::offset_of!(YuuVertex, uv) as i32;
        let off_joints = mem::offset_of!(YuuVertex, joints) as i32;
        let off_weights = mem::offset_of!(YuuVertex, weights) as i32;
        // SAFETY: `gl` is a live glow context with a current EGL context on this thread;
        // stride and attribute offsets are derived directly from `YuuVertex`.
        let (vao, vbo) = unsafe {
            let vao = gl.create_vertex_array().map_err(|e| format!("glGenVertexArrays: {e}"))?;
            let vbo = gl.create_buffer().map_err(|e| format!("glGenBuffers: {e}"))?;
            gl.bind_vertex_array(Some(vao));
            gl.bind_buffer(glow::ARRAY_BUFFER, Some(vbo));
            // pos@0 (3f) + normal@1 (3f) + uv@2 (2f) + joints@3 (4f) + weights@4 (4f).
            gl.enable_vertex_attrib_array(0);
            gl.vertex_attrib_pointer_f32(0, 3, glow::FLOAT, false, stride, off_pos);
            gl.enable_vertex_attrib_array(1);
            gl.vertex_attrib_pointer_f32(1, 3, glow::FLOAT, false, stride, off_normal);
            gl.enable_vertex_attrib_array(2);
            gl.vertex_attrib_pointer_f32(2, 2, glow::FLOAT, false, stride, off_uv);
            gl.enable_vertex_attrib_array(3);
            gl.vertex_attrib_pointer_f32(3, 4, glow::FLOAT, false, stride, off_joints);
            gl.enable_vertex_attrib_array(4);
            gl.vertex_attrib_pointer_f32(4, 4, glow::FLOAT, false, stride, off_weights);
            gl.bind_buffer(glow::ARRAY_BUFFER, None);
            gl.bind_vertex_array(None);
            (vao, vbo)
        };
        Ok(Self { vao, vbo, count: 0, destroyed: false })
    }

    /// Re-size the store and upload `mesh` (capped by the caller).
    pub fn upload(&mut self, gl: &glow::Context, mesh: &[YuuVertex]) {
        if self.destroyed {
            return;
        }
        let bytes = bytes_of(mesh);
        // SAFETY: `gl` is a live glow context with a current EGL context on this thread,
        // and `self.vbo` has not been destroyed.
        unsafe {
            gl.bind_buffer(glow::ARRAY_BUFFER, Some(self.vbo));
            gl.buffer_data_u8_slice(glow::ARRAY_BUFFER, &bytes, glow::STATIC_DRAW);
            gl.bind_buffer(glow::ARRAY_BUFFER, None);
        }
        self.count = mesh.len();
    }

    /// Draw the last upload as `TRIANGLES`.
    pub fn draw(&self, gl: &glow::Context) {
        if self.destroyed || self.count == 0 {
            return;
        }
        // SAFETY: `gl` is a live glow context with a current EGL context on this thread,
        // and `self.vao` holds the attribute bindings for `self.count` uploaded vertices.
        unsafe {
            gl.bind_vertex_array(Some(self.vao));
            gl.draw_arrays(glow::TRIANGLES, 0, self.count as i32);
            gl.bind_vertex_array(None);
        }
    }

    /// Free VAO + VBO. Idempotent.
    pub fn destroy(&mut self, gl: &glow::Context) {
        if self.destroyed {
            return;
        }
        self.destroyed = true;
        // SAFETY: `gl` is the live glow context that created `self.vbo` and `self.vao`,
        // and `self.destroyed` ensures each handle is deleted at most once.
        unsafe {
            gl.delete_buffer(self.vbo);
            gl.delete_vertex_array(self.vao);
        }
        self.count = 0;
    }
}

/// Byte encoding of a vertex slice (stride-64 `YuuVertex`, little-endian).
fn bytes_of(mesh: &[YuuVertex]) -> Vec<u8> {
    pack_vertices(mesh)
}

/// Upload the static avatar mesh (once per surface; capped at the cap).
pub fn upload_avatar_mesh(gl: &glow::Context, buf: &mut MeshBuffer, mesh: &[YuuVertex]) {
    let n = mesh.len().min(AVATAR_VERT_CAP);
    let capped = mesh.get(..n).unwrap_or(mesh);
    buf.upload(gl, capped);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn vertex_layout_and_bytes_of_match_shader_contract() {
        // repr(C) layout: pos 12 + normal 12 + uv 8 + joints 16 + weights 16.
        assert_eq!(mem::size_of::<YuuVertex>(), 64);
        assert_eq!(mem::offset_of!(YuuVertex, pos), 0);
        assert_eq!(mem::offset_of!(YuuVertex, normal), 12);
        assert_eq!(mem::offset_of!(YuuVertex, uv), 24);
        assert_eq!(mem::offset_of!(YuuVertex, joints), 32);
        assert_eq!(mem::offset_of!(YuuVertex, weights), 48);
        assert!(bytes_of(&[]).is_empty());
        let mesh = vec![
            YuuVertex {
                pos: [1.0, 2.0, 3.0],
                normal: [0.0, 1.0, 0.0],
                uv: [0.25, 0.75],
                joints: [1.0, 2.0, 3.0, 4.0],
                weights: [0.4, 0.3, 0.2, 0.1],
            };
            3
        ];
        let bytes = bytes_of(&mesh);
        assert_eq!(bytes.len(), 3 * 64);
        assert_eq!(&bytes[0..4], &1.0f32.to_le_bytes(), "pos.x at offset 0");
        assert_eq!(&bytes[16..20], &1.0f32.to_le_bytes(), "normal.y at offset 16");
        assert_eq!(&bytes[24..28], &0.25f32.to_le_bytes(), "uv.u at offset 24");
        assert_eq!(&bytes[32..36], &1.0f32.to_le_bytes(), "joints[0] at offset 32");
        assert_eq!(&bytes[48..52], &0.4f32.to_le_bytes(), "weights[0] at offset 48");
        assert_eq!(&bytes[60..64], &0.1f32.to_le_bytes(), "weights[3] at offset 60");
    }
}
