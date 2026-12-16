//! Host-CPU Silero VAD v5 (16 kHz branch, graph id 32).
//!
//! Runs the 15-tensor `.maml` container emitted by `scripts/ml/maml_convert.py --graph
//! silero_vad_v5` over 16 kHz mono float32 PCM (`[-1, 1]`):
//!
//! * 512-sample frames (32 ms) with a 64-sample carried audio context (`576` input samples) and
//!   64-sample right reflect-padding (`640` samples).
//! * 256-tap STFT conv (hop 128 -> 4 frames x 129 magnitude bins).
//! * Four 1D encoder convolutions (`129 -> 128 -> 64 -> 64 -> 128`, kernel 3, pad 1, strides
//!   `[1, 2, 2, 1]`, ReLU) reducing `4 -> 4 -> 2 -> 1 -> 1`.
//! * Single-step 128-dim LSTM cell (PyTorch `i, f, g, o` gate layout) with carried `(h, c)` state.
//! * `ReLU(h)` -> `1x1` conv `[1, 128, 1]` + bias -> sigmoid speech probability in `(0, 1)`.
//!
//! Pure CPU by design: one 32 ms frame is ~680k MACs (<0.2 ms on a phone/watch core), avoiding
//! 31 Hz Vulkan submit/fence round trips and keeping VAD available even without Vulkan fp16.

use crate::weights::{graph, Reader, Weights};

/// Audio sample rate expected by the 16 kHz branch.
pub const SAMPLE_RATE: usize = 16_000;
/// Streaming PCM frame size (32 ms at 16 kHz).
pub const WINDOW_SAMPLES: usize = 512;
/// Carried audio context prepended before each 512-sample frame.
pub const CONTEXT_SAMPLES: usize = 64;
/// Model input length (`CONTEXT_SAMPLES + WINDOW_SAMPLES`).
pub const INPUT_SAMPLES: usize = CONTEXT_SAMPLES + WINDOW_SAMPLES;
/// Right reflect padding applied inside the STFT front end.
const REFLECT_PAD_RIGHT: usize = 64;
/// Padded waveform length entering the 256-tap STFT (`576 + 64 = 640`).
const PADDED_SAMPLES: usize = INPUT_SAMPLES + REFLECT_PAD_RIGHT;
/// STFT analysis window length.
const STFT_FILTER_LEN: usize = 256;
/// STFT hop length.
const STFT_HOP_LEN: usize = 128;
/// Real/imag STFT frequency bins (`256 / 2 + 1`).
const STFT_BINS: usize = 129;
/// STFT frames produced from `PADDED_SAMPLES` (`(640 - 256) / 128 + 1`).
const STFT_FRAMES: usize = (PADDED_SAMPLES - STFT_FILTER_LEN) / STFT_HOP_LEN + 1;
/// LSTM hidden and cell state width.
pub const HIDDEN: usize = 128;
/// Exact tensor count in `silero_vad_v5.maml` (graph id 32).
pub const TENSORS: usize = 15;
/// Default speech-probability threshold matching `sherpa-onnx`'s Silero VAD config.
pub const DEFAULT_THRESHOLD: f32 = 0.5;

/// Stateful CPU runner for Silero VAD v5 (16 kHz).
pub struct SileroVad {
    /// `[258, 256]` real (`0..129`) and imaginary (`129..258`) STFT basis rows.
    stft_basis: Vec<f32>,
    enc0_w: Vec<f32>,
    enc0_b: Vec<f32>,
    enc1_w: Vec<f32>,
    enc1_b: Vec<f32>,
    enc2_w: Vec<f32>,
    enc2_b: Vec<f32>,
    enc3_w: Vec<f32>,
    enc3_b: Vec<f32>,
    lstm_w_ih: Vec<f32>,
    lstm_w_hh: Vec<f32>,
    /// Pre-summed `bias_ih + bias_hh` (`[512]`, PyTorch `i, f, g, o` order).
    lstm_bias: [f32; 4 * HIDDEN],
    head_w: [f32; HIDDEN],
    head_b: f32,
    /// Trailing 64 samples from the previous 512-sample frame.
    context: [f32; CONTEXT_SAMPLES],
    /// LSTM hidden state `h` (`state[0]`).
    h: [f32; HIDDEN],
    /// LSTM cell state `c` (`state[1]`).
    c: [f32; HIDDEN],
}

impl SileroVad {
    /// Load Silero VAD v5 weights from an in-memory [`Weights`] parsed for [`graph::SILERO_VAD_V5`].
    pub fn from_weights(weights: &Weights) -> Result<Self, String> {
        if weights.graph_id != graph::SILERO_VAD_V5 {
            return Err(format!(
                "silero_vad graph_id {}, expected {}",
                weights.graph_id,
                graph::SILERO_VAD_V5
            ));
        }
        if weights.len() != TENSORS {
            return Err(format!("silero_vad has {} tensors, expected {TENSORS}", weights.len()));
        }
        Self::from_reader(&weights.reader())
    }

