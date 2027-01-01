//! Instance, physical device, logical device and compute queue.
//!
//! Modelled on `library/map/src/main/rust/src/vulkan/context.rs`, with three deliberate
//! differences: a `VK_QUEUE_COMPUTE_BIT` queue instead of graphics-and-present, no
//! surface, swapchain, `VK_KHR_android_surface` or `ANativeWindow` at all, and two
//! device features that have to be asked for explicitly.
//!
//! # Native fp16 and software-packed fp16 fallback
//!
//! minSdk 31 guarantees Vulkan 1.1. `VK_KHR_shader_float16_int8` was promoted to core
//! only in 1.2, so at the 1.1 floor devices without `shaderFloat16` or
//! `storageBuffer16BitAccess` (e.g. Adreno 619 / Fairphone 4) fall back to the
//! software-packed fp16 shader set (`ML_PACKED_FP16`, two fp16 values per `uint32` via
//! core `unpackHalf2x16`/`packHalf2x16`), keeping the exact 2 bytes/element VRAM layout.
//! Set `MODELRUNNER_PACKED_FP16=1` (or `debug.modelrunner.packed_fp16=1`) to force it.
//!
//! # One device, process-wide
//!
//! `:camera` holds two segmenters at once — the preview analyzer and the still renderer,
//! deliberately separate per `PortraitBokeh.kt` — and creating a `VkDevice` per segmenter
//! would double the driver's allocations for no benefit. So [`shared`] hands out a
//! reference-counted context and only the last user tears it down.

use ash::vk;
use ash::Entry;
use std::ffi::{c_char, CStr, CString};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock, Weak};

use super::pipeline::Shaders;

/// The single highest-value thing owning Vulkan buys us: without it a wrong descriptor
/// or a missing barrier is undefined behaviour that happens to work on one driver.
/// Debug builds only — the layer is not on a user's device and costs real time.
const VALIDATION_LAYER: &CStr = c"VK_LAYER_KHRONOS_validation";

/// A logical device with a compute queue, and the pool commands are recorded from.
pub struct Context {
    /// Kept alive because `ash::Instance`'s function pointers borrow from it.
    pub entry: Entry,
    /// The instance.
    pub instance: ash::Instance,
    /// The physical device chosen in [`Context::new`].
    pub physical_device: vk::PhysicalDevice,
    /// The logical device.
    pub device: ash::Device,
    /// A queue with `COMPUTE` support. Reach it through [`Context::lock_queue`].
    pub queue: vk::Queue,
    /// The family [`Context::queue`] came from.
    pub queue_family_index: u32,
    /// The three device limits the weights buffer has to fit inside.
    pub limits: Limits,
    /// `VK_KHR_shader_integer_dot_product` was supported and enabled at device creation.
    ///
    /// Optional: the Vulkan 1.1 floor does not have it. `MODELRUNNER_INT8_DOT=0` turns it off.
    /// Runtime fallback (e.g. if a driver fails to compile `conv_point_int4_dot`) can disable it
    /// afterwards; check [`Context::int_dot_enabled`] for the live state.
    pub int_dot: bool,
    /// Live `int8_dot` flag shared with [`Shaders`]; flips to `false` on compile/runtime fallback.
    pub(crate) int_dot_enabled: Arc<AtomicBool>,
    /// True once any Vulkan call on this device returns `VK_ERROR_DEVICE_LOST`.
    device_lost: AtomicBool,
    /// True when the device uses the `ML_PACKED_FP16` fallback shader set (no `shaderFloat16` /
    /// `storageBuffer16BitAccess`, or forced via `MODELRUNNER_PACKED_FP16=1`).
    pub packed_fp16: bool,
    /// Physical device name from `VkPhysicalDeviceProperties::deviceName`, for diagnostics.
    pub device_name: String,
    /// `VkPhysicalDeviceProperties::vendorID`, used by [`super::quirks`].
    pub vendor_id: u32,
    /// `VkPhysicalDeviceProperties::driverVersion`, used by [`super::quirks`].
    pub driver_version: u32,
    /// Guards the queue above.
    ///
    /// `VkQueue` is *externally synchronised* in the Vulkan sense: the application must not
    /// call `vkQueueSubmit` on one queue from two threads at once, and `vkDeviceWaitIdle` needs
    /// every queue on the device to itself.
    ///
    /// The queue is shared process-wide, so per-network locking is not enough, and `:camera`
    /// really does break it: `BokehAnalyzer` submits from `bokehExecutor` at ~15 fps while
    /// `StillBokehRenderer` - a deliberately separate segmenter, per `PortraitBokeh.kt` -
    /// submits from `Dispatchers.IO` when the shutter is pressed, and pressing the shutter
    /// does not stop the analysis stream. The locks in `BokehAnalyzer` and
    /// `StillBokehRenderer` each serialise their *own* segmenter and cannot see each
    /// other.
    ///
    /// `VkCommandPool` is externally synchronised too, and is deliberately **not** here: each
    /// [`crate::vulkan::run::Net`] owns its own pool. A pool is synchronised across recording
    /// as well as across allocation - every `vkCmd*` and `vkBeginCommandBuffer` counts - so one
    /// shared pool would have to be locked for the whole of a net's `record`, and a lock held
    /// that long by a net being built would stall a net that is merely submitting.
    queue_lock: Mutex<()>,
    /// Every compute pipeline, compiled on first use and shared by every net on this device.
    ///
    /// A pipeline depends on its SPIR-V and its pipeline layout, and neither varies between
    /// nets, so building them per net compiled the same 40 shaders once per net. Supertonic
    /// holds four at once and paid ~450 ms a set for it, which was most of the delay between
    /// the text-to-speech service being bound and it saying anything.
    shaders: Mutex<Option<Arc<Shaders>>>,
}

