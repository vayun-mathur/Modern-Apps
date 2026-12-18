jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_detachAnnotation -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, annot_id: jlong) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    detach_annotation(handle, page, annot_id)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_reattachAnnotation -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, annot_id: jlong) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    reattach_annotation(handle, page, annot_id)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_duplicateAnnotation -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, annot_id: jlong, dx: jfloat, dy: jfloat) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    duplicate_annotation(handle, page, annot_id, dx as f64, dy as f64)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(0)
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_setTextField -> jboolean; (_class: JClass<'l>, handle: jlong, widget_id: jlong, value: JString<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    set_text_field_inner(&mut *env, handle, widget_id, value)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_setCheckbox -> jboolean; (_class: JClass<'l>, handle: jlong, widget_id: jlong, on: jboolean) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    set_checkbox(handle, widget_id, on)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_setChoiceField -> jboolean; (_class: JClass<'l>, handle: jlong, widget_id: jlong, value: JString<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    set_choice_field_inner(&mut *env, handle, widget_id, value)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

// `PdfNative.saveDocument(long) -> byte[]`. Serialized modified PDF.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_saveDocument -> jbyteArray; (_class: JClass<'l>, handle: jlong) |env| {
match catch_unwind(AssertUnwindSafe(|| save_document_inner(&mut *env, handle))) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        let _ = env.throw_new(jni_str!("java/lang/RuntimeException"), jni_str!("Native panic in saveDocument"));
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.saveCompressed(long) -> byte[]`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_saveCompressed -> jbyteArray; (_class: JClass<'l>, handle: jlong) |env| {
match catch_unwind(AssertUnwindSafe(|| save_compressed_inner(&mut *env, handle))) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.flattenDocument(long) -> boolean`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_flattenDocument -> jboolean; (_class: JClass<'l>, handle: jlong) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| flatten_document(handle))) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

// `PdfNative.applyRedactions(long) -> boolean`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_applyRedactions -> jboolean; (_class: JClass<'l>, handle: jlong) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| apply_redactions(handle))) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

// `PdfNative.hasRedactions(long) -> boolean`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_hasRedactions -> jboolean; (_class: JClass<'l>, handle: jlong) |env| {
match catch_unwind(AssertUnwindSafe(|| has_redactions(handle))) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

// `PdfNative.addRedaction(long, int, f,f,f,f) -> long`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_addRedaction -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_redaction(
        handle,
        page,
        [x0 as f64, y0 as f64, x1 as f64, y1 as f64],
    )
    .unwrap_or(0)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(0)
    }
}
} }

// `PdfNative.extractText(long) -> String` (null on failure).
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_extractText -> jstring; (_class: JClass<'l>, handle: jlong) |env| {
match catch_unwind(AssertUnwindSafe(|| extract_text_inner(&mut *env, handle))) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.listOutline(long) -> byte[]`. Serialized document outline.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_listOutline -> jbyteArray; (_class: JClass<'l>, handle: jlong) |env| {
match catch_unwind(AssertUnwindSafe(|| {
    list_data_inner(&mut *env, || list_outline(handle))
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

/// Serialize `/PageLabels` display strings as `u32 count`, then per entry `u16 len, [utf8]`.
fn serialize_page_labels(labels: &[String]) -> Vec<u8> {
    let mut buf = Vec::new();
    buf.extend_from_slice(&(labels.len() as u32).to_le_bytes());
    for label in labels {
        let b = label.as_bytes();
        let mut len = b.len().min(u16::MAX as usize);
        while len > 0 && !label.is_char_boundary(len) {
            len -= 1;
        }
        buf.extend_from_slice(&(len as u16).to_le_bytes());
        buf.extend_from_slice(&b[..len]);
    }
    buf
}

/// Resolve `/Catalog /PageLabels` for `handle` into the serialized binary list, or `None`.
fn list_page_labels(handle: i64) -> Option<Vec<u8>> {
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    let labels = crate::forms::page_labels(doc)?;
    Some(serialize_page_labels(&labels))
}

// `PdfNative.nativeListPageLabels(long) -> byte[]`. Serialized `/PageLabels` list, or null.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_nativeListPageLabels -> jbyteArray; (_class: JClass<'l>, handle: jlong) |env| {
match catch_unwind(AssertUnwindSafe(|| {
    list_data_inner(&mut *env, || list_page_labels(handle))
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.searchDocument(long, String) -> byte[]`. Serialized matches.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_searchDocument -> jbyteArray; (_class: JClass<'l>, handle: jlong, query: JString<'l>) |env| {
match catch_unwind(AssertUnwindSafe(|| {
    search_document_inner_fn(&mut *env, handle, query)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.searchDocumentCaseSensitive(long, String) -> byte[]`. Phase 7 toggle.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_searchDocumentCaseSensitive -> jbyteArray; (_class: JClass<'l>, handle: jlong, query: JString<'l>) |env| {
match catch_unwind(AssertUnwindSafe(|| {
    search_document_cs_inner(&mut *env, handle, query)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.buildSearchIndex(long)`. Prebuilds the text index so the first
// search is instant; safe to call on a background thread.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_buildSearchIndex; (_class: JClass<'l>, handle: jlong) |env| {
let res = catch_unwind(AssertUnwindSafe(|| {
    let _ = ensure_index(handle);
}));
if res.is_err() {
    env.exception_clear();
}
Ok(())
} }

#[cfg(test)]
mod page_labels_jni_tests {
    use super::{list_page_labels, serialize_page_labels};

    #[test]
    fn serialize_page_labels_round_trips_count_and_utf8() {
        let labels = vec!["i".to_string(), "iv".to_string(), "A-1".to_string(), "§2".to_string()];
        let buf = serialize_page_labels(&labels);
        let count = u32::from_le_bytes(buf[0..4].try_into().unwrap());
        assert_eq!(count, 4);
        let mut off = 4usize;
        let mut decoded = Vec::new();
        for _ in 0..count {
            let len = u16::from_le_bytes(buf[off..off + 2].try_into().unwrap()) as usize;
            off += 2;
            decoded.push(std::str::from_utf8(&buf[off..off + len]).unwrap().to_string());
            off += len;
        }
        assert_eq!(off, buf.len());
        assert_eq!(decoded, labels);
    }

    #[test]
    fn list_page_labels_returns_none_for_invalid_handle() {
        assert!(list_page_labels(0).is_none());
        assert!(list_page_labels(-1).is_none());
    }
}
