// XFA `<template>` attribute & field parser.

fn parse_margin(node: &XmlNode) -> XfaMargin {
    let Some(m) = node.first_child("margin") else {
        return XfaMargin::default();
    };
    XfaMargin {
        top: m.attr("topInset").and_then(parse_xfa_length).unwrap_or(0.0).max(0.0),
        right: m.attr("rightInset").and_then(parse_xfa_length).unwrap_or(0.0).max(0.0),
        bottom: m.attr("bottomInset").and_then(parse_xfa_length).unwrap_or(0.0).max(0.0),
        left: m.attr("leftInset").and_then(parse_xfa_length).unwrap_or(0.0).max(0.0),
    }
}

fn parse_font(node: &XmlNode) -> XfaFont {
    let Some(f) = node.first_child("font") else {
        return XfaFont::default();
    };
    let size = f.attr("size").and_then(parse_xfa_length).unwrap_or(10.0).clamp(4.0, 144.0);
    let bold = f.attr("weight").is_some_and(|w| w.eq_ignore_ascii_case("bold"));
    let italic = f.attr("posture").is_some_and(|p| p.eq_ignore_ascii_case("italic"));
    let tf = f.attr("typeface").unwrap_or("").to_ascii_lowercase();
    let family = if tf.contains("courier") || tf.contains("mono") || tf.contains("consol") {
        2
    } else if tf.contains("times") || tf.contains("serif") || tf.contains("georgia") {
        1
    } else {
        0
    };
    let argb = f
        .first_child("fill")
        .and_then(|fill| fill.first_child("color"))
        .and_then(|c| c.attr("value"))
        .and_then(parse_xfa_color)
        .unwrap_or(0xFF00_0000);
    XfaFont { size, bold, italic, family, argb }
}

fn parse_para(node: &XmlNode) -> XfaPara {
    let Some(p) = node.first_child("para") else {
        return XfaPara::default();
    };
    let h_align = match p.attr("hAlign").unwrap_or("left") {
        "center" => 1,
        "right" => 2,
        _ => 0,
    };
    let v_align = match p.attr("vAlign").unwrap_or("top") {
        "middle" => 1,
        "bottom" => 2,
        _ => 0,
    };
    XfaPara { h_align, v_align }
}

fn parse_border(node: &XmlNode) -> XfaBorder {
    let Some(b) = node.first_child("border") else {
        return XfaBorder::default();
    };
    if b.attr("presence").is_some_and(|p| p == "hidden" || p == "invisible") {
        return XfaBorder::default();
    }
    let fill_argb = b
        .first_child("fill")
        .filter(|fl| fl.attr("presence").is_none_or(|p| p != "hidden" && p != "invisible"))
        .and_then(|fl| fl.first_child("color"))
        .and_then(|c| c.attr("value"))
        .and_then(parse_xfa_color);
    let edges: Vec<&XmlNode> = b.child_elements().filter(|c| c.local_name == "edge").collect();
    let mut visible_edges = 0usize;
    let mut thickness = 0.0f32;
    let mut stroke_argb = None;
    let mut bottom_visible = false;
    for (idx, edge) in edges.iter().enumerate() {
        let hidden = edge.attr("presence").is_some_and(|p| p == "hidden" || p == "invisible");
        if hidden {
            continue;
        }
        visible_edges += 1;
        if idx == 2 {
            bottom_visible = true;
        }
        let t = edge.attr("thickness").and_then(parse_xfa_length).unwrap_or(0.5);
        if t > thickness {
            thickness = t;
        }
        if stroke_argb.is_none() {
            stroke_argb = edge
                .first_child("color")
                .and_then(|c| c.attr("value"))
                .and_then(parse_xfa_color)
                .or(Some(0xFF00_0000));
        }
    }
    let bottom_only = edges.len() >= 3 && visible_edges == 1 && bottom_visible;
    let radius = b
        .first_child("corner")
        .and_then(|c| c.attr("radius"))
        .and_then(parse_xfa_length)
        .unwrap_or(0.0)
        .max(0.0);
    XfaBorder { stroke_argb, fill_argb, thickness, bottom_only, radius }
}

fn parse_bind(node: &XmlNode) -> XfaBind {
    let Some(b) = node.first_child("bind") else {
        return XfaBind::default();
    };
    let kind = match b.attr("match").unwrap_or("once") {
        "none" => XfaBindMatch::None,
        "global" => XfaBindMatch::Global,
        "dataRef" => XfaBindMatch::DataRef(b.attr("ref").unwrap_or("").trim().to_string()),
        _ => XfaBindMatch::Once,
    };
    XfaBind { kind }
}

fn parse_occur(node: &XmlNode) -> XfaOccur {
    let Some(o) = node.first_child("occur") else {
        return XfaOccur::default();
    };
    let min = o.attr("min").and_then(|s| s.trim().parse::<usize>().ok()).unwrap_or(1);
    let max = match o.attr("max").map(str::trim) {
        Some("-1") => None,
        Some(s) => Some(s.parse::<usize>().unwrap_or(1).min(MAX_XFA_OCCUR)),
        None => Some(min.max(1)),
    };
    let initial = o.attr("initial").and_then(|s| s.trim().parse::<usize>().ok()).unwrap_or(min);
    XfaOccur { min: min.min(MAX_XFA_OCCUR), max, initial: initial.min(MAX_XFA_OCCUR) }
}

