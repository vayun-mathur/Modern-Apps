//! Deterministic unit tests for MK8D drift feel (`hop_z`, `drift_slip_angle`, steer-in vs
//! counter-steer authority contrast, `boost_pitch`), MK8D elastic chase camera (drift yaw lag +
//! boost pullback & FOV punch), sleek spark/plasma particles, Double Item Box mechanics, and
//! 100% original Kado-universe item roster & distance distribution.

use crate::build_parts::ItemRule;
use crate::items::{
    deal_double_item_pair, deal_item_for_distance, HeldItem, LIGHTNING_MIN_ELAPSED_SECS,
};
use crate::particles::ParticlePool;
use crate::physics::{DriveInput, KartBody, SpeedClass, TOP_SPEED};
use crate::race::{Race, CAM_DIST};
use crate::track;

fn inp(throttle: f32, steering: f32, drift: bool) -> DriveInput {
    DriveInput { throttle, steering, drift, ..Default::default() }
}

#[test]
fn drift_entry_hop_z_peaks_near_30cm_and_lands_cleanly() {
    let mut k = KartBody::spawn(20.0, 0.0);
    k.speed = TOP_SPEED * 0.85;
    let mut peak_hop = 0.0f32;
    for _ in 0..14 {
        k.tick(&inp(1.0, 0.85, true), 1.0 / 60.0);
        peak_hop = peak_hop.max(k.hop_z);
    }
    assert!(
        (0.24..=0.34).contains(&peak_hop),
        "expected ~0.29m pre-drift hop peak, got {peak_hop}"
    );
    assert_eq!(k.hop_z, 0.0, "hop must settle back to 0.0 after ~0.12s");
}

#[test]
fn drift_slip_angle_points_chassis_inward_and_snaps_back_on_release() {
    let mut k = KartBody::spawn(40.0, 0.0);
    k.speed = TOP_SPEED * 0.9;
    for _ in 0..45 {
        k.tick(&inp(1.0, 0.9, true), 1.0 / 60.0);
    }
    assert!(
        k.drift_slip_angle > 0.30 && k.drift_slip_angle < 0.50,
        "expected right inward slip angle ~18-24 deg, got {} rad",
        k.drift_slip_angle
    );
    for _ in 0..35 {
        k.tick(&inp(1.0, 0.0, false), 1.0 / 60.0);
    }
    assert!(
        k.drift_slip_angle.abs() < 0.02,
        "slip angle must snap back near 0 on release, got {}",
        k.drift_slip_angle
    );
}

#[test]
fn mk8d_drift_steer_in_carves_tight_while_counter_steer_straightens_without_cancelling() {
    let mut k_in = KartBody::spawn(40.0, 0.0);
    let mut k_out = KartBody::spawn(40.0, 0.0);
    k_in.speed = TOP_SPEED * 0.9;
    k_out.speed = TOP_SPEED * 0.9;
    // Commit both karts into a right drift.
    for _ in 0..15 {
        k_in.tick(&inp(1.0, 0.9, true), 1.0 / 60.0);
        k_out.tick(&inp(1.0, 0.9, true), 1.0 / 60.0);
    }
    let yaw_in_0 = k_in.yaw;
    let yaw_out_0 = k_out.yaw;
    // Now steer INTO the right turn vs COUNTER-STEER left while holding Drift!
    for _ in 0..30 {
        k_in.tick(&inp(1.0, 1.0, true), 1.0 / 60.0);
        k_out.tick(&inp(1.0, -1.0, true), 1.0 / 60.0);
    }
    let dyaw_in = k_in.yaw - yaw_in_0;
    let dyaw_out = k_out.yaw - yaw_out_0;
    assert!(
        dyaw_in > dyaw_out * 4.0,
        "steer-in ({dyaw_in:.3}) must carve far tighter than counter-steer ({dyaw_out:.3})"
    );
    assert!(dyaw_out > 0.0, "counter-steer still tracks gentle arc in locked drift direction");
    assert!(k_out.drift_charge > 0.45, "counter-steering MUST keep drift charge alive!");
    assert_eq!(k_out.xform.drift_lock_dir, 1, "drift direction stays locked during counter-steer");
}

