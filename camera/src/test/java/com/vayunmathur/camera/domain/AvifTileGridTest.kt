package com.vayunmathur.camera.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AvifTileGridTest {

    private fun pixel9ProXlLimits(
        maxArea: Long = 3840L * 2176L,
        widthAlignment: Int = 8,
        heightAlignment: Int = 8,
        canSwapWidthHeight: Boolean = true,
    ) = AvifCodecLimits(
        minWidth = 64,
        maxWidth = 3840,
        minHeight = 64,
        maxHeight = 2176,
        maxArea = maxArea,
        widthAlignment = widthAlignment,
        heightAlignment = heightAlignment,
        canSwapWidthHeight = canSwapWidthHeight,
    )

    @Test
    fun singleTileWhenImageFitsInOneFrame() {
        val plan = AvifTileGrid.plan(1920, 1080, pixel9ProXlLimits(widthAlignment = 2, heightAlignment = 2))
        assertNotNull(plan)
        assertEquals(1, plan.cols)
        assertEquals(1, plan.rows)
        assertFalse(plan.isTiled)
        assertEquals(1920, plan.tileWidth)
        assertEquals(1080, plan.tileHeight)
        assertEquals(1920, plan.outputWidth)
        assertEquals(1080, plan.outputHeight)
    }

    @Test
    fun singleTileAlignsOddAndSmallDimensionsToEvenCodecAlignment() {
        val limits = pixel9ProXlLimits(widthAlignment = 16, heightAlignment = 8)
        val odd = AvifTileGrid.plan(1001, 751, limits)
        assertNotNull(odd)
        assertEquals(1, odd.cols)
        assertEquals(1, odd.rows)
        assertEquals(1008, odd.tileWidth)
        assertEquals(752, odd.tileHeight)
        assertEquals(0, odd.tileWidth % 16)
        assertEquals(0, odd.tileHeight % 8)

        val tiny = AvifTileGrid.plan(20, 30, limits)
        assertNotNull(tiny)
        assertEquals(64, tiny.tileWidth)
        assertEquals(64, tiny.tileHeight)
    }

    @Test
    fun portrait12MpSplitsCleanlyUnderPixel9Cap() {
        // 3060x4080 exceeds 3840x2176 single-frame cap (12.48 MP > 8.35 MP).
        val limits = pixel9ProXlLimits()
        val plan = AvifTileGrid.plan(3060, 4080, limits)
        assertNotNull(plan)
        assertTrue(plan.isTiled)
        assertTrue(plan.tileWidth.toLong() * plan.tileHeight.toLong() <= limits.maxArea)
        assertTrue(plan.cols * plan.tileWidth >= 3060)
        assertTrue(plan.rows * plan.tileHeight >= 4080)
        assertEquals(0, plan.tileWidth % 8)
        assertEquals(0, plan.tileHeight % 8)
        // With 8.35 MP cap, 1x2 (3064x2040 = 6.25 MP) fits in just 2 tiles.
        assertEquals(1, plan.cols)
        assertEquals(2, plan.rows)
        assertEquals(3064, plan.tileWidth)
        assertEquals(2040, plan.tileHeight)
    }

    @Test
    fun portrait12MpUses2x2WhenAreaCapRequiresFourTiles() {
        // Tighter cap (e.g. 4.2 MP / 2176x2176): 1x2 (6.25 MP) won't fit -> 2x2 of 1536x2040.
        val limits = AvifCodecLimits(
            minWidth = 64,
            maxWidth = 2176,
            minHeight = 64,
            maxHeight = 2176,
            maxArea = 4_200_000L,
            widthAlignment = 16,
            heightAlignment = 8,
            canSwapWidthHeight = false,
        )
        val plan = AvifTileGrid.plan(3060, 4080, limits)
        assertNotNull(plan)
        assertEquals(2, plan.cols)
        assertEquals(2, plan.rows)
        assertEquals(1536, plan.tileWidth)
        assertEquals(2040, plan.tileHeight)
        assertTrue(plan.tileWidth.toLong() * plan.tileHeight.toLong() <= limits.maxArea)
    }

    @Test
    fun landscape12MpRespectsCanSwapWidthHeight() {
        val swappable = pixel9ProXlLimits(widthAlignment = 16, heightAlignment = 16, canSwapWidthHeight = true)
        val planSwap = AvifTileGrid.plan(4080, 3060, swappable)
        assertNotNull(planSwap)
        // 2x1 tiles of 2048x3072 fit when 2048<=2176 and 3072<=3840 (swapped).
        assertEquals(2, planSwap.tileCount)

        val nonSwappable = pixel9ProXlLimits(widthAlignment = 16, heightAlignment = 16, canSwapWidthHeight = false)
        val planNoSwap = AvifTileGrid.plan(4080, 3060, nonSwappable)
        assertNotNull(planNoSwap)
        assertEquals(2, planNoSwap.cols)
        assertEquals(2, planNoSwap.rows)
        assertTrue(planNoSwap.tileWidth <= nonSwappable.maxWidth)
        assertTrue(planNoSwap.tileHeight <= nonSwappable.maxHeight)
    }

    @Test
    fun highRes50MpTilesUnderPixel9Cap() {
        val limits = pixel9ProXlLimits()
        val plan = AvifTileGrid.plan(8160, 6120, limits)
        assertNotNull(plan)
        assertTrue(plan.isTiled)
        assertTrue(plan.cols * plan.tileWidth >= 8160)
        assertTrue(plan.rows * plan.tileHeight >= 6120)
        assertTrue(plan.tileWidth.toLong() * plan.tileHeight.toLong() <= limits.maxArea)
    }

    @Test
    fun extractTileClampsBorderPixelsInsteadOfZeroPadding() {
        // 5x5 image tiled into 2x2 tiles of 4x4 (so right col has 1 valid px, bottom row 1 valid px).
        val plan = AvifTilePlan(
            cols = 2,
            rows = 2,
            tileWidth = 4,
            tileHeight = 4,
            outputWidth = 5,
            outputHeight = 5,
        )
        val src = IntArray(25) { i -> 0xFF000000.toInt() or (i + 1) }

        // Bottom-right tile starts at (4, 4), only 1x1 valid pixel: src[24].
        val br = AvifTileGrid.extractTileArgb(src, plan, col = 1, row = 1)
        assertEquals(16, br.size)
        assertTrue(br.all { it == src[24] }, "All clamped BR pixels must equal corner pixel")

        // Top-right tile starts at (4, 0): col 0 gets src[y*5 + 4], cols 1..3 repeat it.
        val tr = AvifTileGrid.extractTileArgb(src, plan, col = 1, row = 0)
        for (y in 0 until 4) {
            val expected = src[y * 5 + 4]
            for (x in 0 until 4) {
                assertEquals(expected, tr[y * 4 + x], "TR ($x,$y)")
            }
        }
    }

    @Test
    fun alignSingleFrameAndResizeGrayscale() {
        val limits = pixel9ProXlLimits(widthAlignment = 16, heightAlignment = 8)
        val aligned = AvifTileGrid.alignSingleFrame(765, 1020, limits)
        assertEquals(768 to 1024, aligned)

        val uniform = ByteArray(16) { 200.toByte() }
        val resized = AvifTileGrid.resizeGrayscale(uniform, 4, 4, 8, 6)
        assertEquals(48, resized.size)
        assertTrue(resized.all { (it.toInt() and 0xFF) == 200 })
    }

    @Test
    fun rejectsDegenerateInputsAndLimits() {
        val limits = pixel9ProXlLimits()
        assertNull(AvifTileGrid.plan(0, 100, limits))
        assertNull(AvifTileGrid.plan(100, -1, limits))
        assertNull(AvifTileGrid.plan(100, 100, limits.copy(maxArea = 0L)))
        assertNull(AvifTileGrid.plan(100, 100, limits.copy(maxWidth = 32, minWidth = 64)))
    }
}
