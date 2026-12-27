//! Comprehensive MK8D feature-parity tests for `kart_engine`.

use crate::build_parts::{
    AiDifficulty, GameMode, ItemRule, KartBuild, RaceConfig, CHASSIS, DRIVERS, GLIDERS, TIRES,
};
use crate::ghost::GhostTrack;
use crate::items::{HeldItem, ItemSlot, Shell, ShellKind};
use crate::mesh::{build_kart_mesh, build_track_mesh_for, KartMeshSpec};
use crate::physics::{
    resolve_kart_collisions, tick_slipstream, DriveAssists, DriveInput, KartBody, RocketStart,
    SpeedClass, DRIFT_TIER3_TIME, TOP_SPEED, ULTRA_BOOST_MULT,
};
use crate::race::{Race, BATTLE_DURATION_SECS, MAX_SEATS};
use crate::track::{self, TOTAL_COURSE_COUNT, TRACK_COUNT};

#[test]
fn all_sixteen_tracks_and_two_arenas_have_valid_geometry_and_meshes() {
    assert_eq!(TRACK_COUNT, 16);
    assert_eq!(TOTAL_COURSE_COUNT, 18);
    for id in 0..TOTAL_COURSE_COUNT {
        let t = track::track_by_id(id);
        assert_eq!(t.id, id);
        let mesh = build_track_mesh_for(&t);
        assert!(!mesh.is_empty(), "course {id} ({}) mesh empty", t.name);
        assert_eq!(mesh.len() % 3, 0, "course {id} triangle aligned");
        assert!(mesh.len() < 180_000, "course {id} ({}) over cap: {}", t.name, mesh.len());
        assert!(!t.coin_spawns.is_empty(), "course {id} needs collectible coins");
        if id < TRACK_COUNT {
            assert!(!t.is_arena);
            assert!(t.length > 600.0 && t.length < 1600.0, "track {id} len={}", t.length);
            assert!(!t.ramps.is_empty(), "track {id} needs jump/glider ramps");
            assert!(!t.mag_zones.is_empty(), "track {id} needs mag-track section");
            let p0 = t.point_at(0.0);
            let pend = t.point_at(t.length);
            assert!((p0.x - pend.x).hypot(p0.z - pend.z) < 0.05);
        } else {
            assert!(t.is_arena);
            assert!(t.arena_radius >= 75.0);
        }
    }
}

#[test]
fn mirror_150cc_horizontally_flips_track_and_200cc_supports_brake_drifting() {
    let normal = track::track_by_id_mirrored(15, false);
    let mirror = track::track_by_id_mirrored(15, true);
    assert!(!normal.mirrored && mirror.mirrored);
    let pn = normal.point_at(120.0);
    let pm = mirror.point_at(120.0);
    assert!((pn.x + pm.x).abs() < 0.25, "x mirrored: {} vs {}", pn.x, pm.x);
    assert!((pn.z - pm.z).abs() < 0.25, "z preserved: {} vs {}", pn.z, pm.z);

    // 200cc is faster than 150cc on Sunset Oval straight, and brake-drifting keeps drift charge alive!
    let oval = track::track_by_id(0);
    let mut k150 = KartBody::spawn_on(&oval, 5.0, 0.0);
    let mut k200 = KartBody::spawn_on(&oval, 5.0, 0.0);
    let gas = DriveInput { throttle: 1.0, ..Default::default() };
    for _ in 0..160 {
        k150.tick_on(&oval, SpeedClass::Cc150, &gas, 1.0 / 60.0);
        k200.tick_on(&oval, SpeedClass::Cc200, &gas, 1.0 / 60.0);
    }
    assert!(k200.speed > k150.speed * 1.15, "200cc={} vs 150cc={}", k200.speed, k150.speed);

    let brake_drift =
        DriveInput { throttle: 1.0, steering: 0.8, brake: 0.6, drift: true, ..Default::default() };
    let yaw0 = k200.yaw;
    for _ in 0..60 {
        k200.tick_on(&oval, SpeedClass::Cc200, &brake_drift, 1.0 / 60.0);
    }
    assert!(k200.drift_tier >= 1, "brake-drifting still builds drift charge");
    assert!((k200.yaw - yaw0).abs() > 1.2, "brake-drifting carves sharp corners");
}