/// The device limits the weights buffer has to fit inside, queried rather than assumed.
///
/// # Why this is not another `MAX_WORKGROUPS_PER_DIM`
///
/// [`super::pipeline::MAX_WORKGROUPS_PER_DIM`] is hardcoded to the spec's guaranteed floor and
/// never queried, deliberately: a workgroup count can be *tiled* to fit any floor at no cost, so
/// one code path is worth more than the headroom a query would find. That argument does not carry
/// over. `maxStorageBufferRange`'s guaranteed minimum is 128 MiB, SMaLL-100's weights are 318 MiB,
/// and a 125 MiB embedding cannot be made smaller — so coding unconditionally to the floor would
/// force a descriptor set per segment on **every** device, including the ones reporting 4 GiB.
///
/// This is also already latent in shipped code rather than new with SMaLL-100: Supertonic's fp16
/// sampler was 121.7 MiB, which is 95% of the guarantee.
///
/// # The three of them
///
/// * `max_storage_buffer_range` bounds one descriptor's `range`, which is what forces segmenting.
/// * `min_storage_buffer_offset_alignment` bounds a descriptor's `offset`, and can be as coarse as
///   256 while a `.maml` tensor is only 16-aligned. A segment base is therefore rounded **down**
///   to it, so the segment starts slightly before its first tensor; the extra bytes overlap the
///   previous segment, and both are read-only.
/// * `max_memory_allocation_size` bounds one weights block. Its guaranteed minimum is 1 GiB and
///   Adreno reports exactly that, so a larger file is split into several blocks.
#[derive(Clone, Copy, Debug)]
pub struct Limits {
    /// `VkPhysicalDeviceLimits::maxStorageBufferRange`. Guaranteed at least 128 MiB.
    pub max_storage_buffer_range: u64,
    /// `VkPhysicalDeviceLimits::minStorageBufferOffsetAlignment`. A power of two, at most 256.
    pub min_storage_buffer_offset_alignment: u64,
    /// `VkPhysicalDeviceMaintenance3Properties::maxMemoryAllocationSize`. At least 1 GiB.
    pub max_memory_allocation_size: u64,
    /// `VkPhysicalDeviceLimits::timestampPeriod`. Nanoseconds per timestamp tick.
    ///
    /// Always present: every device has a timestamp counter. Read by
    /// [`Net::op_times`](super::run::Net::op_times).
    pub timestamp_period: f32,
    /// Timestamp bits of the compute queue family, or zero when timestamps
    /// are not implemented there.
    ///
    /// Vulkan 1.3 moved `timestampValidBits` from the device limits to
    /// [`VkQueueFamilyProperties`](ash::vk::QueueFamilyProperties): validity
    /// is per queue family, not per device. Zero means the query pool must
    /// stay uncreated and `op_times` refuses.
    pub timestamp_valid_bits: u32,
}

