// XFA SOM path parsing and Template-to-Datasets data binding (once, dataRef, global, none,
// repeating subforms via `<occur max>`, and `exclGroup` radio binding).

use std::collections::HashSet;

#[derive(Clone, Debug)]
struct SomSegment {
    name: String,
    index: Option<usize>, // None = wildcard [*]
    recursive: bool,      // true for `..name`
}

/// Pair of `(child_index_path_from_data_root, canonical_som_segments)`.
type DataMatch = (Vec<usize>, Vec<(String, usize)>);

/// Parse an XFA SOM path or bind `ref` (e.g. `$record.Items.Row[*].Amount`, `form1[0].Name[0]`).
fn parse_som_path(expr: &str) -> Vec<SomSegment> {
    let mut out = Vec::new();
    let s = expr.trim();
    if s.is_empty() {
        return out;
    }
    let bytes = s.as_bytes();
    let n = bytes.len();
    let mut i = 0usize;
    let mut recursive = false;
    while i < n {
        if bytes[i] == b'.' {
            if i + 1 < n && bytes[i + 1] == b'.' {
                recursive = true;
                i += 2;
            } else {
                recursive = false;
                i += 1;
            }
            continue;
        }
        let name_start = i;
        while i < n && bytes[i] != b'.' && bytes[i] != b'[' {
            i += 1;
        }
        let name = s[name_start..i].trim().to_string();
        let mut index = Some(0usize);
        if i < n && bytes[i] == b'[' {
            i += 1;
            let idx_start = i;
            while i < n && bytes[i] != b']' {
                i += 1;
            }
            let idx_str = s[idx_start..i].trim();
            if idx_str == "*" {
                index = None;
            } else if let Ok(v) = idx_str.parse::<usize>() {
                index = Some(v);
            }
            if i < n && bytes[i] == b']' {
                i += 1;
            }
        }
        if !name.is_empty() {
            out.push(SomSegment { name, index, recursive });
            recursive = false;
        }
    }
    out
}

/// Canonical path string from `(element_name, 0-based_sibling_index)` segments.
fn format_data_path(segs: &[(String, usize)]) -> String {
    segs.iter()
        .map(|(name, idx)| format!("{name}[{idx}]"))
        .collect::<Vec<_>>()
        .join(".")
}

/// Locate the `<xfa:data>` (or `<data>`) root node inside a parsed `<xfa:datasets>` tree.
fn find_datasets_data_root(root: &XmlNode) -> Option<&XmlNode> {
    if root.local_name == "data" {
        return Some(root);
    }
    if root.local_name == "datasets" {
        return root.first_child("data").or(Some(root));
    }
    if let Some(ds) = root.first_child("datasets") {
        return ds.first_child("data").or(Some(ds));
    }
    None
}

/// Return a child element of `node` by a path of child-indices into `node.children`.
fn resolve_node_by_idx_path<'a>(root: &'a XmlNode, path: &[usize]) -> Option<&'a XmlNode> {
    let mut cur = root;
    for &idx in path {
        match cur.children.get(idx) {
            Some(XmlChild::Element(ch)) => cur = ch,
            _ => return None,
        }
    }
    Some(cur)
}

/// Extract text value from a data node (supporting `<value>` child lists for multi-select).
fn data_node_value(node: &XmlNode) -> String {
    let value_children: Vec<String> = node
        .child_elements()
        .filter(|c| c.local_name == "value")
        .map(|c| c.text_content())
        .collect();
    if !value_children.is_empty() {
        return value_children.join("\n");
    }
    node.text_content()
}

/// Find matching child element indices under `parent` for a given `local_name`, returning
/// `(child_idx_in_children, same_name_sibling_ordinal)`.
fn matching_children(parent: &XmlNode, local_name: &str) -> Vec<(usize, usize)> {
    let mut out = Vec::new();
    let mut ordinal = 0usize;
    for (ci, child) in parent.children.iter().enumerate() {
        if let XmlChild::Element(el) = child {
            if el.local_name == local_name {
                out.push((ci, ordinal));
                ordinal += 1;
            }
        }
    }
    out
}

