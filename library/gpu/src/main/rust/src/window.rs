//! RAII wrapper around Android's `ANativeWindow` and logcat info logging.

use std::os::raw::c_void;
use std::ptr::NonNull;

/// Opaque Android window handle obtained from a JNI `Surface`.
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

#[cfg(target_os = "android")]
#[link(name = "log")]
extern "C" {
    fn __android_log_write(
        prio: std::os::raw::c_int,
        tag: *const std::os::raw::c_char,
        text: *const std::os::raw::c_char,
    ) -> std::os::raw::c_int;
}

/// Owned, reference-counted Android `ANativeWindow` handle.
///
/// Android NDK `ANativeWindow_fromSurface` already acquires one reference on
/// success; dropping `NativeWindow` releases that reference once.
pub struct NativeWindow(NonNull<ANativeWindow>);

// SAFETY: `ANativeWindow` is a thread-safe reference-counted NDK handle; engine
// callers serialize GPU surface access behind their engine mutex.
unsafe impl Send for NativeWindow {}

impl NativeWindow {
    /// Adopt a JNI `Surface` as an owned `NativeWindow`.
    ///
    /// Returns `None` if the NDK returns null or on non-Android host builds.
    ///
    /// # Safety
    /// On Android, `env` and `surface` must be live JNI handles for the current
    /// native call.
    pub unsafe fn from_jni_surface(env: *mut c_void, surface: *mut c_void) -> Option<Self> {
        #[cfg(target_os = "android")]
        {
            // SAFETY: Caller guarantees `env` and `surface` are live JNI handles;
            // `ANativeWindow_fromSurface` returns null or a newly referenced window.
            let ptr = unsafe { ANativeWindow_fromSurface(env, surface) };
            NonNull::new(ptr).map(Self)
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (env, surface);
            None
        }
    }

    /// Raw `ANativeWindow` pointer for Vulkan/EGL surface creation.
    ///
    /// The returned pointer remains valid only while `self` is alive.
    pub fn as_ptr(&self) -> *mut ANativeWindow {
        self.0.as_ptr()
    }
}

impl Drop for NativeWindow {
    fn drop(&mut self) {
        #[cfg(target_os = "android")]
        {
            // SAFETY: `self.0` was adopted with one reference from `ANativeWindow_fromSurface`
            // and is released exactly once here on drop.
            unsafe { ANativeWindow_release(self.0.as_ptr()) };
        }
    }
}

/// Write an `ANDROID_LOG_INFO` message to Android logcat (no-op on host builds).
pub fn android_log_info(tag: &str, message: &str) {
    #[cfg(target_os = "android")]
    {
        if let (Ok(c_tag), Ok(c_msg)) =
            (std::ffi::CString::new(tag), std::ffi::CString::new(message))
        {
            // SAFETY: `c_tag` and `c_msg` are live NUL-terminated C strings for the call.
            let _ = unsafe { __android_log_write(4, c_tag.as_ptr(), c_msg.as_ptr()) };
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (tag, message);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn android_log_info_is_safe_on_host() {
        android_log_info("gpu_support", "smoke");
        android_log_info("bad\0tag", "bad\0msg");
    }
}
