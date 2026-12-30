//! Host failure-path tests for the Vulkan renderer constructor.
use super::*;

#[test]
fn renderer_new_fails_cleanly_without_a_window_on_host() {
    let r1 = YuuRenderer::new(None, 640, 480, 0, 0);
    // Negative / zero window sizes are clamped, still fail cleanly (no panic).
    let r2 = YuuRenderer::new(None, -5, 0, 0, 0);
    let r3 = YuuRenderer::new(None, 1280, 720, 800, 600);
    assert!(r1.is_err(), "host without Vulkan/window must fail cleanly");
    assert!(r2.is_err());
    assert!(r3.is_err());
}
