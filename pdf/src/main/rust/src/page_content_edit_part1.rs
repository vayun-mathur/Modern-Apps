// Content-stream scanner core (graphics state, colors, dispatch).

struct PendingTextRun {
    op_start: usize,
    op_end: usize,
    ctm_before: Mat,
    tm_before: Mat,
    lm_before: Mat,
    tm_after: Mat,
    lm_after: Mat,
    origin_disp: (f64, f64),
    bbox: [f64; 4],
    text: String,
    font_key: Vec<u8>,
    font_name: String,
    font_size_disp: f32,
    fill_argb: u32,
    angle_deg: f32,
    q_depth: usize,
    last_end_disp: (f64, f64),
    baseline_dir: (f64, f64),
    can_extend: bool,
}

struct ContentScanner<'a> {
    doc: &'a Document,
    resources: Option<Dictionary>,
    base: Mat,
    page_size: (f64, f64),
    fonts: HashMap<Vec<u8>, FontInfo>,
    xobjects: HashMap<Vec<u8>, ObjectId>,
    shadings: HashMap<Vec<u8>, ObjectId>,
    colorspaces: HashMap<Vec<u8>, ObjectId>,
    extgstates: HashMap<Vec<u8>, ObjectId>,
    gs: GraphicsState,
    stack: Vec<GraphicsState>,
    in_text: bool,
    tm: Mat,
    lm: Mat,
    path_start_op: Option<usize>,
    path_pts_disp: Vec<(f64, f64)>,
    path_cur_user: (f64, f64),
    path_start_user: (f64, f64),
    path_has_clip: bool,
    pending_text: Option<PendingTextRun>,
    objects: Vec<ScannedObject>,
}

pub(crate) fn scan_page_objects(
    doc: &Document,
    page_id: ObjectId,
    ops: &[Operation],
) -> (Vec<ScannedObject>, Vec<OpTextAnchor>) {
    let _font_cache = crate::FontCacheScope::new();
    let base = page_base_matrix(doc, page_id);
    let (pw, ph) = page_display_size(doc, page_id);
    let resources = resources_dict(doc, page_id);
    let (fonts, xobjects, shadings, colorspaces, extgstates) = match &resources {
        Some(r) => (
            fonts_from_resources(doc, r),
            xobjects_from_resources(doc, r),
            shadings_from_resources(doc, r),
            colorspaces_from_resources(doc, r),
            extgstates_from_resources(doc, r),
        ),
        None => Default::default(),
    };
    let mut scanner = ContentScanner {
        doc,
        resources,
        base,
        page_size: (pw as f64, ph as f64),
        fonts,
        xobjects,
        shadings,
        colorspaces,
        extgstates,
        gs: GraphicsState::default(),
        stack: Vec::new(),
        in_text: false,
        tm: IDENTITY,
        lm: IDENTITY,
        path_start_op: None,
        path_pts_disp: Vec::new(),
        path_cur_user: (0.0, 0.0),
        path_start_user: (0.0, 0.0),
        path_has_clip: false,
        pending_text: None,
        objects: Vec::new(),
    };
    let mut anchors = Vec::with_capacity(ops.len());
    for (idx, op) in ops.iter().enumerate() {
        scanner.step(idx, op);
        anchors.push(OpTextAnchor { lm_after: scanner.lm, leading_after: scanner.gs.leading });
    }
    scanner.flush_pending_text();
    (scanner.objects, anchors)
}

impl<'a> ContentScanner<'a> {
    fn disp_ctm(&self) -> Mat {
        mat_mul(&self.gs.ctm, &self.base)
    }

    fn dev(&self, x: f64, y: f64) -> (f64, f64) {
        let d = self.disp_ctm();
        transform(&d, x, y)
    }

    fn num_op(&self, o: &[Object], i: usize) -> Option<f64> {
        o.get(i)
            .and_then(|x| deref(self.doc, x).and_then(num).or_else(|| num(x)))
            .filter(|v| v.is_finite())
    }

    fn push_object(&mut self, mut obj: ScannedObject) {
        if self.objects.len() >= MAX_EDITABLE_OBJECTS {
            return;
        }
        obj.info.object_id = self.objects.len() as u32;
        self.objects.push(obj);
    }

