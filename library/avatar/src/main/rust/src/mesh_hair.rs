// Fitted stylized 3D hairstyles (Switch Mii / Animal Crossing hair grammar):
// every non-bald style starts from a snug, tucked cranial scalp cap with a
// natural hairline, layered with cohesive tapered hair volumes & bangs.
//
// Included by `mesh.rs` (same module scope).

/// Emit a snug contoured hair/hat crown shell over the parametric head surface,
/// with a tucked inner hairline rim (`row 0`) so zero floating gap ever shows.
#[allow(clippy::too_many_arguments)]
fn push_hair_crown_shell(
    out: &mut Vec<YuuVertex>,
    face_shape: i32,
    phi_front: f32,
    phi_side: f32,
    phi_back: f32,
    lift_top: f32,
    lift_edge: f32,
    nu: usize,
    nv: usize,
    slot: MaterialSlot,
) {
    push_hair_cap_styled(
        out, face_shape, phi_front, phi_side, phi_back, lift_top, lift_edge, false, 0.0, 0.0, nu,
        nv, slot,
    );
}

/// Fitted cranial scalp cap with organic hairline shaping (optional temple
/// sideburns, optional diagonal part notch, and subtle directional strand flutes).
#[allow(clippy::too_many_arguments)]
fn push_hair_cap_styled(
    out: &mut Vec<YuuVertex>,
    face_shape: i32,
    phi_front: f32,
    phi_side: f32,
    phi_back: f32,
    lift_top: f32,
    lift_edge: f32,
    sideburns: bool,
    part_theta: f32,
    strand_amp: f32,
    nu: usize,
    nv: usize,
    slot: MaterialSlot,
) {
    let head = SkinBind::rigid(j("head"));
    let tau = std::f32::consts::TAU;
    let total_rows = nv + 2;
    let mut grid = Vec::with_capacity(total_rows);

    for row_idx in 0..total_rows {
        let is_tuck = row_idx == 0;
        let v = if is_tuck { 0.0 } else { (row_idx - 1) as f32 / nv as f32 };
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let theta = (u - 0.5) * tau;
            let cz = theta.cos();
            let (front, back, side) = (cz.max(0.0), (-cz).max(0.0), 1.0 - cz.abs());

            let mut phi_max = phi_front * front + phi_side * side + phi_back * back;
            phi_max -= 0.05 * (-(theta / 0.52).powi(2)).exp();
            if sideburns {
                let sb = (-((theta + 1.24) / 0.24).powi(2)).exp()
                    + (-((theta - 1.24) / 0.24).powi(2)).exp();
                phi_max += 0.24 * sb;
            }
            if part_theta.abs() > 0.01 {
                phi_max -= 0.14 * (-((theta - part_theta) / 0.26).powi(2)).exp();
            }

            let phi = phi_max * (1.0 - v);
            let flute = if is_tuck || strand_amp <= 0.0 {
                0.0
            } else {
                strand_amp * (10.0 * theta).cos() * phi.sin() * (1.0 - v * 0.4)
            };
            let lift = if is_tuck {
                -0.005
            } else {
                lift_edge + (lift_top - lift_edge) * v.sqrt() + flute
            };
            let pos = head_surface_point(theta, phi, face_shape, lift);
            row.push(GridPt { pos, uv: [u, 1.0 - v], skin: head });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, true, false, true);
}

/// Helper to emit a list of swept Bezier locks from compact `[[x, y, z]; 4]` arrays.
fn push_locks(
    out: &mut Vec<YuuVertex>,
    specs: &[([[f32; 3]; 4], f32, f32)],
    n_len: usize,
    n_around: usize,
    slot: MaterialSlot,
    skin: SkinBind,
) {
    for &(raw, w, h) in specs {
        let pts = raw.map(Vec3::from_array);
        emit_swept_bezier_lock(out, pts, w, h, HEAD_CENTER, n_len, n_around, slot, skin, skin);
    }
}

