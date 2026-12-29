use crate::*;

/// Field type + name inherited through the widget's `/Parent` chain.
pub(crate) fn field_attr<'a>(
    doc: &'a Document,
    mut id: ObjectId,
    key: &[u8],
) -> Option<&'a Object> {
    for _ in 0..16 {
        let dict = doc.get_dictionary(id).ok()?;
        if let Ok(v) = dict.get(key) {
            return Some(v);
        }
        id = dict.get(b"Parent").ok().and_then(|o| o.as_reference().ok())?;
    }
    None
}

/// Build the fully-qualified field name (`grandparent.parent.child`) by walking
/// `/Parent` up to the root field (Item 9 / pdf.js `annotation.js:1524-1572`).
pub(crate) fn full_field_name(doc: &Document, mut id: ObjectId) -> String {
    let mut parts: Vec<String> = Vec::new();
    let mut visited = std::collections::HashSet::new();
    for _ in 0..16 {
        if !visited.insert(id) {
            break;
        }
        let Ok(dict) = doc.get_dictionary(id) else {
            break;
        };
        if let Some(t) = dict
            .get(b"T")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(|o| o.as_str().ok())
            .map(decode_pdf_text)
        {
            if !t.is_empty() {
                parts.push(t);
            }
        }
        match dict.get(b"Parent").ok().and_then(|o| o.as_reference().ok()) {
            Some(p) => id = p,
            None => break,
        }
    }
    parts.reverse();
    parts.join(".")
}

/// A numeric field key resolved as §12.7.3.1 requires for the entries it marks
/// "Optional; inheritable": the widget's own value if it has one, otherwise the
/// nearest ancestor's up the `/Parent` chain.
fn inherited_num(doc: &Document, id: ObjectId, key: &[u8]) -> Option<f64> {
    field_attr(doc, id, key).and_then(|o| deref(doc, o).or(Some(o))).and_then(num)
}

/// The terminal field a widget belongs to: the nearest dictionary at or above it
/// carrying `/FT` (§12.7.3.1).
pub(crate) fn terminal_field_id(doc: &Document, id: ObjectId) -> ObjectId {
    let mut cur = id;
    for _ in 0..16 {
        let dict = match doc.get_dictionary(cur) {
            Ok(d) => d,
            Err(_) => break,
        };
        if dict.get(b"FT").is_ok() {
            return cur;
        }
        match dict.get(b"Parent").ok().and_then(|o| o.as_reference().ok()) {
            Some(p) if p != cur => cur = p,
            _ => break,
        }
    }
    id
}

/// The interactive form dictionary (`/Root /AcroForm`).
fn acroform(doc: &Document) -> Option<&Dictionary> {
    doc.catalog()
        .ok()?
        .get(b"AcroForm")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
}

