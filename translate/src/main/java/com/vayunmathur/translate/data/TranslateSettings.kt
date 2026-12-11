package com.vayunmathur.translate.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.domain.parseRecentLanguages
import com.vayunmathur.translate.domain.pushRecentLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val SETTINGS_TAG = "TranslateSettings"

private val Context.dataStore by preferencesDataStore(
    name = "translate_settings",
    corruptionHandler =
        ReplaceFileCorruptionHandler { e ->
            Log.error(SETTINGS_TAG, "Corrupt translate settings; resetting to defaults", e)
            emptyPreferences()
        },
)

/**
 * Persists the last-used source/target languages so they survive app restarts,
 * plus a short most-recently-used list per direction for the language picker.
 * Recents are comma-joined strings rather than string sets because sets
 * don't keep insertion order.
 */
class TranslateSettings(
    private val context: Context,
) {
    private val sourceKey = stringPreferencesKey("source_lang")
    private val targetKey = stringPreferencesKey("target_lang")
    private val recentSourceKey = stringPreferencesKey("recent_source_langs")
    private val recentTargetKey = stringPreferencesKey("recent_target_langs")

    // Recovers from transient IO errors (and ReplaceFileCorruptionHandler resets
    // corrupt files on disk) so startup reads never crash into a boot loop.
    private fun prefs(): Flow<Preferences> =
        context.dataStore.data.catch { e ->
            if (e is IOException) {
                Log.error(SETTINGS_TAG, "Failed to read translate settings; using defaults", e)
                emit(emptyPreferences())
            } else {
                throw e
            }
        }

    suspend fun source(): String =
        prefs().map { it[sourceKey] }.first()?.takeIf { it.isNotBlank() } ?: Languages.AUTO.code

    suspend fun target(): String =
        prefs()
            .map { it[targetKey] }
            .first()
            ?.takeIf { it.isNotBlank() && it != Languages.AUTO.code }
            ?: DEFAULT_TARGET

    suspend fun setSource(code: String) {
        editSafely { it[sourceKey] = code }
    }

    suspend fun setTarget(code: String) {
        if (code == Languages.AUTO.code) return
        editSafely { it[targetKey] = code }
    }

    suspend fun recentSources(): List<String> = prefs().map { parseRecentLanguages(it[recentSourceKey]) }.first()

    suspend fun recentTargets(): List<String> = prefs().map { parseRecentLanguages(it[recentTargetKey]) }.first()

    suspend fun pushRecentSource(code: String) {
        editSafely { prefs ->
            val updated = pushRecentLanguage(parseRecentLanguages(prefs[recentSourceKey]), code)
            prefs[recentSourceKey] = updated.joinToString(",")
        }
    }

    suspend fun pushRecentTarget(code: String) {
        editSafely { prefs ->
            val updated = pushRecentLanguage(parseRecentLanguages(prefs[recentTargetKey]), code)
            prefs[recentTargetKey] = updated.joinToString(",")
        }
    }

    // Best-effort persistence: IO errors are logged rather than crashing a
    // language pick, while CancellationException always propagates.
    private suspend inline fun editSafely(crossinline transform: (MutablePreferences) -> Unit) {
        try {
            context.dataStore.edit { transform(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(SETTINGS_TAG, "Failed to persist translate settings", e)
        }
    }

    /** Defaults for [TranslateSettings]. */
    companion object {
        private const val DEFAULT_TARGET = "es"
    }
}
