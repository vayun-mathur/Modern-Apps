package com.vayunmathur.recipes.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Persisted metadata describing the currently installed offline `.marecipes` archive. */
data class ArchiveInstallInfo(
    val version: String = "",
    val sha256: String = "",
    val recipeCount: Long = 0L,
    val installedAtMillis: Long = 0L,
) {
    val isInstalled: Boolean get() = version.isNotBlank() && recipeCount > 0L
}

private val Context.recipesDataStore by preferencesDataStore(
    name = "recipes_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Single preferences owner for `:recipes`. Recovers from DataStore corruption with empty
 * defaults so startup never crashes on corrupt preference bytes.
 */
class RecipesPrefs(
    context: Context,
) {
    private val appContext = context.applicationContext

    val archiveInfo: Flow<ArchiveInstallInfo> =
        appContext.recipesDataStore.data
            .catch { err ->
                if (err is IOException) emit(emptyPreferences()) else throw err
            }.map { p ->
                ArchiveInstallInfo(
                    version = p[KEY_ARCHIVE_VERSION].orEmpty(),
                    sha256 = p[KEY_ARCHIVE_SHA256].orEmpty(),
                    recipeCount = p[KEY_ARCHIVE_COUNT] ?: 0L,
                    installedAtMillis = p[KEY_ARCHIVE_INSTALLED_AT] ?: 0L,
                )
            }

    suspend fun saveArchiveInfo(info: ArchiveInstallInfo) {
        appContext.recipesDataStore.edit { prefs ->
            prefs[KEY_ARCHIVE_VERSION] = info.version
            prefs[KEY_ARCHIVE_SHA256] = info.sha256
            prefs[KEY_ARCHIVE_COUNT] = info.recipeCount
            prefs[KEY_ARCHIVE_INSTALLED_AT] = info.installedAtMillis
        }
    }

    suspend fun clearArchiveInfo() {
        appContext.recipesDataStore.edit { prefs ->
            prefs.remove(KEY_ARCHIVE_VERSION)
            prefs.remove(KEY_ARCHIVE_SHA256)
            prefs.remove(KEY_ARCHIVE_COUNT)
            prefs.remove(KEY_ARCHIVE_INSTALLED_AT)
        }
    }

    /** DataStore keys owned by [RecipesPrefs]. */
    companion object {
        private val KEY_ARCHIVE_VERSION = stringPreferencesKey("archive_version")
        private val KEY_ARCHIVE_SHA256 = stringPreferencesKey("archive_sha256")
        private val KEY_ARCHIVE_COUNT = longPreferencesKey("archive_recipe_count")
        private val KEY_ARCHIVE_INSTALLED_AT = longPreferencesKey("archive_installed_at")
    }
}
