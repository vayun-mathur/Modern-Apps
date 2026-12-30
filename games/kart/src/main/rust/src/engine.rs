//! Engine state: the race, the renderer, and the 60 Hz tick that binds them.

use crate::build_parts::RaceConfig;
use crate::engine_io;
#[cfg(test)]
use crate::engine_io::escape;
use crate::ghost::GhostTrack;
use crate::mesh;
use crate::mesh_yuu_driver::YuuDriverTraits;
use crate::physics::{DriveInput, RocketStart, SpeedClass};
use crate::race::Race;
use crate::renderer::Renderer;
use crate::split_screen::{self, ViewportPass, MAX_SPLIT_PLAYERS};
use crate::vulkan::context::{ANativeWindow, VulkanContext};
use crate::vulkan::renderer::KartRenderer;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};
use std::time::Instant;

/// Fixed physics step: the race advances in 60 Hz slices no matter the frame rate.
const STEP: f32 = 1.0 / 60.0;

/// Engine state, behind the global lock.
pub struct EngineState {
    /// The live race (created by `start_race`).
    pub race: Option<Race>,
    /// Selected race configuration for the next `start_race`.
    pub next_config: RaceConfig,
    /// Per-seat custom 3D Yuu traits for P1..P4 (`None` = built-in driver).
    pub next_yuu_configs: [Option<YuuDriverTraits>; MAX_SPLIT_PLAYERS],
    /// Loaded Time Trials playback ghost for the next `start_race`.
    pub next_ghost: GhostTrack,
    /// True while race simulation is paused (renders static frame without stepping).
    pub paused: bool,
    /// The renderer (created by `create_renderer`).
    pub renderer: Option<Renderer>,
    /// Static track vertex count (from the last `upload_track`).
    pub track_count: usize,
    /// Pending human inputs by seat.
    pub pending: Vec<DriveInput>,
    /// Live window handle (released on destroy).
    pub window_ptr: Option<*mut ANativeWindow>,
    /// Surface width.
    pub width: u32,
    /// Surface height.
    pub height: u32,
    /// When the engine started (for tick pacing).
    pub last_tick: Instant,
    /// Leftover fractional step time.
    pub accumulator: f32,
    /// False once the surface is gone: the render thread exits.
    pub running: bool,
}

// SAFETY: `EngineState` is only accessed through `ENGINE`'s global `Mutex`; renderer and
// window handle operations stay serialized behind that lock.
unsafe impl Send for EngineState {}

impl EngineState {
    /// Destroy any live renderer and release the adopted `ANativeWindow` once.
    fn release_window(&mut self) {
        if let Some(win) = self.window_ptr.take() {
            // SAFETY: `win` was adopted via `ANativeWindow_fromSurface` in `create_renderer`
            // and is released exactly once after its renderer has been torn down.
            unsafe { crate::vulkan::context::ANativeWindow_release(win) };
        }
    }
}

static ENGINE: OnceLock<Mutex<Option<EngineState>>> = OnceLock::new();
static RENDER_GEN: AtomicU64 = AtomicU64::new(0);

/// Monotonic surface generation: lets an older render thread exit if a new surface took over.
pub fn render_generation() -> u64 {
    RENDER_GEN.load(Ordering::Acquire)
}

fn engine_lock() -> &'static Mutex<Option<EngineState>> {
    ENGINE.get_or_init(|| Mutex::new(None))
}

/// Run `f` on the engine state, if it exists.
pub fn with_engine<F, R>(f: F) -> Option<R>
where
    F: FnOnce(&mut EngineState) -> R,
{
    let mut guard = engine_lock().lock().ok()?;
    let state = guard.as_mut()?;
    Some(f(state))
}

/// Configure track id and speed class for the next `start_race`.
pub fn configure_race(track_id: usize, speed_class: SpeedClass) {
    with_engine(|s| {
        s.next_config.track_id = track_id % crate::track::TOTAL_COURSE_COUNT;
        s.next_config.speed_class = speed_class;
    });
}

