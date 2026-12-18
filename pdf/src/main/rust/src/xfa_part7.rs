// XFA Template-to-Datasets binder (`XfaBinder`).

struct XfaBinder<'a> {
    data_root: Option<&'a XmlNode>,
    consumed: HashSet<Vec<usize>>,
    has_data: bool,
}

impl<'a> XfaBinder<'a> {
    fn new(datasets_root: Option<&'a XmlNode>) -> Self {
        let data_root = datasets_root.and_then(find_datasets_data_root);
        let has_data = data_root.is_some_and(|r| r.child_elements().next().is_some());
        Self { data_root, consumed: HashSet::new(), has_data }
    }

    fn bind_template(&mut self, tpl: &XfaTemplate) -> Vec<XfaSubform> {
        let mut out = Vec::new();
        for sf in &tpl.root_subforms {
            let mut bound = sf.clone();
            // XFA 3.3 p. 182: root subform binds to the first child of `<xfa:data>` regardless of name.
            let (root_idx, root_som) = if let Some(dr) = self.data_root {
                if let Some((ci, el)) = dr.children.iter().enumerate().find_map(|(i, c)| {
                    if let XmlChild::Element(e) = c { Some((i, e)) } else { None }
                }) {
                    self.consumed.insert(vec![ci]);
                    (vec![ci], vec![(el.local_name.clone(), 0)])
                } else {
                    let root_name = if sf.name.is_empty() { "form1" } else { &sf.name };
                    (Vec::new(), vec![(root_name.to_string(), 0)])
                }
            } else {
                let root_name = if sf.name.is_empty() { "form1" } else { &sf.name };
                (Vec::new(), vec![(root_name.to_string(), 0)])
            };
            bound.data_path = format_data_path(&root_som);
            self.bind_subform_children(&mut bound, &root_idx, &root_som, 0);
            out.push(bound);
        }
        out
    }

    fn find_matches(
        &mut self,
        name: &str,
        bind: &XfaBind,
        occur: XfaOccur,
        cur_idx: &[usize],
        cur_som: &[(String, usize)],
    ) -> Vec<DataMatch> {
        let Some(dr) = self.data_root else {
            return Vec::new();
        };
        let max_n = occur.max.unwrap_or(MAX_XFA_OCCUR).min(MAX_XFA_OCCUR);
        if max_n == 0 {
            return Vec::new();
        }
        match &bind.kind {
            XfaBindMatch::None => Vec::new(),
            XfaBindMatch::DataRef(expr) => {
                if expr.is_empty() {
                    return Vec::new();
                }
                let mut hits = resolve_som_in_data(dr, cur_idx, cur_som, expr);
                hits.retain(|(ip, _)| !self.consumed.contains(ip));
                hits.truncate(max_n);
                for (ip, _) in &hits {
                    self.consumed.insert(ip.clone());
                }
                hits
            }
            XfaBindMatch::Global => {
                if name.is_empty() {
                    return Vec::new();
                }
                // Check current scope first, then anywhere in `<xfa:data>` (global does not consume).
                if let Some(cur) = resolve_node_by_idx_path(dr, cur_idx) {
                    if let Some(&(ci, ord)) = matching_children(cur, name).first() {
                        let mut ip = cur_idx.to_vec();
                        ip.push(ci);
                        let mut sp = cur_som.to_vec();
                        sp.push((name.to_string(), ord));
                        return vec![(ip, sp)];
                    }
                }
                let mut all = Vec::new();
                find_descendants_named(dr, &mut Vec::new(), &mut Vec::new(), name, &mut all, 0);
                all.into_iter().take(1).collect()
            }
            XfaBindMatch::Once => {
                if name.is_empty() {
                    return Vec::new();
                }
                // Search current data node, then parent & grandparent scopes (pdf.js bind.js:121).
                let mut scope_len = cur_idx.len();
                let mut som_len = cur_som.len();
                for _ in 0..3 {
                    let ip_slice = &cur_idx[..scope_len];
                    let sp_slice = &cur_som[..som_len];
                    if let Some(scope_node) = resolve_node_by_idx_path(dr, ip_slice) {
                        let mut hits = Vec::new();
                        for (ci, ord) in matching_children(scope_node, name) {
                            let mut ip = ip_slice.to_vec();
                            ip.push(ci);
                            if self.consumed.contains(&ip) {
                                continue;
                            }
                            let mut sp = sp_slice.to_vec();
                            sp.push((name.to_string(), ord));
                            self.consumed.insert(ip.clone());
                            hits.push((ip, sp));
                            if hits.len() >= max_n {
                                break;
                            }
                        }
                        if !hits.is_empty() {
                            return hits;
                        }
                    }
                    if scope_len == 0 {
                        break;
                    }
                    scope_len -= 1;
                    som_len = som_len.saturating_sub(1);
                }
                Vec::new()
            }
        }
    }

