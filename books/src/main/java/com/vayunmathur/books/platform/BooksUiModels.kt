package com.vayunmathur.books.platform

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
import com.vayunmathur.books.domain.TocEntry

/** Immutable bookshelf UI snapshot rendered by `LibraryScreen`. */
data class LibraryUiState(
    val books: List<BookItem> = emptyList(),
    val totalBookCount: Int = 0,
    val searchQuery: String = "",
    val filter: LibraryFilter = LibraryFilter.ALL,
    val sort: LibrarySort = LibrarySort.RECENT,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val isImporting: Boolean = false,
)

/** One-shot scroll target inside an EPUB chapter (from TOC, bookmark, or search hit). */
data class EpubJumpTarget(
    val chapterIndex: Int,
    val blockIndex: Int,
    val token: Long,
)

/** Immutable EPUB reader UI snapshot rendered by `EpubReaderScreen`. */
data class EpubReaderUiState(
    val book: BookItem? = null,
    val spine: List<EpubSpineItem> = emptyList(),
    val toc: List<TocEntry> = emptyList(),
    val currentChapter: Int = 0,
    val currentBlockOffset: Int = 0,
    val chapterBlocks: List<ContentBlock> = emptyList(),
    val bookmarks: List<BookmarkItem> = emptyList(),
    val highlights: List<HighlightItem> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val jumpTarget: EpubJumpTarget? = null,
) {
    /** Active chapter title resolved from spine or fallback label. */
    val currentChapterTitle: String
        get() = spine.getOrNull(currentChapter)?.title.orEmpty()
}

/** Immutable CBZ comic/manga reader UI snapshot rendered by `CbzReaderScreen`. */
data class CbzReaderUiState(
    val book: BookItem? = null,
    val pageEntries: List<String> = emptyList(),
    val currentPage: Int = 0,
    val readingMode: ComicReadingMode = ComicReadingMode.LTR_PAGE,
    val isLoading: Boolean = false,
    val error: String? = null,
)

/** Immutable in-book full-text search state rendered by `EpubSearchScreen`. */
data class BookSearchUiState(
    val bookId: Long = 0L,
    val bookTitle: String = "",
    val query: String = "",
    val hits: List<BookSearchHit> = emptyList(),
    val isSearching: Boolean = false,
)

/** Input payload for creating or updating an EPUB highlight and note. */
data class HighlightSaveRequest(
    val id: Long = 0L,
    val bookId: Long,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val excerpt: String,
    val note: String,
    val color: HighlightColor,
)
