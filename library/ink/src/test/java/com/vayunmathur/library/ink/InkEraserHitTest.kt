package com.vayunmathur.library.ink

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Eraser hit-testing over sampled stroke centrelines. Regression: the eraser
 * used to hit-test only each stroke's bounding box, so touching an empty
 * corner of the box erased a stroke the eraser never came near.
 */
class InkEraserHitTest {
    @Test fun emptyCornerOfDiagonalBoundingBoxDoesNotErase() {
        // Diagonal ink from (0, 0) to (100, 100); (0, 100) is inside its
        // bounding box but ~70.7px from the stroke itself.
        val index =
            eraserTargetIndex(
                pointSets = listOf(listOf(0f to 0f, 100f to 100f)),
                brushSizes = listOf(4f),
                touchX = 0f,
                touchY = 100f,
            )
        assertNull(index)
    }

    @Test fun touchOnAndNearStrokeErasesButFarTouchDoesNot() {
        val points = listOf(listOf(0f to 0f, 100f to 100f))
        val sizes = listOf(4f)
        // On the centreline.
        assertEquals(0, eraserTargetIndex(points, sizes, 50f, 50f))
        // ~14.1px off the centreline: within 20px radius + half the brush.
        assertEquals(0, eraserTargetIndex(points, sizes, 70f, 50f))
        // ~30.4px off the centreline: outside the widened stroke.
        assertNull(eraserTargetIndex(points, sizes, 93f, 50f))
    }

    @Test fun laterBoundingBoxOnlyStrokeDoesNotShadowStrokeActuallyTouched() {
        // Touch (10, 50) lies on the horizontal stroke and inside the later
        // diagonal's bounding box, but ~28.3px from the diagonal itself.
        // The old last-bounding-box-hit logic erased the diagonal.
        val index =
            eraserTargetIndex(
                pointSets =
                    listOf(
                        listOf(0f to 50f, 100f to 50f),
                        listOf(0f to 0f, 100f to 100f),
                    ),
                brushSizes = listOf(4f, 4f),
                touchX = 10f,
                touchY = 50f,
            )
        assertEquals(0, index)
    }

    @Test fun topmostStrokeWinsWhenSeveralAreActuallyHit() {
        val index =
            eraserTargetIndex(
                pointSets =
                    listOf(
                        listOf(0f to 50f, 100f to 50f),
                        listOf(0f to 52f, 100f to 52f),
                    ),
                brushSizes = listOf(4f, 4f),
                touchX = 50f,
                touchY = 51f,
            )
        assertEquals(1, index)
    }

    @Test fun dotStrokeAndSegmentEndpointsUsePointDistance() {
        val dot = listOf(listOf(50f to 50f))
        // 20px from the dot's centre: within 20px radius + half of size 10.
        assertEquals(0, eraserTargetIndex(dot, listOf(10f), 70f, 50f))
        // 30px away: outside.
        assertNull(eraserTargetIndex(dot, listOf(10f), 80f, 50f))

        val segment = listOf(listOf(0f to 0f, 100f to 0f))
        // Past the end but 10px from the endpoint: still a hit.
        assertEquals(0, eraserTargetIndex(segment, listOf(4f), 110f, 0f))
        assertNull(eraserTargetIndex(segment, listOf(4f), 130f, 0f))
    }

    @Test fun emptyInputsNeverHit() {
        assertNull(
            eraserTargetIndex(
                pointSets = listOf(emptyList(), listOf(0f to 0f)),
                brushSizes = listOf(4f, 4f),
                touchX = 100f,
                touchY = 100f,
            ),
        )
        assertNull(eraserTargetIndex(emptyList(), emptyList(), 0f, 0f))
    }
}
