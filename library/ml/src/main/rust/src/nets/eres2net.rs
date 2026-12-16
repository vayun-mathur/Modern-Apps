//! 3D-Speaker ERes2Net (`3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx`), the 192-d speaker
//! embedding `:rewind` clusters speakers by.
//!
//! # Shape of the network
//!
//! A 2D Res2Net-style backbone with Attentional Feature Fusion (AFF) inside stages 3-4 and across
//! stage transitions (`fuse_mode12`, `fuse_mode123`, `fuse_mode1234`), followed by unbiased
//! temporal statistics pooling (`mean || std`) and a single linear projection (`seg_1`):
//!
//! ```text
//! input    [1, 80, T]              (Kaldi 80-bin log-mel, global-mean subtracted, transposed)
//! conv1    [32, 80, T]             3x3 s=1 p=1 + ReLU
//! layer1   [64, 80, T]             3 Res2Net blocks (planes=16, out=64, no AFF)
//! layer2   [128, 40, T2]           4 Res2Net blocks (planes=32, out=128, stride 2, no AFF)
//! fuse12   [128, 40, T2]           AFF(layer2, layer1_downsample(layer1))
//! layer3   [256, 20, T3]           6 Res2Net blocks (planes=64, out=256, stride 2, AFF mid=16)
//! fuse123  [256, 20, T3]           AFF(layer3, layer2_downsample(fuse12))
//! layer4   [512, 10, T4]           3 Res2Net blocks (planes=128, out=512, stride 2, AFF mid=32)
//! fuse1234 [512, 10, T4]           AFF(layer4, layer3_downsample(fuse123))
//! pool     [10240]                 host-CPU mean(axis=W) || unbiased_std(axis=W, eps=1e-8)
//! seg_1    [192]                   host-CPU linear [192, 10240] + bias (unnormalised)
//! ```
//!
//! # Runtime lowering notes
//!
//! * **No custom shaders.** Every `Clip(0, 20)` runs via [`Builder::clamp`] against shared tensor
//!   `t0 = [0.0, 20.0]`; every AFF `x * sigmoid(x)` fuses into `local_att.0` as [`Act::Swish`];
//!   every AFF `tanh(u)` runs via [`Builder::softcap`] at `cap = 1.0`, followed by `w = u + 1`
//!   and `2 - w` via [`Builder::affine`].
//! * **Host-CPU statistics pooling and `seg_1` head.** Keeping `[512, 10, T4] -> [10240] -> [192]`
//!   on the host computes Bessel-corrected variance in `f64` with zero fp16 precision loss and
//!   keeps the 3.93 MB `seg_1.weight` out of Vulkan's weights upload (uploaded via
//!   `Reshaped::windowed`).

use crate::weights::Reader;

use super::{Act, Builder, Id, Plan, Shape, WeightSource};

/// Mel filterbank bins per frame (`KaldiFbank` 80-dim).
pub const FEATURE_DIM: u32 = 80;
/// Speaker embedding dimension emitted by `seg_1`.
pub const EMBEDDING_DIM: u32 = 192;
/// Channels out of `fuse_mode1234`.
pub const POOL_CHANNELS: u32 = 512;
/// Frequency bins surviving three stride-2 halvings (`80 -> 40 -> 20 -> 10`).
pub const POOL_FREQ: u32 = 10;
/// Flattened `mean || std` vector length entering `seg_1` (`512 * 10 * 2`).
pub const POOL_DIM: usize = (POOL_CHANNELS * POOL_FREQ * 2) as usize;
/// Total tensors in `eres2net.maml` (`t0` clip + 96 conv pairs + `seg_1` weight/bias).
pub const TENSORS: usize = 195;
/// Tensor index of `seg_1.weight` (`[192, 10240]`).
pub const HEAD_WEIGHT_INDEX: usize = 193;
/// Tensor index of `seg_1.bias` (`[192]`).
pub const HEAD_BIAS_INDEX: usize = 194;
/// Minimum fbank frames so `out_frames(T) >= 2` (required for unbiased `/(T4 - 1)` std).
pub const MIN_FRAMES: u32 = 9;
/// Light initial frame count when warming the `Reshaped` plan (1 s of speech).
pub const DEFAULT_FRAMES: u32 = 100;
/// Minimum 16 kHz samples yielding `>= MIN_FRAMES` Kaldi fbank frames (`snip_edges = false`).
pub const MIN_SAMPLES: usize = 1_360;
/// Maximum 16 kHz samples accepted per utterance (10 s cap, bounding arena RAM on watch/phone).
pub const MAX_SAMPLES: usize = 160_000;
/// Numerical floor inside `sqrt(var + eps)` in `/pool/Sqrt`.
pub const STATS_EPS: f64 = 1e-8;

