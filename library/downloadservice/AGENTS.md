# AGENTS.md — library/downloadservice/ (':library:downloadservice')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/downloadservice/` + allowed shared modules. Do not root-scan.

- Gradle: :library:downloadservice / dir: library/downloadservice/
- Package roots present: (foreground-download helpers — one package)
- Entry files: InitialDownloader.kt (no MainActivity/Route — library)
- Deps: :library (permission-free edge; WorkManager comes from
  androidx.work directly — the `:library:work` helpers schedule that module's
  own reminders, nothing reusable here)
- Metadata: metadata_data/library-downloadservice.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Foreground downloads for large assets/models (ML weights, offline DBs) — declares INTERNET itself so consumers don't have to. Used by speech/translate (models), networklocation (beacon DBs).
**How to use:** `InitialDownloader`/`InitialModelDownloadChecker` for first-run gates (file lists live in the consumer's `platform/` or `data/`); `ModelDownloadWorker` for WorkManager-driven fetches; URLs in `ModelUrls`. When every requested file is already on disk at its expected size, the gate awaits `DataStoreUtils.snapshot()` (and hashes unverified files offline with SHA-256 on `Dispatchers.IO`) before showing `InitialDownloadScreen` or enqueuing `ModelDownloadWorker`; `InitialDownloadScreen` also cancels the unique work and exits immediately if all files become verified on disk regardless of `WorkInfo.State`.
**Entry points:** `InitialDownloader.kt` → `ModelUrls.kt` → `ModelDownloadWorker.kt`.
**Gotchas:** On-device paths are `/storage/emulated/0/Android/data/<pkg>/files/<fileName>` (`+.part` while downloading) — never hardcode, resolve per hosting app (libraries have no `applicationId`).

## Key files
- com/vayunmathur/library/downloadservice/DownloadTls.kt — process-wide `SSLSocketFactory` hook so host apps pin download `HttpsURLConnection`s to their `TrustBundle` without a library-to-library dependency on `:library:network`
- com/vayunmathur/library/downloadservice/InitialDownloader.kt
- com/vayunmathur/library/downloadservice/ModelDownloadWorker.kt
- com/vayunmathur/library/downloadservice/ModelUrls.kt
- com/vayunmathur/library/downloadservice/ParallelDownloader.kt — 6-connection parallel HTTP `Range` downloader (`ParallelRangeDownloader` + `.part.chunks` resume bitmap + reusable `fetchRanges`) for large files ≥ 16 MiB and partial-archive byte-range batches

## Verify (this module only)
```
./gradlew :library:downloadservice:compileDevKotlin
./gradlew :library:downloadservice:lint
```
