//! Host-visible Vulkan buffer allocation and aligned SPIR-V word decoding.

use ash::vk;

/// A Vulkan device buffer paired with its host-visible coherent backing memory.
pub struct AllocatedBuffer {
    /// The Vulkan buffer handle.
    pub buffer: vk::Buffer,
    /// Backing host-visible coherent memory.
    pub memory: vk::DeviceMemory,
    /// Requested allocation size (at least 1 byte).
    pub size: vk::DeviceSize,
    /// Idempotence guard for [`Self::destroy`].
    destroyed: bool,
}

impl AllocatedBuffer {
    /// Allocate host-visible coherent memory and bind it to a new buffer. Fails cleanly.
    pub fn new(
        instance: &ash::Instance,
        device: &ash::Device,
        phys: vk::PhysicalDevice,
        size: vk::DeviceSize,
        usage: vk::BufferUsageFlags,
    ) -> Result<Self, String> {
        let alloc_size = size.max(1);
        let info = vk::BufferCreateInfo::default()
            .size(alloc_size)
            .usage(usage)
            .sharing_mode(vk::SharingMode::EXCLUSIVE);
        let properties =
            vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
        // SAFETY: `instance`, `device`, and `phys` are live Vulkan handles from the owning
        // `VulkanContext`; allocated memory satisfies `mem_reqs` before binding to `buffer`.
        unsafe {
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
            Ok(Self { buffer, memory, size: alloc_size, destroyed: false })
        }
    }

    /// Map, copy, and unmap `data` into the buffer.
    ///
    /// Empty uploads are a no-op; slices larger than `self.size` are clamped.
    pub fn upload(&self, device: &ash::Device, data: &[u8]) {
        if self.destroyed || data.is_empty() {
            return;
        }
        let len = data.len().min(self.size as usize);
        if len == 0 {
            return;
        }
        // SAFETY: `self.memory` is a live `HOST_VISIBLE | HOST_COHERENT` allocation of at least
        // `self.size` bytes on `device`, not currently in use by the GPU, and `len <= self.size`.
        unsafe {
            if let Ok(mapped) =
                device.map_memory(self.memory, 0, len as u64, vk::MemoryMapFlags::empty())
            {
                std::ptr::copy_nonoverlapping(data.as_ptr(), mapped.cast::<u8>(), len);
                device.unmap_memory(self.memory);
            }
        }
    }

    /// Free buffer and backing memory. Idempotent.
    pub fn destroy(&mut self, device: &ash::Device) {
        if self.destroyed {
            return;
        }
        self.destroyed = true;
        // SAFETY: `self.destroyed` guarantees each handle is freed at most once on `device`
        // after the GPU is idle.
        unsafe {
            device.destroy_buffer(self.buffer, None);
            device.free_memory(self.memory, None);
        }
    }
}

/// Convert SPIR-V bytes to aligned little-endian `u32` words for `create_shader_module`.
///
/// `include_bytes!` is align-1; reinterpreting its bytes as `*const u32` is UB
/// (misaligned word loads fault on ARM), so decode into an aligned `Vec` safely.
/// Trailing bytes of a non-multiple-of-4 input are dropped.
pub fn spv_words(spv: &[u8]) -> Vec<u32> {
    spv.chunks_exact(4)
        .filter_map(|chunk| <[u8; 4]>::try_from(chunk).ok().map(u32::from_le_bytes))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spv_words_decodes_aligned_and_drops_trailing_bytes() {
        assert!(spv_words(&[]).is_empty());
        assert_eq!(spv_words(&[0x03, 0x02, 0x23, 0x07, 9]), vec![0x0723_0203]);
    }
}
