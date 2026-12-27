package com.vayunmathur.books.data

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.HighlightColor
import com.vayunmathur.books.domain.LibrarySort
import com.vayunmathur.books.domain.LibraryViewMode
import com.vayunmathur.books.domain.ReaderFontFamily
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.domain.ReaderTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BooksDatabaseAndPrefsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val db: BooksDatabase =
        Room
            .inMemoryDatabaseBuilder(context, BooksDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun persistsBooksAndEpubProgress() =
        runTest {
            val bookId = insertSampleEpub()
            assertTrue(bookId > 0L)
            db.bookDao().updateEpubProgress(
                id = bookId,
                chapter = 4,
                offset = 12,
                progress = 0.45f,
                openedAtMillis = FIXED_TIME_MS + 1_000L,
            )
            val afterProgress = db.bookDao().getById(bookId)
            assertNotNull(afterProgress)
            assertEquals(4, afterProgress?.currentChapter)
            assertEquals(12, afterProgress?.currentOffset)
            assertEquals(0.45f, afterProgress?.progressFraction ?: 0f, 0.001f)
            db.bookDao().updateFinished(bookId, true)
            assertEquals(true, db.bookDao().getById(bookId)?.finished)
        }

    @Test
    fun persistsBookmarksHighlightsAndCascadesOnDelete() =
        runTest {
            val bookId = insertSampleEpub()
            val bookmarkId =
                db.bookmarkDao().insert(
                    BookmarkEntity(
                        bookId = bookId,
                        chapterIndex = 4,
                        offsetIndex = 12,
                        label = "Chapter 5",
                        createdAtMillis = FIXED_TIME_MS + 2_000L,
                    ),
                )
            assertEquals(
                1,
                db
                    .bookmarkDao()
                    .getForBookFlow(bookId)
                    .first()
                    .size,
            )
            assertTrue(bookmarkId > 0L)

            val highlightId =
                db.highlightDao().upsert(
                    HighlightEntity(
                        bookId = bookId,
                        chapterIndex = 4,
                        paragraphIndex = 3,
                        excerpt = "Call me Ishmael.",
                        note = "Opening line",
                        color = INVALID_COLOR_NAME,
                        createdAtMillis = FIXED_TIME_MS + 3_000L,
                    ),
                )
            val storedHighlight = db.highlightDao().getById(highlightId)?.toDomain()
            assertNotNull(storedHighlight)
            assertEquals(HighlightColor.YELLOW, storedHighlight?.color)
            assertEquals("Opening line", storedHighlight?.note)

            db.bookDao().deleteById(bookId)
            assertNull(db.bookDao().getById(bookId))
            assertTrue(
                db
                    .bookmarkDao()
                    .getForBookFlow(bookId)
                    .first()
                    .isEmpty(),
            )
            assertTrue(
                db
                    .highlightDao()
                    .getForBookFlow(bookId)
                    .first()
                    .isEmpty(),
            )
        }

    private suspend fun insertSampleEpub(): Long =
        db.bookDao().insert(
            BookEntity(
                title = "Moby-Dick",
                author = "Herman Melville",
                format = BookFormat.EPUB.name,
                fileName = "moby.epub",
                chapterCount = 10,
                addedAtMillis = FIXED_TIME_MS,
                lastOpenedAtMillis = FIXED_TIME_MS,
                fileSizeBytes = 1024L,
            ),
        )

    @Test
    fun persistsCbzProgressAndComicMode() =
        runTest {
            val comicId =
                db.bookDao().insert(
                    BookEntity(
                        title = "Manga Vol 1",
                        author = "Author",
                        format = BookFormat.CBZ.name,
                        fileName = "manga.cbz",
                        pageCount = 20,
                        addedAtMillis = FIXED_TIME_MS,
                        lastOpenedAtMillis = FIXED_TIME_MS,
                    ),
                )
            db.bookDao().updateComicMode(comicId, ComicReadingMode.RTL_MANGA.name)
            db.bookDao().updateCbzProgress(comicId, 19, 1.0f, FIXED_TIME_MS + 5_000L)
            val stored = db.bookDao().getById(comicId)?.toDomain(null)
            assertNotNull(stored)
            assertEquals(ComicReadingMode.RTL_MANGA, stored?.comicMode)
            assertEquals(19, stored?.currentPage)
            assertEquals(true, stored?.finished)
        }

    @Test
    fun booksPrefsPersistsReaderAndLibrarySettings() =
        runTest {
            val prefs = BooksPrefs(context)
            val custom =
                ReaderSettings(
                    fontSizeSp = 22f,
                    lineHeightMultiplier = 1.8f,
                    marginHorizontalDp = 28,
                    fontFamily = ReaderFontFamily.MONOSPACE,
                    theme = ReaderTheme.SEPIA,
                    defaultComicMode = ComicReadingMode.VERTICAL_WEBTOON,
                )
            prefs.updateReaderSettings(custom)
            prefs.setViewMode(LibraryViewMode.LIST)
            prefs.setSort(LibrarySort.AUTHOR)

            assertEquals(custom, prefs.readerSettings.first())
            val display = prefs.libraryDisplay.first()
            assertEquals(LibraryViewMode.LIST, display.viewMode)
            assertEquals(LibrarySort.AUTHOR, display.sort)
        }

    @Test
    fun bookStorageRejectsPathTraversal() {
        val storage = BookStorage(context)
        assertNull(storage.resolveBookFile("../etc/passwd"))
        assertNull(storage.resolveBookFile("subdir/book.epub"))
        assertNull(storage.resolveCoverFile("../cover.jpg"))
        assertNull(BookStorage.decodeDownsampledBitmap(ByteArray(0), 512))
    }

    private companion object {
        private const val FIXED_TIME_MS = 1_786_500_000_000L
        private const val INVALID_COLOR_NAME = "UNKNOWN_COLOR"
    }
}
