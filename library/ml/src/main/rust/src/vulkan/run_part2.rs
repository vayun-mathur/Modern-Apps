/// Maximum plan ops recorded into one primary command buffer (`vkQueueSubmit`).
///
/// Small nets (`:camera`, Whisper, Supertonic, NLLB, `gemma4_head`) stay in one command buffer
/// with zero extra round trips. Huge Gemma 4 passes (`Prefill` ~390 ops, `Tail` ~515 ops,
/// `DecodeStep` ~906 ops) split across 2–4 sequential submits so no single command buffer runs
/// past Android/Adreno KGSL's ~2–4 s GPU hang watchdog (`VK_ERROR_DEVICE_LOST`).
pub(crate) const MAX_OPS_PER_SUBMIT: usize = 256;

/// Partition `0..op_count` into contiguous command-buffer chunks of at most
/// [`MAX_OPS_PER_SUBMIT`] ops each (always at least one chunk so empty plans still copy I/O).
pub(crate) fn op_submit_chunks(op_count: usize) -> Vec<std::ops::Range<usize>> {
    if op_count <= MAX_OPS_PER_SUBMIT {
        return std::iter::once(0..op_count).collect();
    }
    let count = op_count.div_ceil(MAX_OPS_PER_SUBMIT);
    let per = op_count.div_ceil(count);
    (0..count)
        .map(|i| {
            let start = (i * per).min(op_count);
            let end = ((i + 1) * per).min(op_count);
            start..end
        })
        .filter(|r| !r.is_empty())
        .collect()
}

impl Net {

