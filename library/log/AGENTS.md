# AGENTS.md — library/log/ (':library:log')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/log/` + allowed shared modules. Do not root-scan.

- Gradle: :library:log / dir: library/log/
- Package roots present: (logging facade — one package)
- Entry files: Log.kt + MaInitProvider.kt (no MainActivity/Route — library)
- Deps: (none)
- Metadata: metadata_data/library-log.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Rageshake:** `LogBuffer` retains every emitted line in a bounded ring and `CrashCapture` persists crashes; `:library:rageshake` (consumed only by the `:library:ui` shell) builds `rageshake.zip` from them.
**Purpose:** Repo-wide logging facade — `Log` replaces `android.util.Log` everywhere (the literal `android.util.Log` import is lint-flagged). `MaInitProvider` (a `ContentProvider` merged from this module's manifest) inits the dev gate from the `debuggable` flag — no per-app `XxxApplication` init class is needed.
**How to use:** `Log.d/tag` etc. everywhere; never `android.util.Log`. Dev-vs-release follows the manifest `debuggable` flag automatically — no per-app init code.
**Entry points:** `Log.kt` → `MaInitProvider.kt`.
**Gotchas:** An `Application` subclass doing only `Log.init` is redundant — delete it (everysync's is the exception — it schedules sync).

## Key files
- com/vayunmathur/library/log/Log.kt — the facade (use this, never `android.util.Log`); `newErrorId()`/`errorWithId()` mint + log a short error-correlation id
- com/vayunmathur/library/log/NativeLoader.kt — the one guarded `System.loadLibrary` caller; every `<Feature>Native` wrapper loads through it and exposes the returned availability flag
- com/vayunmathur/library/log/LogBuffer.kt — bounded in-memory ring of emitted `Log` lines (dev lines only when the dev gate is on) with cross-session disk persistence (`filesDir/logs/prev_session.txt`); read by `:library:rageshake` for reports
- com/vayunmathur/library/log/BreadcrumbBuffer.kt — bounded in-memory ring of UI/lifecycle breadcrumbs plus live route back stack (class names only), updated by `MainNavigation`, `AppMessages`, and `WearShellActivity`
- com/vayunmathur/library/log/RageshakeContributors.kt — SPI registry allowing apps and libraries to contribute PII-free diagnostic sections to `rageshake.zip` (`extras/`) and tracking process uptime
- com/vayunmathur/library/log/CrashCapture.kt — default uncaught-exception handler: persists last 3 crashes to `filesDir/crashes/last_crash.txt` (rotation, never throws), then chains to the previous handler
- com/vayunmathur/library/log/MaInitProvider.kt — dev-gate init + `CrashCapture.install` via manifest merger (`AndroidManifest.xml` also sets `android:memtagMode="async"` on `<application>` for all apps; process-wide seccomp-BPF syscall allowlist startup runs alongside in `:library:seccomp`'s `SeccompInitProvider`)

## Verify (this module only)
```
./gradlew :library:log:compileDevKotlin
./gradlew :library:log:lint
```
