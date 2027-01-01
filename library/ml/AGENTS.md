# AGENTS.md — library/ml/ (':library:ml')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/ml/` + allowed shared modules. Do not root-scan.

- Gradle: :library:ml / dir: library/ml/
- Package roots present: (on-device inference runtimes — one package + Rust/native bridges)
- Entry files: per-model `*Handle` (no MainActivity/Route — library)
- Deps: (none — ONNX/LiteRT/ExecuTorch/Vulkan sessions live here)
- Metadata: metadata_data/library-ml.md (absent — libraries have none by design)
- Rust: yes / screenshotTest: no

## Overview
**Purpose:** On-device inference on the repo's Vulkan compute Rust runtime (`libmodelrunner.so` / `MlNative`) plus per-model handles: Whisper (speech), NLLB & MADLAD (translate), Gemma 4 text/vision/audio (assistant), Maia (chess), TinyCLIP / faces / segmentation (photos/camera), NNFP & MusicGate (Now Playing), Supertonic 3 (TTS), and PP-OCRv5 (`TextRecognizer`). No vendor SDKs.
**How to use:** Construct the model handle (`WhisperHandle`, `NllbHandle`, `MadladHandle`, `Gemma4Handle`, `MaiaHandle`, `ClipHandle`, `NnfpHandle`, `MusicGate`, `SelfieSegmenter`, `SubjectSegmenter`, `ModnetSegmenter`, `FaceDetector`/`FaceEmbedder`, `PalmDetector`, `SupertonicSynthesizer`, `TextRecognizer`), check `isAvailable`, and `close()` when done.
**Entry points:** The `*Handle` / segmenter / recognizer for your model → `MlHandle.kt` → `MlNative.kt`.
**Gotchas:** Model files are large and versioned per consumer — never share weights across models without checking compatibility; GPU paths need device-specific testing. Compute pipelines in `vulkan::pipeline::Shaders` compile lazily on first dispatch per `Kind` (errors name the failing shader; `conv_point_int4_dot` automatically disables `int8_dot` and falls back to `conv_point_int4` if a driver rejects pipeline creation; `rmsnorm` declares one SSBO per binding and automatically falls back to `rmsnorm_safe.comp` — pure Vulkan 1.0 `OpCapability Shader` with shared-memory tree reduction, zero subgroup ops and zero 16-bit storage/arithmetic, forceable via `MODELRUNNER_RMSNORM_SAFE=1` / `debug.modelrunner.rmsnorm_safe=1` — if a driver rejects `rmsnorm`). GPUs that lack `shaderFloat16` or `storageBuffer16BitAccess` (e.g. Adreno 619) or match known crashing Mali Bifrost/Midgard compilers (`vulkan::quirks`, `vendorID == 0x13B5`: `Mali-G71`/`G72`/`G51`/`G52`/`G31`/`T-series`, or `Mali-G76` on drivers `<= r32`) automatically use the software-packed fp16 shader set (`ML_PACKED_FP16`, two fp16 elements per `uint32` via `unpackHalf2x16`/`packHalf2x16` and atomic CAS half-word stores, keeping the same 2 bytes/element VRAM layout; forceable via `MODELRUNNER_PACKED_FP16=1`), and vision handles (`SelfieSegmenter`, `ModnetSegmenter`, `SubjectSegmenter`, `FaceDetector`, `FaceEmbedder`, `PalmDetector`) route directly to the pure-Rust CPU executor (`cpu_vision::CpuVisionNet`, also selectable via `MODELRUNNER_CPU_VISION=1` / `debug.modelrunner.cpu_vision=1`) on those Mali Bifrost/Midgard devices or when Vulkan compute is unavailable so `vkCreateComputePipelines` is never called on the crashing compiler. Every recorded arena is hard-checked against `VkPhysicalDeviceLimits::maxStorageBufferRange` (`Net::with_window`/`Net::rebuild`); Gemma 4's 12 sliding-window KV caches are ring buffers (`SLIDING_CACHE_CAP = 1024`, `Push::sliding == 2`) and prefill chunk widths adapt to `maxStorageBufferRange` so every tier through 16,384 fits inside Vulkan's 128 MiB floor (e.g. Adreno 660) while importing existing linear `GKV1` prefix caches cleanly with fp16 finiteness validation. `Net` splits plans with more than `MAX_OPS_PER_SUBMIT` (256) ops across sequential primary command buffers with cross-chunk arena barriers so large Gemma 4 passes stay below mobile GPU hang watchdogs, and any `VK_ERROR_DEVICE_LOST` marks and evicts the shared `Context` (and disables `int8_dot` process-wide) so `context::shared()` creates a fresh `VkDevice` immediately even while older handles are still tearing down. `TextRecognizer` is thread-safe without caller locks: passes are serialised internally and `close()` defers the native destroy until any in-flight pass returns; the Rust side enforces the same lifetime with the exclusive `OCR_LIFETIME` lock in `ocr_guard.rs` (recognise passes and `destroyOcr` take the same lock), so passes on one handle never overlap and a handle is never freed under a live `recognizeText` call.

