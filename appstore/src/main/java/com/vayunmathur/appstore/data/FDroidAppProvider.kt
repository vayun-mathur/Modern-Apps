package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Imports one hard-pinned F-Droid-format repository into the shared offline catalogue.
 *
 * The whole catalogue is imported (newest version of every app), with two
 * admission gates. IzzyOnDroid ships developers' own binaries, so its rbtlog
 * feed ([IzzyReproducibleBuilds]) is a gate — versions no independent builder
 * reproduced are dropped, and a failed feed fetch imports nothing. The
 * f-droid.org source is gated the same way on developer signing instead:
 * only apps whose advertised version is signed with one of the developer
 * keys f-droid.org allows for that package ([FDroidAllowedSigners], from the
 * signed index-v1) are imported at all — apps f-droid.org signed with its
 * own per-app key never reach the catalogue. That fetch fails closed too.
 * For repositories that support it, F-Droid's reproducibility feed
 * ([ReproducibleBuilds]) is consulted only to badge versions independently
 * reproduced bit-for-bit. Signed-index verification always fails closed, so
 * unauthenticated hashes and signer keys never replace cached rows.
 *
 * Before downloading the multi-megabyte index or feeds, [prepareSync] verifies
 * the small signed `entry.jar` and compares `entry.json`'s `index.sha256`
 * against the last persisted hash for this repo URL. When they match and Room
 * still holds cached rows for this source, `index-v2.json`, `index-v1.jar`,
 * and reproducibility feeds are skipped completely.
 */
