//! Pruned SentencePiece Unigram Viterbi tokenizer and clickbait surface feature extractor
//! for `youpipe_title_t5_v5.bin`.

/// T5 `<pad>` and `decoder_start_token_id`.
pub const PAD_ID: u16 = 0;
/// T5 `</s>` end-of-sequence token.
pub const EOS_ID: u16 = 1;
/// T5 `<unk>` token (never emitted by the byte-fallback encoder).
pub const UNK_ID: u16 = 2;
/// `<orig>` prefix token for original video title.
pub const ORIG_ID: u16 = 3;
/// `<ch>` prefix token for channel name.
pub const CH_ID: u16 = 4;
/// `<chap>` prefix token for video chapter list.
pub const CHAP_ID: u16 = 5;
/// `<cap>` prefix token for opening transcript snippet.
pub const CAP_ID: u16 = 6;
/// Start of 256 lossless raw UTF-8 byte-fallback tokens (`7..263`).
pub const BYTE_OFFSET: u16 = 7;
/// Start of pruned SentencePiece Unigram pieces (`263..vocab_size`).
pub const PIECE_OFFSET: u16 = 263;
/// Fixed log-probability penalty for 1-byte fallback transitions.
const BYTE_FALLBACK_SCORE: f64 = -25.0;
/// SentencePiece word-leading space marker (`'▁'`, U+2581).
const SPIECE_SPACE: char = '\u{2581}';
/// Default maximum encoder input token length.
pub const MAX_INPUT_LEN: usize = 320;
/// Number of deterministic surface clickbait features fed into the gate head.
pub const NUM_GATE_SURF: usize = 16;

const CB_PHRASES: &[&str] = &[
    "this ",
    "why ",
    "how i ",
    "i tried",
    "i bought",
    "i built",
    "i made",
    "you won't",
    "don't ",
    "never ",
    "stop ",
    "the truth",
    "secret",
    "insane",
    "crazy",
    "worst",
    "shocking",
    "unbelievable",
    "gone wrong",
    "actually ",
    "broke ",
    "changed everything",
    "ruined",
    "destroyed",
    "obliterated",
    "finally",
    "nobody",
    "everyone",
    "wait until",
    "watch this",
    "here's why",
    "impossible",
    "shouldn't",
    "can't believe",
    "never seen",
    "is dead",
    "the end of",
    "we need to talk",
    "it's over",
    "i'm sorry",
    "biggest mistake",
];

const CB_SUPERLATIVES: &[&str] = &[
    "best",
    "worst",
    "most",
    "biggest",
    "insane",
    "crazy",
    "secret",
    "finally",
    "broken",
    "ruined",
    "deadly",
    "impossible",
    "never",
    "ever",
    "ultimate",
    "disgusting",
    "terrifying",
    "amazing",
    "incredible",
    "unbelievable",
];

const VAGUE_STARTS: &[&str] = &[
    "this ",
    "why ",
    "how i ",
    "i ",
    "we ",
    "they ",
    "he ",
    "she ",
    "it ",
    "what ",
    "when ",
    "finally",
    "stop ",
    "don't ",
    "never ",
    "nobody ",
    "everyone ",
    "the truth",
    "the most",
    "the best",
    "the worst",
];

struct TrieNode {
    hit: Option<(u16, f64)>,
    edges: Vec<(u8, u32)>,
}

/// Lossless pruned SentencePiece Unigram tokenizer with 256 byte-fallback tokens.
pub struct PrunedUnigramTokenizer {
    pieces: Vec<Vec<u8>>,
    root_lut: [u32; 256],
    nodes: Vec<TrieNode>,
}

impl PrunedUnigramTokenizer {
    /// Builds the byte-prefix trie from piece UTF-8 byte slices and log-prob scores.
    pub fn new(pieces: Vec<Vec<u8>>, scores: &[f32]) -> Result<Self, String> {
        if pieces.len() != scores.len() {
            return Err("piece/score count mismatch".to_string());
        }
        let mut nodes = vec![TrieNode { hit: None, edges: Vec::new() }];
        let mut root_lut = [0u32; 256];

        for (idx, (pb, &sc)) in pieces.iter().zip(scores.iter()).enumerate() {
            if pb.is_empty() {
                continue;
            }
            let tid = u16::try_from(usize::from(PIECE_OFFSET) + idx)
                .map_err(|_| "vocab size exceeds u16".to_string())?;
            let first = pb[0] as usize;
            let mut cur = if root_lut[first] != 0 {
                root_lut[first] as usize
            } else {
                let id = nodes.len() as u32;
                nodes.push(TrieNode { hit: None, edges: Vec::new() });
                root_lut[first] = id;
                id as usize
            };
            for &b in &pb[1..] {
                if let Some(&(_, nxt)) = nodes[cur].edges.iter().find(|&&(eb, _)| eb == b) {
                    cur = nxt as usize;
                } else {
                    let id = nodes.len() as u32;
                    nodes.push(TrieNode { hit: None, edges: Vec::new() });
                    nodes[cur].edges.push((b, id));
                    cur = id as usize;
                }
            }
            nodes[cur].hit = Some((tid, f64::from(sc)));
        }

        Ok(Self { pieces, root_lut, nodes })
    }

