package com.vayunmathur.books.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.domain.BookSearchHit
import com.vayunmathur.books.domain.BookmarkItem
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.EpubSpineItem
import com.vayunmathur.books.domain.HighlightColor
import com.vayunmathur.books.domain.LibraryFilter
import com.vayunmathur.books.domain.LibrarySort
import com.vayunmathur.books.domain.LibraryViewMode
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.domain.TocEntry
import com.vayunmathur.books.platform.BookSearchUiState
import com.vayunmathur.books.platform.CbzReaderUiState
import com.vayunmathur.books.platform.EpubReaderUiState
import com.vayunmathur.books.platform.LibraryUiState
import com.vayunmathur.books.ui.dialogs.BookDetailsDialog
import com.vayunmathur.books.ui.dialogs.CbzSettingsDialog
import com.vayunmathur.books.ui.dialogs.DeleteBookDialog
import com.vayunmathur.books.ui.dialogs.EpubHighlightDialog
import com.vayunmathur.books.ui.dialogs.EpubTocActions
import com.vayunmathur.books.ui.dialogs.EpubTocContent
import com.vayunmathur.books.ui.dialogs.EpubTocDialog
import com.vayunmathur.books.ui.dialogs.HighlightDialogActions
import com.vayunmathur.books.ui.dialogs.HighlightDialogState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_TIMESTAMP_MS = 1_786_500_000_000L

/**
 * Non-store screenshot captures (`group = "translate"`) covering every remaining `Route` leaf
 * and every translatable UI string in `:books` for `git.maproj.org/translate`.
 */
class TranslatePreviews {
    private val listBooks =
        listOf(
            BookItem(
                id = 1L,
                title = "Single Chapter Essay",
                author = "",
                format = BookFormat.EPUB,
                fileName = "essay.epub",
                chapterCount = 1,
                progressFraction = 0.5f,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 128_000L,
            ),
            BookItem(
                id = 2L,
                title = "Complete Anthology",
                author = "M. Shelley",
                format = BookFormat.EPUB,
                fileName = "anthology.epub",
                chapterCount = 14,
                progressFraction = 1.0f,
                finished = true,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 2_400_000L,
            ),
            BookItem(
                id = 3L,
                title = "One-Shot Comic",
                author = "K. Sato",
                format = BookFormat.CBZ,
                fileName = "oneshot.cbz",
                pageCount = 1,
                progressFraction = 0.0f,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 3_100_000L,
            ),
            BookItem(
                id = 4L,
                title = "Space Ranger #4",
                author = "L. Chen",
                format = BookFormat.CBZ,
                fileName = "ranger.cbz",
                pageCount = 24,
                progressFraction = 0.25f,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 14_800_000L,
            ),
        )

    private val noOpLibraryActions =
        LibraryActions(
            onSearchQueryChange = {},
            onSelectFilter = {},
            onSelectSort = {},
            onToggleViewMode = {},
            onImportClick = {},
            onOpenBook = {},
            onOpenBookDetails = {},
        )

    @PreviewTest
    @Preview(name = "90-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Loading() {
        DynamicTheme(darkTheme = true) {
            BooksLoadingScreen()
        }
    }

