/// Process-wide sticky fallback flag for `int8_dot`: once a driver fails to compile
/// `conv_point_int4_dot`, suffers `VK_ERROR_DEVICE_LOST`, or triggers runtime fallback, recreated
/// [`Context`] instances keep `int8_dot` off so retries do not repeat the same driver fault.
static INT_DOT_FALLBACK: AtomicBool = AtomicBool::new(false);

/// Permanently disable `int8_dot` for the rest of this process (including recreated contexts).
pub(crate) fn disable_int_dot_process_wide() {
    INT_DOT_FALLBACK.store(true, Ordering::Release);
}

pub(crate) fn int_dot_fallback_active() -> bool {
    INT_DOT_FALLBACK.load(Ordering::Acquire)
}

impl Context {
    /// Whether this logical device has observed `VK_ERROR_DEVICE_LOST` and can no longer accept
    /// queue submissions.
    pub fn is_device_lost(&self) -> bool {
        self.device_lost.load(Ordering::Acquire)
    }

    /// Mark this logical device as permanently lost, evict it from the process-wide [`SHARED`]
    /// slot so the next [`shared`] call creates a healthy `VkDevice`, and disable `int8_dot`
    /// process-wide so retries use portable `conv_point_int4`.
    pub fn mark_device_lost(&self) {
        if !self.device_lost.swap(true, Ordering::AcqRel) {
            self.disable_int_dot();
            if let Some(slot) = SHARED.get() {
                let mut guard = slot.lock().unwrap_or_else(|e| e.into_inner());
                if guard.upgrade().is_some_and(|existing| std::ptr::eq(existing.as_ref(), self)) {
                    *guard = Weak::new();
                }
            }
        }
    }

    /// Observe a Vulkan error code and retire this device if it is `VK_ERROR_DEVICE_LOST`.
    pub fn note_vk_error(&self, err: vk::Result) {
        if err == vk::Result::ERROR_DEVICE_LOST {
            self.mark_device_lost();
        }
    }

    /// Wait for every queue on this device to go idle, under [`Context::lock_queue`].
    pub fn wait_idle(&self) -> Result<(), String> {
        let guard = self.lock_queue();
        // SAFETY: `lock_queue` serialises all queue submissions against `vkDeviceWaitIdle`,
        // satisfying Vulkan's external-synchronisation rule for every queue on `self.device`.
        let idle = unsafe { self.device.device_wait_idle() };
        drop(guard);
        idle.map_err(|e| {
            self.note_vk_error(e);
            format!("device_wait_idle {e:?}")
        })
    }

    /// Names of all Vulkan extensions advertised by this context's physical device.
    pub fn device_extension_names(&self) -> Result<Vec<String>, String> {
        let found = Self::enumerate_extensions(&self.instance, self.physical_device)
            .map_err(|e| format!("enumerate_device_extension_properties {e:?}"))?;
        Ok(found
            .iter()
            .filter_map(|e| e.extension_name_as_c_str().ok())
            .map(|c| c.to_string_lossy().into_owned())
            .collect())
    }

    /// Query `VkPhysicalDeviceSubgroupProperties` for this context's physical device.
    pub fn subgroup_properties(&self) -> vk::PhysicalDeviceSubgroupProperties<'static> {
        let mut subgroup = vk::PhysicalDeviceSubgroupProperties::default();
        let mut props = vk::PhysicalDeviceProperties2::default().push_next(&mut subgroup);
        // SAFETY: read-only property query on the live physical device owned by `self`.
        unsafe { self.instance.get_physical_device_properties2(self.physical_device, &mut props) };
        subgroup
    }
}

/// The process-wide context, if anything still holds a healthy one.
///
/// `Weak`, not `Arc`: when the last user closes, the device and its driver allocations go away
/// rather than staying resident for the life of the app. A context marked `device_lost` is never
/// handed out again even while earlier handles are still tearing down.
static SHARED: OnceLock<Mutex<Weak<Context>>> = OnceLock::new();

