//! End-to-end unit tests for Track B engine upgrades:
//! Underwater, 90° Anti-Gravity, BouncePad, SpeedBumpStrip, RailGrind physics & transforms,
//! dynamic chase camera FOV/roll/sway/shake juice, wheel/propeller/hop/suspension animations,
//! skybox + contact shadows + GPU particle billboards, and `.glb` runtime fallback/override.

use crate::engine_io::{build_dynamic_frame_ex, view_proj_with_frame};
use crate::glb_loader::{clear_glb_registry, register_glb_bytes, CHUNK_BIN, CHUNK_JSON, GLB_MAGIC};
use crate::mesh::{build_kart_mesh, build_track_mesh_for, KartMeshSpec};
use crate::physics::{resolve_kart_collisions, DriveInput, KartBody, KartTransform, SpeedClass};
use crate::race::Race;
use crate::track;

#[test]
fn underwater_zone_applies_buoyancy_splash_propeller_bubbles_and_caustic_blend() {
    let palm = track::track_by_id(2); // Palm Coast has UnderwaterZone at 0.22..0.40
    assert!(!palm.zones.underwater_zones.is_empty());
    let uw = palm.zones.underwater_zones[0];

    let mut race = Race::new_configured(&["p1".to_string()], 2, SpeedClass::Cc150);
    // Start just before water entry, then drive into UnderwaterZone.
    let start_s = (uw.start_s - 4.0).max(0.0);
    race.seats[0].kart = KartBody::spawn_on(&palm, start_s, 0.0);
    race.seats[0].kart.speed = 36.0;
    let gas = DriveInput { throttle: 1.0, ..Default::default() };
    race.set_input(0, gas);

    let mut saw_splash = false;
    for _ in 0..45 {
        race.tick(1.0 / 60.0);
        if race.seats[0].kart.xform.water_splash_event {
            saw_splash = true;
        }
    }
    let k = &race.seats[0].kart;
    assert!(k.is_underwater(), "kart should be inside UnderwaterZone");
    assert_eq!(k.transform_mode(), KartTransform::Underwater);
    assert!(saw_splash, "water entry should emit splash event");
    assert!(k.effective_gravity() < 15.0, "buoyant underwater gravity expected");
    assert!(
        k.xform.propeller_fold > 0.7,
        "rear propeller should unfold: {}",
        k.xform.propeller_fold
    );
    assert!(k.xform.propeller_spin > 0.0, "rear propeller should spin");
    assert!(!race.particles.is_empty(), "splash & bubbles should populate particle pool");
    let frame = race.camera_frame_for(0);
    assert!(
        frame.underwater > 0.5,
        "camera underwater caustic blend should rise: {}",
        frame.underwater
    );
}

#[test]
fn ninety_degree_anti_grav_folds_wheels_rolls_camera_and_spin_boosts_on_bump() {
    let rainbow = track::track_by_id(15); // Prism Rainbow has ±90° AntiGravZone
    assert!(!rainbow.zones.anti_grav_zones.is_empty());
    let ag = rainbow.zones.anti_grav_zones[0];
    assert!(ag.bank_rad.abs() > 1.5, "Prism Rainbow must include 90-degree anti-grav banking");

    let mut race = Race::new_configured(&["p1".to_string()], 15, SpeedClass::Cc150);
    let mid_s = (ag.start_s + ag.end_s) * 0.5;
    race.seats[0].kart = KartBody::spawn_on(&rainbow, mid_s, 0.0);
    race.seats[0].kart.speed = 38.0;
    race.set_input(0, DriveInput { throttle: 1.0, ..Default::default() });
    for _ in 0..40 {
        race.tick(1.0 / 60.0);
    }
    let k = &race.seats[0].kart;
    assert_eq!(k.transform_mode(), KartTransform::AntiGrav);
    assert!(k.in_mag_zone);
    assert!(k.mag_bank.abs() > 1.2, "kart mag_bank should track 90° zone: {}", k.mag_bank);
    assert!(k.xform.wheel_fold > 0.85, "wheels should fold 90° sideways: {}", k.xform.wheel_fold);

    // Camera up vector smoothly rolls away from vertical +Y during wall-ride!
    let frame = race.camera_frame_for(0);
    assert!(frame.up[1] < 0.92, "camera up should roll on 90° wall-ride: {:?}", frame.up);
    let vp = view_proj_with_frame(frame, 1280, 720, (false, 0.0));
    assert!(vp.iter().flatten().all(|v| v.is_finite()));

    // Rival collision inside AntiGravZone triggers Spin-Boost!
    let mut a = race.seats[0].kart.clone();
    let mut b = a.clone();
    b.x += 0.8;
    a.spin_boost_cd = 0.0;
    b.spin_boost_cd = 0.0;
    let boosted = resolve_kart_collisions(&mut [a, b]);
    assert_eq!(boosted, vec![0, 1], "anti-grav collision must trigger spin-boost");
}

