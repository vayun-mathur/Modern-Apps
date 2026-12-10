package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

    private data class VerifiedFetch(
        val index: FDroidRepository.IndexResult,
        val allowedSigners: FDroidAllowedSigners.Allowed?,
    )

    /** Refresh [descriptor] and replace only that repository's cached rows. */
    suspend fun syncIntoDb(): Int = withContext(Dispatchers.IO) {
        val fetched = try {
            fetchVerifiedIndex()
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.status(TAG, "sync of ${descriptor.displayName} failed", expected)
            throw expected
        }
        var result = fetched.index
        // Izzy ships developers' own binaries rather than source builds, so only
        // versions an independent builder reproduced bit-for-bit are listed at
        // all (issue #492). The feed callback above only badges; the gate is here.
        // A failed feed fetch imports nothing rather than everything unfiltered.
        if (descriptor.source == AppSource.IZZY) {
            val kept = result.apps.filter { it.reproducible }
            Log.status(
                TAG,
                "sync of ${descriptor.displayName}: kept ${kept.size} of " +
                    "${result.apps.size} apps with reproduced builds"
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
                    "${result.apps.size} apps signed by their developer"
            )
            result = result.copy(apps = kept)
        }
        Log.status(
            TAG,
            "sync of ${descriptor.displayName}: fetched ${result.apps.size} " +
                "apps (signer ${result.signerSha256.take(SIGNER_PREFIX_LENGTH)}…)"
        )
        // A verified-but-empty index is a bad publish window, not an empty store: keep the
        // previous rows so one bad sync cannot wipe the catalogue (issue: "catalogue
        // updated — 0 apps" left the Modern Apps section empty until the next good sync).
        if (result.apps.isEmpty()) {
            Log.status(TAG, "sync of ${descriptor.displayName} parsed 0 apps; keeping cached rows")
            return@withContext 0
        }
        val repo = db.repoDao().all().find { it.url == descriptor.url }
        db.cachedAppDao().replaceByRepo(descriptor.url, result.apps.map { it.toEntity() })
        db.repoDao().upsert(
            (repo ?: descriptor.toEntity()).copy(
                fingerprint = result.signerSha256,
                lastSync = System.currentTimeMillis(),
            )
        )
        result.apps.size
    }

    private suspend fun fetchVerifiedIndex(): VerifiedFetch {
        val verified = if (descriptor.supportsReproducibilityFeed) {
            try {
                ReproducibleBuilds.fetch(appContext)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        // Izzy ships developers' own binaries, so unverified versions are dropped outright
        // rather than badged: a failed feed fetch then imports nothing, never everything.
        val izzyVerified = if (descriptor.source == AppSource.IZZY) {
            try {
                IzzyReproducibleBuilds.fetch(appContext)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        var reproduced = 0
        val result = FDroidRepository.fetchRepoIndex(
            context = appContext,
            repoUrl = descriptor.url,
            pinnedFingerprint = descriptor.pinnedFingerprint,
            source = descriptor.source,
        ) { pkg, versionCode ->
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
        lastReproducibleCount = reproduced
        // The developer-signing gate's data comes from the same repo's signed
        // index-v1. Fetching it here (not best-effort) means any failure throws
        // out of the sync and the previous catalogue stays in place, rather
        // than a fresh catalogue being imported with the gate silently off.
        val allowedSigners = if (descriptor.source == AppSource.FDROID) {
            FDroidAllowedSigners.fetch(appContext, descriptor.url, descriptor.pinnedFingerprint)
        } else {
            null
        }
        return VerifiedFetch(result, allowedSigners)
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