/// Continuous sculpted curved bell bob (style 3) wrapping cleanly from the cheeks
/// around the ears and back to chin length with a smoothly rolled inner bottom bevel.
fn push_bob_bell(out: &mut Vec<YuuVertex>, fs: i32, covered_crown: bool, slot: MaterialSlot) {
    let head = SkinBind::rigid(j("head"));
    let pi = std::f32::consts::PI;
    let nu = 16usize;
    let y_bot = 1.092f32;
    let y_top = if covered_crown { 1.335 } else { 1.385 };
    // (v, inward_pull, y_nudge) — row 0 tucks cleanly inside toward neck, row 1 rolls softly under.
    let rows_spec: [(f32, f32, f32); 5] = [
        (0.00, -0.022, 0.018),
        (0.02, -0.004, 0.000),
        (0.32, 0.024, 0.000),
        (0.66, 0.028, 0.000),
        (1.00, 0.018, 0.000),
    ];
    let mut grid = Vec::with_capacity(rows_spec.len());

    for &(v, rad_base, y_off) in &rows_spec {
        let y = y_bot + v * (y_top - y_bot) + y_off;
        let is_inner = rad_base < 0.0;
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let th = 0.78 + u * (std::f32::consts::TAU - 1.56);
            let cheek_env = (u * (1.0 - u) * 4.0).sqrt().clamp(0.0, 1.0);
            let flute = if is_inner { 0.0 } else { 0.004 * (12.0 * th).cos() * (1.0 - 0.3 * v) };
            let rad_off = if is_inner {
                rad_base
            } else {
                (rad_base + 0.010 * (v * pi).sin() + flute) * (0.55 + 0.45 * cheek_env)
            };
            let phi = ((y - HEAD_CENTER.y) / 0.196).clamp(-0.96, 0.96).acos();
            let base = head_surface_point(th, phi, fs, rad_off);
            let jaw_hold = (1.0 - v) * (1.0 - v);
            let hold_r = if is_inner { 0.146 } else { 0.180 + flute };
            let px = base.x * (1.0 - 0.56 * jaw_hold) + (hold_r * th.sin()) * (0.56 * jaw_hold);
            let pz =
                base.z * (1.0 - 0.52 * jaw_hold) + (hold_r * 0.95 * th.cos()) * (0.52 * jaw_hold);
            row.push(GridPt { pos: Vec3::new(px, y, pz), uv: [u, 1.0 - v], skin: head });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, false, false, false);
}

