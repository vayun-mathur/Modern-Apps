// Lightweight XML DOM built with `quick-xml` 0.42, plus XFA length/color helpers.

use quick_xml::events::Event;
use quick_xml::reader::Reader;

#[derive(Clone, Debug)]
enum XmlChild {
    Element(XmlNode),
    Text(String),
}

#[derive(Clone, Debug)]
struct XmlNode {
    tag: String,
    local_name: String,
    attrs: Vec<(String, String)>,
    children: Vec<XmlChild>,
}

impl XmlNode {
    fn new(tag: String, attrs: Vec<(String, String)>) -> Self {
        let local_name = tag.rsplit(':').next().unwrap_or(&tag).to_string();
        Self { tag, local_name, attrs, children: Vec::new() }
    }

    fn attr(&self, name: &str) -> Option<&str> {
        self.attrs
            .iter()
            .find(|(k, _)| k == name || k.rsplit(':').next() == Some(name))
            .map(|(_, v)| v.as_str())
    }

    fn child_elements(&self) -> impl Iterator<Item = &XmlNode> {
        self.children.iter().filter_map(|c| match c {
            XmlChild::Element(n) => Some(n),
            XmlChild::Text(_) => None,
        })
    }

    fn first_child(&self, local: &str) -> Option<&XmlNode> {
        self.child_elements().find(|c| c.local_name == local)
    }

    fn text_content(&self) -> String {
        let mut out = String::new();
        self.collect_text(&mut out);
        out
    }

    fn collect_text(&self, out: &mut String) {
        for c in &self.children {
            match c {
                XmlChild::Text(t) => out.push_str(t),
                XmlChild::Element(n) => n.collect_text(out),
            }
        }
    }

    fn set_text(&mut self, value: &str) {
        self.children.clear();
        if !value.is_empty() {
            self.children.push(XmlChild::Text(value.to_string()));
        }
    }

    /// Strip XHTML markup (e.g. inside `<exData contentType="text/html">`) to clean plain text.
    fn xhtml_plain_text(&self) -> String {
        let mut out = String::new();
        self.collect_xhtml_text(&mut out);
        out.trim().to_string()
    }

    fn collect_xhtml_text(&self, out: &mut String) {
        let is_block = matches!(
            self.local_name.to_ascii_lowercase().as_str(),
            "p" | "div" | "li" | "tr" | "h1" | "h2" | "h3" | "h4" | "h5" | "h6"
        );
        if self.local_name.eq_ignore_ascii_case("br") {
            out.push('\n');
            return;
        }
        if is_block && !out.is_empty() && !out.ends_with('\n') {
            out.push('\n');
        }
        for c in &self.children {
            match c {
                XmlChild::Text(t) => {
                    for part in t.split_whitespace() {
                        if !out.is_empty() && !out.ends_with('\n') && !out.ends_with(' ') {
                            out.push(' ');
                        }
                        out.push_str(part);
                    }
                }
                XmlChild::Element(n) => n.collect_xhtml_text(out),
            }
        }
        if is_block && !out.is_empty() && !out.ends_with('\n') {
            out.push('\n');
        }
    }

    /// Serialize this node and its subtree to well-formed XML with proper escaping.
    fn write_xml(&self, out: &mut String) {
        out.push('<');
        out.push_str(&self.tag);
        for (k, v) in &self.attrs {
            out.push(' ');
            out.push_str(k);
            out.push_str("=\"");
            write_xml_escaped(v, out);
            out.push('"');
        }
        if self.children.is_empty() {
            out.push_str("/>");
            return;
        }
        out.push('>');
        for c in &self.children {
            match c {
                XmlChild::Text(t) => write_xml_escaped(t, out),
                XmlChild::Element(n) => n.write_xml(out),
            }
        }
        out.push_str("</");
        out.push_str(&self.tag);
        out.push('>');
    }
}

/// Escape `&`, `<`, `>`, `"`, and `'` for XML text and attribute serialization.
fn write_xml_escaped(input: &str, out: &mut String) {
    for ch in input.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            c => out.push(c),
        }
    }
}

/// Resolve an XML entity or numeric character reference (e.g. `amp`, `#10`, `#x20`).
fn resolve_entity_ref(entity: &str) -> String {
    match entity {
        "amp" => "&".to_string(),
        "lt" => "<".to_string(),
        "gt" => ">".to_string(),
        "quot" => "\"".to_string(),
        "apos" => "'".to_string(),
        "nbsp" => " ".to_string(),
        s if s.starts_with("#x") || s.starts_with("#X") => u32::from_str_radix(&s[2..], 16)
            .ok()
            .and_then(char::from_u32)
            .map(|c| c.to_string())
            .unwrap_or_default(),
        s if let Some(dec) = s.strip_prefix('#') => dec
            .parse::<u32>()
            .ok()
            .and_then(char::from_u32)
            .map(|c| c.to_string())
            .unwrap_or_default(),
        other => quick_xml::escape::unescape(&format!("&{other};"))
            .map(|c| c.into_owned())
            .unwrap_or_else(|_| format!("&{other};")),
    }
}

