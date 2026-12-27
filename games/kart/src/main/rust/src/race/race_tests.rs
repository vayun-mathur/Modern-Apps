//! Extra deterministic tests for race state (sibling of `race::tests`).
use super::*;
use crate::items::{HeldItem, Shell, BOX_RESPAWN};
use crate::physics::{DriveInput, KartBody, SpeedClass, BOOST_TIME};
use crate::track;

fn drive(item: bool) -> DriveInput {
    DriveInput { throttle: 0.0, steering: 0.0, brake: 0.0, drift: false, item }
}

#[test]
fn grid_lane_alternates_and_progress_key_orders() {
    assert_eq!(grid_lane(0, 4), -3.0);
    assert_eq!(grid_lane(1, 4), 3.0);
    assert_eq!(grid_lane(2, 4), -3.0);
    assert_eq!(grid_lane(7, 8), 3.0);
    let mut k = KartBody::spawn(0.0, 0.0);
    k.lap = 2;
    k.track_s = track::TRACK_LENGTH / 2.0;
    k.passed_half = true;
    assert!((progress_key(track::TRACK_LENGTH, &k) - 2.5).abs() < 1e-5);
    k.lap = 0;
    k.track_s = 0.0;
    assert_eq!(progress_key(track::TRACK_LENGTH, &k), 0.0);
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
        assert_eq!(s.held, HeldItem::None);
    }
    assert_eq!(race.seat_of("ai-2"), Some(2));
    assert_eq!(race.seat_of("nobody"), None);
}

#[test]
fn new_race_caps_seats_at_max() {
    let many: Vec<String> = (0..20).map(|i| format!("p{i}")).collect();
    let race = Race::new(&many);
    assert_eq!(race.seat_count(), MAX_SEATS);
    assert!(race.seats.iter().all(|s| s.ai.is_none()), "full human grid has no AI");
    let six: Vec<String> = (0..6).map(|i| format!("p{i}")).collect();
    let race = Race::new(&six);
    assert_eq!(race.seat_count(), MAX_SEATS);
    assert_eq!(race.seats.iter().filter(|s| s.ai.is_some()).count(), 2);
    let race = Race::new(&["solo".to_string()]);
    assert_eq!(race.seat_count(), 1 + AI_COUNT);
    assert_eq!(race.seats[0].id, "solo");
    assert!(race.seats[0].ai.is_none());
}

#[test]
fn item_boxes_spawn_in_rows_across_track() {
    let race = Race::new(&["a".to_string()]);
    assert_eq!(race.boxes.len(), race.track.box_rows.len() * 3);
    assert_eq!(race.box_positions().len(), race.boxes.len());
}

#[test]
fn configured_race_loads_track_and_speed_class() {
    let mut race = Race::new_configured(&["p1".to_string()], 8, SpeedClass::Cc150);
    assert_eq!(race.track.id, 8);
    assert_eq!(race.track.name, "Magma Ridge");
    assert_eq!(race.speed_class, SpeedClass::Cc150);
    for _ in 0..60 * 10 {
        race.tick(1.0 / 60.0);
    }
    let telem = race.telemetry();
    assert_eq!(telem.len(), 4);
    assert!(telem.iter().all(|t| (0.0..=1.0).contains(&t.mx) && (0.0..=1.0).contains(&t.mz)));
    assert!(telem.iter().any(|t| t.speed_kmh > 50), "AI karts should be racing at speed");
}

#[test]
fn set_input_only_drives_human_seats() {
    let mut race = Race::new(&["a".to_string()]);
    let sample = DriveInput { throttle: 0.7, steering: 0.2, brake: 0.1, drift: true, item: false };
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
    for w in st.windows(2) {
        assert!((w[0].1, w[0].2) >= (w[1].1, w[1].2));
    }
}

#[test]
fn standings_rank_by_total_progress_beyond_race_laps() {
    let mut race = Race::new(&["a".to_string(), "b".to_string()]);
    race.seats[0].kart.lap = RACE_LAPS + 1;
    race.seats[0].kart.track_s = 10.0;
    race.seats[1].kart.lap = RACE_LAPS;
    race.seats[1].kart.track_s = track::TRACK_LENGTH * 0.5;
    race.seats[1].kart.passed_half = true;
    let st = race.standings();
    assert_eq!(st[0].0, "a");
    assert_eq!(st[1].0, "b");
    race.finished = true;
    assert_eq!(race.winner().as_deref(), Some("a"));
}

#[test]
fn empty_race_standings_camera_and_tick() {
    let mut race = Race {
        track: track::track_by_id(0),
        speed_class: SpeedClass::Cc100,
        seats: Vec::new(),
        boxes: Vec::new(),
        shells: Vec::new(),
        bananas: Vec::new(),
        ticks: 0,
        finished: false,
        cam_seat: 0,
    };
    assert!(race.standings().is_empty());
    assert_eq!(race.winner(), None);
    let (pos, look) = race.camera();
    assert_eq!(pos, [0.0, 8.0, 20.0]);
    assert_eq!(look, [0.0, 0.0, 0.0]);
    race.tick(1.0 / 60.0);
    assert_eq!(race.ticks, 1);
}