/// Temporal width out of `fuse_mode1234` after three stride-2 halvings.
pub const fn out_frames(frames: u32) -> u32 {
    frames.div_ceil(2).div_ceil(2).div_ceil(2)
}

/// Apply `feature_normalize_type: global-mean` and transpose `[frames, 80]` to `[1, 80, frames]`.
pub fn prepare_fbank(fbank: &[f32], frames: usize) -> Result<Vec<f32>, String> {
    let bins = FEATURE_DIM as usize;
    if frames < MIN_FRAMES as usize {
        return Err(format!("eres2net needs at least {MIN_FRAMES} fbank frames, got {frames}"));
    }
    let expected = frames
        .checked_mul(bins)
        .ok_or_else(|| format!("fbank shape [{frames}, {bins}] overflows"))?;
    if fbank.len() != expected {
        return Err(format!(
            "{} fbank values, expected {expected} for {frames} frames",
            fbank.len()
        ));
    }
    let mut out = vec![0.0f32; expected];
    let inv_t = 1.0f64 / frames as f64;
    for bin in 0..bins {
        let mut sum = 0.0f64;
        for t in 0..frames {
            sum += f64::from(fbank[t * bins + bin]);
        }
        let mean = (sum * inv_t) as f32;
        let row = &mut out[bin * frames..(bin + 1) * frames];
        for (t, slot) in row.iter_mut().enumerate() {
            *slot = fbank[t * bins + bin] - mean;
        }
    }
    Ok(out)
}

/// Host-CPU output head (`seg_1.weight` `[192, 10240]` + `seg_1.bias` `[192]`).
pub struct SpeakerHead {
    weight: Vec<f32>,
    bias: Vec<f32>,
}

impl SpeakerHead {
    /// Load `seg_1` weight and bias through a [`Reader`] (works for both `Weights` and `Streamed`).
    pub fn from_reader(reader: &Reader<'_>) -> Result<Self, String> {
        let weight = reader.fp16(HEAD_WEIGHT_INDEX, &[EMBEDDING_DIM, POOL_DIM as u32])?;
        let bias = reader.fp16(HEAD_BIAS_INDEX, &[EMBEDDING_DIM])?;
        Ok(Self { weight, bias })
    }

    /// Construct from explicit weight and bias buffers (for unit tests).
    #[cfg(test)]
    pub(crate) fn from_parts(weight: Vec<f32>, bias: Vec<f32>) -> Result<Self, String> {
        if weight.len() != EMBEDDING_DIM as usize * POOL_DIM || bias.len() != EMBEDDING_DIM as usize
        {
            return Err("invalid SpeakerHead dimensions".into());
        }
        Ok(Self { weight, bias })
    }