    /// Record the whole plan across one or more primary command buffers: input copy in chunk 0,
    /// every op with a barrier between, cross-chunk arena barrier between chunks, and output copy
    /// in the final chunk.
    fn record(&mut self) -> Result<(), String> {
        let emit_staged = std::time::Instant::now();
        // Compile only the pipelines this plan actually dispatches, before entering the recording
        // state, so a driver failure on an unused shader never blocks this model and an error
        // never leaves the command buffer half-recorded.
        self.pipelines.warm_kinds(
            &self.context.device,
            self.plan.ops.iter().filter_map(|op| match *op {
                Op::Dispatch { kind, .. } => Some(kind),
                Op::Copy { .. } => None,
            }),
        )?;
        let chunks = op_submit_chunks(self.plan.ops.len());
        while self.command_buffers.len() > chunks.len() {
            if let Some(extra) = self.command_buffers.pop() {
                self.spare.push(extra);
            }
        }
        while self.command_buffers.len() < chunks.len() {
            let cb = match self.spare.pop() {
                Some(reused) => reused,
                None => self.allocate_command_buffer()?,
            };
            self.command_buffers.push(cb);
        }
        let device = &self.context.device;
        let stamps = self.query_pool != vk::QueryPool::null();
        let scheduled = cfg!(debug_assertions)
            && crate::knobs::get("barrier").as_deref() == Some("scheduled");
        let schedule = scheduled.then(|| crate::nets::schedule::schedule(&self.plan));
        if let Some(schedule) = &schedule {
            crate::timing!(
                "scheduled barriers: {} of {} ops ({:.0}%)",
                schedule.barriers(),
                schedule.steps.len(),
                100.0 * schedule.barriers() as f64 / schedule.steps.len().max(1) as f64
            );
        }
        let clock = crate::timing::enabled();
        let mut lap = std::time::Instant::now();
        let mut phases = [0f64; 5];
        let mut binds: Vec<(crate::nets::Kind, f64, f64, u32)> = Vec::new();
        let mut slowest = (0f64, 0usize, None, 0u32);
        macro_rules! lap {
            ($slot:expr) => {
                if clock {
                    let now = std::time::Instant::now();
                    phases[$slot] +=
                        (now - std::mem::replace(&mut lap, now)).as_secs_f64() * 1e3;
                }
            };
        }
        let mut stamp_next = 0u32;
        let mut dirty: Option<(u64, u64)> = None;
        let last_chunk = chunks.len() - 1;
        // SAFETY: every buffer in `self.command_buffers` is a primary command buffer from this
        // device's pool, not currently pending, and every handle referenced below outlives it.
        unsafe {
            for (chunk_idx, range) in chunks.iter().enumerate() {
                let buffer = self.command_buffers[chunk_idx];
                device
                    .begin_command_buffer(buffer, &vk::CommandBufferBeginInfo::default())
                    .map_err(|e| {
                        self.context.note_vk_error(e);
                        format!("begin_command_buffer {e:?}")
                    })?;

                if chunk_idx == 0 {
                    // The weights were written by `upload_weights`, in a different submission. A
                    // fence wait between submissions orders them but is not a memory dependency, so
                    // making that TRANSFER_WRITE visible to every SHADER_READ below needs a real
                    // barrier.
                    let weights_visible: Vec<_> = self
                        .weights
                        .iter()
                        .map(|block| {
                            vk::BufferMemoryBarrier::default()
                                .src_access_mask(vk::AccessFlags::TRANSFER_WRITE)
                                .dst_access_mask(vk::AccessFlags::SHADER_READ)
                                .src_queue_family_index(vk::QUEUE_FAMILY_IGNORED)
                                .dst_queue_family_index(vk::QUEUE_FAMILY_IGNORED)
                                .buffer(block.buffer)
                                .offset(0)
                                .size(vk::WHOLE_SIZE)
                        })
                        .collect();
                    device.cmd_pipeline_barrier(
                        buffer,
                        vk::PipelineStageFlags::TRANSFER,
                        vk::PipelineStageFlags::COMPUTE_SHADER,
                        vk::DependencyFlags::empty(),
                        &[],
                        &weights_visible,
                        &[],
                    );
                    if stamps {
                        device.cmd_reset_query_pool(buffer, self.query_pool, 0, self.query_count);
                    }
                    let mut staged = 0u64;
                    for input in &self.plan.inputs {
                        let bytes = (input.shape.len() as vk::DeviceSize) * 2;
                        let region = vk::BufferCopy::default()
                            .src_offset(staged)
                            .dst_offset((input.at as vk::DeviceSize) * 2)
                            .size(bytes);
                        device.cmd_copy_buffer(
                            buffer,
                            self.staging.buffer,
                            self.arena.buffer,
                            std::slice::from_ref(&region),
                        );
                        staged += bytes;
                    }
                    self.barrier(buffer);
                } else {
                    // Make the previous chunk's arena writes explicitly visible to this submission.
                    self.barrier(buffer);
                }

                // Descriptor bindings do not persist across command buffers.
                let mut bound_segment: Option<usize> = None;
                for step in range.clone() {
                    let op = &self.plan.ops[step];
                    if let Some(needed) = schedule.as_ref().and_then(|s| s.steps.get(step).copied())
                    {
                        if needed.barrier {
                            if needed.transfer {
                                self.barrier(buffer);
                            } else {
                                match dirty {
                                    Some((0, u64::MAX)) | None => self.barrier(buffer),
                                    Some((lo, hi)) => self.barrier_compute(buffer, lo, hi - lo),
                                }
                            }
                            dirty = None;
                        }
                    }
                    match *op {
                        Op::Dispatch { kind, push, invocations } => {
                            let stamp = if stamps {
                                let n = stamp_next;
                                stamp_next += 1;
                                device.cmd_write_timestamp(
                                    buffer,
                                    vk::PipelineStageFlags::COMPUTE_SHADER,
                                    self.query_pool,
                                    2 * n,
                                );
                                Some(n)
                            } else {
                                None
                            };
                            lap!(4);
                            let pipeline = self.pipelines.for_kind(device, kind)?;
                            device.cmd_bind_pipeline(
                                buffer,
                                vk::PipelineBindPoint::COMPUTE,
                                pipeline,
                            );
                            lap!(0);
                            let push = self.windowed(step, kind, &push)?;
                            let segment = self
                                .segments
                                .for_op(step, kind, &push, &self.tensors)?
                                .unwrap_or(0);
                            let set = match self.pipelines.descriptor_sets.get(segment) {
                                Some(&set) => set,
                                None => return Err(format!("step {step} wants segment {segment}")),
                            };
                            if bound_segment != Some(segment) {
                                device.cmd_bind_descriptor_sets(
                                    buffer,
                                    vk::PipelineBindPoint::COMPUTE,
                                    self.pipelines.layout(),
                                    0,
                                    &[set],
                                    &[],
                                );
                                bound_segment = Some(segment);
                            }
                            let push = self.segments.rebase(segment, kind, &push);
                            lap!(1);
                            device.cmd_push_constants(
                                buffer,
                                self.pipelines.layout(),
                                vk::ShaderStageFlags::COMPUTE,
                                0,
                                push_bytes(&push),
                            );
                            let groups = invocations.div_ceil(WORKGROUP);
                            lap!(2);
                            device.cmd_dispatch(
                                buffer,
                                groups.min(MAX_WORKGROUPS_PER_DIM),
                                groups.div_ceil(MAX_WORKGROUPS_PER_DIM),
                                1,
                            );
                            if clock {
                                let ms = lap.elapsed().as_secs_f64() * 1e3;
                                if ms > slowest.0 {
                                    slowest = (ms, step, Some(kind), groups);
                                }
                                match binds.iter_mut().find(|entry| entry.0 == kind) {
                                    Some(entry) => {
                                        entry.1 += ms;
                                        entry.3 += 1;
                                    }
                                    None => binds.push((kind, ms, ms, 1)),
                                }
                            }
                            lap!(3);
                            if let Some(n) = stamp {
                                device.cmd_write_timestamp(
                                    buffer,
                                    vk::PipelineStageFlags::COMPUTE_SHADER,
                                    self.query_pool,
                                    2 * n + 1,
                                );
                            }
                        }
                        Op::Copy { src, dst, elems } => {
                            let region = vk::BufferCopy::default()
                                .src_offset((src as vk::DeviceSize) * 2)
                                .dst_offset((dst as vk::DeviceSize) * 2)
                                .size((elems as vk::DeviceSize) * 2);
                            device.cmd_copy_buffer(
                                buffer,
                                self.arena.buffer,
                                self.arena.buffer,
                                std::slice::from_ref(&region),
                            );
                        }
                    }
                    let (offset, size) = match *op {
                        Op::Dispatch { push, .. } => {
                            let elems = u64::from(push.out_c)
                                * u64::from(push.out_h.max(1))
                                * u64::from(push.out_w.max(1));
                            (u64::from(push.out) * 2, elems * 2)
                        }
                        Op::Copy { dst, elems, .. } => (u64::from(dst) * 2, u64::from(elems) * 2),
                    };
                    if schedule.is_some() {
                        dirty = dirty_union(dirty, offset, size, self.arena.size);
                        continue;
                    }
                    if size == 0 || offset + size > self.arena.size {
                        self.barrier(buffer);
                    } else {
                        self.barrier_over(buffer, offset, size);
                    }
                }
                lap!(4);
                if schedule.is_some() && dirty.is_some() {
                    self.barrier(buffer);
                    dirty = None;
                }
                if chunk_idx == last_chunk {
                    let mut read_back = 0u64;
                    for output in &self.plan.outputs {
                        let bytes = (output.shape.len() as vk::DeviceSize) * 2;
                        let region = vk::BufferCopy::default()
                            .src_offset((output.at as vk::DeviceSize) * 2)
                            .dst_offset(read_back)
                            .size(bytes);
                        device.cmd_copy_buffer(
                            buffer,
                            self.arena.buffer,
                            self.staging.buffer,
                            std::slice::from_ref(&region),
                        );
                        read_back += bytes;
                    }
                    let host_visible = vk::BufferMemoryBarrier::default()
                        .src_access_mask(vk::AccessFlags::TRANSFER_WRITE)
                        .dst_access_mask(vk::AccessFlags::HOST_READ)
                        .src_queue_family_index(vk::QUEUE_FAMILY_IGNORED)
                        .dst_queue_family_index(vk::QUEUE_FAMILY_IGNORED)
                        .buffer(self.staging.buffer)
                        .offset(0)
                        .size(vk::WHOLE_SIZE);
                    device.cmd_pipeline_barrier(
                        buffer,
                        vk::PipelineStageFlags::TRANSFER,
                        vk::PipelineStageFlags::HOST,
                        vk::DependencyFlags::empty(),
                        &[],
                        std::slice::from_ref(&host_visible),
                        &[],
                    );
                }
                device.end_command_buffer(buffer).map_err(|e| {
                    self.context.note_vk_error(e);
                    format!("end_command_buffer {e:?}")
                })?;
            }
        }
        if clock {
            binds.sort_by(|a, b| b.1.total_cmp(&a.1));
            let top: Vec<String> = binds
                .iter()
                .take(8)
                .map(|(kind, total, first, n)| {
                    format!("{kind:?} {total:.1} ms/{n} (first {first:.1})")
                })
                .collect();
            crate::timing!(
                "record-phases bind {:.1} offsets+set {:.1} push {:.1} dispatch {:.1} \
barrier+copy {:.1} ms; slowest {:?}; dispatch by kind: {}",
                phases[0],
                phases[1],
                phases[2],
                phases[3],
                phases[4],
                slowest,
                top.join(", ")
            );
        }
        crate::timing!(
            "record-emit {:.1} ms for {} ops ({} submit chunks)",
            emit_staged.elapsed().as_secs_f64() * 1e3,
            self.plan.ops.len(),
            self.command_buffers.len()
        );
        Ok(())
    }

