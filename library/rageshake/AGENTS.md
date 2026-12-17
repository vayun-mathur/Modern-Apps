# AGENTS.md — library/rageshake/ (':library:rageshake')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/rageshake/` + allowed shared modules. Do not root-scan.

- Gradle: :library:rageshake / dir: library/rageshake/
- Package roots present: (rageshake — one package)
- Entry files: RageShakeHost.kt + RageShake.kt (no MainActivity/Route — library)
- Deps: :library:log (LogBuffer + CrashCapture)
- Metadata: metadata_data/library-rageshake.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Shake-to-report for every Modern App, as a library of its own. Consumed by `:library:ui` (the shared activity shell: `MaActivity` wraps content in `RageShakeHost`; `installRageShakeOverlay()` covers the Voxels activities) as an `implementation` dependency — app modules never depend on this module or name its types — and by `:rageshake` (the standalone headless MAOS system provider) for `ShakePatternDetector` and `RageshakeContract`.
**How it works:** While the host is resumed, `ShakeSensor` first attempts to bind via `SystemRageshakeClient` to a preinstalled system service handling `RageshakeContract.ACTION_RAGESHAKE_SERVICE` (`PackageManager.MATCH_SYSTEM_ONLY`), allowing apps on MAOS to keep `SENSORS_OPTOUT` and receive only empty `MSG_SHAKE` triggers without `OTHER_SENSORS`; on non-MAOS devices it falls back to local `ShakePatternDetector` accelerometer sampling. `RageShakeHost` raises the report dialog; `RageShake` builds `rageshake.zip` (manifest.json + description.txt + the `LogBuffer` log ring + persisted `CrashCapture` crashes) and the user saves it through the system document picker. The report is always a saved file, never a network call, so apps without the INTERNET permission get the identical flow to apps that have it; the user uploads the file at `https://git.maproj.org/rageshake` (`RageShake.UPLOAD_URL`).
**Entry points:** `RageShakeHost.kt` → `ShakeDetector.kt` / `SystemRageshakeClient.kt` → `RageShake.kt` → `LogBuffer`/`CrashCapture` in `:library:log`.
**Gotchas:** No network, storage, or location permission is used or needed; the manifest declares only `<queries>` for `ACTION_RAGESHAKE_SERVICE`. Keep dialog strings in this module's own `strings.xml`.

## Key files
- com/vayunmathur/library/rageshake/RageshakeContract.kt — shared `ACTION_RAGESHAKE_SERVICE` action, Messenger message codes, and `MATCH_SYSTEM_ONLY` resolver
- com/vayunmathur/library/rageshake/SystemRageshakeClient.kt — bound-service Messenger client for the MAOS headless rageshake provider
- com/vayunmathur/library/rageshake/ShakeDetector.kt — `ShakePatternDetector` (pure, tested) + `ShakeSensor` (system service on MAOS, local accelerometer fallback elsewhere)
- com/vayunmathur/library/rageshake/RageShake.kt — builds `rageshake.zip`; `UPLOAD_URL` is the upload page
- com/vayunmathur/library/rageshake/RageShakeHost.kt — `RageShakeHost` (sensor lifecycle + dialog) and `RageShakeDialog` (shell-facing)

## Verify (this module only)
```
./gradlew :library:rageshake:compileDevKotlin
./gradlew :library:rageshake:lint
```
