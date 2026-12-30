//! Device memory and the buffers geometry lives in.
//!
//! # Host-visible vertex buffers, and no staging copies
//!
//! On a desktop GPU you upload through a staging buffer because device memory is across
//! a PCIe bus. Mobile GPUs are **unified memory** — Adreno and Mali both expose memory
//! that is `DEVICE_LOCAL | HOST_VISIBLE` — so the vertex data can be written straight
//! into the buffer the GPU reads, and the staging buffer, its allocation, the copy
//! command and the barrier all disappear.
//!
//! That matters here more than usual: tiles arrive continuously while panning, so an
//! upload happens several times a second, and the plan expects the CPU to be the
//! bottleneck.

use ash::vk;

/// A scalar element that can be written into host-visible Vulkan buffer memory
/// as little-endian bytes without raw-pointer type punning.
pub trait GpuScalar: Copy {
    fn write_le_bytes(slice: &[Self], dst: &mut [u8]);
}

impl GpuScalar for u8 {
    fn write_le_bytes(slice: &[Self], dst: &mut [u8]) {
        dst.copy_from_slice(slice);
    }
}

impl GpuScalar for f32 {
    fn write_le_bytes(slice: &[Self], dst: &mut [u8]) {
        for (chunk, &v) in dst.chunks_exact_mut(4).zip(slice) {
            chunk.copy_from_slice(&v.to_le_bytes());
        }
    }
}

impl GpuScalar for u32 {
    fn write_le_bytes(slice: &[Self], dst: &mut [u8]) {
        for (chunk, &v) in dst.chunks_exact_mut(4).zip(slice) {
            chunk.copy_from_slice(&v.to_le_bytes());
        }
    }
}

/// A buffer and the memory behind it.
pub struct Buffer {
    pub buffer: vk::Buffer,
    pub memory: vk::DeviceMemory,
    pub size: vk::DeviceSize,
}

impl Buffer {
    /// Allocate a host-writable buffer and fill it with `contents`.
    ///
    /// `device` must outlive the returned buffer; call [`Buffer::destroy`] before dropping it.
    pub fn upload<T: GpuScalar>(
        instance: &ash::Instance,
        physical_device: vk::PhysicalDevice,
        device: &ash::Device,
        usage: vk::BufferUsageFlags,
        contents: &[T],
    ) -> Result<Buffer, String> {
        let size = std::mem::size_of_val(contents) as vk::DeviceSize;
        if size == 0 {
            return Err("refusing to allocate a zero-length buffer".into());
        }

        let create_info = vk::BufferCreateInfo::default()
            .size(size)
            .usage(usage)
            .sharing_mode(vk::SharingMode::EXCLUSIVE);
        // SAFETY: `device` is a live Vulkan device matching `instance` and `physical_device`;
        // `mapped` points to `size` writable host-coherent bytes of `memory` until `unmap_memory`.
        unsafe {
            let buffer = device
                .create_buffer(&create_info, None)
                .map_err(|e| format!("create_buffer {e:?}"))?;

            let requirements = device.get_buffer_memory_requirements(buffer);
            let memory_type = match host_visible_memory_type(
                instance,
                physical_device,
                requirements.memory_type_bits,
            ) {
                Some(t) => t,
                None => {
                    device.destroy_buffer(buffer, None);
                    return Err("no host-visible memory type for a vertex buffer".into());
                }
            };

            let allocate = vk::MemoryAllocateInfo::default()
                .allocation_size(requirements.size)
                .memory_type_index(memory_type);
            let memory = match device.allocate_memory(&allocate, None) {
                Ok(m) => m,
                Err(e) => {
                    device.destroy_buffer(buffer, None);
                    return Err(format!("allocate_memory {e:?}"));
                }
            };
            if let Err(e) = device.bind_buffer_memory(buffer, memory, 0) {
                device.free_memory(memory, None);
                device.destroy_buffer(buffer, None);
                return Err(format!("bind_buffer_memory {e:?}"));
            }

            // HOST_COHERENT, so no explicit flush is needed.
            match device.map_memory(memory, 0, size, vk::MemoryMapFlags::empty()) {
                Ok(mapped) => {
                    let dst = std::slice::from_raw_parts_mut(mapped.cast::<u8>(), size as usize);
                    T::write_le_bytes(contents, dst);
                    device.unmap_memory(memory);
                }
                Err(e) => {
                    device.free_memory(memory, None);
                    device.destroy_buffer(buffer, None);
                    return Err(format!("map_memory {e:?}"));
                }
            }

            Ok(Buffer { buffer, memory, size })
        }
    }

