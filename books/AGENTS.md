# AGENTS.md — books/ (':books')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `books/` + allowed shared modules. Do not root-scan.

_Install: ./install 9 books (release by default)._
- Gradle: :books / dir: books/
- Package roots present: ui, data, domain, platform, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:xr, androidx.datastore.preferences
- Metadata: metadata_data/books.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** 100% offline open-source EPUB e-book and CBZ comic/manga reader with zero `INTERNET` permission.
**Key features:**
- Offline bookshelf (`LibraryScreen`): grid and list views, `ScaffoldSearch` by title/author, filter chips (All / Reading / Finished / Books / Comics), sorting (Recent / Title / Author / Progress), SAF document import, and validated external `ACTION_VIEW` intent support for `.epub` and `.cbz` files
- Reflowable EPUB2 & EPUB3 reader (`EpubReaderScreen` + `domain/EpubParser` + `domain/XhtmlParser`): ZIP-slip & zip-bomb guarded archive reading, `META-INF/container.xml` + OPF + EPUB3 Nav / EPUB2 NCX TOC, styled XHTML blocks (headings, paragraphs, bold/italic/monospace, blockquotes, lists, embedded images), appearance settings (System / Light / Sepia / Dark / AMOLED themes, Serif / Sans / Monospace fonts, font size, line height, margins), bookmarks, color-coded highlights with notes, in-book full-text search (`EpubSearchScreen`), and automatic resume persistence
- CBZ comic/manga reader (`CbzReaderScreen` + `domain/CbzParser`): natural-sorted image pages (`NaturalSort`), optional `ComicInfo.xml` metadata, memory-safe downsampled bitmap decoding with LRU caching (`ComicPageCache`), reading modes (LTR Page / RTL Manga / Vertical Webtoon), pinch-to-zoom & pan (`zoomGestures`), tap zones, page scrubber, and automatic resume page
**Architecture / data-flow:** `MainActivity` validates `ACTION_VIEW` URIs through `intents/LaunchIntentContract` and hosts `Navigation.kt` inside `SpatialAppHost`. `Navigation` starts on `Route.Loading` (`BooksLoadingScreen`) until `BooksViewModel.hasLoaded` flips true on initial Room + DataStore hydration, then resolves in place to `Route.Library`. `BooksViewModel` coordinates `data/BooksRepository` (`RoomRepository` over Room 3 `BooksDatabase`), `data/BooksPrefs` (single DataStore owner with corruption recovery), `data/BookStorage` (app-private `files/books/` and `files/covers/`), and pure `domain/` parsers (`EpubParser`, `XhtmlParser`, `CbzParser`, `ZipSafety`, `NaturalSort`, `LibraryQuery`). Every modal dialog is a `Route.*Dialog` destination with `DialogPage()` metadata.
**Entry points + reading order:** `Route.kt` → `MainActivity.kt` → `Navigation.kt` + `ui/NavigationEntries.kt` → `platform/BooksViewModel.kt` → `data/BooksRepository.kt` + `data/BookStorage.kt` → `domain/EpubParser.kt` + `domain/CbzParser.kt`.

## Key files
### Root — entry + navigation
- com/vayunmathur/books/MainActivity.kt
- com/vayunmathur/books/Route.kt
- com/vayunmathur/books/Navigation.kt
### intents/ — validated exported IPC
- com/vayunmathur/books/intents/LaunchIntentContract.kt
### domain/ — pure Kotlin parsers & rules (no Android/Compose)
- com/vayunmathur/books/domain/BookModels.kt
- com/vayunmathur/books/domain/ZipSafety.kt
- com/vayunmathur/books/domain/NaturalSort.kt
- com/vayunmathur/books/domain/XmlMiniParser.kt
- com/vayunmathur/books/domain/XhtmlParser.kt
- com/vayunmathur/books/domain/EpubParser.kt
- com/vayunmathur/books/domain/CbzParser.kt
- com/vayunmathur/books/domain/LibraryQuery.kt
### data/ — Room 3 catalog, DataStore prefs, private archive storage
- com/vayunmathur/books/data/BookEntity.kt
- com/vayunmathur/books/data/BooksDatabase.kt
- com/vayunmathur/books/data/BooksRepository.kt
- com/vayunmathur/books/data/BooksPrefs.kt
- com/vayunmathur/books/data/BookStorage.kt
### platform/ — ViewModel, UI contracts, bitmap LRU cache
- com/vayunmathur/books/platform/BooksViewModel.kt
- com/vayunmathur/books/platform/BooksUiModels.kt
- com/vayunmathur/books/platform/ComicPageCache.kt
### ui/ — screens, components, and dialog destinations
- com/vayunmathur/books/ui/BooksLoadingScreen.kt
- com/vayunmathur/books/ui/LibraryScreen.kt
- com/vayunmathur/books/ui/EpubReaderScreen.kt
- com/vayunmathur/books/ui/EpubSearchScreen.kt
- com/vayunmathur/books/ui/CbzReaderScreen.kt
- com/vayunmathur/books/ui/NavigationEntries.kt
- com/vayunmathur/books/ui/ReaderThemePalette.kt
- com/vayunmathur/books/ui/components/BookCoverArt.kt
- com/vayunmathur/books/ui/components/BookGridCard.kt
- com/vayunmathur/books/ui/components/BookListRow.kt
- com/vayunmathur/books/ui/components/EpubContentBlockItem.kt
- com/vayunmathur/books/ui/components/CbzPageView.kt
- com/vayunmathur/books/ui/dialogs/BookDetailsDialog.kt
- com/vayunmathur/books/ui/dialogs/DeleteBookDialog.kt
- com/vayunmathur/books/ui/dialogs/EpubSettingsDialog.kt
- com/vayunmathur/books/ui/dialogs/EpubTocDialog.kt
- com/vayunmathur/books/ui/dialogs/EpubHighlightDialog.kt
- com/vayunmathur/books/ui/dialogs/CbzSettingsDialog.kt
### androidTest/ — offline instrumentation E2E suite
- com/vayunmathur/books/ui/BooksOfflineE2eTest.kt — offline E2E journeys covering zero `INTERNET` permission, bookshelf filters/sort/view modes/search, EPUB & CBZ fixture import, EPUB appearance settings, TOC & bookmarks, in-book search, CBZ reading modes, and reading progress persistence
- com/vayunmathur/books/ui/BooksE2eFixtures.kt — deterministic offline multi-chapter EPUB and multi-page CBZ archive fixture builders

## Verify (this module only)
```
./gradlew :books:metadata -PformFactor=phone
./gradlew :books:testDevUnitTest :books:compileDevAndroidTestKotlin :books:lint :books:lintVitalRelease :books:detekt :books:ktlintCheck -PformFactor=phone
```