#[test]
fn bounce_pad_speed_bumps_and_rail_grind_all_work_cleanly() {
    let neon = track::track_by_id(9); // Neon Speedway has BouncePad, SpeedBumpStrip, RailGrind
    assert!(!neon.zones.bounce_pads.is_empty());
    assert!(!neon.zones.speed_bumps.is_empty());
    assert!(!neon.zones.rail_grinds.is_empty());

    // 1. BouncePad launches vertically with automatic trick + boost.
    let pad = neon.zones.bounce_pads[0];
    let mut kb = KartBody::spawn_on(&neon, pad.s, pad.lateral);
    kb.speed = 32.0;
    kb.tick_on(
        &neon,
        SpeedClass::Cc150,
        &DriveInput { throttle: 1.0, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(kb.air_vy > 10.0, "bounce pad must launch upward: vy={}", kb.air_vy);
    assert!(kb.trick_done && kb.trick_anim > 0.4, "bounce pad grants auto-trick");
    assert!(kb.boost_left > 0.8, "bounce pad grants boost");

    // 2. SpeedBumpStrip undulates surface elevation & supports chain-trick boost.
    let strip = neon.zones.speed_bumps[0];
    let mut max_bump = 0.0f32;
    let mut crest_s = strip.start_s;
    for i in 0..80 {
        let s = strip.start_s + (strip.end_s - strip.start_s) * (i as f32 / 80.0);
        let h = neon.speed_bump_elevation(s);
        if h > max_bump {
            max_bump = h;
            crest_s = s;
        }
    }
    assert!(max_bump > 0.25, "speed bump strip must undulate road: {max_bump}");
    let mut ks = KartBody::spawn_on(&neon, crest_s, 0.0);
    ks.speed = 35.0;
    ks.tick_on(
        &neon,
        SpeedClass::Cc150,
        &DriveInput { throttle: 1.0, trick: true, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(ks.boost_left > 0.5, "chain-trick off speed bump crest grants boost");

    // 3. RailGrind snaps when hopping near rail, locks elevated high speed, and trick-leaps off!
    let rail = neon.zones.rail_grinds[0];
    let mut kr = KartBody::spawn_on(&neon, rail.start_s + 6.0, rail.lateral);
    kr.speed = 30.0;
    kr.air_height = 0.4;
    kr.tick_on(
        &neon,
        SpeedClass::Cc150,
        &DriveInput { throttle: 1.0, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(kr.is_grinding_rail(), "kart hopping onto rail should lock into RailGrind");
    assert_eq!(kr.transform_mode(), KartTransform::RailGrind);
    assert!(kr.speed >= 36.0, "rail grind maintains high speed");
    // Cooldown ticks down, then trick tap leaps off with trick boost!
    for _ in 0..20 {
        kr.tick_on(
            &neon,
            SpeedClass::Cc150,
            &DriveInput { throttle: 1.0, ..Default::default() },
            1.0 / 60.0,
        );
    }
    kr.tick_on(
        &neon,
        SpeedClass::Cc150,
        &DriveInput { throttle: 1.0, trick: true, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(!kr.is_grinding_rail(), "trick tap leaps off rail");
    assert!(kr.air_vy > 8.0 && kr.trick_done, "rail exit performs trick leap");
}

#[test]
fn dynamic_camera_fov_punches_on_boost_and_frame_splits_opaque_and_alpha_passes() {
    let mut race = Race::new_configured(&["p1".to_string()], 13, SpeedClass::Cc150);
    let base_fov = race.camera_frame_for(0).fov_deg;
    assert!((base_fov - 60.0).abs() < 0.5);

    race.seats[0].kart.boost_now();
    race.set_input(
        0,
        DriveInput { throttle: 1.0, steering: 0.7, drift: true, ..Default::default() },
    );
    for _ in 0..35 {
        race.tick(1.0 / 60.0);
    }
    let boost_fov = race.camera_frame_for(0).fov_deg;
    assert!(
        boost_fov > 69.0 && boost_fov <= 72.1,
        "boost FOV punch expected 60->72, got {boost_fov}"
    );
    assert!(race.seats[0].kart.xform.wheel_spin > 0.0, "wheels must spin");

    let frame = race.camera_frame_for(0);
    let (verts, opaque_count) =
        build_dynamic_frame_ex(&race, frame.pos, frame.up, frame.underwater);
    assert!(
        opaque_count > 0 && opaque_count < verts.len(),
        "must have both opaque and alpha passes"
    );
    assert_eq!(opaque_count % 3, 0);
    assert_eq!(verts.len() % 3, 0);
    // Opaque pass starts with skybox dome (`mat.w == -1.0`).
    assert!((verts[0].mat[3] - (-1.0)).abs() < 1e-5, "skybox dome leads opaque pass");
    // Alpha pass carries grounded contact shadows (`-2.0`) and GPU particle billboards (`-3.0`).
    let alpha = &verts[opaque_count..];
    assert!(alpha.iter().any(|v| (v.mat[3] - (-2.0)).abs() < 1e-5), "contact shadows present");
    assert!(alpha.iter().any(|v| (v.mat[3] - (-3.0)).abs() < 1e-5), "particle billboards present");
}

#[test]
fn registered_glb_overrides_procedural_kart_and_falls_back_when_absent() {
    clear_glb_registry();
    let mut proc_verts = Vec::new();
    build_kart_mesh(&mut proc_verts, KartMeshSpec::default());
    assert!(!proc_verts.is_empty());

    // Build a tiny valid `.glb` with a single `chassis` triangle and register as `kart_classic`.
    let mut bin = Vec::new();
    for p in [[0.0f32, 0.5, 0.0], [1.0, 0.5, 0.0], [0.5, 1.5, 0.0]] {
        for f in p {
            bin.extend_from_slice(&f.to_le_bytes());
        }
    }
    let idx_off = bin.len();
    for i in [0u16, 1, 2] {
        bin.extend_from_slice(&i.to_le_bytes());
    }
    while bin.len() % 4 != 0 {
        bin.push(0);
    }
    let json = format!(
        r#"{{"asset":{{"version":"2.0"}},"nodes":[{{"name":"chassis","mesh":0}}],"meshes":[{{"primitives":[{{"attributes":{{"POSITION":0}},"indices":1}}]}}],"bufferViews":[{{"buffer":0,"byteOffset":0,"byteLength":36}},{{"buffer":0,"byteOffset":{idx_off},"byteLength":6}}],"accessors":[{{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}},{{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}}]}}"#
    );
    let mut jb = json.into_bytes();
    while jb.len() % 4 != 0 {
        jb.push(b' ');
    }
    let total = 12 + 8 + jb.len() + 8 + bin.len();
    let mut glb = Vec::with_capacity(total);
    glb.extend_from_slice(&GLB_MAGIC.to_le_bytes());
    glb.extend_from_slice(&2u32.to_le_bytes());
    glb.extend_from_slice(&(total as u32).to_le_bytes());
    glb.extend_from_slice(&(jb.len() as u32).to_le_bytes());
    glb.extend_from_slice(&CHUNK_JSON.to_le_bytes());
    glb.extend_from_slice(&jb);
    glb.extend_from_slice(&(bin.len() as u32).to_le_bytes());
    glb.extend_from_slice(&CHUNK_BIN.to_le_bytes());
    glb.extend_from_slice(&bin);

    assert_eq!(register_glb_bytes("models/kart_classic.glb", &glb), Ok(1));
    let mut glb_verts = Vec::new();
    build_kart_mesh(&mut glb_verts, KartMeshSpec::default());
    assert!(glb_verts.len() < proc_verts.len(), "glb chassis replaces procedural chassis+wheels");
    clear_glb_registry();

    // All featured tracks stay well below static vertex cap even with new zones.
    for id in [0, 2, 6, 9, 11, 13, 15] {
        let t = track::track_by_id(id);
        let mesh = build_track_mesh_for(&t);
        assert!(mesh.len() < 180_000, "track {id} verts={}", mesh.len());
    }
}

#[test]
fn hidden_placement_zone_triggers_only_on_final_lap_before_finish_on_circuits_and_p2p() {
    // All 16 race tracks carry a final-stretch ~390m HiddenPlacementZone; Battle Arenas have none.
    for id in 0..track::TRACK_COUNT {
        let t = track::track_by_id(id);
        assert!(
            !t.zones.hidden_placement_zones.is_empty(),
            "track {id} ({}) must have a default HiddenPlacementZone",
            t.name
        );
        let z = t.zones.hidden_placement_zones[0];
        assert!(z.final_lap_only);
        assert!((z.end_s - t.length).abs() < 1e-3);
        assert!(z.start_s >= 0.0 && z.end_s - z.start_s <= 390.1);
    }
    for arena_id in track::TRACK_COUNT..track::TOTAL_COURSE_COUNT {
        let a = track::track_by_id(arena_id);
        assert!(a.zones.hidden_placement_zones.is_empty(), "arena {arena_id} must not hide rank");
    }

    // 1. Closed circuit (Sunset Oval) with 3 humans at different stages:
    //    p1 = Lap 3 inside final 390m (hidden!), p2 = Lap 2 inside final 390m (visible!),
    //    p3 = Finished Lap 3 (revealed!).
    let humans = vec!["p1".to_string(), "p2".to_string(), "p3".to_string()];
    let mut race = Race::new_configured(&humans, 0, SpeedClass::Cc150);
    let len = race.track.length;
    race.seats[0].kart.lap = 2;
    race.seats[0].kart.track_s = len - 150.0;
    race.seats[1].kart.lap = 1;
    race.seats[1].kart.track_s = len - 150.0;
    race.seats[2].kart.lap = 3;
    race.seats[2].kart.track_s = 10.0;

    let telem = race.telemetry();
    let by_id = |id: &str| telem.iter().find(|t| t.player == id).unwrap().placement_hidden;
    assert!(by_id("p1"), "Lap 3 final 390m must hide placement");
    assert!(!by_id("p2"), "Lap 2 must NOT hide placement even near finish line");
    assert!(!by_id("p3"), "Finished racer must immediately reveal placement");

    // Lap 3 BEFORE final 390m is still visible.
    race.seats[0].kart.track_s = len - 500.0;
    assert!(!race.telemetry().iter().find(|t| t.player == "p1").unwrap().placement_hidden);

    // JSON standings output carries `placement_hidden`.
    race.seats[0].kart.track_s = len - 120.0;
    let json = crate::engine_io::format_standings_json(&mut race);
    assert!(json.contains("\"placement_hidden\":true"), "json={json}");
    assert!(json.contains("\"placement_hidden\":false"), "json={json}");

    // 2. Open Point-to-Point track (Neon Speedway, id=9):
    let mut p2p = Race::new_configured(&["p1".to_string()], 9, SpeedClass::Cc150);
    let plen = p2p.track.length;
    p2p.seats[0].kart.lap = 1;
    p2p.seats[0].kart.track_s = plen - 100.0;
    assert!(!p2p.telemetry()[0].placement_hidden, "P2P section 2 must stay visible");
    p2p.seats[0].kart.lap = 2;
    p2p.seats[0].kart.track_s = plen * 0.72;
    assert!(!p2p.telemetry()[0].placement_hidden, "P2P early section 3 must stay visible");
    p2p.seats[0].kart.track_s = plen - 120.0;
    assert!(p2p.telemetry()[0].placement_hidden, "P2P final 390m on Lap 3 must hide placement");
    p2p.seats[0].kart.lap = 3;
    assert!(!p2p.telemetry()[0].placement_hidden, "P2P finished racer reveals placement");

    // 3. Time Trials and Battle Mode never hide placement.
    let mut tt = Race::new_with_config(
        &["p1".to_string()],
        crate::build_parts::RaceConfig {
            track_id: 0,
            mode: crate::build_parts::GameMode::TimeTrials,
            ..Default::default()
        },
        crate::ghost::GhostTrack::default(),
    );
    tt.seats[0].kart.lap = 2;
    tt.seats[0].kart.track_s = tt.track.length - 80.0;
    assert!(!tt.telemetry()[0].placement_hidden, "Time Trials must never hide placement");

    let mut battle = Race::new_with_config(
        &["p1".to_string()],
        crate::build_parts::RaceConfig {
            track_id: 16,
            mode: crate::build_parts::GameMode::BalloonBattle,
            ..Default::default()
        },
        crate::ghost::GhostTrack::default(),
    );
    battle.seats[0].kart.lap = 2;
    assert!(!battle.telemetry()[0].placement_hidden, "Battle Arena must never hide placement");
}

#[test]
fn race_ticks_live_driver_anim_pose_for_drift_lookback_throw_and_finish() {
    let mut race = Race::new_configured(&["p1".to_string()], 0, SpeedClass::Cc150);
    race.set_input(
        0,
        DriveInput { throttle: 1.0, steering: 0.9, drift: true, ..Default::default() },
    );
    for _ in 0..35 {
        race.tick(1.0 / 60.0);
    }
    let drift_pose = race.kart_render_states()[0].driver_pose;
    assert!(drift_pose.torso_roll > 0.25, "drift must lean driver torso: {drift_pose:?}");
    assert!(drift_pose.steering_wheel_roll > 0.4);

    // Fire an item -> triggers item_throw_timer & throwing arm swing!
    race.seats[0].primary = crate::items::ItemSlot::new(crate::items::HeldItem::BumperDisc);
    race.fire_item_dir(0, false);
    assert!(race.seats[0].kart.xform.item_throw_timer > 0.35);
    for _ in 0..8 {
        race.tick(1.0 / 60.0);
    }
    let throw_pose = race.kart_render_states()[0].driver_pose;
    assert!(throw_pose.arm_r_pitch > 0.35, "item throw lifts throwing arm: {throw_pose:?}");

    // Look-back twists head backward over the shoulder.
    race.set_input(0, DriveInput { throttle: 1.0, look_back: true, ..Default::default() });
    for _ in 0..35 {
        race.tick(1.0 / 60.0);
    }
    let look_pose = race.kart_render_states()[0].driver_pose;
    assert!(look_pose.head_yaw.abs() > 1.2, "look_back twists head: {look_pose:?}");

    // Crossing the finish line in 1st triggers victory cheer!
    race.seats[0].kart.lap = 3;
    race.seats[0].kart.track_s = 100.0;
    for _ in 0..35 {
        race.tick(1.0 / 60.0);
    }
    let win_pose = race.kart_render_states()[0].driver_pose;
    assert!(win_pose.arm_l_pitch > 0.3 && win_pose.arm_r_pitch > 0.3, "win cheers: {win_pose:?}");
}
