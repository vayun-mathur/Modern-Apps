//! Host failure-path tests for the Vulkan renderer constructor.
use super::*;

#[test]
fn renderer_new_fails_cleanly_without_a_window_on_host() {
    // SAFETY: passing null exercises the null-window rejection path.
    let (r1, r2, r3) = unsafe {
        (
            YuuRenderer::new(std::ptr::null_mut(), 640, 480, 0, 0),
            // Negative / zero window sizes are clamped, still fail cleanly (no panic).
            YuuRenderer::new(std::ptr::null_mut(), -5, 0, 0, 0),
            YuuRenderer::new(std::ptr::null_mut(), 1280, 720, 800, 600),
        )
    };
    assert!(r1.is_err(), "host without Vulkan/window must fail cleanly");
    assert!(r2.is_err());
    assert!(r3.is_err());
}
