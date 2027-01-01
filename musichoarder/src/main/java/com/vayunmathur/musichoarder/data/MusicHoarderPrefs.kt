package com.vayunmathur.musichoarder.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.FolderLayout
import com.vayunmathur.musichoarder.domain.HoarderSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.musicHoarderDataStore by preferencesDataStore(
    name = "musichoarder",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * The app's single preferences owner (`datastore/musichoarder.preferences_pb`), recovering
 * cleanly to documented defaults on file corruption or I/O error.
 */
class MusicHoarderPrefs(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val safeData: Flow<Preferences> =
        appContext.musicHoarderDataStore.data.catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    /** Reactive settings snapshot backing the Settings screen and BulkDownloader. */
    val settings: Flow<HoarderSettings> =
        safeData.map { prefs ->
            HoarderSettings(
                preferredFormat = AudioFormat.fromStored(prefs[PREFERRED_FORMAT]),
                maxConcurrency =
                    (prefs[MAX_CONCURRENCY] ?: HoarderSettings.DEFAULT_CONCURRENCY).coerceIn(
                        HoarderSettings.MIN_CONCURRENCY,
                        HoarderSettings.MAX_CONCURRENCY,
                    ),
                folderLayout = FolderLayout.fromStored(prefs[FOLDER_LAYOUT]),
                embedCoverArt = prefs[EMBED_COVER_ART] ?: true,
                embedLyrics = prefs[EMBED_LYRICS] ?: true,
                skipDuplicates = prefs[SKIP_DUPLICATES] ?: true,
            )
        }

    /** Reads the current [HoarderSettings] snapshot. */
    suspend fun readSettings(): HoarderSettings = settings.first()

    /** Updates preferred output container format (`M4A` or `OPUS`). */
    suspend fun setPreferredFormat(format: AudioFormat) {
        appContext.musicHoarderDataStore.edit { it[PREFERRED_FORMAT] = format.name }
    }

    /** Updates simultaneous track download concurrency (`1..6`). */
    suspend fun setMaxConcurrency(count: Int) {
        val clamped = count.coerceIn(HoarderSettings.MIN_CONCURRENCY, HoarderSettings.MAX_CONCURRENCY)
        appContext.musicHoarderDataStore.edit { it[MAX_CONCURRENCY] = clamped }
    }

    /** Updates the `Music/` folder organization layout. */
    suspend fun setFolderLayout(layout: FolderLayout) {
        appContext.musicHoarderDataStore.edit { it[FOLDER_LAYOUT] = layout.name }
    }

    /** Updates whether hi-res cover art is embedded into downloaded tracks. */
    suspend fun setEmbedCoverArt(enabled: Boolean) {
        appContext.musicHoarderDataStore.edit { it[EMBED_COVER_ART] = enabled }
    }

    /** Updates whether YouTube Music lyrics are fetched and embedded into tracks. */
    suspend fun setEmbedLyrics(enabled: Boolean) {
        appContext.musicHoarderDataStore.edit { it[EMBED_LYRICS] = enabled }
    }

    /** Updates whether already-downloaded tracks are skipped when enqueueing playlists/albums. */
    suspend fun setSkipDuplicates(enabled: Boolean) {
        appContext.musicHoarderDataStore.edit { it[SKIP_DUPLICATES] = enabled }
    }

    /** Preference keys and option lists for [MusicHoarderPrefs]. */
    companion object {
        val CONCURRENCY_OPTIONS: List<Int> = listOf(1, 2, 3, 4, 5, 6)

        private val PREFERRED_FORMAT = stringPreferencesKey("preferred_format")
        private val MAX_CONCURRENCY = intPreferencesKey("max_concurrency")
        private val FOLDER_LAYOUT = stringPreferencesKey("folder_layout")
        private val EMBED_COVER_ART = booleanPreferencesKey("embed_cover_art")
        private val EMBED_LYRICS = booleanPreferencesKey("embed_lyrics")
        private val SKIP_DUPLICATES = booleanPreferencesKey("skip_duplicates")
    }
}
