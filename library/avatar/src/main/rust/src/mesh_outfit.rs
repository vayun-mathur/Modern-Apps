// Continuous lofted 3D outfit torso, collarbone/shoulders, collar/hood/jacket/
// jersey parametric details, and smooth lofted arms + sculpted rounded hands.
//
// Included by `mesh.rs` (same module scope).

/// Evaluate the Theme #3 chibi bell/pill tunic torso half-width and half-depth at
/// vertical height `y` (0.48..0.99) for a given `outfit_style`, so collar/pocket/
/// stripe/lapel overlays hug the exact compact rounded silhouette.
fn torso_radii(y: f32, style: i32) -> (f32, f32) {
    let bulk = match style {
        1 => 1.07, // Cozy hoodie
        2 => 1.04, // Varsity / structured jacket
        _ => 1.00, // Bell-tunic tee / jersey
    };
    let t = ((y - 0.48) / 0.51).clamp(0.0, 1.0);
    // Cute Animal Crossing x Wii bell/pill tunic: gently flared rounded hem,
    // soft plump mid-torso, compact rounded shoulders sloping right into the snug collar.
    let (rx, rz) = if t < 0.30 {
        let u = t / 0.30;
        let s = u * u * (3.0 - 2.0 * u);
        (0.204 - 0.012 * s, 0.148 - 0.006 * s)
    } else if t < 0.80 {
        let u = (t - 0.30) / 0.50;
        let s = u * u * (3.0 - 2.0 * u);
        (0.192 + 0.022 * s, 0.142 - 0.008 * s)
    } else if t < 0.93 {
        let u = (t - 0.80) / 0.13;
        let s = u * u * (3.0 - 2.0 * u);
        (0.214 - 0.072 * s, 0.134 - 0.032 * s)
    } else {
        let u = (t - 0.93) / 0.07;
        let s = u * u * (3.0 - 2.0 * u);
        (0.142 - 0.056 * s, 0.102 - 0.020 * s)
    };
    (rx * bulk, rz * bulk)
}

/// Emit a contoured surface patch hugging the front/sides of the torso between
/// `y0..y1` and `theta0..theta1` (`theta = 0` is `+Z` front).
#[allow(clippy::too_many_arguments)]
fn emit_torso_patch(
    out: &mut Vec<YuuVertex>,
    style: i32,
    y0: f32,
    y1: f32,
    theta0: f32,
    theta1: f32,
    radial_offset: f32,
    nu: usize,
    nv: usize,
    slot: MaterialSlot,
) {
    let spine = j("spine");
    let chest = j("chest");
    let neck = j("neck");
    let mut grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let v = iv as f32 / nv as f32;
        let y = y0 + (y1 - y0) * v;
        let (rx, rz) = torso_radii(y, style);
        let skin = if y < 0.68 {
            SkinBind::blend2(spine, chest, ((y - 0.56) / 0.18).clamp(0.0, 1.0))
        } else if y < 0.92 {
            SkinBind::blend2(chest, spine, ((0.80 - y) / 0.24).clamp(0.0, 0.35))
        } else {
            SkinBind::blend2(chest, neck, ((y - 0.90) / 0.10).clamp(0.0, 0.45))
        };
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let th = theta0 + (theta1 - theta0) * u;
            let wrap = (theta1 - theta0).abs() > 6.2;
            let edge_v = (v * (1.0 - v) * 4.0).sqrt().clamp(0.35, 1.0);
            let edge_u = if wrap { 1.0 } else { (u * (1.0 - u) * 4.0).sqrt().clamp(0.35, 1.0) };
            let off = radial_offset * edge_u * edge_v;
            let pos = Vec3::new((rx + off) * th.sin(), y, (rz + off) * th.cos());
            row.push(GridPt { pos, uv: [u, 1.0 - v], skin });
        }
        grid.push(row);
    }
    let wrap = (theta1 - theta0).abs() > 6.2;
    emit_smooth_grid(out, &grid, slot, wrap, false, false);
}

