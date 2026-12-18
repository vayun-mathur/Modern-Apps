impl SeededInterp {
    fn show_text_run(
        &mut self,
        doc: &Document,
        resources: Option<&lopdf::Dictionary>,
        prims: &mut Vec<Prim>,
        depth: u32,
        text_only: bool,
        bytes: &[u8],
        oc_hidden: bool,
        shown_mode: i64,
    ) -> f64 {
        let run_start = prims.len();
        let adv = if let Some(ref fi) = self.inherited_font {
            let mut single = HashMap::with_capacity(1);
            single.insert(self.gs.font_key.clone(), fi.clone());
            show_string_in(doc, prims, &self.gs, &single, &self.text_matrix, bytes, depth, resources)
        } else {
            show_string_in(doc, prims, &self.gs, &self.fonts, &self.text_matrix, bytes, depth, resources)
        };

        // Pattern fill / stroke on text (`cs /Pattern` + `scn /P1` + `Tj`/`TJ`, color #11).
        if !text_only && !oc_hidden {
            let do_fill_pat = (self.gs.fill_pattern.is_some() || self.gs.fill_pattern_obj.is_some())
                && matches!(shown_mode, 0 | 2 | 4 | 6);
            let do_stroke_pat = (self.gs.stroke_pattern.is_some() || self.gs.stroke_pattern_obj.is_some())
                && matches!(shown_mode, 1 | 2 | 5 | 6);
            if (do_fill_pat || do_stroke_pat) && run_start < prims.len() {
                let emitted: Vec<Prim> = prims.drain(run_start..).collect();
                for p in emitted {
                    match p {
                        Prim::Fill { contours, even_odd, .. } if do_fill_pat => {
                            let polys: Vec<Vec<(f64, f64)>> = contours.into_iter().map(|c| c.into_iter().map(|(x, y)| (x as f64, y as f64)).collect()).collect();
                            paint_pattern_fill_any(PatternFillAny {
                                doc, pattern_id: self.gs.fill_pattern, pattern_obj: self.gs.fill_pattern_obj.as_ref(),
                                polys: &polys, even_odd, pattern_base_ctm: &self.pattern_base_ctm,
                                base_argb: self.gs.fill, alpha_fill: self.gs.alpha_fill as f32, blend: self.gs.blend_mode,
                                cs_resources: &self.colorspaces, prims: &mut *prims, depth, clip_depth: self.clip_depth,
                            });
                        }
                        Prim::FillPath { ops, even_odd, .. } if do_fill_pat => {
                            let (polys, _) = flatten_path_ops_to_polys(&ops);
                            paint_pattern_fill_any(PatternFillAny {
                                doc, pattern_id: self.gs.fill_pattern, pattern_obj: self.gs.fill_pattern_obj.as_ref(),
                                polys: &polys, even_odd, pattern_base_ctm: &self.pattern_base_ctm,
                                base_argb: self.gs.fill, alpha_fill: self.gs.alpha_fill as f32, blend: self.gs.blend_mode,
                                cs_resources: &self.colorspaces, prims: &mut *prims, depth, clip_depth: self.clip_depth,
                            });
                        }
                        Prim::Stroke { pts, miter, .. } if do_stroke_pat => {
                            let (_, closed) = decode_stroke_miter(miter);
                            let sp: Vec<(f64, f64)> = pts.into_iter().map(|(x, y)| (x as f64, y as f64)).collect();
                            paint_pattern_stroke(PatternStroke {
                                doc, pattern_id: self.gs.stroke_pattern, pattern_obj: self.gs.stroke_pattern_obj.as_ref(),
                                subpaths: std::slice::from_ref(&sp), subpaths_user: None, closed_flags: &[closed], gs: &self.gs,
                                pattern_base_ctm: &self.pattern_base_ctm, cs_resources: &self.colorspaces, prims: &mut *prims, depth, clip_depth: self.clip_depth,
                            });
                        }
                        Prim::StrokePath { ops, .. } if do_stroke_pat => {
                            let (sps, closed) = flatten_path_ops_to_polys(&ops);
                            paint_pattern_stroke(PatternStroke {
                                doc, pattern_id: self.gs.stroke_pattern, pattern_obj: self.gs.stroke_pattern_obj.as_ref(),
                                subpaths: &sps, subpaths_user: None, closed_flags: &closed, gs: &self.gs,
                                pattern_base_ctm: &self.pattern_base_ctm, cs_resources: &self.colorspaces, prims: &mut *prims, depth, clip_depth: self.clip_depth,
                            });
                        }
                        Prim::Text {
                            x,
                            y,
                            size,
                            argb,
                            text,
                            stroke_argb,
                            stroke_width,
                            advance,
                            render_mode,
                            blend,
                            is_bold,
                            is_italic,
                            font_family,
                            outline: false,
                            h_scale,
                            angle,
                        } if do_fill_pat
                            && matches!(render_mode, 0 | 2 | 4 | 6)
                            && !text.trim().is_empty()
                            && self.clip_depth < MAX_CLIP_DEPTH =>
                        {
                            // Substitute-face text with a fill pattern: clip to the
                            // glyph's outline via a temporary TextClipApply, paint the
                            // pattern across the glyph's bounding box, and pop.
                            let pad = size.max(1.0) as f64 * 1.6;
                            let adv_w = (advance.abs().max(size) as f64) * 1.5 + pad;
                            let bx0 = x as f64 - pad;
                            let by0 = y as f64 - pad;
                            let bx1 = x as f64 + adv_w;
                            let by1 = y as f64 + pad * 1.4;
                            let box_poly = vec![(bx0, by0), (bx1, by0), (bx1, by1), (bx0, by1)];
                            prims.push(Prim::Text {
                                x,
                                y,
                                size,
                                argb: 0,
                                text: text.clone(),
                                stroke_argb: None,
                                stroke_width: None,
                                advance,
                                render_mode: 7,
                                blend: BlendMode::Normal,
                                is_bold,
                                is_italic,
                                font_family,
                                outline: false,
                                h_scale,
                                angle,
                            });
                            prims.push(Prim::TextClipApply);
                            paint_pattern_fill_any(PatternFillAny {
                                doc,
                                pattern_id: self.gs.fill_pattern,
                                pattern_obj: self.gs.fill_pattern_obj.as_ref(),
                                polys: std::slice::from_ref(&box_poly),
                                even_odd: false,
                                pattern_base_ctm: &self.pattern_base_ctm,
                                base_argb: self.gs.fill,
                                alpha_fill: self.gs.alpha_fill as f32,
                                blend: self.gs.blend_mode,
                                cs_resources: &self.colorspaces,
                                prims: &mut *prims,
                                depth,
                                clip_depth: self.clip_depth + 1,
                            });
                            prims.push(Prim::ClipPop);
                            // Keep a non-painting Text record for search/selection.
                            prims.push(Prim::Text {
                                x,
                                y,
                                size,
                                argb,
                                text,
                                stroke_argb,
                                stroke_width,
                                advance,
                                render_mode,
                                blend,
                                is_bold,
                                is_italic,
                                font_family,
                                outline: true,
                                h_scale,
                                angle,
                            });
                        }
                        other => prims.push(other),
                    }
                }
            }
        }

        // Real embedded outline text clipping for Tr 4..=7 (`interp` #6).
        if shown_mode >= 4 && !text_only {
            let active_fi = self
                .inherited_font
                .as_ref()
                .or_else(|| self.fonts.get(&self.gs.font_key));
            if let Some(contours) = active_fi.and_then(|fi| {
                extract_embedded_text_clip_contours(fi, &self.gs, &self.text_matrix, bytes)
            }) {
                self.pending_text_clip_contours.extend(contours);
                self.text_clip_used = true;
                // Mark the substitute-path Text records as `outline: true` so Kotlin
                // does not accumulate duplicate substitute outlines into `textClipPath`,
                // while keeping the records for text selection/search.
                for p in &mut prims[run_start..] {
                    if let Prim::Text { outline, render_mode, .. } = p {
                        if (4..=7).contains(render_mode) {
                            *outline = true;
                        }
                    }
                }
            } else {
                let latches = if let Some(ref fi) = self.inherited_font {
                    fi.shows_any_glyph(bytes)
                } else {
                    latches_text_clip(shown_mode, &self.fonts, &self.gs.font_key, bytes)
                };
                if latches {
                    self.text_clip_used = true;
                    self.text_clip_has_substitute = true;
                }
            }
        }

        adv
    }

    fn handle_text_ops(&mut self, op: &lopdf::content::Operation, o: &[Object], ctx: HandlerCtx<'_>) {
        let HandlerCtx { doc, resources, prims, depth, text_only } = ctx;
        let numop = |o: &[Object], i: usize| -> Option<f64> {
            o.get(i)
                .and_then(|x| deref(doc, x).and_then(num).or_else(|| num(x)))
                .filter(|v| v.is_finite())
        };
        let is_vertical = |s: &SeededInterp| {
            s.inherited_font
                .as_ref()
                .or_else(|| s.fonts.get(&s.gs.font_key))
                .map(|f| f.wmode == 1)
                .unwrap_or(false)
        };
        match op.operator.as_str() {
                "BT" => {
                    // §8.5.4: `BT` must NOT flush `pending_clip_even_odd`.
                    // Unclosed-`BT` text clip leak fix (`interp` #6): if a previous
                    // `BT` accumulated substitute text-clip paths without a matching
                    // `ET`, flush-and-pop so Kotlin's `textClipPath` resets cleanly.
                    if self.text_clip_used && self.text_clip_has_substitute && !text_only {
                        prims.push(Prim::TextClipApply);
                        prims.push(Prim::ClipPop);
                    }
                    self.text_matrix = IDENTITY;
                    self.line_matrix = IDENTITY;
                    self.text_clip_used = false;
                    self.pending_text_clip_contours.clear();
                    self.text_clip_has_substitute = false;
                }
                "ET" => {
                    if self.text_clip_used && !text_only {
                        if !self.text_clip_has_substitute {
                            let polys: Vec<Vec<(f64, f64)>> = self
                                .pending_text_clip_contours
                                .iter()
                                .map(|c| c.iter().map(|&(x, y)| (x as f64, y as f64)).collect())
                                .collect();
                            let mut path_ops = Vec::new();
                            for c in &self.pending_text_clip_contours {
                                if c.len() >= 3 {
                                    path_ops.push(PathOp::Move(c[0].0, c[0].1));
                                    for &(x, y) in &c[1..] {
                                        path_ops.push(PathOp::Line(x, y));
                                    }
                                    path_ops.push(PathOp::Close);
                                }
                            }
                            emit_one_clip(
                                prims,
                                false,
                                &polys,
                                &path_ops,
                                &mut self.clip_depth,
                                &mut self.current_clip_bbox,
                                text_only,
                            );
                        } else {
                            prims.push(Prim::TextClipApply);
                            self.clip_depth += 1;
                        }
                    }
                    self.text_clip_used = false;
                    self.pending_text_clip_contours.clear();
                    self.text_clip_has_substitute = false;
                }
                "Tf" => {
                    if let Some(Object::Name(name)) = o.first() {
                        self.gs.font_key = name.clone();
                        self.inherited_font = None;
                    }
                    if let Some(sz) = numop(o, 1) {
                        self.gs.font_size = sz;
                    }
                }
                "TL" => {
                    if let Some(v) = numop(o, 0) {
                        self.gs.leading = v;
                    }
                }
                "Tc" => {
                    if let Some(v) = numop(o, 0) {
                        self.gs.char_spacing = v;
                    }
                }
                "Tw" => {
                    if let Some(v) = numop(o, 0) {
                        self.gs.word_spacing = v;
                    }
                }
                "Tz" => {
                    if let Some(v) = numop(o, 0) {
                        self.gs.h_scale = v / 100.0;
                    }
                }
                "Ts" => {
                    if let Some(v) = numop(o, 0) {
                        self.gs.rise = v;
                    }
                }
                "Tr" => {
                    if let Some(v) = numop(o, 0) {
                        self.gs.render_mode = (v as i64).clamp(0, 7);
                    }
                }
                "Td" => {
                    if let (Some(tx), Some(ty)) = (numop(o, 0), numop(o, 1)) {
                        self.line_matrix = mat_mul(&translate(tx, ty), &self.line_matrix);
                        self.text_matrix = self.line_matrix;
                    }
                }
                "TD" => {
                    if let (Some(tx), Some(ty)) = (numop(o, 0), numop(o, 1)) {
                        self.gs.leading = -ty;
                        self.line_matrix = mat_mul(&translate(tx, ty), &self.line_matrix);
                        self.text_matrix = self.line_matrix;
                    }
                }
                "Tm" => {
                    if let Some(m) = read_matrix(o) {
                        self.line_matrix = m;
                        self.text_matrix = m;
                    }
                }
                "T*" => {
                    self.line_matrix = mat_mul(&translate(0.0, -self.gs.leading), &self.line_matrix);
                    self.text_matrix = self.line_matrix;
                }
                "Tj" => {
                    if let Some(Object::String(bytes, _)) = o.first() {
                        let sm_start = prims.len();
                        let oc_hidden = self.oc_stack.last().copied().unwrap_or(false);
                        let shown_mode = self.gs.render_mode;
                        if oc_hidden { self.gs.render_mode = hidden_render_mode(self.gs.render_mode); }
                        let adv = self.show_text_run(doc, resources, prims, depth, text_only, bytes, oc_hidden, shown_mode);
                        self.gs.render_mode = shown_mode;
                        if is_vertical(self) {
                            self.text_matrix = mat_mul(&translate(0.0, adv), &self.text_matrix);
                        } else {
                            self.text_matrix = mat_mul(&translate(adv, 0.0), &self.text_matrix);
                        }
                        if !text_only && !oc_hidden && matches!(self.gs.render_mode, 0|1|2|4|5|6) {
                            if let Some(m) = self.gs.soft_mask.clone() { wrap_with_soft_mask(SoftMaskWrap { prims: &mut *prims, start: sm_start, doc, resources, mask: &m, depth, bracket: &mut self.mask_bracket, masked_extent: self.current_clip_bbox, blend: self.gs.blend_mode }); }
                        }
                    }
                }
                "'" => {
                    self.line_matrix = mat_mul(&translate(0.0, -self.gs.leading), &self.line_matrix);
                    self.text_matrix = self.line_matrix;
                    if let Some(Object::String(bytes, _)) = o.first() {
                        let sm_start = prims.len();
                        let oc_hidden = self.oc_stack.last().copied().unwrap_or(false);
                        let shown_mode = self.gs.render_mode;
                        if oc_hidden { self.gs.render_mode = hidden_render_mode(self.gs.render_mode); }
                        let adv = self.show_text_run(doc, resources, prims, depth, text_only, bytes, oc_hidden, shown_mode);
                        self.gs.render_mode = shown_mode;
                        if is_vertical(self) {
                            self.text_matrix = mat_mul(&translate(0.0, adv), &self.text_matrix);
                        } else {
                            self.text_matrix = mat_mul(&translate(adv, 0.0), &self.text_matrix);
                        }
                        if !text_only && !oc_hidden && matches!(self.gs.render_mode, 0|1|2|4|5|6) {
                            if let Some(m) = self.gs.soft_mask.clone() { wrap_with_soft_mask(SoftMaskWrap { prims: &mut *prims, start: sm_start, doc, resources, mask: &m, depth, bracket: &mut self.mask_bracket, masked_extent: self.current_clip_bbox, blend: self.gs.blend_mode }); }
                        }
                    }
                }
                "\"" => {
                    if let Some(aw) = numop(o, 0) { self.gs.word_spacing = aw; }
                    if let Some(ac) = numop(o, 1) { self.gs.char_spacing = ac; }
                    self.line_matrix = mat_mul(&translate(0.0, -self.gs.leading), &self.line_matrix);
                    self.text_matrix = self.line_matrix;
                    if let Some(Object::String(bytes, _)) = o.get(2) {
                        let sm_start = prims.len();
                        let oc_hidden = self.oc_stack.last().copied().unwrap_or(false);
                        let shown_mode = self.gs.render_mode;
                        if oc_hidden { self.gs.render_mode = hidden_render_mode(self.gs.render_mode); }
                        let adv = self.show_text_run(doc, resources, prims, depth, text_only, bytes, oc_hidden, shown_mode);
                        self.gs.render_mode = shown_mode;
                        if is_vertical(self) {
                            self.text_matrix = mat_mul(&translate(0.0, adv), &self.text_matrix);
                        } else {
                            self.text_matrix = mat_mul(&translate(adv, 0.0), &self.text_matrix);
                        }
                        if !text_only && !oc_hidden && matches!(self.gs.render_mode, 0|1|2|4|5|6) {
                            if let Some(m) = self.gs.soft_mask.clone() { wrap_with_soft_mask(SoftMaskWrap { prims: &mut *prims, start: sm_start, doc, resources, mask: &m, depth, bracket: &mut self.mask_bracket, masked_extent: self.current_clip_bbox, blend: self.gs.blend_mode }); }
                        }
                    }
                }
                "TJ" => {
                    let sm_start = prims.len();
                    let oc_hidden = self.oc_stack.last().copied().unwrap_or(false);
                    let shown_mode = self.gs.render_mode;
                    if oc_hidden { self.gs.render_mode = hidden_render_mode(self.gs.render_mode); }
                    if let Some(Object::Array(arr)) = o.first() {
                        for el in arr {
                            match el {
                                Object::String(bytes, _) => {
                                    let adv = self.show_text_run(doc, resources, prims, depth, text_only, bytes, oc_hidden, shown_mode);
                                    if is_vertical(self) {
                                        self.text_matrix = mat_mul(&translate(0.0, adv), &self.text_matrix);
                                    } else {
                                        self.text_matrix = mat_mul(&translate(adv, 0.0), &self.text_matrix);
                                    }
                                }
                                Object::Integer(_) | Object::Real(_) => {
                                    let n = num(el).filter(|v| v.is_finite()).unwrap_or(0.0);
                                    if is_vertical(self) {
                                        let ty = -n / 1000.0 * self.gs.font_size;
                                        self.text_matrix = mat_mul(&translate(0.0, ty), &self.text_matrix);
                                    } else {
                                        let tx = -n / 1000.0 * self.gs.font_size * self.gs.h_scale;
                                        self.text_matrix = mat_mul(&translate(tx, 0.0), &self.text_matrix);
                                    }
                                }
                                _ => {}
                            }
                        }
                    }
                    if oc_hidden { self.gs.render_mode = shown_mode; }
                    if !text_only && !oc_hidden && matches!(self.gs.render_mode, 0|1|2|4|5|6) {
                        if let Some(m) = self.gs.soft_mask.clone() { wrap_with_soft_mask(SoftMaskWrap { prims: &mut *prims, start: sm_start, doc, resources, mask: &m, depth, bracket: &mut self.mask_bracket, masked_extent: self.current_clip_bbox, blend: self.gs.blend_mode }); }
                    }
                }
                "ri" | "BX" | "EX" | "EI" => {}
                _ => {}
        }
    }
}


