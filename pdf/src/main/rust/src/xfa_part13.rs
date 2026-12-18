// XFA field primitive renderer & interactive widget metadata builder.

impl XfaLayoutEngine {
    fn render_field(&mut self, f: &XfaField, x: f32, y: f32, w: f32, h: f32, in_excl_group: bool) {
        let ix = x + f.margin.left;
        let iy = y + f.margin.top;
        let iw = (w - f.margin.left - f.margin.right).max(4.0);
        let ih = (h - f.margin.top - f.margin.bottom).max(4.0);

        let (cap_rect, val_rect) = split_caption_and_value(f, ix, iy, iw, ih);

        if let (Some(cap), Some((cx, cy, cw, ch))) = (&f.caption, cap_rect) {
            self.emit_text_in_box(&cap.text, cx, cy, cw, ch, &cap.font, cap.para, false);
        }
        let (vx, vy, vw, vh) = val_rect;

        let on_val = f.items_save.first().cloned().filter(|s| !s.is_empty()).unwrap_or_else(|| {
            if in_excl_group && !f.name.is_empty() {
                f.name.clone()
            } else {
                "1".to_string()
            }
        });
        let off_val = f.items_save.get(1).cloned().unwrap_or_else(|| "0".to_string());
        let is_checked = match &f.ui {
            XfaUiKind::CheckButton { .. } => {
                !f.value.is_empty()
                    && (f.value == on_val
                        || (!in_excl_group
                            && (f.value.eq_ignore_ascii_case("true")
                                || f.value.eq_ignore_ascii_case("yes")
                                || f.value == "1")))
            }
            _ => false,
        };

        let display_val = match &f.ui {
            XfaUiKind::ChoiceList { .. } => map_save_to_display(f, &f.value),
            XfaUiKind::TextEdit if f.password => "*".repeat(f.value.chars().count()),
            _ => f.value.clone(),
        };

        match &f.ui {
            XfaUiKind::CheckButton { round } => {
                let is_radio = *round || in_excl_group;
                let dim = vw.min(vh).clamp(8.0, 14.0);
                let bx = vx + ((vw - dim) * 0.5).max(0.0);
                let by = vy + ((vh - dim) * 0.5).max(0.0);
                let [x0, y0, x1, y1] = self.pdf_rect(bx, by, dim, dim);
                if is_radio {
                    let cx = (x0 + x1) * 0.5;
                    let cy = (y0 + y1) * 0.5;
                    let r = dim * 0.48;
                    self.emit_stroke_poly(ellipse_points(cx, cy, r, r, 0.0, 360.0), 0xFF33_3333, 0.8, true);
                    if is_checked {
                        self.push_prim(Prim::Fill {
                            argb: f.font.argb,
                            even_odd: false,
                            contours: vec![ellipse_points(cx, cy, r * 0.52, r * 0.52, 0.0, 360.0)],
                            blend: BlendMode::Normal,
                        });
                    }
                } else {
                    let pts = vec![(x0, y0), (x1, y0), (x1, y1), (x0, y1), (x0, y0)];
                    self.emit_stroke_poly(pts, 0xFF33_3333, 0.8, true);
                    if is_checked {
                        let check = vec![
                            (x0 + dim * 0.20, y0 + dim * 0.50),
                            (x0 + dim * 0.42, y0 + dim * 0.24),
                            (x0 + dim * 0.80, y0 + dim * 0.76),
                        ];
                        self.emit_stroke_poly(check, f.font.argb, 1.3, false);
                    }
                }
            }
            XfaUiKind::Button => {
                let mut btn_border = f.border.clone();
                if btn_border.fill_argb.is_none() {
                    btn_border.fill_argb = Some(0xFFE8_E8E8);
                }
                if btn_border.stroke_argb.is_none() {
                    btn_border.stroke_argb = Some(0xFF66_6666);
                    btn_border.thickness = 0.75;
                }
                self.emit_border_box(vx, vy, vw, vh, &btn_border);
                let label = f.caption.as_ref().map(|c| c.text.as_str()).unwrap_or(&f.name);
                self.emit_text_in_box(
                    label,
                    vx,
                    vy,
                    vw,
                    vh,
                    &f.font,
                    XfaPara { h_align: 1, v_align: 1 },
                    false,
                );
            }
            XfaUiKind::Signature => {
                let mut sig_border = f.border.clone();
                if sig_border.stroke_argb.is_none() {
                    sig_border.stroke_argb = Some(0xFF88_8888);
                    sig_border.thickness = 0.6;
                }
                self.emit_border_box(vx, vy, vw, vh, &sig_border);
                let label = if display_val.is_empty() { "Signature" } else { &display_val };
                self.emit_text_in_box(
                    label,
                    vx,
                    vy,
                    vw,
                    vh,
                    &XfaFont { argb: 0xFF66_6666, ..f.font.clone() },
                    XfaPara { h_align: 0, v_align: 1 },
                    false,
                );
            }
            XfaUiKind::ChoiceList { .. } => {
                let mut ch_border = f.border.clone();
                if ch_border.stroke_argb.is_none() {
                    ch_border.stroke_argb = Some(0xFF88_8888);
                    ch_border.thickness = 0.6;
                }
                self.emit_border_box(vx, vy, vw, vh, &ch_border);
                self.emit_text_in_box(
                    &display_val,
                    vx,
                    vy,
                    (vw - 12.0).max(4.0),
                    vh,
                    &f.font,
                    XfaPara { h_align: f.para.h_align, v_align: 1 },
                    false,
                );
                let [_, y0, x1, y1] = self.pdf_rect(vx, vy, vw, vh);
                let mid_y = (y0 + y1) * 0.5;
                let chev = vec![
                    (x1 - 9.0, mid_y + 2.0),
                    (x1 - 6.0, mid_y - 2.0),
                    (x1 - 3.0, mid_y + 2.0),
                ];
                self.emit_stroke_poly(chev, 0xFF44_4444, 0.8, false);
            }
            XfaUiKind::ImageEdit => {
                let mut img_border = f.border.clone();
                if img_border.stroke_argb.is_none() {
                    img_border.stroke_argb = Some(0xFFAA_AAAA);
                    img_border.thickness = 0.5;
                }
                self.emit_border_box(vx, vy, vw, vh, &img_border);
            }
            XfaUiKind::TextEdit | XfaUiKind::NumericEdit | XfaUiKind::DateTimeEdit => {
                let mut tb = f.border.clone();
                if tb.stroke_argb.is_none() {
                    tb.stroke_argb = Some(0xFF99_9999);
                    tb.thickness = 0.6;
                    tb.bottom_only = !f.multiline;
                }
                self.emit_border_box(vx, vy, vw, vh, &tb);
                let para = if f.multiline {
                    f.para
                } else {
                    XfaPara { h_align: f.para.h_align, v_align: 1 }
                };
                self.emit_text_in_box(&display_val, vx, vy, vw, vh, &f.font, para, f.multiline);
            }
        }

        // Record interactive overlay widget metadata for `list_form_fields`.
        let [px0, py0, px1, py1] = self.pdf_rect(vx, vy, vw, vh);
        let (type_code, mut flags) = match &f.ui {
            XfaUiKind::TextEdit | XfaUiKind::NumericEdit | XfaUiKind::DateTimeEdit => {
                let mut fl = 0u32;
                if f.multiline {
                    fl |= 1 << 12;
                }
                if f.password {
                    fl |= 1 << 13;
                }
                (0u8, fl)
            }
            XfaUiKind::CheckButton { round } => {
                if *round || in_excl_group {
                    (5u8, 1 << 15) // Radio button
                } else {
                    (1u8, 0u32) // Checkbox
                }
            }
            XfaUiKind::ChoiceList { multi_select, open } => {
                let mut fl = 1 << 17; // Combo by default
                if *multi_select {
                    fl |= 1 << 21;
                }
                if open == "userControl" {
                    fl |= 1 << 18;
                }
                (2u8, fl)
            }
            XfaUiKind::Signature => (4u8, 0u32),
            XfaUiKind::Button => (6u8, 1 << 16),
            XfaUiKind::ImageEdit => (3u8, 0u32),
        };
        if f.read_only || f.calculate.is_some() {
            flags |= 1 << 0; // ReadOnly
        }
        self.field_seq += 1;
        let id_key = if in_excl_group {
            format!("{}::radio::{}::{}", f.data_path, on_val, self.field_seq)
        } else if !f.data_path.is_empty() {
            format!("{}::{}", f.data_path, self.field_seq)
        } else {
            format!("anon::{}::{}", f.name, self.field_seq)
        };
        let display_name = if !f.data_path.is_empty() { f.data_path.clone() } else { f.name.clone() };
        self.pages[self.cur_page].fields.push(XfaFormFieldRecord {
            id: make_xfa_field_id(&id_key),
            type_code,
            rect: [px0 as f64, py0 as f64, px1 as f64, py1 as f64],
            name: display_name,
            data_path: f.data_path.clone(),
            value: display_val,
            checked: u8::from(is_checked),
            flags,
            max_len: f.max_chars,
            options_display: f.items_display.clone(),
            options_save: f.items_save.clone(),
            on_value: on_val,
            off_value: off_val,
        });
    }
}

