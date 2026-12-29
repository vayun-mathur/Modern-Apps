//! Preset 3D poses: joint rotations over the rest skeleton + timing helpers.
//!
//! Split from `avatar.rs` along module lines (repo `rustFileLength` gate).
//! The engine owns the authoritative preset list; the Kotlin gallery mirrors
//! it (`YUU_POSES` — update both).

use glam::Quat;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// Serializable joint rotation (Euler degrees, XYZ order) for one joint.
#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize)]
pub struct JointRotation {
    /// Pitch degrees.
    #[serde(default)]
    pub x: f32,
    /// Yaw degrees.
    #[serde(default)]
    pub y: f32,
    /// Roll degrees.
    #[serde(default)]
    pub z: f32,
}

impl JointRotation {
    /// Identity rotation.
    pub const fn identity() -> Self {
        Self { x: 0.0, y: 0.0, z: 0.0 }
    }

    /// Convert to a quaternion.
    pub fn to_quat(self) -> Quat {
        Quat::from_euler(
            glam::EulerRot::XYZ,
            self.x.to_radians(),
            self.y.to_radians(),
            self.z.to_radians(),
        )
    }
}

/// A named preset pose: per-joint rotations over the rest pose.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct YuuPose {
    /// Stable id (matches the Kotlin `poseId`).
    pub id: String,
    /// Display name.
    pub name: String,
    /// Joint rotations; joints absent from the map stay at rest.
    #[serde(default)]
    pub joints: HashMap<String, JointRotation>,
}

/// Relaxed neutral stance with subtle idle breathing.
pub const POSE_IDLE: &str = "idle";
/// Friendly high wave with the right hand.
pub const POSE_WAVE: &str = "wave";
/// Both arms raised high in celebration.
pub const POSE_CHEER: &str = "cheer";
/// Jaunty peace pose with tilted head.
pub const POSE_PEACE: &str = "peace";
/// Chin resting thoughtfully on the right hand.
pub const POSE_THINK: &str = "think";
/// Playful shoulders-up, open-palms shrug.
pub const POSE_SHRUG: &str = "shrug";
/// Joyful head-back chuckle.
pub const POSE_LAUGH: &str = "laugh";
/// Confident heroic power stance.
pub const POSE_HERO: &str = "hero";

/// Smooth cubic Hermite interpolation on `0..=1` for pose blending.
pub fn smoothstep(t: f32) -> f32 {
    let x = t.clamp(0.0, 1.0);
    x * x * (3.0 - 2.0 * x)
}

/// Periodic eye-blink schedule driven by engine tick time (`false` at `t = 0`).
///
/// Alternates a natural single blink (140 ms) and a playful double-blink (120 ms
/// closed, 120 ms open, 140 ms closed) across an 8.0-second cycle so avatars
/// feel genuinely alive without distracting during fast edits.
pub fn is_blinking_at(time_s: f32) -> bool {
    if !time_s.is_finite() || time_s <= 0.0 {
        return false;
    }
    let cycle = time_s.rem_euclid(8.0);
    (3.80..3.94).contains(&cycle) || (7.50..7.62).contains(&cycle) || (7.74..7.88).contains(&cycle)
}

/// Map legacy v1 pose ids onto the current 8-pose canonical ids.
pub fn normalize_pose_id(id: &str) -> &str {
    match id {
        "cheering" => POSE_CHEER,
        "thinking" => POSE_THINK,
        "thumbs_up" => POSE_HERO,
        other => other,
    }
}

