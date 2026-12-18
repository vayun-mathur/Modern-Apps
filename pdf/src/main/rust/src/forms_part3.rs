/// Maximum outline items collected before stopping (DoS guard; raised from 5000
/// so large reference manuals do not truncate prematurely, Item 16).
const MAX_OUTLINE_ITEMS: usize = 50_000;

/// Resolve an outline item's action dictionary `/A` safely (checking `/S` so
/// `/GoToR` or `/URI` never mis-jump to a local page, Item 16).
fn resolve_outline_action(
    doc: &Document,
    action: &Dictionary,
    page_index: &HashMap<ObjectId, i32>,
    total_pages: i32,
) -> i32 {
    let s = action
        .get(b"S")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok());
    match s {
        Some(b"GoTo") | None => action
            .get(b"D")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .map(|d| resolve_dest(doc, d, page_index))
            .unwrap_or(-1),
        Some(b"Named") => action
            .get(b"N")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(|o| o.as_name().ok())
            .map(|n| resolve_named_action(n, 0, total_pages))
            .unwrap_or(-1),
        // /GoToR, /GoToE, /URI, /Launch, /JavaScript etc. do not jump to a local page.
        Some(_) => -1,
    }
}

/// Walk the outline linked-list/tree collecting `(level, pageIndex, title)`.
pub(crate) fn walk_outline(
    doc: &Document,
    start: Option<ObjectId>,
    level: u16,
    page_index: &HashMap<ObjectId, i32>,
    visited: &mut std::collections::HashSet<ObjectId>,
    out: &mut Vec<(u16, i32, String)>,
) {
    if level > 64 {
        return;
    }
    let total_pages = page_index.len() as i32;
    let mut cur = start;
    while let Some(id) = cur {
        if !visited.insert(id) || out.len() >= MAX_OUTLINE_ITEMS {
            break;
        }
        let dict = match doc.get_dictionary(id) {
            Ok(d) => d,
            Err(_) => break,
        };
        // Item 16: dereference indirect `/Title` strings.
        let title = dict
            .get(b"Title")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(|o| o.as_str().ok())
            .map(decode_pdf_text)
            .unwrap_or_default();
        let page = dict
            .get(b"Dest")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .map(|d| resolve_dest(doc, d, page_index))
            .or_else(|| {
                dict.get(b"A")
                    .ok()
                    .and_then(|o| deref(doc, o))
                    .and_then(|o| o.as_dict().ok())
                    .map(|a| resolve_outline_action(doc, a, page_index, total_pages))
            })
            .or_else(|| {
                // Item 16: Structure Element (/SE) fallback -> /Pg page ref.
                dict.get(b"SE")
                    .ok()
                    .and_then(|o| deref(doc, o))
                    .and_then(|o| o.as_dict().ok())
                    .and_then(|se| se.get(b"Pg").ok())
                    .and_then(|o| o.as_reference().ok())
                    .and_then(|pg| page_index.get(&pg).copied())
            })
            .unwrap_or(-1);
        out.push((level, page, title));

        if let Some(first) = dict.get(b"First").ok().and_then(|o| o.as_reference().ok()) {
            walk_outline(doc, Some(first), level + 1, page_index, visited, out);
        }
        cur = dict.get(b"Next").ok().and_then(|o| o.as_reference().ok());
    }
}

/// Serialized document outline: u32 count, then per entry
/// `u16 level, i32 pageIndex, u16 titleLen, [utf8]`.
pub(crate) fn list_outline(handle: i64) -> Option<Vec<u8>> {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    // Item 16: accept both indirect AND inline `/Catalog /Outlines` dictionaries.
    let outlines_dict = doc
        .catalog()
        .ok()
        .and_then(|c| c.get(b"Outlines").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_dict().ok())?;
    let pages = doc.get_pages();
    let mut page_index = HashMap::new();
    for (i, (_, id)) in pages.iter().enumerate() {
        page_index.insert(*id, i as i32);
    }
    let first = outlines_dict.get(b"First").ok().and_then(|o| o.as_reference().ok());
    let mut items = Vec::new();
    let mut visited = std::collections::HashSet::new();
    walk_outline(doc, first, 0, &page_index, &mut visited, &mut items);

    let mut buf = Vec::new();
    buf.extend_from_slice(&(items.len() as u32).to_le_bytes());
    for (level, page, title) in items {
        buf.extend_from_slice(&level.to_le_bytes());
        buf.extend_from_slice(&page.to_le_bytes());
        let b = title.as_bytes();
        let len = b.len().min(u16::MAX as usize);
        buf.extend_from_slice(&(len as u16).to_le_bytes());
        buf.extend_from_slice(&b[..len]);
    }
    Some(buf)
}

// ---------------------------------------------------------------------------
// Item 18: `/PageLabels` NumberTree parser & `/Catalog /Version`
// ---------------------------------------------------------------------------

