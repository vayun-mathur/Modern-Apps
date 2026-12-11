# AGENTS.md — logviewer/ (':logviewer')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `logviewer/` + allowed shared modules. Do not root-scan.

_Install: ./install logviewer (dev by default)._
- Gradle: :logviewer / dir: logviewer/
- Package roots present: ui, data, domain, platform, intents, provider
- Entry files: Route.kt + ui/LogViewerPage.kt (hosts MainNavigation) + ui/LogViewerScreen.kt + intents/LogcatActivity.kt + intents/ErrorReportActivity.kt (no MainActivity — viewer surfaces reached via intents, navigation hosted inside LogViewerPage)
- Deps: :library:xr
- Metadata: metadata_data/logviewer.md (present)
- Rust: no / screenshotTest: yes

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `LogViewerPage` wraps `MainNavigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the log viewer renders in a spatial panel; everywhere else it renders directly, unchanged. The viewer has no MainActivity or launcher entry; both permission-guarded entry activities host the same `LogViewerPage`, so the single wrap covers every viewer surface.

## Overview
**Purpose:** On-device log + crash-report reader — logcat with level/buffer/regex filters, tombstones, system error reports, share-without-saving. 100% offline.
**Key features:** `platform/LogcatReader` (bounded tail read, allowlisted buffers, interruptible subprocess) + `LogViewerController`/`ViewModel` (`SavedStateHandle` filter/font-size/trace survival) over `domain/LogDocument`/`LogKind`/`LogLevel`; heads-up `HiddenFrameworkApi` for system access; `provider/BlobProvider` (read-only, size-capped in-memory gzip share); crash→app-log jump; adaptive wide-screen filter/stack-trace side panels and `DesktopMaxWidthContainer`.
**Entry points:** `intents/LogViewerIntents.kt` (validated launch contracts) → `intents/LogcatActivity.kt` (log) / `intents/ErrorReportActivity.kt` (reports) → `platform/LogViewerController.kt` → `platform/LogcatReader.kt` / `platform/ErrorReportReader.kt` (canonical `/data/tombstones` and `/data/anr` path checks) → `domain/LogDocument.kt`.
**Gotchas:** Needs privileged log access — behavior differs by build/signature; never assume logcat is readable everywhere.

## Key files
### intents/ + provider/ — viewer surfaces (the entries)
- com/vayunmathur/logviewer/intents/LogcatActivity.kt
- com/vayunmathur/logviewer/intents/ErrorReportActivity.kt
- com/vayunmathur/logviewer/intents/LogViewerIntents.kt — wire constants plus `parseLogcatIntent` and `isValidErrorReportIntent` validation
- com/vayunmathur/logviewer/provider/BlobProvider.kt — read-only, size-bounded in-memory gzip `ContentProvider`
### data/ + domain/ — tombstones + log model
- com/vayunmathur/logviewer/data/TombstoneFiles.kt
- com/vayunmathur/logviewer/domain/LogDocument.kt
- com/vayunmathur/logviewer/domain/LogKind.kt
- com/vayunmathur/logviewer/domain/LogLevel.kt
### platform/ — readers + controller + ViewModel
- com/vayunmathur/logviewer/platform/LogViewerController.kt
- com/vayunmathur/logviewer/platform/LogViewerViewModel.kt
- com/vayunmathur/logviewer/platform/LogViewerUiContract.kt
- com/vayunmathur/logviewer/platform/LogcatReader.kt
- com/vayunmathur/logviewer/platform/ErrorReportReader.kt
- com/vayunmathur/logviewer/platform/HiddenFrameworkApi.kt
- com/vayunmathur/logviewer/platform/ReportHeaders.kt
- com/vayunmathur/logviewer/platform/LogLoadResult.kt
### Root — navigation
- com/vayunmathur/logviewer/Route.kt — Loading (startup hold until initial log/report load settles) + Viewer + SetFilterDialog (DialogPage, initialFilter in route, result via RESULT_SET_FILTER)
### ui/ — viewer + dialogs
- com/vayunmathur/logviewer/ui/LogViewerLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (Log Viewer top bar, scaffold refresh indicator, empty content area)
- com/vayunmathur/logviewer/ui/LogViewerScreen.kt — adaptive screen: expanded two-pane filter or stack-trace side panels, `DesktopMaxWidthContainer` for single-pane wide reports
- com/vayunmathur/logviewer/ui/LogViewerPage.kt — MainNavigation host via `rememberLoadingNavBackStack` gated on `LogViewerViewModel.hasLoaded`; Loading (`LoadingPage`) holds until initial load settles, Viewer entry renders the screen, SetFilterDialog entry renders TextInputDialog
- com/vayunmathur/logviewer/ui/components/LogLineList.kt
- com/vayunmathur/logviewer/ui/components/LogcatFilterSidePanel.kt — expanded-width logcat regex/level/buffer filter and text-size side panel
- com/vayunmathur/logviewer/ui/components/LogcatTopBarControls.kt — compact top-bar regex, level, and buffer controls
- com/vayunmathur/logviewer/ui/components/ShareFabMenu.kt — expandable Copy/Share/Save FAB menu
- com/vayunmathur/logviewer/ui/components/StackTraceSidePanel.kt
- com/vayunmathur/logviewer/ui/dialogs/StackTraceDialog.kt
- com/vayunmathur/logviewer/ui/dialogs/TextInputDialog.kt

## Verify (this module only)
```
./gradlew :logviewer:compileDevKotlin
./gradlew :logviewer:lint
./gradlew :logviewer:checkMetadata
```
