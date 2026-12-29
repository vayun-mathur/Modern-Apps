// Content-stream scanner handlers for text, paths, images, forms, and shadings.

impl<'a> ContentScanner<'a> {
    fn decode_and_measure_bytes(&self, bytes: &[u8]) -> (String, f64) {
        let tfs = self.gs.font_size;
        let th = self.gs.h_scale;
        let tc = self.gs.char_spacing;
        let tw = self.gs.word_spacing;
        let mut text = String::new();
        let mut adv = 0.0f64;
        if let Some(fi) = self.fonts.get(&self.gs.font_key) {
            fi.for_each_code(bytes, |code, is_space| {
                fi.push_code(code, &mut text);
                let w = fi.width(code);
                adv += (w * tfs + tc + if is_space { tw } else { 0.0 }) * th;
            });
        } else {
            for &b in bytes {
                if let Some(c) = char::from_u32(b as u32) {
                    text.push(c);
                }
            }
            adv = bytes.len() as f64 * 0.5 * tfs * th + bytes.len() as f64 * tc * th;
        }
        (text, adv)
    }

    fn handle_text_show(&mut self, idx: usize, op_name: &str, o: &[Object]) {
        let tm_before = self.tm;
        let lm_before = self.lm;
        let mut is_newline_op = false;
        if op_name == "'" {
            self.flush_pending_text();
            self.lm = mat_mul(&translate(0.0, -self.gs.leading), &self.lm);
            self.tm = self.lm;
            is_newline_op = true;
        } else if op_name == "\"" {
            self.flush_pending_text();
            if let Some(aw) = self.num_op(o, 0) {
                self.gs.word_spacing = aw;
            }
            if let Some(ac) = self.num_op(o, 1) {
                self.gs.char_spacing = ac;
            }
            self.lm = mat_mul(&translate(0.0, -self.gs.leading), &self.lm);
            self.tm = self.lm;
            is_newline_op = true;
        }
        let tm_show_start = self.tm;
        let mut decoded = String::new();
        let mut total_adv = 0.0f64;
        match op_name {
            "Tj" | "'" => {
                if let Some(Object::String(bytes, _)) = o.first() {
                    let (t, a) = self.decode_and_measure_bytes(bytes);
                    decoded.push_str(&t);
                    total_adv += a;
                }
            }
            "\"" => {
                if let Some(Object::String(bytes, _)) = o.get(2) {
                    let (t, a) = self.decode_and_measure_bytes(bytes);
                    decoded.push_str(&t);
                    total_adv += a;
                }
            }
            "TJ" => {
                if let Some(Object::Array(arr)) = o.first() {
                    for el in arr {
                        match el {
                            Object::String(bytes, _) => {
                                let (t, a) = self.decode_and_measure_bytes(bytes);
                                decoded.push_str(&t);
                                total_adv += a;
                            }
                            Object::Integer(_) | Object::Real(_) => {
                                let adj = num(el).filter(|v| v.is_finite()).unwrap_or(0.0);
                                let tx = -adj / 1000.0 * self.gs.font_size * self.gs.h_scale;
                                if adj <= -180.0
                                    && !decoded.is_empty()
                                    && !decoded.ends_with(' ')
                                {
                                    decoded.push(' ');
                                }
                                total_adv += tx;
                            }
                            _ => {}
                        }
                    }
                }
            }
            _ => {}
        }
        self.tm = mat_mul(&translate(total_adv, 0.0), &self.tm);
        if self.gs.render_mode == 3 || self.gs.render_mode == 7 || decoded.is_empty() {
            return;
        }
        let disp_ctm = self.disp_ctm();
        let trm = mat_mul(&tm_show_start, &disp_ctm);
        let tfs = self.gs.font_size;
        let th = self.gs.h_scale;
        let ga = tfs * th * trm[0];
        let gb = tfs * th * trm[1];
        let angle_deg = if ga.abs() > 1e-12 || gb.abs() > 1e-12 {
            (gb.atan2(ga) * 180.0 / std::f64::consts::PI) as f32
        } else {
            (trm[1].atan2(trm[0]) * 180.0 / std::f64::consts::PI) as f32
        };
        let y_scale = (trm[2] * trm[2] + trm[3] * trm[3]).sqrt();
        let font_size_disp = (tfs.abs() * y_scale).max(1.0) as f32;
        let origin_disp = transform(&trm, 0.0, self.gs.rise);
        let end_disp = transform(&trm, total_adv, self.gs.rise);
        let min_adv = if total_adv.abs() > 1e-4 { total_adv } else { tfs.abs() * 0.5 };
        let y_lo = self.gs.rise - 0.25 * tfs.abs();
        let y_hi = self.gs.rise + 0.85 * tfs.abs();
        let corners = [
            transform(&trm, 0.0, y_lo),
            transform(&trm, min_adv, y_lo),
            transform(&trm, min_adv, y_hi),
            transform(&trm, 0.0, y_hi),
        ];
        let Some(run_bbox) = points_bbox(&corners) else {
            return;
        };
        let fill_argb = apply_alpha_to_argb(self.gs.fill, self.gs.alpha_fill);
        let font_name = self
            .fonts
            .get(&self.gs.font_key)
            .map(|fi| fi.base_font.clone())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| String::from_utf8_lossy(&self.gs.font_key).into_owned());
        let rad = (angle_deg as f64).to_radians();
        let bdir = (rad.cos(), rad.sin());

