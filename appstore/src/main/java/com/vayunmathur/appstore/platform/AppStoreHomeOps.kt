package com.vayunmathur.appstore.platform
import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.DownloadCache
import com.vayunmathur.appstore.data.SyncReport
import com.vayunmathur.appstore.data.SyncStep
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.UpdateCheckWorker
import com.vayunmathur.appstore.data.deduplicateCatalogAndRemote
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

// ---- Home ----
// Moved from AppStoreViewModel.kt (FileLength split); behavior identical.

/**
 * Cold-start initialisation: hydrate local state (enabled sources, Room recents,
 * categories, installed packages) and release `Route.Loading` via `hasLoadedFlow`
 * before running any network work (Play restore/clusters, Play installed attribution).
 */
internal suspend fun AppStoreViewModel.initializeStore() {
    // Crash-orphaned APKs sweep off the startup critical path: a dead install
    // attempt's staged files are garbage, and the 24h age gate keeps this from
    // racing anything this process started (#871).
    viewModelScope.launch(Dispatchers.IO) {
        DownloadCache.sweepStale(context.cacheDir)
    }
    var enabled = emptySet<AppSource>()
    try {
        // The persisted choice rather than the flow's optimistic default: a source the
        // user switched off must not be contacted once on every cold start while the
        // stored value is still on its way.
        enabled = settings.readEnabledSources()
        // Drop disabled sources' cached rows before anything reads the catalogue:
        // sync only purges when it runs, and a non-empty cache skips the startup
        // sync entirely, so without this a disabled offline source's rows survive
        // every restart and keep feeding search, updates and the library (#845).
        catalog.purgeDisabled(enabled)
        val selectedCategory = selectedCategoryFlow.value
        coroutineScope {
            val installedJob =
                async {
                    installedRepo.refresh()
                    hasLoadedLibraryFlow.value = true
                }
            val categoriesJob = async { catalog.categories() }
            val categoryAppsJob =
                selectedCategory?.let { category ->
                    async { catalog.byCategory(category) }
                }
            val recentsJob = async { loadOfflineRecents(enabled) }
            installedJob.await()
            categoriesFlow.value = categoriesJob.await()
            if (categoryAppsJob != null) {
                categoryAppsFlow.value = categoryAppsJob.await()
            }
            recentsJob.await()
        }
        if (AppSource.PROPRIETARY in enabled) isLoadingHomeFlow.value = true
        syncIfNeverSynced(enabled)
        // Restore any active search query persisted across process death.
        queryFlow.value.takeIf { it.isNotBlank() }?.let { setSearch(it) }
        // Let the eager StateFlow combine pipeline deliver the loaded local rows into
        // home.value before Route.Loading resolves to Route.Home.
        yield()
    } finally {
        hasLoadedFlow.value = true
    }
    if (AppSource.PROPRIETARY in enabled) {
        try {
            loadPlayHomeSections()
        } finally {
            isLoadingHomeFlow.value = false
        }
    }
    refreshPlayInstalledPackages(enabled)
}

/**
 * Ask the first-party Proprietary proxy which installed packages it hosts, for library attribution.
 *
 * Only packages no offline source lists are worth asking about — the rest are
 * already attributed. A transient failure (null) leaves the previous answer in place
 * rather than emptying the library.
 */
internal suspend fun AppStoreViewModel.refreshPlayInstalledPackages(enabled: Set<AppSource> = enabledSources.value) {
    if (AppSource.PROPRIETARY !in enabled) {
        playInstalledPackagesFlow.value = emptySet()
        return
    }
    // Direct DB read, not packageIndex.value: the flow's StateFlow cache starts empty
    // until Room emits, so a cold-start read of .value would ask the proxy about every
    // installed package, including ones the offline catalogue already attributes.
    val index = catalog.indexSnapshot()
    val candidates =
        installedRepo.apps.value
            .map { it.packageName }
            .filter { it !in index }
    if (candidates.isEmpty()) {
        playInstalledPackagesFlow.value = emptySet()
        return
    }
    // Null (lookup failed) keeps the previous attribution rather than emptying
    // the library; an answered lookup (even empty) replaces it.
    play.checkUpdates(candidates)?.map { it.packageName }?.toSet()?.let {
        playInstalledPackagesFlow.value = it
    }
}

