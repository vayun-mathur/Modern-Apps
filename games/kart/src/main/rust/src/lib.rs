//! kart_engine: Full MK8D-parity 3D kart racer engine — 16 circuits + 2 Battle
//! Arenas, 5 speed classes, 8-racer grid, 3-tier drift, ramps/gliders/mag-track,
//! 18 items, Time Trials ghost, Vulkan + GLES renderers.

pub mod build_parts;
pub mod camera;
pub mod driver_anim;
mod driver_roster;
pub mod engine;
mod engine_io;
pub mod ghost;
mod glb_decode;
pub mod glb_loader;
pub mod glb_render;
pub mod gles;
pub mod items;
pub mod items_ai;
pub mod items_sim;
pub mod mesh;
mod mesh_driver_prims;
pub mod mesh_items;
pub mod mesh_kart;
mod mesh_kart_parts;
pub mod mesh_props;
pub mod mesh_scrap_drivers;
mod mesh_scrap_drivers_b;
mod mesh_scrap_drivers_c;
pub mod mesh_splits;
pub mod mesh_track_features;
mod mesh_yuu_accessories;
pub mod mesh_yuu_driver;
mod mesh_yuu_param;
mod mesh_yuu_styles;
pub mod mesh_zones;
pub mod particles;
pub mod pbr_atlas;
pub mod physics;
pub mod physics_pack;
pub mod physics_transform;
pub mod race;
pub mod race_config;
mod race_items;
mod race_render;
mod race_setup;
pub mod renderer;
pub mod skybox;
pub mod split_screen;
pub mod track;
pub mod track_catalog;
mod track_catalog_arenas;
mod track_catalog_crown;
mod track_catalog_early;
mod track_catalog_flower;
mod track_catalog_star;
mod track_math;
pub mod track_sections;
pub mod track_splits;
pub mod track_zones;
pub mod vulkan;
pub mod yuu_traits;

use build_parts::{AiDifficulty, GameMode, ItemRule, KartBuild, RaceConfig};
use jni::objects::{JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jfloat, jint, jstring};
use jni::{Env, EnvUnowned};
use jni_bridge::{jni_direct, jni_fn};

#[cfg(target_os = "android")]
use std::os::raw::c_void as CVoid;

fn get_string(env: &Env, s: &JString) -> Option<String> {
    s.try_to_string(env).ok()
}

fn parse_player_ids(csv: &str) -> Vec<String> {
    csv.split(',').map(str::trim).filter(|s| !s.is_empty()).map(str::to_string).collect()
}

#[cfg(test)]
mod drift_item_tests;
#[cfg(test)]
mod engine_pbr_tests;
#[cfg(test)]
mod lib_tests;
#[cfg(test)]
mod mk8d_parity_tests;
#[cfg(test)]
mod track_mk8d_tests;

/// Adopt the engine state (idempotent; called once from `KartNative` init).
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_games_kart_util_KartNative_nativeInit<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
) -> jboolean {
    let _ = &mut env;
    engine::ensure_engine();
    true
}

jni_direct! { /// Select track id and speed class for the next race.
Java_com_vayunmathur_games_kart_util_KartNative_nativeConfigureRace; (_class: JClass<'l>, track_id: jint, speed_class: jint) {
    engine::ensure_engine();
    let tid = track_id.max(0) as usize;
    engine::configure_race(tid, physics::SpeedClass::from_id(speed_class));
} }

/// Configure full MK8D race options (course, speed class, mode, AI, items, assists, kart build).
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_vayunmathur_games_kart_util_KartNative_nativeConfigureRaceEx<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    track_id: jint,
    speed_class: jint,
    mode: jint,
    ai_difficulty: jint,
    item_rule: jint,
    auto_accel: jboolean,
    smart_steer: jboolean,
    driver_id: jint,
    chassis_id: jint,
    tire_id: jint,
    glider_id: jint,
) {
    let _ = &mut env;
    engine::ensure_engine();
    engine::configure_race_ex(RaceConfig {
        track_id: track_id.max(0) as usize,
        speed_class: physics::SpeedClass::from_id(speed_class),
        mode: GameMode::from_id(mode),
        ai_difficulty: AiDifficulty::from_id(ai_difficulty),
        item_rule: ItemRule::from_id(item_rule),
        auto_accel: auto_accel != jni::sys::JNI_FALSE,
        smart_steer: smart_steer != jni::sys::JNI_FALSE,
        player_build: KartBuild {
            driver_id: driver_id.max(0) as u8,
            chassis_id: chassis_id.max(0) as u8,
            tire_id: tire_id.max(0) as u8,
            glider_id: glider_id.max(0) as u8,
        },
    });
}

