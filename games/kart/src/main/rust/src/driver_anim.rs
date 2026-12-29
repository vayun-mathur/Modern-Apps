//! Physics-driven articulated driver animation system (`DriverAnimPose`).
//!
//! Computes smooth per-frame torso, head, independent left/right arm, steering-wheel,
//! and trailing tail/scarf poses from each racer's live physics state. Applied cleanly
//! to both hierarchical `.glb` driver/kart nodes (`glb_render.rs`) and all 16
//! procedural fallback drivers (`mesh_scrap_drivers*.rs` + `mesh_yuu_driver.rs`).

use std::f32::consts::PI;

/// Live per-racer physics and event inputs driving [`DriverAnimPose`].
#[derive(Debug, Clone, Copy, Default)]
pub struct DriverAnimInput {
    /// Smoothed steering angle in `[-1.0, 1.0]` (left negative, right positive).
    pub steer: f32,
    /// Active drift direction (`-1.0` left, `+1.0` right, `0.0` straight).
    pub drift_dir: f32,
    /// Inward drift chassis slip angle in radians (enhances counter-steer lean).
    pub drift_slip: f32,
    /// Drift mini-turbo tier (`0 = none`, `1 = Blue`, `2 = Orange`, `3 = Purple Ultra`).
    pub drift_tier: u8,
    /// Forward speed in m/s (`0..~70`).
    pub speed: f32,
    /// Remaining speed-boost timer in seconds (`> 0` on Mushroom/Mini-Turbo/Pad/Spin-Boost/Star).
    pub boost_timer: f32,
    /// Damped nose-up boost wheelie pitch in radians.
    pub boost_pitch: f32,
    /// True while airborne off a ramp, bounce pad, glider pad, or speed bump.
    pub airborne: bool,
    /// Remaining jump-trick flourish timer in seconds (`0..=0.6`).
    pub trick_timer: f32,
    /// Remaining hit-recoil / spin-out timer in seconds (`> 0` on shell/banana/lightning hit).
    pub hit_timer: f32,
    /// Remaining item-throw swing timer in seconds (`> 0` right after firing an item).
    pub item_throw_timer: f32,
    /// True when the active item throw was fired backward.
    pub item_throw_back: bool,
    /// True while Rear-View / Look-Back is held.
    pub look_back: bool,
    /// True once this racer has finished the race (or timed battle ended).
    pub finished: bool,
    /// 1-based standing (`1..=8`): `1..=3` triggers victory cheer, `4..=8` triggers defeat slump.
    pub rank: u8,
    /// Elapsed race time in seconds (drives cyclic bounce, vibration, scarf sway, cheers, slumps).
    pub race_time: f32,
}

/// Articulated per-frame driver & steering-wheel pose (angles in radians, offsets in metres).
///
/// Sign conventions (viewer behind kart looking forward):
/// - `torso_roll` / `head_roll`: positive leans RIGHT, negative leans LEFT.
/// - `torso_pitch` / `head_pitch`: positive hunches/tilts FORWARD/DOWN, negative leans BACK/UP.
/// - `torso_yaw` / `head_yaw`: positive turns RIGHT, negative turns LEFT.
/// - `arm_*_pitch`: positive RAISES arm upward (fist-pump / hit / throw), negative LOWERS arm.
/// - `arm_*_yaw`: positive swings RIGHT, negative swings LEFT.
/// - `arm_*_roll`: positive flares RIGHT arm outward, negative flares LEFT arm outward.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct DriverAnimPose {
    /// Torso lateral roll lean (radians).
    pub torso_roll: f32,
    /// Torso fore/aft pitch lean (radians; negative on boost kickback, positive on hit/slump).
    pub torso_pitch: f32,
    /// Torso yaw twist (radians; look-back twist, jump-trick twist, item-throw follow-through).
    pub torso_yaw: f32,
    /// Torso vertical bounce offset (metres; engine rumble, drift vibration, cheer hops).
    pub torso_bounce: f32,

    /// Head yaw turn (radians; looks into turns, twists over shoulder on look-back, shakes on hit).
    pub head_yaw: f32,
    /// Head pitch tilt (radians; lifts on tricks/boost, nods on cheer, droops on slump/hit).
    pub head_pitch: f32,
    /// Head roll tilt (radians; joyful tilt on tricks/drifts/cheers).
    pub head_roll: f32,

    /// Left arm pitch (radians; raises on fist-pump/hit/cheer, tracks wheel while driving).
    pub arm_l_pitch: f32,
    /// Left arm yaw (radians).
    pub arm_l_yaw: f32,
    /// Left arm outward abduction roll (radians).
    pub arm_l_roll: f32,

    /// Right arm pitch (radians; raises on trick/throw/cheer/hit, tracks wheel while driving).
    pub arm_r_pitch: f32,
    /// Right arm yaw (radians; swings forward/back on item throw).
    pub arm_r_yaw: f32,
    /// Right arm outward abduction roll (radians).
    pub arm_r_roll: f32,

    /// Steering wheel rotation around steering column axis (radians).
    pub steering_wheel_roll: f32,

    /// Trailing tail / scarf lateral yaw sway (radians).
    pub tail_yaw: f32,
    /// Trailing tail / scarf vertical pitch flutter (radians).
    pub tail_pitch: f32,
}

