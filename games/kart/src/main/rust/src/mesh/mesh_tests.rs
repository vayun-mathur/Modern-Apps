//! Extra deterministic tests for mesh builders (sibling of `mesh::tests`).
use super::*;

fn spec(x: f32, z: f32, yaw: f32, seat: usize, ai: bool, spin: f32, boost: bool) -> KartMeshSpec {
    KartMeshSpec { x, z, yaw, seat, ai, spin, boost, ..Default::default() }
}

fn build(s: KartMeshSpec) -> Vec<KartVertex> {
    let mut out = Vec::new();
    build_kart_mesh(&mut out, s);
    out
}

fn same_mesh(a: &[KartVertex], b: &[KartVertex]) -> bool {
    a.len() == b.len() && a.iter().zip(b).all(|(u, v)| u.pos == v.pos && u.color == v.color)
}

#[test]
fn darken_scales_each_channel() {
    assert_eq!(darken([1.0, 0.5, 0.25], 0.5), [0.5, 0.25, 0.125]);
    assert_eq!(darken([0.3, 0.6, 0.9], 0.0), [0.0, 0.0, 0.0]);
    assert_eq!(darken([0.3, 0.6, 0.9], 1.0), [0.3, 0.6, 0.9]);
    assert_eq!(darken([0.0, 0.0, 0.0], 0.55), [0.0, 0.0, 0.0]);
}

#[test]
fn quad_emits_two_triangles_in_order() {
    let mut out = Vec::new();
    let (a, b, c, d) = ([0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [0.0, 0.0, 1.0], [1.0, 0.0, 1.0]);
    quad(&mut out, a, b, c, d, [1.0, 0.0, 0.0]);
    assert_eq!(out.len(), 6);
    assert_eq!([out[0].pos, out[1].pos, out[2].pos], [a, b, c]);
    assert_eq!([out[3].pos, out[4].pos, out[5].pos], [c, b, d]);
    assert!(out.iter().all(|v| v.color == [1.0, 0.0, 0.0]));
}

#[test]
fn box_at_emits_five_faces_within_bounds() {
    let mut out = Vec::new();
    box_at(&mut out, [10.0, 2.0, -5.0], [4.0, 3.0, 2.0], [0.8, 0.4, 0.2]);
    assert_eq!(out.len(), 30, "5 quads x 6 verts, no bottom face");
    for v in &out {
        assert!((8.0..=12.0).contains(&v.pos[0]));
        assert!((2.0..=5.0).contains(&v.pos[1]));
        assert!((-6.0..=-4.0).contains(&v.pos[2]));
        assert!(v.color.iter().all(|c| (0.0..=0.8).contains(c)));
    }
    assert!(out.iter().any(|v| v.pos[1] == 5.0));
    assert!(out.iter().any(|v| v.color == [0.8, 0.4, 0.2]));
}

#[test]
fn kart_mesh_seat_color_wraps_and_ai_darkens() {
    assert_eq!(KART_COLORS.len(), 8);
    let seat0 = build(spec(0.0, 0.0, 0.0, 0, false, 0.0, false));
    let seat8 = build(spec(0.0, 0.0, 0.0, 8, false, 0.0, false));
    assert!(same_mesh(&seat0, &seat8), "seat index wraps modulo palette");
    assert_eq!(seat0[0].color, KART_COLORS[0]);
    let ai = build(spec(0.0, 0.0, 0.0, 0, true, 0.0, false));
    assert_eq!(ai[0].color, darken(KART_COLORS[0], AI_DARKEN));
    let seat1 = build(spec(0.0, 0.0, 0.0, 1, false, 0.0, false));
    assert_eq!(seat1[0].color, KART_COLORS[1]);
    assert_ne!(seat0[0].color, seat1[0].color);
    for (i, a) in KART_COLORS.iter().enumerate() {
        for b in &KART_COLORS[i + 1..] {
            assert_ne!(a, b);
        }
    }
}

#[test]
fn kart_mesh_translates_and_reacts_to_spin_boost_drift_and_star() {
    let a = build(spec(0.0, 0.0, 0.3, 0, false, 0.0, false));
    let b = build(spec(10.0, -7.0, 0.3, 0, false, 0.0, false));
    for (u, v) in a.iter().zip(&b) {
        assert!((v.pos[0] - u.pos[0] - 10.0).abs() < 1e-4);
        assert!((v.pos[1] - u.pos[1]).abs() < 1e-4);
        assert!((v.pos[2] - u.pos[2] + 7.0).abs() < 1e-4);
    }
    assert!(!same_mesh(&a, &build(spec(0.0, 0.0, 0.3, 0, false, 0.9, false))), "spin rotates");
    assert!(build(spec(0.0, 0.0, 0.3, 0, false, 0.0, true)).len() > a.len(), "boost adds flames");
    let mut drifting = spec(0.0, 0.0, 0.3, 0, false, 0.0, false);
    drifting.drift_tier = 2;
    assert!(build(drifting).len() > a.len(), "drift tier adds sparks");
    let mut starred = spec(0.0, 0.0, 0.3, 0, false, 0.0, false);
    starred.star = true;
    starred.ticks = 12;
    assert_ne!(build(starred)[0].color, a[0].color, "star shimmers color");
}

#[test]
fn item_markers_have_expected_geometry_and_colors() {
    let mut box_v = Vec::new();
    build_box_mesh(&mut box_v, 4.0, -2.0, 0);
    assert_eq!(box_v.len(), 60, "outer cube + inner gold core");
    assert!(box_v.iter().any(|v| v.color == BOX_COLOR));

    let mut disc = Vec::new();
    build_shell_mesh_3d(&mut disc, 1.0, 2.0, 1.0, false, 0);
    assert_eq!(disc.len(), 90, "emerald Bumper Disc puck + white kinetic ring + center cap");
    assert!(disc.iter().any(|v| v.color == SHELL_COLOR));

    let mut drone = Vec::new();
    build_shell_mesh_3d(&mut drone, 1.0, 2.0, 1.0, true, 0);
    assert_eq!(drone.len(), 120, "crimson Seeker Drone body + swept wings + amber target lens");
    assert!(drone.iter().any(|v| v.color == RED_SHELL_COLOR));

    let mut slime = Vec::new();
    build_banana_mesh(&mut slime, 2.0, 1.0, -3.0);
    assert_eq!(slime.len(), 150, "sunny golden Slime Pod tiers + cute shiny eyes");
    assert!(slime.iter().any(|v| v.color == BANANA_COLOR));
}

#[test]
fn track_mesh_contains_start_gantry_boost_pads_curbs_and_scenery() {
    let mesh = build_track_mesh();
    assert!(mesh.iter().any(|v| v.pos[1] > 5.0), "start gantry arch rises overhead");
    assert!(mesh.iter().any(|v| v.color == CHECKER_A));
    assert!(mesh.iter().any(|v| v.color == CHECKER_B));
    assert!(mesh.iter().any(|v| v.color == BOOST_PAD_A));
    assert!(mesh.iter().any(|v| v.color == ASPHALT));
    assert!(mesh.iter().any(|v| v.color == GRASS_A || v.color == GRASS_B));
    assert!(mesh.iter().any(|v| v.color == WALL_A));
    assert!(mesh.iter().any(|v| v.color == WALL_B));

    // Elevated tracks reach well above y = 0.
    let alpine = build_track_mesh_for(&track::track_by_id(4));
    assert!(alpine.iter().any(|v| v.pos[1] > 10.0), "alpine track has real elevation + props");
}
