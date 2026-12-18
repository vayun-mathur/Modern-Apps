package com.vayunmathur.launcher.platform

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.launcher.data.TvPrefs
import com.vayunmathur.launcher.data.TvSettings
import com.vayunmathur.launcher.domain.TvRowOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Injectable data sources for [TvHomeViewModel] startup and tile-art decoding. */
internal data class TvHomeSources(
    val prefs: TvPrefs,
    val artCache: TvArtCache,
    val loadSettings: suspend () -> TvSettings = { prefs.settings.first() },
    val loadInstalledApps: suspend () -> List<TvAppEntry>,
    val loadInputs: suspend () -> List<TvHdmiInput>,
    val loadTileArt: suspend (String, TvAppEntry) -> TvTile,
    val checkSettingsAvailable: () -> Boolean,
)

private fun defaultTvHomeSources(app: Application): TvHomeSources {
    val prefs = TvPrefs(app)
    val artCache = TvArtCache(app)
    return TvHomeSources(
        prefs = prefs,
        artCache = artCache,
        loadInstalledApps = { TvApps.installed(app, app.packageName) },
        loadInputs = { TvInputs.list(app, TvRowOrder.maxHdmiSlots()) },
        loadTileArt = { pkg, entry -> loadSingleTvTile(app, artCache, pkg, entry) },
        checkSettingsAvailable = { TvSystemSettings.canOpen(app.packageManager) },
    )
}

/**
 * Owns the row order, the app list, the HDMI inputs and the edit-menu state.
 *
 * Banner/icon drawables are loaded off-main and cached per process in [TvArtCache], so a
 * package-change rebuild does not re-rasterise art the grid already holds. On cold load the
 * grid publishes immediately with cached or placeholder art while missing banners decode
 * progressively in the background.
 */
