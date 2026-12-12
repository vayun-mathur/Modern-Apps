package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.appstore.platform.FormFactor
import com.vayunmathur.library.log.Log

/**
 * Install-time form-factor variant selection for Modern Apps.
 *
 * The catalogue only ever holds the phone (base) build of each app, from
 * [DefaultRepos.MODERN_APPS]. Apps that also publish a watch or spatial
 * build put it in a separate signed repo ([DefaultRepos.WATCH_VARIANTS] /
 * [DefaultRepos.SPATIAL_VARIANTS]) that is never a catalog source: this
 * repository fetches its index through the same signed-entry.jar path as
 * every other F-Droid-format repo ([FDroidRepository.fetchRepoIndex],
 * fingerprint pinned), keeps the parsed rows in memory, and answers one
 * question — "this package, for this kind of device: is there a variant
 * APK, and what are its URL/hash/size?"
 *
 * Callers swap the whole [UnifiedApp] before downloading, so the variant's
 * own hash and signer set (identical signing key, so the same trust) are
 * what [com.vayunmathur.appstore.data.security.InstallVerifier] checks.
 * Any failure — repo unreachable, package absent, variant older than the
 * catalog row — resolves to null and the caller installs the base build.
 * A variant lookup must never fail an install.
 */
class VariantRepository(private val context: Context) {

    /** The kind of device an install targets. */
    enum class Kind { WATCH, SPATIAL, TV }

    private val appContext = context.applicationContext

    private data class CachedIndex(val fetchedAtMs: Long, val apps: Map<String, UnifiedApp>)

    private val cache = mutableMapOf<Kind, CachedIndex>()

    /** The variant kind this device is, or null when it takes the base build. */
    fun localKind(): Kind? = when {
        FormFactor.isWatch(appContext) -> Kind.WATCH
        com.vayunmathur.appstore.data.accrescent.DeviceAttributesProvider(appContext).isTv() -> Kind.TV
        appContext.packageManager.hasSystemFeature(SPATIAL_FEATURE) -> Kind.SPATIAL
        else -> null
    }

    /**
     * The [kind] build of [packageName] at [atLeastVersionCode], or null
     * when the variant repo has none that is new enough. A variant older
     * than the catalog row is never offered: it would install an old
     * version over a newer listing.
     */
    suspend fun variantFor(packageName: String, kind: Kind, atLeastVersionCode: Long): UnifiedApp? {
        val apps = index(kind) ?: return null
        val variant = pickVariant(apps, packageName, atLeastVersionCode)
        if (variant == null && apps.containsKey(packageName)) {
            Log.status(TAG, "ignoring stale $kind variant of $packageName (below $atLeastVersionCode)")
        }
        return variant
    }

    private suspend fun index(kind: Kind): Map<String, UnifiedApp>? {
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[kind]?.let { if (now - it.fetchedAtMs < CACHE_TTL_MS) return it.apps }
        }
        val descriptor = when (kind) {
            Kind.WATCH -> DefaultRepos.WATCH_VARIANTS
            Kind.SPATIAL -> DefaultRepos.SPATIAL_VARIANTS
            Kind.TV -> DefaultRepos.TV_VARIANTS
        }
        val apps = try {
            FDroidRepository.fetchRepoIndex(
                context = appContext,
                repoUrl = descriptor.url,
                pinnedFingerprint = descriptor.pinnedFingerprint,
                source = AppSource.MODERN_APPS,
                isReproducible = { _, _ -> false },
            ).apps.associateBy { it.packageName }
        } catch (expected: kotlinx.coroutines.CancellationException) {
            throw expected
        } catch (expected: Exception) {
            Log.status(TAG, "variant repo ${descriptor.url} unavailable: ${expected.message}")
            return null
        }
        synchronized(cache) { cache[kind] = CachedIndex(now, apps) }
        return apps
    }

    companion object {
        private const val TAG = "VariantRepository"
        private const val CACHE_TTL_MS = 60 * 60 * 1000L

        /** System feature XR headsets report (declared by spatial builds). */
        const val SPATIAL_FEATURE = "android.software.xr.api.spatial"

        /**
         * The pure selection rule: the variant for [packageName] only when
         * it is at least as new as the catalog row it replaces (a stale
         * variant repo must never downgrade an install).
         */
        internal fun pickVariant(
            apps: Map<String, UnifiedApp>,
            packageName: String,
            atLeastVersionCode: Long,
        ): UnifiedApp? = apps[packageName]?.takeIf { it.versionCode >= atLeastVersionCode }
    }
}
