jni_fn! { /// `SupertonicSynthesizer`'s constructor. Returns 0 on failure, having logged why.
///
/// Six assets, in two kinds. The four `.maml` plans arrive as **file descriptors** with a byte
/// range each; the codepoint table and one voice's style file arrive as byte arrays, because they
/// are 128 KB and 25 KB and nothing is saved by streaming them.
///
/// The voice is separate from the plans and swappable through
/// [`Java_com_vayunmathur_library_ml_MlNative_setSupertonicVoice`], because it is 25 KB against
/// the plans' ~105 MB and re-uploading those to change voice would be absurd.
///
/// # Why the plans are descriptors and not arrays
///
/// A `ByteArray` path allocates the model **three times**: the Java `byte[]`, the `Vec<u8>`
/// [`Env::convert_byte_array`] hands back, and [`Weights::parse`]'s own copy of the data
/// section. At the size a bundled Supertonic comes to that is ~300 MB of transient heap for a
/// ~105 MB model, which is an out-of-memory kill on a low-RAM device rather than a slow load.
///
/// [`Streamed`] reads the header and table only — a few kilobytes — and the upload then pulls the
/// data section through a fixed-size staging buffer, so the peak is one chunk.
///
/// `fds`, `offsets` and `lengths` are parallel, in the order the four graphs are listed below:
/// duration predictor, text encoder, sampler, vocoder. An `AssetFileDescriptor` carries all three
/// because an asset is a *range of the APK* rather than a file of its own.
///
/// # Ownership
///
/// Each descriptor must be **detached** by the caller: this takes ownership and closes it, on the
/// failure paths as much as the successful one. `AssetManager.openFd` also requires the asset to be
/// stored uncompressed, which is what `noCompress += "maml"` is for.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env`, arrays it owns, and descriptors nothing else holds.
Java_com_vayunmathur_library_ml_MlNative_createSupertonic -> jlong; (_class: JClass<'l>, fds: JIntArray<'l>, offsets: JLongArray<'l>, lengths: JLongArray<'l>, indexer: JByteArray<'l>, style: JByteArray<'l>) |env| {
        Ok(match build_supertonic(env, &fds, &offsets, &lengths, &indexer, &style) {
            Ok(handle) => SUPERTONIC_HANDLES.insert(handle),
            Err(e) => {
                log(&format!("supertonic is unavailable: {e}"));
                0
            }
        })
    } }

/// The four `.maml` graphs, in the order `createSupertonic`'s parallel arrays list them.
const SUPERTONIC_GRAPHS: [u32; 4] =
    [graph::SUPERTONIC_DP, graph::SUPERTONIC_TTL, graph::SUPERTONIC_VE, graph::SUPERTONIC_VOC];