fn push_outfit_body(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.outfit_style.rem_euclid(4);
    let root = j("root");
    let spine = j("spine");
    let chest = j("chest");
    let neck = j("neck");
    let shirt = MaterialSlot::Shirt;
    let accent = MaterialSlot::OutfitAccent;

    // 1. Seamless continuous lofted chibi bell/pill tunic: rounded hem -> plump chest -> collar.
    let ys: [(f32, SkinBind); 8] = [
        (0.485, SkinBind::blend2(spine, root, 0.36)),
        (0.560, SkinBind::blend2(spine, root, 0.16)),
        (0.650, SkinBind::blend2(spine, chest, 0.44)),
        (0.750, SkinBind::blend2(chest, spine, 0.24)),
        (0.845, SkinBind::blend2(chest, spine, 0.08)),
        (0.915, SkinBind::blend2(chest, neck, 0.14)),
        (0.958, SkinBind::blend2(chest, neck, 0.36)),
        (0.985, SkinBind::blend2(neck, chest, 0.40)),
    ];
    let mut torso_rings = Vec::with_capacity(ys.len());
    for (idx, (y, skin)) in ys.into_iter().enumerate() {
        let (rx, rz) = torso_radii(y, style);
        let v = idx as f32 / (ys.len() - 1) as f32;
        torso_rings.push(LoftRing::axis_aligned(Vec3::new(0.0, y, 0.0), rx, rz, skin, 1.0 - v));
    }
    emit_lofted_rings(out, &torso_rings, 14, shirt, true, false);

    // 2. Outfit-specific smooth parametric details (zero boxy blocks).
    let collar_skin = SkinBind::blend2(chest, neck, 0.32);
    match style {
        0 => {
            // Classic Tee: smooth torus crew-neck collar ring.
            let mut spine_pts = Vec::with_capacity(12);
            for i in 0..12 {
                let a = (i as f32 / 12.0) * std::f32::consts::TAU;
                spine_pts.push(Vec3::new(0.080 * a.sin(), 0.976 - 0.012 * a.cos().max(0.0), 0.075 * a.cos()));
            }
            emit_swept_tube(out, &spine_pts, 0.014, 0.013, 5, true, accent, collar_skin);
        }
        1 => {
            // Hoodie: draped curved rear hood + rolled front collar + drawstrings + contoured pocket.
            let mut hood_pts = Vec::with_capacity(9);
            for i in 0..9 {
                let u = i as f32 / 8.0;
                let th = std::f32::consts::PI + (u - 0.5) * 3.8;
                let back_w = (1.0 - ((u - 0.5) * 2.0).powi(2)).max(0.0);
                hood_pts.push(Vec3::new(
                    0.120 * th.sin(),
                    0.964 + 0.022 * back_w,
                    -0.020 + 0.106 * th.cos(),
                ));
            }
            emit_swept_tube(out, &hood_pts, 0.044, 0.036, 5, false, shirt, collar_skin);

            let mut collar_pts = Vec::with_capacity(10);
            for i in 0..10 {
                let a = (i as f32 / 10.0) * std::f32::consts::TAU;
                collar_pts.push(Vec3::new(0.084 * a.sin(), 0.964 - 0.014 * a.cos().max(0.0), 0.084 * a.cos()));
            }
            emit_swept_tube(out, &collar_pts, 0.015, 0.014, 4, true, accent, collar_skin);

            // Twin gracefully hanging Bezier drawstrings.
            let string_skin_top = SkinBind::blend2(chest, neck, 0.15);
            let string_skin_bot = SkinBind::blend2(chest, spine, 0.2);
            for s in [-1.0f32, 1.0] {
                let pts = [
                    Vec3::new(s * 0.042, 0.952, 0.095),
                    Vec3::new(s * 0.052, 0.902, 0.148),
                    Vec3::new(s * 0.056, 0.840, 0.152),
                    Vec3::new(s * 0.050, 0.785, 0.146),
                ];
                emit_swept_bezier_lock(
                    out,
                    pts,
                    0.0075,
                    0.0075,
                    Vec3::new(0.0, 0.85, 0.0),
                    4,
                    4,
                    accent,
                    string_skin_top,
                    string_skin_bot,
                );
            }
            // Sculpted contoured kangaroo pocket in matching hoodie fabric + subtle top piping.
            emit_torso_patch(out, style, 0.545, 0.670, -0.62, 0.62, 0.018, 6, 3, shirt);
            let pocket_trim = [
                Vec3::new(-0.112, 0.668, 0.125),
                Vec3::new(-0.045, 0.672, 0.148),
                Vec3::new(0.045, 0.672, 0.148),
                Vec3::new(0.112, 0.668, 0.125),
            ];
            emit_swept_tube(out, &pocket_trim, 0.006, 0.006, 4, false, accent, SkinBind::blend2(spine, chest, 0.45));
        }
        2 => {
            // Jacket: sleek inner accent shirt panel + popped collar arc + angled open lapels.
            emit_torso_patch(out, style, 0.48, 0.95, -0.22, 0.22, 0.008, 4, 4, accent);
            let mut pop_pts = Vec::with_capacity(9);
            for i in 0..9 {
                let u = i as f32 / 8.0;
                let th = std::f32::consts::PI + (u - 0.5) * 3.6;
                pop_pts.push(Vec3::new(0.090 * th.sin(), 0.980 + 0.010 * (1.0 - (u - 0.5).abs() * 2.0), 0.084 * th.cos()));
            }
            emit_swept_tube(out, &pop_pts, 0.019, 0.026, 5, false, shirt, collar_skin);
            for s in [-1.0f32, 1.0] {
                let pts = [
                    Vec3::new(s * 0.068, 0.964, 0.086),
                    Vec3::new(s * 0.095, 0.900, 0.142),
                    Vec3::new(s * 0.084, 0.815, 0.148),
                    Vec3::new(s * 0.065, 0.720, 0.140),
                ];
                emit_swept_bezier_lock(
                    out,
                    pts,
                    0.024,
                    0.012,
                    Vec3::new(0.0, 0.84, 0.0),
                    4,
                    4,
                    shirt,
                    collar_skin,
                    SkinBind::blend2(chest, spine, 0.25),
                );
            }
        }
        _ => {
            // Jersey (style 3): sculpted V-neck collar + seamless wrap-around chest stripe.
            let mut v_pts = Vec::with_capacity(12);
            for i in 0..12 {
                let a = (i as f32 / 12.0) * std::f32::consts::TAU;
                let front = a.cos().max(0.0);
                v_pts.push(Vec3::new(0.084 * a.sin(), 0.974 - 0.040 * front * front, 0.080 * a.cos() + 0.018 * front));
            }
            emit_swept_tube(out, &v_pts, 0.013, 0.013, 5, true, accent, collar_skin);
            emit_torso_patch(out, style, 0.755, 0.835, 0.0, std::f32::consts::TAU, 0.008, 14, 2, accent);
        }
    }

    // 3. Rounded deltoid ball-joints + seamless lofted arms + sculpted hands & thumbs.
    push_lofted_arms(out, style, shirt, accent);
}

