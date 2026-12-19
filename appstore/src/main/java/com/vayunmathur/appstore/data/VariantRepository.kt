package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.appstore.platform.FormFactor
import com.vayunmathur.library.log.Log
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Form-factor variant selection and watch-variant discovery for Modern Apps.
 *
 * The catalogue only ever holds the phone (base) build of each app, from
 * [DefaultRepos.MODERN_APPS]. Apps that also publish a watch, spatial, or TV
 * build put it in a separate signed repo ([DefaultRepos.WATCH_VARIANTS] /
 * [DefaultRepos.SPATIAL_VARIANTS] / [DefaultRepos.TV_VARIANTS]) that is never
 * a catalog source: this repository fetches its index through the same
 * signed-entry.jar path as every other F-Droid-format repo
 * ([FDroidRepository.fetchRepoIndex], fingerprint pinned), keeps the parsed
 * rows in memory, and persists the verified package set under `cacheDir` so
 * offline watch-catalog filtering still knows which Modern Apps actually have
 * a watch build.
 *
 * Callers swap the whole [UnifiedApp] before downloading, so the variant's
 * own hash and signer set (identical signing key, so the same trust) are
 * what [com.vayunmathur.appstore.data.security.InstallVerifier] checks.
 */
class VariantRepository internal constructor(
    context: Context?,
    private val cacheDir: File,
    private val fetchIndexOverride: (suspend (Kind) -> Map<String, UnifiedApp>?)? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

    constructor(context: Context) : this(
        context = context.applicationContext,
        cacheDir = context.applicationContext.cacheDir,
    )

    /** The kind of device an install targets. */
    enum class Kind { WATCH, SPATIAL, TV }

    private val appContext: Context? = context?.applicationContext

    private data class CachedIndex(val fetchedAtMs: Long, val apps: Map<String, UnifiedApp>)

    private val cache = mutableMapOf<Kind, CachedIndex>()
    private val fetchMutex = Mutex()

    /** The variant kind this device is, or null when it takes the base build. */
    fun localKind(): Kind? {
        val ctx = appContext ?: return null
        return when {
            FormFactor.isWatch(ctx) -> Kind.WATCH
            com.vayunmathur.appstore.data.accrescent.DeviceAttributesProvider(ctx).isTv() -> Kind.TV
            ctx.packageManager.hasSystemFeature(SPATIAL_FEATURE) -> Kind.SPATIAL
            else -> null
        }
    }

    /**
     * The [kind] build of [packageName] at [atLeastVersionCode], or null
     * when the variant repo has none that is new enough. A variant older
     * than the catalog row is never offered: it would install an old
     * version over a newer listing.
     */
    suspend fun variantFor(packageName: String, kind: Kind, atLeastVersionCode: Long): UnifiedApp? {
        val apps = variantIndex(kind) ?: return null
        val variant = pickVariant(apps, packageName, atLeastVersionCode)
        if (variant == null && apps.containsKey(packageName)) {
            Log.status(TAG, "ignoring stale $kind variant of $packageName (below $atLeastVersionCode)")
        }
        return variant
    }

    /**
     * Full verified `packageName -> UnifiedApp` index for [kind], using the
     * 1-hour in-memory cache unless [forceRefresh] is true. Persists the
     * verified package set to [cacheDir] whenever a fetch succeeds.
     */
    suspend fun variantIndex(kind: Kind, forceRefresh: Boolean = false): Map<String, UnifiedApp>? {
        val now = clockMs()
        if (!forceRefresh) {
            synchronized(cache) {
                cache[kind]?.let { if (now - it.fetchedAtMs < CACHE_TTL_MS) return it.apps }
            }
        }
        return fetchMutex.withLock {
            val lockedNow = clockMs()
            if (!forceRefresh) {
                synchronized(cache) {
                    cache[kind]?.let { if (lockedNow - it.fetchedAtMs < CACHE_TTL_MS) return it.apps }
                }
            }
            val apps = fetchIndex(kind) ?: return@withLock null
            synchronized(cache) { cache[kind] = CachedIndex(lockedNow, apps) }
            persistPackages(kind, apps.keys)
            apps
        }
    }

    /**
     * Verified package set published in the [kind] variant repo, falling back
     * to the last persisted verified set when offline. Returns null only when
     * the repo has never been fetched and is currently unreachable.
     */
    suspend fun variantPackages(kind: Kind, forceRefresh: Boolean = false): Set<String>? =
        variantIndex(kind, forceRefresh)?.keys ?: loadPersistedPackages(kind)

    /**
     * Synchronous best-known verified package set for [kind] (in-memory cache
     * first, then persisted disk cache), or null if never fetched.
     */
    fun cachedVariantPackages(kind: Kind): Set<String>? {
        synchronized(cache) {
            cache[kind]?.let { return it.apps.keys }
        }
        return loadPersistedPackages(kind)
    }

    private suspend fun fetchIndex(kind: Kind): Map<String, UnifiedApp>? {
        fetchIndexOverride?.let { return it(kind) }
        val ctx = appContext ?: return null
        val descriptor = when (kind) {
            Kind.WATCH -> DefaultRepos.WATCH_VARIANTS
            Kind.SPATIAL -> DefaultRepos.SPATIAL_VARIANTS
            Kind.TV -> DefaultRepos.TV_VARIANTS
        }
        return try {
            FDroidRepository.fetchRepoIndex(
                context = ctx,
                repoUrl = descriptor.url,
                pinnedFingerprint = descriptor.pinnedFingerprint,
                source = AppSource.MODERN_APPS,
                isReproducible = { _, _ -> false },
            ).apps.associateBy { it.packageName }
        } catch (expected: kotlinx.coroutines.CancellationException) {
            throw expected
        } catch (expected: Exception) {
            Log.status(TAG, "variant repo ${descriptor.url} unavailable: ${expected.message}")
            null
        }
    }

    private fun packagesFile(kind: Kind): File =
        File(cacheDir, "variant-packages-${kind.name.lowercase()}.json")

    private fun persistPackages(kind: Kind, packages: Set<String>) {
        val target = packagesFile(kind)
        val tmp = File(cacheDir, "${target.name}.tmp")
        runCatching {
            cacheDir.mkdirs()
            val encoded = json.encodeToString(packages.sorted())
            tmp.writeText(encoded)
            if (!tmp.renameTo(target)) {
                target.writeText(encoded)
                tmp.delete()
            }
        }.onFailure {
            tmp.delete()
            Log.status(TAG, "persist $kind variant packages failed: ${it.message}")
        }
    }

    private fun loadPersistedPackages(kind: Kind): Set<String>? {
        val file = packagesFile(kind)
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString<List<String>>(file.readText()).toSet()
        }.getOrNull()
    }

    /** Holds cache TTL, spatial feature name, and pure variant-selection helpers. */
    companion object {
        private const val TAG = "VariantRepository"
        private const val CACHE_TTL_MS = 60 * 60 * 1000L
        private val json = Json { ignoreUnknownKeys = true }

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