/// Persistent per-racer smoothly damped driver animation state.
#[derive(Debug, Clone, Copy, Default)]
pub struct DriverAnimState {
    /// Current smoothed pose emitted to `.glb` and procedural renderers.
    pub pose: DriverAnimPose,
}

impl DriverAnimState {
    /// Step the damped driver animation toward `input` over `dt` seconds and return the new pose.
    pub fn update(&mut self, input: DriverAnimInput, dt: f32) -> DriverAnimPose {
        let target = compute_driver_pose(input);
        let dt = if dt.is_finite() { dt.clamp(0.0, 0.25) } else { 0.0 };
        if dt <= 0.0 {
            return self.pose;
        }
        // Snappier response on impulses (hit, item throw, jump trick) and silky damping on turns.
        let impulse =
            input.hit_timer > 0.0 || input.item_throw_timer > 0.0 || input.trick_timer > 0.0;
        let rate = if impulse { 24.0 } else { 14.0 };
        let k = 1.0 - (-rate * dt).exp();
        let fast_k = 1.0 - (-30.0 * dt).exp();

        let p = &mut self.pose;
        p.torso_roll = lerp(p.torso_roll, target.torso_roll, k);
        p.torso_pitch = lerp(p.torso_pitch, target.torso_pitch, k);
        p.torso_yaw = lerp(p.torso_yaw, target.torso_yaw, k);
        p.torso_bounce = lerp(p.torso_bounce, target.torso_bounce, fast_k);

        p.head_yaw = lerp(p.head_yaw, target.head_yaw, k);
        p.head_pitch = lerp(p.head_pitch, target.head_pitch, k);
        p.head_roll = lerp(p.head_roll, target.head_roll, k);

        p.arm_l_pitch = lerp(p.arm_l_pitch, target.arm_l_pitch, k);
        p.arm_l_yaw = lerp(p.arm_l_yaw, target.arm_l_yaw, k);
        p.arm_l_roll = lerp(p.arm_l_roll, target.arm_l_roll, k);

        p.arm_r_pitch = lerp(p.arm_r_pitch, target.arm_r_pitch, k);
        p.arm_r_yaw = lerp(p.arm_r_yaw, target.arm_r_yaw, k);
        p.arm_r_roll = lerp(p.arm_r_roll, target.arm_r_roll, k);

        p.steering_wheel_roll = lerp(p.steering_wheel_roll, target.steering_wheel_roll, fast_k);
        p.tail_yaw = lerp(p.tail_yaw, target.tail_yaw, k);
        p.tail_pitch = lerp(p.tail_pitch, target.tail_pitch, k);
        self.pose
    }
}

