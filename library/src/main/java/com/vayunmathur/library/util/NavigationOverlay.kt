package com.vayunmathur.library.util

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope

/**
 * Route kind for a panel that belongs *on* its host screen rather than in
 * place of it: a map with a person/place panel over its bottom edge is the
 * motivating shape, but any persistent host with a bottom (or side) panel
 * slot fits.
 *
 * ## Why a scene strategy plus a host slot, in two halves
 *
 * A nav3 scene strategy renders whole scenes, so an overlay entry cannot
 * literally render *into* a sheet that lives inside the host entry's own
 * composition from a separate overlay layer — an entry's content renders
 * only in its own scene. What the strategy does here instead is keep host
 * and overlay in *one* scene (see [OverlayScene]), so the host — map,
 * camera state, sheet state — is never destroyed or recreated when an
 * overlay arrives or leaves, and the overlay entry's content can be
 * invoked from inside the host's own composition. The panel content then
 * takes one of two paths:
 *
 * 1. **Host slot (the intended path).** The overlay scene publishes its
 *    entry's content into the [OverlayHostState] that [MainNavigation]
 *    provides, and the host renders that content from its own panel slot
 *    via [OverlayHostSlot] (its bottom sheet, its side panel, wherever the
 *    host keeps its panel). The sheet/panel state object therefore belongs
 *    to the one persistent host composition and is created exactly once:
 *    pushing or popping an overlay only swaps what the slot renders. This
 *    is the shape `findfamily` uses — selection is a route, the content it
 *    selects is delivered by that route's entry, and no copy of the host
 *    screen is ever re-entered to show it.
 * 2. **Bottom-anchored overlay scene (fallback).** When no host slot is
 *    composed underneath (an overlay pushed over a plain screen, a preview
 *    of the overlay entry on its own), the scene renders the entry itself
 *    as a bottom-anchored panel over the still-composed host, with no
 *    scrim: the host stays visible above the panel. This is still a typed
 *    route rendered in an overlay context — it just owns its own panel
 *    chrome instead of borrowing the host's.
 *
 * ## Motion and back
 *
 * [OverlayPage] declares [NavMotion.Sibling]: the scene crossfades and the
 * host does not slide, scale or travel. In host-slot mode the only thing
 * that changes is the slot's content, inside chrome that never moved; in
 * fallback mode only the overlay scene fades its panel in over the host.
 * Back pops the overlay entry first, then any earlier overlay, then the
 * host — plain back-stack order, nothing overlay-specific.
 *
 * A plain (non-overlay) destination pushed on top of an overlay behaves
 * like a plain destination anywhere: its scene replaces the whole stack's
 * rendering, overlay included, and back returns to the overlay over its
 * host.
 */

/** Metadata key marking an entry as an overlay-panel destination. */
internal const val OVERLAY_METADATA_KEY = "com.vayunmathur.library.util.overlay"

/**
 * Entry metadata for an overlay-panel destination, mirroring [DialogPage]
 * and the `ListPage`/`DetailPage` helpers: `entry<Route.Person>(metadata = OverlayPage()) { ... }`.
 *
 * The entry's content is panel content, not a screen: in host-slot mode it
 * is rendered inside the host's panel slot, in fallback mode inside the
 * overlay scene's bottom panel. It should not render its own scaffold,
 * dialog window or full-screen chrome.
 */
@Suppress("FunctionNaming")
fun OverlayPage(): Map<String, Any> = mapOf(
    OVERLAY_METADATA_KEY to true,
    NAV_MOTION_KEY to NavMotion.Sibling,
)

/** True when [metadata] came from [OverlayPage]. */
internal fun isOverlayMetadata(metadata: Map<String, Any>?): Boolean =
    metadata?.get(OVERLAY_METADATA_KEY) == true

/**
 * The shared bridge between overlay scenes and the host underneath them.
 *
 * One instance exists per [MainNavigation] (created and provided there).
 * The overlay scene publishes its entry content here; [OverlayHostSlot]
 * renders it. Both sides read/write snapshot state, so publishing triggers
 * exactly the host slot's recomposition and nothing else.
 */
