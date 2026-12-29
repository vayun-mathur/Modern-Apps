# AGENTS.md — code/ (':code')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `code/` + allowed shared modules. Do not root-scan.

_Install: ./install code (dev by default)._
- Gradle: :code / dir: code/
- Package roots present: ui, data, domain, platform, network, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:network, :library:xr (pure-Rust native syntax highlighter and pure-Rust Git engine via Rust JNI, filesystem + external `content://` access)
- Metadata: metadata_data/code.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Offline code editor — native pure-Rust syntax highlighting, pure-Rust Git engine, project browsing over real `File` paths (`MANAGE_EXTERNAL_STORAGE`), git (stage/commit/branch/diff/clone/pull/push), cross-file search, tabs, command palette, terminal, and sandboxed Markdown/HTML/JS preview. Handles validated VIEW/EDIT intents.
**Key features:**
- Canvas-rendered editor (`CodeEditor*`: canvas/content/draw/gestures/input/keys) with minimap, folding, completions, diagnostics, outline, merge-conflict UI, and split panes
- Pure-Rust native syntax highlighting (`code/src/main/rust`, `libcode_ts.so`, zero C dependencies) via Rust JNI (`TreeSitterNative`) for 10 languages (`kotlin`, `java`, `javascript`, `typescript`, `python`, `rust`, `go`, `json`, `c`, `cpp`) with regex fallback (`SyntaxHighlighting`) for other languages; formatting, fuzzy match, text encodings
- Pure-Rust Git engine (`code/src/main/rust-git`, `libcode_git.so`, `#![forbid(unsafe_code)]`, zero C dependencies) via guarded JNI wrapper (`platform/GitNative`) and `data/GitRepo`, with Smart HTTP v1 remotes routed through `network/Networking` (`NetworkClient` + `TrustBundle.SYSTEM` + `NativeHttpBridge`) and full local/`file://` remote support
- Git panel (`GitPage`, `EditorGitOps`, `GitRepo`, `GitNative`, `GitIgnore`), file tree + folder browser, sandboxed WebView preview + markdown pages, snippets, settings, off-main terminal sessions (plus docked bottom terminal on expanded windows)
**Architecture / data-flow:** `MainActivity` initializes `network/Networking` (`NetworkClient` with `TrustBundle.SYSTEM` and `NativeHttpBridge`) and validates `ACTION_VIEW`/`ACTION_EDIT` intents through `intents/CodeEntryIntents` (`OpenFileIntentContract`, rejecting app-private `file://` URIs and app-owned `content://` authorities). `Navigation.kt` back stack (`Route` in `Route.kt`) starts on `Route.Loading` (`CodeLoadingScreen`) via `rememberLoadingNavBackStack` until `EditorViewModel.hasLoaded` flips true after a single-pass `EditorPrefs.readInitialSnapshot()` preferences read and active session tab restore complete (inactive session tabs restore in saved order and the saved folder scans asynchronously in the background), then resolves in place to `Route.Editor` → `ui/` editor shell + pages (stateless `*Content` bodies in their own files; wide screens use `CodeWideLayout` for persistent tree + editor + docked terminal and `DesktopMaxWidthContainer` on Search, Settings, Snippets, Git, and FolderBrowser) → `platform/EditorViewModel` (+ `CodeUiContract`, per-area `Editor*Ops`/`Editor*Actions`, `GitNative`) → `data/` (`FileFiles`, `EditorPrefs` with DataStore `ReplaceFileCorruptionHandler` + Keystore-sealed git token, `GitRepo`) + `network/` (`Networking`) and `domain/` (`EditorDocument`, `SyntaxHighlighting`, `Markdown`, …). Project search is declared through the scaffold's `search` slot on `SearchPage`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside the `AppPermissionsGate`: on headsets with spatial UI the code UI renders in a spatial panel; everywhere else it renders directly, unchanged.

**Dialogs:** every dialog is a `Route.…Dialog` destination with `DialogPage()` metadata, its identity in the route arguments and stateless content under `ui/dialogs/`, entered from `ui/CodeDialogEntries.kt`; screens only report which dialog to open. The snippet language picker is dialog-local sub-state inside `ui/dialogs/SnippetEditDialog.kt`. `Route.Preview` has a screenshot exemption in `Route.kt` (WebView surface).
**Security:** `intents/CodeEntryIntents.kt` validates exported VIEW/EDIT intents and `EditorViewModel.openExternal` enforces the same app-private URI check. `PreviewPage` disables file/content access, network loads, DOM storage, and WebView navigation, and enables JavaScript only for HTML/JS previews (never Markdown). `data_extraction_rules.xml` excludes all cloud backup domains while Keystore-sealing `git_token`.
**Entry points + reading order:** `MainActivity.kt` → `intents/CodeEntryIntents.kt` → `Navigation.kt` → `ui/EditorScreen.kt` → `platform/EditorViewModel.kt` → `domain/EditorDocument.kt` → `ui/CodeEditor.kt` → `domain/syntax/SyntaxHighlighting.kt`.
**Gotchas:**
- `util/` holds only `TreeSitterNative.kt` (pinned by Rust JNI FQN with `PACKAGE STRUCTURE EXCEPTION (JNI)`) — don't add other files there
- Editor state (tabs, undo, cursors) is session-scoped in the ViewModel — file writes go through `EditorSaveOps`, never direct
- Native highlighting can lag on huge files — regex fallback must stay working, test both paths
- `PreviewAndMinimapBehaviourTest` reflects `buildPreviewHtml`, `styledDocument`, and `jsRunnerHtml` on `PreviewPageKt` — keep those signatures stable

