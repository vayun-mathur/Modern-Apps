package com.vayunmathur.uniflix.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import java.util.WeakHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private const val STORE_NAME = "uniflix_addons"

/**
 * Per-application-context DataStore cache: on Android there is one Application
 * per process so this is a single instance; under Robolectric each test gets a
 * fresh Application and filesDir instead of reusing a store whose temp dir was
 * deleted by a prior test.
 */
private val storeLock = Any()
private val storesByApp = WeakHashMap<Context, DataStore<Preferences>>()

private fun addonDataStore(context: Context): DataStore<Preferences> {
    val appContext = context.applicationContext ?: context
    return synchronized(storeLock) {
        storesByApp.getOrPut(appContext) {
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { appContext.preferencesDataStoreFile(STORE_NAME) },
            )
        }
    }
}

/**
 * Addon selection state. Ordering lives in Room ([AddonEntity.priority]);
 * only the default addon id lives here (null = first enabled wins).
 *
 * This is also the playback-preferences owner: the viewer's chosen subtitle
 * and audio languages persist here so the next stream can default to them.
 * Recovers from a corrupt store file by falling back to empty defaults.
 */
class AddonPrefs(context: Context) {
    private val store: DataStore<Preferences> = addonDataStore(context)

    val defaultAddonDbId: Flow<Long?> =
        store.data.map { it[KEY_DEFAULT_ADDON] }

    suspend fun setDefaultAddonDbId(dbId: Long?) {
        store.edit {
            if (dbId == null) it.remove(KEY_DEFAULT_ADDON) else it[KEY_DEFAULT_ADDON] = dbId
        }
    }

    /** The viewer's saved subtitle language tag, or null for Off by default. */
    val subtitleLanguage: Flow<String?> =
        store.data.map { it[KEY_SUBTITLE_LANGUAGE] }

    /** The viewer's saved audio language tag, or null for the player default. */
    val audioLanguage: Flow<String?> =
        store.data.map { it[KEY_AUDIO_LANGUAGE] }

    suspend fun setSubtitleLanguage(language: String?) {
        store.edit {
            if (language.isNullOrBlank()) it.remove(KEY_SUBTITLE_LANGUAGE) else it[KEY_SUBTITLE_LANGUAGE] = language
        }
    }

    suspend fun setAudioLanguage(language: String?) {
        store.edit {
            if (language.isNullOrBlank()) it.remove(KEY_AUDIO_LANGUAGE) else it[KEY_AUDIO_LANGUAGE] = language
        }
    }

    /** Shared constants and helpers for AddonPrefs. */
    companion object {
        private val KEY_DEFAULT_ADDON = longPreferencesKey("default_addon_db_id")
        private val KEY_SUBTITLE_LANGUAGE = stringPreferencesKey("subtitle_language")
        private val KEY_AUDIO_LANGUAGE = stringPreferencesKey("audio_language")
    }
}
