@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import kotlin.uuid.Uuid
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.vayunmathur.library.log.Log
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.data.DownloadEntry
import com.vayunmathur.web.data.FaviconStore
import com.vayunmathur.web.data.HistoryEntry
import com.vayunmathur.web.data.InstalledSite
import com.vayunmathur.web.data.SitePermission
import com.vayunmathur.web.data.TabThumbnailStore
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.data.WebPrefsSnapshot
import com.vayunmathur.web.data.WebStores
import com.vayunmathur.web.data.ShieldSetting
import com.vayunmathur.web.data.StorageInfo
import com.vayunmathur.web.domain.ShieldsSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "WebViewModel"
internal const val P_SAVED_TABS = WebPrefs.KEY_SAVED_TABS
internal const val P_ACTIVE_TAB = WebPrefs.KEY_ACTIVE_TAB
internal const val P_CACHE_MODE = WebPrefs.KEY_CACHE_MODE
internal const val P_JS_ENABLED = WebPrefs.KEY_JS_ENABLED
internal const val P_BLOCK_THIRD_PARTY = WebPrefs.KEY_BLOCK_THIRD_PARTY
internal const val P_DESKTOP_MODE = WebPrefs.KEY_DESKTOP_MODE
internal const val P_SEARCH_ENGINE = WebPrefs.KEY_SEARCH_ENGINE
internal const val P_SHIELD_LEVEL = WebPrefs.KEY_SHIELD_LEVEL
internal const val P_SHIELD_TRACKERS = WebPrefs.KEY_SHIELD_TRACKERS
internal const val P_SHIELD_COSMETIC = WebPrefs.KEY_SHIELD_COSMETIC
internal const val P_SHIELD_FINGERPRINT = WebPrefs.KEY_SHIELD_FINGERPRINT
internal const val P_SHIELD_HTTPS = WebPrefs.KEY_SHIELD_HTTPS
internal const val P_LOCAL_NETWORK_DENIED = WebPrefs.KEY_LOCAL_NETWORK_DENIED
internal const val P_SEARCH_BAR_BOTTOM = WebPrefs.KEY_SEARCH_BAR_BOTTOM

