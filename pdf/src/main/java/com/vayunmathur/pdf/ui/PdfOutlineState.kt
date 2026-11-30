package com.vayunmathur.pdf.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.vayunmathur.library.ui.DrawerState
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.WindowWidthClass

/**
 * Owns the outline drawer's open intent for the viewer.
 *
 * The modal drawer may open only as the result of an explicit user action
 * (the top-bar outline button). Its backing [DrawerState] is an
 * anchored-draggable state whose anchors are recomputed from the measured
 * drawer width whenever the window changes size; the host activity handles
 * rotation via `configChanges`, so that state instance lives across
 * portrait/landscape changes and a width round trip can settle it open with
 * no user action at all. Keeping the user's intent in this saveable holder
 * (independent of the draggable value and of layout) is what stops the
 * drawer from opening by itself: layout changes never write [drawerOpen].
 *
 * The wide layout's side pane is pure layout derived from [widthClass]:
 * showing or hiding it never changes [drawerOpen], and returning to a
 * compact width restores exactly the portrait intent (closed unless the user
 * opened the drawer, in which case it stays open).
 */
internal class PdfOutlineState(initialDrawerOpen: Boolean = false) {

    /** Explicit user intent: is the modal outline drawer open? */
    var drawerOpen by mutableStateOf(initialDrawerOpen)
        private set

    /** Current width bucket, tracked for layout decisions only. */
    var widthClass by mutableStateOf(WindowWidthClass.Compact)
        private set

    /** Whether the wide layout shows its side pane at the current width. */
    val showsSidePane: Boolean
        get() = widthClass == WindowWidthClass.Expanded

    /** Explicit user action: open the outline drawer. */
    fun openDrawer() {
        drawerOpen = true
    }

    /** Explicit user action: close the outline drawer. */
    fun closeDrawer() {
        drawerOpen = false
    }

    /**
     * Layout changed (rotation, resize, fold). Records the new bucket for
     * [showsSidePane] only; deliberately never touches [drawerOpen].
     */
    fun onWidthClassChanged(newWidthClass: WindowWidthClass) {
        widthClass = newWidthClass
    }

    /** The drawer reached Closed without [closeDrawer] (scrim tap, swipe). */
    fun onDrawerDismissed() {
        drawerOpen = false
    }

    companion object {
        /** Saveable form: only the user's open intent survives recreation. */
        val Saver: Saver<PdfOutlineState, Boolean> = Saver(
            save = { it.drawerOpen },
            restore = { PdfOutlineState(it) },
        )
    }
}

/** The viewer's outline state, restored across recreation. */
@Composable
internal fun rememberPdfOutlineState(): PdfOutlineState =
    rememberSaveable(saver = PdfOutlineState.Saver) { PdfOutlineState() }

/**
 * Drives [drawerState] (the Material anchored-draggable value) from
 * [state]'s explicit intent, and feeds genuine dismissals back.
 *
 * The assert effect re-runs on every width change, so a width round trip
 * that left the draggable settled at Open is forced back to Closed unless
 * the user explicitly opened the drawer; an explicit open survives the same
 * round trip untouched. Dismissals observed from the drawer (scrim/swipe)
 * clear the intent so a later width change cannot resurrect the drawer.
 */
@Composable
internal fun BindPdfOutlineDrawer(
    state: PdfOutlineState,
    drawerState: DrawerState,
    widthClass: WindowWidthClass,
) {
    LaunchedEffect(widthClass) { state.onWidthClassChanged(widthClass) }
    LaunchedEffect(state.drawerOpen, widthClass) {
        if (state.drawerOpen) drawerState.open() else drawerState.close()
    }
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.currentValue }.collect { value ->
            if (value == DrawerValue.Closed) state.onDrawerDismissed()
        }
    }
}