/// Item 14: Resolve merged `/DR` default resources for an annotation/widget:
/// `/AcroForm /DR` as base, overlaid with any field-level `/DR` on the widget or
/// its `/Parent` chain (pdf.js `annotation.js:2058-2071`).
pub(crate) fn effective_dr_resources(doc: &Document, widget: &Dictionary) -> Option<Dictionary> {
    let af_dr = acroform(doc)
        .and_then(|af| af.get(b"DR").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .cloned();
    let field_dr = widget_attr(doc, widget, b"DR")
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .cloned();
    match (af_dr, field_dr) {
        (Some(base), Some(over)) => {
            Some(crate::registry::merge_resources_dicts(doc, &base, &over).0)
        }
        (Some(base), None) => Some(base),
        (None, Some(over)) => Some(over),
        (None, None) => None,
    }
}

/// A variable-text field's `/Q` quadding (0 left, 1 centred, 2 right): the
/// field's own, inheritable up `/Parent` (§12.7.4.3 Table 222), else the
/// AcroForm document-wide default (§12.7.2 Table 218).
fn field_quadding(doc: &Document, id: ObjectId) -> i64 {
    quadding_of(doc, field_attr(doc, id, b"Q"))
}

fn quadding_of(doc: &Document, own: Option<&Object>) -> i64 {
    own.and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .or_else(|| {
            acroform(doc)
                .and_then(|af| af.get(b"Q").ok())
                .and_then(|o| deref(doc, o).or(Some(o)))
                .and_then(num)
        })
        .unwrap_or(0.0) as i64
}

/// The pieces of a `/DA` default appearance string that a generated field
/// appearance needs (§12.7.3.3).
#[derive(Clone)]
pub(crate) struct DefaultAppearance {
    /// Resource name given to `Tf`, without the leading slash.
    pub font: Option<Vec<u8>>,
    /// Size given to `Tf`. ZERO means auto-size to fit (§12.7.4.3).
    pub size: f64,
    /// Fill colour from `g` / `rg` / `k`, defaulting to black.
    pub argb: u32,
}

impl Default for DefaultAppearance {
    fn default() -> Self {
        DefaultAppearance { font: None, size: 0.0, argb: 0xFF00_0000 }
    }
}

/// Whether a `/DA` font name is safe to interpolate into a generated content stream.
fn safe_resource_name(n: &[u8]) -> bool {
    !n.is_empty()
        && n.len() <= 127
        && n.iter().all(|c| c.is_ascii_alphanumeric() || matches!(c, b'_' | b'.' | b'+' | b'-'))
}

/// Item 15: Parse the font name, size and fill colour out of a `/DA` string
/// using a real PDF content-stream lexer (`parse_operations_lenient`) rather
/// than `split_whitespace()`, so valid compact syntax like `0 0 0 rg/Helv 12 Tf`
/// and `q ... Q` graphics-state save/restore work cleanly.
pub(crate) fn parse_da(da: &[u8]) -> DefaultAppearance {
    let ops = crate::content::parse_operations_lenient(da);
    let mut cur = DefaultAppearance::default();
    let mut stack: Vec<DefaultAppearance> = Vec::new();
    let num_at = |ops: &[Object], i: usize| -> Option<f64> {
        ops.get(i).and_then(num).filter(|v| v.is_finite())
    };
    for op in &ops {
        match op.operator.as_str() {
            "q" => {
                if stack.len() < 16 {
                    stack.push(cur.clone());
                }
            }
            "Q" => {
                if let Some(prev) = stack.pop() {
                    cur = prev;
                }
            }
            "Tf" if op.operands.len() >= 2 => {
                if let Some(v) = num_at(&op.operands, 1) {
                    cur.size = v.clamp(0.0, 1000.0);
                }
                cur.font = op.operands[0]
                    .as_name()
                    .ok()
                    .filter(|f| safe_resource_name(f))
                    .map(|f| f.to_vec());
            }
            "g" if !op.operands.is_empty() => {
                if let Some(v) = num_at(&op.operands, 0) {
                    cur.argb = gray_to_argb(v.clamp(0.0, 1.0));
                }
            }
            "rg" if op.operands.len() >= 3 => {
                if let (Some(r), Some(g), Some(b)) =
                    (num_at(&op.operands, 0), num_at(&op.operands, 1), num_at(&op.operands, 2))
                {
                    cur.argb = rgb_to_argb(r.clamp(0.0, 1.0), g.clamp(0.0, 1.0), b.clamp(0.0, 1.0));
                }
            }
            "k" if op.operands.len() >= 4 => {
                if let (Some(c), Some(m), Some(y), Some(k)) = (
                    num_at(&op.operands, 0),
                    num_at(&op.operands, 1),
                    num_at(&op.operands, 2),
                    num_at(&op.operands, 3),
                ) {
                    cur.argb = cmyk_to_argb(
                        c.clamp(0.0, 1.0),
                        m.clamp(0.0, 1.0),
                        y.clamp(0.0, 1.0),
                        k.clamp(0.0, 1.0),
                    );
                }
            }
            _ => {}
        }
    }
    cur
}

/// A widget's effective `/DA`: the field's own (inheritable through `/Parent`),
/// else the document-wide AcroForm default (§12.7.2 Table 218).
pub(crate) fn field_da(doc: &Document, id: ObjectId) -> DefaultAppearance {
    da_of(doc, field_attr(doc, id, b"DA"))
}

fn da_of(doc: &Document, own: Option<&Object>) -> DefaultAppearance {
    let own = own.and_then(|o| deref(doc, o).or(Some(o))).and_then(|o| o.as_str().ok());
    if let Some(s) = own {
        return parse_da(s);
    }
    acroform(doc)
        .and_then(|af| af.get(b"DA").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_str().ok())
        .map(parse_da)
        .unwrap_or_default()
}

/// Look up a font entry by `name` in `/Font` of `res_dict`.
fn font_in_res<'a>(doc: &'a Document, res_dict: &'a Dictionary, name: &[u8]) -> Option<&'a Object> {
    res_dict
        .get(b"Font")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|fonts| fonts.get(name).ok())
}

