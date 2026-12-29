// Smooth parametric 3D glasses (torus/swept-tube rims), sculpted headwear
// (curved cap, ribbed beanie, scalloped crown, swept headphones, headband),
// and contoured facial hair (all head-bound).
//
// Included by `mesh.rs` (same module scope).

/// Emit a thin smooth curved dark sunglasses lens disc facing `+Z` (used for
/// Aviator shades and Sport wraparound shades; clear frames stay open so glossy
/// expressive eyes remain 100% visible through the rims).
#[allow(clippy::too_many_arguments)]
fn emit_lens_disc(
    out: &mut Vec<YuuVertex>,
    center: Vec3,
    rx: f32,
    ry: f32,
    shape: i32,
    side: f32,
    slot: MaterialSlot,
    skin: SkinBind,
) {
    let n = 10usize;
    let tau = std::f32::consts::TAU;
    let uv_rect = material_uv_rect(slot);
    let mut ring = Vec::with_capacity(n);
    for i in 0..n {
        let a = (i as f32 / n as f32) * tau;
        let (dx, dy) = glasses_rim_xy(a, rx, ry, shape, side);
        ring.push((Vec3::new(center.x + dx, center.y + dy, center.z), [0.5 + 0.45 * a.cos(), 0.5 + 0.45 * a.sin()]));
    }
    let uv_c = [
        uv_rect[0] + 0.5 * (uv_rect[2] - uv_rect[0]),
        uv_rect[1] + 0.5 * (uv_rect[3] - uv_rect[1]),
    ];
    let map_uv = |uv: [f32; 2]| -> [f32; 2] {
        [
            uv_rect[0] + uv[0] * (uv_rect[2] - uv_rect[0]),
            uv_rect[1] + uv[1] * (uv_rect[3] - uv_rect[1]),
        ]
    };
    for i in 0..n {
        let j_idx = (i + 1) % n;
        let (p1, uv1) = ring[i];
        let (p2, uv2) = ring[j_idx];
        for (pos, uv) in [(center, uv_c), (p1, map_uv(uv1)), (p2, map_uv(uv2))] {
            out.push(YuuVertex {
                pos: pos.to_array(),
                normal: [0.0, 0.0, 1.0],
                uv,
                joints: skin.joints,
                weights: skin.weights,
            });
        }
    }
}

/// Parametric 2D outline `(dx, dy)` for a glasses lens/rim at angle `a` in `0..TAU`.
fn glasses_rim_xy(a: f32, rx: f32, ry: f32, style: i32, side: f32) -> (f32, f32) {
    let c = a.cos();
    let s = a.sin();
    match style {
        2 => {
            // Square-beveled superellipse (n = 4 squircle).
            let sx = c.signum() * c.abs().powf(0.55) * rx;
            let sy = s.signum() * s.abs().powf(0.55) * ry;
            (sx, sy)
        }
        3 => {
            // Aviator teardrop: wider flat upper brow, sweeping deeper at lower-outer corner.
            let drop = if s < 0.0 { 1.0 + 0.22 * (-s) * (1.0 + 0.45 * c * side) } else { 0.88 };
            (c * rx, s * ry * drop)
        }
        5 | 6 => {
            // Sport / Cat-Eye: sleek angled wing lifting gracefully at the outer corner.
            let lift = 0.009 * c * side;
            (c * rx, s * ry * 0.82 + lift)
        }
        _ => (c * rx, s * ry), // Round (1) / Half-Rim (4)
    }
}

