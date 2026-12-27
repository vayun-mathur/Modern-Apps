package com.vayunmathur.books.domain

import java.util.Locale

/** Pure filtering, sorting, progress calculation, and formatting rules for the offline bookshelf. */
object LibraryQuery {
    private const val FINISHED_THRESHOLD = 0.99f
    private const val KIB = 1024L
    private const val MIB = 1024L * 1024L

    /** Applies search query, active [filter], and [sort] order to [books]. */
    fun filterAndSort(
        books: List<BookItem>,
        query: String,
        filter: LibraryFilter,
        sort: LibrarySort,
    ): List<BookItem> {
        val trimmed = query.trim()
        val filtered =
            books.filter { book ->
                matchesFilter(book, filter) && matchesQuery(book, trimmed)
            }
        return when (sort) {
            LibrarySort.RECENT ->
                filtered.sortedWith(
                    compareByDescending<BookItem> { it.lastOpenedAtMillis }
                        .thenByDescending { it.addedAtMillis }
                        .thenBy(NaturalSort) { it.title },
                )
            LibrarySort.TITLE ->
                filtered.sortedWith(
                    compareBy(NaturalSort) { it.title },
                )
            LibrarySort.AUTHOR ->
                filtered.sortedWith(
                    compareBy<BookItem, String>(NaturalSort) { it.author.ifBlank { "\uFFFF" } }
                        .thenBy(NaturalSort) { it.title },
                )
            LibrarySort.PROGRESS ->
                filtered.sortedWith(
                    compareByDescending<BookItem> { it.progressFraction }
                        .thenByDescending { it.lastOpenedAtMillis },
                )
        }
    }

    /** Calculates normalized reading progress `0f..1f` for an EPUB chapter and block offset. */
    fun epubProgressFraction(
        chapterIndex: Int,
        chapterCount: Int,
        blockIndex: Int,
        blockCount: Int,
    ): Float {
        if (chapterCount <= 0) return 0f
        val safeChapter = chapterIndex.coerceIn(0, chapterCount - 1)
        val withinChapter =
            if (blockCount <= 1) {
                1f
            } else {
                blockIndex.coerceIn(0, blockCount - 1).toFloat() / (blockCount - 1).toFloat()
            }
        return ((safeChapter + withinChapter) / chapterCount.toFloat()).coerceIn(0f, 1f)
    }

    /** Calculates normalized reading progress `0f..1f` for a CBZ page index. */
    fun cbzProgressFraction(
        pageIndex: Int,
        pageCount: Int,
    ): Float {
        if (pageCount <= 0) return 0f
        if (pageCount == 1) return 1f
        return (pageIndex.coerceIn(0, pageCount - 1).toFloat() / (pageCount - 1).toFloat()).coerceIn(0f, 1f)
    }

    /** Formats a byte count into a short human-readable size string (e.g. `2.4 MB`). */
    fun formatFileSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= MIB -> String.format(Locale.US, "%.1f MB", safe.toDouble() / MIB.toDouble())
            safe >= KIB -> String.format(Locale.US, "%.0f KB", safe.toDouble() / KIB.toDouble())
            else -> "$safe B"
        }
    }

    private fun matchesFilter(
        book: BookItem,
        filter: LibraryFilter,
    ): Boolean =
        when (filter) {
            LibraryFilter.ALL -> true
            LibraryFilter.READING ->
                book.progressFraction > 0f && !book.finished && book.progressFraction < FINISHED_THRESHOLD
            LibraryFilter.FINISHED -> book.finished || book.progressFraction >= FINISHED_THRESHOLD
            LibraryFilter.BOOKS -> book.format == BookFormat.EPUB
            LibraryFilter.COMICS -> book.format == BookFormat.CBZ
        }

    private fun matchesQuery(
        book: BookItem,
        query: String,
    ): Boolean {
        if (query.isEmpty()) return true
        return book.title.contains(query, ignoreCase = true) ||
            book.author.contains(query, ignoreCase = true)
    }
}
