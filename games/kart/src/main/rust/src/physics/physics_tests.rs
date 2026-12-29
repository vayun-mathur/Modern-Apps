//! Extra deterministic tests for kart physics (sibling of `physics::tests`).
use super::*;
use crate::track;

fn inp(throttle: f32, steering: f32, brake: f32, drift: bool) -> DriveInput {
    DriveInput { throttle, steering, brake, drift, ..Default::default() }
}

#[test]
fn spawn_places_kart_on_centerline_plus_lane() {
    for (s, lane) in [(0.0f32, 0.0f32), (8.0, -3.0), (100.0, 4.5), (400.0, -6.0)] {
        let k = KartBody::spawn(s, lane);
        let p = track::point_at(s);
        assert!((k.x - (p.x + p.nx * lane)).abs() < 1e-4, "x s={s}");
        assert!((k.z - (p.z + p.nz * lane)).abs() < 1e-4, "z s={s}");
        assert!((k.yaw - track::tangent_yaw(&p)).abs() < 1e-4);
        assert_eq!(k.speed, 0.0);
        assert_eq!(k.lap, 0);
        assert_eq!(k.drift_charge, 0.0);
        assert_eq!(k.boost_left, 0.0);
        assert_eq!(k.spin_left, 0.0);
        assert_eq!(k.track_s, track::advance(s, 0.0));
    }
}

#[test]
fn zero_and_negative_dt_are_noops() {
    for dt in [0.0f32, -1.0, -0.001] {
        let mut k = KartBody::spawn(20.0, 1.0);
        k.speed = 12.0;
        let (x, z, yaw, s) = (k.x, k.z, k.yaw, k.track_s);
        k.tick(&inp(1.0, 1.0, 0.0, false), dt);
        assert_eq!((k.x, k.z, k.yaw, k.track_s, k.speed), (x, z, yaw, s, 12.0));
    }
}

#[test]
fn dt_over_one_second_is_clamped_to_one() {
    let mut a = KartBody::spawn(10.0, 0.0);
    let mut b = KartBody::spawn(10.0, 0.0);
    a.tick(&inp(1.0, 0.2, 0.0, false), 5.0);
    b.tick(&inp(1.0, 0.2, 0.0, false), 1.0);
    assert_eq!(a.x.to_bits(), b.x.to_bits());
    assert_eq!(a.z.to_bits(), b.z.to_bits());
    assert_eq!(a.speed.to_bits(), b.speed.to_bits());
    assert_eq!(a.yaw.to_bits(), b.yaw.to_bits());
}

#[test]
fn inputs_are_clamped_to_normalized_ranges() {
    let mut wild = KartBody::spawn(10.0, 0.0);
    let mut tame = KartBody::spawn(10.0, 0.0);
    wild.tick(&inp(9.0, -9.0, 0.0, false), 1.0 / 60.0);
    tame.tick(&inp(1.0, -1.0, 0.0, false), 1.0 / 60.0);
    assert_eq!(wild.speed.to_bits(), tame.speed.to_bits());
    assert_eq!(wild.yaw.to_bits(), tame.yaw.to_bits());
    // Negative throttle/brake behave as zero.
    let mut neg = KartBody::spawn(10.0, 0.0);
    neg.tick(&inp(-3.0, 0.0, -2.0, false), 0.5);
    assert_eq!(neg.speed, 0.0);
}

#[test]
fn braking_never_makes_speed_negative() {
    let mut k = KartBody::spawn(10.0, 0.0);
    k.speed = 1.0;
    for _ in 0..120 {
        k.tick(&inp(0.0, 0.0, 1.0, false), 1.0 / 60.0);
        assert!(k.speed >= 0.0);
    }
    assert_eq!(k.speed, 0.0);
}