/// Forces [`Limits::max_storage_buffer_range`] down, so the segmented path can be exercised.
///
/// Mali-G715 on the target device almost certainly reports a range far above anything this
/// runtime asks for, which would ship the segmenting code as dead and unverified. Setting this to
/// `33554432` runs **today's** nets segmented, and `vulkan::parity` does exactly that: the
/// Supertonic sampler must produce identical numbers with and without it.
const FORCED_RANGE: &str = "MODELRUNNER_MAX_STORAGE_RANGE";

/// Forces [`Limits::max_memory_allocation_size`] down, so the multi-block path can be exercised
/// on a device that reports more than Adreno's 1 GiB: `MODELRUNNER_MAX_ALLOCATION` for the test
/// binary, `adb shell setprop debug.modelrunner.max_allocation` for the app. `1073741824` loads
/// Gemma 4 as an Adreno part would; `33554432`, together with
/// `MODELRUNNER_MAX_STORAGE_RANGE=33554432`, splits the parity fixtures. It only lowers the
/// limit, never raises it.
const FORCED_ALLOCATION: &str = "max_allocation";

impl Limits {
    /// Query them (along with the physical device's name, vendor ID and driver version), applying
    /// [`FORCED_RANGE`] and [`FORCED_ALLOCATION`] if set to parseable non-zero values.
    fn query(
        instance: &ash::Instance,
        physical_device: vk::PhysicalDevice,
        queue_family_index: u32,
    ) -> (Limits, String, u32, u32) {
        let mut maintenance3 = vk::PhysicalDeviceMaintenance3Properties::default();
        let mut properties = vk::PhysicalDeviceProperties2::default().push_next(&mut maintenance3);
        // SAFETY: plain read-only property queries on a physical device enumerated from `instance`.
        // Maintenance3 is core in Vulkan 1.1, which is this runtime's floor.
        let families = unsafe {
            instance.get_physical_device_properties2(physical_device, &mut properties);
            instance.get_physical_device_queue_family_properties(physical_device)
        };
        let device = properties.properties.limits;
        let vendor_id = properties.properties.vendor_id;
        let driver_version = properties.properties.driver_version;
        let device_name = properties
            .properties
            .device_name_as_c_str()
            .map(|c| c.to_string_lossy().trim().to_owned())
            .unwrap_or_default();
        let forced = std::env::var(FORCED_RANGE).ok().and_then(|v| v.parse::<u64>().ok());
        let forced_allocation =
            crate::knobs::get(FORCED_ALLOCATION).and_then(|v| v.parse::<u64>().ok());
        // Timestamp validity belongs to the specific queue family that submits work.
        let timestamp_valid_bits =
            families.get(queue_family_index as usize).map_or(0, |f| f.timestamp_valid_bits);
        let limits = Limits {
            max_storage_buffer_range: forced
                .filter(|&v| v > 0)
                .unwrap_or_else(|| u64::from(device.max_storage_buffer_range)),
            min_storage_buffer_offset_alignment: device.min_storage_buffer_offset_alignment,
            max_memory_allocation_size: forced_allocation
                .filter(|&v| v > 0)
                .map_or(maintenance3.max_memory_allocation_size, |v| {
                    v.min(maintenance3.max_memory_allocation_size)
                }),
            timestamp_period: device.timestamp_period,
            timestamp_valid_bits,
        };
        (limits, device_name, vendor_id, driver_version)
    }
}

