# AGENTS.md — code/ (':code')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `code/` + allowed shared modules. Do not root-scan.

_Install: ./install code (dev by default)._
- Gradle: :code / dir: code/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:xr (tree-sitter via Rust JNI, SAF file access)
- Metadata: metadata_data/code.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Offline code editor — tree-sitter syntax highlighting, SAF project browsing, git (stage/commit/branch/diff), cross-file search, tabs, command palette, terminal. Handles VIEW/EDIT intents.
**Key features:**
- Canvas-rendered editor (`CodeEditor*`: canvas/content/draw/gestures/input/keys) with minimap, folding, completions, diagnostics, outline, merge-conflict UI
- Tree-sitter highlighting via Rust JNI (`TreeSitterNative`) with regex fallback (`SyntaxHighlighting`); formatting, fuzzy match, text encodings
- Git panel (`GitPage`, `EditorGitOps`, `GitRepo`, `GitIgnore`), file tree + folder browser, preview + markdown pages, snippets, settings, terminal sessions
**Architecture / data-flow:** `Navigation.kt` back stack (`Route` in `Route.kt`) starts on `Route.Loading` (`CodeLoadingScreen`) via `rememberLoadingNavBackStack` until `EditorViewModel.hasLoaded` flips true after preferences, saved folder, and session tabs finish loading, then resolves in place to `Route.Editor` → `ui/` editor shell + pages (stateless `*Content` bodies in their own files) → `platform/EditorViewModel` (+ `CodeUiContract`, per-area `Editor*Ops`) → `domain/EditorDocument` over SAF (`FileFiles`, `EditorFileTreeOps`); highlighting flows Rust → `SyntaxHighlighting` → `CodeEditorDraw`; git flows `GitRepo` → `EditorGitOps` → `GitPage`. Project search is declared through the scaffold's `search` slot on `SearchPage`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside the `AppPermissionsGate`: on headsets with spatial UI the code UI renders in a spatial panel; everywhere else it renders directly, unchanged.

**Dialogs:** every dialog is a `Route.…Dialog` destination with `DialogPage()` metadata, its identity in the route arguments and stateless content under `ui/dialogs/`, entered from `ui/CodeDialogEntries.kt`; screens only report which dialog to open. The snippet language picker is dialog-local sub-state inside `ui/dialogs/SnippetEditDialog.kt`. `Route.Preview` has a screenshot exemption in `Route.kt` (WebView surface).
**Entry points + reading order:** `MainActivity.kt` → `Navigation.kt` → `ui/EditorScreen.kt` → `platform/EditorViewModel.kt` → `domain/EditorDocument.kt` → `ui/CodeEditor.kt` → `syntax/SyntaxHighlighting.kt`.
**Gotchas:**
- `syntax/` and `util/` are NOT closed package roots — don't add more files there
- Editor state (tabs, undo, cursors) is session-scoped in the ViewModel — file writes go through `EditorSaveOps`, never direct
- Native highlighting can lag on huge files — regex fallback must stay working, test both paths

## Key files
### Root + syntax/ — entry and highlighting
- com/vayunmathur/code/MainActivity.kt
- com/vayunmathur/code/Route.kt
- com/vayunmathur/code/Navigation.kt
- com/vayunmathur/code/domain/syntax/SyntaxHighlighting.kt
### ui/ — editor shell, canvas, pages
- com/vayunmathur/code/ui/CodeLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (editor top bar chrome, scaffold refresh indicator, empty content area)
- com/vayunmathur/code/ui/EditorScreen.kt
- com/vayunmathur/code/ui/CodeEditor.kt
- com/vayunmathur/code/ui/CodeEditorView.kt
- com/vayunmathur/code/ui/CodeEditorCanvas.kt
- com/vayunmathur/code/ui/CodeEditorContent.kt
- com/vayunmathur/code/ui/CodeEditorDraw.kt
- com/vayunmathur/code/ui/CodeEditorChrome.kt
- com/vayunmathur/code/ui/CodeEditorGestures.kt
- com/vayunmathur/code/ui/CodeEditorInput.kt
- com/vayunmathur/code/ui/CodeEditorKeys.kt
- com/vayunmathur/code/ui/EditorBody.kt
- com/vayunmathur/code/ui/EditorChrome.kt
- com/vayunmathur/code/ui/EditorToolbar.kt
- com/vayunmathur/code/ui/CodeWideLayout.kt
- com/vayunmathur/code/ui/Minimap.kt
- com/vayunmathur/code/ui/CommandPalette.kt
- com/vayunmathur/code/ui/DiffView.kt
- com/vayunmathur/code/ui/FileTreePane.kt
- com/vayunmathur/code/ui/FolderBrowserPage.kt
- com/vayunmathur/code/ui/GitPage.kt
- com/vayunmathur/code/ui/GitPageSection.kt
- com/vayunmathur/code/ui/PreviewPage.kt
- com/vayunmathur/code/ui/SearchPage.kt
- com/vayunmathur/code/ui/SearchContent.kt
- com/vayunmathur/code/ui/SettingsPage.kt
- com/vayunmathur/code/ui/SettingsContent.kt
- com/vayunmathur/code/ui/SnippetsPage.kt
- com/vayunmathur/code/ui/SnippetsContent.kt
- com/vayunmathur/code/ui/TerminalPage.kt
- com/vayunmathur/code/ui/TerminalContent.kt
- com/vayunmathur/code/ui/FolderBrowserContent.kt
- com/vayunmathur/code/ui/GitContent.kt
- com/vayunmathur/code/ui/CodeDialogEntries.kt
- com/vayunmathur/code/ui/dialogs/ — stateless dialog contents (FuzzyPickerDialog, GoToLineDialog, MergeResolverDialog, NameDialog, ChoiceDialog, SnippetEditDialog, …)
### util/ — ViewModel, document, ops
- com/vayunmathur/code/util/EditorViewModel.kt
- com/vayunmathur/code/util/CodeUiContract.kt
- com/vayunmathur/code/util/EditorDocument.kt
- com/vayunmathur/code/util/EditorTabs.kt
- com/vayunmathur/code/util/EditorInput.kt
- com/vayunmathur/code/util/EditorSaveOps.kt
- com/vayunmathur/code/util/EditorSearchOps.kt
- com/vayunmathur/code/util/EditorFileTreeOps.kt
- com/vayunmathur/code/util/EditorGitOps.kt
- com/vayunmathur/code/util/GitRepo.kt
- com/vayunmathur/code/util/GitIgnore.kt
- com/vayunmathur/code/util/MergeConflicts.kt
- com/vayunmathur/code/util/DiffModel.kt
- com/vayunmathur/code/util/EditorTerminalOps.kt
- com/vayunmathur/code/util/TerminalSession.kt
- com/vayunmathur/code/util/Completion.kt
- com/vayunmathur/code/util/Diagnostics.kt
- com/vayunmathur/code/util/Outline.kt
- com/vayunmathur/code/util/FoldRegions.kt
- com/vayunmathur/code/util/Formatting.kt
- com/vayunmathur/code/util/FuzzyMatch.kt
- com/vayunmathur/code/util/Markdown.kt
- com/vayunmathur/code/util/TextEncoding.kt
- com/vayunmathur/code/util/FileFiles.kt
- com/vayunmathur/code/util/EditorPrefs.kt
- com/vayunmathur/code/util/TreeSitterNative.kt — Rust JNI bridge

## Verify (this module only)
```
./gradlew :code:compileDevKotlin
./gradlew :code:lint
./gradlew :code:checkMetadata
```
