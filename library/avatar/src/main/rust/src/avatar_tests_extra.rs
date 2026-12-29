//! Additional coverage tests for `avatar.rs` (name round-trip, skeleton
//! consistency, bone-matrix invariants). Split out of `avatar.rs` to keep
//! that file under the 500-line Rust limit; module path
//! `avatar::tests_extra` is unchanged.
use super::*;
use crate::pose::{preset_by_id, JointRotation, YuuPose};
use crate::traits::YuuTraits;
use std::collections::HashMap;

fn idle() -> YuuPose {
    YuuPose { id: "idle".into(), name: "Idle".into(), joints: HashMap::new() }
}

// `MAX_BONES >= JOINT_COUNT` relates two consts: it is an
// invariant guard that fires if either is retuned, so the
// constant assertion is intentional.
#[allow(clippy::assertions_on_constants)]
#[test]
fn name_roundtrip_and_discriminants_match_ubo_order() {
    for (i, joint) in ALL_JOINTS.iter().copied().enumerate() {
        assert_eq!(joint as usize, i, "UBO discriminant drifted for {joint:?}");
        assert_eq!(joint_by_name(joint_name(joint)), Some(joint));
    }
    assert_eq!(JOINT_COUNT, 13);
    assert_eq!(ALL_JOINTS.len(), JOINT_COUNT);
    assert!(MAX_BONES >= JOINT_COUNT);
    for bad in ["", "Head", "head ", "clavicle_l", "unknown"] {
        assert_eq!(joint_by_name(bad), None, "{bad:?}");
    }
}

#[test]
fn parent_children_are_mutually_consistent() {
    let mut edges = 0;
    for joint in ALL_JOINTS {
        for child in children_of(joint) {
            assert_eq!(parent_of(*child), Some(joint), "{child:?}");
            edges += 1;
        }
        if let Some(parent) = parent_of(joint) {
            assert!(children_of(parent).contains(&joint), "{joint:?}");
        }
    }
    assert_eq!(edges, JOINT_COUNT - 1, "skeleton must be a single tree");
    assert_eq!(parent_of(Joint::Root), None);
    assert!(children_of(Joint::Head).is_empty());
    assert!(children_of(Joint::HandL).is_empty() && children_of(Joint::HandR).is_empty());
    assert_eq!(children_of(Joint::Chest), &[Joint::Neck, Joint::ClavicleL, Joint::ClavicleR]);
}

#[test]
fn rest_offsets_are_mirror_symmetric_and_form_chains() {
    assert_eq!(rest_offset(Joint::Root), Vec3::ZERO);
    for (l, r) in [
        (Joint::ClavicleL, Joint::ClavicleR),
        (Joint::UpperArmL, Joint::UpperArmR),
        (Joint::ForearmL, Joint::ForearmR),
        (Joint::HandL, Joint::HandR),
    ] {
        let (a, b) = (rest_offset(l), rest_offset(r));
        assert_eq!(a.x, -b.x, "{l:?}/{r:?} x must mirror");
        assert_eq!((a.y, a.z), (b.y, b.z));
    }
    // Head chain accumulates upward; arms hang downward from the clavicles.
    let torso_y: f32 = [Joint::Spine, Joint::Chest, Joint::Neck, Joint::Head]
        .iter()
        .map(|j| rest_offset(*j).y)
        .sum();
    assert!((torso_y - 1.19).abs() < 1e-6, "head joint rest height {torso_y}");
    assert!(rest_offset(Joint::ForearmL).y < 0.0 && rest_offset(Joint::HandR).y < 0.0);
}

#[test]
fn bones_beyond_joint_count_are_identity_and_all_finite() {
    for pose_id in ["idle", "wave", "cheer", "peace", "think", "shrug", "laugh", "hero"] {
        let pose = preset_by_id(pose_id).expect("preset");
        let bones = compute_bone_matrices(&YuuTraits::default(), &pose, 0.37);
        for (i, m) in bones.iter().enumerate() {
            assert!(m.to_cols_array().iter().all(|v| v.is_finite()), "{pose_id} bone {i}");
            if i >= JOINT_COUNT {
                assert_eq!(*m, Mat4::IDENTITY, "padding bone {i} must stay identity");
            }
        }
    }
}

