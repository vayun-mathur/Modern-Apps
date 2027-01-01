#![forbid(unsafe_code)]
//! Pure-Rust ITU-T G.711 μ-law (`PCMU`) & A-law (`PCMA`) codec and 48 kHz ↔ 8 kHz resampler.

/// Number of 48 kHz mono samples per 20 ms voice frame.
pub const FRAME_SAMPLES_48K: usize = 960;
/// Number of 8 kHz mono samples per 20 ms voice frame.
pub const FRAME_SAMPLES_8K: usize = 160;
/// Exact sample-rate ratio between 48 kHz and 8 kHz.
pub const RESAMPLE_RATIO: usize = 6;

const ULAW_BIAS: i32 = 0x84;
const ULAW_CLIP: i32 = 32_635;

/// Encode one linear 16-bit PCM sample to ITU-T G.711 μ-law (`PCMU`).
#[must_use]
pub fn encode_ulaw_sample(sample: i16) -> u8 {
    let mut pcm = i32::from(sample);
    let sign = if pcm < 0 {
        pcm = -pcm;
        0x80u8
    } else {
        0x00u8
    };
    if pcm > ULAW_CLIP {
        pcm = ULAW_CLIP;
    }
    pcm += ULAW_BIAS;

    let mut exponent = 7u8;
    let mut mask = 0x4000;
    while exponent > 0 && (pcm & mask) == 0 {
        exponent -= 1;
        mask >>= 1;
    }
    let mantissa = ((pcm >> (exponent + 3)) & 0x0F) as u8;
    !(sign | (exponent << 4) | mantissa)
}

/// Decode one ITU-T G.711 μ-law (`PCMU`) byte to linear 16-bit PCM.
#[must_use]
pub fn decode_ulaw_sample(code: u8) -> i16 {
    let inv = !code;
    let sign = inv & 0x80;
    let exponent = (inv >> 4) & 0x07;
    let mantissa = i32::from(inv & 0x0F);
    let magnitude = ((mantissa << 3) + ULAW_BIAS) << exponent;
    let linear = magnitude - ULAW_BIAS;
    let signed = if sign != 0 { -linear } else { linear };
    i16::try_from(signed.clamp(i32::from(i16::MIN), i32::from(i16::MAX))).unwrap_or(0)
}

/// Encode one linear 16-bit PCM sample to ITU-T G.711 A-law (`PCMA`).
#[must_use]
pub fn encode_alaw_sample(sample: i16) -> u8 {
    let mut pcm = i32::from(sample);
    let sign = if pcm >= 0 {
        0x80u8
    } else {
        pcm = (-pcm - 1).max(0);
        0x00u8
    };

    let compressed = if pcm >= 256 {
        let mut exponent = 7u8;
        let mut mask = 0x4000;
        while exponent > 1 && (pcm & mask) == 0 {
            exponent -= 1;
            mask >>= 1;
        }
        let mantissa = ((pcm >> (exponent + 3)) & 0x0F) as u8;
        (exponent << 4) | mantissa
    } else {
        ((pcm >> 4) & 0x0F) as u8
    };
    (sign | compressed) ^ 0x55
}

/// Decode one ITU-T G.711 A-law (`PCMA`) byte to linear 16-bit PCM.
#[must_use]
pub fn decode_alaw_sample(code: u8) -> i16 {
    let inv = code ^ 0x55;
    let sign = inv & 0x80;
    let exponent = (inv >> 4) & 0x07;
    let mantissa = i32::from(inv & 0x0F);
    let linear = if exponent == 0 {
        (mantissa << 4) + 8
    } else {
        ((mantissa << 4) + 0x108) << (exponent - 1)
    };
    let signed = if sign != 0 { linear } else { -linear };
    i16::try_from(signed.clamp(i32::from(i16::MIN), i32::from(i16::MAX))).unwrap_or(0)
}

/// Encode a slice of 8 kHz linear 16-bit PCM samples into μ-law (`PCMU`).
#[must_use]
pub fn encode_ulaw(pcm8: &[i16]) -> Vec<u8> {
    pcm8.iter().map(|&s| encode_ulaw_sample(s)).collect()
}

/// Decode a μ-law (`PCMU`) payload into 8 kHz linear 16-bit PCM samples.
#[must_use]
pub fn decode_ulaw(encoded: &[u8]) -> Vec<i16> {
    encoded.iter().map(|&b| decode_ulaw_sample(b)).collect()
}

/// Encode a slice of 8 kHz linear 16-bit PCM samples into A-law (`PCMA`).
#[must_use]
pub fn encode_alaw(pcm8: &[i16]) -> Vec<u8> {
    pcm8.iter().map(|&s| encode_alaw_sample(s)).collect()
}

/// Decode an A-law (`PCMA`) payload into 8 kHz linear 16-bit PCM samples.
#[must_use]
pub fn decode_alaw(encoded: &[u8]) -> Vec<i16> {
    encoded.iter().map(|&b| decode_alaw_sample(b)).collect()
}

/// Downsample 48 kHz mono PCM to 8 kHz mono PCM using a 6-sample averaging anti-alias filter.
pub fn downsample_48k_to_8k(pcm48: &[i16], out8: &mut Vec<i16>) {
    out8.clear();
    out8.reserve(pcm48.len() / RESAMPLE_RATIO);
    for chunk in pcm48.chunks_exact(RESAMPLE_RATIO) {
        let sum: i32 = chunk.iter().map(|&s| i32::from(s)).sum();
        let avg = (sum + if sum >= 0 { 3 } else { -3 }) / 6;
        out8.push(i16::try_from(avg.clamp(i32::from(i16::MIN), i32::from(i16::MAX))).unwrap_or(0));
    }
}

/// Upsample 8 kHz mono PCM to 48 kHz mono PCM with continuous linear interpolation.
///
/// `prev_last` carries the last 8 kHz sample from the previous frame so frame boundaries
/// remain click-free.
pub fn upsample_8k_to_48k(pcm8: &[i16], prev_last: &mut i16, out48: &mut Vec<i16>) {
    out48.clear();
    out48.reserve(pcm8.len().saturating_mul(RESAMPLE_RATIO));
    let mut prev = i32::from(*prev_last);
    for &sample in pcm8 {
        let cur = i32::from(sample);
        let diff = cur - prev;
        for step in 1..=6 {
            let interp = prev + (diff * step) / 6;
            out48.push(
                i16::try_from(interp.clamp(i32::from(i16::MIN), i32::from(i16::MAX))).unwrap_or(0),
            );
        }
        prev = cur;
    }
    if let Some(&last) = pcm8.last() {
        *prev_last = last;
    }
}

/// Convert little-endian PCM16 bytes into `i16` samples (ignoring any trailing odd byte).
#[must_use]
pub fn le_bytes_to_pcm16(bytes: &[u8]) -> Vec<i16> {
    bytes
        .chunks_exact(2)
        .map(|pair| match pair {
            [lo, hi] => i16::from_le_bytes([*lo, *hi]),
            _ => 0,
        })
        .collect()
}

/// Convert `i16` samples into little-endian PCM16 bytes.
#[must_use]
pub fn pcm16_to_le_bytes(samples: &[i16]) -> Vec<u8> {
    let mut out = Vec::with_capacity(samples.len().saturating_mul(2));
    for &s in samples {
        out.extend_from_slice(&s.to_le_bytes());
    }
    out
}