fn push_glasses_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.glasses_style.clamp(0, 6);
    if style == 0 {
        return;
    }
    let head = SkinBind::rigid(j("head"));
    let frame = MaterialSlot::GlassesFrame;
    let lens = MaterialSlot::GlassesLens;
    let eye_phi = 1.56 - (traits.eye_height.clamp(0.0, 1.0) - 0.5) * 0.20;
    let bridge_pt = head_point_with_nose(0.0, eye_phi, traits);
    let y = bridge_pt.y;
    let z = bridge_pt.z + 0.022;

    // Curved nose bridge arch.
    let bridge = [
        Vec3::new(-0.028, y + 0.006, z),
        Vec3::new(-0.011, y + 0.016, z + 0.005),
        Vec3::new(0.011, y + 0.016, z + 0.005),
        Vec3::new(0.028, y + 0.006, z),
    ];
    emit_swept_tube(out, &bridge, 0.0062, 0.0062, 4, false, frame, head);

    // Contoured curved temple arms wrapping smoothly over the chibi ears.
    for s in [-1.0f32, 1.0] {
        let temple = [
            Vec3::new(s * 0.136, y + 0.008, z - 0.008),
            Vec3::new(s * 0.206, y + 0.008, 0.132),
            Vec3::new(s * 0.220, y + 0.004, 0.028),
            Vec3::new(s * 0.212, y - 0.024, -0.036),
        ];
        emit_swept_tube(out, &temple, 0.0060, 0.0070, 4, false, frame, head);
    }

    if style == 3 {
        // Aviator double upper brow bar.
        let brow_bar = [
            Vec3::new(-0.096, y + 0.044, z + 0.002),
            Vec3::new(0.0, y + 0.050, z + 0.007),
            Vec3::new(0.096, y + 0.044, z + 0.002),
        ];
        emit_swept_tube(out, &brow_bar, 0.0055, 0.0055, 4, false, frame, head);
    }

    let (cx_mag, rx, ry, tube_r) = match style {
        1 => (0.078, 0.048, 0.047, 0.0072),
        2 => (0.080, 0.052, 0.042, 0.0078),
        3 => (0.082, 0.054, 0.045, 0.0064),
        4 => (0.080, 0.052, 0.040, 0.0080),
        _ => (0.082, 0.056, 0.035, 0.0074),
    };
    let tinted_shades = style == 3 || style >= 5;

    for s in [-1.0f32, 1.0] {
        let cx = s * cx_mag;
        if style == 4 {
            // Half-Rim: bold curved upper browline arc + thin open lower rim.
            let mut arc = Vec::with_capacity(9);
            for i in 0..=8 {
                let a = (i as f32 / 8.0) * std::f32::consts::PI;
                let (dx, dy) = glasses_rim_xy(a, rx, ry, 2, s);
                arc.push(Vec3::new(cx + dx, y + dy, z + 0.002));
            }
            emit_swept_tube(out, &arc, tube_r, tube_r * 1.15, 5, false, frame, head);
        } else {
            let segs = 12usize;
            let mut ring = Vec::with_capacity(segs);
            for i in 0..segs {
                let a = (i as f32 / segs as f32) * std::f32::consts::TAU;
                let (dx, dy) = glasses_rim_xy(a, rx, ry, style, s);
                let wrap_z = z - 0.010 * ((cx + dx).abs() / 0.14).powi(2);
                ring.push(Vec3::new(cx + dx, y + dy, wrap_z));
            }
            emit_swept_tube(out, &ring, tube_r, tube_r, 4, true, frame, head);
        }
        if tinted_shades {
            emit_lens_disc(out, Vec3::new(cx, y, z - 0.005), rx * 0.92, ry * 0.92, style, s, lens, head);
        }
    }
}

/// Emit a contoured facial hair shell hugging the lower parametric head contour.
#[allow(clippy::too_many_arguments)]
fn emit_jaw_beard_shell(
    out: &mut Vec<YuuVertex>,
    face_shape: i32,
    theta_half: f32,
    phi_top: f32,
    phi_bot: f32,
    lift_max: f32,
    nu: usize,
    nv: usize,
    slot: MaterialSlot,
) {
    let head = SkinBind::rigid(j("head"));
    let mut grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let v = iv as f32 / nv as f32;
        let phi = phi_bot + (phi_top - phi_bot) * v;
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let theta = -theta_half + u * (2.0 * theta_half);
            // Dip smoothly under the mouth in the front center so mouth decal stays unobstructed.
            let front = (1.0 - (theta.abs() / 0.65).clamp(0.0, 1.0)).powi(2);
            let phi_adj = (phi + front * v * 0.30).min(std::f32::consts::PI - 0.05);
            let edge = (u * (1.0 - u) * 4.0).sqrt().clamp(0.35, 1.0) * (1.0 - 0.45 * v * v);
            let pos = head_surface_point(theta, phi_adj, face_shape, lift_max * edge);
            row.push(GridPt { pos, uv: [u, 1.0 - v], skin: head });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, false, false, false);
}

