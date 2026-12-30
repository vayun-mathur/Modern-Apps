
// ---------------------------------------------------------------------------
// Descriptor-based JNI entry points (#951). Kotlin passes its
// `ParcelFileDescriptor` and keeps ownership of (and closes) that original;
// native dups the descriptor on entry and the dup is owned by native and
// closed exactly once there (see `read_bounded_file`).
// ---------------------------------------------------------------------------

/// Duplicate a borrowed raw descriptor into an exclusively owned `File`.
/// Returns `None` for negative descriptors or if duplication fails; never
/// closes `raw`.
pub(crate) fn dup_raw_fd(raw: i32) -> Option<std::fs::File> {
    use std::os::fd::BorrowedFd;
    if raw < 0 {
        return None;
    }
    // SAFETY: `raw` stays owned by the caller (`ParcelFileDescriptor` on the
    // Kotlin side, which outlives this JNI call); `BorrowedFd` never closes
    // `raw`, and `try_clone_to_owned` produces a fresh descriptor (`F_DUPFD_CLOEXEC`)
    // owned solely by native.
    let borrowed = unsafe { BorrowedFd::borrow_raw(raw) };
    borrowed.try_clone_to_owned().ok().map(std::fs::File::from)
}

/// Borrow the raw descriptor out of a `ParcelFileDescriptor` and dup it into an
/// owned `File` while Kotlin keeps (and closes) the original.
fn dup_pfd_file<'local>(
    env: &mut Env<'local>,
    pfd: &jni::objects::JObject<'local>,
) -> Option<std::fs::File> {
    if pfd.is_null() {
        return None;
    }
    let raw = env
        .call_method(pfd, jni_str!("getFd"), jni::jni_sig!("()I"), &[])
        .ok()?
        .i()
        .ok()?;
    dup_raw_fd(raw)
}

fn open_document_fd_inner<'local>(
    env: &mut Env<'local>,
    pfd: jni::objects::JObject<'local>,
    password: JString<'local>,
) -> jlong {
    let pw = if password.is_null() {
        String::new()
    } else {
        match jstr_safe(env, &password) {
            Ok(s) => s,
            Err(e) => {
                throw_iae(env, &e);
                return 0;
            }
        }
    };
    let Some(file) = dup_pfd_file(env, &pfd) else {
        return 0;
    };
    open_document_file(file, pw.as_bytes()) as jlong
}

// `PdfNative.openDocumentFd(ParcelFileDescriptor, String) -> long`: handle
// (>0), 0 on plain failure, or a negative `FD_OPEN_*` classification.
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_openDocumentFd -> jlong; (_class: JClass<'l>, fd: jni::objects::JObject<'l>, password: JString<'l>) |env| {
    match catch_unwind(AssertUnwindSafe(|| {
        open_document_fd_inner(&mut *env, fd, password)
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            let _ = env.throw_new(
                jni_str!("java/lang/RuntimeException"),
                jni_str!("Native panic in openDocumentFd"),
            );
            Ok(0)
        }
    }
} }

// `PdfNative.pdfPasswordStateFd(ParcelFileDescriptor) -> int` (0 none, 1
// needs pw, 2 unsupported).
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_pdfPasswordStateFd -> jint; (_class: JClass<'l>, fd: jni::objects::JObject<'l>) |env| {
    match catch_unwind(AssertUnwindSafe(|| {
        dup_pfd_file(&mut *env, &fd).map_or(0, pdf_password_state_file)
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            let _ = env.throw_new(
                jni_str!("java/lang/RuntimeException"),
                jni_str!("Native panic in pdfPasswordStateFd"),
            );
            Ok(0)
        }
    }
} }

// `PdfNative.appendPdfFd(long, ParcelFileDescriptor) -> int` (pages added).
jni_fn! { Java_com_vayunmathur_pdf_util_PdfNative_appendPdfFd -> jint; (_class: JClass<'l>, handle: jlong, fd: jni::objects::JObject<'l>) |env| {
    let _invalidate = InvalidateSearchIndex(handle);
    match catch_unwind(AssertUnwindSafe(|| {
        dup_pfd_file(&mut *env, &fd).map_or(0, |owned| append_pdf_file(handle, owned))
    })) {
        Ok(v) => Ok(v),
        Err(_) => {
            env.exception_clear();
            let _ = env.throw_new(
                jni_str!("java/lang/RuntimeException"),
                jni_str!("Native panic in appendPdfFd"),
            );
            Ok(0)
        }
    }
} }
