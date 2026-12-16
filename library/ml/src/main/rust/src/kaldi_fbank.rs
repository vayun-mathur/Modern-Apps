//! Kaldi-compatible 80-dim log-mel filterbank extractor, on the CPU.
//!
//! Matches `kaldi-native-fbank` as configured by `sherpa-onnx` for streaming Zipformer:
//! 16 kHz mono PCM normalized to `[-1.0, 1.0]`, 25 ms Povey window (400 samples), 10 ms hop
//! (160 samples), DC offset removal, 0.97 preemphasis, 512-point power spectrum, 80 mel-domain
//! triangles spanning 20..7600 Hz (`high_freq = -400` relative to Nyquist), `ln(max(e, EPSILON))`,
//! `snip_edges = false` (half-sample boundary reflection), and 39-frame chunks / 32-frame hop
//! with tail flush. Shares [`crate::microfrontend::fft`] and [`crate::microfrontend::fft_tables`].

use crate::microfrontend::{fft, fft_tables};

/// Samples per second expected by streaming Zipformer.
pub const SAMPLE_RATE: u32 = 16_000;
/// Analysis window length: 25 ms at 16 kHz.
pub const WINDOW_SAMPLES: usize = 400;
/// Frame hop length: 10 ms at 16 kHz.
pub const HOP_SAMPLES: usize = 160;
/// Next power of two at or above [`WINDOW_SAMPLES`].
pub const FFT_SIZE: usize = 512;
/// One-sided spectrum bin count (`FFT_SIZE / 2 + 1`).
pub const FFT_BINS: usize = FFT_SIZE / 2 + 1;
/// Mel channels per frame.
pub const NUM_MEL_BINS: usize = 80;
/// Default low frequency cutoff in Hz (`sherpa-onnx` default).
pub const LOW_FREQ: f32 = 20.0;
/// Default high frequency cutoff in Hz (negative = offset from Nyquist, so 7600 Hz at 16 kHz).
pub const HIGH_FREQ: f32 = -400.0;
/// Default Kaldi preemphasis coefficient.
pub const PREEMPH_COEFF: f32 = 0.97;
/// Fbank frames consumed per streaming Zipformer encoder chunk (`T = 39`).
pub const CHUNK_FRAMES: usize = 39;
/// Fbank frames advanced between consecutive encoder chunks (`decode_chunk_len = 32`).
pub const CHUNK_HOP: usize = 32;
/// Standard trailing zero-padding for tail flush (`0.66 s` at 16 kHz, per `zipformer_greedy.py`).
pub const DEFAULT_TAIL_PAD_SAMPLES: usize = 10_560;

/// Configuration for [`KaldiFbank`].
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct KaldiFbankConfig {
    /// Audio sample rate in Hz.
    pub sample_rate: u32,
    /// Analysis window length in samples (25 ms -> 400).
    pub window_samples: usize,
    /// Hop length in samples (10 ms -> 160).
    pub hop_samples: usize,
    /// Power-of-two FFT size >= `window_samples` (512).
    pub fft_size: usize,
    /// Number of mel filterbank bins (80).
    pub num_mel_bins: usize,
    /// Low mel cutoff in Hz (20.0).
    pub low_freq: f32,
    /// High mel cutoff in Hz; `<= 0.0` is an offset from Nyquist (`nyquist + high_freq`).
    pub high_freq: f32,
    /// Per-frame preemphasis coefficient in `[0.0, 1.0]` (0.97).
    pub preemph_coeff: f32,
    /// Subtract each frame's mean before preemphasis and windowing (Kaldi default: `true`).
    pub remove_dc_offset: bool,
    /// When `false`, reflect waveform boundaries so frame count depends only on `hop_samples`.
    pub snip_edges: bool,
    /// Frames per emitted streaming chunk (39 for Zipformer).
    pub chunk_frames: usize,
    /// Frames consumed per emitted streaming chunk (32 for Zipformer).
    pub chunk_hop: usize,
}

