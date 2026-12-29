//! Continuous Nintendo-style skeletal animations and spring-damped pose transitions.
//!
//! Drives all 8 Yuu preset poses (`idle`, `wave`, `cheer`, `peace`, `think`,
//! `shrug`, `laugh`, `hero`) with smooth, cyclic character motion (breathing,
//! weight shifts, waves, victory hops with squash/stretch, head bobs, and wrist
//! follow-through) plus an overshoot spring ease for lively pose switches.

use crate::avatar::{joint_by_name, Joint, ALL_JOINTS, JOINT_COUNT};
use crate::pose::{
    normalize_pose_id, preset_by_id, JointRotation, POSE_CHEER, POSE_HERO, POSE_LAUGH, POSE_PEACE,
    POSE_SHRUG, POSE_THINK, POSE_WAVE,
};
use glam::{Quat, Vec3};

/// Evaluated per-joint animation frame (additive Euler degrees, local offset,
/// and local squash/stretch scale) over the 13-joint upper-body rig.
#[derive(Clone, Copy, Debug)]
pub struct AnimatedPoseFrame {
    /// Joint rotations in Euler XYZ degrees.
    pub rotations: [JointRotation; JOINT_COUNT],
    /// Additive local translation offsets in metres.
    pub offsets: [Vec3; JOINT_COUNT],
    /// Multiplicative local joint scales (`Vec3::ONE` = neutral).
    pub scales: [Vec3; JOINT_COUNT],
}

impl AnimatedPoseFrame {
    /// Neutral rest frame: zero rotations, zero offsets, unit scales.
    pub fn rest() -> Self {
        Self {
            rotations: [JointRotation::identity(); JOINT_COUNT],
            offsets: [Vec3::ZERO; JOINT_COUNT],
            scales: [Vec3::ONE; JOINT_COUNT],
        }
    }

    fn add_rot(&mut self, joint: Joint, x: f32, y: f32, z: f32) {
        let r = &mut self.rotations[joint as usize];
        r.x += x;
        r.y += y;
        r.z += z;
    }

    fn add_offset(&mut self, joint: Joint, delta: Vec3) {
        self.offsets[joint as usize] += delta;
    }

    fn set_scale(&mut self, joint: Joint, scale: Vec3) {
        self.scales[joint as usize] = scale;
    }
}

/// Spring-damped overshoot ease on `0..=1` for tactile pose-to-pose switches.
///
/// Reaches ~1.06 (subtle 6% Nintendo bounce) around `t ≈ 0.76` before settling
/// cleanly to `1.0` at `t = 1.0`, while staying strictly in `(0, 1)` at `t = 0.5`.
pub fn spring_overshoot_ease(t: f32) -> f32 {
    if !t.is_finite() || t <= 0.0 {
        return 0.0;
    }
    if t >= 1.0 {
        return 1.0;
    }
    const DAMP: f32 = 3.35;
    const OMEGA: f32 = 4.15;
    let eval = |x: f32| -> f32 {
        let env = (-DAMP * x).exp();
        1.0 - env * ((OMEGA * x).cos() + (DAMP / OMEGA) * (OMEGA * x).sin())
    };
    let end_excess = eval(1.0) - 1.0;
    eval(t) - t * t * t * end_excess
}

/// Shortest-arc quaternion spherical interpolation that permits small overshoot
/// (`t > 1.0`) without clamping or producing NaNs.
pub fn slerp_unclamped(a: Quat, b: Quat, t: f32) -> Quat {
    let mut dot = a.dot(b);
    let b = if dot < 0.0 {
        dot = -dot;
        -b
    } else {
        b
    };
    let dot = dot.clamp(-1.0, 1.0);
    let blended = if dot > 0.9995 {
        a * (1.0 - t) + b * t
    } else {
        let theta = dot.acos();
        let sin_t = theta.sin();
        if sin_t.abs() < 1e-6 {
            a * (1.0 - t) + b * t
        } else {
            let w0 = ((1.0 - t) * theta).sin() / sin_t;
            let w1 = (t * theta).sin() / sin_t;
            a * w0 + b * w1
        }
    };
    let len_sq = blended.length_squared();
    if len_sq > 1e-12 && len_sq.is_finite() {
        blended / len_sq.sqrt()
    } else {
        Quat::IDENTITY
    }
}

