// XFA `<template>` draw, exclGroup, pageSet & subform parser.

fn parse_draw(node: &XmlNode) -> XfaDraw {
    let hidden = node.attr("presence").is_some_and(|p| p == "hidden" || p == "invisible");
    let content = if let Some(val) = node.first_child("value") {
        if let Some(line) = val.first_child("line") {
            let slope_down = line.attr("slope").unwrap_or("\\") != "/";
            let edge = line.first_child("edge");
            let stroke_argb = edge
                .and_then(|e| e.first_child("color"))
                .and_then(|c| c.attr("value"))
                .and_then(parse_xfa_color)
                .unwrap_or(0xFF00_0000);
            let thickness = edge
                .and_then(|e| e.attr("thickness"))
                .and_then(parse_xfa_length)
                .unwrap_or(0.5);
            XfaDrawContent::Line { slope_down, stroke_argb, thickness }
        } else if let Some(rect) = val.first_child("rectangle") {
            let edge = rect.first_child("edge");
            let hidden_e = edge.and_then(|e| e.attr("presence")).is_some_and(|p| p == "hidden");
            let stroke_argb = if hidden_e {
                None
            } else {
                edge.and_then(|e| e.first_child("color"))
                    .and_then(|c| c.attr("value"))
                    .and_then(parse_xfa_color)
                    .or(Some(0xFF00_0000))
            };
            let thickness = edge
                .and_then(|e| e.attr("thickness"))
                .and_then(parse_xfa_length)
                .unwrap_or(0.5);
            let fill_argb = rect
                .first_child("fill")
                .and_then(|f| f.first_child("color"))
                .and_then(|c| c.attr("value"))
                .and_then(parse_xfa_color);
            let radius = rect
                .first_child("corner")
                .and_then(|c| c.attr("radius"))
                .and_then(parse_xfa_length)
                .unwrap_or(0.0);
            XfaDrawContent::Rectangle { stroke_argb, fill_argb, thickness, radius }
        } else if let Some(arc) = val.first_child("arc") {
            let edge = arc.first_child("edge");
            let stroke_argb = edge
                .and_then(|e| e.first_child("color"))
                .and_then(|c| c.attr("value"))
                .and_then(parse_xfa_color)
                .or(Some(0xFF00_0000));
            let thickness = edge
                .and_then(|e| e.attr("thickness"))
                .and_then(parse_xfa_length)
                .unwrap_or(0.5);
            let fill_argb = arc
                .first_child("fill")
                .and_then(|f| f.first_child("color"))
                .and_then(|c| c.attr("value"))
                .and_then(parse_xfa_color);
            let start_deg = arc.attr("startAngle").and_then(|s| s.parse().ok()).unwrap_or(0.0);
            let sweep_deg = arc.attr("sweepAngle").and_then(|s| s.parse().ok()).unwrap_or(360.0);
            XfaDrawContent::Arc { stroke_argb, fill_argb, thickness, start_deg, sweep_deg }
        } else {
            let t = extract_value_text(val);
            if t.is_empty() { XfaDrawContent::Empty } else { XfaDrawContent::Text(t) }
        }
    } else {
        XfaDrawContent::Empty
    };
    XfaDraw {
        name: node.attr("name").unwrap_or("").to_string(),
        x: node.attr("x").and_then(parse_xfa_length).unwrap_or(0.0),
        y: node.attr("y").and_then(parse_xfa_length).unwrap_or(0.0),
        w: node.attr("w").and_then(parse_xfa_length),
        h: node.attr("h").and_then(parse_xfa_length),
        margin: parse_margin(node),
        border: parse_border(node),
        font: parse_font(node),
        para: parse_para(node),
        content,
        hidden,
    }
}

fn parse_excl_group(node: &XmlNode) -> XfaExclGroup {
    let mut fields = Vec::new();
    for ch in node.child_elements() {
        if ch.local_name == "field" {
            let mut f = parse_field(ch);
            if !matches!(f.ui, XfaUiKind::CheckButton { .. }) {
                f.ui = XfaUiKind::CheckButton { round: true };
            }
            fields.push(f);
        }
    }
    XfaExclGroup {
        name: node.attr("name").unwrap_or("").to_string(),
        x: node.attr("x").and_then(parse_xfa_length).unwrap_or(0.0),
        y: node.attr("y").and_then(parse_xfa_length).unwrap_or(0.0),
        w: node.attr("w").and_then(parse_xfa_length),
        h: node.attr("h").and_then(parse_xfa_length),
        layout: XfaLayout::from_attr(node.attr("layout")),
        margin: parse_margin(node),
        border: parse_border(node),
        bind: parse_bind(node),
        value: node.first_child("value").map(extract_value_text).unwrap_or_default(),
        caption: parse_caption(node),
        fields,
        hidden: node.attr("presence").is_some_and(|p| p == "hidden" || p == "invisible"),
        data_path: String::new(),
    }
}

