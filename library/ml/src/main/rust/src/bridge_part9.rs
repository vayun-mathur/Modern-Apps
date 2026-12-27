/// Gemma 4's audio tower, which is its own `.maml` and its own graph id.
///
/// Separate from [`Gemma4Handle`] for the reason the vision tower is: optional, separately
/// downloaded, and a failure here leaves the assistant answering without sound rather than not
/// answering.
///
/// # This one owns a front end, which the vision tower did not
///
/// The vision tower takes patches Kotlin already produced. This takes a **waveform**, and the
/// log-mel spectrogram between the two is [`crate::logmel`] - reference-verified, and until now
/// with no caller. It lives in the handle rather than being built per call because it holds the
/// Hann window, the 128-channel filter bank and the transform's twiddle tables, none of which
/// depend on the clip.
struct Gemma4AudioHandle {
    net: Reshaped<gemma4_audio::Mode>,
    /// The log-mel front end. Stateful only in its scratch buffers; one clip at a time.
    mel: crate::logmel::LogMel,
}

fn gemma4_audio_plan(offsets: &Offsets, mode: gemma4_audio::Mode) -> Result<Plan, String> {
    gemma4_audio::build(offsets, mode)
}

jni_direct! { /// Bring up the audio tower from its `.maml`. Returns 0 on failure, having logged why.
///
/// # Safety
///
/// Called only by the JVM, with a descriptor the caller detached and nothing else holds.
Java_com_vayunmathur_library_ml_MlNative_createGemma4Audio -> jlong; (_class: JClass<'l>, fd: jint, offset: jlong, length: jlong) {
    if fd < 0 {
        log(&format!("the gemma4 audio tower is unavailable: descriptor {fd} is not open"));
        return 0;
    }
    // SAFETY: the caller detached the descriptor, so nothing else owns it, and `File` closes it
    // on drop including on every failure path below.
    let file = unsafe { File::from_raw_fd(fd) };
    match build_gemma4_audio(file, offset, length) {
        Ok(handle) => Box::into_raw(Box::new(handle)) as jlong,
        Err(e) => {
            log(&format!("the gemma4 audio tower is unavailable: {e}"));
            0
        }
    }
} }

fn build_gemma4_audio(file: File, offset: jlong, length: jlong) -> Result<Gemma4AudioHandle, String> {
    let (at, len) = match (u64::try_from(offset), u64::try_from(length)) {
        (Ok(at), Ok(len)) => (at, len),
        _ => return Err(format!("the graph spans {offset}+{length}")),
    };
    let weights = Streamed::open(file, at, len, graph::GEMMA4_AUDIO)?;
    if weights.len() != gemma4_audio::TENSORS {
        return Err(format!("a file of {} tensors, not {}", weights.len(), gemma4_audio::TENSORS));
    }
    // Recorded at the cap. `at` re-records per clip length, and unlike the vision tower's grid
    // there is only one axis to vary, so most conversations settle on a handful of lengths.
    // Recording at the longest means the first short clip re-records downward rather than the
    // arena having to grow.
    let longest = crate::logmel::frame_count(gemma4_audio::MAX_SAMPLES) as u32;
    let net = Reshaped::streamed(
        context::shared()?,
        weights.offsets(),
        &weights,
        gemma4_audio::Mode::Clip { frames: longest },
        gemma4_audio_plan,
    )?;
    Ok(Gemma4AudioHandle { net, mel: crate::logmel::LogMel::new() })
}

jni_fn! { /// Encode one clip into soft tokens: `[n, 1536]` flattened, or null.
///
/// `samples` is **16 kHz mono** in roughly `-1.0..1.0`. The front end has no gain of its own, so
/// the scale it arrives in is the scale the tower sees. The result goes straight to
/// `pushSoftGemma4`, unscaled, for the reason the vision tower's does.
///
/// # What this does to the waveform, and what it deliberately does not
///
/// Truncates to [`gemma4_audio::MAX_SAMPLES`] - thirty seconds, the reference's own cap and what
/// makes the token count bounded. It does **not** pad to a multiple of 128 samples. The reference
/// does, so a batch stacks, and then spends a validity mask through the whole tower undoing it;
/// this runtime records a plan per frame count and passes the clip at its true length. Measured
/// bit-identical against the export over 68 configurations. See `nets::gemma4_audio::prepare`.
///
/// # Safety
///
/// Called only by the JVM, with a live handle from `createGemma4Audio`.
unsafe Java_com_vayunmathur_library_ml_MlNative_encodeAudioGemma4 -> jfloatArray; (_class: JClass<'l>, handle: jlong, samples: JFloatArray<'l>) |env| {
        let null = std::ptr::null_mut();
        if handle == 0 {
            return Ok(null);
        }
        // SAFETY: the caller guarantees the handle came from `createGemma4Audio` and is still live.
        // `&mut` because a new clip length re-records the net, and Kotlin serialises calls.
        let handle = unsafe { &mut *(handle as *mut Gemma4AudioHandle) };
        let encoded = read_float_array(env, &samples)
            .and_then(|waveform| run_gemma4_audio(handle, &waveform));
        Ok(match encoded.and_then(|values| new_float_array(env, &values)) {
            Ok(array) => array,
            Err(e) => {
                log(&format!("the gemma4 audio tower failed: {e}"));
                null
            }
        })
    } }

