//! GLSL ES program: compile + link the `kart_gles` shader twins.
//!
//! The Vulkan SPIR-V pair gains GLSL ES 3.0 sources (built untouched by
//! `compileShaders`, which only knows `kart.vert`/`kart.frag`); the UBO becomes
//! three uniforms (`uViewProj` / `uSunDir` / `uCamPos`). Every failure
//! surfaces the driver info log so logcat names the bad line, not just
//! "link failed".

use glow::HasContext as _;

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
    // Prove the linker itself survives on this driver before feeding it the
    // real shaders: some Mali revisions SIGSEGV inside glLinkProgram on
    // specific source constructs (unused cross-stage uniforms, precision
    // mismatches). A crash here indicts the driver, not our source.
    link_probe(gl)?;
    let vert = compile_stage(gl, glow::VERTEX_SHADER, "kart_gles.vert", VERT_SRC)?;
    let frag = compile_stage(gl, glow::FRAGMENT_SHADER, "kart_gles.frag", FRAG_SRC)?;
    let program = link_program(gl, vert, frag, "kart_gles")?;
    crate::gles::egl::step_log("linked kart_gles program");
    Ok(program)
}

/// Link a trivial passthrough program first: if the driver's linker cannot
/// survive this, it is broken for all programs (fail cleanly) rather than
/// our source being at fault.
fn link_probe(gl: &glow::Context) -> Result<(), String> {
    const PROBE_VERT: &str =
        "#version 300 es\nlayout(location=0) in vec3 p;void main(){gl_Position=vec4(p,1.0);}\n";
    const PROBE_FRAG: &str =
        "#version 300 es\nprecision mediump float;\nout vec4 o;\nvoid main(){o=vec4(1.0);}\n";
    let vert = compile_stage(gl, glow::VERTEX_SHADER, "probe.vert", PROBE_VERT)?;
    let frag = compile_stage(gl, glow::FRAGMENT_SHADER, "probe.frag", PROBE_FRAG)?;
    let program = link_program(gl, vert, frag, "(probe)")?;
    // SAFETY: `program` was just created on `gl` and is no longer needed after the link probe.
    unsafe { gl.delete_program(program) };
    crate::gles::egl::step_log("probe program linked");
    Ok(())
}

/// Attach `vert` + `frag`, link into a program, delete both shader objects, and check status.
fn link_program(
    gl: &glow::Context,
    vert: glow::Shader,
    frag: glow::Shader,
    label: &str,
) -> Result<glow::Program, String> {
    // SAFETY: `gl` is the current EGL context on the render thread and `vert`/`frag` are valid
    // shaders created on `gl`.
    unsafe {
        let program = gl.create_program().map_err(|e| format!("glCreateProgram {label}: {e}"))?;
        gl.attach_shader(program, vert);
        gl.attach_shader(program, frag);
        gl.link_program(program);
        gl.delete_shader(vert);
        gl.delete_shader(frag);
        if !gl.get_program_link_status(program) {
            let log = gl.get_program_info_log(program);
            gl.delete_program(program);
            return Err(format!("glLinkProgram {label}: {log}"));
        }
        Ok(program)
    }
}

/// Compile one shader stage; the error carries the driver's info log.
fn compile_stage(
    gl: &glow::Context,
    stage: u32,
    name: &str,
    src: &str,
) -> Result<glow::Shader, String> {
    // SAFETY: `gl` is the current EGL context on the render thread and `src` is valid UTF-8 GLSL.
    let shader = unsafe {
        let shader = gl.create_shader(stage).map_err(|e| format!("glCreateShader {name}: {e}"))?;
        gl.shader_source(shader, src);
        gl.compile_shader(shader);
        if !gl.get_shader_compile_status(shader) {
            let log = gl.get_shader_info_log(shader);
            gl.delete_shader(shader);
            return Err(format!("glCompileShader {name}: {log}"));
        }
        shader
    };
    crate::gles::egl::step_log(&format!("compiled {name}"));
    Ok(shader)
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
