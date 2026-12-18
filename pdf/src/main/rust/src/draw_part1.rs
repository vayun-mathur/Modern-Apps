/// Emit one text primitive per glyph, each positioned at its exact device-space
/// origin computed from the PDF glyph widths + text state. Drawing glyph-by-glyph
/// (rather than one run) keeps kerned/justified text aligned even though a
/// substitute system font renders the glyph shapes. Returns the total advance in
/// text space so the caller can step the text matrix.
///
/// `ambient_resources` is the resource dictionary in force at the showing
/// operator. Only Type 3 needs it: §9.6.5 makes a Type 3 font's own `/Resources`
/// optional and says the names "shall be looked up in the resource dictionary of
/// the page on which the font is used" when it is absent.
#[allow(clippy::too_many_arguments)]
pub(crate) fn show_string_in(
    doc: &Document,
    prims: &mut Vec<Prim>,
    gs: &GraphicsState,
    fonts: &HashMap<Vec<u8>, FontInfo>,
    text_matrix: &Mat,
    bytes: &[u8],
    depth: u32,
    ambient_resources: Option<&lopdf::Dictionary>,
) -> f64 {
    let tfs = gs.font_size;
    let th = gs.h_scale;
    let trm = mat_mul(text_matrix, &gs.ctm);
    // Effective 2x2 glyph matrix in display (y-up) space: [Tfs*Th, 0, 0, Tfs] * Trm.
    // Deriving angle and flip from this handles negative Tf (e.g. CAD/cairo/Skia
    // y-flipped user spaces) and negative Tz without clamping size to 1px.
    let ga = tfs * th * trm[0];
    let gb = tfs * th * trm[1];
    let gc = tfs * trm[2];
    let gd = tfs * trm[3];
    let angle_deg = if ga.abs() > 1e-12 || gb.abs() > 1e-12 {
        finite_or_zero((gb.atan2(ga) * 180.0 / std::f64::consts::PI) as f32)
    } else {
        finite_or_zero((trm[1].atan2(trm[0]) * 180.0 / std::f64::consts::PI) as f32)
    };
    let y_scale = (trm[2] * trm[2] + trm[3] * trm[3]).sqrt();
    // Device-space horizontal scale, used to convert glyph advances (user space)
    // into the device advance carried on the wire for text selection/search.
    let x_scale = (trm[0] * trm[0] + trm[1] * trm[1]).sqrt();
    let aniso = if y_scale > 1e-9 { x_scale / y_scale } else { 1.0 };
    let wire_h_scale = th.abs() * if aniso.is_finite() { aniso.clamp(0.01, 100.0) } else { 1.0 };
    let wire_h_scale = {
        let v = wire_h_scale as f32;
        if v.is_finite() {
            v
        } else {
            1.0
        }
    };
    // Positive size when upright after rotating by `angle_deg`; negative only when
    // the glyph matrix is reflected (`det < 0`), which Kotlin mirrors across the baseline.
    let abs_size = finite_or_zero((tfs.abs() * y_scale) as f32);
    let g_det = ga * gd - gb * gc;
    let size = if g_det < 0.0 && abs_size > 0.0 { -abs_size } else { abs_size };
    // Modes 3 (invisible) and 7 (clip only) advance the pen but paint nothing.
    let drawable = gs.render_mode != 3 && gs.render_mode != 7;
    // Mode 3 is how a scan carries its OCR layer: nothing is painted, but the run
    // must still reach the text index or the document is unsearchable. `argb: 0`
    // here plus the `rm != 3` paint guard in SafePdfViewerScreen.kt keep it unseen.
    let invisible = gs.render_mode == 3;
    let clip_only = gs.render_mode == 7;

    let fi = match fonts.get(&gs.font_key) {
        Some(fi) => fi,
        None => {
            // No font metrics: emit the run at the origin and estimate advance.
            let run_advance = bytes.len() as f64 * 0.5 * tfs * th;
            // Mode 7 is included deliberately. §9.3.6 Table 106 separates 4-6 from 7
            // only by whether ink is laid down; their §9.4.3 clip contribution is
            // identical, and 4-6 already emit here. Excluding 7 made the operator a
            // total no-op whenever the font resource was missing, which also broke the
            // commitment in `hidden_render_mode`: it maps a 4-6 run inside an OFF
            // optional-content group to 7 precisely so the clip still contributes, and
            // that clip then disappeared. This gate and the latch must stay IDENTICAL:
            // `latches_text_clip`'s no-font arm is `!bytes.is_empty()`, the same
            // condition as here, so every clip it latches has a record to accumulate
            // from. The latch does NOT follow prim emission — that predicate was
            // considered and rejected there, and a run whose glyphs all drop still
            // latches and clips to EMPTY. So narrowing this gate alone would not drop
            // the clip, it would apply an empty one and blank the rest of the text
            // object. The outline is a substitute face, so the shape is approximate;
            // that is the same approximation 4-6 already accept.
            if (drawable || invisible || clip_only) && !bytes.is_empty() {
                let (x, y) = transform(&trm, 0.0, gs.rise);
                let text: String = bytes.iter().filter_map(|&b| char::from_u32(b as u32)).collect();
                if !text.is_empty() {
                    prims.push(Prim::Text {
                        x: x as f32,
                        y: y as f32,
                        size,
                        argb: if invisible || clip_only {
                            0
                        } else {
                            apply_alpha_to_argb(gs.fill, gs.alpha_fill)
                        },
                        text,
                        stroke_argb: None,
                        stroke_width: None,
                        // The DEVICE advance of the whole run, which is what the
                        // wire contract says this field is and what the selection
                        // layer rescales a non-painted run to. `size` was one
                        // glyph's worth for a run of any length, so a mode-3 OCR
                        // run with no font resource had every selection rectangle
                        // piled onto its first character.
                        advance: finite_or_zero((run_advance.abs() * x_scale) as f32)
                            .max(abs_size * 0.1),
                        render_mode: gs.render_mode as u8,
                        blend: gs.blend_mode,
                        is_bold: false,
                        is_italic: false,
                        font_family: 0,
                        outline: false,
                        h_scale: wire_h_scale,
                        angle: angle_deg,
                    });
                }
            }
            return run_advance;
        }
    };

    // Type 3 fonts: draw each glyph by interpreting its CharProc content stream.
    if let Some(t3) = &fi.t3 {
        return show_string_type3(
            doc,
            prims,
            gs,
            fi,
            t3,
            text_matrix,
            bytes,
            depth,
            ambient_resources,
        );
    }

    let mut pen = 0.0_f64;
    // §8.4.3.2: the line width is a distance in USER space, so the pen is scaled by
    // the CTM alone. The text matrix and font size scale the GLYPH, not the pen —
    // §9.3.6 does not override this. Scaling by Trm made a `12 0 0 12 ...` Tm (the
    // shape cairo emits) paint a 0.5pt pen as 6pt, closing every counter.
    let ctm = &gs.ctm;
    let sx_ctm = (ctm[0] * ctm[0] + ctm[1] * ctm[1]).sqrt();
    let sy_ctm = (ctm[2] * ctm[2] + ctm[3] * ctm[3]).sqrt();
    let ctm_avg_scale = (sx_ctm + sy_ctm) * 0.5;
    let device_stroke_w = (gs.line_width * ctm_avg_scale) as f32;
    // Pre-scale active dash pattern to device space for stroked glyph outlines (§8.4.3.6).
    let device_dash: Vec<f32> = if gs.dash.is_empty() {
        Vec::new()
    } else {
        let mut d: Vec<f32> =
            gs.dash.iter().map(|&v| finite_or_zero((v * ctm_avg_scale).max(0.0) as f32)).collect();
        if d.len() % 2 == 1 {
            let copy = d.clone();
            d.extend(copy);
        }
        d
    };
    let device_dash_phase = finite_or_zero((gs.dash_phase * ctm_avg_scale) as f32);
    // Constant per-font attributes hoisted out of the per-glyph closure.
    let bold = fi.style.bold;
    let italic = fi.style.italic;
    let family = fi.family;
    let has_program = fi.glyph_program.is_some();
    // Vertical writing mode (WMode 1): glyphs advance down the page and are
    // positioned by the /W2 //DW2 position vector (PDF 9.4.4).
    let vertical = fi.wmode == 1;

    fi.for_each_code(bytes, |code, is_space| {
        let w0 = fi.width(code); // horizontal glyph width (em)
        let tx = w0 * tfs + gs.char_spacing + if is_space { gs.word_spacing } else { 0.0 };
        let glyph_advance_user = tx * th; // accurate advance using /Widths /W
                                          // Placement point (text space) and pen advance depend on writing mode.
                                          // Vertical (ISO 32000-1 §9.4.4, §9.7.4.3): per-CID (w1_y, v_x, v_y) from
                                          // /W2 falling back to /DW2, and `ty = w1_y * Tfs + Tc + Tw`.
        let (place_x, place_y, advance) = if vertical {
            let cid = fi.to_cid(code);
            let (w1y, vx) =
                fi.vertical_metrics.get(&cid).copied().unwrap_or((fi.default_vertical.1, 0.5 * w0));
            let vy = fi.vertical_vy(cid);
            let extra = gs.char_spacing + if is_space { gs.word_spacing } else { 0.0 };
            (-vx * tfs * th, pen - vy * tfs + gs.rise, w1y * tfs + extra)
        } else {
            (pen, gs.rise, glyph_advance_user)
        };
        // Render modes 0-7 (PDF 9.3.6, Table 106) all emit something: 0-2 ink,
        // 4-6 ink plus clip, 7 clip only, and 3 an invisible record that keeps the
        // text selectable and searchable. An out-of-range Tr emits nothing.
        if (0..=7).contains(&gs.render_mode) {
            let (x, y) = transform(&trm, place_x, place_y);
            let mut s = String::new();
            fi.push_code(code, &mut s);
            {
                let fill_alpha = gs.alpha_fill;
                let stroke_alpha = gs.alpha_stroke;
                let has_fill = matches!(gs.render_mode, 0 | 2 | 4 | 6);
                let has_stroke = matches!(gs.render_mode, 1 | 2 | 5 | 6);
                let clip_only = gs.render_mode == 7;
                let invisible = gs.render_mode == 3;
                let rm = gs.render_mode as u8;
                let glyph_device_adv = if vertical {
                    (advance.abs() * y_scale) as f32
                } else {
                    (glyph_advance_user.abs() * x_scale) as f32
                };
                let glyph_device_adv = finite_or_zero(glyph_device_adv);
                let outline = if has_program && matches!(gs.render_mode, 0..=2 | 4..=6) {
                    crate::outlines::glyph_outline_ops_detailed(fi, code)
                } else {
                    crate::outlines::OutlineOpsOutcome::Missing
                };
                match outline {
                    crate::outlines::OutlineOpsOutcome::Drawn { ops, font_matrix } => {
                        // Glyph space (font units) -> device: FontMatrix · [Tfs·Th,0,0,Tfs] ·
                        // translate(place_x, place_y) · Tm · CTM, emitted as exact Bezier PathOps.
                        let scale_m: Mat = [tfs * th, 0.0, 0.0, tfs, 0.0, 0.0];
                        let place = translate(place_x, place_y);
                        let m1 = mat_mul(&scale_m, &mat_mul(&place, &trm));
                        let glyph_ctm = mat_mul(&font_matrix, &m1);
                        if prims.len() < MAX_PRIMITIVES {
                            crate::draw::emit_glyph_path_ops(
                                prims,
                                &ops,
                                &glyph_ctm,
                                &gs,
                                has_fill,
                                has_stroke,
                                device_stroke_w,
                                &device_dash,
                                device_dash_phase,
                            );
                            if !s.is_empty() {
                                let clip_mode = matches!(gs.render_mode, 4..=6);
                                prims.push(Prim::Text {
                                    x: x as f32,
                                    y: y as f32,
                                    size,
                                    argb: if clip_mode {
                                        0
                                    } else {
                                        apply_alpha_to_argb(gs.fill, fill_alpha)
                                    },
                                    text: s.clone(),
                                    advance: glyph_device_adv.max(abs_size * 0.1),
                                    stroke_argb: None,
                                    stroke_width: None,
                                    render_mode: rm,
                                    blend: gs.blend_mode,
                                    is_bold: bold,
                                    is_italic: italic,
                                    font_family: family,
                                    outline: !clip_mode,
                                    h_scale: wire_h_scale,
                                    angle: angle_deg,
                                });
                            }
                        }
                    }
                    crate::outlines::OutlineOpsOutcome::BlankInFont => {
                        // Valid embedded font with an intentionally empty or `.notdef`
                        // glyph: never fall through to the Android substitute typeface
                        // (pdf.js canvas.js:3041). Still emit a non-painting Text record
                        // so spaces/invisible glyphs remain searchable and selectable.
                        if !s.is_empty() && prims.len() < MAX_PRIMITIVES {
                            let clip_mode = matches!(gs.render_mode, 4..=6);
                            prims.push(Prim::Text {
                                x: x as f32,
                                y: y as f32,
                                size,
                                argb: 0,
                                text: s.clone(),
                                advance: glyph_device_adv.max(abs_size * 0.1),
                                stroke_argb: None,
                                stroke_width: None,
                                render_mode: rm,
                                blend: gs.blend_mode,
                                is_bold: bold,
                                is_italic: italic,
                                font_family: family,
                                outline: !clip_mode,
                                h_scale: wire_h_scale,
                                angle: angle_deg,
                            });
                        }
                    }
                    crate::outlines::OutlineOpsOutcome::Missing => {
                        if !s.is_empty() && prims.len() < MAX_PRIMITIVES {
                            // Vertical substitute glyph adjustments (pdf.js fonts_utils.js:169-223):
                            // swap vertical presentation forms and rotate dash/wave/equals glyphs.
                            let (paint_s, glyph_angle) = if vertical {
                                vertical_substitute_glyph(&s, angle_deg)
                            } else {
                                (s.clone(), angle_deg)
                            };
                            if has_fill {
                                prims.push(Prim::Text {
                                    x: x as f32,
                                    y: y as f32,
                                    size,
                                    argb: apply_alpha_to_argb(gs.fill, fill_alpha),
                                    text: paint_s,
                                    advance: glyph_device_adv.max(abs_size * 0.1),
                                    stroke_argb: if has_stroke {
                                        Some(apply_alpha_to_argb(gs.stroke, stroke_alpha))
                                    } else {
                                        None
                                    },
                                    stroke_width: if has_stroke {
                                        Some(device_stroke_w)
                                    } else {
                                        None
                                    },
                                    render_mode: rm,
                                    blend: gs.blend_mode,
                                    is_bold: bold,
                                    is_italic: italic,
                                    font_family: family,
                                    outline: false,
                                    h_scale: wire_h_scale,
                                    angle: glyph_angle,
                                });
                            } else if has_stroke {
                                prims.push(Prim::Text {
                                    x: x as f32,
                                    y: y as f32,
                                    size,
                                    argb: apply_alpha_to_argb(gs.stroke, stroke_alpha),
                                    text: paint_s,
                                    advance: glyph_device_adv.max(abs_size * 0.1),
                                    stroke_argb: Some(apply_alpha_to_argb(gs.stroke, stroke_alpha)),
                                    stroke_width: Some(device_stroke_w),
                                    render_mode: rm,
                                    blend: gs.blend_mode,
                                    is_bold: bold,
                                    is_italic: italic,
                                    font_family: family,
                                    outline: false,
                                    h_scale: wire_h_scale,
                                    angle: glyph_angle,
                                });
                            } else if clip_only || invisible {
                                prims.push(Prim::Text {
                                    x: x as f32,
                                    y: y as f32,
                                    size,
                                    argb: 0,
                                    text: s.clone(),
                                    advance: glyph_device_adv.max(abs_size * 0.1),
                                    stroke_argb: None,
                                    stroke_width: None,
                                    render_mode: rm,
                                    blend: gs.blend_mode,
                                    is_bold: bold,
                                    is_italic: italic,
                                    font_family: family,
                                    outline: false,
                                    h_scale: wire_h_scale,
                                    angle: glyph_angle,
                                });
                            }
                        }
                    }
                }
            }
        }
        pen += advance;
    });
    // No `prims.truncate(MAX_PRIMITIVES)` here. MAX_PRIMITIVES bounds PAINT
    // primitives, and every push above is already gated on it, so a truncate can
    // only ever fire on primitives this call did not emit — cutting the tail off
    // a caller's ClipPush/ClipPop or SoftMaskPush/Pop bracket and leaving the
    // renderer's stack unbalanced for the rest of the page. Structural prims are
    // bounded transitively instead: each needs its own operator, and the operator
    // loop is capped at MAX_CONTENT_OPS with nesting capped at MAX_CLIP_DEPTH.
    pen
}

