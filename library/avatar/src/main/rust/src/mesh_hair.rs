// Smooth parametric 3D hairstyles (12 distinct silhouettes: Short, Spiky,
// Side Part, Bob, Long, Curly/Afro, Top Bun, Bald, Ponytail, Twin Puffs,
// Pompadour, Mohawk) using contoured crown shells & swept tapered Bezier locks.
//
// Included by `mesh.rs` (same module scope).

/// Emit a smooth contoured hair shell directly over the parametric head surface,
/// with an organic hairline (`phi_front` across forehead, dipping to `phi_back` at nape).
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
    let head = SkinBind::rigid(j("head"));
    let tau = std::f32::consts::TAU;
    let mut grid = Vec::with_capacity(nv + 1);

    for iv in 0..=nv {
        let v = iv as f32 / nv as f32; // 0 = hairline edge, 1 = crown pole
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let theta = u * tau;
            let cz = theta.cos();
            let front = cz.max(0.0);
            let back = (-cz).max(0.0);
            let side = 1.0 - cz.abs();
            let phi_max = phi_front * front + phi_side * side + phi_back * back;
            let phi = phi_max * (1.0 - v);
            let lift = lift_edge + (lift_top - lift_edge) * v.sqrt();
            let pos = head_surface_point(theta, phi, face_shape, lift);
            row.push(GridPt { pos, uv: [u, 1.0 - v], skin: head });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, true, false, true);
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
    let chest = j("chest");
    let head_j = j("head");
    // When wearing a full covering cap or beanie, tuck crown-top protrusions cleanly underneath.
    let covered_crown = matches!(traits.hat_style, 1 | 2);

    if style != 5 && style != 11 {
        let (pf, ps, pb, lt) = match style {
            6 | 8 | 9 => (1.00, 1.46, 2.02, 0.014),
            3 | 4 => (0.96, 1.54, 2.15, 0.020),
            _ => (0.98, 1.50, 2.06, 0.018),
        };
        push_hair_crown_shell(out, fs, pf, ps, pb, lt, 0.008, 14, 4, hair);
    }

    match style {
        0 => {
            // Short: layered parted front sweep locks + neat tapered sideburns.
            let locks: [([Vec3; 4], f32, f32); 3] = [
                (
                    [
                        Vec3::new(-0.088, 1.425, 0.088),
                        Vec3::new(-0.032, 1.425, 0.162),
                        Vec3::new(0.042, 1.402, 0.180),
                        Vec3::new(0.115, 1.360, 0.158),
                    ],
                    0.038,
                    0.022,
                ),
                (
                    [
                        Vec3::new(-0.122, 1.402, 0.068),
                        Vec3::new(-0.090, 1.402, 0.146),
                        Vec3::new(-0.026, 1.380, 0.178),
                        Vec3::new(0.040, 1.356, 0.175),
                    ],
                    0.032,
                    0.019,
                ),
                (
                    [
                        Vec3::new(0.102, 1.410, 0.080),
                        Vec3::new(0.136, 1.392, 0.130),
                        Vec3::new(0.160, 1.348, 0.124),
                        Vec3::new(0.170, 1.292, 0.088),
                    ],
                    0.028,
                    0.017,
                ),
            ];
            for (pts, w, h) in locks {
                emit_swept_bezier_lock(out, pts, w, h, HEAD_CENTER, 3, 4, hair, head, head);
            }
            for s in [-1.0f32, 1.0] {
                let pts = [
                    Vec3::new(s * 0.170, 1.335, 0.036),
                    Vec3::new(s * 0.182, 1.295, 0.050),
                    Vec3::new(s * 0.178, 1.250, 0.050),
                    Vec3::new(s * 0.168, 1.215, 0.040),
                ];
                emit_swept_bezier_lock(out, pts, 0.024, 0.015, HEAD_CENTER, 3, 4, hair, head, head);
            }
        }
        1 => {
            // Spiky: 7 dynamic curved Bezier tapered hair spikes arcing from the crown
            // (tucked cleanly to swept side-locks beneath a baseball cap or beanie!).
            if covered_crown {
                for s in [-1.0f32, 1.0] {
                    let tuft = [
                        Vec3::new(s * 0.155, 1.340, 0.055),
                        Vec3::new(s * 0.188, 1.310, 0.095),
                        Vec3::new(s * 0.205, 1.278, 0.110),
                        Vec3::new(s * 0.215, 1.255, 0.115),
                    ];
                    emit_swept_bezier_lock(out, tuft, 0.030, 0.020, HEAD_CENTER, 3, 4, hair, head, head);
                }
            } else {
                let spikes: [([Vec3; 4], f32, f32); 7] = [
                    (
                        [
                            Vec3::new(0.0, 1.41, 0.04),
                            Vec3::new(0.0, 1.49, 0.09),
                            Vec3::new(0.0, 1.56, 0.12),
                            Vec3::new(0.0, 1.61, 0.14),
                        ],
                        0.046,
                        0.036,
                    ),
                    (
                        [
                            Vec3::new(-0.08, 1.40, 0.05),
                            Vec3::new(-0.12, 1.48, 0.09),
                            Vec3::new(-0.16, 1.54, 0.11),
                            Vec3::new(-0.19, 1.58, 0.12),
                        ],
                        0.042,
                        0.032,
                    ),
                    (
                        [
                            Vec3::new(0.08, 1.40, 0.05),
                            Vec3::new(0.12, 1.48, 0.09),
                            Vec3::new(0.16, 1.54, 0.11),
                            Vec3::new(0.19, 1.58, 0.12),
                        ],
                        0.042,
                        0.032,
                    ),
                    (
                        [
                            Vec3::new(-0.12, 1.36, -0.02),
                            Vec3::new(-0.19, 1.42, -0.03),
                            Vec3::new(-0.24, 1.46, -0.04),
                            Vec3::new(-0.27, 1.48, -0.04),
                        ],
                        0.040,
                        0.030,
                    ),
                    (
                        [
                            Vec3::new(0.12, 1.36, -0.02),
                            Vec3::new(0.19, 1.42, -0.03),
                            Vec3::new(0.24, 1.46, -0.04),
                            Vec3::new(0.27, 1.48, -0.04),
                        ],
                        0.040,
                        0.030,
                    ),
                    (
                        [
                            Vec3::new(-0.06, 1.41, -0.06),
                            Vec3::new(-0.08, 1.49, -0.12),
                            Vec3::new(-0.10, 1.55, -0.16),
                            Vec3::new(-0.11, 1.58, -0.20),
                        ],
                        0.042,
                        0.032,
                    ),
                    (
                        [
                            Vec3::new(0.06, 1.41, -0.06),
                            Vec3::new(0.08, 1.49, -0.12),
                            Vec3::new(0.10, 1.55, -0.16),
                            Vec3::new(0.11, 1.58, -0.20),
                        ],
                        0.042,
                        0.032,
                    ),
                ];
                for (pts, w, h) in spikes {
                    emit_swept_bezier_lock(out, pts, w, h, HEAD_CENTER, 3, 4, hair, head, head);
                }
            }
        }
        2 => {
            // Side Part: lush sculpted asymmetric curved wave sweeping across the forehead.
            let wave_main = [
                Vec3::new(-0.110, 1.425, 0.058),
                Vec3::new(-0.022, 1.452, 0.168),
                Vec3::new(0.082, 1.415, 0.184),
                Vec3::new(0.168, 1.335, 0.128),
            ];
            emit_swept_bezier_lock(out, wave_main, 0.054, 0.032, HEAD_CENTER, 5, 5, hair, head, head);
            let wave_sub = [
                Vec3::new(-0.122, 1.402, 0.052),
                Vec3::new(-0.158, 1.368, 0.110),
                Vec3::new(-0.176, 1.318, 0.106),
                Vec3::new(-0.176, 1.258, 0.068),
            ];
            emit_swept_bezier_lock(out, wave_sub, 0.036, 0.022, HEAD_CENTER, 4, 4, hair, head, head);
        }
        3 => {
            // Smooth Lofted Bob: volumetric curved chin-length cheek locks + sculpted back bob
            // (solid closed swept volumes so zero hollow underside is ever visible!).
            for s in [-1.0f32, 1.0] {
                let cheek_lock = [
                    Vec3::new(s * 0.155, 1.375, 0.015),
                    Vec3::new(s * 0.198, 1.275, 0.032),
                    Vec3::new(s * 0.196, 1.165, 0.024),
                    Vec3::new(s * 0.148, 1.095, 0.020),
                ];
                emit_swept_bezier_lock(out, cheek_lock, 0.056, 0.044, HEAD_CENTER, 4, 5, hair, head, head);
                let back_side = [
                    Vec3::new(s * 0.115, 1.365, -0.095),
                    Vec3::new(s * 0.145, 1.255, -0.158),
                    Vec3::new(s * 0.132, 1.150, -0.162),
                    Vec3::new(s * 0.088, 1.095, -0.125),
                ];
                emit_swept_bezier_lock(out, back_side, 0.068, 0.048, HEAD_CENTER, 4, 5, hair, head, head);
                let bang = [
                    Vec3::new(0.0, 1.430, 0.102),
                    Vec3::new(s * 0.064, 1.412, 0.172),
                    Vec3::new(s * 0.136, 1.370, 0.164),
                    Vec3::new(s * 0.182, 1.298, 0.110),
                ];
                emit_swept_bezier_lock(out, bang, 0.040, 0.022, HEAD_CENTER, 3, 4, hair, head, head);
            }
            let back_mid = [
                Vec3::new(0.0, 1.360, -0.125),
                Vec3::new(0.0, 1.245, -0.192),
                Vec3::new(0.0, 1.145, -0.188),
                Vec3::new(0.0, 1.092, -0.145),
            ];
            emit_swept_bezier_lock(out, back_mid, 0.082, 0.050, HEAD_CENTER, 4, 5, hair, head, head);
        }
        4 => {
            // Long Flowing Layered Locks: graceful back mane curving over shoulders + framing side locks.
            let (nv, nu) = (6usize, 12usize);
            let mut grid = Vec::with_capacity(nv + 1);
            for iv in 0..=nv {
                let v = iv as f32 / nv as f32;
                let y = 0.820 + v * 0.540;
                let flare = 1.0 + 0.16 * (1.0 - v) * (1.0 - v);
                let z_wave = -0.182 - 0.026 * (1.0 - v) + 0.014 * (v * std::f32::consts::TAU).sin();
                let chest_w = ((1.08 - y) / 0.28).clamp(0.0, 1.0) * 0.42;
                let skin = SkinBind::blend2(head_j, chest, chest_w);
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let th = 0.42 * std::f32::consts::PI + u * (1.16 * std::f32::consts::PI);
                    let pos = Vec3::new(0.214 * flare * th.sin(), y, z_wave + 0.056 * (th.cos() + 1.0));
                    row.push(GridPt { pos, uv: [u, 1.0 - v], skin });
                }
                grid.push(row);
            }
            emit_smooth_grid(out, &grid, hair, false, false, false);

            let tip_skin = SkinBind::blend2(head_j, chest, 0.30);
            for s in [-1.0f32, 1.0] {
                let side_lock = [
                    Vec3::new(s * 0.165, 1.355, 0.036),
                    Vec3::new(s * 0.208, 1.220, 0.044),
                    Vec3::new(s * 0.214, 1.060, 0.034),
                    Vec3::new(s * 0.196, 0.905, 0.052),
                ];
                emit_swept_bezier_lock(out, side_lock, 0.046, 0.026, HEAD_CENTER, 5, 4, hair, head, tip_skin);
                let bang = [
                    Vec3::new(0.0, 1.425, 0.105),
                    Vec3::new(s * 0.068, 1.408, 0.172),
                    Vec3::new(s * 0.138, 1.366, 0.164),
                    Vec3::new(s * 0.184, 1.300, 0.110),
                ];
                emit_swept_bezier_lock(out, bang, 0.038, 0.020, HEAD_CENTER, 3, 4, hair, head, head);
            }
        }
        5 => {
            // Sculpted Afro / Curly Wave Shell: ONE lush volumetric organic cloud-curl dome!
            let tau = std::f32::consts::TAU;
            let (nu, nv) = (16usize, 9usize);
            let mut grid = Vec::with_capacity(nv + 1);
            for iv in 0..=nv {
                let v = iv as f32 / nv as f32;
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let theta = u * tau;
                    let cz = theta.cos();
                    let front = cz.max(0.0);
                    let back = (-cz).max(0.0);
                    let side = 1.0 - cz.abs();
                    let phi_max = 0.98 * front + 1.68 * side + 2.20 * back;
                    let phi = phi_max * (1.0 - v);
                    let env = (v * (1.0 - v * 0.25)).clamp(0.0, 1.0) * (phi.sin().powf(0.45));
                    let curls = 0.022 * (7.0 * theta).sin() * (5.0 * phi).sin()
                        + 0.015 * (11.0 * theta - 4.0 * phi).cos();
                    let vol = if covered_crown { 0.042 } else { 0.072 + 0.026 * v - 0.016 * front };
                    let lift = (vol * (0.42 + 0.58 * v.sqrt()) + curls * env).max(0.016);
                    let pos = head_surface_point(theta, phi, fs, lift);
                    row.push(GridPt { pos, uv: [u, 1.0 - v], skin: head });
                }
                grid.push(row);
            }
            emit_smooth_grid(out, &grid, hair, true, false, true);
        }
        6 => {
            // Sleek Top Bun: wrapped torus hair tie + plump spiraled sculpted bun.
            if !covered_crown {
                let mut tie = Vec::with_capacity(12);
                for i in 0..12 {
                    let a = (i as f32 / 12.0) * std::f32::consts::TAU;
                    tie.push(Vec3::new(0.068 * a.sin(), 1.456, -0.024 + 0.068 * a.cos()));
                }
                emit_swept_tube(out, &tie, 0.015, 0.015, 4, true, accent, head);
                emit_parametric_surface(
                    out,
                    12,
                    7,
                    std::f32::consts::PI,
                    0.0,
                    hair,
                    true,
                    true,
                    |theta, phi, dir| {
                        let twist = 1.0 + 0.05 * (3.0 * theta + 2.5 * phi).sin() * phi.sin();
                        Vec3::new(
                            dir.x * 0.088 * twist,
                            1.530 + dir.y * 0.076,
                            -0.024 + dir.z * 0.088 * twist,
                        )
                    },
                    |_pos, _v| head,
                );
            }
        }
        8 => {
            // Ponytail: wrapped torus tie + graceful arcing curved ponytail plume.
            let mut tie = Vec::with_capacity(10);
            for i in 0..10 {
                let a = (i as f32 / 10.0) * std::f32::consts::TAU;
                tie.push(Vec3::new(0.052 * a.sin(), 1.335 + 0.052 * a.cos(), -0.198));
            }
            emit_swept_tube(out, &tie, 0.015, 0.015, 4, true, accent, head);
            let tail = [
                Vec3::new(0.0, 1.335, -0.196),
                Vec3::new(0.0, 1.360, -0.295),
                Vec3::new(0.0, 1.215, -0.325),
                Vec3::new(0.0, 1.015, -0.280),
            ];
            emit_swept_bezier_lock(out, tail, 0.076, 0.066, HEAD_CENTER, 5, 6, hair, head, head);
        }
        9 => {
            // Twin Puffs / Pigtails: wrapped side ties + sculpted wavy twin puffs.
            for s in [-1.0f32, 1.0] {
                let mut tie = Vec::with_capacity(7);
                for i in 0..7 {
                    let a = (i as f32 / 7.0) * std::f32::consts::TAU;
                    tie.push(Vec3::new(s * 0.195, 1.365 + 0.042 * a.cos(), -0.030 + 0.042 * a.sin()));
                }
                emit_swept_tube(out, &tie, 0.013, 0.013, 3, true, accent, head);
                emit_parametric_surface(
                    out,
                    7,
                    4,
                    std::f32::consts::PI,
                    0.0,
                    hair,
                    true,
                    true,
                    |theta, phi, dir| {
                        let ripple = 1.0 + 0.05 * (5.0 * theta).sin() * phi.sin();
                        Vec3::new(
                            s * 0.252 + dir.x * 0.076 * ripple,
                            1.372 + dir.y * 0.078 * ripple,
                            -0.030 + dir.z * 0.076 * ripple,
                        )
                    },
                    |_pos, _v| head,
                );
            }
        }
        10 => {
            // Pompadour: dramatic swept curved crest lofting up and rolling smoothly back.
            if !covered_crown {
                let crest = [
                    Vec3::new(0.0, 1.395, 0.155),
                    Vec3::new(0.0, 1.545, 0.192),
                    Vec3::new(0.0, 1.555, 0.035),
                    Vec3::new(0.0, 1.465, -0.120),
                ];
                emit_swept_bezier_lock(out, crest, 0.110, 0.072, HEAD_CENTER, 5, 6, hair, head, head);
            }
        }
        _ => {
            // Mohawk (11): continuous sculptural central crest fin running forehead to nape.
            if !covered_crown {
                let fin = [
                    Vec3::new(0.0, 1.410, 0.148),
                    Vec3::new(0.0, 1.570, 0.050),
                    Vec3::new(0.0, 1.525, -0.138),
                    Vec3::new(0.0, 1.210, -0.212),
                ];
                emit_swept_bezier_lock(out, fin, 0.048, 0.082, HEAD_CENTER, 6, 5, hair, head, head);
            }
        }
    }
}
