//! Extra deterministic tests for items/AI (sibling of `items::tests`).
use super::*;
use crate::physics::TOP_SPEED;

fn kart_at(x: f32, z: f32) -> KartBody {
    let mut k = KartBody::spawn(0.0, 0.0);
    k.x = x;
    k.z = z;
    k
}

fn green_shell(owner: usize, x: f32, z: f32, yaw: f32, life: f32, grace: f32) -> Shell {
    Shell { owner, x, y: 0.0, z, yaw, track_s: 0.0, homing: false, bounces_left: 2, life, grace }
}

#[test]
fn deal_item_table_by_field_size() {
    assert_eq!(deal_item(0, 1), HeldItem::Mushroom);
    assert_eq!(deal_item(0, 0), HeldItem::Mushroom);
    assert_eq!(deal_item(0, 2), HeldItem::Mushroom);
    assert_eq!(deal_item(1, 2), HeldItem::RedShell);
    for (pos, want) in [
        (0, HeldItem::Mushroom),
        (1, HeldItem::Mushroom),
        (2, HeldItem::RedShell),
        (3, HeldItem::RedShell),
    ] {
        assert_eq!(deal_item(pos, 4), want, "pos {pos}/4");
    }
    assert_eq!(deal_item(1, 3), HeldItem::Mushroom);
    assert_eq!(deal_item(2, 3), HeldItem::RedShell);
    assert_eq!(deal_item(3, 8), HeldItem::Mushroom);
    assert_eq!(deal_item(4, 8), HeldItem::RedShell);
}

#[test]
fn deal_item_weighted_covers_all_five_items() {
    let leader_items: Vec<HeldItem> = (0..100).map(|r| deal_item_weighted(0, 4, r)).collect();
    assert!(leader_items.contains(&HeldItem::Banana));
    assert!(leader_items.contains(&HeldItem::GreenShell));
    assert!(leader_items.contains(&HeldItem::Mushroom));
    assert!(!leader_items.contains(&HeldItem::Star), "leader should not roll star");

    let back_items: Vec<HeldItem> = (0..100).map(|r| deal_item_weighted(3, 4, r)).collect();
    assert!(back_items.contains(&HeldItem::Star));
    assert!(back_items.contains(&HeldItem::RedShell));
    assert!(back_items.contains(&HeldItem::Mushroom));
}

#[test]
fn rubber_boost_is_stepped_and_floored() {
    assert_eq!(rubber_boost(0.0), 0.0);
    assert_eq!(rubber_boost(-10.0), 0.0);
    assert_eq!(rubber_boost(RUBBER_STEP * 0.99), 0.0);
    assert_eq!(rubber_boost(RUBBER_STEP), RUBBER_GAIN);
    assert_eq!(rubber_boost(RUBBER_STEP * 1.99), RUBBER_GAIN);
    assert_eq!(rubber_boost(RUBBER_STEP * 3.0), RUBBER_GAIN * 3.0);
    let mut prev = 0.0;
    for i in 0..50 {
        let b = rubber_boost(i as f32 * 0.01);
        assert!(b >= prev);
        prev = b;
    }
}

#[test]
fn effective_pace_combines_wobble_boost_and_cap() {
    assert!((effective_pace(1.0, 0.0) - AI_PACE).abs() < 1e-6);
    assert!((effective_pace(0.5, 0.0) - AI_PACE * 0.5).abs() < 1e-6);
    assert_eq!(effective_pace(1.0, 100.0), AI_PACE_MAX);
    assert_eq!(effective_pace(0.9, 100.0), AI_PACE_MAX);
    let base = effective_pace(0.9, 0.0);
    assert!((effective_pace(0.9, RUBBER_STEP) - (base + RUBBER_GAIN)).abs() < 1e-6);
    for deficit in [0.0f32, 0.03, 0.2, 1.0, 5.0] {
        let p = effective_pace(0.95, deficit);
        assert!((AI_PACE * 0.95 - 1e-6..=AI_PACE_MAX).contains(&p));
    }
}

#[test]
fn ai_driver_wobble_spread() {
    assert!((AiDriver::new(0, 1).wobble - 0.98).abs() < 1e-6);
    assert!((AiDriver::new(0, 4).wobble - 0.98).abs() < 1e-6);
    assert!((AiDriver::new(3, 4).wobble - 0.90).abs() < 1e-6);
    let mid = AiDriver::new(1, 3);
    assert!(mid.wobble > 0.90 && mid.wobble < 0.98);
    assert_eq!(mid.steer, 0.0);
    assert!(AiDriver::new(0, 8).wobble >= AiDriver::new(7, 8).wobble);
    for i in 0..4 {
        let w = AiDriver::new(i, 4).wobble;
        assert!((0.90..=0.98).contains(&w), "wobble {w}");
    }
}

#[test]
fn ai_control_uses_effective_pace_and_never_brakes_or_fires() {
    let kart = KartBody::spawn(10.0, 0.0);
    let mut ai = AiDriver::new(0, 3);
    let c = ai.control(&kart, 0.0);
    assert!((c.throttle - effective_pace(ai.wobble, 0.0)).abs() < 1e-6);
    assert_eq!(c.brake, 0.0);
    assert!(!c.item);
    assert!((-1.0..=1.0).contains(&c.steering));
    let behind = ai.control(&kart, 0.25);
    assert!(behind.throttle > c.throttle, "rubber band must raise throttle");
    assert!(behind.throttle <= AI_PACE_MAX);
}