#[test]
fn pose_blending_interpolates_smoothly_between_poses() {
    let traits = YuuTraits::default();
    let idle_pose = preset_by_id("idle").expect("idle");
    let wave_pose = preset_by_id("wave").expect("wave");
    let hand_pt = Vec3::new(0.31, 0.34, 0.0);
    let y_start = compute_blended_bone_matrices(&traits, &idle_pose, &wave_pose, 0.0, 0.0)
        [Joint::HandR as usize]
        .transform_point3(hand_pt)
        .y;
    let y_mid = compute_blended_bone_matrices(&traits, &idle_pose, &wave_pose, 0.5, 0.0)
        [Joint::HandR as usize]
        .transform_point3(hand_pt)
        .y;
    let y_end = compute_blended_bone_matrices(&traits, &idle_pose, &wave_pose, 1.0, 0.0)
        [Joint::HandR as usize]
        .transform_point3(hand_pt)
        .y;
    assert!(y_mid > y_start && y_mid < y_end, "mid {y_mid} must sit between {y_start}..{y_end}");
}

#[test]
fn idle_breathing_gently_lifts_chest_over_time() {
    let traits = YuuTraits::default();
    let pose = idle();
    let chest_pt = Vec3::new(0.0, 0.82, 0.0);
    let y0 = compute_bone_matrices(&traits, &pose, 0.0)[Joint::Chest as usize]
        .transform_point3(chest_pt)
        .y;
    let t_peak = std::f32::consts::FRAC_PI_2 / 2.1;
    let y_peak = compute_bone_matrices(&traits, &pose, t_peak)[Joint::Chest as usize]
        .transform_point3(chest_pt)
        .y;
    assert!(y_peak > y0 + 0.004 && y_peak < y0 + 0.02, "breathing lift {y0} -> {y_peak}");
}

#[test]
fn compute_is_deterministic_and_unknown_pose_joints_are_ignored() {
    let mut pose = idle();
    pose.joints.insert("not_a_joint".into(), JointRotation { x: 45.0, y: 0.0, z: 0.0 });
    pose.joints.insert("head".into(), JointRotation { x: 0.0, y: 30.0, z: 0.0 });
    let a = compute_bone_matrices(&YuuTraits::default(), &pose, 0.0);
    let b = compute_bone_matrices(&YuuTraits::default(), &pose, 0.0);
    assert_eq!(a, b);
    // Head rotation actually moves the head bone vs idle.
    let plain = compute_bone_matrices(&YuuTraits::default(), &idle(), 0.0);
    assert_ne!(a[Joint::Head as usize], plain[Joint::Head as usize]);
}

#[test]
fn taller_traits_raise_and_heavier_traits_widen_skinning() {
    let short = YuuTraits { body_height: 0.0, ..Default::default() };
    let tall = YuuTraits { body_height: 1.0, ..Default::default() };
    let head_pt = Vec3::new(0.0, 1.28, 0.0);
    let y = |t: &YuuTraits| {
        compute_bone_matrices(t, &idle(), 0.0)[Joint::Head as usize].transform_point3(head_pt).y
    };
    assert!(y(&tall) > y(&short) + 0.05, "tall {} vs short {}", y(&tall), y(&short));
    let lean = YuuTraits { body_weight: 0.0, ..Default::default() };
    let heavy = YuuTraits { body_weight: 1.0, ..Default::default() };
    let hand_pt = Vec3::new(0.31, 0.34, 0.0);
    let x = |t: &YuuTraits| {
        compute_bone_matrices(t, &idle(), 0.0)[Joint::HandR as usize]
            .transform_point3(hand_pt)
            .x
            .abs()
    };
    assert!(x(&heavy) > x(&lean), "heavy {} vs lean {}", x(&heavy), x(&lean));
}