fn push_beard_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.beard_style.clamp(0, 5);
    if style == 0 {
        return;
    }
    let head = SkinBind::rigid(j("head"));
    let beard = MaterialSlot::Beard;
    let mouth_phi = 2.12 - (traits.mouth_height.clamp(0.0, 1.0) - 0.5) * 0.18;
    let fs = traits.face_shape;
    let lip_pt = head_surface_point(0.0, (mouth_phi - 0.14).max(1.80), fs, 0.008);
    let lip_y = lip_pt.y;
    let lip_z = lip_pt.z;

    let push_mustache = |out: &mut Vec<YuuVertex>, span: f32| {
        for s in [-1.0f32, 1.0] {
            let pts = [
                Vec3::new(0.0, lip_y, lip_z),
                Vec3::new(s * span * 0.45, lip_y + 0.002, lip_z + 0.003),
                Vec3::new(s * span * 0.85, lip_y - 0.010, lip_z - 0.012),
                Vec3::new(s * span, lip_y - 0.020, lip_z - 0.032),
            ];
            emit_swept_bezier_lock(out, pts, 0.017, 0.012, HEAD_CENTER, 4, 4, beard, head, head);
        }
    };

    match style {
        1 => push_mustache(out, 0.082),
        2 => {
            push_mustache(out, 0.072);
            emit_jaw_beard_shell(out, fs, 0.48, 2.26, 3.04, 0.017, 6, 4, beard);
        }
        3 => {
            emit_jaw_beard_shell(out, fs, 1.38, 1.90, 3.05, 0.020, 10, 5, beard);
            push_mustache(out, 0.082);
        }
        4 => {
            emit_jaw_beard_shell(out, fs, 1.25, 2.04, 3.02, 0.008, 8, 3, beard);
        }
        _ => {
            emit_jaw_beard_shell(out, fs, 0.36, 2.35, 3.00, 0.014, 5, 3, beard);
        }
    }
}

