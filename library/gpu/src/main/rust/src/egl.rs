//! Dynamic EGL 1.4 display, window surface, and OpenGL ES 3.0 context bootstrap.

use crate::window::NativeWindow;
use khronos_egl as egl;
use std::os::raw::c_void;

/// Dynamically loaded `libEGL.so` (EGL 1.4 entry points).
type Api = egl::DynamicInstance<egl::EGL1_4>;

/// Config attributes: 8-bit RGBA, 24-bit depth, ES3-renderable window surface.
pub const CONFIG_ATTRIBS_D24: &[egl::Int] = &[
    egl::RED_SIZE,
    8,
    egl::GREEN_SIZE,
    8,
    egl::BLUE_SIZE,
    8,
    egl::ALPHA_SIZE,
    8,
    egl::DEPTH_SIZE,
    24,
    egl::RENDERABLE_TYPE,
    egl::OPENGL_ES3_BIT,
    egl::SURFACE_TYPE,
    egl::WINDOW_BIT,
    egl::NONE,
];

/// Fallback config attributes: 8-bit RGBA, 16-bit depth (for Mali drivers that only back D16).
pub const CONFIG_ATTRIBS_D16: &[egl::Int] = &[
    egl::RED_SIZE,
    8,
    egl::GREEN_SIZE,
    8,
    egl::BLUE_SIZE,
    8,
    egl::ALPHA_SIZE,
    8,
    egl::DEPTH_SIZE,
    16,
    egl::RENDERABLE_TYPE,
    egl::OPENGL_ES3_BIT,
    egl::SURFACE_TYPE,
    egl::WINDOW_BIT,
    egl::NONE,
];

/// Last-resort config attributes: RGB565 + 16-bit depth.
pub const CONFIG_ATTRIBS_565: &[egl::Int] = &[
    egl::RED_SIZE,
    5,
    egl::GREEN_SIZE,
    6,
    egl::BLUE_SIZE,
    5,
    egl::DEPTH_SIZE,
    16,
    egl::RENDERABLE_TYPE,
    egl::OPENGL_ES3_BIT,
    egl::SURFACE_TYPE,
    egl::WINDOW_BIT,
    egl::NONE,
];

/// Context attributes requesting OpenGL ES 3.0.
pub const CONTEXT_ATTRIBS: &[egl::Int] = &[egl::CONTEXT_CLIENT_VERSION, 3, egl::NONE];

/// RAII EGL display, window surface, and ES 3.0 context.
///
/// Tear down explicitly with [`Self::teardown`] on the render thread; `Drop`
/// re-runs it idempotently if explicit teardown was skipped.
pub struct Egl {
    /// Dynamically loaded EGL entry points.
    api: Api,
    /// Default display (terminated on teardown).
    display: egl::Display,
    /// Chosen ES3 window config.
    config: egl::Config,
    /// Window surface (recreated on resize).
    surface: Option<egl::Surface>,
    /// OpenGL ES 3.0 context.
    context: Option<egl::Context>,
    /// Tag used for bring-up step logging (e.g. `"yuu_egl"` or `"kart_egl"`).
    log_tag: &'static str,
    /// Idempotence guard for [`Self::teardown`] / `Drop`.
    terminated: bool,
}

impl Egl {
    /// Bring up display, config, window surface, and current ES 3.0 context on `window`.
    ///
    /// Returns `Err("null ANativeWindow")` when `window` is `None`.
    pub fn new(window: Option<&NativeWindow>, log_tag: &'static str) -> Result<Self, String> {
        let Some(window) = window else {
            return Err("null ANativeWindow".into());
        };
        // SAFETY: `Api::load_required` dynamically loads `libEGL.so`, and
        // `egl::DEFAULT_DISPLAY` is the standard EGL sentinel display handle.
        let (api, display) = unsafe {
            let api = Api::load_required().map_err(|e| format!("load libEGL: {e:?}"))?;
            step_log(log_tag, "libEGL loaded");
            let display = api
                .get_display(egl::DEFAULT_DISPLAY)
                .ok_or_else(|| "eglGetDisplay failed".to_string())?;
            (api, display)
        };
        step_log(log_tag, "eglGetDisplay ok");
        api.initialize(display).map_err(|e| format!("eglInitialize: {e:?}"))?;
        step_log(log_tag, "eglInitialize ok");
        let mut configs = Vec::with_capacity(1);
        let mut config = None;
        let mut config_name = "none";
        for (label, attribs) in
            [("D24", CONFIG_ATTRIBS_D24), ("D16", CONFIG_ATTRIBS_D16), ("565", CONFIG_ATTRIBS_565)]
        {
            configs.clear();
            if api.choose_config(display, attribs, &mut configs).is_err() {
                continue;
            }
            if let Some(&c) = configs.first() {
                config = Some(c);
                config_name = label;
                break;
            }
        }
        let config = config.ok_or_else(|| "no ES3 window EGL config".to_string())?;
        step_log(log_tag, &format!("eglChooseConfig ok ({config_name})"));
        let mut egl =
            Self { api, display, config, surface: None, context: None, log_tag, terminated: false };
        egl.create_surface(window)?;
        step_log(log_tag, "eglCreateWindowSurface ok");
        let context = egl
            .api
            .create_context(display, config, None, CONTEXT_ATTRIBS)
            .map_err(|e| format!("eglCreateContext (ES3): {e:?}"))?;
        egl.context = Some(context);
        egl.make_current()?;
        step_log(log_tag, "eglMakeCurrent ok");
        egl.api.swap_interval(display, 1).map_err(|e| format!("eglSwapInterval: {e:?}"))?;
        egl.probe_context()?;
        Ok(egl)
    }

