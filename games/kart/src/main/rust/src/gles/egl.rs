//! EGL display, surface, and context: re-exports the shared [`gpu_support::egl`] module.

pub use gpu_support::egl::{
    Egl, CONFIG_ATTRIBS_565, CONFIG_ATTRIBS_D16, CONFIG_ATTRIBS_D24, CONTEXT_ATTRIBS,
};
#[cfg(test)]
use khronos_egl as egl;

/// Logcat tag for kart engine EGL bring-up steps.
pub const LOG_TAG: &str = "kart_egl";

/// Log one EGL bring-up step under [`LOG_TAG`].
pub(crate) fn step_log(step: &str) {
    gpu_support::step_log(LOG_TAG, step);
}

#[cfg(test)]
mod egl_tests;
