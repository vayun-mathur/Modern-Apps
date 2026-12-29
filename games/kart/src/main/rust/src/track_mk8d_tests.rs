//! Comprehensive tests for MK8D track pacing, zero-overlap sequential 3-part
//! Point-to-Point courses, branching SplitBranch road forks, and Lap-Evolving circuits.

use crate::items::{Shell, ShellKind};
use crate::items_sim::tick_shells_full;
use crate::mesh::build_track_mesh_for;
use crate::mesh_splits::build_dynamic_lap_visuals;
use crate::physics::{DriveInput, KartBody, SpeedClass};
use crate::race::{Race, RACE_LAPS};
use crate::track::{self, TrackTopology, TRACK_COUNT};

#[test]
fn all_16_tracks_hit_mk8d_150cc_race_duration_and_archetype_mix() {
    let mut p2p_count = 0usize;
    let mut evolving_count = 0usize;
    let mut split_count = 0usize;
    let mut split_circuits = 0usize;
    let mut split_p2p = 0usize;

    for id in 0..TRACK_COUNT {
        let t = track::track_by_id(id);
        let secs = t.estimated_150cc_race_secs();
        let mesh = build_track_mesh_for(&t);
        println!(
            "Track {:02} {:<22} {:<24} len={:6.1}m  150cc={:5.1}s  splits={}  verts={}",
            id,
            t.name,
            t.archetype().label(),
            t.length,
            secs,
            t.splits.len(),
            mesh.len()
        );
        assert!(
            (95.0..=145.0).contains(&secs),
            "track {id} ({}) 150cc duration {secs:.1}s must be inside 95..=145s",
            t.name
        );
        assert!(mesh.len() < 180_000, "track {id} ({}) verts={} over cap", t.name, mesh.len());

        if t.topology == TrackTopology::PointToPoint {
            p2p_count += 1;
            assert!(t.section_biomes.is_some(), "P2P track {id} needs 3 distinct section biomes");
            if !t.splits.is_empty() {
                split_p2p += 1;
            }
        } else if !t.splits.is_empty() {
            split_circuits += 1;
        }
        if t.lap_variant.evolving {
            evolving_count += 1;
        }
        if !t.splits.is_empty() {
            split_count += 1;
        }
    }

    assert!(p2p_count >= 6, "expected >=6 Point-to-Point tracks, got {p2p_count}");
    assert!(evolving_count >= 5, "expected >=5 Lap-Evolving circuits, got {evolving_count}");
    assert!(split_count >= 8, "expected >=8 tracks with SplitBranch forks, got {split_count}");
    assert!(split_circuits >= 4 && split_p2p >= 4, "splits must span both circuits & P2P");
}

#[test]
fn point_to_point_courses_have_zero_overlap_and_distinct_section_biomes() {
    for id in 0..TRACK_COUNT {
        let t = track::track_by_id(id);
        // Sample 180 points along the spline and ensure non-adjacent segments never overlap.
        let samples = 180usize;
        let pts: Vec<_> = (0..samples)
            .map(|i| t.point_at(t.length * (i as f32 / (samples - 1) as f32)))
            .collect();
        for i in 0..samples {
            for j in (i + 1)..samples {
                let s_i = t.length * (i as f32 / (samples - 1) as f32);
                let s_j = t.length * (j as f32 / (samples - 1) as f32);
                let arc_gap = t.signed_delta_s(s_i, s_j).abs();
                if arc_gap < 180.0 {
                    continue;
                }
                let dist = (pts[i].x - pts[j].x).hypot(pts[i].z - pts[j].z);
                assert!(
                    dist > 38.0,
                    "track {id} ({}) self-overlap: s={s_i:.0} & s={s_j:.0} only {dist:.1}m apart",
                    t.name
                );
            }
        }
        if t.is_point_to_point() {
            let b0 = t.biome_at(t.length * 0.15);
            let b1 = t.biome_at(t.length * 0.50);
            let b2 = t.biome_at(t.length * 0.85);
            assert_ne!(b0.asphalt, b1.asphalt, "track {id} sec 1 & 2 biomes must differ");
            assert_ne!(b1.asphalt, b2.asphalt, "track {id} sec 2 & 3 biomes must differ");
        }
    }
}

