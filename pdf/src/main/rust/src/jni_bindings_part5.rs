// JNI bindings for direct in-place baked PDF content-stream editing.

fn edit_page_text_inner<'local>(
    env: &mut Env<'local>,
    handle: jlong,
    page: jint,
    obj_idx: jint,
    new_text: JString<'local>,
    style: (jfloat, jint),
    delta: (jfloat, jfloat),
) -> jboolean {
    let (font_size, argb) = style;
    let (dx, dy) = delta;
    let Ok(page_u) = usize::try_from(page) else {
        return false;
    };
    let Ok(obj_u) = usize::try_from(obj_idx) else {
        return false;
    };
    let text = match jstr_safe(env, &new_text) {
        Ok(s) => s,
        Err(e) => {
            throw_iae(env, &e);
            return false;
        }
    };
    crate::page_content_edit::edit_page_text(
        handle,
        page_u,
        obj_u,
        &text,
        font_size,
        argb as u32,
        dx,
        dy,
    )
}

fn replace_page_image_inner<'local>(
    env: &mut Env<'local>,
    handle: jlong,
    page: jint,
    obj_idx: jint,
    img_w: jint,
    img_h: jint,
    jpeg: JByteArray<'local>,
) -> jboolean {
    let (Ok(page_u), Ok(obj_u), Ok(w_u), Ok(h_u)) = (
        usize::try_from(page),
        usize::try_from(obj_idx),
        u32::try_from(img_w),
        u32::try_from(img_h),
    ) else {
        return false;
    };
    if jpeg.is_null() {
        throw_iae(env, "jpeg is null");
        return false;
    }
    let len = jpeg.len(env).unwrap_or(0);
    if len > MAX_JAVA_BYTE_ARRAY_BYTES {
        throw_oom(env, "Image too large (>200MB)");
        return false;
    }
    let bytes = match env.convert_byte_array(&jpeg) {
        Ok(b) => b,
        Err(_) => {
            env.exception_clear();
            return false;
        }
    };
    crate::page_content_edit::replace_page_image(handle, page_u, obj_u, w_u, h_u, &bytes)
}

fn restore_page_content_inner<'local>(
    env: &mut Env<'local>,
    handle: jlong,
    page: jint,
    snapshot: JByteArray<'local>,
) -> jboolean {
    let Ok(page_u) = usize::try_from(page) else {
        return false;
    };
    if snapshot.is_null() {
        throw_iae(env, "snapshot is null");
        return false;
    }
    let len = snapshot.len(env).unwrap_or(0);
    if len > MAX_JAVA_BYTE_ARRAY_BYTES {
        throw_oom(env, "Snapshot too large (>200MB)");
        return false;
    }
    let bytes = match env.convert_byte_array(&snapshot) {
        Ok(b) => b,
        Err(_) => {
            env.exception_clear();
            return false;
        }
    };
    crate::page_content_edit::restore_page_content(handle, page_u, &bytes)
}

// `PdfNative.listPageObjects(long, int) -> byte[]`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_listPageObjects -> jbyteArray; (_class: JClass<'l>, handle: jlong, page: jint) |env| {
    match catch_unwind(AssertUnwindSafe(|| {
        list_data_inner(&mut *env, || crate::page_content_edit::list_page_objects_wire(handle, page))
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(std::ptr::null_mut())
        }
    }
} }

// `PdfNative.editPageText(long, int, int, String, float, int, float, float) -> boolean`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_editPageText -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, obj_idx: jint, new_text: JString<'l>, font_size: jfloat, argb: jint, dx: jfloat, dy: jfloat) |env| {
    let _invalidate = InvalidateSearchIndex(handle);
    match catch_unwind(AssertUnwindSafe(|| {
        edit_page_text_inner(&mut *env, handle, page, obj_idx, new_text, (font_size, argb), (dx, dy))
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(false)
        }
    }
} }

// `PdfNative.transformPageObject(long, int, int, float, float, float, float, float) -> boolean`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_transformPageObject -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, obj_idx: jint, dx: jfloat, dy: jfloat, scale_x: jfloat, scale_y: jfloat, rotate_deg: jfloat) |env| {
    let _invalidate = InvalidateSearchIndex(handle);
    match catch_unwind(AssertUnwindSafe(|| {
        let (Ok(p), Ok(o)) = (usize::try_from(page), usize::try_from(obj_idx)) else {
            return false;
        };
        crate::page_content_edit::transform_page_object(handle, p, o, dx, dy, scale_x, scale_y, rotate_deg)
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(false)
        }
    }
} }

// `PdfNative.replacePageImage(long, int, int, int, int, byte[]) -> boolean`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_replacePageImage -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, obj_idx: jint, img_w: jint, img_h: jint, jpeg: JByteArray<'l>) |env| {
    let _invalidate = InvalidateSearchIndex(handle);
    match catch_unwind(AssertUnwindSafe(|| {
        replace_page_image_inner(&mut *env, handle, page, obj_idx, img_w, img_h, jpeg)
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(false)
        }
    }
} }

// `PdfNative.recolorPagePath(long, int, int, int, int, float) -> boolean`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_recolorPagePath -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, obj_idx: jint, fill_argb: jint, stroke_argb: jint, line_width: jfloat) |env| {
    let _invalidate = InvalidateSearchIndex(handle);
    match catch_unwind(AssertUnwindSafe(|| {
        let (Ok(p), Ok(o)) = (usize::try_from(page), usize::try_from(obj_idx)) else {
            return false;
        };
        crate::page_content_edit::recolor_page_path(handle, p, o, fill_argb as u32, stroke_argb as u32, line_width)
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(false)
        }
    }
} }

// `PdfNative.deletePageObject(long, int, int) -> boolean`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_deletePageObject -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, obj_idx: jint) |env| {
    let _invalidate = InvalidateSearchIndex(handle);
    match catch_unwind(AssertUnwindSafe(|| {
        let (Ok(p), Ok(o)) = (usize::try_from(page), usize::try_from(obj_idx)) else {
            return false;
        };
        crate::page_content_edit::delete_page_object(handle, p, o)
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(false)
        }
    }
} }

// `PdfNative.snapshotPageContent(long, int) -> byte[]`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_snapshotPageContent -> jbyteArray; (_class: JClass<'l>, handle: jlong, page: jint) |env| {
    match catch_unwind(AssertUnwindSafe(|| {
        list_data_inner(&mut *env, || {
            let p = usize::try_from(page).ok()?;
            crate::page_content_edit::snapshot_page_content(handle, p)
        })
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(std::ptr::null_mut())
        }
    }
} }

// `PdfNative.restorePageContent(long, int, byte[]) -> boolean`
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_restorePageContent -> jboolean; (_class: JClass<'l>, handle: jlong, page: jint, snapshot: JByteArray<'l>) |env| {
    let _invalidate = InvalidateSearchIndex(handle);
    match catch_unwind(AssertUnwindSafe(|| {
        restore_page_content_inner(&mut *env, handle, page, snapshot)
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            Ok(false)
        }
    }
} }