#[test]
fn ai_control_steering_is_smoothed() {
    let mut kart = KartBody::spawn(10.0, 0.0);
    kart.yaw += std::f32::consts::PI;
    let mut ai = AiDriver::new(0, 3);
    let first = ai.control(&kart, 0.0);
    assert!(first.steering.abs() <= 0.18 + 1e-5, "first {}", first.steering);
    assert!(first.steering.abs() > 0.05, "must steer toward the line");
    let second = ai.control(&kart, 0.0);
    assert!(second.steering.abs() > first.steering.abs(), "smoothing converges");
    assert_eq!(second.steering.signum(), first.steering.signum());
}

#[test]
fn ai_control_drifts_only_when_corner_is_tight() {
    let kart = KartBody::spawn(10.0, 0.0);
    let mut ai = AiDriver::new(0, 3);
    let c = ai.control(&kart, 0.0);
    assert!(!c.drift);
    let mut backwards = KartBody::spawn(10.0, 0.0);
    backwards.yaw += std::f32::consts::PI;
    let mut ai2 = AiDriver::new(0, 3);
    assert!(ai2.control(&backwards, 0.0).drift);
}

#[test]
fn shell_moves_along_yaw_and_ages() {
    let p = track::point_at(50.0);
    let mut shells = vec![Shell {
        owner: 9,
        x: p.x,
        y: p.y,
        z: p.z,
        yaw: track::tangent_yaw(&p),
        track_s: 50.0,
        homing: false,
        bounces_left: 2,
        life: 5.0,
        grace: 0.0,
    }];
    let hits = tick_shells(&mut shells, &[], 0.1);
    assert!(hits.is_empty() && shells.len() == 1);
    assert!((shells[0].x - (p.x - SHELL_SPEED * 0.1)).abs() < 1e-2);
    assert!((shells[0].life - 4.9).abs() < 1e-4);
}

#[test]
fn shell_expires_without_hitting() {
    let victim = kart_at(0.0, 0.0);
    let mut shells = vec![green_shell(9, 0.0, 0.0, 0.0, 0.05, 0.0)];
    let hits = tick_shells(&mut shells, &[victim], 0.1);
    assert!(hits.is_empty(), "expired shell cannot hit");
    assert!(shells.is_empty());
    let mut shells = vec![green_shell(9, 0.0, 0.0, 0.0, 0.1, 0.0)];
    assert!(tick_shells(&mut shells, &[], 0.1).is_empty());
    assert!(shells.is_empty());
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
        bounces_left: 2,
        life: SHELL_LIFE,
        grace: 0.5,
    }];
    let hits = tick_shells(&mut shells, &karts, 1.0 / 60.0);
    assert!(hits.is_empty(), "grace should spare the owner");
    assert_eq!(shells.len(), 1, "graced shell must survive");
    shells[0].x = owner.x;
    shells[0].z = owner.z;
    shells[0].grace = 0.0;
    let hits = tick_shells(&mut shells, &karts, 1.0 / 60.0);
    assert_eq!(hits, vec![0], "expired grace must hit the owner");
    assert!(shells.is_empty(), "hit shell is consumed");
}

#[test]
fn shell_hits_only_first_kart_and_reports_its_index() {
    let p = track::point_at(50.0);
    let a = kart_at(p.x - 1.0, p.z);
    let b = kart_at(p.x - 1.0, p.z);
    let mut shells = vec![Shell {
        owner: 9,
        x: p.x,
        y: p.y,
        z: p.z,
        yaw: track::tangent_yaw(&p),
        track_s: 50.0,
        homing: false,
        bounces_left: 2,
        life: 5.0,
        grace: 0.0,
    }];
    let hits = tick_shells(&mut shells, &[a, b], 0.01);
    assert_eq!(hits, vec![0], "one shell, one hit, first kart wins");

    let far = kart_at(500.0, 500.0);
    let near = kart_at(p.x - 1.0, p.z);
    let mut shells = vec![Shell {
        owner: 9,
        x: p.x,
        y: p.y,
        z: p.z,
        yaw: track::tangent_yaw(&p),
        track_s: 50.0,
        homing: false,
        bounces_left: 2,
        life: 5.0,
        grace: 0.0,
    }];
    assert_eq!(tick_shells(&mut shells, &[far.clone(), far, near], 0.01), vec![2]);
}

#[test]
fn empty_shells_and_empty_field_are_fine() {
    let mut shells: Vec<Shell> = Vec::new();
    assert!(tick_shells(&mut shells, &[], 0.016).is_empty());
    let p = track::point_at(50.0);
    let mut shells = vec![Shell {
        owner: 0,
        x: p.x,
        y: p.y,
        z: p.z,
        yaw: track::tangent_yaw(&p),
        track_s: 50.0,
        homing: false,
        bounces_left: 2,
        life: 5.0,
        grace: 0.0,
    }];
    assert!(tick_shells(&mut shells, &[], 0.016).is_empty());
    assert_eq!(shells.len(), 1);
    let _ = TOP_SPEED;
}
