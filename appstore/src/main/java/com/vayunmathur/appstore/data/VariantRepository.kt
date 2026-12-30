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
 * Phone and spatial catalogues hold the base builds from
 * [DefaultRepos.MODERN_APPS], while Android TV catalogues sync directly from
 * [DefaultRepos.TV_VARIANTS]. Apps that publish a watch, spatial, or TV build
 * put it in a dedicated signed repo ([DefaultRepos.WATCH_VARIANTS] /
 * [DefaultRepos.SPATIAL_VARIANTS] / [DefaultRepos.TV_VARIANTS]): this
 * repository fetches its index through the same signed-entry.jar path as every
 * other F-Droid-format repo ([FDroidRepository.fetchRepoIndex], fingerprint
 * pinned), keeps the parsed rows in memory, and persists the verified package
 * set under `cacheDir` so offline watch-catalog filtering still knows which
 * Modern Apps actually have a watch build.
 *
 * When fetching [Kind.WATCH] from a phone, version selection targets
 * [WATCH_TARGET_ABIS] (`armeabi-v7a`, `arm64-v8a`) rather than the phone's own
 * ABIs so 64-bit-only phones keep 32-bit watch APKs carrying native libraries.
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

    /** Outcome of looking up one package in a form-factor variant repository. */
    sealed interface LookupResult {
        /** Verified form-factor build published in the variant repository. */
        data class Found(val app: UnifiedApp) : LookupResult

        /** The variant repository loaded cleanly and does not list this package. */
        data object Absent : LookupResult

        /** The variant repository could not be fetched or verified. */
        data object Unavailable : LookupResult
    }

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
     * Look up the [kind] build of [packageName], distinguishing a present
     * variant ([LookupResult.Found]) from a clean miss ([LookupResult.Absent])
     * and an unreachable/unverified repo ([LookupResult.Unavailable]).
     *
     * Any verified build listed in the variant repo is returned regardless of
     * temporary version-code skew against the phone repo during a release
     * rollout, so callers never silently install a phone APK onto a watch, TV,
     * or XR headset.
     */
    suspend fun lookup(packageName: String, kind: Kind): LookupResult {
        val apps = variantIndex(kind) ?: return LookupResult.Unavailable
        val variant = apps[packageName] ?: return LookupResult.Absent
        return LookupResult.Found(variant)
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
                targetAbis = targetAbisFor(kind),
                trustBundle = descriptor.trustBundle,
                useSystemTrust = descriptor.useSystemTrust,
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

    /** Holds cache TTL, spatial feature name, and target-ABI overrides for variant repos. */
    companion object {
        private const val TAG = "VariantRepository"
        private const val CACHE_TTL_MS = 60 * 60 * 1000L
        private val json = Json { ignoreUnknownKeys = true }

        /** System feature XR headsets report (declared by spatial builds). */
        const val SPATIAL_FEATURE = "android.software.xr.api.spatial"

        /**
         * Watch target ABIs when a phone parses [DefaultRepos.WATCH_VARIANTS]:
         * prefer `armeabi-v7a` (matching `-PformFactor=watch` / Pixel Watch),
         * while also accepting `arm64-v8a`, dual-ABI, and universal watch APKs.
         */
        internal val WATCH_TARGET_ABIS: List<String> = listOf("armeabi-v7a", "arm64-v8a")

        /** ABI override for [kind], or null to use the local device's ABIs. */
        internal fun targetAbisFor(kind: Kind): List<String>? =
            if (kind == Kind.WATCH) WATCH_TARGET_ABIS else null
    }
}
