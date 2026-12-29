//! Deterministic unit tests for MK8D drift feel (`hop_z`, `drift_slip_angle`, `boost_pitch`),
//! sleek velocity-aligned spark/plasma particles, Double Item Box mechanics (no-double-Coin + slot
//! promotion), and Placement + Distance-Behind-1st item distribution.

use crate::build_parts::ItemRule;
use crate::items::{
    deal_double_item_pair, deal_item_for_distance, HeldItem, LIGHTNING_MIN_ELAPSED_SECS,
};
use crate::particles::ParticlePool;
use crate::physics::{DriveInput, KartBody, SpeedClass, TOP_SPEED};
use crate::race::Race;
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
        "expected ~0.30m pre-drift hop peak, got {peak_hop}"
    );
    assert_eq!(k.hop_z, 0.0, "hop must settle back to 0.0 after ~0.14s");
}

#[test]
fn drift_slip_angle_points_chassis_inward_and_snaps_back_on_release() {
    let mut k = KartBody::spawn(40.0, 0.0);
    k.speed = TOP_SPEED * 0.9;
    // Right drift: positive inward slip angle (~20-26 deg = 0.35-0.46 rad)
    for _ in 0..45 {
        k.tick(&inp(1.0, 0.9, true), 1.0 / 60.0);
    }
    assert!(
        k.drift_slip_angle > 0.32 && k.drift_slip_angle < 0.52,
        "expected right inward slip angle ~20-26 deg, got {} rad",
        k.drift_slip_angle
    );
    // Releasing drift snaps slip angle back to 0.0 cleanly!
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
fn boost_pitch_lifts_nose_on_mini_turbo_and_mushroom_then_settles() {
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
    // Let boost burn out and confirm damped settle back toward 0.0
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
fn first_place_never_rolls_comeback_power_items() {
    for roll in 0..500u64 {
        let item = deal_item_for_distance(1, 0.0, 60.0, roll, ItemRule::Normal, false);
        assert!(
            !matches!(
                item,
                HeldItem::Star
                    | HeldItem::Lightning
                    | HeldItem::BlueShell
                    | HeldItem::TripleMushroom
                    | HeldItem::Bullet
                    | HeldItem::GoldenMushroom
            ),
            "1st place must stay defensive only; rolled {item:?} on roll {roll}"
        );
    }
}

#[test]
fn far_behind_never_rolls_coin_or_banana_and_respects_lightning_time_gate() {
    let mut power_hits = 0usize;
    let mut early_lightning = 0usize;
    let mut late_lightning = 0usize;
    for roll in 0..400u64 {
        let early = deal_item_for_distance(
            7,
            340.0,
            LIGHTNING_MIN_ELAPSED_SECS - 5.0,
            roll,
            ItemRule::Normal,
            false,
        );
        assert_ne!(early, HeldItem::CoinPack);
        assert_ne!(early, HeldItem::Banana);
        if early == HeldItem::Lightning {
            early_lightning += 1;
        }
        let late = deal_item_for_distance(
            7,
            340.0,
            LIGHTNING_MIN_ELAPSED_SECS + 15.0,
            roll,
            ItemRule::Normal,
            false,
        );
        assert_ne!(late, HeldItem::CoinPack);
        assert_ne!(late, HeldItem::Banana);
        if late == HeldItem::Lightning {
            late_lightning += 1;
        }
        if matches!(
            late,
            HeldItem::TripleMushroom
                | HeldItem::Star
                | HeldItem::Lightning
                | HeldItem::BlueShell
                | HeldItem::Bomb
                | HeldItem::GoldenMushroom
                | HeldItem::Bullet
        ) {
            power_hits += 1;
        }
    }
    assert_eq!(early_lightning, 0, "Lightning must not roll before 25s elapsed");
    assert!(late_lightning > 20, "Lightning must roll after 25s when far behind");
    assert_eq!(power_hits, 400, "far behind pool must be 100% comeback power items");
}

#[test]
fn distance_behind_first_shifts_weights_at_identical_rank() {
    let mut close_power = 0usize;
    let mut far_power = 0usize;
    let mut close_coins_or_bananas = 0usize;
    let mut far_coins_or_bananas = 0usize;
    for roll in 0..400u64 {
        // Exact same 4th place rank: 30m behind 1st vs 320m behind 1st!
        let close = deal_item_for_distance(4, 30.0, 50.0, roll, ItemRule::Normal, false);
        let far = deal_item_for_distance(4, 320.0, 50.0, roll, ItemRule::Normal, false);
        if matches!(
            close,
            HeldItem::Star | HeldItem::Lightning | HeldItem::BlueShell | HeldItem::TripleMushroom
        ) {
            close_power += 1;
        }
        if matches!(
            far,
            HeldItem::Star | HeldItem::Lightning | HeldItem::BlueShell | HeldItem::TripleMushroom
        ) {
            far_power += 1;
        }
        if matches!(close, HeldItem::CoinPack | HeldItem::Banana) {
            close_coins_or_bananas += 1;
        }
        if matches!(far, HeldItem::CoinPack | HeldItem::Banana) {
            far_coins_or_bananas += 1;
        }
    }
    assert_eq!(close_power, 0, "4th place 30m behind 1st should stay in close-pack table");
    assert!(far_power > 200, "4th place 320m behind 1st must shift into comeback power pool");
    assert!(close_coins_or_bananas > 40);
    assert_eq!(far_coins_or_bananas, 0);
}

#[test]
fn double_item_box_fills_both_slots_without_double_coin_and_promotes_on_fire() {
    // 1. Exhaustive no-double-Coin guarantee across all ranks & 500 rolls!
    for rank in 1..=8 {
        let dist = if rank == 1 { 0.0 } else { (rank - 1) as f32 * 55.0 };
        for roll in 0..500u64 {
            let (a, b) = deal_double_item_pair(rank, dist, 45.0, roll, ItemRule::Normal);
            assert_ne!(a, HeldItem::None);
            assert_ne!(b, HeldItem::None);
            assert!(
                !(a == HeldItem::CoinPack && b == HeldItem::CoinPack),
                "Double Item Box rolled double Coin for rank {rank} roll {roll}"
            );
        }
    }

    // 2. Live Race Double Item Box pickup + primary fire promoting secondary -> primary!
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
    assert!(!(first == HeldItem::CoinPack && second == HeldItem::CoinPack));

    // Deplete all charges of primary item and verify secondary shifts cleanly into primary!
    let charges = race.seats[0].primary.charges;
    for _ in 0..charges {
        race.fire_item_dir(0, false);
    }
    assert_eq!(race.seats[0].primary.item, second, "secondary item must promote into primary");
    assert_eq!(race.seats[0].secondary.item, HeldItem::None, "secondary slot must clear");
}
