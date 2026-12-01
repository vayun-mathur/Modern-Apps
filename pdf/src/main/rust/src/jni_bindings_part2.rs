// `PdfNative.extractPage(long, int) -> byte[]`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_extractPage -> jbyteArray; (_class: JClass<'l>, handle: jlong, index: jint) |env| {
match catch_unwind(AssertUnwindSafe(|| extract_page_inner(&mut *env, handle, index))) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        let _ = env.throw_new(jni_str!("java/lang/RuntimeException"), jni_str!("Native panic in extractPage"));
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.listAnnotations(long, int) -> byte[]`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_listAnnotations -> jbyteArray; (_class: JClass<'l>, handle: jlong, page: jint) |env| {
match catch_unwind(AssertUnwindSafe(|| {
    list_data_inner(&mut *env, || list_annotations(handle, page))
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

// `PdfNative.listFormFields(long, int) -> byte[]`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_listFormFields -> jbyteArray; (_class: JClass<'l>, handle: jlong, page: jint) |env| {
match catch_unwind(AssertUnwindSafe(|| {
    list_data_inner(&mut *env, || list_form_fields(handle, page))
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_listLinks -> jbyteArray; (_class: JClass<'l>, handle: jlong, page: jint) |env| {
match catch_unwind(AssertUnwindSafe(|| {
    list_data_inner(&mut *env, || list_links(handle, page))
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(std::ptr::null_mut())
    }
}
} }

jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addTextAnnotation -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat, argb: jint, size: jfloat, text: JString<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_free_text_inner(&mut *env, handle, page, [x0, y0, x1, y1], argb, size, text)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        let _ = env.throw_new(jni_str!("java/lang/RuntimeException"), jni_str!("Native panic in addTextAnnotation"));
        Ok(0)
    }
}
} }

jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addHighlight -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat, argb: jint) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_highlight(
        handle,
        page,
        [x0 as f64, y0 as f64, x1 as f64, y1 as f64],
        argb as u32,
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

jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addTextMarkup -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat, argb: jint, kind: jint) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_text_markup(
        handle,
        page,
        [x0 as f64, y0 as f64, x1 as f64, y1 as f64],
        argb as u32,
        kind,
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

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_addNote -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x: jfloat, y: jfloat, argb: jint, text: JString<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_note_inner(&mut *env, handle, page, x, y, argb, text)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(0)
    }
}
} }

jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addCallout -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, ax: jfloat, ay: jfloat, bx: jfloat, by: jfloat, argb: jint, size: jfloat, text: JString<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_callout_inner(&mut *env, handle, page, [ax, ay, bx, by], argb, size, text)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(0)
    }
}
} }

jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addRectAnnotation -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat, argb: jint, line_width: jfloat, fill: jboolean) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_square(
        handle,
        page,
        [x0 as f64, y0 as f64, x1 as f64, y1 as f64],
        argb as u32,
        line_width as f64,
        fill,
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

jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addCircleAnnotation -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat, argb: jint, line_width: jfloat, fill: jboolean) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_circle(
        handle,
        page,
        [x0 as f64, y0 as f64, x1 as f64, y1 as f64],
        argb as u32,
        line_width as f64,
        fill,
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

// `PdfNative.addPolyAnnotation(long, int, int argb, float width, bool fill, bool closed, float[] pts)`.
jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addPolyAnnotation -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, argb: jint, line_width: jfloat, fill: jboolean, closed: jboolean, pts: JFloatArray<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_poly_inner(&mut *env, handle, page, argb, line_width, (fill, closed), pts)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(0)
    }
}
} }

// `PdfNative.addInkAnnotation(long, int, int argb, float width, float[] pts)`.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_addInkAnnotation -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, argb: jint, line_width: jfloat, pts: JFloatArray<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_ink_inner(&mut *env, handle, page, argb, line_width, pts)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(0)
    }
}
} }

// `PdfNative.addImageStamp(long, int, rect, imgW, imgH, byte[] jpeg)`.
jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_addImageStamp -> jlong; (_class: JClass<'l>, handle: jlong, page: jint, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat, img_w: jint, img_h: jint, jpeg: JByteArray<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    add_stamp_inner(&mut *env, handle, page, [x0, y0, x1, y1], (img_w, img_h), jpeg)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(0)
    }
}
} }

jni_fn! { #[allow(clippy::too_many_arguments)] Java_com_vayunmathur_pdf_util_PdfNative_updateAnnotationRect -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, annot_id: jlong, x0: jfloat, y0: jfloat, x1: jfloat, y1: jfloat) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    update_annotation_rect(
        handle,
        page,
        annot_id,
        [x0 as f64, y0 as f64, x1 as f64, y1 as f64],
    )
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_updateTextAnnotation -> jboolean; (_class: JClass<'l>, handle: jlong, annot_id: jlong, text: JString<'l>) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    update_text_annotation_inner(&mut *env, handle, annot_id, text)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }

jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_deleteAnnotation -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, annot_id: jlong) |env| {
let _invalidate = InvalidateSearchIndex(handle);
match catch_unwind(AssertUnwindSafe(|| {
    delete_annotation(handle, page, annot_id)
})) {
    Ok(v) => Ok(v),
    Err(_) => {
        env.exception_clear();
        Ok(false)
    }
}
} }