    fn flush_pending_text(&mut self) {
        let Some(run) = self.pending_text.take() else {
            return;
        };
        if run.text.trim().is_empty() || !run.bbox.iter().all(|v| v.is_finite()) {
            return;
        }
        let info = EditablePageObject {
            object_id: 0,
            kind: PageObjectKind::Text,
            op_start: run.op_start,
            op_end: run.op_end,
            bbox: [run.bbox[0] as f32, run.bbox[1] as f32, run.bbox[2] as f32, run.bbox[3] as f32],
            text: run.text,
            font_name: run.font_name,
            font_size: run.font_size_disp,
            fill_argb: run.fill_argb,
            stroke_argb: 0,
            line_width: 0.0,
            resource_name: String::new(),
            image_width: 0,
            image_height: 0,
            angle_deg: run.angle_deg,
        };
        self.push_object(ScannedObject {
            info,
            ctm_before: run.ctm_before,
            tm_before: run.tm_before,
            lm_before: run.lm_before,
            tm_after: run.tm_after,
            lm_after: run.lm_after,
            origin_disp: run.origin_disp,
            font_key: run.font_key,
            in_text_object: true,
            has_clip: false,
        });
    }

    fn step(&mut self, idx: usize, op: &Operation) {
        let o = &op.operands;
        match op.operator.as_str() {
            "q" => {
                self.flush_pending_text();
                if self.stack.len() < MAX_GRAPHICS_STACK * 16 {
                    self.stack.push(self.gs.clone());
                }
            }
            "Q" => {
                self.flush_pending_text();
                if let Some(saved) = self.stack.pop() {
                    self.gs = saved;
                }
            }
            "cm" => {
                self.flush_pending_text();
                if let Some(m) = read_matrix(o) {
                    let next = mat_mul(&m, &self.gs.ctm);
                    if next.iter().all(|v| v.is_finite()) {
                        self.gs.ctm = next;
                    }
                }
            }
            "w" => {
                if let Some(v) = self.num_op(o, 0) {
                    self.gs.line_width = v.abs();
                }
            }
            "gs" => {
                self.flush_pending_text();
                self.apply_ext_gstate(o);
            }
            "rg" | "RG" | "g" | "G" | "k" | "K" | "cs" | "CS" | "sc" | "SC" | "scn" | "SCN" => {
                self.flush_pending_text();
                self.handle_color(op.operator.as_str(), o);
            }
            "BT" => {
                self.flush_pending_text();
                self.in_text = true;
                self.tm = IDENTITY;
                self.lm = IDENTITY;
            }
            "ET" => {
                self.flush_pending_text();
                self.in_text = false;
            }
            "Tf" => {
                self.flush_pending_text();
                if let Some(Object::Name(name)) = o.first() {
                    self.gs.font_key = name.clone();
                }
                if let Some(sz) = self.num_op(o, 1) {
                    self.gs.font_size = sz;
                }
            }
            "TL" => {
                if let Some(v) = self.num_op(o, 0) {
                    self.gs.leading = v;
                }
            }
            "Tc" => {
                self.flush_pending_text();
                if let Some(v) = self.num_op(o, 0) {
                    self.gs.char_spacing = v;
                }
            }
            "Tw" => {
                self.flush_pending_text();
                if let Some(v) = self.num_op(o, 0) {
                    self.gs.word_spacing = v;
                }
            }
            "Tz" => {
                self.flush_pending_text();
                if let Some(v) = self.num_op(o, 0) {
                    self.gs.h_scale = v / 100.0;
                }
            }
            "Ts" => {
                self.flush_pending_text();
                if let Some(v) = self.num_op(o, 0) {
                    self.gs.rise = v;
                }
            }
            "Tr" => {
                self.flush_pending_text();
                if let Some(v) = self.num_op(o, 0) {
                    self.gs.render_mode = (v as i64).clamp(0, 7);
                }
            }
            "Tm" => {
                self.flush_pending_text();
                if let Some(m) = read_matrix(o) {
                    self.lm = m;
                    self.tm = m;
                }
            }
            "Td" => {
                if let (Some(tx), Some(ty)) = (self.num_op(o, 0), self.num_op(o, 1)) {
                    if ty.abs() > 0.5 {
                        self.flush_pending_text();
                    }
                    self.lm = mat_mul(&translate(tx, ty), &self.lm);
                    self.tm = self.lm;
                }
            }
            "TD" => {
                self.flush_pending_text();
                if let (Some(tx), Some(ty)) = (self.num_op(o, 0), self.num_op(o, 1)) {
                    self.gs.leading = -ty;
                    self.lm = mat_mul(&translate(tx, ty), &self.lm);
                    self.tm = self.lm;
                }
            }
            "T*" => {
                self.flush_pending_text();
                self.lm = mat_mul(&translate(0.0, -self.gs.leading), &self.lm);
                self.tm = self.lm;
            }
            "Tj" | "TJ" | "'" | "\"" => self.handle_text_show(idx, op.operator.as_str(), o),
            "m" | "l" | "c" | "v" | "y" | "re" | "h" | "W" | "W*" => {
                self.handle_path_build(idx, op.operator.as_str(), o);
            }
            "f" | "F" | "f*" | "S" | "s" | "B" | "B*" | "b" | "b*" => {
                self.handle_path_paint(idx, op.operator.as_str());
            }
            "n" => self.clear_path(),
            "Do" => {
                self.flush_pending_text();
                self.handle_do(idx, o);
            }
            "BI" => {
                self.flush_pending_text();
                self.handle_inline_image(idx, o);
            }
            "sh" => {
                self.flush_pending_text();
                self.handle_shading(idx, o);
            }
            _ => {}
        }
    }

