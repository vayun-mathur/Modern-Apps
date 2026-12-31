//! The two hardcoded forward passes, and the small compiler they are written against.
//!
//! # Why a plan and not a graph interpreter
//!
//! Each network is code: [`u2netp::build`] and [`selfie::build`] call [`Builder`] in
//! the order the ONNX nodes run. There is no operator table, no name lookup and no
//! topology in the weights file — a `.maml` is ordered tensors and nothing else.
//!
//! But the *shape* of the pass being code does not mean the offsets should be. So a
//! builder call records a [`Node`] against symbolic tensor ids, and [`Builder::finish`]
//! then does three things a hand-written pass would get wrong:
//!
//! 1. Propagates shapes, so every conv's output size is derived from its pads,
//!    stride and dilation rather than restated.
//! 2. Computes each tensor's last use and packs the arena with a free list, so U^2-Netp
//!    at 320x320 reuses memory instead of holding every intermediate at once.
//! 3. Resolves everything to `u32` element offsets in one place, which is the
//!    arithmetic the host tests check.
//!
//! The result is a flat [`Plan`] of [`Op`]s. `vulkan::run` records it into **one**
//! command buffer once, at construction, so an inference is an upload, one submit and
//! one readback — nothing here runs per frame.
//!
//! # Host-testable
//!
//! Nothing in this module or its children touches Vulkan. Builders take a
//! [`WeightSource`] rather than a [`crate::weights::Weights`], so `cargo test` builds
//! both real networks, in full, with no device and no asset.

pub mod eres2net;
pub mod gemma4;
pub mod gemma4_audio;
pub mod gemma4_gather;
pub mod gemma4_head;
pub mod gemma4_vision;
pub mod madlad;
pub mod madlad_extra;
pub mod madlad_extra2;
pub mod madlad_part1;
pub mod maia;
pub mod mobilefacenet;
pub mod modnet;
pub mod nllb;
pub mod nllb_extra;
pub mod nllb_extra2;
pub mod nnfp;
pub mod palm_detector;
pub mod ppocr_det;
pub mod ppocr_det_extra;
pub mod ppocr_rec;
pub mod ppocr_rec_extra;
/// A CPU implementation of every op, to check the resolved plans against. Test-only,
/// so it adds nothing to the shipped `.so`.
#[cfg(test)]
pub mod reference;
pub mod schedule;
pub mod scrfd;
pub mod selfie;
pub mod silero_vad;
pub mod supertonic_duration;
pub mod supertonic_duration_extra;
pub mod supertonic_sampler;
pub mod supertonic_text;
pub mod supertonic_vocoder;
pub mod supertonic_vocoder_extra;
pub mod tinyclip;
pub mod u2netp;
pub mod whisper;
pub mod zipformer;

/// A `1 x c x h x w` fp16 tensor. Batch is always 1; neither net is ever batched.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Shape {
    /// Channels.
    pub c: u32,
    /// Height.
    pub h: u32,
    /// Width.
    pub w: u32,
}

impl Shape {
    /// A shape, for readability at the call sites in the net modules.
    pub const fn new(c: u32, h: u32, w: u32) -> Shape {
        Shape { c, h, w }
    }

    /// Elements, which for fp16 is bytes / 2. Not `usize`, because every consumer is
    /// a `u32` push constant or a `u32` device offset.
    // No `is_empty`: a zero-sized tensor is a bug the builder rejects, not a state worth
    // asking about.
    #[allow(clippy::len_without_is_empty)]
    pub fn len(&self) -> u32 {
        self.c * self.h * self.w
    }
}

