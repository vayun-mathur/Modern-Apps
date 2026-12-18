/// Flattened glyph contours in font units, paired with the font's units-per-em.
pub(crate) type GlyphContours = (Vec<Vec<(f64, f64)>>, f64);

/// Return the detailed outline outcome for `code`, including the full 6-element
/// `FontMatrix` and distinguishing blank embedded glyphs (`BlankInFont`) from
/// unparseable/missing font programs (`Missing`).
pub(crate) fn glyph_outline_detailed(fi: &FontInfo, code: u32) -> OutlineOutcome {
    let Some(program) = fi.glyph_program.as_deref() else {
        return OutlineOutcome::Missing;
    };
    match program {
        GlyphProgram::Type1(t1) => {
            let Some(contours) = fi
                .glyph_names
                .get(&code)
                .and_then(|n| t1.glyphs.get(n))
                .or_else(|| t1.encoding.get(&code).and_then(|n| t1.glyphs.get(n)))
            else {
                return OutlineOutcome::BlankInFont;
            };
            if contours.is_empty() {
                return OutlineOutcome::BlankInFont;
            }
            OutlineOutcome::Drawn { contours: contours.clone(), font_matrix: t1.font_matrix }
        }
        GlyphProgram::Sfnt { data, upm } => {
            let Ok(face) = ttf_parser::Face::parse(data, 0) else {
                return OutlineOutcome::Missing;
            };
            let Some(gid) = resolve_gid(fi, &face, code) else {
                return OutlineOutcome::BlankInFont;
            };
            let hinted = is_tricky_sfnt(data, 0, &fi.base_font)
                .then(|| build_tricky_hinter(data, 0, *upm))
                .flatten()
                .and_then(|h| draw_skrifa_hinted_contours(data, 0, gid.0, *upm, &h).ok());
            let contours = if let Some(c) = hinted {
                c
            } else {
                let mut cb = ContourBuilder::adaptive(*upm);
                let mut sink = TtfSink(&mut cb);
                if face.outline_glyph(gid, &mut sink).is_none() {
                    return OutlineOutcome::BlankInFont;
                }
                cb.finish()
            };
            if contours.is_empty() {
                return OutlineOutcome::BlankInFont;
            }
            let inv = 1.0 / *upm;
            OutlineOutcome::Drawn { contours, font_matrix: [inv, 0.0, 0.0, inv, 0.0, 0.0] }
        }
        GlyphProgram::Cff { data, upm, cid_to_gid } => {
            let Some(table) = ttf_parser::cff::Table::parse(data) else {
                return OutlineOutcome::Missing;
            };
            let Some(gid) = resolve_cff_gid(fi, &table, code, cid_to_gid.as_ref()) else {
                return OutlineOutcome::BlankInFont;
            };
            let mut cb = ContourBuilder::adaptive(*upm);
            let mut sink = TtfSink(&mut cb);
            if table.outline(gid, &mut sink).is_err() {
                return OutlineOutcome::BlankInFont;
            }
            let contours = cb.finish();
            if contours.is_empty() {
                return OutlineOutcome::BlankInFont;
            }
            let font_matrix = crate::cff::font_matrices(data)
                .map(|m| m.matrix_for_gid(gid.0))
                .unwrap_or([1.0 / *upm, 0.0, 0.0, 1.0 / *upm, 0.0, 0.0]);
            OutlineOutcome::Drawn { contours, font_matrix }
        }
        GlyphProgram::Cached(cp) => {
            if let Ok(guard) = cp.cache.lock() {
                if let Some(hit) = guard.get(&code) {
                    return hit.clone();
                }
            }
            let outcome = match &cp.kind {
                CachedKind::Sfnt {
                    data,
                    face_index,
                    upm,
                    is_symbolic,
                    has_encoding,
                    base_encoding,
                } => match ttf_parser::Face::parse(data, *face_index) {
                    Err(_) => OutlineOutcome::Missing,
                    Ok(face) => {
                        match resolve_sfnt_gid_spec(
                            fi,
                            &face,
                            code,
                            *is_symbolic,
                            *has_encoding,
                            base_encoding.as_deref(),
                        ) {
                            None => OutlineOutcome::BlankInFont,
                            Some(gid) => {
                                let hinted = cp.tricky_hinter.as_ref().and_then(|h| {
                                    draw_skrifa_hinted_contours(data, *face_index, gid.0, *upm, h)
                                        .ok()
                                });
                                let contours = if let Some(c) = hinted {
                                    c
                                } else {
                                    let mut cb = ContourBuilder::adaptive(*upm);
                                    let mut sink = TtfSink(&mut cb);
                                    if face.outline_glyph(gid, &mut sink).is_none() {
                                        Vec::new()
                                    } else {
                                        cb.finish()
                                    }
                                };
                                if contours.is_empty() {
                                    OutlineOutcome::BlankInFont
                                } else {
                                    let inv = 1.0 / *upm;
                                    OutlineOutcome::Drawn {
                                        contours,
                                        font_matrix: [inv, 0.0, 0.0, inv, 0.0, 0.0],
                                    }
                                }
                            }
                        }
                    }
                },
                CachedKind::Cff { data, upm, cid_to_gid, matrices } => {
                    match ttf_parser::cff::Table::parse(data) {
                        None => OutlineOutcome::Missing,
                        Some(table) => {
                            match resolve_cff_gid(fi, &table, code, cid_to_gid.as_ref()) {
                                None => OutlineOutcome::BlankInFont,
                                Some(gid) => {
                                    let mut cb = ContourBuilder::adaptive(*upm);
                                    let mut sink = TtfSink(&mut cb);
                                    if table.outline(gid, &mut sink).is_err() {
                                        OutlineOutcome::BlankInFont
                                    } else {
                                        let contours = cb.finish();
                                        if contours.is_empty() {
                                            OutlineOutcome::BlankInFont
                                        } else {
                                            OutlineOutcome::Drawn {
                                                contours,
                                                font_matrix: matrices.matrix_for_gid(gid.0),
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                CachedKind::Type1Lazy(lazy) => {
                    let resolved = if lazy.is_cid {
                        let cid = fi.to_cid(code);
                        let key =
                            if cid == 0 { ".notdef".to_string() } else { format!("cid{cid}") };
                        lazy.outline_by_name(&key)
                    } else {
                        fi.glyph_names
                            .get(&code)
                            .and_then(|n| {
                                lazy.outline_by_name(n).or_else(|| {
                                    crate::glyphlist::recover_standard_glyph_name(n)
                                        .and_then(|sn| lazy.outline_by_name(sn))
                                })
                            })
                            .or_else(|| {
                                lazy.encoding.get(&code).and_then(|n| lazy.outline_by_name(n))
                            })
                    };
                    match resolved {
                        Some((contours, _)) if !contours.is_empty() => {
                            OutlineOutcome::Drawn { contours, font_matrix: lazy.font_matrix }
                        }
                        _ => OutlineOutcome::BlankInFont,
                    }
                }
            };
            if let Ok(mut guard) = cp.cache.lock() {
                if guard.len() < 8192 {
                    guard.insert(code, outcome.clone());
                }
            }
            outcome
        }
    }
}

/// Return the flattened outline (font-unit contours) and units-per-em for `code`.
/// `code` is the raw content-stream code (CID for Type0, byte for simple fonts).
pub(crate) fn glyph_outline(fi: &FontInfo, code: u32) -> Option<GlyphContours> {
    match glyph_outline_detailed(fi, code) {
        OutlineOutcome::Drawn { contours, font_matrix } => {
            let sx = font_matrix[0];
            let upm = if sx.abs() > 1e-9 { (1.0 / sx).abs() } else { 1000.0 };
            Some((contours, upm))
        }
        OutlineOutcome::BlankInFont | OutlineOutcome::Missing => None,
    }
}

/// Return the detailed exact-Bezier `PathOp` outline outcome for `code`, without
/// pre-flattening quadratic or cubic Beziers (quadratic TrueType curves are
/// elevated losslessly to exact cubics). Uses per-glyph caching on
/// `GlyphProgram::Cached` and executes `skrifa`'s TrueType bytecode hinting VM
/// for tricky fonts.
#[allow(dead_code)]
pub(crate) fn glyph_outline_ops_detailed(fi: &FontInfo, code: u32) -> OutlineOpsOutcome {
    let Some(program) = fi.glyph_program.as_deref() else {
        return OutlineOpsOutcome::Missing;
    };
    match program {
        GlyphProgram::Type1(t1) => {
            let Some(contours) = fi
                .glyph_names
                .get(&code)
                .and_then(|n| t1.glyphs.get(n))
                .or_else(|| t1.encoding.get(&code).and_then(|n| t1.glyphs.get(n)))
            else {
                return OutlineOpsOutcome::BlankInFont;
            };
            let ops = contours_to_path_ops(contours);
            if ops.is_empty() {
                return OutlineOpsOutcome::BlankInFont;
            }
            OutlineOpsOutcome::Drawn { ops, font_matrix: t1.font_matrix }
        }
        GlyphProgram::Sfnt { data, upm } => {
            let Ok(face) = ttf_parser::Face::parse(data, 0) else {
                return OutlineOpsOutcome::Missing;
            };
            let Some(gid) = resolve_gid(fi, &face, code) else {
                return OutlineOpsOutcome::BlankInFont;
            };
            let hinted = is_tricky_sfnt(data, 0, &fi.base_font)
                .then(|| build_tricky_hinter(data, 0, *upm))
                .flatten()
                .and_then(|h| draw_skrifa_hinted_ops(data, 0, gid.0, &h).ok());
            let ops = if let Some(o) = hinted {
                o
            } else {
                let mut pb = PathOpBuilder::new();
                if face.outline_glyph(gid, &mut pb).is_none() {
                    return OutlineOpsOutcome::BlankInFont;
                }
                pb.finish()
            };
            if ops.is_empty() {
                return OutlineOpsOutcome::BlankInFont;
            }
            let inv = 1.0 / *upm;
            OutlineOpsOutcome::Drawn { ops, font_matrix: [inv, 0.0, 0.0, inv, 0.0, 0.0] }
        }
        GlyphProgram::Cff { data, upm, cid_to_gid } => {
            let Some(table) = ttf_parser::cff::Table::parse(data) else {
                return OutlineOpsOutcome::Missing;
            };
            let Some(gid) = resolve_cff_gid(fi, &table, code, cid_to_gid.as_ref()) else {
                return OutlineOpsOutcome::BlankInFont;
            };
            let mut pb = PathOpBuilder::new();
            if table.outline(gid, &mut pb).is_err() {
                return OutlineOpsOutcome::BlankInFont;
            }
            let ops = pb.finish();
            if ops.is_empty() {
                return OutlineOpsOutcome::BlankInFont;
            }
            let font_matrix = crate::cff::font_matrices(data)
                .map(|m| m.matrix_for_gid(gid.0))
                .unwrap_or([1.0 / *upm, 0.0, 0.0, 1.0 / *upm, 0.0, 0.0]);
            OutlineOpsOutcome::Drawn { ops, font_matrix }
        }
        GlyphProgram::Cached(cp) => {
            if let Ok(guard) = cp.ops_cache.lock() {
                if let Some(hit) = guard.get(&code) {
                    return hit.clone();
                }
            }
            let outcome = match &cp.kind {
                CachedKind::Sfnt {
                    data,
                    face_index,
                    upm,
                    is_symbolic,
                    has_encoding,
                    base_encoding,
                } => match ttf_parser::Face::parse(data, *face_index) {
                    Err(_) => OutlineOpsOutcome::Missing,
                    Ok(face) => {
                        match resolve_sfnt_gid_spec(
                            fi,
                            &face,
                            code,
                            *is_symbolic,
                            *has_encoding,
                            base_encoding.as_deref(),
                        ) {
                            None => OutlineOpsOutcome::BlankInFont,
                            Some(gid) => {
                                let hinted = cp.tricky_hinter.as_ref().and_then(|h| {
                                    draw_skrifa_hinted_ops(data, *face_index, gid.0, h).ok()
                                });
                                let ops = if let Some(o) = hinted {
                                    o
                                } else {
                                    let mut pb = PathOpBuilder::new();
                                    if face.outline_glyph(gid, &mut pb).is_none() {
                                        Vec::new()
                                    } else {
                                        pb.finish()
                                    }
                                };
                                if ops.is_empty() {
                                    OutlineOpsOutcome::BlankInFont
                                } else {
                                    let inv = 1.0 / *upm;
                                    OutlineOpsOutcome::Drawn {
                                        ops,
                                        font_matrix: [inv, 0.0, 0.0, inv, 0.0, 0.0],
                                    }
                                }
                            }
                        }
                    }
                },
                CachedKind::Cff { data, upm: _, cid_to_gid, matrices } => {
                    match ttf_parser::cff::Table::parse(data) {
                        None => OutlineOpsOutcome::Missing,
                        Some(table) => {
                            match resolve_cff_gid(fi, &table, code, cid_to_gid.as_ref()) {
                                None => OutlineOpsOutcome::BlankInFont,
                                Some(gid) => {
                                    let mut pb = PathOpBuilder::new();
                                    if table.outline(gid, &mut pb).is_err() {
                                        OutlineOpsOutcome::BlankInFont
                                    } else {
                                        let ops = pb.finish();
                                        if ops.is_empty() {
                                            OutlineOpsOutcome::BlankInFont
                                        } else {
                                            OutlineOpsOutcome::Drawn {
                                                ops,
                                                font_matrix: matrices.matrix_for_gid(gid.0),
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                CachedKind::Type1Lazy(lazy) => {
                    let resolved = if lazy.is_cid {
                        let cid = fi.to_cid(code);
                        let key =
                            if cid == 0 { ".notdef".to_string() } else { format!("cid{cid}") };
                        lazy.outline_ops_by_name(&key)
                    } else {
                        fi.glyph_names
                            .get(&code)
                            .and_then(|n| {
                                lazy.outline_ops_by_name(n).or_else(|| {
                                    crate::glyphlist::recover_standard_glyph_name(n)
                                        .and_then(|sn| lazy.outline_ops_by_name(sn))
                                })
                            })
                            .or_else(|| {
                                lazy.encoding.get(&code).and_then(|n| lazy.outline_ops_by_name(n))
                            })
                    };
                    match resolved {
                        Some((ops, _)) if !ops.is_empty() => {
                            OutlineOpsOutcome::Drawn { ops, font_matrix: lazy.font_matrix }
                        }
                        _ => OutlineOpsOutcome::BlankInFont,
                    }
                }
            };
            if let Ok(mut guard) = cp.ops_cache.lock() {
                if guard.len() < 8192 {
                    guard.insert(code, outcome.clone());
                }
            }
            outcome
        }
    }
}

/// Return exact Bezier `PathOp`s in font units paired with units-per-em (`f32`) for
/// `code` (no pre-flattening; TrueType quadratics losslessly elevated to cubics).
#[allow(dead_code)]
pub(crate) fn glyph_outline_ops(
    fi: &FontInfo,
    code: u32,
) -> Option<(Vec<crate::model::PathOp>, f32)> {
    match glyph_outline_ops_detailed(fi, code) {
        OutlineOpsOutcome::Drawn { ops, font_matrix } => {
            let sx = font_matrix[0];
            let upm = if sx.abs() > 1e-9 { (1.0 / sx).abs() } else { 1000.0 };
            Some((ops, upm as f32))
        }
        OutlineOpsOutcome::BlankInFont | OutlineOpsOutcome::Missing => None,
    }
}

impl FontInfo {
    /// Return exact Bezier `PathOp`s in font units paired with units-per-em (`f32`)
    /// for `code`, with per-glyph caching on `GlyphProgram::Cached`.
    #[allow(dead_code)]
    pub(crate) fn glyph_outline_ops(&self, code: u32) -> Option<(Vec<crate::model::PathOp>, f32)> {
        glyph_outline_ops(self, code)
    }
}
