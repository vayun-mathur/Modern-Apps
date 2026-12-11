package com.vayunmathur.launcher.domain

import com.vayunmathur.launcher.ui.components.CellMetrics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the GrapheneOS Launcher3 geometry measured from the pulled
 * Launcher3QuickStep 17 APK (device_profiles.xml, handheld spec files,
 * paddings_5_col.xml, dimens). If the stock build changes, these numbers
 * should be re-measured, not adjusted to fit.
 */
class Launcher3GeometryTest {

    @Test
    fun `measured icon sizes for stock phone grids`() {
        assertEquals(66f, Launcher3Geometry.iconSizeDp(4))
        assertEquals(57f, Launcher3Geometry.iconSizeDp(5))
        assertEquals(14f, Launcher3Geometry.labelTextSizeSp(4))
        assertEquals(12f, Launcher3Geometry.labelTextSizeSp(5))
    }

    @Test
    fun `icon size shrinks as columns grow beyond the stock grids`() {
        val sizes = (3..6).map { Launcher3Geometry.iconSizeDp(it) }
        assertEquals(sizes.sortedDescending(), sizes)
        assertTrue(sizes.all { it > 0f })
    }

    @Test
    fun `all apps and folder columns follow the workspace`() {
        assertEquals(4, Launcher3Geometry.allAppsColumns(4))
        assertEquals(5, Launcher3Geometry.allAppsColumns(5))
        assertEquals(3, Launcher3Geometry.folderColumns(4))
        assertEquals(4, Launcher3Geometry.folderColumns(5))
    }

    @Test
    fun `adaptive all apps columns keep compact phone count and widen on tablets`() {
        assertEquals(4, Launcher3Geometry.adaptiveAllAppsColumns(4, isMedium = false, isExpanded = false))
        assertEquals(5, Launcher3Geometry.adaptiveAllAppsColumns(5, isMedium = false, isExpanded = false))
        assertEquals(6, Launcher3Geometry.adaptiveAllAppsColumns(4, isMedium = true, isExpanded = false))
        assertEquals(6, Launcher3Geometry.adaptiveAllAppsColumns(5, isMedium = true, isExpanded = false))
        assertEquals(7, Launcher3Geometry.adaptiveAllAppsColumns(5, isMedium = false, isExpanded = true))
        assertEquals(8, Launcher3Geometry.adaptiveAllAppsColumns(8, isMedium = false, isExpanded = true))
    }

    @Test
    fun `workspace top padding follows the paddings_5_col buckets`() {
        assertEquals(0f, Launcher3Geometry.workspaceTopPaddingDp(0f))
        assertEquals(0f, Launcher3Geometry.workspaceTopPaddingDp(23f))
        assertEquals(8f, Launcher3Geometry.workspaceTopPaddingDp(45f))
        assertEquals(16f, Launcher3Geometry.workspaceTopPaddingDp(64f))
        assertEquals(36f, Launcher3Geometry.workspaceTopPaddingDp(115f))
        assertEquals(48f, Launcher3Geometry.workspaceTopPaddingDp(139f))
        assertEquals(60f, Launcher3Geometry.workspaceTopPaddingDp(155f))
        assertEquals(72f, Launcher3Geometry.workspaceTopPaddingDp(400f))
    }

    @Test
    fun `workspace bottom extra stays zero for the first buckets`() {
        assertEquals(0f, Launcher3Geometry.workspaceBottomExtraDp(45f))
        assertEquals(16f, Launcher3Geometry.workspaceBottomExtraDp(64f))
        assertEquals(72f, Launcher3Geometry.workspaceBottomExtraDp(400f))
    }

    @Test
    fun `popup shortcut and badge dimens match the stock resources`() {
        assertEquals(52f, Launcher3Geometry.PopupItemHeightDp)
        assertEquals(216f, Launcher3Geometry.PopupItemWidthDp)
        assertEquals(35f, Launcher3Geometry.DeepShortcutIconDp)
        assertEquals(20f, Launcher3Geometry.SystemShortcutIconDp)
        assertEquals(24f, Launcher3Geometry.ProfileBadgeDp)
        assertEquals(3f, Launcher3Geometry.DraggedBubbleElevationDp)
        assertEquals(17f, Launcher3Geometry.PredictionDividerHeightDp)
        assertEquals(1.14f, Launcher3Geometry.FolderLabelTextScale)
    }

    @Test
    fun `workspace scale behind the drawer is the stock dimen`() {
        assertEquals(0.97f, Launcher3Geometry.WorkspaceContentScale)
        assertEquals(
            Launcher3Geometry.WorkspaceContentScale,
            LauncherTuning.WorkspaceScaleBehindDrawer,
        )
    }
}

class CellMetricsGeometryTest {

    private val metrics = CellMetrics(
        columns = 5,
        rows = 5,
        cellWidthPx = 60,
        cellHeightPx = 100,
        paddingLeftPx = 30,
        paddingTopPx = 0,
        gutterXPx = 45,
        gutterYPx = 45,
    )

    @Test
    fun `pitch and spans include the gutters`() {
        assertEquals(105, metrics.pitchXPx)
        assertEquals(145, metrics.pitchYPx)
        assertEquals(60, metrics.spanWidthPx(1))
        assertEquals(165, metrics.spanWidthPx(2))
        assertEquals(245, metrics.spanHeightPx(2))
    }

    @Test
    fun `cellAt accounts for the edge margin`() {
        assertEquals(0 to 0, metrics.cellAt(30f, 0f))
        assertEquals(0 to 0, metrics.cellAt(89f, 99f))
        assertEquals(1 to 1, metrics.cellAt(135f, 145f))
        assertEquals(4 to 4, metrics.cellAt(10_000f, 10_000f))
        assertEquals(0 to 0, metrics.cellAt(-50f, -50f))
    }
}
