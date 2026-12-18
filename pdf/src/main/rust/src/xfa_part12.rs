// XFA primitive emitter (`Prim::Fill`, `Prim::Stroke`, `Prim::Text`, `Prim::ClipPush`,
// `Prim::ClipPop`) and interactive `XfaFormFieldRecord` generator.

fn estimate_text_width(text: &str, font_size: f32) -> f32 {
    text.chars().count() as f32 * font_size * 0.52
}

/// Word-wrap `text` to fit within `max_w` points at `font_size`.
fn wrap_xfa_text(text: &str, max_w: f32, font_size: f32) -> Vec<String> {
    let char_w = (font_size * 0.52).max(1.0);
    let max_chars = (max_w / char_w).floor().max(1.0) as usize;
    let normalized = text.replace("\r\n", "\n");
    let mut out = Vec::new();
    for raw_line in normalized.split(['\n', '\r']) {
        if raw_line.is_empty() {
            out.push(String::new());
            continue;
        }
        let mut cur = String::new();
        for word in raw_line.split(' ') {
            let w_len = word.chars().count();
            if cur.is_empty() {
                if w_len <= max_chars {
                    cur.push_str(word);
                } else {
                    let chars: Vec<char> = word.chars().collect();
                    for chunk in chars.chunks(max_chars) {
                        out.push(chunk.iter().collect());
                    }
                }
            } else if cur.chars().count() + 1 + w_len <= max_chars {
                cur.push(' ');
                cur.push_str(word);
            } else {
                out.push(std::mem::take(&mut cur));
                cur.push_str(word);
            }
        }
        if !cur.is_empty() {
            out.push(cur);
        }
    }
    out
}

fn rect_contour(x0: f32, y0: f32, x1: f32, y1: f32) -> Vec<(f32, f32)> {
    vec![(x0, y0), (x1, y0), (x1, y1), (x0, y1)]
}

fn rounded_rect_contour(x0: f32, y0: f32, x1: f32, y1: f32, radius: f32) -> Vec<(f32, f32)> {
    let r = radius.min((x1 - x0) * 0.5).min((y1 - y0) * 0.5);
    if r <= 0.25 {
        return rect_contour(x0, y0, x1, y1);
    }
    let corners = [
        (x1 - r, y0 + r, -90.0f32, 0.0f32),
        (x1 - r, y1 - r, 0.0, 90.0),
        (x0 + r, y1 - r, 90.0, 180.0),
        (x0 + r, y0 + r, 180.0, 270.0),
    ];
    let mut pts = Vec::with_capacity(20);
    for (cx, cy, a0, a1) in corners {
        for s in 0..=4 {
            let deg = a0 + (a1 - a0) * (s as f32 / 4.0);
            let rad = deg.to_radians();
            pts.push((cx + r * rad.cos(), cy + r * rad.sin()));
        }
    }
    pts
}

fn ellipse_points(cx: f32, cy: f32, rx: f32, ry: f32, start_deg: f32, sweep_deg: f32) -> Vec<(f32, f32)> {
    let steps = ((sweep_deg.abs() / 15.0).ceil() as usize).clamp(8, 48);
    let mut pts = Vec::with_capacity(steps + 1);
    for i in 0..=steps {
        let deg = start_deg + sweep_deg * (i as f32 / steps as f32);
        let rad = deg.to_radians();
        pts.push((cx + rx * rad.cos(), cy + ry * rad.sin()));
    }
    pts
}

impl XfaLayoutEngine {
    /// Convert XFA top-left box `(x, y, w, h)` to PDF bottom-left `[x0, y0, x1, y1]`.
    fn pdf_rect(&self, x: f32, y: f32, w: f32, h: f32) -> [f32; 4] {
        let ph = self.pages[self.cur_page].height;
        let y_top = ph - y;
        let y_bot = ph - (y + h);
        [x, y_bot, x + w, y_top]
    }

    fn push_prim(&mut self, prim: Prim) {
        let page = &mut self.pages[self.cur_page];
        if page.prims.len() < crate::MAX_PRIMITIVES {
            page.prims.push(prim);
        } else {
            page.truncated = true;
        }
    }

