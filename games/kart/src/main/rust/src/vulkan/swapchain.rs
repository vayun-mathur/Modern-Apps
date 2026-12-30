//! Swapchain + depth + classic render pass: re-exports the shared [`gpu_support`] swapchain.

pub use gpu_support::{
    choose_extent, choose_format, choose_image_count, choose_present_mode, pre_rotation_for,
    Swapchain,
};

#[cfg(test)]
mod swapchain_tests;
