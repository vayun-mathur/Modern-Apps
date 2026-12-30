//! Vertex + uniform buffers: the kart vertex format, the view-projection
//! UBO, and the host-visible upload helper.
//!
//! Same arrangement as games/voxels `vulkan/buffers.rs`: one
//! `AllocatedBuffer` (buffer + memory + size) with an `upload` that maps,
//! copies, and unmaps. The world is small (one oval + ≤8 karts), so per-frame
//! full re-uploads of the dynamic mesh stay comfortably in budget.
use ash::vk;
use std::mem;
#[cfg(test)]
mod buffers_tests;

/// One stylized PBR vertex: mirrors [`crate::mesh::KartVertex`] (60 bytes, 4-byte aligned).
/// Layout must match `kart.vert` (`0=pos, 1=normal, 2=color, 3=uv, 4=mat`).
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct KartVkVertex {
    /// World position (`location 0`).
    pub pos: [f32; 3],
    /// World-space surface normal (`location 1`).
    pub normal: [f32; 3],
    /// Base albedo RGB (`location 2`).
    pub color: [f32; 3],
    /// PBR texture atlas UV (`location 3`).
    pub uv: [f32; 2],
    /// Material vector `[roughness, clearcoat_or_metal, emissive, tex_flag]` (`location 4`).
    pub mat: [f32; 4],
}

impl KartVkVertex {
    /// Single binding, stride = struct size (`60` bytes), per-vertex rate.
    pub fn binding_description() -> vk::VertexInputBindingDescription {
        vk::VertexInputBindingDescription::default()
            .binding(0)
            .stride(mem::size_of::<Self>() as u32)
            .input_rate(vk::VertexInputRate::VERTEX)
    }

