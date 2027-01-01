# AGENTS.md — library/ui/ (':library:ui')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/ui/` + allowed shared modules. Do not root-scan.

- Gradle: :library:ui / dir: library/ui/
- Package roots present: ui
- Entry files: MaActivity.kt, AppScaffold.kt, Icons.kt + icons.tsv (no app MainActivity/Route — this is the shared shell)
- Deps: :library
- Network: none — offline-banner connectivity UI lives in `:library:network`
  (`util/ConnectivityCompose.kt`); network apps depend on it directly
- Metadata: metadata_data/library-ui.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** All shared Compose chrome for every app — activity shells, scaffolds, theme, icons, messenger, editors, motion. If it renders in more than one app, it lives here.
**How to use (must-rules, enforced by lint):**
- Activities extend `MaActivity` (or `MaFragmentActivity` for biometric-gated apps) — override `Content()` + `onCreateBeforeContent()`, never repeat the edge-to-edge/theme shell
- **Settings pages are strict (owner direction 2026-12-05):** a settings screen is `SettingsPage(title, onNavigateBack, importExport, ds) { … }` from `SettingsPage.kt`, and its body may only compose `SettingsScope` members (`Section`, `Toggle`, `Slider`, `Choice`, `MultiChoice`, `RadioChoice`, `TextInput`, `Stepper`, `ColorChoice`, `Action`, `DestructiveAction`, `Info`, `Footer`, `Divider`). No raw `SettingsRow`/`ListItem`/`Switch`/`Slider`/`OutlinedTextField`/`Button`/divider/spacer UI, and no other form inputs, belong in an app settings page — the DSL members delegate to the shared rows so title/description/padding/trailing-control formatting is identical everywhere. Controls take a value + callback or a `SettingsBinding` built from the app's `<App>Prefs` flows/setters; that prefs owner is the `ds` (`SettingsDataStore`, whose `backupFormat` powers the `importExport = true` backup section via `BackupButtons`) and is the only class opening that app's DataStore. A vocabulary gap is a library change (add a `SettingsScope` member here), never a one-off row in an app.
- This module's `res/values*/strings.xml` entries are the wording of these shared components only: app screens must not reference them (`UiR`/`library.ui.R`, or a bare `R` name the app has not declared itself) — an app declares its own copy in its own `strings.xml` so its translations follow its own context (fatal `LibraryUiString` lint in `lint-rules/`).
- Screens use the `AppScaffold` family (never raw `Scaffold`); icons via the generated `IconXxx()` wrappers (manifest `icons.tsv`, generated at build time by `GenerateIconsTask`; never `Icon()`/`painterResource()`/`material.icons.*` in apps, never hand-edit the generated file — add one manifest line and rebuild); messages via `rememberMessenger()`/`AppMessages` (never `Toast`); motion via the `Motion*` helpers (never raw `animation` at call sites)
**Areas:** activity shells (`MaActivity.kt`) · scaffolds (`AppScaffold`, `Detail`/`LazyList`/`TabbedPager`/`Setup`, `ListPage`) · theme + tokens (`DynamicTheme`, `Material*`, `Spacing`, `Modifier`, `Motion*`) · `Icons.kt` · messenger (`Messages.kt`) · editors (Html/Markdown/Odf + controllers) · pickers + dialogs (`dialog/`) · game chrome (`game/`) · ODF/doc export (`odf/`) · panorama · permissions + special-access · adaptive/wide layouts (`AdaptiveGrid`, `DesktopMaxWidth`, `PaneMargins`) · connectivity banner (`util/ConnectivityCompose.kt`).
**Entry points + reading order:** `MaActivity.kt` → `AppScaffold.kt` → `Icons.kt` → `Messages.kt` → `DynamicTheme.kt`, then the area you need.
**Gotchas:**
- One public `@Composable` per file, named as the file; closed package roots still apply inside this library
- Never `imePadding()`/`navigationBarsPadding()`/`systemBarsPadding()` in this library's reusable components: the shared `Scaffold` wrapper owns IME (`contentWindowInsets ∪ ime`, consumed as `navigationBars ∪ ime` for content, so a stray inset modifier under an AppScaffold-family screen is a no-op). The one exception to that ownership is a host bottom bar that already claims `navigationBars ∪ ime` (`LocalHostOwnsBottomInsets`, published by `MainNavigation`, by `TabbedPagerScaffold`'s bottom tab bar when it renders (the route-backed overload renders it only on tab/loading routes and claims the same insets through an invisible spacer on pushed routes; on expanded windows, also when its leading bottom bar measures rendered) — and by `SwipeRouteHost` when its bottom bar measures rendered or `bottomBarOwnsInsets` is passed): the wrapper then drops the bottom side from its content insets so the keyboard lifts content once, through the bar. Exceptions that still own their insets: `bottomBar`-slot bars (`EditorBottomBar`, `BottomAppBar` — outside consumed content) and non-Scaffold overlays (`HistoryScrubberCard` — nav-bars only, suppressed with justification)
- Connectivity UI (`OfflineAware`/`rememberIsOnline`) lives in `:library:network`, not here
- `MaFragmentActivity(autoSetContent=false)` + `showContent()` is the biometric-gate pattern (passwords, photos)