    fn synthesize_path(
        &self,
        name: &str,
        bind: &XfaBind,
        cur_som: &[(String, usize)],
        ordinal: usize,
    ) -> String {
        if let XfaBindMatch::DataRef(expr) = &bind.kind {
            if !expr.is_empty() {
                let segs = parse_som_path(expr);
                let mut out: Vec<(String, usize)> = match segs.first().map(|s| s.name.as_str()) {
                    Some("$data" | "!" | "data" | "xfa" | "$xfa") => Vec::new(),
                    Some("$record") => cur_som.first().cloned().into_iter().collect(),
                    _ => cur_som.to_vec(),
                };
                for seg in segs {
                    if matches!(
                        seg.name.as_str(),
                        "$data" | "$record" | "$" | "!" | "xfa" | "$xfa" | "datasets" | "data"
                    ) || seg.name.starts_with('#')
                    {
                        continue;
                    }
                    out.push((seg.name, seg.index.unwrap_or(ordinal)));
                }
                return format_data_path(&out);
            }
        }
        if name.is_empty() {
            return format_data_path(cur_som);
        }
        let mut sp = cur_som.to_vec();
        sp.push((name.to_string(), ordinal));
        format_data_path(&sp)
    }

    fn bind_subform_children(
        &mut self,
        sf: &mut XfaSubform,
        cur_idx: &[usize],
        cur_som: &[(String, usize)],
        depth: usize,
    ) {
        if depth >= MAX_XFA_XML_DEPTH {
            return;
        }
        let orig_children = std::mem::take(&mut sf.children);
        let mut out_children = Vec::with_capacity(orig_children.len());
        let mut synth_ordinals: HashMap<String, usize> = HashMap::new();

        for child in orig_children {
            match child {
                XfaNode::Draw(d) => out_children.push(XfaNode::Draw(d)),
                XfaNode::Field(f) => {
                    if matches!(f.bind.kind, XfaBindMatch::None) {
                        out_children.push(XfaNode::Field(f));
                        continue;
                    }
                    let hits = self.find_matches(&f.name, &f.bind, f.occur, cur_idx, cur_som);
                    if !hits.is_empty() {
                        for (ip, sp) in hits {
                            let mut inst = f.clone();
                            inst.data_path = format_data_path(&sp);
                            if let Some(dr) = self.data_root {
                                if let Some(dn) = resolve_node_by_idx_path(dr, &ip) {
                                    inst.value = data_node_value(dn);
                                }
                            }
                            out_children.push(XfaNode::Field(inst));
                        }
                    } else if f.occur.min > 0 || !self.has_data {
                        let count = f.occur.initial.max(f.occur.min).clamp(1, MAX_XFA_OCCUR);
                        for _ in 0..count {
                            let ord = *synth_ordinals.entry(f.name.clone()).or_insert(0);
                            *synth_ordinals.get_mut(&f.name).unwrap() += 1;
                            let mut inst = f.clone();
                            inst.data_path = self.synthesize_path(&f.name, &f.bind, cur_som, ord);
                            out_children.push(XfaNode::Field(inst));
                        }
                    }
                }
                XfaNode::ExclGroup(mut eg) => {
                    if !matches!(eg.bind.kind, XfaBindMatch::None) {
                        let hits = self.find_matches(
                            &eg.name,
                            &eg.bind,
                            XfaOccur::default(),
                            cur_idx,
                            cur_som,
                        );
                        if let Some((ip, sp)) = hits.into_iter().next() {
                            eg.data_path = format_data_path(&sp);
                            if let Some(dr) = self.data_root {
                                if let Some(dn) = resolve_node_by_idx_path(dr, &ip) {
                                    eg.value = data_node_value(dn);
                                }
                            }
                        } else {
                            let ord = *synth_ordinals.entry(eg.name.clone()).or_insert(0);
                            *synth_ordinals.get_mut(&eg.name).unwrap() += 1;
                            eg.data_path = self.synthesize_path(&eg.name, &eg.bind, cur_som, ord);
                        }
                    }
                    // Propagate group path & active value onto radio buttons.
                    for rf in &mut eg.fields {
                        rf.data_path = eg.data_path.clone();
                        rf.value = eg.value.clone();
                    }
                    out_children.push(XfaNode::ExclGroup(eg));
                }
                XfaNode::Subform(mut sub) => {
                    if matches!(sub.bind.kind, XfaBindMatch::None) || sub.name.is_empty() {
                        sub.data_path = format_data_path(cur_som);
                        self.bind_subform_children(&mut sub, cur_idx, cur_som, depth + 1);
                        out_children.push(XfaNode::Subform(sub));
                        continue;
                    }
                    let hits = self.find_matches(&sub.name, &sub.bind, sub.occur, cur_idx, cur_som);
                    if !hits.is_empty() {
                        for (ip, sp) in hits {
                            let mut inst = sub.clone();
                            inst.data_path = format_data_path(&sp);
                            self.bind_subform_children(&mut inst, &ip, &sp, depth + 1);
                            out_children.push(XfaNode::Subform(inst));
                        }
                    } else if sub.occur.min > 0 || !self.has_data {
                        let count = sub.occur.initial.max(sub.occur.min).clamp(1, MAX_XFA_OCCUR);
                        for _ in 0..count {
                            let ord = *synth_ordinals.entry(sub.name.clone()).or_insert(0);
                            *synth_ordinals.get_mut(&sub.name).unwrap() += 1;
                            let mut sp = cur_som.to_vec();
                            sp.push((sub.name.clone(), ord));
                            let mut inst = sub.clone();
                            inst.data_path = format_data_path(&sp);
                            self.bind_subform_children(&mut inst, cur_idx, &sp, depth + 1);
                            out_children.push(XfaNode::Subform(inst));
                        }
                    }
                }
            }
        }
        sf.children = out_children;
    }
}
