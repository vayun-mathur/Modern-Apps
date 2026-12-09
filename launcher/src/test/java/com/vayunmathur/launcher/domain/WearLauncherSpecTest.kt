package com.vayunmathur.launcher.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the stock Pixel Watch launcher geometry measured from stock sysui. */
class WearLauncherSpecTest {

    @Test
    fun stockGridConstants() {
        assertEquals(3, WearLauncherSpec.GRID_COLUMNS)
        assertEquals(48, WearLauncherSpec.GRID_ICON_SIZE_DP)
        assertEquals(52, WearLauncherSpec.GRID_ICON_SIZE_LARGE_DP)
        assertEquals(54, WearLauncherSpec.GRID_ICON_SIZE_XLARGE_DP)
        assertEquals(58, WearLauncherSpec.GRID_ICON_SIZE_XXLARGE_DP)
        assertEquals(6, WearLauncherSpec.GRID_ITEM_MARGIN_DP)
        assertEquals(12, WearLauncherSpec.HEADER_BOTTOM_MARGIN_DP)
        assertEquals(36, WearLauncherSpec.LIST_ICON_SIZE_DP)
        assertEquals(400, WearLauncherSpec.SCROLL_TO_TOP_DURATION_MS)
    }

    @Test
    fun iconSizeBumpsAtSw204() {
        assertEquals(48, WearLauncherSpec.gridIconSizeDp(192))
        assertEquals(52, WearLauncherSpec.gridIconSizeDp(204))
        assertEquals(52, WearLauncherSpec.gridIconSizeDp(213)) // Pixel Watch 426px @ 320dpi
        assertEquals(54, WearLauncherSpec.gridIconSizeDp(216))
        assertEquals(54, WearLauncherSpec.gridIconSizeDp(227))
        assertEquals(58, WearLauncherSpec.gridIconSizeDp(228))
    }

    @Test
    fun dominantColorAveragesOpaquePixels() {
        val red = 0xFFFF0000.toInt(); val blue = 0xFF0000FF.toInt(); val clear = 0x0000FF00
        assertEquals(0xFF7F007F.toInt(), WearLauncherSpec.dominantColorArgb(intArrayOf(red, blue, clear), 0))
        assertEquals(123, WearLauncherSpec.dominantColorArgb(intArrayOf(clear), 123))
    }

    @Test
    fun appViewModeResolution() {
        assertEquals(WearAppViewMode.LIST, resolveWearAppViewMode(null, "0"))
        assertEquals(WearAppViewMode.GRID, resolveWearAppViewMode(null, "1"))
        assertEquals(WearAppViewMode.GRID, resolveWearAppViewMode(null, null))
        assertEquals(WearAppViewMode.LIST, resolveWearAppViewMode(WearAppViewMode.LIST, "1"))
        assertEquals(WearAppViewMode.GRID, WearAppViewMode.fromValue("grid"))
        assertEquals(null, WearAppViewMode.fromValue("bogus"))
    }

    @Test
    fun promiseConstantsAndAmbientShift() {
        assertEquals(0.54f, WearLauncherSpec.PROMISE_ICON_ALPHA, 0.001f)
        assertEquals(28, WearLauncherSpec.PROMISE_ICON_INNER_SIZE_DP)
        assertEquals(2, WearLauncherSpec.LIST_SEPARATOR_DP)
        assertEquals(listOf(0, 1, 2, 0), (0..3).map { WearLauncherSpec.ambientShiftDp(it) })
        assertTrue(shouldRenderMonochrome(themedEnabled = true, hasMonochromeLayer = true, hasIcon = true))
        assertTrue(!shouldRenderMonochrome(themedEnabled = false, hasMonochromeLayer = true, hasIcon = true))
    }

    @Test
    fun promiseCellsSortInAndSkipInstalled() {
        val apps = listOf(WatchApp("a", ".A", "Calendar"), WatchApp("b", ".B", "Weather"))
        val cells = buildWearDrawerCells(
            apps,
            installing = listOf(
                InstallingApp("a", "Calendar", 0.5f), // already installed: skipped
                InstallingApp("c", "Maps", 0.2f),
            ),
        )
        assertTrue(cells.any { it is WearDrawerCell.PromiseCell && it.app.packageName == "c" })
        assertEquals(1, cells.count { it is WearDrawerCell.PromiseCell })
    }

    @Test
    fun topPaddingIsThirteenPercent() {
        assertEquals(27.69f, WearLauncherSpec.topPaddingDp(213), 0.01f)
    }

    @Test
    fun listModePreservesTenDpHorizontalPadding() {
        assertEquals(10, WearLauncherSpec.columnHorizontalPaddingDp(WearAppViewMode.LIST))
        assertEquals(0, WearLauncherSpec.columnHorizontalPaddingDp(WearAppViewMode.GRID))
    }

    @Test
    fun flashlightCellSitsAlphabetically() {
        val apps = listOf(
            WatchApp("a", ".A", "Calendar"),
            WatchApp("b", ".B", "Maps"),
            WatchApp("c", ".C", "Weather"),
        )
        val cells = buildWearDrawerCells(apps)
        val flashIndex = cells.indexOfFirst { it is WearDrawerCell.FlashlightCell }
        assertEquals(1, flashIndex) // after Calendar, before Maps
        assertEquals(4, cells.size)
    }

    @Test
    fun rowsChunkByThree() {
        val apps = (1..7).map { WatchApp("p$it", ".A", "App$it") }
        val rows = chunkWearDrawerRows(buildWearDrawerCells(apps))
        assertEquals(listOf(3, 3, 2), rows.map { it.size })
        assertTrue(rows.flatten().any { it is WearDrawerCell.FlashlightCell })
    }
}
