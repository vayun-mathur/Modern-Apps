//! Vertex + uniform buffers: the skinned Yuu vertex format, the bone-matrix
//! UBO, and the host-visible upload helper.
//!
//! Same arrangement as games/kart `vulkan/buffers.rs`: one `AllocatedBuffer`
//! (buffer + memory + size) with an `upload` that maps, copies, and unmaps.
//! The avatar mesh is small (one hero instance), so a single static upload
//! plus per-frame UBO updates stays comfortably in budget.
use crate::avatar::MAX_BONES;
use crate::mesh::YuuVertex;
use ash::vk;
use std::mem;
#[cfg(test)]
mod buffers_tests;

/// One skinned vertex: position + normal + UV + joints + weights. Layout must
/// match `yuu_avatar.vert` (locations 0..4).
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct YuuVkVertex {
    /// Model-space position.
    pub pos: [f32; 3],
    /// Model-space normal.
    pub normal: [f32; 3],
    /// Albedo UV.
    pub uv: [f32; 2],
    /// Bone indices into the UBO order (floats — Mali note on YuuVertex).
    pub joints: [f32; 4],
    /// Bone weights (normalized).
    pub weights: [f32; 4],
}

impl From<&YuuVertex> for YuuVkVertex {
    fn from(v: &YuuVertex) -> Self {
        Self { pos: v.pos, normal: v.normal, uv: v.uv, joints: v.joints, weights: v.weights }
    }
}

impl YuuVkVertex {
    /// Single binding, stride = struct size, per-vertex rate.
    pub fn binding_description() -> vk::VertexInputBindingDescription {
        vk::VertexInputBindingDescription::default()
            .binding(0)
            .stride(mem::size_of::<Self>() as u32)
            .input_rate(vk::VertexInputRate::VERTEX)
    }

    /// Five attributes: `vec3 pos` at 0, `vec3 normal` at 1, `vec2 uv` at 2,
    /// `vec4 joints` at 3, `vec4 weights` at 4 (floats — Mali note).
    pub fn attribute_descriptions() -> [vk::VertexInputAttributeDescription; 5] {
        [
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(0)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(YuuVkVertex, pos) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(1)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(YuuVkVertex, normal) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(2)
                .format(vk::Format::R32G32_SFLOAT)
                .offset(mem::offset_of!(YuuVkVertex, uv) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(3)
                .format(vk::Format::R32G32B32A32_SFLOAT)
                .offset(mem::offset_of!(YuuVkVertex, joints) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(4)
                .format(vk::Format::R32G32B32A32_SFLOAT)
                .offset(mem::offset_of!(YuuVkVertex, weights) as u32),
        ]
    }
}

/// Uniforms for `yuu_avatar.vert`/`yuu_avatar.frag`: view-projection, sun,
/// camera, plus the bone matrices. `#[repr(C)]` + explicit padding so the
/// host layout matches std140.
#[repr(C)]
#[derive(Clone, Copy, Debug)]
pub struct YuuUbo {
    /// `view * proj` (the Y flip lives in the shader, not here).
    pub view_proj: [[f32; 4]; 4],
    /// Fixed sun direction (normalized on upload).
    pub sun_dir: [f32; 3],
    /// std140 pad.
    pub _pad0: f32,
    /// Preview-cam world position (the fade origin).
    pub cam_pos: [f32; 3],
    /// std140 pad.
    pub _pad1: f32,
    /// Bone matrices in UBO joint order.
    pub bones: [[[f32; 4]; 4]; MAX_BONES],
}

impl Default for YuuUbo {
    fn default() -> Self {
        Self {
            view_proj: glam::Mat4::IDENTITY.to_cols_array_2d(),
            sun_dir: [0.35, -1.0, 0.45],
            _pad0: 0.0,
            cam_pos: [0.0, 1.1, 2.6],
            _pad1: 0.0,
            bones: [[[0.0; 4]; 4]; MAX_BONES],
        }
    }
}

impl YuuUbo {
    /// Pack the UBO into tightly packed std140 little-endian bytes without raw
    /// struct-to-slice reinterpretation.
    pub fn encode_le_bytes(&self) -> [u8; mem::size_of::<Self>()] {
        let mut out = [0u8; mem::size_of::<Self>()];
        let mut offset = 0usize;
        let mut push_f32 = |v: f32| {
            if let Some(dst) = out.get_mut(offset..offset + 4) {
                dst.copy_from_slice(&v.to_le_bytes());
            }
            offset += 4;
        };
        for col in self.view_proj {
            for v in col {
                push_f32(v);
            }
        }
        for v in self.sun_dir {
            push_f32(v);
        }
        push_f32(self._pad0);
        for v in self.cam_pos {
            push_f32(v);
        }
        push_f32(self._pad1);
        for bone in self.bones {
            for col in bone {
                for v in col {
                    push_f32(v);
                }
            }
        }
        out
    }
}

pub use gpu_support::AllocatedBuffer;