    fn apply_ext_gstate(&mut self, o: &[Object]) {
        let Some(Object::Name(name)) = o.first() else {
            return;
        };
        let dict = if let Some(&id) = self.extgstates.get(name) {
            self.doc.get_dictionary(id).ok().cloned()
        } else {
            self.resources.as_ref().and_then(|r| {
                r.get(b"ExtGState")
                    .ok()
                    .and_then(|x| deref(self.doc, x))
                    .and_then(|x| x.as_dict().ok())
                    .and_then(|d| d.get(name).ok())
                    .and_then(|x| deref(self.doc, x))
                    .and_then(|x| x.as_dict().ok())
                    .cloned()
            })
        };
        let Some(d) = dict else { return };
        let scalar = |key: &[u8]| {
            d.get(key)
                .ok()
                .and_then(|x| deref(self.doc, x).or(Some(x)))
                .and_then(num)
                .filter(|v| v.is_finite())
        };
        if let Some(v) = scalar(b"CA") {
            self.gs.alpha_stroke = v.clamp(0.0, 1.0);
        }
        if let Some(v) = scalar(b"ca") {
            self.gs.alpha_fill = v.clamp(0.0, 1.0);
        }
        if let Some(v) = scalar(b"LW") {
            self.gs.line_width = v.abs();
        }
    }

    fn handle_color(&mut self, op_name: &str, o: &[Object]) {
        let nums: Vec<f64> = o
            .iter()
            .filter_map(|x| deref(self.doc, x).and_then(num).or_else(|| num(x)))
            .filter(|v| v.is_finite())
            .collect();
        match op_name {
            "rg" if nums.len() == 3 => {
                self.gs.fill = rgb_to_argb(nums[0], nums[1], nums[2]);
                self.gs.non_stroke_cs = CsKind::DeviceRGB;
            }
            "RG" if nums.len() == 3 => {
                self.gs.stroke = rgb_to_argb(nums[0], nums[1], nums[2]);
                self.gs.stroke_cs = CsKind::DeviceRGB;
            }
            "g" if !nums.is_empty() => {
                self.gs.fill = gray_to_argb(nums[0]);
                self.gs.non_stroke_cs = CsKind::DeviceGray;
            }
            "G" if !nums.is_empty() => {
                self.gs.stroke = gray_to_argb(nums[0]);
                self.gs.stroke_cs = CsKind::DeviceGray;
            }
            "k" if nums.len() == 4 => {
                self.gs.fill = cmyk_to_argb(nums[0], nums[1], nums[2], nums[3]);
                self.gs.non_stroke_cs = CsKind::DeviceCMYK;
            }
            "K" if nums.len() == 4 => {
                self.gs.stroke = cmyk_to_argb(nums[0], nums[1], nums[2], nums[3]);
                self.gs.stroke_cs = CsKind::DeviceCMYK;
            }
            "cs" => {
                if let Some(n) = o.first() {
                    if let Some(k) = parse_named_cs(self.doc, n, self.resources.as_ref(), &self.colorspaces) {
                        if let Some(c) = cs_initial_color(self.doc, &k, &self.colorspaces) {
                            self.gs.fill = c;
                        }
                        self.gs.non_stroke_cs = k;
                    }
                }
            }
            "CS" => {
                if let Some(n) = o.first() {
                    if let Some(k) = parse_named_cs(self.doc, n, self.resources.as_ref(), &self.colorspaces) {
                        if let Some(c) = cs_initial_color(self.doc, &k, &self.colorspaces) {
                            self.gs.stroke = c;
                        }
                        self.gs.stroke_cs = k;
                    }
                }
            }
            "sc" | "scn" if !nums.is_empty() => {
                if let Some(c) = eval_cs_to_rgb(self.doc, &self.gs.non_stroke_cs, &nums, &self.colorspaces) {
                    self.gs.fill = c;
                }
            }
            "SC" | "SCN" if !nums.is_empty() => {
                if let Some(c) = eval_cs_to_rgb(self.doc, &self.gs.stroke_cs, &nums, &self.colorspaces) {
                    self.gs.stroke = c;
                }
            }
            _ => {}
        }
    }
}