#[test]
fn three_tier_drift_reaches_purple_ultra_mini_turbo() {
    let track = track::track_by_id(0);
    let mut k = KartBody::spawn_on(&track, 200.0, 0.0);
    k.speed = TOP_SPEED;
    let drift = DriveInput { throttle: 1.0, steering: -0.6, drift: true, ..Default::default() };
    for _ in 0..((DRIFT_TIER3_TIME * 60.0) as usize + 6) {
        k.tick_on(&track, SpeedClass::Cc100, &drift, 1.0 / 60.0);
    }
    assert_eq!(k.drift_tier, 3, "tier 3 purple ultra mini-turbo reached");
    k.tick_on(
        &track,
        SpeedClass::Cc100,
        &DriveInput { throttle: 1.0, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(k.boost_left > 2.0);
    assert!((k.boost_mult - ULTRA_BOOST_MULT).abs() < 1e-4);
}

#[test]
fn rocket_start_coins_glider_trick_mag_spin_boost_and_slipstream() {
    // Rocket Start: Perfect boosts immediately; Stall pauses launch.
    let mut perf = KartBody::spawn(0.0, 0.0);
    perf.apply_rocket_start(RocketStart::Perfect);
    assert!(perf.boost_left > 1.0);
    let mut stall = KartBody::spawn(0.0, 0.0);
    stall.apply_rocket_start(RocketStart::Stall);
    assert!(stall.stall_left > 0.5);

    // Coins: 10 coins increase top speed over 0 coins; hit drops up to 3 coins.
    let track = track::track_by_id(0);
    let mut k0 = KartBody::spawn_on(&track, 10.0, 0.0);
    let mut k10 = KartBody::spawn_on(&track, 10.0, 0.0);
    k10.add_coins(15, 10);
    assert_eq!(k10.coins, 10);
    for _ in 0..240 {
        let gas = DriveInput { throttle: 1.0, ..Default::default() };
        k0.tick_on(&track, SpeedClass::Cc100, &gas, 1.0 / 60.0);
        k10.tick_on(&track, SpeedClass::Cc100, &gas, 1.0 / 60.0);
    }
    assert!(k10.speed > k0.speed * 1.07);
    k10.spin();
    assert_eq!(k10.coins, 7, "hazard hit drops 3 coins");

    // Glider pad launches kart airborne, deploys glider, trick spins & boosts on landing.
    let glider_ramp = track.ramps.iter().find(|r| r.is_glider).expect("glider ramp");
    let mut gk = KartBody::spawn_on(&track, glider_ramp.track_s, glider_ramp.lane);
    gk.speed = TOP_SPEED;
    gk.tick_on(
        &track,
        SpeedClass::Cc100,
        &DriveInput { throttle: 1.0, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(gk.gliding && gk.air_height > 0.1, "glider pad deploys wings");
    gk.tick_on(
        &track,
        SpeedClass::Cc100,
        &DriveInput { throttle: 1.0, trick: true, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(gk.trick_done, "mid-air trick registered");
    for _ in 0..300 {
        gk.tick_on(
            &track,
            SpeedClass::Cc100,
            &DriveInput { throttle: 1.0, ..Default::default() },
            1.0 / 60.0,
        );
        if !gk.gliding && gk.air_height <= 0.0 {
            break;
        }
    }
    assert!(gk.boost_left > 0.5, "trick grants landing boost");

    // Mag-Track anti-gravity bump triggers Spin Boost for both karts!
    let mut a = KartBody::spawn_on(&track, track.mag_zones[0].start_s + 10.0, 0.0);
    let mut b = KartBody::spawn_on(&track, track.mag_zones[0].start_s + 10.0, 0.5);
    a.in_mag_zone = true;
    b.in_mag_zone = true;
    let mut pair = vec![a, b];
    let boosted = resolve_kart_collisions(&mut pair);
    assert_eq!(boosted.len(), 2);
    assert!(pair[0].boost_left > 0.5 && pair[1].boost_left > 0.5);

    // Slipstream drafting behind rival fires surge boost after ~1.5s.
    let mut lead = KartBody::spawn_on(&track, 30.0, 0.0);
    let mut draft = KartBody::spawn_on(&track, 20.0, 0.0);
    lead.speed = 32.0;
    draft.speed = 32.0;
    let mut karts = vec![lead, draft];
    let mut surged = false;
    for _ in 0..110 {
        if tick_slipstream(&mut karts, 1.0 / 60.0).contains(&1) {
            surged = true;
            break;
        }
    }
    assert!(surged && karts[1].boost_left > 0.5, "slipstream surge triggered");
}

#[test]
fn driving_assists_and_rear_view_camera_work() {
    let track = track::track_by_id(0);
    let mut k = KartBody::spawn_on(&track, 10.0, 0.0);
    let assists = DriveAssists { auto_accel: true, smart_steer: true };
    for _ in 0..60 {
        k.tick_with_assists(&track, SpeedClass::Cc100, &DriveInput::default(), assists, 1.0 / 60.0);
    }
    assert!(k.speed > 10.0, "auto-accel accelerates with zero pedal input");

    let mut race = Race::new(&["you".to_string()]);
    let (fwd_pos, fwd_look) = race.camera();
    race.set_input(0, DriveInput { look_back: true, ..Default::default() });
    let (back_pos, back_look) = race.camera();
    assert_ne!(fwd_pos, back_pos);
    assert_ne!(fwd_look, back_look);
}

#[test]
fn sonic_horn_destroys_incoming_blue_shell_and_all_new_items_function() {
    let mut race = Race::new(&["p1".to_string()]);
    // Place an incoming Blue Leader Shell right next to p1 and fire Sonic Horn!
    let (kx, ky, kz, kyaw) =
        (race.seats[0].kart.x, race.seats[0].kart.y, race.seats[0].kart.z, race.seats[0].kart.yaw);
    race.shells.push(Shell {
        owner: 2,
        x: kx + 4.0,
        y: ky,
        z: kz,
        yaw: kyaw,
        track_s: race.seats[0].kart.track_s,
        homing: true,
        kind: ShellKind::BlueLeader,
        bounces_left: 0,
        life: 10.0,
        grace: 0.0,
    });
    race.seats[0].primary = ItemSlot::new(HeldItem::SonicHorn);
    race.fire_item(0);
    assert!(race.shells.is_empty(), "Sonic Horn MUST destroy incoming Blue Leader Shell!");

    // Triple Turbo consumes 3 charges before shifting secondary slot into primary!
    race.seats[0].primary = ItemSlot::new(HeldItem::TripleMushroom);
    race.seats[0].secondary = ItemSlot::new(HeldItem::CoinPack);
    for _ in 0..3 {
        race.fire_item(0);
    }
    assert_eq!(race.seats[0].primary.item, HeldItem::CoinPack, "secondary shifts to primary");
    race.fire_item(0);
    assert_eq!(race.seats[0].kart.coins, 2, "CoinPack grants +2 coins");

    // Golden Turbo, Blast Bomb, Storm Zap, Turbo Missile, Phantom Cloak!
    race.seats[0].primary = ItemSlot::new(HeldItem::GoldenMushroom);
    race.fire_item(0);
    assert!(race.seats[0].kart.golden_boost_left > 5.0);
    race.seats[0].kart.golden_boost_left = 0.0;

    race.seats[0].primary = ItemSlot::new(HeldItem::Bomb);
    race.fire_item(0);
    assert_eq!(race.bombs.len(), 1);

    race.seats[0].primary = ItemSlot::new(HeldItem::Lightning);
    race.fire_item(0);
    assert!(race.seats[1].kart.shrunk_left > 4.0, "Storm Zap shrinks rivals");
    assert_eq!(race.seats[0].kart.shrunk_left, 0.0, "Storm Zap spares caster");

    race.seats[0].primary = ItemSlot::new(HeldItem::Bullet);
    race.fire_item(0);
    assert!(race.seats[0].kart.bullet_left > 4.0, "Turbo Missile activates autopilot");

    race.seats[1].primary = ItemSlot::new(HeldItem::RedShell);
    race.seats[0].primary = ItemSlot::new(HeldItem::Phantom);
    race.fire_item(0);
    assert!(race.seats[0].kart.phantom_left > 4.0);
    assert_eq!(race.seats[0].primary.item, HeldItem::RedShell, "Phantom Cloak steals rival item");

    // Trailing shield blocks incoming shell!
    race.seats[0].primary = ItemSlot::new(HeldItem::GreenShell);
    race.seats[0].trailing = true;
    let (fx, fz) = (race.seats[0].kart.yaw.sin(), -race.seats[0].kart.yaw.cos());
    race.shells.push(Shell {
        owner: 3,
        x: race.seats[0].kart.x - fx * 2.4,
        y: race.seats[0].kart.y,
        z: race.seats[0].kart.z - fz * 2.4,
        yaw: 0.0,
        track_s: 0.0,
        homing: false,
        kind: ShellKind::Red,
        bounces_left: 0,
        life: 5.0,
        grace: 0.0,
    });
    race.intercept_trailing_shields();
    assert!(race.shells.is_empty(), "trailed shell intercepts incoming attack");
    assert!(race.seats[0].primary.is_empty());
}

#[test]
fn time_trials_ghost_and_battle_modes_and_kart_builder_work() {
    // Time Trials: solo, 3 Turbo Mushrooms, records ghost, plays back ghost kart!
    let mut prior = GhostTrack::default();
    prior.record_tick(0, 10.0, 0.0, 10.0, 0.0);
    prior.record_tick(6, 12.0, 0.0, 8.0, 0.1);
    let mut tt = Race::new_with_config(
        &["solo".to_string()],
        RaceConfig { track_id: 1, mode: GameMode::TimeTrials, ..Default::default() },
        prior,
    );
    assert_eq!(tt.seat_count(), 1);
    assert_eq!(tt.seats[0].primary.item, HeldItem::TripleMushroom);
    assert_eq!(tt.seats[0].primary.charges, 3);
    for _ in 0..18 {
        tt.set_input(0, DriveInput { throttle: 1.0, ..Default::default() });
        tt.tick(1.0 / 60.0);
    }
    assert!(tt.recorded_ghost.frames.len() >= 2);
    assert!(tt.kart_render_states().iter().any(|k| k.is_ghost), "Ghost kart rendered");

    // Balloon Battle on Neon Courtyard (id 16): 8 racers, 3 balloons each, hits pop & score!
    let mut bb = Race::new_with_config(
        &["p1".to_string()],
        RaceConfig {
            track_id: 16,
            mode: GameMode::BalloonBattle,
            ai_difficulty: AiDifficulty::Hard,
            ..Default::default()
        },
        GhostTrack::default(),
    );
    assert_eq!(bb.seat_count(), MAX_SEATS);
    assert!(bb.track.is_arena);
    assert_eq!(bb.seats[0].balloons, 3);
    bb.record_combat_hit(1, 0);
    assert_eq!(bb.seats[0].battle_score, 1);
    assert_eq!(bb.seats[1].balloons, 2);

    // Coin Runners on Sky Stadium (id 17): timed round expires cleanly!
    let mut cr = Race::new_with_config(
        &["p1".to_string()],
        RaceConfig {
            track_id: 17,
            mode: GameMode::CoinRunners,
            item_rule: ItemRule::Frantic,
            ..Default::default()
        },
        GhostTrack::default(),
    );
    assert!(cr.track.is_arena && !cr.coins.is_empty());
    cr.battle_time_left = 0.01;
    cr.tick(0.05);
    assert!(cr.finished && cr.winner().is_some());
    assert_eq!(cr.battle_time_left, 0.0);
    let _ = BATTLE_DURATION_SECS;

    // Kart Builder: all 8 drivers, 4 chassis, 4 tires, 3 gliders build valid 3D meshes!
    assert_eq!(DRIVERS.len(), 8);
    assert_eq!(CHASSIS.len(), 4);
    assert_eq!(TIRES.len(), 4);
    assert_eq!(GLIDERS.len(), 3);
    for c in 0..4u8 {
        for t in 0..4u8 {
            for g in 0..3u8 {
                let mut verts = Vec::new();
                build_kart_mesh(
                    &mut verts,
                    KartMeshSpec {
                        build: KartBuild {
                            driver_id: (c + t) % 8,
                            chassis_id: c,
                            tire_id: t,
                            glider_id: g,
                        },
                        gliding: true,
                        drift_tier: 3,
                        show_balloons: true,
                        balloons: 3,
                        ..Default::default()
                    },
                );
                assert!(verts.len() > 200 && verts.len() % 3 == 0);
            }
        }
    }
}
