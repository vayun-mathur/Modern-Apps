use crate::*;

/// Cached searchable text for one page: the concatenated glyph text (both a
/// full Unicode lowercased form for case-insensitive search and the original-case
/// form for case-sensitive search) plus per-glyph spans tracking BOTH byte ranges
/// independently so multi-byte case folds (`İ`, `ẞ`, `K`, etc.) work accurately.
pub(crate) struct PageIndex {
    pub(crate) text: String,
    pub(crate) text_orig: String,
    /// `(orig_start, orig_end, lower_start, lower_end, x, y, size, advance_total)`
    /// in displayed page space (with `/CropBox` origin and `/Rotate` baked in).
    pub(crate) spans: Vec<(usize, usize, usize, usize, f32, f32, f32, f32)>,
}

/// Process-wide cache of built text indices, keyed by document handle, so a
/// document's pages are interpreted for text only once.
pub(crate) fn index_cache() -> &'static Mutex<HashMap<i64, std::sync::Arc<Vec<PageIndex>>>> {
    static CACHE: OnceLock<Mutex<HashMap<i64, std::sync::Arc<Vec<PageIndex>>>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Build the text index for every page (text-only interpretation, no images).
///
/// Item 10: seeds `GraphicsState.ctm` with `page_base_matrix(doc, page_id)` so
/// search highlight boxes match displayed coordinates on rotated (`/Rotate != 0`)
/// and offset-`/CropBox` pages.
/// Item 19: also indexes annotation `/AP` and synthesized text (`FreeText`,
/// `Widget`) via `render_annotations_text_only`.
fn page_index_from_prims(prims: &[Prim]) -> PageIndex {
    let mut text = String::new();
    let mut text_orig = String::new();
    let mut spans = Vec::new();
    let mut prev: Option<(f32, f32, f32, f32)> = None;
    for p in prims {
        if let Prim::Text { x, y, size, text: t, advance, .. } = p {
            if let Some((prev_x, prev_y, prev_size, prev_adv)) = prev {
                let em = prev_size.max(*size);
                let has_ws =
                    text_orig.chars().next_back().map(|c| c.is_whitespace()).unwrap_or(true)
                        || t.chars().next().map(|c| c.is_whitespace()).unwrap_or(false);
                let dx = *x - prev_x;
                let dy = *y - prev_y;
                let step = (dx * dx + dy * dy).sqrt();
                let same_baseline = dx.abs() <= em * 0.1
                    && (step - prev_adv).abs() <= em * 0.25
                    && step < em * 0.95;
                if !has_ws && !same_baseline {
                    if dy.abs() > em * 0.5 {
                        text.push('\n');
                        text_orig.push('\n');
                    } else if *x - (prev_x + prev_adv) > em * 0.25 {
                        text.push(' ');
                        text_orig.push(' ');
                    }
                }
            }
            let orig_start = text_orig.len();
            text_orig.push_str(t);
            let orig_end = text_orig.len();
            let lower_start = text.len();
            text.push_str(&t.to_lowercase());
            let lower_end = text.len();
            spans.push((orig_start, orig_end, lower_start, lower_end, *x, *y, *size, *advance));
            prev = Some((*x, *y, *size, advance.abs()));
        }
    }
    PageIndex { text, text_orig, spans }
}

pub(crate) fn build_index(doc: &Document) -> Vec<PageIndex> {
    let mut out = Vec::new();
    let _font_cache = crate::FontCacheScope::new();
    if let Some(n) = crate::xfa::xfa_page_count(doc) {
        for i in 0..n {
            let prims = crate::xfa::xfa_search_text(doc, i).unwrap_or_default();
            out.push(page_index_from_prims(&prims));
        }
        return out;
    }
    for (_, page_id) in doc.get_pages() {
        let base = page_base_matrix(doc, page_id);
        let (ops, _) = crate::content::page_operations(doc, page_id);
        let mut prims = Vec::new();
        if !ops.is_empty() {
            let res = resources_dict(doc, page_id);
            let gs = GraphicsState { ctm: base, ..Default::default() };
            interpret_content(doc, &ops, res.as_ref(), gs, &mut prims, 0, true);
        }
        // Index visible annotation text (/AP and synthesized FreeText/Widget) without
        // rasterizing images or shadings.
        crate::annotations::render_annotations_text_only(doc, page_id, &base, &mut prims);
        out.push(page_index_from_prims(&prims));
    }
    out
}