#[test]
fn elastic_chase_camera_lags_outside_during_drift_and_stretches_on_boost() {
    let mut race = Race::new_configured(&["you".into()], 0, SpeedClass::Cc150);
    race.seats[0].kart.speed = TOP_SPEED;
    // 1. Right drift -> camera lags smoothly toward the OUTSIDE (negative yaw lag ~8-14 deg)!
    race.set_input(0, inp(1.0, 0.95, true));
    for _ in 0..40 {
        race.tick(1.0 / 60.0);
    }
    let lag_deg = race.cam_juice[0].drift_yaw_lag.to_degrees();
    assert!(
        (-14.5..=-7.5).contains(&lag_deg),
        "expected outside drift camera yaw lag ~-8..-14 deg, got {lag_deg:.2} deg"
    );

    // 2. Boost onset -> chase camera elastically pulls back ~+1.4m & widens FOV!
    race.set_input(0, inp(1.0, 0.0, false));
    race.seats[0].kart.boost_now();
    for _ in 0..25 {
        race.tick(1.0 / 60.0);
    }
    let frame = race.camera_frame_for(0);
    let k = &race.seats[0].kart;
    let horiz_dist = (frame.pos[0] - k.x).hypot(frame.pos[2] - k.z);
    assert!(
        horiz_dist > CAM_DIST + 0.95,
        "boost must elastically pull camera back beyond CAM_DIST={CAM_DIST}, got {horiz_dist:.2}"
    );
    assert!(frame.fov_deg > 67.0, "boost must widen FOV, got {:.2}", frame.fov_deg);
}

#[test]
fn boost_pitch_lifts_nose_on_mini_turbo_and_turbo_cell_then_settles() {
    let mut k = KartBody::spawn(40.0, 0.0);
    k.speed = TOP_SPEED * 0.9;
    assert_eq!(k.boost_pitch, 0.0);
    k.boost_now();
    let mut peak_pitch = 0.0f32;
    for _ in 0..30 {
        k.tick(&inp(1.0, 0.0, false), 1.0 / 60.0);
        peak_pitch = peak_pitch.max(k.boost_pitch);
    }
    assert!(
        (0.06..=0.12).contains(&peak_pitch),
        "expected ~+4.5 deg (0.078 rad) nose-up wheelie pitch, got {peak_pitch} rad"
    );
    for _ in 0..160 {
        k.tick(&inp(1.0, 0.0, false), 1.0 / 60.0);
    }
    assert!(k.boost_pitch.abs() < 0.015, "boost_pitch must damp back to 0, got {}", k.boost_pitch);
}

#[test]
fn sleek_particles_emit_elongated_spark_needles_and_layered_boost_jets() {
    let mut pool = ParticlePool::new();
    pool.spawn_drift_sparks([0.0, 0.0, 0.0], 0.0, 3);
    let spark_count = pool.len();
    assert!(spark_count >= 8, "tier 3 should emit multi-needle spark fan, got {spark_count}");
    pool.spawn_boost_flame([0.0, 0.0, 0.0], 0.0, false);
    assert_eq!(pool.len(), spark_count + 4, "twin pipes emit inner+outer plasma plumes each");

    let mut verts = Vec::new();
    pool.emit_billboards(&mut verts, [0.0, 3.0, 8.0], [0.0, 1.0, 0.0]);
    assert_eq!(verts.len(), pool.len() * 6);
}

#[test]
fn all_18_original_kado_items_have_zero_mario_ip_tokens() {
    let all = [
        HeldItem::None,
        HeldItem::TurboCell,
        HeldItem::TripleTurbo,
        HeldItem::OverdriveCore,
        HeldItem::BumperDisc,
        HeldItem::TripleDiscs,
        HeldItem::SeekerDrone,
        HeldItem::TripleSeekers,
        HeldItem::SkyStriker,
        HeldItem::SlimePod,
        HeldItem::TripleSlime,
        HeldItem::SparkMine,
        HeldItem::ShockRing,
        HeldItem::EmpPulse,
        HeldItem::RocketPod,
        HeldItem::SolarPrism,
        HeldItem::KadoToken,
        HeldItem::SootCloud,
    ];
    let banned = ["mushroom", "shell", "banana", "bob_omb", "blooper", "bullet", "star", "coin"];
    for item in all {
        let tok = item.as_str();
        for bad in banned {
            assert!(!tok.contains(bad), "item token {tok} must not contain Mario IP '{bad}'");
        }
    }
}

#[test]
fn first_place_never_rolls_comeback_power_items() {
    for roll in 0..500u64 {
        let item = deal_item_for_distance(1, 0.0, 60.0, roll, ItemRule::Normal, false);
        assert!(
            !matches!(
                item,
                HeldItem::SolarPrism
                    | HeldItem::EmpPulse
                    | HeldItem::SkyStriker
                    | HeldItem::TripleTurbo
                    | HeldItem::RocketPod
                    | HeldItem::OverdriveCore
            ),
            "1st place must stay defensive only; rolled {item:?} on roll {roll}"
        );
    }
}

