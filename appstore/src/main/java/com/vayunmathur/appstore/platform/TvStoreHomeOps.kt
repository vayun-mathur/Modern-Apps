package com.vayunmathur.appstore.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.DownloadCache
import com.vayunmathur.appstore.data.SyncReport
import com.vayunmathur.appstore.data.SyncStep
import com.vayunmathur.appstore.data.play.PlayAuthState
import com.vayunmathur.appstore.data.priority
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

// ---- TV home + first-sync bodies ----
// Moved from TvStoreViewModel.kt (LargeClass split); behavior identical.

private val TV_OFFLINE_SOURCES =
    setOf(
        DefaultRepos.FDROID.source,
        DefaultRepos.MODERN_APPS.source,
        DefaultRepos.PROPRIETARY.source,
        DefaultRepos.IZZY.source,
        DefaultRepos.ACCRESCENT.source,
    )

private val TV_OFFLINE_CATALOG_SOURCES =
    listOf(
        AppSource.FDROID,
        AppSource.MODERN_APPS,
        AppSource.PROPRIETARY,
        AppSource.IZZY,
        AppSource.ACCRESCENT,
    )

/**
 * Cold-start initialisation for TV, mirroring the phone's `initializeStore`:
 * hydrate local state (enabled sources, Room recents, categories, installed
 * packages) in parallel and release `hasLoadedFlow` before running any network
 * work (first-run repo sync, Play restore/clusters, Play installed attribution).
 */
internal suspend fun TvStoreViewModel.initializeStore() {
    // Crash-orphaned APKs sweep off the startup critical path: a dead install
    // attempt's staged files are garbage, and the 24h age gate keeps this from
    // racing anything this process started (#871).
    viewModelScope.launch(Dispatchers.IO) {
        DownloadCache.sweepStale(context.cacheDir)
    }
    var enabled = emptySet<AppSource>()
    var hasLocalOffline = false
    try {
        enabled = settings.readEnabledSources() - AppSource.WATCH_FACES
        enabledSourcesFlow.value = enabled
        // Drop disabled sources' cached rows before anything reads the catalogue:
        // sync only purges when it runs, so a disabled offline source's rows would
        // otherwise survive every restart underneath the toggle (#845).
        catalog.purgeDisabled(enabled)
        coroutineScope {
            val installedJob =
                async {
                    installedRepo.refresh()
                    hasLoadedLibraryFlow.value = true
                }
            val categoriesJob = async { catalog.categories() }
            val localSectionsJob = async { buildLocalTvHomeSections(enabled) }
            installedJob.await()
            categoriesFlow.value = categoriesJob.await()
            val localSections = localSectionsJob.await()
            hasLocalOffline =
                localSections.any {
                    it.source != null && it.source in TV_OFFLINE_SOURCES
                }
            publishTvSections(localSections)
        }
        val needsFirstSync = !hasLocalOffline && enabled.intersect(TV_OFFLINE_SOURCES).isNotEmpty()
        val needsPlay = AppSource.PLAYSTORE in enabled
        if (!needsFirstSync && !needsPlay) {
            isLoadingFlow.value = false
        }
        yield()
    } finally {
        hasLoadedFlow.value = true
    }

    val needsFirstSync = !hasLocalOffline && enabled.intersect(TV_OFFLINE_SOURCES).isNotEmpty()
    val needsPlay = AppSource.PLAYSTORE in enabled
    try {
        if (needsFirstSync) {
            runFirstSync(enabled, manageLoading = false)
        }
        if (needsPlay) {
            play.restore()
        }
        if (needsFirstSync || needsPlay) {
            refreshHomeSections(enabled)
        }
        refreshPlayInstalledPackages(enabled)
    } finally {
        isLoadingFlow.value = false
    }
}

/**
 * Populate the offline catalogues the first time the TV store is opened.
 *
 * Same contract as the phone's `syncIfNeverSynced`: keyed off the catalogue being
 * empty rather than a first-run flag, so it also recovers a store whose first sync
 * failed or whose data was cleared — and stays quiet on every later launch, when
 * re-fetching full catalogues would be a poor trade for at-most-hours-stale data.
 * Progress reports through the existing status line the browse screen already shows.
 */
internal suspend fun TvStoreViewModel.syncIfNeverSyncedImpl() {
    val enabled = enabledSourcesFlow.value - AppSource.WATCH_FACES
    if (enabled.intersect(TV_OFFLINE_SOURCES).isEmpty()) return
    if (hasOfflineCatalogue()) return
    runFirstSync(enabled, manageLoading = true)
}

private suspend fun TvStoreViewModel.hasOfflineCatalogue(): Boolean =
    TV_OFFLINE_CATALOG_SOURCES.any { catalog.recentlyUpdatedBySource(it, 1).isNotEmpty() }

private suspend fun TvStoreViewModel.runFirstSync(
    enabled: Set<AppSource>,
    manageLoading: Boolean,
) {
    if (manageLoading) isLoadingFlow.value = true
    val report =
        try {
            catalog.sync(enabled) { step ->
                statusMessageFlow.value = context.getString(tvSyncStepStringRes(step))
            }
        } finally {
            statusMessageFlow.value = ""
            if (manageLoading) isLoadingFlow.value = false
        }
    AppMessages.show(tvSyncReportMessage(report, enabled))
}

private fun tvSyncStepStringRes(step: SyncStep): Int =
    when (step) {
        SyncStep.FDROID -> R.string.sync_step_fdroid
        SyncStep.IZZY -> R.string.sync_step_izzy
        SyncStep.ACCRESCENT -> R.string.sync_in_progress
        SyncStep.MODERN_APPS -> R.string.sync_step_modern_apps
        SyncStep.PROPRIETARY -> R.string.sync_step_proprietary
        SyncStep.WATCH_FACES -> R.string.sync_step_watch_faces
    }