    @PreviewTest
    @Preview(name = "91-library-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91LibraryEmpty() {
        DynamicTheme(darkTheme = true) {
            LibraryScreen(
                state = LibraryUiState(totalBookCount = 0),
                actions = noOpLibraryActions,
                initialSearchActive = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-library-list-sort", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92LibraryListSort() {
        DynamicTheme(darkTheme = true) {
            LibraryScreen(
                state =
                    LibraryUiState(
                        books = listBooks,
                        totalBookCount = listBooks.size,
                        viewMode = LibraryViewMode.LIST,
                        sort = LibrarySort.RECENT,
                    ),
                actions = noOpLibraryActions,
                initialSortMenuOpen = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-library-no-match", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93LibraryNoMatch() {
        DynamicTheme(darkTheme = true) {
            LibraryScreen(
                state =
                    LibraryUiState(
                        books = emptyList(),
                        totalBookCount = 4,
                        filter = LibraryFilter.COMICS,
                        searchQuery = "xyz",
                    ),
                actions = noOpLibraryActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-book-details-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94BookDetailsDialog() {
        DynamicTheme(darkTheme = true) {
            BookDetailsDialog(
                book = listBooks.first(),
                onToggleFinished = {},
                onRequestDelete = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94b-book-details-dialog-finished", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94bBookDetailsDialogFinished() {
        DynamicTheme(darkTheme = true) {
            BookDetailsDialog(
                book = listBooks[1],
                onToggleFinished = {},
                onRequestDelete = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-delete-book-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95DeleteBookDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteBookDialog(
                bookTitle = "Moby-Dick",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-epub-toc-dialog-chapters", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96EpubTocDialogChapters() {
        DynamicTheme(darkTheme = true) {
            EpubTocDialog(
                content =
                    EpubTocContent(
                        toc =
                            listOf(
                                TocEntry("Chapter 1: Loomings", "ch1.xhtml", 0, 0),
                                TocEntry("Chapter 2: The Carpet-Bag", "ch2.xhtml", 1, 0),
                            ),
                        currentChapter = 0,
                        bookmarks = emptyList(),
                        highlights = emptyList(),
                    ),
                actions = EpubTocActions({ _, _ -> }, {}, {}, {}),
                initialTab = 0,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96b-epub-toc-dialog-bookmarks", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96bEpubTocDialogBookmarks() {
        DynamicTheme(darkTheme = true) {
            EpubTocDialog(
                content =
                    EpubTocContent(
                        toc = emptyList(),
                        currentChapter = 0,
                        bookmarks =
                            listOf(
                                BookmarkItem(1L, 1L, 1, 4, "Chapter 2: The Carpet-Bag", FIXED_TIMESTAMP_MS),
                            ),
                        highlights = emptyList(),
                    ),
                actions = EpubTocActions({ _, _ -> }, {}, {}, {}),
                initialTab = 1,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96c-epub-toc-dialog-bookmarks-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96cEpubTocDialogBookmarksEmpty() {
        DynamicTheme(darkTheme = true) {
            EpubTocDialog(
                content = EpubTocContent(emptyList(), 0, emptyList(), emptyList()),
                actions = EpubTocActions({ _, _ -> }, {}, {}, {}),
                initialTab = 1,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96d-epub-toc-dialog-highlights-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96dEpubTocDialogHighlightsEmpty() {
        DynamicTheme(darkTheme = true) {
            EpubTocDialog(
                content = EpubTocContent(emptyList(), 0, emptyList(), emptyList()),
                actions = EpubTocActions({ _, _ -> }, {}, {}, {}),
                initialTab = 2,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-epub-highlight-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97EpubHighlightDialog() {
        DynamicTheme(darkTheme = true) {
            EpubHighlightDialog(
                state =
                    HighlightDialogState(
                        excerpt = "Call me Ishmael. Some years ago—never mind how long precisely.",
                        initialColor = HighlightColor.YELLOW,
                        initialNote = "Opening quote",
                        canDelete = true,
                    ),
                actions = HighlightDialogActions({ _, _ -> }, {}, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-cbz-settings-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98CbzSettingsDialog() {
        DynamicTheme(darkTheme = true) {
            CbzSettingsDialog(
                selectedMode = ComicReadingMode.RTL_MANGA,
                onSelectMode = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-epub-search-empty-and-single", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99EpubSearchPrompt() {
        DynamicTheme(darkTheme = true) {
            EpubSearchScreen(
                state = BookSearchUiState(bookId = 1L, bookTitle = "Moby-Dick", query = ""),
                onQueryChange = {},
                onSelectHit = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-epub-search-single-hit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bEpubSearchSingleHit() {
        DynamicTheme(darkTheme = true) {
            EpubSearchScreen(
                state =
                    BookSearchUiState(
                        bookId = 1L,
                        bookTitle = "Moby-Dick",
                        query = "Ishmael",
                        hits =
                            listOf(
                                BookSearchHit(0, "Chapter 1", 0, "Call me Ishmael.", 8, 15),
                            ),
                    ),
                onQueryChange = {},
                onSelectHit = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99c-epub-search-no-results", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cEpubSearchNoResults() {
        DynamicTheme(darkTheme = true) {
            EpubSearchScreen(
                state = BookSearchUiState(bookId = 1L, bookTitle = "Moby-Dick", query = "zzzz"),
                onQueryChange = {},
                onSelectHit = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99d-epub-reader-empty-chapter", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dEpubReaderEmptyChapter() {
        DynamicTheme(darkTheme = true) {
            EpubReaderScreen(
                state =
                    EpubReaderUiState(
                        book = listBooks.first(),
                        spine = listOf(EpubSpineItem("ch1", "ch1.xhtml", stringResource(R.string.chapter_fallback, 1))),
                        chapterBlocks = emptyList(),
                    ),
                settings = ReaderSettings(),
                actions = EpubReaderActions({}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, { null }),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99e-epub-reader-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eEpubReaderError() {
        DynamicTheme(darkTheme = true) {
            EpubReaderScreen(
                state = EpubReaderUiState(error = stringResource(R.string.error_book_open_failed)),
                settings = ReaderSettings(),
                actions = EpubReaderActions({}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, { null }),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99f-cbz-reader-decode-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fCbzReaderDecodeError() {
        DynamicTheme(darkTheme = true) {
            CbzReaderScreen(
                state =
                    CbzReaderUiState(
                        book = listBooks[3],
                        pageEntries = listOf("corrupt.jpg"),
                        currentPage = 0,
                    ),
                actions = CbzReaderActions({}, {}, {}, { null }),
                previewPageDecodeError = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99g-status-messages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gStatusMessages() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val messages =
                        listOf(
                            R.string.sort_recent,
                            R.string.sort_title,
                            R.string.sort_author,
                            R.string.sort_progress,
                            R.string.status_book_imported,
                            R.string.status_book_deleted,
                            R.string.status_bookmark_added,
                            R.string.status_highlight_saved,
                            R.string.error_import_failed,
                            R.string.error_invalid_intent_uri,
                            R.string.error_file_picker_unavailable,
                        )
                    messages.forEach { resId ->
                        Card {
                            Text(
                                text = stringResource(resId),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                    Card {
                        Text(
                            text = stringResource(R.string.chapter_fallback, 1),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
