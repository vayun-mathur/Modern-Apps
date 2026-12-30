//! Vulkan surface bootstrap: instance, Android surface, device, queue, and frame sync.

use crate::window::NativeWindow;
use ash::vk;
use ash::Entry;
use std::ffi::{c_char, CStr, CString};
use std::os::raw::c_void;

/// Single-flight Vulkan command pool, primary command buffer, fence, and frame semaphores.
pub struct FrameSync {
    /// Graphics command pool created with `RESET_COMMAND_BUFFER`.
    pub pool: vk::CommandPool,
    /// Primary reusable command buffer allocated from `pool`.
    pub cmd: vk::CommandBuffer,
    /// Signaled frame fence for single-flight synchronization.
    pub fence: vk::Fence,
    /// Swapchain image-acquired semaphore.
    pub sem_acquire: vk::Semaphore,
    /// Render-finished semaphore signalled before present.
    pub sem_render: vk::Semaphore,
}

/// Device, queue, and Android presentation surface. Renderers build everything else on top.
pub struct VulkanContext {
    /// Vulkan entry (the dynamically loaded `libvulkan.so` loader).
    pub entry: Entry,
    /// The Vulkan instance.
    pub instance: ash::Instance,
    /// Surface extension functions.
    pub surface_loader: ash::khr::surface::Instance,
    /// Android-surface extension functions.
    pub android_surface_loader: ash::khr::android_surface::Instance,
    /// The presentation surface.
    pub surface: vk::SurfaceKHR,
    /// Chosen physical device.
    pub physical_device: vk::PhysicalDevice,
    /// The logical device.
    pub device: ash::Device,
    /// Graphics+present queue family index.
    pub queue_family_index: u32,
    /// The graphics queue.
    pub queue: vk::Queue,
    /// Device properties (limits, memory types).
    pub device_properties: vk::PhysicalDeviceProperties,
    /// Idempotence guard for [`Self::destroy`] / `Drop`.
    destroyed: bool,
}

impl VulkanContext {
    /// Create a Vulkan 1.1 instance, Android surface, logical device, and queue from `window`.
    ///
    /// Returns `Err("null ANativeWindow")` when `window` is `None`, or a descriptive error if
    /// Vulkan is unavailable so callers can fall back cleanly to GLES.
    pub fn new(window: Option<&NativeWindow>, app_name: &CStr) -> Result<Self, String> {
        let Some(window) = window else {
            return Err("null ANativeWindow".into());
        };
        let exts = Self::required_instance_extensions();
        let ext_ptrs: Vec<*const c_char> = exts.iter().map(|s| s.as_ptr()).collect();
        let app_info = vk::ApplicationInfo::default()
            .application_name(app_name)
            .application_version(vk::make_api_version(0, 1, 0, 0))
            .engine_name(app_name)
            .engine_version(vk::make_api_version(0, 1, 0, 0))
            .api_version(vk::make_api_version(0, 1, 1, 0));
        let create_info = vk::InstanceCreateInfo::default()
            .application_info(&app_info)
            .enabled_extension_names(&ext_ptrs);
        let android_ci =
            vk::AndroidSurfaceCreateInfoKHR::default().window(window.as_ptr().cast::<c_void>());
        let priorities = [1.0f32];
        let dev_exts = [ash::khr::swapchain::NAME.as_ptr()];

        // SAFETY: `window` is a live `NativeWindow` reference for this call; all `create_info`
        // and `dev_ci` slice pointers outlive their Vulkan creation calls.
        unsafe {
            let entry = Entry::load().map_err(|e| format!("Entry::load failed: {e:?}"))?;
            let instance = entry
                .create_instance(&create_info, None)
                .map_err(|e| format!("create_instance {e:?}"))?;
            let surface_loader = ash::khr::surface::Instance::new(&entry, &instance);
            let android_surface_loader =
                ash::khr::android_surface::Instance::new(&entry, &instance);
            let surface = android_surface_loader
                .create_android_surface(&android_ci, None)
                .map_err(|e| format!("create_android_surface {e:?}"))?;
            let pdevices = instance
                .enumerate_physical_devices()
                .map_err(|e| format!("enum pdevices {e:?}"))?;
            if pdevices.is_empty() {
                return Err("no physical devices".into());
            }
            let mut chosen = None;
            let mut qfi = 0;
            for &pd in &pdevices {
                let qprops = instance.get_physical_device_queue_family_properties(pd);
                for (i, qp) in qprops.iter().enumerate() {
                    if !qp.queue_flags.contains(vk::QueueFlags::GRAPHICS) {
                        continue;
                    }
                    let present = surface_loader
                        .get_physical_device_surface_support(pd, i as u32, surface)
                        .unwrap_or(false);
                    if present {
                        chosen = Some(pd);
                        qfi = i as u32;
                        break;
                    }
                }
                if chosen.is_some() {
                    break;
                }
            }
            let physical_device = chosen.ok_or("no suitable device")?;
            let props = instance.get_physical_device_properties(physical_device);
            let q_info = vk::DeviceQueueCreateInfo::default()
                .queue_family_index(qfi)
                .queue_priorities(&priorities);
            let dev_ci = vk::DeviceCreateInfo::default()
                .queue_create_infos(std::slice::from_ref(&q_info))
                .enabled_extension_names(&dev_exts);
            let device = instance
                .create_device(physical_device, &dev_ci, None)
                .map_err(|e| format!("create_device {e:?}"))?;
            let queue = device.get_device_queue(qfi, 0);
            Ok(Self {
                entry,
                instance,
                surface_loader,
                android_surface_loader,
                surface,
                physical_device,
                device,
                queue_family_index: qfi,
                queue,
                device_properties: props,
                destroyed: false,
            })
        }
    }