/// Collect every `(page_index, label_dict)` pair from a PDF NumberTree (§7.9.7).
fn collect_number_tree<'a>(
    doc: &'a Document,
    node: &'a Dictionary,
    visited: &mut std::collections::HashSet<ObjectId>,
    out: &mut std::collections::BTreeMap<usize, &'a Dictionary>,
    depth: u32,
) {
    if depth > 64 {
        return;
    }
    if let Some(Object::Array(nums)) = node.get(b"Nums").ok().and_then(|o| deref(doc, o)) {
        let mut i = 0;
        while i + 1 < nums.len() {
            if let Some(key) = deref(doc, &nums[i])
                .or(Some(&nums[i]))
                .and_then(|o| o.as_i64().ok())
                .and_then(|k| usize::try_from(k).ok())
            {
                if let Some(dict) = deref(doc, &nums[i + 1])
                    .or(Some(&nums[i + 1]))
                    .and_then(|o| o.as_dict().ok())
                {
                    out.insert(key, dict);
                }
            }
            i += 2;
        }
    }
    if let Some(Object::Array(kids)) = node.get(b"Kids").ok().and_then(|o| deref(doc, o)) {
        for kid in kids {
            match kid {
                Object::Reference(id) => {
                    if visited.insert(*id) {
                        if let Ok(child) = doc.get_dictionary(*id) {
                            collect_number_tree(doc, child, visited, out, depth + 1);
                        }
                    }
                }
                Object::Dictionary(child) => {
                    collect_number_tree(doc, child, visited, out, depth + 1);
                }
                _ => {}
            }
        }
    }
}

fn to_roman_numerals(mut n: usize, lowercase: bool) -> String {
    if n == 0 || n > 39999 {
        return n.to_string();
    }
    const TABLE: [(usize, &str); 13] = [
        (1000, "M"), (900, "CM"), (500, "D"), (400, "CD"),
        (100, "C"), (90, "XC"), (50, "L"), (40, "XL"),
        (10, "X"), (9, "IX"), (5, "V"), (4, "IV"), (1, "I"),
    ];
    let mut out = String::new();
    for (val, sym) in TABLE {
        while n >= val {
            out.push_str(sym);
            n -= val;
        }
    }
    if lowercase { out.to_ascii_lowercase() } else { out }
}

/// Parse `/Catalog /PageLabels` number tree into per-page display labels
/// (ISO 32000 §12.4.2, matching pdf.js `catalog.js:813-925`).
#[allow(dead_code)]
pub(crate) fn page_labels(doc: &Document) -> Option<Vec<String>> {
    let root = doc
        .catalog()
        .ok()?
        .get(b"PageLabels")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_dict().ok())?;
    let num_pages = doc.get_pages().len();
    if num_pages == 0 {
        return Some(Vec::new());
    }
    let mut nums = std::collections::BTreeMap::new();
    let mut visited = std::collections::HashSet::new();
    collect_number_tree(doc, root, &mut visited, &mut nums, 0);
    if nums.is_empty() {
        return None;
    }

    let mut labels = Vec::with_capacity(num_pages);
    let mut style: Option<Vec<u8>> = None;
    let mut prefix = String::new();
    let mut current_index: usize = 1;

    for i in 0..num_pages {
        if let Some(label_dict) = nums.get(&i) {
            style = label_dict
                .get(b"S")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_name().ok())
                .map(|s| s.to_vec());
            prefix = label_dict
                .get(b"P")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_str().ok())
                .map(decode_pdf_text)
                .unwrap_or_default();
            current_index = label_dict
                .get(b"St")
                .ok()
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(|o| o.as_i64().ok())
                .filter(|&st| st >= 1)
                .map(|st| st as usize)
                .unwrap_or(1);
        }
        let num_str = match style.as_deref() {
            Some(b"D") => current_index.to_string(),
            Some(b"R") => to_roman_numerals(current_index, false),
            Some(b"r") => to_roman_numerals(current_index, true),
            Some(b"A") | Some(b"a") => {
                let base_ch = style.as_deref().unwrap()[0];
                let idx = current_index.saturating_sub(1);
                let ch = (base_ch + (idx % 26) as u8) as char;
                std::iter::repeat_n(ch, idx / 26 + 1).collect()
            }
            _ => String::new(),
        };
        labels.push(format!("{prefix}{num_str}"));
        current_index = current_index.saturating_add(1);
    }
    Some(labels)
}

/// Effective PDF version respecting `/Catalog /Version` override (§7.7.2, Item 18).
#[allow(dead_code)]
pub(crate) fn catalog_version(doc: &Document) -> String {
    if let Some(v) = doc
        .catalog()
        .ok()
        .and_then(|c| c.get(b"Version").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok())
        .and_then(|n| std::str::from_utf8(n).ok())
    {
        if v > doc.version.as_str() {
            return v.to_string();
        }
    }
    doc.version.clone()
}