    /// Load Silero VAD v5 weights through a [`Reader`] (supports both [`Weights`] and `Streamed`).
    pub fn from_reader(reader: &Reader<'_>) -> Result<Self, String> {
        let stft_basis = reader.fp16(0, &[(2 * STFT_BINS) as u32, 1, STFT_FILTER_LEN as u32])?;
        let enc0_w = reader.fp16(1, &[128, STFT_BINS as u32, 3])?;
        let enc0_b = reader.fp16(2, &[128])?;
        let enc1_w = reader.fp16(3, &[64, 128, 3])?;
        let enc1_b = reader.fp16(4, &[64])?;
        let enc2_w = reader.fp16(5, &[64, 64, 3])?;
        let enc2_b = reader.fp16(6, &[64])?;
        let enc3_w = reader.fp16(7, &[128, 64, 3])?;
        let enc3_b = reader.fp16(8, &[128])?;
        let lstm_w_ih = reader.fp16(9, &[(4 * HIDDEN) as u32, HIDDEN as u32])?;
        let lstm_w_hh = reader.fp16(10, &[(4 * HIDDEN) as u32, HIDDEN as u32])?;
        let b_ih = reader.fp16(11, &[(4 * HIDDEN) as u32])?;
        let b_hh = reader.fp16(12, &[(4 * HIDDEN) as u32])?;
        let head_w_vec = reader.fp16(13, &[1, HIDDEN as u32, 1])?;
        let head_b_vec = reader.fp16(14, &[1])?;

        let mut lstm_bias = [0.0f32; 4 * HIDDEN];
        for i in 0..4 * HIDDEN {
            lstm_bias[i] = b_ih[i] + b_hh[i];
        }
        let mut head_w = [0.0f32; HIDDEN];
        head_w.copy_from_slice(&head_w_vec);

        Ok(Self {
            stft_basis,
            enc0_w,
            enc0_b,
            enc1_w,
            enc1_b,
            enc2_w,
            enc2_b,
            enc3_w,
            enc3_b,
            lstm_w_ih,
            lstm_w_hh,
            lstm_bias,
            head_w,
            head_b: head_b_vec[0],
            context: [0.0; CONTEXT_SAMPLES],
            h: [0.0; HIDDEN],
            c: [0.0; HIDDEN],
        })
    }

    /// Clear carried 64-sample audio context and LSTM `(h, c)` state.
    pub fn reset(&mut self) {
        self.context.fill(0.0);
        self.h.fill(0.0);
        self.c.fill(0.0);
    }

    /// Current LSTM hidden state `h` (length `128`).
    pub fn hidden_state(&self) -> &[f32; HIDDEN] {
        &self.h
    }

    /// Current LSTM cell state `c` (length `128`).
    pub fn cell_state(&self) -> &[f32; HIDDEN] {
        &self.c
    }

    /// Step over one 512-sample 16 kHz mono float32 frame, prepending the carried 64-sample
    /// context and updating both context and LSTM state. Returns speech probability in `(0, 1)`.
    pub fn step_frame(&mut self, frame: &[f32]) -> Result<f32, String> {
        if frame.len() != WINDOW_SAMPLES {
            return Err(format!("silero_vad frame len {}, expected {WINDOW_SAMPLES}", frame.len()));
        }
        let mut window = [0.0f32; INPUT_SAMPLES];
        window[..CONTEXT_SAMPLES].copy_from_slice(&self.context);
        window[CONTEXT_SAMPLES..].copy_from_slice(frame);
        self.context.copy_from_slice(&frame[WINDOW_SAMPLES - CONTEXT_SAMPLES..]);
        Ok(self.step_window_576(&window))
    }

    /// Classify one 512-sample frame as speech (`prob >= threshold`).
    pub fn is_speech(&mut self, frame: &[f32], threshold: f32) -> Result<bool, String> {
        Ok(self.step_frame(frame)? >= threshold)
    }

