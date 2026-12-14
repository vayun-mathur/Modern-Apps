# AGENTS.md — screentime/ (':screentime')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `screentime/` + allowed shared modules. Do not root-scan.

_Install: ./install screentime (dev by default)._
- Gradle: :screentime / dir: screentime/
- Package roots present: ui, data, domain, platform, widget, intents
- Entry files: ScreenTimeApplication.kt + MainActivity.kt + Route.kt + Navigation.kt (single host; FrictionActivity stays a system-triggered activity)
- Deps: :library:room, :library:widgets, :library:xr
- Metadata: metadata_data/screentime.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** On-device screen-time dashboard — per-app usage, app timers + instant pauses, Wind Down (grayscale + DND), friction nudges, Glance widget. Sibling of `parentalcontrols/` (self-control vs supervised control). No account, nothing uploaded.
**Key features:** `platform/UsageHistory` + `domain/HourBuckets` feed dashboard/charts; `AppTimers`/`Suspender`/`Coordinator` enforce limits; `WindDownApplier` + `WindowScheduler` run bedtime; widget mirrors the dashboard. Assistant read via `intents/GetUsageIntent` (`screentime_get_usage`): aggregates only — today's total + top 5 apps with durations, built by `domain/ScreentimeUsageSummary` from `UsageHistory` per-package totals; no per-event data crosses, and missing usage access returns a typed empty summary.
**Entry points:** `ScreenTimeApplication.kt` (hides the `.LauncherAlias` launcher entry on MAOS, Cast-style) → `MainActivity.kt` → `Navigation.kt` (`rememberLoadingNavBackStack` with `LoadingPage()` rendering `ui/ScreenTimeLoadingScreen.kt` until `ScreenTimeViewModel.hasLoaded` emits, then `Route.Dashboard`; plus `Limits` (MAOS-only third bottom-bar tab), `AppDetails(packageName)/AppTimerPickerDialog(packageName)/WindDown`) → `ui/DashboardScreen.kt` → `platform/ScreenTimeViewModel.kt` → `platform/Coordinator.kt` → `data/Rules.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the screen-time UI renders in a spatial panel; everywhere else it renders directly, unchanged. `FrictionActivity` stays a separate system-triggered activity and is not wrapped.

**MAOS vs elsewhere:** The launcher entry is an `activity-alias` (`.LauncherAlias`); `ScreenTimeApplication` disables it at runtime when `EnforcementSupport.limitsSupported` (the wellbeing `SUSPEND_APPS` + `OBSERVE_APP_USAGE` grants, only ever held on MAOS) — the same signal Cast uses — so on MAOS there is no launcher icon and the OS surfaces the app, while ordinary installs keep the icon and open normally, byte-identical APK. The dashboard reads public `UsageStatsManager` APIs: `UsageAccess.ensure` cannot self-grant without the `SYSTEM_WELLBEING` role, so elsewhere it reports denied and the dashboard prompts the user to grant Usage Access in Settings, after which charts and lists work. The **Limits tab** (third bottom-bar item: Week/Day/Limits) exists only where `limitsSupported`: it sets a daily timer per app from one list, and reaching it pauses the app immediately via the usage observer + suspender. Wind Down's **Custom** section starts a one-off manual wind-down (30/60/120 min, end instant in `ScreenTimePrefs`, boundary alarm in `WindowScheduler`) applying the configured effects, including system grayscale where `grayscaleSupported` (`WRITE_SECURE_SETTINGS` via the role, declared in the manifest). Enforcement degrades gracefully (logged no-ops, never crashes): app suspension (`Suspender`), timer observers (`AppTimers`) and Wind Down grayscale (`WindDownApplier`) need the role/hidden APIs and stay inert; Wind Down DND still works once the user grants notification-policy access.

**Gotchas:**
- Usage access is a special grant — behavior without it is an empty dashboard, not an error; handle gracefully
- Metadata previews live in `src/screenshotTest/kotlin/com/vayunmathur/screentime/ui/MetadataPreviews.kt` — verify live timer/pause enforcement on device

## Key files
### data/ + domain/ — rules, prefs + buckets
- com/vayunmathur/screentime/data/ScreenTimeDatabase.kt
- com/vayunmathur/screentime/data/ScreenTimePrefs.kt — single SharedPreferences owner (`screentime_spent`, `screentime_observers`, `screentime_suspended`, `screentime_winddown_applied`) with `ClassCastException` corruption recovery
- com/vayunmathur/screentime/data/LaunchableAppsCache.kt — non-throwing atomic JSON cache in `cacheDir` (`screentime-launchable-apps.json`) for launchable `(packageName, label)` pairs (recording locale and `PackageManager.getChangedPackages` sequence) so startup hydrates app labels immediately while `PackageManager` refreshes in the background
- com/vayunmathur/screentime/data/Rules.kt
- com/vayunmathur/screentime/data/Migrations.kt
- com/vayunmathur/screentime/domain/HourBuckets.kt
- com/vayunmathur/screentime/domain/ScreentimeUsageSummary.kt — aggregates-only assistant summary (today's total + top 5 apps, capped/truncated)
### intents/ — validated IPC & assistant contracts
- com/vayunmathur/screentime/intents/GetUsageIntent.kt — validated `screentime_get_usage` contract (signature-guarded, NoDisplay)
- com/vayunmathur/screentime/intents/ScreenTimeEntryIntent.kt — validated entry-intent parser for exported Settings aliases and suspended-app details (`package:` scheme + Android package grammar validation)
### platform/ — coordination, enforcement, and receivers
- com/vayunmathur/screentime/ScreenTimeApplication.kt — application shell; hides the launcher alias on MAOS (wellbeing-grant signal, Cast-style)
- com/vayunmathur/screentime/platform/EnforcementSupport.kt — capability checks (`limitsSupported`, `grayscaleSupported`) behind the launcher hide, Limits tab, and grayscale gate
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
- com/vayunmathur/screentime/ui/ScreenTimeLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (dashboard top app bar, Week/Day bottom navigation bar, scaffold refresh indicator, clean empty body)
- com/vayunmathur/screentime/ui/DashboardScreen.kt — adaptive dashboard (single-column phone / list pane, side-by-side chart + app list on Expanded widths; Week/Day bottom navigation bar in the scaffold `bottomBar` slot)
- com/vayunmathur/screentime/ui/DashboardSections.kt — internal usage summary card, no-access prompt, and app usage row components
- com/vayunmathur/screentime/ui/AppDetailsScreen.kt — adaptive per-app usage chart + timer/pause controls (side-by-side on Expanded widths)
- com/vayunmathur/screentime/ui/DetailUsageCard.kt — per-app usage card (total + chart + range label) paged by `UsageDatePager`
- com/vayunmathur/screentime/ui/dialogs/AppTimerPickerDialog.kt — stateless timer picker for the Route.AppTimerPickerDialog destination
- com/vayunmathur/screentime/ui/LimitsScreen.kt — MAOS-only Limits tab: every launchable app with today's usage + daily limit (tap a row for the timer picker; reaching the limit pauses the app immediately)
- com/vayunmathur/screentime/ui/FrictionScreen.kt
- com/vayunmathur/screentime/ui/WindDownScreen.kt — schedule + Effects (system grayscale gated on `grayscaleSupported`) + Custom manual wind-down section
- com/vayunmathur/screentime/ui/UsageBarChart.kt
- com/vayunmathur/screentime/ui/UsageFormat.kt
- com/vayunmathur/screentime/ui/UsagePeriodControls.kt — shared Week/Day bottom navigation bar (`PeriodBottomBar`, plus the MAOS-only Limits item), horizontal date pager (`UsageDatePager`: swipe the usage card to step days/weeks; per-date series cached in `ScreenTimeViewModel.pageHistories`) and range label
- com/vayunmathur/screentime/ui/AppIconImage.kt
- com/vayunmathur/screentime/widget/ScreenTimeGlanceWidget.kt — Glance widget, receiver, and refresh push

## Verify (this module only)
```
./gradlew :screentime:compileDevKotlin
./gradlew :screentime:lint
./gradlew :screentime:checkMetadata
```
