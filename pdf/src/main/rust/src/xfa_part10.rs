// Multi-page XFA box layout engine (`pageSet`/`pageArea`/`contentArea`, `position`, `tb`,
// `lr-tb`, `rl-tb`, `table`, `row`/`rl-row`). Coordinates during layout are XFA top-left y-down;
// primitive emission in `xfa_part7.rs` converts to PDF display space (bottom-left, y-up).

struct LaidOutXfaPage {
    width: f32,
    height: f32,
    prims: Vec<Prim>,
    fields: Vec<XfaFormFieldRecord>,
    truncated: bool,
}

struct XfaLayoutEngine {
    page_areas: Vec<XfaPageArea>,
    pages: Vec<LaidOutXfaPage>,
    cur_page: usize,
    cur_area_idx: usize,
    cur_ca_idx: usize,
    cursor_y: f32,
    ca_has_items: bool,
    field_seq: usize,
}

impl XfaLayoutEngine {
    fn new(page_set: Option<XfaPageSet>) -> Self {
        let mut areas = page_set.map(|ps| ps.areas).unwrap_or_default();
        if areas.is_empty() {
            areas.push(XfaPageArea {
                name: String::new(),
                width: 612.0,
                height: 792.0,
                content_areas: vec![XfaContentArea {
                    name: String::new(),
                    x: 36.0,
                    y: 36.0,
                    w: 540.0,
                    h: 720.0,
                }],
                static_nodes: Vec::new(),
            });
        }
        let mut engine = Self {
            page_areas: areas,
            pages: Vec::new(),
            cur_page: 0,
            cur_area_idx: 0,
            cur_ca_idx: 0,
            cursor_y: 0.0,
            ca_has_items: false,
            field_seq: 0,
        };
        engine.start_new_page(0);
        engine
    }

    fn current_ca(&self) -> XfaContentArea {
        let pa = &self.page_areas[self.cur_area_idx.min(self.page_areas.len() - 1)];
        pa.content_areas
            .get(self.cur_ca_idx)
            .or_else(|| pa.content_areas.first())
            .cloned()
            .unwrap_or(XfaContentArea {
                name: String::new(),
                x: 36.0,
                y: 36.0,
                w: (pa.width - 72.0).max(72.0),
                h: (pa.height - 72.0).max(72.0),
            })
    }

    fn start_new_page(&mut self, area_idx: usize) {
        if self.pages.len() >= MAX_XFA_PAGES {
            if let Some(last) = self.pages.last_mut() {
                last.truncated = true;
            }
            return;
        }
        let idx = area_idx.min(self.page_areas.len() - 1);
        let pa = self.page_areas[idx].clone();
        self.pages.push(LaidOutXfaPage {
            width: pa.width,
            height: pa.height,
            prims: Vec::new(),
            fields: Vec::new(),
            truncated: false,
        });
        self.cur_page = self.pages.len() - 1;
        self.cur_area_idx = idx;
        self.cur_ca_idx = 0;
        let ca = self.current_ca();
        self.cursor_y = ca.y;
        self.ca_has_items = false;

        // Paint static pageArea header/footer nodes directly in page coordinates.
        for node in &pa.static_nodes {
            self.place_node_at(node, 0.0, 0.0, pa.width, None, false, 0);
        }
    }

    /// Advance to the next `contentArea` in the active `pageArea`, or spawn a new page.
    fn advance_content_area(&mut self) -> bool {
        if self.pages.len() >= MAX_XFA_PAGES {
            if let Some(last) = self.pages.last_mut() {
                last.truncated = true;
            }
            return false;
        }
        let num_cas = self.page_areas[self.cur_area_idx].content_areas.len();
        if self.cur_ca_idx + 1 < num_cas {
            self.cur_ca_idx += 1;
            let ca = self.current_ca();
            self.cursor_y = ca.y;
            self.ca_has_items = false;
            return true;
        }
        let next_area = if self.cur_area_idx + 1 < self.page_areas.len() {
            self.cur_area_idx + 1
        } else {
            self.page_areas.len() - 1
        };
        self.start_new_page(next_area);
        true
    }

    fn ensure_vertical_space(&mut self, needed_h: f32) {
        let ca = self.current_ca();
        if self.ca_has_items && self.cursor_y + needed_h > ca.y + ca.h + 0.5 {
            self.advance_content_area();
        }
    }

    fn layout_root_subform(&mut self, sf: &XfaSubform) {
        if sf.hidden {
            return;
        }
        let ca = self.current_ca();
        self.cursor_y = ca.y + sf.margin.top;
        self.layout_subform_flow(sf, ca.x, sf.margin.left, ca.w, None, true, 0);
    }