/// Parse an XML string into a bounded `XmlNode` tree using `quick-xml` 0.42.
fn parse_xml_node(xml: &str) -> Option<XmlNode> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().check_end_names = false;
    let mut stack: Vec<XmlNode> = Vec::new();
    let mut roots: Vec<XmlNode> = Vec::new();
    let mut total_nodes = 0usize;

    let read_attrs = |e: &quick_xml::events::BytesStart<'_>| -> Vec<(String, String)> {
        let mut attrs = Vec::new();
        for attr in e.attributes().flatten() {
            let key = attr.key.as_ref().to_string();
            let val = attr
                .normalized_value(quick_xml::XmlVersion::Implicit1_0)
                .map(|v| v.into_owned())
                .unwrap_or_else(|_| attr.value.as_ref().to_string());
            attrs.push((key, val));
        }
        attrs
    };

    loop {
        match reader.read_event() {
            Ok(Event::Start(e)) => {
                if total_nodes >= MAX_XFA_XML_NODES || stack.len() >= MAX_XFA_XML_DEPTH {
                    break;
                }
                total_nodes += 1;
                let tag = e.name().as_ref().to_string();
                stack.push(XmlNode::new(tag, read_attrs(&e)));
            }
            Ok(Event::Empty(e)) => {
                if total_nodes >= MAX_XFA_XML_NODES {
                    break;
                }
                total_nodes += 1;
                let tag = e.name().as_ref().to_string();
                let node = XmlNode::new(tag, read_attrs(&e));
                if let Some(parent) = stack.last_mut() {
                    parent.children.push(XmlChild::Element(node));
                } else {
                    roots.push(node);
                }
            }
            Ok(Event::Text(t)) => {
                if let Some(parent) = stack.last_mut() {
                    let s = t.xml10_content();
                    if !s.is_empty() {
                        push_text_child(parent, &s);
                    }
                }
            }
            Ok(Event::CData(c)) => {
                if let Some(parent) = stack.last_mut() {
                    let s = c.xml10_content();
                    if !s.is_empty() {
                        push_text_child(parent, &s);
                    }
                }
            }
            Ok(Event::GeneralRef(r)) => {
                if let Some(parent) = stack.last_mut() {
                    let decoded = resolve_entity_ref(r.as_ref());
                    if !decoded.is_empty() {
                        push_text_child(parent, &decoded);
                    }
                }
            }
            Ok(Event::End(e)) => {
                let end_local = e.local_name().as_ref().to_string();
                if let Some(pos) = stack.iter().rposition(|n| n.local_name == end_local) {
                    while stack.len() > pos {
                        let node = stack.pop().unwrap();
                        if let Some(parent) = stack.last_mut() {
                            parent.children.push(XmlChild::Element(node));
                        } else {
                            roots.push(node);
                        }
                    }
                }
            }
            Ok(Event::Eof) => break,
            Ok(_) => {}
            Err(_) => break,
        }
    }
    while let Some(node) = stack.pop() {
        if let Some(parent) = stack.last_mut() {
            parent.children.push(XmlChild::Element(node));
        } else {
            roots.push(node);
        }
    }
    if roots.is_empty() {
        None
    } else if roots.len() == 1 {
        roots.into_iter().next()
    } else {
        let mut wrapper = XmlNode::new("xdp:xdp".to_string(), Vec::new());
        for r in roots {
            wrapper.children.push(XmlChild::Element(r));
        }
        Some(wrapper)
    }
}

fn push_text_child(parent: &mut XmlNode, s: &str) {
    if let Some(XmlChild::Text(prev)) = parent.children.last_mut() {
        prev.push_str(s);
    } else {
        parent.children.push(XmlChild::Text(s.to_string()));
    }
}

/// Convert an XFA length string (`in`, `mm`, `cm`, `pt`, `pc`, `px`, or bare number) to PDF points.
pub(crate) fn parse_xfa_length(raw: &str) -> Option<f32> {
    let s = raw.trim();
    if s.is_empty() {
        return None;
    }
    let mut split = 0usize;
    let bytes = s.as_bytes();
    while split < bytes.len()
        && (bytes[split].is_ascii_digit()
            || matches!(bytes[split], b'.' | b'+' | b'-' | b'e' | b'E'))
    {
        split += 1;
    }
    let num_str = &s[..split];
    let unit = s[split..].trim().to_ascii_lowercase();
    let v: f32 = num_str.parse().ok()?;
    if !v.is_finite() {
        return None;
    }
    let factor = match unit.as_str() {
        "" | "pt" => 1.0,
        "in" => 72.0,
        "cm" => 72.0 / 2.54,
        "mm" => 72.0 / 25.4,
        "pc" => 12.0,
        "px" => 1.0,
        _ => 1.0,
    };
    let out = v * factor;
    if out.is_finite() {
        Some(out)
    } else {
        None
    }
}

/// Parse an XFA `"R,G,B"` color string into `0xFFRRGGBB`.
fn parse_xfa_color(raw: &str) -> Option<u32> {
    let parts: Vec<u32> = raw
        .split(',')
        .take(3)
        .filter_map(|p| p.trim().parse::<i32>().ok())
        .map(|c| c.clamp(0, 255) as u32)
        .collect();
    if parts.len() == 3 {
        Some(0xFF00_0000 | (parts[0] << 16) | (parts[1] << 8) | parts[2])
    } else {
        None
    }
}

/// Parse a space-separated list of XFA column widths (e.g. `"2in 50mm -1"`).
fn parse_column_widths(raw: &str) -> Vec<f32> {
    raw.split_whitespace()
        .filter_map(|tok| {
            let trimmed = tok.trim();
            if trimmed == "-1" || trimmed == "-1pt" {
                Some(-1.0)
            } else {
                parse_xfa_length(trimmed)
            }
        })
        .collect()
}