impl Context {
    /// Bring up Vulkan with a compute queue and fp16 support, or explain why not.
    pub fn new() -> Result<Context, String> {
        let app_name = CString::new("modelrunner").map_err(|e| format!("{e}"))?;
        let app_info = vk::ApplicationInfo::default()
            .application_name(&app_name)
            .engine_name(&app_name)
            // 1.1 is the floor at minSdk 31. Asking for 1.2 to get fp16 in core would
            // exclude devices that have the extension.
            .api_version(vk::make_api_version(0, 1, 1, 0));

        // SAFETY: `Entry::load` opens the platform Vulkan loader, layer enumeration is a
        // read-only query on that entry, and `create_info` borrows live structs for the call.
        let (entry, instance) = unsafe {
            let entry = Entry::load().map_err(|e| format!("no Vulkan loader: {e:?}"))?;
            let mut layers: Vec<*const c_char> = Vec::new();
            if cfg!(debug_assertions)
                && entry.enumerate_instance_layer_properties().is_ok_and(|all| {
                    all.iter().any(|l| l.layer_name_as_c_str().ok() == Some(VALIDATION_LAYER))
                })
            {
                layers.push(VALIDATION_LAYER.as_ptr());
            }
            // No instance extensions at all: there is no surface to create.
            let create_info = vk::InstanceCreateInfo::default()
                .application_info(&app_info)
                .enabled_layer_names(&layers);
            let instance = entry
                .create_instance(&create_info, None)
                .map_err(|e| format!("create_instance {e:?}"))?;
            (entry, instance)
        };

        let force_packed = crate::knobs::get("packed_fp16").as_deref() == Some("1");
        let chosen = Self::pick_device(&instance, force_packed);
        let (physical_device, queue_family_index, packed_fp16) = match chosen {
            Some(c) => c,
            None => {
                // SAFETY: `instance` was created above and has no live child objects.
                unsafe { instance.destroy_instance(None) };
                return Err("no Vulkan device offers a compute queue.".into());
            }
        };

        let priorities = [1.0f32];
        let queue_info = vk::DeviceQueueCreateInfo::default()
            .queue_family_index(queue_family_index)
            .queue_priorities(&priorities);
        let int_dot = !packed_fp16
            && !int_dot_fallback_active()
            && Self::supports_int_dot(&instance, physical_device)
            && crate::knobs::get("int8_dot").as_deref() != Some("0");
        let mut extensions: Vec<*const c_char> = Vec::new();
        if !packed_fp16 {
            extensions.push(ash::khr::shader_float16_int8::NAME.as_ptr());
            if int_dot {
                extensions.push(ash::khr::shader_integer_dot_product::NAME.as_ptr());
            }
        }
        let mut float16 =
            vk::PhysicalDeviceShaderFloat16Int8Features::default().shader_float16(true);
        let mut storage16 =
            vk::PhysicalDevice16BitStorageFeatures::default().storage_buffer16_bit_access(true);
        let mut dot = vk::PhysicalDeviceShaderIntegerDotProductFeatures::default()
            .shader_integer_dot_product(true);
        let mut device_info = vk::DeviceCreateInfo::default()
            .queue_create_infos(std::slice::from_ref(&queue_info))
            .enabled_extension_names(&extensions);
        if !packed_fp16 {
            device_info = device_info.push_next(&mut float16).push_next(&mut storage16);
            if int_dot {
                device_info = device_info.push_next(&mut dot);
            }
        }
        // SAFETY: `physical_device` belongs to `instance`, every requested extension/feature was
        // verified on it above, and `instance` is destroyed if device creation fails.
        let (device, queue) = unsafe {
            let device = match instance.create_device(physical_device, &device_info, None) {
                Ok(d) => d,
                Err(e) => {
                    instance.destroy_instance(None);
                    return Err(format!("create_device {e:?}"));
                }
            };
            let queue = device.get_device_queue(queue_family_index, 0);
            (device, queue)
        };
        let (limits, device_name, vendor_id, driver_version) =
            Limits::query(&instance, physical_device, queue_family_index);
        Ok(Context {
            entry,
            instance,
            physical_device,
            device,
            queue,
            queue_family_index,
            limits,
            int_dot,
            int_dot_enabled: Arc::new(AtomicBool::new(int_dot)),
            device_lost: AtomicBool::new(false),
            packed_fp16,
            device_name,
            vendor_id,
            driver_version,
            queue_lock: Mutex::new(()),
            shaders: Mutex::new(None),
        })
    }

