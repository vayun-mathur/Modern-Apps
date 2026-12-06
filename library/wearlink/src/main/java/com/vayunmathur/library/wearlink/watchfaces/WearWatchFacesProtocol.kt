package com.vayunmathur.library.wearlink.watchfaces

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch protocol for Watch-app watch-face selection.
 *
 * Selection boundary (public Wear OS APIs only): no third-party app
 * may set the current watch face. `WallpaperManager`'s component
 * setter is a privileged/system API, the current selection is owned by
 * the system watch-face runtime, and there is no public
 * `WatchFaceMetadataClient`/`EditorSession` for another provider's
 * face. What is legal, and what this protocol implements, is:
 *
 *  - the watch enumerates installed watch-face services from public
 *    PackageManager metadata (the same query the launcher face-home
 *    uses), matches the selected face only from an opportunistic
 *    secure/global hint (never a guess), and publishes that catalogue
 *    as a conduit data item;
 *  - the phone renders the catalogue (its own faces with preview art
 *    from its own bundled resources) and sends a select request back;
 *  - the watch opens the stock system face picker for exactly that
 *    component: an explicit-component
 *    `ACTION_CHANGE_LIVE_WALLPAPER` intent addressed to the sysui
 *    all-faces picker (`WatchFacePickerAllFacesActivity`, the default
 *    handler for that action on Wear OS) carrying the requested face
 *    as `EXTRA_LIVE_WALLPAPER_COMPONENT`, so the user lands in the
 *    scrollable list of every installed face and confirms the switch
 *    there. An implicit `ACTION_CHANGE_LIVE_WALLPAPER` must never be
 *    fired: on-device it resolves to a per-face editor (for example
 *    the Photos watch-face editor), whose list contains none of the
 *    enumerated faces. When the explicit sysui picker does not
 *    resolve, the fallback is the plain live-wallpaper chooser, then
 *    an in-app face list. Delivery from
 *    the watch conduit callback uses a background-activity-launch-safe
 *    pending intent (with a tappable notification fallback): a direct
 *    activity start from that callback is refused by the platform
 *    background-activity rules.
 *
 * The final switch is therefore always a user action in a system
 * surface on the watch; neither side claims to have set the face.
 */
object WearWatchFacesProtocol {
    /** Conduit appId both Watch halves register under. */
    const val APP_ID = "watchfaces"

    /** Data-item path (watch -> phone): one [WatchFacesState] JSON. */
    const val STATE_PATH = "/watchfaces/state"

    /** Message path (phone -> watch): one [WatchFaceOp] JSON. */
    const val OP_PATH = "/watchfaces/op"

    /** Package / applicationId of both Watch apps (their face provider). */
    const val WATCH_PACKAGE = "com.vayunmathur.watch"

    const val MAX_FACES = 64
    const val MAX_LABEL_CHARS = 80
    const val MAX_COMPONENT_CHARS = 180

    /** Documented live-wallpaper change action (system picker/preview surface). */
    const val ACTION_CHANGE_LIVE_WALLPAPER = "android.service.wallpaper.CHANGE_LIVE_WALLPAPER"

    /** Documented live-wallpaper chooser action (plain system picker). */
    const val ACTION_LIVE_WALLPAPER_CHOOSER = "android.service.wallpaper.LIVE_WALLPAPER_CHOOSER"

    /** Extra carrying the flattened face component on [ACTION_CHANGE_LIVE_WALLPAPER]. */
    const val EXTRA_LIVE_WALLPAPER_COMPONENT = "android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT"

    /** Package of the stock Wear OS system UI that owns the all-faces picker. */
    const val SYSTEM_PICKER_PACKAGE = "com.google.android.wearable.sysui"

    /** Stock all-faces picker activity (the default `CHANGE_LIVE_WALLPAPER` handler on Wear OS). */
    const val SYSTEM_PICKER_ACTIVITY =
        "com.google.android.clockwork.sysui.mainui.module.watchfacepicker2.WatchFacePickerAllFacesActivity"

    /** Flattened [SYSTEM_PICKER_PACKAGE]/[SYSTEM_PICKER_ACTIVITY] component. */
    const val SYSTEM_PICKER_COMPONENT =
        "com.google.android.wearable.sysui/" +
            "com.google.android.clockwork.sysui.mainui.module.watchfacepicker2.WatchFacePickerAllFacesActivity"

    val json: Json = Json { ignoreUnknownKeys = true }
}

