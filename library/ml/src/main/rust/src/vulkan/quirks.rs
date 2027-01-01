//! Physical-device driver quirk table for known broken mobile Vulkan compilers.
//!
//! # Mali Bifrost / Midgard (`#1047`)
//!
//! Early ARM Mali Bifrost (`Mali-G71`, `Mali-G72`, `Mali-G51`, `Mali-G52`, `Mali-G31`) and
//! Midgard (`Mali-T6xx`/`T7xx`/`T8xx`) Android drivers — notably Samsung SM-T515's Mali-G71
//! (`v1.r26p0-01eac0`, `libGLES_mali.so`) — abort inside `vkCreateComputePipelines` with a fatal
//! `SIGSEGV` in `llvm::SelectionDAGISel::CannotYetSelect` (`BifrostDAGToDAGISel::Select`).
//!
//! Because that crash kills the process before `vkCreateComputePipelines` can return an error,
//! probing Vulkan and catching a `VkResult` cannot protect the user. Instead, we inspect
//! `VkPhysicalDeviceProperties` (which never compiles any shader) and:
//! 1. route vision handles (`SelfieSegmenter`, `ModnetSegmenter`, `SubjectSegmenter`,
//!    `FaceDetector`, `FaceEmbedder`, `PalmDetector`) to the pure-Rust CPU executor
//!    [`crate::cpu_vision::CpuVisionNet`] without ever calling `vkCreateComputePipelines`, and
//! 2. force `packed_fp16 = true` on `Context` so even non-vision callers never send 16-bit
//!    storage/fp16 SPIR-V into Bifrost's crashing LLVM backend.
//!
//! Modern Valhall Mali GPUs (`Mali-G77`, `Mali-G78`, `Mali-G610`, `Mali-G710`, `Mali-G715`,
//! `Immortalis-G715`, `Mali-G720`, `Immortalis-G720`, `Immortalis-G925`) and all Adreno /
//! Tensor / desktop GPUs stay on the Vulkan GPU path.

use ash::vk;

/// PCI / Khronos vendor ID for ARM Mali GPUs (`0x13B5`).
pub const VENDOR_ARM: u32 = 0x13B5;

/// Extract the exact model token immediately following `"mali-"` (ASCII alphanumeric run,
/// lowercased) so `"Mali-G71"` and `"Mali-G71 MP2"` return `Some("g71")` while `"Mali-G715"` and
/// `"Mali-G710"` return `Some("g715")` and `Some("g710")` without false prefix matches.
fn mali_model_token(device_name: &str) -> Option<String> {
    let lower = device_name.to_ascii_lowercase();
    let after = lower.split_once("mali-")?.1;
    let token: String = after.chars().take_while(|c| c.is_ascii_alphanumeric()).collect();
    if token.is_empty() {
        None
    } else {
        Some(token)
    }
}

/// True for Midgard models (`t604`, `t624`, `t720`, `t760`, `t820`, `t830`, `t860`, `t880`, ...).
fn is_midgard_token(token: &str) -> bool {
    let Some(rest) = token.strip_prefix('t') else {
        return false;
    };
    rest.len() >= 3 && rest.bytes().all(|b| b.is_ascii_digit())
}

/// Whether `(vendor_id, device_name, driver_version)` identifies an ARM Mali Bifrost/Midgard GPU
/// with the crashing LLVM `SelectionDAGISel::CannotYetSelect` compute compiler.
pub fn is_crashing_mali_bifrost(vendor_id: u32, device_name: &str, driver_version: u32) -> bool {
    if vendor_id != VENDOR_ARM {
        return false;
    }
    let Some(token) = mali_model_token(device_name) else {
        return false;
    };
    if matches!(token.as_str(), "g71" | "g72" | "g51" | "g52" | "g31") || is_midgard_token(&token) {
        return true;
    }
    if token == "g76" {
        let major = vk::api_version_major(driver_version);
        return major > 0 && major <= 32;
    }
    false
}

/// Convenience check against a live `vk::PhysicalDevice` (used by `Context::pick_device`).
pub(crate) fn is_crashing_device(
    instance: &ash::Instance,
    physical_device: vk::PhysicalDevice,
) -> bool {
    // SAFETY: read-only property query on a physical device enumerated from `instance`.
    let props = unsafe { instance.get_physical_device_properties(physical_device) };
    let name = props.device_name_as_c_str().map(|c| c.to_string_lossy()).unwrap_or_default();
    is_crashing_mali_bifrost(props.vendor_id, &name, props.driver_version)
}