## Key files
### Root + intents/ + util/ — entry, IPC validation, and JNI
- com/vayunmathur/code/MainActivity.kt
- com/vayunmathur/code/Route.kt
- com/vayunmathur/code/Navigation.kt
- com/vayunmathur/code/intents/CodeEntryIntents.kt — validated VIEW/EDIT intent contract and app-private URI guard
- com/vayunmathur/code/util/TreeSitterNative.kt — Rust JNI bridge (`PACKAGE STRUCTURE EXCEPTION (JNI)`)
### ui/ — editor shell, canvas, pages, dialogs
- com/vayunmathur/code/ui/CodeLoadingScreen.kt — stateless startup loading screen for `Route.Loading`
- com/vayunmathur/code/ui/EditorPage.kt — ViewModel binding, guarded document picker, expanded docked terminal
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
- com/vayunmathur/code/ui/CodeEditorPlainRow.kt
- com/vayunmathur/code/ui/CodeEditorWrappedRow.kt
- com/vayunmathur/code/ui/EditorBody.kt
- com/vayunmathur/code/ui/SplitEditors.kt
- com/vayunmathur/code/ui/EditorChrome.kt
- com/vayunmathur/code/ui/EditorToolbar.kt
- com/vayunmathur/code/ui/FindBar.kt
- com/vayunmathur/code/ui/CodeWideLayout.kt
- com/vayunmathur/code/ui/Minimap.kt
- com/vayunmathur/code/ui/CommandPalette.kt
- com/vayunmathur/code/ui/DiffView.kt
- com/vayunmathur/code/ui/FileTreePane.kt
- com/vayunmathur/code/ui/FolderBrowserPage.kt / FolderBrowserContent.kt
- com/vayunmathur/code/ui/GitPage.kt / GitContent.kt / GitPageSection.kt
- com/vayunmathur/code/ui/PreviewPage.kt
- com/vayunmathur/code/ui/SearchPage.kt / SearchContent.kt
- com/vayunmathur/code/ui/SettingsPage.kt / SettingsContent.kt
- com/vayunmathur/code/ui/SnippetsPage.kt / SnippetsContent.kt
- com/vayunmathur/code/ui/TerminalPage.kt / TerminalContent.kt
- com/vayunmathur/code/ui/CodeScreenEntries.kt
- com/vayunmathur/code/ui/CodeDialogEntries.kt
- com/vayunmathur/code/ui/dialogs/ — stateless dialog contents (FuzzyPickerDialog, GoToLineDialog, MergeResolverDialog, NameDialog, NewBranchDialog, ChoiceDialog, SnippetEditDialog, DeleteNodeDialog, DiscardTabDialog, ExitGuardDialog)
### data/ — persistence, filesystem, git, token sealing
- com/vayunmathur/code/data/EditorPrefs.kt / EditorInitialSnapshot.kt / EditorPrefsCodecs.kt — sole DataStore owner (`code_editor`) with single-pass startup snapshot, corruption recovery, and value bounds validation
- com/vayunmathur/code/data/TokenSealer.kt — AES-GCM AndroidKeyStore sealing for `git_token`
- com/vayunmathur/code/data/FileFiles.kt — `java.io.File` atomic writes, traversal guards, external URI reads
- com/vayunmathur/code/data/GitRepo.kt — pure-Rust Git facade over `GitNative` and `Networking`
### network/ — single networking entry point
- com/vayunmathur/code/network/Networking.kt — owns `NetworkClient` (`TrustBundle.SYSTEM`) and `NativeHttpBridge` initialization for Smart HTTP v1 Git remotes
### domain/ — pure editor/syntax/git/diff/markdown logic
- com/vayunmathur/code/domain/syntax/SyntaxHighlighting.kt
- com/vayunmathur/code/domain/EditorDocument.kt
- com/vayunmathur/code/domain/Completion.kt / Diagnostics.kt / Outline.kt / FoldRegions.kt / Formatting.kt / FuzzyMatch.kt
- com/vayunmathur/code/domain/DiffModel.kt / GitIgnore.kt / MergeConflicts.kt / Markdown.kt / TextEncoding.kt
### platform/ — ViewModel, UI contract, ops, action delegates, terminal, native bridges
- com/vayunmathur/code/platform/GitNative.kt — guarded JNI wrapper (`NativeLoader`) for `libcode_git.so`
- com/vayunmathur/code/platform/EditorViewModel.kt / CodeUiContract.kt / CodeActionsFacade.kt
- com/vayunmathur/code/platform/EditorTabActions.kt / EditorTreeActions.kt / EditorEditActions.kt / EditorSearchActions.kt / EditorSettingsActions.kt
- com/vayunmathur/code/platform/EditorTabs.kt / EditorInput.kt / EditorStartupOps.kt / EditorSaveOps.kt / EditorSearchOps.kt / EditorFileTreeOps.kt / EditorGitOps.kt / EditorTerminalOps.kt / TerminalSession.kt

## Verify (this module only)
```
./gradlew :code:compileDevKotlin
./gradlew :code:lint
./gradlew :code:lintVitalRelease
./gradlew :code:testDevUnitTest
./gradlew :code:detekt
```