/**
 * Fill the home screen.
 *
 * The offline rows come straight from Room and are already on screen by the time this
 * runs; when the unified Proprietary source is enabled, this also refreshes chart
 * clusters from `static.maproj.org/play/v1/charts.json`. A network failure leaves the
 * offline rows untouched.
 */
internal suspend fun AppStoreViewModel.loadHome(enabled: Set<AppSource> = enabledSources.value) {
    isLoadingHomeFlow.value = true
    try {
        loadOfflineRecents(enabled)
        if (AppSource.PROPRIETARY !in enabled) return
        loadPlayHomeSections()
    } finally {
        isLoadingHomeFlow.value = false
    }
}

internal suspend fun AppStoreViewModel.loadOfflineRecents(enabled: Set<AppSource>) =
    coroutineScope {
        fun recentAsync(source: AppSource) =
            async {
                if (source in enabled) {
                    catalog.recentlyUpdatedBySource(source, AppStoreViewModel.RECENT_PER_SOURCE_LIMIT)
                } else {
                    emptyList()
                }
            }
        val modern = recentAsync(AppSource.MODERN_APPS)
        val fdroid = recentAsync(AppSource.FDROID)
        val izzy = recentAsync(AppSource.IZZY)
        val accrescent = recentAsync(AppSource.ACCRESCENT)
        val proprietary = recentAsync(AppSource.PROPRIETARY)
        val watchFaces = recentAsync(AppSource.WATCH_FACES)

        val modernList = modern.await()
        val fdroidList = fdroid.await()
        val izzyList = izzy.await()
        val accrescentList = accrescent.await()
        val proprietaryList = proprietary.await()
        val watchFacesList = watchFaces.await()

        modernRecentFlow.value = modernList
        fdroidRecentFlow.value = fdroidList
        izzyRecentFlow.value = izzyList
        accrescentAppsFlow.value = accrescentList
        proprietaryRecentFlow.value = proprietaryList
        watchFacesRecentFlow.value = watchFacesList
        recentlyUpdatedFlow.value = modernList + proprietaryList + accrescentList + fdroidList + izzyList
    }

internal suspend fun AppStoreViewModel.loadPlayHomeSections() {
    val cachedProprietary = proprietaryRecentFlow.value.associateBy { it.packageName }
    val clusters =
        play
            .topCharts()
            .filter { it.apps.isNotEmpty() }
            .take(AppStoreViewModel.PLAY_CLUSTER_LIMIT)
            .map { cluster ->
                val resolvedApps =
                    cluster.apps.map { app ->
                        val local = cachedProprietary[app.packageName]
                        if (local != null) {
                            deduplicateCatalogAndRemote(listOf(local), listOf(app)).first()
                        } else {
                            app
                        }
                    }
                cluster.copy(apps = resolvedApps.distinctBy { it.packageName })
            }
    playFullClustersFlow.value =
        clusters.associate { cluster ->
            val sectionId = "play-${cluster.id.ifBlank { cluster.title }}"
            sectionId to cluster.apps
        }
    playSectionsFlow.value =
        clusters.map { cluster ->
            val title = cluster.title.ifBlank { context.getString(R.string.section_play_top_charts) }
            AppSection(
                id = "play-${cluster.id.ifBlank { title }}",
                title = title,
                apps = cluster.apps.take(AppStoreViewModel.CAROUSEL_LIMIT),
            )
        }
}

internal fun AppStoreViewModel.observeWearCatalog() {
    viewModelScope.launch {
        combine(
            catalog.modernApps,
            catalog.watchFeatureApps,
        ) { modern, watchFeature ->
            buildWearCatalogApps(modern, watchFeature)
        }.collect { apps ->
            // Skip empty initial emissions before Room/home finishes loading so
            // startup never wipes the watch's persisted catalog.
            if (apps.isNotEmpty()) {
                wearSync.syncCatalog(apps)
            }
        }
    }
}

