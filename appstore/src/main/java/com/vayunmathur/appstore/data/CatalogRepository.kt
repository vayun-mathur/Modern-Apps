package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.appstore.domain.SearchRanking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/** Which source a sync run is currently working on, for a progress line. */
enum class SyncStep { FDROID, MODERN_APPS, PROPRIETARY, IZZY, ACCRESCENT, WATCH_FACES }

/** What one sync run managed to do, per source. */
data class SyncReport(
    val fdroidCount: Int? = null,
    /** How many F-Droid apps carry the reproducible badge this sync. */
    val fdroidReproducible: Int = 0,
    val modernCount: Int? = null,
    val proprietaryCount: Int? = null,
    /** How many Izzy apps passed the reproducible-build gate this sync. */
    val izzyCount: Int? = null,
    /** How many Accrescent apps the Accrescent mirror published this sync. */
    val accrescentCount: Int? = null,
    /** How many watch faces the Watch Faces repo published this sync. */
    val watchFacesCount: Int? = null,
    /** Sources the user has switched off, which this run skipped rather than attempted. */
    val skipped: Set<AppSource> = emptySet(),
) {
    val anyFailed: Boolean
        get() =
            (AppSource.FDROID !in skipped && fdroidCount == null) ||
                (AppSource.MODERN_APPS !in skipped && modernCount == null) ||
                (AppSource.PROPRIETARY !in skipped && proprietaryCount == null) ||
                (AppSource.IZZY !in skipped && izzyCount == null) ||
                (AppSource.ACCRESCENT !in skipped && accrescentCount == null) ||
                (AppSource.WATCH_FACES !in skipped && watchFacesCount == null)

    /** True when every offline source is switched off, so there was nothing to sync. */
    val allSkipped: Boolean
        get() = DefaultRepos.ALL.all { it.source in skipped }
}

/**
 * The offline catalogue: the F-Droid and Modern Apps repository indexes, as cached in
 * Room, plus the sync that refreshes them.
 *
 * Play is deliberately absent — it has no downloadable catalogue and is queried live (see
 * [com.vayunmathur.appstore.data.play.PlayRepository]). What lives here is everything the
 * store can answer without a network.
 *
 * Queries are targeted rather than "load every row and filter in Kotlin". The F-Droid
 * index is several thousand apps with descriptions and screenshot lists attached, and the
 * browse screen only ever shows a screenful of them.
 */
