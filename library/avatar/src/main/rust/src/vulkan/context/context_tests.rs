//! Host-side tests for Vulkan bootstrap helpers that need no device.
use super::*;

#[test]
fn required_extensions_are_surface_and_android_surface() {
    let exts = VulkanContext::required_instance_extensions();
    let names: Vec<String> = exts.iter().map(|s| s.to_string_lossy().into_owned()).collect();
    assert_eq!(names.len(), 2);
    assert!(names.iter().any(|n| n.contains("VK_KHR_surface")), "{names:?}");
    assert!(names.iter().any(|n| n.contains("android_surface")), "{names:?}");
}

#[test]
fn context_new_fails_cleanly_without_a_window_on_host() {
    // No Vulkan loader / no real ANativeWindow on the host: creation must
    // return Err (for the GLES fallback), never panic or crash.
    let r = VulkanContext::new(None, APP_NAME);
    assert!(r.is_err(), "host without a live window must fail cleanly");
}
