#!/usr/bin/env python3
"""Stage-D host prototype for the Rewind Zipformer port: decoder + joiner greedy transducer search.

Runs the pinned sherpa-onnx streaming Zipformer en-20M INT8 recognizer on a generated or
user-supplied 16 kHz mono PCM WAV, prints tokens, timestamps, decoded text, and RTF timing,
and provides an executable pure-NumPy reference of the Stage-D decoder, joiner, token table,
and greedy transducer search loop that the Rust `library/ml` implementation must match.

Usage:
    /tmp/rewind-venv/bin/python scripts/ml/zipformer_greedy.py
    /tmp/rewind-venv/bin/python scripts/ml/zipformer_greedy.py --wav /tmp/rewind-models/test_0.wav
    /tmp/rewind-venv/bin/python scripts/ml/zipformer_greedy.py --wav /tmp/rewind-models/test_0.wav --repeat 2

Stage-D Greedy Transducer Search Contract (Rust `library/ml` target)
====================================================================

Pinned model: `sherpa-onnx-streaming-zipformer-en-20M-2023-02-17` (INT8), verified against
`encoder.int8.onnx`, `decoder.onnx`, `joiner.int8.onnx`, and `tokens.txt` in `/tmp/rewind-models`
under `sherpa-onnx 2.0.4`.

1. Token table (`tokens.txt`)
   - Format: `<piece> <id>` per line, strictly 0-indexed (`id == line_index`), 502 lines total.
   - `BLANK_ID = 0` (`<blk>`): RNN-T blank symbol; never emitted to output text.
   - `SOS_EOS_ID = 1` (`<sos/eos>`), `UNK_ID = 2` (`<unk>`).
   - Active model vocabulary: `VOCAB_SIZE = 500` (`0..499`), matching `decoder.onnx` metadata
     `vocab_size=500`, `decoder.embedding.weight` shape `[500, 512]`, and `joiner.int8.onnx`
     output `logit` shape `[N, 500]`.
   - Trailing disambiguation symbols: lines `500` (`#0`) and `501` (`#1`) are k2/icefall FST
     disambiguation markers. The joiner never emits IDs >= 500, and Rust MUST bounds-check
     `id < VOCAB_SIZE` before indexing `decoder.embedding.weight`.
   - Piece-to-text decoding: pieces are uppercase English SentencePiece BPE units using
     U+2581 (`▁`) as the leading word-space marker (e.g. `▁THE`, `▁` at id 34, `'` at id 45).
     Replace every U+2581 with ASCII space `' '` (0x20), concatenate all emitted non-blank
     pieces, and strip leading space (`lstrip()`). Matches `sherpa-onnx`'s `result.text`.

2. Stateless predictor / decoder (`decoder.onnx`)
   - Metadata: `context_size = 2`, `vocab_size = 500`.
   - Signature: `y: int64[N, 2] -> decoder_out: float32[N, 512]`.
   - Weights (all FP32, ~2.0 MB total):
     * `decoder.embedding.weight`: `[500, 512]`
     * `decoder.conv.weight`: `[512, 4, 2]` (no bias)
     * `decoder_proj.weight`: `[512, 512]`
     * `decoder_proj.bias`: `[512]`
   - Exact forward pass for one context `[y0, y1]` (N = 1):
     1. `emb = Gather(embedding, [y0, y1])` -> `[2, 512]`, transpose -> `[512, 2]`.
     2. Grouped 1D Conv (`groups = 128`, `kernel = 2`, `stride = 1`, `pad = 0`, no bias):
        each group `g in 0..128` maps 4 input channels `[4, 2]` with weight `[4, 4, 2]` -> `[4]`,
        concatenated across groups -> `[512]`.
     3. `h = relu(conv_out)` -> `[512]`.
     4. `decoder_out = h @ decoder_proj.weight.T + decoder_proj.bias` -> `[512]` (`Gemm transB=1`).

3. Joiner (`joiner.int8.onnx`)
   - Metadata: `joiner_dim = 512`.
   - Signature: `encoder_out: float32[N, 512], decoder_out: float32[N, 512] -> logit: float32[N, 500]`.
   - Weights (~254 KB total):
     * `output_linear.weight_quantized`: `int8[512, 500]` (symmetric, `weight_zero_point = 0`,
       scalar `weight_scale = 0.012985269539058208`; note layout is `[in_dim, out_dim]`).
     * `output_linear.bias`: `float32[500]`.
   - Exact forward pass:
     1. `h = tanh(encoder_out + decoder_out)` -> `[N, 512]`.
     2. Linear projection `h @ W + bias` -> `[N, 500]`. ONNX INT8 applies per-tensor
        `DynamicQuantizeLinear` (asymmetric uint8) to `h` before `MatMulInteger`; FP32 matmul
        against dequantized `W_f32 = weight_quantized * weight_scale` matches within quant noise.

4. Greedy transducer search loop (`OnlineTransducerGreedySearchDecoder`)
   - Persistent per-stream decoder state:
     * `hyp: Vec<i64>` initialized to `[BLANK_ID; CONTEXT_SIZE]` = `[0, 0]`.
       Emitted token IDs are `hyp[CONTEXT_SIZE..]`.
     * `decoder_out: [f32; 512]` initialized to `decoder([0, 0])` and cached until a non-blank
       token is emitted (so blank frames pay zero decoder evaluations).
     * `frame_offset: usize = 0` (cumulative encoder output frames processed).
     * `num_trailing_blanks: usize = 0` (for endpointing).
   - Per encoder chunk `encoder_out: [T_out, 512]` (for Zipformer `T=39, decode_chunk_len=32`,
     4x subsampling yields `T_out = 8` frames per chunk; `FRAME_SHIFT_SEC = 0.04` s/frame):
     ```
     for t in 0..T_out:
         logits = joiner(encoder_out[t], decoder_out)          # [500]
         if blank_penalty != 0.0:
             logits[BLANK_ID] -= blank_penalty
         y = argmax(logits)                                    # 0..499
         if y != BLANK_ID:
             hyp.push(y)
             timestamps.push((frame_offset + t) * 0.04)
             num_trailing_blanks = 0
             context = [hyp[hyp.len() - 2], hyp[hyp.len() - 1]]
             decoder_out = decoder(context)
         else:
             num_trailing_blanks += 1
     frame_offset += T_out
     ```
   - Critical invariant: **at most ONE symbol per encoder frame** (`max_sym_per_frame = 1`,
     pruned/modified transducer greedy search — NO inner while-loop staying on frame `t`).
     Every emitted token therefore has a strictly increasing timestamp on the 40 ms grid.

5. Streaming framing, normalization, tail flush, and cache warm-up
   - Input PCM: 16 kHz mono float32 normalized to `[-1.0, 1.0]` (`int16 / 32768.0`,
     `normalize_samples = True` in sherpa-onnx Kaldi 80-dim fbank, `snip_edges = False`).
   - Encoder chunking: consumes `T = 39` fbank frames per call, advances `decode_chunk_len = 32`
     frames (7-frame right-context lookahead), outputs `T_out = 8` frames (`0.32 s`).
   - Tail flush: append at least `0.32 s` (`0.66 s` standard) of trailing zero samples before
     `input_finished()` so final tokens flush past the 7-frame lookahead and chunk boundary.
   - Cache warm-up (`reset_encoder = False`): on a cold-started INT8 stream (`cached_* = 0`),
     the first ~1.5-2 s of speech can suffer recall drops; keeping encoder caches warm across
     utterances (resetting only decoder `hyp`/`decoder_out` on endpoint) avoids cold-start loss.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import math
import os
import sys
import tempfile
import time
import wave

import numpy as np


# Pinned Stage-D contract constants (verified against ONNX graphs & tokens.txt)
SAMPLE_RATE = 16000
FEATURE_DIM = 80
CHUNK_FRAMES = 39
DECODE_CHUNK_LEN = 32
SUBSAMPLING_FACTOR = 4
ENCODER_OUT_FRAMES = DECODE_CHUNK_LEN // SUBSAMPLING_FACTOR  # 8
FRAME_SHIFT_SEC = 0.01 * SUBSAMPLING_FACTOR  # 0.04 s (40 ms per encoder frame)
ENCODER_DIM = 512
JOINER_DIM = 512
CONTEXT_SIZE = 2
VOCAB_SIZE = 500
BLANK_ID = 0
SOS_EOS_ID = 1
UNK_ID = 2
DECODER_CONV_GROUPS = 128
DECODER_CONV_KERNEL = 2
SPIECE_UNDERLINE = "\u2581"


@dataclass(frozen=True)
class TokenTable:
    """0-indexed token table parsed from sherpa-onnx `tokens.txt`."""

    pieces: tuple[str, ...]
    vocab_size: int = VOCAB_SIZE
    blank_id: int = BLANK_ID

    @classmethod
    def from_file(cls, path: str) -> "TokenTable":
        pieces: list[str] = []
        with open(path, encoding="utf-8") as f:
            for idx, raw in enumerate(f):
                line = raw.rstrip("\r\n")
                if not line:
                    continue
                piece, tid_s = line.rsplit(" ", 1)
                tid = int(tid_s)
                if tid != idx:
                    raise ValueError(f"tokens.txt id mismatch at line {idx}: got {tid}")
                pieces.append(piece)
        table = cls(pieces=tuple(pieces))
        table.validate()
        return table

    def validate(self) -> None:
        if len(self.pieces) < self.vocab_size:
            raise ValueError(
                f"tokens.txt has {len(self.pieces)} entries < vocab_size={self.vocab_size}"
            )
        if self.pieces[self.blank_id] != "<blk>":
            raise ValueError(
                f"expected blank_id={self.blank_id} to be '<blk>', got {self.pieces[self.blank_id]!r}"
            )
        if self.pieces[SOS_EOS_ID] != "<sos/eos>":
            raise ValueError(f"unexpected sos/eos token at {SOS_EOS_ID}: {self.pieces[SOS_EOS_ID]!r}")
        if self.pieces[UNK_ID] != "<unk>":
            raise ValueError(f"unexpected unk token at {UNK_ID}: {self.pieces[UNK_ID]!r}")

    @property
    def disambig_ids(self) -> list[tuple[int, str]]:
        return [(i, self.pieces[i]) for i in range(self.vocab_size, len(self.pieces))]

    def render_piece(self, token_id: int) -> str:
        if not (0 <= token_id < self.vocab_size):
            raise ValueError(f"token_id {token_id} out of active vocab [0, {self.vocab_size})")
        return self.pieces[token_id].replace(SPIECE_UNDERLINE, " ")

    def decode_ids(self, token_ids: list[int]) -> str:
        parts = [self.render_piece(tid) for tid in token_ids if tid != self.blank_id]
        return "".join(parts).lstrip()


class StageDDecoder:
    """Pure-NumPy reference for `decoder.onnx` (stateless context-2 conv predictor)."""

    def __init__(self, onnx_path: str) -> None:
        import onnx
        from onnx import numpy_helper

        model = onnx.load(onnx_path)
        meta = {p.key: p.value for p in model.metadata_props}
        self.context_size = int(meta["context_size"])
        self.vocab_size = int(meta["vocab_size"])
        if self.context_size != CONTEXT_SIZE or self.vocab_size != VOCAB_SIZE:
            raise ValueError(
                f"decoder metadata mismatch: got context_size={self.context_size}, "
                f"vocab_size={self.vocab_size}"
            )
        inits = {init.name: numpy_helper.to_array(init) for init in model.graph.initializer}
        self.embedding = inits["decoder.embedding.weight"].astype(np.float32)  # [500, 512]
        self.conv_weight = inits["decoder.conv.weight"].astype(np.float32)  # [512, 4, 2]
        self.proj_weight = inits["decoder_proj.weight"].astype(np.float32)  # [512, 512]
        self.proj_bias = inits["decoder_proj.bias"].astype(np.float32)  # [512]

        assert self.embedding.shape == (VOCAB_SIZE, JOINER_DIM)
        assert self.conv_weight.shape == (
            JOINER_DIM,
            JOINER_DIM // DECODER_CONV_GROUPS,
            DECODER_CONV_KERNEL,
        )
        assert self.proj_weight.shape == (JOINER_DIM, JOINER_DIM)
        assert self.proj_bias.shape == (JOINER_DIM,)
        self._conv_w_grouped = self.conv_weight.reshape(
            DECODER_CONV_GROUPS,
            JOINER_DIM // DECODER_CONV_GROUPS,
            JOINER_DIM // DECODER_CONV_GROUPS,
            DECODER_CONV_KERNEL,
        )

    def forward(self, context: list[int] | np.ndarray) -> np.ndarray:
        """Compute `decoder_out: float32[512]` for a single context `[y0, y1]`."""
        ctx = np.asarray(context, dtype=np.int64)
        if ctx.shape != (CONTEXT_SIZE,):
            raise ValueError(f"expected context shape ({CONTEXT_SIZE},), got {ctx.shape}")
        if np.any((ctx < 0) | (ctx >= self.vocab_size)):
            raise ValueError(f"context ids out of range [0, {self.vocab_size}): {ctx.tolist()}")
        # [2, 512] -> [512, 2] -> [128, 4, 2]
        emb_t = self.embedding[ctx].T
        emb_g = emb_t.reshape(DECODER_CONV_GROUPS, JOINER_DIM // DECODER_CONV_GROUPS, CONTEXT_SIZE)
        # Grouped 1D conv (groups=128, k=2, no bias) -> [128, 4] -> [512]
        conv_out = np.einsum("gik,goik->go", emb_g, self._conv_w_grouped).reshape(JOINER_DIM)
        h = np.maximum(conv_out, 0.0)
        return (h @ self.proj_weight.T + self.proj_bias).astype(np.float32)


class StageDJoiner:
    """Pure-NumPy reference for `joiner.int8.onnx` (Add + Tanh + INT8 linear)."""

    def __init__(self, onnx_path: str) -> None:
        import onnx
        from onnx import numpy_helper

        model = onnx.load(onnx_path)
        meta = {p.key: p.value for p in model.metadata_props}
        self.joiner_dim = int(meta["joiner_dim"])
        if self.joiner_dim != JOINER_DIM:
            raise ValueError(f"joiner metadata mismatch: got joiner_dim={self.joiner_dim}")
        inits = {init.name: numpy_helper.to_array(init) for init in model.graph.initializer}
        self.weight_q = inits["output_linear.weight_quantized"].astype(np.int8)  # [512, 500]
        self.weight_scale = float(inits["output_linear.weight_scale"])
        self.weight_zp = int(inits["output_linear.weight_zero_point"])
        self.bias = inits["output_linear.bias"].astype(np.float32)  # [500]

        assert self.weight_q.shape == (JOINER_DIM, VOCAB_SIZE)
        assert self.bias.shape == (VOCAB_SIZE,)
        self.weight_f32 = (
            self.weight_q.astype(np.float32) - np.float32(self.weight_zp)
        ) * np.float32(self.weight_scale)

    def forward_fp32(self, encoder_out: np.ndarray, decoder_out: np.ndarray) -> np.ndarray:
        """FP32 joiner using dequantized weights."""
        h = np.tanh(encoder_out.astype(np.float32) + decoder_out.astype(np.float32))
        return (h @ self.weight_f32 + self.bias).astype(np.float32)

    def forward_dynamic_int8(self, encoder_out: np.ndarray, decoder_out: np.ndarray) -> np.ndarray:
        """Bit-exact ONNX `DynamicQuantizeLinear` + `MatMulInteger` joiner."""
        h = np.tanh(encoder_out.astype(np.float32) + decoder_out.astype(np.float32))
        x_min = min(0.0, float(np.min(h)))
        x_max = max(0.0, float(np.max(h)))
        x_scale = (x_max - x_min) / 255.0 if x_max > x_min else 1.0
        x_zp = int(np.clip(np.rint(-x_min / x_scale), 0, 255))
        x_q = np.clip(np.rint(h / x_scale + x_zp), 0, 255).astype(np.int32)
        acc = (x_q - x_zp) @ (self.weight_q.astype(np.int32) - self.weight_zp)
        return (acc.astype(np.float32) * np.float32(x_scale * self.weight_scale) + self.bias).astype(
            np.float32
        )


class GreedyTransducerSearch:
    """Reference Stage-D greedy search state machine matching sherpa-onnx."""

    def __init__(
        self,
        decoder: StageDDecoder,
        joiner: StageDJoiner,
        tokens: TokenTable,
        blank_penalty: float = 0.0,
        use_dynamic_int8: bool = True,
    ) -> None:
        self.decoder = decoder
        self.joiner = joiner
        self.tokens = tokens
        self.blank_penalty = blank_penalty
        self.use_dynamic_int8 = use_dynamic_int8
        self.hyp: list[int] = []
        self.timestamps: list[float] = []
        self.frame_offset: int = 0
        self.num_trailing_blanks: int = 0
        self.decoder_out: np.ndarray = np.zeros(JOINER_DIM, dtype=np.float32)
        self.reset()

    def reset(self) -> None:
        self.hyp = [BLANK_ID] * CONTEXT_SIZE
        self.timestamps = []
        self.frame_offset = 0
        self.num_trailing_blanks = 0
        self.decoder_out = self.decoder.forward(self.hyp)

    @property
    def emitted_ids(self) -> list[int]:
        return self.hyp[CONTEXT_SIZE:]

    @property
    def text(self) -> str:
        return self.tokens.decode_ids(self.emitted_ids)

    def decode_chunk(self, encoder_out: np.ndarray) -> list[int]:
        """Run greedy search over `encoder_out: float32[T_out, 512]`, returning newly emitted IDs."""
        if encoder_out.ndim != 2 or encoder_out.shape[1] != ENCODER_DIM:
            raise ValueError(f"expected encoder_out shape [T, {ENCODER_DIM}], got {encoder_out.shape}")
        newly_emitted: list[int] = []
        join = self.joiner.forward_dynamic_int8 if self.use_dynamic_int8 else self.joiner.forward_fp32
        for t in range(encoder_out.shape[0]):
            logits = join(encoder_out[t], self.decoder_out)
            if self.blank_penalty != 0.0:
                logits = logits.copy()
                logits[BLANK_ID] -= self.blank_penalty
            y = int(np.argmax(logits))
            if y != BLANK_ID:
                self.hyp.append(y)
                self.timestamps.append((self.frame_offset + t) * FRAME_SHIFT_SEC)
                self.num_trailing_blanks = 0
                self.decoder_out = self.decoder.forward(self.hyp[-CONTEXT_SIZE:])
                newly_emitted.append(y)
            else:
                self.num_trailing_blanks += 1
        self.frame_offset += encoder_out.shape[0]
        return newly_emitted


def generate_synthetic_wav(path: str, duration_sec: float = 3.0) -> tuple[int, np.ndarray]:
    """Generate a deterministic 16 kHz mono PCM16 synthetic speech-like formant WAV."""
    n_samples = int(round(duration_sec * SAMPLE_RATE))
    rng = np.random.default_rng(42)
    samples = np.zeros(n_samples, dtype=np.float32)
    syllables = [
        (0.20, 0.70, 130.0, 730.0, 1090.0),
        (0.90, 1.45, 150.0, 270.0, 2290.0),
        (1.65, 2.30, 120.0, 570.0, 840.0),
    ]
    for start, end, f0, f1, f2 in syllables:
        i0 = min(n_samples, int(start * SAMPLE_RATE))
        i1 = min(n_samples, int(end * SAMPLE_RATE))
        if i1 <= i0:
            continue
        t = np.arange(i1 - i0, dtype=np.float32) / SAMPLE_RATE
        env = np.sin(math.pi * t / (end - start)) ** 0.5
        sig = (
            0.40 * np.sin(2.0 * math.pi * f0 * t)
            + 0.35 * np.sin(2.0 * math.pi * f1 * t)
            + 0.20 * np.sin(2.0 * math.pi * f2 * t)
            + 0.05 * rng.standard_normal(len(t))
        )
        samples[i0:i1] = (0.5 * env * sig).astype(np.float32)

    pcm16 = np.clip(np.rint(samples * 32767.0), -32768, 32767).astype(np.int16)
    with wave.open(path, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SAMPLE_RATE)
        wf.writeframes(pcm16.tobytes())
    return SAMPLE_RATE, pcm16.astype(np.float32) / 32768.0


def load_wav_mono_f32(path: str) -> tuple[int, np.ndarray]:
    """Load a mono PCM16 WAV as float32 normalized to [-1.0, 1.0]."""
    with wave.open(path, "rb") as wf:
        sr = wf.getframerate()
        ch = wf.getnchannels()
        sw = wf.getsampwidth()
        n = wf.getnframes()
        raw = wf.readframes(n)
    if ch != 1 or sw != 2:
        raise ValueError(f"expected mono 16-bit PCM WAV, got channels={ch} sampwidth={sw}")
    return sr, np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def verify_stage_d_contract(models_dir: str) -> dict:
    """Verify ONNX graph metadata, token table, and pure-NumPy Stage-D decoder+joiner."""
    tokens = TokenTable.from_file(os.path.join(models_dir, "tokens.txt"))
    decoder = StageDDecoder(os.path.join(models_dir, "decoder.onnx"))
    joiner = StageDJoiner(os.path.join(models_dir, "joiner.int8.onnx"))

    # Verify decoder + joiner math and dynamic-int8 vs fp32 closeness on synthetic encoder frames
    rng = np.random.default_rng(7)
    enc_chunk = rng.standard_normal((ENCODER_OUT_FRAMES, ENCODER_DIM)).astype(np.float32)
    dec0 = decoder.forward([BLANK_ID, BLANK_ID])
    logits_fp32 = joiner.forward_fp32(enc_chunk[0], dec0)
    logits_i8 = joiner.forward_dynamic_int8(enc_chunk[0], dec0)
    max_quant_diff = float(np.max(np.abs(logits_fp32 - logits_i8)))
    assert np.all(np.isfinite(dec0))
    assert np.all(np.isfinite(logits_i8))

    # Exercise both blank and non-blank transitions in the greedy search state machine
    search = GreedyTransducerSearch(decoder, joiner, tokens, blank_penalty=0.0)
    search.decode_chunk(enc_chunk)
    assert search.frame_offset == ENCODER_OUT_FRAMES
    assert all(b > a for a, b in zip(search.timestamps, search.timestamps[1:]))

    # Verify forced non-blank emission updates sliding context window [prev1, y]
    search_nb = GreedyTransducerSearch(decoder, joiner, tokens, blank_penalty=50.0)
    emitted_nb = search_nb.decode_chunk(enc_chunk)
    assert len(emitted_nb) == ENCODER_OUT_FRAMES
    assert all(tid != BLANK_ID and 0 <= tid < VOCAB_SIZE for tid in emitted_nb)
    assert search_nb.hyp[:CONTEXT_SIZE] == [BLANK_ID, BLANK_ID]
    assert search_nb.emitted_ids == emitted_nb
    assert len(search_nb.timestamps) == ENCODER_OUT_FRAMES

    return {
        "blank_id": BLANK_ID,
        "blank_token": tokens.pieces[BLANK_ID],
        "sos_eos_id": SOS_EOS_ID,
        "unk_id": UNK_ID,
        "context_size": decoder.context_size,
        "vocab_size": decoder.vocab_size,
        "tokens_file_lines": len(tokens.pieces),
        "disambig_tokens": tokens.disambig_ids,
        "encoder_dim": ENCODER_DIM,
        "joiner_dim": joiner.joiner_dim,
        "joiner_weight_scale": joiner.weight_scale,
        "joiner_weight_zero_point": joiner.weight_zp,
        "chunk_frames": CHUNK_FRAMES,
        "decode_chunk_len": DECODE_CHUNK_LEN,
        "encoder_out_frames": ENCODER_OUT_FRAMES,
        "frame_shift_sec": FRAME_SHIFT_SEC,
        "max_sym_per_frame": 1,
        "joiner_fp32_vs_dyn_int8_max_abs_diff": round(max_quant_diff, 6),
        "numpy_ref_self_test": "PASS",
    }


def run_sherpa_recognizer(
    models_dir: str,
    sample_rate: int,
    samples: np.ndarray,
    *,
    num_threads: int = 4,
    tail_pad_sec: float = 0.66,
    chunk_sec: float = 0.0,
    blank_penalty: float = 0.0,
    repeat: int = 1,
) -> dict:
    """Run sherpa-onnx OnlineRecognizer greedy_search and return tokens, text, and timing."""
    import sherpa_onnx

    t_load0 = time.perf_counter()
    rec = sherpa_onnx.OnlineRecognizer.from_transducer(
        encoder=os.path.join(models_dir, "encoder.int8.onnx"),
        decoder=os.path.join(models_dir, "decoder.onnx"),
        joiner=os.path.join(models_dir, "joiner.int8.onnx"),
        tokens=os.path.join(models_dir, "tokens.txt"),
        num_threads=num_threads,
        sample_rate=SAMPLE_RATE,
        feature_dim=FEATURE_DIM,
        decoding_method="greedy_search",
        blank_penalty=blank_penalty,
    )
    load_sec = time.perf_counter() - t_load0

    if repeat > 1:
        gap = np.zeros(int(0.5 * sample_rate), dtype=np.float32)
        parts: list[np.ndarray] = []
        for i in range(repeat):
            if i > 0:
                parts.append(gap)
            parts.append(samples)
        audio = np.concatenate(parts)
    else:
        audio = samples

    audio_dur_sec = len(audio) / float(sample_rate)
    stream = rec.create_stream()

    t_dec0 = time.perf_counter()
    steps = 0
    if chunk_sec > 0.0:
        step_n = max(1, int(round(chunk_sec * sample_rate)))
        for i in range(0, len(audio), step_n):
            stream.accept_waveform(sample_rate, audio[i : i + step_n])
            while rec.is_ready(stream):
                rec.decode_stream(stream)
                steps += 1
    else:
        stream.accept_waveform(sample_rate, audio)

    if tail_pad_sec > 0.0:
        stream.accept_waveform(sample_rate, np.zeros(int(round(tail_pad_sec * sample_rate)), dtype=np.float32))
    stream.input_finished()
    while rec.is_ready(stream):
        rec.decode_stream(stream)
        steps += 1
    decode_sec = time.perf_counter() - t_dec0

    res = rec.get_result_all(stream)
    reconstructed = "".join(res.tokens).lstrip()
    if reconstructed != res.text:
        raise AssertionError(
            f"token-to-text mismatch: sherpa={res.text!r} vs reconstructed={reconstructed!r}"
        )

    timestamps = [round(float(t), 4) for t in res.timestamps]
    strictly_increasing = all(b > a for a, b in zip(timestamps, timestamps[1:]))
    return {
        "sherpa_onnx_version": sherpa_onnx.__version__,
        "audio_duration_sec": round(audio_dur_sec, 4),
        "tail_pad_sec": tail_pad_sec,
        "chunk_steps": steps,
        "load_ms": round(load_sec * 1000.0, 2),
        "decode_ms": round(decode_sec * 1000.0, 2),
        "rtf": round(decode_sec / audio_dur_sec, 4) if audio_dur_sec > 0 else 0.0,
        "num_tokens": len(res.tokens),
        "tokens": list(res.tokens),
        "timestamps": timestamps,
        "timestamps_strictly_increasing": strictly_increasing,
        "text": res.text,
    }


def main() -> int:
    ap = argparse.ArgumentParser(description="Rewind Zipformer Stage-D greedy transducer prototype")
    ap.add_argument("--models", default="/tmp/rewind-models", help="directory with ONNX + tokens.txt")
    ap.add_argument("--wav", default=None, help="16 kHz mono PCM16 WAV (default: synthetic 3s WAV)")
    ap.add_argument("--threads", type=int, default=4, help="sherpa-onnx ORT thread count")
    ap.add_argument("--tail-pad-sec", type=float, default=0.66, help="trailing zero-pad seconds")
    ap.add_argument("--chunk-sec", type=float, default=0.0, help="streaming feed chunk (0=whole buffer)")
    ap.add_argument("--blank-penalty", type=float, default=0.0, help="logit penalty on blank_id=0")
    ap.add_argument("--repeat", type=int, default=1, help="repeat clip N times with 0.5s gap")
    ap.add_argument("--skip-contract", action="store_true", help="skip NumPy Stage-D contract check")
    ap.add_argument("--json", action="store_true", help="emit JSON report")
    args = ap.parse_args()

    contract = None if args.skip_contract else verify_stage_d_contract(args.models)

    tmp_wav = None
    try:
        if args.wav:
            wav_source = args.wav
            sr, samples = load_wav_mono_f32(args.wav)
        else:
            fd, tmp_wav = tempfile.mkstemp(prefix="zipformer_synth_", suffix=".wav")
            os.close(fd)
            wav_source = f"generated:{tmp_wav}"
            generate_synthetic_wav(tmp_wav, duration_sec=3.0)
            sr, samples = load_wav_mono_f32(tmp_wav)

        result = run_sherpa_recognizer(
            args.models,
            sr,
            samples,
            num_threads=args.threads,
            tail_pad_sec=args.tail_pad_sec,
            chunk_sec=args.chunk_sec,
            blank_penalty=args.blank_penalty,
            repeat=args.repeat,
        )
    finally:
        if tmp_wav and os.path.exists(tmp_wav):
            os.unlink(tmp_wav)

    report = {"wav": wav_source, "contract": contract, "result": result}
    if args.json:
        print(json.dumps(report, indent=2, ensure_ascii=False))
        return 0

    if contract:
        print("Stage-D Contract (verified against ONNX + tokens.txt):")
        print(
            f"  blank={contract['blank_id']} ({contract['blank_token']}), "
            f"context_size={contract['context_size']}, "
            f"vocab_size={contract['vocab_size']} "
            f"(tokens.txt={contract['tokens_file_lines']} lines, "
            f"disambig={contract['disambig_tokens']})"
        )
        print(
            f"  encoder_dim={contract['encoder_dim']}, joiner_dim={contract['joiner_dim']}, "
            f"chunk={contract['chunk_frames']}/{contract['decode_chunk_len']} -> "
            f"{contract['encoder_out_frames']} frames @ {contract['frame_shift_sec']*1000:.0f} ms, "
            f"max_sym_per_frame={contract['max_sym_per_frame']}"
        )
        print(
            f"  joiner_int8 scale={contract['joiner_weight_scale']:.8f} "
            f"zp={contract['joiner_weight_zero_point']} "
            f"fp32_vs_dyn_int8_max_diff={contract['joiner_fp32_vs_dyn_int8_max_abs_diff']} "
            f"numpy_ref={contract['numpy_ref_self_test']}"
        )

    print(f"Run ({wav_source}):")
    print(
        f"  sherpa-onnx={result['sherpa_onnx_version']} "
        f"dur={result['audio_duration_sec']:.3f}s "
        f"steps={result['chunk_steps']} "
        f"load={result['load_ms']:.1f}ms "
        f"decode={result['decode_ms']:.1f}ms "
        f"RTF={result['rtf']:.4f}"
    )
    print(f"  tokens ({result['num_tokens']}): {result['tokens']}")
    print(f"  timestamps: {result['timestamps']}")
    print(f"  text: {result['text']!r}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
