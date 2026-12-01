//! Tests for `avatar.rs` (skeleton, trait mapping, forward kinematics).
//! Split out of `avatar.rs` to keep that file under the 500-line Rust limit;
//! module path `avatar::tests` is unchanged.
use super::*;
use crate::pose::YuuPose;
use crate::traits::YuuTraits;
use std::collections::HashMap;

#[test]
fn skeleton_order_is_topological() {
    for (i, joint) in ALL_JOINTS.iter().copied().enumerate() {
        if let Some(p) = parent_of(joint) {
            let pi = ALL_JOINTS.iter().position(|j| *j == p).unwrap();
            assert!(pi < i);
        }
    }
}

#[test]
fn idle_pose_is_identity_at_origin() {
    let traits = YuuTraits::default();
    let pose = YuuPose { id: "idle".into(), name: "Idle".into(), joints: HashMap::new() };
    let bones = compute_bone_matrices(&traits, &pose, 0.0);
    // Root stays at origin (sway is ~0 at t=0).
    let t = bones[Joint::Root as usize].transform_point3(glam::Vec3::ZERO);
    assert!(t.length() < 1e-5);
}

#[test]
fn idle_bones_hold_model_space_points() {
    // Regression: bone matrices must include the inverse bind pose, so an
    // idle skeleton leaves model-space vertices where authored. (Without
    // it, every part renders double-transformed — scattered/exploded.)
    let traits = YuuTraits::default();
    let pose = YuuPose { id: "idle".into(), name: "Idle".into(), joints: HashMap::new() };
    let bones = compute_bone_matrices(&traits, &pose, 0.0);
    // Head-center vertex (bound fully to head) must stay at its authored
    // position under the idle pose.
    let head_m = bones[Joint::Head as usize];
    let p = head_m.transform_point3(glam::Vec3::new(0.0, 1.28, 0.0));
    assert!((p - glam::Vec3::new(0.0, 1.28, 0.0)).length() < 1e-3, "head drifted to {p:?}");
    // Hand-center vertex (bound fully to hand) likewise.
    let hand_m = bones[Joint::HandR as usize];
    let q = hand_m.transform_point3(glam::Vec3::new(0.31, 0.34, 0.0));
    assert!((q - glam::Vec3::new(0.31, 0.34, 0.0)).length() < 1e-3, "hand drifted to {q:?}");
}

#[test]
fn traits_parse_leniently() {
    let t = YuuTraits::from_config_json("{}");
    assert_eq!(t.body_height, 0.5);
    let bad = YuuTraits::from_config_json("not json");
    assert_eq!(bad.body_height, 0.5);
}

#[test]
fn traits_parse_kotlin_camel_case() {
    // Regression: Kotlin emits camelCase keys (YuuFaceConfig.encode()).
    // Before the alias bridge these all silently defaulted, so no slider
    // or selection ever reached the engine.
    let json = r#"{"faceShape":5,"skinTone":4293457546,"bodyHeight":0.8,"bodyWeight":0.2,"hairStyle":3,"hairColor":4284510252}"#;
    let t = YuuTraits::from_config_json(json);
    assert_eq!(t.face_shape, 5);
    assert_eq!(t.skin_tone, 4293457546);
    assert!((t.body_height - 0.8).abs() < 1e-6);
    assert!((t.body_weight - 0.2).abs() < 1e-6);
    assert_eq!(t.hair_style, 3);
    assert_eq!(t.hair_color, 4284510252);
}

#[test]
fn traits_parse_full_kotlin_config() {
    // Full 29-field Kotlin-shaped fixture: every field must parse (no
    // silent drops), and the bone-driving subset must affect matrices.
    let json = r#"{"faceShape":2,"skinTone":4293457546,"earSize":0.7,"bodyHeight":0.8,"bodyWeight":0.2,"hairStyle":3,"hairColor":4284510252,"eyeStyle":4,"eyeColor":4284510253,"eyeSize":0.6,"eyeSpacing":0.4,"eyeHeight":0.7,"eyeRotation":0.3,"browStyle":2,"browColor":4284510254,"browHeight":0.6,"browRotation":0.4,"noseStyle":3,"noseHeight":0.8,"mouthStyle":5,"mouthColor":4284510255,"mouthSize":0.7,"mouthHeight":0.3,"glassesStyle":2,"beardStyle":1,"moleStyle":1,"wrinkleStyle":2,"blushStyle":1,"poseId":"wave"}"#;
    let t = YuuTraits::from_config_json(json);
    assert_eq!(t.face_shape, 2);
    assert_eq!(t.skin_tone, 4293457546);
    assert!((t.ear_size - 0.7).abs() < 1e-6);
    assert!((t.body_height - 0.8).abs() < 1e-6);
    assert!((t.body_weight - 0.2).abs() < 1e-6);
    assert_eq!(t.hair_style, 3);
    assert_eq!(t.hair_color, 4284510252);
    assert_eq!(t.eye_style, 4);
    assert_eq!(t.eye_color, 4284510253);
    assert!((t.eye_size - 0.6).abs() < 1e-6);
    assert!((t.eye_spacing - 0.4).abs() < 1e-6);
    assert!((t.eye_height - 0.7).abs() < 1e-6);
    assert!((t.eye_rotation - 0.3).abs() < 1e-6);
    assert_eq!(t.brow_style, 2);
    assert_eq!(t.brow_color, 4284510254);
    assert!((t.brow_height - 0.6).abs() < 1e-6);
    assert!((t.brow_rotation - 0.4).abs() < 1e-6);
    assert_eq!(t.nose_style, 3);
    assert!((t.nose_height - 0.8).abs() < 1e-6);
    assert_eq!(t.mouth_style, 5);
    assert_eq!(t.mouth_color, 4284510255);
    assert!((t.mouth_size - 0.7).abs() < 1e-6);
    assert!((t.mouth_height - 0.3).abs() < 1e-6);
    assert_eq!(t.glasses_style, 2);
    assert_eq!(t.beard_style, 1);
    assert_eq!(t.mole_style, 1);
    assert_eq!(t.wrinkle_style, 2);
    assert_eq!(t.blush_style, 1);
    assert_eq!(t.pose_id.as_deref(), Some("wave"));
    // Bone-driving subset spot-check: bodyHeight 0.8 → taller spine.
    assert!((t.height_scale() - 1.06).abs() < 1e-6);
    assert!((t.weight_scale() - 0.91).abs() < 1e-6);
}