/// Generic core of [`shared`], testable without a Vulkan loader or GPU.
fn shared_from<T>(
    slot: &Mutex<Weak<T>>,
    is_lost: impl Fn(&T) -> bool,
    create: impl FnOnce() -> Result<Arc<T>, String>,
) -> Result<Arc<T>, String> {
    // A poisoned lock means a previous caller panicked mid-creation. Recovering the guard is safe:
    // the invariant is only "this Weak is either live-and-healthy or replaceable".
    let mut guard = slot.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(existing) = guard.upgrade() {
        if !is_lost(&existing) {
            return Ok(existing);
        }
        *guard = Weak::new();
    }
    let fresh = create()?;
    *guard = Arc::downgrade(&fresh);
    Ok(fresh)
}

/// The shared context, creating a fresh one if no healthy context is currently live.
///
/// `:camera` builds two segmenters — `BokehAnalyzer` for the preview and
/// `StillBokehRenderer` for the capture — and must not end up with two devices.
/// If a previous context suffered `VK_ERROR_DEVICE_LOST`, this creates a brand-new `VkDevice`
/// immediately even if an older handle is still dropping on another thread.
pub fn shared() -> Result<Arc<Context>, String> {
    let slot = SHARED.get_or_init(|| Mutex::new(Weak::new()));
    shared_from(slot, Context::is_device_lost, || Context::new().map(Arc::new))
}

#[cfg(test)]
mod shared_context_tests {
    use super::shared_from;
    use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
    use std::sync::{Arc, Mutex, Weak};

    struct FakeContext {
        id: usize,
        lost: AtomicBool,
    }

    #[test]
    fn shared_reuses_live_healthy_context_and_replaces_dropped_ones() {
        let slot: Mutex<Weak<FakeContext>> = Mutex::new(Weak::new());
        let next_id = AtomicUsize::new(1);
        let make = || {
            let id = next_id.fetch_add(1, Ordering::Relaxed);
            Ok(Arc::new(FakeContext { id, lost: AtomicBool::new(false) }))
        };

        let first = shared_from(&slot, |c| c.lost.load(Ordering::Acquire), make).expect("first");
        let second = shared_from(&slot, |c| c.lost.load(Ordering::Acquire), make).expect("second");
        assert_eq!(first.id, 1);
        assert!(Arc::ptr_eq(&first, &second), "healthy context must be reused");

        drop(first);
        drop(second);
        let third = shared_from(&slot, |c| c.lost.load(Ordering::Acquire), make).expect("third");
        assert_eq!(third.id, 2, "dropping all refs creates a fresh context");
    }

    #[test]
    fn shared_replaces_lost_context_even_while_previous_handle_still_holds_it() {
        // Regression: after VK_ERROR_DEVICE_LOST during generation, an immediate engine retry
        // called context::shared() while the closing Gemma4Handle still held Arc<Context> on its
        // shutdown thread, receiving the dead VkDevice and failing upload with
        // `queue_submit ERROR_DEVICE_LOST`.
        let slot: Mutex<Weak<FakeContext>> = Mutex::new(Weak::new());
        let next_id = AtomicUsize::new(1);
        let make = || {
            let id = next_id.fetch_add(1, Ordering::Relaxed);
            Ok(Arc::new(FakeContext { id, lost: AtomicBool::new(false) }))
        };

        let held_lost = shared_from(&slot, |c| c.lost.load(Ordering::Acquire), make).expect("first");
        assert_eq!(held_lost.id, 1);
        held_lost.lost.store(true, Ordering::Release);

        // Keep `held_lost` alive to simulate a still-tearing-down handle on another thread.
        let replacement =
            shared_from(&slot, |c| c.lost.load(Ordering::Acquire), make).expect("replacement");
        assert_eq!(replacement.id, 2, "lost context must never be handed back");
        assert!(!Arc::ptr_eq(&held_lost, &replacement));

        // Subsequent callers share the healthy replacement.
        let reused = shared_from(&slot, |c| c.lost.load(Ordering::Acquire), make).expect("reused");
        assert!(Arc::ptr_eq(&replacement, &reused));
        drop(held_lost);
    }
}
