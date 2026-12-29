//! XFA (XML Forms Architecture) offline parser, data binder, layout renderer, and datasets writer.
//!
//! Pure-Rust implementation covering XDP/array `/XFA` extraction, static vs dynamic XFA
//! classification, `<template>` + `<xfa:datasets>` XML parsing (`quick-xml`), SOM data binding
//! (including repeating subforms and `exclGroup`), bounded FormCalc evaluation, multi-page box
//! layout (`position`, `tb`, `lr-tb`, `rl-tb`, `table`, `row`), `PageData` primitive emission,
//! interactive `FormField` wire listing, and XML `<xfa:datasets>` write-back.

use crate::*;

/// Maximum decompressed bytes accepted for a single `/XFA` packet stream.
const MAX_XFA_PACKET_BYTES: usize = 32 * 1024 * 1024;
/// Maximum combined decompressed bytes across all `/XFA` packets in one document.
const MAX_XFA_TOTAL_BYTES: usize = 64 * 1024 * 1024;
/// Maximum XML element nesting depth when parsing XFA packets.
const MAX_XFA_XML_DEPTH: usize = 128;
/// Maximum XML element nodes materialized per document (DoS guard).
const MAX_XFA_XML_NODES: usize = 100_000;
/// Maximum virtual XFA pages produced by the layout engine.
const MAX_XFA_PAGES: usize = 512;
/// Maximum repeating subform/field instances cloned from data.
const MAX_XFA_OCCUR: usize = 1_000;
/// Maximum FormCalc evaluator steps per expression.
const MAX_FORMCALC_STEPS: usize = 4_096;
/// Maximum FormCalc expression recursion depth.
const MAX_FORMCALC_DEPTH: usize = 32;

/// High-byte magic prefix tagging synthetic dynamic-XFA widget IDs.
///
/// Real PDF `ObjectId`s encoded via `encode_id` have bits 48..63 clear (always non-negative),
/// whereas `XFA_FIELD_ID_MAGIC` sets bit 63 (always negative), guaranteeing zero collisions.
const XFA_FIELD_ID_MASK: u64 = 0xFFFF_FF00_0000_0000;
const XFA_FIELD_ID_MAGIC: u64 = 0xD846_4100_0000_0000; // 0xD8 + "FA"

/// Returns true when `widget_id` is a synthetic dynamic-XFA field identifier.
pub(crate) fn is_xfa_field_id(widget_id: i64) -> bool {
    ((widget_id as u64) & XFA_FIELD_ID_MASK) == XFA_FIELD_ID_MAGIC
}

/// Deterministic 64-bit synthetic ID derived from a field's unique SOM key.
fn make_xfa_field_id(key: &str) -> i64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for &b in key.as_bytes() {
        hash ^= b as u64;
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    let payload = (hash ^ (hash >> 40)) & !XFA_FIELD_ID_MASK;
    (XFA_FIELD_ID_MAGIC | payload) as i64
}

/// Interactive XFA field record laid out in PDF display space (bottom-left origin, y-up).
#[derive(Clone, Debug)]
pub(crate) struct XfaFormFieldRecord {
    pub(crate) id: i64,
    pub(crate) type_code: u8,
    pub(crate) rect: [f64; 4],
    pub(crate) name: String,
    pub(crate) data_path: String,
    pub(crate) value: String,
    pub(crate) checked: u8,
    pub(crate) flags: u32,
    pub(crate) max_len: u32,
    pub(crate) options_display: Vec<String>,
    pub(crate) options_save: Vec<String>,
    pub(crate) on_value: String,
    pub(crate) off_value: String,
}

/// Edit payload dispatched from `forms_part2.rs` into XFA datasets write-back.
pub(crate) enum XfaFieldUpdate<'a> {
    Text(&'a str),
    Checkbox(bool),
    Choice(&'a str),
}

/// Number of virtual pages produced by a dynamic XFA document, or `None` if not dynamic XFA.
#[allow(dead_code)]
pub(crate) fn xfa_page_count(doc: &Document) -> Option<usize> {
    if !is_dynamic_xfa(doc) {
        return None;
    }
    let pages = build_xfa_pages(doc)?;
    Some(pages.len())
}

/// Render a 0-based virtual page of a dynamic XFA document into `PageData` primitives.
#[allow(dead_code)]
pub(crate) fn render_xfa_page(doc: &Document, page_index: usize) -> Option<PageData> {
    if !is_dynamic_xfa(doc) {
        return None;
    }
    let mut pages = build_xfa_pages(doc)?;
    if page_index >= pages.len() {
        return None;
    }
    let page = pages.swap_remove(page_index);
    Some(PageData {
        width: page.width,
        height: page.height,
        prims: page.prims,
        truncated: page.truncated,
    })
}

/// Extract searchable `Prim::Text` primitives for a 0-based virtual page of a dynamic XFA document.
#[allow(dead_code)]
pub(crate) fn xfa_search_text(doc: &Document, page_index: usize) -> Option<Vec<Prim>> {
    let pd = render_xfa_page(doc, page_index)?;
    let texts: Vec<Prim> =
        pd.prims.into_iter().filter(|p| matches!(p, Prim::Text { .. })).collect();
    Some(texts)
}

include!("xfa_part1.rs");
include!("xfa_part2.rs");
include!("xfa_part3.rs");
include!("xfa_part4.rs");
include!("xfa_part5.rs");
include!("xfa_part6.rs");
include!("xfa_part7.rs");
include!("xfa_part8.rs");
include!("xfa_part9.rs");
include!("xfa_part10.rs");
include!("xfa_part11.rs");
include!("xfa_part12.rs");
include!("xfa_part13.rs");
include!("xfa_part14.rs");
#[cfg(test)]
include!("xfa_part15.rs");
#[cfg(test)]
include!("xfa_part16.rs");
