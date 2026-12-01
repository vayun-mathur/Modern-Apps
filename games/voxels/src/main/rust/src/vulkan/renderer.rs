use crate::texture_atlas::TextureAtlas;
use crate::vulkan::buffers::{AllocatedBuffer, UboData, Vertex as VulkanVertex};
use crate::vulkan::context::VulkanContext;
use crate::vulkan::pipeline::Pipelines;
use crate::vulkan::swapchain::Swapchain;
use crate::world::mesher::MeshData;
use ash::vk;
use glam::{Mat4, Vec3};
use std::collections::HashMap;

mod ubo;
pub use ubo::UboFrame;

// Capacity of the per-frame mob mesh buffers (~a few hundred mobs worth of boxes).
const MAX_ENTITY_VERTS: usize = 24000;
const MAX_ENTITY_INDICES: usize = 36000;

pub struct ChunkGpuMesh {
    pub vertex_buffer: AllocatedBuffer,
    pub index_buffer: AllocatedBuffer,
    pub index_count: u32,
    pub water_vertex_buffer: Option<AllocatedBuffer>,
    pub water_index_buffer: Option<AllocatedBuffer>,
    pub water_index_count: u32,
}

// Gribb-Hartmann frustum planes from a clip matrix (glam column-major, Vulkan z in [0,1]).
fn frustum_planes(m: Mat4) -> [glam::Vec4; 6] {
    let (r0, r1, r2, r3) = (m.row(0), m.row(1), m.row(2), m.row(3));
    [r3 + r0, r3 - r0, r3 + r1, r3 - r1, r2, r3 - r2]
}
fn aabb_in_frustum(planes: &[glam::Vec4; 6], min: Vec3, max: Vec3) -> bool {
    for p in planes {
        let px = if p.x >= 0.0 { max.x } else { min.x };
        let py = if p.y >= 0.0 { max.y } else { min.y };
        let pz = if p.z >= 0.0 { max.z } else { min.z };
        if p.x * px + p.y * py + p.z * pz + p.w < 0.0 {
            return false;
        }
    }
    true
}

pub struct VulkanRenderer {
    pub ctx: VulkanContext,
    pub swapchain: Swapchain,
    pub atlas: TextureAtlas,
    pub entity_atlas: TextureAtlas,
    pub entity_vbuf: AllocatedBuffer,
    pub entity_ibuf: AllocatedBuffer,
    pub entity_index_count: u32,
    pub shadow: crate::vulkan::shadow::ShadowMap,
    pub postfx: crate::vulkan::postfx::PostFx,
    pub pipelines: Pipelines,
    pub command_pool: vk::CommandPool,
    pub command_buffers: Vec<vk::CommandBuffer>,
    pub image_available: Vec<vk::Semaphore>,
    pub render_finished: Vec<vk::Semaphore>,
    pub in_flight_fences: Vec<vk::Fence>,
    pub ubo_buffer: AllocatedBuffer,
    pub ubo_data: UboData,
    pub queued_meshes: HashMap<(i32, i32, i32), Option<MeshData>>,
    pub gpu_meshes: HashMap<(i32, i32, i32), ChunkGpuMesh>,
    pub current_frame: usize,
    pub frame_count: u64,
    pub width: u32,
    pub height: u32,
    // GPU profiling (timestamp queries): [shadow, main, bloom, composite] ms, plus draw stats.
    pub query_pool: vk::QueryPool,
    pub ts_period: f32,
    pub ts_written: Vec<bool>,
    pub pass_ms: [f32; 4],
    pub drawn_sections: u32,
    pub dim: u8, // active dimension (0 overworld, 1 nether, 2 end) — gates sky/cloud passes
    // The window went away (app backgrounded). The swapchain and surface are gone, but the device,
    // pipelines, textures and every chunk mesh are kept so coming back only rebuilds the swapchain.
    pub suspended: bool,
}

include!("renderer_s1.rs");
include!("renderer_s2.rs");