/// Continuous thick flowing shoulder-draped hair silhouette for Long hair (style 4),
/// wrapping smoothly from the front cheeks around the ears and back down over the shoulders
/// — zero detached skinny sticks or flat paper sheets!
fn push_long_flowing_shell(out: &mut Vec<YuuVertex>, fs: i32, covered_crown: bool, slot: MaterialSlot) {
    let head_j = j("head");
    let chest = j("chest");
    let nu = 16usize;
    let y_bot = 0.875f32;
    let y_top = if covered_crown { 1.330 } else { 1.390 };
    // Row 0 = tucked inner bottom hem; rows 1..=6 = smooth S-wave shoulder drape up to crown.
    let v_steps: [(f32, bool); 7] = [
        (0.00, true),
        (0.00, false),
        (0.18, false),
        (0.38, false),
        (0.58, false),
        (0.80, false),
        (1.00, false),
    ];
    let mut grid = Vec::with_capacity(v_steps.len());

    for &(v, is_tuck) in &v_steps {
        let y = y_bot + v * (y_top - y_bot) + if is_tuck { 0.022 } else { 0.0 };
        let chest_w = ((1.06 - y) / 0.24).clamp(0.0, 1.0) * 0.34;
        let skin = SkinBind::blend2(head_j, chest, chest_w);
        // Gentle face-framing opening widens softly as hair drapes past cheeks onto shoulders.
        let front_open = 0.76 + 0.16 * (1.0 - v).powf(1.2);
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let th = front_open + u * (std::f32::consts::TAU - 2.0 * front_open);
            let edge_taper = (u * (1.0 - u) * 4.0).sqrt().clamp(0.0, 1.0);
            let flute = if is_tuck { 0.0 } else { 0.005 * (12.0 * th).cos() * (1.0 - 0.3 * v) };
            // Natural S-wave: hugs head at crown, gently curves inward at neck, flares over shoulders.
            let neck_tuck = -0.016 * (-((v - 0.42) / 0.24).powi(2)).exp();
            let shoulder_flare = 0.028 * (1.0 - v).powi(2);
            let z_wave = 0.012 * (v * std::f32::consts::PI * 1.5).sin();
            let rx = (if is_tuck { 0.162 } else { 0.194 + flute }) + neck_tuck + shoulder_flare;
            let rz = (if is_tuck { 0.146 } else { 0.184 + flute }) + neck_tuck * 0.7 + shoulder_flare * 0.8;

            let phi_s = ((y - HEAD_CENTER.y) / 0.196).clamp(-0.92, 0.92).acos();
            let scalp = head_surface_point(th, phi_s, fs, if is_tuck { -0.008 } else { 0.024 + flute });
            let drape = Vec3::new(rx * th.sin(), y, rz * th.cos() - 0.012 * (1.0 - v) + z_wave);
            let top_blend = (v * v).clamp(0.0, 1.0);
            let mut pos = drape * (1.0 - 0.65 * top_blend)
                + Vec3::new(scalp.x, y, scalp.z) * (0.65 * top_blend);
            // Softly feather the very front vertical cheek edges inward so they frame the face naturally.
            if !is_tuck {
                let edge_in = (1.0 - edge_taper) * 0.012 * (1.0 - v * 0.5);
                pos.x *= 1.0 - edge_in;
            }
            row.push(GridPt { pos, uv: [u, 1.0 - v], skin });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, false, false, false);
}

/// Lush, continuous, rounded scalloped curly hair dome (style 5) — Switch Mii / Animal
/// Crossing soft curly cloud silhouette with plump overlapping curl scallops and tucked rim.
fn push_curly_cloud(out: &mut Vec<YuuVertex>, fs: i32, covered_crown: bool, slot: MaterialSlot) {
    let head = SkinBind::rigid(j("head"));
    let tau = std::f32::consts::TAU;
    let (nu, nv) = if covered_crown { (14usize, 4usize) } else { (18usize, 6usize) };
    let total_rows = nv + 2;
    let mut grid = Vec::with_capacity(total_rows);

    for row_idx in 0..total_rows {
        let is_tuck = row_idx == 0;
        let v = if is_tuck { 0.0 } else { (row_idx - 1) as f32 / nv as f32 };
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let th = (u - 0.5) * tau;
            let cz = th.cos();
            let (front, back, side) = (cz.max(0.0), (-cz).max(0.0), 1.0 - cz.abs());
            let fringe_scallop = 0.075 * (4.0 * th).cos().abs().powf(0.55) * front;
            let phi_max = 0.92 * front + 1.62 * side + 2.16 * back + fringe_scallop;
            let phi = phi_max * (1.0 - v);

            // Plump rounded overlapping curl puffs (`|sin|^0.55` creates soft cloud domes + crisp valleys).
            let c1 = (3.5 * th + 0.5 * (2.5 * phi).sin()).sin().abs().powf(0.55)
                * (3.5 * phi + 0.4 * th).sin().abs().powf(0.55);
            let c2 = (5.5 * th - 2.0 * phi).cos().abs().powf(0.60);
            let env = (v * 2.8).clamp(0.30, 1.0) * (1.0 - 0.28 * v * v);
            let base_vol = if covered_crown {
                0.036 * (1.0 - 0.45 * v)
            } else {
                0.056 + 0.024 * (v * std::f32::consts::PI).sin() - 0.012 * front
            };
            let lift = if is_tuck {
                -0.006
            } else {
                base_vol * (0.56 + 0.44 * v.sqrt()) + (0.030 * c1 + 0.013 * c2) * env
            };
            let pos = head_surface_point(th, phi, fs, lift);
            row.push(GridPt { pos, uv: [u, 1.0 - v], skin: head });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, true, false, true);
}

