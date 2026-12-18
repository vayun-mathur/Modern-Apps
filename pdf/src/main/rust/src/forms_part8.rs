// Widget appearance synthesis (Item 8a button widgets, Item 13 /MK, Item 15 Unicode Type0).

fn is_win_ansi_representable(s: &str) -> bool {
    let mut win_rev: Option<HashMap<char, u8>> = None;
    for c in s.chars() {
        if c.is_ascii() {
            continue;
        }
        let rev = win_rev.get_or_insert_with(|| {
            encoding::win_ansi().iter().map(|(&code, &ch)| (ch, code as u8)).collect()
        });
        if !rev.contains_key(&c) {
            return false;
        }
    }
    true
}

fn unicode_field_font_resources(text: &str) -> (Dictionary, Vec<u8>) {
    let mut units: Vec<u16> = text.encode_utf16().collect();
    units.sort_unstable();
    units.dedup();
    let mut cmap = String::from(
        "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n\
         1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n",
    );
    for chunk in units.chunks(100) {
        cmap.push_str(&format!("{} beginbfchar\n", chunk.len()));
        for &u in chunk {
            cmap.push_str(&format!("<{u:04X}> <{u:04X}>\n"));
        }
        cmap.push_str("endbfchar\n");
    }
    cmap.push_str("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n");
    let tounicode = Stream::new(dictionary! {}, cmap.into_bytes());
    let cid_font = dictionary! {
        "Type" => name_obj("Font"),
        "Subtype" => name_obj("CIDFontType2"),
        "BaseFont" => name_obj("Helvetica"),
        "DW" => Object::Integer(600),
    };
    let type0 = dictionary! {
        "Type" => name_obj("Font"),
        "Subtype" => name_obj("Type0"),
        "BaseFont" => name_obj("Helvetica"),
        "Encoding" => name_obj("Identity-H"),
        "DescendantFonts" => Object::Array(vec![Object::Dictionary(cid_font)]),
        "ToUnicode" => Object::Stream(tounicode),
    };
    let mut res = helvetica_resources();
    if let Ok(Object::Dictionary(fonts)) = res.get_mut(b"Font") {
        fonts.set("FU1", Object::Dictionary(type0));
    }
    (res, b"FU1".to_vec())
}

fn format_pdf_hex_utf16(s: &str) -> String {
    let mut out = String::with_capacity(s.len() * 4 + 2);
    out.push('<');
    for u in s.encode_utf16() {
        out.push_str(&format!("{u:04X}"));
    }
    out.push('>');
    out
}

fn mk_color_op(doc: &Document, mk: &Dictionary, key: &[u8], stroke: bool) -> Option<String> {
    let arr = mk
        .get(key)
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_array().ok())?;
    let c: Vec<f64> = arr
        .iter()
        .filter_map(|o| deref(doc, o).or(Some(o)).and_then(num))
        .filter(|v| v.is_finite())
        .map(|v| v.clamp(0.0, 1.0))
        .collect();
    match (c.len(), stroke) {
        (1, false) => Some(format!("{:.3} g ", c[0])),
        (1, true) => Some(format!("{:.3} G ", c[0])),
        (3, false) => Some(format!("{:.3} {:.3} {:.3} rg ", c[0], c[1], c[2])),
        (3, true) => Some(format!("{:.3} {:.3} {:.3} RG ", c[0], c[1], c[2])),
        (4, false) => Some(format!("{:.3} {:.3} {:.3} {:.3} k ", c[0], c[1], c[2], c[3])),
        (4, true) => Some(format!("{:.3} {:.3} {:.3} {:.3} K ", c[0], c[1], c[2], c[3])),
        _ => None,
    }
}

fn push_circle_path(out: &mut String, cx: f64, cy: f64, r: f64) {
    let k = 0.552_284_75 * r;
    out.push_str(&format!("{:.2} {:.2} m ", cx + r, cy));
    out.push_str(&format!("{:.2} {:.2} {:.2} {:.2} {:.2} {:.2} c ", cx + r, cy + k, cx + k, cy + r, cx, cy + r));
    out.push_str(&format!("{:.2} {:.2} {:.2} {:.2} {:.2} {:.2} c ", cx - k, cy + r, cx - r, cy + k, cx - r, cy));
    out.push_str(&format!("{:.2} {:.2} {:.2} {:.2} {:.2} {:.2} c ", cx - r, cy - k, cx - k, cy - r, cx, cy - r));
    out.push_str(&format!("{:.2} {:.2} {:.2} {:.2} {:.2} {:.2} c h ", cx + k, cy - r, cx + r, cy - k, cx + r, cy));
}

