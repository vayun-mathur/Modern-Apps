package com.vayunmathur.uniflix.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.uniflixAddonStore by preferencesDataStore(name = "uniflix_addons")

/**
 * Addon selection state. Ordering lives in Room ([AddonEntity.priority]);
 * only the default addon id lives here (null = first enabled wins).
 *
 * This is also the playback-preferences owner: the viewer's chosen subtitle
 * and audio languages persist here so the next stream can default to them.
 */
class AddonPrefs(private val context: Context) {
    val defaultAddonDbId: Flow<Long?> =
        context.uniflixAddonStore.data.map { it[KEY_DEFAULT_ADDON] }

    suspend fun setDefaultAddonDbId(dbId: Long?) {
        context.uniflixAddonStore.edit {
            if (dbId == null) it.remove(KEY_DEFAULT_ADDON) else it[KEY_DEFAULT_ADDON] = dbId
        }
    }

    /** The viewer's saved subtitle language tag, or null for Off by default. */
    val subtitleLanguage: Flow<String?> =
        context.uniflixAddonStore.data.map { it[KEY_SUBTITLE_LANGUAGE] }

    /** The viewer's saved audio language tag, or null for the player default. */
    val audioLanguage: Flow<String?> =
        context.uniflixAddonStore.data.map { it[KEY_AUDIO_LANGUAGE] }

    suspend fun setSubtitleLanguage(language: String?) {
        context.uniflixAddonStore.edit {
            if (language.isNullOrBlank()) it.remove(KEY_SUBTITLE_LANGUAGE) else it[KEY_SUBTITLE_LANGUAGE] = language
        }
    }

    suspend fun setAudioLanguage(language: String?) {
        context.uniflixAddonStore.edit {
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