/// Delicate soft wispy front-temple strands for pulled-back styles (Top Bun, Ponytail, Twin Puffs).
fn push_temple_wisps(out: &mut Vec<YuuVertex>, slot: MaterialSlot, head: SkinBind) {
    for s in [-1.0f32, 1.0] {
        let wisp = [(
            [
                [s * 0.062, 1.404, 0.112],
                [s * 0.102, 1.384, 0.144],
                [s * 0.138, 1.348, 0.130],
                [s * 0.156, 1.300, 0.094],
            ],
            0.024,
            0.012,
        )];
        push_locks(out, &wisp, 3, 4, slot, head);
    }
}

/// Smooth, flush-tucked center-parted curtain bangs sweeping cleanly into the side hair volume.
fn push_curtain_bangs(out: &mut Vec<YuuVertex>, slot: MaterialSlot, head: SkinBind) {
    for s in [-1.0f32, 1.0] {
        let bangs = [
            (
                [
                    [s * 0.008, 1.422, 0.088],
                    [s * 0.056, 1.398, 0.162],
                    [s * 0.114, 1.360, 0.158],
                    [s * 0.156, 1.298, 0.095],
                ],
                0.044,
                0.018,
            ),
            (
                [
                    [s * 0.004, 1.412, 0.106],
                    [s * 0.042, 1.384, 0.168],
                    [s * 0.084, 1.352, 0.166],
                    [s * 0.122, 1.318, 0.134],
                ],
                0.032,
                0.014,
            ),
        ];
        push_locks(out, &bangs, 3, 4, slot, head);
    }
}

