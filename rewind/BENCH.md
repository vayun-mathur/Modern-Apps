# Rewind Phase-0/1 bench — 2026-12-16

Models downloaded and hash-verified (not committed; fetch via the URLs in
rewind-models.json, weights are runtime-port inputs, not APK assets yet):

- sherpa-onnx streaming Zipformer en-20M INT8 (encoder 41 MB, decoder 2.0 MB,
  joiner 254 KB, tokens 5 KB) — Apache-2.0 sherpa-onnx / Next-gen Kaldi.
- Silero VAD + 3D-Speaker embedding: download blocked by HF rate-limit on this
  host at bench time; retry at vendor time. Interim: pure EnergyVad gate.

Host bench (devvm, x86, sherpa-onnx 2.0.4, 4 threads): recognizer loads, 3 s
dummy audio decodes in 0.056 s (RTF 0.019). This proves the model+runtime pair
works and is far under real-time on a server CPU; it does NOT prove watch RTF.

Remaining Phase-1 work (explicit, not faked): port the Zipformer transducer to
the library/ml Vulkan runtime (a new nets/zipformer graph) or make a supply-chain
decision to ship the sherpa-onnx runtime; measure RTF/RAM/battery on Pixel Watch;
then wire StreamingAsrHandle/VadHandle/SpeakerEmbedderHandle to native and drop
the EnergyVad interim. Until then handles report unavailable and Rewind keeps
the platform-recognizer stub.