/** One installed watch-face service, as PackageManager reports it on the watch. */
@Serializable
data class WatchFaceItem(
    /** Flattened component, `package/class`. */
    val component: String = "",
    val packageName: String = "",
    val className: String = "",
    val label: String = "",
    /** True when the face is provided by the Watch apps themselves. */
    val isOwn: Boolean = false,
) {
    /** Simple class name, the key the phone maps to its bundled preview art. */
    val simpleClassName: String get() = className.substringAfterLast('.')
}

/** Published watch face catalogue (watch -> phone). */
@Serializable
data class WatchFacesState(
    val faces: List<WatchFaceItem> = emptyList(),
    /** Flattened selected component from a system hint, empty when unidentified (never guessed). */
    val selectedComponent: String = "",
    val generation: Long = 0L,
) {
    val selected: WatchFaceItem? get() = faces.firstOrNull { it.component == selectedComponent }
}

/**
 * One Watch Face Push face the phone can ask the watch to add.
 * The validated APK and its Push token ship inside the watch app;
 * [previewClassName] keys the phone's bundled preview art.
 */
data class PushFace(
    val slug: String,
    val label: String,
    val packageName: String,
    val apkAsset: String,
    val previewClassName: String,
)

/** Face commands (phone -> watch). */
@Serializable
enum class WatchFaceOpKind { SELECT_FACE, OPEN_PICKER, PUSH_FACE }

@Serializable
data class WatchFaceOp(
    val kind: WatchFaceOpKind,
    /** Flattened component for [WatchFaceOpKind.SELECT_FACE]; empty opens the plain picker. */
    val component: String = "",
    /** Face slug for [WatchFaceOpKind.PUSH_FACE] (see [PushFaces]); empty otherwise. */
    val pushSlug: String = "",
)

/** Keep a decoded label/component inside the protocol caps. */
fun capWatchFaceText(
    value: String,
    maxChars: Int,
): String = value.trim().take(maxChars.coerceAtLeast(0))

/**
 * Which installed face a system hint names, if any.
 *
 * [hint] may be a flattened component (`pkg/class`), a package name, or
 * a class name; an exact component match wins, then a package match,
 * then a class match. No hint / no match means null: the caller must
 * not guess which face is current.
 */
fun selectWatchFaceComponent(
    faces: List<WatchFaceItem>,
    hint: String?,
): WatchFaceItem? {
    val h = hint?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    faces.firstOrNull { it.component == h }?.let { return it }
    faces.firstOrNull { it.packageName == h }?.let { return it }
    faces.firstOrNull { it.className == h || it.className.endsWith(".$h") }?.let { return it }
    return null
}

/** One ordered system-surface candidate for opening the picker at [component]. */
data class PickerCandidate(
    val action: String,
    /** Flattened component to carry as the live-wallpaper extra, or null for the plain chooser. */
    val componentExtra: String?,
    /** Flattened component the intent itself is addressed to, or null for an implicit intent. */
    val explicitComponent: String? = null,
)

/**
 * Ordered picker candidates for a face, most specific first. The
 * first candidate is always the explicit-component intent to the
 * stock sysui all-faces picker (with the requested face, when any,
 * as the live-wallpaper component extra for preselection); an
 * implicit `ACTION_CHANGE_LIVE_WALLPAPER` is never a candidate,
 * because it resolves to a per-face editor rather than the all-faces
 * list. The opener must only start a candidate that actually
 * resolves on the device; when none resolves the fallback is the
 * app's own face list, never a fabricated editor intent (no public
 * watch-face editor action exists for third parties to target a
 * specific face with).
 */
fun pickerCandidates(component: String): List<PickerCandidate> {
    val target = capWatchFaceText(component, WearWatchFacesProtocol.MAX_COMPONENT_CHARS)
    return buildList {
        add(
            PickerCandidate(
                WearWatchFacesProtocol.ACTION_CHANGE_LIVE_WALLPAPER,
                target.takeIf { it.isNotEmpty() },
                explicitComponent = WearWatchFacesProtocol.SYSTEM_PICKER_COMPONENT,
            ),
        )
        add(PickerCandidate(WearWatchFacesProtocol.ACTION_LIVE_WALLPAPER_CHOOSER, null))
    }
}

/** True when [op]'s component names a face in the watch's own published [state]. */
fun isKnownFaceOp(
    state: WatchFacesState,
    op: WatchFaceOp,
): Boolean =
    when (op.kind) {
        WatchFaceOpKind.OPEN_PICKER -> true
        WatchFaceOpKind.PUSH_FACE -> PushFaces.faces.any { it.slug == op.pushSlug }
        WatchFaceOpKind.SELECT_FACE ->
            op.component.isNotEmpty() && state.faces.any { it.component == op.component }
    }