fn push_hair_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.hair_style.rem_euclid(12);
    if style == 7 {
        return; // Bald
    }
    let hair = MaterialSlot::Hair;
    let accent = MaterialSlot::HatAccent;
    let fs = traits.face_shape;
    let head = SkinBind::rigid(j("head"));
    let covered_crown = matches!(traits.hat_style, 1 | 2);

    // Every non-bald style except Curly (owns its own scalloped dome) & Mohawk starts from a snug cap.
    if style != 5 && style != 11 {
        let (pf, ps, pb, lt, le, sb, part, amp) = match style {
            0 => (0.94, 1.44, 2.04, 0.030, 0.012, true, -0.35, 0.003),
            1 => (0.96, 1.44, 2.04, 0.034, 0.013, true, 0.0, 0.004),
            2 => (0.94, 1.48, 2.08, 0.030, 0.012, true, -0.52, 0.003),
            3 => (0.90, 1.54, 2.14, 0.028, 0.013, false, 0.0, 0.003),
            4 => (0.92, 1.54, 2.14, 0.028, 0.013, false, 0.0, 0.003),
            6 | 8 | 9 => (0.96, 1.46, 2.04, 0.018, 0.010, false, 0.0, 0.002),
            _ => (0.96, 1.46, 2.04, 0.024, 0.011, true, 0.0, 0.003),
        };
        let cap_nu = if covered_crown { 12 } else { 14 };
        push_hair_cap_styled(out, fs, pf, ps, pb, lt, le, sb, part, amp, cap_nu, 3, hair);
    }

    match style {
        0 => {
            // Short: neat crew/crop with flush-tucked layered swept forehead fringe.
            let fringe = [
                (
                    [[-0.072, 1.425, 0.088], [-0.018, 1.420, 0.158], [0.048, 1.396, 0.168], [0.114, 1.356, 0.132]],
                    0.040,
                    0.018,
                ),
                (
                    [[-0.112, 1.404, 0.072], [-0.074, 1.400, 0.146], [-0.018, 1.378, 0.170], [0.042, 1.356, 0.164]],
                    0.034,
                    0.016,
                ),
                (
                    [[0.086, 1.410, 0.080], [0.124, 1.390, 0.126], [0.150, 1.350, 0.114], [0.160, 1.300, 0.078]],
                    0.028,
                    0.014,
                ),
            ];
            push_locks(out, &fringe, 3, 4, hair, head);
        }
        1 => {
            // Spiky: fuller textured crown + 7 wide, crisply tapered swept-up hair locks!
            if covered_crown {
                for s in [-1.0f32, 1.0] {
                    let tuft = [(
                        [[s * 0.142, 1.344, 0.056], [s * 0.168, 1.318, 0.092], [s * 0.178, 1.290, 0.100], [s * 0.176, 1.268, 0.092]],
                        0.026,
                        0.015,
                    )];
                    push_locks(out, &tuft, 3, 4, hair, head);
                }
            } else {
                let tufts = [
                    ([[-0.018, 1.418, 0.068], [0.002, 1.466, 0.138], [0.030, 1.494, 0.172], [0.066, 1.498, 0.188]], 0.056, 0.022),
                    ([[-0.084, 1.406, 0.072], [-0.088, 1.450, 0.134], [-0.076, 1.474, 0.162], [-0.050, 1.472, 0.174]], 0.050, 0.020),
                    ([[0.068, 1.406, 0.066], [0.102, 1.448, 0.124], [0.128, 1.468, 0.146], [0.146, 1.456, 0.150]], 0.048, 0.020),
                    ([[-0.074, 1.426, -0.014], [-0.086, 1.478, 0.014], [-0.072, 1.504, 0.050], [-0.046, 1.502, 0.086]], 0.054, 0.022),
                    ([[0.070, 1.426, -0.014], [0.092, 1.478, 0.014], [0.108, 1.502, 0.050], [0.118, 1.494, 0.082]], 0.054, 0.022),
                    ([[0.0, 1.422, -0.082], [0.004, 1.476, -0.066], [0.014, 1.498, -0.032], [0.026, 1.490, 0.004]], 0.056, 0.022),
                    ([[-0.096, 1.396, 0.092], [-0.046, 1.388, 0.162], [0.018, 1.374, 0.174], [0.082, 1.356, 0.154]], 0.032, 0.014),
                ];
                push_locks(out, &tufts, 4, 4, hair, head);
            }
        }
        2 => {
            // Side Part: clean asymmetric diagonal sweep across forehead + left temple tuck.
            let sweeps = [
                ([[-0.094, 1.426, 0.068], [-0.014, 1.440, 0.160], [0.076, 1.404, 0.172], [0.154, 1.334, 0.118]], 0.050, 0.024),
                ([[-0.084, 1.412, 0.092], [-0.020, 1.408, 0.166], [0.052, 1.378, 0.174], [0.114, 1.340, 0.144]], 0.036, 0.018),
                ([[-0.112, 1.408, 0.060], [-0.148, 1.376, 0.112], [-0.168, 1.328, 0.104], [-0.168, 1.270, 0.068]], 0.032, 0.018),
            ];
            push_locks(out, &sweeps, 3, 4, hair, head);
        }
        3 => {
            // Bob: smooth sleek chin-length curved bell silhouette + flush soft bangs.
            push_bob_bell(out, fs, covered_crown, hair);
            push_curtain_bangs(out, hair, head);
        }
        4 => {
            // Long: fitted crown + continuous shoulder-draped flowing hair + flush parted bangs.
            push_long_flowing_shell(out, fs, covered_crown, hair);
            push_curtain_bangs(out, hair, head);
        }
        5 => push_curly_cloud(out, fs, covered_crown, hair),
        6 => {
            // Top Bun: slicked cap + neat crown bun + colored hair tie + soft temple wisps.
            if !covered_crown {
                let tie: Vec<Vec3> = (0..10)
                    .map(|i| {
                        let a = (i as f32 / 10.0) * std::f32::consts::TAU;
                        Vec3::new(0.064 * a.sin(), 1.444, -0.026 + 0.064 * a.cos())
                    })
                    .collect();
                emit_swept_tube(out, &tie, 0.015, 0.015, 4, true, accent, head);
                emit_parametric_surface(
                    out,
                    10,
                    6,
                    std::f32::consts::PI,
                    0.0,
                    hair,
                    true,
                    true,
                    |th, ph, dir| {
                        let tw = 1.0 + 0.045 * (3.0 * th + 2.5 * ph).sin() * ph.sin();
                        Vec3::new(dir.x * 0.084 * tw, 1.510 + dir.y * 0.072, -0.026 + dir.z * 0.084 * tw)
                    },
                    |_pos, _v| head,
                );
            }
            push_temple_wisps(out, hair, head);
        }
        8 => {
            // Ponytail: wrapped torus tie + graceful arcing ponytail + soft bangs.
            let tie: Vec<Vec3> = (0..9)
                .map(|i| {
                    let a = (i as f32 / 9.0) * std::f32::consts::TAU;
                    Vec3::new(0.050 * a.sin(), 1.335 + 0.050 * a.cos(), -0.194)
                })
                .collect();
            emit_swept_tube(out, &tie, 0.015, 0.015, 4, true, accent, head);
            let tail = [(
                [[0.0, 1.335, -0.192], [0.0, 1.356, -0.286], [0.0, 1.215, -0.312], [0.0, 1.020, -0.270]],
                0.072,
                0.062,
            )];
            push_locks(out, &tail, 5, 5, hair, head);
            if !covered_crown {
                push_temple_wisps(out, hair, head);
            }
        }
        9 => {
            // Twin Puffs: wrapped side ties + sculpted twin puffs.
            for s in [-1.0f32, 1.0] {
                let tie: Vec<Vec3> = (0..6)
                    .map(|i| {
                        let a = (i as f32 / 6.0) * std::f32::consts::TAU;
                        Vec3::new(s * 0.192, 1.365 + 0.040 * a.cos(), -0.028 + 0.040 * a.sin())
                    })
                    .collect();
                emit_swept_tube(out, &tie, 0.013, 0.013, 3, true, accent, head);
                emit_parametric_surface(
                    out,
                    6,
                    4,
                    std::f32::consts::PI,
                    0.0,
                    hair,
                    true,
                    true,
                    |th, ph, dir| {
                        let rip = 1.0 + 0.045 * (5.0 * th).sin() * ph.sin();
                        Vec3::new(s * 0.248 + dir.x * 0.074 * rip, 1.372 + dir.y * 0.076 * rip, -0.028 + dir.z * 0.074 * rip)
                    },
                    |_pos, _v| head,
                );
            }
            if !covered_crown {
                push_temple_wisps(out, hair, head);
            }
        }
        10 if !covered_crown => {
            let crest = [(
                [[0.0, 1.396, 0.148], [0.0, 1.525, 0.184], [0.0, 1.536, 0.036], [0.0, 1.458, -0.112]],
                0.104,
                0.068,
            )];
            push_locks(out, &crest, 5, 5, hair, head);
        }
        11 if !covered_crown => {
            let fin = [(
                [[0.0, 1.408, 0.142], [0.0, 1.540, 0.048], [0.0, 1.505, -0.132], [0.0, 1.215, -0.205]],
                0.046,
                0.074,
            )];
            push_locks(out, &fin, 5, 5, hair, head);
        }
        _ => {}
    }
}
