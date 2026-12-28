package com.vayunmathur.library.carhost

import androidx.core.graphics.drawable.IconCompat

/** One template action: title, optional icon/role flags, plus the app's own click delegate. */
data class HostUiAction(
    val title: String,
    val icon: IconCompat? = null,
    val isBack: Boolean = false,
    val isAppIcon: Boolean = false,
    val isPrimary: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * One browsable or conversational row: title, subtitle lines, optional leading
 * image, unread indicator, primary click, and optional secondary action (e.g.
 * conversation reply).
 */
data class HostUiRow(
    val title: String,
    val texts: List<String> = emptyList(),
    val browse: Boolean = false,
    val image: IconCompat? = null,
    val onClick: (() -> Unit)? = null,
    val unread: Boolean = false,
    val secondaryAction: HostUiAction? = null,
    val largeImage: Boolean = false,
    val isConversation: Boolean = false,
    val extraActions: List<HostUiAction> = emptyList(),
)

/** One grid cell: title, subtitle, optional artwork, and the app's own click. */
data class HostUiGridItem(
    val title: String,
    val text: String? = null,
    val loading: Boolean = false,
    val image: IconCompat? = null,
    val onClick: (() -> Unit)? = null,
)

/** Header: title plus its start/end actions. */
data class HostUiHeader(
    val title: String? = null,
    val startAction: HostUiAction? = null,
    val endActions: List<HostUiAction> = emptyList(),
)

/** Sign-in method payload carried by [HostTemplate.SignIn]. */
sealed interface HostSignInMethod {
    /** Displays a short PIN code for the user to enter on another device. */
    data class Pin(
        val pinCode: String,
    ) : HostSignInMethod

    /** Displays a QR-code sign-in URI for the user to open or scan. */
    data class QrCode(
        val uri: String,
    ) : HostSignInMethod

    /** Displays a third-party identity provider sign-in action button. */
    data class Provider(
        val action: HostUiAction?,
    ) : HostSignInMethod

    /** Displays a text/password input field with live change & submit callbacks. */
    data class Input(
        val hint: String? = null,
        val defaultValue: String = "",
        val errorMessage: String? = null,
        val isPassword: Boolean = false,
        val onInputChanged: ((String) -> Unit)? = null,
        val onInputSubmitted: ((String) -> Unit)? = null,
    ) : HostSignInMethod
}

/**
 * What a hosted car app is currently publishing, parsed from its template.
 *
 * One parser per template kind extends the NavigationTemplate parse into the
 * full standard `androidx.car.app` template vocabulary. Unhandled template kinds
 * log and fall back to [Pane] carrying the template's class name, so the
 * renderer never blanks.
 */
sealed interface HostTemplate {
    /** Legacy Maps-only state, kept until the nav renderer reads [Navigation]. */
    data class LegacyNav(
        val state: HostNavState,
    ) : HostTemplate

    /** A navigation template: cue/road banner, distance, lanes, ETA, actions. */
    data class Navigation(
        val navigating: Boolean = false,
        val loading: Boolean = false,
        val cue: String? = null,
        val road: String? = null,
        val distanceText: String? = null,
        val etaText: String? = null,
        val lanesText: String? = null,
        val header: HostUiHeader? = null,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate

    /**
     * A place list or route preview (POI / PlaceListNavigation / RoutePreviewNavigation):
     * rows with optional map backdrop, selection state, navigate CTA, header, and actions.
     */
    data class PlaceList(
        val title: String? = null,
        val rows: List<HostUiRow> = emptyList(),
        val loading: Boolean = false,
        val header: HostUiHeader? = null,
        val actions: List<HostUiAction> = emptyList(),
        val showMap: Boolean = false,
        val mapActions: List<HostUiAction> = emptyList(),
        val navigateAction: HostUiAction? = null,
        val selectedIndex: Int? = null,
        val onItemSelected: ((Int) -> Unit)? = null,
    ) : HostTemplate

    /** A generic list (or sectioned lists flattened with headers). */
    data class TemplateList(
        val title: String? = null,
        val sections: List<HostUiSection> = emptyList(),
        val loading: Boolean = false,
        val header: HostUiHeader? = null,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate

    /** A grid of cells. */
    data class Grid(
        val title: String? = null,
        val items: List<HostUiGridItem> = emptyList(),
        val loading: Boolean = false,
        val header: HostUiHeader? = null,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate

    /** A pane of rows plus a free action row. */
    data class Pane(
        val title: String? = null,
        val rows: List<HostUiRow> = emptyList(),
        val loading: Boolean = false,
        val header: HostUiHeader? = null,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate

    /** A search box plus its result list. */
    data class Search(
        val hint: String? = null,
        val initialText: String = "",
        val rows: List<HostUiRow> = emptyList(),
        val loading: Boolean = false,
        val showKeyboardByDefault: Boolean = false,
        val onSearchTextChanged: ((String) -> Unit)? = null,
        val onSearchSubmitted: ((String) -> Unit)? = null,
        val header: HostUiHeader? = null,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate

    /** A message with optional icon and actions. */
    data class Message(
        val title: String? = null,
        val message: String? = null,
        val loading: Boolean = false,
        val header: HostUiHeader? = null,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate

    /** A tabbed view: 2-4 tabs with optional icons over one active content template. */
    data class Tabs(
        val tabs: List<HostUiTab> = emptyList(),
        val activeContentId: String? = null,
        val content: HostTemplate? = null,
        val loading: Boolean = false,
        val onTabSelected: ((String) -> Unit)? = null,
        val header: HostUiHeader? = null,
    ) : HostTemplate

    /** Media now-playing: host renders transport from the session token. */
    data class MediaPlayback(
        val title: String? = null,
        val loading: Boolean = false,
        val image: IconCompat? = null,
        val header: HostUiHeader? = null,
    ) : HostTemplate

    /** Parked-only sign-in / permissions / PIN / QR / provider / input screen. */
    data class SignIn(
        val title: String? = null,
        val message: String? = null,
        val loading: Boolean = false,
        val actions: List<HostUiAction> = emptyList(),
        val additionalText: String? = null,
        val signInMethod: HostSignInMethod? = null,
        val header: HostUiHeader? = null,
    ) : HostTemplate

    /** In-call controls (experimental dialer). */
    data class InCall(
        val title: String? = null,
        val texts: List<String> = emptyList(),
        val loading: Boolean = false,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate

    /** Telephone dialpad (experimental dialer). */
    data class Keypad(
        val title: String? = null,
        val phoneNumber: String = "",
        val onNumberChanged: ((String) -> Unit)? = null,
        val onPrimaryAction: (() -> Unit)? = null,
        val primaryTitle: String? = null,
    ) : HostTemplate

    /** App map + overlay content (replaces deprecated map templates). */
    data class MapWithContent(
        val content: HostTemplate? = null,
        val actions: List<HostUiAction> = emptyList(),
    ) : HostTemplate
}

/** One tab inside [HostTemplate.Tabs]. */
data class HostUiTab(
    val title: String? = null,
    val contentId: String,
    val icon: IconCompat? = null,
)

/**
 * One named section inside [HostTemplate.TemplateList].
 *
 * [chips] marks a section that came from a `ChipSection`: the renderer draws its
 * rows as a horizontal chip strip. [grid] marks a `GridSection`: rows render as
 * artwork tiles in a multi-column grid. Plain row sections leave both false.
 */
data class HostUiSection(
    val header: String? = null,
    val rows: List<HostUiRow> = emptyList(),
    val chips: Boolean = false,
    val grid: Boolean = false,
)

/** One template action (Search, End navigation): title plus the app's own click. */
data class HostAction(
    val title: String,
    val onClick: () -> Unit,
)

/**
 * Legacy Maps-only template state, kept until the nav renderer reads the
 * generic [HostTemplate.Navigation] directly.
 */
data class HostNavState(
    val mapsPresent: Boolean = true,
    val connected: Boolean = true,
    val navigating: Boolean = false,
    val loading: Boolean = false,
    val cue: String? = null,
    val road: String? = null,
    val distanceText: String? = null,
    val etaText: String? = null,
    val lanesText: String? = null,
    val actions: List<HostAction> = emptyList(),
)