/// The activation a layer folds into its own store, saving a full pass over the
/// output. U^2-Netp is 112 ReLUs over up to 6.5M elements each; not fusing them would
/// roughly double its memory traffic.
///
/// Fusing is not merely an optimisation for [`Act::PRelu`]: MobileFaceNet's 34 `PRelu`
/// nodes each follow a `Conv` directly, so there is no shape of graph in which one
/// would need to stand alone.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Act {
    /// Store the accumulator as-is.
    None,
    /// `max(x, 0)`.
    Relu,
    /// `x * clamp(x/6 + 0.5, 0, 1)`, i.e. ONNX `HardSwish` at its default alpha/beta.
    HardSwish,
    /// `1 / (1 + exp(-x))`.
    Sigmoid,
    /// ONNX `PRelu`: `x < 0 ? slope[c] * x : x`, one slope per output channel.
    ///
    /// Unlike the others this carries state — the slope's position in the `.maml`
    /// tensor table, which [`Builder`] resolves to an offset like any other weight and
    /// passes down in [`Push::act_weight`]. A plain `Relu` is the same thing at slope
    /// zero, and is kept separate because it needs no memory traffic at all.
    PRelu(usize),
    /// `clamp(x, 0, 1)`.
    ///
    /// This is a **normalised** `HardSigmoid`. ONNX's is `clamp(alpha * x + beta, 0, 1)`
    /// and PP-OCRv5 uses two different alphas, but `alpha` and `beta` fold into the
    /// convolution's weight and bias — `scripts/ml/ppocr_fold.py` does it — so the
    /// runtime needs one parameterless clamp rather than an activation carrying two
    /// floats through the push block.
    Clip01,
    /// `clamp(x, 0, 6)`: ONNX `Clip` at MobileNetV2's ReLU6 bounds.
    ///
    /// Every backbone convolution of MODNet's MobileNetV2 encoder is followed by
    /// one (35 uses, all `(0.0, 6.0)` — verified by `scripts/ml/modnet_fold.py`,
    /// which rejects any other bounds). A rewrite to plain ReLU would change the
    /// trained math, so this is fused into the producing convolution like every
    /// other activation here rather than rewritten away.
    Relu6,
    /// `x / (1 + exp(-x))`, i.e. ONNX `Sigmoid` multiplied by its own input.
    ///
    /// Seven uses in PP-OCRv5 recognition, where the export spells it out as
    /// `Mul(x, Sigmoid(x))`; the fold recognises that the way it recognises HardSwish.
    Swish,
    /// The **exact** GELU, `0.5 x (1 + erf(x / sqrt(2)))`.
    ///
    /// 44 uses across Supertonic's four networks, where the export spells it as an `Erf`.
    ///
    /// The tanh approximation would also have done: measured, the two forms differ by at most
    /// 4.7e-4 (at `x = 2.699`), and fp16's step there is 2.0e-3, so the difference is four
    /// times finer than the arena can represent. `erf` is used anyway for two reasons that are
    /// about agreement rather than accuracy — it is what the export computes, and
    /// `nets::erf` implements the same Abramowitz and Stegun 7.1.26 series for the host
    /// interpreter, so the reference and the shader are the same function by construction rather
    /// than by coincidence. The cost is comparable either way.
    Gelu,
    /// Zipformer's DoubleSwish: `x * sigmoid(x - 1)`.
    DoubleSwish,
}

/// One quantised `1x1` Gemma projection: kernel, per-block scale, bias.
///
/// Shared by the Gemma 4 decoder, vision tower and audio tower, whose
/// `PROJECTION_TENSORS` constants are all 3.
pub(crate) fn projection(
    weights: &dyn WeightSource,
    next: &mut usize,
    out: u32,
    inp: u32,
) -> Result<(), String> {
    weights.shaped_words(*next, &[out, inp, 1, 1])?;
    let blocks = inp.div_ceil(crate::weights::I4_BLOCK);
    weights.shaped(*next + 1, &[out, blocks])?;
    weights.shaped(*next + 2, &[out])?;
    *next += 3;
    Ok(())
}

/// One unquantised `1x1` Gemma projection: kernel and bias.
///
/// Shared by the Gemma 4 vision and audio towers, whose
/// `DENSE_TENSORS` constants are both 2.
pub(crate) fn dense(
    weights: &dyn WeightSource,
    next: &mut usize,
    out: u32,
    inp: u32,
) -> Result<(), String> {
    weights.shaped(*next, &[out, inp, 1, 1])?;
    weights.shaped(*next + 1, &[out])?;
    *next += 2;
    Ok(())
}

/// The `[in, out]` shape the export holds for a Gemma kernel declared as `dims`.
///
/// Scales and biases have no counterpart in the export and come back unchanged.
pub fn as_exported(dims: &[u32]) -> Vec<u32> {
    match dims {
        [out, inp, 1, 1] => vec![*inp, *out],
        other => other.to_vec(),
    }
}

// Which compute pipeline an `Op::Dispatch` wants.
include!("mod_kind.rs");
#[cfg(test)]
#[path = "builder_validation_tests.rs"]
mod builder_validation_tests;
#[cfg(test)]
#[path = "kind_reads_tests.rs"]
mod kind_reads_tests;
