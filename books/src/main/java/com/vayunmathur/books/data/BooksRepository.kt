package com.vayunmathur.books.data

import android.content.Context
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.domain.BookmarkItem
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.HighlightColor
import com.vayunmathur.books.domain.HighlightItem
import com.vayunmathur.library.room.RoomRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Parameters for persisting an EPUB highlight or note. */
data class HighlightDraft(
    val id: Long = 0L,
    val bookId: Long,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val excerpt: String,
    val note: String,
    val color: HighlightColor,
    val createdAtMillis: Long,
)

/** Parameters for recording EPUB resume position. */
data class EpubProgressUpdate(
    val bookId: Long,
    val chapterIndex: Int,
    val blockOffset: Int,
    val progressFraction: Float,
    val openedAtMillis: Long,
)

/** Repository over [BooksDatabase] owning all book, bookmark, and highlight persistence. */
class BooksRepository private constructor(
    context: Context,
) : RoomRepository<BooksDatabase>(context, BooksDatabase::class, DB_NAME) {
    private val storage = BookStorage(appContext)
    private val bookDao get() = db.bookDao()
    private val bookmarkDao get() = db.bookmarkDao()
    private val highlightDao get() = db.highlightDao()

    /** Live stream of all books in the offline library. */
    val books: Flow<List<BookItem>>
        get() =
            bookDao.getAllFlow().map { list ->
                list.map { it.toDomain(storage.resolveCoverFile(it.coverFileName)?.absolutePath) }
            }

    /** Live stream of a single book by [id]. */
    fun bookByIdFlow(id: Long): Flow<BookItem?> =
        bookDao.getByIdFlow(id).map { entity ->
            entity?.toDomain(storage.resolveCoverFile(entity.coverFileName)?.absolutePath)
        }

    /** Reads a single book snapshot by [id]. */
    suspend fun getBookById(id: Long): BookItem? =
        bookDao.getById(id)?.let { entity ->
            entity.toDomain(storage.resolveCoverFile(entity.coverFileName)?.absolutePath)
        }

    /** Live stream of bookmarks for [bookId]. */
    fun bookmarksFlow(bookId: Long): Flow<List<BookmarkItem>> =
        bookmarkDao.getForBookFlow(bookId).map { list -> list.map { it.toDomain() } }

    /** Live stream of highlights and notes for [bookId]. */
    fun highlightsFlow(bookId: Long): Flow<List<HighlightItem>> =
        highlightDao.getForBookFlow(bookId).map { list -> list.map { it.toDomain() } }

    /** Inserts a newly imported book and returns its assigned primary key. */
    suspend fun insertBook(entity: BookEntity): Long = bookDao.insert(entity)

    /** Persists EPUB chapter/offset resume position. */
    suspend fun updateEpubProgress(update: EpubProgressUpdate) {
        bookDao.updateEpubProgress(
            id = update.bookId,
            chapter = update.chapterIndex.coerceAtLeast(0),
            offset = update.blockOffset.coerceAtLeast(0),
            progress = update.progressFraction.coerceIn(0f, 1f),
            openedAtMillis = update.openedAtMillis,
        )
    }

    /** Persists CBZ page resume position. */
    suspend fun updateCbzProgress(
        bookId: Long,
        pageIndex: Int,
        progressFraction: Float,
        openedAtMillis: Long,
    ) {
        bookDao.updateCbzProgress(
            id = bookId,
            page = pageIndex.coerceAtLeast(0),
            progress = progressFraction.coerceIn(0f, 1f),
            openedAtMillis = openedAtMillis,
        )
    }

    /** Updates the per-comic reading direction mode. */
    suspend fun updateComicMode(
        bookId: Long,
        mode: ComicReadingMode,
    ) {
        bookDao.updateComicMode(bookId, mode.name)
    }

    /** Marks a book finished or unfinished. */
    suspend fun updateFinished(
        bookId: Long,
        finished: Boolean,
    ) {
        bookDao.updateFinished(bookId, finished)
    }

    /** Removes a book from Room (cascading bookmarks/highlights) and deletes its local files. */
    suspend fun deleteBook(bookId: Long): Boolean {
        val existing = bookDao.getById(bookId) ?: return false
        val deleted = bookDao.deleteById(bookId) > 0
        if (deleted) {
            storage.deleteBookFiles(existing.fileName, existing.coverFileName)
        }
        return deleted
    }

    /** Adds a bookmark to an EPUB book. */
    suspend fun addBookmark(entity: BookmarkEntity): Long = bookmarkDao.insert(entity)

    /** Deletes a single bookmark by [id]. */
    suspend fun deleteBookmark(id: Long): Int = bookmarkDao.deleteById(id)

    /** Creates or updates a text highlight and optional note. */
    suspend fun saveHighlight(draft: HighlightDraft): Long =
        highlightDao.upsert(
            HighlightEntity(
                id = draft.id,
                bookId = draft.bookId,
                chapterIndex = draft.chapterIndex.coerceAtLeast(0),
                paragraphIndex = draft.paragraphIndex.coerceAtLeast(0),
                excerpt = draft.excerpt.trim(),
                note = draft.note.trim(),
                color = draft.color.name,
                createdAtMillis = draft.createdAtMillis,
            ),
        )

    /** Deletes a single highlight by [id]. */
    suspend fun deleteHighlight(id: Long): Int = highlightDao.deleteById(id)

    /** Process-wide singleton access to [BooksRepository]. */
    companion object {
        @Volatile
        private var instance: BooksRepository? = null

        /** Returns the application-scoped [BooksRepository] singleton. */
        fun get(context: Context): BooksRepository =
            instance ?: synchronized(this) {
                instance ?: BooksRepository(context).also { instance = it }
            }
    }
}
