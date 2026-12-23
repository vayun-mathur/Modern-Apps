package com.vayunmathur.auto.platform

import androidx.car.app.CarAppService
import java.util.Locale

/**
 * Pure car-app role resolution and formatting helpers shared across the
 * Coolwalk dashboard, rail widget, media browser, and in-call surfaces.
 */
object CarAppRoles {
    private const val CATEGORY_MEDIA = "androidx.car.app.category.MEDIA"
    private const val CATEGORY_MESSAGING = "androidx.car.app.category.MESSAGING"
    private const val CATEGORY_CALLING = "androidx.car.app.category.CALLING"
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3_600L
    private const val MILLIS_PER_SECOND = 1_000L

    /** Resolves the primary navigation car app, if one is installed. */
    fun findNavApp(discovered: List<DiscoveredApp>): DiscoveredApp? =
        discovered.firstOrNull {
            it.kind == CarAppKind.CAR_APP_SERVICE && CarAppService.CATEGORY_NAVIGATION_APP in it.categories
        } ?: discovered.firstOrNull {
            it.kind == CarAppKind.CAR_APP_SERVICE && it.component.packageName.contains("maps", ignoreCase = true)
        }

    /**
     * Resolves the media app to open from the dashboard or rail widget: prefers
     * the app currently playing ([activePackageName]), then any discovered
     * media-browser or `MEDIA` car app.
     */
    fun findMediaApp(
        discovered: List<DiscoveredApp>,
        activePackageName: String? = null,
    ): DiscoveredApp? {
        if (!activePackageName.isNullOrBlank()) {
            discovered
                .firstOrNull {
                    it.component.packageName == activePackageName &&
                        (it.kind == CarAppKind.MEDIA_BROWSER || CATEGORY_MEDIA in it.categories)
                }?.let { return it }
        }
        return discovered.firstOrNull { it.kind == CarAppKind.MEDIA_BROWSER || CATEGORY_MEDIA in it.categories }
            ?: discovered.firstOrNull { it.component.packageName.contains("music", ignoreCase = true) }
    }

    /** Resolves the primary messaging car app, if one is installed. */
    fun findMessagingApp(discovered: List<DiscoveredApp>): DiscoveredApp? =
        discovered.firstOrNull { CATEGORY_MESSAGING in it.categories }
            ?: discovered.firstOrNull { it.component.packageName.contains("communicate", ignoreCase = true) }

    /** Resolves the primary calling/phone car app (preferring built-in Phone or a CALLING car app). */
    fun findCallingApp(discovered: List<DiscoveredApp>): DiscoveredApp? =
        discovered.firstOrNull { it.kind == CarAppKind.BUILT_IN_PHONE }
            ?: discovered.firstOrNull { CATEGORY_CALLING in it.categories }

    /** Formats an active call's elapsed duration as `m:ss` or `h:mm:ss`. */
    fun formatCallDuration(
        acceptedMs: Long,
        nowMs: Long,
    ): String {
        val elapsedSeconds = ((nowMs - acceptedMs) / MILLIS_PER_SECOND).coerceAtLeast(0L)
        val hours = elapsedSeconds / SECONDS_PER_HOUR
        val minutes = (elapsedSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val seconds = elapsedSeconds % SECONDS_PER_MINUTE
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /** Formats a media timestamp in millis as `m:ss` or `h:mm:ss`. */
    fun formatMediaTime(millis: Long): String = formatCallDuration(acceptedMs = 0L, nowMs = millis.coerceAtLeast(0L))
}
