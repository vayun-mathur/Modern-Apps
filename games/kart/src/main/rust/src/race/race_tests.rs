//! Extra deterministic tests for race state (sibling of `race::tests`).
use super::*;
use crate::items::{HeldItem, ItemSlot, Shell, ShellKind, BOX_RESPAWN};
use crate::physics::{DriveInput, KartBody, SpeedClass, BOOST_TIME};
use crate::track;

fn drive(item: bool) -> DriveInput {
    DriveInput { item, ..Default::default() }
}

#[test]
fn grid_lane_alternates_and_progress_key_orders() {
    assert_eq!(grid_lane(0, 8), -3.0);
    assert_eq!(grid_lane(1, 8), 3.0);
    assert_eq!(grid_lane(7, 8), 3.0);
    let mut k = KartBody::spawn(0.0, 0.0);
    k.lap = 2;
    k.track_s = track::TRACK_LENGTH / 2.0;
    k.passed_half = true;
    assert!((progress_key(track::TRACK_LENGTH, &k) - 2.5).abs() < 1e-5);
}

#[test]
fn new_race_with_no_humans_is_all_ai() {
    let race = Race::new(&[]);
    assert_eq!(race.seat_count(), AI_COUNT);
    assert_eq!(race.cam_seat, 0);
    assert_eq!(race.ticks, 0);
    assert!(!race.finished);
    for (i, s) in race.seats.iter().enumerate() {
        assert_eq!(s.id, format!("ai-{i}"));
        assert!(s.ai.is_some());
        assert!(s.primary.is_empty());
    }
    assert_eq!(race.seat_of("ai-2"), Some(2));
    assert_eq!(race.seat_of("nobody"), None);
}

#[test]
fn new_race_builds_full_eight_racer_grid_and_caps_at_max() {
    let many: Vec<String> = (0..20).map(|i| format!("p{i}")).collect();
    let race = Race::new(&many);
    assert_eq!(race.seat_count(), MAX_SEATS);
    assert!(race.seats.iter().all(|s| s.ai.is_none()), "full human grid has no AI");

    let six: Vec<String> = (0..6).map(|i| format!("p{i}")).collect();
    let race = Race::new(&six);
    assert_eq!(race.seat_count(), MAX_SEATS);
    assert_eq!(race.seats.iter().filter(|s| s.ai.is_some()).count(), 2);

    let race = Race::new(&["solo".to_string()]);
    assert_eq!(race.seat_count(), MAX_SEATS, "solo race fills full 8-racer grid (1 + 7 AI)");
    assert_eq!(race.seats[0].id, "solo");
    assert!(race.seats[0].ai.is_none());
}

#[test]
fn item_boxes_spawn_with_double_boxes() {
    let race = Race::new(&["a".to_string()]);
    assert_eq!(race.boxes.len(), race.track.box_rows.len() * 3 + race.track.splits.len());
    assert!(race.boxes.iter().any(|b| b.is_double), "tracks include Double Item Boxes");
    assert_eq!(race.box_positions().len(), race.boxes.len());
}

#[test]
fn configured_race_loads_track_and_speed_class() {
    let mut race = Race::new_configured(&["p1".to_string()], 15, SpeedClass::Cc150);
    assert_eq!(race.track.id, 15);
    assert_eq!(race.track.name, "Prism Rainbow");
    assert_eq!(race.speed_class, SpeedClass::Cc150);
    for _ in 0..60 * 10 {
        race.tick(1.0 / 60.0);
    }
    let telem = race.telemetry();
    assert_eq!(telem.len(), 8);
    assert!(telem.iter().all(|t| (0.0..=1.0).contains(&t.mx) && (0.0..=1.0).contains(&t.mz)));
    assert!(telem.iter().any(|t| t.speed_kmh > 50));
}

#[test]
fn set_input_only_drives_human_seats() {
    let mut race = Race::new(&["a".to_string()]);
    let sample =
        DriveInput { throttle: 0.7, steering: 0.2, brake: 0.1, drift: true, ..Default::default() };
    race.set_input(0, sample);
    assert_eq!(race.seats[0].input.throttle, 0.7);
    let ai_seat = race.seats.iter().position(|s| s.ai.is_some()).unwrap();
    race.set_input(ai_seat, sample);
    assert_eq!(race.seats[ai_seat].input.throttle, 0.0);
    race.set_input(999, sample);
}