fn parse_page_area(node: &XmlNode) -> XfaPageArea {
    let (mut width, mut height) = (612.0f32, 792.0f32);
    if let Some(m) = node.first_child("medium") {
        let (stock_short, stock_long) = match m.attr("stock").unwrap_or("") {
            "a4" => (595.28, 841.89),
            "legal" => (612.0, 1008.0),
            "a3" => (841.89, 1190.55),
            _ => (612.0, 792.0),
        };
        let short = m.attr("short").and_then(parse_xfa_length).unwrap_or(stock_short);
        let long = m.attr("long").and_then(parse_xfa_length).unwrap_or(stock_long);
        if m.attr("orientation") == Some("landscape") {
            width = long;
            height = short;
        } else {
            width = short;
            height = long;
        }
    }
    let mut content_areas = Vec::new();
    let mut static_nodes = Vec::new();
    for ch in node.child_elements() {
        match ch.local_name.as_str() {
            "contentArea" => {
                let x = ch.attr("x").and_then(parse_xfa_length).unwrap_or(36.0);
                let y = ch.attr("y").and_then(parse_xfa_length).unwrap_or(36.0);
                let w = ch.attr("w").and_then(parse_xfa_length).unwrap_or((width - 2.0 * x).max(72.0));
                let h = ch.attr("h").and_then(parse_xfa_length).unwrap_or((height - 2.0 * y).max(72.0));
                content_areas.push(XfaContentArea {
                    name: ch.attr("name").unwrap_or("").to_string(),
                    x,
                    y,
                    w,
                    h,
                });
            }
            "draw" => static_nodes.push(XfaNode::Draw(parse_draw(ch))),
            "field" => static_nodes.push(XfaNode::Field(parse_field(ch))),
            "subform" => static_nodes.push(XfaNode::Subform(parse_subform(ch, 0))),
            _ => {}
        }
    }
    if content_areas.is_empty() {
        content_areas.push(XfaContentArea {
            name: String::new(),
            x: 36.0,
            y: 36.0,
            w: (width - 72.0).max(72.0),
            h: (height - 72.0).max(72.0),
        });
    }
    XfaPageArea {
        name: node.attr("name").unwrap_or("").to_string(),
        width: width.clamp(72.0, 20_000.0),
        height: height.clamp(72.0, 20_000.0),
        content_areas,
        static_nodes,
    }
}

fn parse_page_set(node: &XmlNode) -> XfaPageSet {
    let mut areas = Vec::new();
    for ch in node.child_elements() {
        match ch.local_name.as_str() {
            "pageArea" => areas.push(parse_page_area(ch)),
            "pageSet" => areas.extend(parse_page_set(ch).areas),
            _ => {}
        }
    }
    XfaPageSet { areas }
}

fn parse_subform(node: &XmlNode, depth: usize) -> XfaSubform {
    let mut page_set = None;
    let mut children = Vec::new();
    if depth < MAX_XFA_XML_DEPTH {
        for ch in node.child_elements() {
            match ch.local_name.as_str() {
                "pageSet" => page_set = Some(parse_page_set(ch)),
                "subform" | "subformSet" => {
                    children.push(XfaNode::Subform(parse_subform(ch, depth + 1)));
                }
                "area" => {
                    let mut sf = parse_subform(ch, depth + 1);
                    sf.bind = XfaBind { kind: XfaBindMatch::None };
                    children.push(XfaNode::Subform(sf));
                }
                "field" => children.push(XfaNode::Field(parse_field(ch))),
                "draw" => children.push(XfaNode::Draw(parse_draw(ch))),
                "exclGroup" => children.push(XfaNode::ExclGroup(parse_excl_group(ch))),
                _ => {}
            }
        }
    }
    XfaSubform {
        name: node.attr("name").unwrap_or("").to_string(),
        layout: XfaLayout::from_attr(node.attr("layout")),
        column_widths: node.attr("columnWidths").map(parse_column_widths).unwrap_or_default(),
        x: node.attr("x").and_then(parse_xfa_length).unwrap_or(0.0),
        y: node.attr("y").and_then(parse_xfa_length).unwrap_or(0.0),
        w: node.attr("w").and_then(parse_xfa_length),
        h: node.attr("h").and_then(parse_xfa_length),
        margin: parse_margin(node),
        border: parse_border(node),
        bind: parse_bind(node),
        occur: parse_occur(node),
        page_set,
        children,
        hidden: node.attr("presence").is_some_and(|p| p == "hidden" || p == "invisible"),
        data_path: String::new(),
    }
}

fn parse_template_xml(xml: &str) -> Option<XfaTemplate> {
    let root = parse_xml_node(xml)?;
    let tpl = if root.local_name == "template" {
        &root
    } else {
        root.first_child("template")?
    };
    let root_subforms: Vec<XfaSubform> = tpl
        .child_elements()
        .filter(|c| c.local_name == "subform")
        .map(|sf| parse_subform(sf, 0))
        .collect();
    if root_subforms.is_empty() {
        return None;
    }
    Some(XfaTemplate { root_subforms })
}