## Rewind handles
- `StreamingAsrHandle.kt` + `TokenTable.kt` — streaming Zipformer en-20M handle (`inAssets()` loads `zipformer_encoder.maml`, `zipformer_decoder.maml`, `zipformer_joiner.maml`, and `tokens.txt` via `MlNative.createZipformer`/`transcribeZipformer`/`acceptZipformerPcm`/`finishZipformer`/`destroyZipformer`); Vulkan encoder + 10-layer streaming caches feed Stage-D CPU decoder/joiner greedy search, with streaming Kaldi fbank 39-frame PCM chunking, 0.66 s tail flush on `finishUtterance()`, and SentencePiece `TokenTable` text delivery to `Listener.onPartial`/`onFinal`.
- `VadHandle.kt` — Silero VAD v5 (16 kHz, 512-sample frame + 64-sample context + 128-dim LSTM) host-CPU handle (`inAssets()` loads `silero_vad_v5.maml`, graph id 32, via `MlNative.createSileroVad`/`sileroVadStep`/`resetSileroVad`/`destroySileroVad`); runs on CPU without requiring Vulkan.
- `SpeakerEmbedderHandle.kt` — per-utterance 3D-Speaker ERes2Net (192-dim) speaker embedding handle (`inAssets()` loads `eres2net.maml`, graph id 31, via `MlNative.createSpeakerEmbedder`/`embedSpeaker`/`destroySpeakerEmbedder`); variable-length Vulkan trunk (`Reshaped<u32>`) + host-CPU Kaldi fbank, global-mean CMVN, unbiased temporal statistics pooling, and `seg_1` projection.

## Key files
- com/vayunmathur/library/ml/MlNative.kt — JNI surface to `libmodelrunner.so`
- com/vayunmathur/library/ml/MlHandle.kt — shared native-handle lifetime (`handle`/`isAvailable`/idempotent `close`) plus the asset/file descriptor factories every `*Handle` and `SupertonicSynthesizer`/`MusicGate` build on
- com/vayunmathur/library/ml/Gemma4Handle.kt — Gemma 4 E2B handle (+ `Gemma4Prompt.kt`, `Gemma4Prefix.kt`, `Gemma4Sampling.kt`, `Gemma4NgramDraft.kt`, `Gemma4VisionHandle.kt`, `Gemma4AudioHandle.kt`); Rust decoder (`nets/gemma4.rs`, `gemma4_config.rs`, `gemma4_param.rs`, `gemma4_head.rs`) supports both E2B (`GemmaConfig::e2b()`, graph IDs 20/21/26) and parameterized Gemma Mini / Gemma 3 models (`GemmaConfig::mini_512m_65k()`, `gemma3_270m()`, `gemma3_510m_depth_pruned()`, `ple_dim == 0`, `has_s10_qint: bool`, `HeadQuant::I8`/`I4`, graph IDs 33/34/35 `GEMMA_MINI_TEXT/EMBED/HEAD`) with dynamic KV/arena sizing against `maxStorageBufferRange`
- com/vayunmathur/library/ml/WhisperHandle.kt
- com/vayunmathur/library/ml/NllbHandle.kt
- com/vayunmathur/library/ml/MadladHandle.kt
- com/vayunmathur/library/ml/MaiaHandle.kt
- com/vayunmathur/library/ml/ClipHandle.kt
- com/vayunmathur/library/ml/NnfpHandle.kt
- com/vayunmathur/library/ml/MusicGate.kt
- com/vayunmathur/library/ml/Faces.kt
- com/vayunmathur/library/ml/PalmDetector.kt — MediaPipe Hands `palm_detection_full` (`palm_detection.maml`, graph id 36, 192×192 letterboxed RGB) handle over `nets::palm_detector`, `post::palm` (2,016 SSD anchors + weighted NMS), and `post::palm_verify` (canonical-frame CIELAB + Sobel open-palm check)
- com/vayunmathur/library/ml/Segmentation.kt — `SegmentationMask` + `NativeSegmenter` (`SelfieSegmenter.kt`, `SubjectSegmenter.kt`, `ModnetSegmenter.kt`)
- com/vayunmathur/library/ml/SupertonicSynthesizer.kt
- com/vayunmathur/library/ml/TextRecognizer.kt

## Verify (this module only)
```
./gradlew :library:ml:compileDevKotlin
./gradlew :library:ml:lint
```
