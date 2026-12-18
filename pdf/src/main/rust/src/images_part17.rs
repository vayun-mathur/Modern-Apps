/// The document's default optional-content configuration (`/OCProperties /D`,
/// §8.11.4.3) resolved into set membership, `/Usage` state, and `/OCMD` `/VE`
/// visibility expressions. Included from `images.rs`.
pub(crate) struct OcConfig {
    on: std::collections::HashSet<ObjectId>,
    off: std::collections::HashSet<ObjectId>,
    usage_view_off: std::collections::HashSet<ObjectId>,
    usage_print_off: std::collections::HashSet<ObjectId>,
    known_ocgs: std::collections::HashSet<ObjectId>,
    /// `/BaseState`, defaulting to ON (§8.11.4.3). Only `/BaseState /OFF` sets
    /// this false (`/ON` and `/Unchanged` both leave groups visible by default).
    base_on: bool,
    for_print: bool,
}

impl OcConfig {
    pub(crate) fn from_doc(doc: &Document) -> Self {
        Self::from_doc_with_mode(doc, false)
    }

    #[allow(dead_code)]
    pub(crate) fn from_doc_for_print(doc: &Document) -> Self {
        Self::from_doc_with_mode(doc, true)
    }

    fn from_doc_with_mode(doc: &Document, for_print: bool) -> Self {
        let mut cfg = OcConfig {
            on: std::collections::HashSet::new(),
            off: std::collections::HashSet::new(),
            usage_view_off: std::collections::HashSet::new(),
            usage_print_off: std::collections::HashSet::new(),
            known_ocgs: std::collections::HashSet::new(),
            base_on: true,
            for_print,
        };
        let Ok(catalog) = doc.catalog() else {
            return cfg;
        };
        let Some(Object::Dictionary(oc_props)) =
            catalog.get(b"OCProperties").ok().and_then(|o| deref(doc, o))
        else {
            return cfg;
        };
        let mut record_usage = |ocg_id: ObjectId| {
            if !cfg.known_ocgs.insert(ocg_id) {
                return;
            }
            if let Ok(Object::Dictionary(d)) = doc.get_object(ocg_id) {
                let (view_off, print_off) = Self::ocg_usage_states(doc, d);
                if view_off {
                    cfg.usage_view_off.insert(ocg_id);
                }
                if print_off {
                    cfg.usage_print_off.insert(ocg_id);
                }
            }
        };
        if let Some(ocgs) = oc_props
            .get(b"OCGs")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_array().ok())
        {
            for obj in ocgs {
                if let Ok(id) = obj.as_reference() {
                    record_usage(id);
                }
            }
        }
        let Some(d_dict) = oc_props
            .get(b"D")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
        else {
            return cfg;
        };
        // §8.11.4.3 & pdf.js optional_content_config.js:130: only /BaseState /OFF
        // turns groups off by default; /ON, /Unchanged, or absent leave them ON.
        cfg.base_on = !matches!(
            d_dict
                .get(b"BaseState")
                .ok()
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_name().ok()),
            Some(b"OFF")
        );
        let mut collect = |key: &[u8], out: &mut std::collections::HashSet<ObjectId>| {
            if let Some(list) = d_dict
                .get(key)
                .ok()
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_array().ok())
            {
                for obj in list {
                    if let Ok(id) = obj.as_reference() {
                        out.insert(id);
                        record_usage(id);
                    }
                }
            }
        };
        collect(b"ON", &mut cfg.on);
        collect(b"OFF", &mut cfg.off);
        cfg
    }

    /// Read `/Usage /View /ViewState` and `/Usage /Print /PrintState` from an OCG dictionary.
    /// Returns `(view_is_off, print_is_off)`.
    fn ocg_usage_states(doc: &Document, d: &Dictionary) -> (bool, bool) {
        let Some(usage) = d.get(b"Usage").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok()) else {
            return (false, false);
        };
        let view_off = usage
            .get(b"View")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
            .and_then(|v| v.get(b"ViewState").ok())
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_name().ok())
            == Some(b"OFF");
        let print_off = usage
            .get(b"Print")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_dict().ok())
            .and_then(|p| p.get(b"PrintState").ok())
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_name().ok())
            == Some(b"OFF");
        (view_off, print_off)
    }

    /// Whether an OCG is visible. True for an unknown group, so a document that
    /// never declares `/OCProperties` renders in full.
    pub(crate) fn is_ocg_visible(&self, ocg_id: ObjectId) -> bool {
        if self.off.contains(&ocg_id) {
            return false;
        }
        let base_vis = if self.on.contains(&ocg_id) {
            true
        } else {
            self.base_on
        };
        if !base_vis {
            return false;
        }
        if self.for_print {
            !self.usage_print_off.contains(&ocg_id)
        } else {
            !self.usage_view_off.contains(&ocg_id)
        }
    }

    fn is_ocg_visible_in_doc(&self, doc: &Document, ocg_id: ObjectId) -> bool {
        if !self.is_ocg_visible(ocg_id) {
            return false;
        }
        if !self.known_ocgs.contains(&ocg_id) {
            if let Ok(Object::Dictionary(d)) = doc.get_object(ocg_id) {
                let (view_off, print_off) = Self::ocg_usage_states(doc, d);
                if (self.for_print && print_off) || (!self.for_print && view_off) {
                    return false;
                }
            }
        }
        true
    }

    /// Evaluate an OCMD `/VE` visibility expression (`[/And ...]`, `[/Or ...]`, `[/Not ...]`)
    /// up to nesting depth 10 per ISO 32000-1 §8.11.2.2 and pdf.js `evaluator_utils.js:19-59`.
    fn eval_ve(&self, doc: &Document, arr: &[Object], depth: usize) -> Option<bool> {
        const MAX_VE_DEPTH: usize = 10;
        if depth >= MAX_VE_DEPTH || arr.len() < 2 {
            return None;
        }
        let op = deref(doc, &arr[0]).and_then(|o| o.as_name().ok())?;
        let eval_operand = |raw: &Object| -> Option<bool> {
            if let Some(Object::Array(sub)) = deref(doc, raw) {
                self.eval_ve(doc, sub, depth + 1)
            } else if let Object::Reference(id) = raw {
                Some(self.is_ocg_visible_in_doc(doc, *id))
            } else {
                None
            }
        };
        match op {
            b"Not" => {
                let v = eval_operand(&arr[1])?;
                Some(!v)
            }
            b"And" => {
                let mut acc = true;
                let mut any = false;
                for raw in &arr[1..] {
                    if let Some(v) = eval_operand(raw) {
                        any = true;
                        acc &= v;
                    }
                }
                if any { Some(acc) } else { Some(true) }
            }
            b"Or" => {
                let mut acc = false;
                let mut any = false;
                for raw in &arr[1..] {
                    if let Some(v) = eval_operand(raw) {
                        any = true;
                        acc |= v;
                    }
                }
                if any { Some(acc) } else { Some(false) }
            }
            _ => None,
        }
    }

    /// Evaluate an OCMD `/VE` or `/OCGs` + `/P` visibility policy. Returns true if HIDDEN.
    fn ocmd_hidden(&self, doc: &Document, d: &Dictionary) -> bool {
        if let Some(Object::Array(ve)) = d.get(b"VE").ok().and_then(|o| deref(doc, o)) {
            if let Some(visible) = self.eval_ve(doc, ve, 0) {
                return !visible;
            }
        }
        let mut ids: Vec<ObjectId> = Vec::new();
        match d.get(b"OCGs").ok() {
            Some(Object::Reference(id)) => {
                if let Ok(Object::Array(a)) = doc.get_object(*id) {
                    for o in a {
                        if let Ok(gid) = o.as_reference() {
                            ids.push(gid);
                        }
                    }
                } else {
                    ids.push(*id);
                }
            }
            Some(Object::Array(a)) => {
                for o in a {
                    if let Ok(gid) = o.as_reference() {
                        ids.push(gid);
                    }
                }
            }
            _ => {}
        }
        if ids.is_empty() {
            return false;
        }
        let vis: Vec<bool> = ids.iter().map(|id| self.is_ocg_visible_in_doc(doc, *id)).collect();
        let policy = d
            .get(b"P")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(|o| o.as_name().ok());
        let visible = match policy {
            Some(b"AllOn") => vis.iter().all(|v| *v),
            Some(b"AnyOff") => vis.iter().any(|v| !*v),
            Some(b"AllOff") => vis.iter().all(|v| !*v),
            _ => vis.iter().any(|v| *v),
        };
        !visible
    }

    /// Decide whether marked content / an XObject tagged with `/OC` should be HIDDEN.
    pub(crate) fn object_hidden(&self, doc: &Document, obj: &Object) -> bool {
        match obj {
            Object::Reference(id) => {
                if let Ok(Object::Dictionary(d)) = doc.get_object(*id) {
                    if d.get(b"Type").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_name().ok())
                        == Some(b"OCMD")
                    {
                        return self.ocmd_hidden(doc, d);
                    }
                }
                !self.is_ocg_visible_in_doc(doc, *id)
            }
            Object::Dictionary(d)
                if d.get(b"Type").ok().and_then(|o| deref(doc, o)).and_then(|o| o.as_name().ok())
                    == Some(b"OCMD") =>
            {
                self.ocmd_hidden(doc, d)
            }
            Object::Dictionary(d) => {
                let (view_off, print_off) = Self::ocg_usage_states(doc, d);
                (self.for_print && print_off) || (!self.for_print && view_off)
            }
            _ => false,
        }
    }
}
