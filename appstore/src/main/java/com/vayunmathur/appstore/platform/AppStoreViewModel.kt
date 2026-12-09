package com.vayunmathur.appstore.platform
import com.vayunmathur.appstore.R
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.appstore.data.PackageIndexRow
import com.vayunmathur.appstore.data.toUnifiedApp

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.CatalogRepository
import com.vayunmathur.appstore.data.DownloadCache
import com.vayunmathur.appstore.data.InstalledAppsRepository
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.PartitionedUpdates
import com.vayunmathur.appstore.data.PlayStoreLinks
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.SyncStep
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.UpdateCheckWorker
import com.vayunmathur.appstore.data.partitionUpdates
import com.vayunmathur.appstore.data.accrescent.AccrescentRepository
import com.vayunmathur.appstore.data.installer.InstallCoordinator
import com.vayunmathur.appstore.data.installer.InstallEvents
import com.vayunmathur.appstore.data.installer.InstallFailureBatch
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.data.play.PlayAuthState
import com.vayunmathur.appstore.data.play.PlayHttpClient
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.priority
import com.vayunmathur.appstore.data.searchCandidate
import com.vayunmathur.appstore.data.security.ApkCertificates
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.library.wearlink.appstore.PhoneWearState
import com.vayunmathur.appstore.domain.SearchRanking
import com.vayunmathur.appstore.sync.WearSyncManager
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One ViewModel, four screens, and no data-layer logic of its own.
 *
 * The previous version was 900 lines that owned the Play session, the PackageManager
 * sweep, the F-Droid sync and the download/verify/install pipeline all at once. Those now
 * live in [CatalogRepository], [PlayRepository], [InstalledAppsRepository] and
 * [InstallCoordinator]; what is left here is the job this class is actually for — turning
 * their flows into per-screen state and turning taps into calls.
 */
