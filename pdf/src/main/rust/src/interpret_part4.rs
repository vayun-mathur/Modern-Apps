impl SeededInterp {
    fn handle_do_op(&mut self, op: &lopdf::content::Operation, o: &[Object], ctx: HandlerCtx<'_>) {
        let HandlerCtx { doc, resources, prims, depth, text_only } = ctx;
        if op.operator.as_str() == "Do" {
            // §8.5.4: non-path operators (`Do`) must NOT flush pending_clip.
            if let Some(Object::Name(name)) = o.first() {
                if let Some(&id) = self.xobjects.get(name) {
                    if let Ok(Object::Stream(stream)) = doc.get_object(id) {
                        let oc_hidden_xobj = stream
                            .dict
                            .get(b"OC")
                            .ok()
                            .map(|oc| {
                                let cfg = self.oc_config.get_or_insert_with(|| OcConfig::from_doc(doc));
                                cfg.object_hidden(doc, oc)
                            })
                            .unwrap_or(false);
                        let subtype = stream
                            .dict
                            .get(b"Subtype")
                            .ok()
                            .and_then(|o| o.as_name().ok());
                        // Keep hidden Form text searchable when `text_only == true` (consistent with `/OC BDC`).
                        if oc_hidden_xobj && (!text_only || subtype != Some(b"Form")) {
                            return;
                        }
                        if subtype == Some(b"Image") {
                            if !text_only && !self.oc_stack.last().copied().unwrap_or(false) {
                                if let Some(img) = extract_image_with_resources(doc, stream, self.gs.fill, resources, &self.colorspaces) {
                                    let sm_start = prims.len();
                                    if prims.len() < MAX_PRIMITIVES { prims.push(Prim::Image { ctm: self.gs.ctm, w: img.w, h: img.h, format: img.format, data: img.data, alpha: self.gs.alpha_fill as f32, blend: self.gs.blend_mode, interpolate: image_should_interpolate(doc, &stream.dict) }); }
                                    if let Some(m) = self.gs.soft_mask.clone() { wrap_with_soft_mask(SoftMaskWrap { prims: &mut *prims, start: sm_start, doc, resources, mask: &m, depth, bracket: &mut self.mask_bracket, masked_extent: self.current_clip_bbox, blend: self.gs.blend_mode }); }
                                }
                            }
                        } else if subtype == Some(b"Form")
                            && depth < MAX_FORM_DEPTH
                            && !(self.oc_stack.last().copied().unwrap_or(false) && !text_only)
                        {
                            // Cycle detection via active ancestor set (pdf.js `seenRefs`):
                            // breaks cyclic self-references immediately while admitting
                            // deep acyclic Form hierarchies up to MAX_FORM_DEPTH.
                            let Some(_active_form) = ActiveFormGuard::try_enter(id) else {
                                return;
                            };
                            if !take_form_budget() {
                                return;
                            }
                            let form_matrix = stream
                                .dict
                                .get(b"Matrix")
                                .ok()
                                .and_then(|o| read_matrix_obj(deref(doc, o).unwrap_or(o)))
                                .unwrap_or(IDENTITY);
                            let form_res = stream
                                .dict
                                .get(b"Resources")
                                .ok()
                                .and_then(|o| deref(doc, o))
                                .and_then(|o| o.as_dict().ok())
                                .cloned();
                            let res_ref = form_res.as_ref().or(resources);
                            // Transparency group detection: deref /S, /I, /K, /CS per §7.3.10.
                            let (is_transparency_group, isolated, knockout, is_gray_group) = {
                                if let Some(Object::Dictionary(gdict)) = stream.dict.get(b"Group").ok().and_then(|o| deref(doc,o).or(Some(o))).cloned() {
                                    let s = gdict.get(b"S").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(|o| o.as_name().ok());
                                    if s == Some(b"Transparency") {
                                        let i = gdict.get(b"I").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(|o| match o { Object::Boolean(b) => Some(*b), _=> None }).unwrap_or(false);
                                        let k = gdict.get(b"K").ok().and_then(|o| deref(doc, o).or(Some(o))).and_then(|o| match o { Object::Boolean(b) => Some(*b), _=> None }).unwrap_or(false);
                                        let form_cs_map = form_res.as_ref().map(|r| colorspaces_from_resources(doc, r));
                                        let cs_map_ref = form_cs_map.as_ref().unwrap_or(&self.colorspaces);
                                        let is_gray = group_cs_is_gray(doc, &gdict, res_ref, cs_map_ref);
                                        (true, i, k, is_gray)
                                    } else { (false, false, false, false) }
                                } else { (false, false, false, false) }
                            };
                            let active_smask = self.gs.soft_mask.clone();
                            let use_smask = active_smask.is_some()
                                && !text_only
                                && !self.oc_stack.last().copied().unwrap_or(false)
                                && prims.len() < crate::MAX_PRIMITIVES
                                && depth < MAX_GROUP_DEPTH;
                            let sm_start = prims.len();
                            let should_emit_group = is_transparency_group && !text_only && !self.oc_stack.last().copied().unwrap_or(false) && depth < MAX_FORM_DEPTH;
                            let global_group_guard = if should_emit_group && prims.len() < crate::MAX_PRIMITIVES {
                                GlobalGroupGuard::try_enter()
                            } else {
                                None
                            };
                            let pushed_group = global_group_guard.is_some();
                            if pushed_group {
                                prims.push(Prim::GroupPush { isolated, knockout, alpha: self.gs.alpha_fill as f32, blend: self.gs.blend_mode });
                                self.group_depth += 1;
                            }
                            let group_content_start = prims.len();
                            let form_ctm = mat_mul(&form_matrix, &self.gs.ctm);
                            let form_clip_bbox = {
                                let own = stream
                                    .dict
                                    .get(b"BBox")
                                    .ok()
                                    .and_then(|o| read_rect(doc, o))
                                    .and_then(|bb| {
                                        quad_device_bbox(&[
                                            transform(&form_ctm, bb[0], bb[1]),
                                            transform(&form_ctm, bb[2], bb[1]),
                                            transform(&form_ctm, bb[2], bb[3]),
                                            transform(&form_ctm, bb[0], bb[3]),
                                        ])
                                    });
                                match (own, self.current_clip_bbox) {
                                    (Some(b), Some(cur)) => Some([
                                        b[0].max(cur[0]),
                                        b[1].max(cur[1]),
                                        b[2].min(cur[2]),
                                        b[3].min(cur[3]),
                                    ]),
                                    (Some(b), None) => Some(b),
                                    (None, cur) => cur,
                                }
                                .filter(|b| b[2] > b[0] && b[3] > b[1])
                            };
                            let mut bbox_clipped = false;
                            if !text_only && !self.oc_stack.last().copied().unwrap_or(false) {
                                if let Some(bb) = stream.dict.get(b"BBox").ok().and_then(|o| read_rect(doc, o)) {
                                    if prims.len() < MAX_PRIMITIVES {
                                        let c = [
                                            transform(&form_ctm, bb[0], bb[1]),
                                            transform(&form_ctm, bb[2], bb[1]),
                                            transform(&form_ctm, bb[2], bb[3]),
                                            transform(&form_ctm, bb[0], bb[3]),
                                        ];
                                        let pts: Vec<(f32, f32)> = c.iter().map(|&(x, y)| (x as f32, y as f32)).collect();
                                        let po = vec![
                                            PathOp::Move(c[0].0 as f32, c[0].1 as f32),
                                            PathOp::Line(c[1].0 as f32, c[1].1 as f32),
                                            PathOp::Line(c[2].0 as f32, c[2].1 as f32),
                                            PathOp::Line(c[3].0 as f32, c[3].1 as f32),
                                            PathOp::Close,
                                        ];
                                        prims.push(Prim::ClipPush { even_odd: false, pts, path_ops: Some(po) });
                                        bbox_clipped = true;
                                    }
                                }
                            }
                            let sub_ops = crate::content::stream_operations(doc, stream);
                            if !sub_ops.is_empty() {
                                    let mut sub_gs = self.gs.clone();
                                    sub_gs.ctm = form_ctm;
                                    if use_smask { sub_gs.soft_mask = None; }
                                    if pushed_group {
                                        sub_gs.alpha_fill = 1.0;
                                        sub_gs.alpha_stroke = 1.0;
                                        sub_gs.blend_mode = BlendMode::Normal;
                                    }
                                    // Preserve caller's resolved active font across Form /Resources
                                    // until the Form itself invokes `Tf` or `gs /Font` (`interp` #13).
                                    let caller_font = self
                                        .inherited_font
                                        .clone()
                                        .or_else(|| self.fonts.get(&self.gs.font_key).cloned());
                                    interpret_content_with_font(
                                        doc,
                                        &sub_ops,
                                        res_ref,
                                        sub_gs,
                                        prims,
                                        depth + 1,
                                        text_only,
                                        form_clip_bbox,
                                        caller_font,
                                    );
                            }
                            if is_gray_group && !text_only && group_content_start < prims.len() {
                                desaturate_prims_rec601(&mut prims[group_content_start..]);
                            }
                            if bbox_clipped {
                                prims.push(Prim::ClipPop);
                            }
                            if pushed_group {
                                prims.push(Prim::GroupPop);
                                self.group_depth -= 1;
                                drop(global_group_guard);
                            }
                            if use_smask {
                                if let Some(mask) = active_smask {
                                    wrap_with_soft_mask(SoftMaskWrap {
                                        prims: &mut *prims,
                                        start: sm_start,
                                        doc,
                                        resources,
                                        mask: &mask,
                                        depth,
                                        bracket: &mut self.mask_bracket,
                                        masked_extent: self.current_clip_bbox,
                                        blend: self.gs.blend_mode,
                                    });
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
