package com.vayunmathur.youpipe.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoSheetDragMathTest {

    @Test
    fun collapseDistance_subtractsMiniBarAndBottomNavClearance() {
        assertEquals(0f, VideoSheetDragMath.collapseDistancePx(0f, 180f, 192f))
        assertEquals(0f, VideoSheetDragMath.collapseDistancePx(-100f, 180f, 192f))
        assertEquals(1628f, VideoSheetDragMath.collapseDistancePx(2000f, 180f, 192f))
        assertEquals(1820f, VideoSheetDragMath.collapseDistancePx(2000f, 180f, 0f))
        // Clamps to at least 1px for tiny containers so division never hits zero.
        assertEquals(1f, VideoSheetDragMath.collapseDistancePx(100f, 180f, 192f))
    }

    @Test
    fun clampAndProgress_boundOffsetsToZeroThroughOne() {
        assertEquals(0f, VideoSheetDragMath.clampDragOffset(-50f, 1000f))
        assertEquals(400f, VideoSheetDragMath.clampDragOffset(400f, 1000f))
        assertEquals(1000f, VideoSheetDragMath.clampDragOffset(1400f, 1000f))
        assertEquals(0f, VideoSheetDragMath.clampDragOffset(100f, 0f))

        assertEquals(0f, VideoSheetDragMath.dragProgress(100f, 0f))
        assertEquals(0f, VideoSheetDragMath.dragProgress(-20f, 1000f))
        assertEquals(0.25f, VideoSheetDragMath.dragProgress(250f, 1000f))
        assertEquals(1f, VideoSheetDragMath.dragProgress(1500f, 1000f))
    }

    @Test
    fun shouldCollapseOnRelease_respectsDistanceAndVelocityThresholds() {
        // Below distance threshold with slow release -> spring back.
        assertFalse(VideoSheetDragMath.shouldCollapseOnRelease(0.10f, 100f))
        assertFalse(VideoSheetDragMath.shouldCollapseOnRelease(0.29f, 0f))

        // At or above distance threshold with neutral velocity -> collapse.
        assertTrue(VideoSheetDragMath.shouldCollapseOnRelease(0.30f, 0f))
        assertTrue(VideoSheetDragMath.shouldCollapseOnRelease(0.65f, 200f))

        // Strong downward fling collapses even with small drag distance, but not at zero progress.
        assertTrue(VideoSheetDragMath.shouldCollapseOnRelease(0.05f, 1200f))
        assertFalse(VideoSheetDragMath.shouldCollapseOnRelease(0f, 1500f))

        // Strong upward flick cancels collapse even when dragged past the distance threshold.
        assertFalse(VideoSheetDragMath.shouldCollapseOnRelease(0.60f, -1200f))
    }

    @Test
    fun alphaAndCornerCurves_areContinuousAndBounded() {
        assertEquals(1f, VideoSheetDragMath.detailsAlpha(0f))
        assertTrue(VideoSheetDragMath.detailsAlpha(0.25f) in 0.4f..0.7f)
        assertEquals(0f, VideoSheetDragMath.detailsAlpha(0.55f))
        assertEquals(0f, VideoSheetDragMath.detailsAlpha(1f))

        assertEquals(0f, VideoSheetDragMath.miniBarChromeAlpha(0f))
        assertEquals(0f, VideoSheetDragMath.miniBarChromeAlpha(0.35f))
        assertTrue(VideoSheetDragMath.miniBarChromeAlpha(0.65f) in 0.4f..0.7f)
        assertEquals(1f, VideoSheetDragMath.miniBarChromeAlpha(0.90f))
        assertEquals(1f, VideoSheetDragMath.miniBarChromeAlpha(1f))

        // Corners round while detached mid-drag and flatten at rest (0) and docked (1).
        assertEquals(0f, VideoSheetDragMath.sheetCornerRadiusDp(0f))
        assertEquals(VideoSheetDragMath.MAX_TOP_CORNER_RADIUS_DP, VideoSheetDragMath.sheetCornerRadiusDp(0.5f))
        assertEquals(0f, VideoSheetDragMath.sheetCornerRadiusDp(1f))

        assertEquals(0f, VideoSheetDragMath.backdropDimAlpha(0f))
        assertTrue(VideoSheetDragMath.backdropDimAlpha(0.5f) > 0f)
        assertEquals(0f, VideoSheetDragMath.backdropDimAlpha(1f))
    }

    @Test
    fun interpolateVideoBox_morphsFromFullPlayerToMiniPlayerThumbnail() {
        val atStart = VideoSheetDragMath.interpolateVideoBox(
            fullWidthPx = 1080f,
            fullHeightPx = 608f,
            miniThumbWidthPx = 235f,
            miniThumbHeightPx = 132f,
            miniStartPaddingPx = 36f,
            miniTopPaddingPx = 24f,
            progress = 0f,
        )
        assertEquals(1080f, atStart.widthPx)
        assertEquals(608f, atStart.heightPx)
        assertEquals(0f, atStart.startPaddingPx)
        assertEquals(0f, atStart.topPaddingPx)
        assertEquals(0f, atStart.cornerRadiusDp)

        val atEnd = VideoSheetDragMath.interpolateVideoBox(
            fullWidthPx = 1080f,
            fullHeightPx = 608f,
            miniThumbWidthPx = 235f,
            miniThumbHeightPx = 132f,
            miniStartPaddingPx = 36f,
            miniTopPaddingPx = 24f,
            progress = 1f,
        )
        assertEquals(235f, atEnd.widthPx)
        assertEquals(132f, atEnd.heightPx)
        assertEquals(36f, atEnd.startPaddingPx)
        assertEquals(24f, atEnd.topPaddingPx)
        assertEquals(VideoSheetDragMath.MINI_PLAYER_THUMB_CORNER_DP, atEnd.cornerRadiusDp)

        val midHeader = VideoSheetDragMath.miniBarHeaderHeightPx(600f, 180f, 0.5f)
        assertEquals(390f, midHeader)
    }
}
