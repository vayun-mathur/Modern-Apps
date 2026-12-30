//! GLSL ES program: compile + link the `kart_gles` shader twins.
//!
//! The Vulkan SPIR-V pair gains GLSL ES 3.0 sources (built untouched by
//! `compileShaders`, which only knows `kart.vert`/`kart.frag`); the UBO becomes
//! three uniforms (`uViewProj` / `uSunDir` / `uCamPos`). Every failure
//! surfaces the driver info log so logcat names the bad line, not just
//! "link failed".

/// Vertex shader: `#version 300 es`, Vulkan `clip.y` flip removed.
pub const VERT_SRC: &str = include_str!("../../shaders/kart_gles.vert");
/// Fragment shader: `#version 300 es`, same `ndl` + `exp` fog `0.0045`.
pub const FRAG_SRC: &str = include_str!("../../shaders/kart_gles.frag");

/// View-projection uniform (mirrors the Vulkan UBO's `viewProj`).
pub const U_VIEW_PROJ: &str = "uViewProj";
/// Fixed sun direction (mirrors the Vulkan UBO's `sunDir`).
pub const U_SUN_DIR: &str = "uSunDir";
/// Chase-cam position, the fog origin (mirrors the Vulkan UBO's `camPos`).
pub const U_CAM_POS: &str = "uCamPos";
/// Per-track sky/fog RGB (mirrors the Vulkan UBO's `skyColor`).
pub const U_SKY_COLOR: &str = "uSkyColor";
/// Elapsed race time in seconds (drives scrolling chevrons & caustics).
pub const U_TIME: &str = "uTime";
/// Underwater caustic & fog blend (`0.0..=1.0`).
pub const U_UNDERWATER: &str = "uUnderwater";
/// Atmospheric distance fog density coefficient.
pub const U_FOG_DENSITY: &str = "uFogDensity";
/// Procedural PBR texture atlas sampler (`TEXTURE0`).
pub const U_ATLAS: &str = "uAtlas";
#[cfg(test)]
mod shaders_tests;

/// Compile `VERT_SRC` + `FRAG_SRC`, link, return the program. On any failure
/// the returned string carries the shader/program info log from the driver.
pub fn compile_program(gl: &glow::Context) -> Result<glow::Program, String> {
    gpu_support::gles_shaders::compile_program(
        gl,
        crate::gles::egl::LOG_TAG,
        "kart_gles",
        "kart_gles.vert",
        VERT_SRC,
        "kart_gles.frag",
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
        for uniform in [
            U_VIEW_PROJ,
            U_SUN_DIR,
            U_CAM_POS,
            U_SKY_COLOR,
            U_TIME,
            U_UNDERWATER,
            U_FOG_DENSITY,
            U_ATLAS,
        ] {
            assert!(
                VERT_SRC.contains(uniform) || FRAG_SRC.contains(uniform),
                "neither stage declares {uniform}"
            );
        }
        // Each stage declares only what it uses (Mali linkers dislike dead
        // cross-stage uniforms): uViewProj is vert-only, lighting/atlas are frag-only.
        assert!(VERT_SRC.contains(U_VIEW_PROJ), "vert missing {U_VIEW_PROJ}");
        for uniform in
            [U_SUN_DIR, U_CAM_POS, U_SKY_COLOR, U_TIME, U_UNDERWATER, U_FOG_DENSITY, U_ATLAS]
        {
            assert!(!VERT_SRC.contains(uniform), "vert must not declare {uniform}");
            assert!(FRAG_SRC.contains(uniform), "frag missing {uniform}");
        }
        assert!(!FRAG_SRC.contains(U_VIEW_PROJ), "frag must not declare {U_VIEW_PROJ}");
    }
}
