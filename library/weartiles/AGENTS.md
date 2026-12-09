# AGENTS.md — library/weartiles/ (':library:weartiles')

> Scoped supplement. Global rules in root `AGENTS.md` apply.

- Gradle: :library:weartiles / dir: library/weartiles/
- Package: `com.vayunmathur.library.weartiles` (flat, one package)
- Entry files: `MaTileService.kt` (shared TileService shell), `TileSnapshot.kt`, `TileLayout.kt`
- Deps: `androidx.wear.tiles:tiles` + `androidx.wear.protolayout:protolayout`
  (first-party AndroidX, pinned in `gradle/libs.versions.toml`; no third-party
  supply-chain risk beyond Google Maven, same as Glance/Wear Compose)

## Purpose
Wear OS Tiles — the swipeable watch-home cards, the watch equivalent of
phone Glance widgets (`:library:widgets` / `MaWidget`). A tile renders from
one immutable local snapshot, never from the network: each watch-capable
app's wear-side store (conduit-synced JSON in app-private storage) is the
data source, exactly as phone widgets render from cache alone.

## How to use
Each app declares one `service/<App>TileService.kt` subclass of
`MaTileService` in its own module/manifest with
`android:permission="com.google.android.wearable.permission.BIND_TILE_PROVIDER"`
(tiles belong to each app like phone widgets do; the Watch conduit app
owns no other app's tile): override `loadSnapshot()` (runs off the main
thread on `Dispatchers.IO`; binds `WearLinkBridge`, reads the wear store,
and maps to `TileSnapshot`), `previewSnapshot()` (deterministic sample for
tests/previews), and `launchActivityName` (the exported entry activity
`MainActivity` a tap opens, which routes watches to `WearMainActivity`).
Call `MaTileService.requestUpdate(context, ServiceClass)` from the wear
store when a fresh snapshot lands; the tile also self-refreshes on the
`freshnessMillis` timeline cadence. Layout (expanded circular-safe root
`Box` with click-to-launch and ellipsized centered text), timeline,
`iconResId`-keyed resources versioning, IO dispatch and fallback rendering
live here, not per app.

## Verify
```
./gradlew :library:weartiles:lint :library:weartiles:lintVitalRelease
./gradlew :library:weartiles:testDevUnitTest
```
