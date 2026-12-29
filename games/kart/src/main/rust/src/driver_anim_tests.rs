//! Comprehensive unit tests for [`crate::driver_anim`] covering every physics-driven
//! driver animation state, smooth damping, and procedural pivot math.

use super::*;

#[test]
fn steering_and_drift_lean_increase_with_tier_and_sway_tail() {
    let straight = compute_driver_pose(DriverAnimInput { speed: 40.0, ..Default::default() });
    let right_turn =
        compute_driver_pose(DriverAnimInput { steer: 0.9, speed: 40.0, ..Default::default() });
    let left_turn =
        compute_driver_pose(DriverAnimInput { steer: -0.9, speed: 40.0, ..Default::default() });

    // Turning right leans right, looks right, rotates wheel right, raises left arm & lowers right.
    assert!(right_turn.torso_roll > 0.15);
    assert!(right_turn.head_yaw > 0.20);
    assert!(right_turn.steering_wheel_roll > 0.50);
    assert!(right_turn.arm_l_pitch > 0.10 && right_turn.arm_r_pitch < -0.10);
    // Symmetric for left turn.
    assert!(left_turn.torso_roll < -0.15);
    assert!(left_turn.head_yaw < -0.20);
    assert!(left_turn.steering_wheel_roll < -0.50);
    assert!(left_turn.arm_l_pitch < -0.10 && left_turn.arm_r_pitch > 0.10);
    // Tail sways opposite steering direction.
    assert!(right_turn.tail_yaw < straight.tail_yaw - 0.15);
    assert!(left_turn.tail_yaw > straight.tail_yaw + 0.15);

    // Deeper lean during Tier 1 -> Tier 2 -> Tier 3 drifts + high-frequency vibration.
    let drift_t1 = compute_driver_pose(DriverAnimInput {
        steer: 0.8,
        drift_dir: 1.0,
        drift_tier: 1,
        speed: 40.0,
        race_time: 0.04,
        ..Default::default()
    });
    let drift_t3 = compute_driver_pose(DriverAnimInput {
        steer: 0.8,
        drift_dir: 1.0,
        drift_tier: 3,
        speed: 40.0,
        race_time: 0.04,
        ..Default::default()
    });
    assert!(drift_t1.torso_roll > right_turn.torso_roll);
    assert!(drift_t3.torso_roll > drift_t1.torso_roll);

    // Vibration oscillates across time in Tier 3 drift.
    let mut min_b = f32::INFINITY;
    let mut max_b = f32::NEG_INFINITY;
    for step in 0..20 {
        let p = compute_driver_pose(DriverAnimInput {
            steer: 0.8,
            drift_dir: 1.0,
            drift_tier: 3,
            speed: 40.0,
            race_time: step as f32 * 0.015,
            ..Default::default()
        });
        min_b = min_b.min(p.torso_bounce);
        max_b = max_b.max(p.torso_bounce);
    }
    assert!(max_b - min_b > 0.04, "drift vibration bounce expected, span={}", max_b - min_b);
}

#[test]
fn jump_trick_flourish_raises_fist_pump_twists_torso_and_tilts_head() {
    let base = compute_driver_pose(DriverAnimInput { speed: 35.0, ..Default::default() });
    let trick = compute_driver_pose(DriverAnimInput {
        speed: 35.0,
        airborne: true,
        trick_timer: 0.30,
        ..Default::default()
    });
    assert!(trick.arm_r_pitch > 0.9, "fist pump must raise right arm: {}", trick.arm_r_pitch);
    assert!(trick.arm_l_pitch > base.arm_l_pitch + 0.3);
    assert!(trick.torso_yaw > 0.3, "torso twist expected: {}", trick.torso_yaw);
    assert!(trick.head_pitch < base.head_pitch - 0.15, "joyful upward head tilt expected");
    assert!(trick.head_roll.abs() > 0.2, "playful head roll expected");
}

#[test]
fn boost_kickback_leans_torso_back_and_braces_arms() {
    let cruise = compute_driver_pose(DriverAnimInput { speed: 40.0, ..Default::default() });
    let boost = compute_driver_pose(DriverAnimInput {
        speed: 55.0,
        boost_timer: 1.2,
        ..Default::default()
    });
    assert!(boost.torso_pitch < cruise.torso_pitch - 0.18, "boost must lean torso backward");
    assert!(boost.arm_l_pitch < cruise.arm_l_pitch - 0.08);
    assert!(boost.arm_r_pitch < cruise.arm_r_pitch - 0.08);
    assert!(boost.tail_pitch > cruise.tail_pitch + 0.15);
}

#[test]
fn rear_view_look_back_twists_head_and_shoulders_backward() {
    let look =
        compute_driver_pose(DriverAnimInput { speed: 40.0, look_back: true, ..Default::default() });
    assert!(look.head_yaw.abs() > 1.4, "head must twist far over shoulder: {}", look.head_yaw);
    assert!(look.torso_yaw.abs() > 0.4, "shoulders must twist backward: {}", look.torso_yaw);
    // Total yaw exceeds 2.0 rad (~115°+).
    assert!((look.head_yaw + look.torso_yaw).abs() > 2.0);
}