/// Compute the target [`DriverAnimPose`] directly from one frame of [`DriverAnimInput`].
pub fn compute_driver_pose(input: DriverAnimInput) -> DriverAnimPose {
    let steer = sanitize(input.steer).clamp(-1.0, 1.0);
    let drift_dir = sanitize(input.drift_dir).clamp(-1.0, 1.0);
    let speed = sanitize(input.speed).max(0.0);
    let speed_n = (speed / 45.0).clamp(0.0, 1.35);
    let t = sanitize(input.race_time).max(0.0);

    // 1. Finish Celebration (1st-3rd exuberant victory cheer; 4th-8th cute defeat slump).
    if input.finished {
        return compute_finish_pose(input.rank, t);
    }

    // 2. Hit Recoil & Spin-Out (overrides normal driving posture while spinning out).
    if input.hit_timer > 0.0 {
        return compute_hit_recoil_pose(sanitize(input.hit_timer), t, steer);
    }

    // 3. Base Steering & Drift Lean + subtle engine/drift vibration + trailing tail/scarf sway.
    let tier = input.drift_tier.min(3) as f32;
    let slip = sanitize(input.drift_slip).clamp(-0.65, 0.65);
    let drifting = drift_dir.abs() > 0.1 || slip.abs() > 0.08 || tier > 0.0;
    let drift_sign = if drift_dir.abs() > 0.1 {
        drift_dir.signum()
    } else if slip.abs() > 0.08 {
        slip.signum()
    } else {
        steer.signum()
    };
    let drift_lean = if drifting { drift_sign * (0.14 + 0.09 * tier) + slip * 0.22 } else { 0.0 };

    let engine_vib = (t * 24.0).sin() * 0.006 * speed_n.min(1.0);
    let drift_vib =
        if drifting { (t * (30.0 + 7.0 * tier)).sin() * (0.015 + 0.009 * tier) } else { 0.0 };

    let mut pose = DriverAnimPose {
        torso_roll: (steer * 0.24 + drift_lean).clamp(-0.62, 0.62),
        torso_pitch: 0.05 * speed_n.min(1.0),
        torso_yaw: steer * 0.08 + drift_lean * 0.25,
        torso_bounce: engine_vib + drift_vib,

        head_yaw: (steer * 0.34 + drift_lean * 0.28).clamp(-0.75, 0.75),
        head_pitch: -0.04 * speed_n.min(1.0),
        head_roll: (steer * 0.10 + drift_lean * 0.32).clamp(-0.42, 0.42),

        // Arms rotate cleanly with the steering wheel: turning right raises L, lowers R.
        arm_l_pitch: steer * 0.22,
        arm_l_yaw: steer * 0.18,
        arm_l_roll: -steer * 0.08,

        arm_r_pitch: -steer * 0.22,
        arm_r_yaw: steer * 0.18,
        arm_r_roll: -steer * 0.08,

        steering_wheel_roll: steer * 0.74,

        // Trailing tail / scarf whips opposite turns and flutters faster at high speed.
        tail_yaw: -steer * 0.34 - drift_lean * 0.45
            + (t * (7.0 + 9.5 * speed_n)).sin() * (0.09 + 0.16 * speed_n),
        tail_pitch: 0.14 * speed_n
            + if input.airborne { 0.26 } else { 0.0 }
            + (t * 13.5).sin() * 0.07 * speed_n,
    };

    // 4. Boost Kickback: torso leans back + braced forward arms on speed surge & wheelie pitch.
    let boost_t = sanitize(input.boost_timer).max(0.0);
    let b_pitch = sanitize(input.boost_pitch).max(0.0);
    if boost_t > 0.0 || b_pitch > 0.01 {
        let b = (boost_t / 0.30).clamp(0.0, 1.0).max((b_pitch / 0.08).clamp(0.0, 1.0));
        pose.torso_pitch -= 0.26 * b;
        pose.head_pitch -= 0.12 * b;
        pose.arm_l_pitch -= 0.14 * b;
        pose.arm_r_pitch -= 0.14 * b;
        pose.arm_l_roll -= 0.12 * b;
        pose.arm_r_roll += 0.12 * b;
        pose.tail_pitch += 0.22 * b;
    }

    // 5. Rear-View Look-Back: head & upper shoulders twist backward over the shoulder!
    if input.look_back {
        let side = if steer < -0.15 { -1.0 } else { 1.0 };
        pose.torso_yaw = side * 0.56;
        pose.head_yaw = side * 1.72;
        pose.head_roll = -side * 0.14;
        pose.torso_roll *= 0.4;
    }

    // 6. Item Throw: brisk expressive throwing-arm swing forward (or over-shoulder back-throw).
    let throw_t = sanitize(input.item_throw_timer).max(0.0);
    if throw_t > 0.0 {
        let u = (1.0 - throw_t / 0.42).clamp(0.0, 1.0);
        let swing = (u * PI).sin().max(0.35);
        if input.item_throw_back {
            pose.arm_r_pitch = 0.62 * swing;
            pose.arm_r_yaw = 1.05 * swing;
            pose.arm_r_roll = 0.38 * swing;
            pose.torso_yaw += 0.34 * swing;
            pose.head_yaw += 0.48 * swing;
        } else {
            pose.arm_r_pitch = 0.88 * swing;
            pose.arm_r_yaw = -0.58 * swing;
            pose.arm_r_roll = 0.26 * swing;
            pose.torso_yaw -= 0.24 * swing;
            pose.torso_pitch += 0.12 * swing;
        }
    }

    // 7. Jump Trick Flourish: celebratory fist-pump raise + energetic torso twist + joyful head tilt!
    let trick_t = sanitize(input.trick_timer).max(0.0);
    if trick_t > 0.0 {
        let u = (trick_t / 0.60).clamp(0.0, 1.0);
        let env = (u * PI).sin().max(0.45);
        pose.arm_r_pitch = pose.arm_r_pitch.max(0.0) + 1.28 * env;
        pose.arm_r_roll += 0.36 * env;
        pose.arm_l_pitch += 0.56 * env;
        pose.arm_l_roll -= 0.24 * env;
        pose.torso_yaw += 0.44 * env;
        pose.torso_bounce += 0.09 * env;
        pose.head_pitch -= 0.24 * env;
        pose.head_roll += 0.30 * env;
        pose.tail_pitch += 0.25 * env;
    }

    pose
}

