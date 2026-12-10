package com.vayunmathur.weather.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.ui.SettingsDataStore
import com.vayunmathur.library.util.BackupFormat
import com.vayunmathur.library.util.ZipBackupFormat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.weatherDataStore by preferencesDataStore(
    name = "weather",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * The app's only preferences owner. The settings page binds through
 * this class (as the `ds` of the library settings page and through
 * bindings built from [backgroundRefresh] / [setBackgroundRefresh]);
 * no UI code opens the `weather` DataStore directly. A corrupt file
 * reads as the documented default (background refresh on) instead of
 * crashing, mirroring `NewsPrefs`.
 */
class WeatherPrefs(context: Context) : SettingsDataStore {
    private val appContext = context.applicationContext

    override val backupFormat: BackupFormat
        get() = ZipBackupFormat(
            dbConfigs = weatherDbConfigs(appContext),
            datastoreNames = listOf("weather"),
            dbCodec = SqlCipherDbCodec,
        )

    /** Hourly background forecast refresh; on unless the user turns it off. */
    val backgroundRefresh: Flow<Boolean> =
        appContext.weatherDataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map { it[BACKGROUND_REFRESH] ?: true }

    suspend fun setBackgroundRefresh(enabled: Boolean) {
        appContext.weatherDataStore.edit { it[BACKGROUND_REFRESH] = enabled }
    }

    private companion object {
        val BACKGROUND_REFRESH = booleanPreferencesKey("background_refresh")
    }
}
