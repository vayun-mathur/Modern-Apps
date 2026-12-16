//! Host-read scalar tables and streaming cache state for [`super::zipformer`].

use super::{
    COMBINER_PAIRS, CONV_CACHE_LEN, LAYERS_PER_STACK, LEFT_CONTEXT_LEN, MODEL_DIM, QK_DIM,
    STACK_FRAMES, TOTAL_LAYERS, T_BASIC_NORM_EPS, T_BYPASS_SCALES, T_COMBINER_SCALES, VAL_DIM,
};
use crate::nets::CAUSAL_LEN_LANE;
use crate::weights::Reader;

/// Host-read scalar tables unpacked from tensors `t1..t3` of `zipformer_encoder.maml`.
#[derive(Clone, Debug)]
pub struct EncoderScalars {
    /// Per-layer `exp(log_eps)` for `BasicNorm` (`t1`, `[10]`).
    pub basic_norm_eps: [f32; TOTAL_LAYERS],
    /// Per-layer `BypassModule` residual blend scales (`t2`, `[10]`).
    pub bypass_scales: [f32; TOTAL_LAYERS],
    /// `(a, b)` combiner weights for `out_combiner{,_1,_2}`, `skip_modules.4`, `out_combiner_3`.
    pub combiner_scales: [[f32; 2]; COMBINER_PAIRS],
}

impl Default for EncoderScalars {
    fn default() -> Self {
        Self {
            basic_norm_eps: [10.0; TOTAL_LAYERS],
            bypass_scales: [0.5; TOTAL_LAYERS],
            combiner_scales: [[0.5, 0.5]; COMBINER_PAIRS],
        }
    }
}

impl EncoderScalars {
    /// Read the three small host-scalar tables from a parsed `zipformer_encoder.maml`.
    pub fn read(reader: &Reader<'_>) -> Result<Self, String> {
        let eps_vec = reader.fp16(T_BASIC_NORM_EPS, &[TOTAL_LAYERS as u32])?;
        let bypass_vec = reader.fp16(T_BYPASS_SCALES, &[TOTAL_LAYERS as u32])?;
        let comb_vec = reader.fp16(T_COMBINER_SCALES, &[COMBINER_PAIRS as u32, 2])?;
        let mut basic_norm_eps = [0.0f32; TOTAL_LAYERS];
        let mut bypass_scales = [0.0f32; TOTAL_LAYERS];
        let mut combiner_scales = [[0.0f32; 2]; COMBINER_PAIRS];
        basic_norm_eps.copy_from_slice(&eps_vec);
        bypass_scales.copy_from_slice(&bypass_vec);
        for (i, pair) in combiner_scales.iter_mut().enumerate() {
            pair[0] = comb_vec[i * 2];
            pair[1] = comb_vec[i * 2 + 1];
        }
        Ok(Self { basic_norm_eps, bypass_scales, combiner_scales })
    }
}

/// Encode a frame counter into two fp16-exact lanes `[lo, hi]` (`lo + 2048 * hi`).
pub fn encode_cached_len(len: u32) -> [f32; 2] {
    [(len % CAUSAL_LEN_LANE) as f32, (len / CAUSAL_LEN_LANE) as f32]
}

/// Streaming cache state across consecutive 39-frame chunks for all 10 encoder layers.
#[derive(Clone, Debug)]
pub struct EncoderState {
    pub cached_len: [u32; TOTAL_LAYERS],
    pub cached_len_lanes: [[f32; 2]; TOTAL_LAYERS],
    pub cached_avg: Vec<Vec<f32>>,
    pub cached_key: Vec<Vec<f32>>,
    pub cached_val: Vec<Vec<f32>>,
    pub cached_val2: Vec<Vec<f32>>,
    pub cached_conv1: Vec<Vec<f32>>,
    pub cached_conv2: Vec<Vec<f32>>,
}

impl Default for EncoderState {
    fn default() -> Self {
        Self::new()
    }
}

impl EncoderState {
    /// Zero-initialized streaming state (cold start, `cached_len = 0`).
    pub fn new() -> Self {
        let mut cached_avg = Vec::with_capacity(TOTAL_LAYERS);
        let mut cached_key = Vec::with_capacity(TOTAL_LAYERS);
        let mut cached_val = Vec::with_capacity(TOTAL_LAYERS);
        let mut cached_val2 = Vec::with_capacity(TOTAL_LAYERS);
        let mut cached_conv1 = Vec::with_capacity(TOTAL_LAYERS);
        let mut cached_conv2 = Vec::with_capacity(TOTAL_LAYERS);
        for g in 0..TOTAL_LAYERS {
            let lctx = LEFT_CONTEXT_LEN[g / LAYERS_PER_STACK] as usize;
            cached_avg.push(vec![0.0; MODEL_DIM]);
            cached_key.push(vec![0.0; (QK_DIM as usize) * lctx]);
            cached_val.push(vec![0.0; (VAL_DIM as usize) * lctx]);
            cached_val2.push(vec![0.0; (VAL_DIM as usize) * lctx]);
            cached_conv1.push(vec![0.0; MODEL_DIM * (CONV_CACHE_LEN as usize)]);
            cached_conv2.push(vec![0.0; MODEL_DIM * (CONV_CACHE_LEN as usize)]);
        }
        Self {
            cached_len: [0; TOTAL_LAYERS],
            cached_len_lanes: [[0.0, 0.0]; TOTAL_LAYERS],
            cached_avg,
            cached_key,
            cached_val,
            cached_val2,
            cached_conv1,
            cached_conv2,
        }
    }

    /// Assemble the 71 input slices in [`crate::nets::Plan::inputs`] order for one `[39, 80]` chunk.
    pub fn plan_inputs<'a>(&'a self, chunk: &'a [f32]) -> Vec<&'a [f32]> {
        let mut inputs = Vec::with_capacity(1 + TOTAL_LAYERS * 7);
        inputs.push(chunk);
        for g in 0..TOTAL_LAYERS {
            inputs.push(&self.cached_len_lanes[g]);
            inputs.push(&self.cached_avg[g]);
            inputs.push(&self.cached_key[g]);
            inputs.push(&self.cached_val[g]);
            inputs.push(&self.cached_val2[g]);
            inputs.push(&self.cached_conv1[g]);
            inputs.push(&self.cached_conv2[g]);
        }
        inputs
    }

    /// Update streaming caches from the 61 plan outputs and advance `cached_len` by `STACK_FRAMES[s]`.
    pub fn apply_outputs(&mut self, outputs: &[Vec<f32>]) -> Result<(), String> {
        let expected = 1 + TOTAL_LAYERS * 6;
        if outputs.len() != expected {
            return Err(format!("zipformer outputs: got {}, expected {expected}", outputs.len()));
        }
        for g in 0..TOTAL_LAYERS {
            let base = 1 + g * 6;
            self.cached_avg[g].clone_from(&outputs[base]);
            self.cached_key[g].clone_from(&outputs[base + 1]);
            self.cached_val[g].clone_from(&outputs[base + 2]);
            self.cached_val2[g].clone_from(&outputs[base + 3]);
            self.cached_conv1[g].clone_from(&outputs[base + 4]);
            self.cached_conv2[g].clone_from(&outputs[base + 5]);
            self.cached_len[g] += STACK_FRAMES[g / LAYERS_PER_STACK];
            self.cached_len_lanes[g] = encode_cached_len(self.cached_len[g]);
        }
        Ok(())
    }
}
