package com.vayunmathur.appstore.data

import com.vayunmathur.appstore.platform.merge

/**
 * One update check's candidates, split by what "Update all" may touch (#885).
 *
 * The merge enforces strict [AppSource.PRIORITY] ownership: if a package exists
 * in any enabled higher-priority source (e.g. F-Droid or Accrescent), a
 * lower-priority source (e.g. Play Store) never offers an update for it even
 * when the lower-priority source publishes a newer version first.
 */
data class PartitionedUpdates(
    val eligible: List<UnifiedApp> = emptyList(),
    val foreign: List<UnifiedApp> = emptyList(),
) {
    /**
     * Everything the store may still draw as an update: the bulk run's targets
     * plus the individually-updatable foreign rows.
     */
    val actionable: List<UnifiedApp>
        get() = (eligible + foreign).sortedBy { it.name.lowercase() }
}

/**
 * Compute each known package's highest-priority enabled [AppSource] across the
 * offline Room catalogue (`MODERN_APPS`, `PROPRIETARY`, `WATCH_FACES`, `FDROID`,
 * `IZZY`) and Accrescent's allowlist.
 *
 * Used by phone, TV, and background update checks so lower-priority sources
 * never offer updates for a package that an enabled higher-priority source
 * already lists.
 */
fun highestPriorityOwners(
    offlineIndex: Map<String, PackageIndexRow>,
    accrescentPackages: Set<String>,
    enabled: Set<AppSource>,
): Map<String, AppSource> {
    val owners = HashMap<String, AppSource>(offlineIndex.size + accrescentPackages.size)
    if (AppSource.ACCRESCENT in enabled) {
        for (pkg in accrescentPackages) {
            owners[pkg] = AppSource.ACCRESCENT
        }
    }
    for ((pkg, row) in offlineIndex) {
        val src = runCatching { AppSource.valueOf(row.source) }.getOrNull() ?: continue
        if (src !in enabled) continue
        val current = owners[pkg]
        if (current == null || src.priority < current.priority) {
            owners[pkg] = src
        }
    }
    return owners
}

/**
 * Packages in [offlineIndex] whose enabled source strictly outranks [target]
 * in [AppSource.PRIORITY]. Used to skip redundant remote lookups only when a
 * higher-priority offline repo already owns the package (so e.g. Accrescent
 * still checks packages listed on F-Droid or IzzyOnDroid, while Modern Apps
 * and Proprietary still outrank Accrescent).
 */
fun offlinePackagesOutranking(
    offlineIndex: Map<String, PackageIndexRow>,
    target: AppSource,
    enabled: Set<AppSource>,
): Set<String> = offlineIndex.filterValues { row ->
    val src = runCatching { AppSource.valueOf(row.source) }.getOrNull() ?: return@filterValues false
    src in enabled && src.priority < target.priority
}.keys

/**
 * Highest-priority enabled [AppSource] vouching for [pkg] across the offline
 * catalogue, Accrescent's allowlist, and confirmed Play listings.
 */
fun highestPrioritySource(
    pkg: String,
    offlineIndex: Map<String, PackageIndexRow>,
    accrescentPackages: Set<String>,
    playPackages: Set<String>,
    enabled: Set<AppSource>,
): AppSource? {
    var best: AppSource? = offlineIndex[pkg]?.source
        ?.let { runCatching { AppSource.valueOf(it) }.getOrNull() }
        ?.takeIf { it in enabled }
    if (AppSource.ACCRESCENT in enabled && pkg in accrescentPackages) {
        if (best == null || AppSource.ACCRESCENT.priority < best.priority) {
            best = AppSource.ACCRESCENT
        }
    }
    if (AppSource.PLAYSTORE in enabled && pkg in playPackages) {
        if (best == null || AppSource.PLAYSTORE.priority < best.priority) {
            best = AppSource.PLAYSTORE
        }
    }
    return best
}

/**
 * Merge raw per-source candidates strictly according to [AppSource.PRIORITY]
 * ownership, then partition for bulk updates. Pure Kotlin (no Android) so it
 * unit-tests without Robolectric.
 */
fun partitionUpdates(
    pending: List<UnifiedApp>,
    installed: Map<String, InstalledInfo>,
    enabled: Set<AppSource>,
    ownPackage: String,
    knownOwners: Map<String, AppSource> = emptyMap(),
): PartitionedUpdates {
    val fresh = pending
        // A disabled source contributes nothing, even if its in-memory snapshot
        // has not been cleared yet (issue #845).
        .filter { it.source in enabled }
        // Strict source-priority ownership: if a higher-priority enabled source
        // lists this package at any version (even equal to installed), never
        // offer an update from a lower-priority source.
        .filter { app ->
            val owner = knownOwners[app.packageName]
            owner == null || owner !in enabled || app.source.priority <= owner.priority
        }
        // Re-check against what is on the device rather than trusting snapshots.
        .filter { app ->
            val installedVersion = installed[app.packageName]?.versionCode ?: return@filter false
            app.versionCode > installedVersion
        }
        // The surviving row's source decides which download-and-verify path the
        // update takes, so this stays the same precedence search uses.
        .sortedBy { it.source.priority }
        .distinctBy { it.packageName }
        .sortedBy { it.name.lowercase() }
    val (foreign, eligible) = fresh.partition { app ->
        val info = installed.getValue(app.packageName)
        !com.vayunmathur.appstore.domain.UpdateEligibility.installedByStore(
            info.installerPackage,
            info.updateOwnerPackage,
            ownPackage,
        )
    }
    return PartitionedUpdates(eligible = eligible, foreign = foreign)
}
