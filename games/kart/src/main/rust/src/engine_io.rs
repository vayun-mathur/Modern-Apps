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
\"mirrored\":{},\"look_back\":{},\"sfx\":{},\"mx\":{:.4},\"mz\":{:.4}}}",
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

/// Build the per-frame dynamic 3D vertex buffer (karts, ghost, items, coins, hazards, rings).
pub(crate) fn build_dynamic_frame(race: &Race) -> Vec<KartVertex> {
    let mut dynamic: Vec<KartVertex> = Vec::new();
    for ks in race.kart_render_states() {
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
                ticks: race.ticks,
            },
        );
    }
    for (x, y, z, kind) in race.shell_render_states() {
        mesh::build_shell_kind_mesh(&mut dynamic, x, y, z, kind, race.ticks);
    }
    for (x, y, z) in race.banana_positions() {
        mesh::build_banana_mesh(&mut dynamic, x, y, z);
    }
    for (x, y, z, fuse) in race.bomb_positions() {
        mesh::build_bomb_mesh(&mut dynamic, x, y, z, fuse, race.ticks);
    }
    for ring in race.blast_rings() {
        mesh::build_blast_ring_mesh(&mut dynamic, ring);
    }
    for (x, y, z) in race.coin_positions() {
        mesh::build_coin_mesh(&mut dynamic, x, y, z, race.ticks);
    }
    for (x, y, z, r) in race.moving_hazard_positions() {
        mesh::build_moving_hazard_mesh(&mut dynamic, x, y, z, r, race.ticks);
    }
    for (x, y, z, is_double) in race.box_positions_3d() {
        mesh::build_item_box_mesh(&mut dynamic, x, y, z, is_double, race.ticks);
    }
    let cam_lap = race.seats.get(race.cam_seat).map_or(0, |s| s.kart.lap);
    crate::mesh_splits::build_dynamic_lap_visuals(&mut dynamic, &race.track, cam_lap, race.ticks);
    dynamic
}

/// View-projection for one chase camera viewport.
pub fn view_proj_for(
    cam_pos: [f32; 3],
    look: [f32; 3],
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
    let view = Mat4::look_at_rh(Vec3::from(cam_pos), Vec3::from(look), Vec3::Y);
    let proj = Mat4::perspective_rh(70.0_f32.to_radians(), w / h.max(1.0), 0.1, 1500.0);
    let rot_m = Mat4::from_rotation_z(rot);
    (rot_m * proj * view).to_cols_array_2d()
}

/// Log the winning GPU backend.
pub(crate) fn log_backend(msg: &str) {
    #[cfg(target_os = "android")]
    unsafe {
        use std::ffi::CString;
        use std::os::raw::{c_char, c_int};
        extern "C" {
            fn __android_log_print(
                prio: c_int,
                tag: *const c_char,
                fmt: *const c_char,
                ...
            ) -> c_int;
        }
        if let (Ok(tag), Ok(line), Ok(fmt)) = (
            CString::new("kart_engine"),
            CString::new(format!("backend: {msg}")),
            CString::new("%s"),
        ) {
            __android_log_print(4, tag.as_ptr(), fmt.as_ptr(), line.as_ptr());
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        eprintln!("kart_engine backend: {msg}");
    }
}