    /// Execute the exact 16 kHz ONNX graph over a pre-assembled 576-sample `[context | frame]`
    /// window, updating the LSTM `(h, c)` state and returning speech probability in `(0, 1)`.
    pub fn step_window_576(&mut self, input: &[f32; INPUT_SAMPLES]) -> f32 {
        // 1. Right reflect-pad by 64 samples (`[0..576] -> [0..640]`).
        let mut padded = [0.0f32; PADDED_SAMPLES];
        reflect_pad_right(input, &mut padded);

        // 2. 256-tap STFT conv (stride 128) -> magnitude `[129, 4]`.
        let mut mag = [0.0f32; STFT_BINS * STFT_FRAMES];
        for t in 0..STFT_FRAMES {
            let slice = &padded[t * STFT_HOP_LEN..t * STFT_HOP_LEN + STFT_FILTER_LEN];
            for bin in 0..STFT_BINS {
                let re_row = &self.stft_basis[bin * STFT_FILTER_LEN..(bin + 1) * STFT_FILTER_LEN];
                let im_row = &self.stft_basis
                    [(STFT_BINS + bin) * STFT_FILTER_LEN..(STFT_BINS + bin + 1) * STFT_FILTER_LEN];
                let re = dot(re_row, slice);
                let im = dot(im_row, slice);
                mag[bin * STFT_FRAMES + t] = (re * re + im * im).sqrt();
            }
        }

        // 3. Four 1D Conv + ReLU encoder blocks: 4 -> 4 -> 2 -> 1 -> 1.
        let mut e0 = [0.0f32; 128 * 4];
        conv1d_k3_p1_relu(&mag, STFT_BINS, 4, &self.enc0_w, &self.enc0_b, 128, 1, &mut e0);
        let mut e1 = [0.0f32; 64 * 2];
        conv1d_k3_p1_relu(&e0, 128, 4, &self.enc1_w, &self.enc1_b, 64, 2, &mut e1);
        let mut e2 = [0.0f32; 64];
        conv1d_k3_p1_relu(&e1, 64, 2, &self.enc2_w, &self.enc2_b, 64, 2, &mut e2);
        let mut e3 = [0.0f32; HIDDEN];
        conv1d_k3_p1_relu(&e2, 64, 1, &self.enc3_w, &self.enc3_b, HIDDEN, 1, &mut e3);

        // 4. Single-step LSTM cell (PyTorch gate order: i, f, g, o).
        let mut gates = self.lstm_bias;
        for (g, gate) in gates.iter_mut().enumerate() {
            let row_ih = &self.lstm_w_ih[g * HIDDEN..(g + 1) * HIDDEN];
            let row_hh = &self.lstm_w_hh[g * HIDDEN..(g + 1) * HIDDEN];
            *gate += dot(row_ih, &e3) + dot(row_hh, &self.h);
        }
        for j in 0..HIDDEN {
            let gi = sigmoid(gates[j]);
            let gf = sigmoid(gates[HIDDEN + j]);
            let gg = gates[2 * HIDDEN + j].tanh();
            let go = sigmoid(gates[3 * HIDDEN + j]);
            let c_new = gf * self.c[j] + gi * gg;
            self.c[j] = c_new;
            self.h[j] = go * c_new.tanh();
        }

        // 5. Decoder head: ReLU(h) -> 1x1 conv -> sigmoid.
        let mut logit = self.head_b;
        for j in 0..HIDDEN {
            let hv = self.h[j];
            if hv > 0.0 {
                logit += self.head_w[j] * hv;
            }
        }
        sigmoid(logit)
    }
}

/// ONNX `Pad(mode="reflect")` on the right edge: mirrors `input[N-2], input[N-3], ...`.
fn reflect_pad_right(input: &[f32; INPUT_SAMPLES], out: &mut [f32; PADDED_SAMPLES]) {
    out[..INPUT_SAMPLES].copy_from_slice(input);
    for i in 0..REFLECT_PAD_RIGHT {
        out[INPUT_SAMPLES + i] = input[INPUT_SAMPLES - 2 - i];
    }
}

#[inline]
fn dot(a: &[f32], b: &[f32]) -> f32 {
    let mut sum = 0.0f32;
    for (&x, &y) in a.iter().zip(b.iter()) {
        sum += x * y;
    }
    sum
}

#[inline]
fn sigmoid(x: f32) -> f32 {
    1.0 / (1.0 + (-x).exp())
}

/// Channel-major 1D convolution with `kernel = 3`, `pad = 1`, `dilation = 1`, fused ReLU.
#[allow(clippy::too_many_arguments)]
fn conv1d_k3_p1_relu(
    input: &[f32],
    c_in: usize,
    l_in: usize,
    weight: &[f32],
    bias: &[f32],
    c_out: usize,
    stride: usize,
    out: &mut [f32],
) {
    let l_out = (l_in + 2 - 3) / stride + 1;
    debug_assert_eq!(out.len(), c_out * l_out);
    for oc in 0..c_out {
        let b = bias[oc];
        let w_oc = &weight[oc * c_in * 3..(oc + 1) * c_in * 3];
        for t in 0..l_out {
            let center = t * stride;
            let mut acc = b;
            for ic in 0..c_in {
                let x_row = &input[ic * l_in..(ic + 1) * l_in];
                let w = &w_oc[ic * 3..(ic + 1) * 3];
                if center > 0 {
                    acc += w[0] * x_row[center - 1];
                }
                acc += w[1] * x_row[center];
                if center + 1 < l_in {
                    acc += w[2] * x_row[center + 1];
                }
            }
            out[oc * l_out + t] = acc.max(0.0);
        }
    }
}

#[cfg(test)]
#[path = "silero_vad_tests.rs"]
mod tests;
