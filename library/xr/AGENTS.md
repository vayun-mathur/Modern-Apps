# AGENTS.md — library/xr/ (':library:xr')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/xr/` + allowed shared modules. Do not root-scan.

- Gradle: :library:xr / dir: library/xr/
- Package roots present: platform, ui, domain
- Entry files: ui/SpatialAppHost.kt, platform/XrCapabilities.kt, domain/XrLayout.kt (no MainActivity/Route — shared library)
- Deps: androidx.xr.compose:compose, androidx.xr.runtime:runtime, androidx.xr.scenecore:scenecore (only module allowed to depend on the Jetpack XR SDK)

## Overview
**Purpose:** Shared Android XR scaffolding: the capability snapshot, the capability-to-layout decision, and the one spatial host composable every app wraps its root content in. One APK serves phones and headsets: off XR the host renders content directly; with spatial UI available it hosts the same content in a single spatial panel.
**How to use:** Apps depend on `:library:xr` and wrap their root composable in `SpatialAppHost { ... }`. Apps never name `androidx.xr.*` types; capability reads go through `platform/XrCapabilities`, layout decisions through the pure `domain/` functions.
**Gotchas:** Capabilities change at runtime (Home Space vs Full Space), so they are read in composition, never cached at startup. `Subspace` content does not render in Android Studio previews; XR visual proof is emulator captures only. Material3-XR is not a dependency (alpha-only train, no consumer yet).

## Key files
### platform/ — Jetpack XR wrapper (only XR API touchpoint)
- com/vayunmathur/library/xr/platform/XrCapabilities.kt — `LocalSpatialCapabilities` to pure snapshot; all-false off XR
### ui/ — spatial host
- com/vayunmathur/library/xr/ui/SpatialAppHost.kt — `Subspace { SpatialPanel { content } }` when spatial, content directly otherwise
### domain/ — pure decisions (no Android/Compose)
- com/vayunmathur/library/xr/domain/XrLayout.kt — `XrCapabilitiesSnapshot`, `decideLayout`, main-panel size constants

## Verify (this module only)
```
./gradlew :library:xr:compileDevKotlin :library:xr:testDevUnitTest
./gradlew :library:xr:lint :library:xr:lintVitalRelease
```
