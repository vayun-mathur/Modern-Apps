package com.vayunmathur.books.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.domain.BookSearchHit
import com.vayunmathur.books.domain.BookmarkItem
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.ContentBlock
import com.vayunmathur.books.domain.EpubSpineItem
import com.vayunmathur.books.domain.HighlightColor
import com.vayunmathur.books.domain.HighlightItem
import com.vayunmathur.books.domain.LibraryFilter
import com.vayunmathur.books.domain.LibrarySort
import com.vayunmathur.books.domain.LibraryViewMode
import com.vayunmathur.books.domain.ReaderFontFamily
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.domain.ReaderTheme
import com.vayunmathur.books.domain.StyledRun
import com.vayunmathur.books.domain.TocEntry
import com.vayunmathur.books.platform.BookSearchUiState
import com.vayunmathur.books.platform.CbzReaderUiState
import com.vayunmathur.books.platform.EpubReaderUiState
import com.vayunmathur.books.platform.LibraryUiState
import com.vayunmathur.books.ui.dialogs.EpubSettingsDialog
import com.vayunmathur.library.ui.DynamicTheme

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_TIMESTAMP_MS = 1_786_500_000_000L

/**
 * Store-listing Compose preview captures for `:books`, collected by `./gradlew :books:metadata`
 * into `metadata_data/photos/books/phone/`.
 */
