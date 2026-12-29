//! Extra deterministic tests for items/AI (sibling of `items::tests`).
use super::*;
use crate::build_parts::ItemRule;
use crate::physics::{KartBody, TOP_SPEED};
use crate::track;

fn kart_at(x: f32, z: f32) -> KartBody {
    let mut k = KartBody::spawn(0.0, 0.0);
    k.x = x;
    k.z = z;
    k
}

fn green_shell(owner: usize, x: f32, z: f32, yaw: f32, life: f32, grace: f32) -> Shell {
    Shell {
        owner,
        x,
        y: 0.0,
        z,
        yaw,
        track_s: 0.0,
        homing: false,
        kind: ShellKind::BumperDisc,
        bounces_left: 2,
        life,
        grace,
    }
}

#[test]
fn deal_item_table_by_field_size() {
    assert_eq!(deal_item(0, 1), HeldItem::TurboCell);
    assert_eq!(deal_item(0, 0), HeldItem::TurboCell);
    assert_eq!(deal_item(0, 2), HeldItem::TurboCell);
    assert_eq!(deal_item(1, 2), HeldItem::SeekerDrone);
    for (pos, want) in [
        (0, HeldItem::TurboCell),
        (1, HeldItem::TurboCell),
        (2, HeldItem::SeekerDrone),
        (3, HeldItem::SeekerDrone),
    ] {
        assert_eq!(deal_item(pos, 4), want, "pos {pos}/4");
    }
    assert_eq!(deal_item(1, 3), HeldItem::TurboCell);
    assert_eq!(deal_item(2, 3), HeldItem::SeekerDrone);
    assert_eq!(deal_item(3, 8), HeldItem::TurboCell);
    assert_eq!(deal_item(4, 8), HeldItem::SeekerDrone);
}

#[test]
fn deal_item_weighted_covers_mk8d_table_and_rules() {
    let leader_items: Vec<HeldItem> = (0..100).map(|r| deal_item_weighted(0, 8, r)).collect();
    assert!(leader_items.contains(&HeldItem::SlimePod));
    assert!(leader_items.contains(&HeldItem::KadoToken));
    assert!(leader_items.contains(&HeldItem::ShockRing));
    assert!(leader_items.contains(&HeldItem::BumperDisc));
    assert!(!leader_items.contains(&HeldItem::RocketPod), "leader must not roll Rocket Pod");

    let back_items: Vec<HeldItem> = (0..100).map(|r| deal_item_weighted(7, 8, r)).collect();
    assert!(back_items.contains(&HeldItem::RocketPod));
    assert!(back_items.contains(&HeldItem::SolarPrism));
    assert!(back_items.contains(&HeldItem::EmpPulse));
    assert!(back_items.contains(&HeldItem::OverdriveCore));

    // Item rules: NoItems deals None; ShellsOnly deals discs/drones/strikers only.
    assert_eq!(deal_item_with_rule(4, 8, 12, ItemRule::NoItems), HeldItem::None);
    for r in 0..50 {
        let s = deal_item_with_rule(5, 8, r, ItemRule::ShellsOnly);
        assert!(matches!(
            s,
            HeldItem::BumperDisc
                | HeldItem::TripleDiscs
                | HeldItem::SeekerDrone
                | HeldItem::TripleSeekers
                | HeldItem::SkyStriker
        ));
    }
}

#[test]
fn rubber_boost_is_stepped_and_floored() {
    assert_eq!(rubber_boost(0.0), 0.0);
    assert_eq!(rubber_boost(-10.0), 0.0);
    assert_eq!(rubber_boost(RUBBER_STEP * 0.99), 0.0);
    assert_eq!(rubber_boost(RUBBER_STEP), RUBBER_GAIN);
    assert_eq!(rubber_boost(RUBBER_STEP * 3.0), RUBBER_GAIN * 3.0);
}

#[test]
fn effective_pace_combines_wobble_boost_and_cap() {
    assert!((effective_pace(1.0, 0.0) - AI_PACE).abs() < 1e-6);
    assert_eq!(effective_pace(1.0, 100.0), AI_PACE_MAX);
    let base = effective_pace(0.9, 0.0);
    assert!((effective_pace(0.9, RUBBER_STEP) - (base + RUBBER_GAIN)).abs() < 1e-6);
}

#[test]
fn ai_driver_wobble_spread_and_control() {
    assert!((AiDriver::new(0, 1).wobble - 0.98).abs() < 1e-6);
    assert!((AiDriver::new(0, 8).wobble - 0.98).abs() < 1e-6);
    assert!((AiDriver::new(7, 8).wobble - 0.90).abs() < 1e-6);

    let kart = KartBody::spawn(10.0, 0.0);
    let mut ai = AiDriver::new(0, 7);
    let c = ai.control(&kart, 0.0);
    assert!(c.throttle > 0.5 && c.throttle <= AI_PACE_MAX);
    assert_eq!(c.brake, 0.0);
    assert!(!c.item);
}

#[test]
fn shell_moves_expires_and_hits() {
    let p = track::point_at(50.0);
    let mut shells = vec![Shell {
        owner: 9,
        x: p.x,
        y: p.y,
        z: p.z,
        yaw: track::tangent_yaw(&p),
        track_s: 50.0,
        homing: false,
        kind: ShellKind::BumperDisc,
        bounces_left: 2,
        life: 5.0,
        grace: 0.0,
    }];
    let hits = tick_shells(&mut shells, &[], 0.1);
    assert!(hits.is_empty() && shells.len() == 1);
    assert!((shells[0].x - (p.x - SHELL_SPEED * 0.1)).abs() < 1e-2);

    let victim = kart_at(0.0, 0.0);
    let mut exp = vec![green_shell(9, 0.0, 0.0, 0.0, 0.05, 0.0)];
    assert!(tick_shells(&mut exp, &[victim], 0.1).is_empty());
    assert!(exp.is_empty());
    let _ = TOP_SPEED;
}

#[test]
fn shell_grace_spares_owner_then_hits() {
    let owner = KartBody::spawn(50.0, 0.0);
    let karts = vec![owner.clone()];
    let mut shells = vec![Shell {
        owner: 0,
        x: owner.x,
        y: owner.y,
        z: owner.z,
        yaw: owner.yaw,
        track_s: 50.0,
        homing: false,
        kind: ShellKind::BumperDisc,
        bounces_left: 2,
        life: SHELL_LIFE,
        grace: 0.5,
    }];
    assert!(tick_shells(&mut shells, &karts, 1.0 / 60.0).is_empty());
    shells[0].x = owner.x;
    shells[0].z = owner.z;
    shells[0].grace = 0.0;
    assert_eq!(tick_shells(&mut shells, &karts, 1.0 / 60.0), vec![0]);
    assert!(shells.is_empty());
}
