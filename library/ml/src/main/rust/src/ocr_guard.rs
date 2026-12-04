//! Lifetime and exclusion guard for every OCR handle (issue #944).
//!
//! The JNI contract used to rest entirely on the Kotlin caller serialising
//! `recognizeText`/`recognizeTextBuffer` against `destroyOcr`. That contract
//! was broken in practice (a non-suspend `close()` cannot take the coroutine
//! Mutex the recognise path holds), and `destroyOcr` then freed the handle
//! while a pass on `Dispatchers.Default` was still reading it — a heap
//! use-after-free, reported as an MTE tag-mismatch SIGSEGV inside
//! `recognizeText`. The guard makes the native side enforce the lifetime
//! itself, and it is a `Mutex`, not an `RwLock`: a recognise pass takes
//! `&mut OcrHandle` (its pixel `Vec` is resized in place and its two nets
//! are single-user), so two passes on one handle must never overlap either.
//! Passes and destruction all take the same exclusive lock, so a destroy can
//! only ever run between passes, never inside one, and passes are serialised
//! even if a caller bypasses the Kotlin serialisation. Poison-tolerant like
//! the rest of this bridge: a panicking pass must not wedge every later
//! destroy.
//!
//! Host-compiled (unlike the JNI bridge) so the exclusion contract is
//! covered by `cargo test` without a device.

/// The one lock every OCR recognise pass and every OCR destroy takes.
///
/// `allow(dead_code)`: only the Android-only JNI bridge uses this on
/// device builds; host builds compile it for its tests.
#[allow(dead_code)]
pub(crate) static OCR_LIFETIME: std::sync::Mutex<()> = std::sync::Mutex::new(());

/// [`OCR_LIFETIME`] held for one whole recognise pass, or for a destroy.
#[allow(dead_code)]
pub(crate) fn ocr_use_guard() -> std::sync::MutexGuard<'static, ()> {
    OCR_LIFETIME.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Regression test for issue #944: the guard a recognise pass holds
    /// must exclude everything else. With the previous `RwLock` read guard
    /// two passes on one handle could overlap and both take
    /// `&mut OcrHandle`, racing on its pixel `Vec` and nets — the same
    /// class of heap corruption MTE reports inside `recognizeText`.
    #[test]
    fn ocr_guard_excludes_a_second_holder() {
        let _guard = ocr_use_guard();
        assert!(
            OCR_LIFETIME.try_lock().is_err(),
            "a held OCR guard must exclude passes and destroys alike"
        );
    }

    #[test]
    fn ocr_guard_can_be_retaken_once_dropped() {
        drop(ocr_use_guard());
        let _guard = ocr_use_guard();
    }
}