/// Build the 8-pose preset gallery in gallery order.
/// Must stay 100% synced with Kotlin `YUU_POSES` in `YuuPose.kt`.
pub fn preset_poses() -> Vec<YuuPose> {
    vec![
        YuuPose { id: POSE_IDLE.into(), name: "Idle".into(), joints: HashMap::new() },
        YuuPose {
            id: POSE_WAVE.into(),
            name: "Wave".into(),
            joints: HashMap::from([
                ("clavicle_R".into(), JointRotation { x: 0.0, y: 0.0, z: 10.0 }),
                ("upperArm_R".into(), JointRotation { x: -16.0, y: 0.0, z: 136.0 }),
                ("forearm_R".into(), JointRotation { x: -12.0, y: 0.0, z: 22.0 }),
                ("hand_R".into(), JointRotation { x: 0.0, y: -15.0, z: 0.0 }),
                ("upperArm_L".into(), JointRotation { x: 6.0, y: 0.0, z: -12.0 }),
                ("head".into(), JointRotation { x: 0.0, y: -8.0, z: 6.0 }),
            ]),
        },
        YuuPose {
            id: POSE_CHEER.into(),
            name: "Cheer".into(),
            joints: HashMap::from([
                ("chest".into(), JointRotation { x: -5.0, y: 0.0, z: 0.0 }),
                ("clavicle_L".into(), JointRotation { x: 0.0, y: 0.0, z: -12.0 }),
                ("upperArm_L".into(), JointRotation { x: -14.0, y: 0.0, z: -142.0 }),
                ("forearm_L".into(), JointRotation { x: 0.0, y: 0.0, z: -18.0 }),
                ("clavicle_R".into(), JointRotation { x: 0.0, y: 0.0, z: 12.0 }),
                ("upperArm_R".into(), JointRotation { x: -14.0, y: 0.0, z: 142.0 }),
                ("forearm_R".into(), JointRotation { x: 0.0, y: 0.0, z: 18.0 }),
                ("head".into(), JointRotation { x: -8.0, y: 0.0, z: 0.0 }),
            ]),
        },
        YuuPose {
            id: POSE_PEACE.into(),
            name: "Peace".into(),
            joints: HashMap::from([
                ("spine".into(), JointRotation { x: 0.0, y: -8.0, z: 3.0 }),
                ("upperArm_R".into(), JointRotation { x: -50.0, y: 10.0, z: 38.0 }),
                ("forearm_R".into(), JointRotation { x: -72.0, y: 0.0, z: -20.0 }),
                ("hand_R".into(), JointRotation { x: 0.0, y: 12.0, z: -12.0 }),
                ("upperArm_L".into(), JointRotation { x: 8.0, y: 0.0, z: -18.0 }),
                ("forearm_L".into(), JointRotation { x: -20.0, y: 0.0, z: 24.0 }),
                ("head".into(), JointRotation { x: -3.0, y: 10.0, z: -8.0 }),
            ]),
        },
        YuuPose {
            id: POSE_THINK.into(),
            name: "Think".into(),
            joints: HashMap::from([
                ("chest".into(), JointRotation { x: 4.0, y: 6.0, z: 0.0 }),
                ("upperArm_R".into(), JointRotation { x: -42.0, y: 0.0, z: 26.0 }),
                ("forearm_R".into(), JointRotation { x: -92.0, y: 0.0, z: -30.0 }),
                ("hand_R".into(), JointRotation { x: -18.0, y: 0.0, z: 0.0 }),
                ("upperArm_L".into(), JointRotation { x: -18.0, y: 0.0, z: -16.0 }),
                ("forearm_L".into(), JointRotation { x: -55.0, y: 0.0, z: 30.0 }),
                ("head".into(), JointRotation { x: 8.0, y: 12.0, z: -7.0 }),
            ]),
        },
        YuuPose {
            id: POSE_SHRUG.into(),
            name: "Shrug".into(),
            joints: HashMap::from([
                ("clavicle_L".into(), JointRotation { x: 0.0, y: 0.0, z: -16.0 }),
                ("upperArm_L".into(), JointRotation { x: -15.0, y: 0.0, z: -42.0 }),
                ("forearm_L".into(), JointRotation { x: -65.0, y: -25.0, z: -20.0 }),
                ("hand_L".into(), JointRotation { x: 15.0, y: -35.0, z: -15.0 }),
                ("clavicle_R".into(), JointRotation { x: 0.0, y: 0.0, z: 16.0 }),
                ("upperArm_R".into(), JointRotation { x: -15.0, y: 0.0, z: 42.0 }),
                ("forearm_R".into(), JointRotation { x: -65.0, y: 25.0, z: 20.0 }),
                ("hand_R".into(), JointRotation { x: 15.0, y: 35.0, z: 15.0 }),
                ("head".into(), JointRotation { x: -4.0, y: -6.0, z: 10.0 }),
            ]),
        },
        YuuPose {
            id: POSE_LAUGH.into(),
            name: "Laugh".into(),
            joints: HashMap::from([
                ("spine".into(), JointRotation { x: -8.0, y: 0.0, z: 0.0 }),
                ("chest".into(), JointRotation { x: -10.0, y: 0.0, z: 0.0 }),
                ("upperArm_L".into(), JointRotation { x: -24.0, y: 0.0, z: -28.0 }),
                ("forearm_L".into(), JointRotation { x: -68.0, y: 0.0, z: 34.0 }),
                ("upperArm_R".into(), JointRotation { x: -24.0, y: 0.0, z: 28.0 }),
                ("forearm_R".into(), JointRotation { x: -68.0, y: 0.0, z: -34.0 }),
                ("head".into(), JointRotation { x: -14.0, y: 4.0, z: 6.0 }),
            ]),
        },
        YuuPose {
            id: POSE_HERO.into(),
            name: "Hero".into(),
            joints: HashMap::from([
                ("spine".into(), JointRotation { x: -4.0, y: 10.0, z: 0.0 }),
                ("chest".into(), JointRotation { x: -5.0, y: 8.0, z: 0.0 }),
                ("upperArm_L".into(), JointRotation { x: 8.0, y: 0.0, z: -28.0 }),
                ("forearm_L".into(), JointRotation { x: -24.0, y: 0.0, z: 48.0 }),
                ("upperArm_R".into(), JointRotation { x: -54.0, y: 0.0, z: 22.0 }),
                ("forearm_R".into(), JointRotation { x: -48.0, y: 0.0, z: 10.0 }),
                ("hand_R".into(), JointRotation { x: -10.0, y: 0.0, z: -12.0 }),
                ("head".into(), JointRotation { x: -6.0, y: -10.0, z: 0.0 }),
            ]),
        },
    ]
}