/**
 * Candidate listings for the watch catalog before [WearSyncManager] filters
 * [AppSource.MODERN_APPS] against [DefaultRepos.WATCH_VARIANTS]: only Modern
 * Apps (which may have watch builds in `fdroid-watch/repo`) and listings from
 * other sources that explicitly declare `android.hardware.type.watch`. Phone-only
 * feeds (Proprietary Play mirror, Play clusters, Accrescent, general F-Droid/Izzy
 * recents) are never offered to the watch.
 */
internal fun buildWearCatalogApps(
    modern: List<UnifiedApp>,
    watchFeatureApps: List<UnifiedApp>,
): List<UnifiedApp> =
    buildList {
        addAll(modern)
        addAll(watchFeatureApps)
    }.distinctBy { it.packageName }

internal fun AppStoreViewModel.buildSections(
    modern: List<UnifiedApp>,
    modernRecent: List<UnifiedApp>,
    proprietaryRecent: List<UnifiedApp>,
    fdroidRecent: List<UnifiedApp>,
    izzyRecent: List<UnifiedApp>,
    playSections: List<AppSection>,
    accrescent: List<UnifiedApp>,
    categoryApps: List<UnifiedApp>,
    category: String?,
    watchFaces: List<UnifiedApp> = emptyList(),
): List<AppSection> {
    // A chosen category replaces the browsing rows: the user asked a narrow question
    // and a wall of unrelated carousels underneath it is just noise.
    if (category != null) {
        return listOf(
            AppSection(
                id = "category",
                title = category,
                apps = categoryApps,
                layout = SectionLayout.LIST,
                subtitle = context.getString(R.string.section_category_subtitle),
            ),
        )
    }
    // Each offline repo gets its own row — Modern Apps, the proprietary mirror and
    // F-Droid are never mixed into one "recent" list.
    return listOfNotNull(
        modernSection(modern, modernRecent),
        recentSection("proprietary-recent", R.string.section_proprietary_recent, proprietaryRecent),
        // Watch faces: the caller passes rows only while a watch is
        // connected and the source is on, so empty simply omits the row.
        recentSection(
            "watch-faces",
            R.string.section_watch_faces,
            watchFaces,
            subtitleRes = R.string.section_watch_faces_subtitle,
        ),
    ) + playSections +
        listOfNotNull(
            recentSection(
                "accrescent",
                R.string.section_accrescent,
                accrescent,
                subtitleRes = R.string.section_accrescent_subtitle,
            ),
            recentSection("fdroid-recent", R.string.section_fdroid_recent, fdroidRecent),
            recentSection("izzy-recent", R.string.section_izzy_recent, izzyRecent),
        )
}

private fun AppStoreViewModel.modernSection(
    modern: List<UnifiedApp>,
    modernRecent: List<UnifiedApp>,
): AppSection? =
    when {
        modernRecent.isNotEmpty() ->
            AppSection(
                id = "modern-recent",
                title = context.getString(R.string.section_modern_apps_recent),
                apps = modernRecent,
                subtitle = context.getString(R.string.section_modern_apps_recent_subtitle),
            )
        modern.isNotEmpty() ->
            AppSection(
                id = "modern",
                title = context.getString(R.string.section_modern_apps),
                apps = modern,
                subtitle = context.getString(R.string.section_modern_apps_subtitle),
            )
        else -> null
    }

private fun AppStoreViewModel.recentSection(
    id: String,
    titleRes: Int,
    apps: List<UnifiedApp>,
    subtitleRes: Int? = null,
): AppSection? {
    if (apps.isEmpty()) return null
    return AppSection(
        id = id,
        title = context.getString(titleRes),
        apps = apps,
        subtitle = subtitleRes?.let { context.getString(it) },
    )
}

/**
 * Populate the offline catalogues the first time the store is opened.
 *
 * Nothing else fetches them on startup: the periodic
 * [com.vayunmathur.appstore.work.UpdateCheckWorker] may be hours away. That
 * left a fresh install showing an empty store until the user thought to pull to refresh.
 *
 * Keyed off the catalogue being empty rather than a "first run" flag, so it also recovers
 * a store whose first sync failed or whose data was cleared - and so it stays quiet on
 * every later launch, when re-fetching two full catalogues on the user's connection would
 * be a poor trade for data that is at most a few hours stale.
 */