    /// Prefer a device with a compute queue and native fp16 (`packed_fp16 = false`), falling back
    /// to any Vulkan 1.1 compute queue with software-packed fp16 (`packed_fp16 = true`).
    fn pick_device(
        instance: &ash::Instance,
        force_packed: bool,
    ) -> Option<(vk::PhysicalDevice, u32, bool)> {
        // SAFETY: read-only enumeration queries against the live `instance`.
        let candidates: Vec<(vk::PhysicalDevice, u32)> = unsafe {
            instance
                .enumerate_physical_devices()
                .ok()?
                .into_iter()
                .filter_map(|physical_device| {
                    let family = instance
                        .get_physical_device_queue_family_properties(physical_device)
                        .iter()
                        .position(|f| f.queue_flags.contains(vk::QueueFlags::COMPUTE))
                        .map(|i| i as u32)?;
                    Some((physical_device, family))
                })
                .collect()
        };
        if !force_packed {
            for &(physical_device, family) in &candidates {
                if !super::quirks::is_crashing_device(instance, physical_device)
                    && Self::supports_float16(instance, physical_device)
                {
                    return Some((physical_device, family, false));
                }
            }
        }
        candidates.first().map(|&(physical_device, family)| (physical_device, family, true))
    }

    fn enumerate_extensions(
        instance: &ash::Instance,
        physical_device: vk::PhysicalDevice,
    ) -> Result<Vec<vk::ExtensionProperties>, vk::Result> {
        // SAFETY: `physical_device` was enumerated from `instance` and outlives this query.
        unsafe { instance.enumerate_device_extension_properties(physical_device) }
    }

    /// Whether both features can actually be enabled, asked before asking for them.
    ///
    /// Requesting a feature the device does not have is undefined behaviour rather than
    /// an error the driver returns, so this query is not optional.
    fn supports_float16(instance: &ash::Instance, physical_device: vk::PhysicalDevice) -> bool {
        let has_extension =
            Self::enumerate_extensions(instance, physical_device).is_ok_and(|all| {
                all.iter().any(|e| {
                    e.extension_name_as_c_str().ok() == Some(ash::khr::shader_float16_int8::NAME)
                })
            });
        if !has_extension {
            return false;
        }

        let mut float16 = vk::PhysicalDeviceShaderFloat16Int8Features::default();
        let mut storage16 = vk::PhysicalDevice16BitStorageFeatures::default();
        let mut features = vk::PhysicalDeviceFeatures2::default()
            .push_next(&mut float16)
            .push_next(&mut storage16);
        // SAFETY: read-only feature query on a live physical device with validly chained structs.
        unsafe { instance.get_physical_device_features2(physical_device, &mut features) };
        float16.shader_float16 == vk::TRUE && storage16.storage_buffer16_bit_access == vk::TRUE
    }

