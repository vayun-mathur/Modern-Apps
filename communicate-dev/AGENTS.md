# AGENTS.md — communicate-dev/ (':communicate-dev')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `communicate-dev/` + `communicate/`.

- Gradle: :communicate-dev / dir: communicate-dev/
- Module type: Android library (`common-conventions-library`); it is not an app and has no `applicationId`, launcher icon, or store metadata.
- Host: `:communicate` links this module only from its `dev` variant (`devImplementation`). Release builds do not compile, link, or package it.
- This module is dev-build-only by owner decision and is excluded from the repo line count for `:communicate`.
- Package names under `com.vayunmathur.communicate.*` are kept where JNI symbol names (Rust crates `communicate_signal` / `communicate_mls`), protobuf/wire formats, Room schemas, and persisted DataStore/auth formats freeze them. The library namespace (`com.vayunmathur.communicatedev`) only names this module's own R/resources.
- Entry files: none in this module yet. The host's registration entries live in `communicate/src/dev/java/com/vayunmathur/communicate/ui/RegistrationEntries.kt` (dev variant) with a Google-Voice-only release counterpart in `communicate/src/release/`; the three line feature gates likewise live in `communicate/src/dev/` (on) and `communicate/src/release/` (off).
- Deps: :library, :library:ui, :library:log, :library:network, :library:image, :library:room, :library:aosp-stubs (compileOnly)

## Overview
**Purpose:** Owns the dev-only messaging lines of Communicate — WhatsApp, Signal, and RCS (data, transports, crypto, registration UI, and sync services) — so those lines do not count against or ship in the `:communicate` release app. Dev builds of `:communicate` gain the lines through this module; release behaviour is unchanged.
**Key features:**
- WhatsApp primary client line (Noise + Double Ratchet), Signal line (libsignal + Rust protocol), and RCS line (SIP/MSRP + MLS E2EE) for dev builds
- Registration wizard screens for the three lines (route sub-stacks owned by the host's `Route`)
- Line sync foreground services, declared in this module's manifest so they merge only into dev builds
**Architecture / data-flow:** Host (`:communicate`, dev variant) links this module via `devImplementation`. The per-line data/transports (`communicate/data/<line>/`), Rust crates, and protobuf sources still live in the host in the current stage and move here next; unified conversation models, the repository facade, the in-call registry, and notification spaces stay in the host. Registration UI and the line feature gates are already variant-segregated in the host (`src/dev` real, `src/release` stubs), which is the seam the remaining move follows.
**Gotchas:**
- Never add this module as an `implementation` dependency of `:communicate`; it is `devImplementation` only. A release APK containing these classes is a regression.
- `:library:aosp-stubs` is `compileOnly` only — it must never be packaged.
- Registration wizards are host route sub-stacks (`Route.WhatsAppRegistration`, `Route.SignalRegistration`, RCS routes); step state stays in route arguments, not in held selection state.
- RingRTC is the only WebRTC distribution allowed on the classpath; never add another WebRTC dependency.

## Verify (this module only)
```
./gradlew :communicate-dev:compileDebugKotlin
./gradlew :communicate-dev:lint
./gradlew :communicate:compileDevKotlin
./gradlew :communicate:compileReleaseKotlin
```