/// Evaluate ONLY the continuous time-varying animation delta for `pose_id` at
/// `time_s`. Strictly neutral (rest) at `time_s <= 0.0` or non-finite time so
/// static bind-pose and rest-pose invariants stay exact.
pub fn pose_animation_delta(pose_id: &str, time_s: f32) -> AnimatedPoseFrame {
    let mut f = AnimatedPoseFrame::rest();
    if !time_s.is_finite() || time_s <= 0.0 {
        return f;
    }
    let t = time_s;
    let ramp = (t * 8.0).clamp(0.0, 1.0);
    let breath = (t * 2.1).sin();

    match normalize_pose_id(pose_id) {
        POSE_WAVE => {
            // Energetic warm greeting: lean slightly left while right arm waves
            // rhythmically with delayed wrist follow-through and friendly head bob.
            let sway = (t * 2.2).sin();
            let lean = (1.0 - (t * 2.2).cos()) * 0.5;
            let wave = (t * 6.4).sin();
            let wrist_lag = ramp * (t * 6.4 - 0.65).sin();
            f.add_rot(Joint::Root, 0.0, sway * 2.2, 0.0);
            f.add_rot(Joint::Spine, breath * 1.2, 0.0, sway * 3.2 + lean * 2.4);
            f.add_rot(Joint::Chest, breath * 1.0, sway * 2.0, sway * 2.2);
            f.add_offset(Joint::Chest, Vec3::new(0.0, breath * 0.007, 0.0));
            f.add_rot(Joint::ClavicleR, 0.0, 0.0, wave * 3.5);
            f.add_rot(Joint::UpperArmR, wave * 3.0, 0.0, wave * 9.0);
            f.add_rot(Joint::ForearmR, wave * 4.0, 0.0, wave * 22.0);
            f.add_rot(Joint::HandR, 0.0, wave * 7.0, wrist_lag * 18.0);
            f.add_rot(Joint::UpperArmL, breath * 2.0, 0.0, -(t * 3.2).sin() * 4.5);
            f.add_rot(Joint::Head, wave * 4.2, (t * 1.6).sin() * 4.0, (t * 3.2).sin() * 5.2);
        }
        POSE_CHEER => {
            // Joyful rhythmic victory bounces: vertical root hop, squash/stretch
            // via spine/chest, alternating double fist-pumps, ecstatic head tilt.
            let hop = (1.0 - (t * 6.8).cos()) * 0.5; // 0..1 smooth bounce arc (0 at t=0)
            let bounce = (t * 6.8).sin();
            let pump_l = (t * 6.8).sin();
            let pump_r = -pump_l;
            f.add_offset(Joint::Root, Vec3::new(0.0, hop * 0.052, 0.0));
            f.add_rot(Joint::Root, 0.0, (t * 3.4).sin() * 3.0, 0.0);
            let sy = 1.0 + bounce * 0.048;
            let sxz = 1.0 - bounce * 0.032;
            f.set_scale(Joint::Spine, Vec3::new(sxz, sy, sxz));
            f.add_rot(Joint::Spine, -bounce * 3.0, 0.0, (t * 3.4).sin() * 3.5);
            f.add_rot(Joint::Chest, -bounce * 4.5, 0.0, 0.0);
            f.add_offset(Joint::Chest, Vec3::new(0.0, hop * 0.010, 0.0));
            f.add_rot(Joint::ClavicleL, 0.0, 0.0, -hop * 6.0 - pump_l * 4.0);
            f.add_rot(Joint::ClavicleR, 0.0, 0.0, hop * 6.0 + pump_r * 4.0);
            f.add_rot(Joint::UpperArmL, pump_l * 8.0, 0.0, -pump_l * 13.0);
            f.add_rot(Joint::ForearmL, -pump_l * 12.0, 0.0, -pump_l * 6.0);
            f.add_rot(Joint::HandL, 0.0, 0.0, -pump_l * 8.0);
            f.add_rot(Joint::UpperArmR, pump_r * 8.0, 0.0, pump_r * 13.0);
            f.add_rot(Joint::ForearmR, -pump_r * 12.0, 0.0, pump_r * 6.0);
            f.add_rot(Joint::HandR, 0.0, 0.0, pump_r * 8.0);
            f.add_rot(Joint::Head, -hop * 5.0 + bounce * 4.5, 0.0, (t * 3.4).sin() * 6.5);
        }
        POSE_PEACE => {
            // Cool playful groove sway + popped peace hand + confident head tilt.
            let groove = (t * 2.4).sin();
            let pop = (t * 4.8).sin();
            f.add_rot(Joint::Root, 0.0, groove * 3.4, 0.0);
            f.add_rot(Joint::Spine, breath * 1.4, groove * 2.5, groove * 4.2);
            f.add_rot(Joint::Chest, breath * 1.2, groove * 4.5, -groove * 2.0);
            f.add_offset(Joint::Chest, Vec3::new(0.0, breath * 0.008, 0.0));
            f.add_rot(Joint::UpperArmR, pop * 5.0, 0.0, groove * 4.0);
            f.add_rot(Joint::ForearmR, -pop * 5.5, 0.0, pop * 7.5);
            f.add_rot(Joint::HandR, 0.0, groove * 7.5, pop * 11.0);
            f.add_rot(Joint::UpperArmL, breath * 2.0, 0.0, -groove * 5.0);
            f.add_rot(Joint::Head, pop * 3.2, -groove * 4.0, groove * 6.0);
        }
        POSE_THINK => {
            // Expressive pondering: slow side-to-side head tilt, rhythmic chin/wrist
            // finger tap, and calm breathing.
            let ponder = (t * 1.3).sin();
            let tap = (t * 5.2).sin();
            let slow_b = (t * 1.9).sin();
            f.add_rot(Joint::Root, 0.0, (t * 0.85).sin() * 1.8, 0.0);
            f.add_rot(Joint::Spine, slow_b * 1.6, 0.0, ponder * 1.8);
            f.add_offset(Joint::Chest, Vec3::new(0.0, slow_b * 0.008, 0.0));
            f.add_offset(Joint::ClavicleL, Vec3::new(0.0, slow_b * 0.004, 0.0));
            f.add_offset(Joint::ClavicleR, Vec3::new(0.0, slow_b * 0.004, 0.0));
            f.add_rot(Joint::ForearmR, tap * 2.8, 0.0, 0.0);
            f.add_rot(Joint::HandR, tap * 11.0, 0.0, (t * 2.6).sin() * 4.5);
            f.add_rot(Joint::UpperArmL, slow_b * 1.8, 0.0, -ponder * 2.0);
            f.add_rot(Joint::Head, (t * 1.7).sin() * 3.0, (t * 0.85).sin() * 6.5, ponder * 8.5);
        }
        POSE_SHRUG => {
            // Playful comedic shrug: shoulders & open palms bouncing on a beat
            // with a whimsical head tilt.
            let beat = (1.0 - (t * 4.2).cos()) * 0.5;
            let tilt = (t * 2.1).sin();
            let palm = (t * 4.2).sin();
            f.add_rot(Joint::Root, 0.0, tilt * 2.0, 0.0);
            f.add_rot(Joint::Spine, -beat * 2.0, 0.0, tilt * 2.6);
            f.add_offset(Joint::Chest, Vec3::new(0.0, beat * 0.009, 0.0));
            f.add_offset(Joint::ClavicleL, Vec3::new(0.0, beat * 0.022, 0.0));
            f.add_offset(Joint::ClavicleR, Vec3::new(0.0, beat * 0.022, 0.0));
            f.add_rot(Joint::ClavicleL, 0.0, 0.0, -beat * 11.0);
            f.add_rot(Joint::ClavicleR, 0.0, 0.0, beat * 11.0);
            f.add_rot(Joint::UpperArmL, -beat * 4.0, 0.0, -beat * 8.5);
            f.add_rot(Joint::UpperArmR, -beat * 4.0, 0.0, beat * 8.5);
            f.add_rot(Joint::ForearmL, -beat * 7.5, 0.0, -palm * 5.0);
            f.add_rot(Joint::ForearmR, -beat * 7.5, 0.0, palm * 5.0);
            f.add_rot(Joint::HandL, beat * 6.0, -palm * 6.0, -palm * 11.0);
            f.add_rot(Joint::HandR, beat * 6.0, palm * 6.0, palm * 11.0);
            f.add_rot(Joint::Head, -beat * 3.5, tilt * 5.0, tilt * 9.5);
        }
        POSE_LAUGH => {
            // Infectious hearty laugh: rapid rhythmic shoulder/chest chuckle bounce,
            // head bobbing back joyfully, arms tucked and bouncing.
            let chuckle = (t * 11.0).sin();
            let hop = (1.0 - (t * 11.0).cos()) * 0.5;
            f.add_rot(Joint::Root, 0.0, (t * 2.75).sin() * 2.2, 0.0);
            f.add_rot(Joint::Spine, chuckle * 3.5, 0.0, (t * 2.75).sin() * 2.5);
            f.add_rot(Joint::Chest, chuckle * 5.5, 0.0, 0.0);
            f.add_offset(Joint::Chest, Vec3::new(0.0, chuckle * 0.011, 0.0));
            f.add_offset(Joint::ClavicleL, Vec3::new(0.0, hop * 0.014, 0.0));
            f.add_offset(Joint::ClavicleR, Vec3::new(0.0, hop * 0.014, 0.0));
            f.add_rot(Joint::ClavicleL, 0.0, 0.0, -chuckle * 6.5);
            f.add_rot(Joint::ClavicleR, 0.0, 0.0, chuckle * 6.5);
            f.add_rot(Joint::UpperArmL, chuckle * 5.0, 0.0, -chuckle * 4.5);
            f.add_rot(Joint::UpperArmR, chuckle * 5.0, 0.0, chuckle * 4.5);
            f.add_rot(Joint::ForearmL, -chuckle * 7.5, 0.0, 0.0);
            f.add_rot(Joint::ForearmR, -chuckle * 7.5, 0.0, 0.0);
            f.add_rot(Joint::Head, -chuckle * 8.5, 0.0, (t * 2.75).sin() * 5.5);
        }
        POSE_HERO => {
            // Confident arcade-star stance: proud puffed chest, subtle cape-wind
            // sway, and periodic heroic head turn.
            let wind = (t * 1.4).sin();
            let puff = (t * 1.8).sin();
            let puff_lift = (1.0 - (t * 1.8).cos()) * 0.5;
            f.add_rot(Joint::Root, 0.0, wind * 3.4, 0.0);
            f.add_rot(Joint::Spine, -puff * 1.6, wind * 2.0, wind * 2.5);
            f.add_rot(Joint::Chest, -puff * 2.8, wind * 1.8, -wind * 1.2);
            f.add_offset(Joint::Chest, Vec3::new(0.0, puff_lift * 0.006 + puff * 0.006, 0.0));
            f.add_offset(Joint::ClavicleL, Vec3::new(0.0, puff * 0.005, 0.0));
            f.add_offset(Joint::ClavicleR, Vec3::new(0.0, puff * 0.005, 0.0));
            f.add_rot(Joint::UpperArmL, 0.0, 0.0, -puff * 3.5);
            f.add_rot(Joint::UpperArmR, -puff * 3.0, 0.0, puff * 3.5);
            f.add_rot(Joint::HandR, 0.0, 0.0, (t * 3.6).sin() * 4.5);
            f.add_rot(Joint::Head, -puff * 2.5, (t * 0.95).sin() * 11.0, wind * 2.4);
        }
        _ => {
            // `POSE_IDLE` (and unknown fallback): gentle breathing chest rise +
            // subtle weight-shift hip/torso sway + relaxed arm drift + curious head tilt.
            let root_yaw_deg = ((t * 1.2).sin() * 0.02).to_degrees();
            let shift = (t * 0.95).sin();
            let curious_env = (t * 0.45).sin().powi(3);
            let arm_lag = ramp * (t * 2.1 - 0.45).sin();
            f.add_rot(Joint::Root, 0.0, root_yaw_deg, 0.0);
            f.add_rot(Joint::Spine, breath * 1.0, shift * 1.4, shift * 2.2);
            f.add_rot(Joint::Chest, breath * 1.4, -shift * 1.0, -shift * 1.2);
            f.add_offset(Joint::Chest, Vec3::new(0.0, breath * 0.008, 0.0));
            f.add_offset(Joint::ClavicleL, Vec3::new(0.0, breath * 0.004, 0.0));
            f.add_offset(Joint::ClavicleR, Vec3::new(0.0, breath * 0.004, 0.0));
            f.add_rot(Joint::UpperArmL, breath * 2.2, 0.0, -shift * 3.0);
            f.add_rot(Joint::UpperArmR, breath * 2.2, 0.0, shift * 3.0);
            f.add_rot(Joint::ForearmL, arm_lag * 2.2, 0.0, 0.0);
            f.add_rot(Joint::ForearmR, arm_lag * 2.2, 0.0, 0.0);
            f.add_rot(Joint::Head, breath * 1.3, (t * 0.65).sin() * 5.0, curious_env * 8.5);
        }
    }
    f
}