fn map_save_to_display(f: &XfaField, raw: &str) -> String {
    if raw.is_empty() {
        return String::new();
    }
    for (idx, save) in f.items_save.iter().enumerate() {
        if save == raw {
            if let Some(disp) = f.items_display.get(idx) {
                return disp.clone();
            }
        }
    }
    raw.to_string()
}

type RectTuple = (f32, f32, f32, f32);

/// Split a field's content box into `(optional_caption_rect, value_rect)` honoring `caption.placement`
/// and `caption.reserve`.
fn split_caption_and_value(
    f: &XfaField,
    x: f32,
    y: f32,
    w: f32,
    h: f32,
) -> (Option<RectTuple>, RectTuple) {
    if matches!(f.ui, XfaUiKind::Button) {
        return (None, (x, y, w, h));
    }
    let Some(cap) = &f.caption else {
        return (None, (x, y, w, h));
    };
    let is_check = matches!(f.ui, XfaUiKind::CheckButton { .. });
    match cap.placement.as_str() {
        "top" => {
            let r = cap.reserve.unwrap_or(cap.font.size * 1.4).min(h * 0.6);
            (Some((x, y, w, r)), (x, y + r, w, (h - r).max(4.0)))
        }
        "bottom" => {
            let r = cap.reserve.unwrap_or(cap.font.size * 1.4).min(h * 0.6);
            (Some((x, y + h - r, w, r)), (x, y, w, (h - r).max(4.0)))
        }
        "right" => {
            let val_w = if is_check {
                16.0f32.min(w * 0.4)
            } else {
                let r = cap
                    .reserve
                    .unwrap_or_else(|| (estimate_text_width(&cap.text, cap.font.size) + 6.0).min(w * 0.5));
                (w - r).max(12.0)
            };
            (Some((x + val_w, y, (w - val_w).max(0.0), h)), (x, y, val_w, h))
        }
        _ => {
            // "left" or "inline"
            let r = cap
                .reserve
                .unwrap_or_else(|| (estimate_text_width(&cap.text, cap.font.size) + 6.0).min(w * 0.45));
            let r = r.min((w - 12.0).max(0.0));
            (Some((x, y, r, h)), (x + r, y, (w - r).max(4.0), h))
        }
    }
}