#[test]
fn standings_clamp_lap_and_progress() {
    let mut race = Race::new(&["a".to_string()]);
    race.seats[0].kart.lap = 99;
    race.seats[0].kart.track_s = track::TRACK_LENGTH * 3.0;
    let st = race.standings();
    let mine = st.iter().find(|(id, _, _)| id == "a").unwrap();
    assert_eq!(mine.1, RACE_LAPS);
    assert!((mine.2 - 1.0).abs() < 1e-6);
}

#[test]
fn fire_core_item_variants() {
    let mut race = Race::new(&["a".to_string()]);
    race.fire_item(0);
    assert!(race.shells.is_empty() && race.bananas.is_empty());

    race.seats[0].primary = ItemSlot::new(HeldItem::TurboCell);
    race.fire_item(0);
    assert_eq!(race.seats[0].kart.boost_left, BOOST_TIME);
    assert!(race.seats[0].primary.is_empty());

    race.seats[0].primary = ItemSlot::new(HeldItem::BumperDisc);
    race.seats[0].kart.x = 10.0;
    race.seats[0].kart.z = 10.0;
    race.seats[0].kart.yaw = 0.0;
    race.fire_item(0);
    assert_eq!(race.shells.len(), 1);
    assert_eq!(race.shells[0].kind, ShellKind::BumperDisc);

    race.seats[0].primary = ItemSlot::new(HeldItem::SeekerDrone);
    race.fire_item(0);
    assert_eq!(race.shells.len(), 2);
    assert_eq!(race.shells[1].kind, ShellKind::SeekerDrone);

    race.seats[0].primary = ItemSlot::new(HeldItem::SlimePod);
    race.fire_item(0);
    assert_eq!(race.bananas.len(), 1);
    assert!(race.bananas[0].z > 12.0);

    race.seats[0].primary = ItemSlot::new(HeldItem::SolarPrism);
    race.fire_item(0);
    assert!(race.seats[0].kart.star_left > 5.0);
    assert!(race.seats[0].primary.is_empty());
    race.fire_item(999);
}

#[test]
fn item_button_is_rising_edge_only() {
    let mut race = Race::new(&["a".to_string()]);
    race.seats[0].primary = ItemSlot::new(HeldItem::TurboCell);
    race.set_input(0, drive(true));
    race.tick(1.0 / 60.0);
    assert!(race.seats[0].primary.is_empty());
    assert!(race.seats[0].kart.boost_left > 0.0);

    race.seats[0].primary = ItemSlot::new(HeldItem::TurboCell);
    race.seats[0].kart.boost_left = 0.0;
    race.tick(1.0 / 60.0);
    assert_eq!(race.seats[0].primary.item, HeldItem::TurboCell, "held button must not refire");

    race.set_input(0, drive(false));
    race.tick(1.0 / 60.0);
    race.set_input(0, drive(true));
    race.tick(1.0 / 60.0);
    assert!(race.seats[0].primary.is_empty());
    assert!(race.seats[0].kart.boost_left > 0.0);
}

#[test]
fn driving_over_double_box_deals_two_items() {
    let mut race = Race::new(&["a".to_string()]);
    let idx = race.boxes.iter().position(|b| b.is_double).expect("double box");
    let b = race.boxes[idx].clone();
    let p = race.track.point_at(b.track_s);
    race.seats[0].kart.x = p.x + p.nx * b.lane;
    race.seats[0].kart.z = p.z + p.nz * b.lane;
    race.seats[0].kart.track_s = b.track_s;
    race.seats[0].kart.speed = 0.0;
    race.tick(1.0 / 60.0);
    assert!(!race.seats[0].primary.is_empty(), "primary slot filled");
    assert!(!race.seats[0].secondary.is_empty(), "secondary slot filled by double box");
    assert!((race.boxes[idx].respawn_left - BOX_RESPAWN).abs() < 1e-4);
}

