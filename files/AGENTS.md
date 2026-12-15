# AGENTS.md — files/ (':files')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `files/` + allowed shared modules. Do not root-scan.

_Install: ./install files (dev by default)._
- Gradle: :files / dir: files/
- Package roots present: ui, data, platform, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt (no `FilesApplication` class)
- Deps: :library:image, :library:xr
- Metadata: metadata_data/files.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline file manager — browse/move/copy/rename/delete across the device, built-in text editor, system file-picker provider, background long operations.
**Key features:**
- Directory listing with breadcrumbs, grid/list items, properties dialogs, clipboard (cut/copy/paste) and home screen
- Built-in text editor (`TextEditorActivity` + `TextEditorViewModel`); zip/unzip via workers with progress notifications
- "Optimize space" for a uniform photo, video or audio selection in any folder/category listing: the selection overflow shows it only when every selected file is a photo, every one is a video, or every one is audio; confirming the `OptimizeSpaceDialog` route enqueues `OptimizeSpaceWorker` as expedited WorkManager work (foreground-service worker via WorkManager's `SystemForegroundService`, falling back to a regular request out of quota — no standalone Service), which writes an AVIF (photos, API 34+), AV1-in-MP4 with Opus audio (videos, WebM fallback when MP4 rejects Opus) or Opus (`.opus`, standalone audio) replacement beside the original, copies EXIF-style metadata for every kind (plus muxer location/rotation for videos), re-applies the original's filesystem creation/modification times, restores its MediaStore `DATE_ADDED`/`DATE_MODIFIED`/`DATE_TAKEN`, and only then deletes the original — a replacement that is not smaller is discarded and the original kept
- SAF surfaces (`DocumentPickerActivity`, `StorageUris`) so other apps can pick files here
- OpenAssistant name search (`files_search_files` via `intents/SearchFilesIntent`): filename text query over the MediaStore index, limit clamped to 10, returning name + folder label + size + modified only — no file contents and no full paths
**Architecture / data-flow:** `ui/FilesShell` (permanent navigation sidebar on expanded windows, modal drawer on compact/medium) + directory pages → `platform/FilesViewModel` (+ `FilesUiContract`, backed by `data/FilesPrefs` with corruption recovery and `SavedStateHandle` for search state) → `platform/FilesListing` over SAF/MediaStore; long ops run in `ZipWorker`/`UnzipWorker` with `ProgressNotificationWorker` surfacing progress and `AppMessages` surfacing background failures. `Navigation.kt` starts on `Route.Loading` (`ui/FilesLoadingScreen`, `LoadingPage()` metadata) via `rememberLoadingNavBackStack` until `FilesViewModel.hasLoaded` flips true, then resolves in place to `Route.Home` while keeping the drawer and top app bar visible. `FilesHomeModel.loadHome()` reads storage stats, bookmarks, and MediaStore recents in parallel on `Dispatchers.IO`, flipping `hasLoaded` as soon as storage and bookmarks complete while recents stream in behind `hasLoadedRecents` so `HomeScreen` renders immediately without an empty-recents flash. `HomeScreen`, `TrashScreen`, `TextEditorActivity`, and `DocumentPickerActivity` cap body width via `DesktopMaxWidthContainer` on wide windows; `DirectoryBody` shows a 35%/65% parent-child split on expanded widths.
**Exported IPC validation:** `intents/FilesEntryIntents.kt` validates every exported entry point (`TextEditorIntentContract`, `ShareIntoFilesIntentContract`, `DocumentPickerIntentContract`), rejecting app-private `file://` URIs (including via symlinks), unsupported schemes, and path-traversal titles; `TextEditorViewModel` enforces the same app-private URI guard as defense-in-depth. External file/app launches use `ExternalIntents.launch`.
**Dialogs / search:** every dialog is a `Route` destination with `DialogPage()` metadata (`ArchiveDialog`, `RenameDialog`, `NewFolderDialog`, `NewFileDialog`, `PropertiesDialog`, `EmptyTrashDialog`, `PermanentDeleteDialog`, `EnableNotificationsDialog`, `OptimizeSpaceDialog` — entries in `ui/FilesDialogEntries.kt`, identity in route args, stateless content under `ui/dialogs/`, results through the shared `FilesViewModel` actions/flows). The navigation layer pushes `PermanentDeleteDialog`/`EnableNotificationsDialog` when the view model calls for them. Screen-level search goes through the scaffold's `search` slot (`ScaffoldSearch` in `DirectoryScreenCore`); `DirectoryTitle` renders only breadcrumbs/category title.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/FilesShell.kt` → `platform/FilesViewModel.kt` → `platform/FilesListing.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the files UI renders in a spatial panel; everywhere else it renders directly, unchanged. Secondary activities (`TextEditorActivity`, `DocumentPickerActivity`, `SearchFilesIntent`) are not wrapped.

**Gotchas:**
- File ops must survive process death — they belong in workers, never in the ViewModel
- Persistable SAF URI permissions are required for non-owned trees; losing them silently breaks listing

## Key files
### Root — entry + navigation
- com/vayunmathur/files/MainActivity.kt
- com/vayunmathur/files/Navigation.kt
- com/vayunmathur/files/Route.kt
### data/ — preferences, picker, and URI bookkeeping
- com/vayunmathur/files/data/FilesPrefs.kt — single `files_prefs.xml` owner with corruption recovery
- com/vayunmathur/files/data/saf/DocumentPickerActivity.kt
- com/vayunmathur/files/data/saf/StorageUris.kt
### platform/ — ViewModel, listing, clipboard, workers
- com/vayunmathur/files/platform/FilesViewModel.kt
- com/vayunmathur/files/platform/FilesUiContract.kt
- com/vayunmathur/files/platform/FilesListing.kt
- com/vayunmathur/files/platform/TextEditorViewModel.kt
- com/vayunmathur/files/platform/ZipWorker.kt
- com/vayunmathur/files/platform/UnzipWorker.kt
- com/vayunmathur/files/platform/ProgressNotificationWorker.kt
- com/vayunmathur/files/platform/OptimizeSpace.kt — optimize eligibility + EXIF/filesystem/MediaStore date preservation
- com/vayunmathur/files/platform/OptimizeSpaceWorker.kt — background AVIF/AV1 replacement worker
- com/vayunmathur/files/platform/VideoAv1Transcoder.kt — MediaCodec AV1 transcoder; two-pass with Opus audio remux (WebM fallback)
- com/vayunmathur/files/platform/AudioOpusTranscoder.kt — MediaCodec decode-to-Opus transcoder for standalone audio and video soundtracks
- com/vayunmathur/files/platform/FilesOptimizeModel.kt — request/confirm/dismiss layer staging `pendingOptimize`
- com/vayunmathur/files/platform/ArchiveLimits.kt
### intents/ — exported IPC validation & assistant name-search
- com/vayunmathur/files/intents/FilesEntryIntents.kt
- com/vayunmathur/files/intents/SearchFilesIntent.kt
- com/vayunmathur/files/intents/FilesAssistantBackend.kt
### ui/ + ui/components/ + ui/dialogs/ — shell, listing, editor
- com/vayunmathur/files/ui/FilesShell.kt
- com/vayunmathur/files/ui/FilesDrawer.kt — navigation drawer content (permanent sidebar on expanded widths, modal on compact/medium)
- com/vayunmathur/files/ui/FilesNavigationEntries.kt — navigation side-effects and content destination entries for `Navigation`
- com/vayunmathur/files/ui/FilesLoadingScreen.kt — stateless startup loading screen for `Route.Loading`
- com/vayunmathur/files/ui/FilesNavActions.kt
- com/vayunmathur/files/ui/DirectoryScreen.kt
- com/vayunmathur/files/ui/DirectoryPage.kt
- com/vayunmathur/files/ui/DirectoryListing.kt
- com/vayunmathur/files/ui/DirectoryBreadcrumbs.kt
- com/vayunmathur/files/ui/DirectoryLeading.kt
- com/vayunmathur/files/ui/DirectoryMenus.kt
- com/vayunmathur/files/ui/DirectoryMenuItems.kt — shared overflow and selection menu item lists
- com/vayunmathur/files/ui/DirectoryLabels.kt
- com/vayunmathur/files/ui/FilesDialogEntries.kt
- com/vayunmathur/files/ui/DirectoryParentPane.kt
- com/vayunmathur/files/ui/HomeScreen.kt
- com/vayunmathur/files/ui/HomeScreenBinder.kt
- com/vayunmathur/files/ui/TextEditorActivity.kt
- com/vayunmathur/files/ui/components/DirectoryItem.kt
- com/vayunmathur/files/ui/components/GridItem.kt
- com/vayunmathur/files/ui/dialogs/PropertiesDialog.kt
- com/vayunmathur/files/ui/dialogs/ArchiveDialog.kt
- com/vayunmathur/files/ui/dialogs/RenameDialog.kt
- com/vayunmathur/files/ui/dialogs/NameDialog.kt
- com/vayunmathur/files/ui/dialogs/EmptyTrashDialog.kt
- com/vayunmathur/files/ui/dialogs/PermanentDeleteDialog.kt
- com/vayunmathur/files/ui/dialogs/EnableNotificationsDialog.kt
- com/vayunmathur/files/ui/dialogs/OptimizeSpaceDialog.kt — destructive-replace confirmation for optimize

## Verify (this module only)
```
./gradlew :files:compileDevKotlin
./gradlew :files:lint
./gradlew :files:checkMetadata
```