pub(crate) fn read_matrix(operands: &[Object]) -> Option<Mat> {
    let n: Vec<f64> = operands.iter().filter_map(num).collect();
    if n.len() != 6 {
        return None;
    }
    let m = [n[0], n[1], n[2], n[3], n[4], n[5]];
    // §8.3.3 defines a matrix as six NUMBERS. lopdf's `Object::Real` is an f32, so a
    // file carrying `1e40` yields INFINITY here, and every coordinate derived from
    // the matrix is then non-finite. `read_rect` already rejects a non-finite
    // rectangle for the same reason; this is the other half of the same boundary,
    // and it was the one still open.
    //
    // Rejecting rather than patching, because every caller already has a correct
    // meaning for `None`: `cm` and `Tm` leave the current matrix alone (matching the
    // `cm` arm's existing guard on its own product), and the four `/Matrix` reads —
    // form XObject §8.10.2, tiling and shading patterns §8.7.3.1, soft-mask group
    // §11.6.5.2 — all fall back to IDENTITY, which is precisely what the spec says an
    // ABSENT `/Matrix` means. A malformed optional entry is treated as absent.
    //
    // `Tm` is the one that was not covered transitively: `cm` guards the product it
    // computes, but `Tm` assigns the matrix straight to the text matrix, so a
    // non-finite one placed every subsequent glyph at a non-finite origin.
    if m.iter().all(|v| v.is_finite()) {
        Some(m)
    } else {
        None
    }
}

