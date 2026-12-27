package com.vayunmathur.books.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryQueryTest {
    private val sampleBooks =
        listOf(
            BookItem(
                id = 1L,
                title = "Volume 10",
                author = "Zara",
                format = BookFormat.CBZ,
                fileName = "v10.cbz",
                pageCount = 20,
                progressFraction = 0.5f,
                addedAtMillis = 100L,
                lastOpenedAtMillis = 500L,
            ),
            BookItem(
                id = 2L,
                title = "Volume 2",
                author = "Alice",
                format = BookFormat.EPUB,
                fileName = "v2.epub",
                chapterCount = 10,
                progressFraction = 1.0f,
                finished = true,
                addedAtMillis = 200L,
                lastOpenedAtMillis = 300L,
            ),
            BookItem(
                id = 3L,
                title = "Unread Novel",
                author = "Bob",
                format = BookFormat.EPUB,
                fileName = "unread.epub",
                chapterCount = 8,
                progressFraction = 0f,
                addedAtMillis = 300L,
                lastOpenedAtMillis = 100L,
            ),
        )

    @Test
    fun filtersByCategoryAndQuery() {
        assertEquals(3, LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.ALL, LibrarySort.RECENT).size)
        assertEquals(
            listOf(
                1L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.READING, LibrarySort.RECENT).map {
                it.id
            },
        )
        assertEquals(
            listOf(
                2L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.FINISHED, LibrarySort.RECENT).map {
                it.id
            },
        )
        assertEquals(
            listOf(
                2L,
                3L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.BOOKS, LibrarySort.RECENT).map {
                it.id
            },
        )
        assertEquals(
            listOf(
                1L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.COMICS, LibrarySort.RECENT).map {
                it.id
            },
        )
        assertEquals(
            listOf(
                2L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "alice", LibraryFilter.ALL, LibrarySort.RECENT).map {
                it.id
            },
        )
    }

    @Test
    fun sortsByRecentTitleAuthorAndProgress() {
        assertEquals(
            listOf(
                1L,
                2L,
                3L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.ALL, LibrarySort.RECENT).map {
                it.id
            },
        )
        assertEquals(
            listOf(
                3L,
                2L,
                1L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.ALL, LibrarySort.TITLE).map {
                it.id
            },
        )
        assertEquals(
            listOf(
                2L,
                3L,
                1L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.ALL, LibrarySort.AUTHOR).map {
                it.id
            },
        )
        assertEquals(
            listOf(
                2L,
                1L,
                3L,
            ),
            LibraryQuery.filterAndSort(sampleBooks, "", LibraryFilter.ALL, LibrarySort.PROGRESS).map {
                it.id
            },
        )
    }

    @Test
    fun calculatesProgressAndNormalizesSettings() {
        assertEquals(0.25f, LibraryQuery.epubProgressFraction(0, 4, 5, 5), 0.001f)
        assertEquals(0.5f, LibraryQuery.cbzProgressFraction(5, 11), 0.001f)
        assertEquals("2.0 MB", LibraryQuery.formatFileSize(2L * 1024L * 1024L))
        assertEquals("512 B", LibraryQuery.formatFileSize(512L))

        val clamped =
            ReaderSettings(
                fontSizeSp = 99f,
                lineHeightMultiplier = 0.2f,
                marginHorizontalDp = 500,
            ).normalized()
        assertEquals(ReaderSettings.MAX_FONT_SIZE_SP, clamped.fontSizeSp, 0.001f)
        assertEquals(ReaderSettings.MIN_LINE_HEIGHT, clamped.lineHeightMultiplier, 0.001f)
        assertEquals(ReaderSettings.MAX_MARGIN_DP, clamped.marginHorizontalDp)
        assertEquals(BookFormat.EPUB, safeEnumValueOf("CORRUPT_VALUE", BookFormat.EPUB))
    }
}