class TvHomeViewModel internal constructor(
    app: Application,
    private val sources: TvHomeSources,
) : AndroidViewModel(app) {

    constructor(app: Application) : this(app, defaultTvHomeSources(app))

    private val prefs = sources.prefs
    private val artCache = sources.artCache
    /** Serializes rebuilds: package broadcasts burst, and last-writer must win. */
    private val refreshMutex = Mutex()
    /** Background cold-load art decoder; cancelled when superseded or cleared. */
    private var artLoadJob: Job? = null
    /**
     * The last order known persisted in DataStore. Moves only persist on drop, so while a
     * tile is held (or after arming) the screen order is newer; cancel/disarm restores from
     * here quietly instead of paying for a full reload flash.
     */
    private var lastPersistedOrder: List<String> = emptyList()

    private val _home = MutableStateFlow(TvHomeState())
    val home: StateFlow<TvHomeState> = _home

    private val _hasLoaded = MutableStateFlow(false)

    /** True once the initial TV apps, HDMI inputs, and DataStore order load has completed. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val packagesChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // The changed package's cached art predates this broadcast: drop it before the
            // rebuild re-reads it, or an update install keeps showing the old banner/icon
            // for as long as this process lives. PACKAGE_REPLACED is the update signal;
            // ADDED/REMOVED/CHANGED alone do not cover it.
            intent.data?.schemeSpecificPart?.let { artCache.drop(it) }
            refreshApps()
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(app, packagesChanged, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        refreshApps()
    }

    override fun onCleared() {
        artLoadJob?.cancel()
        artLoadJob = null
        runCatching { getApplication<Application>().unregisterReceiver(packagesChanged) }
    }

    /** Rebuilds the grid: re-query prefs + apps + inputs in parallel, re-merge with saved order. */
    fun refreshApps() {
        viewModelScope.launch {
            refreshMutex.withLock {
                // Don't clobber an in-progress move: the order on screen is newer than
                // DataStore until finishMove persists it.
                if (_home.value.movingKey != null) return@withLock
                artLoadJob?.cancel()
                artLoadJob = null
                // Only the cold load shows `loading`: MainActivity calls this on every
                // onResume, and setting loading with tiles already on screen uncomposes
                // the bottom row (layout jump) and re-emits a fresh tile list that
                // recomposes the whole grid and re-requests first-tile focus on every
                // HOME return.
                val coldLoad = !_hasLoaded.value
                if (coldLoad) _home.value = _home.value.copy(loading = true)
                val snapshot = fetchTvRefreshSnapshot(sources)
                val row = TvRowOrder.mergeOrder(
                    snapshot.settings.appOrder,
                    snapshot.entries.map { it.packageName },
                )
                val byPkg = snapshot.entries.associateBy { it.packageName }
                val hasStore = byPkg.containsKey(APP_STORE) && APP_STORE !in row
                lastPersistedOrder = row

                if (coldLoad) {
                    val initialTiles = buildPlaceholderTvTiles(artCache, row, byPkg)
                    publishTvState(snapshot, initialTiles, hasStore, coldLoad = true)
                    _hasLoaded.value = true
                    decodeMissingTileArt(row, byPkg)
                } else {
                    val tiles = loadTvTiles(sources, row, byPkg)
                    publishTvState(snapshot, tiles, hasStore, coldLoad = false)
                }
            }
        }
    }

    private fun publishTvState(
        snapshot: TvRefreshSnapshot,
        tiles: List<TvTile>,
        hasStore: Boolean,
        coldLoad: Boolean,
    ) {
        _home.update { current ->
            if (current.movingKey != null) return@update current
            val unchanged = !coldLoad && hasSameTvContent(current, tiles, snapshot.inputs, hasStore)
            val installedSorted = snapshot.entries.sortedBy { it.label.lowercase() }
            if (unchanged) {
                current.copy(
                    loading = false,
                    lastFocusedPackage = snapshot.settings.lastFocusedPackage,
                    systemSettingsAvailable = snapshot.settingsAvailable,
                    allInstalledApps = installedSorted,
                )
            } else {
                current.copy(
                    rowApps = tiles,
                    showAppStore = hasStore,
                    hdmiInputs = snapshot.inputs,
                    loading = false,
                    lastFocusedPackage = snapshot.settings.lastFocusedPackage,
                    systemSettingsAvailable = snapshot.settingsAvailable,
                    allInstalledApps = installedSorted,
                )
            }
        }
    }

    private fun decodeMissingTileArt(
        row: List<String>,
        byPkg: Map<String, TvAppEntry>,
    ) {
        val missing = row.mapNotNull { pkg ->
            val entry = byPkg[pkg] ?: return@mapNotNull null
            if (artCache.peekEntry(pkg)?.complete == true) null else pkg to entry
        }
        if (missing.isEmpty()) return
        artLoadJob = viewModelScope.launch(Dispatchers.IO) {
            coroutineScope {
                for ((pkg, entry) in missing) {
                    launch {
                        val decoded = sources.loadTileArt(pkg, entry)
                        applyDecodedTile(decoded)
                    }
                }
            }
        }
    }

    private fun applyDecodedTile(updated: TvTile) {
        _home.update { current ->
            if (current.movingKey != null) return@update current
            val index = current.rowApps.indexOfFirst { it.packageName == updated.packageName }
            if (index < 0) return@update current
            if (current.rowApps[index] == updated) return@update current
            val nextRow = current.rowApps.toMutableList().apply { this[index] = updated }
            current.copy(rowApps = nextRow)
        }
    }

    // --- open ---

    fun openTile(pkg: String) {
        val context = getApplication<Application>()
        val intent = TvApps.launchIntent(context.packageManager, pkg) ?: run {
            AppMessages.show("Could not open that app")
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { error ->
            Log.status(TAG, "openTile failed for $pkg: ${error.message}")
            AppMessages.show("Could not open that app")
        }
    }

    fun openAppStore() = openTile(APP_STORE)

    fun openInput(inputId: String) {
        TvInputs.open(getApplication(), inputId)
    }

    /** Records focus for the next HOME landing; a no-op repeat writes nothing. */
    fun noteFocus(pkg: String) {
        if (_home.value.lastFocusedPackage == pkg) return
        _home.value = _home.value.copy(lastFocusedPackage = pkg)
        viewModelScope.launch(Dispatchers.IO) { prefs.saveLastFocused(pkg) }
    }

    /** Opens the TV's system settings; the launcher has no settings screen of its own. */
    fun openSettings() {
        val context = getApplication<Application>()
        val intent = TvSystemSettings.intent(context.packageManager)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { error ->
            Log.status(TAG, "openSettings failed: ${error.message}")
            AppMessages.show("Could not open settings")
        }
    }

    fun openNetworkSettings() {
        val context = getApplication<Application>()
        for (action in listOf(
            Settings.ACTION_WIFI_SETTINGS,
            Settings.ACTION_WIRELESS_SETTINGS,
            Settings.ACTION_SETTINGS,
        )) {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        Log.status(TAG, "openNetworkSettings failed: no settings intent resolved")
        AppMessages.show("Could not open network settings")
    }

    // --- TV search ---

    fun openSearch() {
        _home.update { current ->
            current.copy(
                showSearch = true,
                searchQuery = "",
                editingKey = null,
                movingKey = null,
                showAddMenu = false,
            )
        }
    }

    fun closeSearch() {
        _home.update { current -> current.copy(showSearch = false, searchQuery = "") }
    }

    fun updateSearchQuery(query: String) {
        _home.update { current -> current.copy(searchQuery = query) }
    }

    fun openSearchResult(pkg: String) {
        closeSearch()
        openTile(pkg)
    }

    // --- edit mode ---

    fun openEditMenu(pkg: String) {
        _home.value = _home.value.copy(editingKey = pkg, movingKey = null)
    }

    fun closeEditMenu() {
        _home.value = _home.value.copy(
            editingKey = null,
            movingKey = null,
            addCandidates = emptyList(),
            addReplacesIndex = -1,
            showAddMenu = false,
        )
    }

    fun startMove(pkg: String) {
        // Picking up keeps reorder mode armed: dropping returns to ARMED so several apps can
        // be arranged without re-arming each time. Only the toggle or Back disarms.
        _home.value = _home.value.copy(editingKey = null, movingKey = pkg, reorderArmed = true)
    }

    /** Arms reorder mode: OK on a main-row tile picks it up, arrows move it. */
    fun toggleReorder() {
        val armed = !_home.value.reorderArmed
        if (!armed && _home.value.movingKey != null) {
            // Disarming mid-hold drops the hold: restore the last persisted order quietly.
            _home.value = _home.value.copy(
                reorderArmed = false,
                editingKey = null,
                movingKey = null,
                rowApps = reorderTiles(_home.value.rowApps, lastPersistedOrder),
            )
        } else {
            _home.value = _home.value.copy(reorderArmed = armed, editingKey = null)
        }
        // No refreshApps(): the on-screen order is already correct, and a reload would flash
        // loading + steal focus.
    }

    /** Disarms reorder mode (Back while armed but not holding). Never reloads. */
    fun disarmReorder() {
        if (_home.value.movingKey != null) {
            cancelMove()
            return
        }
        _home.value = _home.value.copy(reorderArmed = false, editingKey = null)
    }

    /**
     * The main-row OK press: in reorder mode it picks up / drops the tile; otherwise it
     * opens the app. This is the single pick-up/drop path — there is no long-press.
     */
    fun pressTile(pkg: String) {
        val state = _home.value
        when {
            state.movingKey == pkg -> finishMove()
            state.movingKey != null -> return
            state.reorderArmed -> startMove(pkg)
            else -> openTile(pkg)
        }
    }

    /** Drops the held tile: persists the on-screen order, stays armed for the next move. */
    fun finishMove() {
        viewModelScope.launch {
            refreshMutex.withLock {
                val order = _home.value.rowApps.map { it.packageName }
                withContext(Dispatchers.IO) { prefs.saveOrder(order) }
                lastPersistedOrder = order
                _home.value = _home.value.copy(movingKey = null)
            }
        }
    }

    /**
     * Exits move mode without persisting (Back while moving): restores the last persisted
     * order in memory, stays armed, no loading flash.
     */
    fun cancelMove() {
        _home.value = _home.value.copy(
            movingKey = null,
            rowApps = reorderTiles(_home.value.rowApps, lastPersistedOrder),
        )
    }

    fun moveKey(pkg: String, step: Int) {
        // Guard against stale closures: only the tile actually being moved may move.
        if (_home.value.movingKey != pkg) return
        val order = _home.value.rowApps.map { it.packageName }.toMutableList()
        val from = order.indexOf(pkg)
        if (from < 0) return
        val to = (from + step).coerceIn(0, order.size - 1)
        if (to == from) return
        val moved = TvRowOrder.move(order, from, to)
        _home.value = _home.value.copy(
            rowApps = reorderTiles(_home.value.rowApps, moved),
        )
    }

    fun removeTile(pkg: String) {
        val kept = _home.value.rowApps.map { it.packageName }.filter { it != pkg }
        lastPersistedOrder = kept
        _home.value = _home.value.copy(
            rowApps = _home.value.rowApps.filter { it.packageName != pkg },
            showAppStore = if (pkg == APP_STORE) true else _home.value.showAppStore,
        )
        closeEditMenu()
        viewModelScope.launch {
            refreshMutex.withLock {
                val orderToSave = _home.value.rowApps.map { it.packageName }
                withContext(Dispatchers.IO) { prefs.saveOrder(orderToSave) }
                lastPersistedOrder = orderToSave
            }
        }
    }

    fun openAddMenu(replaceIndex: Int = -1) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val onRow = _home.value.rowApps.map { it.packageName }.toSet()
            val candidates = withContext(Dispatchers.IO) {
                TvApps.installed(context, context.packageName)
                    .filter { it.packageName !in onRow }
                    .filter {
                        it.packageName !in TvRowOrder.NEVER_TILES ||
                            it.packageName == TvRowOrder.PLAY_STORE
                    }
                    .sortedBy { it.label.lowercase() }
            }
            _home.value = _home.value.copy(
                editingKey = null,
                addCandidates = candidates,
                addReplacesIndex = replaceIndex,
                showAddMenu = true,
            )
        }
    }

    fun pickAddCandidate(pkg: String) {
        val state = _home.value
        val order = state.rowApps.map { it.packageName }
        val updated = TvRowOrder.replaceAt(order, state.addReplacesIndex, pkg)
        viewModelScope.launch {
            refreshMutex.withLock {
                withContext(Dispatchers.IO) { prefs.saveOrder(updated) }
                _home.value = _home.value.copy(
                    addCandidates = emptyList(),
                    addReplacesIndex = -1,
                    showAddMenu = false,
                )
            }
            // Outside the lock: refreshApps takes it in turn, so the save above is visible.
            refreshApps()
        }
    }

    fun uninstallOrInfo(pkg: String) {
        val context = getApplication<Application>()
        val user = TvApps.isUserInstalled(context.packageManager, pkg)
        val uri = "package:$pkg".toUri()
        val intent = if (user) {
            Intent(Intent.ACTION_DELETE, uri)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { error ->
            Log.status(TAG, "uninstallOrInfo failed for $pkg: ${error.message}")
            AppMessages.show("Could not open that")
        }
        closeEditMenu()
    }

    // --- home role ---

    fun refreshDefaultHome(activity: android.app.Activity) {
        _home.value = _home.value.copy(isDefaultHome = TvHomeRole.isDefaultHome(activity))
    }

    fun requestHomeRole(activity: android.app.Activity) {
        if (!TvHomeRole.requestHomeRole(activity)) {
            AppMessages.show("Could not open home app settings")
        }
    }

    // --- internals ---

    /** Shared constants and helpers for TvHomeViewModel. */
    companion object {
        private const val TAG = "TvHomeViewModel"
        const val APP_STORE = "com.vayunmathur.appstore"
    }

    private fun reorderTiles(tiles: List<TvTile>, order: List<String>): List<TvTile> {
        val byPkg = tiles.associateBy { it.packageName }
        // Packages installed since the snapshot (absent from order) keep their relative
        // position at the end rather than vanishing.
        return order.mapNotNull { byPkg[it] } + tiles.filter { it.packageName !in order }
    }
}

private data class TvRefreshSnapshot(
    val settings: TvSettings,
    val entries: List<TvAppEntry>,
    val inputs: List<TvHdmiInput>,
    val settingsAvailable: Boolean,
)

private suspend fun fetchTvRefreshSnapshot(sources: TvHomeSources): TvRefreshSnapshot = coroutineScope {
    val settings = async(Dispatchers.IO) { sources.loadSettings() }
    val entries = async(Dispatchers.IO) { sources.loadInstalledApps() }
    val inputs = async(Dispatchers.IO) { sources.loadInputs() }
    val settingsAvailable = async(Dispatchers.IO) { sources.checkSettingsAvailable() }
    TvRefreshSnapshot(
        settings = settings.await(),
        entries = entries.await(),
        inputs = inputs.await(),
        settingsAvailable = settingsAvailable.await(),
    )
}

private fun buildPlaceholderTvTiles(
    artCache: TvArtCache,
    row: List<String>,
    byPkg: Map<String, TvAppEntry>,
): List<TvTile> = row.mapNotNull { pkg ->
    val entry = byPkg[pkg] ?: return@mapNotNull null
    val cached = artCache.peekEntry(pkg)
    TvTile(
        packageName = pkg,
        label = entry.label,
        banner = cached?.banner,
        appIcon = cached?.icon,
        userInstalled = false,
        versionCode = cached?.versionCode ?: 0L,
        lastUpdateTime = cached?.lastUpdateTime ?: 0L,
    )
}

private suspend fun loadSingleTvTile(
    context: Context,
    artCache: TvArtCache,
    pkg: String,
    entry: TvAppEntry,
): TvTile = coroutineScope {
    val banner = async { artCache.banner(pkg) }
    val icon = async { artCache.icon(pkg) }
    val stamp = TvApps.installStamp(context.packageManager, pkg)
    val userInstalled = TvApps.isUserInstalled(context.packageManager, pkg)
    TvTile(
        packageName = pkg,
        label = entry.label,
        banner = banner.await(),
        appIcon = icon.await(),
        userInstalled = userInstalled,
        versionCode = stamp.first,
        lastUpdateTime = stamp.second,
    )
}

private suspend fun loadTvTiles(
    sources: TvHomeSources,
    row: List<String>,
    byPkg: Map<String, TvAppEntry>,
): List<TvTile> = withContext(Dispatchers.IO) {
    coroutineScope {
        row.map { pkg ->
            async {
                val entry = byPkg[pkg] ?: return@async null
                sources.loadTileArt(pkg, entry)
            }
        }.awaitAll().filterNotNull()
    }
}

private fun hasSameTvContent(
    current: TvHomeState,
    tiles: List<TvTile>,
    inputs: List<TvHdmiInput>,
    hasStore: Boolean,
): Boolean = tiles == current.rowApps &&
    inputs == current.hdmiInputs &&
    hasStore == current.showAppStore