/// Configure full MK8D race options (course, speed, mode, difficulty, item rules, assists, build).
pub fn configure_race_ex(mut config: RaceConfig) {
    config.track_id %= crate::track::TOTAL_COURSE_COUNT;
    with_engine(|s| {
        s.next_config = config;
    });
}

/// Load a serialized Time Trials personal-best ghost for the next race.
pub fn load_ghost(data: &str) {
    let ghost = GhostTrack::decode(data);
    with_engine(|s| {
        s.next_ghost = ghost;
    });
}

/// Export the current race's recorded Time Trials ghost data.
pub fn export_ghost() -> String {
    with_engine(|s| s.race.as_ref().map(|r| r.recorded_ghost.encode()).unwrap_or_default())
        .unwrap_or_default()
}

/// Set or clear a custom Yuu avatar appearance JSON for human seat `seat` (`0..4`).
pub fn set_seat_yuu(seat: usize, config_json: &str) {
    if seat >= MAX_SPLIT_PLAYERS {
        return;
    }
    let parsed = YuuDriverTraits::from_config_json(config_json);
    with_engine(|s| {
        s.next_yuu_configs[seat] = parsed;
        if let Some(race) = s.race.as_mut() {
            if let Some(slot) = race.seats.get_mut(seat) {
                if slot.ai.is_none() {
                    slot.yuu = parsed;
                }
            }
        }
    });
}

/// Pause or resume the 60 Hz race simulation.
pub fn set_paused(paused: bool) {
    with_engine(|s| {
        s.paused = paused;
        s.last_tick = Instant::now();
    });
}

/// Start (or restart) a race with these human seat ids using `next_config`.
pub fn start_race(human_ids: Vec<String>) {
    with_engine(|s| {
        let mut race = Race::new_with_config_and_yuus(
            &human_ids,
            s.next_config,
            s.next_ghost.clone(),
            &s.next_yuu_configs,
        );
        race.cam_seat = 0;
        s.paused = false;
        s.pending = vec![DriveInput::default(); race.seat_count()];
        if let Some(r) = s.renderer.as_mut() {
            let mesh = mesh::build_track_mesh_for(&race.track);
            s.track_count = mesh.len();
            r.upload_track(&mesh);
        }
        s.race = Some(race);
        s.accumulator = 0.0;
    });
}

fn ensure_pending(s: &mut EngineState, n: usize) {
    let target = n.min(crate::race::MAX_SEATS);
    while s.pending.len() < target {
        s.pending.push(DriveInput::default());
    }
}

/// Feed one human drive sample. Merges with (never clears) drift/item edges.
pub fn on_drive_input(player: usize, throttle: f32, steering: f32, brake: f32) {
    if player >= crate::race::MAX_SEATS {
        return;
    }
    with_engine(|s| {
        ensure_pending(s, player + 1);
        if let Some(p) = s.pending.get_mut(player) {
            p.throttle = if throttle.is_finite() { throttle.clamp(0.0, 1.0) } else { 0.0 };
            p.steering = if steering.is_finite() { steering.clamp(-1.0, 1.0) } else { 0.0 };
            p.brake = if brake.is_finite() { brake.clamp(0.0, 1.0) } else { 0.0 };
        }
    });
}

/// Set the drift shoulder for one seat.
pub fn set_drift(player: usize, held: bool) {
    if player >= crate::race::MAX_SEATS {
        return;
    }
    with_engine(|s| {
        ensure_pending(s, player + 1);
        if let Some(p) = s.pending.get_mut(player) {
            p.drift = held;
        }
    });
}

/// Fire one seat's held item forward.
pub fn use_item(player: usize) {
    if player >= crate::race::MAX_SEATS {
        return;
    }
    with_engine(|s| {
        ensure_pending(s, player + 1);
        if let Some(p) = s.pending.get_mut(player) {
            p.item = true;
        }
    });
}