fn push_hat_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.hat_style.clamp(0, 5);
    if style == 0 {
        return;
    }
    let head = SkinBind::rigid(j("head"));
    let hat = MaterialSlot::Hat;
    let accent = MaterialSlot::HatAccent;
    let fs = traits.face_shape;

    match style {
        1 => {
            // Baseball Cap: fitted chibi crown dome + chunky arched visor brim + emblem.
            push_hair_crown_shell(out, fs, 1.00, 1.15, 1.26, 0.048, 0.032, 12, 3, hat);
            let (nu, nv) = (8usize, 3usize);
            let mut brim = Vec::with_capacity(nv + 1);
            for iv in 0..=nv {
                let v = iv as f32 / nv as f32;
                let reach = v * 0.185;
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let ang = (u - 0.5) * 1.90;
                    let arch_drop = -0.024 * (ang * ang) * (0.4 + 0.6 * v) + 0.012 * v;
                    let r_x = 0.222 + reach * 0.18;
                    let r_z = 0.204 + reach * (1.0 - 0.16 * ang * ang);
                    let pos = Vec3::new(r_x * ang.sin(), 1.356 + arch_drop, r_z * ang.cos());
                    row.push(GridPt { pos, uv: [u, v], skin: head });
                }
                brim.push(row);
            }
            emit_smooth_grid(out, &brim, hat, false, false, false);
            let mut brim_edge = Vec::with_capacity(9);
            for iu in 0..=8 {
                let ang = (iu as f32 / 8.0 - 0.5) * 1.90;
                let arch_drop = -0.024 * (ang * ang) + 0.012;
                let r_x = 0.222 + 0.185 * 0.18;
                let r_z = 0.204 + 0.185 * (1.0 - 0.16 * ang * ang);
                brim_edge.push(Vec3::new(r_x * ang.sin(), 1.354 + arch_drop, r_z * ang.cos()));
            }
            emit_swept_tube(out, &brim_edge, 0.009, 0.010, 4, false, hat, head);
            emit_ellipsoid(out, Vec3::new(0.0, 1.472, 0.0), Vec3::new(0.022, 0.013, 0.022), Quat::IDENTITY, 6, 4, accent, head);
            emit_ellipsoid(out, Vec3::new(0.0, 1.396, 0.214), Vec3::new(0.044, 0.024, 0.014), Quat::IDENTITY, 6, 4, accent, head);
        }
        2 => {
            // Ribbed Beanie: rolled ribbed cuff torus + cozy tilted knit dome + fluffy pom-pom.
            let tau = std::f32::consts::TAU;
            let mut cuff = Vec::with_capacity(11);
            for i in 0..11 {
                let th = (i as f32 / 11.0) * tau;
                let pt = head_surface_point(th, 1.04, fs, 0.032);
                cuff.push(Vec3::new(pt.x, pt.y + 0.012 * th.cos(), pt.z - 0.012));
            }
            emit_swept_tube(out, &cuff, 0.026, 0.032, 4, true, accent, head);
            let (nu, nv) = (12usize, 4usize);
            let mut dome = Vec::with_capacity(nv + 1);
            for iv in 0..=nv {
                let v = iv as f32 / nv as f32;
                let phi = 1.02 * (1.0 - v);
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let th = u * tau;
                    let rib = 0.006 * (14.0 * th).cos() * phi.sin();
                    let lift = 0.034 + 0.056 * v + rib;
                    let pt = head_surface_point(th, phi, fs, lift);
                    let tilt_z = -0.052 * v * v;
                    row.push(GridPt { pos: Vec3::new(pt.x, pt.y, pt.z + tilt_z), uv: [u, 1.0 - v], skin: head });
                }
                dome.push(row);
            }
            emit_smooth_grid(out, &dome, hat, true, false, true);
            emit_ellipsoid(out, Vec3::new(0.0, 1.538, -0.062), Vec3::new(0.052, 0.052, 0.052), Quat::IDENTITY, 6, 4, accent, head);
        }
        3 => {
            // Royal Crown: smooth continuous scalloped circlet rising into 5 sculpted spires + jewel.
            let tau = std::f32::consts::TAU;
            let (nu, nv) = (20usize, 4usize);
            let mut grid = Vec::with_capacity(nv + 1);
            for iv in 0..=nv {
                let v = iv as f32 / nv as f32;
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let th = u * tau;
                    let wave = (0.5 + 0.5 * (5.0 * th).cos()).powf(1.8);
                    let y = 1.402 + v * (0.048 + 0.078 * wave);
                    let r = 0.158 + 0.022 * v;
                    row.push(GridPt { pos: Vec3::new(r * th.sin(), y, r * th.cos()), uv: [u, 1.0 - v], skin: head });
                }
                grid.push(row);
            }
            emit_smooth_grid(out, &grid, accent, true, false, false);
            emit_ellipsoid(out, Vec3::new(0.0, 1.430, 0.170), Vec3::new(0.024, 0.022, 0.014), Quat::IDENTITY, 6, 4, hat, head);
        }
        4 => {
            // Swept Over-Ear Headphones: arched padded headband + contoured cushioned ear cups.
            let mut band = Vec::with_capacity(9);
            for i in 0..=8 {
                let u = i as f32 / 8.0;
                let a = (u - 0.5) * std::f32::consts::PI;
                band.push(Vec3::new(0.264 * a.sin(), 1.230 + 0.278 * a.cos(), -0.010));
            }
            emit_swept_tube(out, &band, 0.022, 0.028, 5, false, hat, head);
            for s in [-1.0f32, 1.0] {
                let rot = Quat::from_rotation_z((s * -6.0f32).to_radians());
                emit_ellipsoid(out, Vec3::new(s * 0.258, 1.205, -0.010), Vec3::new(0.038, 0.068, 0.062), rot, 7, 4, hat, head);
                emit_ellipsoid(out, Vec3::new(s * 0.285, 1.205, -0.010), Vec3::new(0.020, 0.046, 0.042), rot, 5, 3, accent, head);
            }
        }
        _ => {
            // Contoured Sport Headband (style 5).
            let tau = std::f32::consts::TAU;
            let (nu, nv) = (16usize, 3usize);
            let mut grid = Vec::with_capacity(nv + 1);
            for iv in 0..=nv {
                let v = iv as f32 / nv as f32;
                let phi = 1.16 - v * 0.24;
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let th = u * tau;
                    let pos = head_surface_point(th, phi, fs, 0.028);
                    row.push(GridPt { pos, uv: [u, 1.0 - v], skin: head });
                }
                grid.push(row);
            }
            emit_smooth_grid(out, &grid, hat, true, false, false);
            emit_ellipsoid(out, Vec3::new(0.0, 1.362, 0.212), Vec3::new(0.040, 0.018, 0.012), Quat::IDENTITY, 6, 4, accent, head);
        }
    }
}