    /// Re-create the window surface on the same display, config, and context.
    pub fn resize(&mut self, window: Option<&NativeWindow>) -> Result<(), String> {
        let Some(window) = window else {
            return Err("null ANativeWindow".into());
        };
        if let Some(surface) = self.surface.take() {
            let _ = self.unbind();
            let _ = self.api.destroy_surface(self.display, surface);
        }
        self.create_surface(window)?;
        self.make_current()?;
        self.api.swap_interval(self.display, 1).map_err(|e| format!("eglSwapInterval: {e:?}"))?;
        Ok(())
    }

    /// Present the current back buffer.
    pub fn swap_buffers(&self) -> Result<(), String> {
        match self.surface {
            Some(surface) => self
                .api
                .swap_buffers(self.display, surface)
                .map_err(|e| format!("eglSwapBuffers: {e:?}")),
            None => Err("eglSwapBuffers: no surface".into()),
        }
    }

    /// Resolve a GL entry point for `glow` (returns null when absent).
    pub fn proc_address(&self, name: &str) -> *const c_void {
        self.api.get_proc_address(name).map(|f| f as *const c_void).unwrap_or(std::ptr::null())
    }

    /// Verify that `eglGetProcAddress(name)` resolves to a non-null entry point.
    pub fn require_proc(&self, name: &str) -> Result<(), String> {
        if self.proc_address(name).is_null() {
            return Err(format!("eglGetProcAddress({name}) returned null"));
        }
        Ok(())
    }

    /// Probe every symbol in `required_procs` and load a `glow::Context` on this current EGL context.
    pub fn load_gl_context(&self, required_procs: &[&str]) -> Result<glow::Context, String> {
        for name in required_procs {
            self.require_proc(name)?;
        }
        // SAFETY: `self` owns an active ES 3.0 context on this thread and every required entry
        // point in `required_procs` resolved non-null above.
        Ok(unsafe { glow::Context::from_loader_function(|name| self.proc_address(name)) })
    }

    /// Probe surface dimensions and `glGetString(GL_VERSION)` before loading `glow`.
    fn probe_context(&self) -> Result<(), String> {
        let surface = self.surface.ok_or_else(|| "probe: no surface".to_string())?;
        let w = self
            .api
            .query_surface(self.display, surface, egl::WIDTH)
            .map_err(|e| format!("eglQuerySurface WIDTH: {e:?}"))?;
        let h = self
            .api
            .query_surface(self.display, surface, egl::HEIGHT)
            .map_err(|e| format!("eglQuerySurface HEIGHT: {e:?}"))?;
        step_log(self.log_tag, &format!("surface {w}x{h}"));
        if w <= 0 || h <= 0 {
            return Err(format!("surface has zero size ({w}x{h}) — not yet laid out"));
        }
        const GL_VERSION: u32 = 0x1F02;
        let f = self
            .api
            .get_proc_address("glGetString")
            .ok_or_else(|| "eglGetProcAddress(glGetString) returned null".to_string())?;
        // SAFETY: `eglGetProcAddress("glGetString")` returns the GLES `const GLubyte *(GLenum)`
        // entry point on the active EGL context, and a non-null return points to a static
        // NUL-terminated driver version string.
        let version = unsafe {
            let callable: extern "C" fn(u32) -> *const std::os::raw::c_uchar =
                std::mem::transmute(f);
            let version_ptr = callable(GL_VERSION);
            if version_ptr.is_null() {
                return Err("glGetString(GL_VERSION) returned null".to_string());
            }
            std::ffi::CStr::from_ptr(version_ptr.cast::<std::os::raw::c_char>())
                .to_string_lossy()
                .into_owned()
        };
        step_log(self.log_tag, &format!("GL_VERSION: {version}"));
        Ok(())
    }

    /// Unbind, destroy surface/context, and terminate the display. Idempotent.
    pub fn teardown(&mut self) {
        if self.terminated {
            return;
        }
        self.terminated = true;
        if self.surface.is_some() || self.context.is_some() {
            let _ = self.unbind();
        }
        if let Some(surface) = self.surface.take() {
            let _ = self.api.destroy_surface(self.display, surface);
        }
        if let Some(context) = self.context.take() {
            let _ = self.api.destroy_context(self.display, context);
        }
        let _ = self.api.terminate(self.display);
    }

    fn create_surface(&mut self, window: &NativeWindow) -> Result<(), String> {
        // SAFETY: `window` is a live `NativeWindow` reference compatible with `self.config`.
        let surface = unsafe {
            self.api.create_window_surface(
                self.display,
                self.config,
                window.as_ptr() as egl::NativeWindowType,
                None,
            )
        }
        .map_err(|e| format!("eglCreateWindowSurface: {e:?}"))?;
        self.surface = Some(surface);
        Ok(())
    }

    fn make_current(&self) -> Result<(), String> {
        self.api
            .make_current(self.display, self.surface, self.surface, self.context)
            .map_err(|e| format!("eglMakeCurrent: {e:?}"))
    }

    fn unbind(&self) -> Result<(), String> {
        self.api
            .make_current(self.display, None, None, None)
            .map_err(|e| format!("eglMakeCurrent (unbind): {e:?}"))
    }
}

impl Drop for Egl {
    fn drop(&mut self) {
        self.teardown();
    }
}

/// Log one EGL bring-up step to logcat on Android or stderr on host.
pub fn step_log(tag: &str, step: &str) {
    #[cfg(target_os = "android")]
    {
        crate::window::android_log_info(tag, &format!("egl bring-up: {step}"));
    }
    #[cfg(not(target_os = "android"))]
    {
        eprintln!("{tag}: {step}");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn egl_new_rejects_none_window() {
        let err = Egl::new(None, "test_egl").err().unwrap_or_default();
        assert_eq!(err, "null ANativeWindow");
    }
}