#[test]
fn far_behind_never_rolls_token_or_slime_and_respects_emp_time_gate() {
    let mut power_hits = 0usize;
    let mut early_emp = 0usize;
    let mut late_emp = 0usize;
    for roll in 0..400u64 {
        let early = deal_item_for_distance(
            7,
            340.0,
            LIGHTNING_MIN_ELAPSED_SECS - 5.0,
            roll,
            ItemRule::Normal,
            false,
        );
        assert_ne!(early, HeldItem::KadoToken);
        assert_ne!(early, HeldItem::SlimePod);
        if early == HeldItem::EmpPulse {
            early_emp += 1;
        }
        let late = deal_item_for_distance(
            7,
            340.0,
            LIGHTNING_MIN_ELAPSED_SECS + 15.0,
            roll,
            ItemRule::Normal,
            false,
        );
        assert_ne!(late, HeldItem::KadoToken);
        assert_ne!(late, HeldItem::SlimePod);
        if late == HeldItem::EmpPulse {
            late_emp += 1;
        }
        if matches!(
            late,
            HeldItem::TripleTurbo
                | HeldItem::SolarPrism
                | HeldItem::EmpPulse
                | HeldItem::SkyStriker
                | HeldItem::SparkMine
                | HeldItem::OverdriveCore
                | HeldItem::RocketPod
        ) {
            power_hits += 1;
        }
    }
    assert_eq!(early_emp, 0, "EMP Pulse must not roll before 25s elapsed");
    assert!(late_emp > 20, "EMP Pulse must roll after 25s when far behind");
    assert_eq!(power_hits, 400, "far behind pool must be 100% comeback power items");
}

#[test]
fn distance_behind_first_shifts_weights_at_identical_rank() {
    let mut close_power = 0usize;
    let mut far_power = 0usize;
    let mut close_tokens_or_slime = 0usize;
    let mut far_tokens_or_slime = 0usize;
    for roll in 0..400u64 {
        let close = deal_item_for_distance(4, 30.0, 50.0, roll, ItemRule::Normal, false);
        let far = deal_item_for_distance(4, 320.0, 50.0, roll, ItemRule::Normal, false);
        if matches!(
            close,
            HeldItem::SolarPrism
                | HeldItem::EmpPulse
                | HeldItem::SkyStriker
                | HeldItem::TripleTurbo
        ) {
            close_power += 1;
        }
        if matches!(
            far,
            HeldItem::SolarPrism
                | HeldItem::EmpPulse
                | HeldItem::SkyStriker
                | HeldItem::TripleTurbo
        ) {
            far_power += 1;
        }
        if matches!(close, HeldItem::KadoToken | HeldItem::SlimePod) {
            close_tokens_or_slime += 1;
        }
        if matches!(far, HeldItem::KadoToken | HeldItem::SlimePod) {
            far_tokens_or_slime += 1;
        }
    }
    assert_eq!(close_power, 0, "4th place 30m behind 1st should stay in close-pack table");
    assert!(far_power > 200, "4th place 320m behind 1st must shift into comeback power pool");
    assert!(close_tokens_or_slime > 40);
    assert_eq!(far_tokens_or_slime, 0);
}

#[test]
fn double_item_box_fills_both_slots_without_double_token_and_promotes_on_fire() {
    for rank in 1..=8 {
        let dist = if rank == 1 { 0.0 } else { (rank - 1) as f32 * 55.0 };
        for roll in 0..500u64 {
            let (a, b) = deal_double_item_pair(rank, dist, 45.0, roll, ItemRule::Normal);
            assert_ne!(a, HeldItem::None);
            assert_ne!(b, HeldItem::None);
            assert!(
                !(a == HeldItem::KadoToken && b == HeldItem::KadoToken),
                "Double Item Box rolled double Kado Token for rank {rank} roll {roll}"
            );
        }
    }

    let mut race = Race::new_configured(&["you".into()], 0, SpeedClass::Cc150);
    let dbl = race
        .boxes
        .iter()
        .find(|b| b.is_double)
        .expect("tracks must spawn strategic Double Item Boxes")
        .clone();
    let tr = track::track_by_id(0);
    let p = tr.point_at(dbl.track_s);
    race.seats[0].kart.x = p.x + p.nx * dbl.lane;
    race.seats[0].kart.z = p.z + p.nz * dbl.lane;
    race.seats[0].kart.track_s = dbl.track_s;
    race.seats[0].primary = Default::default();
    race.seats[0].secondary = Default::default();
    race.tick(1.0 / 60.0);

    let first = race.seats[0].primary.item;
    let second = race.seats[0].secondary.item;
    assert_ne!(first, HeldItem::None, "Double Item Box must fill primary slot");
    assert_ne!(second, HeldItem::None, "Double Item Box must fill secondary slot");
    assert!(!(first == HeldItem::KadoToken && second == HeldItem::KadoToken));

    let charges = race.seats[0].primary.charges;
    for _ in 0..charges {
        race.fire_item_dir(0, false);
    }
    assert_eq!(race.seats[0].primary.item, second, "secondary item must promote into primary");
    assert_eq!(race.seats[0].secondary.item, HeldItem::None, "secondary slot must clear");
}
