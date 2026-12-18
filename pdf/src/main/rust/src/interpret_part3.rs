impl SeededInterp {
    fn clear_current_path(&mut self) {
        self.subpaths.clear();
        self.subpaths_user.clear();
        self.subpath_closed_flags.clear();
        self.clip_path_ops.clear();
        self.subpath_closed = false;
        self.subpath_dropped = false;
    }

    fn close_current_subpath_for_paint(&mut self) {
        if self.subpaths.is_empty() || self.subpath_dropped || self.subpath_closed {
            return;
        }
        if let Some(flag) = self.subpath_closed_flags.last_mut() {
            *flag = true;
        }
        let (sx, sy) = dev(&self.gs, self.start_user.0, self.start_user.1);
        if let Some(sp) = self.subpaths.last_mut() {
            let skip_dup = sp
                .last()
                .map(|&(px, py)| (px - sx).abs() < 1e-6 && (py - sy).abs() < 1e-6)
                .unwrap_or(false);
            if !skip_dup {
                sp.push((sx, sy));
            }
        }
        if let Some(sp_u) = self.subpaths_user.last_mut() {
            let (ux, uy) = self.start_user;
            let skip_dup = sp_u
                .last()
                .map(|&(px, py)| (px - ux).abs() < 1e-9 && (py - uy).abs() < 1e-9)
                .unwrap_or(false);
            if !skip_dup {
                sp_u.push((ux, uy));
            }
        }
        self.clip_path_ops.push(PathOp::Close);
        self.cur_user = self.start_user;
        self.subpath_closed = true;
    }

    fn handle_path_ops(&mut self, op: &lopdf::content::Operation, o: &[Object], doc: &Document, _prims: &mut Vec<Prim>, _text_only: bool) {
        // Non-finite coordinate guard: a single non-finite point makes the whole path undrawable.
        let finite2 = |a: (f64, f64)| a.0.is_finite() && a.1.is_finite();
        match op.operator.as_str() {
                "W" => {
                    // §8.5.4: defer clip path snapshot until the terminating path-painting
                    // operator (`n`/`f`/`S`/`B`/`s`/`b`); consecutive `W W* n` replaces the
                    // pending rule rather than emitting two clips.
                    self.pending_clip_even_odd = Some(false);
                }
                "W*" => {
                    self.pending_clip_even_odd = Some(true);
                }
                "m" => {
                    let xn = o.first().and_then(|x| deref(doc, x).and_then(num).or_else(|| num(x)));
                    let yn = o.get(1).and_then(|x| deref(doc, x).and_then(num).or_else(|| num(x)));
                    if let (Some(x), Some(y)) = (xn, yn) {
                        let (dx, dy) = dev(&self.gs, x, y);
                        // A non-finite moveto starts no subpath: see `finite2`.
                        if !finite2((dx, dy)) { return; }
                        self.cur_user = (x, y);
                        self.start_user = (x, y);
                        self.subpath_closed = false;
                        self.subpath_dropped = !reopen_subpath(
                            &mut self.subpaths,
                            &mut self.subpaths_user,
                            &mut self.subpath_closed_flags,
                            &mut self.clip_path_ops,
                            (dx, dy),
                            (x, y),
                        );
                    }
                }
                "l" => {
                    let xn = o.first().and_then(|x| deref(doc, x).and_then(num).or_else(|| num(x)));
                    let yn = o.get(1).and_then(|x| deref(doc, x).and_then(num).or_else(|| num(x)));
                    if let (Some(x), Some(y)) = (xn, yn) {
                        // §8.5.2.1: `l` with no current point is an error.
                        if self.subpaths.is_empty() || self.subpath_dropped { return; }
                        let (dx, dy) = dev(&self.gs, x, y);
                        if !finite2((dx, dy)) { return; }
                        // §8.5.2.1: a segment after a close starts a new subpath.
                        if self.subpath_closed {
                            let at = dev(&self.gs, self.start_user.0, self.start_user.1);
                            if !finite2(at) { return; }
                            if !reopen_subpath(
                                &mut self.subpaths,
                                &mut self.subpaths_user,
                                &mut self.subpath_closed_flags,
                                &mut self.clip_path_ops,
                                at,
                                self.start_user,
                            ) {
                                self.subpath_dropped = true;
                                return;
                            }
                            self.subpath_closed = false;
                        }
                        self.cur_user = (x, y);
                        if let Some(sp) = self.subpaths.last_mut() {
                            sp.push((dx, dy));
                        }
                        if let Some(sp_u) = self.subpaths_user.last_mut() {
                            sp_u.push((x, y));
                        }
                        self.clip_path_ops.push(PathOp::Line(dx as f32, dy as f32));
                    }
                }
                "c" | "v" | "y" => {
                    let nums: Vec<f64> = o.iter().filter_map(|x| deref(doc, x).and_then(num).or_else(|| num(x))).collect();
                    let (p1, p2, p3) = match op.operator.as_str() {
                        "c" if nums.len() == 6 => (
                            (nums[0], nums[1]),
                            (nums[2], nums[3]),
                            (nums[4], nums[5]),
                        ),
                        "v" if nums.len() == 4 => {
                            (self.cur_user, (nums[0], nums[1]), (nums[2], nums[3]))
                        }
                        "y" if nums.len() == 4 => {
                            ((nums[0], nums[1]), (nums[2], nums[3]), (nums[2], nums[3]))
                        }
                        _ => return,
                    };
                    let p0 = self.cur_user;
                    // Same rule as `l`: a curve with no current point is a no-op.
                    if self.subpaths.is_empty() || self.subpath_dropped { return; }
                    let (d0x, d0y) = dev(&self.gs, p0.0, p0.1);
                    let (c1x, c1y) = dev(&self.gs, p1.0, p1.1);
                    let (c2x, c2y) = dev(&self.gs, p2.0, p2.1);
                    let (c3x, c3y) = dev(&self.gs, p3.0, p3.1);
                    if !(finite2((d0x, d0y)) && finite2((c1x, c1y))
                        && finite2((c2x, c2y)) && finite2((c3x, c3y)))
                    {
                        return;
                    }
                    // §8.5.2.1: a segment after a close starts a new subpath, anchored
                    // at the closepoint the curve itself starts from.
                    if self.subpath_closed {
                        if !reopen_subpath(
                            &mut self.subpaths,
                            &mut self.subpaths_user,
                            &mut self.subpath_closed_flags,
                            &mut self.clip_path_ops,
                            (d0x, d0y),
                            p0,
                        ) {
                            self.subpath_dropped = true;
                            return;
                        }
                        self.subpath_closed = false;
                    }
                    let bez_steps = bezier_steps_for_flatness(
                        [(d0x, d0y), (c1x, c1y), (c2x, c2y), (c3x, c3y)],
                        self.gs.flatness,
                    );
                    for step in 1..=bez_steps {
                        let t = step as f64 / bez_steps as f64;
                        let (bx, by) = cubic_bezier(p0, p1, p2, p3, t);
                        if let Some(sp) = self.subpaths.last_mut() {
                            sp.push(dev(&self.gs, bx, by));
                        }
                        if let Some(sp_u) = self.subpaths_user.last_mut() {
                            sp_u.push((bx, by));
                        }
                    }
                    self.cur_user = p3;
                    // Record the exact cubic (device space) for bezier-retentive clips.
                    self.clip_path_ops.push(PathOp::Cubic(c1x as f32, c1y as f32, c2x as f32, c2y as f32, c3x as f32, c3y as f32));
                }
                "re" => {
                    let nums: Vec<f64> = o.iter().filter_map(|x| deref(doc, x).and_then(num).or_else(|| num(x))).collect();
                    if nums.len() == 4 {
                        let (x, y, w, h) = (nums[0], nums[1], nums[2], nums[3]);
                        let (mx, my) = dev(&self.gs, x, y);
                        let (x1, y1d) = dev(&self.gs, x + w, y);
                        let (x2, y2d) = dev(&self.gs, x + w, y + h);
                        let (x3, y3d) = dev(&self.gs, x, y + h);
                        if !(finite2((mx, my)) && finite2((x1, y1d))
                            && finite2((x2, y2d)) && finite2((x3, y3d)))
                        {
                            return;
                        }
                        let rect = vec![
                            (mx, my),
                            (x1, y1d),
                            (x2, y2d),
                            (x3, y3d),
                            (mx, my),
                        ];
                        let rect_u = vec![
                            (x, y),
                            (x + w, y),
                            (x + w, y + h),
                            (x, y + h),
                            (x, y),
                        ];
                        if self.subpaths.len() >= MAX_SUBPATHS { self.subpath_dropped = true; return; }
                        self.subpaths.push(rect);
                        self.subpaths_user.push(rect_u);
                        self.subpath_closed_flags.push(true);
                        self.clip_path_ops.push(PathOp::Move(mx as f32, my as f32));
                        self.clip_path_ops.push(PathOp::Line(x1 as f32, y1d as f32));
                        self.clip_path_ops.push(PathOp::Line(x2 as f32, y2d as f32));
                        self.clip_path_ops.push(PathOp::Line(x3 as f32, y3d as f32));
                        self.clip_path_ops.push(PathOp::Close);
                        self.cur_user = (x, y);
                        self.start_user = (x, y);
                        self.subpath_closed = true;
                        self.subpath_dropped = false;
                    }
                }
                "h" => {
                    if self.subpaths.is_empty() || self.subpath_dropped { return; }
                    if self.subpath_closed { return; }
                    self.close_current_subpath_for_paint();
                }
                _ => {}
        }
    }
}

