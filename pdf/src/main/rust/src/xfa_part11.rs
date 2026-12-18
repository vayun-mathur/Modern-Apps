// XFA flow layout (`position`, `tb`, `lr-tb`, `rl-tb`, `table`, `row`) and pipeline entry.

impl XfaLayoutEngine {
    #[allow(clippy::too_many_arguments)]
    fn layout_subform_flow(
        &mut self,
        sf: &XfaSubform,
        box_x: f32,
        inset_left: f32,
        avail_w: f32,
        table_cols: Option<&[f32]>,
        allow_page_break: bool,
        depth: usize,
    ) -> f32 {
        if sf.hidden || depth >= MAX_XFA_XML_DEPTH {
            return 0.0;
        }
        let w = sf.w.unwrap_or(avail_w).max(0.0);
        let inner_w = (w - sf.margin.left - sf.margin.right).max(16.0);
        let cols_slice = if !sf.column_widths.is_empty() {
            Some(sf.column_widths.as_slice())
        } else {
            table_cols
        };
        let origin_x = box_x + inset_left;
        let start_page = self.cur_page;
        let start_y = self.cursor_y;

        match sf.layout {
            XfaLayout::Position => {
                let (_, measured_h) = self.measure_node(
                    &XfaNode::Subform(sf.clone()),
                    avail_w,
                    cols_slice,
                    depth,
                );
                if allow_page_break {
                    self.ensure_vertical_space(measured_h);
                }
                let base_y = self.cursor_y;
                self.emit_border_box(box_x, base_y, w, measured_h, &sf.border);
                let inner_y = base_y + sf.margin.top;
                for ch in &sf.children {
                    let cx = origin_x + node_x(ch);
                    let cy = inner_y + node_y(ch);
                    self.place_node_at(ch, cx, cy, inner_w, cols_slice, false, depth + 1);
                }
                self.cursor_y = base_y + measured_h;
                self.ca_has_items = true;
                measured_h
            }
            XfaLayout::Tb | XfaLayout::Table => {
                let mut total_h = sf.margin.top;
                self.cursor_y += sf.margin.top;
                for ch in &sf.children {
                    if let XfaNode::Subform(sub) = ch {
                        if matches!(sub.layout, XfaLayout::Tb | XfaLayout::Table | XfaLayout::LrTb | XfaLayout::RlTb)
                            && allow_page_break
                            && sub.h.is_none()
                        {
                            let h = self.layout_subform_flow(
                                sub,
                                origin_x,
                                sub.margin.left,
                                inner_w,
                                cols_slice,
                                true,
                                depth + 1,
                            );
                            total_h += h;
                            continue;
                        }
                    }
                    let (_, ch_h) = self.measure_node(ch, inner_w, cols_slice, depth + 1);
                    if allow_page_break {
                        self.ensure_vertical_space(ch_h);
                    }
                    let ca = self.current_ca();
                    let row_x = if self.cur_page != start_page { ca.x + sf.margin.left } else { origin_x };
                    let y = self.cursor_y;
                    self.place_node_at(ch, row_x, y, inner_w, cols_slice, false, depth + 1);
                    self.cursor_y += ch_h;
                    self.ca_has_items = true;
                    total_h += ch_h;
                }
                self.cursor_y += sf.margin.bottom;
                total_h += sf.margin.bottom;
                if self.cur_page == start_page {
                    self.emit_border_box(box_x, start_y, w, total_h, &sf.border);
                }
                total_h
            }
            XfaLayout::Row | XfaLayout::RlRow => {
                let col_ws = resolve_row_column_widths(cols_slice, sf.children.len(), inner_w);
                let mut row_h = 0.0f32;
                for (i, ch) in sf.children.iter().enumerate() {
                    let cw = col_ws.get(i).copied().unwrap_or(inner_w);
                    let (_, ch_h) = self.measure_node(ch, cw, None, depth + 1);
                    row_h = row_h.max(ch_h);
                }
                let full_h = sf.h.unwrap_or(row_h + sf.margin.top + sf.margin.bottom);
                if allow_page_break {
                    self.ensure_vertical_space(full_h);
                }
                let base_y = self.cursor_y;
                self.emit_border_box(box_x, base_y, w, full_h, &sf.border);
                let mut cx = if sf.layout == XfaLayout::RlRow { origin_x + inner_w } else { origin_x };
                for (i, ch) in sf.children.iter().enumerate() {
                    let cw = col_ws.get(i).copied().unwrap_or(inner_w);
                    if sf.layout == XfaLayout::RlRow {
                        cx -= cw;
                    }
                    self.place_node_at_sized(ch, cx, base_y + sf.margin.top, cw, Some(row_h), depth + 1);
                    if sf.layout != XfaLayout::RlRow {
                        cx += cw;
                    }
                }
                self.cursor_y = base_y + full_h;
                self.ca_has_items = true;
                full_h
            }
            XfaLayout::LrTb | XfaLayout::RlTb => {
                let rtl = sf.layout == XfaLayout::RlTb;
                let mut line_x = 0.0f32;
                let mut line_h = 0.0f32;
                let mut total_h = sf.margin.top;
                self.cursor_y += sf.margin.top;
                for ch in &sf.children {
                    let (cw, ch_h) = self.measure_node(ch, inner_w, cols_slice, depth + 1);
                    if line_x > 0.0 && line_x + cw > inner_w + 0.5 {
                        self.cursor_y += line_h;
                        total_h += line_h;
                        line_x = 0.0;
                        line_h = 0.0;
                    }
                    if line_x == 0.0 && allow_page_break {
                        self.ensure_vertical_space(ch_h);
                    }
                    let ca = self.current_ca();
                    let base_x = if self.cur_page != start_page { ca.x + sf.margin.left } else { origin_x };
                    let draw_x = if rtl { base_x + inner_w - line_x - cw } else { base_x + line_x };
                    self.place_node_at(ch, draw_x, self.cursor_y, cw, cols_slice, false, depth + 1);
                    line_x += cw;
                    line_h = line_h.max(ch_h);
                    self.ca_has_items = true;
                }
                self.cursor_y += line_h + sf.margin.bottom;
                total_h += line_h + sf.margin.bottom;
                if self.cur_page == start_page {
                    self.emit_border_box(box_x, start_y, w, total_h, &sf.border);
                }
                total_h
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn place_node_at(
        &mut self,
        node: &XfaNode,
        x: f32,
        y: f32,
        avail_w: f32,
        table_cols: Option<&[f32]>,
        allow_page_break: bool,
        depth: usize,
    ) {
        if depth >= MAX_XFA_XML_DEPTH {
            return;
        }
        match node {
            XfaNode::Draw(d) => {
                if !d.hidden {
                    let (w, h) = self.measure_node(node, avail_w, None, depth);
                    self.render_draw(d, x, y, w, h);
                }
            }
            XfaNode::Field(f) => {
                if !f.hidden {
                    let (w, h) = self.measure_node(node, avail_w, None, depth);
                    self.render_field(f, x, y, w, h, false);
                }
            }
            XfaNode::ExclGroup(eg) => {
                if !eg.hidden {
                    let (w, h) = self.measure_node(node, avail_w, None, depth);
                    self.render_excl_group(eg, x, y, w, h);
                }
            }
            XfaNode::Subform(sf) => {
                let saved_y = self.cursor_y;
                self.cursor_y = y;
                self.layout_subform_flow(
                    sf,
                    x,
                    sf.margin.left,
                    avail_w,
                    table_cols,
                    allow_page_break,
                    depth,
                );
                if !allow_page_break {
                    self.cursor_y = saved_y;
                }
            }
        }
    }

    fn place_node_at_sized(
        &mut self,
        node: &XfaNode,
        x: f32,
        y: f32,
        cell_w: f32,
        cell_h: Option<f32>,
        depth: usize,
    ) {
        match node {
            XfaNode::Draw(d) if !d.hidden => {
                let (_, mh) = self.measure_node(node, cell_w, None, depth);
                self.render_draw(d, x, y, cell_w, cell_h.unwrap_or(mh));
            }
            XfaNode::Field(f) if !f.hidden => {
                let (_, mh) = self.measure_node(node, cell_w, None, depth);
                self.render_field(f, x, y, cell_w, cell_h.unwrap_or(mh), false);
            }
            XfaNode::ExclGroup(eg) if !eg.hidden => {
                let (_, mh) = self.measure_node(node, cell_w, None, depth);
                self.render_excl_group(eg, x, y, cell_w, cell_h.unwrap_or(mh));
            }
            other => self.place_node_at(other, x, y, cell_w, None, false, depth),
        }
    }
}

fn node_x(n: &XfaNode) -> f32 {
    match n {
        XfaNode::Subform(s) => s.x,
        XfaNode::Field(f) => f.x,
        XfaNode::Draw(d) => d.x,
        XfaNode::ExclGroup(e) => e.x,
    }
}

fn node_y(n: &XfaNode) -> f32 {
    match n {
        XfaNode::Subform(s) => s.y,
        XfaNode::Field(f) => f.y,
        XfaNode::Draw(d) => d.y,
        XfaNode::ExclGroup(e) => e.y,
    }
}

/// Resolve table `columnWidths` for a row with `num_cols` cells inside `avail_w`.
fn resolve_row_column_widths(spec: Option<&[f32]>, num_cols: usize, avail_w: f32) -> Vec<f32> {
    if num_cols == 0 {
        return Vec::new();
    }
    let Some(cols) = spec.filter(|c| !c.is_empty()) else {
        return vec![avail_w / num_cols as f32; num_cols];
    };
    let mut out = Vec::with_capacity(num_cols);
    let mut fixed = 0.0f32;
    let mut auto_count = 0usize;
    for i in 0..num_cols {
        let w = cols.get(i).copied().unwrap_or(-1.0);
        if w > 0.0 {
            out.push(w);
            fixed += w;
        } else {
            out.push(-1.0);
            auto_count += 1;
        }
    }
    if auto_count > 0 {
        let rem = (avail_w - fixed).max(16.0 * auto_count as f32);
        let each = rem / auto_count as f32;
        for v in &mut out {
            if *v <= 0.0 {
                *v = each;
            }
        }
    }
    out
}

/// Full XFA pipeline: extract -> parse template & datasets -> bind -> FormCalc -> layout.
fn build_xfa_pages(doc: &Document) -> Option<Vec<LaidOutXfaPage>> {
    let packets = extract_xfa_packets(doc)?;
    let tpl_xml = packets.template_xml()?;
    let tpl = parse_template_xml(&tpl_xml)?;
    let ds_node = packets.datasets_xml().and_then(|xml| parse_xml_node(&xml));
    let mut binder = XfaBinder::new(ds_node.as_ref());
    let mut bound_roots = binder.bind_template(&tpl);
    evaluate_formcalc_fields(&mut bound_roots);

    let page_set = bound_roots.iter().find_map(|sf| sf.page_set.clone());
    let mut engine = XfaLayoutEngine::new(page_set);
    for (idx, sf) in bound_roots.iter().enumerate() {
        if idx > 0 {
            engine.advance_content_area();
        }
        engine.layout_root_subform(sf);
    }
    Some(engine.pages)
}