fn push_lofted_arms(
    out: &mut Vec<YuuVertex>,
    style: i32,
    shirt: MaterialSlot,
    accent: MaterialSlot,
) {
    let long_sleeves = style == 1 || style == 2;
    for side in [-1.0f32, 1.0] {
        let (clav, upper, fore, hand) = if side < 0.0 {
            (j("clavicle_L"), j("upperArm_L"), j("forearm_L"), j("hand_L"))
        } else {
            (j("clavicle_R"), j("upperArm_R"), j("forearm_R"), j("hand_R"))
        };

        // Smooth clavicle shoulder bridge connecting bell tunic seamlessly into the
        // rounded chibi shoulder joint so raised poses never show a socket gap.
        let chest_j = j("chest");
        let sleeve_r = if long_sleeves { 0.068 } else { 0.064 };
        emit_ellipsoid(
            out,
            Vec3::new(side * 0.184, 0.908, 0.0),
            Vec3::new(0.076, 0.062, 0.082),
            Quat::IDENTITY,
            6,
            4,
            shirt,
            SkinBind::blend2(chest_j, clav, 0.48),
        );
        // Rounded deltoid shoulder ball centered on the upper-arm pivot (±0.232, 0.905).
        emit_ellipsoid(
            out,
            Vec3::new(side * 0.232, 0.905, 0.0),
            Vec3::new(sleeve_r * 1.18, sleeve_r * 1.15, sleeve_r * 1.15),
            Quat::IDENTITY,
            7,
            4,
            shirt,
            SkinBind::blend2(upper, clav, 0.22),
        );

        // Cozy stubby chibi upper-arm sleeve tapering softly toward the elbow pivot.
        let upper_rings = [
            LoftRing::axis_aligned(
                Vec3::new(side * 0.258, 0.680, 0.0),
                sleeve_r * 0.88,
                sleeve_r * 0.92,
                SkinBind::blend2(upper, fore, 0.24),
                1.0,
            ),
            LoftRing::axis_aligned(
                Vec3::new(side * 0.252, 0.765, 0.0),
                sleeve_r * 0.95,
                sleeve_r * 0.98,
                SkinBind::rigid(upper),
                0.60,
            ),
            LoftRing::axis_aligned(
                Vec3::new(side * 0.244, 0.840, 0.0),
                sleeve_r * 1.03,
                sleeve_r * 1.05,
                SkinBind::rigid(upper),
                0.26,
            ),
            LoftRing::axis_aligned(
                Vec3::new(side * 0.232, 0.905, 0.0),
                sleeve_r * 1.00,
                sleeve_r * 1.02,
                SkinBind::blend2(upper, clav, 0.22),
                0.0,
            ),
        ];
        emit_lofted_rings(out, &upper_rings, 8, shirt, !long_sleeves, false);

        // Stubby seamless chibi forearm flowing down into the rounded mitten wrist (y = 0.495).
        let fore_slot = if long_sleeves { shirt } else { MaterialSlot::Skin };
        let f_top = if long_sleeves { 0.058 } else { 0.052 };
        let f_bot = if long_sleeves { 0.050 } else { 0.044 };
        let fore_rings = [
            LoftRing::axis_aligned(
                Vec3::new(side * 0.284, 0.495, 0.0),
                f_bot,
                f_bot * 1.02,
                SkinBind::blend2(fore, hand, 0.26),
                1.0,
            ),
            LoftRing::axis_aligned(
                Vec3::new(side * 0.274, 0.585, 0.0),
                (f_top + f_bot) * 0.50,
                (f_top + f_bot) * 0.53,
                SkinBind::rigid(fore),
                0.52,
            ),
            LoftRing::axis_aligned(
                Vec3::new(side * 0.264, 0.655, 0.0),
                f_top,
                f_top * 1.04,
                SkinBind::blend2(fore, upper, 0.14),
                0.18,
            ),
            LoftRing::axis_aligned(
                Vec3::new(side * 0.258, 0.705, 0.0),
                f_top * 0.98,
                f_top * 1.00,
                SkinBind::blend2(fore, upper, 0.36),
                0.0,
            ),
        ];
        emit_lofted_rings(out, &fore_rings, 8, fore_slot, false, true);

        // Sleeve cuff / jersey band accent ring.
        if style == 3 {
            let mut band = Vec::with_capacity(8);
            for i in 0..8 {
                let a = (i as f32 / 8.0) * std::f32::consts::TAU;
                band.push(Vec3::new(side * 0.260 + 0.057 * a.sin(), 0.678, 0.059 * a.cos()));
            }
            emit_swept_tube(
                out,
                &band,
                0.009,
                0.011,
                4,
                true,
                accent,
                SkinBind::blend2(upper, fore, 0.22),
            );
        } else if long_sleeves {
            let mut cuff = Vec::with_capacity(8);
            for i in 0..8 {
                let a = (i as f32 / 8.0) * std::f32::consts::TAU;
                cuff.push(Vec3::new(side * 0.284 + 0.052 * a.sin(), 0.506, 0.053 * a.cos()));
            }
            emit_swept_tube(
                out,
                &cuff,
                0.010,
                0.013,
                4,
                true,
                accent,
                SkinBind::blend2(fore, hand, 0.24),
            );
        }

        // Cute plump rounded Theme #3 mitten hand aligned with the `hand` joint (y = 0.455).
        let hand_center = Vec3::new(side * 0.288, 0.455, 0.0);
        emit_parametric_surface(
            out,
            8,
            5,
            std::f32::consts::PI,
            0.0,
            MaterialSlot::Skin,
            true,
            true,
            |_theta, _phi, dir| {
                let mitten_round = if dir.y < 0.0 { 1.0 + dir.y * 0.08 } else { 1.0 - dir.y * 0.08 };
                Vec3::new(
                    hand_center.x + dir.x * 0.050 * mitten_round,
                    hand_center.y + dir.y * 0.052,
                    hand_center.z + dir.z * 0.044 * mitten_round,
                )
            },
            |pos, _v| {
                let wrist_blend = ((pos.y - 0.478) / 0.040).clamp(0.0, 1.0) * 0.24;
                SkinBind::blend2(hand, fore, wrist_blend)
            },
        );

        // Soft cute rounded mitten thumb nub (no uncanny human fingers).
        emit_ellipsoid(
            out,
            Vec3::new(side * 0.252, 0.464, 0.024),
            Vec3::new(0.021, 0.024, 0.021),
            Quat::from_rotation_z((side * 24.0f32).to_radians()),
            5,
            3,
            MaterialSlot::Skin,
            SkinBind::rigid(hand),
        );
    }
}