internal fun AppStoreViewModel.syncIfNeverSynced(enabled: Set<AppSource>) {
    // Sync if any enabled offline source has an empty cache (e.g. fresh install,
    // repo URL migration, or a source that previously failed to sync), not only when
    // every offline source is empty together.
    val missingEnabledOffline =
        (AppSource.MODERN_APPS in enabled && modernRecentFlow.value.isEmpty()) ||
            (AppSource.PROPRIETARY in enabled && proprietaryRecentFlow.value.isEmpty()) ||
            (AppSource.ACCRESCENT in enabled && accrescentAppsFlow.value.isEmpty()) ||
            (AppSource.FDROID in enabled && fdroidRecentFlow.value.isEmpty()) ||
            (AppSource.IZZY in enabled && izzyRecentFlow.value.isEmpty())
    if (!missingEnabledOffline) return
    syncSources()
}

/**
 * Fill the Browse page with the full catalogue behind [sectionId] — the
 * argument of `Route.Browse`.
 *
 * Each home carousel is a capped slice — the 20 newest builds, the first 20
 * tiles. Browse lists literally every app behind that section, A–Z: the whole
 * offline repo for an offline row, the whole paged catalogue for Accrescent,
 * the uncapped cluster for a Play row. The rows use the same [AppRow] as
 * search.
 *
 * The section the id names is looked up in the home state that produced it
 * (its title and, for a Play row, its capped apps are the fallback), so the
 * entry binds only to its route argument: a restored Browse entry re-resolves
 * the section it names instead of reading whatever section a ViewModel flow
 * last held. Known offline ids also resolve if home has not rebuilt the row
 * yet; a category section's name is its title, which only the home row knows,
 * so an unrestorable category id settles empty rather than guessing.
 */
fun AppStoreViewModel.loadBrowse(sectionId: String) {
    browseJob?.cancel()
    val section = home.value.sections.find { it.id == sectionId }
    val title = section?.title ?: browseFallbackTitle(sectionId)
    browseContentFlow.value =
        BrowseUiState(
            sectionId = sectionId,
            title = title,
            apps = emptyList(),
            isLoading = true,
        )
    browseJob =
        viewModelScope.launch {
            val apps =
                when {
                    sectionId == "category" ->
                        // The row's own list is the fallback: a sync pruning the
                        // cache mid-load must not empty a section the user is in.
                        section?.let { catalog.allByCategory(it.title).ifEmpty { it.apps } }
                            ?: emptyList()
                    sectionId == "modern" || sectionId == "modern-recent" ->
                        catalog.allBySource(AppSource.MODERN_APPS)
                    sectionId == "proprietary-recent" ->
                        catalog.allBySource(AppSource.PROPRIETARY)
                    sectionId == "fdroid-recent" ->
                        catalog.allBySource(AppSource.FDROID)
                    sectionId == "izzy-recent" ->
                        catalog.allBySource(AppSource.IZZY)
                    sectionId == "accrescent" ->
                        catalog.allBySource(AppSource.ACCRESCENT)
                    sectionId == "watch-faces" ->
                        // Same gate as the home row: a Browse entry restored after
                        // the watch disconnected (or the source was switched off)
                        // settles empty rather than listing unavailable faces.
                        if (com.vayunmathur.appstore.data.WatchFaces.visible(
                                settings.readEnabledSources(),
                                wearSync.watchConnected.value,
                            )
                        ) {
                            catalog.allBySource(AppSource.WATCH_FACES)
                        } else {
                            emptyList()
                        }
                    else ->
                        playFullClustersFlow.value[sectionId] ?: section?.apps ?: emptyList()
                }
            // A section tapped twice in a row re-resolves: the visible row may predate a
            // sync, and stale full lists are worse than a re-read.
            browseContentFlow.value =
                BrowseUiState(
                    sectionId = sectionId,
                    title = title,
                    apps = apps.sortedBy { it.name.lowercase() },
                    isLoading = false,
                )
        }
}

/** Title for a known section id when home has not (re)built its row yet. */
private fun AppStoreViewModel.browseFallbackTitle(sectionId: String): String =
    when (sectionId) {
        "modern", "modern-recent" -> context.getString(R.string.section_modern_apps_recent)
        "proprietary-recent" -> context.getString(R.string.section_proprietary_recent)
        "fdroid-recent" -> context.getString(R.string.section_fdroid_recent)
        "izzy-recent" -> context.getString(R.string.section_izzy_recent)
        "accrescent" -> context.getString(R.string.section_accrescent)
        "watch-faces" -> context.getString(R.string.section_watch_faces)
        "play-top" -> context.getString(R.string.section_play_top_charts)
        else -> sectionId.removePrefix("play-")
    }