/// Pinned streaming Zipformer fbank configuration (`sherpa-onnx` defaults).
pub const ZIPFORMER_FBANK: KaldiFbankConfig = KaldiFbankConfig {
    sample_rate: SAMPLE_RATE,
    window_samples: WINDOW_SAMPLES,
    hop_samples: HOP_SAMPLES,
    fft_size: FFT_SIZE,
    num_mel_bins: NUM_MEL_BINS,
    low_freq: LOW_FREQ,
    high_freq: HIGH_FREQ,
    preemph_coeff: PREEMPH_COEFF,
    remove_dc_offset: true,
    snip_edges: false,
    chunk_frames: CHUNK_FRAMES,
    chunk_hop: CHUNK_HOP,
};

impl Default for KaldiFbankConfig {
    fn default() -> Self {
        ZIPFORMER_FBANK
    }
}

/// Kaldi mel scale: `1127 * ln(1 + hz / 700)` in `f32`, matching `kaldi-native-fbank`.
#[inline]
pub fn mel_scale(hz: f32) -> f32 {
    1127.0f32 * (hz / 700.0f32).ln_1p()
}

/// Symmetric Povey window: `(0.5 - 0.5 * cos(2 * pi * i / (N - 1)))^0.85`.
///
/// Matches Kaldi's `FeatureWindowFunction` (`window_type = "povey"`).
pub fn povey_window(window_samples: usize) -> Vec<f32> {
    if window_samples == 0 {
        return Vec::new();
    }
    if window_samples == 1 {
        return vec![1.0];
    }
    let step = std::f64::consts::TAU / (window_samples - 1) as f64;
    (0..window_samples)
        .map(|i| {
            let hann = (0.5 - 0.5 * (step * i as f64).cos()).max(0.0);
            hann.powf(0.85) as f32
        })
        .collect()
}

/// One sparse triangular mel filter: contiguous non-zero FFT bins starting at `first_bin`.
#[derive(Clone, Debug, PartialEq)]
pub struct MelFilter {
    /// First FFT bin index with a non-zero weight (or 0 if the filter is empty).
    pub first_bin: usize,
    /// Weights for consecutive FFT bins `first_bin .. first_bin + weights.len()`.
    pub weights: Vec<f32>,
}

/// Build the Kaldi mel-domain triangular filterbank matching `kaldi-native-fbank`'s `MelBanks`.
///
/// Triangles are linear in **mel** frequency (not Hz) over FFT bins `0 .. fft_size / 2`.
pub fn mel_filterbank(config: &KaldiFbankConfig) -> Result<Vec<MelFilter>, String> {
    if config.sample_rate == 0 || config.num_mel_bins == 0 || config.fft_size < 2 {
        return Err("mel filterbank needs non-zero sample_rate, num_mel_bins, fft_size".into());
    }
    let nyquist = 0.5 * config.sample_rate as f32;
    let high_freq =
        if config.high_freq <= 0.0 { nyquist + config.high_freq } else { config.high_freq };
    if !config.low_freq.is_finite()
        || !high_freq.is_finite()
        || config.low_freq < 0.0
        || high_freq <= config.low_freq
        || high_freq > nyquist
    {
        return Err(format!(
            "invalid mel band {}..{} Hz for Nyquist {nyquist} Hz",
            config.low_freq, high_freq
        ));
    }

    let mel_low = mel_scale(config.low_freq);
    let mel_high = mel_scale(high_freq);
    let mel_delta = (mel_high - mel_low) / (config.num_mel_bins + 1) as f32;
    let fft_bin_width = config.sample_rate as f32 / config.fft_size as f32;
    let num_fft_bins = config.fft_size / 2;

    let mut filters = Vec::with_capacity(config.num_mel_bins);
    for bin in 0..config.num_mel_bins {
        let left_mel = mel_low + bin as f32 * mel_delta;
        let center_mel = mel_low + (bin + 1) as f32 * mel_delta;
        let right_mel = mel_low + (bin + 2) as f32 * mel_delta;
        let mut first_bin = None;
        let mut last_bin = 0usize;
        let mut weights = Vec::new();
        for i in 0..num_fft_bins {
            let mel = mel_scale(fft_bin_width * i as f32);
            let up = (mel - left_mel) / (center_mel - left_mel);
            let down = (right_mel - mel) / (right_mel - center_mel);
            let w = up.min(down).max(0.0);
            if w > 0.0 {
                if first_bin.is_none() {
                    first_bin = Some(i);
                }
                last_bin = i;
            }
            if first_bin.is_some() {
                weights.push(w);
            }
        }
        if let Some(first) = first_bin {
            weights.truncate(last_bin - first + 1);
            filters.push(MelFilter { first_bin: first, weights });
        } else {
            filters.push(MelFilter { first_bin: 0, weights: Vec::new() });
        }
    }
    Ok(filters)
}

