//! Host failure-path tests for the backend dispatch seam.
use super::*;

#[test]
fn vulkan_only_and_select_fail_cleanly_without_a_window_on_host() {
    let r_vk = Renderer::try_vulkan_only(None, 640, 480, 640, 480);
    let r_sel = Renderer::select(None, 640, 480, 640, 480);
    assert!(r_vk.is_err(), "Vulkan-only must fail cleanly on host");
    if let Err(e) = r_vk {
        assert!(!e.is_empty(), "error must describe the failure");
    }
    assert!(r_sel.is_err(), "both backends must fail cleanly on host");
    if let Err(e) = r_sel {
        assert!(e.contains("no renderer"), "combined error: {e}");
    }
}
