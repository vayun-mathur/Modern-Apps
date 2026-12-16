// Silero VAD v5 (16 kHz, 512-sample frame, LSTM state) on the host CPU.
//
// Loaded from `silero_vad_v5.maml` (graph id 32) without touching Vulkan: the file descriptor is
// adopted, parsed, copied into ~1.2 MB of f32 weights, and closed before returning.
jni_direct! { /// Bring up Silero VAD v5 from its bundled `.maml` asset. Returns 0 on failure.
///
/// `fd` is an `AssetFileDescriptor`'s detached descriptor with its APK byte range
/// `(offset, length)`, requiring `noCompress += "maml"` in the hosting app. Native adopts and
/// closes any non-negative descriptor on both success and failure paths.
///
/// # Safety
///
/// Called only by the JVM, with a descriptor nothing else holds.
Java_com_vayunmathur_library_ml_MlNative_createSileroVad -> jlong; (_class: JClass<'l>, fd: jint, offset: jlong, length: jlong) {
    if fd < 0 {
        log(&format!("silero_vad is unavailable: descriptor {fd}"));
        return 0;
    }
    // SAFETY: the caller detached `fd`, so nothing else owns it; `File` closes it on drop.
    let file = unsafe { File::from_raw_fd(fd) };
    let built = match (u64::try_from(offset), u64::try_from(length)) {
        (Ok(at), Ok(len)) => build_silero_vad(file, at, len),
        _ => Err("silero_vad span is not a valid offset and length".to_string()),
    };
    match built {
        Ok(vad) => Box::into_raw(Box::new(vad)) as jlong,
        Err(e) => {
            log(&format!("silero_vad is unavailable: {e}"));
            0
        }
    }
} }

fn build_silero_vad(file: File, at: u64, len: u64) -> Result<silero_vad::SileroVad, String> {
    let weights = Streamed::open(file, at, len, graph::SILERO_VAD_V5)?;
    if weights.len() != silero_vad::TENSORS {
        return Err(format!(
            "silero_vad has {} tensors, not {}",
            weights.len(),
            silero_vad::TENSORS
        ));
    }
    silero_vad::SileroVad::from_reader(&weights.reader())
}

jni_fn! { /// Step Silero VAD v5 over one 512-sample 16 kHz mono float32 frame and return speech
/// probability in `[0.0, 1.0]`, or `-1.0` on failure / invalid handle / wrong frame length.
///
/// # Safety
///
/// `handle` must be `0` or a live value from `createSileroVad`, serialised by Kotlin.
unsafe Java_com_vayunmathur_library_ml_MlNative_sileroVadStep -> jni::sys::jfloat; (_class: JClass<'l>, handle: jlong, pcm: JFloatArray<'l>) |env| {
    if handle == 0 {
        return Ok(-1.0);
    }
    // SAFETY: the caller guarantees `handle` came from `createSileroVad` and is live.
    let vad = unsafe { &mut *(handle as *mut silero_vad::SileroVad) };
    match read_float_array(env, &pcm).and_then(|samples| vad.step_frame(&samples)) {
        Ok(prob) => Ok(prob),
        Err(e) => {
            log(&format!("silero_vad step failed: {e}"));
            Ok(-1.0)
        }
    }
} }

jni_direct! { /// Reset Silero VAD v5's 64-sample audio context and LSTM `(h, c)` state.
///
/// # Safety
///
/// `handle` must be `0` or a live value from `createSileroVad`, serialised by Kotlin.
unsafe Java_com_vayunmathur_library_ml_MlNative_resetSileroVad; (_class: JClass<'l>, handle: jlong) {
    if handle == 0 {
        return;
    }
    // SAFETY: the caller guarantees `handle` came from `createSileroVad` and is live.
    unsafe { &mut *(handle as *mut silero_vad::SileroVad) }.reset();
} }

// SAFETY: the caller guarantees this handle came from `createSileroVad` and has not been destroyed.
jni_destroy! { /// Free Silero VAD v5 weights and streaming state.
///
/// Exactly once per non-zero handle from `createSileroVad`.
///
/// # Safety
///
/// `handle` must be a non-zero value from `createSileroVad`, and must not be used again.
unsafe Java_com_vayunmathur_library_ml_MlNative_destroySileroVad; (_class: JClass<'l>, handle: jlong): silero_vad::SileroVad }