    /// Five attributes: `pos@0`, `normal@1`, `color@2`, `uv@3`, `mat@4`.
    pub fn attribute_descriptions() -> [vk::VertexInputAttributeDescription; 5] {
        [
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(0)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(KartVkVertex, pos) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(1)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(KartVkVertex, normal) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(2)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(KartVkVertex, color) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(3)
                .format(vk::Format::R32G32_SFLOAT)
                .offset(mem::offset_of!(KartVkVertex, uv) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(4)
                .format(vk::Format::R32G32B32A32_SFLOAT)
                .offset(mem::offset_of!(KartVkVertex, mat) as u32),
        ]
    }
}

/// Uniforms for `kart.vert`/`kart.frag`: view-projection, sun+time, camera+underwater, sky+fog.
/// `#[repr(C)]` std140 layout (`112` bytes).
#[repr(C)]
#[derive(Clone, Copy, Debug)]
pub struct KartUbo {
    /// `view * proj` (the Y flip lives in the shader, not here).
    pub view_proj: [[f32; 4]; 4],
    /// Fixed sun direction (normalized on upload).
    pub sun_dir: [f32; 3],
    /// Elapsed race time in seconds (drives scrolling chevrons & caustics).
    pub time: f32,
    /// Chase-cam world position (fog & Fresnel origin).
    pub cam_pos: [f32; 3],
    /// Underwater caustic & fog blend (`0.0..=1.0`).
    pub underwater: f32,
    /// Per-track sky/fog RGB.
    pub sky_color: [f32; 3],
    /// Atmospheric distance fog density coefficient.
    pub fog_density: f32,
}

impl Default for KartUbo {
    fn default() -> Self {
        Self {
            view_proj: glam::Mat4::IDENTITY.to_cols_array_2d(),
            sun_dir: [0.35, -1.0, 0.45],
            time: 0.0,
            cam_pos: [0.0, 4.0, 20.0],
            underwater: 0.0,
            sky_color: [0.45, 0.68, 0.94],
            fog_density: 0.0036,
        }
    }
}

impl KartUbo {
    /// Pack the std140 uniform struct into little-endian bytes (`112` bytes, no padding).
    pub fn to_le_bytes(self) -> [u8; 112] {
        let mut out = [0u8; 112];
        let floats = [
            self.view_proj[0][0],
            self.view_proj[0][1],
            self.view_proj[0][2],
            self.view_proj[0][3],
            self.view_proj[1][0],
            self.view_proj[1][1],
            self.view_proj[1][2],
            self.view_proj[1][3],
            self.view_proj[2][0],
            self.view_proj[2][1],
            self.view_proj[2][2],
            self.view_proj[2][3],
            self.view_proj[3][0],
            self.view_proj[3][1],
            self.view_proj[3][2],
            self.view_proj[3][3],
            self.sun_dir[0],
            self.sun_dir[1],
            self.sun_dir[2],
            self.time,
            self.cam_pos[0],
            self.cam_pos[1],
            self.cam_pos[2],
            self.underwater,
            self.sky_color[0],
            self.sky_color[1],
            self.sky_color[2],
            self.fog_density,
        ];
        for (chunk, f) in out.chunks_exact_mut(4).zip(floats) {
            chunk.copy_from_slice(&f.to_le_bytes());
        }
        out
    }
}

/// A device buffer with its memory: the unit everything else allocates.
pub struct AllocatedBuffer {
    /// The Vulkan buffer.
    pub buffer: vk::Buffer,
    /// Its backing memory.
    pub memory: vk::DeviceMemory,
    /// Requested size (allocation may be larger).
    pub size: vk::DeviceSize,
}

impl AllocatedBuffer {
    /// Allocate host-visible coherent memory and bind it. Fails cleanly.
    pub fn new(
        instance: &ash::Instance,
        device: &ash::Device,
        phys: vk::PhysicalDevice,
        size: vk::DeviceSize,
        usage: vk::BufferUsageFlags,
    ) -> Result<Self, String> {
        let info = vk::BufferCreateInfo::default()
            .size(size.max(1))
            .usage(usage)
            .sharing_mode(vk::SharingMode::EXCLUSIVE);
        let properties =
            vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
        // SAFETY: `instance`, `device`, and `phys` come from a live `VulkanContext`, and the
        // allocated memory satisfies `mem_reqs` before binding to `buffer`.
        let (buffer, memory) = unsafe {
            let buffer =
                device.create_buffer(&info, None).map_err(|e| format!("create buffer {e:?}"))?;
            let mem_reqs = device.get_buffer_memory_requirements(buffer);
            let mem_props = instance.get_physical_device_memory_properties(phys);
            let mem_type = (0..mem_props.memory_type_count)
                .find(|&i| {
                    (mem_reqs.memory_type_bits & (1 << i)) != 0
                        && mem_props
                            .memory_types
                            .get(i as usize)
                            .is_some_and(|t| t.property_flags.contains(properties))
                })
                .ok_or_else(|| format!("no mem type {size}"))?;
            let alloc = vk::MemoryAllocateInfo::default()
                .allocation_size(mem_reqs.size)
                .memory_type_index(mem_type);
            let memory =
                device.allocate_memory(&alloc, None).map_err(|e| format!("alloc {e:?}"))?;
            device.bind_buffer_memory(buffer, memory, 0).map_err(|e| format!("bind {e:?}"))?;
            (buffer, memory)
        };
        Ok(Self { buffer, memory, size })
    }

    /// Map, copy, unmap. Empty uploads are a no-op.
    pub fn upload(&self, device: &ash::Device, data: &[u8]) {
        let len = data.len().min(self.size as usize);
        if len == 0 {
            return;
        }
        // SAFETY: `self.memory` is host-visible coherent memory of at least `self.size` bytes
        // created on `device`; `len <= data.len()` and `len <= self.size`, and the renderer
        // waits on the frame fence before uploading.
        unsafe {
            if let Ok(ptr) =
                device.map_memory(self.memory, 0, len as u64, vk::MemoryMapFlags::empty())
            {
                ptr.cast::<u8>().copy_from_nonoverlapping(data.as_ptr(), len);
                device.unmap_memory(self.memory);
            }
        }
    }

    /// Free memory + buffer.
    pub fn destroy(&mut self, device: &ash::Device) {
        // SAFETY: `self.buffer` and `self.memory` were allocated on `device`; called once during
        // `KartRenderer::destroy` after `device_wait_idle`.
        unsafe {
            device.destroy_buffer(self.buffer, None);
            device.free_memory(self.memory, None);
        }
    }
}