    /// Write `contents` into `[offset, offset + bytes)` of this host-coherent buffer.
    pub fn write_range<T: GpuScalar>(
        &self,
        device: &ash::Device,
        offset: vk::DeviceSize,
        contents: &[T],
    ) -> bool {
        if contents.is_empty() {
            return true;
        }
        let size = std::mem::size_of_val(contents) as vk::DeviceSize;
        if offset.checked_add(size).is_none_or(|end| end > self.size) {
            return false;
        }
        // SAFETY: `[offset, offset + size)` is within `self.size` of this host-coherent
        // allocation; `mapped` is valid for `size` writable bytes until `unmap_memory`.
        unsafe {
            let Ok(mapped) =
                device.map_memory(self.memory, offset, size, vk::MemoryMapFlags::empty())
            else {
                return false;
            };
            let dst = std::slice::from_raw_parts_mut(mapped.cast::<u8>(), size as usize);
            T::write_le_bytes(contents, dst);
            device.unmap_memory(self.memory);
        }
        true
    }

    /// Read a native-endian `u32` from byte offset 0 of this host-coherent buffer.
    pub fn read_u32(&self, device: &ash::Device) -> Result<u32, String> {
        if self.size < 4 {
            return Err("buffer smaller than 4 bytes".into());
        }
        // SAFETY: `self.size >= 4` and `self.memory` is host-coherent; `mapped` points to
        // 4 readable bytes until `unmap_memory`.
        unsafe {
            let mapped = device
                .map_memory(self.memory, 0, 4, vk::MemoryMapFlags::empty())
                .map_err(|e| format!("map_memory {e:?}"))?;
            let src = std::slice::from_raw_parts(mapped.cast::<u8>(), 4);
            let mut bytes = [0u8; 4];
            bytes.copy_from_slice(src);
            device.unmap_memory(self.memory);
            Ok(u32::from_ne_bytes(bytes))
        }
    }

    /// Destroy the buffer and free its memory (call once the device is idle or no in-flight
    /// command buffer references it).
    pub fn destroy(&self, device: &ash::Device) {
        // SAFETY: `self.buffer` and `self.memory` belong to `device` and are not in use.
        unsafe {
            device.destroy_buffer(self.buffer, None);
            device.free_memory(self.memory, None);
        }
    }
}

fn find_memory_type(
    properties: &vk::PhysicalDeviceMemoryProperties,
    allowed: u32,
    flags: vk::MemoryPropertyFlags,
) -> Option<u32> {
    (0..properties.memory_type_count).find(|&i| {
        allowed & (1 << i) != 0
            && properties.memory_types[i as usize].property_flags.contains(flags)
    })
}

/// The memory type a host-written buffer should live in.
///
/// Prefer memory that is both device-local and host-visible, which on a unified mobile GPU is the
/// common case and needs no staging copy. Fall back to plain host-visible, which is always present.
fn host_visible_memory_type(
    instance: &ash::Instance,
    physical_device: vk::PhysicalDevice,
    allowed: u32,
) -> Option<u32> {
    // SAFETY: `physical_device` belongs to `instance`.
    let properties = unsafe { instance.get_physical_device_memory_properties(physical_device) };
    find_memory_type(
        &properties,
        allowed,
        vk::MemoryPropertyFlags::DEVICE_LOCAL
            | vk::MemoryPropertyFlags::HOST_VISIBLE
            | vk::MemoryPropertyFlags::HOST_COHERENT,
    )
    .or_else(|| {
        find_memory_type(
            &properties,
            allowed,
            vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT,
        )
    })
}

/// Alignment every suballocation starts at.
///
/// Vulkan puts no alignment requirement on a vertex buffer bind offset and requires only 4 for a
/// `UINT32` index buffer, so this is headroom rather than a rule: attribute fetch off a poorly
/// aligned address is measurably slower on some mobile hardware, and at this block size the
/// padding is free.
const SCRATCH_ALIGN: vk::DeviceSize = 64;

/// How big a block is when the ring has to grow. One block covers a whole frame's symbol geometry
/// on any realistic screenful, so the steady state is a single block and no allocation at all.
const SCRATCH_BLOCK: vk::DeviceSize = 2 * 1024 * 1024;