fn build_supertonic<'l>(
    env: &Env,
    fds: &JIntArray<'l>,
    offsets: &JLongArray<'l>,
    lengths: &JLongArray<'l>,
    indexer: &JByteArray<'l>,
    style: &JByteArray<'l>,
) -> Result<SupertonicHandle, String> {
    let count = SUPERTONIC_GRAPHS.len();
    // The descriptors first, and adopted into owning `File`s before anything else may fail. The
    // caller detached them, so a path that returns without wrapping one leaks it for the life of
    // the process — and one of the four is a descriptor onto the APK itself. Every check below the
    // adoption loop is therefore free to fail; nothing above it is.
    let opened = fds
        .len(env)
        .map_err(|e| format!("cannot size the descriptors: {e}"))?;
    let mut raw = vec![0i32; opened];
    fds.get_region(env, 0, &mut raw)
        .map_err(|e| format!("cannot read the descriptors: {e}"))?;
    let mut files = Vec::with_capacity(opened);
    let mut unopened = None;
    for &fd in &raw {
        match adopt_fd(fd) {
            Some(file) => files.push(file),
            // Recorded rather than returned on, so the descriptors after it are still adopted.
            None => unopened = unopened.or(Some(fd)),
        }
    }
    if let Some(fd) = unopened {
        return Err(format!("descriptor {fd} is not open"));
    }
    if opened != count {
        return Err(format!("{opened} descriptors for {count} graphs"));
    }

    let mut at = vec![0i64; count];
    let mut len = vec![0i64; count];
    for (what, length) in [
        ("asset offsets", offsets.len(env)),
        ("asset lengths", lengths.len(env)),
    ] {
        let length = length.map_err(|e| format!("cannot size the {what}: {e}"))?;
        if length != count {
            return Err(format!("{length} {what} for {count} graphs"));
        }
    }
    offsets
        .get_region(env, 0, &mut at)
        .map_err(|e| format!("cannot read the asset offsets: {e}"))?;
    lengths
        .get_region(env, 0, &mut len)
        .map_err(|e| format!("cannot read the asset lengths: {e}"))?;

    let mut streams = Vec::with_capacity(count);
    for (i, (file, graph_id)) in files.into_iter().zip(SUPERTONIC_GRAPHS).enumerate() {
        let (at, len) = (at.get(i).copied().unwrap_or(0), len.get(i).copied().unwrap_or(0));
        let (at, len) = match (u64::try_from(at), u64::try_from(len)) {
            (Ok(at), Ok(len)) => (at, len),
            _ => return Err(format!("graph {graph_id} spans {at}+{len}")),
        };
        streams.push(Streamed::open(file, at, len, graph_id)?);
    }
    let [duration_weights, text_weights, sampler_weights, vocoder_weights] =
        <[Streamed; 4]>::try_from(streams).map_err(|_| "four graphs were opened".to_string())?;

    let indexer = env
        .convert_byte_array(indexer)
        .map_err(|e| format!("cannot read the codepoint table: {e}"))?;
    if indexer.len() != supertonic::INDEXER_ENTRIES * 2 {
        return Err(format!("a codepoint table of {} bytes", indexer.len()));
    }
    let style =
        env.convert_byte_array(style).map_err(|e| format!("cannot read the style: {e}"))?;
    let voice = supertonic::Voice::read(&style)?;
    // The sampler's timestep shifts, rotary frequencies and folded style keys are all tensors in
    // its file that no shader ever reads, so they are read here rather than uploaded.
    let conditioning = supertonic::Conditioning::read(sampler_weights.reader())?;

    let device_at = std::time::Instant::now();
    let shared = context::shared()?;
    timing!("device {:.0} ms", device_at.elapsed().as_secs_f64() * 1000.0);
    let built = std::time::Instant::now();
    let duration_net = Reshaped::streamed(
        shared.clone(),
        duration_weights.offsets(),
        &duration_weights,
        SMALLEST,
        duration_plan,
    )?;
    timing!("dp net {:.0} ms", built.elapsed().as_secs_f64() * 1000.0);
    let built = std::time::Instant::now();
    let text_net =
        Reshaped::streamed(shared.clone(), text_weights.offsets(), &text_weights, SMALLEST, text_plan)?;
    timing!("ttl net {:.0} ms", built.elapsed().as_secs_f64() * 1000.0);
    let built = std::time::Instant::now();
    let sampler_net = Reshaped::streamed(
        shared.clone(),
        sampler_weights.offsets(),
        &sampler_weights,
        (SMALLEST, SMALLEST),
        sampler_plan,
    )?;
    timing!("ve net {:.0} ms", built.elapsed().as_secs_f64() * 1000.0);
    let built = std::time::Instant::now();
    let vocoder_net =
        Reshaped::streamed(shared, vocoder_weights.offsets(), &vocoder_weights, SMALLEST, vocoder_plan)?;
    timing!("voc net {:.0} ms", built.elapsed().as_secs_f64() * 1000.0);
    let handle = SupertonicHandle {
        duration: duration_net,
        text: text_net,
        sampler: sampler_net,
        vocoder: vocoder_net,
        conditioning,
        indexer,
        voice,
        rng: SplitMix { state: seed() },
    };
    // The four `Streamed` drop here, closing their descriptors: every byte they held is either in
    // device memory or in `conditioning`.
    Ok(handle)
}

jni_fn! { /// Point an existing handle at another voice. Returns false on failure, having logged why.
Java_com_vayunmathur_library_ml_MlNative_setSupertonicVoice -> bool; (_class: JClass<'l>, handle: jlong, style: JByteArray<'l>) |env| {
        let Some(ok) = SUPERTONIC_HANDLES.with(handle, |state| {
            let read = env
                .convert_byte_array(&style)
                .map_err(|e| format!("cannot read the voice: {e}"))
                .and_then(|bytes| supertonic::Voice::read(&bytes));
            match read {
                Ok(voice) => {
                    state.voice = voice;
                    true
                }
                Err(e) => {
                    log(&format!("cannot change voice: {e}"));
                    false
                }
            }
        }) else {
            return Ok(false);
        };
        Ok(ok)
    } }

jni_direct! { /// Free the four networks and everything beside them.
Java_com_vayunmathur_library_ml_MlNative_destroySupertonic; (_class: JClass<'l>, handle: jlong) {
    SUPERTONIC_HANDLES.remove(handle);
} }