    /// Encodes `text` using exact forward Viterbi DP with strict `>` tie-breaking.
    pub fn encode(&self, text: &str) -> Vec<u16> {
        let mut norm = String::new();
        for word in text.split_whitespace() {
            norm.push(SPIECE_SPACE);
            norm.push_str(word);
        }
        if norm.is_empty() {
            return Vec::new();
        }
        let bytes = norm.as_bytes();
        let n = bytes.len();
        const NEG_INF: f64 = -1e30;
        let mut dp = vec![NEG_INF; n + 1];
        let mut prev_pos = vec![0usize; n + 1];
        let mut prev_tid = vec![0u16; n + 1];
        dp[0] = 0.0;

        for i in 0..n {
            let cur = dp[i];
            if cur <= NEG_INF * 0.5 {
                continue;
            }
            // Byte fallback (always legal, 1 byte).
            let fb_score = cur + BYTE_FALLBACK_SCORE;
            if fb_score > dp[i + 1] {
                dp[i + 1] = fb_score;
                prev_pos[i + 1] = i;
                prev_tid[i + 1] = BYTE_OFFSET + u16::from(bytes[i]);
            }
            // Trie walk starting at bytes[i].
            let mut node_idx = self.root_lut[bytes[i] as usize] as usize;
            if node_idx == 0 {
                continue;
            }
            let mut j = i + 1;
            loop {
                let node = &self.nodes[node_idx];
                if let Some((tid, sc)) = node.hit {
                    let cand = cur + sc;
                    if cand > dp[j] {
                        dp[j] = cand;
                        prev_pos[j] = i;
                        prev_tid[j] = tid;
                    }
                }
                if j >= n {
                    break;
                }
                let b = bytes[j];
                let mut found = 0usize;
                for &(eb, nxt) in &node.edges {
                    if eb == b {
                        found = nxt as usize;
                        break;
                    }
                }
                if found == 0 {
                    break;
                }
                node_idx = found;
                j += 1;
            }
        }

        let mut out = Vec::new();
        let mut pos = n;
        while pos > 0 {
            out.push(prev_tid[pos]);
            pos = prev_pos[pos];
        }
        out.reverse();
        out
    }

    /// Decodes token IDs back to a clean whitespace-collapsed string, stopping at `EOS_ID`.
    pub fn decode(&self, ids: &[u16]) -> String {
        let mut buf = Vec::with_capacity(ids.len() * 4);
        for &tid in ids {
            if tid == EOS_ID {
                break;
            }
            if tid < BYTE_OFFSET {
                continue;
            }
            if tid < PIECE_OFFSET {
                buf.push((tid - BYTE_OFFSET) as u8);
            } else {
                let idx = usize::from(tid - PIECE_OFFSET);
                if let Some(piece) = self.pieces.get(idx) {
                    buf.extend_from_slice(piece);
                }
            }
        }
        let lossy = String::from_utf8_lossy(&buf);
        let replaced = lossy.replace(SPIECE_SPACE, " ");
        let mut out = String::with_capacity(replaced.len());
        for (i, word) in replaced.split_whitespace().enumerate() {
            if i > 0 {
                out.push(' ');
            }
            out.push_str(word);
        }
        out
    }

    /// Formats `(orig_title, channel_name, chapters, opening)` into bounded encoder input IDs.
    pub fn encode_input(
        &self,
        orig_title: &str,
        channel_name: &str,
        chapters: &[String],
        opening: &str,
        max_len: usize,
    ) -> Vec<u16> {
        let mut ids = Vec::with_capacity(max_len.min(64));
        ids.push(ORIG_ID);
        let orig_toks = self.encode(orig_title);
        ids.extend_from_slice(&orig_toks[..orig_toks.len().min(64)]);

        let ch = take_chars(channel_name.trim(), 60);
        if !ch.is_empty() {
            ids.push(CH_ID);
            let ch_toks = self.encode(ch);
            ids.extend_from_slice(&ch_toks[..ch_toks.len().min(24)]);
        }

        if !chapters.is_empty() {
            let mut joined = String::new();
            for c in chapters.iter().take(12) {
                let trimmed = c.trim();
                if trimmed.is_empty() {
                    continue;
                }
                if !joined.is_empty() {
                    joined.push_str(" | ");
                }
                joined.push_str(trimmed);
            }
            let chap_s = take_chars(&joined, 320);
            if !chap_s.is_empty() {
                ids.push(CHAP_ID);
                let chap_toks = self.encode(chap_s);
                ids.extend_from_slice(&chap_toks[..chap_toks.len().min(96)]);
            }
        }

        let op = take_chars(opening.trim(), 950);
        if !op.is_empty() && ids.len() + 2 < max_len {
            let rem = max_len - 2 - ids.len();
            let op_toks = self.encode(op);
            let take = op_toks.len().min(rem);
            if take > 0 {
                ids.push(CAP_ID);
                ids.extend_from_slice(&op_toks[..take]);
            }
        }

        if ids.len() > max_len - 1 {
            ids.truncate(max_len - 1);
        }
        ids.push(EOS_ID);
        ids
    }
}