/** View model for the web screen: holds UI state and handles its actions. */
class WebViewModel(
    internal val repository: WebStores,
    application: Application,
    /** Identifies this window's independent tab set; the default window keeps the legacy pref keys. */
    private val windowId: String = DEFAULT_WINDOW_ID,
    /** An incognito window: every tab is private and nothing is persisted. */
    val incognito: Boolean = false,
    /**
     * Site exceptions read before the UI was allowed to render. Seeding them here rather
     * than waiting for [ShieldSettingDao.allFlow] is what stops the first page of a cold
     * start from being farbled on a site the user turned shields off for.
     */
    initialShieldSettings: List<ShieldSetting> = emptyList(),
    val originStateClearer: OriginStateClearer = WebViewCookieClearer,
) : AndroidViewModel(application) {

    /**
     * The application context, via [AndroidViewModel.getApplication]: a ViewModel outlives
     * any Activity, so no Activity context is ever held.
     */
    internal val context: Context get() = getApplication()

    /** Secondary constructor for callers (tests, the factory) that hold a plain [Context]. */
    constructor(
        repository: WebStores,
        context: Context,
        windowId: String = DEFAULT_WINDOW_ID,
        incognito: Boolean = false,
        initialShieldSettings: List<ShieldSetting> = emptyList(),
        originStateClearer: OriginStateClearer = WebViewCookieClearer,
    ) : this(
        repository,
        context.applicationContext as Application,
        windowId,
        incognito,
        initialShieldSettings,
        originStateClearer,
    )


    /** Shared constants and helpers for WebViewModel. */
    companion object {
        const val DEFAULT_WINDOW_ID = "main"

        /** Asked at most once per process, however many windows are open. */
        @Volatile
        internal var localNetworkAsked = false
    }

    // Persistence keys are namespaced per window; the default window keeps the legacy keys for back-compat.
    internal val savedTabsKey = if (windowId == DEFAULT_WINDOW_ID) P_SAVED_TABS else "${P_SAVED_TABS}_$windowId"
    internal val activeTabKey = if (windowId == DEFAULT_WINDOW_ID) P_ACTIVE_TAB else "${P_ACTIVE_TAB}_$windowId"

    internal fun blankTab() = BrowserTab(id = Uuid.random().toString(), url = "", isPrivate = incognito)

    val tabs = mutableStateListOf<BrowserTab>()
    var activeTabId by mutableStateOf<String?>(null)
        internal set

    var omniboxText by mutableStateOf("")
    var omniboxFocused by mutableStateOf(false)
    var searchDraft by mutableStateOf("")

    var searchEngine by mutableStateOf(SearchEngine.DEFAULT)
    val homepage: String get() = searchEngine.homepage

    var cacheMode by mutableStateOf(CacheMode.DEFAULT)
    var jsEnabled by mutableStateOf(true)
    var blockThirdPartyCookies by mutableStateOf(false)
    var desktopMode by mutableStateOf(false)

    /** Toolbar edge. Defaults to the bottom, within thumb reach on a phone. */
    var searchBarAtBottom by mutableStateOf(true)

    /** Global Brave Shields defaults; per-site overrides live in [shieldSettings]. */
    var shields by mutableStateOf(ShieldsSettings.AGGRESSIVE_DEFAULTS)
        internal set

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks

    private val _folders = MutableStateFlow<List<BookmarkFolder>>(emptyList())
    val folders: StateFlow<List<BookmarkFolder>> = _folders

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history

    private val _sitePermissions = MutableStateFlow<List<SitePermission>>(emptyList())
    val sitePermissions: StateFlow<List<SitePermission>> = _sitePermissions

    private val _storageInfos = MutableStateFlow<List<StorageInfo>>(emptyList())
    val storageInfos: StateFlow<List<StorageInfo>> = _storageInfos

    private val _downloads = MutableStateFlow<List<DownloadEntry>>(emptyList())
    val downloads: StateFlow<List<DownloadEntry>> = _downloads

    private val _hasRestoredTabs = MutableStateFlow(false)

    private val _hasLoadedBookmarks = MutableStateFlow(false)
    /** Flips true once the bookmarks DAO emits at least once; the list starts empty. */
    val hasLoadedBookmarks: StateFlow<Boolean> = _hasLoadedBookmarks.asStateFlow()

    private val _hasLoadedFolders = MutableStateFlow(false)

    private val _hasLoadedHistory = MutableStateFlow(false)
    /** Flips true once the history DAO emits at least once; the list starts empty. */
    val hasLoadedHistory: StateFlow<Boolean> = _hasLoadedHistory.asStateFlow()

    private val _hasLoadedDownloads = MutableStateFlow(false)
    /** Flips true once the downloads DAO emits at least once; the list starts empty. */
    val hasLoadedDownloads: StateFlow<Boolean> = _hasLoadedDownloads.asStateFlow()

    private val _hasLoadedInstalledSites = MutableStateFlow(false)
    /** Flips true once the installed-sites DAO emits at least once; the list starts empty. */
    val hasLoadedInstalledSites: StateFlow<Boolean> = _hasLoadedInstalledSites.asStateFlow()

    private val _hasLoadedStorage = MutableStateFlow(false)
    private val _hasLoadedPermissions = MutableStateFlow(false)

    /** Flips true once both storage-info and site-permission DAOs have emitted at least once. */
    val hasLoadedSiteData: StateFlow<Boolean> =
        combine(_hasLoadedStorage, _hasLoadedPermissions) { storageLoaded, permsLoaded ->
            storageLoaded && permsLoaded
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Flips true once persisted tabs/preferences and every initial Room flow have emitted
     * at least once — even when empty — so startup never flashes empty-state UI prematurely.
     */
    val hasLoaded: StateFlow<Boolean> =
        combine(
            listOf(
                _hasRestoredTabs,
                _hasLoadedBookmarks,
                _hasLoadedFolders,
                _hasLoadedHistory,
                _hasLoadedDownloads,
                _hasLoadedInstalledSites,
                _hasLoadedStorage,
                _hasLoadedPermissions,
            ),
        ) { flags -> flags.all { it } }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _installedSites = MutableStateFlow<List<InstalledSite>>(emptyList())
    val installedSites: StateFlow<List<InstalledSite>> = _installedSites

    private val _shieldSettings = MutableStateFlow(initialShieldSettings)
    val shieldSettings: StateFlow<List<ShieldSetting>> = _shieldSettings

    /**
     * Per-host overrides mirrored synchronously because `shouldInterceptRequest` runs on the
     * render thread and cannot wait on a coroutine or a database read.
     */
    internal val shieldOverrides = ConcurrentHashMap<String, ShieldsSettings>()
        .apply { initialShieldSettings.forEach { put(it.host.lowercase(Locale.ROOT), it.toSettings()) } }

    /**
     * Blocked-request tallies. The counting side is hit from the render thread, so the
     * authoritative totals live in a concurrent map and only the UI mirror is a snapshot
     * state ΓÇö writing Compose state off the main thread is not safe.
     */
    internal val blockedTotals = ConcurrentHashMap<String, AtomicInteger>()
    internal val blockedPublishPending = ConcurrentHashMap<String, Boolean>()
    internal val blockedCounts = mutableStateMapOf<String, Int>()
    internal val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Whether the shields panel is open; the host it targets is always the active tab's. */
    var showShieldsPanel by mutableStateOf(false)

    var pendingPermissionPrompt by mutableStateOf<PermissionPrompt?>(null)
        internal set

    var pendingGeolocationPrompt by mutableStateOf<Triple<String, () -> Unit, () -> Unit>?>(null)
        internal set

    /** The LAN host whose page needs [WebPermissions.LOCAL_NETWORK] before it can load. */
    var pendingLocalNetworkHost by mutableStateOf<String?>(null)
        internal set

    /** A previous denial, remembered across process death so we stop asking. */
    internal var localNetworkDenied = false

    var pendingFileChooser by mutableStateOf<
        Pair<android.webkit.ValueCallback<Array<Uri>>, android.webkit.WebChromeClient.FileChooserParams>?
        >(null)
        internal set

    var showTabSwitcher by mutableStateOf(false)

    internal val tabTitles = mutableStateMapOf<String, String>()
    internal val tabProgress = mutableStateMapOf<String, Float>()
    internal val tabCanGoBack = mutableStateMapOf<String, Boolean>()
    internal val tabCanGoForward = mutableStateMapOf<String, Boolean>()
    internal val tabCurrentUrl = mutableStateMapOf<String, String>()

    /**
     * Tabs whose content came back from the saved session and that nobody has navigated since.
     *
     * Only read and written from the main thread (the restore continuation and the WebView
     * client callbacks), so a plain set is enough.
     */
    internal val restoredTabIds = mutableSetOf<String>()

    /** True once [restorePersistedState] (or its fallback) has populated [tabs] on Main. */
    var restoreCompleted by mutableStateOf(false)
        internal set

    /** Monotonic counter so stale background tab writes never overwrite newer snapshots. */
    internal val persistSeq = AtomicLong(0L)

    // PWA / installed site detection per tab
    val pwaInfos = mutableStateMapOf<String, PwaInfo>()

    /**
     * Resolves a tab's live WebView. `BrowserPage` owns the pool, so tab-lifecycle code here
     * has no other way to reach the view it needs to draw before a tab stops being active.
     */
    internal var liveWebViews: ((String) -> WebView?)? = null

    /** Coroutine scope for the extension modules that implement this model's behavior. */
    internal val scope: CoroutineScope get() = viewModelScope

    init {
        viewModelScope.launch {
            runCatching {
                restorePersistedState()
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.error(TAG, "Failed to load prefs", e)
                withContext(Dispatchers.Main) {
                    ensureBlankTab()
                    restoreCompleted = true
                    _hasRestoredTabs.value = true
                }
            }
        }
        observeRepository()
    }

    /**
     * Reads prefs and the saved tab set off the main thread via [WebPrefs], then applies on Main.
     */
    private suspend fun restorePersistedState() {
        val snapshot = withContext(Dispatchers.IO) {
            WebPrefs.readSnapshot(context, savedTabsKey, activeTabKey, incognito)
        }
        withContext(Dispatchers.Main) { applyPersistedSnapshot(snapshot) }
    }

    private fun applyPersistedSnapshot(snapshot: WebPrefsSnapshot) {
        shields = snapshot.shields
        restoreScalarPrefs(snapshot)

        // Capture tabs created before restore finished,
        // e.g. from an external intent arriving early.
        val preExisting = tabs.toList()
        val preExistingActive = activeTabId
        val decodedSaved = snapshot.savedTabs.takeIf { it.isNotEmpty() }
        mergeRestoredTabs(decodedSaved, preExisting, preExistingActive, snapshot.activeTabId)
        if (tabs.isEmpty()) {
            ensureBlankTab()
        } else {
            migrateLegacyTabs(snapshot.activeTabId)
        }
        decodedSaved?.forEach { restoredTabIds.add(it.id) }

        activeTab?.let {
            omniboxText = displayTextForUrl(it.url)
            searchDraft = omniboxText
        }
        restoreCompleted = true
        _hasRestoredTabs.value = true
        if (preExisting.isNotEmpty()) persistTabs()
    }

    private fun mergeRestoredTabs(
        decodedSaved: List<BrowserTab>?,
        preExisting: List<BrowserTab>,
        preExistingActive: String?,
        activeId: String?,
    ) {
        when {
            decodedSaved != null -> {
                if (preExisting.isNotEmpty()) {
                    // Merge: keep saved tabs plus extras created
                    // before restore (like an external URL).
                    val decodedIds = decodedSaved.map { it.id }.toSet()
                    val extras = preExisting.filter { it.id !in decodedIds }
                    tabs.clear()
                    tabs.addAll(decodedSaved)
                    if (extras.isNotEmpty()) {
                        tabs.addAll(extras)
                        // If the active tab was one of the extras, keep it active.
                        activeTabId = if (preExistingActive != null &&
                            extras.any { it.id == preExistingActive }
                        ) {
                            preExistingActive
                        } else {
                            activeId?.takeIf { id -> tabs.any { it.id == id } } ?: tabs.firstOrNull()?.id
                        }
                    } else {
                        activeTabId = activeId?.takeIf { id -> tabs.any { it.id == id } } ?: tabs.firstOrNull()?.id
                    }
                } else {
                    tabs.clear()
                    tabs.addAll(decodedSaved)
                    activeTabId = activeId?.takeIf { id -> tabs.any { it.id == id } } ?: tabs.firstOrNull()?.id
                }
            }
            preExisting.isNotEmpty() -> {
                // No saved tabs but we already have tabs (external intent race) -> keep them
                if (activeTabId == null) activeTabId = preExisting.firstOrNull()?.id
            }
            else -> {
                // No saved and no pre-existing -> will create blank below
            }
        }
    }

    private fun migrateLegacyTabs(activeId: String?) {
        // Migrate legacy new-tabs that were saved as duckduckgo.com -> blank New Tab
        val homepage = BrowserUtils.HOMEPAGE
        val migrated = tabs.map { t ->
            val isHomepage = t.url == homepage || t.url == "$homepage/"
            val isPlaceholderTitle = t.title.isBlank() ||
                t.title == homepage ||
                t.title == "$homepage/"
            if (isHomepage && isPlaceholderTitle) t.copy(url = "", title = "") else t
        }
        if (migrated != tabs.toList()) {
            tabs.clear()
            tabs.addAll(migrated)
        }
        // Ensure active id is still valid after migration
        if (activeTabId == null || tabs.none { it.id == activeTabId }) {
            activeTabId = activeId?.takeIf { id -> tabs.any { it.id == id } } ?: tabs.firstOrNull()?.id
        }
    }

    private fun ensureBlankTab() {
        if (tabs.isEmpty()) {
            val tab = blankTab()
            tabs.add(tab)
            activeTabId = tab.id
        }
    }

    private fun observeRepository() {
        viewModelScope.launch {
            repository.bookmarks.allFlow().collect {
                _bookmarks.value = it
                _hasLoadedBookmarks.value = true
            }
        }
        viewModelScope.launch {
            repository.bookmarks.foldersFlow().collect {
                _folders.value = it
                _hasLoadedFolders.value = true
            }
        }
        viewModelScope.launch {
            repository.history.allFlow().collect {
                _history.value = it
                _hasLoadedHistory.value = true
            }
        }
        viewModelScope.launch {
            repository.permissions.allFlow().collect {
                _sitePermissions.value = it
                _hasLoadedPermissions.value = true
            }
        }
        viewModelScope.launch {
            repository.storage.allFlow().collect {
                _storageInfos.value = it
                _hasLoadedStorage.value = true
            }
        }
        viewModelScope.launch {
            repository.downloads.allFlow().collect {
                _downloads.value = it
                _hasLoadedDownloads.value = true
            }
        }
        viewModelScope.launch {
            repository.installed.allFlow().collect {
                _installedSites.value = it
                _hasLoadedInstalledSites.value = true
            }
        }
        viewModelScope.launch {
            repository.shields.allFlow().collect { settings ->
                _shieldSettings.value = settings
                shieldOverrides.clear()
                settings.forEach { shieldOverrides[it.host.lowercase(Locale.ROOT)] = it.toSettings() }
            }
        }
    }

    private fun restoreScalarPrefs(snapshot: WebPrefsSnapshot) {
        snapshot.cacheModeName?.let {
            runCatching { CacheMode.valueOf(it) }.getOrNull()?.let { cm -> cacheMode = cm }
        }
        snapshot.searchEngineName?.let {
            runCatching { SearchEngine.valueOf(it) }.getOrNull()?.let { se ->
                searchEngine = SearchEngine.effective(se)
            }
        }
        jsEnabled = snapshot.jsEnabled
        blockThirdPartyCookies = snapshot.blockThirdPartyCookies
        desktopMode = snapshot.desktopMode
        localNetworkDenied = snapshot.localNetworkDenied
        searchBarAtBottom = snapshot.searchBarAtBottom
    }

    // ---- Brave Shields (see WebViewModelShields.kt) ----

    // ---- Thumbnails and favicons ----

    fun setWebViewLookup(lookup: ((String) -> WebView?)?) { liveWebViews = lookup }

    /** The tab's page thumbnail, or null when there isn't one yet. Compose-observable. */
    fun thumbnailFor(tabId: String): Bitmap? = TabThumbnailStore.get(tabId)

    /** The site icon for [url]'s host, or null if that host has never been visited. */
    fun faviconFor(url: String): Bitmap? = FaviconStore.forUrl(url)

    fun captureThumbnail(tabId: String, webView: WebView) {
        val tab = tabs.find { it.id == tabId } ?: return
        // A blank new tab would store a white rectangle, which reads worse than the
        // placeholder the grid draws when there is no thumbnail at all.
        if (tab.isNewTab) return
        TabThumbnailStore.capture(tabId, webView, incognito || tab.isPrivate)
    }

    /** Draws the tab that is about to stop being active, so its tile is not left stale. */
    internal fun captureActiveTab() {
        val id = activeTabId ?: return
        val webView = liveWebViews?.invoke(id) ?: return
        captureThumbnail(id, webView)
    }

    val activeTab: BrowserTab? get() = tabs.find { it.id == activeTabId }

    internal fun updateTab(tabId: String, transform: (BrowserTab) -> BrowserTab) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx >= 0) tabs[idx] = transform(tabs[idx])
    }

    override fun onCleared() {
        onClearedPersist()
    }
}