/// Resolve the ARGB base color for an uncolored (`/PaintType 2`) pattern's
/// operands. When the Pattern colorspace declares an underlying base space
/// (`[/Pattern base]`), the operands are interpreted in that space; otherwise
/// they are approximated as Gray/RGB/CMYK by arity.
pub(crate) fn uncolored_pattern_argb(
    doc: &Document,
    cs: &CsKind,
    comps: &[f64],
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> u32 {
    if let CsKind::Pattern { base: Some(base) } = cs {
        if let Some(rgb) = eval_cs_to_rgb(doc, base, comps, cs_resources) {
            return rgb;
        }
    }
    match comps.len() {
        1 => gray_to_argb(comps[0]),
        3 => rgb_to_argb(comps[0], comps[1], comps[2]),
        4 => cmyk_to_argb(comps[0], comps[1], comps[2], comps[3]),
        _ => 0xFF00_0000,
    }
}

/// Identity of a soft mask, used to decide whether an already-emitted bracket
/// can absorb another painting operation.
///
/// §11.6.5.2 renders the mask group with the CTM in effect when `gs` set the
/// mask, so the CTM is part of the identity: the same group under two different
/// CTMs is two different masks. `/BC` changes the rendered group and `/TR` the
/// push record, so both are included.
#[derive(PartialEq)]
pub(crate) struct MaskKey {
    group_id: ObjectId,
    mask_type: u8,
    ctm: [u64; 6],
    backdrop: Option<Vec<u64>>,
    tr: Option<[u8; 256]>,
    blend: BlendMode,
}
