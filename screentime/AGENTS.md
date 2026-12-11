# AGENTS.md — screentime/ (':screentime')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `screentime/` + allowed shared modules. Do not root-scan.

_Install: ./install screentime (dev by default)._
- Gradle: :screentime / dir: screentime/
- Package roots present: ui, data, domain, platform, widget, intents
- Entry files: MainActivity.kt + Route.kt + Navigation.kt (single host; FrictionActivity stays a system-triggered activity)
- Deps: :library:room, :library:widgets, :library:xr
- Metadata: metadata_data/screentime.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** On-device screen-time dashboard — per-app usage, app timers + instant pauses, Wind Down (grayscale + DND), friction nudges, Glance widget. Sibling of `parentalcontrols/` (self-control vs supervised control). No account, nothing uploaded.
**Key features:** `platform/UsageHistory` + `domain/HourBuckets` feed dashboard/charts; `AppTimers`/`Suspender`/`Coordinator` enforce limits; `WindDownApplier` + `WindowScheduler` run bedtime; widget mirrors the dashboard. Assistant read via `intents/GetUsageIntent` (`screentime_get_usage`): aggregates only — today's total + top 5 apps with durations, built by `domain/ScreentimeUsageSummary` from `UsageHistory` per-package totals; no per-event data crosses, and missing usage access returns a typed empty summary.
**Entry points:** `MainActivity.kt` → `Navigation.kt` (`rememberLoadingNavBackStack` with `LoadingPage()` rendering `ui/ScreenTimeLoadingScreen.kt` until `ScreenTimeViewModel.hasLoaded` emits, then `Route.Dashboard`; plus `AppDetails(packageName)/AppTimerPickerDialog(packageName)/WindDown`) → `ui/DashboardScreen.kt` → `platform/ScreenTimeViewModel.kt` → `platform/Coordinator.kt` → `data/Rules.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the screen-time UI renders in a spatial panel; everywhere else it renders directly, unchanged. `FrictionActivity` stays a separate system-triggered activity and is not wrapped.

**Gotchas:**
- Usage access is a special grant — behavior without it is an empty dashboard, not an error; handle gracefully
- Metadata previews live in `src/screenshotTest/kotlin/com/vayunmathur/screentime/ui/MetadataPreviews.kt` — verify live timer/pause enforcement on device

## Key files
### data/ + domain/ — rules + buckets
- com/vayunmathur/screentime/data/ScreenTimeDatabase.kt
- com/vayunmathur/screentime/data/Rules.kt
- com/vayunmathur/screentime/data/Migrations.kt
- com/vayunmathur/screentime/domain/HourBuckets.kt
- com/vayunmathur/screentime/domain/ScreentimeUsageSummary.kt — aggregates-only assistant summary (today's total + top 5 apps, capped/truncated)
### intents/ — assistant IPC
- com/vayunmathur/screentime/intents/GetUsageIntent.kt — validated `screentime_get_usage` contract (signature-guarded, NoDisplay)
### platform/ — coordination, enforcement, and receivers
- com/vayunmathur/screentime/platform/Coordinator.kt
- com/vayunmathur/screentime/platform/ScreenTimeViewModel.kt
- com/vayunmathur/screentime/platform/AppTimers.kt
- com/vayunmathur/screentime/platform/Suspender.kt
- com/vayunmathur/screentime/platform/UsageAccess.kt
- com/vayunmathur/screentime/platform/UsageHistory.kt
- com/vayunmathur/screentime/platform/WindDownApplier.kt
- com/vayunmathur/screentime/platform/WindowScheduler.kt
- com/vayunmathur/screentime/platform/Receivers.kt
### ui/ + widget/ — dashboard + widget (the entries)
- com/vayunmathur/screentime/MainActivity.kt
- com/vayunmathur/screentime/Route.kt
- com/vayunmathur/screentime/Navigation.kt
- com/vayunmathur/screentime/ui/NavigationEntries.kt
- com/vayunmathur/screentime/ui/ScreenTimeLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (dashboard top app bar, Week/Day toggle, scaffold refresh indicator, clean empty body)
- com/vayunmathur/screentime/ui/DashboardScreen.kt
- com/vayunmathur/screentime/ui/AppDetailsScreen.kt
- com/vayunmathur/screentime/ui/dialogs/AppTimerPickerDialog.kt — stateless timer picker for the Route.AppTimerPickerDialog destination
- com/vayunmathur/screentime/ui/FrictionScreen.kt
- com/vayunmathur/screentime/ui/WindDownScreen.kt
- com/vayunmathur/screentime/ui/UsageBarChart.kt
- com/vayunmathur/screentime/ui/UsageFormat.kt
- com/vayunmathur/screentime/ui/UsagePeriodControls.kt — shared Week/Day period toggle and date range stepper
- com/vayunmathur/screentime/ui/AppIconImage.kt
- com/vayunmathur/screentime/widget/ScreenTimeGlanceWidget.kt — Glance widget, receiver, and refresh push

## Verify (this module only)
```
./gradlew :screentime:compileDevKotlin
./gradlew :screentime:lint
./gradlew :screentime:checkMetadata
```
