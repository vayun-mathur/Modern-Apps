//! Vulkan surface bootstrap: re-exports the shared [`gpu_support`] context and window types.

pub use gpu_support::{ANativeWindow, FrameSync, NativeWindow, VulkanContext};

/// Vulkan `VkApplicationInfo` name for the kart engine renderer.
pub const APP_NAME: &std::ffi::CStr = c"Kart";

#[cfg(test)]
mod context_tests;
