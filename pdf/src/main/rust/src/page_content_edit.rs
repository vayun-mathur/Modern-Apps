//! Direct in-place editing of baked-in PDF `/Contents` stream objects
//! (text runs, XObject/inline images, painted vector paths, and Form XObjects /
//! shadings) with full page-level content + resource snapshots for undo/redo.

use crate::*;
use lopdf::content::Operation;

/// Kind tag serialized across JNI for each editable baked object on a page.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub(crate) enum PageObjectKind {
    Text = 0,
    Image = 1,
    Path = 2,
    Form = 3,
}

/// Publicly serializable summary of one baked-in painted object on a PDF page.
#[derive(Clone, Debug)]
pub(crate) struct EditablePageObject {
    pub(crate) object_id: u32,
    pub(crate) kind: PageObjectKind,
    pub(crate) op_start: usize,
    pub(crate) op_end: usize,
    /// Bounding box `[x0, y0, x1, y1]` in display space (origin bottom-left, y-up,
    /// honoring `/CropBox`, `/MediaBox`, `/Rotate`, and `/UserUnit`).
    pub(crate) bbox: [f32; 4],
    pub(crate) text: String,
    pub(crate) font_name: String,
    /// Font size in display-space points (0 for non-text).
    pub(crate) font_size: f32,
    pub(crate) fill_argb: u32,
    pub(crate) stroke_argb: u32,
    /// Line width in display-space points (0 for non-path or fill-only).
    pub(crate) line_width: f32,
    pub(crate) resource_name: String,
    pub(crate) image_width: u32,
    pub(crate) image_height: u32,
    /// Baseline rotation angle in degrees CCW from +x in display space.
    pub(crate) angle_deg: f32,
}

/// Internal scan record pairing [`EditablePageObject`] with the exact graphics
/// and text matrices active at the object's operator span so mutations can
/// rewrite the content stream without disturbing surrounding objects.
#[derive(Clone, Debug)]
pub(crate) struct ScannedObject {
    pub(crate) info: EditablePageObject,
    /// Raw page-space CTM (before `page_base_matrix`) active right before `op_start`.
    pub(crate) ctm_before: Mat,
    /// Text matrix `Tm` right before `op_start` (meaningful for `Text`).
    pub(crate) tm_before: Mat,
    /// Text line matrix `Tlm` right before `op_start` (meaningful for `Text`).
    pub(crate) lm_before: Mat,
    /// Text matrix `Tm` right after `op_end` (meaningful for `Text`).
    pub(crate) tm_after: Mat,
    /// Text line matrix `Tlm` right after `op_end` (meaningful for `Text`).
    pub(crate) lm_after: Mat,
    /// Display-space baseline origin of the first glyph (meaningful for `Text`).
    pub(crate) origin_disp: (f64, f64),
    /// Font resource key active at `op_start` (meaningful for `Text`).
    pub(crate) font_key: Vec<u8>,
    /// True when this object sits inside a `BT..ET` text object.
    pub(crate) in_text_object: bool,
    /// True when this path span includes a `W`/`W*` clipping operator.
    pub(crate) has_clip: bool,
}

/// Per-op text-matrix snapshot captured for every op in the stream, used to
/// anchor any relative text positioning (`Td`/`TD`/`T*`/`'`/`"`) after an
/// edited or deleted text span inside the same `BT..ET` block.
#[derive(Clone, Copy, Debug)]
pub(crate) struct OpTextAnchor {
    pub(crate) lm_after: Mat,
    pub(crate) leading_after: f64,
}

/// Maximum number of editable objects reported for a single page so hostile
/// vector-heavy pages stay bounded in memory and JNI transfer time.
const MAX_EDITABLE_OBJECTS: usize = 8192;

/// List all editable baked-in objects on page `page_index` (0-based) of `handle`.
#[cfg_attr(not(test), allow(dead_code))]
pub(crate) fn list_page_objects(handle: i64, page_index: usize) -> Vec<EditablePageObject> {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let Some(doc) = reg.get(&handle) else {
        return Vec::new();
    };
    let Ok(idx) = i32::try_from(page_index) else {
        return Vec::new();
    };
    let Some(page_id) = nth_page_id(doc, idx) else {
        return Vec::new();
    };
    let (ops, _) = crate::content::page_operations(doc, page_id);
    let (scanned, _) = scan_page_objects(doc, page_id, &ops);
    scanned.into_iter().map(|s| s.info).collect()
}

/// Serialize `list_page_objects` into the compact little-endian binary wire
/// buffer consumed by Kotlin (`SafePdfContentEdits.parsePageObjects`).
pub(crate) fn list_page_objects_wire(handle: i64, page_index: i32) -> Option<Vec<u8>> {
    let _idx = usize::try_from(page_index).ok()?;
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    let page_id = nth_page_id(doc, page_index)?;
    let (ops, _) = crate::content::page_operations(doc, page_id);
    let (scanned, _) = scan_page_objects(doc, page_id, &ops);
    let items: Vec<EditablePageObject> = scanned.into_iter().map(|s| s.info).collect();
    Some(serialize_page_objects(&items))
}

fn write_u16_str(buf: &mut Vec<u8>, s: &str) {
    let b = s.as_bytes();
    let mut len = b.len().min(u16::MAX as usize);
    while len > 0 && !s.is_char_boundary(len) {
        len -= 1;
    }
    buf.extend_from_slice(&(len as u16).to_le_bytes());
    buf.extend_from_slice(&b[..len]);
}

pub(crate) fn serialize_page_objects(items: &[EditablePageObject]) -> Vec<u8> {
    let mut buf = Vec::with_capacity(4 + items.len() * 64);
    buf.extend_from_slice(&(items.len() as u32).to_le_bytes());
    for obj in items {
        buf.extend_from_slice(&obj.object_id.to_le_bytes());
        buf.push(obj.kind as u8);
        for v in obj.bbox {
            buf.extend_from_slice(&v.to_le_bytes());
        }
        write_u16_str(&mut buf, &obj.text);
        write_u16_str(&mut buf, &obj.font_name);
        buf.extend_from_slice(&obj.font_size.to_le_bytes());
        buf.extend_from_slice(&obj.fill_argb.to_le_bytes());
        buf.extend_from_slice(&obj.stroke_argb.to_le_bytes());
        buf.extend_from_slice(&obj.line_width.to_le_bytes());
        write_u16_str(&mut buf, &obj.resource_name);
        buf.extend_from_slice(&obj.image_width.to_le_bytes());
        buf.extend_from_slice(&obj.image_height.to_le_bytes());
        buf.extend_from_slice(&obj.angle_deg.to_le_bytes());
    }
    buf
}

include!("page_content_edit_part1.rs");
include!("page_content_edit_part2.rs");
include!("page_content_edit_part3.rs");
include!("page_content_edit_part4.rs");
include!("page_content_edit_part5.rs");
include!("page_content_edit_part6.rs");