    fn emit_stroke_poly(&mut self, pts: Vec<(f32, f32)>, argb: u32, width: f32, closed: bool) {
        if pts.len() < 2 {
            return;
        }
        self.push_prim(Prim::Stroke {
            argb,
            width: width.max(0.25),
            dash: Vec::new(),
            dash_phase: 0.0,
            cap: 1,
            join: 1,
            miter: encode_stroke_miter(10.0, closed),
            pts,
            blend: BlendMode::Normal,
        });
    }

    fn emit_border_box(&mut self, x: f32, y: f32, w: f32, h: f32, border: &XfaBorder) {
        if w <= 0.0 || h <= 0.0 {
            return;
        }
        let [x0, y0, x1, y1] = self.pdf_rect(x, y, w, h);
        if let Some(fill) = border.fill_argb {
            let contour = rounded_rect_contour(x0, y0, x1, y1, border.radius);
            self.push_prim(Prim::Fill {
                argb: fill,
                even_odd: false,
                contours: vec![contour],
                blend: BlendMode::Normal,
            });
        }
        if let Some(stroke) = border.stroke_argb {
            let lw = if border.thickness > 0.0 { border.thickness } else { 0.5 };
            if border.bottom_only {
                self.emit_stroke_poly(vec![(x0, y0), (x1, y0)], stroke, lw, false);
            } else {
                let mut pts = rounded_rect_contour(x0, y0, x1, y1, border.radius);
                if let Some(&first) = pts.first() {
                    pts.push(first);
                }
                self.emit_stroke_poly(pts, stroke, lw, true);
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn emit_text_in_box(
        &mut self,
        text: &str,
        x: f32,
        y: f32,
        w: f32,
        h: f32,
        font: &XfaFont,
        para: XfaPara,
        multiline: bool,
    ) {
        if text.is_empty() || w <= 0.5 || h <= 0.5 {
            return;
        }
        let lines = if multiline {
            wrap_xfa_text(text, (w - 4.0).max(8.0), font.size)
        } else {
            vec![text.replace(['\r', '\n'], " ")]
        };
        let leading = font.size * 1.25;
        let total_text_h = lines.len() as f32 * leading;
        let start_y_offset = match para.v_align {
            1 => ((h - total_text_h) * 0.5).max(1.0),
            2 => (h - total_text_h - 1.0).max(1.0),
            _ => 1.0,
        };
        let ph = self.pages[self.cur_page].height;
        for (idx, line) in lines.into_iter().enumerate() {
            if line.is_empty() {
                continue;
            }
            let line_top = y + start_y_offset + idx as f32 * leading;
            if line_top > y + h + font.size * 0.5 {
                break;
            }
            let adv = estimate_text_width(&line, font.size);
            let tx = match para.h_align {
                1 => x + ((w - adv) * 0.5).max(2.0),
                2 => x + (w - adv - 2.0).max(2.0),
                _ => x + 2.0,
            };
            let baseline_pdf_y = ph - (line_top + font.size * 0.80);
            self.push_prim(Prim::Text {
                x: tx,
                y: baseline_pdf_y,
                size: font.size,
                argb: font.argb,
                text: line,
                stroke_argb: None,
                stroke_width: None,
                advance: adv,
                render_mode: 0,
                blend: BlendMode::Normal,
                is_bold: font.bold,
                is_italic: font.italic,
                font_family: font.family,
                outline: false,
                h_scale: 1.0,
                angle: 0.0,
            });
        }
    }

    fn render_draw(&mut self, d: &XfaDraw, x: f32, y: f32, w: f32, h: f32) {
        self.emit_border_box(x, y, w, h, &d.border);
        let ix = x + d.margin.left;
        let iy = y + d.margin.top;
        let iw = (w - d.margin.left - d.margin.right).max(0.0);
        let ih = (h - d.margin.top - d.margin.bottom).max(0.0);
        match &d.content {
            XfaDrawContent::Text(t) => {
                self.emit_text_in_box(t, ix, iy, iw, ih, &d.font, d.para, true);
            }
            XfaDrawContent::Line { slope_down, stroke_argb, thickness } => {
                let [x0, y0, x1, y1] = self.pdf_rect(ix, iy, iw, ih);
                let pts = if *slope_down { vec![(x0, y1), (x1, y0)] } else { vec![(x0, y0), (x1, y1)] };
                self.emit_stroke_poly(pts, *stroke_argb, *thickness, false);
            }
            XfaDrawContent::Rectangle { stroke_argb, fill_argb, thickness, radius } => {
                let [x0, y0, x1, y1] = self.pdf_rect(ix, iy, iw, ih);
                if let Some(fill) = fill_argb {
                    let contour = rounded_rect_contour(x0, y0, x1, y1, *radius);
                    self.push_prim(Prim::Fill {
                        argb: *fill,
                        even_odd: false,
                        contours: vec![contour],
                        blend: BlendMode::Normal,
                    });
                }
                if let Some(stroke) = stroke_argb {
                    let mut pts = rounded_rect_contour(x0, y0, x1, y1, *radius);
                    if let Some(&first) = pts.first() {
                        pts.push(first);
                    }
                    self.emit_stroke_poly(pts, *stroke, *thickness, true);
                }
            }
            XfaDrawContent::Arc { stroke_argb, fill_argb, thickness, start_deg, sweep_deg } => {
                let [x0, y0, x1, y1] = self.pdf_rect(ix, iy, iw, ih);
                let cx = (x0 + x1) * 0.5;
                let cy = (y0 + y1) * 0.5;
                let rx = ((x1 - x0) * 0.5).max(0.5);
                let ry = ((y1 - y0) * 0.5).max(0.5);
                let pts = ellipse_points(cx, cy, rx, ry, *start_deg, *sweep_deg);
                let closed = sweep_deg.abs() >= 359.0;
                if let Some(fill) = fill_argb {
                    self.push_prim(Prim::Fill {
                        argb: *fill,
                        even_odd: false,
                        contours: vec![pts.clone()],
                        blend: BlendMode::Normal,
                    });
                }
                if let Some(stroke) = stroke_argb {
                    self.emit_stroke_poly(pts, *stroke, *thickness, closed);
                }
            }
            XfaDrawContent::Empty => {}
        }
    }

    fn render_excl_group(&mut self, eg: &XfaExclGroup, x: f32, y: f32, w: f32, h: f32) {
        self.emit_border_box(x, y, w, h, &eg.border);
        let ix = x + eg.margin.left;
        let mut iy = y + eg.margin.top;
        let iw = (w - eg.margin.left - eg.margin.right).max(16.0);
        if let Some(cap) = &eg.caption {
            let cap_h = cap.font.size * 1.35;
            self.emit_text_in_box(&cap.text, ix, iy, iw, cap_h, &cap.font, cap.para, false);
            iy += cap_h + 2.0;
        }
        match eg.layout {
            XfaLayout::Position => {
                for f in &eg.fields {
                    let (fw, fh) = self.measure_node(&XfaNode::Field(f.clone()), iw, None, 0);
                    self.render_field(f, ix + f.x, iy + f.y, fw, fh, true);
                }
            }
            XfaLayout::LrTb | XfaLayout::RlTb | XfaLayout::Row | XfaLayout::RlRow => {
                let mut cx = ix;
                for f in &eg.fields {
                    let (fw, fh) = self.measure_node(&XfaNode::Field(f.clone()), iw, None, 0);
                    self.render_field(f, cx, iy, fw, fh, true);
                    cx += fw + 6.0;
                }
            }
            _ => {
                let mut cy = iy;
                for f in &eg.fields {
                    let (fw, fh) = self.measure_node(&XfaNode::Field(f.clone()), iw, None, 0);
                    self.render_field(f, ix, cy, fw, fh, true);
                    cy += fh + 2.0;
                }
            }
        }
    }

}
