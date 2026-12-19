package com.vayunmathur.findfamily

import com.vayunmathur.library.util.NavKey
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for FindFamily's single-activity graph. */
sealed interface Route: NavKey {
    @Serializable
    /** Startup loading overlay shown in [MainPage]'s bottom panel while initial Room data loads over the live map. */
    data object Loading: Route

    @Serializable
    /** Map home destination and the single persistent host: its bottom panel shows the family list, and overlay routes ([Loading]/[PersonSheet]/[WaypointSheet]/[FirstRunSheet]) deliver their panel content into its sheet. */
    data object MainPage: Route

    @Serializable
    /** Staged first-run sheet (pair family, then enable location sharing): an overlay panel over the map, only for new users. */
    data object FirstRunSheet: Route

    @Serializable
    /** Person panel over the map: an overlay route whose content replaces the family list in the host's bottom panel; back returns the panel to the list. Not a dialog. */
    data class PersonSheet(val userId: Long): Route

    @Serializable
    /** Watch companion panel over the map: an overlay route for the owner's paired watch (device-only, never a member) with status details plus Find and Ring actions; back returns to the family list. */
    data object WatchSheet: Route

    @Serializable
    /** Waypoint (0 = create a new one) panel over the map: an overlay route rendering the saved-place editor in the host's bottom panel while the map stays reachable to move the place; back returns the panel to the family list. Not a dialog. */
    data class WaypointSheet(val waypointId: Long): Route

    @Serializable
    /** Full-screen location history for one person: its own map centred on the scrubbed historical position, with the history scrubber. A real screen (not a mode of the map page); back pops to the live map page. */
    data class PersonHistory(val userId: Long): Route

    @Serializable
    /** Dialog for picking the date whose location history to show. */
    data class UserPageHistoryDatePicker(val initialDate: LocalDate): Route

    @Serializable
    /** Dialog for connecting to a person, optionally prefilled from an invite link. */
    data class AddPersonDialog(val id: Long? = null, val fingerprint: String? = null): Route

    @Serializable
    /** Dialog for creating a temporary share link. */
    data object AddLinkDialog: Route

    /** Dev-only (DEV_BUILD): bind a new custom UWB tracker. */
    @Serializable
    data object AddTrackerDialog: Route

    @Serializable
    /** Dialog explaining features unavailable on this device. */
    data object MissingFeaturesDialog: Route

    /** UWB Find Nearby (UWB) screen for the given peer. Full screen (no DialogPage metadata). */
    @Serializable
    data class UwbRangingPage(val userId: Long): Route

    @Serializable
    /** Full-screen UWB precision finding of the owner's paired watch (device-only, never a member). */
    data object DeviceFindWatch: Route

    @Serializable
    /** Dialog for setting a no-show watch for the given person. */
    data class NoShowAlertDialog(val userId: Long): Route

    @Serializable
    /** Dialog explaining the precise-location upgrade for approximate-only grants. */
    data object PermissionUpgradeDialog: Route

    @Serializable
    /** Dialog showing the safety number for the given person (spec section 2). */
    data class SecurityCodeDialog(val userId: Long): Route
}
