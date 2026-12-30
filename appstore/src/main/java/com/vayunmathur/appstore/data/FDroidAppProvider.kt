package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Imports one hard-pinned first-party F-Droid-format repository into the shared offline catalogue.
 *
 * Every catalogue repository is served from `static.maproj.org` over
 * [RepoDescriptor.trustBundle] (`TrustBundle.FIRST_PARTY`, `useSystemTrust = false`) and signed
 * with our pinned first-party key. The F-Droid and IzzyOnDroid mirrors are pre-filtered by the
 * mirror server against upstream developer-signing and reproducibility logs before publishing,
 * so the client fetches only `entry.jar` and `index-v2.json` and tags listings from
 * [RepoDescriptor.preFilteredReproducible] mirrors as reproducible. On-device `entry.jar`
 * signature pinning, `index-v2.json` SHA-256 verification, and [AppProvider.filterTargetSdk]
 * remain enforced on every sync as defense-in-depth; signed-index verification always fails
 * closed so unauthenticated hashes and signer keys never replace cached rows.
 *
 * Before downloading the index, [prepareSync] verifies the small signed `entry.jar` and compares
 * `entry.json`'s `index.sha256` against the last persisted hash for this repo URL. When they
 * match and Room still holds cached rows for this source, `index-v2.json` is skipped completely.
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

        /** Freshly verified listings ready for DB upsert. */
        data class Updated(
            val apps: List<UnifiedApp>,
            override val signerSha256: String,
            val indexSha256: String,
        ) : PreparedSync
    }

    /**
     * Fetch, verify, and parse [descriptor]'s index without mutating Room.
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
                trustBundle = descriptor.trustBundle,
                useSystemTrust = descriptor.useSystemTrust,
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
            Log.status(
                TAG,
                "sync of ${descriptor.displayName}: fetched ${fetched.apps.size} " +
                    "apps (signer ${fetched.signerSha256.take(SIGNER_PREFIX_LENGTH)}…)",
            )
            PreparedSync.Updated(
                apps = fetched.apps,
                signerSha256 = fetched.signerSha256,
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

    private suspend fun fetchVerifiedIndex(
        entry: FDroidRepository.VerifiedEntry,
    ): FDroidRepository.IndexResult {
        var reproduced = 0
        val result = FDroidRepository.fetchIndexFromEntry(
            context = appContext,
            repoUrl = descriptor.url,
            entry = entry,
            source = descriptor.source,
            trustBundle = descriptor.trustBundle,
            useSystemTrust = descriptor.useSystemTrust,
        ) {
            { _, _ ->
                val ok = descriptor.preFilteredReproducible
                if (ok) reproduced++
                ok
            }
        }
        lastReproducibleCount = reproduced
        return result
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