fn build_button_appearance(
    doc: &Document,
    widget: &Dictionary,
    w: f64,
    h: f64,
    flags: u32,
) -> Option<Vec<u8>> {
    if flags & (1 << 16) != 0 {
        return None;
    }
    let is_radio = flags & (1 << 15) != 0;
    let is_checked = match widget
        .get(b"AS")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok())
    {
        Some(s) => s != b"Off",
        None => {
            let v_name = widget_attr(doc, widget, b"V")
                .or_else(|| widget_attr(doc, widget, b"DV"))
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| match o {
                    Object::Name(n) => Some(n.clone()),
                    Object::String(s, _) => Some(s.clone()),
                    _ => None,
                });
            match v_name {
                Some(v) if !v.is_empty() && v != b"Off" => {
                    if let Some(on_state) = button_on_state_name(doc, widget) {
                        v == on_state
                    } else {
                        true
                    }
                }
                _ => false,
            }
        }
    };

    let mk = widget
        .get(b"MK")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok());
    let bg_op = mk.and_then(|d| mk_color_op(doc, d, b"BG", false));
    let bc_op = mk.and_then(|d| mk_color_op(doc, d, b"BC", true));
    let mark_char = mk
        .and_then(|d| d.get(b"CA").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_str().ok())
        .and_then(|s| s.first().copied())
        .unwrap_or(if is_radio { b'l' } else { b'4' });

    if !is_checked && bg_op.is_none() && bc_op.is_none() {
        return None;
    }

    let mut out = String::from("q ");
    let dim = w.min(h);
    let lw = (dim * 0.08).clamp(0.75, 2.0);
    let is_circle = is_radio && mark_char == b'l';
    if let Some(bg) = bg_op {
        out.push_str(&bg);
        if is_circle {
            push_circle_path(&mut out, w * 0.5, h * 0.5, (dim * 0.5 - lw * 0.5).max(0.5));
            out.push_str("f ");
        } else {
            out.push_str(&format!("0 0 {w:.2} {h:.2} re f "));
        }
    }
    if let Some(bc) = bc_op {
        out.push_str(&format!("{lw:.2} w {bc}"));
        if is_circle {
            push_circle_path(&mut out, w * 0.5, h * 0.5, (dim * 0.5 - lw * 0.5).max(0.5));
            out.push_str("S ");
        } else {
            let half = lw * 0.5;
            out.push_str(&format!(
                "{half:.2} {half:.2} {:.2} {:.2} re S ",
                (w - lw).max(0.5),
                (h - lw).max(0.5)
            ));
        }
    }
    if is_checked {
        let da = da_of(doc, widget_attr(doc, widget, b"DA"));
        let (r, g, b) = argb_rgb(da.argb);
        let cx = w * 0.5;
        let cy = h * 0.5;
        let rad = dim * 0.30;
        match mark_char {
            b'l' => {
                out.push_str(&format!("{r:.3} {g:.3} {b:.3} rg "));
                push_circle_path(&mut out, cx, cy, rad.max(1.0));
                out.push_str("f ");
            }
            b'8' => {
                let slw = (dim * 0.12).clamp(1.0, 3.0);
                out.push_str(&format!(
                    "{slw:.2} w 1 J {r:.3} {g:.3} {b:.3} RG \
                     {:.2} {:.2} m {:.2} {:.2} l {:.2} {:.2} m {:.2} {:.2} l S ",
                    cx - rad, cy - rad, cx + rad, cy + rad,
                    cx - rad, cy + rad, cx + rad, cy - rad
                ));
            }
            b'n' => {
                out.push_str(&format!(
                    "{r:.3} {g:.3} {b:.3} rg {:.2} {:.2} {:.2} {:.2} re f ",
                    cx - rad, cy - rad, rad * 2.0, rad * 2.0
                ));
            }
            b'u' => {
                out.push_str(&format!(
                    "{r:.3} {g:.3} {b:.3} rg {:.2} {:.2} m {:.2} {:.2} l {:.2} {:.2} l {:.2} {:.2} l h f ",
                    cx, cy + rad, cx + rad, cy, cx, cy - rad, cx - rad, cy
                ));
            }
            _ => {
                let slw = (dim * 0.13).clamp(1.0, 3.0);
                out.push_str(&format!(
                    "{slw:.2} w 1 J 1 j {r:.3} {g:.3} {b:.3} RG \
                     {:.2} {:.2} m {:.2} {:.2} l {:.2} {:.2} l S ",
                    w * 0.20, h * 0.50,
                    w * 0.42, h * 0.25,
                    w * 0.80, h * 0.76
                ));
            }
        }
    }
    out.push('Q');
    Some(out.into_bytes())
}