jni_fn! { /// Synthesise `text` in `language` and return the waveform, or null on failure.
///
/// `text` must already be **NFKD**-decomposed. That is the Kotlin side's job, through
/// `java.text.Normalizer`, because the model has no precomposed accents and doing the
/// decomposition here would mean carrying Unicode tables in the APK — see
/// [`supertonic::to_ids`].
///
/// `language` is the ISO-639-1 code the model should read in, or `na` for one it does not list.
/// It is not a hint: Supertonic 3 is the multilingual model and was trained with the tag always
/// present, so a wrong or missing one produces fluent-sounding non-words rather than an error.
///
/// The samples are mono `-1..1` at 44,100 Hz. Two calls with the same text differ: flow matching
/// starts from a sampled latent, which it is meant to.
Java_com_vayunmathur_library_ml_MlNative_synthesizeSupertonic -> jfloatArray; (_class: JClass<'l>, handle: jlong, text: JString<'l>, language: JString<'l>) |env| {
        let null = std::ptr::null_mut();
        let words: String = match text.try_to_string(env) {
            Ok(found) => found,
            Err(e) => {
                log(&format!("cannot read the text: {e}"));
                return Ok(null);
            }
        };
        let code: String = match language.try_to_string(env) {
            Ok(found) => found,
            Err(e) => {
                log(&format!("cannot read the language: {e}"));
                return Ok(null);
            }
        };
        let Some(samples) = SUPERTONIC_HANDLES.with(handle, |state| {
            speak_supertonic(state, &words, &code)
        }) else {
            return Ok(null);
        };
        Ok(match samples {
            Ok(samples) => match new_float_array(env, &samples) {
                Ok(array) => array,
                Err(e) => {
                    log(&e);
                    null
                }
            },
            Err(e) => {
                log(&format!("synthesis failed: {e}"));
                null
            }
        })
    } }

/// The whole pipeline for one utterance.
fn speak_supertonic(
    state: &mut SupertonicHandle,
    text: &str,
    language: &str,
) -> Result<Vec<f32>, String> {
    let SupertonicHandle {
        duration,
        text: encoder,
        sampler,
        vocoder,
        conditioning,
        indexer,
        voice,
        rng,
    } = state;
    // `synthesise` draws the starting latent once, after the duration predictor has settled the
    // frame count, so the generator has to be reachable from a `Fn` rather than pre-drawn.
    let noise = std::cell::RefCell::new(rng);
    let mut nets = SupertonicNets {
        duration,
        text: encoder,
        sampler,
        vocoder,
        timing: Timing::default(),
    };
    let whole = std::time::Instant::now();
    let out =
        supertonic::synthesise(&mut nets, conditioning, indexer, voice, text, language, &|count| {
            noise.borrow_mut().normal(count)
        });
    let t = &nets.timing;
    timing!(
        "utterance {:.0} ms: reshape {:.0}, duration {:.0}, text {:.0}, sampler {:.0} over {} calls, vocoder {:.0}",
        whole.elapsed().as_secs_f64() * 1000.0,
        t.reshape,
        t.duration,
        t.text,
        t.sampler,
        t.sampler_calls,
        t.vocoder,
    );
    out
}

/// Copy a Java `int[]` of ARGB pixels into `into`, checking it against `width` x `height`.
fn read_pixels<'l>(
    env: &Env,
    pixels: &JIntArray<'l>,
    width: jint,
    height: jint,
    into: &mut Vec<i32>,
) -> Result<(), String> {
    let count = pixels.len(env).map_err(|e| format!("cannot size the pixel array: {e}"))?;
    let expected = (width as usize).checked_mul(height as usize);
    if expected != Some(count) {
        return Err(format!("{count} pixels for a {width}x{height} bitmap"));
    }
    into.resize(count, 0);
    pixels.get_region(env, 0, into).map_err(|e| format!("cannot read the pixel array: {e}"))
}

jni_direct! { /// The mask's width, so Kotlin does not have to know either network's input size.
Java_com_vayunmathur_library_ml_MlNative_maskWidth -> jint; (_class: JClass<'l>, handle: jlong) {
    HANDLES
        .with(handle, |state| state.net.output_size().map(|(width, _)| width as jint).unwrap_or(0))
        .unwrap_or(0)
} }

jni_direct! { /// The mask's height.
Java_com_vayunmathur_library_ml_MlNative_maskHeight -> jint; (_class: JClass<'l>, handle: jlong) {
    HANDLES
        .with(handle, |state| {
            state.net.output_size().map(|(_, height)| height as jint).unwrap_or(0)
        })
        .unwrap_or(0)
} }

jni_direct! { /// Free everything the handle owns, waiting for the GPU to go idle first.
///
/// When it is the last segmenter, the shared `VkDevice` goes away with it.
Java_com_vayunmathur_library_ml_MlNative_destroy; (_class: JClass<'l>, handle: jlong) {
    HANDLES.remove(handle);
} }

/// `[rows, columns]` to `[columns, rows]`.
///
/// For a host-side consumer of a channel-major tensor, which this runtime produces and most host
/// code wants position-major.
fn transpose(values: &[f32], rows: usize, columns: usize) -> Vec<f32> {
    let mut out = vec![0.0f32; values.len()];
    for row in 0..rows {
        for column in 0..columns {
            if let (Some(&from), Some(slot)) =
                (values.get(row * columns + column), out.get_mut(column * rows + row))
            {
                *slot = from;
            }
        }
    }
    out
}