class AppStoreViewModel(
    internal val context: Application,
    db: AppDatabase,
    // Test seams: offline tests inject repositories whose network calls
    // fail deterministically; production uses the defaults.
    playOverride: PlayRepository? = null,
    accrescentOverride: AccrescentRepository? = null,
) : ViewModel(), HomeActions, SearchActions, AppDetailActions, UpdatesActions, LibraryActions {

    internal val catalog = CatalogRepository(context, db, viewModelScope)
    internal val play = playOverride ?: PlayRepository(context)
    internal val accrescent = accrescentOverride ?: AccrescentRepository(context, db)
    internal val installedRepo = InstalledAppsRepository(context)
    internal val settings = SettingsRepository(context, viewModelScope)
    internal val installer =
        InstallCoordinator(context, db, play, accrescent, viewModelScope) { ownSigningCertificates }

    /** Phone side of the Wear OS sync; degrades to "no watch" when unavailable. */
    internal val wearSync = WearSyncManager(context, viewModelScope)

    /** Third-party APKs are off by default: the periodic check may also download and install updates unattended. */
    val autoInstallUpdates: StateFlow<Boolean> = settings.autoInstallUpdates

    /** The sources the user has left switched on. See [AppSource.TOGGLEABLE]. */
    val enabledSources: StateFlow<Set<AppSource>> = settings.enabledSources

    /** SHA-256 of this app's own signing certificate — the Modern Apps trust root. */
    val ownSigningCertificates: Set<String> by lazy { ApkCertificates.selfSigners(context) }

    val repos = catalog.repos

    // --- Raw state ------------------------------------------------------------------

    internal val statusMessageFlow = MutableStateFlow("")

    /** Kept apart from [statusMessageFlow] so a transient sync line can't erase it. */
    private val playErrorFlow = MutableStateFlow("")
    internal val isSyncingFlow = MutableStateFlow(false)
    internal val isLoadingHomeFlow = MutableStateFlow(false)
    internal val isCheckingUpdatesFlow = MutableStateFlow(false)
    internal val lastUpdateCheckFlow = MutableStateFlow(0L)

    private val updateCheckStatusFlow = MutableStateFlow(UpdateCheckStatus())

    /**
     * Background update-check health for the settings screen.
     *
     * Refreshed on demand by [refreshUpdateCheckStatus], not observed: WorkManager
     * state and the OS restriction flag are read, not flows, so the Sources page
     * pulls them when it appears rather than the ViewModel polling for them.
     */
    val updateCheckStatus: StateFlow<UpdateCheckStatus> = updateCheckStatusFlow

    internal val playSectionsFlow = MutableStateFlow<List<AppSection>>(emptyList())
    /** Uncapped Play cluster apps per section id — Browse shows the whole cluster. */
    internal val playFullClustersFlow = MutableStateFlow<Map<String, List<UnifiedApp>>>(emptyMap())
    internal val recentlyUpdatedFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())

    /** Newest builds per offline repo: each one gets its own home row. */
    internal val modernRecentFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())
    internal val proprietaryRecentFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())
    internal val fdroidRecentFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())
    internal val izzyRecentFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())

    /** Accrescent listings for the home carousel, from the gRPC listing API. */
    internal val accrescentAppsFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())

    /**
     * App ids Accrescent's signed allowlist vouches for. Drives library attribution for an
     * installed Accrescent app. Empty until the first repodata refresh populates it.
     */
    internal val accrescentPackagesFlow = MutableStateFlow<Set<String>>(emptySet())

    internal val categoriesFlow = MutableStateFlow<List<String>>(emptyList())
    internal val selectedCategoryFlow = MutableStateFlow<String?>(null)
    internal val categoryAppsFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())
    /** Loaded Browse content for the section the Browse route names; see loadBrowse. */
    internal val browseContentFlow = MutableStateFlow(BrowseUiState())

    internal val queryFlow = MutableStateFlow("")
    internal val searchResultsFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())
    internal val searchFilterFlow = MutableStateFlow(SourceFilter.ALL)
    internal val isSearchingFlow = MutableStateFlow(false)
    internal val hasSearchedFlow = MutableStateFlow(false)
    /** Play's half of the last search failed (e.g. 429, issue #797); shown above the list. */
    internal val searchPlayErrorFlow = MutableStateFlow("")

    /** The listing loaded for the package the Detail route names; see loadDetail. */
    internal val detailAppFlow = MutableStateFlow<UnifiedApp?>(null)
    internal val isLoadingDetailsFlow = MutableStateFlow(false)

    internal val catalogUpdatesFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())
    internal val playUpdatesFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())
    internal val accrescentUpdatesFlow = MutableStateFlow<List<UnifiedApp>>(emptyList())

    private val libraryFilterFlow = MutableStateFlow(SourceFilter.ALL)

    private val _hasLoadedLibrary = MutableStateFlow(false)

    /** Flips true once the first installed-apps sweep lands; the library starts empty. */
    val hasLoadedLibrary: StateFlow<Boolean> = _hasLoadedLibrary.asStateFlow()

    /**
     * Installed packages Play confirmed it actually hosts.
     *
     * Drives library attribution so a sideloaded app isn't labelled Play just for being
     * unrecognised. Empty until the first resolution; a package no offline source lists
     * stays out of the library until Play vouches for it. A failed lookup leaves the
     * previous answer in place rather than emptying it — see [refreshPlayInstalledPackages].
     */
    internal val playInstalledPackagesFlow = MutableStateFlow<Set<String>>(emptySet())

    internal var searchJob: Job? = null
    internal var detailJob: Job? = null
    internal var updateAllJob: Job? = null
    internal var browseJob: Job? = null

    // --- Derived state ----------------------------------------------------------------

    /** Everything every screen needs to draw a row: installed, its icon, its progress. */
    private val chrome: StateFlow<RowChrome> = combine(
        installedRepo.apps,
        installedRepo.icons,
        installer.stages,
    ) { installed, icons, stages ->
        RowChrome(installed, installed.map { it.packageName }.toSet(), icons, stages)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RowChrome())

    /**
     * The transient line under the top bar.
     *
     * Being rate-limited by Play outranks whatever else was being said, because it is the
     * reason nothing appears to be happening: the store is deliberately sitting still for
     * a few seconds rather than hammering an endpoint that has already refused it. Read
     * off the transport rather than the session — the limit is on the Play account and is
     * shared by every caller, including the background update worker's own stack.
     */
    private val statusLine: StateFlow<String> =
        combine(statusMessageFlow, PlayHttpClient.throttled) { message, throttled ->
            if (throttled) context.getString(R.string.play_rate_limited) else message
        }.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val updates: StateFlow<List<UnifiedApp>> = combine(
        combine(
            catalogUpdatesFlow,
            playUpdatesFlow,
            accrescentUpdatesFlow,
        ) { catalogUpdates, playUpdates, accrescentUpdates ->
            catalogUpdates + playUpdates + accrescentUpdates
        },
        installedRepo.apps,
        enabledSources,
    ) { pending, installed, enabled ->
        partitionUpdates(
            pending = pending,
            installed = installed.associateBy { it.packageName },
            enabled = enabled,
            ownPackage = context.packageName,
        ).actionable
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val partitionedUpdates: StateFlow<PartitionedUpdates> = combine(
        combine(
            catalogUpdatesFlow,
            playUpdatesFlow,
            accrescentUpdatesFlow,
        ) { catalogUpdates, playUpdates, accrescentUpdates ->
            catalogUpdates + playUpdates + accrescentUpdates
        },
        installedRepo.apps,
        enabledSources,
    ) { pending, installed, enabled ->
        partitionUpdates(
            pending = pending,
            installed = installed.associateBy { it.packageName },
            enabled = enabled,
            ownPackage = context.packageName,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PartitionedUpdates())

    private val sections: StateFlow<List<AppSection>> = combine(
        catalog.modernApps,
        combine(
            modernRecentFlow,
            proprietaryRecentFlow,
            fdroidRecentFlow,
            izzyRecentFlow,
        ) { modernRecent, proprietaryRecent, fdroidRecent, izzyRecent ->
            RecentRows(modernRecent, proprietaryRecent, fdroidRecent, izzyRecent)
        },
        playSectionsFlow,
        combine(
            categoryAppsFlow,
            selectedCategoryFlow,
            accrescentAppsFlow,
        ) { apps, category, accrescent -> Triple(apps, category, accrescent) },
    ) { modern, recent, playSections,
        (categoryApps, category, accrescentApps) ->
        buildSections(
            modern, recent.modern, recent.proprietary, recent.fdroid, recent.izzy,
            playSections, accrescentApps, categoryApps, category,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val home: StateFlow<HomeUiState> = combine(
        sections,
        categoriesFlow,
        selectedCategoryFlow,
        chrome,
        combine(
            updates,
            isSyncingFlow,
            isLoadingHomeFlow,
            statusLine,
            playErrorFlow,
        ) { u, syncing, loading, msg, playError ->
            HomeChrome(u.size, syncing, loading, msg.ifBlank { playError })
        },
    ) { built, categories, category, rows, homeChrome ->
        HomeUiState(
            sections = built,
            categories = categories,
            selectedCategory = category,
            updateCount = homeChrome.updateCount,
            installedPackages = rows.installedPackages,
            installedIcons = rows.icons,
            stages = rows.stages,
            isLoading = homeChrome.isLoading,
            isSyncing = homeChrome.isSyncing,
            statusMessage = homeChrome.message,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState())

    val browse: StateFlow<BrowseUiState> = combine(
        browseContentFlow,
        chrome,
    ) { content, rows ->
        content.copy(
            installedPackages = rows.installedPackages,
            installedIcons = rows.icons,
            stages = rows.stages,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BrowseUiState())

    val search: StateFlow<SearchUiState> = combine(
        queryFlow,
        combine(searchResultsFlow, searchFilterFlow) { results, filter ->
            results to filter
        },
        isSearchingFlow,
        hasSearchedFlow,
        combine(searchPlayErrorFlow, chrome) { playError, rows ->
            playError to rows
        },
    ) { query, (results, filter), searching, searched, (playError, rows) ->
        SearchUiState(
            query = query,
            results = results.filter { filter.source == null || it.source == filter.source },
            filter = filter,
            isSearching = searching,
            hasSearched = searched,
            playError = playError,
            installedPackages = rows.installedPackages,
            installedIcons = rows.icons,
            stages = rows.stages,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SearchUiState())

    /** Wear-sync snapshot for the detail screen, kept as one flow for the combine below. */
    private data class WearUi(
        val connected: Boolean,
        val states: Map<String, PhoneWearState>,
        val messages: Map<String, String>,
    )

    private val wearUi: StateFlow<WearUi> = combine(
        wearSync.watchConnected,
        wearSync.states,
        wearSync.messages,
    ) { connected, states, messages -> WearUi(connected, states, messages) }
        .stateIn(
            viewModelScope, SharingStarted.Eagerly,
            WearUi(false, emptyMap(), emptyMap()),
        )

    val detail: StateFlow<AppDetailUiState> = combine(
        detailAppFlow,
        isLoadingDetailsFlow,
        chrome,
        installer.verification,
        wearUi,
    ) { app, loading, rows, verification, wear ->
        val pkg = app?.packageName
        AppDetailUiState(
            app = app,
            installedInfo = rows.installed.find { it.packageName == pkg },
            verification = verification[pkg],
            stage = rows.stages[pkg],
            installedIcon = rows.icons[pkg],
            isLoadingDetails = loading,
            watchConnected = wear.connected,
            wearState = pkg?.let { wear.states[it] } ?: PhoneWearState.NOT_DOWNLOADED,
            wearIneligibleReason = app?.let { wearSync.eligibility(it) },
            wearMessage = pkg?.let { wear.messages[it] },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppDetailUiState())

    val updatesUi: StateFlow<UpdatesUiState> = combine(
        partitionedUpdates,
        chrome,
        isCheckingUpdatesFlow,
        lastUpdateCheckFlow,
        statusLine,
    ) { partitioned, rows, checking, checkedAt, message ->
        UpdatesUiState(
            updates = partitioned.eligible,
            foreignUpdates = partitioned.foreign,
            installedIcons = rows.icons,
            installedInfos = rows.installed.associateBy { it.packageName },
            stages = rows.stages,
            isChecking = checking,
            lastCheckedAt = checkedAt,
            statusMessage = message,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, UpdatesUiState())

    val library: StateFlow<LibraryUiState> = combine(
        chrome,
        combine(
            catalog.packageIndex,
            playInstalledPackagesFlow,
            accrescentPackagesFlow,
            libraryFilterFlow,
            enabledSources,
        ) { index, playPackages, accrescentPackages, filter, enabled ->
            LibraryInputs(index, playPackages, accrescentPackages, filter, enabled)
        },
        _hasLoadedLibrary,
    ) { rows, inputs, hasLoaded ->
        // Source attribution, highest priority first:
        //  1. Whatever the offline catalogue (F-Droid / Modern Apps / Proprietary) recorded.
        //  2. Accrescent, for packages its signed allowlist vouches for.
        //  3. Play, but only for packages Play confirmed it hosts (see playInstalledPackagesFlow).
        // A package no source vouches for — sideloaded, or from a store we don't track — is
        // left out entirely rather than mislabelled as Play.
        //
        // Every branch is gated on the source still being enabled (issue #845): the Room
        // cache can still hold a disabled offline source's rows on a cold start before
        // purgeDisabled runs, and the Play/Accrescent snapshots are in-memory.
        fun sourceOf(pkg: String): AppSource? {
            inputs.index[pkg]?.source?.let { runCatching { AppSource.valueOf(it) }.getOrNull() }
                ?.takeIf { it in inputs.enabled }?.let { return it }
            if (AppSource.ACCRESCENT in inputs.enabled && pkg in inputs.accrescentPackages) {
                return AppSource.ACCRESCENT
            }
            if (AppSource.PLAYSTORE in inputs.enabled && pkg in inputs.playPackages) {
                return AppSource.PLAYSTORE
            }
            return null
        }

        val all = rows.installed.mapNotNull { info ->
            sourceOf(info.packageName)?.let { info.toUnifiedApp(it) }
        }
        LibraryUiState(
            hasLoaded = hasLoaded,
            apps = all.filter { inputs.filter.source == null || it.source == inputs.filter.source },
            filter = inputs.filter,
            counts = SourceFilter.entries.associateWith { f ->
                if (f.source == null) all.size else all.count { it.source == f.source }
            },
            installedIcons = rows.icons,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryUiState())

    // --- Lifecycle -------------------------------------------------------------------

    init {
        // Wear sync is best-effort: no watch (or no wear store on it) simply
        // leaves watchConnected false and the detail screen says so.
        wearSync.start()
        viewModelScope.launch {
            sections.collect { homeSections ->
                wearSync.syncCatalog(
                    homeSections.flatMap { it.apps }.distinctBy { it.packageName },
                )
            }
        }
        viewModelScope.launch {
            // Crash-orphaned APKs first: a dead install attempt's staged files are
            // garbage, and the 24h age gate keeps this from racing anything
            // this process started (#871).
            withContext(Dispatchers.IO) {
                DownloadCache.sweepStale(context.cacheDir)
            }
            // The persisted choice rather than the flow's optimistic default: a source the
            // user switched off must not be contacted once on every cold start while the
            // stored value is still on its way.
            val enabled = settings.readEnabledSources()
            // Drop disabled sources' cached rows before anything reads the catalogue:
            // sync only purges when it runs, and a non-empty cache skips the startup
            // sync entirely, so without this a disabled offline source's rows survive
            // every restart and keep feeding search, updates and the library (#845).
            catalog.purgeDisabled(enabled)
            installedRepo.refresh()
            _hasLoadedLibrary.value = true
            if (AppSource.PLAYSTORE in enabled) play.restore()
            loadHome(enabled)
            refreshPlayInstalledPackages(enabled)
            syncIfNeverSynced(enabled)
        }
        viewModelScope.launch { loadAccrescent(settings.readEnabledSources()) }
        viewModelScope.launch {
            // Recompute catalogue-side updates whenever either half changes. The Play
            // half needs a network call and is driven by checkForUpdates() instead.
            combine(catalog.packageIndex, installedRepo.updatable) { _, installed -> installed }
                .collect { installed -> catalogUpdatesFlow.value = catalog.updatesFor(installed) }
        }
        viewModelScope.launch {
            categoriesFlow.value = catalog.categories()
        }
        viewModelScope.launch {
            // The OS install finishes asynchronously, well after commit for a large app.
            // Re-read the device when it lands so the row switches to Open/Uninstall and
            // picks up the launcher icon, instead of waiting for the next onResume.
            InstallEvents.results.collect { result ->
                if (result.success) {
                    installedRepo.refresh()
                    refreshPlayInstalledPackages()
                }
            }
        }
        viewModelScope.launch {
            // Say so when Play is unreachable. Without this the store just quietly shows
            // fewer results, which looks like the search finding nothing.
            play.authState.collect { state ->
                playErrorFlow.value = (state as? PlayAuthState.Error)
                    ?.let { context.getString(R.string.play_unavailable, context.friendlyErrorMessage(it.message)) }
                    .orEmpty()
            }
        }
    }

    fun refreshInstalled() {
        viewModelScope.launch {
            installedRepo.refresh()
            _hasLoadedLibrary.value = true
            refreshPlayInstalledPackages()
        }
    }

    override fun onCleared() {
        // Release the Accrescent gRPC channel (and its okhttp connection pool).
        accrescent.shutdown()
    }

    /**
     * Ask Play which installed packages it actually hosts, for library attribution.
     *
     * Only packages no offline source lists are worth asking about — the rest are
     * already attributed. Play returning nothing (no account, no network) leaves the
     * previous answer in place rather than emptying the library, so a transient
     * failure can't hide apps Play was known to host.
     */
    private suspend fun refreshPlayInstalledPackages(
        enabled: Set<AppSource> = enabledSources.value,
    ) {
        if (AppSource.PLAYSTORE !in enabled) {
            playInstalledPackagesFlow.value = emptySet()
            return
        }
        // Direct DB read, not packageIndex.value: the flow's StateFlow cache starts empty
        // until Room emits, so a cold-start read of .value would ask Play about every
        // installed package, including ones the offline catalogue already attributes.
        val index = catalog.indexSnapshot()
        val candidates = installedRepo.apps.value
            .map { it.packageName }
            .filter { it !in index }
        if (candidates.isEmpty()) {
            playInstalledPackagesFlow.value = emptySet()
            return
        }
        // Null (lookup failed) keeps the previous attribution rather than emptying
        // the library; an answered lookup (even empty) replaces it.
        play.detailsOrNull(candidates)?.map { it.packageName }?.toSet()?.let {
            playInstalledPackagesFlow.value = it
        }
    }

    // (loadAccrescent/accrescentUpdate live in AppStoreUpdateOps.kt.)

    // --- Home ---------------------------------------------------------------------
    // Implementations live in AppStoreHomeOps.kt.

    override fun selectCategory(category: String?) {
        selectedCategoryFlow.value = category
        viewModelScope.launch {
            categoryAppsFlow.value = if (category == null) emptyList() else catalog.byCategory(category)
        }
    }

    override fun refresh() = syncSources()

    /** Re-download both offline catalogues, then reload the home rows from them. */
    // Implemented in AppStoreHomeOps.kt as a public extension (called from refresh()).

    /**
     * Turn a source on or off, and make the rest of the store agree immediately.
     *
     * Disabling drops the source's cached rows and whatever it had already contributed to the
     * screens, rather than waiting for the next sync: the point of the switch is that the store
     * stops offering that source's apps, and leaving them on screen until something else
     * happens to refresh would read as the switch not working.
     */
    fun setSourceEnabled(source: AppSource, enabled: Boolean) {
        viewModelScope.launch {
            settings.setSourceEnabled(source, enabled)
            // Computed here rather than re-read from the flow: the DataStore write has to make
            // a round trip before enabledSources reflects it, and everything below needs the
            // choice the user just made.
            val next =
                if (enabled) enabledSources.value + source else enabledSources.value - source
            catalog.purgeDisabled(next)
            if (!enabled) forgetSource(source)
            categoriesFlow.value = catalog.categories()
            loadHome(next)
            loadAccrescent(next)
        }
    }

    /** Drop what a source had already contributed to the screens. */
    private fun forgetSource(source: AppSource) {
        when (source) {
            AppSource.PLAYSTORE -> {
                playSectionsFlow.value = emptyList()
                playFullClustersFlow.value = emptyMap()
                playUpdatesFlow.value = emptyList()
                playInstalledPackagesFlow.value = emptySet()
            }
            AppSource.ACCRESCENT -> {
                accrescentAppsFlow.value = emptyList()
                accrescentPackagesFlow.value = emptySet()
                accrescentUpdatesFlow.value = emptyList()
            }
            // The offline sources have no in-memory rows of their own: browse, search and the
            // update check all read the Room cache that purgeDisabled just emptied.
            else -> Unit
        }
    }

    // --- Search -----------------------------------------------------------------------
    // Bodies live in AppStoreSearchOps.kt; these overrides keep interface conformance.

    override fun setSearch(query: String) = setSearchImpl(query)

    override fun setSearchFilter(filter: SourceFilter) {
        searchFilterFlow.value = filter
    }

    // --- Detail -----------------------------------------------------------------------
    // Bodies live in AppStoreDetailOps.kt as public extensions
    // (called from MainActivity + AppDetailPage via the concrete class).

    // --- Actions ----------------------------------------------------------------------
    // Bodies live in AppStoreActionOps.kt; these overrides keep interface conformance.

    override fun install(app: UnifiedApp) = installImpl(app)

    override fun dismissInstallFailure(packageName: String) = installer.dismissFailure(packageName)

    override fun openApp(packageName: String) = openAppImpl(packageName)

    override fun uninstallApp(packageName: String) = uninstallAppImpl(packageName)

    override fun openInPlayStore(packageName: String) = openInPlayStoreImpl(packageName)

    override fun openInBrowser(url: String) = openInBrowserImpl(url)

    override fun shareApp(app: UnifiedApp) = shareAppImpl(app)

    override fun sendToWatch(app: UnifiedApp) = wearSync.sendToWatch(app)

    override fun requestWatchInstall(packageName: String) =
        wearSync.requestInstall(packageName)

    override fun restoreApp(packageName: String) = restoreAppImpl(packageName)

    override fun archiveApp(packageName: String) = archiveAppImpl(packageName)

    // --- Updates ----------------------------------------------------------------------
    // Bodies live in AppStoreUpdateOps.kt; these overrides keep interface conformance.

    override fun checkForUpdates() = checkForUpdatesImpl()

    /**
     * Update everything, and report the run once when it is over.
     *
     * Sequential on purpose: updates this store isn't the update owner of still get a
     * system confirmation dialog, and firing them concurrently buries the user in prompts.
     *
     * The reporting is the other half of issue #630. A run used to say nothing itself and
     * let each app's failure raise its own snackbar, so a phone whose updates were all
     * failing the same way — Play refusing the lot for going too fast, typically — showed
     * the user the same error once per app. Now the failures are collected and summarised,
     * and a reason that keeps coming back ends the run rather than being demonstrated
     * another dozen times.
     */
    override fun updateAll() = updateAllImpl()

    /** Turn fully unattended (no-tap) background update installation on or off. */
    fun setAutoInstallUpdates(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoInstallUpdates(enabled) }
    }

    /**
     * Re-read background-check reality for the settings status row.
     *
     * Three independent facts, each with its own failure mode: the persisted
     * background last-run time (maxed with this process's foreground checks, so
     * "last checked" is whichever ran most recently), the live WorkManager state
     * of the unique periodic work (blocking query, hence IO), and the OS
     * background-restriction flag via the public ActivityManager API. No hidden
     * APIs — hibernation itself is not directly queryable, so its absence shows
     * up as missing scheduled work plus a stale last-check time.
     */
    fun refreshUpdateCheckStatus() {
        viewModelScope.launch {
            val (backgroundLast, workerState) = withContext(Dispatchers.IO) {
                UpdateCheckWorker.lastCheckTimeMs(context) to
                    UpdateCheckWorker.workerStateNow(context)
            }
            val restricted = runCatching {
                context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted
            }.getOrNull() == true
            updateCheckStatusFlow.value = UpdateCheckStatus(
                lastCheckMs = maxOf(backgroundLast, lastUpdateCheckFlow.value),
                scheduled = workerState != null,
                workerState = workerState?.name,
                backgroundRestricted = restricted,
            )
        }
    }

    // --- Library ------------------------------------------------------------------------

    override fun setLibraryFilter(filter: SourceFilter) {
        libraryFilterFlow.value = filter
    }

    // --- Helpers --------------------------------------------------------------------------

    internal fun startActivity(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    internal fun String.toUri(): Uri = Uri.parse(this)

    /** An installed package as a listing, for the library screen. */
    private fun InstalledInfo.toUnifiedApp(source: AppSource) = UnifiedApp(
        packageName = packageName,
        source = source,
        name = name,
        versionName = versionName,
        versionCode = versionCode,
        lastUpdated = lastUpdateTime,
    )

    private data class RowChrome(
        val installed: List<InstalledInfo> = emptyList(),
        val installedPackages: Set<String> = emptySet(),
        val icons: Map<String, Drawable> = emptyMap(),
        val stages: Map<String, InstallStage> = emptyMap(),
    )

    /** Newest builds per offline repo, one home row each. */
    private data class RecentRows(
        val modern: List<UnifiedApp> = emptyList(),
        val proprietary: List<UnifiedApp> = emptyList(),
        val fdroid: List<UnifiedApp> = emptyList(),
        val izzy: List<UnifiedApp> = emptyList(),
    )

    private data class LibraryInputs(
        val index: Map<String, com.vayunmathur.appstore.data.PackageIndexRow> = emptyMap(),
        val playPackages: Set<String> = emptySet(),
        val accrescentPackages: Set<String> = emptySet(),
        val filter: SourceFilter = SourceFilter.ALL,
        val enabled: Set<AppSource> = emptySet(),
    )

    private data class HomeChrome(
        val updateCount: Int,
        val isSyncing: Boolean,
        val isLoading: Boolean,
        val message: String,
    )

    internal companion object {
        internal const val SEARCH_DEBOUNCE_MS = 350L
        internal const val INSTALL_SETTLE_MS = 1_500L
        /** Per-repo cap for the home rows; the lists stay additive. */
        internal const val RECENT_PER_SOURCE_LIMIT = 20
        internal const val CAROUSEL_LIMIT = 20
        internal const val PLAY_CLUSTER_LIMIT = 4

        /**
         * How many times in a row an update may fail for the same reason before the rest
         * of the run is abandoned. Three is enough to tell a bad app from a bad afternoon.
         */
    internal const val REPEATED_FAILURE_LIMIT = 3
    }
}

/** Factory creating AppStoreViewModel with its context and database. */
class AppStoreViewModelFactory(
    private val context: Context,
    private val db: AppDatabase,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        AppStoreViewModel(context.applicationContext as Application, db) as T
}
