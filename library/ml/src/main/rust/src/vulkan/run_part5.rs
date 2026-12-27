impl Net {
    /// Fill `input_scratch` for [`Net::infer_raw_many`], converting to fp16 only the inputs whose
    /// values changed since the previous call.
    ///
    /// Supertonic's sampler resubmits the same conditioning sixteen times an utterance and only
    /// the latent changes; converting all 190K values element by element was 3-8 ms of every
    /// ~95 ms step on a Pixel 8. Exact: an element's cached fp16 is reused only when its f32 bits
    /// equal the bits it was converted from, whatever the plan or the input boundaries.
    fn stage_inputs(&mut self, inputs: &[&[f32]]) -> Result<(), String> {
        let mut total = 0usize;
        for (binding, values) in self.plan.inputs.iter().zip(inputs) {
            let wanted = binding.shape.len() as usize;
            if values.len() != wanted {
                return Err(format!(
                    "{} values for an input of {:?}, which holds {wanted}",
                    values.len(),
                    binding.shape
                ));
            }
            total += wanted;
        }
        let fresh = self.input_seen.len() != total;
        if fresh {
            self.input_seen.clear();
            self.input_seen.resize(total, 0);
            self.input_cache.clear();
            self.input_cache.resize(total, 0);
        }
        let mut at = 0usize;
        for values in inputs {
            let end = at + values.len();
            let seen = &mut self.input_seen[at..end];
            let unchanged = !fresh && values.iter().zip(seen.iter()).all(|(v, s)| v.to_bits() == *s);
            if !unchanged {
                let cache = &mut self.input_cache[at..end];
                for ((value, bits), half) in values.iter().zip(seen.iter_mut()).zip(cache) {
                    *bits = value.to_bits();
                    *half = preprocess::f32_to_f16(*value);
                }
            }
            at = end;
        }
        self.input_scratch.clear();
        self.input_scratch.extend_from_slice(&self.input_cache);
        Ok(())
    }

    /// Export the live rows of the first `tensors` pinned caches, preserving modular slot layout
    /// for ring-buffer caches (`min(positions, cache.shape.c)` rows each). Used by tier growth so
    /// a sliding ring carries its exact slots across an arena reallocation.
    pub fn export_pinned_ring(&mut self, tensors: usize, positions: u32) -> Result<Vec<u8>, String> {
        let Some(caches) = self.plan.pinned.get(..tensors) else {
            return Err(format!("{tensors} pinned of {}", self.plan.pinned.len()));
        };
        let mut wanted = Vec::with_capacity(caches.len());
        for cache in caches {
            let rows = positions.min(cache.shape.c);
            wanted.push((cache.at, rows * cache.shape.w));
        }
        self.read_arena(&wanted)
    }

    /// Inverse of [`Net::export_pinned_ring`]: write `bytes` back into the first `min(positions,
    /// cache.shape.c)` slots of each pinned cache.
    pub fn import_pinned_ring(
        &mut self,
        tensors: usize,
        positions: u32,
        bytes: &[u8],
    ) -> Result<(), String> {
        let Some(caches) = self.plan.pinned.get(..tensors) else {
            return Err(format!("{tensors} pinned of {}", self.plan.pinned.len()));
        };
        let mut wanted = Vec::with_capacity(caches.len());
        let mut expect = 0usize;
        for cache in caches {
            let rows = positions.min(cache.shape.c);
            let elems = rows * cache.shape.w;
            wanted.push((cache.at, elems));
            expect += elems as usize * 2;
        }
        if bytes.len() != expect {
            return Err(format!("a ring cache of {} bytes, not {expect}", bytes.len()));
        }
        self.write_arena(&wanted, bytes)
    }

    /// Import a linear `GKV1` prefix payload (`positions` rows per tensor) into the first `tensors`
    /// pinned caches, folding any ring-buffer cache's trailing `cap` rows into their modular slots
    /// (`pos % cap`) and rejecting non-finite fp16 values before writing to the arena.
    pub fn import_pinned_prefix(
        &mut self,
        tensors: usize,
        positions: u32,
        bytes: &[u8],
        is_ring: impl Fn(usize) -> bool,
    ) -> Result<(), String> {
        let Some(caches) = self.plan.pinned.get(..tensors) else {
            return Err(format!("{tensors} pinned of {}", self.plan.pinned.len()));
        };
        let (ranges, staged) = plan_ring_prefix_writes(caches, positions, bytes, is_ring)?;
        self.write_arena(&ranges, &staged)
    }
}