    /// Whether `VK_KHR_shader_integer_dot_product` is present with its feature and packed 4x8
    /// signed dot products are hardware-accelerated. Emulated ones would be slower than fp32.
    fn supports_int_dot(instance: &ash::Instance, physical_device: vk::PhysicalDevice) -> bool {
        let has_extension =
            Self::enumerate_extensions(instance, physical_device).is_ok_and(|all| {
                all.iter().any(|e| {
                    e.extension_name_as_c_str().ok()
                        == Some(ash::khr::shader_integer_dot_product::NAME)
                })
            });
        if !has_extension {
            return false;
        }
        let mut dot = vk::PhysicalDeviceShaderIntegerDotProductFeatures::default();
        let mut features = vk::PhysicalDeviceFeatures2::default().push_next(&mut dot);
        let mut fast = vk::PhysicalDeviceShaderIntegerDotProductProperties::default();
        let mut properties = vk::PhysicalDeviceProperties2::default().push_next(&mut fast);
        // SAFETY: read-only feature/property queries on a live physical device with valid chains.
        unsafe {
            instance.get_physical_device_features2(physical_device, &mut features);
            instance.get_physical_device_properties2(physical_device, &mut properties);
        }
        dot.shader_integer_dot_product == vk::TRUE
            && fast.integer_dot_product4x8_bit_packed_signed_accelerated == vk::TRUE
            && fast.integer_dot_product_accumulating_saturating4x8_bit_packed_signed_accelerated
                == vk::TRUE
    }

    /// Whether the int8-dot int4 GEMM shader is currently active (true at startup when supported,
    /// false if disabled by knob, pipeline-compile fallback, or runtime fallback).
    pub fn int_dot_enabled(&self) -> bool {
        self.int_dot_enabled.load(Ordering::Acquire)
    }

    /// Permanently disable the int8-dot path on this device and future recreated contexts,
    /// falling back to `conv_point_int4`.
    pub fn disable_int_dot(&self) {
        self.int_dot_enabled.store(false, Ordering::Release);
        disable_int_dot_process_wide();
    }

    /// Take the lock that makes [`Context::queue`] safe to touch.
    /// See [`Context::queue_lock`].
    ///
    /// Hold it across `vkQueueSubmit` and across `vkDeviceWaitIdle` - but **not** across
    /// `vkWaitForFences`, which needs no external synchronisation and would otherwise let one
    /// network's five-second timeout stall another's.
    ///
    /// A poisoned lock is recovered rather than propagated: it guards no invariant of its
    /// own, only the sequencing of the calls under it, and refusing to segment for the rest
    /// of the process because an unrelated thread panicked would be worse than proceeding.
    pub fn lock_queue(&self) -> MutexGuard<'_, ()> {
        self.queue_lock.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Every compute pipeline for this device, compiling them on the first call.
    ///
    /// Cheap after that, which is the point: the four Supertonic nets ask in turn while the
    /// text-to-speech service is warming up, and only the first pays.
    ///
    /// A poisoned lock is recovered for the same reason [`Context::lock_queue`] recovers its
    /// own — it guards a cache, not an invariant.
    pub fn shaders(&self) -> Result<Arc<Shaders>, String> {
        let mut guard = self.shaders.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(existing) = guard.as_ref() {
            return Ok(existing.clone());
        }
        let built = Arc::new(Shaders::new(self)?);
        *guard = Some(built.clone());
        Ok(built)
    }

    /// A memory type satisfying `flags` out of those `allowed` by a resource.
    pub fn memory_type(&self, allowed: u32, flags: vk::MemoryPropertyFlags) -> Option<u32> {
        // SAFETY: a plain property query on a device we created.
        let properties =
            unsafe { self.instance.get_physical_device_memory_properties(self.physical_device) };
        (0..properties.memory_type_count).find(|&i| {
            allowed & (1 << i) != 0
                && properties
                    .memory_types
                    .get(i as usize)
                    .is_some_and(|t| t.property_flags.contains(flags))
        })
    }
}

impl Drop for Context {
    fn drop(&mut self) {
        let _ = self.wait_idle();
        // After the wait and before the device goes: every net that held these is already
        // dropped, because each holds an `Arc<Context>`.
        if let Some(shaders) = self.shaders.get_mut().unwrap_or_else(|e| e.into_inner()).take() {
            shaders.destroy(&self.device);
        }
        // SAFETY: everything the device owns is dropped before this, because every owner
        // holds an `Arc<Context>`, and `wait_idle()` returned above.
        unsafe {
            self.device.destroy_device(None);
            self.instance.destroy_instance(None);
        }
    }
}

include!("context_shared.rs");
