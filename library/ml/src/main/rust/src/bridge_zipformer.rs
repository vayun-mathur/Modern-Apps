/// Streaming Zipformer en-20M, as `:rewind` holds it. Handed to Kotlin as an opaque `jlong`.
///
/// Owns the compiled Vulkan encoder [`Net`] and its 10-layer [`zipformer::EncoderState`] caches,
/// the host-CPU Stage-D predictor ([`zipformer_post::ZipformerDecoder`]), transducer joiner
/// ([`zipformer_post::ZipformerJoiner`]), greedy search state ([`zipformer_post::GreedySearch`]),
/// and the streaming [`KaldiFbank`] front end feeding 39-frame chunks on a 32-frame hop.
struct ZipformerHandle {
    encoder: Net,
    state: zipformer::EncoderState,
    decoder: zipformer_post::ZipformerDecoder,
    joiner: zipformer_post::ZipformerJoiner,
    search: zipformer_post::GreedySearch,
    fbank: KaldiFbank,
    chunk_buf: Vec<f32>,
    has_audio: bool,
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
    if decoder_weights.len() != zipformer_post::DECODER_TENSORS {
        return Err(format!(
            "decoder has {} tensors, not {}",
            decoder_weights.len(),
            zipformer_post::DECODER_TENSORS
        ));
    }
    let joiner_weights =
        Streamed::open(joiner_file, joiner_at, joiner_len, graph::ZIPFORMER_JOINER)?;
    if joiner_weights.len() != zipformer_post::JOINER_TENSORS {
        return Err(format!(
            "joiner has {} tensors, not {}",
            joiner_weights.len(),
            zipformer_post::JOINER_TENSORS
        ));
    }
    let decoder = zipformer_post::ZipformerDecoder::from_reader(&decoder_weights.reader())?;
    let joiner = zipformer_post::ZipformerJoiner::from_reader(&joiner_weights.reader())?;
    let search = zipformer_post::GreedySearch::new(&decoder, 0.0)?;
    let fbank = KaldiFbank::zipformer()?;
    let scalars = zipformer::EncoderScalars::read(&encoder_weights.reader())?;
    let plan = zipformer::build(&encoder_weights.offsets(), &scalars)?;
    let encoder = Net::new(context::shared()?, plan, &encoder_weights, RESCALE_ONLY)?;
    Ok(ZipformerHandle {
        encoder,
        state: zipformer::EncoderState::new(),
        decoder,
        joiner,
        search,
        fbank,
        chunk_buf: Vec::with_capacity(zipformer::CHUNK_FRAMES * zipformer::FEATURE_DIM),
        has_audio: false,
    })
}

jni_fn! { /// Step streaming Zipformer over one `[39, 80]` fbank chunk and return emitted non-blank
/// token ids, or null on failure.
///
/// Runs the Vulkan encoder pass, feeds `encoder_out` (`[1, 8, 512]`) into Stage D's greedy
/// transducer decoder/joiner search, and advances the 10-layer streaming caches in place.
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

jni_fn! { /// Feed 16 kHz mono float32 PCM samples (`[-1.0, 1.0]`) into the streaming Kaldi fbank
/// extractor, step the encoder and greedy transducer search over every complete `[39, 80]`
/// chunk (32-frame hop), and return newly emitted non-blank token ids, or null on failure.
///
/// # Safety
///
/// `handle` must be `0` or a live value from `createZipformer` that has not been destroyed.
unsafe Java_com_vayunmathur_library_ml_MlNative_acceptZipformerPcm -> jintArray; (_class: JClass<'l>, handle: jlong, pcm: JFloatArray<'l>) |env| {
    let null = std::ptr::null_mut();
    if handle == 0 {
        return Ok(null);
    }
    // SAFETY: the caller guarantees the handle came from `createZipformer` and is still live;
    // Kotlin serialises calls on one handle.
    let handle = unsafe { &mut *(handle as *mut ZipformerHandle) };
    let ids = match read_float_array(env, &pcm) {
        Ok(samples) => accept_zipformer_pcm(handle, &samples),
        Err(e) => Err(e),
    };
    Ok(match ids.and_then(|ids| new_int_array(env, &ids)) {
        Ok(array) => array,
        Err(e) => {
            log(&format!("zipformer pcm failed: {e}"));
            null
        }
    })
} }

jni_fn! { /// Flush trailing frames at end-of-utterance with standard 0.66 s zero tail padding,
/// decode all remaining `[39, 80]` chunks, reset streaming fbank/encoder/decoder state for the
/// next utterance, and return newly emitted non-blank token ids, or null on failure.
///
/// # Safety
///
/// `handle` must be `0` or a live value from `createZipformer` that has not been destroyed.
unsafe Java_com_vayunmathur_library_ml_MlNative_finishZipformer -> jintArray; (_class: JClass<'l>, handle: jlong) |env| {
    let null = std::ptr::null_mut();
    if handle == 0 {
        return Ok(null);
    }
    // SAFETY: the caller guarantees the handle came from `createZipformer` and is still live;
    // Kotlin serialises calls on one handle.
    let handle = unsafe { &mut *(handle as *mut ZipformerHandle) };
    Ok(match finish_zipformer(handle).and_then(|ids| new_int_array(env, &ids)) {
        Ok(array) => array,
        Err(e) => {
            log(&format!("zipformer finish failed: {e}"));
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
    let emitted = handle.search.decode_chunk(&outputs[0], &handle.decoder, &handle.joiner)?;
    handle.state.apply_outputs(&outputs)?;
    Ok(emitted.into_iter().map(|id| id as i32).collect())
}

fn drain_zipformer_chunks(handle: &mut ZipformerHandle) -> Result<Vec<i32>, String> {
    let mut emitted = Vec::new();
    let mut chunk = std::mem::take(&mut handle.chunk_buf);
    while handle.fbank.pop_chunk(&mut chunk) {
        match run_zipformer(handle, &chunk) {
            Ok(ids) => emitted.extend(ids),
            Err(e) => {
                handle.chunk_buf = chunk;
                return Err(e);
            }
        }
    }
    handle.chunk_buf = chunk;
    Ok(emitted)
}

fn accept_zipformer_pcm(handle: &mut ZipformerHandle, pcm: &[f32]) -> Result<Vec<i32>, String> {
    if pcm.is_empty() {
        return Ok(Vec::new());
    }
    handle.has_audio = true;
    handle.fbank.accept_waveform(pcm);
    drain_zipformer_chunks(handle)
}

fn finish_zipformer(handle: &mut ZipformerHandle) -> Result<Vec<i32>, String> {
    let emitted = if handle.has_audio {
        handle.fbank.finish_with_tail_pad(kaldi_fbank::DEFAULT_TAIL_PAD_SAMPLES);
        drain_zipformer_chunks(handle)
    } else {
        Ok(Vec::new())
    };
    handle.fbank.reset();
    handle.state = zipformer::EncoderState::new();
    handle.has_audio = false;
    let reset = handle.search.reset(&handle.decoder);
    let ids = emitted?;
    reset?;
    Ok(ids)
}

// SAFETY: the caller guarantees this handle came from `createZipformer` and has not been
// destroyed. `Net`'s Drop waits for the device to go idle before freeing.
jni_destroy! { /// Free Zipformer's encoder net, streaming caches, fbank extractor and transducer state.
///
/// Exactly once per non-zero handle from `createZipformer`.
///
/// # Safety
///
/// `handle` must be a non-zero value from `createZipformer`, and must not be used again.
unsafe Java_com_vayunmathur_library_ml_MlNative_destroyZipformer; (_class: JClass<'l>, handle: jlong): ZipformerHandle }
