use ash::vk;
use std::mem;

#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Vertex {
    pub pos: [f32; 3],
    pub uv: [f32; 2],
    pub color: [f32; 3],
    pub ao: f32,
    pub tile_idx: f32,
    pub normal: [f32; 3],
    pub light: f32,
}

impl Vertex {
    /// Serializes this vertex into its exact 56-byte native-endian GPU layout.
    pub fn to_bytes(self) -> [u8; 56] {
        let fields = [
            self.pos[0],
            self.pos[1],
            self.pos[2],
            self.uv[0],
            self.uv[1],
            self.color[0],
            self.color[1],
            self.color[2],
            self.ao,
            self.tile_idx,
            self.normal[0],
            self.normal[1],
            self.normal[2],
            self.light,
        ];
        let mut out = [0u8; 56];
        for (dst, f) in out.chunks_exact_mut(4).zip(fields) {
            dst.copy_from_slice(&f.to_ne_bytes());
        }
        out
    }
    pub fn binding_description() -> vk::VertexInputBindingDescription {
        vk::VertexInputBindingDescription::default()
            .binding(0)
            .stride(mem::size_of::<Self>() as u32)
            .input_rate(vk::VertexInputRate::VERTEX)
    }
    pub fn attribute_descriptions() -> [vk::VertexInputAttributeDescription; 7] {
        [
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(0)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(Vertex, pos) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(1)
                .format(vk::Format::R32G32_SFLOAT)
                .offset(mem::offset_of!(Vertex, uv) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(2)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(Vertex, color) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(3)
                .format(vk::Format::R32_SFLOAT)
                .offset(mem::offset_of!(Vertex, ao) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(4)
                .format(vk::Format::R32_SFLOAT)
                .offset(mem::offset_of!(Vertex, tile_idx) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(5)
                .format(vk::Format::R32G32B32_SFLOAT)
                .offset(mem::offset_of!(Vertex, normal) as u32),
            vk::VertexInputAttributeDescription::default()
                .binding(0)
                .location(6)
                .format(vk::Format::R32_SFLOAT)
                .offset(mem::offset_of!(Vertex, light) as u32),
        ]
    }
}

#[repr(C)]
#[derive(Clone, Copy, Debug)]
pub struct UboData {
    pub view_proj: [[f32; 4]; 4],
    pub sun_dir: [f32; 3],
    pub time: f32,
    pub fog_color: [f32; 3],
    pub fog_density: f32,
    pub player_pos: [f32; 4],
    pub day_factor: f32,
    // Precipitation intensity, 0..1. Sits in what used to be padding, so the std140 layout the shaders
    // see is unchanged.
    pub rain: f32,
    pub _pad: [f32; 2],
    // Inverse of view_proj; the sky pass reconstructs per-pixel world rays from it.
    pub inv_view_proj: [[f32; 4]; 4],
    // Shared lighting used by sky, clouds AND terrain so the whole scene reads as one system.
    pub sun_color: [f32; 3],
    pub cloud_shadow: f32, // strength of cloud shadows cast on terrain (0..1)
    pub ambient_color: [f32; 3],
    pub _pad2: f32,
    // Light-space view-projection for sun shadow mapping (orthographic, from the sun toward the scene).
    pub light_view_proj: [[f32; 4]; 4],
}

impl UboData {
    /// Serializes this uniform block into its exact 288-byte native-endian std140 layout.
    pub fn to_bytes(self) -> [u8; 288] {
        let mut out = [0u8; 288];
        let mut off = 0;
        let mut push = |xs: &[f32]| {
            for &x in xs {
                out[off..off + 4].copy_from_slice(&x.to_ne_bytes());
                off += 4;
            }
        };
        for col in &self.view_proj {
            push(col);
        }
        push(&self.sun_dir);
        push(&[self.time]);
        push(&self.fog_color);
        push(&[self.fog_density]);
        push(&self.player_pos);
        push(&[self.day_factor, self.rain]);
        push(&self._pad);
        for col in &self.inv_view_proj {
            push(col);
        }
        push(&self.sun_color);
        push(&[self.cloud_shadow]);
        push(&self.ambient_color);
        push(&[self._pad2]);
        for col in &self.light_view_proj {
            push(col);
        }
        out
    }
}

impl Default for UboData {
    fn default() -> Self {
        Self {
            view_proj: glam::Mat4::IDENTITY.to_cols_array_2d(),
            sun_dir: [0.2, -1.0, 0.3],
            time: 0.0,
            fog_color: [0.53, 0.81, 0.92],
            fog_density: 0.01,
            player_pos: [0.0, 70.0, 0.0, 0.0],
            day_factor: 1.0,
            rain: 0.0,
            _pad: [0.0; 2],
            inv_view_proj: glam::Mat4::IDENTITY.to_cols_array_2d(),
            sun_color: [1.0, 0.97, 0.9],
            cloud_shadow: 0.6,
            ambient_color: [0.45, 0.55, 0.72],
            _pad2: 0.0,
            light_view_proj: glam::Mat4::IDENTITY.to_cols_array_2d(),
        }
    }
}

pub struct AllocatedBuffer {
    pub buffer: vk::Buffer,
    pub memory: vk::DeviceMemory,
    pub size: vk::DeviceSize,
}

impl AllocatedBuffer {
    /// Allocates a Vulkan buffer and backs it with matching device memory.
    pub fn new(
        instance: &ash::Instance,
        device: &ash::Device,
        phys: vk::PhysicalDevice,
        size: vk::DeviceSize,
        usage: vk::BufferUsageFlags,
        properties: vk::MemoryPropertyFlags,
    ) -> Result<Self, String> {
        let info = vk::BufferCreateInfo::default()
            .size(size.max(1))
            .usage(usage)
            .sharing_mode(vk::SharingMode::EXCLUSIVE);
        // SAFETY: `instance`, `device`, and `phys` belong to the live VulkanContext on the owning
        // engine thread; every handle created here is bound on the same device.
        unsafe {
            let buffer =
                device.create_buffer(&info, None).map_err(|e| format!("create buffer {e:?}"))?;
            let mem_reqs = device.get_buffer_memory_requirements(buffer);
            let mem_props = instance.get_physical_device_memory_properties(phys);
            let mem_type = (0..mem_props.memory_type_count)
                .find(|&i| {
                    (mem_reqs.memory_type_bits & (1 << i)) != 0
                        && mem_props.memory_types[i as usize].property_flags.contains(properties)
                })
                .ok_or_else(|| format!("no mem type {}", size))?;
            let alloc = vk::MemoryAllocateInfo::default()
                .allocation_size(mem_reqs.size)
                .memory_type_index(mem_type);
            let memory =
                device.allocate_memory(&alloc, None).map_err(|e| format!("alloc {e:?}"))?;
            device.bind_buffer_memory(buffer, memory, 0).map_err(|e| format!("bind {e:?}"))?;
            Ok(Self { buffer, memory, size })
        }
    }

    /// Maps `byte_len` bytes of this buffer's host-visible memory and invokes `write` to fill it.
    pub fn upload_with(
        &self,
        device: &ash::Device,
        byte_len: usize,
        write: impl FnOnce(&mut [u8]),
    ) {
        if byte_len == 0 || (byte_len as u64) > self.size {
            return;
        }
        // SAFETY: `self.memory` is a host-visible allocation of at least `byte_len` bytes on
        // `device`, exclusively accessed on the renderer thread while idle or double-buffered.
        unsafe {
            if let Ok(raw) =
                device.map_memory(self.memory, 0, byte_len as u64, vk::MemoryMapFlags::empty())
            {
                let dst = std::slice::from_raw_parts_mut(raw as *mut u8, byte_len);
                write(dst);
                device.unmap_memory(self.memory);
            }
        }
    }

    /// Copies `data` into the mapped buffer memory.
    pub fn upload(&self, device: &ash::Device, data: &[u8]) {
        self.upload_with(device, data.len(), |dst| dst.copy_from_slice(data));
    }

    /// Serializes `verts` directly into the mapped vertex buffer memory without heap allocation.
    pub fn upload_vertices(&self, device: &ash::Device, verts: &[Vertex]) {
        let stride = mem::size_of::<Vertex>();
        self.upload_with(device, mem::size_of_val(verts), |dst| {
            for (chunk, &v) in dst.chunks_exact_mut(stride).zip(verts) {
                chunk.copy_from_slice(&v.to_bytes());
            }
        });
    }

    /// Serializes `indices` directly into the mapped index buffer memory without heap allocation.
    pub fn upload_indices(&self, device: &ash::Device, indices: &[u32]) {
        self.upload_with(device, mem::size_of_val(indices), |dst| {
            for (chunk, &idx) in dst.chunks_exact_mut(4).zip(indices) {
                chunk.copy_from_slice(&idx.to_ne_bytes());
            }
        });
    }

    /// Destroys the buffer and frees its memory.
    pub fn destroy(&mut self, device: &ash::Device) {
        // SAFETY: `self.buffer` and `self.memory` were created on `device`, are destroyed once,
        // and the caller waits for GPU idle before releasing active buffers.
        unsafe {
            device.destroy_buffer(self.buffer, None);
            device.free_memory(self.memory, None);
        }
    }
}

#[cfg(test)]
#[path = "buffers_tests.rs"]
mod buffers_tests;
