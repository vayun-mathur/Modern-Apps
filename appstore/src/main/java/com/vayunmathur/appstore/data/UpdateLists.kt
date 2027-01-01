package com.vayunmathur.appstore.data

/**
 * One update check's candidates, split by what "Update all" may touch (#885).
 *
 * The merge enforces strict [AppSource.PRIORITY] ownership: if a package exists
 * in any enabled higher-priority source (e.g. F-Droid or Accrescent), a
 * lower-priority source (e.g. Proprietary) never offers an update for it even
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
 * offline Room catalogue (`MODERN_APPS`, `WATCH_FACES`, `ACCRESCENT`, `FDROID`,
 * `IZZY`, `PROPRIETARY`).
 *
 * Used by phone, TV, and background update checks so lower-priority sources
 * never offer updates for a package that an enabled higher-priority source
 * already lists.
 */
fun highestPriorityOwners(
    offlineIndex: Map<String, PackageIndexRow>,
    enabled: Set<AppSource>,
): Map<String, AppSource> {
    val owners = HashMap<String, AppSource>(offlineIndex.size)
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
 * in [AppSource.PRIORITY].
 */
fun offlinePackagesOutranking(
    offlineIndex: Map<String, PackageIndexRow>,
    target: AppSource,
    enabled: Set<AppSource>,
): Set<String> =
    offlineIndex
        .filterValues { row ->
            val src = runCatching { AppSource.valueOf(row.source) }.getOrNull() ?: return@filterValues false
            src in enabled && src.priority < target.priority
        }.keys

/**
 * Highest-priority enabled [AppSource] vouching for [pkg] across the offline
 * catalogue and confirmed on-demand Proprietary proxy listings.
 */
fun highestPrioritySource(
    pkg: String,
    offlineIndex: Map<String, PackageIndexRow>,
    playPackages: Set<String>,
    enabled: Set<AppSource>,
): AppSource? {
    var best: AppSource? =
        offlineIndex[pkg]
            ?.source
            ?.let { runCatching { AppSource.valueOf(it) }.getOrNull() }
            ?.takeIf { it in enabled }
    if (AppSource.PROPRIETARY in enabled && pkg in playPackages) {
        if (best == null || AppSource.PROPRIETARY.priority < best.priority) {
            best = AppSource.PROPRIETARY
        }
    }
    return best
}

/**
 * Merge local offline catalogue entries with remote `api.maproj.org/api/play/`
 * entries into one unified list with zero duplicate package names:
 * - Across different sources, [AppSource.PRIORITY] decides the winner.
 * - When both a signed `proprietary/repo` row (`apkUrl != null`) and an on-demand
 *   proxy row (`apkUrl == null`) exist for the same [AppSource.PROPRIETARY] package,
 *   the signed repo row wins whenever its `versionCode` is at least as new as the
 *   remote listing (or remote carries no `versionCode`); a strictly newer remote
 *   `versionCode` wins so updates/downloads stay fresh.
 */
fun deduplicateCatalogAndRemote(
    local: List<UnifiedApp>,
    remote: List<UnifiedApp>,
): List<UnifiedApp> {
    val chosen = LinkedHashMap<String, UnifiedApp>(local.size + remote.size)
    for (candidate in local + remote) {
        val existing = chosen[candidate.packageName]
        if (existing == null || shouldReplace(existing, candidate)) {
            chosen[candidate.packageName] = candidate
        }
    }
    return chosen.values.toList()
}

private fun shouldReplace(
    existing: UnifiedApp,
    candidate: UnifiedApp,
): Boolean {
    if (candidate.source.priority != existing.source.priority) {
        return candidate.source.priority < existing.source.priority
    }
    if (candidate.source == AppSource.PROPRIETARY && existing.source == AppSource.PROPRIETARY) {
        val existingCached = existing.apkUrl != null
        val candidateCached = candidate.apkUrl != null
        return when {
            candidateCached && !existingCached -> candidate.versionCode >= existing.versionCode
            existingCached && !candidateCached -> candidate.versionCode > existing.versionCode
            else -> candidate.versionCode > existing.versionCode
        }
    }
    return false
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
    val eligibleCandidates =
        pending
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
    val fresh =
        deduplicateCatalogAndRemote(
            local = eligibleCandidates.filter { it.apkUrl != null },
            remote = eligibleCandidates.filter { it.apkUrl == null },
        ).sortedBy { it.name.lowercase() }
    val (foreign, eligible) =
        fresh.partition { app ->
            val info = installed.getValue(app.packageName)
            !com.vayunmathur.appstore.domain.UpdateEligibility.installedByStore(
                info.installerPackage,
                info.updateOwnerPackage,
                ownPackage,
            )
        }
    return PartitionedUpdates(eligible = eligible, foreign = foreign)
}