## Key files
### Shell + scaffolds — start here
- com/vayunmathur/library/ui/RageShakeActivity.kt — `installRageShakeOverlay()` for activities not on the shared shell (Voxels); hosts the `:library:rageshake` dialog, which `MaActivity`/`MaFragmentActivity` instead wrap via `RageShakeHost`
- com/vayunmathur/library/ui/MaActivity.kt — shared activity shell (incl. `MaFragmentActivity`); installs the custom splash (`installSplashScreen`, never held, no exit animation — the theme in `:library` supplies icon/background) before `super.onCreate`; opt-in window hardening via `hideOverlayWindows` (API 31+ `Window.setHideOverlayWindows(true)`, guarded against `SecurityException`) and `hideRecentsScreenshot` (API 33+ `Activity.setRecentsScreenshotEnabled(false)`); `deferAfterFirstFrame` queues non-essential startup work past the first drawn frame
- com/vayunmathur/library/ui/HideOverlayWindowsEffect.kt — `HideOverlayWindowsEffect` composable (hides non-system overlays on dialog/sheet or activity windows with ref-counted restore) and `Activity.applyWindowHardening` helper for non-`MaActivity` sensitive activities
- com/vayunmathur/library/ui/StartupTiming.kt — permanent cold-start marks (activityCreate→firstFrame→fullyDrawn, logged via `Log`) + `FirstFrameGate`/`StartupMarks`/`FullyDrawnGate`; first frame is TTID only, `reportFullyDrawn` fires solely from `StartupTiming.onFullyDrawn`
- com/vayunmathur/library/ui/FullyDrawn.kt — `FullyDrawnWhen(ready)` composable: signals TTFD once primary content is interactive (drive `ready` from loaded-content state, never first frame)
- com/vayunmathur/library/ui/AppScaffold.kt
- com/vayunmathur/library/ui/DetailScaffold.kt
- com/vayunmathur/library/ui/LazyListScaffold.kt — list scaffold; adds `FabClearance` (88.dp) to the list's bottom `contentPadding` whenever its FAB slot measures rendered (same clearance in `ListPage.kt`)
- com/vayunmathur/library/ui/TabbedPagerScaffold.kt
- com/vayunmathur/library/ui/SwipeBetweenRoutes.kt — `Modifier.swipeBetweenRoutes`: horizontal swipe/fling on a content region becomes a sibling-route switch (inner horizontal scrollers and vertical lists win their gestures)
- com/vayunmathur/library/ui/SwipeRouteHost.kt — sibling-route host: top bar + tab row + bottom bar/FAB rendered outside the swiping content (and outside any hosted `MainNavigation`), so host chrome stays still and only content takes the route transition; forwards top padding (and consumes it) only while `showChrome` is true so hidden-chrome inner screens own their own status-bar top inset without double-padding
- com/vayunmathur/library/ui/SetupScaffold.kt
- com/vayunmathur/library/ui/ListPage.kt
### Theme + tokens
- com/vayunmathur/library/ui/DynamicTheme.kt
- com/vayunmathur/library/ui/PreviewStringCapture.kt — screenshot-test-only semantics text/bounds capture (gated on `-Dmodernapps.stringCaptureDir`, inert in production APKs; hooks `DynamicTheme` plus popup wrappers `AlertDialog`/`DatePickerDialog`/`ModalBottomSheet` so `CollectPreviewScreenshots` emits `metadata_data/photos/<module>/strings.json` with exact pixel highlight boxes for `git.maproj.org/translate`)
- com/vayunmathur/library/ui/Icons.kt — hand-written `AppIcon` + `IconNavigation` back buttons; ONLY place (with the generated wrappers) allowed `Icon()`/`painterResource()`
- com/vayunmathur/library/ui/icons.tsv — icon manifest, the source of truth for every generated `IconXxx()` wrapper (name, kind, Material/drawable/vector source, content description, KDoc)
- com/vayunmathur/library/ui/IconsCustom.kt — hand-authored `ImageVector`s (`Book2`, lane-guidance vectors, `HelpOutlineVector`) the manifest references as `vector:<name>`
- com/vayunmathur/library/ui/Messages.kt — messenger + `AppMessages`
- com/vayunmathur/library/ui/MaterialAliases.kt
- com/vayunmathur/library/ui/MaterialComponents.kt
- com/vayunmathur/library/ui/MaterialComponentsExtra.kt
- com/vayunmathur/library/ui/MaterialFunctions.kt
- com/vayunmathur/library/ui/Motion.kt — motion helpers (use these, not raw animation)
- com/vayunmathur/library/ui/MotionValues.kt
- com/vayunmathur/library/ui/Spacing.kt
- com/vayunmathur/library/ui/Modifier.kt
- com/vayunmathur/library/ui/ContentColorOn.kt
- com/vayunmathur/library/ui/VerticalShape.kt
- com/vayunmathur/library/ui/DateString.kt
- com/vayunmathur/library/ui/RememberClock.kt
### Adaptive + wide layouts
- com/vayunmathur/library/ui/AdaptiveGrid.kt
- com/vayunmathur/library/ui/AdaptiveWindow.kt
- com/vayunmathur/library/ui/DesktopMaxWidth.kt
- com/vayunmathur/library/ui/PaneMargins.kt
- com/vayunmathur/library/ui/SwappedContent.kt
- com/vayunmathur/library/ui/SwappedTopBar.kt
- com/vayunmathur/library/ui/TopAppBarOverlay.kt
- com/vayunmathur/library/ui/SafeListItemLayout.kt
### Common screens + state
- com/vayunmathur/library/ui/StateScreens.kt
- com/vayunmathur/library/ui/SheetLoadingContent.kt — centered `LoadingIndicator` for sheet/panel `Route.Loading` overlays hosted over an instant background (such as a live map) without their own `AppScaffold`
- com/vayunmathur/library/ui/NoPermissionsScreen.kt
- com/vayunmathur/library/ui/DashboardSection.kt
- com/vayunmathur/library/ui/GameCenterScreen.kt
- com/vayunmathur/library/ui/AchievementNotification.kt
- com/vayunmathur/library/ui/HistoryScrubber.kt
- com/vayunmathur/library/ui/SelectionMode.kt
- com/vayunmathur/library/ui/SwipeActionsBox.kt
- com/vayunmathur/library/ui/CommonSearchBar.kt
- com/vayunmathur/library/ui/ScaffoldSearch.kt — scaffold `search` parameter value (screen-level search is declared here, never by placing CommonSearchBar in app content; fatal `ScaffoldSearch` lint)
- com/vayunmathur/library/ui/OverflowMenu.kt
- com/vayunmathur/library/ui/ConfirmDialog.kt
- com/vayunmathur/library/ui/SingleChoiceDialog.kt
- com/vayunmathur/library/ui/TextInputDialog.kt
- com/vayunmathur/library/ui/AddToListDialog.kt
- com/vayunmathur/library/ui/BannerVisibility.kt
- com/vayunmathur/library/ui/ExpandVisibility.kt
- com/vayunmathur/library/ui/FadeVisibility.kt
- com/vayunmathur/library/ui/PopVisibility.kt
- com/vayunmathur/library/ui/FreeHeightBottomSheet.kt — free-height sheet scaffold; unions IME into its available-height read (keyboard taller than the nav bar shrinks the expansion room), and its `content` PaddingValues hand-off is peek-only (hosts clear an expanded sheet via `FreeHeightSheetState.liftPx`)
- com/vayunmathur/library/ui/FreeHeightSheetState.kt
### Media viewer
- com/vayunmathur/library/ui/ZoomState.kt — pure zoom/pan value + anchored pinch, clamp, double-tap math
- com/vayunmathur/library/ui/ZoomGestures.kt — `zoomGestures()` pinch/pan/double-tap modifier, pager-friendly (photos viewer, appstore screenshots)
### Forms + settings
- com/vayunmathur/library/ui/FormComponents.kt
- com/vayunmathur/library/ui/FormSection.kt
- com/vayunmathur/library/ui/SettingsPage.kt — the settings host + strict DSL (`SettingsScope`: Section/Toggle/Slider/Choice/MultiChoice/RadioChoice/TextInput/Stepper/ColorChoice/Action/DestructiveAction/Info/Footer/Divider); the only way to build a settings page
- com/vayunmathur/library/ui/SettingsBinding.kt — `SettingsBinding<T>` + `SettingsDataStore` (`ds`): the persistence seam an app's `<App>Prefs` implements; library/ui opens no DataStore
- com/vayunmathur/library/ui/SettingsComponents.kt
- com/vayunmathur/library/ui/SettingsMenuRow.kt — settings row that opens a menu of actions (no persistent selection; use `SettingsSelectRow` in `SettingsComponents.kt` for picking a value)
- com/vayunmathur/library/ui/SettingsSliderRow.kt
- com/vayunmathur/library/ui/SettingsRadioRow.kt
- com/vayunmathur/library/ui/SettingsFooter.kt
- com/vayunmathur/library/ui/DailyReminderSettingsSection.kt
- com/vayunmathur/library/ui/MultiCategoryPicker.kt
- com/vayunmathur/library/ui/RingtonePicker.kt
- com/vayunmathur/library/ui/BackupButtons.kt — shared backup export/import buttons; tapping import first shows a warning that importing overwrites all existing data in the app, then the file picker (and password prompt when the format needs one)
- com/vayunmathur/library/ui/ShareVaultDialog.kt — everysync vault share dialog
- com/vayunmathur/library/ui/StripeCheckoutModels.kt — pure checkout models (`StripeCheckoutResult`, `StripeCheckoutRequest`, `StripeCardSubmission`, `StripeCheckoutConfirmOutcome`) and `StripeCheckoutFormValidation` helpers (redacting secrets in `toString()`)
- com/vayunmathur/library/ui/StripeCheckoutSheet.kt — native Material 3 `ModalBottomSheet` card-entry UI delegating confirmation to app callbacks, with a hardened in-sheet `WebView` mounted only for 3DS redirect challenges
- com/vayunmathur/library/ui/StripeCheckoutController.kt — `StripeCheckoutController` and `rememberStripeCheckout` imperative sheet presenter
### Reorderable grids
- com/vayunmathur/library/ui/ReorderableGrid.kt
- com/vayunmathur/library/ui/ReorderableGridGestures.kt
- com/vayunmathur/library/ui/ReorderableUtil.kt
### Permissions + system access
- com/vayunmathur/library/ui/AppPermissionsGate.kt
- com/vayunmathur/library/ui/PermissionRequest.kt
- com/vayunmathur/library/ui/PermissionRequirement.kt
- com/vayunmathur/library/ui/SpecialAccess.kt
- com/vayunmathur/library/ui/ExternalIntents.kt
- com/vayunmathur/library/ui/AppPullToRefreshBox.kt
### Maps + sensors
- com/vayunmathur/library/ui/MapsPoiVectors.kt
- com/vayunmathur/library/ui/MapUnavailableMessage.kt
- com/vayunmathur/library/ui/CompassCalibrationBanner.kt
- com/vayunmathur/library/ui/CompassCalibrationHint.kt
### Panorama
- com/vayunmathur/library/ui/PanoramaCameraState.kt
- com/vayunmathur/library/ui/PanoramaCrop.kt
- com/vayunmathur/library/ui/PanoramaSphere.kt
- com/vayunmathur/library/ui/PanoramaSphereView.kt
### Editors — Html
- com/vayunmathur/library/ui/HtmlEditor.kt
- com/vayunmathur/library/ui/HtmlEditorController.kt
- com/vayunmathur/library/ui/HtmlEditorControllerCore.kt
- com/vayunmathur/library/ui/HtmlEditorSpans.kt
- com/vayunmathur/library/ui/HtmlSerialize.kt
- com/vayunmathur/library/ui/HtmlText.kt — `scrollInternally`/`fitContentToWidth` for long untrusted mail
- com/vayunmathur/library/ui/HtmlTextDocument.kt — pure document wrapper (viewport, CSP, fit CSS)
- com/vayunmathur/library/ui/RichEmailSpans.kt
- com/vayunmathur/library/ui/EditorFormatter.kt
- com/vayunmathur/library/ui/EditorLink.kt
### Editors — Markdown
- com/vayunmathur/library/ui/MarkdownEditor.kt
- com/vayunmathur/library/ui/MarkdownEditOps.kt
- com/vayunmathur/library/ui/MarkdownToHtml.kt
- com/vayunmathur/library/ui/OdfMarkdownEditor.kt
### dialog/ — date/time pickers
- com/vayunmathur/library/ui/dialog/DatePickerDialog.kt
- com/vayunmathur/library/ui/dialog/TimePickerDialog.kt
### game/ — shared game chrome
- com/vayunmathur/library/ui/game/GameModeChooser.kt
- com/vayunmathur/library/ui/game/GameResultOverlay.kt
- com/vayunmathur/library/ui/game/GameTopBarActions.kt
- com/vayunmathur/library/ui/game/GameInfoBox.kt
- com/vayunmathur/library/ui/game/GameInfoBoxes.kt
- com/vayunmathur/library/ui/game/DailyChallengeCard.kt
- com/vayunmathur/library/ui/game/DailyStreakText.kt
- com/vayunmathur/library/ui/game/HeartsRow.kt
- com/vayunmathur/library/ui/game/FormatDuration.kt
### odf/ — document model + exporters
- com/vayunmathur/library/ui/odf/OdfDocument.kt
- com/vayunmathur/library/ui/odf/OdfText.kt
- com/vayunmathur/library/ui/odf/OdfTextEditorState.kt
- com/vayunmathur/library/ui/odf/OdfTextEditorView.kt
- com/vayunmathur/library/ui/odf/OdfTextHelpers.kt
- com/vayunmathur/library/ui/odf/OdfParagraphOps.kt
- com/vayunmathur/library/ui/odf/OdfRunEdits.kt
- com/vayunmathur/library/ui/odf/OdfDocTransform.kt
- com/vayunmathur/library/ui/odf/OdfListPrefixes.kt
- com/vayunmathur/library/ui/odf/OdfMetadata.kt
- com/vayunmathur/library/ui/odf/OdfTables.kt
- com/vayunmathur/library/ui/odf/OdfSlides.kt
- com/vayunmathur/library/ui/odf/OdfSerializer.kt
- com/vayunmathur/library/ui/odf/HtmlOdfConverter.kt
- com/vayunmathur/library/ui/odf/HtmlOdfExport.kt
- com/vayunmathur/library/ui/odf/MarkdownOdfConverter.kt
- com/vayunmathur/library/ui/odf/RtfOdfConverter.kt
- com/vayunmathur/library/ui/odf/EpubExporter.kt
- com/vayunmathur/library/ui/odf/OoxmlExporter.kt
- com/vayunmathur/library/ui/odf/PdfExporter.kt
- com/vayunmathur/library/ui/odf/LatexExporter.kt
### Connectivity
- com/vayunmathur/library/util/ConnectivityCompose.kt — offline banner (`OfflineAware`); lives in `:library:network`, not this module
- com/vayunmathur/library/ui/Haptics.kt

## Verify (this module only)
```
./gradlew :library:ui:compileDevKotlin
./gradlew :library:ui:lint
python3 scripts/check_icons_parity.py <old Icons.kt> library/ui/src/main/java/com/vayunmathur/library/ui/Icons.kt library/ui/build/generated/kotlin/generateDevIcons/IconsGenerated.kt
```