/// Start (or restart) a race with comma-separated human seat ids.
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_games_kart_util_KartNative_nativeStartRace<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    player_ids_csv: JString<'l>,
) {
    engine::ensure_engine();
    let ids: Vec<String> = env
        .with_env(|env| -> jni::errors::Result<Vec<String>> {
            match get_string(env, &player_ids_csv) {
                Some(csv) => Ok(parse_player_ids(&csv)),
                None => Ok(Vec::new()),
            }
        })
        .resolve::<jni::errors::LogErrorAndDefault>();
    engine::start_race(ids);
}

jni_direct! { /// One player's drive sample for this tick.
Java_com_vayunmathur_games_kart_util_KartNative_nativeOnDriveInput; (_class: JClass<'l>, player: jint, throttle: jfloat, steering: jfloat, brake: jfloat) {
    if player >= 0 {
        engine::on_drive_input(player as usize, throttle, steering, brake);
    }
} }

jni_direct! { /// Drift shoulder held.
Java_com_vayunmathur_games_kart_util_KartNative_nativeSetDrift; (_class: JClass<'l>, player: jint, held: jboolean) {
    if player >= 0 {
        engine::set_drift(player as usize, held != jni::sys::JNI_FALSE);
    }
} }

jni_direct! { /// Fire the held item forward.
Java_com_vayunmathur_games_kart_util_KartNative_nativeUseItem; (_class: JClass<'l>, player: jint) {
    if player >= 0 {
        engine::use_item(player as usize);
    }
} }

jni_direct! { /// Extra MK8D inputs: back-throw, trail hold, look-back camera, mid-air trick.
Java_com_vayunmathur_games_kart_util_KartNative_nativeSetExtraInput; (_class: JClass<'l>, player: jint, item_back: jboolean, item_hold: jboolean, look_back: jboolean, trick: jboolean) {
    if player >= 0 {
        engine::set_extra_input(
            player as usize,
            item_back != jni::sys::JNI_FALSE,
            item_hold != jni::sys::JNI_FALSE,
            look_back != jni::sys::JNI_FALSE,
            trick != jni::sys::JNI_FALSE,
        );
    }
} }

jni_direct! { /// Apply Rocket Start result (`1 = perfect`, `2 = stall`, `0 = normal`).
Java_com_vayunmathur_games_kart_util_KartNative_nativeTriggerRocketStart; (_class: JClass<'l>, player: jint, tier: jint) {
    if player >= 0 {
        engine::trigger_rocket_start(player as usize, tier);
    }
} }

/// Load serialized Time Trials personal-best ghost keyframes.
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_games_kart_util_KartNative_nativeLoadGhost<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    ghost_data: JString<'l>,
) {
    engine::ensure_engine();
    let data: String = env
        .with_env(|env| -> jni::errors::Result<String> {
            Ok(get_string(env, &ghost_data).unwrap_or_default())
        })
        .resolve::<jni::errors::LogErrorAndDefault>();
    engine::load_ghost(&data);
}

/// Assign (or clear with empty JSON) a custom 3D Yuu avatar for human seat `seat` (`0..4`).
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_games_kart_util_KartNative_nativeSetSeatYuu<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    seat: jint,
    config_json: JString<'l>,
) {
    if seat < 0 {
        return;
    }
    engine::ensure_engine();
    let data: String = env
        .with_env(|env| -> jni::errors::Result<String> {
            Ok(get_string(env, &config_json).unwrap_or_default())
        })
        .resolve::<jni::errors::LogErrorAndDefault>();
    engine::set_seat_yuu(seat as usize, &data);
}

/// Register a bundled glTF 2.0 (`.glb`) asset by name (e.g. `"kado"`, `"kart_classic"`).
/// Returns `true` when the `.glb` parsed cleanly and was stored in the runtime registry.
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_games_kart_util_KartNative_nativeRegisterGlbAsset<
    'l,