/// Evaluate the full animated pose (base preset joint rotations + continuous
/// motion delta) for any of the 8 canonical poses (or legacy aliases) at `time_s`.
pub fn evaluate_animated_pose(pose_id: &str, time_s: f32) -> AnimatedPoseFrame {
    let mut frame = pose_animation_delta(pose_id, time_s);
    if let Some(base) = preset_by_id(pose_id) {
        for (name, rot) in &base.joints {
            if let Some(joint) = joint_by_name(name) {
                frame.add_rot(joint, rot.x, rot.y, rot.z);
            }
        }
    }
    frame
}

/// Compute a blended animation delta between `from_pose_id` and `to_pose_id` using
/// the spring-overshoot factor `alpha`.
pub(crate) fn blend_deltas(
    from: &AnimatedPoseFrame,
    to: &AnimatedPoseFrame,
    alpha: f32,
) -> ([Quat; JOINT_COUNT], [Vec3; JOINT_COUNT], [Vec3; JOINT_COUNT]) {
    let mut rots = [Quat::IDENTITY; JOINT_COUNT];
    let mut offs = [Vec3::ZERO; JOINT_COUNT];
    let mut scales = [Vec3::ONE; JOINT_COUNT];
    for joint in ALL_JOINTS {
        let i = joint as usize;
        rots[i] = slerp_unclamped(from.rotations[i].to_quat(), to.rotations[i].to_quat(), alpha);
        offs[i] = from.offsets[i] + (to.offsets[i] - from.offsets[i]) * alpha;
        scales[i] = from.scales[i] + (to.scales[i] - from.scales[i]) * alpha;
    }
    (rots, offs, scales)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::pose::preset_poses;

    #[test]
    fn spring_overshoot_ease_starts_at_zero_overshoots_near_six_percent_and_settles_at_one() {
        assert_eq!(spring_overshoot_ease(-0.5), 0.0);
        assert_eq!(spring_overshoot_ease(0.0), 0.0);
        assert_eq!(spring_overshoot_ease(f32::NAN), 0.0);
        assert_eq!(spring_overshoot_ease(1.0), 1.0);
        assert_eq!(spring_overshoot_ease(2.0), 1.0);

        let mid = spring_overshoot_ease(0.5);
        assert!(mid > 0.5 && mid < 1.0, "t=0.5 must stay strictly inside (0,1), got {mid}");

        let mut peak = 0.0f32;
        for step in 1..100 {
            let v = spring_overshoot_ease(step as f32 / 100.0);
            assert!(v.is_finite());
            peak = peak.max(v);
        }
        assert!((1.04..=1.09).contains(&peak), "expected ~6% Nintendo overshoot peak, got {peak}");
    }

    #[test]
    fn slerp_unclamped_overshoots_smoothly_along_shortest_arc() {
        let a = Quat::IDENTITY;
        let b = Quat::from_rotation_z(90.0f32.to_radians());
        let over = slerp_unclamped(a, b, 1.06);
        let (_, angle) = over.to_axis_angle();
        assert!(
            (angle.to_degrees() - 95.4).abs() < 0.5,
            "1.06 overshoot of 90 deg should reach ~95.4 deg, got {}",
            angle.to_degrees()
        );
        // Same quaternion stays exact under overshoot.
        assert!((slerp_unclamped(b, b, 1.06).dot(b)).abs() > 0.9999);
    }

    #[test]
    fn all_eight_poses_have_continuous_nonzero_motion_over_time() {
        let poses = preset_poses();
        assert_eq!(poses.len(), 8);
        for pose in &poses {
            let f0 = evaluate_animated_pose(&pose.id, 0.0);
            let mut max_rot_delta = 0.0f32;
            let mut max_off_delta = 0.0f32;
            for step in 1..=24 {
                let t = step as f32 * 0.15;
                let ft = evaluate_animated_pose(&pose.id, t);
                for j in 0..JOINT_COUNT {
                    let dr = (ft.rotations[j].x - f0.rotations[j].x).abs()
                        + (ft.rotations[j].y - f0.rotations[j].y).abs()
                        + (ft.rotations[j].z - f0.rotations[j].z).abs();
                    max_rot_delta = max_rot_delta.max(dr);
                    max_off_delta = max_off_delta.max((ft.offsets[j] - f0.offsets[j]).length());
                    assert!(ft.rotations[j].x.is_finite());
                    assert!(ft.offsets[j].is_finite());
                    assert!(ft.scales[j].is_finite() && ft.scales[j].min_element() > 0.5);
                }
            }
            assert!(
                max_rot_delta > 3.0,
                "pose {} must animate meaningfully over time, got max rot delta {max_rot_delta}",
                pose.id
            );
            assert!(
                max_off_delta > 0.002,
                "pose {} must include breathing/bounce offset motion, got {max_off_delta}",
                pose.id
            );
        }
    }

    #[test]
    fn cheer_includes_vertical_hop_and_spine_squash_stretch() {
        let mut max_hop = 0.0f32;
        let mut max_stretch = 1.0f32;
        let mut min_squash = 1.0f32;
        for step in 0..40 {
            let f = evaluate_animated_pose(POSE_CHEER, step as f32 * 0.05);
            max_hop = max_hop.max(f.offsets[Joint::Root as usize].y);
            max_stretch = max_stretch.max(f.scales[Joint::Spine as usize].y);
            min_squash = min_squash.min(f.scales[Joint::Spine as usize].y);
        }
        assert!(max_hop > 0.04, "cheer must hop vertically, got {max_hop}");
        assert!(
            max_stretch > 1.03 && min_squash < 0.97,
            "cheer squash/stretch: {min_squash}..{max_stretch}"
        );
    }
}
