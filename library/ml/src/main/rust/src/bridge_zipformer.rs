/// Expected tensor count in `zipformer_decoder.maml` (graph id 29).
const ZIPFORMER_DECODER_TENSORS: usize = 5;

/// Expected tensor count in `zipformer_joiner.maml` (graph id 30).
const ZIPFORMER_JOINER_TENSORS: usize = 3;

/// Streaming Zipformer en-20M, as `:rewind` holds it. Handed to Kotlin as an opaque `jlong`.
///
/// Holds the compiled Vulkan encoder [`Net`] and its 10-layer [`zipformer::EncoderState`]
/// streaming caches, plus the validated decoder and joiner [`Streamed`] `.maml` handles ready for
/// Stage D's host-CPU greedy transducer search.
struct ZipformerHandle {
    encoder: Net,
    state: zipformer::EncoderState,
    /// Retained for Stage D CPU decoder evaluation (`graph::ZIPFORMER_DECODER`).
    #[allow(dead_code)]
    decoder_weights: Streamed,
    /// Retained for Stage D CPU joiner evaluation (`graph::ZIPFORMER_JOINER`).
    #[allow(dead_code)]
    joiner_weights: Streamed,
}

jni_direct! { /// Bring up streaming Zipformer from its three bundled `.maml` assets. Returns 0 on failure.
///
/// Each descriptor is an `AssetFileDescriptor`'s detached fd with its APK byte range
/// `(offset, length)`, requiring `noCompress += "maml"` in the hosting app. Native adopts and
/// closes every non-negative descriptor on both success and failure paths.
///
/// # Safety
///
/// Called only by the JVM, with descriptors nothing else holds.
#[allow(clippy::too_many_arguments)] Java_com_vayunmathur_library_ml_MlNative_createZipformer -> jlong; (_class: JClass<'l>, encoder_fd: jint, encoder_offset: jlong, encoder_length: jlong, decoder_fd: jint, decoder_offset: jlong, decoder_length: jlong, joiner_fd: jint, joiner_offset: jlong, joiner_length: jlong) {
    // Adopt every non-negative descriptor before any early return so a missing or invalid peer
    // descriptor cannot leak the already-open ones for the life of the process.
    // SAFETY: the caller detached each non-negative descriptor, so nothing else owns it, and
    // `File` closes it on drop on every path.
    let enc_file = if encoder_fd >= 0 { Some(unsafe { File::from_raw_fd(encoder_fd) }) } else { None };
    let dec_file = if decoder_fd >= 0 { Some(unsafe { File::from_raw_fd(decoder_fd) }) } else { None };
    let join_file = if joiner_fd >= 0 { Some(unsafe { File::from_raw_fd(joiner_fd) }) } else { None };
    let (Some(enc_file), Some(dec_file), Some(join_file)) = (enc_file, dec_file, join_file) else {
        log(&format!(
            "zipformer is unavailable: descriptors {encoder_fd}, {decoder_fd}, {joiner_fd}"
        ));
        return 0;
    };
    let spans = (
        u64::try_from(encoder_offset),
        u64::try_from(encoder_length),
        u64::try_from(decoder_offset),
        u64::try_from(decoder_length),
        u64::try_from(joiner_offset),
        u64::try_from(joiner_length),
    );
    let built = match spans {
        (Ok(ea), Ok(el), Ok(da), Ok(dl), Ok(ja), Ok(jl)) => {
            build_zipformer(enc_file, ea, el, dec_file, da, dl, join_file, ja, jl)
        }
        _ => Err("a zipformer graph span is not a valid offset and length".to_string()),
    };
    match built {
        Ok(handle) => Box::into_raw(Box::new(handle)) as jlong,
        Err(e) => {
            log(&format!("zipformer is unavailable: {e}"));
            0
        }
    }
} }