#[test]
fn point_to_point_advances_lap_1_to_2_to_3_to_finish_with_zero_wraparound() {
    let track = track::track_by_id(15); // Prism Rainbow (Point-to-Point)
    assert!(track.is_point_to_point());
    let mut k = KartBody::spawn_on(&track, 10.0, 0.0);
    assert_eq!(k.lap, 0);

    // Reversing at the start line must NEVER wrap to track.length!
    k.yaw = track::tangent_yaw(&track.point_at(10.0)) + std::f32::consts::PI;
    k.speed = 35.0;
    for _ in 0..40 {
        k.tick_on(
            &track,
            SpeedClass::Cc150,
            &DriveInput { throttle: 1.0, ..Default::default() },
            1.0 / 60.0,
        );
    }
    assert!(k.track_s < 50.0, "reversing at start must clamp near 0, got {}", k.track_s);
    assert_eq!(k.lap, 0);

    // Now drive forward smoothly across the entire open course from Start to Finish!
    let mut k = KartBody::spawn_on(&track, 10.0, 0.0);
    let mut saw_lap1 = false;
    let mut saw_lap2 = false;
    let mut saw_finish = false;
    let mut prev_s = k.track_s;
    for _ in 0..9000 {
        let ahead = track.point_at(track.advance(k.track_s, 18.0));
        let desired = (ahead.x - k.x).atan2(-(ahead.z - k.z));
        let err = track::wrap_angle(desired - k.yaw);
        let inp = DriveInput {
            throttle: 1.0,
            steering: (err * 1.8).clamp(-1.0, 1.0),
            ..Default::default()
        };
        k.tick_on(&track, SpeedClass::Cc150, &inp, 1.0 / 60.0);
        assert!(
            k.track_s + 5.0 >= prev_s,
            "P2P track_s must never wrap backward: {prev_s} -> {}",
            k.track_s
        );
        prev_s = k.track_s;
        if k.lap == 1 {
            saw_lap1 = true;
        } else if k.lap == 2 {
            saw_lap2 = true;
        } else if k.lap >= RACE_LAPS {
            saw_finish = true;
            break;
        }
    }
    assert!(saw_lap1, "must cross s = L/3 into Lap 2/3");
    assert!(saw_lap2, "must cross s = 2L/3 into Lap 3/3");
    assert!(saw_finish, "must cross s = L to Finish (lap == 3)");
    assert!(k.track_s > track.length * 0.98, "finished kart stays at finish line, no wrap-around");
}

#[test]
fn split_branch_physics_keeps_asphalt_continuous_elevation_and_branch_boost() {
    let track = track::track_by_id(7); // Emerald Valley (elevated split branch +7m)
    let branch = track.splits[0];
    assert!(branch.elev_offset > 4.0);
    assert!(branch.has_boost);

    // Sample smoothly across the entire branch from entry u=0 to exit u=1.
    let mut prev_y = track.point_at(branch.start_s).y;
    let mut peak_elev_gain = 0.0f32;
    let mut saw_branch_boost = false;
    let steps = 80usize;
    for i in 0..=steps {
        let u = i as f32 / steps as f32;
        let s = branch.start_s + (branch.end_s - branch.start_s) * u;
        let p = track.point_at(s);
        let bs = branch.sample_with_point(&p, u);
        let surf = track::sample_road_surface(&track, s, bs.center_lat, 0);
        assert!(surf.on_asphalt, "split branch centerline must be drivable asphalt at u={u:.2}");
        assert!(
            bs.center_lat >= surf.min_lat && bs.center_lat <= surf.max_lat,
            "branch centerline must stay inside guardrail clamp at u={u:.2}"
        );
        let dy = (surf.surface_y - prev_y).abs();
        assert!(dy < 1.2, "elevation must be continuous with no snap: dy={dy} at u={u:.2}");
        prev_y = surf.surface_y;
        peak_elev_gain = peak_elev_gain.max(surf.surface_y - p.y);
        if surf.on_branch_boost {
            saw_branch_boost = true;
        }
    }
    assert!(
        (peak_elev_gain - branch.elev_offset).abs() < 0.25,
        "peak elev {peak_elev_gain} vs {}",
        branch.elev_offset
    );
    assert!(saw_branch_boost, "split branch mid-span boost pad must trigger");

    // Live kart driven along the split branch rides at elevated Y and gets boosted!
    let mid_s = (branch.start_s + branch.end_s) * 0.5;
    let bs = branch.sample_at(&track, mid_s).expect("branch sample");
    let mut k = KartBody::spawn_on(&track, mid_s, bs.center_lat);
    k.speed = 45.0;
    k.tick_on(
        &track,
        SpeedClass::Cc150,
        &DriveInput { throttle: 1.0, ..Default::default() },
        1.0 / 60.0,
    );
    assert!(k.boost_left > 0.5, "driving across branch boost pad triggers boost");
    assert!(k.y > track.point_at(k.track_s).y + 4.0, "kart holds elevated split branch deck");
}