/// Return cached index: consistent lock order registry->index_cache to avoid deadlock, poison-safe.
pub(crate) fn ensure_index(handle: i64) -> Option<std::sync::Arc<Vec<PageIndex>>> {
    if let Some(idx) = index_cache().lock().unwrap_or_else(|e| e.into_inner()).get(&handle) {
        return Some(idx.clone());
    }
    let built = {
        let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
        let doc = reg.get(&handle)?;
        std::sync::Arc::new(std::thread::scope(|s| {
            match std::thread::Builder::new()
                .name("pdf-index".to_owned())
                .stack_size(crate::docedit::RENDER_STACK_BYTES)
                .spawn_scoped(s, || build_index(doc))
            {
                Ok(h) => match h.join() {
                    Ok(r) => r,
                    Err(payload) => std::panic::resume_unwind(payload),
                },
                Err(_) => build_index(doc),
            }
        }))
    };
    index_cache().lock().unwrap_or_else(|e| e.into_inner()).insert(handle, built.clone());
    Some(built)
}

/// Invalidate cache for handle on edits. Also evict when >32 entries.
pub(crate) fn invalidate_index(handle: i64) {
    let mut cache = index_cache().lock().unwrap_or_else(|e| e.into_inner());
    cache.remove(&handle);
    const MAX: usize = 32;
    if cache.len() > MAX {
        let extra = cache.len() - MAX;
        let keys: Vec<i64> = cache.keys().copied().take(extra).collect();
        for k in keys {
            cache.remove(&k);
        }
    }
}

pub(crate) fn search_document_inner(
    index: &[PageIndex],
    needle: &str,
    case_sensitive: bool,
) -> Vec<(i32, f32, f32, f32, f32)> {
    let needle_processed = if case_sensitive { needle.to_string() } else { needle.to_lowercase() };
    let mut matches: Vec<(i32, f32, f32, f32, f32)> = Vec::new();
    if needle_processed.is_empty() {
        return matches;
    }
    'pages: for (pi, page) in index.iter().enumerate() {
        let page_text: &str = if case_sensitive { &page.text_orig } else { &page.text };
        let mut from = 0;
        while let Some(rel) = page_text[from..].find(&needle_processed) {
            let ms = from + rel;
            let me = ms + needle_processed.len();
            let mut minx = f32::MAX;
            let mut miny = f32::MAX;
            let mut maxx = f32::MIN;
            let mut maxy = f32::MIN;
            let mut any = false;
            for &(os, oe, ls, le, x, y, size, advance) in &page.spans {
                let (s, e) = if case_sensitive { (os, oe) } else { (ls, le) };
                if s < me && e > ms {
                    any = true;
                    let adv_abs = advance.abs();
                    minx = minx.min(x);
                    miny = miny.min(y);
                    let x_end = if advance >= 0.0 { x + advance } else { x };
                    let x_start = if advance >= 0.0 { x } else { x + advance };
                    minx = minx.min(x_start);
                    maxx = maxx.max(x_end.max(x + adv_abs));
                    maxy = maxy.max(y + size);
                }
            }
            if any {
                matches.push((pi as i32, minx, miny, maxx, maxy));
            }
            from = me;
            if matches.len() > 2000 {
                break 'pages;
            }
        }
    }
    matches
}

