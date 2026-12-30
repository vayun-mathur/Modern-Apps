//! Shared Vulkan and EGL/GLES3 bootstrap primitives for Android native renderers.
//!
//! Centralizes the `ANativeWindow` RAII wrapper, Vulkan context/swapchain/buffer
//! setup, dynamic EGL context bring-up, and GLSL ES 3.0 shader compilation so
//! engine crates (`yuu_avatar`, `kart_engine`) expose safe high-level APIs
//! without duplicating GPU FFI boilerplate.

#![deny(missing_docs)]
#![deny(unsafe_op_in_unsafe_fn)]

pub mod egl;
pub mod gles_shaders;
pub mod vk_buffer;
pub mod vk_context;
pub mod vk_swapchain;
pub mod window;

pub use egl::{step_log, Egl};
pub use gles_shaders::compile_program;
pub use vk_buffer::{spv_words, AllocatedBuffer};
pub use vk_context::{FrameSync, VulkanContext};
pub use vk_swapchain::{
    choose_extent, choose_format, choose_image_count, choose_present_mode, pre_rotation_for,
    Swapchain,
};
pub use window::{android_log_info, ANativeWindow, NativeWindow};
