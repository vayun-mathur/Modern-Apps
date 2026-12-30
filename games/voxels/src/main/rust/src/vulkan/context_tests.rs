//! Non-Android window stubs and extension list (CPU only).

use super::*;

#[test]
fn native_window_stubs_are_inert_off_android() {
    // On this (non-Android) test host `from_surface` never dereferences its arguments and returns
    // `None`, and dropping a null test handle is a no-op.
    assert!(
        unsafe { NativeWindow::from_surface(std::ptr::null_mut(), std::ptr::null_mut()) }.is_none()
    );
    drop(NativeWindow::null_for_test());
}

#[test]
fn required_extensions_are_the_surface_pair() {
    let exts = VulkanContext::required_instance_extensions();
    assert_eq!(exts.len(), 2);
    let names: Vec<String> = exts.iter().map(|e| e.to_string_lossy().into_owned()).collect();
    assert!(names.iter().any(|n| n.contains("surface")), "{names:?}");
    assert!(names.iter().any(|n| n.contains("android")), "{names:?}");
}
