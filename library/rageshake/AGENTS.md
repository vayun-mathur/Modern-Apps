# AGENTS.md — library/rageshake/ (':library:rageshake')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/rageshake/` + allowed shared modules. Do not root-scan.

- Gradle: :library:rageshake / dir: library/rageshake/
- Package roots present: (rageshake — one package)
- Entry files: RageShakeHost.kt + RageShakeDialog.kt + RageShake.kt (no MainActivity/Route — library)
- Deps: :library:log (`LogBuffer`, `CrashCapture`, `BreadcrumbBuffer`, `RageshakeContributors`), :library:e2ee-p2p (`Pqc` ML-KEM-768 + AES-256-GCM report encryption)
- Metadata: metadata_data/library-rageshake.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Comprehensive zero-permission bug reporting (Rageshake v2) for every Modern App. Consumed by `:library:ui` (`MaActivity` / `MaFragmentActivity` via `RageShakeHost`, `SettingsPage`'s Support → Report a problem row via `RageShakeTrigger`, and Voxels via `installRageShakeOverlay()`) as an `implementation` dependency — app modules never depend on this module or name its types — and by `:rageshake` (the standalone headless MAOS system provider) for `ShakePatternDetector` and `RageshakeContract`.
**How it works:**
- While resumed, `ShakeSensor` binds via `SystemRageshakeClient` to the preinstalled MAOS system service handling `RageshakeContract.ACTION_RAGESHAKE_SERVICE` (`PackageManager.MATCH_SYSTEM_ONLY`), falling back to local accelerometer sampling on non-MAOS devices. `RageShakeTrigger.request()` also opens the sheet manually from Settings (covering TV, XR, tablets, and accessibility) or post-crash snackbars (`PostCrashPrompt`).
- Before opening the full-page `ModalBottomSheet` (`RageShakeDialog`), `RageShakeHost` captures a window screenshot via `PixelCopy` (skipped when `FLAG_SECURE` is set). The sheet shows a single clickable "Upload at `git.maproj.org/rageshake`" link at the top, description input, an "Encrypt report" checkbox (checked by default), inline previews for the screenshot and user-attached images/videos/audio (`OpenMultipleDocuments`, capped at 20 MiB total), and Save (SAF) / Share (`RageshakeFileProvider`) / Open upload page actions.
- `RageShake` builds format `"2"` `rageshake-<timestamp>.zip`. By default (`encryptReport = true`), all diagnostic entries (`manifest.json`, `description.txt`, `screenshot.png`, `attachments/*`, `ui_state.json`, `system.json`, `breadcrumbs.txt`, `logs.txt`, `logs_prev.txt` persisted on `ON_STOP` and crashes, `logcat.txt` own-PID, `exit_reasons.txt` API 30+ `ApplicationExitInfo` + ANR/native traces, `crashes/last_crash*.txt` and `crashes/seccomp_last_trap.txt`, `threads.txt`, `extras/*.txt` from `RageshakeContributors`, and `watch_rageshake.zip` when relayed from a paired watch within 30 min) are zipped and encrypted by `RageshakeEncryption` (`MARSPQC1` header + FIPS 203 ML-KEM-768 encapsulation + SHA-256 KDF + AES-256-GCM) into `payload.enc`, and the outer zip carries only minimal non-sensitive routing `manifest.json` (`appPackage`, `encrypted`, `encryptionScheme`, `recipientKeyId`, `category`, `formFactor`, crash/ANR booleans), `payload.enc`, and `README.txt`. When `encryptReport = false`, the diagnostic entries are emitted directly in the outer zip. Decrypt locally with `scripts/decrypt_rageshake.sh <encrypted.zip> [out.zip]` using `~/.config/ma-rageshake/mlkem768-priv.der`.
**Gotchas:** Zero network, storage, or location permissions; the manifest declares `<queries>` for `ACTION_RAGESHAKE_SERVICE` and `RageshakeFileProvider` (`${applicationId}.rageshake.fileprovider`) over `cacheDir/rageshake/`. Keep dialog strings in this module's own `strings.xml`.

## Key files
- com/vayunmathur/library/rageshake/RageshakeContract.kt — shared `ACTION_RAGESHAKE_SERVICE` action, Messenger codes, and `MATCH_SYSTEM_ONLY` resolver
- com/vayunmathur/library/rageshake/SystemRageshakeClient.kt — bound-service Messenger client for the MAOS headless rageshake provider
- com/vayunmathur/library/rageshake/ShakeDetector.kt — `ShakePatternDetector` + `ShakeSensor`
- com/vayunmathur/library/rageshake/RageShakeCategory.kt — triage category enum recorded in the zip manifest
- com/vayunmathur/library/rageshake/RageShakeTrigger.kt — in-process manual trigger channel
- com/vayunmathur/library/rageshake/RageShakeAttachment.kt — user media attachment model + SAF loader (20 MiB cap, safe zip names)
- com/vayunmathur/library/rageshake/RageShakeCollectors.kt — screenshot, UI state, system/memory/storage/permissions, `ApplicationExitInfo`, own-PID logcat, and thread-dump collectors
- com/vayunmathur/library/rageshake/PostCrashPrompt.kt — one-time per-launch unseen crash/ANR watermark check (suppresses non-crash/ANR latest exits such as install, update, or force-stop unless a newer JVM crash occurred, and ignores crashes older than `PackageInfo.lastUpdateTime`)
- com/vayunmathur/library/rageshake/RageshakeFileProvider.kt — dedicated `FileProvider` for sharing `cacheDir/rageshake/*.zip`
- com/vayunmathur/library/rageshake/RageshakeEncryption.kt — embedded ML-KEM-768 recipient SPKI public key and `MARSPQC1` ML-KEM-768 + AES-256-GCM payload encryption/decryption via `:library:e2ee-p2p`
- com/vayunmathur/library/rageshake/RageShake.kt — format `"2"` zip builder (encrypted by default, plaintext opt-out) and `UPLOAD_URL`
- com/vayunmathur/library/rageshake/RageShakeHost.kt — sensor/trigger/lifecycle/post-crash host composable
- com/vayunmathur/library/rageshake/RageShakeDialog.kt — full-page `ModalBottomSheet` UI

## Verify (this module only)
```
./gradlew :library:rageshake:compileDevKotlin :library:rageshake:testDevUnitTest :library:rageshake:lint
```