/// First waveform sample index of `frame` (may be negative when `snip_edges == false`).
#[inline]
pub fn first_sample_of_frame(frame: usize, config: &KaldiFbankConfig) -> isize {
    let shift = config.hop_samples as isize;
    if config.snip_edges {
        frame as isize * shift
    } else {
        let midpoint = frame as isize * shift + shift / 2;
        midpoint - (config.window_samples as isize) / 2
    }
}

/// Total frames producible from `num_samples` samples (matching Kaldi's `NumFrames`).
///
/// When `flush` is `false` (streaming before `input_finished`), only frames whose analysis window
/// does not run past `num_samples` are counted. When `flush` is `true`, `snip_edges == false`
/// reflects the right boundary and returns `(num_samples + hop / 2) / hop`.
pub fn num_frames(num_samples: usize, config: &KaldiFbankConfig, flush: bool) -> usize {
    if config.hop_samples == 0 || config.window_samples == 0 || num_samples == 0 {
        return 0;
    }
    if config.snip_edges {
        if num_samples < config.window_samples {
            0
        } else {
            1 + (num_samples - config.window_samples) / config.hop_samples
        }
    } else {
        let mut count = (num_samples + config.hop_samples / 2) / config.hop_samples;
        if flush {
            return count;
        }
        while count > 0 {
            let end = first_sample_of_frame(count - 1, config) + config.window_samples as isize;
            if end <= num_samples as isize {
                break;
            }
            count -= 1;
        }
        count
    }
}

/// Reflect an out-of-range sample index into `0..total_samples` using Kaldi's half-sample mirror
/// (`-1 -> 0`, `-2 -> 1`, `N -> N - 1`, `N + 1 -> N - 2`).
#[inline]
fn reflect_index(mut idx: isize, total_samples: isize) -> usize {
    while idx < 0 || idx >= total_samples {
        if idx < 0 {
            idx = -idx - 1;
        }
        if idx >= total_samples {
            idx = 2 * total_samples - 1 - idx;
        }
    }
    idx as usize
}

/// Streaming Kaldi-compatible 80-dim log-mel extractor with Zipformer chunk queuing.
pub struct KaldiFbank {
    config: KaldiFbankConfig,
    window: Vec<f32>,
    filters: Vec<MelFilter>,
    twiddles: Vec<[f32; 2]>,
    reversed: Vec<u32>,
    /// Unconsumed waveform samples starting at global sample index `waveform_offset`.
    pending: Vec<f32>,
    waveform_offset: usize,
    total_samples: usize,
    next_frame: usize,
    finished: bool,
    /// Queued fbank frames (`num_mel_bins` floats per frame) not yet consumed by chunks/drains.
    frames: Vec<f32>,
    /// Reusable per-frame scratch buffers.
    frame_buf: Vec<f32>,
    scratch: Vec<[f32; 2]>,
    power: Vec<f32>,
}