/** Re-download both offline catalogues, then reload the home rows from them. */
fun AppStoreViewModel.syncSources() {
    if (isSyncingFlow.value) return
    isSyncingFlow.value = true
    viewModelScope.launch {
        // The persisted choice, not the flow's optimistic default: a manual sync fired
        // on a cold start must not re-fetch a source the user switched off (#845).
        var enabled = emptySet<AppSource>()
        val report =
            try {
                enabled = settings.readEnabledSources()
                catalog.sync(enabled) { step ->
                    statusMessageFlow.value = context.getString(syncStepStringRes(step))
                }
            } finally {
                statusMessageFlow.value = ""
                isSyncingFlow.value = false
            }
        AppMessages.show(syncReportMessage(report, enabled))

        // Prune stale Play attribution/updates for packages now owned by an offline repo.
        val syncedIndex = catalog.indexSnapshot()
        playUpdatesFlow.value = playUpdatesFlow.value.filterNot { it.packageName in syncedIndex }
        playInstalledPackagesFlow.value =
            playInstalledPackagesFlow.value.filterNotTo(mutableSetOf()) {
                it in syncedIndex
            }

        categoriesFlow.value = catalog.categories()
        loadHome(enabled)
        installedRepo.refresh()
        wearSync.refreshWatchVariants(forceRefresh = true)
    }
}

private fun syncStepStringRes(step: SyncStep): Int =
    when (step) {
        SyncStep.FDROID -> R.string.sync_step_fdroid
        SyncStep.IZZY -> R.string.sync_step_izzy
        SyncStep.ACCRESCENT -> R.string.sync_in_progress
        SyncStep.MODERN_APPS -> R.string.sync_step_modern_apps
        SyncStep.PROPRIETARY -> R.string.sync_step_proprietary
        SyncStep.WATCH_FACES -> R.string.sync_step_watch_faces
    }

internal fun AppStoreViewModel.syncReportMessage(
    report: SyncReport,
    enabled: Set<AppSource>,
): String {
    val counts =
        listOf(
            report.fdroidCount,
            report.modernCount,
            report.proprietaryCount,
            report.izzyCount,
            report.accrescentCount,
            report.watchFacesCount,
        )
    return when {
        report.allSkipped -> context.getString(R.string.sync_all_sources_off)
        !report.anyFailed -> {
            val synced = counts.sumOf { it ?: 0 }
            context.resources.getQuantityString(R.plurals.sync_done, synced, synced)
        }
        counts.all { it == null } -> context.getString(R.string.sync_failed_all)
        report.fdroidCount == null && AppSource.FDROID in enabled ->
            context.getString(R.string.sync_failed_fdroid)
        report.izzyCount == null && AppSource.IZZY in enabled ->
            context.getString(R.string.sync_failed_izzy)
        report.proprietaryCount == null && AppSource.PROPRIETARY in enabled ->
            context.getString(R.string.sync_failed_proprietary)
        report.modernCount == null && AppSource.MODERN_APPS in enabled ->
            context.getString(R.string.sync_failed_modern_apps)
        else -> context.getString(R.string.sync_failed_all)
    }
}

/** Drop what a source had already contributed to the screens. */
internal fun AppStoreViewModel.forgetSourceImpl(source: AppSource) {
    when (source) {
        AppSource.PROPRIETARY -> {
            proprietaryRecentFlow.value = emptyList()
            playSectionsFlow.value = emptyList()
            playFullClustersFlow.value = emptyMap()
            playUpdatesFlow.value = emptyList()
            playInstalledPackagesFlow.value = emptySet()
            play.clearError()
        }
        AppSource.ACCRESCENT -> {
            accrescentAppsFlow.value = emptyList()
        }
        // The offline sources have no in-memory rows of their own: browse, search and the
        // update check all read the Room cache that purgeDisabled just emptied.
        else -> Unit
    }
}