>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    asset_name: JString<'l>,
    glb_bytes: JByteArray<'l>,
) -> jboolean {
    engine::ensure_engine();
    let payload: Option<(String, Vec<u8>)> = env
        .with_env(|env| -> jni::errors::Result<Option<(String, Vec<u8>)>> {
            let Some(name) = get_string(env, &asset_name) else {
                return Ok(None);
            };
            let bytes = env.convert_byte_array(glb_bytes)?;
            Ok(Some((name, bytes)))
        })
        .resolve::<jni::errors::LogErrorAndDefault>();
    match payload {
        Some((name, bytes)) => glb_loader::register_glb_bytes(&name, &bytes).is_ok(),
        None => false,
    }
}

jni_direct! { /// Pause or resume the live race simulation.
Java_com_vayunmathur_games_kart_util_KartNative_nativeSetPaused; (_class: JClass<'l>, paused: jboolean) {
    engine::ensure_engine();
    engine::set_paused(paused != jni::sys::JNI_FALSE);
} }

jni_fn! { /// Export recorded Time Trials ghost keyframes from the current/last race.
Java_com_vayunmathur_games_kart_util_KartNative_nativeGetGhostData -> jstring; (_class: JClass<'l>) |env| {
        let null = std::ptr::null_mut();
        match env.new_string(engine::export_ghost()) {
            Ok(s) => Ok(s.into_raw()),
            Err(_) => Ok(null),
        }
    } }

jni_fn! { /// Snapshot for HUD/standings + minimap + SFX events.
Java_com_vayunmathur_games_kart_util_KartNative_nativeGetStandingsJson -> jstring; (_class: JClass<'l>) |env| {
        let null = std::ptr::null_mut();
        match env.new_string(engine::standings_json()) {
            Ok(s) => Ok(s.into_raw()),
            Err(_) => Ok(null),
        }
    } }

/// Surface ready: adopt the window, build the renderer, start the 60 Hz render thread.
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_games_kart_util_KartNative_nativeSurfaceCreated<'l>(
    env: EnvUnowned<'l>,
    _class: JClass<'l>,
    surface: JObject<'l>,
) {
    engine::ensure_engine();
    #[cfg(target_os = "android")]
    {
        let env_raw = env.as_raw() as *mut CVoid;
        let surf_raw = surface.as_raw() as *mut CVoid;
        // SAFETY: `env` and `surface` are live JNI handles from Android's `SurfaceHolder`;
        // `window` is null-checked and either adopted by `create_renderer` or released on error.
        let created = unsafe {
            let window = vulkan::context::ANativeWindow_fromSurface(env_raw, surf_raw);
            if window.is_null() {
                false
            } else if !engine::create_renderer(window, 1280, 720) {
                vulkan::context::ANativeWindow_release(window);
                false
            } else {
                true
            }
        };
        if !created {
            return;
        }
        let gen = engine::render_generation();
        std::thread::spawn(move || {
            let mut last = std::time::Instant::now();
            loop {
                if !engine::has_renderer() || engine::render_generation() != gen {
                    break;
                }
                engine::tick_and_render();
                let elapsed = last.elapsed();
                let target = std::time::Duration::from_millis(16);
                if elapsed < target {
                    std::thread::sleep(target - elapsed);
                }
                last = std::time::Instant::now();
                if !engine::is_running() || engine::render_generation() != gen {
                    break;
                }
            }
        });
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, surface);
    }
}

jni_direct! { /// Surface resized.
Java_com_vayunmathur_games_kart_util_KartNative_nativeSurfaceChanged; (_class: JClass<'l>, width: jint, height: jint) {
    engine::resize_renderer(width, height);
} }

jni_direct! { /// Surface gone.
Java_com_vayunmathur_games_kart_util_KartNative_nativeSurfaceDestroyed; (_class: JClass<'l>) {
    engine::destroy_renderer();
} }

jni_direct! { /// Activity gone.
Java_com_vayunmathur_games_kart_util_KartNative_nativeOnDestroy; (_class: JClass<'l>) {
    engine::destroy_engine();
} }

#[cfg(test)]
mod tests {
    use crate::mesh::build_track_mesh;
    use crate::race::Race;

    #[test]
    fn engine_smoke() {
        let mesh = build_track_mesh();
        assert!(!mesh.is_empty());
        let mut race = Race::new(&["p1".to_string()]);
        race.tick(1.0 / 60.0);
        assert!(!race.standings().is_empty());
    }
}
