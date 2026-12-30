use ash::vk;
use ash::Entry;
use std::ffi::{c_char, CString};
use std::os::raw::c_void;

#[repr(C)]
pub struct ANativeWindow {
    _private: [u8; 0],
}

#[cfg(target_os = "android")]
#[link(name = "android")]
extern "C" {
    fn ANativeWindow_fromSurface(env: *mut c_void, surface: *mut c_void) -> *mut ANativeWindow;
    fn ANativeWindow_release(window: *mut ANativeWindow);
}

/// Owned handle to an acquired Android `ANativeWindow`, released automatically on drop.
pub struct NativeWindow(*mut ANativeWindow);

// SAFETY: `ANativeWindow` is a reference-counted Android native handle; transferring exclusive
// ownership of our acquired reference between the UI and engine threads is sound.
unsafe impl Send for NativeWindow {}

impl NativeWindow {
    /// Acquires an `ANativeWindow` from a JNI `android.view.Surface` object, returning `None` if
    /// the surface is null or on non-Android hosts.
    ///
    /// # Safety
    /// On Android, `env` must be a valid `JNIEnv*` for the calling thread and `surface` must be a
    /// valid JNI `jobject` referencing an `android.view.Surface` (or null).
    pub unsafe fn from_surface(env: *mut c_void, surface: *mut c_void) -> Option<Self> {
        #[cfg(target_os = "android")]
        {
            // SAFETY: Caller guarantees `env` and `surface` are valid JNI pointers for this thread.
            let ptr = unsafe { ANativeWindow_fromSurface(env, surface) };
            if ptr.is_null() {
                None
            } else {
                Some(Self(ptr))
            }
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (env, surface);
            None
        }
    }

    #[cfg(test)]
    pub fn null_for_test() -> Self {
        Self(std::ptr::null_mut())
    }

    pub fn as_ptr(&self) -> *mut ANativeWindow {
        self.0
    }
}

impl Drop for NativeWindow {
    fn drop(&mut self) {
        #[cfg(target_os = "android")]
        if !self.0.is_null() {
            // SAFETY: `self.0` was acquired via `ANativeWindow_fromSurface` and is released once.
            unsafe {
                ANativeWindow_release(self.0);
            }
        }
    }
}

pub struct VulkanContext {
    pub entry: Entry,
    pub instance: ash::Instance,
    pub surface_loader: ash::khr::surface::Instance,
    pub android_surface_loader: ash::khr::android_surface::Instance,
    pub surface: vk::SurfaceKHR,
    pub physical_device: vk::PhysicalDevice,
    pub device: ash::Device,
    pub queue_family_index: u32,
    pub queue: vk::Queue,
    pub device_properties: vk::PhysicalDeviceProperties,
}

impl VulkanContext {
    /// Creates the Vulkan instance, Android surface, device and graphics queue for `window`.
    pub fn new(window: &NativeWindow, _width: i32, _height: i32) -> Result<Self, String> {
        if window.as_ptr().is_null() {
            return Err("null native window".into());
        }
        let app_name = c"Voxels";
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
            vk::AndroidSurfaceCreateInfoKHR::default().window(window.as_ptr() as *mut _);
        let priorities = [1.0f32];
        let dev_exts = [ash::khr::swapchain::NAME.as_ptr()];

        // SAFETY: `window` is a non-null acquired `NativeWindow` live for the duration of surface
        // creation; every Vulkan handle created here belongs to the same loader/instance/device.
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
            })
        }
    }

    /// Binds the context to a new native window after the old surface was lost (app backgrounded,
    /// screen off). The instance, device and everything allocated on it survive; only the
    /// `VkSurfaceKHR` is recreated. Fails if the device can't present to the new surface, in which
    /// case the caller rebuilds the whole renderer.
    pub fn replace_surface(&mut self, window: &NativeWindow) -> Result<(), String> {
        self.drop_surface();
        if window.as_ptr().is_null() {
            return Err("null native window".into());
        }
        let ci = vk::AndroidSurfaceCreateInfoKHR::default().window(window.as_ptr() as *mut _);
        // SAFETY: Any prior swapchain/surface has been destroyed, and `window` is a live acquired
        // `NativeWindow` for the new surface.
        let surface = unsafe {
            let surface = self
                .android_surface_loader
                .create_android_surface(&ci, None)
                .map_err(|e| format!("create_android_surface {e:?}"))?;
            let ok = self
                .surface_loader
                .get_physical_device_surface_support(
                    self.physical_device,
                    self.queue_family_index,
                    surface,
                )
                .unwrap_or(false);
            if !ok {
                self.surface_loader.destroy_surface(surface, None);
                return Err("device cannot present to the new surface".into());
            }
            surface
        };
        self.surface = surface;
        Ok(())
    }

    /// Destroys the window surface (the window is going away) but keeps the device.
    pub fn drop_surface(&mut self) {
        if self.surface != vk::SurfaceKHR::null() {
            // SAFETY: The swapchain referencing `self.surface` is cleaned up before dropping it.
            unsafe {
                self.surface_loader.destroy_surface(self.surface, None);
            }
            self.surface = vk::SurfaceKHR::null();
        }
    }

    /// Blocks until all submitted GPU work on this logical device has finished.
    pub fn wait_idle(&self) -> Result<(), vk::Result> {
        // SAFETY: `self.device` is live and externally synchronised by the engine thread.
        unsafe { self.device.device_wait_idle() }
    }

    fn required_instance_extensions() -> Vec<CString> {
        vec![ash::khr::surface::NAME.to_owned(), ash::khr::android_surface::NAME.to_owned()]
    }

    pub fn destroy(&mut self) {
        // SAFETY: Called once on teardown after renderer resources are destroyed, in reverse
        // dependency order (idle -> device -> surface -> instance).
        unsafe {
            self.device.device_wait_idle().ok();
            self.device.destroy_device(None);
            if self.surface != vk::SurfaceKHR::null() {
                self.surface_loader.destroy_surface(self.surface, None);
                self.surface = vk::SurfaceKHR::null();
            }
            self.instance.destroy_instance(None);
        }
    }
}

#[cfg(test)]
#[path = "context_tests.rs"]
mod context_tests;
