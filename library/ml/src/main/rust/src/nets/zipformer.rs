//! Streaming Zipformer en-20M (sherpa-onnx transducer) — Stage A config for the Rewind port.
//!
//! Architecture pinned from the ONNX graph (2026-12-16): 2,774 nodes, five Zipformer
//! encoder stacks (cached_len_0..4), 80-dim fbank input in streaming chunks of 39 frames,
//! encoder_out width 512, plus a transducer decoder + joiner over tokens.txt.
//! Stages: A config/pins (here), B .maml converter, C encoder Vulkan net, D decoder/joiner
//! greedy search on host, E StreamingAsrHandle JNI. Until C/D land there is no plan builder
//! and the Kotlin handle reports unavailable — this module exists so the constants and
//! their tests are the single source the later stages are written against.

/// Fbank feature dimension the encoder consumes.
pub const FEATURE_DIM: usize = 80;
/// Frames per streaming chunk (`x` is `[N, 39, 80]` in the ONNX graph).
pub const CHUNK_FRAMES: usize = 39;
/// Encoder output width (`encoder_out` last dim).
pub const ENCODER_DIM: usize = 512;
/// Number of Zipformer encoder stacks (cached_len_0..cached_len_4).
pub const ENCODER_STACKS: usize = 5;
/// Audio sample rate.
pub const SAMPLE_RATE: usize = 16000;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chunk_is_39_frames_of_80_dim_fbank() {
        assert_eq!(CHUNK_FRAMES * FEATURE_DIM, 3120);
    }

    #[test]
    fn five_stacks_wide_512() {
        assert_eq!(ENCODER_STACKS, 5);
        assert_eq!(ENCODER_DIM, 512);
    }
}

/// Encoder embed: three 3x3 convs (1->8->32->128) then a linear to 256 (ONNX tensor names).
pub const EMBED_CHANNELS: [usize; 3] = [8, 32, 128];
/// Zipformer model dimension before the final 512-wide output projection.
pub const MODEL_DIM: usize = 256;
/// Layers in stack 0 (the only multi-layer stack; stacks 1-4 are single-block + downsample).
pub const STACK0_LAYERS: usize = 2;
/// Depthwise conv kernel in each conv module.
pub const CONV_KERNEL: usize = 31;