internal fun TvStoreViewModel.tvSyncReportMessage(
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

/**
 * Fill the home rows from the TV-filtered catalogue: one section per source with
 * the phone's own titles and subtitles, capped at two grid rows each.
 *
 * A chosen category replaces the browsing rows, mirroring the phone: the user asked
 * a narrow question and a wall of unrelated sections underneath is just noise.
 */
internal fun TvStoreViewModel.loadHomeImpl() {
    viewModelScope.launch {
        loadHomeSuspend()
    }
}

internal suspend fun TvStoreViewModel.loadHomeSuspend() {
    isLoadingFlow.value = true
    try {
        refreshHomeSections(enabledSourcesFlow.value - AppSource.WATCH_FACES)
    } finally {
        isLoadingFlow.value = false
    }
}

private suspend fun TvStoreViewModel.refreshHomeSections(enabled: Set<AppSource>) {
    val category = selectedCategoryFlow.value
    if (category != null) {
        showCategoryHome(category)
        return
    }
    coroutineScope {
        val categoriesJob = async { catalog.categories() }
        val sectionsJob = async { buildTvHomeSections(enabled) }
        categoriesFlow.value = categoriesJob.await()
        publishTvSections(sectionsJob.await())
    }
}

private fun TvStoreViewModel.publishTvSections(sections: List<TvSection>) {
    // Same precedence the phone uses: the surviving row's source decides the
    // download-and-verify path, so cross-source duplicates resolve identically.
    sectionsFlow.value =
        sections.map { section ->
            section.copy(
                apps =
                    section.apps
                        .sortedBy { it.source.priority }
                        .distinctBy { it.packageName },
            )
        }
}

private suspend fun TvStoreViewModel.showCategoryHome(category: String) {
    val apps = categoryAppsFlow.value.ifEmpty { catalog.allByCategory(category) }
    categoryAppsFlow.value = apps
    sectionsFlow.value =
        listOf(
            TvSection(
                id = "category",
                title = category,
                subtitle = context.getString(R.string.section_category_subtitle),
                apps = apps,
            ),
        )
}

/** Local-only TV home rows (Room catalogue): zero network work. */
private suspend fun TvStoreViewModel.buildLocalTvHomeSections(enabled: Set<AppSource>): List<TvSection> =
    coroutineScope {
        val modernJob = async { modernHomeSection(enabled) }
        val offlineJob = async { offlineRows(enabled, TvStoreViewModel.ROW_LIMIT) }
        buildList {
            modernJob.await()?.let { add(it) }
            addAll(offlineJob.await())
        }
    }

private suspend fun TvStoreViewModel.buildTvHomeSections(enabled: Set<AppSource>): List<TvSection> =
    coroutineScope {
        val modernJob = async { modernHomeSection(enabled) }
        val offlineJob = async { offlineRows(enabled, TvStoreViewModel.ROW_LIMIT) }
        val playJob = async { playHomeSections(enabled) }
        buildList {
            modernJob.await()?.let { add(it) }
            addAll(offlineJob.await())
            addAll(playJob.await())
        }
    }

private suspend fun TvStoreViewModel.modernHomeSection(enabled: Set<AppSource>): TvSection? {
    if (AppSource.MODERN_APPS !in enabled) return null
    val recent = catalog.recentlyUpdatedBySource(AppSource.MODERN_APPS, TvStoreViewModel.ROW_LIMIT)
    if (recent.isNotEmpty()) {
        return TvSection(
            id = "modern-recent",
            title = context.getString(R.string.section_modern_apps_recent),
            subtitle = context.getString(R.string.section_modern_apps_recent_subtitle),
            source = AppSource.MODERN_APPS,
            apps = recent,
        )
    }
    return catalog
        .allBySource(AppSource.MODERN_APPS)
        .take(TvStoreViewModel.ROW_LIMIT)
        .takeIf { it.isNotEmpty() }
        ?.let {
            TvSection(
                id = "modern",
                title = context.getString(R.string.section_modern_apps),
                subtitle = context.getString(R.string.section_modern_apps_subtitle),
                source = AppSource.MODERN_APPS,
                apps = it,
            )
        }
}

private suspend fun TvStoreViewModel.playHomeSections(enabled: Set<AppSource>): List<TvSection> {
    if (AppSource.PLAYSTORE !in enabled) return emptyList()
    val clusters =
        play
            .homeClusters()
            .filter { it.apps.isNotEmpty() }
            .take(TvStoreViewModel.CLUSTER_LIMIT)
    playFullClustersFlow.value = clusters.associate { "play-${it.title}" to it.apps }
    if (clusters.isEmpty()) {
        if (play.authState.value is PlayAuthState.Error) return emptyList()
        // Play changed its stream shape while authenticated. A top chart is one
        // request and still gives the screen something beyond this repo's
        // own dozen apps. Mirrors the phone's fallback.
        return play.topChart().takeIf { it.isNotEmpty() }?.let { chart ->
            playFullClustersFlow.value = mapOf("play-top" to chart)
            listOf(
                TvSection(
                    id = "play-top",
                    title = context.getString(R.string.section_play_top_charts),
                    source = AppSource.PLAYSTORE,
                    apps = chart.take(TvStoreViewModel.ROW_LIMIT),
                ),
            )
        } ?: emptyList()
    }
    return clusters.map { cluster ->
        TvSection(
            id = "play-${cluster.title}",
            title = cluster.title,
            source = AppSource.PLAYSTORE,
            apps = cluster.apps.take(TvStoreViewModel.ROW_LIMIT),
        )
    }
}
