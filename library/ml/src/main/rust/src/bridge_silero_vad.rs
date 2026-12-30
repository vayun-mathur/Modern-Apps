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
    let Some(file) = adopt_fd(fd) else {
        log(&format!("silero_vad is unavailable: descriptor {fd}"));
        return 0;
    };
    let built = match (u64::try_from(offset), u64::try_from(length)) {
        (Ok(at), Ok(len)) => build_silero_vad(file, at, len),
        _ => Err("silero_vad span is not a valid offset and length".to_string()),
    };
    match built {
        Ok(vad) => SILERO_VAD_HANDLES.insert(vad),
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
Java_com_vayunmathur_library_ml_MlNative_sileroVadStep -> jni::sys::jfloat; (_class: JClass<'l>, handle: jlong, pcm: JFloatArray<'l>) |env| {
    if handle == 0 {
        return Ok(-1.0);
    }
    let samples = read_float_array(env, &pcm);
    let Some(result) = SILERO_VAD_HANDLES.with(handle, |vad| {
        samples.and_then(|samples| vad.step_frame(&samples))
    }) else {
        return Ok(-1.0);
    };
    match result {
        Ok(prob) => Ok(prob),
        Err(e) => {
            log(&format!("silero_vad step failed: {e}"));
            Ok(-1.0)
        }
    }
} }

jni_direct! { /// Reset Silero VAD v5's 64-sample audio context and LSTM `(h, c)` state.
Java_com_vayunmathur_library_ml_MlNative_resetSileroVad; (_class: JClass<'l>, handle: jlong) {
    SILERO_VAD_HANDLES.with(handle, |vad| vad.reset());
} }

jni_direct! { /// Free Silero VAD v5 weights and streaming state.
Java_com_vayunmathur_library_ml_MlNative_destroySileroVad; (_class: JClass<'l>, handle: jlong) {
    SILERO_VAD_HANDLES.remove(handle);
} }