class FDroidAppProvider(
    private val db: AppDatabase,
    private val appContext: Context,
    private val descriptor: RepoDescriptor,
) {

    /** Number of packages tagged reproducible on the last sync. */
    @Volatile
    var lastReproducibleCount: Int = 0
        private set

    internal sealed interface PreparedSync {
        val signerSha256: String

        /** Signed `entry.json` hash matched the persisted hash and Room has cached rows. */
        data class Unchanged(
            val cachedCount: Int,
            override val signerSha256: String,
        ) : PreparedSync

        /** Freshly verified and admission-filtered listings ready for DB upsert. */
        data class Updated(
            val apps: List<UnifiedApp>,
            override val signerSha256: String,
            val indexSha256: String,
        ) : PreparedSync
    }

    private data class VerifiedFetch(
        val index: FDroidRepository.IndexResult,
        val allowedSigners: FDroidAllowedSigners.Allowed?,
    )

    /**
     * Fetch, verify, and filter [descriptor]'s index without mutating Room.
     *
     * Designed to run concurrently across all enabled repos inside
     * [CatalogRepository.sync] before [applyPreparedSync] writes rows in
     * strict source-precedence order.
     */
    internal suspend fun prepareSync(): PreparedSync = withContext(Dispatchers.IO) {
        try {
            val entry = FDroidRepository.fetchVerifiedEntry(
                context = appContext,
                repoUrl = descriptor.url,
                pinnedFingerprint = descriptor.pinnedFingerprint,
            )
            val storedSha = SettingsRepository.readRepoIndexSha256(appContext, descriptor.url)
            val cachedCount = db.cachedAppDao().countBySource(descriptor.source.name)
            if (storedSha != null &&
                entry.indexSha256.equals(storedSha, ignoreCase = true) &&
                cachedCount > 0
            ) {
                Log.status(
                    TAG,
                    "sync of ${descriptor.displayName}: index unchanged " +
                        "(${entry.indexSha256.take(SIGNER_PREFIX_LENGTH)}…), " +
                        "keeping $cachedCount cached apps",
                )
                return@withContext PreparedSync.Unchanged(
                    cachedCount = cachedCount,
                    signerSha256 = entry.signerSha256,
                )
            }

            val fetched = fetchVerifiedIndex(entry)
            val filtered = applyAdmissionGates(fetched)
            Log.status(
                TAG,
                "sync of ${descriptor.displayName}: fetched ${filtered.apps.size} " +
                    "apps (signer ${filtered.signerSha256.take(SIGNER_PREFIX_LENGTH)}…)",
            )
            PreparedSync.Updated(
                apps = filtered.apps,
                signerSha256 = filtered.signerSha256,
                indexSha256 = entry.indexSha256,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.status(TAG, "sync of ${descriptor.displayName} failed", expected)
            throw expected
        }
    }

    /**
     * Apply a [PreparedSync] to Room.
     *
     * [protectedPackages] names packages currently owned by higher-priority enabled
     * repos that are not rewriting their rows this run (unchanged or failed), so a
     * lower-priority repo updating cannot clobber a higher-priority source's rows.
     */
    internal suspend fun applyPreparedSync(
        prepared: PreparedSync,
        protectedPackages: Set<String> = emptySet(),
    ): Int = withContext(Dispatchers.IO) {
        when (prepared) {
            is PreparedSync.Unchanged -> {
                val repo = db.repoDao().all().find { it.url == descriptor.url }
                db.repoDao().upsert(
                    (repo ?: descriptor.toEntity()).copy(
                        fingerprint = prepared.signerSha256,
                        lastSync = System.currentTimeMillis(),
                    ),
                )
                prepared.cachedCount
            }
            is PreparedSync.Updated -> {
                // A verified-but-empty index is a bad publish window, not an empty store:
                // keep the previous rows (and previous stored hash) so one bad sync cannot
                // wipe the catalogue.
                if (prepared.apps.isEmpty()) {
                    Log.status(TAG, "sync of ${descriptor.displayName} parsed 0 apps; keeping cached rows")
                    return@withContext 0
                }
                val toWrite = if (protectedPackages.isEmpty()) {
                    prepared.apps
                } else {
                    prepared.apps.filterNot { it.packageName in protectedPackages }
                }
                val repo = db.repoDao().all().find { it.url == descriptor.url }
                db.cachedAppDao().replaceByRepo(descriptor.url, toWrite.map { it.toEntity() })
                db.repoDao().upsert(
                    (repo ?: descriptor.toEntity()).copy(
                        fingerprint = prepared.signerSha256,
                        lastSync = System.currentTimeMillis(),
                    ),
                )
                SettingsRepository.writeRepoIndexSha256(appContext, descriptor.url, prepared.indexSha256)
                prepared.apps.size
            }
        }
    }

    /** Refresh [descriptor] and replace only that repository's cached rows. */
    suspend fun syncIntoDb(): Int = withContext(Dispatchers.IO) {
        applyPreparedSync(prepareSync())
    }

    private fun applyAdmissionGates(fetched: VerifiedFetch): FDroidRepository.IndexResult {
        var result = fetched.index
        // Izzy ships developers' own binaries rather than source builds, so only
        // versions an independent builder reproduced bit-for-bit are listed at
        // all (issue #492). The feed callback only badges; the gate is here.
        // A failed feed fetch imports nothing rather than everything unfiltered.
        if (descriptor.source == AppSource.IZZY) {
            val kept = result.apps.filter { it.reproducible }
            Log.status(
                TAG,
                "sync of ${descriptor.displayName}: kept ${kept.size} of " +
                    "${result.apps.size} apps with reproduced builds",
            )
            result = result.copy(apps = kept)
        }
        // f-droid.org is listed on a developer-signed claim ("reproducible
        // builds only"): an app it signed with its own per-app key must not
        // appear in any listing, not merely fail later. The allowed-keys
        // fetch inside fetchVerifiedIndex already failed closed, so here the
        // gate is a pure filter over the verified index's own signer data.
        // Replacing this repo's rows below then also evicts rows an earlier
        // unfiltered sync cached for apps the gate now drops.
        if (descriptor.source == AppSource.FDROID) {
            val allowed = fetched.allowedSigners
            val kept = if (allowed == null) {
                emptyList()
            } else {
                result.apps.filter { allowed.admits(it) }
            }
            Log.status(
                TAG,
                "sync of ${descriptor.displayName}: kept ${kept.size} of " +
                    "${result.apps.size} apps signed by their developer",
            )
            result = result.copy(apps = kept)
        }
        return result
    }

    private suspend fun fetchVerifiedIndex(
        entry: FDroidRepository.VerifiedEntry,
    ): VerifiedFetch = coroutineScope {
        val verifiedDeferred = if (descriptor.supportsReproducibilityFeed) {
            async {
                try {
                    ReproducibleBuilds.fetch(appContext)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        } else {
            null
        }
        // Izzy ships developers' own binaries, so unverified versions are dropped outright
        // rather than badged: a failed feed fetch then imports nothing, never everything.
        val izzyVerifiedDeferred = if (descriptor.source == AppSource.IZZY) {
            async {
                try {
                    IzzyReproducibleBuilds.fetch(appContext)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        } else {
            null
        }
        // The developer-signing gate's data comes from the same repo's signed
        // index-v1. Fetching it concurrently here (not best-effort) means any
        // failure cancels the scope and throws out of the sync so the previous
        // catalogue stays in place, rather than importing unfiltered rows.
        val allowedSignersDeferred = if (descriptor.source == AppSource.FDROID) {
            async {
                FDroidAllowedSigners.fetch(appContext, descriptor.url, descriptor.pinnedFingerprint)
            }
        } else {
            null
        }

        var reproduced = 0
        val result = FDroidRepository.fetchIndexFromEntry(
            context = appContext,
            repoUrl = descriptor.url,
            entry = entry,
            source = descriptor.source,
        ) {
            val verified = verifiedDeferred?.await()
            val izzyVerified = izzyVerifiedDeferred?.await()
            val predicate: (String, Long) -> Boolean = { pkg, versionCode ->
                if (descriptor.source == AppSource.IZZY) {
                    val ok = IzzyReproducibleBuilds.admits(izzyVerified, pkg, versionCode)
                    if (ok) reproduced++
                    ok
                } else {
                    val ok = descriptor.supportsReproducibilityFeed &&
                        verified?.contains(pkg, versionCode) == true
                    if (ok) reproduced++
                    ok
                }
            }
            predicate
        }
        lastReproducibleCount = reproduced
        val allowedSigners = allowedSignersDeferred?.await()
        VerifiedFetch(result, allowedSigners)
    }

    private companion object {
        const val TAG = "FDroidAppProvider"
        const val SIGNER_PREFIX_LENGTH = 16
    }
}

fun RepoDescriptor.toEntity(): RepoEntity = RepoEntity(
    url = url,
    name = displayName,
    enabled = true,
    fingerprint = pinnedFingerprint,
)
