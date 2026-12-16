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

## Engine status
Zipformer en-20M `.maml` assets (`zipformer_encoder.maml`, `zipformer_decoder.maml`, `zipformer_joiner.maml`) ship uncompressed (`noCompress += "maml"`) in `src/main/assets/rewind-models/`, loadable via `:library:ml` `StreamingAsrHandle.inAssets()`. `VadHandle` and `SpeakerEmbedderHandle` weights are not vendored yet; `RewindEngine` stays on `OnDeviceTranscriber` until VAD, speaker embeddings, and the transducer decoder/joiner search are wired. `domain/OnlineSpeakerClusterer` provides tested cosine-centroid clustering (threshold 0.70).
