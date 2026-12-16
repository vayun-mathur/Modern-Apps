# Zipformer `.maml` Converter Design (Stage B)

Target export: `sherpa-onnx-streaming-zipformer-en-20M-2023-02-17 (INT8)` (pins in `rewind/rewind-models.json`, config in `library/ml/src/main/rust/src/nets/zipformer.rs`).
Machine-readable tensor table: `scripts/ml/zipformer_inventory.json` (generated and checked by `scripts/ml/zipformer_census.py`).

## 1. Census Summary

| Part | ONNX file | ONNX size | Nodes | Inits | Proposed graph ID | `.maml` tensors | Est. `.maml` size |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| Encoder | `encoder.int8.onnx` | 42,845,182 B | 2,774 | 677 | `zipformer_encoder` = **28** | 525 | ~19,891,360 B (46.4%) |
| Decoder | `decoder.onnx` | 2,092,272 B | 9 | 4 | `zipformer_decoder` = **29** | 5 | ~1,046,752 B (50.0%) |
| Joiner | `joiner.int8.onnx` | 259,572 B | 8 | 4 | `zipformer_joiner` = **30** | 3 | ~258,176 B (99.5%) |
| **Total** | | **45,197,026 B** | **2,791** | **685** | (next free after `modnet = 27`) | **533** | **~21,196,288 B (46.9%)** |

Why three `.maml` graphs instead of one bundle:
- Matches `scripts/ml/maml_convert.py`'s single-input CLI (`model --graph <name> -o out.maml`) and `rewind/rewind-models.json`'s three source files.
- Keeps the host-CPU transducer decoder + joiner (`~1.30 MiB` total, Stage D) out of the encoder's Vulkan `VkBuffer` upload on watch GPUs.

### Architecture pinned from ONNX metadata & shapes
- Streaming chunk input: `x: f32 [N, 39, 80]` (`decode_chunk_len = 32`, `T = 39`, `FEATURE_DIM = 80`).
- Conv2dSubsampling stem (`encoder_embed`): 3 convs (`k=3x3`, strides `(1,1)/(2,2)/(1,2)`, pads `(0,1,0,1)/(0,0,0,0)/(0,0,0,0)`) reduce `[39, 80]` -> `[16, 19]` at 128 channels (`128 * 19 = 2432`), projected by `encoder_embed.out [2432, 256]` to `T_0 = 16` frames of `d_model = 256`.
- 5 Zipformer encoder stacks (`encoders.0..4`), **2 layers/stack** (10 layers total), U-Net pyramid downsampling factors `[1, 2, 4, 8, 2]` (`T_stack = [16, 8, 4, 2, 8]`) and `left_context_len = [64, 32, 16, 8, 32]`.
- Per-layer widths: `d_model = 256`, `ffn_dim = 768` (3 FFN modules), `attn_heads = 8` (`Q/K` head dim `24` -> `192`, `V1/V2` head dim `12` -> `96`, `P_query` head dim `4` -> `32`; `in_proj` outputs `192+192+96+32 = 512`), `cnn_module_kernel = 31` (2 ConvModules), `BasicNorm` + `BypassModule`.
- Output: `downsample_output` (factor 2, `16 -> 8` frames) + `encoder_proj [256, 512]` -> `encoder_out: f32 [N, 8, 512]`.
- Streaming caches: 7 state groups x 5 stacks = **35 cache inputs / 35 cache outputs** (`cached_len_{0..4}` `i64 [2, N]`, `cached_avg_{0..4}` `[2, N, 256]`, `cached_key_{0..4}` `[2, L_s, N, 192]`, `cached_val_{0..4}` and `cached_val2_{0..4}` `[2, L_s, N, 96]`, `cached_conv1_{0..4}` and `cached_conv2_{0..4}` `[2, N, 256, 30]`).
- Decoder (`context_size = 2`, `vocab_size = 500`, `tokens.txt` has 502 lines including `#0`/`#1` disambiguation symbols): `Gather([500, 512]) -> Conv1d([512, 4, 2], group=128) -> Relu -> Gemm([512, 512]) -> decoder_out [N, 512]`.
- Joiner (`joiner_dim = 512`): `Tanh(encoder_out + decoder_out) -> Linear([512, 500]) -> logit [N, 500]`.