/// Recursively search all descendants under `root` for elements named `local_name`.
fn find_descendants_named(
    root: &XmlNode,
    cur_idx: &mut Vec<usize>,
    cur_som: &mut Vec<(String, usize)>,
    local_name: &str,
    out: &mut Vec<DataMatch>,
    depth: usize,
) {
    if depth >= MAX_XFA_XML_DEPTH || out.len() >= MAX_XFA_OCCUR {
        return;
    }
    let mut ordinals: HashMap<&str, usize> = HashMap::new();
    for (ci, child) in root.children.iter().enumerate() {
        if let XmlChild::Element(el) = child {
            let ord = *ordinals.entry(el.local_name.as_str()).or_insert(0);
            *ordinals.get_mut(el.local_name.as_str()).unwrap() += 1;
            cur_idx.push(ci);
            cur_som.push((el.local_name.clone(), ord));
            if el.local_name == local_name {
                out.push((cur_idx.clone(), cur_som.clone()));
            }
            find_descendants_named(el, cur_idx, cur_som, local_name, out, depth + 1);
            cur_som.pop();
            cur_idx.pop();
        }
    }
}

/// Resolve a SOM expression starting from `data_root` and current `(cur_idx, cur_som)` into
/// matching `(idx_path, som_path)` pairs.
fn resolve_som_in_data(
    data_root: &XmlNode,
    cur_idx: &[usize],
    cur_som: &[(String, usize)],
    expr: &str,
) -> Vec<DataMatch> {
    let segs = parse_som_path(expr);
    if segs.is_empty() {
        return Vec::new();
    }
    let mut start = 0usize;
    let mut candidates: Vec<DataMatch> = match segs[0].name.as_str() {
        "$data" | "!" | "data" => {
            start = 1;
            vec![(Vec::new(), Vec::new())]
        }
        "$record" => {
            start = 1;
            // First element child of `<xfa:data>` is the active record.
            if let Some((ci, el)) = data_root.children.iter().enumerate().find_map(|(i, c)| {
                if let XmlChild::Element(e) = c { Some((i, e)) } else { None }
            }) {
                vec![(vec![ci], vec![(el.local_name.clone(), 0)])]
            } else {
                Vec::new()
            }
        }
        "$" => {
            start = 1;
            vec![(cur_idx.to_vec(), cur_som.to_vec())]
        }
        "xfa" | "$xfa" => {
            start = 1;
            while start < segs.len()
                && matches!(segs[start].name.as_str(), "datasets" | "data" | "record")
            {
                start += 1;
            }
            vec![(Vec::new(), Vec::new())]
        }
        _ => vec![(cur_idx.to_vec(), cur_som.to_vec())],
    };

    for seg in &segs[start..] {
        if seg.name.starts_with('#') {
            continue;
        }
        let mut next = Vec::new();
        for (ip, sp) in &candidates {
            let Some(node) = resolve_node_by_idx_path(data_root, ip) else {
                continue;
            };
            if seg.recursive {
                let mut tmp = Vec::new();
                let mut ci = ip.clone();
                let mut cs = sp.clone();
                find_descendants_named(node, &mut ci, &mut cs, &seg.name, &mut tmp, 0);
                match seg.index {
                    None => next.extend(tmp),
                    Some(k) => {
                        if let Some(hit) = tmp.into_iter().nth(k) {
                            next.push(hit);
                        }
                    }
                }
            } else {
                let hits = matching_children(node, &seg.name);
                match seg.index {
                    None => {
                        for (ci, ord) in hits {
                            let mut nip = ip.clone();
                            nip.push(ci);
                            let mut nsp = sp.clone();
                            nsp.push((seg.name.clone(), ord));
                            next.push((nip, nsp));
                        }
                    }
                    Some(k) => {
                        if let Some(&(ci, ord)) = hits.get(k) {
                            let mut nip = ip.clone();
                            nip.push(ci);
                            let mut nsp = sp.clone();
                            nsp.push((seg.name.clone(), ord));
                            next.push((nip, nsp));
                        }
                    }
                }
            }
            if next.len() >= MAX_XFA_OCCUR {
                break;
            }
        }
        candidates = next;
        if candidates.is_empty() {
            break;
        }
    }
    candidates
}