fn compute_hit_recoil_pose(hit_timer: f32, t: f32, steer: f32) -> DriverAnimPose {
    let h = (hit_timer / 0.25).clamp(0.35, 1.0);
    let shake = (t * 34.0).sin();
    let rattle = (t * 26.0).cos();
    DriverAnimPose {
        torso_roll: rattle * 0.22 * h,
        torso_pitch: 0.40 * h,
        torso_yaw: shake * 0.26 * h,
        torso_bounce: rattle.abs() * 0.05 * h,

        head_yaw: shake * 0.72 * h,
        head_pitch: 0.28 * h,
        head_roll: -shake * 0.32 * h,

        arm_l_pitch: 1.18 * h,
        arm_l_yaw: -0.35 * h,
        arm_l_roll: -0.58 * h,

        arm_r_pitch: 1.18 * h,
        arm_r_yaw: 0.35 * h,
        arm_r_roll: 0.58 * h,

        steering_wheel_roll: steer * 0.35 + shake * 0.45 * h,
        tail_yaw: -shake * 0.55 * h,
        tail_pitch: 0.35 * h,
    }
}

fn compute_finish_pose(rank: u8, t: f32) -> DriverAnimPose {
    if (1..=3).contains(&rank) {
        // Exuberant podium Victory Cheer: rhythmic bouncing torso, alternating fist-pumps, happy nod!
        let beat = t * 9.0;
        let bounce = beat.sin().abs() * 0.11;
        let l_pump = 0.82 + 0.62 * beat.sin();
        let r_pump = 0.82 + 0.62 * (beat + PI).sin();
        DriverAnimPose {
            torso_roll: (beat * 0.5).sin() * 0.16,
            torso_pitch: -0.10 - bounce * 0.6,
            torso_yaw: (beat * 0.5).cos() * 0.18,
            torso_bounce: bounce,

            head_yaw: (beat * 0.5).sin() * 0.20,
            head_pitch: -0.14 + 0.20 * beat.sin(),
            head_roll: (beat * 0.5).cos() * 0.18,

            arm_l_pitch: l_pump,
            arm_l_yaw: -0.18,
            arm_l_roll: -0.38,

            arm_r_pitch: r_pump,
            arm_r_yaw: 0.18,
            arm_r_roll: 0.38,

            steering_wheel_roll: 0.0,
            tail_yaw: (t * 12.0).sin() * 0.48,
            tail_pitch: 0.28 + bounce * 1.4,
        }
    } else {
        // Cute 4th–8th Defeat Slump: drooped shoulders, lowered arms, slow dejected head shake!
        let slow = t * 3.0;
        DriverAnimPose {
            torso_roll: 0.04 * slow.sin(),
            torso_pitch: 0.36,
            torso_yaw: 0.0,
            torso_bounce: -0.04,

            head_yaw: 0.44 * slow.sin(),
            head_pitch: 0.34,
            head_roll: 0.10 * slow.cos(),

            arm_l_pitch: -0.36,
            arm_l_yaw: 0.08,
            arm_l_roll: 0.10,

            arm_r_pitch: -0.36,
            arm_r_yaw: -0.08,
            arm_r_roll: -0.10,

            steering_wheel_roll: 0.0,
            tail_yaw: 0.10 * slow.sin(),
            tail_pitch: -0.34,
        }
    }
}