    /// Unbiased temporal statistics pooling over `[512, 10, out_t]` followed by `seg_1` linear.
    pub fn stats_pool_and_project(&self, trunk: &[f32], out_t: usize) -> Result<Vec<f32>, String> {
        if out_t < 2 {
            return Err(format!("stats pooling requires out_t >= 2, got {out_t}"));
        }
        let rows = (POOL_CHANNELS * POOL_FREQ) as usize;
        let expected = rows * out_t;
        if trunk.len() != expected {
            return Err(format!("trunk output has {} values, expected {expected}", trunk.len()));
        }

        let mut stats = vec![0.0f32; POOL_DIM];
        let inv_n = 1.0f64 / out_t as f64;
        let inv_nm1 = 1.0f64 / (out_t - 1) as f64;
        for row in 0..rows {
            let slice = &trunk[row * out_t..(row + 1) * out_t];
            let mut sum = 0.0f64;
            for &v in slice {
                sum += f64::from(v);
            }
            let mean = sum * inv_n;
            let mut sq = 0.0f64;
            for &v in slice {
                let d = f64::from(v) - mean;
                sq += d * d;
            }
            let std = (sq * inv_nm1 + STATS_EPS).sqrt();
            stats[row] = mean as f32;
            stats[rows + row] = std as f32;
        }

        let mut embedding = vec![0.0f32; EMBEDDING_DIM as usize];
        for (o, slot) in embedding.iter_mut().enumerate() {
            let w_row = &self.weight[o * POOL_DIM..(o + 1) * POOL_DIM];
            let mut acc = f64::from(self.bias[o]);
            for (&w, &x) in w_row.iter().zip(stats.iter()) {
                acc += f64::from(w) * f64::from(x);
            }
            *slot = acc as f32;
        }
        Ok(embedding)
    }
}

/// Positional `.maml` tensor cursor matching `collect_eres2net` in `scripts/ml/maml_convert.py`.
struct Layers {
    next: usize,
}

impl Layers {
    fn single(&mut self) -> usize {
        let idx = self.next;
        self.next += 1;
        idx
    }

    fn conv(&mut self) -> usize {
        let idx = self.next;
        self.next += 2;
        idx
    }
}

/// Attentional Feature Fusion: `w = tanh(conv1x1(swish(conv1x1(cat(x, y))))) + 1; x*w + y*(2-w)`.
fn aff(b: &mut Builder, l: &mut Layers, x: Id, y: Id, channels: u32, mid: u32) -> Id {
    let cat = b.concat(&[x, y]);
    let att = b.conv(cat, l.conv(), mid, (1, 1), (1, 1), (1, 1), (0, 0, 0, 0), 1, Act::Swish);
    let att = b.conv(att, l.conv(), channels, (1, 1), (1, 1), (1, 1), (0, 0, 0, 0), 1, Act::None);
    let t = b.softcap(att, 1.0);
    let w = b.affine(t, 1.0, 1.0);
    let w2 = b.affine(w, -1.0, 2.0);
    let xw = b.mul(x, w);
    let yw = b.mul(y, w2);
    b.add(xw, yw)
}

/// One ERes2Net bottleneck block (scale=2 split, optional intra-block AFF, optional shortcut conv).
#[allow(clippy::too_many_arguments)]
fn res2_block(
    b: &mut Builder,
    l: &mut Layers,
    clip: usize,
    x: Id,
    planes: u32,
    out_c: u32,
    stride: u32,
    has_shortcut: bool,
    aff_mid: u32,
) -> Id {
    let h = b.conv(
        x,
        l.conv(),
        planes * 2,
        (1, 1),
        (stride, stride),
        (1, 1),
        (0, 0, 0, 0),
        1,
        Act::None,
    );
    let h = b.clamp(h, clip);
    let s0 = b.slice_channels(h, 0, planes);
    let s1 = b.slice_channels(h, planes, planes);

    let y0 = b.conv(s0, l.conv(), planes, (3, 3), (1, 1), (1, 1), (1, 1, 1, 1), 1, Act::None);
    let y0 = b.clamp(y0, clip);

    let in1 = if aff_mid > 0 { aff(b, l, y0, s1, planes, aff_mid) } else { b.add(y0, s1) };
    let y1 = b.conv(in1, l.conv(), planes, (3, 3), (1, 1), (1, 1), (1, 1, 1, 1), 1, Act::None);
    let y1 = b.clamp(y1, clip);

    let cat = b.concat(&[y0, y1]);
    let main = b.conv(cat, l.conv(), out_c, (1, 1), (1, 1), (1, 1), (0, 0, 0, 0), 1, Act::None);
    let residual = if has_shortcut {
        b.conv(x, l.conv(), out_c, (1, 1), (stride, stride), (1, 1), (0, 0, 0, 0), 1, Act::None)
    } else {
        x
    };
    let sum = b.add(main, residual);
    b.clamp(sum, clip)
}

