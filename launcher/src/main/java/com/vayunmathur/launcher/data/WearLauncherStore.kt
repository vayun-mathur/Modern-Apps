package com.vayunmathur.launcher.data

import android.content.Context
import com.vayunmathur.launcher.domain.RecentLaunch
import com.vayunmathur.launcher.domain.WearAppViewMode
import com.vayunmathur.library.wearlink.launcher.WearFavoritesSnapshot
import com.vayunmathur.library.wearlink.launcher.WearLauncherWatchState
import com.vayunmathur.library.wearlink.launcher.WearLauncherProtocol
import com.vayunmathur.launcher.domain.recordRecentLaunch
import com.vayunmathur.launcher.sync.WearLinkBridge
import com.vayunmathur.library.log.Log
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * The watch's local truth: the last favorites snapshot from the phone plus
 * watch-local recents, persisted as JSON so the launcher renders offline.
 */
class WearLauncherStore private constructor(private val context: Context) {
    companion object {
        private const val TAG = "WearLauncherStore"

        @Volatile private var instance: WearLauncherStore? = null

        fun get(context: Context): WearLauncherStore = instance ?: synchronized(this) {
            instance ?: WearLauncherStore(context.applicationContext).also { instance = it }
        }
    }

    private val snapshotFile = File(context.filesDir, "wear-launcher-favorites.json")
    private val recentsFile = File(context.filesDir, "wear-launcher-recents.json")
    private val prefsFile = File(context.filesDir, "wear-launcher-prefs.json")

    private val _snapshot = MutableStateFlow(loadSnapshot())
    val snapshot: StateFlow<WearFavoritesSnapshot> = _snapshot.asStateFlow()

    private val _recents = MutableStateFlow(loadRecents())
    val recents: StateFlow<List<RecentLaunch>> = _recents.asStateFlow()

    private val _prefs = MutableStateFlow(loadPrefs())
    val prefs: StateFlow<WearLauncherPrefs> = _prefs.asStateFlow()

    /** Launcher-owned App view override; null follows the stock global. */
    fun setAppViewMode(mode: WearAppViewMode?) {
        persistPrefs(_prefs.value.copy(appViewMode = mode?.name))
    }

    fun setThemedIcons(enabled: Boolean) {
        persistPrefs(_prefs.value.copy(themedIcons = enabled))
    }

    private fun persistPrefs(prefs: WearLauncherPrefs) {
        _prefs.value = prefs
        runCatching { prefsFile.writeText(WearLauncherProtocol.json.encodeToString(prefs)) }
            .onFailure { Log.status(TAG, "persist prefs failed: ${it.message}") }
    }

    fun setSnapshot(snapshot: WearFavoritesSnapshot, installedCount: Int) {
        _snapshot.value = snapshot
        runCatching { snapshotFile.writeText(WearLauncherProtocol.json.encodeToString(snapshot)) }
            .onFailure { Log.status(TAG, "persist favorites failed: ${it.message}") }
        publishWatchState(installedCount)
    }

    fun recordLaunch(packageName: String) {
        val updated = recordRecentLaunch(_recents.value, packageName, System.currentTimeMillis())
        _recents.value = updated
        runCatching { recentsFile.writeText(WearLauncherProtocol.json.encodeToString(updated)) }
            .onFailure { Log.status(TAG, "persist recents failed: ${it.message}") }
    }

    fun publishWatchState(installedCount: Int = 0) {
        WearLinkBridge.publishWatchState(context, _snapshot.value, installedCount)
    }

    private fun loadSnapshot(): WearFavoritesSnapshot = runCatching {
        WearLauncherProtocol.json.decodeFromString<WearFavoritesSnapshot>(snapshotFile.readText())
    }.getOrDefault(WearFavoritesSnapshot())

    private fun loadRecents(): List<RecentLaunch> = runCatching {
        WearLauncherProtocol.json.decodeFromString<List<RecentLaunch>>(recentsFile.readText())
    }.getOrDefault(emptyList())

    private fun loadPrefs(): WearLauncherPrefs = runCatching {
        WearLauncherProtocol.json.decodeFromString<WearLauncherPrefs>(prefsFile.readText())
    }.getOrDefault(WearLauncherPrefs())
}

/** Watch-launcher preferences owned by this launcher (stock's are sysui-owned). */
@Serializable
data class WearLauncherPrefs(
    /** Persisted [WearAppViewMode] name, or null to follow the stock global. */
    val appViewMode: String? = null,
    val themedIcons: Boolean = false,
) {
    fun appViewOverride(): WearAppViewMode? = WearAppViewMode.fromValue(appViewMode)
}
