package com.vayunmathur.launcher.ui

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * The TV nav graph: Loading and Home. The launcher has no in-app settings screen —
 * the Settings tile opens the TV's system settings instead.
 *
 * Named TvRoute (not Route): the phone graph's `Route` lives in this same
 * module, and two same-named sealed interfaces would collide. Same reason
 * for [TvNavigation].
 *
 * The edit menu (move/replace/remove) and the add-app picker are **not**
 * routes: they are overlays inside the home screen, because D-pad focus must
 * stay inside one focus tree while editing.
 */
@Serializable
sealed interface TvRoute : NavKey {
    /** Startup placeholder shown while installed TV apps, HDMI inputs, and saved order load. */
    @Serializable
    data object Loading : TvRoute

    /** The banner home: header, app banners, HDMI inputs, utility tiles. */
    @Serializable
    data object Home : TvRoute
}
