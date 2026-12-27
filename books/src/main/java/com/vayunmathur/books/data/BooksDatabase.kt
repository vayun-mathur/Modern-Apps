package com.vayunmathur.books.data

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/** On-device database filename for the encrypted books catalog. */
const val DB_NAME = "books-db"

/** DAO for imported books and reading progress persistence. */
@Dao
interface BookDao {
    @Query("SELECT * FROM Book ORDER BY lastOpenedAtMillis DESC, addedAtMillis DESC")
    fun getAllFlow(): Flow<List<BookEntity>>

    @Query("SELECT * FROM Book WHERE id = :id")
    fun getByIdFlow(id: Long): Flow<BookEntity?>

    @Query("SELECT * FROM Book WHERE id = :id")
    suspend fun getById(id: Long): BookEntity?

    @Insert
    suspend fun insert(entity: BookEntity): Long

    @Query(
        "UPDATE Book SET currentChapter = :chapter, currentOffset = :offset, " +
            "progressFraction = :progress, lastOpenedAtMillis = :openedAtMillis, " +
            "finished = CASE WHEN :progress >= 0.99 THEN 1 ELSE finished END WHERE id = :id",
    )
    suspend fun updateEpubProgress(
        id: Long,
        chapter: Int,
        offset: Int,
        progress: Float,
        openedAtMillis: Long,
    )

    @Query(
        "UPDATE Book SET currentPage = :page, progressFraction = :progress, " +
            "lastOpenedAtMillis = :openedAtMillis, " +
            "finished = CASE WHEN :progress >= 0.99 THEN 1 ELSE finished END WHERE id = :id",
    )
    suspend fun updateCbzProgress(
        id: Long,
        page: Int,
        progress: Float,
        openedAtMillis: Long,
    )

    @Query("UPDATE Book SET comicMode = :mode WHERE id = :id")
    suspend fun updateComicMode(
        id: Long,
        mode: String,
    )

    @Query(
        "UPDATE Book SET finished = :finished, " +
            "progressFraction = CASE WHEN :finished = 1 THEN 1.0 ELSE progressFraction END WHERE id = :id",
    )
    suspend fun updateFinished(
        id: Long,
        finished: Boolean,
    )

    @Query("DELETE FROM Book WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

/** DAO for saved EPUB bookmarks. */
@Dao
interface BookmarkDao {
    @Query("SELECT * FROM Bookmark WHERE bookId = :bookId ORDER BY chapterIndex ASC, offsetIndex ASC")
    fun getForBookFlow(bookId: Long): Flow<List<BookmarkEntity>>

    @Insert
    suspend fun insert(entity: BookmarkEntity): Long

    @Query("DELETE FROM Bookmark WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

/** DAO for saved EPUB highlights and notes. */
@Dao
interface HighlightDao {
    @Query("SELECT * FROM Highlight WHERE bookId = :bookId ORDER BY chapterIndex ASC, paragraphIndex ASC")
    fun getForBookFlow(bookId: Long): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM Highlight WHERE id = :id")
    suspend fun getById(id: Long): HighlightEntity?

    @Upsert
    suspend fun upsert(entity: HighlightEntity): Long

    @Query("DELETE FROM Highlight WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

/** Room database holding imported books, reading progress, bookmarks, and highlights. */
@Database(
    entities = [BookEntity::class, BookmarkEntity::class, HighlightEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class BooksDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao

    abstract fun bookmarkDao(): BookmarkDao

    abstract fun highlightDao(): HighlightDao
}
