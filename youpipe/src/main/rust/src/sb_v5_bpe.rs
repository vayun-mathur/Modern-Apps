//! Byte-level BPE tokenizer matching `SimpleByteBPE` in `FORMAT.md` Section 0.1.

use std::collections::HashMap;

/// Base token offset for raw UTF-8 byte tokens (`0x00..=0xFF` -> `8..=263`).
pub const BYTE_OFFSET: u16 = 8;
/// Token offset for learned BPE merges (`rank` -> `264 + rank`).
pub const MERGE_OFFSET: u16 = 264;

/// Byte-level BPE tokenizer loaded from the binary model merge table.
#[derive(Debug, Clone)]
pub struct SimpleByteBpe {
    rank: HashMap<(u16, u16), u16>,
}

impl SimpleByteBpe {
    /// Builds a tokenizer from the sequential merge table `(left_id, right_id)`.
    pub fn new(merges: &[(u16, u16)]) -> Self {
        let mut rank = HashMap::with_capacity(merges.len());
        for (idx, &(a, b)) in merges.iter().enumerate() {
            if let Ok(r) = u16::try_from(idx) {
                rank.insert((a, b), r);
            }
        }
        Self { rank }
    }

    /// Splits a UTF-8 byte slice into pre-tokenized chunks, starting a new chunk
    /// before every ASCII space `0x20` at index `i > 0`.
    pub fn pretokenize_chunks(bytes: &[u8]) -> Vec<&[u8]> {
        if bytes.is_empty() {
            return Vec::new();
        }
        let mut chunks = Vec::new();
        let mut start = 0usize;
        for (i, &b) in bytes.iter().enumerate().skip(1) {
            if b == 0x20 {
                chunks.push(&bytes[start..i]);
                start = i;
            }
        }
        chunks.push(&bytes[start..]);
        chunks
    }

    /// Encodes a single pre-tokenized byte chunk using greedy lowest-rank BPE merges.
    pub fn encode_chunk(&self, chunk: &[u8]) -> Vec<u16> {
        let mut ids: Vec<u16> = chunk.iter().map(|&b| BYTE_OFFSET + u16::from(b)).collect();
        let mut next = Vec::with_capacity(ids.len());
        while ids.len() >= 2 {
            let mut best_rank = u16::MAX;
            let mut best_pair: Option<(u16, u16)> = None;
            for w in ids.windows(2) {
                let pair = (w[0], w[1]);
                if let Some(&r) = self.rank.get(&pair) {
                    if r < best_rank {
                        best_rank = r;
                        best_pair = Some(pair);
                    }
                }
            }
            let Some((ba, bb)) = best_pair else {
                break;
            };
            let new_id = MERGE_OFFSET + best_rank;
            next.clear();
            let mut i = 0usize;
            let n = ids.len();
            while i < n {
                if i + 1 < n && ids[i] == ba && ids[i + 1] == bb {
                    next.push(new_id);
                    i += 2;
                } else {
                    next.push(ids[i]);
                    i += 1;
                }
            }
            std::mem::swap(&mut ids, &mut next);
        }
        ids
    }

    /// Lowercases, trims, pre-tokenizes, and BPE-encodes `text` up to `max_tokens`,
    /// reusing a caller-provided per-inference chunk cache.
    pub fn encode_lower_cached(
        &self,
        text: &str,
        max_tokens: usize,
        cache: &mut HashMap<Vec<u8>, Vec<u16>>,
    ) -> Vec<u16> {
        let lowered = text.to_lowercase();
        let trimmed = lowered.trim();
        if trimmed.is_empty() || max_tokens == 0 {
            return Vec::new();
        }
        let mut out = Vec::with_capacity(max_tokens.min(32));
        for chunk in Self::pretokenize_chunks(trimmed.as_bytes()) {
            if let Some(cached) = cache.get(chunk) {
                out.extend_from_slice(cached);
            } else {
                let encoded = self.encode_chunk(chunk);
                out.extend_from_slice(&encoded);
                if cache.len() < 4096 {
                    cache.insert(chunk.to_vec(), encoded);
                }
            }
            if out.len() >= max_tokens {
                out.truncate(max_tokens);
                return out;
            }
        }
        out
    }

    /// Convenience uncached `encode_lower` for tests and one-off calls.
    pub fn encode_lower(&self, text: &str, max_tokens: usize) -> Vec<u16> {
        let mut cache = HashMap::new();
        self.encode_lower_cached(text, max_tokens, &mut cache)
    }
}