impl KaldiFbank {
    /// Construct a new streaming extractor for `config`.
    pub fn new(config: KaldiFbankConfig) -> Result<Self, String> {
        if config.window_samples == 0 || config.hop_samples == 0 {
            return Err("kaldi fbank needs non-zero window_samples and hop_samples".into());
        }
        if config.fft_size < 2
            || config.fft_size < config.window_samples
            || !config.fft_size.is_power_of_two()
        {
            return Err(format!(
                "fft_size {} must be a power of two >= {}",
                config.fft_size, config.window_samples
            ));
        }
        if !(0.0..=1.0).contains(&config.preemph_coeff) {
            return Err(format!("preemph_coeff {} must be in [0, 1]", config.preemph_coeff));
        }
        if config.chunk_frames == 0 || config.chunk_hop == 0 {
            return Err("chunk_frames and chunk_hop must be non-zero".into());
        }
        let filters = mel_filterbank(&config)?;
        let window = povey_window(config.window_samples);
        let (twiddles, reversed) = fft_tables(config.fft_size);
        Ok(Self {
            window,
            filters,
            twiddles,
            reversed,
            pending: Vec::with_capacity(config.window_samples + config.hop_samples),
            waveform_offset: 0,
            total_samples: 0,
            next_frame: 0,
            finished: false,
            frames: Vec::new(),
            frame_buf: vec![0.0; config.window_samples],
            scratch: vec![[0.0, 0.0]; config.fft_size],
            power: vec![0.0; config.fft_size / 2 + 1],
            config,
        })
    }

    /// Construct an extractor with the pinned [`ZIPFORMER_FBANK`] parameters.
    pub fn zipformer() -> Result<Self, String> {
        Self::new(ZIPFORMER_FBANK)
    }

    /// Active configuration.
    pub fn config(&self) -> KaldiFbankConfig {
        self.config
    }

    /// Reset waveform, frame queue, and finished flag for a fresh utterance.
    pub fn reset(&mut self) {
        self.pending.clear();
        self.waveform_offset = 0;
        self.total_samples = 0;
        self.next_frame = 0;
        self.finished = false;
        self.frames.clear();
    }

    /// Number of queued fbank frames currently buffered.
    pub fn frames_queued(&self) -> usize {
        self.frames.len() / self.config.num_mel_bins
    }

    /// Total frames computed since construction or the last [`Self::reset`].
    pub fn total_frames_emitted(&self) -> usize {
        self.next_frame
    }

    /// Number of complete `chunk_frames`-wide chunks currently ready to pop.
    pub fn chunks_ready(&self) -> usize {
        let avail = self.frames_queued();
        if avail < self.config.chunk_frames {
            0
        } else {
            (avail - self.config.chunk_frames) / self.config.chunk_hop + 1
        }
    }

    /// Push 16 kHz mono float32 PCM samples (`[-1.0, 1.0]`) and compute all ready frames.
    ///
    /// Returns the number of newly computed fbank frames. No-op after [`Self::input_finished`]
    /// until [`Self::reset`] is called.
    pub fn accept_waveform(&mut self, samples: &[f32]) -> usize {
        if self.finished || samples.is_empty() {
            return 0;
        }
        self.pending.extend_from_slice(samples);
        self.total_samples += samples.len();
        let target = num_frames(self.total_samples, &self.config, false);
        let produced = self.compute_up_to(target);
        self.trim_consumed_waveform();
        produced
    }

    /// Flush trailing frames at end-of-utterance (reflecting the right edge when
    /// `snip_edges == false`). Returns the number of newly computed frames.
    pub fn input_finished(&mut self) -> usize {
        if self.finished {
            return 0;
        }
        self.finished = true;
        let target = num_frames(self.total_samples, &self.config, true);
        self.compute_up_to(target)
    }

    /// Append `tail_pad_samples` zero samples (e.g. [`DEFAULT_TAIL_PAD_SAMPLES`] = 0.66 s)
    /// and then call [`Self::input_finished`], flushing final tokens past Zipformer's
    /// 7-frame right-context lookahead and chunk boundary.
    pub fn finish_with_tail_pad(&mut self, tail_pad_samples: usize) -> usize {
        let mut produced = 0;
        if tail_pad_samples > 0 && !self.finished {
            let zeros = vec![0.0f32; tail_pad_samples];
            produced += self.accept_waveform(&zeros);
        }
        produced + self.input_finished()
    }

