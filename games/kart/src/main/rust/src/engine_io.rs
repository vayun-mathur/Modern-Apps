//! Engine dynamic-mesh assembly and HUD standings JSON formatting.

use crate::mesh::{self, KartVertex};
use crate::race::Race;

/// Format the race's full telemetry array as JSON and clear pending SFX event flags.
pub(crate) fn format_standings_json(race: &mut Race) -> String {
    let telem = race.telemetry();
    let _ = race.take_sfx_events();
    let mut out = String::from("[");
    for (idx, t) in telem.iter().enumerate() {
        if idx > 0 {
            out.push(',');
        }
        out.push_str(&format!(
            "{{\"player\":\"{}\",\"seat\":{},\"human\":{},\"finished\":{},\"lap\":{},\"progress\":{:.4},\"place\":{},\
\"speed\":{},\"item\":\"{}\",\"secondary_item\":\"{}\",\"charges\":{},\
\"drift_charge\":{:.3},\"drift_tier\":{},\"boost\":{},\"star\":{},\"wrong_way\":{},\
\"coins\":{},\"balloons\":{},\"battle_score\":{},\"battle_ms\":{},\
\"gliding\":{},\"mag\":{},\"draft\":{},\"bullet\":{},\"phantom\":{},\"shrunk\":{},\
\"mirrored\":{},\"look_back\":{},\"placement_hidden\":{},\"sfx\":{},\"mx\":{:.4},\"mz\":{:.4}}}",
            escape(&t.player),
            t.seat,
            t.human,
            t.finished,
            t.lap,
            t.progress,
            t.place,
            t.speed_kmh,
            t.item,
            t.secondary_item,
            t.item_charges,
            t.drift_charge,
            t.drift_tier,
            t.boost,
            t.star,
            t.wrong_way,
            t.coins,
            t.balloons,
            t.battle_score,
            t.battle_time_left_ms,
            t.gliding,
            t.in_mag_zone,
            t.drafting,
            t.bullet,
            t.phantom,
            t.shrunk,
            t.mirrored,
            t.look_back,
            t.placement_hidden,
            t.sfx_events,
            t.mx,
            t.mz
        ));
    }
    out.push(']');
    out
}

pub(crate) fn escape(s: &str) -> String {
    s.replace('\\', "\\\\").replace('"', "\\\"")
}

/// Build the per-frame dynamic 3D vertex buffer (compatibility wrapper returning full slice).
#[allow(dead_code)]
pub(crate) fn build_dynamic_frame(race: &Race) -> Vec<KartVertex> {
    let frame = race.camera_frame_for(race.cam_seat);
    build_dynamic_frame_ex(race, frame.pos, frame.up, frame.underwater).0
}

/// Build the per-frame dynamic 3D vertex buffer split into `(vertices, opaque_count)`:
/// - `vertices[..opaque_count]`: Skybox dome, karts (`.glb` or procedural), items, coins, hazards, lap visuals
/// - `vertices[opaque_count..]`: Alpha-blended grounded radial contact shadows + pooled GPU particle billboards
pub(crate) fn build_dynamic_frame_ex(
    race: &Race,
    cam_pos: [f32; 3],
    cam_up: [f32; 3],
    underwater: f32,
) -> (Vec<KartVertex>, usize) {
    let mut dynamic: Vec<KartVertex> = Vec::new();
    // 1. Per-biome Skybox Dome (opaque, unlit, bypasses fog).
    crate::skybox::build_skybox_dome(
        &mut dynamic,
        cam_pos,
        race.track.theme.sky,
        underwater,
        race.ticks,
    );

    // 2. Opaque dynamic world: karts, shells, bananas, bombs, blast rings, coins, hazards, boxes.
    let kart_states = race.kart_render_states();
    for ks in &kart_states {
        mesh::build_kart_mesh(
            &mut dynamic,
            mesh::KartMeshSpec {
                x: ks.x,
                y: ks.y,
                z: ks.z,
                yaw: ks.yaw,
                seat: ks.seat,
                ai: ks.ai,
                build: ks.build,
                spin: ks.spin,
                boost: ks.boost,
                drift_tier: ks.drift_tier,
                star: ks.star,
                steer: ks.steer,
                gliding: ks.gliding,
                in_mag_zone: ks.in_mag_zone,
                mag_bank: ks.mag_bank,
                wheel_spin: ks.wheel_spin,
                wheel_fold: ks.wheel_fold,
                propeller_fold: ks.propeller_fold,
                propeller_spin: ks.propeller_spin,
                susp_pitch: ks.susp_pitch,
                susp_roll: ks.susp_roll,
                shrunk: ks.shrunk,
                bullet: ks.bullet,
                phantom: ks.phantom,
                trick_anim: ks.trick_anim,
                balloons: ks.balloons,
                show_balloons: ks.show_balloons,
                primary_item: ks.primary_item,
                primary_charges: ks.primary_charges,
                trailing: ks.trailing,
                is_ghost: ks.is_ghost,
                yuu: ks.yuu,
                driver_pose: ks.driver_pose,
                ticks: race.ticks,
            },
        );
    }
    let shells = race.shell_render_states();
    for &(x, y, z, kind) in &shells {
        mesh::build_shell_kind_mesh(&mut dynamic, x, y, z, kind, race.ticks);
    }
    let bananas = race.banana_positions();
    for &(x, y, z) in &bananas {
        mesh::build_banana_mesh(&mut dynamic, x, y, z);
    }
    let bombs = race.bomb_positions();
    for &(x, y, z, fuse) in &bombs {
        mesh::build_bomb_mesh(&mut dynamic, x, y, z, fuse, race.ticks);
    }
    for ring in race.blast_rings() {
        mesh::build_blast_ring_mesh(&mut dynamic, ring);
    }
    let coins = race.coin_positions();
    for &(x, y, z) in &coins {
        mesh::build_coin_mesh(&mut dynamic, x, y, z, race.ticks);
    }
    for (x, y, z, r) in race.moving_hazard_positions() {
        mesh::build_moving_hazard_mesh(&mut dynamic, x, y, z, r, race.ticks);
    }
    let boxes = race.box_positions_3d();
    for &(x, y, z, is_double) in &boxes {
        mesh::build_item_box_mesh(&mut dynamic, x, y, z, is_double, race.ticks);
    }
    let cam_lap = race.seats.get(race.cam_seat).map_or(0, |s| s.kart.lap);
    crate::mesh_splits::build_dynamic_lap_visuals(&mut dynamic, &race.track, cam_lap, race.ticks);

    let opaque_count = dynamic.len();

    // 3. Alpha-blended tail pass: grounded soft radial contact shadows + GPU particle billboards.
    for ks in &kart_states {
        if !ks.is_ghost {
            crate::skybox::emit_kart_shadows(
                &mut dynamic,
                ks.x,
                ks.surface_y,
                ks.z,
                ks.yaw,
                ks.air_height,
                ks.shrunk,
            );
        }
    }
    for &(x, y, z, _) in &shells {
        crate::skybox::emit_contact_shadow(&mut dynamic, x, y, z, 0.0, 0.72, 0.72, 0.2);
    }
    for &(x, y, z) in &bananas {
        crate::skybox::emit_contact_shadow(&mut dynamic, x, y, z, 0.0, 0.60, 0.60, 0.1);
    }
    for &(x, y, z, _) in &bombs {
        crate::skybox::emit_contact_shadow(&mut dynamic, x, y, z, 0.0, 0.85, 0.85, 0.2);
    }
    for &(x, y, z) in &coins {
        crate::skybox::emit_contact_shadow(&mut dynamic, x, y, z, 0.0, 0.55, 0.55, 0.4);
    }
    for &(x, y, z, _) in &boxes {
        crate::skybox::emit_contact_shadow(&mut dynamic, x, y, z, 0.0, 1.05, 1.05, 0.6);
    }
    race.particles.emit_billboards(&mut dynamic, cam_pos, cam_up);

    (dynamic, opaque_count)
}