/// A persistent bump allocator for the geometry a single frame throws away.
///
/// Symbol batches used to take a fresh [`Buffer::upload`] per vertex and index buffer per draw —
/// two `vkAllocateMemory` per tile per symbol layer per size batch, several hundred device
/// allocations in a frame. That is the canonical Vulkan antipattern rather than merely a slow one:
/// `maxMemoryAllocationCount` is commonly around 4096, so the old path was a few busy frames from
/// the hard limit, and no driver optimises for it.
///
/// Instead each frame in flight owns one ring. Memory is allocated once, stays mapped for its whole
/// life, and a draw gets an offset into it. [`reset`](Self::reset) hands the whole ring back at the
/// top of the frame, once the fence says that frame's previous commands have retired.
#[derive(Default)]
pub struct ScratchRing {
    blocks: Vec<ScratchBlock>,
    /// The block [`push`](Self::push) is filling. Earlier blocks had something not fit, and their
    /// leftover tail is given up rather than tracked — a bump allocator that reset every frame
    /// gains nothing from a free list.
    cursor: usize,
}

struct ScratchBlock {
    buffer: vk::Buffer,
    memory: vk::DeviceMemory,
    /// Mapped for the block's whole life. The memory is `HOST_COHERENT`, so writes need no flush.
    mapped: *mut u8,
    capacity: vk::DeviceSize,
    used: vk::DeviceSize,
}

impl ScratchRing {
    /// Give the whole ring back, so the next frame writes over it.
    ///
    /// Only the write cursor is rewound; the blocks themselves are kept, which is the point. So a
    /// ring holds its high-water mark — one unusually label-dense frame pins its blocks for the
    /// life of the renderer, in 2 MiB steps. That is the trade being made: a bounded, small amount
    /// of retained memory in exchange for no device allocation on the frame path.
    ///
    /// Call only after the frame that last wrote through this ring has completed.
    pub fn reset(&mut self) {
        for block in &mut self.blocks {
            block.used = 0;
        }
        self.cursor = 0;
    }

    /// Copy `contents` into the ring; return the buffer to bind and the byte offset to bind it at.
    ///
    /// `None` for an empty slice, and when the ring had to grow and the allocation failed. The
    /// caller answers both by skipping the draw, so they are not worth distinguishing. There is
    /// nothing to unwind: a failed push consumed no space, and a successful one that a later push
    /// abandons is reclaimed by the next [`reset`](Self::reset).
    pub fn push<T: GpuScalar>(
        &mut self,
        instance: &ash::Instance,
        physical_device: vk::PhysicalDevice,
        device: &ash::Device,
        contents: &[T],
    ) -> Option<(vk::Buffer, vk::DeviceSize)> {
        let size = std::mem::size_of_val(contents) as vk::DeviceSize;
        if size == 0 {
            return None;
        }
        loop {
            if self.cursor == self.blocks.len() {
                let capacity = align_up(size).max(SCRATCH_BLOCK);
                self.blocks.push(ScratchBlock::new(instance, physical_device, device, capacity)?);
            }
            let block = self.blocks.get_mut(self.cursor)?;
            let offset = align_up(block.used);
            if offset.checked_add(size).is_some_and(|end| end <= block.capacity) {
                block.used = offset + size;
                // SAFETY: `block.mapped` stays persistently mapped for `block.capacity`
                // host-coherent bytes, and `offset + size <= block.capacity`.
                unsafe {
                    let dst = std::slice::from_raw_parts_mut(
                        block.mapped.add(offset as usize),
                        size as usize,
                    );
                    T::write_le_bytes(contents, dst);
                }
                return Some((block.buffer, offset));
            }
            // A block allocated on the branch above is empty and at least `size` big, so the
            // loop can only reach here for a block that was already in the ring.
            self.cursor += 1;
        }
    }

    /// Free every block past the first, dropping a dense frame's high-water mark.
    pub fn shrink(&mut self, device: &ash::Device) {
        for block in self.blocks.drain(1.min(self.blocks.len())..) {
            block.destroy(device);
        }
        if let Some(first) = self.blocks.first_mut() {
            first.used = 0;
        }
        self.cursor = 0;
    }

    /// Destroy every block in the ring (call once the device is idle).
    pub fn destroy(&self, device: &ash::Device) {
        for block in &self.blocks {
            block.destroy(device);
        }
    }
}

impl ScratchBlock {
    fn destroy(&self, device: &ash::Device) {
        // SAFETY: `self.buffer` and `self.memory` belong to `device` and are no longer in use.
        unsafe {
            device.unmap_memory(self.memory);
            device.destroy_buffer(self.buffer, None);
            device.free_memory(self.memory, None);
        }
    }