#[cfg_attr(not(test), allow(dead_code))]
pub(crate) fn widget_value_appearance(
    doc: &Document,
    widget: &Dictionary,
    rect: [f64; 4],
) -> Option<(Vec<u8>, Dictionary, [f64; 4], Mat)> {
    widget_value_appearance_on_page(doc, widget, rect, 0)
}

pub(crate) fn widget_value_appearance_on_page(
    doc: &Document,
    widget: &Dictionary,
    rect: [f64; 4],
    fallback_page_rot: i64,
) -> Option<(Vec<u8>, Dictionary, [f64; 4], Mat)> {
    let ft = widget_attr(doc, widget, b"FT")
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok())?;

    let r = normalize_rect(rect);
    let (rw, rh) = (r[2] - r[0], r[3] - r[1]);
    if !(rw > 0.0 && rh > 0.0) {
        return None;
    }

    let flags = widget_attr(doc, widget, b"Ff")
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .unwrap_or(0.0) as u32;

    let page_rot = widget
        .get(b"P")
        .ok()
        .and_then(|o| o.as_reference().ok())
        .map(|pid| page_rotation(doc, pid))
        .unwrap_or(fallback_page_rot);
    let mk_rot = widget
        .get(b"MK")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|mk| mk.get(b"R").ok())
        .or_else(|| widget.get(b"Rotate").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .map(|v| ((((v as i64 % 360) + 360) % 360) / 90) * 90)
        .unwrap_or(0);
    let effective_rot = (page_rot + mk_rot).rem_euclid(360);
    let (w, h, apm) = display_orientation(effective_rot, rw, rh);

    if ft == b"Btn" {
        let content = build_button_appearance(doc, widget, w, h, flags)?;
        return Some((content, Dictionary::new(), [0.0, 0.0, w, h], apm));
    }

    let choice = ft == b"Ch";
    if ft != b"Tx" && !choice {
        return None;
    }
    if flags & (1 << 13) != 0 {
        return None;
    }
    let value = widget_display_value(doc, widget, choice)?;
    let da = da_of(doc, widget_attr(doc, widget, b"DA"));
    let unicode_hex = !is_win_ansi_representable(&value);
    let (res, font) = if unicode_hex {
        unicode_field_font_resources(&value)
    } else {
        da_font_resources_for_widget(doc, Some(widget), da.font.as_deref())
    };
    let quadding = quadding_of(doc, widget_attr(doc, widget, b"Q"));
    let max_len = widget_attr(doc, widget, b"MaxLen")
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .unwrap_or(0.0) as usize;
    let multiline = !choice && flags & (1 << 12) != 0;
    let comb = !choice && flags & (1 << 24) != 0;
    let size = field_font_size_fit(da.size, w, h, &value, multiline);
    let mut content = Vec::new();
    if let Some(mk) = widget
        .get(b"MK")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
    {
        if let Some(bg) = mk_color_op(doc, mk, b"BG", false) {
            content.extend_from_slice(format!("q {bg}0 0 {w:.2} {h:.2} re f Q ").as_bytes());
        }
        if let Some(bc) = mk_color_op(doc, mk, b"BC", true) {
            content.extend_from_slice(
                format!("q 1 w {bc}0.5 0.5 {:.2} {:.2} re S Q ", (w - 1.0).max(0.5), (h - 1.0).max(0.5))
                    .as_bytes(),
            );
        }
    }
    content.extend_from_slice(&build_text_appearance_inner(
        &value,
        w,
        h,
        size,
        &font,
        da.argb,
        quadding,
        multiline,
        comb,
        max_len,
        unicode_hex,
    ));
    Some((content, res, [0.0, 0.0, w, h], apm))
}