#[test]
fn coasting_decays_but_does_not_stop_instantly() {
    let mut k = KartBody::spawn(10.0, 0.0);
    k.speed = TOP_SPEED;
    let mut prev = k.speed;
    for _ in 0..60 {
        k.tick(&inp(0.0, 0.0, 0.0, false), 1.0 / 60.0);
        assert!(k.speed < prev, "coast must decay");
        assert!(k.speed > 0.0);
        prev = k.speed;
    }
    // After 1s of drag (time constant ACCEL_TIME) still well above zero.
    assert!(k.speed > TOP_SPEED * 0.4, "speed={}", k.speed);
}

#[test]
fn parked_kart_steers_at_floor_authority() {
    let mut k = KartBody::spawn(10.0, 0.0);
    let yaw0 = k.yaw;
    k.tick(&inp(0.0, 1.0, 0.0, false), 0.5);
    let expected = TURN_RATE * 0.15 * 0.5;
    assert!((k.yaw - yaw0 - expected).abs() < 1e-4, "yaw delta {}", k.yaw - yaw0);
    // Negative steering turns the other way.
    let mut k2 = KartBody::spawn(10.0, 0.0);
    k2.tick(&inp(0.0, -1.0, 0.0, false), 0.5);
    assert!(k2.yaw < yaw0);
    assert_eq!(k.speed, 0.0);
}

#[test]
fn steering_authority_and_drift_multiplier_scale_turn() {
    let turn = |speed: f32, drift: bool| {
        let mut k = KartBody::spawn(10.0, 0.0);
        k.speed = speed;
        let y0 = k.yaw;
        k.tick(&inp(0.0, 1.0, 0.0, drift), 1.0 / 60.0);
        k.yaw - y0
    };
    assert!(turn(TOP_SPEED, false) > turn(TOP_SPEED * 0.3, false));
    let normal = turn(TOP_SPEED * 0.5, false);
    let drifting = turn(TOP_SPEED * 0.5, true);
    assert!((drifting / normal - 1.35).abs() < 0.02, "ratio {}", drifting / normal);
}

#[test]
fn forward_motion_follows_yaw_convention() {
    // yaw 0 faces -Z.
    let mut k = KartBody::spawn(200.0, 0.0);
    k.yaw = 0.0;
    k.speed = 10.0;
    let (x0, z0) = (k.x, k.z);
    k.tick(&inp(0.0, 0.0, 0.0, false), 0.1);
    assert!((k.x - x0).abs() < 1e-3);
    assert!(k.z < z0, "yaw 0 must move -Z");
    // yaw +90deg faces +X.
    let mut k = KartBody::spawn(200.0, 0.0);
    k.yaw = std::f32::consts::FRAC_PI_2;
    k.speed = 10.0;
    let (x0, z0) = (k.x, k.z);
    k.tick(&inp(0.0, 0.0, 0.0, false), 0.1);
    assert!(k.x > x0, "yaw pi/2 must move +X");
    assert!((k.z - z0).abs() < 1e-3);
}

#[test]
fn drift_charge_needs_speed_steering_and_hold() {
    // Too slow: no charge.
    let mut k = KartBody::spawn(10.0, 0.0);
    k.speed = TOP_SPEED * 0.39;
    for _ in 0..30 {
        k.tick(&inp(1.0, 0.9, 0.0, true), 1.0 / 60.0);
    }
    // Speed may have risen under throttle; use a fresh slow kart with no throttle.
    let mut slow = KartBody::spawn(10.0, 0.0);
    slow.speed = TOP_SPEED * 0.3;
    for _ in 0..30 {
        slow.tick(&inp(0.0, 0.9, 0.0, true), 1.0 / 60.0);
    }
    assert_eq!(slow.drift_charge, 0.0);
    let _ = k;
    // Steering at exactly 0.35 does not charge (needs > 0.35).
    let mut edge = KartBody::spawn(10.0, 0.0);
    edge.speed = TOP_SPEED;
    for _ in 0..30 {
        edge.tick(&inp(1.0, 0.35, 0.0, true), 1.0 / 60.0);
    }
    assert_eq!(edge.drift_charge, 0.0);
    // Just above threshold accumulates ~dt per tick (before any boost).
    let mut ok = KartBody::spawn(10.0, 0.0);
    ok.speed = TOP_SPEED;
    for _ in 0..12 {
        ok.tick(&inp(1.0, 0.5, 0.0, true), 1.0 / 60.0);
    }
    assert!(ok.drift_charge > 0.15 && ok.drift_charge <= 12.0 / 60.0 + 1e-4, "{}", ok.drift_charge);
}