/// Build the Vulkan plan for `frames` fbank frames (`input: [1, 80, frames] -> [512, 10, T4]`).
pub fn build(weights: &dyn WeightSource, frames: u32) -> Result<Plan, String> {
    if frames < MIN_FRAMES {
        return Err(format!("eres2net needs at least {MIN_FRAMES} frames, got {frames}"));
    }
    let mut b = Builder::new(weights);
    b.spatial_tiling();
    let mut l = Layers { next: 0 };

    let clip = l.single();
    let input = b.input(Shape::new(1, FEATURE_DIM, frames));

    // Stem: 3x3 conv + ReLU -> [32, 80, T].
    let mut x = b.conv(input, l.conv(), 32, (3, 3), (1, 1), (1, 1), (1, 1, 1, 1), 1, Act::Relu);

    // Stage 1: 3 blocks, planes=16, out=64, stride=1, no AFF.
    for i in 0..3 {
        x = res2_block(&mut b, &mut l, clip, x, 16, 64, 1, i == 0, 0);
    }
    let out1 = x;

    // Stage 2: 4 blocks, planes=32, out=128, stride=2, no AFF.
    for i in 0..4 {
        x = res2_block(&mut b, &mut l, clip, x, 32, 128, if i == 0 { 2 } else { 1 }, i == 0, 0);
    }
    let out2 = x;
    let ds1 = b.conv(out1, l.conv(), 128, (3, 3), (2, 2), (1, 1), (1, 1, 1, 1), 1, Act::None);
    let out12 = aff(&mut b, &mut l, out2, ds1, 128, 32);

    // Stage 3: 6 blocks, planes=64, out=256, stride=2, AFF mid=16 (takes `out2`, not `out12`).
    x = out2;
    for i in 0..6 {
        x = res2_block(&mut b, &mut l, clip, x, 64, 256, if i == 0 { 2 } else { 1 }, i == 0, 16);
    }
    let out3 = x;
    let ds2 = b.conv(out12, l.conv(), 256, (3, 3), (2, 2), (1, 1), (1, 1, 1, 1), 1, Act::None);
    let out123 = aff(&mut b, &mut l, out3, ds2, 256, 64);

    // Stage 4: 3 blocks, planes=128, out=512, stride=2, AFF mid=32 (takes `out3`, not `out123`).
    x = out3;
    for i in 0..3 {
        x = res2_block(&mut b, &mut l, clip, x, 128, 512, if i == 0 { 2 } else { 1 }, i == 0, 32);
    }
    let out4 = x;
    let ds3 = b.conv(out123, l.conv(), 512, (3, 3), (2, 2), (1, 1), (1, 1, 1, 1), 1, Act::None);
    let out1234 = aff(&mut b, &mut l, out4, ds3, 512, 128);

    // Output head tensors are read on host CPU via `SpeakerHead::from_reader`.
    b.host_tensor(l.single(), &[EMBEDDING_DIM, POOL_DIM as u32]);
    b.host_tensor(l.single(), &[EMBEDDING_DIM]);

    b.finish(&[out1234])
}

#[cfg(test)]
#[path = "eres2net_tests.rs"]
mod tests;