/// Returns the prefix of `s` containing at most `max_chars` Unicode scalar values.
pub fn take_chars(s: &str, max_chars: usize) -> &str {
    match s.char_indices().nth(max_chars) {
        Some((byte_idx, _)) => &s[..byte_idx],
        None => s,
    }
}

fn is_all_caps_word(w: &str) -> bool {
    let mut chars = 0usize;
    let mut alphas = 0usize;
    for c in w.chars() {
        chars += 1;
        if c.is_alphabetic() {
            alphas += 1;
        }
    }
    chars >= 2 && alphas >= 2 && w.to_uppercase() == w
}

/// Extracts the 16 deterministic clickbait surface features matching `t5_common.py`.
pub fn extract_gate_surface_feats(orig_title: &str) -> [f32; NUM_GATE_SURF] {
    let s = orig_title.trim();
    let char_len = s.chars().count();
    let n = char_len.max(1) as f32;
    let words: Vec<&str> = s.split_whitespace().collect();
    let nw = words.len();

    let mut alpha = 0usize;
    let mut upper = 0usize;
    let mut non_ascii = 0usize;
    let mut digits = 0usize;
    let mut excl = 0usize;
    let mut qmark = 0usize;
    let mut has_brk = false;
    let mut has_quote = false;
    for c in s.chars() {
        if c.is_alphabetic() {
            alpha += 1;
        }
        if c.is_uppercase() {
            upper += 1;
        }
        if (c as u32) >= 128 {
            non_ascii += 1;
        }
        if c.is_ascii_digit() || c.is_numeric() {
            digits += 1;
        }
        if c == '!' {
            excl += 1;
        } else if c == '?' {
            qmark += 1;
        } else if matches!(c, '[' | ']' | '(' | ')') {
            has_brk = true;
        } else if matches!(c, '"' | '\u{201c}' | '\u{201d}') {
            has_quote = true;
        }
    }

    let mut all_caps_w = 0usize;
    let mut consec_caps = 0.0_f32;
    let mut cur_caps = 0usize;
    for &w in &words {
        if is_all_caps_word(w) {
            all_caps_w += 1;
            cur_caps += 1;
            if cur_caps >= 2 {
                consec_caps = 1.0;
            }
        } else {
            cur_caps = 0;
        }
    }

    let ellipsis = if s.contains("...") || s.contains('\u{2026}') { 1.0 } else { 0.0 };
    let sl = s.to_lowercase();
    let has_cb = if CB_PHRASES.iter().any(|p| sl.contains(p)) { 1.0 } else { 0.0 };
    let has_sep =
        if s.contains('|') || s.contains(" - ") || s.contains(" \u{2014} ") || s.contains(": ") {
            1.0
        } else {
            0.0
        };
    let vague_start = if VAGUE_STARTS.iter().any(|p| sl.starts_with(p)) { 1.0 } else { 0.0 };
    let has_super =
        if sl.split_whitespace().any(|w| CB_SUPERLATIVES.contains(&w)) { 1.0_f32 } else { 0.0 };
    let short_cryptic = if nw <= 3 { 1.0_f32 } else { 0.0 };

    [
        (char_len.min(150) as f32) / 100.0,
        if alpha > 0 { (upper as f32) / (alpha as f32) } else { 0.0 },
        (all_caps_w.min(8) as f32) / 5.0,
        (excl.min(5) as f32) / 3.0,
        (qmark.min(5) as f32) / 3.0,
        ellipsis,
        (non_ascii as f32) / n,
        has_cb,
        if has_brk { 1.0 } else { 0.0 },
        has_sep,
        (digits.min(10) as f32) / 5.0,
        (nw.min(25) as f32) / 15.0,
        consec_caps,
        vague_start,
        if has_quote { 1.0 } else { 0.0 },
        has_super.max(short_cryptic),
    ]
}