#[test]
fn drift_charge_resets_on_release_and_stays_alive_while_counter_steering() {
    let mut k = KartBody::spawn(10.0, 0.0);
    k.speed = TOP_SPEED;
    for _ in 0..20 {
        k.tick(&inp(1.0, 0.8, 0.0, true), 1.0 / 60.0);
    }
    assert!(k.drift_charge > 0.0);
    let before_counter = k.drift_charge;
    // Holding drift while straightening or counter-steering keeps drift alive & charging!
    k.tick(&inp(1.0, 0.0, 0.0, true), 1.0 / 60.0);
    assert!(k.drift_charge > before_counter, "neutral drift keeps charge alive");
    let before_out = k.drift_charge;
    k.tick(&inp(1.0, -0.9, 0.0, true), 1.0 / 60.0);
    assert!(k.drift_charge > before_out, "counter-steer drift keeps charge alive");
    // Releasing drift resets drift_charge cleanly!
    k.tick(&inp(1.0, 0.8, 0.0, false), 1.0 / 60.0);
    assert_eq!(k.drift_charge, 0.0);
}

#[test]
fn completed_drift_grants_boost_on_release_and_clears_charge() {
    let mut k = KartBody::spawn(track::STRAIGHT, 0.0);
    k.speed = TOP_SPEED;
    for _ in 0..105 {
        k.tick(&inp(1.0, -0.55, 0.0, true), 1.0 / 60.0);
    }
    assert_eq!(k.drift_tier, 2, "drift for >DRIFT_TIER2_TIME reaches orange tier");
    assert_eq!(k.boost_left, 0.0, "mini-turbo waits for release");
    k.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    assert!(k.boost_left > 1.0, "releasing drift unleashes super mini-turbo");
    assert_eq!(k.drift_charge, 0.0);
    assert_eq!(k.drift_tier, 0);
}