#[test]
fn fire_all_five_item_variants() {
    let mut race = Race::new(&["a".to_string()]);
    race.fire_item(0);
    assert!(race.shells.is_empty() && race.bananas.is_empty());

    // Mushroom -> boost
    race.seats[0].held = HeldItem::Mushroom;
    race.fire_item(0);
    assert_eq!(race.seats[0].kart.boost_left, BOOST_TIME);
    assert_eq!(race.seats[0].held, HeldItem::None);

    // GreenShell -> non-homing projectile with bounces
    race.seats[0].held = HeldItem::GreenShell;
    race.seats[0].kart.x = 10.0;
    race.seats[0].kart.z = 10.0;
    race.seats[0].kart.yaw = 0.0;
    race.fire_item(0);
    assert_eq!(race.shells.len(), 1);
    assert!(!race.shells[0].homing && race.shells[0].bounces_left == 2);

    // RedShell -> homing projectile
    race.seats[0].held = HeldItem::RedShell;
    race.fire_item(0);
    assert_eq!(race.shells.len(), 2);
    assert!(race.shells[1].homing);

    // Banana -> dropped behind kart
    race.seats[0].held = HeldItem::Banana;
    race.fire_item(0);
    assert_eq!(race.bananas.len(), 1);
    assert!(race.bananas[0].z > 12.0, "yaw 0 drops behind at +Z");

    // Star -> invincibility active
    race.seats[0].held = HeldItem::Star;
    race.fire_item(0);
    assert!(race.seats[0].kart.star_left > 5.0);
    assert_eq!(race.seats[0].held, HeldItem::None);

    // Out-of-range seat is a no-op.
    race.fire_item(999);
}

#[test]
fn item_button_is_rising_edge_only() {
    let mut race = Race::new(&["a".to_string()]);
    race.seats[0].held = HeldItem::Mushroom;
    race.set_input(0, drive(true));
    race.tick(1.0 / 60.0);
    assert_eq!(race.seats[0].held, HeldItem::None);
    assert!(race.seats[0].kart.boost_left > 0.0);

    race.seats[0].held = HeldItem::Mushroom;
    race.seats[0].kart.boost_left = 0.0;
    race.tick(1.0 / 60.0);
    assert_eq!(race.seats[0].held, HeldItem::Mushroom, "held button must not refire");

    race.set_input(0, drive(false));
    race.tick(1.0 / 60.0);
    race.set_input(0, drive(true));
    race.tick(1.0 / 60.0);
    assert_eq!(race.seats[0].held, HeldItem::None);
    assert!(race.seats[0].kart.boost_left > 0.0);
}

#[test]
fn driving_over_a_live_box_deals_an_item() {
    let mut race = Race::new(&["a".to_string()]);
    let b = race.boxes[0].clone();
    let p = race.track.point_at(b.track_s);
    race.seats[0].kart.x = p.x + p.nx * b.lane;
    race.seats[0].kart.z = p.z + p.nz * b.lane;
    race.seats[0].kart.track_s = b.track_s;
    race.seats[0].kart.speed = 0.0;
    race.tick(1.0 / 60.0);
    assert_ne!(race.seats[0].held, HeldItem::None, "box must deal");
    assert!((race.boxes[0].respawn_left - BOX_RESPAWN).abs() < 1e-4);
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
fn grid_then_race_then_winner_and_camera() {
    let ids = vec!["p1".to_string()];
    let mut race = Race::new(&ids);
    let (pos, look) = race.camera();
    assert!(pos[1] > 0.0);
    assert!((pos[0] - look[0]).hypot(pos[2] - look[2]) > CAM_DIST * 0.5);
    assert_eq!(race.winner(), None);
    let throttle = DriveInput { throttle: 1.0, ..Default::default() };
    for _ in 0..60 * 120 {
        race.set_input(0, throttle);
        race.tick(1.0 / 60.0);
        if race.finished {
            break;
        }
    }
    assert!(race.finished);
    assert!(race.winner().is_some());
}

#[test]
fn standings_wrong_way_wrap_ranks_behind_start() {
    let mut race = Race::new(&["p1".to_string()]);
    race.seats[0].kart.lap = 0;
    race.seats[0].kart.track_s = track::TRACK_LENGTH - 20.0;
    race.seats[0].kart.passed_half = false;
    race.seats[1].kart.lap = 0;
    race.seats[1].kart.track_s = track::TRACK_LENGTH * 0.5;
    race.seats[1].kart.passed_half = true;
    let order = race.standings();
    assert_eq!(order[0].0, race.seats[1].id);
    assert!(order[1].2 < 0.05);
}
