//! Shared GLSL ES 3.0 shader compilation, probe-linking, and program linking.

use crate::egl::step_log;
use glow::HasContext as _;

/// Compile vertex and fragment GLSL ES 3.0 sources, run a trivial link probe first,
/// link the program, and return it.
///
/// Must be called with an EGL ES 3.0 context current on this thread.
pub fn compile_program(
    gl: &glow::Context,
    log_tag: &str,
    label: &str,
    vert_name: &str,
    vert_src: &str,
    frag_name: &str,
    frag_src: &str,
) -> Result<glow::Program, String> {
    // Prove the linker survives a trivial passthrough program before feeding it
    // the real shaders, so driver linker crashes are attributed cleanly.
    link_probe(gl, log_tag)?;
    let vert = compile_stage(gl, log_tag, glow::VERTEX_SHADER, vert_name, vert_src)?;
    let frag = compile_stage(gl, log_tag, glow::FRAGMENT_SHADER, frag_name, frag_src)?;
    let program = link_program(gl, label, vert, frag)?;
    step_log(log_tag, &format!("linked {label} program"));
    Ok(program)
}

fn link_probe(gl: &glow::Context, log_tag: &str) -> Result<(), String> {
    const PROBE_VERT: &str =
        "#version 300 es\nlayout(location=0) in vec3 p;void main(){gl_Position=vec4(p,1.0);}\n";
    const PROBE_FRAG: &str =
        "#version 300 es\nprecision mediump float;\nout vec4 o;\nvoid main(){o=vec4(1.0);}\n";
    let vert = compile_stage(gl, log_tag, glow::VERTEX_SHADER, "probe.vert", PROBE_VERT)?;
    let frag = compile_stage(gl, log_tag, glow::FRAGMENT_SHADER, "probe.frag", PROBE_FRAG)?;
    let program = link_program(gl, "(probe)", vert, frag)?;
    // SAFETY: `gl` has a current EGL context on this thread and `program` was just created on it.
    unsafe { gl.delete_program(program) };
    step_log(log_tag, "probe program linked");
    Ok(())
}

fn link_program(
    gl: &glow::Context,
    label: &str,
    vert: glow::Shader,
    frag: glow::Shader,
) -> Result<glow::Program, String> {
    // SAFETY: `gl` has a current EGL context on this thread and `vert`/`frag` are compiled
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

fn compile_stage(
    gl: &glow::Context,
    log_tag: &str,
    stage: u32,
    name: &str,
    src: &str,
) -> Result<glow::Shader, String> {
    // SAFETY: `gl` has a current EGL context on this thread and `src` is valid UTF-8 GLSL.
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
    step_log(log_tag, &format!("compiled {name}"));
    Ok(shader)
}