### Initializer accounting (100% covered, 0 unaccounted)
- **Encoder (677 initializers)**:
  - `244 int8`: 122 `*_quantized` (`MatMulInteger`) weights + 122 `*_zero_point` scalars (**all 122 verified == 0**, strictly symmetric).
  - `382 float32`:
    - 122 `*_scale` scalars (all in `[9.833e-5, 8.290e-2]`; all normal in fp16, max fp16 rounding rel error `4.68e-4`).
    - 126 `Conv` weights + biases (3 stem 2D + 20 `pointwise_conv1` + 20 `depthwise_conv` + 20 `pointwise_conv2`).
    - 92 1D linear biases (`51 x [256]`, `11 x [512]`, `30 x [768]`); the other 30 `MatMulInteger` ops are bias-free (10 `linear_pos`, 10 `pooling.proj`, 10 `in_proj2`).
    - 1 `onnx::Slice_459` (`[1, 9999, 256]`, **10,238,976 B** = 24.2% of encoder ONNX) sinusoidal relative-position table.
    - 5 `downsample.query` (`[256]`: stacks 1..4 + `downsample_output`).
    - 4 `upsample` biases (`[2,1,256]`, `[4,1,256]`, `[8,1,256]`, `[2,1,256]`).
    - 10 `norm_final` `exp(log_eps)` scalars (`5.118..20.175`), 10 `BypassModule` scales, 10 combiner scales (5 pairs `(a, b)` for `out_combiner{,_1,_2,_3}` + `skip_modules.4`, each verified `|a + b - 1| <= 3.2e-8`).
    - 2 hardcoded math constants: `1.0` (`DoubleSwish` `x * sigmoid(x - 1)`) and `-0.5` (`BasicNorm` `Pow`).
  - `50 int64 + 1 int32` = **51** shape/index scaffolding constants (all fold away).
- **Decoder (4 initializers)**: all `float32` (`embedding [500,512]`, `conv [512,4,2]`, `decoder_proj.weight [512,512]`, `decoder_proj.bias [512]`); 1 `Constant` (`int64 [1]`) for `Squeeze` folds away.
- **Joiner (4 initializers)**: `output_linear.weight_quantized` (`int8 [512,500]`), `weight_zero_point` (`int8 = 0`), `weight_scale` (`f32 = 0.01298527`, fp16 rel err `3.08e-6`), `bias` (`f32 [500]`).

---

## 2. ONNX -> `.maml` Mapping & Converter Transforms

`maml_convert.py` should collect Zipformer via **architecture-driven named/anchored walks** (`ARCHITECTURES["zipformer_encoder" | "zipformer_decoder" | "zipformer_joiner"]`, like `gemma4_audio` and `tinyclip`), NOT the generic topological `collect_layers`:
- `encoder.int8.onnx` uses `MatMulInteger` with anonymous `onnx::MatMul_NNNN_quantized` initializers and interleaves `encoder_pos` / `linear_pos` for both layers of a stack ahead of layer 0's `feed_forward1.out_proj`.
- Asserting exact node names, shapes, zero-points (`== 0`), bias presence/absence, and `EXPECTED_OPS` guarantees any upstream re-export fails loudly.

### Key converter-side folds & layout transforms