fn extract_value_text(val_node: &XmlNode) -> String {
    if let Some(ex) = val_node.first_child("exData") {
        let ct = ex.attr("contentType").unwrap_or("");
        if ct.eq_ignore_ascii_case("text/html") || ex.first_child("body").is_some() {
            return ex.xhtml_plain_text();
        }
        return ex.text_content();
    }
    for tag in ["text", "integer", "decimal", "float", "date", "time", "dateTime", "boolean"] {
        if let Some(ch) = val_node.first_child(tag) {
            return ch.text_content();
        }
    }
    val_node.text_content().trim().to_string()
}

fn parse_caption(node: &XmlNode) -> Option<XfaCaption> {
    let c = node.first_child("caption")?;
    if c.attr("presence").is_some_and(|p| p == "hidden" || p == "invisible") {
        return None;
    }
    let text = c.first_child("value").map(extract_value_text).unwrap_or_default();
    if text.is_empty() {
        return None;
    }
    Some(XfaCaption {
        text,
        placement: c.attr("placement").unwrap_or("left").to_string(),
        reserve: c.attr("reserve").and_then(parse_xfa_length).filter(|&v| v > 0.0),
        font: parse_font(c),
        para: parse_para(c),
    })
}

fn parse_field(node: &XmlNode) -> XfaField {
    let mut ui = XfaUiKind::TextEdit;
    let mut multiline = false;
    let mut password = false;
    let mut ui_border = XfaBorder::default();

    if let Some(ui_node) = node.first_child("ui") {
        for ch in ui_node.child_elements() {
            match ch.local_name.as_str() {
                "textEdit" => {
                    ui = XfaUiKind::TextEdit;
                    multiline = ch.attr("multiLine") == Some("1");
                    ui_border = parse_border(ch);
                }
                "passwordEdit" => {
                    ui = XfaUiKind::TextEdit;
                    password = true;
                    ui_border = parse_border(ch);
                }
                "numericEdit" => {
                    ui = XfaUiKind::NumericEdit;
                    ui_border = parse_border(ch);
                }
                "dateTimeEdit" => {
                    ui = XfaUiKind::DateTimeEdit;
                    ui_border = parse_border(ch);
                }
                "choiceList" => {
                    let open = ch.attr("open").unwrap_or("userControl").to_string();
                    let multi_select = open == "multiSelect";
                    ui = XfaUiKind::ChoiceList { multi_select, open };
                    ui_border = parse_border(ch);
                }
                "checkButton" => {
                    let round = ch.attr("shape") == Some("round");
                    ui = XfaUiKind::CheckButton { round };
                    ui_border = parse_border(ch);
                }
                "button" => {
                    ui = XfaUiKind::Button;
                    ui_border = parse_border(ch);
                }
                "signature" => {
                    ui = XfaUiKind::Signature;
                    ui_border = parse_border(ch);
                }
                "imageEdit" => {
                    ui = XfaUiKind::ImageEdit;
                    ui_border = parse_border(ch);
                }
                _ => {}
            }
        }
    }

    let mut border = parse_border(node);
    if border.stroke_argb.is_none() && border.fill_argb.is_none() {
        border = ui_border;
    }

    let mut items_display = Vec::new();
    let mut items_save = Vec::new();
    for it in node.child_elements().filter(|c| c.local_name == "items") {
        let vals: Vec<String> = it.child_elements().map(|c| c.text_content()).collect();
        if it.attr("save") == Some("1") {
            items_save = vals;
        } else if items_display.is_empty() {
            items_display = vals;
        } else if items_save.is_empty() {
            items_save = vals;
        }
    }
    if items_save.is_empty() {
        items_save = items_display.clone();
    } else if items_display.is_empty() {
        items_display = items_save.clone();
    }

    let value = node.first_child("value").map(extract_value_text).unwrap_or_default();
    let max_chars = node
        .first_child("value")
        .and_then(|v| v.first_child("text"))
        .and_then(|t| t.attr("maxChars"))
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(0);
    let calculate = node
        .first_child("calculate")
        .and_then(|c| c.first_child("script"))
        .map(|s| s.text_content().trim().to_string())
        .filter(|s| !s.is_empty());
    let read_only = node
        .attr("access")
        .is_some_and(|a| matches!(a, "readOnly" | "protected" | "nonInteractive"));
    let hidden = node.attr("presence").is_some_and(|p| p == "hidden" || p == "invisible");

    XfaField {
        name: node.attr("name").unwrap_or("").to_string(),
        x: node.attr("x").and_then(parse_xfa_length).unwrap_or(0.0),
        y: node.attr("y").and_then(parse_xfa_length).unwrap_or(0.0),
        w: node.attr("w").and_then(parse_xfa_length),
        h: node.attr("h").and_then(parse_xfa_length),
        margin: parse_margin(node),
        border,
        font: parse_font(node),
        para: parse_para(node),
        ui,
        caption: parse_caption(node),
        value,
        items_display,
        items_save,
        bind: parse_bind(node),
        occur: parse_occur(node),
        calculate,
        read_only,
        multiline,
        max_chars,
        password,
        hidden,
        data_path: String::new(),
    }
}