#[test]
fn lap_evolving_gates_open_on_lap_2_and_lap_3_overdrive_activates() {
    // Sunset Oval (0), Palm Coast (2), Harbor Docks (6), Magma Ridge (8), Cloud Citadel (10), Frostbite Gorge (14)
    let harbor = track::track_by_id(6);
    assert!(harbor.lap_variant.evolving && harbor.lap_variant.lap3_overdrive);
    let split_swap = harbor.splits[0]; // lap_mask = 0b101 (Lap 1 & 3)
    let split_late = harbor.splits[1]; // lap_mask = 0b110 (Lap 2 & 3)
    assert!(
        split_swap.is_open_on_lap(0)
            && !split_swap.is_open_on_lap(1)
            && split_swap.is_open_on_lap(2)
    );
    assert!(
        !split_late.is_open_on_lap(0)
            && split_late.is_open_on_lap(1)
            && split_late.is_open_on_lap(2)
    );

    // Closed branch on Lap 1 is NOT drivable; on Lap 2 it opens cleanly!
    let mid_s = (split_late.start_s + split_late.end_s) * 0.5;
    let bs = split_late.sample_at(&harbor, mid_s).expect("late branch mid");
    let surf_lap1 = track::sample_road_surface(&harbor, mid_s, bs.center_lat, 0);
    let surf_lap2 = track::sample_road_surface(&harbor, mid_s, bs.center_lat, 1);
    assert_eq!(surf_lap1.branch_index, None, "closed branch must be blocked on Lap 1");
    assert_eq!(surf_lap2.branch_index, Some(1), "branch must open on Lap 2");
    assert!(surf_lap2.on_asphalt);

    // Dynamic holographic visuals differ between Lap 1 (barrier), Lap 2 (open chevron), and Lap 3 (+Overdrive pads).
    let mut v1 = Vec::new();
    let mut v2 = Vec::new();
    let mut v3 = Vec::new();
    build_dynamic_lap_visuals(&mut v1, &harbor, 0, 10);
    build_dynamic_lap_visuals(&mut v2, &harbor, 1, 10);
    build_dynamic_lap_visuals(&mut v3, &harbor, 2, 10);
    assert!(!v1.is_empty() && !v2.is_empty());
    assert!(v3.len() > v2.len(), "Lap 3 Overdrive adds glowing overdrive boost pad geometry");

    // Lap-3 Overdrive boost pad is inactive on Lap 1 & 2 and active on Lap 3!
    let od_pad = harbor.boost_pads.iter().find(|p| p.lap_mask == 0b100).expect("overdrive pad");
    assert!(!harbor.on_boost_pad_for_lap(od_pad.track_s, od_pad.lane, 0));
    assert!(!harbor.on_boost_pad_for_lap(od_pad.track_s, od_pad.lane, 1));
    assert!(harbor.on_boost_pad_for_lap(od_pad.track_s, od_pad.lane, 2));
}

#[test]
fn ai_pack_splits_across_forks_and_blue_shell_homes_on_point_to_point() {
    // 8-racer race on Prism Rainbow (Point-to-Point + 3 Splits).
    let mut race = Race::new_configured(&["p1".to_string()], 15, SpeedClass::Cc150);
    assert!(race.track.is_point_to_point());
    let first_split = race.track.splits[0];
    let probe_s = first_split.start_s + 20.0;
    let mut branch_takers = 0usize;
    let mut main_takers = 0usize;
    for ai_idx in 0..7 {
        if track::ai_branch_target_lane(&race.track, ai_idx, probe_s, probe_s + 15.0, 0, false)
            .is_some()
        {
            branch_takers += 1;
        } else {
            main_takers += 1;
        }
    }
    assert!(branch_takers > 0 && main_takers > 0, "AI pack must split across main & fork");

    // Tick 12 seconds of racing on Prism Rainbow: all AI advance cleanly with finite coords & valid minimap!
    race.set_input(0, DriveInput { throttle: 1.0, ..Default::default() });
    for _ in 0..720 {
        race.tick(1.0 / 60.0);
    }
    let telem = race.telemetry();
    assert_eq!(telem.len(), 8);
    assert!(telem
        .iter()
        .all(|t| t.mx.is_finite() && t.mz.is_finite() && (0.0..=1.0).contains(&t.mx)));
    assert!(race.seats.iter().filter(|s| s.ai.is_some()).all(|s| s.kart.track_s > 200.0));

    // Blue Leader Shell homes along open Point-to-Point spline without wrapping!
    let p_leader = race.track.point_at(400.0);
    let mut leader = KartBody::spawn_on(&race.track, 400.0, 0.0);
    leader.x = p_leader.x;
    leader.z = p_leader.z;
    let p_shell = race.track.point_at(385.0);
    let mut shells = vec![Shell {
        owner: 1,
        x: p_shell.x,
        y: p_shell.y + 0.8,
        z: p_shell.z,
        yaw: track::tangent_yaw(&p_shell),
        track_s: 385.0,
        homing: true,
        kind: ShellKind::SkyStriker,
        bounces_left: 0,
        life: 8.0,
        grace: 0.0,
    }];
    let karts = vec![leader];
    let mut struck = false;
    for _ in 0..60 {
        if !tick_shells_full(&mut shells, &karts, 0, &race.track, 1.0 / 60.0).is_empty() {
            struck = true;
            break;
        }
    }
    assert!(struck, "Blue Leader Shell must home and strike leader on Point-to-Point track");
}
