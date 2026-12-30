package com.vayunmathur.appstore.data.play

import com.vayunmathur.appstore.data.AppProvider
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.security.ApkCertificates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * High-level Play Store operations backed by [PlayDfeClient] and [PlayTransport].
 */
class PlayStoreApi(
    private val authData: PlayAuthData,
    private val transport: PlayTransport,
) {
    private val dfe = PlayDfeClient(authData, transport)

    /** Fetches one app listing by [packageName], failing soft to null on transport or Play errors. */
    suspend fun getDetails(packageName: String): UnifiedApp? =
        withContext(Dispatchers.IO) {
            try {
                dfe.details(packageName)?.toUnifiedApp()
            } catch (_: IOException) {
                null
            } catch (_: IllegalStateException) {
                null
            } catch (_: PlayException) {
                null
            }
        }

    /**
     * Details for many packages in chunked `/fdfe/bulkDetails` requests, failing soft per chunk.
     */
    suspend fun getDetails(packageNames: List<String>): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            if (packageNames.isEmpty()) return@withContext emptyList()
            packageNames.chunked(DETAILS_BATCH).flatMap { chunk ->
                try {
                    dfe.bulkDetails(chunk).map { it.toUnifiedApp() }
                } catch (_: IOException) {
                    emptyList()
                } catch (_: IllegalStateException) {
                    emptyList()
                } catch (_: PlayException) {
                    emptyList()
                }
            }
        }

    /**
     * Play search, following pages only while [answered] returns false.
     *
     * @throws PlayException when Play refuses a request (e.g. 429), deliberately propagated so
     * [PlayRepository.withApi] cycles the anonymous account and retries once.
     */
    suspend fun search(
        query: String,
        maxPages: Int,
        answered: (List<UnifiedApp>) -> Boolean,
    ): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            try {
                val found = LinkedHashMap<String, UnifiedApp>()
                var bundle = dfe.search(query)
                var pagesRead = 0
                while (true) {
                    collectPage(bundle, found)
                    pagesRead++
                    if (answered(found.values.toList()) || pagesRead >= maxPages || !bundle.hasNext()) break
                    bundle = dfe.search(query, bundle.nextPageUrl)
                }
                found.values.toList()
            } catch (_: IOException) {
                emptyList()
            } catch (_: IllegalStateException) {
                emptyList()
            }
        }

    private fun collectPage(
        bundle: PlayStreamBundle,
        found: LinkedHashMap<String, UnifiedApp>,
    ) {
        bundle.clusters
            .flatMap { it.apps }
            .forEach { app ->
                val unified = app.toUnifiedApp()
                found.putIfAbsent(unified.packageName, unified)
            }
    }

    /** Fetches a Play top chart, failing soft to empty on transport or Play errors. */
    suspend fun topChart(
        type: PlayTopChartType = PlayTopChartType.APPLICATION,
        chart: PlayTopChart = PlayTopChart.TOP_SELLING_FREE,
    ): List<UnifiedApp> =
        withContext(Dispatchers.IO) {
            try {
                dfe.topCharts(type, chart).toApps()
            } catch (_: IOException) {
                emptyList()
            } catch (_: IllegalStateException) {
                emptyList()
            } catch (_: PlayException) {
                emptyList()
            }
        }

    /** Fetches Play's editorial home clusters, failing soft to empty on transport or Play errors. */
    suspend fun homeClusters(category: PlayStreamCategory = PlayStreamCategory.APPLICATION): List<PlayCluster> =
        withContext(Dispatchers.IO) {
            try {
                dfe
                    .homeClusters(category)
                    .clusters
                    .mapNotNull { cluster ->
                        val apps = cluster.toApps()
                        if (apps.isEmpty()) {
                            null
                        } else {
                            PlayCluster(cluster.title.ifBlank { "" }, apps)
                        }
                    }.filter { it.title.isNotBlank() }
            } catch (_: IOException) {
                emptyList()
            } catch (_: IllegalStateException) {
                emptyList()
            } catch (_: PlayException) {
                emptyList()
            }
        }

    /**
     * Runs Play's purchase and delivery flow, returning downloadable [PlayFile] entries.
     * Propagates all transport and Play failures.
     */
    suspend fun purchase(
        packageName: String,
        versionCode: Long,
        offerType: Int = 0,
        certHash: String? = null,
    ): List<PlayFile> =
        withContext(Dispatchers.IO) {
            dfe.purchase(packageName, versionCode, offerType, certHash)
        }

    private fun PlayStreamCluster.toApps(): List<UnifiedApp> =
        AppProvider
            .filterTargetSdk(apps.map { it.toUnifiedApp() })
            .distinctBy { it.packageName }

    /** Holds Play API batching limits that keep requests under server caps. */
    companion object {
        private const val DETAILS_BATCH = 40
    }
}

/**
 * Maps a decoded [PlayApp] listing into the store's shared [UnifiedApp] representation.
 */
internal fun PlayApp.toUnifiedApp(): UnifiedApp {
    val ratingCount =
        rating.let {
            it.oneStar + it.twoStar + it.threeStar + it.fourStar + it.fiveStar
        }
    return UnifiedApp(
        packageName = packageName,
        source = AppSource.PLAYSTORE,
        name = displayName.takeIf { it.isNotBlank() } ?: packageName.substringAfterLast('.'),
        summary = shortDescription,
        description = description.takeIf { it.isNotBlank() } ?: shortDescription,
        iconUrl = iconUrl.takeIf { it.isNotBlank() },
        featureGraphic = coverUrl.takeIf { it.isNotBlank() },
        screenshots = screenshots.filter { it.isNotBlank() },
        author = developerName.takeIf { it.isNotBlank() },
        categories = listOfNotNull(categoryName.takeIf { it.isNotBlank() }),
        versionName = versionName.takeIf { it.isNotBlank() },
        versionCode = versionCode,
        sizeBytes = size,
        website = "https://play.google.com/store/apps/details?id=$packageName",
        offerType = offerType,
        isFree = isFree,
        whatsNew = changes.takeIf { it.isNotBlank() },
        targetSdk = targetSdk.takeIf { it > 0 },
        rating = rating.average.takeIf { it > 0f },
        ratingCount = ratingCount,
        installs = installs,
        updatedOn = updatedOn.takeIf { it.isNotBlank() },
        contentRating = contentRating.takeIf { it.isNotBlank() },
        privacyPolicyUrl = privacyPolicyUrl.takeIf { it.isNotBlank() },
        containsAds = containsAds,
        permissions = permissions,
        expectedSigners =
            certificateSha256s
                .mapNotNull { ApkCertificates.normalizeFingerprint(it) }
                .distinct(),
    )
}
