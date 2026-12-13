# AGENTS.md — madeveloper/ (':madeveloper')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `madeveloper/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> madeveloper (release by default)._
- Gradle: :madeveloper / dir: madeveloper/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:network, :library:format, :library:work, :library:xr
- Metadata: metadata_data/madeveloper.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Developer companion for the maproj infrastructure: git host pages, CI status, a read-only build catalog, and server-pushed dev installs.
**Key features:**
- Git pages over the host JSON (`/tests.json`, `/issues.json`, `/prs.json`) and native repo browsing via the first-party JSON API (`/api/repos[/<repo>]`, `/commits`, `/tree`, `/file` on git.maproj.org) with branch switching and commit detail (no diff endpoint: metadata + link-out)
- Read-only F-Droid catalog (`static.maproj.org/fdroid/repo/index-v2.json`, newest build per package)
- Pushed installs: paired WebSocket to `wss://api.maproj.org/dev/ws`, HTTPS download + SHA-256 verify, then a user-tapped PackageInstaller session (never silent)
**Architecture / data-flow:** `Navigation.kt` starts on `Route.Loading` (`MaDeveloperLoadingScreen`) via `rememberLoadingNavBackStack` until `MaDevViewModel.hasLoaded` flips true — immediately on any local cache hit (including partial home cache) or as soon as the first cold-start home endpoint succeeds while remaining endpoints stream into `state` with `loading = true` until all four settle — then resolves in place to `Route.Home`; `ui/` screens → `platform/MaDevViewModel` → `data/GitHostRepository` (`NetworkClient.execute` pooled HTTP/2, `FIRST_PARTY`, conditional GETs with `If-None-Match` / `If-Modified-Since` and `304 Not Modified` reuse over `data/LastGoodStore` on `Dispatchers.IO`) + `data/DevPushClient` seam over `WebSocketClient`; pure parsing, presentation mappings, and the install state machine live in `domain/` (`GitParsers`, `DevPresentation`, `DevProtocol`) with no Android imports.
**Entry points + reading order:** `Route` (`Loading` / `Home` / …) → `MainActivity.kt` → `Navigation.kt` → `platform/MaDevViewModel.kt` → `data/GitHostRepository.kt` / `domain/DevProtocol.kt`.
**Gotchas:**
- The JSON API has no diff endpoint — commit detail shows metadata (subject/body/author/time) plus a link-out to the git host; do not invent a diff view. The API may 404 until deployed server-side
- Android forbids silent installs here by design: a push only downloads and verifies (off the main thread), the Install button and system prompt do the rest; `PackageInstaller.Session.commit` uses `PendingIntent.FLAG_MUTABLE` with an explicit intent to the non-exported `InstallStatusReceiver`
- `android:allowBackup="false"` and exclude-all `data_extraction_rules.xml` keep per-device pairing credentials (`dev_push` SharedPreferences) and rebuildable caches out of cloud backup and device transfer; `PairingStore` clears corrupted preference types and falls back to fresh registration
- Screens constrain readable measure with `DesktopMaxWidthContainer`, and `HomeScreen`, `RepoScreenContent`, `TestsScreen`, and `PushScreen` switch to two-column layouts on `Expanded` widths (`isExpandedWidth()`)
- The `/dev/ws` server endpoint is built in parallel; the client is coded to the agreed JSON contract behind `DevSocketTransport`

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the developer UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry + navigation
- com/vayunmathur/madeveloper/MainActivity.kt
- com/vayunmathur/madeveloper/Navigation.kt
- com/vayunmathur/madeveloper/Route.kt
### data/ — git host, last-good cache, catalog and push transport
- com/vayunmathur/madeveloper/data/GitHostRepository.kt
- com/vayunmathur/madeveloper/data/LastGoodStore.kt
- com/vayunmathur/madeveloper/data/DevPushClient.kt
### domain/ — pure models, parsers, presentation and push protocol
- com/vayunmathur/madeveloper/domain/GitModels.kt
- com/vayunmathur/madeveloper/domain/GitParsers.kt
- com/vayunmathur/madeveloper/domain/DevPresentation.kt
- com/vayunmathur/madeveloper/domain/RepoBrowser.kt
- com/vayunmathur/madeveloper/domain/DevProtocol.kt
### platform/ — view model, pairing, notifications, installer
- com/vayunmathur/madeveloper/platform/MaDevViewModel.kt
- com/vayunmathur/madeveloper/platform/PairingStore.kt
- com/vayunmathur/madeveloper/platform/InstallNotifications.kt
- com/vayunmathur/madeveloper/platform/InstallStatusReceiver.kt
### ui/ — screens and shared rows/chrome
- com/vayunmathur/madeveloper/ui/MaDevNavEntries.kt
- com/vayunmathur/madeveloper/ui/MaDeveloperLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (Developer top bar, disabled refresh action, scaffold refresh indicator, empty content area)
- com/vayunmathur/madeveloper/ui/HomeScreen.kt
- com/vayunmathur/madeveloper/ui/HomeActivitySection.kt
- com/vayunmathur/madeveloper/ui/RepoRow.kt
- com/vayunmathur/madeveloper/ui/RepoScreen.kt
- com/vayunmathur/madeveloper/ui/RepoScreenContent.kt
- com/vayunmathur/madeveloper/ui/RepoFilesSection.kt
- com/vayunmathur/madeveloper/ui/TreeEntryRow.kt
- com/vayunmathur/madeveloper/ui/CommitsScreen.kt
- com/vayunmathur/madeveloper/ui/CommitsScreenContent.kt
- com/vayunmathur/madeveloper/ui/CommitScreen.kt
- com/vayunmathur/madeveloper/ui/CommitScreenContent.kt
- com/vayunmathur/madeveloper/ui/FileScreen.kt
- com/vayunmathur/madeveloper/ui/FileScreenContent.kt
- com/vayunmathur/madeveloper/ui/IssuesScreen.kt
- com/vayunmathur/madeveloper/ui/PullRequestsScreen.kt
- com/vayunmathur/madeveloper/ui/TestsScreen.kt
- com/vayunmathur/madeveloper/ui/CatalogScreen.kt
- com/vayunmathur/madeveloper/ui/PushScreen.kt
- com/vayunmathur/madeveloper/ui/CommitRow.kt
- com/vayunmathur/madeveloper/ui/ErrorCard.kt
- com/vayunmathur/madeveloper/ui/StaleBanner.kt
- com/vayunmathur/madeveloper/ui/StatusChip.kt

## Verify (this module only)
```
./gradlew :madeveloper:compileDevKotlin
./gradlew :madeveloper:lint
./gradlew :madeveloper:checkMetadata
```