/// Clip and transparency-group brackets left open in `slice`, outermost first.
/// `true` = clip, `false` = group. Soft-mask prims are ignored: a soft mask is
/// not closable by appending a pop (see the per-glyph cap in `show_string_type3`).
fn open_brackets(slice: &[Prim]) -> Vec<bool> {
    let mut open: Vec<bool> = Vec::new();
    for p in slice {
        match p {
            Prim::ClipPush { .. } => open.push(true),
            Prim::GroupPush { .. } => open.push(false),
            Prim::ClipPop | Prim::GroupPop => {
                open.pop();
            }
            _ => {}
        }
    }
    open
}

/// Map a substitute vertical glyph (`WMode=1`) to its Unicode vertical
/// presentation form (`U+FE10..FE48`) or rotate it -90° for prolonged marks,
/// wave dashes, and fullwidth equals (pdf.js `fonts_utils.js:169-223`).
fn vertical_substitute_glyph(s: &str, base_angle: f32) -> (String, f32) {
    let mut chars = s.chars();
    let (Some(c), None) = (chars.next(), chars.next()) else {
        return (s.to_string(), base_angle);
    };
    let mapped = match c as u32 {
        0x2013 => Some(0xFE32),
        0x2014 => Some(0xFE31),
        0x2025 => Some(0xFE30),
        0x2026 => Some(0xFE19),
        0x3001 => Some(0xFE11),
        0x3002 => Some(0xFE12),
        0x3008 => Some(0xFE3F),
        0x3009 => Some(0xFE40),
        0x300A => Some(0xFE3D),
        0x300B => Some(0xFE3E),
        0x300C => Some(0xFE41),
        0x300D => Some(0xFE42),
        0x300E => Some(0xFE43),
        0x300F => Some(0xFE44),
        0x3010 => Some(0xFE3B),
        0x3011 => Some(0xFE3C),
        0x3014 => Some(0xFE39),
        0x3015 => Some(0xFE3A),
        0x3016 => Some(0xFE17),
        0x3017 => Some(0xFE18),
        0xFE4F => Some(0xFE34),
        0xFF01 => Some(0xFE15),
        0xFF08 => Some(0xFE35),
        0xFF09 => Some(0xFE36),
        0xFF0C => Some(0xFE10),
        0xFF1A => Some(0xFE13),
        0xFF1B => Some(0xFE14),
        0xFF1F => Some(0xFE16),
        0xFF3B => Some(0xFE47),
        0xFF3D => Some(0xFE48),
        0xFF3F => Some(0xFE33),
        0xFF5B => Some(0xFE37),
        0xFF5D => Some(0xFE38),
        _ => None,
    };
    if let Some(cp) = mapped.and_then(char::from_u32) {
        return (cp.to_string(), base_angle);
    }
    let needs_rotate = matches!(
        c as u32,
        0x2010
            | 0x2015
            | 0x2016
            | 0x3018
            | 0x3019
            | 0x301C
            | 0x30A0
            | 0x30FC
            | 0xFF1D
            | 0xFF5C
            | 0xFF5E
            | 0xFF5F
            | 0xFF60
    );
    if needs_rotate {
        (s.to_string(), base_angle - 90.0)
    } else {
        (s.to_string(), base_angle)
    }
}

/// Append the matching pops for `open`, innermost first.
fn push_closers(prims: &mut Vec<Prim>, mut open: Vec<bool>) {
    while let Some(is_clip) = open.pop() {
        prims.push(if is_clip { Prim::ClipPop } else { Prim::GroupPop });
    }
}
