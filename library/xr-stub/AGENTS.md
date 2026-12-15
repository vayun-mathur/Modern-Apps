# AGENTS.md — library/xr-stub/ (':library:xr-stub')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/xr-stub/` + allowed shared modules. Do not root-scan.

- Gradle: :library:xr-stub / dir: library/xr-stub/
- Package roots present: platform, ui, domain
- Entry files: ui/SpatialAppHost.kt, ui/SpatialSphereHost.kt, platform/XrCapabilities.kt, platform/XrPerception.kt

## Overview
**Purpose:** Non-spatial stand-in for `:library:xr` with the identical public API, substituted by `common-conventions-app` for the phone, watch and TV form-factor builds (`-PformFactor=phone|watch|tv`) so those APKs carry no Jetpack XR native libraries. Capabilities always report no spatial support, `SpatialAppHost` renders content directly, and perception creation returns null.
**Keep in sync:** any public API change in `library/xr/` (domain snapshots, `XrCapabilities`, `XrPerception`, `SpatialAppHost`) must be mirrored here in the same commit, or non-spatial builds fail to compile.

## Verify (this module only)
```
./gradlew :library:xr-stub:compileDevKotlin :library:xr-stub:testDevUnitTest
./gradlew :library:xr-stub:lint :library:xr-stub:lintVitalRelease
```