/// Reject any IEEE 754 binary16 NaN or Inf (`(bits & 0x7C00) == 0x7C00`) in raw fp16 bytes.
pub(crate) fn validate_finite_f16_bytes(bytes: &[u8], tensor_index: usize) -> Result<(), String> {
    if bytes.len() % 2 != 0 {
        return Err(format!("prefix cache tensor {tensor_index} has odd byte length {}", bytes.len()));
    }
    for (elem, chunk) in bytes.chunks_exact(2).enumerate() {
        let bits = u16::from_le_bytes([chunk[0], chunk[1]]);
        if (bits & 0x7C00) == 0x7C00 {
            return Err(format!(
                "prefix cache tensor {tensor_index} has non-finite fp16 0x{bits:04x} at element {elem}"
            ));
        }
    }
    Ok(())
}

/// `(arena_offset, elem_count)` writes paired with their packed fp16 bytes.
pub(crate) type PlannedArenaWrites = (Vec<(u32, u32)>, Vec<u8>);

/// Translate a linear `GKV1` prefix payload into `(arena_offset, elem_count)` writes and packed
/// bytes, folding any `is_ring(index)` cache whose `cap < positions` into its modular ring slots.
pub(crate) fn plan_ring_prefix_writes(
    caches: &[crate::nets::Binding],
    positions: u32,
    bytes: &[u8],
    is_ring: impl Fn(usize) -> bool,
) -> Result<PlannedArenaWrites, String> {
    let expected: usize = caches
        .iter()
        .try_fold(0usize, |acc, c| {
            let elems = (positions as usize).checked_mul(c.shape.w as usize)?;
            acc.checked_add(elems.checked_mul(2)?)
        })
        .ok_or_else(|| "prefix cache byte size overflowed".to_string())?;
    if bytes.len() != expected {
        return Err(format!("a cache of {} bytes, not {expected}", bytes.len()));
    }
    let mut ranges = Vec::with_capacity(caches.len() * 2);
    let mut staged = Vec::new();
    let mut cursor = 0usize;
    for (index, cache) in caches.iter().enumerate() {
        let width = cache.shape.w;
        let cap = cache.shape.c;
        let row_bytes = (width as usize) * 2;
        let tensor_bytes = (positions as usize) * row_bytes;
        let slice = &bytes[cursor..cursor + tensor_bytes];
        cursor += tensor_bytes;
        let ring = is_ring(index);
        if !ring && positions > cap {
            return Err(format!("{positions} positions of a {cap} cache"));
        }
        if positions == 0 {
            continue;
        }
        if positions <= cap {
            validate_finite_f16_bytes(slice, index)?;
            ranges.push((cache.at, positions * width));
            staged.extend_from_slice(slice);
        } else {
            let start_pos = positions - cap;
            let start_slot = start_pos % cap;
            let first_rows = cap - start_slot;
            let second_rows = start_slot;
            let tail = &slice[(start_pos as usize) * row_bytes..];
            validate_finite_f16_bytes(tail, index)?;
            let split = (first_rows as usize) * row_bytes;
            ranges.push((cache.at + start_slot * width, first_rows * width));
            staged.extend_from_slice(&tail[..split]);
            if second_rows > 0 {
                ranges.push((cache.at, second_rows * width));
                staged.extend_from_slice(&tail[split..]);
            }
        }
    }
    Ok((ranges, staged))
}
