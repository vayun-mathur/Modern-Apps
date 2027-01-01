# AGENTS.md — library/xr/ (':library:xr')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/xr/` + allowed shared modules. Do not root-scan.

- Gradle: :library:xr / dir: library/xr/
- Package roots present: platform, ui, domain
- Entry files: ui/SpatialAppHost.kt, platform/XrCapabilities.kt, domain/XrLayout.kt (no MainActivity/Route — shared library)
- Deps: androidx.xr.compose:compose, androidx.xr.runtime:runtime, androidx.xr.scenecore:scenecore, androidx.xr.arcore:arcore (only module allowed to depend on the Jetpack XR SDK; excludes `androidx.xr.arcore:arcore-play-services`, `com.google.ar:core`, and `com.google.android.gms` so only OpenXR ships — no Google Play Services for AR)

## Overview
**Purpose:** Shared Android XR scaffolding: the capability snapshot, the capability-to-layout decision, and the one spatial host composable every app wraps its root content in. One APK serves phones and headsets: off XR the host renders content directly; with spatial UI available it hosts the same content in a single spatial panel.
**How to use:** Apps depend on `:library:xr` and wrap their root composable in `SpatialAppHost { ... }`. Apps never name `androidx.xr.*` types; capability reads go through `platform/XrCapabilities`, layout decisions through the pure `domain/` functions.
**Gotchas:** Capabilities change at runtime (Home Space vs Full Space), so they are read in composition, never cached at startup. `Subspace` content does not render in Android Studio previews; XR visual proof is emulator captures only. Material3-XR is not a dependency (alpha-only train, no consumer yet). `consumer-rules.pro` + the same-FQN stubs under `com/android/extensions/xr/` defend XR launches against R8: the stub lifecycle owner's singleton must survive (its registry holds it weakly), and the system-jar callback interfaces (`function.Consumer`, `splitengine.MessageGroupCallback`/`RequestCallback`) must stay visible with their methods, or R8 strips the generated callback implementations and the system dies with AbstractMethodError/IllegalStateException shortly after launch on XR.

## Key files
### platform/ — Jetpack XR wrapper (only XR API touchpoint)
- com/vayunmathur/library/xr/platform/XrCapabilities.kt — `LocalSpatialCapabilities` to pure snapshot; all-false off XR
- com/vayunmathur/library/xr/platform/XrPerception.kt — ARCore planes/device pose/centre-ray raycast/anchors to pure snapshots; `create` returns null off XR
### ui/ — spatial host
- com/vayunmathur/library/xr/ui/SpatialAppHost.kt — `Subspace { SpatialPanel { content } }` when spatial, content directly otherwise
- com/vayunmathur/library/xr/ui/SpatialSphereHost.kt — mono `SpatialExternalSurfaceSphere` inside `Subspace` when `isContent3dEnabled` (delivers `Surface` lifecycle callbacks; composes nothing off XR)
### domain/ — pure decisions (no Android/Compose)
- com/vayunmathur/library/xr/domain/XrLayout.kt — `XrCapabilitiesSnapshot`, `decideLayout`, main-panel size constants
- com/vayunmathur/library/xr/domain/XrPerception.kt — `XrVec3`, `XrPlaneSnapshot`, `XrHitSnapshot`, `XrPerceptionSnapshot` (metres, +Y up)

## Verify (this module only)
```
./gradlew :library:xr:compileDevKotlin :library:xr:testDevUnitTest
./gradlew :library:xr:lint :library:xr:lintVitalRelease
```

## Form-factor builds
Phone, watch and TV builds substitute `:library:xr-stub` for this module (`-PformFactor=phone|watch|tv` in `common-conventions-app`); only spatial builds use this module. Every app build must name one form factor — there is no default/universal build — so any public API change here must be mirrored in `library/xr-stub/` in the same commit or the non-spatial builds fail to compile.