pub(crate) fn search_document(handle: i64, needle: &str) -> Option<Vec<u8>> {
    let index = ensure_index(handle)?;
    let matches = search_document_inner(&index, needle, false);
    let mut buf = Vec::new();
    buf.extend_from_slice(&(matches.len() as u32).to_le_bytes());
    for (page, x0, y0, x1, y1) in matches {
        buf.extend_from_slice(&page.to_le_bytes());
        for v in [x0, y0, x1, y1] {
            buf.extend_from_slice(&v.to_le_bytes());
        }
    }
    Some(buf)
}

pub(crate) fn search_document_case_sensitive(handle: i64, needle: &str) -> Option<Vec<u8>> {
    let index = ensure_index(handle)?;
    let matches = search_document_inner(&index, needle, true);
    let mut buf = Vec::new();
    buf.extend_from_slice(&(matches.len() as u32).to_le_bytes());
    for (page, x0, y0, x1, y1) in matches {
        buf.extend_from_slice(&page.to_le_bytes());
        for v in [x0, y0, x1, y1] {
            buf.extend_from_slice(&v.to_le_bytes());
        }
    }
    Some(buf)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn index_with(text: &str) -> Vec<PageIndex> {
        let orig = text.to_string();
        let lower = text.to_lowercase();
        let spans =
            vec![(0usize, orig.len(), 0usize, lower.len(), 10.0f32, 20.0f32, 12.0f32, 30.0f32)];
        vec![PageIndex { text: lower, text_orig: orig, spans }]
    }

    #[test]
    fn case_sensitive_distinguishes_case() {
        let idx = index_with("Hello hello HELLO");
        let cs = search_document_inner(&idx, "Hello", true);
        assert_eq!(cs.len(), 1);
        let ci = search_document_inner(&idx, "Hello", false);
        assert_eq!(ci.len(), 3);
    }

    #[test]
    fn case_sensitive_lowercase_query() {
        let idx = index_with("Foo foo");
        assert_eq!(search_document_inner(&idx, "foo", true).len(), 1);
        assert_eq!(search_document_inner(&idx, "foo", false).len(), 2);
    }

    #[test]
    fn multi_byte_unicode_case_folding_matches_cleanly() {
        // Capital sharp S (ẞ U+1E9E, 3 bytes) lowercases to ß (U+00DF, 2 bytes);
        // Turkish İ (U+0130, 2 bytes) lowercases to i + combining dot (3 bytes).
        let idx = index_with("GROẞE İSTANBUL");
        assert_eq!(search_document_inner(&idx, "große", false).len(), 1);
        assert_eq!(search_document_inner(&idx, "i\u{0307}stanbul", false).len(), 1);
    }

    fn doc_with_content(content: &str) -> Document {
        let mut doc = Document::with_version("1.5");
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica",
        });
        let content_id = doc.add_object(Stream::new(dictionary! {}, content.as_bytes().to_vec()));
        let pages_id = doc.new_object_id();
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page",
            "Parent" => pages_id,
            "Contents" => content_id,
            "MediaBox" => vec![0.into(), 0.into(), 612.into(), 792.into()],
            "Resources" => dictionary! { "Font" => dictionary! { "F1" => font_id } },
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => "Pages",
                "Kids" => vec![page_id.into()],
                "Count" => 1,
            }),
        );
        let catalog_id = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => pages_id });
        doc.trailer.set("Root", catalog_id);
        doc
    }

    #[test]
    fn search_highlight_boxes_follow_cropbox_and_rotate() {
        // Item 10: offset CropBox [100 200 400 500] and Rotate 90 must map
        // search highlight coordinates into display space matching render_page.
        let mut doc = doc_with_content("BT /F1 12 Tf 150 250 Td (FINDME) Tj ET\n");
        let page_id = *doc.get_pages().values().next().unwrap();
        if let Ok(p) = doc.get_dictionary_mut(page_id) {
            p.set("CropBox", vec![100.into(), 200.into(), 400.into(), 500.into()]);
            p.set("Rotate", Object::Integer(90));
        }
        let idx = build_index(&doc);
        let hits = search_document_inner(&idx, "findme", false);
        assert_eq!(hits.len(), 1);
        let base = page_base_matrix(&doc, page_id);
        let (want_x, want_y) = transform(&base, 150.0, 250.0);
        let (_, x0, y0, _, y1) = hits[0];
        // Under Rotate 90, glyphs advance along -Y from the first glyph at want_y,
        // so want_y sits near the top of the vertical match box [y0, y1].
        assert!((x0 as f64 - want_x).abs() < 2.0, "expected display x≈{want_x}, got {x0}");
        assert!(
            (y0 as f64) <= want_y + 1.0 && want_y <= (y1 as f64) + 1.0,
            "expected display y={want_y} inside [{y0}, {y1}]"
        );
    }

    #[test]
    fn search_indexes_annotation_text() {
        // Item 19: FreeText annotation text on a page with no /Contents is searchable.
        let mut doc = doc_with_content("");
        let page_id = *doc.get_pages().values().next().unwrap();
        let annot_id = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"),
            "Subtype" => name_obj("FreeText"),
            "Rect" => rect_obj([50.0, 50.0, 250.0, 100.0]),
            "Contents" => Object::string_literal("AnnotationSecret"),
        });
        if let Ok(p) = doc.get_dictionary_mut(page_id) {
            p.set("Annots", Object::Array(vec![Object::Reference(annot_id)]));
        }
        let idx = build_index(&doc);
        assert_eq!(search_document_inner(&idx, "annotationsecret", false).len(), 1);
    }

    #[test]
    fn a_rotated_run_indexes_as_one_word() {
        let doc = doc_with_content("BT /F1 12 Tf 0 1 -1 0 300 300 Tm (VERT) Tj ET\n");
        let idx = build_index(&doc);
        assert_eq!(idx[0].text_orig, "VERT");
        assert_eq!(search_document_inner(&idx, "vert", false).len(), 1);
    }

    #[test]
    fn line_breaks_and_word_gaps_still_separate() {
        let two_lines = build_index(&doc_with_content(
            "BT /F1 12 Tf 72 700 Td (one) Tj 0 -18 Td (two) Tj ET\n",
        ));
        assert_eq!(two_lines[0].text_orig, "one\ntwo");
        assert_eq!(search_document_inner(&two_lines, "onetwo", false).len(), 0);

        let column =
            build_index(&doc_with_content("BT /F1 12 Tf 72 700 Td (W) Tj 0 -13 Td (W) Tj ET\n"));
        assert_eq!(column[0].text_orig, "W\nW", "a narrow column still breaks");

        let gap = build_index(&doc_with_content(
            "BT /F1 12 Tf 72 700 Td (one) Tj 1 0 0 1 200 700 Tm (two) Tj ET\n",
        ));
        assert!(gap[0].text_orig.contains("one two"));
    }

    fn doc_with_text(word: &str) -> Document {
        doc_with_content(&format!("BT /F1 12 Tf 72 700 Td ({word}) Tj ET\n"))
    }

    #[test]
    fn a_search_after_an_edit_sees_the_edit_once_the_mutator_invalidates() {
        let handle = i64::MAX - 777;
        {
            let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
            reg.insert(handle, doc_with_text("BEFORE"));
        }
        let first = ensure_index(handle).expect("index builds for a registered handle");
        assert!(first[0].text_orig.contains("BEFORE"));

        {
            let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
            *reg.get_mut(&handle).expect("still registered") = doc_with_text("AFTER");
        }
        let memoized = ensure_index(handle).expect("index");
        assert!(std::sync::Arc::ptr_eq(&first, &memoized));

        invalidate_index(handle);
        let fresh = ensure_index(handle).expect("index rebuilds after invalidation");
        assert!(fresh[0].text_orig.contains("AFTER"));
        assert!(!fresh[0].text_orig.contains("BEFORE"));

        crate::registry::close_document(handle);
    }
}