#[allow(clippy::too_many_arguments)]
fn build_zipformer(
    encoder_file: File,
    encoder_at: u64,
    encoder_len: u64,
    decoder_file: File,
    decoder_at: u64,
    decoder_len: u64,
    joiner_file: File,
    joiner_at: u64,
    joiner_len: u64,
) -> Result<ZipformerHandle, String> {
    let encoder_weights =
        Streamed::open(encoder_file, encoder_at, encoder_len, graph::ZIPFORMER_ENCODER)?;
    if encoder_weights.len() != zipformer::ENCODER_TENSORS {
        return Err(format!(
            "encoder has {} tensors, not {}",
            encoder_weights.len(),
            zipformer::ENCODER_TENSORS
        ));
    }
    let decoder_weights =
        Streamed::open(decoder_file, decoder_at, decoder_len, graph::ZIPFORMER_DECODER)?;
    if decoder_weights.len() != ZIPFORMER_DECODER_TENSORS {
        return Err(format!(
            "decoder has {} tensors, not {ZIPFORMER_DECODER_TENSORS}",
            decoder_weights.len()
        ));
    }
    let joiner_weights =
        Streamed::open(joiner_file, joiner_at, joiner_len, graph::ZIPFORMER_JOINER)?;
    if joiner_weights.len() != ZIPFORMER_JOINER_TENSORS {
        return Err(format!(
            "joiner has {} tensors, not {ZIPFORMER_JOINER_TENSORS}",
            joiner_weights.len()
        ));
    }
    let scalars = zipformer::EncoderScalars::read(&encoder_weights.reader())?;
    let plan = zipformer::build(&encoder_weights.offsets(), &scalars)?;
    let encoder = Net::new(context::shared()?, plan, &encoder_weights, RESCALE_ONLY)?;
    Ok(ZipformerHandle {
        encoder,
        state: zipformer::EncoderState::new(),
        decoder_weights,
        joiner_weights,
    })
}

jni_fn! { /// Step streaming Zipformer over one `[39, 80]` fbank chunk and return emitted token ids,
/// or null on failure.
///
/// Runs the Vulkan encoder pass and advances the 10-layer streaming cache state. Returns an empty
/// array until Stage D's transducer decoder/joiner greedy search is wired over `encoder_out`.
///
/// # Safety
///
/// `handle` must be `0` or a live value from `createZipformer` that has not been destroyed.
unsafe Java_com_vayunmathur_library_ml_MlNative_transcribeZipformer -> jintArray; (_class: JClass<'l>, handle: jlong, fbank: JFloatArray<'l>) |env| {
    let null = std::ptr::null_mut();
    if handle == 0 {
        return Ok(null);
    }
    // SAFETY: the caller guarantees the handle came from `createZipformer` and is still live;
    // Kotlin serialises calls on one handle.
    let handle = unsafe { &mut *(handle as *mut ZipformerHandle) };
    let ids = match read_float_array(env, &fbank) {
        Ok(values) => run_zipformer(handle, &values),
        Err(e) => Err(e),
    };
    Ok(match ids.and_then(|ids| new_int_array(env, &ids)) {
        Ok(array) => array,
        Err(e) => {
            log(&format!("zipformer failed: {e}"));
            null
        }
    })
} }

fn run_zipformer(handle: &mut ZipformerHandle, fbank: &[f32]) -> Result<Vec<i32>, String> {
    let expected = zipformer::CHUNK_FRAMES * zipformer::FEATURE_DIM;
    if fbank.len() != expected {
        return Err(format!("{} fbank values, not {expected}", fbank.len()));
    }
    let outputs = {
        let inputs = handle.state.plan_inputs(fbank);
        handle.encoder.infer_raw_many(&inputs)?
    };
    handle.state.apply_outputs(&outputs)?;
    let _encoder_out = &outputs[0];
    // Stage D hooks greedy transducer decoding (decoder_weights + joiner_weights) over
    // `_encoder_out` (`[1, 8, 512]`) to emit non-blank token ids here.
    Ok(Vec::new())
}

// SAFETY: the caller guarantees this handle came from `createZipformer` and has not been
// destroyed. `Net`'s Drop waits for the device to go idle before freeing.
jni_destroy! { /// Free Zipformer's encoder net, streaming caches and retained decoder/joiner streams.
///
/// Exactly once per non-zero handle from `createZipformer`.
///
/// # Safety
///
/// `handle` must be a non-zero value from `createZipformer`, and must not be used again.
unsafe Java_com_vayunmathur_library_ml_MlNative_destroyZipformer; (_class: JClass<'l>, handle: jlong): ZipformerHandle }