    /// # Safety
    ///
    /// `buffer` must be inside a `begin`/`end` pair.
    unsafe fn barrier(&self, buffer: vk::CommandBuffer) {
        // SAFETY: as `barrier_over`, which this defers to for the whole arena.
        unsafe { self.barrier_over(buffer, 0, vk::WHOLE_SIZE) }
    }

    /// [`Net::infer_raw`] for a plan with more than one input, one slice per binding.
    ///
    /// The recorded command buffer packs the inputs end to end from offset 0 in declaration
    /// order, so this is the mirror of `split_outputs`. Supertonic's sampler takes seven — a
    /// latent, two conditionings, the timestep shifts and two rotary angle tables — and getting
    /// them out of order would be a wrong answer at the right shape, so each is checked against
    /// its own binding rather than the total.
    pub fn infer_raw_many(&mut self, inputs: &[&[f32]]) -> Result<Vec<Vec<f32>>, String> {
        if inputs.len() != self.plan.inputs.len() {
            return Err(format!(
                "{} inputs for a plan that declares {}",
                inputs.len(),
                self.plan.inputs.len()
            ));
        }
        self.stage_inputs(inputs)?;
        self.submit()?;
        self.split_outputs()
    }

    /// Split the concatenated readback into one vector per output binding.
    ///
    /// The recorded command buffer packs the outputs end to end from offset 0 in the
    /// staging buffer, in declaration order, so this is the mirror of `record`.
    fn split_outputs(&self) -> Result<Vec<Vec<f32>>, String> {
        let mut outputs = Vec::with_capacity(self.plan.outputs.len());
        let mut at = 0usize;
        for binding in &self.plan.outputs {
            let len = binding.shape.len() as usize;
            let end = at.checked_add(len).ok_or("an output offset overflowed")?;
            let slice = self
                .output_scratch
                .get(at..end)
                .ok_or_else(|| format!("the readback is shorter than {end} elements"))?;
            outputs.push(slice.iter().map(|&h| preprocess::f16_to_f32(h)).collect());
            at = end;
        }
        Ok(outputs)
    }
}

/// Extend a pending-write byte range with one op's `(offset, size)` write.
///
/// `(0, u64::MAX)` is the unbounded marker (a zero-length or arena-overflowing range,
/// the same cases `record` falls back to the whole arena for): the union of anything
/// with an unbounded range is unbounded, and it stays that way.
fn dirty_union(
    dirty: Option<(u64, u64)>,
    offset: u64,
    size: u64,
    arena_size: u64,
) -> Option<(u64, u64)> {
    if size == 0 || offset + size > arena_size {
        return Some((0, u64::MAX));
    }
    match dirty {
        Some((0, u64::MAX)) => dirty,
        Some((lo, hi)) => Some((lo.min(offset), hi.max(offset + size))),
        None => Some((offset, offset + size)),
    }
}