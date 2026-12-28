// Continuous lofted 3D outfit torso, collarbone/shoulders, collar/hood/jacket/
// jersey parametric details, and smooth lofted arms + sculpted rounded hands.
//
// Included by `mesh.rs` (same module scope).

/// Evaluate the torso half-width and half-depth at vertical height `y` (0.45..0.99)
/// for a given `outfit_style`, so collar/pocket/stripe/lapel overlays hug the exact surface.
fn torso_radii(y: f32, style: i32) -> (f32, f32) {
    let bulk = match style {
        1 => 1.06, // Cozy hoodie
        2 => 1.03, // Structured jacket
        _ => 1.00, // Athletic tee / jersey
    };
    let t = ((y - 0.45) / 0.54).clamp(0.0, 1.0);
    // Broad sculpted shoulders extending smoothly out to the upperArm pivot (±0.26, 0.95)
    // before sloping gently into the collar so arms never show a socket gap in any pose.
    let (rx, rz) = if t < 0.25 {
        let u = t / 0.25;
        (0.188 - 0.004 * (u * std::f32::consts::PI).sin(), 0.122 + 0.006 * u)
    } else if t < 0.84 {
        let u = (t - 0.25) / 0.59;
        let s = u * u * (3.0 - 2.0 * u);
        (0.186 + 0.072 * s, 0.128 + 0.012 * s)
    } else if t < 0.94 {
        let u = (t - 0.84) / 0.10;
        let s = u * u * (3.0 - 2.0 * u);
        (0.258 - 0.088 * s, 0.140 - 0.036 * s)
    } else {
        let u = (t - 0.94) / 0.06;
        let s = u * u * (3.0 - 2.0 * u);
        (0.170 - 0.092 * s, 0.104 - 0.034 * s)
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

    // 1. Seamless continuous lofted torso: waist → ribs → chest → sloped shoulders → collar.
    let ys: [(f32, SkinBind); 8] = [
        (0.455, SkinBind::blend2(spine, root, 0.38)),
        (0.540, SkinBind::blend2(spine, root, 0.16)),
        (0.640, SkinBind::blend2(spine, chest, 0.42)),
        (0.750, SkinBind::blend2(chest, spine, 0.25)),
        (0.855, SkinBind::blend2(chest, spine, 0.08)),
        (0.925, SkinBind::blend2(chest, neck, 0.14)),
        (0.968, SkinBind::blend2(chest, neck, 0.36)),
        (0.988, SkinBind::blend2(neck, chest, 0.38)),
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

        // Smooth clavicle shoulder bridge connecting torso chest seamlessly into the
        // deltoid ball-joint at (±0.256, 0.942) so raised poses never show a socket gap!
        let chest_j = j("chest");
        let sleeve_r = if long_sleeves { 0.068 } else { 0.064 };
        emit_ellipsoid(
            out,
            Vec3::new(side * 0.208, 0.932, 0.0),
            Vec3::new(0.080, 0.062, 0.082),
            Quat::IDENTITY,
            6,
            4,
            shirt,
            SkinBind::blend2(chest_j, clav, 0.48),
        );
        // Rounded deltoid shoulder ball centered EXACTLY on the `upperArm` pivot
        // (±0.256, 0.942, 0.0) so it rotates in place cleanly across 0°..145° lifts!
        emit_ellipsoid(
            out,
            Vec3::new(side * 0.256, 0.942, 0.0),
            Vec3::new(sleeve_r * 1.24, sleeve_r * 1.20, sleeve_r * 1.20),
            Quat::IDENTITY,
            7,
            4,
            shirt,
            SkinBind::blend2(upper, clav, 0.20),
        );

        // Upper arm sleeve flowing smoothly from pivot (±0.260, 0.945) down to elbow pivot (±0.270, 0.690).
        let upper_rings = [
            LoftRing::axis_aligned(Vec3::new(side * 0.274, 0.665, 0.0), sleeve_r * 0.88, sleeve_r * 0.92, SkinBind::blend2(upper, fore, 0.20), 1.0),
            LoftRing::axis_aligned(Vec3::new(side * 0.272, 0.765, 0.0), sleeve_r * 0.95, sleeve_r * 0.98, SkinBind::rigid(upper), 0.60),
            LoftRing::axis_aligned(Vec3::new(side * 0.265, 0.860, 0.0), sleeve_r * 1.04, sleeve_r * 1.06, SkinBind::rigid(upper), 0.26),
            LoftRing::axis_aligned(Vec3::new(side * 0.256, 0.942, 0.0), sleeve_r * 1.00, sleeve_r * 1.02, SkinBind::blend2(upper, clav, 0.20), 0.0),
        ];
        emit_lofted_rings(out, &upper_rings, 8, shirt, !long_sleeves, false);

        // Forearm tucked cleanly onto the elbow pivot (±0.274, 0.690) flowing smoothly to wrist (y = 0.38).
        let fore_slot = if long_sleeves { shirt } else { MaterialSlot::Skin };
        let f_top = if long_sleeves { 0.058 } else { 0.050 };
        let f_bot = if long_sleeves { 0.049 } else { 0.041 };
        let fore_rings = [
            LoftRing::axis_aligned(Vec3::new(side * 0.308, 0.380, 0.0), f_bot, f_bot * 1.02, SkinBind::blend2(fore, hand, 0.20), 1.0),
            LoftRing::axis_aligned(Vec3::new(side * 0.296, 0.510, 0.0), (f_top + f_bot) * 0.50, (f_top + f_bot) * 0.53, SkinBind::rigid(fore), 0.52),
            LoftRing::axis_aligned(Vec3::new(side * 0.282, 0.630, 0.0), f_top, f_top * 1.04, SkinBind::blend2(fore, upper, 0.12), 0.16),
            LoftRing::axis_aligned(Vec3::new(side * 0.274, 0.705, 0.0), f_top * 0.98, f_top * 1.00, SkinBind::blend2(fore, upper, 0.35), 0.0),
        ];
        emit_lofted_rings(out, &fore_rings, 8, fore_slot, false, true);

        // Sleeve cuff / jersey band accent ring.
        if style == 3 {
            let mut band = Vec::with_capacity(8);
            for i in 0..8 {
                let a = (i as f32 / 8.0) * std::f32::consts::TAU;
                band.push(Vec3::new(side * 0.292 + 0.055 * a.sin(), 0.658, 0.057 * a.cos()));
            }
            emit_swept_tube(out, &band, 0.009, 0.011, 4, true, accent, SkinBind::blend2(upper, fore, 0.20));
        } else if long_sleeves {
            let mut cuff = Vec::with_capacity(8);
            for i in 0..8 {
                let a = (i as f32 / 8.0) * std::f32::consts::TAU;
                cuff.push(Vec3::new(side * 0.308 + 0.050 * a.sin(), 0.398, 0.051 * a.cos()));
            }
            emit_swept_tube(out, &cuff, 0.009, 0.013, 4, true, accent, SkinBind::blend2(fore, hand, 0.20));
        }

        // Sculpted rounded hand centered at [side * 0.31, 0.34, 0.0] (preserves wave FK invariant).
        let hand_center = Vec3::new(side * 0.31, 0.34, 0.0);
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
                let finger_taper = if dir.y < 0.0 { 1.0 + dir.y * 0.14 } else { 1.0 - dir.y * 0.12 };
                Vec3::new(
                    hand_center.x + dir.x * 0.047 * finger_taper,
                    hand_center.y + dir.y * 0.052,
                    hand_center.z + dir.z * 0.036 * finger_taper,
                )
            },
            |pos, _v| {
                let wrist_blend = ((pos.y - 0.360) / 0.045).clamp(0.0, 1.0) * 0.24;
                SkinBind::blend2(hand, fore, wrist_blend)
            },
        );

        // Sculpted curved tapered thumb emerging naturally from the inner front palm.
        let thumb_pts = [
            Vec3::new(side * 0.282, 0.362, 0.016),
            Vec3::new(side * 0.264, 0.354, 0.034),
            Vec3::new(side * 0.256, 0.340, 0.046),
            Vec3::new(side * 0.258, 0.324, 0.050),
        ];
        emit_swept_bezier_lock(
            out,
            thumb_pts,
            0.018,
            0.016,
            hand_center,
            3,
            4,
            MaterialSlot::Skin,
            SkinBind::blend2(hand, fore, 0.12),
            SkinBind::rigid(hand),
        );
    }
}
