package com.vayunmathur.launcher.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.WidgetResize
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Compose tests (Robolectric + createComposeRule) for [WidgetResizeFrame]:
 * the frame composes around a rect, dragging a handle past a cell reports
 * steps through `onStep`, and release fires `onRelease`.
 */
@RunWith(AndroidJUnit4::class)
class LauncherResizeFrameTest {

    @get:Rule val rule = createComposeRule()

    private fun show(
        rect: CellRect = CellRect(0, 0, 2, 2),
        onStep: (CellRect, WidgetResize.Edge) -> Boolean = { _, _ -> true },
        onRelease: () -> Unit = {},
    ) {
        rule.setContent {
            Box(Modifier.size(400.dp)) {
                WidgetResizeFrame(
                    rect = rect,
                    cellWidthPx = 100,
                    cellHeightPx = 100,
                    onStep = onStep,
                    onRelease = onRelease,
                )
            }
        }
    }

    @Test fun frameComposes() {
        show()
    }

    @Test fun dragRightHandleStepsOutward() {
        val steps = mutableListOf<Pair<CellRect, WidgetResize.Edge>>()
        var released = false
        show(
            onStep = { r, e ->
                steps += r to e
                true
            },
            onRelease = { released = true },
        )
        // The right handle sits on the frame's east edge centre: start the
        // swipe just inside the root's right edge and drag further right.
        val bounds = rule.onRoot().fetchSemanticsNode().boundsInRoot
        rule.onRoot().performTouchInput {
            swipe(
                start = Offset(bounds.width - 40f, bounds.height / 2f),
                end = Offset(bounds.width + 200f, bounds.height / 2f),
            )
        }
        rule.waitForIdle()
        assertTrue(steps.isNotEmpty())
        assertEquals(WidgetResize.Edge.Right, steps.first().second)
        assertTrue(released)
    }

    @Test fun dragRightHandleStepsMultipleCellsContinuously() {
        val steps = mutableListOf<CellRect>()
        var releases = 0
        rule.setContent {
            var current by remember { mutableStateOf(CellRect(0, 0, 1, 2)) }
            Box(Modifier.size(120.dp)) {
                WidgetResizeFrame(
                    rect = current,
                    cellWidthPx = 60,
                    cellHeightPx = 60,
                    onStep = { candidate, _ ->
                        current = candidate
                        steps += candidate
                        true
                    },
                    onRelease = { releases += 1 },
                )
            }
        }
        val bounds = rule.onRoot().fetchSemanticsNode().boundsInRoot
        rule.onRoot().performTouchInput {
            swipe(
                start = Offset(bounds.width - 5f, bounds.height / 2f),
                end = Offset(bounds.width + 180f, bounds.height / 2f),
                durationMillis = 300L,
            )
        }
        rule.waitForIdle()
        assertTrue(
            steps.size >= 2,
            "expected multiple continuous resize steps, got $steps (releases=$releases, bounds=$bounds)",
        )
        assertTrue(steps.last().spanX >= 3, "expected spanX >= 3, got ${steps.last()}")
        assertEquals(1, releases, "expected single onRelease at end of continuous drag")
    }

    @Test fun widgetResizePureMathHolds() {
        // Sanity anchor for the gesture mapping: one cell right on the right edge.
        assertEquals(
            CellRect(0, 0, 3, 2),
            WidgetResize.resized(CellRect(0, 0, 2, 2), WidgetResize.Edge.Right, 1),
        )
    }
}
