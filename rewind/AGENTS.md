# AGENTS.md — rewind/ (':rewind')
> Scoped supplement. Global rules in root AGENTS.md apply. Stay inside rewind/ + library/wearlink/rewind + allowed shared modules.
- Gradle: :rewind / dir: rewind/ ; single merged phone+watch APK (like notes/), applicationId com.vayunmathur.rewind
- Entry: MainActivity (routes watches to ui/WearMainActivity), Route, Navigation, service/CaptureService
- Deps: :library:room, :library:wearlink, :library:log, :library:xr, Wear Compose, DataStore
## Overview
Purpose: watch-focused continuous speech journal. The watch turns on the mic (foreground CaptureService, user toggled) and transcribes continuously on-device; utterances are diarized into speaker-labelled segments grouped into conversations, stored on the watch (WearRewindStore JSON) and published over the Watch conduit (/rewind/segments, library/wearlink/rewind/WearRewindProtocol) to the phone, which ingests them into Room and renders a searchable daily journal (Journal.group by epoch day). Audio is never persisted or sent anywhere; only text segments exist, on-device only.
Transcription engine: platform/TranscriptionEngine boundary. Production target is an ultra-efficient English-first on-device ASR+diarization model (ideally single-model speaker ID, few languages OK) vendored via :library:ml - not Whisper; v1 runs OnDeviceTranscriber (on-device SpeechRecognizer stub, EXTRA_PREFER_OFFLINE) plus domain/Diarization (gap-split conversations, alternating-turn speaker heuristic). No cloud recognizer path exists. Replacing the heuristic with a real diarization model changes only the engine implementation.
Phone/watch separation: watch UI never mentions the phone; sync is silent conduit data. Phone journal never mentions the watch companion beyond the listening toggle.
## Key files
- domain/Diarization.kt, data/Segment+RewindDatabase+RewindRepository, data/WearRewindStore, data/RewindPrefs, platform/OnDeviceTranscriber, service/CaptureService, sync/WearRewindBridge, ui/JournalScreen, ui/WearScreens
## Verify
./gradlew :rewind:compileDevKotlin -PformFactor=phone ; ./gradlew :rewind:compileDevKotlin -PformFactor=watch ; ./gradlew :rewind:lint -PformFactor=phone ; ./gradlew :rewind:testDevUnitTest -PformFactor=phone

## Engine phases (plan 2026-12-16)
Phase 0 (scaffold): library/ml VadHandle, StreamingAsrHandle, SpeakerEmbedderHandle contracts (weights NOT vendored, unavailable) plus domain/OnlineSpeakerClusterer (cosine centroids, threshold 0.70, tested). Phase 1: vendor Silero VAD + Moonshine v2 Tiny (fallback sherpa Zipformer 20M) native graphs, wire CaptureService chunk pipeline. Phase 2: WeSpeaker embeddings per utterance + clusterer in Diarization. Phase 3: battery guardrails + optional phone offload. Phase 4: WER/DER fixtures. Go/no-go: RTF under 1 on watch CPU, peak RAM, battery per hour on device.