1. **Verbatim symmetric `DTYPE_I8` for `MatMulInteger` (112 encoder + 1 joiner)**:
   - Transpose `weight_quantized` `[in, out]` -> `[out, in, 1, 1]` as `DTYPE_I8` **without re-quantizing** (zero double-quantization loss; `zp == 0` verified everywhere).
   - Broadcast scalar `weight_scale` to `[out]` fp16 (matches `ConvPointInt8`'s per-output-channel scale slot).
   - Emit `[out]` fp16 bias (real for 92 encoder + 1 joiner; synthesised zero for the 20 bias-free `pooling.proj` and `in_proj2` layers, recorded in the digest key).
2. **Pre-fold `pe` (`onnx::Slice_459`) x `linear_pos` into 10 static fp16 constants**:
   - Because `T = 39` and `left_context_len = [64, 32, 16, 8, 32]` are fixed in the ONNX input signatures, each stack's slice of `onnx::Slice_459` is constant:
     - Stack 0: `[4920:5015]` (`L = 95`), Stack 1: `[4960:5007]` (`L = 47`), Stack 2: `[4980:5003]` (`L = 23`), Stack 3: `[4990:5001]` (`L = 11`), Stack 4: `[4960:5007]` (`L = 47`).
   - Compute `pos_emb = pe[start:end] @ (W_i8.astype(f64) * scale)` in fp64, reshape `[L, 8, 4]` -> transpose `[8, 4, L]` fp16 (`Kind::Constant`).
   - **Savings**: shrinks **10.32 MB -> 28.5 KB** (360x) and removes 5 `Slice` + 5 `DynamicQuantizeLinear` + 10 `MatMulInteger` + 10 `Cast` + 20 `Mul` + 10 `Reshape` + 10 `Transpose` ops.
3. **Swap GLU halves in `pointwise_conv1` (20 layers) + per-channel int8 pointwise convs (40 layers)**:
   - ONNX `pointwise_conv1` outputs `[up (0..256) | gate (256..512)]` for `up * sigmoid(gate)`.
   - `:library:ml`'s existing `Builder::gated_activate(x, Act::Sigmoid)` computes `activate(first_half) * second_half` (`[gate | up]`).
   - Swapping rows `[256:512]` before `[0:256]` in `pointwise_conv1`'s weight and bias lets Stage C reuse `Builder::gated_activate(x, Act::Sigmoid)` with **zero new GLU shader**.
   - Lift all 40 pointwise 1D convs (`[out, in, 1]`) to `[out, in, 1, 1]` and quantize per-channel to `DTYPE_I8` (measured worst cosine: `0.999974` on `pointwise_conv1`, `0.999971` on `pointwise_conv2` — far above `MIN_INT8_COSINE = 0.999`). Cuts pointwise weights from 7.86 MiB fp16 to 3.93 MiB int8.
4. **Keep 3 stem convs + 20 depthwise convs (`[256, 1, 31]`, `group=256`) in fp16**:
   - Lift depthwise `[256, 1, 31]` -> `[256, 1, 1, 31]`. Total weight footprint is only 396 KB fp16 (31 taps/channel has negligible int8 win, matching `selfie`'s policy).
5. **Pack `BasicNorm`, `BypassModule`, and combiner scalars into host-read tables**:
   - `t0`: synthesised `[256]` all-ones fp16 gain for `Builder::rms_norm`.
   - `t1`: `[10]` fp16 `exp(log_eps)` per layer -> Stage C reads via `Weights::read_f16` at plan-build time and passes `eps` directly to `Builder::rms_norm(x, 0, eps)` (**zero new norm shader**).
   - `t2`: `[10]` fp16 `BypassModule` scales `s_g`; `t3`: `[5, 2]` fp16 `(a, b)` combiner pairs.

### Ordered `.maml` tensor table summary

#### `zipformer_encoder` (graph id 28, **525 tensors**)
- **Shared + stem (`t0..t12`, 13 tensors)**:
  - `t0` `basic_norm.ones` (`f16 [256]`)
  - `t1` `basic_norm.eps` (`f16 [10]`, host-read)
  - `t2` `bypass.scales` (`f16 [10]`, host-read)
  - `t3` `combiner.scales` (`f16 [5, 2]`, host-read)
  - `t4..t9` `stem.conv{0,3,6}` (3 fp16 weight+bias pairs)
  - `t10..t12` `stem.out` (`i8 [256, 2432, 1, 1]` + scale + bias)
- **5 stacks (`t13..t520`, 508 tensors)**: for each stack `s ∈ 0..4`:
  - If `s > 0`: `stack.{s}.downsample.query` (`f16 [256]`, 1 tensor)
  - 2 layers (`l ∈ 0..1`), **50 tensors/layer** in forward order:
    1. `ffn1.{in,out}_proj` (2 x int8 triple = 6)
    2. `pooling.proj` (1 x int8 triple, zero bias = 3)
    3. `self_attn.in_proj` (1 x int8 triple = 3)
    4. `self_attn.pos_emb` (folded `f16 [8, 4, L_s]` = 1)
    5. `self_attn.out_proj` (1 x int8 triple = 3)
    6. `conv1.{pw1,dw,pw2}` (int8 triple swapped + fp16 pair + int8 triple = 8)
    7. `ffn2.{in,out}_proj` (6)
    8. `self_attn.{in_proj2 (zero bias), out_proj2}` (6)
    9. `conv2.{pw1,dw,pw2}` (8)
    10. `ffn3.{in,out}_proj` (6)
  - If `s > 0`: `stack.{s}.upsample.bias` (`f16 [f_s, 1, 256]`, 1 tensor)
- **Output (`t521..t524`, 4 tensors)**:
  - `t521` `downsample_output.query` (`f16 [256]`)
  - `t522..t524` `encoder_proj` (`i8 [512, 256, 1, 1]` + scale + bias)

#### `zipformer_decoder` (graph id 29, **5 tensors**)
- `t0` `decoder.embedding.weight` (`f16 [500, 512]`, host-read)
- `t1..t2` `decoder.conv` (`f16 [512, 4, 1, 2]` lifted + synthesised zero bias `f16 [512]`, `group=128`)
- `t3..t4` `decoder_proj` (`f16 [512, 512, 1, 1]` + `f16 [512]`; `Gemm transB=1` already `[out, in]`)

#### `zipformer_joiner` (graph id 30, **3 tensors**)
- `t0..t2` `output_linear` (`i8 [500, 512, 1, 1]` verbatim transpose + `f16 [500]` broadcast scale + `f16 [500]` bias)

---

## 3. Shape / Quant Scaffolding to Fold vs Runtime Forward Ops

### Encoder (`2,774` ONNX nodes)

| Category | Nodes | ONNX ops | Disposition |
| :--- | ---: | :--- | :--- |
| Shape scaffolding | 687 | `Unsqueeze:228, Gather:171, Concat:114, Shape:100, Mul:45, Neg:20, Div:5, Reshape:4` | **Fold away** (fixed `N=1, T=39`, static stack lengths `16/8/4/2/8`) |
| Dynamic int8 quant scaffolding | 483 | `Mul:244, Cast:122, DynamicQuantizeLinear:117` | **Fold away** (activations stay fp16 in `:library:ml`; weights are `DTYPE_I8`) |
| Shape/index scaffolding | 118 | `Add:50, Range:30, Sub:20, Tile:10, Equal:4, Where:4` | **Fold away** (`encoder_pos` slice bounds, `GatherElements` skew indices, `Expand` shape checks) |
| Static PE slice (+ 10 `linear_pos`) | 5 (+10) | `Slice:5` (+ 10 `MatMulInteger` already folded) | **Fold into** 10 `self_attn.pos_emb` fp16 constants |
| Layout `Reshape` / `Transpose` | 243 | `Transpose:123, Reshape:120` | **Absorbed** by `[C, 1, T]` layout & head-aware attention shaders |
| **Subtotal folded / absorbed** | **1,536** | **(55.4% of encoder graph)** | **Zero runtime dispatches** |
| Weighted `Conv` + `MatMulInteger` + biases + scales | 316 | `MatMulInteger:122 (112 live), Add:106, Conv:63, Mul:25` | **Emit to `.maml`** -> `Conv` / `ConvPointInt8` / `RmsNorm` / `Affine` |
| `DoubleSwish` (`x * sigmoid(x - 1)`) | 159 | `Sub:53, Sigmoid:53, Mul:53` | **Fuse into** producing `Conv` / `ConvPointInt8` via new `Act::DoubleSwish` |
| `GLU` (`a * sigmoid(b)`) | 60 | `Split:20, Sigmoid:20, Mul:20` | **Fuse into** existing `Builder::gated_activate(Act::Sigmoid)` (converter swaps halves) |
| `BasicNorm` math | 40 | `Mul:20, ReduceMean:10, Pow:10` (+ 10 `Add(eps)` above) | **Maps to** existing `Builder::rms_norm(x, t0, eps)` |
| Streaming cache routing & QKV slicing | 344 | `Slice:94, Concat:85, Unsqueeze:85, Gather:80` | **Stage C** plan cache inputs/outputs + `Builder::slice_channels` / `concat` |
| Residuals, bypasses, combiners | 125 | `Add:115, Sub:10` (+ 20 combiner/bypass `Mul` in weighted row above) | **Stage C** `Builder::add` / `affine` (bypass `x_in + s*(x_out - x_in)`) |
| Attention & relative-pos skew | 65 | `MatMul:40, Softmax:15 (10 attn + 5 ds), GatherElements:10` | **Stage C** `attn_scores_prescaled` (`scale=1.0`!), `RelPosSkew`, `softmax`, `attn_apply` |
| Causal running average (`PoolingModule`) | 110 | `Unsqueeze:30, Add:20, Cast:20, Mul:20, CumSum:10, Reciprocal:10` | **Stage C** `CausalCumAvg` (over `T <= 16` frames + `cached_avg`/`cached_len`) |
| Pyramid downsample / upsample | 19 | `ReduceSum:10, Mul:5 (softmax weight), Expand:4` (+ 5 `Softmax` above) | **Stage C** `SimpleDownsample` (factors 2/4/8/2/2) + `SimpleUpsample` (factors 2/4/8/2) |

### Decoder (`9` nodes) & Joiner (`8` nodes)
- **Decoder**: 5 scaffolding/layout ops (`Cast:1, Constant:1, Squeeze:1, Transpose:2`) fold away; 4 live ops (`Gather`, `Conv(group=128)`, `Relu`, `Gemm`).
- **Joiner**: 4 quant-scaffolding ops (`DynamicQuantizeLinear:1, Cast:1, Mul:2`) fold away; 4 live ops (`Add`, `Tanh`, `MatMulInteger`, `Add(bias)`).

---

## 4. Stage C Readiness & Critical Pitfalls

### Already supported by `:library:ml` (no new shaders needed)
- `Conv` (3 stem 2D convs + 20 depthwise `1 x 31` `group=256` convs)
- `ConvPointInt8` (all 112 encoder linears + 40 pointwise 1x1 convs)
- `Builder::gated_activate(x, Act::Sigmoid)` (all 20 conv-module GLUs, once `pointwise_conv1` halves are swapped)
- `Builder::rms_norm(x, 0, eps)` (all 10 `BasicNorm` layers using shared `t0` ones + `t1` host-read `eps`)
- `Builder::attn_scores_prescaled` (**CRITICAL**: Zipformer has NO `1/sqrt(24)` multiply between `Q@K^T` and `Softmax` — scaling is folded into `in_proj`. Passing `scale = 1.0` avoids silently dividing attention logits by `4.9x`!)
- `Builder::attn_apply`, `Builder::softmax`, `Builder::constant`, `Builder::add`, `Builder::slice_channels`, `Builder::concat`

### New runtime primitives needed in Stage C (`nets::zipformer`)
1. **`Act::DoubleSwish`**: add `x * (1.0 / (1.0 + exp(-(x - 1.0))))` to `Act` and the conv/pointwise shaders (fuses all 53 uses at zero extra dispatches).
2. **`RelPosSkew` (10 uses)**: takes `Q_pos @ pos_emb^T` (`[8, T_q, T_kv + T_q - 1]`) and indexes `(T_q - 1 - q) + k` into `[8, T_q, T_kv]` to add onto `Q @ K^T` (can fuse directly into a `RelPosAttnScores` shader or a tiny skew+add pass).
3. **`CausalCumAvg` (10 uses)**: computes `(cached_avg * cached_len + cumsum(x)) / (cached_len + 1..T)` and emits the last-step `(new_cached_avg, new_cached_len)` for `T <= 16`.
4. **`SimpleDownsample` (5 uses, `f ∈ {2,4,8}`) & `SimpleUpsample` (4 uses, `f ∈ {2,4,8}`)**: tiny temporal attention-pooling (`softmax(x . query)` over `f`-frame blocks) and repeat-by-`f` + bias add.

## 5. Exact Next Step (Stage B -> Stage C)

1. Add `GRAPHS["zipformer_encoder"] = 28`, `GRAPHS["zipformer_decoder"] = 29`, `GRAPHS["zipformer_joiner"] = 30` (and matching `graph::ZIPFORMER_{ENCODER,DECODER,JOINER}` in `library/ml/src/main/rust/src/weights.rs`), plus `collect_zipformer_{encoder,decoder,joiner}` in `scripts/ml/maml_convert.py` implementing the exact 525 / 5 / 3 tensor tables pinned in `scripts/ml/zipformer_inventory.json`.
2. Run `maml_convert.py --print-digest` on `/tmp/rewind-models/{encoder.int8.onnx,decoder.onnx,joiner.int8.onnx}`, pin all three digests in `EXPECTED_DIGEST`, and generate `/tmp/rewind-models/zipformer_{encoder,decoder,joiner}.maml`.
3. Begin **Stage C**: implement the 4 small ops above + `nets::zipformer` encoder Vulkan `Plan` builder in `library/ml/src/main/rust/src/nets/zipformer.rs`, verify tensor-for-tensor layout against `zipformer_encoder.maml`, and parity-check `encoder_out` + updated streaming caches against `sherpa-onnx` on fixed audio chunks.
