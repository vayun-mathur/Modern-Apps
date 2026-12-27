impl Gemma4Handle {
    /// Feed one token and return its logits, or `None` while only filling the cache.
    fn step(&mut self, token: u32, want_logits: bool) -> Result<Option<Vec<f32>>, String> {
        self.clear_step_diag();
        if let Some(state) = self.fold_pending(token)? {
            return if want_logits { self.head_logits(&state).map(Some) } else { Ok(None) };
        }
        let (hidden, per_layer) = self.gather(token)?;
        self.step_hidden(&hidden, &per_layer, want_logits)
    }

    fn clear_step_diag(&mut self) {
        self.last_non_finite = false;
        self.last_decode_error = None;
    }

    fn mark_non_finite(&mut self, message: String) -> String {
        self.last_non_finite = true;
        self.last_decode_error = Some(message.clone());
        message
    }

    fn record_decode_error(&mut self, message: &str) {
        if self.last_decode_error.is_none() {
            self.last_decode_error = Some(message.to_owned());
        }
    }

    fn pass(&self, mode: gemma4::Mode, context: u32) -> GemmaPass {
        GemmaPass { cfg: self.cfg, pass: mode.at(context) }
    }

    fn head_key(&self, out: crate::nets::gemma4_head::HeadOut) -> GemmaHeadKey {
        GemmaHeadKey { cfg: self.cfg, quant: self.head_quant, out }
    }

    /// One token's embedding (and per-layer inputs when `cfg.ple_dim > 0`).
    fn gather(&mut self, token: u32) -> Result<(Vec<f32>, Vec<f32>), String> {
        let reader = self.embed.reader();
        if self.cfg.ple_dim == 0 {
            let hidden = gemma4::gather_token_row(&reader, &self.cfg, token)?;
            return Ok((hidden, Vec::new()));
        }
        if token >= self.cfg.vocab {
            return Err(format!("token {token} is past the {}-entry vocabulary", self.cfg.vocab));
        }
        let hidden = reader.int4_row(
            gemma4::embed::TOKENS,
            gemma4::embed::TOKENS + 1,
            &[self.cfg.vocab, self.cfg.d_model],
            token,
        )?;
        let per_layer_row = if gemma4::embed::PLACEHOLDERS.contains(&token) { 0 } else { token };
        let mut embedded = Vec::with_capacity((self.cfg.ple_dim as usize) * self.cfg.layers);
        for i in 0..self.cfg.layers {
            let at = gemma4::embed::table(i);
            embedded.extend(reader.int4_row(
                at,
                at + 1,
                &[self.cfg.vocab, self.cfg.ple_dim],
                per_layer_row,
            )?);
        }
        drop(reader);
        if self.fused() {
            return Ok((hidden, embedded));
        }
        let per_layer = self.combine(&hidden, &embedded)?;
        Ok((hidden, per_layer))
    }

    /// Whether the text plans combine the raw per-layer rows themselves (`combines_in_plan`).
    fn fused(&self) -> bool {
        self.cfg.ple_dim > 0 && self.weights.len() == self.cfg.tensors_with_combine()
    }

    /// The per-layer block for already-gathered rows: on `gather_net` when it built, else the
    /// host `combine_cached` (same projection + grouped norm + scaled add).
    fn combine(&mut self, hidden: &[f32], embedded: &[f32]) -> Result<Vec<f32>, String> {
        self.combine_block(hidden, embedded, 1)
    }

    /// The per-layer block for `width` gathered columns laid out `[C, 1, width]`: one
    /// `gather_net` submit for all of them, else the host `combine_cached` column by column.
    fn combine_block(&mut self, hidden: &[f32], embedded: &[f32], width: u32) -> Result<Vec<f32>, String> {
        let len = (gemma4::PER_LAYER as usize) * gemma4::LAYERS * width as usize;
        if let Some(net) = self.gather_net.as_mut() {
            let out = net.at(width)?.infer_raw_many(&[hidden, embedded])?;
            if out.len() == 1 && out[0].len() == len {
                return Ok(out.into_iter().next().unwrap_or_default());
            }
            // Wrong shape: fall through to the host combine rather than failing.
        }
        if width == 1 {
            return gather_combine_host(&self.embed, hidden, embedded);
        }
        let (wide, mut out) = (width as usize, vec![0f32; len]);
        for at in 0..wide {
            let h = crate::nets::gemma4_gather::column(hidden, at, wide);
            let e = crate::nets::gemma4_gather::column(embedded, at, wide);
            let combined = gather_combine_host(&self.embed, &h, &e)?;
            crate::nets::gemma4_gather::place(&mut out, &combined, at, wide);
        }
        Ok(out)
    }

    /// Feed one token and return the greedy next token, reduced on the device.
    ///
    /// Same transformer step as [`step`](Self::step) but the head runs
    /// through the greedy plan (`build_plan_greedy`): 16 splits concatenate
    /// on-device, one `Argmax` reduces to the winning index, and 1 value
    /// crosses back instead of 262144 logits. Falls back to the host argmax
    /// when the head net is absent. The sampling path (`logitsGemma4`) never
    /// calls this — it needs the full logits.
    fn step_greedy(&mut self, token: u32) -> Result<u32, String> {
        self.clear_step_diag();
        if let Some(state) = self.fold_pending(token)? {
            return self.head_greedy(&state);
        }
        let (hidden, per_layer) = self.gather(token)?;
        self.step_hidden_greedy(&hidden, &per_layer)
    }

    /// The step itself, once both halves of the input are in hand.
    fn step_hidden(
        &mut self,
        hidden: &[f32],
        per_layer: &[f32],
        want_logits: bool,
    ) -> Result<Option<Vec<f32>>, String> {
        if self.position >= self.context {
            return Err(format!("the cache is full at {} positions", self.context));
        }
        let row = |table: &[f32], width: u32| -> Vec<f32> {
            let from = (self.position * width) as usize;
            table[from..from + width as usize].to_vec()
        };
        let local = row(&self.local, self.cfg.head_dim);
        let global = row(&self.global, self.cfg.global_head_dim);
        let key = self.pass(
            if want_logits { gemma4::Mode::DecodeStep } else { gemma4::Mode::Prefill { tokens: 1 } },
            self.context,
        );
        let at = self.net.at(key)?;
        at.set_params(StepParams {
            prefix: self.position,
            window_start: self.position.saturating_sub(self.cfg.window - 1),
        })?;
        let ran = std::time::Instant::now();
        let out = if self.cfg.ple_dim > 0 {
            at.infer_raw_many(&[hidden, per_layer, &local, &global])?
        } else {
            at.infer_raw_many(&[hidden, &local, &global])?
        };
        if self.position % 16 == 0 {
            log(&format!(
                "gemma4 decode at {}: {:.0} ms gpu, head {}",
                self.position,
                ran.elapsed().as_secs_f64() * 1000.0,
                if want_logits { "on" } else { "off" },
            ));
        }
        self.position += 1;
        self.high_water = self.high_water.max(self.position);
        if !want_logits {
            return Ok(None);
        }
        if out.len() != 1 {
            return Err(format!("a step returned {} tensors, not 1 hidden state", out.len()));
        }
        let hidden = &out[0];
        if hidden.len() != self.cfg.d_model as usize {
            return Err(format!(
                "hidden state of {} values, not {}",
                hidden.len(),
                self.cfg.d_model
            ));
        }
        if let Err(err) = check_finite_state(hidden, self.position.saturating_sub(1)) {
            return Err(self.mark_non_finite(err));
        }
        Ok(Some(self.head_logits(hidden)?))
    }

    fn step_hidden_greedy(
        &mut self,
        hidden: &[f32],
        per_layer: &[f32],
    ) -> Result<u32, String> {
        let state = self.decode_state(hidden, per_layer)?;
        self.head_greedy(&state)
    }

    /// The transformer half of a decode step: the normed hidden state the head reads.
    fn decode_state(&mut self, hidden: &[f32], per_layer: &[f32]) -> Result<Vec<f32>, String> {
        if self.position >= self.context {
            return Err(format!("the cache is full at {} positions", self.context));
        }
        let row = |table: &[f32], width: u32| -> Vec<f32> {
            let from = (self.position * width) as usize;
            table[from..from + width as usize].to_vec()
        };
        let local = row(&self.local, self.cfg.head_dim);
        let global = row(&self.global, self.cfg.global_head_dim);
        let key = self.pass(gemma4::Mode::DecodeStep, self.context);
        let at = self.net.at(key)?;
        at.set_params(StepParams {
            prefix: self.position,
            window_start: self.position.saturating_sub(self.cfg.window - 1),
        })?;
        let out = if self.cfg.ple_dim > 0 {
            at.infer_raw_many(&[hidden, per_layer, &local, &global])?
        } else {
            at.infer_raw_many(&[hidden, &local, &global])?
        };
        self.position += 1;
        self.high_water = self.high_water.max(self.position);
        if out.len() != 1 {
            return Err(format!("a step returned {} tensors, not 1 hidden state", out.len()));
        }
        let state = out.into_iter().next().unwrap_or_default();
        if state.len() != self.cfg.d_model as usize {
            return Err(format!(
                "hidden state of {} values, not {}",
                state.len(),
                self.cfg.d_model
            ));
        }
        if let Err(err) = check_finite_state(&state, self.position.saturating_sub(1)) {
            return Err(self.mark_non_finite(err));
        }
        Ok(state)
    }

    fn head_logits(&mut self, hidden: &[f32]) -> Result<Vec<f32>, String> {
        let key = self.head_key(crate::nets::gemma4_head::HeadOut::Logits);
        let Some(head) = self.head.as_mut() else {
            return self.tied_head_logits(hidden);
        };
        let at = head.at(key)?;
        let out = at.infer_raw_many(&[hidden])?;
        if out.len() != self.cfg.head_chunks {
            return Err(format!(
                "the head returned {} splits, not {}",
                out.len(),
                self.cfg.head_chunks
            ));
        }
        let mut logits = Vec::with_capacity(self.cfg.vocab as usize);
        for split in &out {
            if split.len() != self.cfg.classes_per_chunk as usize {
                return Err(format!(
                    "a head split of {} values, not {}",
                    split.len(),
                    self.cfg.classes_per_chunk
                ));
            }
            for &value in split {
                if !value.is_finite() {
                    return Err(self.mark_non_finite(format!("non-finite raw head logit ({value})")));
                }
                logits.push(self.cfg.softcap(value));
            }
        }
        Ok(logits)
    }

    fn head_greedy(&mut self, hidden: &[f32]) -> Result<u32, String> {
        let key = self.head_key(crate::nets::gemma4_head::HeadOut::Greedy);
        let Some(head) = self.head.as_mut() else {
            let logits = self.head_logits(hidden)?;
            return argmax_checked(&logits).map_err(|e| self.mark_non_finite(e));
        };
        let at = head.at(key)?;
        let out = at.infer_raw_many(&[hidden])?;
        if out.len() != 1 {
            return Err(format!("greedy head returned {} outputs, not 1", out.len()));
        }
        let id_out = &out[0];
        if id_out.len() != 2 {
            return Err(format!("greedy id holds {} values, not 2", id_out.len()));
        }
        decode_token_id(id_out[0], id_out[1], self.cfg.vocab).map_err(|e| self.mark_non_finite(e))
    }

    /// Tied-head logits on the host: `hidden @ H^T` over the raw-scale head table.
    ///
    /// The head table is int4 `[VOCAB, D_MODEL]` (S10's `embedder.decode`
    /// composite), dequantised a quarter at a time (see `HEAD_SPLITS`) to
    /// bound the transient fp32. `LOGIT_CAP` softcapping matches the
    /// reference's `_post_process_decoding`. A Vulkan tied-head GEMM
    /// (chunked over vocab, table resident in VRAM) is the follow-up that
    /// removes this ~0.4 GFLOP host matmul from every step.
    ///
    /// The table is raw-scale (see [`gemma4::EMBED_GAIN`]): no division, no
    /// un-scaling - the dots go straight to the softcap, exactly as the
    /// reference's `decode_softmax` does.
    fn tied_head_logits(&self, hidden: &[f32]) -> Result<Vec<f32>, String> {
        use gemma4::embed;
        let mut logits = Vec::with_capacity(gemma4::VOCAB as usize);
        for split in 0..gemma4::HEAD_SPLITS {
            let start = (split as u32) * gemma4::CLASSES_PER_SPLIT;
            let block = self.embed.reader().fp16_rows(
                embed::HEAD_TABLE,
                &[gemma4::VOCAB, gemma4::D_MODEL],
                start,
                gemma4::CLASSES_PER_SPLIT,
            )?;
            for row in block.chunks_exact(gemma4::D_MODEL as usize) {
                let dot: f32 = row.iter().zip(hidden.iter()).map(|(a, b)| a * b).sum();
                let capped = gemma4::LOGIT_CAP * (dot / gemma4::LOGIT_CAP).tanh();
                logits.push(capped);
            }
        }
        Ok(logits)
    }

    /// One decode step whose head returns `[softcapped logit, id] x k`, highest first, ties by
    /// lower id. Uses GPU `HeadOut::TopK` when available and `k <= TOP_K`, falling back in place
    /// to `HeadOut::Logits` and host `tied_head_logits` on the already-computed hidden state so a
    /// consumed KV position is never wasted and empty candidate lists are never returned as ok.
    fn step_top_k(&mut self, token: u32, k: usize) -> Result<Vec<f32>, String> {
        self.clear_step_diag();
        let device = k <= crate::nets::gemma4::TOP_K as usize && self.head.is_some();
        if !device {
            let logits = self.step(token, true)?.ok_or("a decode step returned no logits")?;
            let pairs = top_k_pairs(&logits, k);
            if pairs.is_empty() {
                return Err(self.mark_non_finite("top-k produced no finite logits".into()));
            }
            return Ok(pairs);
        }
        let state = match self.fold_pending(token)? {
            Some(state) => state,
            None => {
                let (hidden, per_layer) = self.gather(token)?;
                self.decode_state(&hidden, &per_layer)?
            }
        };
        self.head_top_k(&state, k)
    }

    /// Top-k candidates for an already-computed final-normed `state`, with GPU-logits and
    /// host tied-head fallbacks if `HeadOut::TopK` fails or yields no valid candidates.
    fn head_top_k(&mut self, state: &[f32], k: usize) -> Result<Vec<f32>, String> {
        match self.head_top_k_device(state, k) {
            Ok(pairs) if !pairs.is_empty() && !is_degenerate_top_k(&pairs) => return Ok(pairs),
            Ok(pairs) if !pairs.is_empty() => {
                log("gemma4 device top-k returned degenerate constant logits; falling back to logits head")
            }
            Ok(_) => {
                log("gemma4 device top-k returned no valid candidates; falling back to logits head")
            }
            Err(e) => log(&format!("gemma4 device top-k failed ({e}); falling back to logits head")),
        }
        match self.head_logits(state) {
            Ok(logits) => {
                let pairs = top_k_pairs(&logits, k);
                if !pairs.is_empty() && !is_degenerate_top_k(&pairs) {
                    return Ok(pairs);
                }
                log("gemma4 logits head returned no valid non-degenerate logits");
            }
            Err(e) => log(&format!("gemma4 logits head failed ({e})")),
        }
        if self.head.is_some() && gemma4::embed::carries_head_table(self.embed.len()) {
            let logits = self.tied_head_logits(state)?;
            let pairs = top_k_pairs(&logits, k);
            if !pairs.is_empty() && !is_degenerate_top_k(&pairs) {
                return Ok(pairs);
            }
        }
        Err(self.mark_non_finite("top-k produced no valid non-degenerate candidates".into()))
    }

    fn head_top_k_device(&mut self, state: &[f32], k: usize) -> Result<Vec<f32>, String> {
        let key = self.head_key(crate::nets::gemma4_head::HeadOut::TopK);
        let Some(head) = self.head.as_mut() else {
            return Err("the head disappeared".into());
        };
        let out = head.at(key)?.infer_raw_many(&[state])?;
        let triples = out.first().ok_or("the top-k head returned nothing")?;
        Ok(parse_top_k_triples_capped(triples, k, self.cfg.vocab, self.cfg.logit_cap))
    }

    fn grow(&mut self, needed: u32) -> Result<u32, String> {
        if needed <= self.context {
            return Ok(self.context);
        }
        let Some(tier) = gemma4::CONTEXT_TIERS
            .iter()
            .copied()
            .find(|tier| *tier >= needed && *tier <= self.ceiling)
        else {
            return Err(format!(
                "{needed} positions, and this device's cache stops at {}",
                self.ceiling
            ));
        };
        let caches = self.cfg.cache_tensors();
        let cur_key = self.pass(gemma4::Mode::DecodeStep, self.context);
        let carried = if self.position > 0 {
            let at = self.net.at(cur_key)?;
            Some(at.export_pinned_ring(caches, self.high_water.max(self.position))?)
        } else {
            None
        };
        let next_key = self.pass(gemma4::Mode::DecodeStep, tier);
        let mut rebuilt = Reshaped::streamed(
            context::shared()?,
            self.weights.offsets(),
            &self.weights,
            next_key,
            gemma4_plan,
        )?;
        warm_gemma4(&mut rebuilt, &self.cfg, tier, self.max_storage_range)?;
        if let Some(bytes) = &carried {
            let at = rebuilt.at(next_key)?;
            at.import_pinned_ring(caches, self.high_water.max(self.position), bytes)?;
        }
        log(&format!(
            "gemma4 cache grew {} -> {tier} positions ({} MB), carried {} positions",
            self.context,
            self.cfg.cache_bytes(tier) / 1_000_000,
            if carried.is_some() { self.position } else { 0 },
        ));
        self.net = rebuilt;
        self.context = tier;
        Ok(tier)
    }

    /// Prefill chunk width bounded by this device's `maxStorageBufferRange` at the active tier.
    fn chunk(&self) -> u32 {
        self.cfg.prefill_chunk_for(self.context, self.max_storage_range)
    }

} // close impl Gemma4Handle: everything below is a free function.