/// Feed extra MK8D inputs: backward item throw, item trailing hold, rear-view, jump trick.
pub fn set_extra_input(
    player: usize,
    item_back: bool,
    item_hold: bool,
    look_back: bool,
    trick: bool,
) {
    if player >= crate::race::MAX_SEATS {
        return;
    }
    with_engine(|s| {
        ensure_pending(s, player + 1);
        if let Some(p) = s.pending.get_mut(player) {
            if item_back {
                p.item_back = true;
            }
            p.item_hold = item_hold;
            p.look_back = look_back;
            p.trick = trick;
        }
    });
}

/// Apply Rocket Start launch result (`1 = perfect boost`, `2 = stall`, else normal).
pub fn trigger_rocket_start(player: usize, tier: i32) {
    let result = match tier {
        1 => RocketStart::Perfect,
        2 => RocketStart::Stall,
        _ => RocketStart::Normal,
    };
    with_engine(|s| {
        if let Some(r) = s.race.as_mut() {
            r.trigger_rocket_start(player, result);
        }
    });
}

/// Snapshot for HUD/standings + minimap + SFX events: JSON array of objects.
pub fn standings_json() -> String {
    with_engine(|s| s.race.as_mut().map(engine_io::format_standings_json))
        .flatten()
        .unwrap_or_else(|| "[]".into())
}

/// Create the renderer for a live window.
///
/// # Safety
/// `window` must be a live `ANativeWindow` adopted from the JNI surface; ownership moves here.
pub unsafe fn create_renderer(window: *mut ANativeWindow, width: i32, height: i32) -> bool {
    with_engine(|state| {
        if let Some(mut old) = state.renderer.take() {
            old.destroy();
            old.destroy_context();
        }
        state.release_window();
        state.running = false;
        let w = width.max(1) as u32;
        let h = height.max(1) as u32;
        // SAFETY: Caller guarantees `window` is a live adopted `ANativeWindow`.
        let mut renderer = match unsafe { Renderer::select(window, width, height, w, h) } {
            Ok(r) => r,
            Err(e) => {
                log_backend(&e);
                return false;
            }
        };
        if let Some(race) = state.race.as_ref() {
            let mesh = mesh::build_track_mesh_for(&race.track);
            state.track_count = mesh.len();
            renderer.upload_track(&mesh);
        }
        state.window_ptr = Some(window);
        state.width = w;
        state.height = h;
        state.renderer = Some(renderer);
        state.running = true;
        RENDER_GEN.fetch_add(1, Ordering::AcqRel);
        true
    })
    .unwrap_or(false)
}

/// Try the Vulkan path, returning the error string on failure.
///
/// # Safety
/// Same contract as [`create_renderer`].
pub(crate) unsafe fn try_vulkan(
    window: *mut ANativeWindow,
    width: i32,
    height: i32,
    state_width: u32,
    state_height: u32,
) -> Result<Renderer, String> {
    // SAFETY: Caller guarantees `window` is a live adopted `ANativeWindow`.
    let ctx = match unsafe { VulkanContext::new(window, width, height) } {
        Ok(c) => c,
        Err(e) => return Err(format!("context: {e}")),
    };
    match KartRenderer::new(ctx, state_width, state_height) {
        Ok(r) => Ok(Renderer::Vulkan(Box::new(r))),
        Err(e) => Err(format!("renderer: {e}")),
    }
}

pub(crate) use crate::engine_io::log_backend;
pub use crate::engine_io::view_proj_for;

/// Resize swapchain or EGL surface.
pub fn resize_renderer(width: i32, height: i32) {
    with_engine(|state| {
        state.width = width.max(1) as u32;
        state.height = height.max(1) as u32;
        if let Some(mut r) = state.renderer.take() {
            let Some(window) = state.window_ptr else {
                r.destroy();
                r.destroy_context();
                return;
            };
            if let Renderer::Gles(g) = &mut r {
                // SAFETY: `window` is the live adopted `ANativeWindow` stored in `state`.
                if unsafe { g.resize(window, state.width, state.height) }.is_ok() {
                    state.renderer = Some(r);
                } else {
                    r.destroy();
                }
                return;
            }
            r.destroy();
            r.destroy_context();
            // SAFETY: `window` is the live adopted `ANativeWindow` stored in `state`.
            if let Ok(mut fresh) =
                unsafe { try_vulkan(window, width, height, state.width, state.height) }
            {
                let mesh = match state.race.as_ref() {
                    Some(race) => mesh::build_track_mesh_for(&race.track),
                    None => mesh::build_track_mesh(),
                };
                state.track_count = mesh.len();
                fresh.upload_track(&mesh);
                state.renderer = Some(fresh);
            }
        }
    });
}

