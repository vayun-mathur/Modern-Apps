package com.vayunmathur.auto

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * Auto's destinations, phone-side and car-side.
 *
 * The phone side ([Home]/[Pairing]/[PinnedApps]) shows whether a car is attached
 * and lets the user pin dock apps. The car display runs a Coolwalk launcher stack
 * rooted at [LauncherHome] (the split-screen dashboard) with sibling car
 * destinations [AppLauncher], [Notifications], [Phone], [InCall], hosted
 * [App] (`CarAppService`), and generic [MediaApp] (`MediaBrowserService` /
 * `MediaLibraryService`).
 */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading hold while initial session or launcher state loads. */
    @Serializable
    data object Loading : Route

    /** Connection state and how to attach a car. */
    @Serializable
    data object Home : Route

    /** USB + wireless bring-up, the winning transport, and the MAOS role. */
    @Serializable
    data object Pairing : Route

    /** The car dock pin picker: which car apps sit in the bottom bar. */
    @Serializable
    data object PinnedApps : Route

    /** The car launcher's Coolwalk split-screen dashboard. Root of the car-side stack. */
    @Serializable
    data object LauncherHome : Route

    /** The car launcher's full-screen app grid, toggled from the navigation rail. */
    @Serializable
    data object AppLauncher : Route

    /** The car launcher's Notification Center showing mirrored phone messages. */
    @Serializable
    data object Notifications : Route

    /** The car launcher's built-in Coolwalk Phone / Dialer (Recents, Contacts, Dialpad). */
    @Serializable
    data object Phone : Route

    /** The car launcher's full-screen in-call view for an active or incoming call. */
    @Serializable
    data object InCall : Route

    /** One hosted `CarAppService` app, by `DiscoveredApp.id`. */
    @Serializable
    data class App(
        val appId: String,
    ) : Route

    /** One generic media-browser app (`MediaBrowserService` / `MediaLibraryService`), by `DiscoveredApp.id`. */
    @Serializable
    data class MediaApp(
        val appId: String,
    ) : Route
}