impl SeededInterp {
    fn handle_paint_ops(&mut self, op: &lopdf::content::Operation, o: &[Object], ctx: HandlerCtx<'_>) {
        let HandlerCtx { doc, resources, prims, depth, text_only } = ctx;
        match op.operator.as_str() {
                "S" | "s" => {
                    // `s` closes first (§8.5.3.1), including adding PathOp::Close before any pending `W`.
                    if op.operator == "s" {
                        self.close_current_subpath_for_paint();
                    }
                    if !text_only && !self.oc_stack.last().copied().unwrap_or(false) {
                        let sm_start = prims.len();
                        if self.gs.stroke_pattern.is_some() || self.gs.stroke_pattern_obj.is_some() {
                            paint_pattern_stroke(PatternStroke {
                                doc,
                                pattern_id: self.gs.stroke_pattern,
                                pattern_obj: self.gs.stroke_pattern_obj.as_ref(),
                                subpaths: &self.subpaths,
                                subpaths_user: Some(&self.subpaths_user),
                                closed_flags: &self.subpath_closed_flags,
                                gs: &self.gs,
                                pattern_base_ctm: &self.pattern_base_ctm,
                                cs_resources: &self.colorspaces,
                                prims: &mut *prims,
                                depth,
                                clip_depth: self.clip_depth,
                            });
                        } else if prims.len() < MAX_PRIMITIVES {
                            emit_stroke_with_ops(
                                prims,
                                &self.subpaths,
                                Some(&self.subpaths_user),
                                &self.subpath_closed_flags,
                                &self.clip_path_ops,
                                &self.gs,
                            );
                        }
                        if let Some(m) = self.gs.soft_mask.clone() {
                            wrap_with_soft_mask(SoftMaskWrap {
                                prims: &mut *prims,
                                start: sm_start,
                                doc,
                                resources,
                                mask: &m,
                                depth,
                                bracket: &mut self.mask_bracket,
                                masked_extent: self.current_clip_bbox,
                                blend: self.gs.blend_mode,
                            });
                        }
                    }
                    // §8.5.4: commit deferred pending `W`/`W*` AFTER painting.
                    if let Some(eo) = self.pending_clip_even_odd.take() {
                        emit_one_clip(
                            prims,
                            eo,
                            &self.subpaths,
                            &self.clip_path_ops,
                            &mut self.clip_depth,
                            &mut self.current_clip_bbox,
                            text_only,
                        );
                    }
                    self.clear_current_path();
                }
                "f" | "F" | "f*" => {
                    if !text_only && !self.oc_stack.last().copied().unwrap_or(false) {
                        let sm_start = prims.len();
                        if self.gs.fill_pattern.is_some() || self.gs.fill_pattern_obj.is_some() {
                            paint_pattern_fill_any(PatternFillAny {
                                doc,
                                pattern_id: self.gs.fill_pattern,
                                pattern_obj: self.gs.fill_pattern_obj.as_ref(),
                                polys: &self.subpaths,
                                even_odd: op.operator == "f*",
                                pattern_base_ctm: &self.pattern_base_ctm,
                                base_argb: self.gs.fill,
                                alpha_fill: self.gs.alpha_fill as f32,
                                blend: self.gs.blend_mode,
                                cs_resources: &self.colorspaces,
                                prims: &mut *prims,
                                depth,
                                clip_depth: self.clip_depth,
                            });
                        } else if prims.len() < MAX_PRIMITIVES {
                            emit_fill_with_ops(prims, &self.subpaths, &self.clip_path_ops, self.gs.fill, op.operator == "f*", self.gs.alpha_fill, self.gs.blend_mode);
                        }
                        if let Some(m) = self.gs.soft_mask.clone() {
                            wrap_with_soft_mask(SoftMaskWrap {
                                prims: &mut *prims,
                                start: sm_start,
                                doc,
                                resources,
                                mask: &m,
                                depth,
                                bracket: &mut self.mask_bracket,
                                masked_extent: self.current_clip_bbox,
                                blend: self.gs.blend_mode,
                            });
                        }
                    }
                    if let Some(eo) = self.pending_clip_even_odd.take() {
                        emit_one_clip(
                            prims,
                            eo,
                            &self.subpaths,
                            &self.clip_path_ops,
                            &mut self.clip_depth,
                            &mut self.current_clip_bbox,
                            text_only,
                        );
                    }
                    self.clear_current_path();
                }
                "B" | "B*" | "b" | "b*" => {
                    if op.operator.starts_with('b') {
                        self.close_current_subpath_for_paint();
                    }
                    if !text_only && !self.oc_stack.last().copied().unwrap_or(false) {
                        let sm_start = prims.len();
                        if self.gs.fill_pattern.is_some() || self.gs.fill_pattern_obj.is_some() {
                            paint_pattern_fill_any(PatternFillAny {
                                doc,
                                pattern_id: self.gs.fill_pattern,
                                pattern_obj: self.gs.fill_pattern_obj.as_ref(),
                                polys: &self.subpaths,
                                even_odd: op.operator.ends_with('*'),
                                pattern_base_ctm: &self.pattern_base_ctm,
                                base_argb: self.gs.fill,
                                alpha_fill: self.gs.alpha_fill as f32,
                                blend: self.gs.blend_mode,
                                cs_resources: &self.colorspaces,
                                prims: &mut *prims,
                                depth,
                                clip_depth: self.clip_depth,
                            });
                        } else if prims.len() < MAX_PRIMITIVES {
                            emit_fill_with_ops(prims, &self.subpaths, &self.clip_path_ops, self.gs.fill, op.operator.ends_with('*'), self.gs.alpha_fill, self.gs.blend_mode);
                        }
                        if self.gs.stroke_pattern.is_some() || self.gs.stroke_pattern_obj.is_some() {
                            paint_pattern_stroke(PatternStroke {
                                doc,
                                pattern_id: self.gs.stroke_pattern,
                                pattern_obj: self.gs.stroke_pattern_obj.as_ref(),
                                subpaths: &self.subpaths,
                                subpaths_user: Some(&self.subpaths_user),
                                closed_flags: &self.subpath_closed_flags,
                                gs: &self.gs,
                                pattern_base_ctm: &self.pattern_base_ctm,
                                cs_resources: &self.colorspaces,
                                prims: &mut *prims,
                                depth,
                                clip_depth: self.clip_depth,
                            });
                        } else if prims.len() < MAX_PRIMITIVES {
                            emit_stroke_with_ops(
                                prims,
                                &self.subpaths,
                                Some(&self.subpaths_user),
                                &self.subpath_closed_flags,
                                &self.clip_path_ops,
                                &self.gs,
                            );
                        }
                        if let Some(m) = self.gs.soft_mask.clone() {
                            wrap_with_soft_mask(SoftMaskWrap {
                                prims: &mut *prims,
                                start: sm_start,
                                doc,
                                resources,
                                mask: &m,
                                depth,
                                bracket: &mut self.mask_bracket,
                                masked_extent: self.current_clip_bbox,
                                blend: self.gs.blend_mode,
                            });
                        }
                    }
                    if let Some(eo) = self.pending_clip_even_odd.take() {
                        emit_one_clip(
                            prims,
                            eo,
                            &self.subpaths,
                            &self.clip_path_ops,
                            &mut self.clip_depth,
                            &mut self.current_clip_bbox,
                            text_only,
                        );
                    }
                    self.clear_current_path();
                }
                "n" => {
                    if let Some(eo) = self.pending_clip_even_odd.take() {
                        emit_one_clip(
                            prims,
                            eo,
                            &self.subpaths,
                            &self.clip_path_ops,
                            &mut self.clip_depth,
                            &mut self.current_clip_bbox,
                            text_only,
                        );
                    }
                    self.clear_current_path();
                }
                "BI" => {
                    // §8.5.4: non-path operators (`BI`, `Do`, `sh`, `BT`) must NOT flush pending_clip.
                    if !text_only && !self.oc_stack.last().copied().unwrap_or(false) {
                        if let Some(Object::Stream(stream)) = o.first() {
                            if let Some(img) = extract_inline_image_with_resources(doc, stream, self.gs.fill, resources, &self.colorspaces) {
                                let sm_start = prims.len();
                                if prims.len() < MAX_PRIMITIVES { prims.push(Prim::Image { ctm: self.gs.ctm, w: img.w, h: img.h, format: img.format, data: img.data, alpha: self.gs.alpha_fill as f32, blend: self.gs.blend_mode, interpolate: image_should_interpolate(doc, &stream.dict) }); }
                                if let Some(m) = self.gs.soft_mask.clone() { wrap_with_soft_mask(SoftMaskWrap { prims: &mut *prims, start: sm_start, doc, resources, mask: &m, depth, bracket: &mut self.mask_bracket, masked_extent: self.current_clip_bbox, blend: self.gs.blend_mode }); }
                            }
                        }
                    }
                }
                _ => {}
        }
    }
}