/// Resolve a `/DA` font against AcroForm `/DR` (used directly and by tests).
#[cfg(test)]
fn da_font_resources(doc: &Document, name: Option<&[u8]>) -> (Dictionary, Vec<u8>) {
    da_font_resources_for_widget(doc, None, name)
}

/// Item 15: Resolve a `/DA` font against field-level `/DR`, existing `/AP /N /Resources`,
/// and `/AcroForm /DR`, adopting it only when safely addressable as single-byte Latin.
fn da_font_resources_for_widget(
    doc: &Document,
    widget: Option<&Dictionary>,
    name: Option<&[u8]>,
) -> (Dictionary, Vec<u8>) {
    let fallback = (helvetica_resources(), b"F1".to_vec());
    let name = match name {
        Some(n) if safe_resource_name(n) => n,
        _ => return fallback,
    };
    let field_dr = widget
        .and_then(|w| widget_attr(doc, w, b"DR"))
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok());
    let ap_res = widget
        .and_then(|w| w.get(b"AP").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .and_then(|ap| ap.get(b"N").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_stream().ok())
        .and_then(|s| s.dict.get(b"Resources").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok());
    let af_dr = acroform(doc)
        .and_then(|af| af.get(b"DR").ok())
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok());

    let entry = field_dr
        .and_then(|d| font_in_res(doc, d, name))
        .or_else(|| ap_res.and_then(|d| font_in_res(doc, d, name)))
        .or_else(|| af_dr.and_then(|d| font_in_res(doc, d, name)));
    let entry = match entry {
        Some(e) => e,
        None => return fallback,
    };
    let font = match deref(doc, entry).and_then(|o| o.as_dict().ok()) {
        Some(d) => d,
        None => return fallback,
    };
    let simple = matches!(
        font.get(b"Subtype").ok().and_then(|o| o.as_name().ok()),
        Some(b"Type1") | Some(b"TrueType") | Some(b"MMType1")
    );
    if !simple || !latin_text_encoding(doc, font) {
        return fallback;
    }
    let mut res = helvetica_resources();
    if let Ok(Object::Dictionary(fonts)) = res.get_mut(b"Font") {
        fonts.set(name.to_vec(), entry.clone());
    }
    (res, name.to_vec())
}

fn latin_text_encoding(doc: &Document, font: &Dictionary) -> bool {
    const OK: [&[u8]; 3] = [b"WinAnsiEncoding", b"MacRomanEncoding", b"StandardEncoding"];
    let enc = match font.get(b"Encoding").ok().and_then(|o| deref(doc, o).or(Some(o))) {
        None => return true,
        Some(e) => e,
    };
    match enc {
        Object::Name(n) => OK.contains(&n.as_slice()),
        Object::Dictionary(d) => {
            d.get(b"Differences").is_err()
                && d.get(b"BaseEncoding")
                    .ok()
                    .and_then(|o| o.as_name().ok())
                    .map(|n| OK.contains(&n))
                    .unwrap_or(true)
        }
        _ => false,
    }
}

include!("forms_part1.rs");
include!("forms_part2.rs");
include!("forms_part3.rs");
include!("forms_part4.rs");
include!("forms_part5.rs");
include!("forms_part6.rs");
include!("forms_part7.rs");
include!("forms_part8.rs");