    /// Required Vulkan instance extensions for Android presentation.
    pub fn required_instance_extensions() -> Vec<CString> {
        vec![ash::khr::surface::NAME.to_owned(), ash::khr::android_surface::NAME.to_owned()]
    }

    /// Allocate a graphics command pool, one primary command buffer, a signaled fence,
    /// and acquire/render semaphores for single-flight frame submission.
    pub fn create_frame_sync(&self) -> Result<FrameSync, String> {
        let pool_info = vk::CommandPoolCreateInfo::default()
            .queue_family_index(self.queue_family_index)
            .flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER);
        // SAFETY: `self.device` is a live logical device whose graphics queue family is
        // `self.queue_family_index`.
        unsafe {
            let pool = self
                .device
                .create_command_pool(&pool_info, None)
                .map_err(|e| format!("pool {e:?}"))?;
            let alloc_info = vk::CommandBufferAllocateInfo::default()
                .command_pool(pool)
                .level(vk::CommandBufferLevel::PRIMARY)
                .command_buffer_count(1);
            let cmds = self
                .device
                .allocate_command_buffers(&alloc_info)
                .map_err(|e| format!("cmd {e:?}"))?;
            let cmd = cmds.first().copied().ok_or_else(|| "cmd: empty allocation".to_string())?;
            let fence = self
                .device
                .create_fence(
                    &vk::FenceCreateInfo::default().flags(vk::FenceCreateFlags::SIGNALED),
                    None,
                )
                .map_err(|e| format!("fence {e:?}"))?;
            let sem_acquire = self
                .device
                .create_semaphore(&vk::SemaphoreCreateInfo::default(), None)
                .map_err(|e| format!("sem {e:?}"))?;
            let sem_render = self
                .device
                .create_semaphore(&vk::SemaphoreCreateInfo::default(), None)
                .map_err(|e| format!("sem {e:?}"))?;
            Ok(FrameSync { pool, cmd, fence, sem_acquire, sem_render })
        }
    }

    /// Wait for the device to go idle and destroy the handles in `sync`.
    ///
    /// Call at most once per [`FrameSync`] created from this context.
    pub fn destroy_frame_sync(&self, sync: &FrameSync) {
        if self.destroyed {
            return;
        }
        // SAFETY: `self.device` owns the sync and command-pool handles in `sync`; waiting
        // idle guarantees no in-flight GPU work references them before destruction.
        unsafe {
            let _ = self.device.device_wait_idle();
            self.device.destroy_semaphore(sync.sem_acquire, None);
            self.device.destroy_semaphore(sync.sem_render, None);
            self.device.destroy_fence(sync.fence, None);
            self.device.destroy_command_pool(sync.pool, None);
        }
    }

    /// Tear down device, surface, and instance in reverse order. Idempotent.
    pub fn destroy(&mut self) {
        if self.destroyed {
            return;
        }
        self.destroyed = true;
        // SAFETY: `self.destroyed` guarantees teardown runs at most once; device is waited
        // idle before destroying the logical device, surface, and instance in reverse order.
        unsafe {
            let _ = self.device.device_wait_idle();
            self.device.destroy_device(None);
            self.surface_loader.destroy_surface(self.surface, None);
            self.instance.destroy_instance(None);
        }
    }
}

impl Drop for VulkanContext {
    fn drop(&mut self) {
        self.destroy();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn required_extensions_and_none_window_failure() {
        let exts = VulkanContext::required_instance_extensions();
        assert_eq!(exts.len(), 2);
        let err = VulkanContext::new(None, c"TestApp").err().unwrap_or_default();
        assert_eq!(err, "null ANativeWindow");
    }
}
