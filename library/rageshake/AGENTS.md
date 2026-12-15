# AGENTS.md — library/rageshake/ (':library:rageshake')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/rageshake/` + allowed shared modules. Do not root-scan.

- Gradle: :library:rageshake / dir: library/rageshake/
- Package roots present: (rageshake — one package)
- Entry files: RageShakeHost.kt + RageShake.kt (no MainActivity/Route — library)
- Deps: :library:log (LogBuffer + CrashCapture)
- Metadata: metadata_data/library-rageshake.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Shake-to-report for every Modern App, as a library of its own. Consumed only by `:library:ui` (the shared activity shell: `MaActivity` wraps content in `RageShakeHost`; `installRageShakeOverlay()` covers the Voxels activities) as an `implementation` dependency — app modules never depend on this module and never name its types.
**How it works:** `ShakeSensor`/`ShakePatternDetector` recognise a shake from the accelerometer while the host is resumed; `RageShakeHost` raises the report dialog; `RageShake` builds `rageshake.zip` (manifest.json + description.txt + the `LogBuffer` log ring + persisted `CrashCapture` crashes) and the user saves it through the system document picker. The report is always a saved file, never a network call, so apps without the INTERNET permission get the identical flow to apps that have it; the user uploads the file at `https://git.maproj.org/rageshake` (`RageShake.UPLOAD_URL`).
**Entry points:** `RageShakeHost.kt` → `RageShake.kt` → `LogBuffer`/`CrashCapture` in `:library:log`.
**Gotchas:** No network, storage, or location permission is used or needed. Keep dialog strings in this module's own `strings.xml`.

## Key files
- com/vayunmathur/library/rageshake/ShakeDetector.kt — `ShakePatternDetector` (pure, tested) + `ShakeSensor` accelerometer binding
- com/vayunmathur/library/rageshake/RageShake.kt — builds `rageshake.zip`; `UPLOAD_URL` is the upload page
- com/vayunmathur/library/rageshake/RageShakeHost.kt — `RageShakeHost` (sensor lifecycle + dialog) and `RageShakeDialog` (shell-facing)

## Verify (this module only)
```
./gradlew :library:rageshake:compileDevKotlin
./gradlew :library:rageshake:lint
```
