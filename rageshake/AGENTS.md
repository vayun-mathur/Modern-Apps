# AGENTS.md — rageshake/ (':rageshake')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `rageshake/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> rageshake (release by default)._
- Gradle: :rageshake / dir: rageshake/
- Package roots present: domain, intents, service
- Entry files: service/RageshakeService.kt (headless bound service; no launcher activity or UI)
- Deps: :library:rageshake, :library:log
- Metadata: metadata_data/rageshake.md (present; headless MAOS system service, no screenshots)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Standalone headless MAOS system app (`com.vayunmathur.rageshake`) that owns the GrapheneOS `OTHER_SENSORS` permission for shake-to-report so every other Modern App can declare `SENSORS_OPTOUT` and never receive Sensors access. Zero network permission, zero other permissions, no launcher icon.
**How it works:** Foreground apps using `:library:rageshake` bind to `RageshakeService` (`com.vayunmathur.maos.action.RAGESHAKE_SERVICE`, resolved with `PackageManager.MATCH_SYSTEM_ONLY`) while resumed and send a `Messenger` via `MSG_REGISTER`. `RageshakeService` runs `ShakePatternDetector` on the accelerometer only while at least one client is registered (`RageshakeClientRegistry`), broadcasts an empty `MSG_SHAKE` event on a recognised shake (never raw sensor values), and immediately unregisters the accelerometer when the last client unbinds or dies (`Binder.DeathRecipient`).
**Entry points:** `intents/RageshakeServiceContract.kt` → `service/RageshakeService.kt` → `domain/RageshakeClientRegistry.kt` + `ShakePatternDetector` in `:library:rageshake`.
**Gotchas:** Must NOT declare `com.vayunmathur.permission.SENSORS_OPTOUT` and must NOT request `INTERNET` or any privileged permission.

## Key files
- com/vayunmathur/rageshake/intents/RageshakeServiceContract.kt — validates bind action and incoming Messenger messages
- com/vayunmathur/rageshake/domain/RageshakeClientRegistry.kt — pure 0↔1 sensor lifecycle and dead-client pruning registry (unit-tested)
- com/vayunmathur/rageshake/service/RageshakeService.kt — exported bound service hosting accelerometer + Messenger fan-out

## Verify (this module only)
```
./gradlew :rageshake:compileDevKotlin -PformFactor=phone
./gradlew :rageshake:testDevUnitTest -PformFactor=phone
./gradlew :rageshake:lint :rageshake:lintVitalRelease -PformFactor=phone
```