/// Rotate a procedural cockpit point `p` around `pivot` using driver-pose angles.
///
/// Procedural cockpit local space uses `+X = right`, `+Y = up`, `+Z = forward`:
/// - `yaw > 0` turns nose (`+Z`) toward `+X` (right)
/// - `pitch > 0` pitches top (`+Y`) toward `+Z` (forward/down hunch)
/// - `roll > 0` leans top (`+Y`) toward `+X` (right lean)
pub(crate) fn rotate_proc_point(
    p: [f32; 3],
    pivot: [f32; 3],
    yaw: f32,
    pitch: f32,
    roll: f32,
) -> [f32; 3] {
    let mut x = p[0] - pivot[0];
    let mut y = p[1] - pivot[1];
    let mut z = p[2] - pivot[2];

    if roll.abs() > 1e-5 {
        let (s, c) = roll.sin_cos();
        let (nx, ny) = (x * c + y * s, -x * s + y * c);
        x = nx;
        y = ny;
    }
    if pitch.abs() > 1e-5 {
        let (s, c) = pitch.sin_cos();
        let (ny, nz) = (y * c - z * s, y * s + z * c);
        y = ny;
        z = nz;
    }
    if yaw.abs() > 1e-5 {
        let (s, c) = yaw.sin_cos();
        let (nx, nz) = (x * c + z * s, -x * s + z * c);
        x = nx;
        z = nz;
    }
    [x + pivot[0], y + pivot[1], z + pivot[2]]
}

/// Rotate a procedural arm point (`+Z` reaches forward toward steering wheel) around shoulder `pivot`.
///
/// - `arm_pitch > 0` raises forward-extended arm (`+Z`) upward toward `+Y`
/// - `arm_yaw > 0` swings forward-extended arm (`+Z`) toward `+X` (right)
/// - `arm_roll` abducts/flares arm outward (`-` for left arm, `+` for right arm)
pub(crate) fn rotate_proc_arm(
    p: [f32; 3],
    pivot: [f32; 3],
    arm_pitch: f32,
    arm_yaw: f32,
    arm_roll: f32,
) -> [f32; 3] {
    // Raising +Z toward +Y is opposite to hunching +Y toward +Z, so negate pitch.
    rotate_proc_point(p, pivot, arm_yaw, -arm_pitch, arm_roll)
}

#[inline]
fn lerp(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}

#[inline]
fn sanitize(v: f32) -> f32 {
    if v.is_finite() {
        v
    } else {
        0.0
    }
}

#[cfg(test)]
#[path = "driver_anim_tests.rs"]
mod tests;
