# AGENTS.md — lint-rules/ (':lint-rules')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `lint-rules/` + allowed shared modules. Do not root-scan.

- Gradle: :lint-rules / dir: lint-rules/
- Package roots present: (custom lint detectors — `com.vayunmathur.lint` package)
- Entry files: ModernAppsIssueRegistry.kt (no MainActivity/Route — lint registry)
- Deps: (lint APIs only)
- Metadata: metadata_data/lint-rules.md (absent — infra has none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Custom Android-lint detectors enforcing repo conventions at build time — the executable form of root `AGENTS.md` §2. Fatal detectors break the build; advisory ones warn.
**Blocking:** every Modern-Apps detector is fatal in the app and library conventions. That includes `ToastUsage` (no `Toast` — use messenger), `DirectComposeAnimation` (no raw animation at call sites), `FileLength`, `DirectAndroidLog` (no direct `android.util.Log`), `DirectBuildDatabase` (subclass `RoomRepository`), `OneComposablePerFile`, `PackageStructure` (closed roots and flat `widget`), `RawScaffoldInApp` (use `AppScaffold`), `ScaffoldLoading` (scaffold owns refresh indication; standalone loading icons in app UI flagged), `ScaffoldSearch` (scaffold owns screen-level search via its `search` parameter; standalone `CommonSearchBar`/`SearchBar`/`SearchBarInputField` and reliably search-identified text fields in app UI flagged, exception marker `// SCAFFOLD SEARCH EXCEPTION: <reason>` for dialog/sheet/drawer-local and expandable-overlay search), `Room2Usage` (Room 3 only), `RouteScreenshotCoverage` (every `Route` leaf needs a screenshot capture), `DialogAsRoute` (dialogs are `Route` destinations with `DialogPage()` metadata, not `remember`-state-gated `AlertDialog`/`Dialog`/`ModalBottomSheet`/`ConfirmDialog`/`…Dialog` calls in screens; definitions under `ui/dialogs/` and unconditional route-entry hosts are legal, escape `// DIALOG LOCAL EXCEPTION: <reason>`), `WindowInsetsInReusableComponent` (no padding in `library.ui`), `FixtureDeterminism` (no relative-now/unseeded randomness in `src/test` + `src/screenshotTest` fixtures; named fixed constants or seeded `Random(seed)` instead, deadline/elapsed/freshness idioms in unit tests excluded, escape `// FIXTURE RELATIVE-TIME EXCEPTION: <reason>`), `NoDeadClick` (no empty/comment-only `onClick` on Button/IconButton/FAB/MenuItem/ListItem-clickable in `src/main` unless `enabled = false`; label chips excluded by widget type, escape `// DEAD CLICK EXCEPTION: <reason>` for drag handles), `LibraryUiString` (no app use of `:library:ui` strings — explicit `UiR`/`LibraryUiR`/fully-qualified `library.ui.R`, bare `R` names only defined by `library/ui`, and `@string/` layout references are flagged from a disk scan in `afterCheckProject`; apps declare their own entry in their own `strings.xml`, shared `com.vayunmathur.library.*` packages exempt, no exception marker), `StringScreenshotCoverage` (every translatable string in an app with `src/screenshotTest` must have an exact red-box entry in `metadata_data/photos/<module>/strings.json` produced by `:metadata`; use `group = "translate"` for non-store states, exception `<!-- STRING SCREENSHOT EXCEPTION: <reason> -->` only for non-UI strings such as manifest labels, notification channels, OS choosers, or widget provider XML descriptions), and the comment-hygiene detectors (`CommentedOutCode`, `ExceptionMarkerFormat`, `TodoEvasion` with `CommentOnlyMatcher`).
**Entry points:** `ModernAppsIssueRegistry.kt` → the detector for your rule → `LintPackageExclusions.kt` for scope.
**Gotchas:** New detectors need registry entries + severity decisions (fatal vs advisory is a deliberate call). Fix code to green modules, never relax config (`detekt.yml` rationale is inline per the root card).

## Key files
- com/vayunmathur/lint/ModernAppsIssueRegistry.kt — registry (all detectors listed here)
- com/vayunmathur/lint/ToastDetector.kt — fatal Toast ban
- com/vayunmathur/lint/DirectComposeAnimationDetector.kt — fatal raw-animation ban
- com/vayunmathur/lint/FileLengthDetector.kt — fatal file length
- com/vayunmathur/lint/DirectBuildDatabaseDetector.kt — RoomRepository rule
- com/vayunmathur/lint/Room2UsageDetector.kt — Room 3 rule
- com/vayunmathur/lint/RawScaffoldInAppDetector.kt — AppScaffold rule
- com/vayunmathur/lint/ScaffoldLoadingDetector.kt — scaffold-owned loading rule
- com/vayunmathur/lint/ScaffoldSearchDetector.kt — scaffold-owned search rule
- com/vayunmathur/lint/PackageStructureDetector.kt — closed-roots rule
- com/vayunmathur/lint/OneComposablePerFileDetector.kt
- com/vayunmathur/lint/WindowInsetsInReusableComponentDetector.kt
- com/vayunmathur/lint/CommentedOutCodeDetector.kt — comment hygiene
- com/vayunmathur/lint/ExceptionMarkerFormatDetector.kt — escape-hatch marker format
- com/vayunmathur/lint/TodoEvasionDetector.kt — TODO discipline
- com/vayunmathur/lint/CommentOnlyMatcher.kt — shared matcher for comment detectors
- com/vayunmathur/lint/RouteScreenshotCoverageDetector.kt — route screenshot coverage
- com/vayunmathur/lint/DialogAsRouteDetector.kt — dialogs-as-routes rule
- com/vayunmathur/lint/FixtureDeterminismDetector.kt — deterministic test/screenshot fixtures (disk scan of `src/test` + `src/screenshotTest` in `afterCheckProject`)
- com/vayunmathur/lint/NoDeadClickDetector.kt — empty click handlers on clickable widgets in `src/main`
- com/vayunmathur/lint/LibraryUiStringDetector.kt — app use of `:library:ui` strings (disk scan against `library/ui` strings vs. the module's own default `values/` strings)
- com/vayunmathur/lint/StringScreenshotCoverageDetector.kt — every translatable string in an app with `src/screenshotTest` must have a red-box entry in `metadata_data/photos/<module>/strings.json` (escape `<!-- STRING SCREENSHOT EXCEPTION: <reason> -->` for non-UI strings)
- com/vayunmathur/lint/XliffPlaceholderDetector.kt — every format placeholder (`%1$s`, `%1$d`, …) in translatable `values/strings.xml` entries must be wrapped in `<xliff:g id="..." example="...">` with non-blank unique `id` and `example`
- com/vayunmathur/lint/StringCategoryDetector.kt — validates `<!-- STRING CATEGORY: visual|tts|accessibility -->` markers in `values/strings.xml`
- com/vayunmathur/lint/LintPackageExclusions.kt — detector scoping

## Verify (this module only)
```
./gradlew :lint-rules:compileDevKotlin
./gradlew :lint-rules:lint
```
