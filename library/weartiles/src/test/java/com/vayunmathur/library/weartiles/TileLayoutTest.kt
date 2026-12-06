package com.vayunmathur.library.weartiles

import kotlin.test.Test
import kotlin.test.assertTrue

class TileLayoutTest {

    @Test
    fun layoutCarriesSnapshotTextAndLaunchTarget() {
        val snapshot = TileSnapshot(appName = "Weather", primary = "21°", secondary = "Clear", iconResId = 42)
        val proto = TileLayout.build(snapshot, "com.vayunmathur.weather", "com.vayunmathur.weather.ui.WearMainActivity")
            .toFingerprint()
        assertTrue(proto.contains("Weather"), proto)
        assertTrue(proto.contains("21°"), proto)
        assertTrue(proto.contains("Clear"), proto)
        assertTrue(proto.contains("com.vayunmathur.weather"), proto)
        assertTrue(proto.contains(TILE_ICON_RESOURCE_ID), proto)
    }

    @Test
    fun emptySnapshotRendersDashFallback() {
        val proto = TileLayout.build(TileSnapshot.empty("Clock"), "com.vayunmathur.clock", "X").toFingerprint()
        assertTrue(proto.contains("—"), proto)
    }
}

private fun androidx.wear.protolayout.LayoutElementBuilders.LayoutElement.toFingerprint(): String =
    toString()