#[test]
fn transforms_and_positions_reflect_state() {
    let mut race = Race::new(&["a".to_string()]);
    race.seats[0].kart.x = 3.0;
    race.seats[0].kart.z = -4.0;
    race.seats[0].kart.yaw = 0.5;
    let t = race.kart_transforms();
    assert_eq!(t.len(), race.seat_count());
    assert_eq!(t[0], (3.0, -4.0, 0.5, false));
    assert!(t[1].3);
    race.shells.push(Shell {
        owner: 0,
        x: 7.0,
        y: 0.0,
        z: 8.0,
        yaw: 0.0,
        track_s: 0.0,
        homing: false,
        kind: ShellKind::BumperDisc,
        bounces_left: 2,
        life: 3.0,
        grace: 0.0,
    });
    assert_eq!(race.shell_positions(), vec![(7.0, 8.0)]);
    race.boxes[0].respawn_left = 2.0;
    assert_eq!(race.box_positions().len(), race.boxes.len() - 1);
}

#[test]
fn reaching_race_laps_sets_finished() {
    let mut race = Race::new(&["a".to_string()]);
    race.seats[0].kart.lap = RACE_LAPS;
    race.tick(1.0 / 60.0);
    assert!(race.finished);
    assert!(race.winner().is_some());
}

#[test]
fn four_player_split_screen_inputs_cameras_and_yuu_drivers_stay_independent() {
    use crate::build_parts::{KartBuild, RaceConfig, YUU_DRIVER_ID};
    use crate::mesh_yuu_driver::YuuDriverTraits;

    let humans: Vec<String> = (1..=4).map(|n| format!("p{n}")).collect();
    let yuus = [
        Some(YuuDriverTraits { hair_style: 2, hat_style: 1, ..Default::default() }),
        Some(YuuDriverTraits { hair_style: 6, glasses_style: 5, ..Default::default() }),
        None,
        Some(YuuDriverTraits { hair_style: 10, beard_style: 4, ..Default::default() }),
    ];
    let config = RaceConfig {
        player_build: KartBuild { driver_id: YUU_DRIVER_ID, ..Default::default() },
        ..Default::default()
    };
    let mut race = Race::new_with_config_and_yuus(&humans, config, Default::default(), &yuus);
    assert_eq!(race.human_count, 4);
    assert_eq!(race.seat_count(), MAX_SEATS);
    assert!(race.seats[0].yuu.is_some());
    assert!(race.seats[1].yuu.is_some());
    assert!(race.seats[2].yuu.is_none());
    assert!(race.seats[3].yuu.is_some());

    // Drive P1 full throttle straight, P2 throttle + steering + look-back, P3 coasting, P4 drift.
    race.set_input(0, DriveInput { throttle: 1.0, ..Default::default() });
    race.set_input(
        1,
        DriveInput { throttle: 1.0, steering: 0.7, look_back: true, ..Default::default() },
    );
    race.set_input(2, DriveInput::default());
    race.set_input(
        3,
        DriveInput { throttle: 0.9, steering: -0.8, drift: true, ..Default::default() },
    );
    for _ in 0..90 {
        race.tick(1.0 / 60.0);
    }

    assert!(race.seats[0].kart.speed > race.seats[2].kart.speed + 5.0);
    assert!(race.seats[1].kart.speed > race.seats[2].kart.speed + 5.0);
    assert!(race.seats[3].kart.speed > race.seats[2].kart.speed + 5.0);

    // Every human seat produces a distinct finite chase camera; P2's look_back faces backward.
    let c0 = race.camera_for(0);
    let c1 = race.camera_for(1);
    let c2 = race.camera_for(2);
    let c3 = race.camera_for(3);
    assert_ne!(c0.0, c1.0);
    assert_ne!(c0.0, c2.0);
    assert_ne!(c0.0, c3.0);

    // Dynamic frame assembly with 3 custom Yuu drivers stays well inside vertex cap.
    let dynamic = crate::engine_io::build_dynamic_frame(&race);
    assert!(!dynamic.is_empty());
    assert!(dynamic.len() < 32_768, "4P + Yuu dynamic verts: {}", dynamic.len());

    let telem = race.telemetry();
    assert_eq!(telem.iter().filter(|t| t.human).count(), 4);
    assert!(telem.iter().find(|t| t.player == "p2").expect("p2").look_back);
}
