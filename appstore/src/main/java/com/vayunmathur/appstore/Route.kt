package com.vayunmathur.appstore

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for the phone store UI. */
sealed interface Route : NavKey {
    /** Startup loading route shown until initial local catalogue and library state load. */
    @Serializable data object Loading : Route

    /** Tab destination showing the store home page. */
    @Serializable data object Home : Route

    /** Tab destination showing store search. */
    @Serializable data object Search : Route

    /** Tab destination showing pending updates above up-to-date installed apps. */
    @Serializable data object Library : Route

    /** Destination showing store sources, pushed from the Library page. */
    @Serializable data object Sources : Route

    /** Destination showing one app's detail page, named by its package. */
    @Serializable
    data class Detail(
        val packageName: String,
        val fromDeepLink: Boolean = false,
        val deepLinkSource: String? = null,
    ) : Route

    /** Destination browsing one home-page section by its ID. */
    @Serializable data class Browse(
        val sectionId: String,
    ) : Route

    /**
     * Full-screen screenshot viewer (#918). Carries its own URL list rather than reading the
     * selected app back out of the view model, so a restored back stack still has its images.
     */
    @Serializable
    data class Screenshots(
        val appName: String,
        val urls: List<String>,
        val index: Int,
    ) : Route

    /** Uninstall confirmation dialog for the app named by [packageName]. */
    @Serializable
    data class UninstallDialog(
        val packageName: String,
        val appName: String,
    ) : Route
}