#[test]
fn speed_class_scales_equilibrium_and_wrong_way_detects_reversal() {
    let track = track::track_by_id(0);
    let run = |sc: SpeedClass| {
        let mut k = KartBody::spawn_on(&track, 10.0, 0.0);
        for _ in 0..240 {
            k.tick_on(&track, sc, &inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
        }
        k.speed
    };
    let s50 = run(SpeedClass::Cc50);
    let s100 = run(SpeedClass::Cc100);
    let s150 = run(SpeedClass::Cc150);
    assert!(s50 < s100 && s100 < s150, "50cc={s50} 100cc={s100} 150cc={s150}");

    let mut wrong = KartBody::spawn_on(&track, 50.0, 0.0);
    wrong.yaw += std::f32::consts::PI;
    wrong.speed = 20.0;
    wrong.tick_on(&track, SpeedClass::Cc100, &inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    assert!(wrong.wrong_way, "facing backwards at speed triggers wrong_way");
}

#[test]
fn kart_collisions_separate_and_star_rams_rivals() {
    let mut a = KartBody::spawn(20.0, 0.0);
    let b = KartBody::spawn(20.0, 0.5);
    a.activate_star();
    let mut karts = vec![a, b];
    resolve_kart_collisions(&mut karts);
    let dist = (karts[0].x - karts[1].x).hypot(karts[0].z - karts[1].z);
    assert!(dist >= KART_BUMP_DIST - 1e-3, "separated dist={dist}");
    assert_eq!(karts[0].spin_left, 0.0, "star kart never spins");
    assert!(karts[1].spin_left > 0.0, "rival rammed by star spins");
}

#[test]
fn boost_now_and_spin_interactions() {
    let mut k = KartBody::spawn(10.0, 0.0);
    k.boost_now();
    assert_eq!(k.boost_left, BOOST_TIME);
    k.spin();
    assert_eq!(k.spin_left, 1.2);
    assert_eq!(k.boost_left, 0.0, "spin cancels boost");
    k.boost_now();
    assert_eq!(k.boost_left, BOOST_TIME, "boost_now works even while spun (by design)");
}

#[test]
fn boost_at_full_speed_on_straight_gains_speed() {
    // Regression: boost used to raise only the cap, but the accel/drag
    // equilibrium sits at TOP_SPEED * throttle below that cap, so a mushroom
    // at full speed on a straight (what the AI does) granted ~nothing.
    let run = |boost: bool| {
        // s=10 is on the 200 m top straight; ~1 s of travel stays on it.
        let mut k = KartBody::spawn(10.0, 0.0);
        k.speed = TOP_SPEED;
        if boost {
            k.boost_now();
        }
        for _ in 0..60 {
            k.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
        }
        k.speed
    };
    let plain = run(false);
    let boosted = run(true);
    assert!((plain - TOP_SPEED).abs() < 0.5, "unboosted equilibrium {plain}");
    assert!(boosted > TOP_SPEED + 3.0, "boost must gain speed, got {boosted}");
    assert!(boosted > plain + 3.0, "boosted {boosted} vs plain {plain}");
    assert!(boosted <= TOP_SPEED * BOOST_MULT + 0.01, "over cap: {boosted}");
}

#[test]
fn non_boost_equilibrium_is_unchanged() {
    // Full throttle settles at TOP_SPEED, part throttle at TOP_SPEED*throttle.
    for (throttle, want) in [(1.0f32, TOP_SPEED), (0.5, TOP_SPEED * 0.5)] {
        let mut k = KartBody::spawn(10.0, 0.0);
        k.speed = want;
        for _ in 0..60 {
            k.tick(&inp(throttle, 0.0, 0.0, false), 1.0 / 60.0);
        }
        assert!((k.speed - want).abs() < 0.5, "throttle {throttle}: {}", k.speed);
        assert!(k.speed <= TOP_SPEED + 1e-3, "unboosted over cap: {}", k.speed);
    }
}

#[test]
fn boost_expires_after_boost_time() {
    let mut k = KartBody::spawn(10.0, 0.0);
    k.speed = TOP_SPEED;
    k.boost_now();
    for _ in 0..((BOOST_TIME * 60.0) as usize + 5) {
        k.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    }
    assert!(k.boost_left <= 0.0, "boost_left={}", k.boost_left);
}

#[test]
fn boost_keeps_more_speed_through_full_lock_than_no_boost() {
    let run = |boost: bool| {
        let mut k = KartBody::spawn(10.0, 0.0);
        k.speed = TOP_SPEED;
        if boost {
            k.boost_now();
        }
        k.tick(&inp(1.0, 1.0, 0.0, false), 1.0 / 60.0);
        k.speed
    };
    assert!(run(true) > run(false) + 1.0, "boost must raise the scrubbed cap");
    // Unboosted full-lock speed is capped near TOP*(1-GRIP_SCRUB).
    assert!(run(false) <= TOP_SPEED * (1.0 - GRIP_SCRUB) + 0.6);
}

#[test]
fn spin_locks_steering_rotates_and_then_recovers() {
    let mut k = KartBody::spawn(10.0, 0.0);
    k.speed = TOP_SPEED * 0.8;
    k.spin();
    let y0 = k.yaw;
    k.tick(&inp(1.0, -1.0, 0.0, false), 0.25);
    // Spin rotation dominates: +7 rad/s regardless of -1 steering.
    assert!((k.yaw - y0 - 7.0 * 0.25).abs() < 1e-3, "delta {}", k.yaw - y0);
    assert!(k.speed < TOP_SPEED * 0.8);
    // Burn off the spin (1.2s total), then steering works again.
    for _ in 0..10 {
        k.tick(&inp(0.0, 0.0, 0.0, false), 0.25);
    }
    assert!(k.spin_left <= 0.0);
    k.speed = TOP_SPEED * 0.5;
    let y1 = k.yaw;
    k.tick(&inp(0.0, 1.0, 0.0, false), 0.1);
    let delta = k.yaw - y1;
    assert!(delta > 0.0 && delta < 1.0, "post-spin steering delta {delta}");
}

#[test]
fn off_track_caps_speed_but_on_track_does_not() {
    let mut off = KartBody::spawn(10.0, 0.0);
    let p = track::point_at(off.track_s);
    off.x = p.x + p.nx * (track::HALF_WIDTH + 5.0);
    off.z = p.z + p.nz * (track::HALF_WIDTH + 5.0);
    off.speed = TOP_SPEED;
    off.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    assert!(off.speed <= TOP_SPEED * track::OFF_TRACK_KEEP + 0.6, "off speed {}", off.speed);

    let mut on = KartBody::spawn(10.0, 0.0);
    on.speed = TOP_SPEED;
    on.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    assert!(on.speed > TOP_SPEED * 0.9, "on speed {}", on.speed);
}

#[test]
fn grip_scrub_exceeds_drift_speed_loss() {
    let run = |drift: bool| {
        let mut k = KartBody::spawn(10.0, 0.0);
        k.speed = TOP_SPEED;
        k.tick(&inp(1.0, 1.0, 0.0, drift), 1.0 / 60.0);
        k.speed
    };
    let grip = run(false);
    let drift = run(true);
    assert!(drift > grip, "drift keeps more speed: {drift} vs {grip}");
    assert!(grip <= TOP_SPEED * (1.0 - GRIP_SCRUB) + 0.6);
    assert!(drift <= TOP_SPEED * DRIFT_KEEP + 0.6);
}

#[test]
fn wrong_way_oscillation_across_the_line_earns_no_lap() {
    // Face back down the top straight from the grid slot (s = 8) and drive
    // across the start/finish line the wrong way: the arc position wraps to
    // the end of the lap, but no forward lap has been driven. Turning around
    // and re-crossing the line forwards must still leave lap at 0: only
    // net forward motion of ~zero metres happened (~30 m each way).
    let mut k = KartBody::spawn(8.0, 0.0);
    k.yaw += std::f32::consts::PI;
    k.speed = TOP_SPEED;
    for _ in 0..45 {
        k.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    }
    assert!(
        k.track_s > track::TRACK_LENGTH - 60.0,
        "wrong-way drive should wrap s to the lap end, got {}",
        k.track_s
    );
    assert_eq!(k.lap, 0);
    k.yaw = track::tangent_yaw(&track::point_at(k.track_s));
    k.speed = TOP_SPEED;
    for _ in 0..45 {
        k.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    }
    assert_eq!(k.lap, 0, "re-crossing the line after a wrong-way wrap is not a lap");
}

#[test]
fn no_lap_credit_for_mid_track_motion() {
    let mut k = KartBody::spawn(100.0, 0.0);
    k.speed = TOP_SPEED;
    for _ in 0..60 {
        k.tick(&inp(1.0, 0.0, 0.0, false), 1.0 / 60.0);
    }
    assert_eq!(k.lap, 0);
    assert!(k.track_s > 100.0);
}

#[test]
fn reaches_top_speed_and_holds_line() {
    let mut k = KartBody::spawn(8.0, 0.0);
    for _ in 0..3200 {
        let ahead = track::point_at(track::advance(k.track_s, 12.0));
        let desired = (ahead.x - k.x).atan2(-(ahead.z - k.z));
        let err = track::wrap_angle(desired - k.yaw);
        k.tick(&inp(1.0, (err * 1.6).clamp(-1.0, 1.0), 0.0, false), 1.0 / 60.0);
    }
    assert!(k.speed > TOP_SPEED * 0.85, "speed={}", k.speed);
    assert!(k.lap >= 1, "lap={} s={}", k.lap, k.track_s);
    let p = track::point_at(k.track_s);
    assert!(track::on_track(k.x, k.z, &p), "ran off at {}", k.track_s);
}

#[test]
fn drift_charges_two_tiers_and_boosts_on_release() {
    let drift = inp(1.0, -0.55, 0.0, true);
    let flat = inp(1.0, 0.0, 0.0, false);
    let mut k1 = KartBody::spawn(track::STRAIGHT, 0.0);
    k1.speed = TOP_SPEED;
    for _ in 0..55 {
        k1.tick(&drift, 1.0 / 60.0);
    }
    assert_eq!(k1.drift_tier, 1);
    assert_eq!(k1.boost_left, 0.0);
    k1.tick(&flat, 1.0 / 60.0);
    assert!(k1.boost_left > 0.5);
    assert!((k1.boost_mult - MINI_BOOST_MULT).abs() < 1e-4);

    let mut k2 = KartBody::spawn(track::STRAIGHT, 0.0);
    k2.speed = TOP_SPEED;
    for _ in 0..105 {
        k2.tick(&drift, 1.0 / 60.0);
    }
    assert_eq!(k2.drift_tier, 2);
    k2.tick(&flat, 1.0 / 60.0);
    assert!(k2.boost_left > 1.5);
    assert!((k2.boost_mult - SUPER_BOOST_MULT).abs() < 1e-4);
}

#[test]
fn boost_pad_triggers_boost_and_star_ignores_offroad() {
    let track = track::track_by_id(0);
    let pad = track.boost_pads[0];
    let flat = inp(1.0, 0.0, 0.0, false);
    let mut k = KartBody::spawn_on(&track, pad.track_s, pad.lane);
    k.speed = TOP_SPEED * 0.8;
    k.tick_on(&track, SpeedClass::Cc100, &flat, 1.0 / 60.0);
    assert!(k.boost_left > 0.5);

    let mut s = KartBody::spawn_on(&track, 10.0, track.half_width + 4.0);
    s.activate_star();
    s.speed = TOP_SPEED * 1.1;
    s.tick_on(&track, SpeedClass::Cc100, &flat, 1.0 / 60.0);
    assert!(s.speed > TOP_SPEED);
    s.spin();
    assert_eq!(s.spin_left, 0.0);
}

#[test]
fn spin_bleeds_speed_and_lap_increments_and_nan_safe() {
    let flat = inp(1.0, 0.0, 0.0, false);
    let mut k = KartBody::spawn(0.0, 0.0);
    k.speed = TOP_SPEED;
    k.spin();
    k.tick(&flat, 0.5);
    assert!(k.speed < TOP_SPEED * 0.6);

    let mut lapper = KartBody::spawn(track::TRACK_LENGTH - 5.0, 0.0);
    lapper.speed = TOP_SPEED;
    for _ in 0..120 {
        lapper.tick(&flat, 1.0 / 60.0);
    }
    assert!(lapper.lap >= 1);

    let mut nan_k = KartBody::spawn(10.0, 0.0);
    let nan_input = DriveInput {
        throttle: f32::NAN,
        steering: f32::INFINITY,
        brake: f32::NEG_INFINITY,
        drift: true,
        ..Default::default()
    };
    nan_k.tick(&nan_input, 1.0 / 60.0);
    nan_k.tick(&flat, f32::NAN);
    assert!(nan_k.x.is_finite() && nan_k.z.is_finite() && nan_k.yaw.is_finite());
}
