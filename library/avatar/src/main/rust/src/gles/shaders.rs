//! GLSL ES program: compile + link the `yuu_avatar_gles` shader twins.
//!
//! The Vulkan SPIR-V pair gains GLSL ES 3.0 sources (built untouched by
//! `compileShaders`, which only knows `yuu_avatar.vert`/`yuu_avatar.frag`); the UBO
//! becomes uniforms (`uViewProj` / `uSunDir` / `uCamPos` / `uBones[32]` /
//! `uAlbedo`). Every failure surfaces the driver info log so logcat names the
//! bad line, not just "link failed".

/// Vertex shader: `#version 300 es`, Vulkan `clip.y` flip removed.
pub const VERT_SRC: &str = include_str!("../../shaders/yuu_avatar_gles.vert");
/// Fragment shader: `#version 300 es`, same lighting as the Vulkan twin.
pub const FRAG_SRC: &str = include_str!("../../shaders/yuu_avatar_gles.frag");

/// View-projection uniform (mirrors the Vulkan UBO's `viewProj`).
pub const U_VIEW_PROJ: &str = "uViewProj";
/// Fixed sun direction (mirrors the Vulkan UBO's `sunDir`).
pub const U_SUN_DIR: &str = "uSunDir";
/// Preview-cam position, the fade origin (mirrors the Vulkan UBO's `camPos`).
pub const U_CAM_POS: &str = "uCamPos";
/// Bone matrices (mirrors the Vulkan UBO's `bones`).
pub const U_BONES: &str = "uBones";
/// Albedo sampler.
pub const U_ALBEDO: &str = "uAlbedo";
#[cfg(test)]
mod shaders_tests;

/// Compile `VERT_SRC` + `FRAG_SRC`, link, return the program. On any failure
/// the returned string carries the shader/program info log from the driver.
/// Must be called with the EGL context current on this thread.
pub fn compile_program(gl: &glow::Context) -> Result<glow::Program, String> {
    gpu_support::gles_shaders::compile_program(
        gl,
        crate::gles::egl::LOG_TAG,
        "yuu_avatar_gles",
        "yuu_avatar_gles.vert",
        VERT_SRC,
        "yuu_avatar_gles.frag",
        FRAG_SRC,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn gles_shaders_are_300_es_with_matching_uniforms() {
        for src in [VERT_SRC, FRAG_SRC] {
            assert!(src.trim_start().starts_with("#version 300 es"), "missing ES 3.0 preamble");
        }
        assert!(!VERT_SRC.contains("clip.y = -clip.y"), "Vulkan Y flip must not ship on GLES");
        for uniform in [U_VIEW_PROJ, U_SUN_DIR, U_CAM_POS, U_BONES, U_ALBEDO] {
            assert!(
                VERT_SRC.contains(uniform) || FRAG_SRC.contains(uniform),
                "neither stage declares {uniform}"
            );
        }
        // Each stage declares only what it uses (Mali linkers dislike dead
        // cross-stage uniforms): uViewProj + uBones are vert-only, sun/cam are
        // frag-only.
        assert!(VERT_SRC.contains(U_VIEW_PROJ), "vert missing {U_VIEW_PROJ}");
        assert!(VERT_SRC.contains(U_BONES), "vert missing {U_BONES}");
        assert!(!VERT_SRC.contains(U_SUN_DIR), "vert must not declare {U_SUN_DIR}");
        assert!(!VERT_SRC.contains(U_CAM_POS), "vert must not declare {U_CAM_POS}");
        assert!(!FRAG_SRC.contains(U_VIEW_PROJ), "frag must not declare {U_VIEW_PROJ}");
        for uniform in [U_SUN_DIR, U_CAM_POS, U_ALBEDO] {
            assert!(FRAG_SRC.contains(uniform), "frag missing {uniform}");
        }
    }
}
