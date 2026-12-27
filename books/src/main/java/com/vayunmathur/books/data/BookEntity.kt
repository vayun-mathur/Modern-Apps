package com.vayunmathur.books.data

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.domain.BookmarkItem
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.HighlightColor
import com.vayunmathur.books.domain.HighlightItem
import com.vayunmathur.books.domain.safeEnumValueOf

/** Room entity storing an imported EPUB or CBZ book and its resume state. */
@Entity(tableName = "Book")
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val author: String,
    val format: String,
    val fileName: String,
    val coverFileName: String? = null,
    val chapterCount: Int = 0,
    val pageCount: Int = 0,
    val currentChapter: Int = 0,
    val currentOffset: Int = 0,
    val currentPage: Int = 0,
    val progressFraction: Float = 0f,
    val comicMode: String = ComicReadingMode.LTR_PAGE.name,
    val addedAtMillis: Long = 0L,
    val lastOpenedAtMillis: Long = 0L,
    val finished: Boolean = false,
    val fileSizeBytes: Long = 0L,
) {
    /** Converts this persisted row into a pure domain [BookItem] using non-throwing enum decoding. */
    fun toDomain(coverPath: String?): BookItem =
        BookItem(
            id = id,
            title = title,
            author = author,
            format = safeEnumValueOf(format, BookFormat.EPUB),
            fileName = fileName,
            coverPath = coverPath,
            chapterCount = chapterCount.coerceAtLeast(0),
            pageCount = pageCount.coerceAtLeast(0),
            currentChapter = currentChapter.coerceAtLeast(0),
            currentOffset = currentOffset.coerceAtLeast(0),
            currentPage = currentPage.coerceAtLeast(0),
            progressFraction = progressFraction.coerceIn(0f, 1f),
            comicMode = safeEnumValueOf(comicMode, ComicReadingMode.LTR_PAGE),
            addedAtMillis = addedAtMillis,
            lastOpenedAtMillis = lastOpenedAtMillis,
            finished = finished,
            fileSizeBytes = fileSizeBytes.coerceAtLeast(0L),
        )
}

/** Room entity storing a user bookmark within an EPUB book. */
@Entity(
    tableName = "Bookmark",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId")],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: Long,
    val chapterIndex: Int,
    val offsetIndex: Int,
    val label: String,
    val createdAtMillis: Long,
) {
    /** Converts this persisted row into a pure domain [BookmarkItem]. */
    fun toDomain(): BookmarkItem =
        BookmarkItem(
            id = id,
            bookId = bookId,
            chapterIndex = chapterIndex.coerceAtLeast(0),
            offsetIndex = offsetIndex.coerceAtLeast(0),
            label = label,
            createdAtMillis = createdAtMillis,
        )
}

/** Room entity storing a user text highlight and optional study note within an EPUB book. */
@Entity(
    tableName = "Highlight",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId")],
)
data class HighlightEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: Long,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val excerpt: String,
    val note: String,
    val color: String,
    val createdAtMillis: Long,
) {
    /** Converts this persisted row into a pure domain [HighlightItem] using non-throwing decoding. */
    fun toDomain(): HighlightItem =
        HighlightItem(
            id = id,
            bookId = bookId,
            chapterIndex = chapterIndex.coerceAtLeast(0),
            paragraphIndex = paragraphIndex.coerceAtLeast(0),
            excerpt = excerpt,
            note = note,
            color = safeEnumValueOf(color, HighlightColor.YELLOW),
            createdAtMillis = createdAtMillis,
        )
}