#[test]
fn item_throw_swings_arm_forward_and_backward_distinctly() {
    let fwd = compute_driver_pose(DriverAnimInput {
        speed: 40.0,
        item_throw_timer: 0.21,
        item_throw_back: false,
        ..Default::default()
    });
    let back = compute_driver_pose(DriverAnimInput {
        speed: 40.0,
        item_throw_timer: 0.21,
        item_throw_back: true,
        ..Default::default()
    });
    assert!(fwd.arm_r_pitch > 0.5, "forward throw lifts throwing arm");
    assert!(fwd.arm_r_yaw < -0.3, "forward throw swings arm across/forward");
    assert!(back.arm_r_yaw > 0.6, "backward throw whips arm behind shoulder");
    assert!(back.torso_yaw > 0.2 && back.head_yaw > 0.3, "backward throw turns over shoulder");
}

#[test]
fn hit_recoil_hunches_forward_shakes_head_and_throws_arms_up() {
    let p_a = compute_driver_pose(DriverAnimInput {
        hit_timer: 0.9,
        race_time: 0.045,
        ..Default::default()
    });
    let p_b = compute_driver_pose(DriverAnimInput {
        hit_timer: 0.9,
        race_time: 0.138,
        ..Default::default()
    });
    assert!(p_a.torso_pitch > 0.30, "hit must hunch torso forward");
    assert!(p_a.arm_l_pitch > 0.9 && p_a.arm_r_pitch > 0.9, "hit must throw both arms up");
    assert!(p_a.arm_l_roll < -0.3 && p_a.arm_r_roll > 0.3, "hit flares arms outward");
    assert!(p_a.head_yaw * p_b.head_yaw < 0.0, "hit must rapidly shake head side-to-side");
}

#[test]
fn finish_celebration_cheers_for_podium_and_slumps_for_fourth_to_eighth() {
    // 1st–3rd: Victory cheer with bouncing torso & alternating fist-pumps.
    let mut saw_l_higher = false;
    let mut saw_r_higher = false;
    let mut max_bounce = 0.0f32;
    for rank in 1..=3 {
        for step in 0..24 {
            let p = compute_driver_pose(DriverAnimInput {
                finished: true,
                rank,
                race_time: step as f32 * 0.05,
                ..Default::default()
            });
            max_bounce = max_bounce.max(p.torso_bounce);
            if p.arm_l_pitch > p.arm_r_pitch + 0.3 {
                saw_l_higher = true;
            }
            if p.arm_r_pitch > p.arm_l_pitch + 0.3 {
                saw_r_higher = true;
            }
            assert!(p.arm_l_pitch > 0.15 && p.arm_r_pitch > 0.15);
        }
    }
    assert!(max_bounce > 0.08, "victory cheer must bounce torso");
    assert!(saw_l_higher && saw_r_higher, "victory cheer must alternate left/right fist-pumps");

    // 4th–8th: Defeat slump with drooped shoulders, lowered arms, slow head shake.
    for rank in 4..=8 {
        let slump_a = compute_driver_pose(DriverAnimInput {
            finished: true,
            rank,
            race_time: 0.5,
            ..Default::default()
        });
        let slump_b = compute_driver_pose(DriverAnimInput {
            finished: true,
            rank,
            race_time: 1.55,
            ..Default::default()
        });
        assert!(slump_a.torso_pitch > 0.25, "defeat slump must droop shoulders forward");
        assert!(slump_a.head_pitch > 0.25, "defeat slump must droop head");
        assert!(slump_a.arm_l_pitch < -0.2 && slump_a.arm_r_pitch < -0.2);
        assert!(slump_a.head_yaw * slump_b.head_yaw < 0.0, "defeat slump shakes head slowly");
    }
}

#[test]
fn damped_driver_anim_state_converges_smoothly_and_handles_nan_inputs() {
    let mut state = DriverAnimState::default();
    let input = DriverAnimInput {
        steer: 1.0,
        drift_dir: 1.0,
        drift_tier: 2,
        speed: 45.0,
        ..Default::default()
    };
    let first = state.update(input, 1.0 / 60.0);
    let target = compute_driver_pose(input);
    // Smoothly moves toward target without snapping in one frame.
    assert!(first.torso_roll > 0.0 && first.torso_roll < target.torso_roll);
    for _ in 0..45 {
        state.update(input, 1.0 / 60.0);
    }
    assert!((state.pose.torso_roll - target.torso_roll).abs() < 0.02);

    // Non-finite inputs stay finite.
    let safe = state.update(
        DriverAnimInput {
            steer: f32::NAN,
            speed: f32::INFINITY,
            race_time: f32::NAN,
            ..Default::default()
        },
        1.0 / 60.0,
    );
    assert!(
        safe.torso_roll.is_finite() && safe.head_yaw.is_finite() && safe.arm_r_pitch.is_finite()
    );
}

#[test]
fn procedural_pivot_rotation_respects_right_up_forward_signs() {
    // Top of head `(0, 1, 0)` leaning right (`roll > 0`) moves toward `+X`.
    let leaned = rotate_proc_point([0.0, 1.0, 0.0], [0.0, 0.0, 0.0], 0.0, 0.0, 0.5);
    assert!(leaned[0] > 0.4 && leaned[1] > 0.8);
    // Nose `(0, 0, 1)` looking right (`yaw > 0`) moves toward `+X`.
    let looked = rotate_proc_point([0.0, 0.0, 1.0], [0.0, 0.0, 0.0], 0.5, 0.0, 0.0);
    assert!(looked[0] > 0.4 && looked[2] > 0.8);
    // Forward hand `(0, 0, 1)` raising arm (`arm_pitch > 0`) moves upward toward `+Y`.
    let raised = rotate_proc_arm([0.0, 0.0, 1.0], [0.0, 0.0, 0.0], 0.8, 0.0, 0.0);
    assert!(raised[1] > 0.6);
}