/// View-projection for one chase camera viewport (default up = +Y, FOV = 60°).
pub fn view_proj_for(
    cam_pos: [f32; 3],
    look: [f32; 3],
    width: u32,
    height: u32,
    pre_rotation: (bool, f32),
) -> [[f32; 4]; 4] {
    view_proj_with_frame(
        crate::race_render::CameraFrame {
            pos: cam_pos,
            look,
            up: [0.0, 1.0, 0.0],
            fov_deg: 60.0,
            underwater: 0.0,
        },
        width,
        height,
        pre_rotation,
    )
}

/// View-projection using dynamic [`crate::race_render::CameraFrame`] (boost FOV punch + bank roll).
pub fn view_proj_with_frame(
    frame: crate::race_render::CameraFrame,
    width: u32,
    height: u32,
    pre_rotation: (bool, f32),
) -> [[f32; 4]; 4] {
    use glam::{Mat4, Vec3};
    let (swap_aspect, rot) = pre_rotation;
    let (w, h) = if swap_aspect {
        (height.max(1) as f32, width.max(1) as f32)
    } else {
        (width.max(1) as f32, height.max(1) as f32)
    };
    let up = Vec3::from(frame.up).try_normalize().unwrap_or(Vec3::Y);
    let fov = frame.fov_deg.clamp(40.0, 95.0).to_radians();
    let view = Mat4::look_at_rh(Vec3::from(frame.pos), Vec3::from(frame.look), up);
    let proj = Mat4::perspective_rh(fov, w / h.max(1.0), 0.1, 1500.0);
    let rot_m = Mat4::from_rotation_z(rot);
    (rot_m * proj * view).to_cols_array_2d()
}

/// Write one `ANDROID_LOG_INFO` line to logcat on Android (no-op on host).
#[cfg(target_os = "android")]
pub(crate) fn android_log_info(tag: &str, line: &str) {
    use std::ffi::CString;
    use std::os::raw::{c_char, c_int};
    extern "C" {
        fn __android_log_print(prio: c_int, tag: *const c_char, fmt: *const c_char, ...) -> c_int;
    }
    if let (Ok(tag), Ok(line), Ok(fmt)) =
        (CString::new(tag), CString::new(line), CString::new("%s"))
    {
        // SAFETY: `tag`, `fmt` (`"%s"`), and `line` are valid NUL-terminated C strings.
        let _ = unsafe { __android_log_print(4, tag.as_ptr(), fmt.as_ptr(), line.as_ptr()) };
    }
}

/// Log the winning GPU backend.
pub(crate) fn log_backend(msg: &str) {
    #[cfg(target_os = "android")]
    {
        android_log_info("kart_engine", &format!("backend: {msg}"));
    }
    #[cfg(not(target_os = "android"))]
    {
        eprintln!("kart_engine backend: {msg}");
    }
}