    /// Copy the next `[chunk_frames, num_mel_bins]` chunk into `out` and advance by `chunk_hop`
    /// frames. Returns `false` if fewer than `chunk_frames` are queued.
    pub fn pop_chunk(&mut self, out: &mut Vec<f32>) -> bool {
        let mels = self.config.num_mel_bins;
        let chunk_elems = self.config.chunk_frames * mels;
        if self.frames.len() < chunk_elems {
            return false;
        }
        out.clear();
        out.extend_from_slice(&self.frames[..chunk_elems]);
        let drop_elems = self.config.chunk_hop * mels;
        self.frames.drain(..drop_elems);
        true
    }

    /// Drain all queued frames into `out` (row-major `[frames, num_mel_bins]`), returning the
    /// number of drained frames.
    pub fn drain_frames(&mut self, out: &mut Vec<f32>) -> usize {
        let count = self.frames_queued();
        out.extend_from_slice(&self.frames);
        self.frames.clear();
        count
    }

    /// One-shot batch extraction for a complete utterance (`reset` + `accept_waveform` +
    /// `input_finished`). Appends `[frames, num_mel_bins]` to `out` and returns the frame count.
    pub fn extract(&mut self, waveform: &[f32], out: &mut Vec<f32>) -> usize {
        self.reset();
        self.accept_waveform(waveform);
        self.input_finished();
        self.drain_frames(out)
    }

    fn compute_up_to(&mut self, target_frames: usize) -> usize {
        if target_frames <= self.next_frame {
            return 0;
        }
        let produced = target_frames - self.next_frame;
        self.frames.reserve(produced * self.config.num_mel_bins);
        for frame in self.next_frame..target_frames {
            self.compute_frame(frame);
        }
        self.next_frame = target_frames;
        produced
    }

    fn trim_consumed_waveform(&mut self) {
        let keep_from = first_sample_of_frame(self.next_frame, &self.config).max(0) as usize;
        if keep_from > self.waveform_offset {
            let drop = (keep_from - self.waveform_offset).min(self.pending.len());
            self.pending.drain(..drop);
            self.waveform_offset += drop;
        }
    }

    fn compute_frame(&mut self, frame: usize) {
        let start = first_sample_of_frame(frame, &self.config);
        let total = self.total_samples as isize;
        let offset = self.waveform_offset;
        let win_len = self.config.window_samples;

        for i in 0..win_len {
            let global = reflect_index(start + i as isize, total);
            debug_assert!(global >= offset, "trimmed sample {global} < offset {offset}");
            self.frame_buf[i] = self.pending[global - offset];
        }

        if self.config.remove_dc_offset {
            let mean = self.frame_buf.iter().copied().sum::<f32>() / win_len as f32;
            for v in &mut self.frame_buf {
                *v -= mean;
            }
        }

        let preemph = self.config.preemph_coeff;
        if preemph != 0.0 {
            for i in (1..win_len).rev() {
                self.frame_buf[i] -= preemph * self.frame_buf[i - 1];
            }
            self.frame_buf[0] -= preemph * self.frame_buf[0];
        }

        for (slot, (&s, &w)) in
            self.scratch.iter_mut().zip(self.frame_buf.iter().zip(self.window.iter()))
        {
            *slot = [s * w, 0.0];
        }
        for slot in self.scratch.iter_mut().skip(win_len) {
            *slot = [0.0, 0.0];
        }

        fft(&mut self.scratch, &self.twiddles, &self.reversed);

        for (bin, slot) in self.power.iter_mut().enumerate() {
            let [re, im] = self.scratch[bin];
            *slot = re * re + im * im;
        }

        for filter in &self.filters {
            let mut energy = 0.0f32;
            for (k, &w) in filter.weights.iter().enumerate() {
                energy += w * self.power[filter.first_bin + k];
            }
            self.frames.push(energy.max(f32::EPSILON).ln());
        }
    }
}

#[cfg(test)]
#[path = "kaldi_fbank_tests.rs"]
mod tests;
