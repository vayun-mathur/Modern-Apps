package com.vayunmathur.books.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.LibrarySort
import com.vayunmathur.books.domain.LibraryViewMode
import com.vayunmathur.books.domain.ReaderFontFamily
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.domain.ReaderTheme
import com.vayunmathur.books.domain.safeEnumValueOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Snapshot of bookshelf presentation preferences. */
data class LibraryDisplayPrefs(
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val sort: LibrarySort = LibrarySort.RECENT,
)

private val Context.booksDataStore by preferencesDataStore(
    name = "books_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Single DataStore preferences owner for `:books`.
 *
 * Persists reader typography, color theme, default comic mode, and bookshelf view/sort choices,
 * recovering automatically with documented defaults on file corruption or I/O errors.
 */
class BooksPrefs(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val safeData =
        appContext.booksDataStore.data.catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }

    /** Live stream of normalized [ReaderSettings]. */
    val readerSettings: Flow<ReaderSettings> =
        safeData.map { p ->
            ReaderSettings(
                fontSizeSp = p[KEY_FONT_SIZE] ?: ReaderSettings.DEFAULT_FONT_SIZE_SP,
                lineHeightMultiplier = p[KEY_LINE_HEIGHT] ?: ReaderSettings.DEFAULT_LINE_HEIGHT,
                marginHorizontalDp = p[KEY_MARGIN_DP] ?: ReaderSettings.DEFAULT_MARGIN_DP,
                fontFamily = safeEnumValueOf(p[KEY_FONT_FAMILY], ReaderFontFamily.SERIF),
                theme = safeEnumValueOf(p[KEY_THEME], ReaderTheme.SYSTEM),
                defaultComicMode = safeEnumValueOf(p[KEY_DEFAULT_COMIC_MODE], ComicReadingMode.LTR_PAGE),
            ).normalized()
        }

    /** Live stream of bookshelf view mode and sort order. */
    val libraryDisplay: Flow<LibraryDisplayPrefs> =
        safeData.map { p ->
            LibraryDisplayPrefs(
                viewMode = safeEnumValueOf(p[KEY_VIEW_MODE], LibraryViewMode.GRID),
                sort = safeEnumValueOf(p[KEY_SORT], LibrarySort.RECENT),
            )
        }

    /** Saves normalized [ReaderSettings]. */
    suspend fun updateReaderSettings(settings: ReaderSettings) {
        val clamped = settings.normalized()
        appContext.booksDataStore.edit { p ->
            p[KEY_FONT_SIZE] = clamped.fontSizeSp
            p[KEY_LINE_HEIGHT] = clamped.lineHeightMultiplier
            p[KEY_MARGIN_DP] = clamped.marginHorizontalDp
            p[KEY_FONT_FAMILY] = clamped.fontFamily.name
            p[KEY_THEME] = clamped.theme.name
            p[KEY_DEFAULT_COMIC_MODE] = clamped.defaultComicMode.name
        }
    }

    /** Saves the bookshelf grid/list mode. */
    suspend fun setViewMode(mode: LibraryViewMode) {
        appContext.booksDataStore.edit { it[KEY_VIEW_MODE] = mode.name }
    }

    /** Saves the bookshelf sort order. */
    suspend fun setSort(sort: LibrarySort) {
        appContext.booksDataStore.edit { it[KEY_SORT] = sort.name }
    }

    /** DataStore preference keys for [BooksPrefs]. */
    companion object {
        private val KEY_FONT_SIZE = floatPreferencesKey("reader_font_size_sp")
        private val KEY_LINE_HEIGHT = floatPreferencesKey("reader_line_height")
        private val KEY_MARGIN_DP = intPreferencesKey("reader_margin_dp")
        private val KEY_FONT_FAMILY = stringPreferencesKey("reader_font_family")
        private val KEY_THEME = stringPreferencesKey("reader_theme")
        private val KEY_DEFAULT_COMIC_MODE = stringPreferencesKey("default_comic_mode")
        private val KEY_VIEW_MODE = stringPreferencesKey("library_view_mode")
        private val KEY_SORT = stringPreferencesKey("library_sort")
    }
}