/// Decide whether vision handles should execute on CPU for a device identity and optional
/// `MODELRUNNER_CPU_VISION` / `debug.modelrunner.cpu_vision` knob (`"1"` forces CPU, `"0"` forces
/// GPU, anything else defers to [`is_crashing_mali_bifrost`]).
pub fn prefer_cpu_vision(
    vendor_id: u32,
    device_name: &str,
    driver_version: u32,
    knob: Option<&str>,
) -> bool {
    match knob.map(str::trim) {
        Some("1") => true,
        Some("0") => false,
        _ => is_crashing_mali_bifrost(vendor_id, device_name, driver_version),
    }
}

/// Runtime backend selection for vision handles (`createSelfie`, `createModnet`, etc.).
///
/// Checks `MODELRUNNER_CPU_VISION` / `debug.modelrunner.cpu_vision` first; when unset, inspects
/// `Context::shared()`'s physical device properties (which never invoke `vkCreateComputePipelines`)
/// and returns `Ok(None)` when CPU execution should be used or `Ok(Some(ctx))` for GPU execution.
pub fn vision_context() -> Option<std::sync::Arc<super::context::Context>> {
    let knob = crate::knobs::get("cpu_vision");
    if knob.as_deref().map(str::trim) == Some("1") {
        return None;
    }
    let ctx = super::context::shared().ok()?;
    if prefer_cpu_vision(ctx.vendor_id, &ctx.device_name, ctx.driver_version, knob.as_deref()) {
        crate::timing::log_android(
            5,
            &format!(
                "routing vision net to CPU fallback for {} (vendor=0x{:04x}, driver=0x{:08x})",
                ctx.device_name, ctx.vendor_id, ctx.driver_version
            ),
        );
        return None;
    }
    Some(ctx)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mali_ver(major: u32, minor: u32, patch: u32) -> u32 {
        vk::make_api_version(0, major, minor, patch)
    }

    #[test]
    fn mali_g71_r26p0_and_bifrost_siblings_route_to_cpu() {
        let r26 = mali_ver(26, 0, 0);
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G71", r26));
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G71 MP2", r26));
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G72", mali_ver(29, 0, 0)));
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G51", r26));
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G52 MC2", mali_ver(32, 0, 0)));
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G31", r26));
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-T880", mali_ver(21, 0, 0)));
        assert!(is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G76", r26));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G76", mali_ver(38, 0, 0)));
    }

    #[test]
    fn modern_valhall_mali_and_other_vendors_stay_on_gpu() {
        let r49 = mali_ver(49, 0, 0);
        // Critical: "Mali-G715" / "Mali-G710" start with "Mali-G71" as a string prefix!
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G715", r49));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G715-Immortalis MC10", r49));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Immortalis-G715", r49));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G710", r49));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G720", r49));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Immortalis-G925", r49));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G610 MC6", r49));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G78", mali_ver(32, 0, 0)));
        assert!(!is_crashing_mali_bifrost(VENDOR_ARM, "Mali-G77", mali_ver(26, 0, 0)));
        // Qualcomm Adreno, Apple, llvmpipe stay on GPU.
        assert!(!is_crashing_mali_bifrost(0x5143, "Adreno (TM) 750", mali_ver(512, 762, 0)));
        assert!(!is_crashing_mali_bifrost(0x5143, "Adreno (TM) 619", mali_ver(512, 530, 0)));
        assert!(!is_crashing_mali_bifrost(0x10005, "llvmpipe (LLVM 18.1.8, 256 bits)", 1));
    }

    #[test]
    fn cpu_vision_knob_overrides_quirk_both_ways() {
        let r26 = mali_ver(26, 0, 0);
        assert!(prefer_cpu_vision(VENDOR_ARM, "Mali-G71", r26, None));
        assert!(!prefer_cpu_vision(VENDOR_ARM, "Mali-G71", r26, Some("0")));
        assert!(prefer_cpu_vision(0x5143, "Adreno (TM) 750", 1, Some("1")));
        assert!(!prefer_cpu_vision(0x5143, "Adreno (TM) 750", 1, None));
    }
}
