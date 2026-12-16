/// 3D-Speaker ERes2Net speaker embedder, as `:rewind` holds it. Handed to Kotlin as an opaque
/// `jlong`.
///
/// Owns the variable-length Vulkan trunk [`Reshaped<u32>`] (recording plans by fbank frame count
/// `T` while uploading only the 9.26 MB backbone `0..193`), the host-CPU [`eres2net::SpeakerHead`]
/// (`seg_1` linear projection after unbiased temporal statistics pooling), and the [`KaldiFbank`]
/// front end.
struct SpeakerEmbedderHandle {
    net: Reshaped<u32>,
    head: eres2net::SpeakerHead,
    fbank: KaldiFbank,
    feats: Vec<f32>,
}

fn eres2net_plan(offsets: &Offsets, frames: u32) -> Result<Plan, String> {
    eres2net::build(offsets, frames)
}

jni_direct! { /// Bring up 3D-Speaker ERes2Net from its bundled `.maml` asset. Returns 0 on failure.
///
/// The descriptor is an `AssetFileDescriptor`'s detached fd with its APK byte range
/// `(offset, length)`, requiring `noCompress += "maml"` in the hosting app. Native adopts and
/// closes the descriptor on both success and failure paths, so callers must not close it.
///
/// # Safety
///
/// Called only by the JVM, with a descriptor nothing else holds.
Java_com_vayunmathur_library_ml_MlNative_createSpeakerEmbedder -> jlong; (_class: JClass<'l>, fd: jint, offset: jlong, length: jlong) {
    if fd < 0 {
        log(&format!("speaker embedder is unavailable: descriptor {fd} is not open"));
        return 0;
    }
    // SAFETY: the caller detached the descriptor, so nothing else owns it, and `File` closes it
    // on drop including on every failure path below.
    let file = unsafe { File::from_raw_fd(fd) };
    match build_speaker_embedder(file, offset, length) {
        Ok(handle) => Box::into_raw(Box::new(handle)) as jlong,
        Err(e) => {
            log(&format!("speaker embedder is unavailable: {e}"));
            0
        }
    }
} }

fn build_speaker_embedder(
    file: File,
    offset: jlong,
    length: jlong,
) -> Result<SpeakerEmbedderHandle, String> {
    let (at, len) = match (u64::try_from(offset), u64::try_from(length)) {
        (Ok(at), Ok(len)) => (at, len),
        _ => return Err(format!("the speaker embedder graph spans {offset}+{length}")),
    };
    let weights = Streamed::open(file, at, len, graph::ERES2NET)?;
    if weights.len() != eres2net::TENSORS {
        return Err(format!(
            "speaker embedder has {} tensors, not {}",
            weights.len(),
            eres2net::TENSORS
        ));
    }
    let head = eres2net::SpeakerHead::from_reader(&weights.reader())?;
    let fbank = KaldiFbank::zipformer()?;
    // Upload only the backbone tensors (`0..193`), keeping the 3.93 MB host `seg_1` head out of
    // device memory. Every frame count `T` reads the exact same backbone tensor span.
    let net = Reshaped::windowed(
        context::shared()?,
        weights.offsets(),
        &weights,
        &[eres2net::DEFAULT_FRAMES],
        eres2net_plan,
    )?;
    Ok(SpeakerEmbedderHandle { net, head, fbank, feats: Vec::new() })
}

jni_fn! { /// Compute the 192-dim speaker embedding for 16 kHz mono float32 `pcm` (`[-1.0, 1.0]`),
/// or null on failure or when `pcm` is shorter than [`eres2net::MIN_SAMPLES`].
///
/// Clips longer than [`eres2net::MAX_SAMPLES`] (10 s) are truncated to their leading 10 s to bound
/// arena memory. Returns the raw unnormalised embedding (matching `sherpa-onnx`).
///
/// # Safety
///
/// `handle` must be `0` or a live value from `createSpeakerEmbedder` that has not been destroyed.
unsafe Java_com_vayunmathur_library_ml_MlNative_embedSpeaker -> jfloatArray; (_class: JClass<'l>, handle: jlong, pcm: JFloatArray<'l>) |env| {
    let null = std::ptr::null_mut();
    if handle == 0 {
        return Ok(null);
    }
    // SAFETY: the caller guarantees the handle came from `createSpeakerEmbedder` and is still live;
    // Kotlin serialises calls on one handle.
    let handle = unsafe { &mut *(handle as *mut SpeakerEmbedderHandle) };
    let emb = read_float_array(env, &pcm).and_then(|samples| run_speaker_embedder(handle, &samples));
    Ok(match emb.and_then(|values| new_float_array(env, &values)) {
        Ok(array) => array,
        Err(e) => {
            log(&format!("speaker embedder failed: {e}"));
            null
        }
    })
} }

fn run_speaker_embedder(
    handle: &mut SpeakerEmbedderHandle,
    pcm: &[f32],
) -> Result<Vec<f32>, String> {
    let capped = &pcm[..pcm.len().min(eres2net::MAX_SAMPLES)];
    if capped.len() < eres2net::MIN_SAMPLES {
        return Err(format!(
            "{} samples is shorter than the {} required for speaker embedding",
            capped.len(),
            eres2net::MIN_SAMPLES
        ));
    }
    handle.feats.clear();
    let frames = handle.fbank.extract(capped, &mut handle.feats);
    let count = u32::try_from(frames).map_err(|_| format!("{frames} fbank frames"))?;
    let input = eres2net::prepare_fbank(&handle.feats, frames)?;
    let out = handle.net.at(count)?.infer_raw_many(&[&input])?;
    let trunk = one_output(out)?;
    handle.head.stats_pool_and_project(&trunk, eres2net::out_frames(count) as usize)
}

// SAFETY: the caller guarantees this handle came from `createSpeakerEmbedder` and has not been
// destroyed. `Net`'s Drop waits for the device to go idle before freeing.
jni_destroy! { /// Free the ERes2Net speaker embedder's Vulkan trunk, host head and fbank state.
///
/// Exactly once per non-zero handle from `createSpeakerEmbedder`.
///
/// # Safety
///
/// `handle` must be a non-zero value from `createSpeakerEmbedder`, and must not be used again.
unsafe Java_com_vayunmathur_library_ml_MlNative_destroySpeakerEmbedder; (_class: JClass<'l>, handle: jlong): SpeakerEmbedderHandle }
