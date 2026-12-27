package com.vayunmathur.books.domain

/** Supported offline book and comic archive formats. */
enum class BookFormat {
    EPUB,
    CBZ,
}

/** Filter chips on the main bookshelf. */
enum class LibraryFilter {
    ALL,
    READING,
    FINISHED,
    BOOKS,
    COMICS,
}

/** Bookshelf sort orders. */
enum class LibrarySort {
    RECENT,
    TITLE,
    AUTHOR,
    PROGRESS,
}

/** Bookshelf presentation mode. */
enum class LibraryViewMode {
    GRID,
    LIST,
}

/** Typography font families offered in the EPUB reader. */
enum class ReaderFontFamily {
    SERIF,
    SANS,
    MONOSPACE,
}

/** Visual color themes offered in the EPUB reader. */
enum class ReaderTheme {
    SYSTEM,
    LIGHT,
    SEPIA,
    DARK,
    AMOLED,
}

/** Page layout and navigation directions offered in the CBZ reader. */
enum class ComicReadingMode {
    LTR_PAGE,
    RTL_MANGA,
    VERTICAL_WEBTOON,
}

/** Color swatches available for EPUB highlights. */
enum class HighlightColor(
    val argb: Long,
) {
    YELLOW(0x66FFD54FL),
    GREEN(0x6681C784L),
    BLUE(0x6664B5F6L),
    PINK(0x66F06292L),
    ORANGE(0x66FFB74DL),
}

/** Persisted reader typography, theme, and comic defaults. */
data class ReaderSettings(
    val fontSizeSp: Float = DEFAULT_FONT_SIZE_SP,
    val lineHeightMultiplier: Float = DEFAULT_LINE_HEIGHT,
    val marginHorizontalDp: Int = DEFAULT_MARGIN_DP,
    val fontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    val theme: ReaderTheme = ReaderTheme.SYSTEM,
    val defaultComicMode: ComicReadingMode = ComicReadingMode.LTR_PAGE,
) {
    /** Returns a copy with all numeric bounds clamped to valid ranges. */
    fun normalized(): ReaderSettings =
        copy(
            fontSizeSp = fontSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP),
            lineHeightMultiplier = lineHeightMultiplier.coerceIn(MIN_LINE_HEIGHT, MAX_LINE_HEIGHT),
            marginHorizontalDp = marginHorizontalDp.coerceIn(MIN_MARGIN_DP, MAX_MARGIN_DP),
        )

    /** Bounds and defaults for [ReaderSettings]. */
    companion object {
        const val MIN_FONT_SIZE_SP = 12f
        const val MAX_FONT_SIZE_SP = 32f
        const val DEFAULT_FONT_SIZE_SP = 18f
        const val MIN_LINE_HEIGHT = 1.1f
        const val MAX_LINE_HEIGHT = 2.2f
        const val DEFAULT_LINE_HEIGHT = 1.5f
        const val MIN_MARGIN_DP = 8
        const val MAX_MARGIN_DP = 48
        const val DEFAULT_MARGIN_DP = 20
    }
}

/** Domain model for an imported e-book or comic in the offline library. */
data class BookItem(
    val id: Long,
    val title: String,
    val author: String,
    val format: BookFormat,
    val fileName: String,
    val coverPath: String? = null,
    val chapterCount: Int = 0,
    val pageCount: Int = 0,
    val currentChapter: Int = 0,
    val currentOffset: Int = 0,
    val currentPage: Int = 0,
    val progressFraction: Float = 0f,
    val comicMode: ComicReadingMode = ComicReadingMode.LTR_PAGE,
    val addedAtMillis: Long = 0L,
    val lastOpenedAtMillis: Long = 0L,
    val finished: Boolean = false,
    val fileSizeBytes: Long = 0L,
) {
    /** Progress rounded to 0..100 for display. */
    val progressPercent: Int
        get() = (progressFraction.coerceIn(0f, 1f) * 100f).toInt()
}

/** Domain model for a saved reading bookmark inside an EPUB book. */
data class BookmarkItem(
    val id: Long,
    val bookId: Long,
    val chapterIndex: Int,
    val offsetIndex: Int,
    val label: String,
    val createdAtMillis: Long,
)

/** Domain model for a saved text highlight and optional study note inside an EPUB book. */
data class HighlightItem(
    val id: Long,
    val bookId: Long,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val excerpt: String,
    val note: String,
    val color: HighlightColor,
    val createdAtMillis: Long,
)

/** Single full-text search hit inside an EPUB book. */
data class BookSearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val snippet: String,
    val matchStart: Int,
    val matchEnd: Int,
)

/** Non-throwing enum decoder falling back to [default] on null or unrecognized persisted names. */
inline fun <reified E : Enum<E>> safeEnumValueOf(
    raw: String?,
    default: E,
): E {
    if (raw.isNullOrBlank()) return default
    return enumValues<E>().firstOrNull { it.name == raw } ?: default
}
