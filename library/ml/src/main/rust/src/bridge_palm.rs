// JNI entry points for MediaPipe `palm_detection_full` (`PalmDetector` in `:library:ml`),
// included from `bridge.rs`.

jni_fn! { /// `PalmDetector`'s constructor: MediaPipe palm_detection_full at 192x192. Returns 0 on failure.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env` and a `weights` array it owns.
Java_com_vayunmathur_library_ml_MlNative_createPalmDetector -> jlong; (_class: JClass<'l>, weights: JByteArray<'l>) |env| {
    Ok(open(env, weights, graph::PALM_DETECTION, "palm_detection"))
} }

jni_fn! { /// Detect palms in `pixels` (`width` x `height`, upright ARGB_8888) and return them
/// flattened (`post::palm::FLOATS_PER_PALM` = 12 floats per palm).
///
/// Returns null on failure or on an invalid/zero handle. An empty array means no palms.
Java_com_vayunmathur_library_ml_MlNative_detectPalms -> jfloatArray; (_class: JClass<'l>, handle: jlong, pixels: JIntArray<'l>, width: jint, height: jint) |env| {
    let null = std::ptr::null_mut();
    if handle == 0 || width <= 0 || height <= 0 {
        return Ok(null);
    }
    let Some(result) = HANDLES.with(handle, |state| {
        if let Err(e) = read_pixels(env, &pixels, width, height, &mut state.pixels) {
            log(&e);
            return None;
        }
        match detect_palms(state, width as u32, height as u32) {
            Ok(flat) => Some(flat),
            Err(e) => {
                log(&format!("palm detection failed: {e}"));
                None
            }
        }
    }) else {
        return Ok(null);
    };
    let Some(flat) = result else {
        return Ok(null);
    };
    Ok(match new_float_array(env, &flat) {
        Ok(array) => array,
        Err(e) => {
            log(&format!("cannot return palm detections: {e}"));
            null
        }
    })
} }

fn detect_palms(state: &mut Handle, width: u32, height: u32) -> Result<Vec<f32>, String> {
    let fit = Letterbox::square(width, height, crate::nets::palm_detector::SIZE)?;
    let maps = state.net.infer_letterboxed(&state.pixels, width, height, &fit)?;
    let mut palms = crate::post::palm::decode_and_suppress(
        &maps,
        &fit,
        width,
        height,
        crate::post::palm::DEFAULT_MIN_SCORE,
    )?;
    for palm in &mut palms {
        crate::post::palm_verify::verify_open_palm(&state.pixels, width, height, palm);
    }
    Ok(crate::post::palm::flatten(&palms))
}
