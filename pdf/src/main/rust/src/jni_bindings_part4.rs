
// ---------------------------------------------------------------------------
// Descriptor-based JNI entry points (#951). Kotlin passes its
// `ParcelFileDescriptor` and keeps ownership of (and closes) that original;
// native dups the descriptor on entry and the dup is owned by native and
// closed exactly once there (see `with_mapped_fd`).
// ---------------------------------------------------------------------------

/// Borrow the raw descriptor out of a `ParcelFileDescriptor` and dup it, so
/// the returned descriptor is owned solely by native while Kotlin keeps (and
/// closes) the original. `None` when the object carries no descriptor.
fn dup_pfd_fd<'local>(env: &mut Env<'local>, pfd: &jni::objects::JObject<'local>) -> Option<i32> {
    use std::os::unix::io::{FromRawFd, IntoRawFd};
    if pfd.is_null() {
        return None;
    }
    let raw = env
        .call_method(pfd, jni_str!("getFd"), jni::jni_sig!("()I"), &[])
        .ok()?
        .i()
        .ok()?;
    if raw < 0 {
        return None;
    }
    // SAFETY: `raw` stays owned by the Kotlin-side ParcelFileDescriptor,
    // which outlives this call; we only dup it and forget the borrow wrapper
    // so the original is never closed here. The dup is ours alone.
    let borrowed = unsafe { std::fs::File::from_raw_fd(raw) };
    let dup = borrowed.try_clone().ok()?;
    std::mem::forget(borrowed);
    Some(dup.into_raw_fd())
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
    let Some(fd) = dup_pfd_fd(env, &pfd) else {
        return 0;
    };
    open_document_fd(fd, pw.as_bytes()) as jlong
}

/// `PdfNative.openDocumentFd(ParcelFileDescriptor, String) -> long`: handle
/// (>0), 0 on plain failure, or a negative `FD_OPEN_*` classification.
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_pdf_util_PdfNative_openDocumentFd<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    fd: jni::objects::JObject<'local>,
    password: JString<'local>,
) -> jlong {
    env.with_env(|env| -> jni::errors::Result<jlong> {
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
    })
    .resolve::<jni::errors::LogErrorAndDefault>()
}

/// `PdfNative.pdfPasswordStateFd(ParcelFileDescriptor) -> int` (0 none, 1
/// needs pw, 2 unsupported).
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_pdf_util_PdfNative_pdfPasswordStateFd<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    fd: jni::objects::JObject<'local>,
) -> jint {
    env.with_env(|env| -> jni::errors::Result<jint> {
        match catch_unwind(AssertUnwindSafe(|| {
            dup_pfd_fd(&mut *env, &fd).map_or(0, pdf_password_state_fd)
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
    })
    .resolve::<jni::errors::LogErrorAndDefault>()
}

/// `PdfNative.appendPdfFd(long, ParcelFileDescriptor) -> int` (pages added).
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_pdf_util_PdfNative_appendPdfFd<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: jlong,
    fd: jni::objects::JObject<'local>,
) -> jint {
    env.with_env(|env| -> jni::errors::Result<jint> {
        let _invalidate = InvalidateSearchIndex(handle);
        match catch_unwind(AssertUnwindSafe(|| {
            dup_pfd_fd(&mut *env, &fd).map_or(0, |owned| append_pdf_fd(handle, owned))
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
    })
    .resolve::<jni::errors::LogErrorAndDefault>()
}