class CatalogRepository(
    context: Context,
    private val db: AppDatabase,
    scope: CoroutineScope,
    /** Test seam: lets unit tests substitute loopback signed repos while keeping production fixed. */
    private val descriptors: List<RepoDescriptor>? = null,
    /**
     * Whether this device is a TV — the only thing that may limit catalogue
     * results to TV-compatible apps and switch [AppSource.MODERN_APPS] to
     * [DefaultRepos.TV_VARIANTS]. Defaults to the device's leanback / TV mode
     * (see [com.vayunmathur.appstore.platform.FormFactor.isTv]);
     * tests fake it to pin the TV and phone behaviours.
     */
    private val isTvDevice: () -> Boolean = {
        com.vayunmathur.appstore.platform.FormFactor
            .isTv(context.applicationContext)
    },
) {
    private val appContext = context.applicationContext

    /**
     * Whether this device is a TV. Read once: the leanback feature set cannot change
     * without a reboot, and every catalogue read and sync below consults it.
     */
    private val isTv: Boolean by lazy { isTvDevice() }

    private val activeDescriptors: List<RepoDescriptor> by lazy {
        descriptors ?: DefaultRepos.forCatalog(isTv)
    }

    private data class SyncEntry(
        val step: SyncStep,
        val descriptor: RepoDescriptor,
        val provider: FDroidAppProvider,
    )

    private val syncEntries: List<SyncEntry> by lazy {
        val bySource = activeDescriptors.associateBy { it.source }
        SYNC_ORDER.mapNotNull { (step, source) ->
            bySource[source]?.let { descriptor ->
                SyncEntry(step, descriptor, FDroidAppProvider(db, appContext, descriptor))
            }
        }
    }

    private val fdroidProvider: FDroidAppProvider?
        get() = syncEntries.find { it.descriptor.source == AppSource.FDROID }?.provider

    private fun List<UnifiedApp>.filterTv(): List<UnifiedApp> = AppProvider.filterTvCompatible(isTv, this)

    val repos: StateFlow<List<RepoEntity>> =
        db.repoDao().allFlow().stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Package → what the catalogue knows about it, without the payload.
     *
     * Backs both source attribution for installed apps and the F-Droid/Modern Apps side
     * of the update check, neither of which needs a single description.
     */
    val packageIndex: StateFlow<Map<String, PackageIndexRow>> =
        db
            .cachedAppDao()
            .indexFlow()
            .map { rows -> rows.associateBy { it.packageName } }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** This repo's own apps. Small, always shown in full, so it stays a live flow. */
    val modernApps: StateFlow<List<UnifiedApp>> =
        db
            .cachedAppDao()
            .bySourceFlow(AppSource.MODERN_APPS.name)
            .map { rows -> rows.map { it.toUnifiedApp() }.filterTv() }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Cached listings from any source that explicitly declare Wear OS support. */
    val watchFeatureApps: StateFlow<List<UnifiedApp>> =
        db
            .cachedAppDao()
            .byRequiredFeatureFlow(AppProvider.FEATURE_WATCH)
            .map { rows -> rows.map { it.toUnifiedApp() } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun sourceOf(packageName: String): AppSource? =
        packageIndex.value[packageName]?.source?.let {
            runCatching { AppSource.valueOf(it) }.getOrNull()
        }

    private inline fun <T> safeQuery(
        default: T,
        block: () -> T,
    ): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            default
        }

    /** Newest builds from one offline source: each repo gets its own home row. */
    suspend fun recentlyUpdatedBySource(
        source: AppSource,
        limit: Int = 30,
    ): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            safeQuery(emptyList()) {
                db.cachedAppDao().recentlyUpdatedBySource(source.name, rowsToScan(limit)).map { it.toUnifiedApp() }
            }.filterTv().take(limit)
        }

    suspend fun byCategory(
        category: String,
        limit: Int = 60,
    ): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            safeQuery(emptyList()) {
                db.cachedAppDao().byCategory(category, rowsToScan(limit)).map { it.toUnifiedApp() }
            }.filterTv().take(limit)
        }

    /**
     * On a TV the compat filter runs after the query, so a plain LIMIT would fill a row with
     * phone apps and filter it down to almost nothing. Scan the whole source there instead.
     */
    private fun rowsToScan(limit: Int): Int = if (isTv) Int.MAX_VALUE else limit

    /**
     * Every cached row for one offline source, A→Z. Backs the Browse page, which
     * lists the whole repo rather than the home carousel's recent slice.
     */
    suspend fun allBySource(source: AppSource): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            safeQuery(emptyList()) {
                db.cachedAppDao().bySourceAll(source.name).map { it.toUnifiedApp() }
            }.filterTv()
        }

    /**
     * Every cached row in a category, A→Z. The home row caps at 60; Browse does not.
     */
    suspend fun allByCategory(category: String): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            safeQuery(emptyList()) {
                db.cachedAppDao().byCategoryAll(category).map { it.toUnifiedApp() }
            }.filterTv()
        }

    /**
     * Categories present in the catalogue, most-populated first. The "TV" category
     * is never offered as a filter: whether results are limited to TV-compatible
     * apps depends only on this device being a TV (see [filterTv]), never on a
     * chip the user taps.
     */
    suspend fun categories(): List<String> =
        withContext(Dispatchers.IO) {
            safeQuery(emptyList()) {
                db
                    .cachedAppDao()
                    .allCategoryStrings()
                    .flatMap { it.split(",") }
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .filterNot { it.equals(TV_CATEGORY, ignoreCase = true) }
                    // The Watch Faces category is the faces source's own label,
                    // not a browsable category: faces are reached through their
                    // source row (and only with a watch connected), never a chip
                    // that would list them with no watch present.
                    .filterNot { it.equals(WatchFaces.CATEGORY, ignoreCase = true) }
                    .groupingBy { it }
                    .eachCount()
                    .entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .map { it.key }
            }
        }

    suspend fun searchLocal(
        query: String,
        limit: Int = 60,
    ): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            val phrase = query.trim()
            if (phrase.isBlank()) return@withContext emptyList()
            // `LIKE '%chase mobile%'` only matches a row that holds both words together and
            // in that order, which is why a two-word query used to come back empty even
            // when each word was there. Ask per word as well, and let the ranking decide
            // what the extra hits are worth (issue #595).
            val queries = (listOf(phrase) + SearchRanking.tokenize(phrase)).distinct()
            safeQuery(emptyList()) {
                queries
                    .flatMap { db.cachedAppDao().searchAll(it, limit) }
                    .distinctBy { it.packageName }
                    .map { it.toUnifiedApp() }
            }.filterTv()
        }

    suspend fun byPackage(packageName: String): UnifiedApp? =
        withContext(Dispatchers.IO) {
            safeQuery(null) { db.cachedAppDao().byPackage(packageName)?.toUnifiedApp() }
                // Single-item form of the TV gate every other read applies via filterTv():
                // an incompatible listing resolves to null, as if it were never cached.
                ?.let { app -> AppProvider.filterTvCompatible(isTv, listOf(app)).firstOrNull() }
        }

    suspend fun byPackages(packages: List<String>): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            if (packages.isEmpty()) return@withContext emptyList()
            safeQuery(emptyList()) {
                packages
                    .chunked(SQLITE_VARIABLE_LIMIT)
                    .flatMap { db.cachedAppDao().byPackages(it) }
                    .map { it.toUnifiedApp() }
            }.filterTv()
        }

    /** Rows for packages that are installed but older than what the catalogue offers. */
    suspend fun updatesFor(installed: List<InstalledInfo>): List<UnifiedApp> {
        val index = indexSnapshot()
        val stale =
            installed
                .filter { inst ->
                    val known = index[inst.packageName] ?: return@filter false
                    known.versionCode > inst.versionCode
                }.map { it.packageName }
        return byPackages(stale).filterTv()
    }

    /**
     * Package → what the catalogue knows about it, read straight from the DB.
     *
     * One-shot checks (update checks, Play candidate filtering) must use this, not
     * [packageIndex].value: the flow's StateFlow cache starts empty until Room emits,
     * so a cold-start check reading `.value` sees no packages and asks Play about
     * every installed app — including ones the offline catalogue lists. Those phantom
     * Play rows then vanish on the next refresh once the flow has populated.
     */
    suspend fun indexSnapshot(): Map<String, PackageIndexRow> =
        withContext(Dispatchers.IO) {
            safeQuery(emptyMap()) { db.cachedAppDao().indexList().associateBy { it.packageName } }
        }

    /**
     * Refresh all offline sources.
     *
     * Order matters: `packageName` is the cache table's primary key, so when a package is
     * published by both sources the *later* upsert wins the row. Modern Apps goes last —
     * every app in this repo is also on F-Droid, and the copy signed with this store's own
     * key is the one that can be verified end to end. Proprietary goes between F-Droid
     * and Modern Apps: its allowlist is curated to avoid F-Droid overlap, and nothing
     * outranks a first-party row. Izzy goes before F-Droid: an Izzy row means an
     * independent builder reproduced that exact binary, which is a stronger statement
     * than an F-Droid source build — but its developer-held signing key must not
     * displace a first-party row.
     *
     * Each source is independent: one failing leaves the other's rows updated and its own
     * previous rows untouched, rather than aborting the whole run.
     *
     * A source missing from [enabled] is skipped and its cached rows dropped, so nothing it
     * published is still offered by browse, search or the update check.
     */
    suspend fun sync(
        enabled: Set<AppSource>,
        onProgress: (SyncStep) -> Unit = {},
    ): SyncReport =
        withContext(Dispatchers.IO) {
            val effectiveEnabled = if (isTv) enabled - AppSource.WATCH_FACES else enabled
            ensureDefaultRepos()
            purgeDisabled(effectiveEnabled)

            val enabledEntries = syncEntries.filter { it.descriptor.source in effectiveEnabled }
            // Fetch, verify, and parse all enabled repos concurrently, while reporting
            // progress in deterministic precedence order as each deferred settles.
            val prepared =
                coroutineScope {
                    enabledEntries
                        .associateWith { entry -> async { safeQuery(null) { entry.provider.prepareSync() } } }
                        .mapValues { (entry, deferred) ->
                            onProgress(entry.step)
                            deferred.await()
                        }
                }

            // Apply DB writes strictly in precedence order (PROPRIETARY -> IZZY -> FDROID ->
            // ACCRESCENT -> WATCH_FACES -> MODERN_APPS). Packages already owned by higher-priority enabled
            // repos that are not rewriting their rows this run (unchanged, empty, or failed)
            // are protected so a lower-priority repo updating never clobbers them.
            val counts = mutableMapOf<SyncStep, Int?>()
            for ((index, entry) in enabledEntries.withIndex()) {
                val outcome = prepared[entry]
                counts[entry.step] =
                    if (outcome == null) {
                        null
                    } else {
                        val protectedUrls =
                            enabledEntries
                                .drop(index + 1)
                                .filter { higher ->
                                    val higherOutcome = prepared[higher]
                                    higherOutcome !is FDroidAppProvider.PreparedSync.Updated ||
                                        higherOutcome.apps.isEmpty()
                                }.map { it.descriptor.url }
                        val protectedPackages =
                            if (protectedUrls.isEmpty()) {
                                emptySet()
                            } else {
                                safeQuery(emptySet()) { db.cachedAppDao().packagesByRepos(protectedUrls).toSet() }
                            }
                        safeQuery(null) { entry.provider.applyPreparedSync(outcome, protectedPackages) }
                    }
            }

            val syncedSources = enabledEntries.mapTo(mutableSetOf()) { it.descriptor.source }
            SyncReport(
                fdroidCount = counts[SyncStep.FDROID],
                fdroidReproducible = fdroidProvider?.lastReproducibleCount ?: 0,
                modernCount = counts[SyncStep.MODERN_APPS],
                proprietaryCount = counts[SyncStep.PROPRIETARY],
                izzyCount = counts[SyncStep.IZZY],
                accrescentCount = counts[SyncStep.ACCRESCENT],
                watchFacesCount = counts[SyncStep.WATCH_FACES],
                skipped =
                    DefaultRepos.ALL.mapNotNullTo(mutableSetOf()) {
                        it.source.takeIf { source -> source !in syncedSources }
                    },
            )
        }

    /**
     * Drop the cached rows of every offline source not in [enabled].
     *
     * The [RepoEntity] itself stays, so the sources screen can still show what the repo is
     * pinned to and when it last synced — turning a source off is not the same as forgetting
     * it, and re-enabling it should not have to re-derive the pin.
     */
    suspend fun purgeDisabled(enabled: Set<AppSource>) =
        withContext(Dispatchers.IO) {
            val effectiveEnabled = if (isTv) enabled - AppSource.WATCH_FACES else enabled
            activeDescriptors.filterNot { it.source in effectiveEnabled }.forEach {
                db.cachedAppDao().deleteByRepo(it.url)
            }
            if (isTv) {
                db.cachedAppDao().deleteByRepo(DefaultRepos.WATCH_FACES.url)
            }
        }

    /** Seed the fixed repository set and prune rows left by older configurations. */
    private suspend fun ensureDefaultRepos() {
        val existing = db.repoDao().all()
        val supportedUrls = activeDescriptors.mapTo(mutableSetOf()) { it.url }
        existing.filterNot { it.url in supportedUrls }.forEach {
            db.repoDao().deleteByUrl(it.url)
            db.cachedAppDao().deleteByRepo(it.url)
        }
        activeDescriptors
            .filter { descriptor ->
                existing.none { it.url == descriptor.url }
            }.forEach { db.repoDao().upsert(it.toEntity()) }

        // The retired GitHub provider never inserted a RepoEntity, so pruning rows cannot
        // discover its pseudo-key. This cleanup is cheap, idempotent, and safe to retain.
        db.cachedAppDao().deleteByRepo(DefaultRepos.LEGACY_MODERN_APPS_REPO_KEY)

        // Repo-URL migration: rows are keyed by repo URL, so anything cached
        // under the pre-static origin addresses (including the absolute APK /
        // icon URLs inside cached rows) must go before the next sync imports
        // the same repos under their static addresses — otherwise the store
        // would double-add the repos and keep serving stale origin URLs.
        // The generic prune above already drops their RepoEntity rows; these
        // deletes make the intent explicit and cover rows whose RepoEntity
        // was already pruned by an earlier build.
        db.cachedAppDao().deleteByRepo(DefaultRepos.LEGACY_MODERN_APPS_ORIGIN_URL)
        db.cachedAppDao().deleteByRepo(DefaultRepos.LEGACY_PROPRIETARY_ORIGIN_URL)
        db.repoDao().deleteByUrl(DefaultRepos.LEGACY_MODERN_APPS_ORIGIN_URL)
        db.repoDao().deleteByUrl(DefaultRepos.LEGACY_PROPRIETARY_ORIGIN_URL)

        if (isTv) {
            // TVs source MODERN_APPS from DefaultRepos.TV_VARIANTS (fdroid-tv/repo)
            // and never sync WATCH_FACES: prune any phone/watch-face rows left over
            // from earlier configurations.
            if (DefaultRepos.MODERN_APPS.url !in supportedUrls) {
                db.cachedAppDao().deleteByRepo(DefaultRepos.MODERN_APPS.url)
                db.repoDao().deleteByUrl(DefaultRepos.MODERN_APPS.url)
            }
            if (DefaultRepos.WATCH_FACES.url !in supportedUrls) {
                db.cachedAppDao().deleteByRepo(DefaultRepos.WATCH_FACES.url)
                db.repoDao().deleteByUrl(DefaultRepos.WATCH_FACES.url)
            }
        }
    }

    private companion object {
        /** DB write order: later sources win overlapping package names (reverse of [AppSource.PRIORITY]). */
        val SYNC_ORDER: List<Pair<SyncStep, AppSource>> =
            listOf(
                SyncStep.PROPRIETARY to AppSource.PROPRIETARY,
                SyncStep.IZZY to AppSource.IZZY,
                SyncStep.FDROID to AppSource.FDROID,
                SyncStep.ACCRESCENT to AppSource.ACCRESCENT,
                SyncStep.WATCH_FACES to AppSource.WATCH_FACES,
                SyncStep.MODERN_APPS to AppSource.MODERN_APPS,
            )

        /** SQLite's default host-parameter ceiling; `IN (:packages)` binds one each. */
        const val SQLITE_VARIABLE_LIMIT = 900

        /** The F-Droid category that marks a TV build; never a filter chip. */
        const val TV_CATEGORY = "TV"
    }
}