fn run_gemma4_audio(handle: &mut Gemma4AudioHandle, waveform: &[f32]) -> Result<Vec<f32>, String> {
    // The cap is the reference's, and it is what bounds the arena at 49.8 MiB. Truncating here
    // rather than refusing is deliberate: a caller who hands over a minute of audio wants the
    // first thirty seconds encoded, not an error.
    let capped = &waveform[..waveform.len().min(gemma4_audio::MAX_SAMPLES)];
    let frames = crate::logmel::frame_count(capped.len());
    let count = u32::try_from(frames).map_err(|_| format!("{frames} mel frames"))?;
    let tokens = gemma4_audio::tokens(count);
    if tokens < gemma4_audio::MIN_TOKENS {
        return Err(format!(
            "{} samples is {frames} mel frames and {tokens} soft tokens, under the {} the \
             attention band needs - about {} ms of audio",
            capped.len(),
            gemma4_audio::MIN_TOKENS,
            capped.len() * 1000 / crate::logmel::SAMPLE_RATE as usize
        ));
    }

    let mut mel = Vec::new();
    let produced = handle.mel.spectrogram(capped, &mut mel);
    if produced != frames {
        return Err(format!("the front end made {produced} frames, not {frames}"));
    }
    let input = gemma4_audio::prepare(&mel, count)?;
    let out = handle
        .net
        .at(gemma4_audio::Mode::Clip { frames: count })?
        .infer_raw_many(&[&input])?;
    let features = one_output(out)?;
    let width = gemma4_audio::OUT_DIM as usize;
    let rows = tokens as usize;
    if features.len() != rows * width {
        return Err(format!("{} values, not {}", features.len(), rows * width));
    }
    // The plan writes `[1536, 1, tokens]`; the decoder reads one soft token at a time, so this
    // hands back `[tokens, 1536]`.
    Ok(transpose(&features, width, rows))
}

