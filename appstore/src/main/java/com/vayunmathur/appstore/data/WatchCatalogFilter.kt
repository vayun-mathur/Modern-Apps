package com.vayunmathur.appstore.data

import com.vayunmathur.library.wearlink.appstore.watchSendEligibility

/**
 * Pure watch-eligibility and catalog-filtering rules shared by the phone UI
 * and [com.vayunmathur.appstore.sync.WearSyncManager].
 *
 * Only apps that actually carry a watch build belong in the watch App Store
 * or behind the phone detail screen's "On your watch" controls:
 * - [AppSource.WATCH_FACES]: watch-only WFF APKs.
 * - [AppSource.MODERN_APPS]: packages published in [DefaultRepos.WATCH_VARIANTS]
 *   (`fdroid-watch/repo`). Phone-only Modern Apps are excluded.
 * - Every other source (Proprietary Play mirror, F-Droid, Izzy, Play, Accrescent):
 *   only listings that explicitly declare `android.hardware.type.watch` in
 *   [UnifiedApp.requiredFeatures].
 */
object WatchCatalogFilter {

    /** Plain-language reason when a listing has no watch build. */
    const val NO_WATCH_VARIANT_REASON = "no watch version is available for this app"

    /** True when [UnifiedApp.requiredFeatures] explicitly declares Wear OS support. */
    fun UnifiedApp.declaresWatchFeature(): Boolean =
        requiredFeatures.any { it.equals(AppProvider.FEATURE_WATCH, ignoreCase = true) }

    /**
     * Whether [app] has a watch build (given [watchVariantPackages] from
     * [DefaultRepos.WATCH_VARIANTS], or null when not yet known).
     */
    fun hasWatchVariant(
        app: UnifiedApp,
        watchVariantPackages: Set<String>?,
    ): Boolean = when (app.source) {
        AppSource.WATCH_FACES -> true
        AppSource.MODERN_APPS -> watchVariantPackages != null && app.packageName in watchVariantPackages
        else -> app.declaresWatchFeature()
    }

    /**
     * Reason [app] cannot be sent to a watch, or null when it may be sent.
     * Enforces [hasWatchVariant] before the technical transport gate.
     */
    fun eligibility(
        app: UnifiedApp,
        watchVariantPackages: Set<String>?,
    ): String? {
        if (!hasWatchVariant(app, watchVariantPackages)) {
            return NO_WATCH_VARIANT_REASON
        }
        return watchSendEligibility(app.apkUrl, app.splitFiles.size, app.sizeBytes)
    }

    /**
     * Filter [apps] to listings that genuinely have a watch build and pass the
     * single-APK transport gate, swapping Modern Apps rows for their real watch
     * variant metadata from [watchVariants] when available.
     *
     * Returns null when [apps] contains [AppSource.MODERN_APPS] rows and
     * [watchVariantPackages] is null (the watch-variant repo has never been
     * fetched and is currently unreachable): callers defer publishing rather
     * than leaking phone-only apps or wiping a persisted watch catalog.
     */
    fun filterCatalog(
        apps: List<UnifiedApp>,
        watchVariants: Map<String, UnifiedApp>?,
        watchVariantPackages: Set<String>?,
    ): List<UnifiedApp>? {
        val knownPackages = watchVariants?.keys ?: watchVariantPackages
        if (knownPackages == null && apps.any { it.source == AppSource.MODERN_APPS }) {
            return null
        }
        return apps.asSequence()
            .filter { hasWatchVariant(it, knownPackages) }
            .map { app ->
                if (app.source == AppSource.MODERN_APPS) {
                    val variant = watchVariants?.get(app.packageName)
                    if (variant != null) {
                        variant.copy(name = variant.name.ifBlank { app.name })
                    } else {
                        app
                    }
                } else {
                    app
                }
            }
            .filter { watchSendEligibility(it.apkUrl, it.splitFiles.size, it.sizeBytes) == null }
            .distinctBy { it.packageName }
            .toList()
    }
}