/// Destroy the renderer (surface gone). The race survives rotation.
pub fn destroy_renderer() {
    with_engine(|state| {
        if let Some(mut r) = state.renderer.take() {
            r.destroy();
            r.destroy_context();
            state.running = false;
            RENDER_GEN.fetch_add(1, Ordering::AcqRel);
        }
        state.release_window();
    });
}

/// Destroy everything (activity gone).
pub fn destroy_engine() {
    let Ok(mut guard) = engine_lock().lock() else {
        return;
    };
    if let Some(mut state) = guard.take() {
        if let Some(mut r) = state.renderer.take() {
            r.destroy();
            r.destroy_context();
        }
        state.release_window();
    }
}

/// One frame: step race at 60 Hz, rebuild dynamic mesh, update camera, and draw.
pub fn tick_and_render() {
    with_engine(|s| {
        let now = Instant::now();
        let frame_dt = now.duration_since(s.last_tick).as_secs_f32().clamp(0.0, 0.25);
        s.last_tick = now;
        let (Some(renderer), Some(race)) = (s.renderer.as_mut(), s.race.as_mut()) else {
            return;
        };
        if !s.paused {
            s.accumulator += frame_dt;
            let mut steps = 0;
            while s.accumulator >= STEP && steps < 5 {
                for (seat, input) in s.pending.iter().enumerate() {
                    race.set_input(seat, *input);
                }
                for p in s.pending.iter_mut() {
                    p.item = false;
                    p.item_back = false;
                }
                race.tick(STEP);
                s.accumulator -= STEP;
                steps += 1;
            }
        }

        let primary_cam = race.camera_frame_for(race.cam_seat);
        let (dynamic, opaque_count) = engine_io::build_dynamic_frame_ex(
            race,
            primary_cam.pos,
            primary_cam.up,
            primary_cam.underwater,
        );
        let rects =
            split_screen::compute_viewports(race.human_count, renderer.width(), renderer.height());
        let pre_rot = renderer.pre_rotation();
        let time = race.ticks as f32 * STEP;
        let passes: Vec<ViewportPass> = rects
            .into_iter()
            .map(|rect| {
                let frame = race.camera_frame_for(rect.seat);
                let view_proj =
                    engine_io::view_proj_with_frame(frame, rect.width, rect.height, pre_rot);
                ViewportPass {
                    rect,
                    view_proj,
                    cam_pos: frame.pos,
                    time,
                    underwater: frame.underwater,
                }
            })
            .collect();
        let sky_color = race.track.theme.sky;
        let track_count = s.track_count;
        let _ = renderer.draw_views(&passes, sky_color, track_count, &dynamic, opaque_count);
    });
}

/// Create the engine state if absent.
pub fn ensure_engine() {
    let Ok(mut guard) = engine_lock().lock() else {
        return;
    };
    if guard.is_none() {
        *guard = Some(EngineState {
            race: None,
            next_config: RaceConfig::default(),
            next_yuu_configs: [None; MAX_SPLIT_PLAYERS],
            next_ghost: GhostTrack::default(),
            paused: false,
            renderer: None,
            track_count: 0,
            pending: Vec::new(),
            window_ptr: None,
            width: 0,
            height: 0,
            last_tick: Instant::now(),
            accumulator: 0.0,
            running: false,
        });
    }
}

/// Whether the render thread should keep running.
pub fn is_running() -> bool {
    with_engine(|s| s.running).unwrap_or(false)
}

/// Whether a renderer is live.
pub fn has_renderer() -> bool {
    with_engine(|s| s.renderer.is_some()).unwrap_or(false)
}

#[cfg(test)]
mod engine_coverage_tests;
#[cfg(test)]
mod engine_tests;
