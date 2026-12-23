package com.vayunmathur.library.util

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.OverlayScene as Nav3OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/** Metadata key marking an entry as a full-screen backdrop-overlay destination. */
internal const val BACKDROP_METADATA_KEY = "com.vayunmathur.library.util.backdrop"

/**
 * Entry metadata for a full-screen destination that keeps the underlying screen
 * composed live behind it (e.g. a swipe-to-dismiss media player sheet revealing
 * the feed underneath as the user drags downward).
 *
 * Unlike [OverlayPage] (which renders panel content inside a host sheet slot or a
 * bottom-anchored panel), a [BackdropPage] renders full-screen on top of both the
 * underlying destination and any host chrome (`bottomBar` / `startBar` in
 * [MainNavigation]) via nav3's native [Nav3OverlayScene] layer:
 *
 * - The underlying non-backdrop destination stays in `currentScene` without
 *   changing scene key, so pushing or popping a [BackdropPage] triggers zero
 *   scene transition or recreation on the screen behind it.
 * - Consecutive stacked [BackdropPage] entries (`A -> B`) skip earlier backdrop
 *   entries in `overlaidEntries` so only the topmost backdrop entry and the last
 *   non-backdrop destination beneath it are mounted simultaneously (preventing
 *   duplicate media surfaces or controllers), while `previousEntries` preserves
 *   exact one-step Back navigation (`B -> A`).
 * - [DialogPage] entries pushed above a [BackdropPage] stack cleanly on top of it.
 */
@Suppress("FunctionNaming")
fun BackdropPage(): Map<String, Any> =
    mapOf(
        BACKDROP_METADATA_KEY to true,
        NAV_MOTION_KEY to NavMotion.Sibling,
    )

/** True when [metadata] came from [BackdropPage]. */
internal fun isBackdropMetadata(metadata: Map<String, Any>?): Boolean =
    metadata?.get(BACKDROP_METADATA_KEY) == true

/**
 * [SceneStrategy] for [BackdropPage] entries. Returns a [BackdropScene] when the
 * topmost entry is marked with [BackdropPage] and at least one non-backdrop entry
 * sits beneath it; otherwise returns null so the next strategy decides.
 */
class BackdropSceneStrategy<T : Any> : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(
        entries: List<NavEntry<T>>,
    ): Scene<T>? = backdropSceneFor(entries, onBack)
}

/**
 * Pure scene calculation behind [BackdropSceneStrategy], exposed internally so
 * unit tests can exercise it directly with the entry lists NavDisplay passes.
 */
internal fun <T : Any> backdropSceneFor(
    entries: List<NavEntry<T>>,
    onBack: () -> Unit = {},
): BackdropScene<T>? {
    val top = entries.lastOrNull() ?: return null
    if (!isBackdropMetadata(top.metadata)) return null
    // Peel all consecutive backdrop entries for the overlaid base scene so two
    // stacked backdrop destinations (e.g. VideoPage A -> VideoPage B) never
    // mount simultaneously; previousEntries still peels one entry at a time.
    val overlaid = entries.dropLastWhile { isBackdropMetadata(it.metadata) }
    if (overlaid.isEmpty()) return null
    return BackdropScene(
        key = top.contentKey,
        entry = top,
        previousEntries = entries.dropLast(1),
        overlaidEntries = overlaid,
        onBack = onBack,
    )
}

/**
 * Full-screen [Nav3OverlayScene] for a [BackdropPage] entry. Renders above both
 * the base scene and host navigation chrome while keeping the underlying screen
 * alive beneath it, handles system Back for the overlay, blocks pointer
 * passthrough to the screen behind, and resets [LocalHostOwnsBottomInsets] and
 * [LocalSharedTransitionScope] for the full-screen overlay layer.
 */
class BackdropScene<T : Any>(
    override val key: Any,
    val entry: NavEntry<T>,
    override val previousEntries: List<NavEntry<T>>,
    override val overlaidEntries: List<NavEntry<T>>,
    private val onBack: () -> Unit = {},
) : Nav3OverlayScene<T> {
    override val entries: List<NavEntry<T>> = listOf(entry)

    override val metadata: Map<String, Any> = emptyMap()

    override val content: @Composable () -> Unit = {
        if (LocalNavigationEventDispatcherOwner.current != null) {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                isBackEnabled = true,
                onBackCompleted = onBack,
            )
        }
        // BackdropScene fills the whole host window over bottomBar/startBar, so
        // the overlay owns its own window insets rather than inheriting the host
        // bar's inset claim, and steps out of SharedTransitionLayout to avoid
        // colliding with shared-element keys still mounted on the live backdrop.
        CompositionLocalProvider(
            LocalHostOwnsBottomInsets provides false,
            LocalSharedTransitionScope provides null,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent()
                            }
                        }
                    },
            ) {
                entry.Content()
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BackdropScene<*>) return false
        return key == other.key &&
            entry == other.entry &&
            previousEntries == other.previousEntries &&
            overlaidEntries == other.overlaidEntries
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + entry.hashCode()
        result = 31 * result + previousEntries.hashCode()
        result = 31 * result + overlaidEntries.hashCode()
        return result
    }

    override fun toString(): String =
        "BackdropScene(key=$key, entry=$entry, previousEntries=$previousEntries, overlaidEntries=$overlaidEntries)"
}
