package com.vayunmathur.library.ui

import androidx.compose.material3.SheetValue
import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 3/3: [FreeHeightSheetState] height state machine — measure/expand/
 * partial/hide/grow, bounds and content-cap learning. Same package, so
 * `internal` members apply.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FreeHeightSheetStateTest {

    private val scope = TestScope(UnconfinedTestDispatcher())

    /**
     * [Animatable.animateTo] needs frames; fire them immediately, each one
     * 16ms after the last. The frame time must advance: a clock that always
     * reports 0 leaves every spring/tween at play-time 0 forever, and the
     * animation loop spins without ever finishing.
     */
    private class ImmediateFrameClock : MonotonicFrameClock {
        private var frameTimeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            val result = onFrame(frameTimeNanos)
            frameTimeNanos += 16_666_667L
            return result
        }
    }

    private suspend fun animated(block: suspend () -> Unit) =
        withContext(ImmediateFrameClock()) { block() }

    @Test fun initialPartiallyExpandedRestsAtPeek() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(100f, state.offsetPx)
        assertEquals(100f, state.liftPx)
    }

    @Test fun contentCapResetBeforeFirstMeasureStillRestsAtPeek() = scope.runTest {
        // Regression: the host calls `resetContentCap` when its content is
        // swapped in, which can land before the first `onMeasured`. Its
        // `armBounds` installed a [0, 0] bound, and the initial snap to the
        // peek was clamped to zero — the sheet never opened.
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.resetContentCap(peek = 100f)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(100f, state.offsetPx)
    }

    @Test fun initialHiddenRestsAtZero() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.Hidden)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(0f, state.offsetPx)
        assertEquals(0f, state.liftPx)
    }

    @Test fun initialExpandedRestsAtTop() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.Expanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(600f, state.offsetPx)
    }

    @Test fun expandAndPartialExpandMoveHeight() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        animated { state.expand() }
        assertEquals(600f, state.offsetPx)
        animated { state.partialExpand() }
        assertEquals(100f, state.offsetPx)
    }

    @Test fun hideDropsToZero() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        animated { state.hide() }
        assertEquals(0f, state.offsetPx)
    }

    @Test fun growByAbsorbsWithinBounds() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        val absorbed = state.growBy(150f, this)
        assertEquals(150f, absorbed)
        testScheduler.advanceUntilIdle()
        assertEquals(250f, state.offsetPx)
    }

    @Test fun growByClampsAtExpanded() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        val absorbed = state.growBy(10_000f, this)
        assertEquals(500f, absorbed)
    }

    @Test fun growByIgnoresHiddenSheet() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.Hidden)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(0f, state.growBy(50f, this))
    }

    @Test fun contentCapLowersCeiling() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.Expanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(600f, state.offsetPx)
        state.onContentHeight(contentHeight = 300f, offered = 600f, scope = this)
        testScheduler.advanceUntilIdle()
        assertEquals(300f, state.offsetPx)
        assertEquals(300f, state.expandedHeightPx)
    }

    @Test fun resetContentCapRestoresCeiling() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        state.onContentHeight(contentHeight = 300f, offered = 600f, scope = this)
        state.resetContentCap(peek = 100f)
        animated { state.expand() }
        assertEquals(600f, state.offsetPx)
    }

    @Test fun resetContentCapRevivesVisibleSheetShrunkBelowPeek() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 300f, expanded = 600f)
        // Transient shorter content (e.g. "Finding route…") snaps the visible sheet down.
        state.onContentHeight(contentHeight = 120f, offered = 300f, scope = this)
        testScheduler.advanceUntilIdle()
        assertEquals(120f, state.offsetPx)
        // Taller replacement content resets the cap and restores the sheet to its peek.
        animated { state.resetContentCap(peek = 300f) }
        assertEquals(300f, state.offsetPx)
    }

    @Test fun degenerateFirstMeasurementDoesNotLockSheetAtZero() = scope.runTest {
        // A first measurement can land before the window/insets are real
        // (available height still zero). That must not lock the sheet in:
        // `measured` used to flip true with the sheet snapped to zero, and
        // every later measurement only revived a sheet resting *above*
        // zero, so the sheet stayed invisible and `growBy` no-oped at
        // zero forever — no drag could ever bring it back.
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 0f, expanded = 0f)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(100f, state.offsetPx)
    }

    @Test fun degenerateFirstMeasurementForHiddenSheetWaitsForRealHeight() = scope.runTest {
        // Cold-start deep link: Hidden sheet receives an initial exp=0 layout
        // pass before insets settle. partialExpand() must wait for a real
        // availablePx > 0 measurement instead of animating to peek=0.
        val state = FreeHeightSheetState(SheetValue.Hidden)
        state.onMeasured(peek = 400f, expanded = 0f)
        assertEquals(false, state.isMeasured)
        val expandJob = launch { animated { state.partialExpand() } }
        testScheduler.advanceUntilIdle()
        state.onMeasured(peek = 400f, expanded = 2000f)
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        testScheduler.advanceUntilIdle()
        expandJob.join()
        assertEquals(400f, state.offsetPx)
    }

    @Test fun hiddenByHostIsNotRevivedByLaterMeasurement() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.PartiallyExpanded)
        state.onMeasured(peek = 100f, expanded = 600f)
        animated { state.hide() }
        assertEquals(0f, state.offsetPx)
        state.onMeasured(peek = 120f, expanded = 600f)
        testScheduler.advanceUntilIdle()
        assertEquals(0f, state.offsetPx)
    }

    @Test fun flingHiddenSheetReturnsVelocity() = scope.runTest {
        val state = FreeHeightSheetState(SheetValue.Hidden)
        state.onMeasured(peek = 100f, expanded = 600f)
        assertEquals(500f, state.flingBy(500f))
    }
}