    fn new(
        instance: &ash::Instance,
        physical_device: vk::PhysicalDevice,
        device: &ash::Device,
        capacity: vk::DeviceSize,
    ) -> Option<ScratchBlock> {
        // One usage for both: a draw's vertices and its indices come out of the same block, and
        // splitting them would double the allocation count for no gain.
        let create_info = vk::BufferCreateInfo::default()
            .size(capacity)
            .usage(vk::BufferUsageFlags::VERTEX_BUFFER | vk::BufferUsageFlags::INDEX_BUFFER)
            .sharing_mode(vk::SharingMode::EXCLUSIVE);
        // SAFETY: `device` is a live Vulkan device matching `instance` and `physical_device`;
        // the returned mapping covers `capacity` host-coherent bytes until `destroy`/`shrink`.
        unsafe {
            let buffer = device.create_buffer(&create_info, None).ok()?;
            let requirements = device.get_buffer_memory_requirements(buffer);
            let Some(memory_type) =
                host_visible_memory_type(instance, physical_device, requirements.memory_type_bits)
            else {
                device.destroy_buffer(buffer, None);
                return None;
            };
            let allocate = vk::MemoryAllocateInfo::default()
                .allocation_size(requirements.size)
                .memory_type_index(memory_type);
            let memory = match device.allocate_memory(&allocate, None) {
                Ok(m) => m,
                Err(_) => {
                    device.destroy_buffer(buffer, None);
                    return None;
                }
            };
            if device.bind_buffer_memory(buffer, memory, 0).is_err() {
                device.free_memory(memory, None);
                device.destroy_buffer(buffer, None);
                return None;
            }
            let mapped = match device.map_memory(memory, 0, capacity, vk::MemoryMapFlags::empty()) {
                Ok(p) => p.cast::<u8>(),
                Err(_) => {
                    device.free_memory(memory, None);
                    device.destroy_buffer(buffer, None);
                    return None;
                }
            };
            Some(ScratchBlock { buffer, memory, mapped, capacity, used: 0 })
        }
    }
}

fn align_up(size: vk::DeviceSize) -> vk::DeviceSize {
    (size + SCRATCH_ALIGN - 1) & !(SCRATCH_ALIGN - 1)
}

/// Pack several same-format meshes into one vertex buffer + one index buffer.
///
/// Concatenates the vertex floats and rebases each mesh's indices by its vertex base, then
/// uploads the two results as a single pair: 2 `vkAllocateMemory` for the whole group instead
/// of 2 per mesh. A dense tile used to cost ~60-100 allocations on the Choreographer callback
/// and ~6400 live across 64 resident tiles, near the ~4096 driver hard limit; pooled by format
/// a tile costs at most 3 pairs (flat fills, stroked lines, ribbon carriageways) plus the
/// already-single buildings and terrain meshes. Returns the pair plus each mesh's `firstIndex`
/// in input order — indices are rebased to absolute, so every draw binds both buffers at
/// offset 0 and passes its `firstIndex`. `None` when there is nothing to pack, in which case
/// the caller emits no draws, exactly as the per-mesh path did for empty input.
///
/// The pooled-upload path ([`upload_pool`]) packs the same bytes into long-lived arenas
/// instead of fresh buffers; this stays as the fallback for tiles that do not fit, and as
/// the packing reference both paths share.
pub fn upload_packed(
    instance: &ash::Instance,
    physical_device: vk::PhysicalDevice,
    device: &ash::Device,
    stride_floats: usize,
    meshes: &[(&[f32], &[u32])],
) -> Result<Option<(Buffer, Buffer, Vec<u32>)>, String> {
    let mut total_verts = 0usize;
    let mut total_indices = 0usize;
    for (verts, indices) in meshes {
        if indices.is_empty() {
            continue;
        }
        debug_assert_eq!(verts.len() % stride_floats, 0, "vertex count must be whole");
        total_verts += verts.len();
        total_indices += indices.len();
    }
    if total_indices == 0 {
        return Ok(None);
    }
    let mut packed_verts = Vec::with_capacity(total_verts);
    let mut packed_indices = Vec::with_capacity(total_indices);
    let mut first_index = Vec::with_capacity(meshes.len());
    for (verts, indices) in meshes {
        if indices.is_empty() {
            continue;
        }
        let vertex_base = (packed_verts.len() / stride_floats) as u32;
        first_index.push(packed_indices.len() as u32);
        packed_verts.extend_from_slice(verts);
        packed_indices.extend(indices.iter().map(|i| i + vertex_base));
    }
    let vertices = Buffer::upload(
        instance,
        physical_device,
        device,
        vk::BufferUsageFlags::VERTEX_BUFFER,
        &packed_verts,
    )?;
    let indices = match Buffer::upload(
        instance,
        physical_device,
        device,
        vk::BufferUsageFlags::INDEX_BUFFER,
        &packed_indices,
    ) {
        Ok(buffer) => buffer,
        Err(e) => {
            vertices.destroy(device);
            return Err(e);
        }
    };
    Ok(Some((vertices, indices, first_index)))
}