// SAFETY: the caller guarantees this runs once, after every other call on the handle.
jni_destroy! { /// Release the audio tower.
///
/// # Safety
///
/// Called only by the JVM, once, with a handle from `createGemma4Audio` that nothing else uses.
unsafe Java_com_vayunmathur_library_ml_MlNative_destroyGemma4Audio; (_class: JClass<'l>, handle: jlong): Gemma4AudioHandle }

jni_fn! { /// Feed one token and return its `k` most likely next tokens as `[logit, id, logit, id, ...]`,
/// highest first, ties by lower id - the order a stable descending sort of the full logits gives,
/// so sampling from these candidates draws exactly what sampling the full array would whenever
/// `top_k <= k`. 2k floats cross the boundary instead of 262,144. Null on failure.
///
/// # Safety
///
/// Called only by the JVM, with a live handle from `createGemma4`.
unsafe Java_com_vayunmathur_library_ml_MlNative_topKGemma4 -> jfloatArray; (_class: JClass<'l>, handle: jlong, token: jint, k: jint) |env| {
        if handle == 0 {
            return Ok(std::ptr::null_mut());
        }
        // SAFETY: the caller guarantees the handle came from `createGemma4` and is still live.
        let handle = unsafe { &mut *(handle as *mut Gemma4Handle) };
        let (Ok(token), Ok(k)) = (u32::try_from(token), usize::try_from(k)) else {
            log(&format!("gemma4 top-k was given token {token}, k {k}"));
            return Ok(std::ptr::null_mut());
        };
        if token >= handle.cfg.vocab || k == 0 {
            log(&format!("gemma4 top-k was given token {token}, k {k}"));
            return Ok(std::ptr::null_mut());
        }
        let picked = handle.step_top_k(token, k);
        Ok(match picked {
            Ok(pairs) => match new_float_array(env, &pairs) {
                Ok(array) => array,
                Err(e) => {
                    log(&format!("gemma4 cannot return its candidates: {e}"));
                    std::ptr::null_mut()
                }
            },
            Err(e) => {
                handle.record_decode_error(&e);
                log(&format!("gemma4 top-k step failed: {e}"));
                std::ptr::null_mut()
            }
        })
    } }

/// Decode `(lo, hi)` fp16 token-id lanes, rejecting non-finite or out-of-range values.
fn decode_token_id(lo: f32, hi: f32, vocab: u32) -> Result<u32, String> {
    if !lo.is_finite() || !hi.is_finite() || lo < 0.0 || hi < 0.0 || lo >= 2048.0 || hi >= 2048.0 {
        return Err(format!("invalid greedy id lanes ({lo}, {hi})"));
    }
    let id = (hi as u32) * 2048 + (lo as u32);
    if id >= vocab {
        return Err(format!("the greedy id {id} is past the {vocab}-entry vocabulary"));
    }
    Ok(id)
}

/// The `k` largest of `logits` as `[logit, id, ...]`, descending, ties by lower id. Ids are below
/// 2^24, so they are exact as `f32`.
fn top_k_pairs(logits: &[f32], k: usize) -> Vec<f32> {
    if k == 0 || logits.is_empty() {
        return Vec::new();
    }
    let order = |a: &u32, b: &u32| logits[*b as usize].total_cmp(&logits[*a as usize]).then(a.cmp(b));
    let mut ids: Vec<u32> =
        (0..logits.len() as u32).filter(|&i| !logits[i as usize].is_nan()).collect();
    let k = k.min(ids.len());
    if k == 0 {
        return Vec::new();
    }
    if k < ids.len() {
        ids.select_nth_unstable_by(k - 1, order);
        ids.truncate(k);
    }
    ids.sort_unstable_by(order);
    ids.iter().flat_map(|&id| [logits[id as usize], id as f32]).collect()
}

/// Parse `[raw_logit, lo, hi] x k` triples from `HeadOut::TopK` into `[softcapped_logit, id, ...]`.
#[cfg(test)]
fn parse_top_k_triples(triples: &[f32], k: usize, vocab: u32) -> Vec<f32> {
    parse_top_k_triples_capped(triples, k, vocab, gemma4::LOGIT_CAP)
}

fn parse_top_k_triples_capped(triples: &[f32], k: usize, vocab: u32, logit_cap: f32) -> Vec<f32> {
    let mut pairs = Vec::with_capacity(k * 2);
    for triple in triples.chunks_exact(3).take(k) {
        if !triple[0].is_finite() {
            break;
        }
        let Ok(id) = decode_token_id(triple[1], triple[2], vocab) else {
            break;
        };
        let capped = if logit_cap > 0.0 { logit_cap * (triple[0] / logit_cap).tanh() } else { triple[0] };
        pairs.push(capped);
        pairs.push(id as f32);
    }
    pairs
}

#[cfg(test)]
mod top_k_tests {
    #[test]
    fn candidates_come_highest_first_with_ties_by_lower_id() {
        let logits = [0.5, 2.0, -1.0, 2.0, 1.5, 0.5];
        assert_eq!(super::top_k_pairs(&logits, 4), vec![2.0, 1.0, 2.0, 3.0, 1.5, 4.0, 0.5, 0.0]);
        assert_eq!(super::top_k_pairs(&logits, 9).len(), 12, "k past the vocabulary keeps all");
        assert!(super::top_k_pairs(&logits, 0).is_empty(), "k == 0 returns empty without panic");
        let with_nan = [f32::NAN, 1.0, f32::NAN, 3.0];
        assert_eq!(super::top_k_pairs(&with_nan, 2), vec![3.0, 3.0, 1.0, 1.0]);
    }

    #[test]
    fn parse_top_k_triples_stops_on_non_finite_or_invalid_id() {
        let valid = [10.0, 7.0, 1.0, f32::NAN, 1.0, 0.0];
        let pairs = super::parse_top_k_triples(&valid, 4, 262_144);
        assert_eq!(pairs.len(), 2);
        assert_eq!(pairs[1], 2055.0);
        assert!(super::parse_top_k_triples(&[f32::NAN, 0.0, 0.0], 4, 262_144).is_empty());
        assert!(super::parse_top_k_triples(&[-65504.0, 2047.0, 2047.0], 4, 262_144).is_empty());
    }
}

impl Gemma4Handle {
    fn check_room(&self, extra: usize) -> Result<(), String> {
        let total = self.position as usize + extra;
        if total > self.context as usize {
            return Err(format!("a prompt of {total} positions past this device's {} cache", self.context));
        }
        Ok(())
    }

    fn push(&mut self, tokens: &[u32]) -> Result<(), String> {
        self.check_room(self.pending.len() + tokens.len())?;
        if let Some(bad) = tokens.iter().find(|&&t| t >= self.cfg.vocab) {
            return Err(format!("token {bad} is past the {}-entry vocabulary", self.cfg.vocab));
        }
        self.pending.extend_from_slice(tokens);
        Ok(())
    }

    fn fed(&self) -> u32 {
        self.position + self.pending.len() as u32
    }

    fn flush(&mut self) -> Result<(), String> {
        if self.pending.is_empty() {
            return Ok(());
        }
        self.check_room(self.pending.len())?;
        let tokens = std::mem::take(&mut self.pending);
        self.prefill(&tokens, false)?;
        Ok(())
    }

    fn fold_pending(&mut self, token: u32) -> Result<Option<Vec<f32>>, String> {
        if self.pending.is_empty() {
            return Ok(None);
        }
        self.check_room(self.pending.len() + 1)?;
        let mut tokens = std::mem::take(&mut self.pending);
        tokens.push(token);
        self.prefill(&tokens, true).map(Some)
    }

    fn prefill(&mut self, tokens: &[u32], tail: bool) -> Result<Vec<f32>, String> {
        self.check_room(tokens.len())?;
        let mut state = Vec::new();
        let chunk_max = self.chunk();
        let chunks = tokens.len().div_ceil(chunk_max as usize);
        for (index, chunk) in tokens.chunks(chunk_max as usize).enumerate() {
            let real = chunk.len() as u32;
            let room = (self.context - self.position).min(chunk_max);
            let width = crate::nets::gemma4_gather::padded(real, room);
            // Pad columns feed the pad token; nothing real reads them (see `padded`).
            let mut fed = chunk.to_vec();
            fed.resize(width as usize, 0);
            let cfg = self.cfg;
            state = self.prefill_chunk(real, width, (tail && index + 1 == chunks).then(|| chunk[chunk.len() - 1]), |reader, tables| {
                if cfg.ple_dim == 0 {
                    let hidden = gemma4::token_rows_for(reader, &cfg, &fed)?;
                    return Ok((hidden, Vec::new()));
                }
                let hidden = crate::nets::gemma4_gather::token_rows(reader, &fed)?;
                Ok((hidden, crate::nets::gemma4_gather::leading_layer_rows(reader, &fed, tables)?))
            })?;
        }
        Ok(state)
    }

    fn prefill_soft(&mut self, values: &[f32]) -> Result<(), String> {
        let d = self.cfg.d_model as usize;
        if values.is_empty() || !values.len().is_multiple_of(d) {
            return Err(format!("{} values, which is not a whole number of {d}", values.len()));
        }
        if self.position as usize + values.len() / d > self.context as usize {
            return Err(format!(
                "{} soft tokens past this device's {} cache",
                self.position as usize + values.len() / d,
                self.context
            ));
        }
        let chunk_max = self.chunk();
        let ple_dim = self.cfg.ple_dim;
        for chunk in values.chunks(d * chunk_max as usize) {
            let real = (chunk.len() / d) as u32;
            let room = (self.context - self.position).min(chunk_max);
            let width = crate::nets::gemma4_gather::padded(real, room);
            self.prefill_chunk(real, width, None, |reader, tables| {
                let mut hidden = vec![0f32; d * width as usize];
                for (at, row) in chunk.chunks_exact(d).enumerate() {
                    crate::nets::gemma4_gather::place(&mut hidden, row, at, width as usize);
                }
                let embedded = if ple_dim == 0 {
                    Vec::new()
                } else {
                    crate::nets::gemma4_gather::leading_layer_rows(reader, &vec![0; width as usize], tables)?
                };
                Ok((hidden, embedded))
            })?;
        }
        Ok(())
    }

    fn prefill_chunk(
        &mut self,
        real: u32,
        width: u32,
        tail: Option<u32>,
        rows: impl FnOnce(&crate::weights::Reader<'_>, usize) -> Result<(Vec<f32>, Vec<f32>), String>,
    ) -> Result<Vec<f32>, String> {
        let started = std::time::Instant::now();
        let key = self.pass(
            if self.position == 0 {
                gemma4::Mode::PrefillFresh { tokens: width }
            } else {
                gemma4::Mode::Prefill { tokens: width }
            },
            self.context,
        );
        let has_ple = self.cfg.ple_dim > 0;
        let mut pending = (!self.net.holds(key)).then(|| self.net.planner());
        if self.fused() || !has_ple {
            if let Some((plan, offsets)) = pending.take() {
                self.net.adopt(key, plan(&offsets, key)?);
            }
        }
        let building = pending.map(|(plan, offsets)| std::thread::spawn(move || plan(&offsets, key)));
        let tables = if self.fused() { self.cfg.owns_cache_layers } else { self.cfg.layers };
        let (hidden, embedded) = rows(&self.embed.reader(), tables)?;
        let tail_rows = match tail.filter(|_| self.fused()) {
            Some(token) => Some(crate::nets::gemma4_gather::layer_rows(&self.embed.reader(), &[token])?),
            None => None,
        };
        let gathered = started.elapsed();
        let per_layer = if !has_ple || self.fused() {
            embedded
        } else {
            self.combine_block(&hidden, &embedded, width)?
        };
        let combined = started.elapsed() - gathered;
        if let Some(thread) = building {
            let plan = thread.join().map_err(|_| "the plan thread panicked".to_string())?;
            self.net.adopt(key, plan?);
        }
        let wide = width as usize;
        let (l, g) = (self.cfg.head_dim as usize, self.cfg.global_head_dim as usize);
        let (mut local, mut global) = (vec![0f32; l * wide], vec![0f32; g * wide]);
        for at in 0..wide {
            let position = self.position as usize + at;
            let local_row = self.local.get(position * l..(position + 1) * l).ok_or("past the rotary table")?;
            let global_row = self.global.get(position * g..(position + 1) * g).ok_or("past the rotary table")?;
            crate::nets::gemma4_gather::place(&mut local, local_row, at, wide);
            crate::nets::gemma4_gather::place(&mut global, global_row, at, wide);
        }
        let submitted = std::time::Instant::now();
        let at = self.net.at(key)?;
        let recorded = submitted.elapsed();
        at.set_params(StepParams {
            prefix: self.position,
            window_start: self.position.saturating_sub(self.cfg.window - 1),
        })?;
        let ran = std::time::Instant::now();
        let out = if has_ple {
            at.infer_raw_many(&[&hidden, &per_layer, &local, &global])?
        } else {
            at.infer_raw_many(&[&hidden, &local, &global])?
        };
        log(&format!(
            "gemma4 prefill {real} positions (run at {width}) at {}: {:.0} ms rows, {:.0} ms combine, \
             {:.0} ms record, {:.0} ms gpu",
            self.position,
            gathered.as_secs_f64() * 1000.0,
            combined.as_secs_f64() * 1000.0,
            recorded.as_secs_f64() * 1000.0,
            ran.elapsed().as_secs_f64() * 1000.0,
        ));
        let last = self.position + real - 1;
        let written_end = self.position + width;
        self.position += real;
        self.high_water = self.high_water.max(written_end);
        if tail.is_none() {
            return Ok(Vec::new());
        }
        let residual = out.first().ok_or("a prefill returned nothing")?;
        let mut inputs = if has_ple {
            gemma4::tail_inputs_with(&self.cfg, residual, &[&hidden, &per_layer, &local, &global], (real - 1) as usize, wide, self.fused())
        } else {
            gemma4::tail_inputs_with(&self.cfg, residual, &[&hidden, &local, &global], (real - 1) as usize, wide, false)
        };
        if let Some(rows) = tail_rows {
            inputs[1] = rows;
        }
        self.tail(&inputs, last)
    }

    fn tail(&mut self, inputs: &[Vec<f32>], position: u32) -> Result<Vec<f32>, String> {
        let ran = std::time::Instant::now();
        let key = self.pass(gemma4::Mode::Tail, self.context);
        let at = self.net.at(key)?;
        at.set_params(StepParams { prefix: position, window_start: position.saturating_sub(self.cfg.window - 1) })?;
        let refs: Vec<&[f32]> = inputs.iter().map(Vec::as_slice).collect();
        let out = at.infer_raw_many(&refs)?;
        log(&format!("gemma4 tail at {position}: {:.0} ms", ran.elapsed().as_secs_f64() * 1000.0));
        let state = out.into_iter().next().unwrap_or_default();
        if state.len() != self.cfg.d_model as usize {
            return Err(format!("a tail state of {} values, not {}", state.len(), self.cfg.d_model));
        }
        if let Err(err) = check_finite_state(&state, position) {
            return Err(self.mark_non_finite(err));
        }
        Ok(state)
    }
}