    fn measure_node(&self, node: &XfaNode, avail_w: f32, table_cols: Option<&[f32]>, depth: usize) -> (f32, f32) {
        if depth >= MAX_XFA_XML_DEPTH {
            return (0.0, 0.0);
        }
        match node {
            XfaNode::Draw(d) => {
                if d.hidden {
                    return (0.0, 0.0);
                }
                let w = d.w.unwrap_or(avail_w).max(0.0);
                let h = d.h.unwrap_or_else(|| match &d.content {
                    XfaDrawContent::Text(t) => {
                        let inner_w = (w - d.margin.left - d.margin.right).max(16.0);
                        let lines = wrap_xfa_text(t, inner_w, d.font.size);
                        lines.len().max(1) as f32 * (d.font.size * 1.25)
                            + d.margin.top
                            + d.margin.bottom
                    }
                    XfaDrawContent::Line { .. } => 1.0,
                    _ => 18.0,
                });
                (w, h.max(0.0))
            }
            XfaNode::Field(f) => {
                if f.hidden {
                    return (0.0, 0.0);
                }
                let default_w = match f.ui {
                    XfaUiKind::CheckButton { .. } => {
                        let cap_w = f
                            .caption
                            .as_ref()
                            .map(|c| estimate_text_width(&c.text, c.font.size) + 8.0)
                            .unwrap_or(0.0);
                        (14.0 + cap_w).min(avail_w)
                    }
                    _ => avail_w.min(180.0),
                };
                let w = f.w.unwrap_or(default_w).max(0.0);
                let h = f.h.unwrap_or_else(|| {
                    if f.multiline {
                        let lines = wrap_xfa_text(&f.value, (w - 8.0).max(16.0), f.font.size);
                        (lines.len().max(2) as f32 * (f.font.size * 1.25) + 6.0).max(28.0)
                    } else if matches!(f.ui, XfaUiKind::CheckButton { .. }) {
                        (f.font.size * 1.5).max(14.0)
                    } else {
                        (f.font.size * 1.8).max(18.0)
                    }
                });
                (w, h.max(0.0))
            }
            XfaNode::ExclGroup(eg) => {
                if eg.hidden {
                    return (0.0, 0.0);
                }
                if let (Some(w), Some(h)) = (eg.w, eg.h) {
                    return (w, h);
                }
                let w = eg.w.unwrap_or(avail_w);
                let inner_w = (w - eg.margin.left - eg.margin.right).max(16.0);
                let cap_h = eg.caption.as_ref().map(|c| c.font.size * 1.4).unwrap_or(0.0);
                let h = eg.h.unwrap_or_else(|| match eg.layout {
                    XfaLayout::Position => {
                        let mut max_y = cap_h;
                        for f in &eg.fields {
                            let (_, fh) = self.measure_node(&XfaNode::Field(f.clone()), inner_w, None, depth + 1);
                            max_y = max_y.max(f.y + fh);
                        }
                        max_y + eg.margin.top + eg.margin.bottom
                    }
                    XfaLayout::LrTb | XfaLayout::RlTb | XfaLayout::Row | XfaLayout::RlRow => {
                        let mut max_h = 16.0f32;
                        for f in &eg.fields {
                            let (_, fh) = self.measure_node(&XfaNode::Field(f.clone()), inner_w, None, depth + 1);
                            max_h = max_h.max(fh);
                        }
                        cap_h + max_h + eg.margin.top + eg.margin.bottom
                    }
                    _ => {
                        let mut sum = cap_h;
                        for f in &eg.fields {
                            let (_, fh) = self.measure_node(&XfaNode::Field(f.clone()), inner_w, None, depth + 1);
                            sum += fh + 2.0;
                        }
                        sum + eg.margin.top + eg.margin.bottom
                    }
                });
                (w, h.max(0.0))
            }
            XfaNode::Subform(sf) => {
                if sf.hidden {
                    return (0.0, 0.0);
                }
                let w = sf.w.unwrap_or(avail_w).max(0.0);
                if let Some(h) = sf.h {
                    return (w, h.max(0.0));
                }
                let inner_w = (w - sf.margin.left - sf.margin.right).max(16.0);
                let cols_owned;
                let effective_cols = if !sf.column_widths.is_empty() {
                    Some(sf.column_widths.as_slice())
                } else {
                    table_cols
                };
                let h = match sf.layout {
                    XfaLayout::Position => {
                        let mut max_y = 0.0f32;
                        for ch in &sf.children {
                            let cy = node_y(ch);
                            let (_, ch_h) = self.measure_node(ch, inner_w, effective_cols, depth + 1);
                            max_y = max_y.max(cy + ch_h);
                        }
                        max_y
                    }
                    XfaLayout::Row | XfaLayout::RlRow => {
                        cols_owned = resolve_row_column_widths(effective_cols, sf.children.len(), inner_w);
                        let mut max_h = 0.0f32;
                        for (i, ch) in sf.children.iter().enumerate() {
                            let cw = cols_owned.get(i).copied().unwrap_or(inner_w);
                            let (_, ch_h) = self.measure_node(ch, cw, None, depth + 1);
                            max_h = max_h.max(ch_h);
                        }
                        max_h
                    }
                    XfaLayout::LrTb | XfaLayout::RlTb => {
                        let mut lx = 0.0f32;
                        let mut lh = 0.0f32;
                        let mut total_h = 0.0f32;
                        for ch in &sf.children {
                            let (cw, ch_h) = self.measure_node(ch, inner_w, effective_cols, depth + 1);
                            if lx > 0.0 && lx + cw > inner_w + 0.5 {
                                total_h += lh;
                                lx = 0.0;
                                lh = 0.0;
                            }
                            lx += cw;
                            lh = lh.max(ch_h);
                        }
                        total_h + lh
                    }
                    XfaLayout::Tb | XfaLayout::Table => {
                        let mut sum = 0.0f32;
                        for ch in &sf.children {
                            let (_, ch_h) = self.measure_node(ch, inner_w, effective_cols, depth + 1);
                            sum += ch_h;
                        }
                        sum
                    }
                };
                (w, (h + sf.margin.top + sf.margin.bottom).max(0.0))
            }
        }
    }
}