#[test]
fn head_scale_applies_and_idle_sway_is_small_and_periodic_in_effect() {
    let wide = YuuTraits { face_shape: 7, ..Default::default() };
    let bones = compute_bone_matrices(&wide, &idle(), 0.0);
    let p = bones[Joint::Head as usize].transform_point3(Vec3::new(0.1, 1.28, 0.0));
    // Head-local +x point is scaled by head_scale().x = 1.12 about the head origin.
    assert!(p.x > 0.1, "scaled head point {p:?}");
    // Sway at t=0 is zero; a quarter period later the root bone has rotated
    // but a point on the rotation axis (origin) stays put.
    let t_quarter = std::f32::consts::FRAC_PI_2 / 1.2;
    let swayed = compute_bone_matrices(&YuuTraits::default(), &idle(), t_quarter);
    let origin = swayed[Joint::Root as usize].transform_point3(Vec3::ZERO);
    assert!(origin.length() < 1e-5);
    let off_axis = swayed[Joint::Root as usize].transform_point3(Vec3::new(1.0, 0.0, 0.0));
    assert!((off_axis - Vec3::new(1.0, 0.0, 0.0)).length() > 1e-4, "sway must rotate");
    assert!((off_axis - Vec3::new(1.0, 0.0, 0.0)).length() < 0.05, "sway must stay gentle");
}

#[test]
fn all_eight_poses_animate_continuously_with_bounded_joints() {
    let traits = YuuTraits::default();
    let sample_pts = [
        (Joint::Head, Vec3::new(0.0, 1.22, 0.12)),
        (Joint::HandR, Vec3::new(0.288, 0.455, 0.0)),
        (Joint::HandL, Vec3::new(-0.288, 0.455, 0.0)),
        (Joint::Chest, Vec3::new(0.0, 0.83, 0.10)),
    ];
    for pose_id in ["idle", "wave", "cheer", "peace", "think", "shrug", "laugh", "hero"] {
        let pose = preset_by_id(pose_id).expect("preset");
        let b0 = compute_bone_matrices(&traits, &pose, 0.0);
        let mut max_disp = 0.0f32;
        for step in 1..=20 {
            let t = step as f32 * 0.16;
            let bt = compute_bone_matrices(&traits, &pose, t);
            for (joint, pt) in sample_pts {
                let p0 = b0[joint as usize].transform_point3(pt);
                let pt_now = bt[joint as usize].transform_point3(pt);
                assert!(pt_now.is_finite(), "{pose_id} {joint:?} non-finite at t={t}");
                assert!(
                    pt_now.length() < 3.0,
                    "{pose_id} {joint:?} out of spatial bounds at t={t}: {pt_now:?}"
                );
                max_disp = max_disp.max(p0.distance(pt_now));
            }
        }
        assert!(
            max_disp > 0.008,
            "pose {pose_id} must exhibit continuous bone motion over time, max_disp={max_disp}"
        );
    }
}

#[test]
fn pose_transition_exhibits_spring_overshoot_and_settles() {
    let traits = YuuTraits::default();
    let idle_pose = preset_by_id("idle").expect("idle");
    let cheer_pose = preset_by_id("cheer").expect("cheer");
    let hand_pt = Vec3::new(0.288, 0.455, 0.0);

    let y_start = compute_blended_bone_matrices(&traits, &idle_pose, &cheer_pose, 0.0, 0.0)
        [Joint::HandR as usize]
        .transform_point3(hand_pt)
        .y;
    let y_over = compute_blended_bone_matrices(&traits, &idle_pose, &cheer_pose, 0.76, 0.0)
        [Joint::HandR as usize]
        .transform_point3(hand_pt)
        .y;
    let y_end = compute_blended_bone_matrices(&traits, &idle_pose, &cheer_pose, 1.0, 0.0)
        [Joint::HandR as usize]
        .transform_point3(hand_pt)
        .y;
    assert!(y_end > y_start + 0.3, "cheer lifts hand: {y_start} -> {y_end}");
    assert!(
        (y_over - y_end).abs() > 0.001,
        "t=0.76 spring overshoot must differ from settled t=1.0 ({y_over} vs {y_end})"
    );
}