class OverlayHostState {
    /** Content of the topmost overlay entry, or null when no overlay is up. */
    var content: (@Composable () -> Unit)? by mutableStateOf(null)
        private set

    /**
     * True while at least one host slot ([OverlayHostSlot]) is composed and
     * able to render [content]. The overlay scene checks this to decide between
     * publishing (slot present) and rendering its own bottom panel.
     */
    private var hostAttachments by mutableIntStateOf(0)

    val isHostAttached: Boolean
        get() = hostAttachments > 0

    internal fun attachHost() {
        hostAttachments++
    }

    internal fun detachHost() {
        if (hostAttachments > 0) hostAttachments--
    }

    internal fun publish(newContent: @Composable () -> Unit) {
        content = newContent
    }

    internal fun clear(published: @Composable () -> Unit) {
        // Only the publisher may clear its own content: a replaced overlay
        // disposes after its replacement has already published, and must
        // not wipe the replacement's content on its way out.
        if (content === published) content = null
    }
}

/**
 * The [OverlayHostState] for the enclosing [MainNavigation], or null
 * outside one (previews, screenshot tests, standalone entries). Published
 * by `MainNavigation`; hosts and overlay scenes both read it.
 */
val LocalOverlayHostState = staticCompositionLocalOf<OverlayHostState?> { null }

/**
 * The host side of an overlay route: render this where the host keeps its
 * panel content (bottom sheet, side panel).
 *
 * While an overlay entry is on the back stack above this host, its content
 * renders here in place of [fallback]; with no overlay, [fallback] renders.
 * Because this composable lives in the host's own composition, everything
 * around it — sheet state, scroll state, the map above it — is created
 * once and survives overlays arriving and leaving.
 *
 * Outside a [MainNavigation] there is no overlay state, so [fallback]
 * always renders: previews of a host page keep working unchanged, and a
 * preview that wants the overlay panel supplies that content itself.
 */
@Composable
fun OverlayHostSlot(fallback: @Composable () -> Unit) {
    val state = LocalOverlayHostState.current
    if (state == null) {
        fallback()
        return
    }
    DisposableEffect(state) {
        state.attachHost()
        onDispose { state.detachHost() }
    }
    val overlay = state.content
    if (overlay != null) overlay() else fallback()
}

/**
 * [SceneStrategy] for [OverlayPage] entries. Returns an [OverlayScene]
 * for a topmost overlay entry and null for anything else, so the next
 * strategy in the chain decides — a plain detail on top of an overlay
 * replaces the rendered stack exactly as a plain detail anywhere does.
 */
class OverlaySceneStrategy<T : Any> : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(
        entries: List<NavEntry<T>>,
    ): Scene<T>? = overlaySceneFor(entries)
}

/**
 * The scene calculation behind [OverlaySceneStrategy], split out because
 * nav3's `SceneStrategyScope` cannot be constructed outside nav3: unit
 * tests call this directly with the same entry lists NavDisplay would
 * hand the strategy.
 */
internal fun <T : Any> overlaySceneFor(
    entries: List<NavEntry<T>>,
): OverlayScene<T>? {
    val top = entries.lastOrNull() ?: return null
    if (!isOverlayMetadata(top.metadata)) return null
    val overlaid = entries.dropLast(1)
    return OverlayScene(
        // The host's key, not the overlay's: NavDisplay transitions between
        // scene keys, and the host must not transition when an overlay
        // arrives or leaves. With no host underneath, the overlay's own
        // key is all there is.
        key = overlaid.firstOrNull()?.contentKey ?: top.contentKey,
        entry = top,
        hostEntry = overlaid.firstOrNull(),
        previousEntries = overlaid,
        overlaidEntries = overlaid,
    )
}