class MetadataPreviews {
    private val sampleBooks =
        listOf(
            BookItem(
                id = 1L,
                title = "Moby-Dick",
                author = "Herman Melville",
                format = BookFormat.EPUB,
                fileName = "moby-dick.epub",
                chapterCount = 135,
                currentChapter = 12,
                progressFraction = 0.42f,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 1_840_000L,
            ),
            BookItem(
                id = 2L,
                title = "Starlight Chronicles #1",
                author = "A. Takahashi",
                format = BookFormat.CBZ,
                fileName = "starlight-1.cbz",
                pageCount = 28,
                currentPage = 10,
                progressFraction = 0.36f,
                comicMode = ComicReadingMode.RTL_MANGA,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 24_500_000L,
            ),
            BookItem(
                id = 3L,
                title = "Pride and Prejudice",
                author = "Jane Austen",
                format = BookFormat.EPUB,
                fileName = "pride.epub",
                chapterCount = 61,
                progressFraction = 1.0f,
                finished = true,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 920_000L,
            ),
            BookItem(
                id = 4L,
                title = "Voyage to Mars",
                author = "E. Vance",
                format = BookFormat.CBZ,
                fileName = "mars.cbz",
                pageCount = 42,
                progressFraction = 0.14f,
                addedAtMillis = FIXED_TIMESTAMP_MS,
                lastOpenedAtMillis = FIXED_TIMESTAMP_MS,
                fileSizeBytes = 18_200_000L,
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
    @Preview(name = "1-library", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Library() {
        DynamicTheme(darkTheme = true) {
            LibraryScreen(
                state =
                    LibraryUiState(
                        books = sampleBooks,
                        totalBookCount = sampleBooks.size,
                        filter = LibraryFilter.ALL,
                        sort = LibrarySort.RECENT,
                        viewMode = LibraryViewMode.GRID,
                    ),
                actions = noOpLibraryActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-epub-reader", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2EpubReader() {
        DynamicTheme(darkTheme = false) {
            EpubReaderScreen(
                state =
                    EpubReaderUiState(
                        book = sampleBooks.first(),
                        spine =
                            listOf(
                                EpubSpineItem("ch1", "Text/ch1.xhtml", "Chapter 1: Loomings"),
                                EpubSpineItem("ch2", "Text/ch2.xhtml", "Chapter 2: The Carpet-Bag"),
                                EpubSpineItem("ch3", "Text/ch3.xhtml", "Chapter 3: The Spouter-Inn"),
                            ),
                        toc =
                            listOf(
                                TocEntry("Chapter 1: Loomings", "Text/ch1.xhtml", 0, 0),
                                TocEntry("Chapter 2: The Carpet-Bag", "Text/ch2.xhtml", 1, 0),
                                TocEntry("Chapter 3: The Spouter-Inn", "Text/ch3.xhtml", 2, 0),
                            ),
                        currentChapter = 0,
                        chapterBlocks =
                            listOf(
                                ContentBlock.Heading(1, listOf(StyledRun("Chapter 1. Loomings"))),
                                ContentBlock.Paragraph(
                                    listOf(
                                        StyledRun("Call me "),
                                        StyledRun("Ishmael", italic = true),
                                        StyledRun(
                                            ". Some years ago—never mind how long precisely—" +
                                                "having little or no money in my purse, I thought " +
                                                "I would sail about a little and see the watery part " +
                                                "of the world.",
                                        ),
                                    ),
                                ),
                                ContentBlock.Blockquote(
                                    listOf(
                                        StyledRun(
                                            "It is a way I have of driving off the spleen " +
                                                "and regulating the circulation.",
                                        ),
                                    ),
                                ),
                                ContentBlock.ListItem(
                                    ordered = false,
                                    index = 1,
                                    runs = listOf(StyledRun("Whenever it is a damp, drizzly November in my soul.")),
                                ),
                            ),
                        bookmarks =
                            listOf(
                                BookmarkItem(1L, 1L, 0, 1, "Chapter 1: Loomings", FIXED_TIMESTAMP_MS),
                            ),
                        highlights =
                            listOf(
                                HighlightItem(
                                    id = 1L,
                                    bookId = 1L,
                                    chapterIndex = 0,
                                    paragraphIndex = 1,
                                    excerpt = "Call me Ishmael.",
                                    note = "Famous opening line",
                                    color = HighlightColor.YELLOW,
                                    createdAtMillis = FIXED_TIMESTAMP_MS,
                                ),
                            ),
                    ),
                settings =
                    ReaderSettings(
                        fontSizeSp = 18f,
                        lineHeightMultiplier = 1.5f,
                        marginHorizontalDp = 20,
                        fontFamily = ReaderFontFamily.SERIF,
                        theme = ReaderTheme.SEPIA,
                    ),
                actions =
                    EpubReaderActions(
                        onBack = {},
                        onOpenToc = {},
                        onOpenSearch = {},
                        onOpenSettings = {},
                        onAddBookmark = {},
                        onSelectChapter = {},
                        onPositionChanged = { _, _ -> },
                        onBlockHighlightClick = { _, _, _ -> },
                        loadImage = { null },
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-epub-settings-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3EpubSettingsDialog() {
        DynamicTheme(darkTheme = true) {
            EpubSettingsDialog(
                settings =
                    ReaderSettings(
                        fontSizeSp = 18f,
                        lineHeightMultiplier = 1.5f,
                        marginHorizontalDp = 20,
                        fontFamily = ReaderFontFamily.SERIF,
                        theme = ReaderTheme.SEPIA,
                    ),
                onUpdateSettings = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-epub-search", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4EpubSearch() {
        DynamicTheme(darkTheme = true) {
            EpubSearchScreen(
                state =
                    BookSearchUiState(
                        bookId = 1L,
                        bookTitle = "Moby-Dick",
                        query = "whale",
                        hits =
                            listOf(
                                BookSearchHit(
                                    chapterIndex = 0,
                                    chapterTitle = "Chapter 1: Loomings",
                                    paragraphIndex = 4,
                                    snippet =
                                        "…the overwhelming idea of the great whale " +
                                            "himself floated into my inmost soul…",
                                    matchStart = 35,
                                    matchEnd = 40,
                                ),
                                BookSearchHit(
                                    chapterIndex = 2,
                                    chapterTitle = "Chapter 3: The Spouter-Inn",
                                    paragraphIndex = 9,
                                    snippet =
                                        "…a boggy, soggy, squitchy picture truly, " +
                                            "of a whale impaling himself upon three masts…",
                                    matchStart = 46,
                                    matchEnd = 51,
                                ),
                            ),
                    ),
                onQueryChange = {},
                onSelectHit = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-cbz-reader", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5CbzReader() {
        DynamicTheme(darkTheme = true) {
            CbzReaderScreen(
                state =
                    CbzReaderUiState(
                        book = sampleBooks[1],
                        pageEntries = listOf("page_01.png", "page_02.png", "page_03.png"),
                        currentPage = 0,
                        readingMode = ComicReadingMode.LTR_PAGE,
                    ),
                actions =
                    CbzReaderActions(
                        onBack = {},
                        onOpenSettings = {},
                        onPageChanged = {},
                        loadPage = { createSampleComicPageBitmap() },
                    ),
            )
        }
    }

    private fun createSampleComicPageBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(480, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFF6F2E9.toInt())
        val borderPaint =
            Paint().apply {
                color = 0xFF1E293B.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 8f
            }
        val fillPaint =
            Paint().apply {
                color = 0xFF334155.toInt()
                style = Paint.Style.FILL
            }
        canvas.drawRect(24f, 24f, 456f, 340f, fillPaint)
        canvas.drawRect(24f, 24f, 456f, 340f, borderPaint)
        canvas.drawRect(24f, 364f, 232f, 696f, borderPaint)
        canvas.drawRect(252f, 364f, 456f, 696f, borderPaint)
        return bmp
    }
}