/// Find a preset by canonical id or legacy v1 alias.
pub fn preset_by_id(id: &str) -> Option<YuuPose> {
    let canonical = normalize_pose_id(id);
    preset_poses().into_iter().find(|p| p.id == canonical)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::avatar::joint_by_name;

    fn approx(a: f32, b: f32) -> bool {
        (a - b).abs() < 1e-5
    }

    #[test]
    fn identity_rotation_is_identity_quat() {
        assert!(approx(JointRotation::identity().to_quat().length(), 1.0));
        assert_eq!(JointRotation::identity().to_quat(), Quat::IDENTITY);
        assert_eq!(JointRotation::default().to_quat(), Quat::IDENTITY);
    }

    #[test]
    fn axis_rotations_rotate_basis_vectors() {
        let v = JointRotation { x: 90.0, y: 0.0, z: 0.0 }.to_quat() * glam::Vec3::Y;
        assert!(v.distance(glam::Vec3::Z) < 1e-5, "{v:?}");
        let v = JointRotation { x: 0.0, y: 90.0, z: 0.0 }.to_quat() * glam::Vec3::Z;
        assert!(v.distance(glam::Vec3::X) < 1e-5, "{v:?}");
        let v = JointRotation { x: 0.0, y: 0.0, z: 90.0 }.to_quat() * glam::Vec3::X;
        assert!(v.distance(glam::Vec3::Y) < 1e-5, "{v:?}");
    }

    #[test]
    fn smoothstep_and_blink_schedule_behave() {
        assert_eq!(smoothstep(-1.0), 0.0);
        assert_eq!(smoothstep(0.0), 0.0);
        assert!((smoothstep(0.5) - 0.5).abs() < 1e-6);
        assert_eq!(smoothstep(1.0), 1.0);
        assert_eq!(smoothstep(2.0), 1.0);
        assert!(smoothstep(0.25) < 0.25 && smoothstep(0.75) > 0.75);

        assert!(!is_blinking_at(0.0));
        assert!(!is_blinking_at(-1.0));
        assert!(!is_blinking_at(f32::NAN));
        assert!(!is_blinking_at(2.0));
        assert!(is_blinking_at(3.85));
        assert!(is_blinking_at(7.55));
        assert!(!is_blinking_at(7.68));
        assert!(is_blinking_at(7.85));
        assert!(!is_blinking_at(3.98));
        assert!(!is_blinking_at(7.98));
    }

    #[test]
    fn preset_gallery_has_eight_expressive_poses_with_valid_joints() {
        let poses = preset_poses();
        assert_eq!(poses.len(), 8);
        assert_eq!(
            poses.iter().map(|p| p.id.as_str()).collect::<Vec<_>>(),
            vec![
                POSE_IDLE, POSE_WAVE, POSE_CHEER, POSE_PEACE, POSE_THINK, POSE_SHRUG, POSE_LAUGH,
                POSE_HERO
            ]
        );
        let mut ids = std::collections::HashSet::new();
        for p in &poses {
            assert!(ids.insert(p.id.clone()), "duplicate pose id {}", p.id);
            assert!(!p.name.is_empty());
            for (key, rot) in &p.joints {
                assert!(joint_by_name(key).is_some(), "pose {} bad key {key}", p.id);
                assert!(rot.x.is_finite() && rot.y.is_finite() && rot.z.is_finite());
            }
        }
        assert!(poses[0].joints.is_empty(), "idle must be the rest pose");
    }

    #[test]
    fn preset_by_id_handles_canonical_legacy_aliases_and_misses() {
        for id in [
            POSE_IDLE, POSE_WAVE, POSE_CHEER, POSE_PEACE, POSE_THINK, POSE_SHRUG, POSE_LAUGH,
            POSE_HERO,
        ] {
            assert_eq!(preset_by_id(id).expect("known").id, id);
        }
        // Legacy v1 ids still resolve cleanly for saved Yuus.
        assert_eq!(preset_by_id("cheering").expect("legacy cheer").id, POSE_CHEER);
        assert_eq!(preset_by_id("thinking").expect("legacy think").id, POSE_THINK);
        assert_eq!(preset_by_id("thumbs_up").expect("legacy hero").id, POSE_HERO);

        assert!(preset_by_id("").is_none());
        assert!(preset_by_id("WAVE").is_none());
        assert!(preset_by_id("unknown").is_none());
    }

    #[test]
    fn joint_rotation_and_pose_serde_roundtrip() {
        let r: JointRotation = serde_json::from_str("{}").expect("empty");
        assert_eq!((r.x, r.y, r.z), (0.0, 0.0, 0.0));
        let wave = preset_by_id(POSE_WAVE).expect("wave");
        let back: YuuPose =
            serde_json::from_str(&serde_json::to_string(&wave).expect("ser")).expect("de");
        assert_eq!(back.id, wave.id);
        assert_eq!(back.joints.len(), wave.joints.len());
    }
}
