package com.vayunmathur.launcher.data

import android.content.Context
import com.vayunmathur.launcher.domain.RecentLaunch
import com.vayunmathur.launcher.domain.WearAppViewMode
import com.vayunmathur.launcher.domain.recordRecentLaunch
import com.vayunmathur.launcher.platform.InstalledApps
import com.vayunmathur.launcher.sync.WearLinkBridge
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.launcher.WearFavoritesSnapshot
import com.vayunmathur.library.wearlink.launcher.WearLauncherProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * The watch's local truth: the last favorites snapshot from the phone plus
 * watch-local recents and preferences, persisted atomically off the Main
 * thread so the launcher renders offline without blocking the UI thread or
 * risking truncated JSON files.
 */
class WearLauncherStore internal constructor(
    private val context: Context,
    filesDir: File = context.filesDir,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val publishState: (WearFavoritesSnapshot, Int) -> Unit = { snapshot, count ->
        WearLinkBridge.publishWatchState(context, snapshot, count)
    },
    private val installedCountLoader: () -> Int = { InstalledApps.load(context).size },
    private val readDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Singleton accessor and log tag for [WearLauncherStore]. */
    companion object {
        private const val TAG = "WearLauncherStore"

        @Volatile private var instance: WearLauncherStore? = null

        fun get(context: Context): WearLauncherStore = instance ?: synchronized(this) {
            instance ?: WearLauncherStore(context.applicationContext).also { instance = it }
        }
    }

    private val stateLock = Any()
    private val snapshotFileLock = Any()
    private val recentsFileLock = Any()
    private val prefsFileLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val snapshotFile = File(filesDir, "wear-launcher-favorites.json")
    private val recentsFile = File(filesDir, "wear-launcher-recents.json")
    private val prefsFile = File(filesDir, "wear-launcher-prefs.json")

    private val _snapshot = MutableStateFlow(WearFavoritesSnapshot())
    val snapshot: StateFlow<WearFavoritesSnapshot> = _snapshot.asStateFlow()

    private val _recents = MutableStateFlow<List<RecentLaunch>>(emptyList())
    val recents: StateFlow<List<RecentLaunch>> = _recents.asStateFlow()

    private val _prefs = MutableStateFlow(WearLauncherPrefs())
    val prefs: StateFlow<WearLauncherPrefs> = _prefs.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /** True once initial disk hydration of watch favorites, recents, and preferences completes. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private var snapshotMutated = false
    private var recentsMutated = false
    private var prefsMutated = false
    private val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            try {
                val (diskSnapshot, diskRecents, diskPrefs) = coroutineScope {
                    val snapshotDeferred = async(readDispatcher) { loadSnapshot() }
                    val recentsDeferred = async(readDispatcher) { loadRecents() }
                    val prefsDeferred = async(readDispatcher) { loadPrefs() }
                    Triple(snapshotDeferred.await(), recentsDeferred.await(), prefsDeferred.await())
                }
                synchronized(stateLock) {
                    if (shouldApplyDiskSnapshot(diskSnapshot, _snapshot.value)) {
                        _snapshot.value = diskSnapshot
                    }
                    if (!recentsMutated) _recents.value = diskRecents
                    if (!prefsMutated) _prefs.value = diskPrefs
                }
            } finally {
                _hasLoaded.value = true
                loaded.complete(Unit)
            }
        }
    }

    /** Suspends until initial disk hydration has finished. */
    suspend fun awaitLoaded() {
        loaded.await()
    }

    /** Launcher-owned App view override; null follows the stock global. */
    fun setAppViewMode(mode: WearAppViewMode?) {
        updatePrefs { it.copy(appViewMode = mode?.name) }
    }

    fun setThemedIcons(enabled: Boolean) {
        updatePrefs { it.copy(themedIcons = enabled) }
    }

    private fun updatePrefs(transform: (WearLauncherPrefs) -> WearLauncherPrefs) {
        synchronized(stateLock) {
            _prefs.value = transform(_prefs.value)
            prefsMutated = true
        }
        persistOffMain(prefsFile, prefsFileLock) { WearLauncherProtocol.json.encodeToString(_prefs.value) }
    }

    /**
     * Applies [snapshot] if its `generatedAtMillis` is not older than the
     * currently stored snapshot, persists it atomically off the Main thread,
     * and publishes watch state with [installedCount]. Returns true if applied.
     */
    fun setSnapshot(snapshot: WearFavoritesSnapshot, installedCount: Int): Boolean {
        val accepted = synchronized(stateLock) {
            if (snapshot.generatedAtMillis < _snapshot.value.generatedAtMillis) {
                false
            } else {
                _snapshot.value = snapshot
                snapshotMutated = true
                true
            }
        }
        if (!accepted) return false
        persistOffMain(snapshotFile, snapshotFileLock) { WearLauncherProtocol.json.encodeToString(_snapshot.value) }
        publishWatchState(installedCount)
        return true
    }

    fun recordLaunch(packageName: String) {
        synchronized(stateLock) {
            _recents.value = recordRecentLaunch(_recents.value, packageName, System.currentTimeMillis())
            recentsMutated = true
        }
        persistOffMain(recentsFile, recentsFileLock) { WearLauncherProtocol.json.encodeToString(_recents.value) }
    }

    fun publishWatchState(installedCount: Int? = null) {
        if (installedCount != null) {
            publishState(_snapshot.value, installedCount)
        } else {
            scope.launch {
                awaitLoaded()
                publishState(_snapshot.value, installedCountLoader())
            }
        }
    }

    private fun persistOffMain(file: File, lock: Any, encode: () -> String) {
        scope.launch {
            val payload = synchronized(stateLock) { encode() }
            val written = synchronized(lock) { AtomicJsonFile.writeTextAtomic(file, payload) }
            if (!written) Log.status(TAG, "persist ${file.name} failed")
        }
    }

    internal suspend fun awaitPendingWrites() {
        val barrier = CompletableDeferred<Unit>()
        scope.launch { barrier.complete(Unit) }
        barrier.await()
    }

    private fun shouldApplyDiskSnapshot(
        diskSnapshot: WearFavoritesSnapshot,
        current: WearFavoritesSnapshot,
    ): Boolean {
        if (diskSnapshot.generatedAtMillis > current.generatedAtMillis) return true
        val initialEmpty = !snapshotMutated && current.generatedAtMillis == 0L
        return initialEmpty && diskSnapshot.favorites.isNotEmpty()
    }

    private fun loadSnapshot(): WearFavoritesSnapshot = synchronized(snapshotFileLock) {
        if (!snapshotFile.exists()) return@synchronized WearFavoritesSnapshot()
        runCatching {
            WearLauncherProtocol.json.decodeFromString<WearFavoritesSnapshot>(snapshotFile.readText())
        }.onFailure { error ->
            Log.status(TAG, "corrupt ${snapshotFile.name}; falling back to defaults: ${error.message}")
        }.getOrDefault(WearFavoritesSnapshot())
    }

    private fun loadRecents(): List<RecentLaunch> = synchronized(recentsFileLock) {
        if (!recentsFile.exists()) return@synchronized emptyList()
        runCatching {
            WearLauncherProtocol.json.decodeFromString<List<RecentLaunch>>(recentsFile.readText())
        }.onFailure { error ->
            Log.status(TAG, "corrupt ${recentsFile.name}; falling back to defaults: ${error.message}")
        }.getOrDefault(emptyList())
    }

    private fun loadPrefs(): WearLauncherPrefs = synchronized(prefsFileLock) {
        if (!prefsFile.exists()) return@synchronized WearLauncherPrefs()
        runCatching {
            WearLauncherProtocol.json.decodeFromString<WearLauncherPrefs>(prefsFile.readText())
        }.onFailure { error ->
            Log.status(TAG, "corrupt ${prefsFile.name}; falling back to defaults: ${error.message}")
        }.getOrDefault(WearLauncherPrefs())
    }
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
