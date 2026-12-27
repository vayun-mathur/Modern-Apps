package com.vayunmathur.books

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the offline MA Books app. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown while Room catalog and DataStore preferences load. */
    @Serializable
    data object Loading : Route

    /** Main bookshelf listing imported EPUB e-books and CBZ comics. */
    @Serializable
    data object Library : Route

    /** Reflowable EPUB e-book reader for [bookId]. */
    @Serializable
    data class EpubReader(
        val bookId: Long,
    ) : Route

    /** Full-text in-book search for EPUB [bookId]. */
    @Serializable
    data class EpubSearch(
        val bookId: Long,
    ) : Route

    /** Offline CBZ comic and manga reader for [bookId]. */
    @Serializable
    data class CbzReader(
        val bookId: Long,
    ) : Route

    /** Book details dialog showing metadata, finished toggle, and remove action. */
    @Serializable
    data class BookDetailsDialog(
        val bookId: Long,
    ) : Route

    /** Confirmation dialog for permanently deleting a book and its local files. */
    @Serializable
    data class DeleteBookDialog(
        val bookId: Long,
        val title: String,
    ) : Route

    /** EPUB typography and reading theme settings dialog. */
    @Serializable
    data object EpubSettingsDialog : Route

    /** EPUB tabbed table of contents, bookmarks, and highlights dialog. */
    @Serializable
    data class EpubTocDialog(
        val bookId: Long,
        val currentChapter: Int,
    ) : Route

    /** Dialog for creating, editing, or deleting a highlight and note on a passage. */
    @Serializable
    data class EpubHighlightDialog(
        val bookId: Long,
        val chapterIndex: Int,
        val paragraphIndex: Int,
        val excerpt: String,
        val highlightId: Long = 0L,
    ) : Route

    /** Dialog for selecting CBZ comic reading direction (LTR, RTL manga, vertical webtoon). */
    @Serializable
    data class CbzSettingsDialog(
        val bookId: Long,
    ) : Route
}