        let can_merge = !is_newline_op
            && self.pending_text.as_ref().is_some_and(|prev| {
                prev.can_extend
                    && prev.q_depth == self.stack.len()
                    && prev.font_key == self.gs.font_key
                    && (prev.font_size_disp - font_size_disp).abs() < 0.25
                    && prev.fill_argb == fill_argb
                    && (prev.angle_deg - angle_deg).abs() < 1.0
                    && {
                        let vx = origin_disp.0 - prev.last_end_disp.0;
                        let vy = origin_disp.1 - prev.last_end_disp.1;
                        let along = vx * prev.baseline_dir.0 + vy * prev.baseline_dir.1;
                        let perp = (-vx * prev.baseline_dir.1 + vy * prev.baseline_dir.0).abs();
                        perp <= (font_size_disp as f64) * 0.15
                            && along >= -(font_size_disp as f64) * 0.5
                            && along <= (font_size_disp as f64) * 1.5
                    }
            });

        if can_merge {
            if let Some(prev) = self.pending_text.as_mut() {
                let vx = origin_disp.0 - prev.last_end_disp.0;
                let vy = origin_disp.1 - prev.last_end_disp.1;
                let along = vx * prev.baseline_dir.0 + vy * prev.baseline_dir.1;
                if along > (font_size_disp as f64) * 0.18
                    && !prev.text.ends_with(' ')
                    && !decoded.starts_with(' ')
                {
                    prev.text.push(' ');
                }
                prev.text.push_str(&decoded);
                prev.op_end = idx;
                prev.tm_after = self.tm;
                prev.lm_after = self.lm;
                prev.last_end_disp = end_disp;
                prev.bbox = [
                    prev.bbox[0].min(run_bbox[0]),
                    prev.bbox[1].min(run_bbox[1]),
                    prev.bbox[2].max(run_bbox[2]),
                    prev.bbox[3].max(run_bbox[3]),
                ];
            }
        } else {
            self.flush_pending_text();
            self.pending_text = Some(PendingTextRun {
                op_start: idx,
                op_end: idx,
                ctm_before: self.gs.ctm,
                tm_before,
                lm_before,
                tm_after: self.tm,
                lm_after: self.lm,
                origin_disp,
                bbox: run_bbox,
                text: decoded,
                font_key: self.gs.font_key.clone(),
                font_name,
                font_size_disp,
                fill_argb,
                angle_deg,
                q_depth: self.stack.len(),
                last_end_disp: end_disp,
                baseline_dir: bdir,
                can_extend: true,
            });
        }
    }

    fn clear_path(&mut self) {
        self.path_start_op = None;
        self.path_pts_disp.clear();
        self.path_has_clip = false;
    }

    fn handle_path_build(&mut self, idx: usize, op_name: &str, o: &[Object]) {
        match op_name {
            "W" | "W*" => self.path_has_clip = true,
            "m" => {
                if let (Some(x), Some(y)) = (self.num_op(o, 0), self.num_op(o, 1)) {
                    if self.path_start_op.is_none() {
                        self.path_start_op = Some(idx);
                    }
                    self.path_cur_user = (x, y);
                    self.path_start_user = (x, y);
                    self.path_pts_disp.push(self.dev(x, y));
                }
            }
            "l" => {
                if let (Some(x), Some(y)) = (self.num_op(o, 0), self.num_op(o, 1)) {
                    self.path_cur_user = (x, y);
                    self.path_pts_disp.push(self.dev(x, y));
                }
            }
            "c" | "v" | "y" => {
                let nums: Vec<f64> = o
                    .iter()
                    .filter_map(|x| deref(self.doc, x).and_then(num).or_else(|| num(x)))
                    .filter(|v| v.is_finite())
                    .collect();
                let pts = match op_name {
                    "c" if nums.len() == 6 => Some(((nums[0], nums[1]), (nums[2], nums[3]), (nums[4], nums[5]))),
                    "v" if nums.len() == 4 => Some((self.path_cur_user, (nums[0], nums[1]), (nums[2], nums[3]))),
                    "y" if nums.len() == 4 => Some(((nums[0], nums[1]), (nums[2], nums[3]), (nums[2], nums[3]))),
                    _ => None,
                };
                if let Some((p1, p2, p3)) = pts {
                    let p0 = self.path_cur_user;
                    for step in 1..=8 {
                        let (bx, by) = cubic_bezier(p0, p1, p2, p3, step as f64 / 8.0);
                        self.path_pts_disp.push(self.dev(bx, by));
                    }
                    self.path_cur_user = p3;
                }
            }
            "re" => {
                if let (Some(x), Some(y), Some(w), Some(h)) = (
                    self.num_op(o, 0),
                    self.num_op(o, 1),
                    self.num_op(o, 2),
                    self.num_op(o, 3),
                ) {
                    if self.path_start_op.is_none() {
                        self.path_start_op = Some(idx);
                    }
                    for (px, py) in [(x, y), (x + w, y), (x + w, y + h), (x, y + h)] {
                        self.path_pts_disp.push(self.dev(px, py));
                    }
                    self.path_cur_user = (x, y);
                    self.path_start_user = (x, y);
                }
            }
            "h" => self.path_cur_user = self.path_start_user,
            _ => {}
        }
    }

    fn handle_path_paint(&mut self, idx: usize, op_name: &str) {
        let start = self.path_start_op;
        let has_clip = self.path_has_clip;
        let pts = std::mem::take(&mut self.path_pts_disp);
        self.clear_path();
        let (Some(op_start), Some(mut bb)) = (start, points_bbox(&pts)) else {
            return;
        };
        let is_fill = matches!(op_name, "f" | "F" | "f*" | "B" | "B*" | "b" | "b*");
        let is_stroke = matches!(op_name, "S" | "s" | "B" | "B*" | "b" | "b*");
        let disp_ctm = self.disp_ctm();
        let scale = ctm_avg_scale(&disp_ctm);
        let lw_disp = if is_stroke { (self.gs.line_width * scale) as f32 } else { 0.0 };
        if is_stroke {
            let pad = (lw_disp as f64 * 0.5).max(1.0);
            bb = [bb[0] - pad, bb[1] - pad, bb[2] + pad, bb[3] + pad];
        }
        if bb[2] - bb[0] <= 0.1 && bb[3] - bb[1] <= 0.1 {
            return;
        }
        let info = EditablePageObject {
            object_id: 0,
            kind: PageObjectKind::Path,
            op_start,
            op_end: idx,
            bbox: [bb[0] as f32, bb[1] as f32, bb[2] as f32, bb[3] as f32],
            text: String::new(),
            font_name: String::new(),
            font_size: 0.0,
            fill_argb: if is_fill { apply_alpha_to_argb(self.gs.fill, self.gs.alpha_fill) } else { 0 },
            stroke_argb: if is_stroke { apply_alpha_to_argb(self.gs.stroke, self.gs.alpha_stroke) } else { 0 },
            line_width: lw_disp,
            resource_name: String::new(),
            image_width: 0,
            image_height: 0,
            angle_deg: 0.0,
        };
        self.push_object(ScannedObject {
            info,
            ctm_before: self.gs.ctm,
            tm_before: IDENTITY,
            lm_before: IDENTITY,
            tm_after: IDENTITY,
            lm_after: IDENTITY,
            origin_disp: (bb[0], bb[1]),
            font_key: Vec::new(),
            in_text_object: false,
            has_clip,
        });
    }

    fn handle_do(&mut self, idx: usize, o: &[Object]) {
        let Some(Object::Name(name)) = o.first() else { return };
        let Some(&id) = self.xobjects.get(name) else { return };
        let Ok(Object::Stream(stream)) = self.doc.get_object(id) else { return };
        let subtype = stream.dict.get(b"Subtype").ok().and_then(|x| x.as_name().ok());
        let res_name = String::from_utf8_lossy(name).into_owned();
        let disp_ctm = self.disp_ctm();
        if subtype == Some(b"Image") {
            let corners = [
                transform(&disp_ctm, 0.0, 0.0),
                transform(&disp_ctm, 1.0, 0.0),
                transform(&disp_ctm, 1.0, 1.0),
                transform(&disp_ctm, 0.0, 1.0),
            ];
            let Some(bb) = points_bbox(&corners) else { return };
            let img_w = stream.dict.get(b"Width").ok().and_then(num).unwrap_or(0.0).max(0.0) as u32;
            let img_h = stream.dict.get(b"Height").ok().and_then(num).unwrap_or(0.0).max(0.0) as u32;
            self.push_simple_object(idx, PageObjectKind::Image, bb, res_name, img_w, img_h);
        } else if subtype == Some(b"Form") {
            let form_mat = stream
                .dict
                .get(b"Matrix")
                .ok()
                .and_then(|x| read_matrix_deref(self.doc, x))
                .unwrap_or(IDENTITY);
            let form_disp = mat_mul(&form_mat, &disp_ctm);
            let bbox = stream
                .dict
                .get(b"BBox")
                .ok()
                .and_then(|x| read_rect(self.doc, x))
                .unwrap_or([0.0, 0.0, 1.0, 1.0]);
            let corners = [
                transform(&form_disp, bbox[0], bbox[1]),
                transform(&form_disp, bbox[2], bbox[1]),
                transform(&form_disp, bbox[2], bbox[3]),
                transform(&form_disp, bbox[0], bbox[3]),
            ];
            let Some(bb) = points_bbox(&corners) else { return };
            self.push_simple_object(idx, PageObjectKind::Form, bb, res_name, 0, 0);
        }
    }

    fn handle_inline_image(&mut self, idx: usize, o: &[Object]) {
        let Some(Object::Stream(stream)) = o.first() else { return };
        let disp_ctm = self.disp_ctm();
        let corners = [
            transform(&disp_ctm, 0.0, 0.0),
            transform(&disp_ctm, 1.0, 0.0),
            transform(&disp_ctm, 1.0, 1.0),
            transform(&disp_ctm, 0.0, 1.0),
        ];
        let Some(bb) = points_bbox(&corners) else { return };
        let img_w = stream.dict.get(b"W").or_else(|_| stream.dict.get(b"Width")).ok().and_then(num).unwrap_or(0.0).max(0.0) as u32;
        let img_h = stream.dict.get(b"H").or_else(|_| stream.dict.get(b"Height")).ok().and_then(num).unwrap_or(0.0).max(0.0) as u32;
        self.push_simple_object(idx, PageObjectKind::Image, bb, "inline".to_string(), img_w, img_h);
    }

    fn handle_shading(&mut self, idx: usize, o: &[Object]) {
        let Some(Object::Name(name)) = o.first() else { return };
        let res_name = String::from_utf8_lossy(name).into_owned();
        let shading_dict = self
            .shadings
            .get(name)
            .and_then(|&id| self.doc.get_object(id).ok())
            .or_else(|| resolve_named_resource(self.doc, self.resources.as_ref(), b"Shading", name))
            .and_then(|obj| match obj {
                Object::Dictionary(d) => Some(d),
                Object::Stream(s) => Some(&s.dict),
                _ => None,
            });
        let bb = shading_dict
            .and_then(|d| d.get(b"BBox").ok())
            .and_then(|x| read_rect(self.doc, x))
            .and_then(|r| {
                let d = self.disp_ctm();
                points_bbox(&[
                    transform(&d, r[0], r[1]),
                    transform(&d, r[2], r[1]),
                    transform(&d, r[2], r[3]),
                    transform(&d, r[0], r[3]),
                ])
            })
            .unwrap_or([0.0, 0.0, self.page_size.0, self.page_size.1]);
        self.push_simple_object(idx, PageObjectKind::Form, bb, res_name, 0, 0);
    }

    fn push_simple_object(
        &mut self,
        idx: usize,
        kind: PageObjectKind,
        bb: [f64; 4],
        resource_name: String,
        image_width: u32,
        image_height: u32,
    ) {
        let info = EditablePageObject {
            object_id: 0,
            kind,
            op_start: idx,
            op_end: idx,
            bbox: [bb[0] as f32, bb[1] as f32, bb[2] as f32, bb[3] as f32],
            text: String::new(),
            font_name: String::new(),
            font_size: 0.0,
            fill_argb: 0,
            stroke_argb: 0,
            line_width: 0.0,
            resource_name,
            image_width,
            image_height,
            angle_deg: 0.0,
        };
        self.push_object(ScannedObject {
            info,
            ctm_before: self.gs.ctm,
            tm_before: IDENTITY,
            lm_before: IDENTITY,
            tm_after: IDENTITY,
            lm_after: IDENTITY,
            origin_disp: (bb[0], bb[1]),
            font_key: Vec::new(),
            in_text_object: false,
            has_clip: false,
        });
    }
}

fn points_bbox(pts: &[(f64, f64)]) -> Option<[f64; 4]> {
    if pts.is_empty() {
        return None;
    }
    let (mut x0, mut y0, mut x1, mut y1) = (f64::INFINITY, f64::INFINITY, f64::NEG_INFINITY, f64::NEG_INFINITY);
    for &(x, y) in pts {
        if !x.is_finite() || !y.is_finite() {
            return None;
        }
        x0 = x0.min(x);
        y0 = y0.min(y);
        x1 = x1.max(x);
        y1 = y1.max(y);
    }
    Some([x0, y0, x1, y1])
}

fn ctm_avg_scale(m: &Mat) -> f64 {
    let sx = (m[0] * m[0] + m[1] * m[1]).sqrt();
    let sy = (m[2] * m[2] + m[3] * m[3]).sqrt();
    let s = (sx + sy) * 0.5;
    if s.is_finite() && s > 1e-6 { s } else { 1.0 }
}