/**
 * The scene an [OverlayPage] entry renders in: one scene holding the host
 * entries underneath plus the overlay entry on top.
 *
 * This is deliberately a plain [Scene], not nav3's [OverlayScene]. An
 * [OverlayScene] renders as a separate layer over the base scene, and an
 * entry's content can only be rendered by its own scene (the scene-setup
 * entry decorators see to that) — so in a separate overlay layer the panel
 * content could never be delivered *into* the host's sheet, only painted
 * over it in a second sheet. Holding host and overlay in one scene is the
 * list-detail precedent (`ListDetailScene` likewise keeps list and detail
 * in one scene): NavDisplay keeps each entry's composition alive by entry
 * across scene changes, so the host entry inside this scene is the same
 * composition as the host entry in the plain host scene before it, and the
 * overlay entry's content can be invoked from the host's panel slot while
 * both belong to this one scene.
 *
 * The scene's [key] is the host's key, so pushing or popping an overlay
 * does not present NavDisplay with a new scene to transition between: the
 * host does not move, only the panel slot's content changes.
 */
class OverlayScene<T : Any>(
    override val key: Any,
    val entry: NavEntry<T>,
    /** The host entry this overlay belongs to (the first overlaid entry), whose key is [key]. */
    val hostEntry: NavEntry<T>?,
    override val previousEntries: List<NavEntry<T>>,
    /** Everything beneath the overlay entry; all of it stays composed in this scene. */
    val overlaidEntries: List<NavEntry<T>>,
) : Scene<T> {
    override val entries: List<NavEntry<T>> = overlaidEntries + entry

    override val metadata: Map<String, Any> = emptyMap()

    override val content: @Composable () -> Unit = {
        OverlaySceneContent(entries = overlaidEntries, entry = entry)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OverlayScene<*>) return false
        return key == other.key &&
            entries == other.entries &&
            previousEntries == other.previousEntries &&
            overlaidEntries == other.overlaidEntries
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + entries.hashCode()
        result = 31 * result + previousEntries.hashCode()
        result = 31 * result + overlaidEntries.hashCode()
        return result
    }

    override fun toString(): String =
        "OverlayScene(key=$key, entry=$entry, previousEntries=$previousEntries, overlaidEntries=$overlaidEntries)"
}

@Composable
private fun <T : Any> OverlaySceneContent(entries: List<NavEntry<T>>, entry: NavEntry<T>) {
    val hostState = LocalOverlayHostState.current
    // Stable across recompositions so publish/clear identity holds: the
    // host clears only the lambda it is still showing (see OverlayHostState.clear).
    val entryContent: @Composable () -> Unit = remember(entry) {
        @Composable { entry.Content() }
    }
    // Only render the non-overlay host entries underneath. Earlier stacked
    // OverlayPage entries (e.g. PlaceSheet parked beneath RoutePlanSheet) are
    // panel content for OverlayHostSlot, not standalone screens: invoking them
    // here would both paint raw panel UI over the host and duplicate the
    // SaveableStateProvider key during the transition frame while hostState
    // still holds the previous overlay before DisposableEffect swaps it.
    //
    // Always compose the host entries in one stable slot, never split across
    // the isHostAttached if/else below: a host that mounts OverlayHostSlot
    // conditionally once an overlay is on the stack (like MapPage's sheet)
    // would otherwise flip isHostAttached false -> true, switch branches,
    // dispose itself and its OverlayHostSlot, and ping-pong every frame.
    val hostEntries = entries.filterNot { isOverlayMetadata(it.metadata) }
    hostEntries.forEach { it.Content() }
    if (hostState != null && hostState.isHostAttached) {
        // Host-slot mode: hand the content to the host's panel slot. Host and
        // overlay belong to this one scene, so the entry content the slot
        // invokes renders normally, inside chrome the host owns.
        DisposableEffect(hostState, entryContent) {
            hostState.publish(entryContent)
            onDispose { hostState.clear(entryContent) }
        }
    } else {
        // Fallback mode: no host slot underneath, so the scene itself is
        // the panel — bottom-anchored, full-width, no scrim, host visible
        // above it. The entry is panel content and renders as-is.
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                entry.Content()
            }
        }
    }
}
