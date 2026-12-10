package com.vayunmathur.library.weartiles

import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TileLayoutTest {
    @Test
    fun layoutCarriesSnapshotTextAndLaunchTarget() {
        val snapshot = TileSnapshot(appName = "Weather", primary = "21°", secondary = "Clear", iconResId = 42)
        val root = TileLayout.build(snapshot, "com.vayunmathur.weather", "com.vayunmathur.weather.MainActivity")
        val proto = root.toString()
        assertTrue(proto.contains("Weather"), proto)
        assertTrue(proto.contains("21°"), proto)
        assertTrue(proto.contains("Clear"), proto)
        assertTrue(proto.contains("com.vayunmathur.weather"), proto)
        assertTrue(proto.contains("com.vayunmathur.weather.MainActivity"), proto)
        assertTrue(proto.contains(TILE_ICON_RESOURCE_ID), proto)
    }

    @Test
    fun rootBoxExpandsPadsAndOwnsClickable() {
        val snapshot =
            TileSnapshot(
                appName = "Calendar",
                primary = "Very long event title that should wrap and ellipsize cleanly on round watch faces",
                secondary = "Mon 10:00 AM · Conference Room",
            )
        val root =
            TileLayout.build(
                snapshot,
                "com.vayunmathur.calendar",
                "com.vayunmathur.calendar.MainActivity",
            ) as LayoutElementBuilders.Box

        assertTrue(root.width is DimensionBuilders.ExpandedDimensionProp)
        assertTrue(root.height is DimensionBuilders.ExpandedDimensionProp)

        val rootModifiers = assertNotNull(root.modifiers)
        assertNotNull(rootModifiers.clickable)
        val padding = assertNotNull(rootModifiers.padding)
        assertEquals(TileLayout.HORIZONTAL_PADDING_DP, padding.start?.value)
        assertEquals(TileLayout.HORIZONTAL_PADDING_DP, padding.end?.value)
        assertEquals(TileLayout.VERTICAL_PADDING_DP, padding.top?.value)
        assertEquals(TileLayout.VERTICAL_PADDING_DP, padding.bottom?.value)

        val column = root.contents.single() as LayoutElementBuilders.Column
        assertTrue(column.width is DimensionBuilders.ExpandedDimensionProp)
        assertNull(column.modifiers?.clickable)

        val texts = column.contents.filterIsInstance<LayoutElementBuilders.Text>()
        assertEquals(3, texts.size)
        for (text in texts) {
            assertTrue((text.maxLines?.value ?: 0) >= 1)
            assertEquals(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END, text.overflow?.value)
            assertEquals(LayoutElementBuilders.TEXT_ALIGN_CENTER, text.multilineAlignment?.value)
        }
    }

    @Test
    fun emptySnapshotRendersDashFallback() {
        val proto =
            TileLayout
                .build(
                    TileSnapshot.empty("Clock"),
                    "com.vayunmathur.clock",
                    "com.vayunmathur.clock.MainActivity",
                ).toString()
        assertTrue(proto.contains("—"), proto)
    }

    @Test
    fun resourcesVersionEncodesAndDecodesIconResId() {
        assertEquals(MaTileService.RESOURCES_VERSION_NONE, MaTileService.resourcesVersionFor(0))
        assertEquals("icon_42", MaTileService.resourcesVersionFor(42))
        assertEquals(42, MaTileService.iconResIdFromResourcesVersion("icon_42"))
        assertEquals(0, MaTileService.iconResIdFromResourcesVersion(MaTileService.RESOURCES_VERSION_NONE))
        assertEquals(0, MaTileService.iconResIdFromResourcesVersion(""))
        assertEquals(0, MaTileService.iconResIdFromResourcesVersion(null))
        assertEquals(0, MaTileService.iconResIdFromResourcesVersion("icon_notanumber"))
        assertEquals(0, MaTileService.iconResIdFromResourcesVersion("icon_0"))
    }

    @Test
    fun buildTileAndResourcesReflectIconResId() {
        val tileWithIcon =
            MaTileService.buildTile(
                TileSnapshot(appName = "Weather", primary = "70°", iconResId = 123, freshnessMillis = 60_000L),
                "com.vayunmathur.weather",
                "com.vayunmathur.weather.MainActivity",
            )
        assertEquals("icon_123", tileWithIcon.resourcesVersion)
        assertEquals(60_000L, tileWithIcon.freshnessIntervalMillis)

        val resourcesWithIcon = MaTileService.buildResources(tileWithIcon.resourcesVersion)
        assertEquals("icon_123", resourcesWithIcon.version)
        val mapped = resourcesWithIcon.idToImageMapping[TILE_ICON_RESOURCE_ID]
        assertEquals(123, mapped?.androidResourceByResId?.resourceId)

        val tileNoIcon =
            MaTileService.buildTile(
                TileSnapshot(appName = "Clock", primary = "No alarms"),
                "com.vayunmathur.clock",
                "com.vayunmathur.clock.MainActivity",
            )
        assertEquals(MaTileService.RESOURCES_VERSION_NONE, tileNoIcon.resourcesVersion)
        val resourcesNoIcon = MaTileService.buildResources(tileNoIcon.resourcesVersion)
        assertEquals(MaTileService.RESOURCES_VERSION_NONE, resourcesNoIcon.version)
        assertTrue(resourcesNoIcon.idToImageMapping.isEmpty())
    }

    @Test
    fun buildTileClampsNegativeFreshnessIntervalToZero() {
        val tile =
            MaTileService.buildTile(
                TileSnapshot(appName = "Clock", primary = "7:00 AM", freshnessMillis = -5_000L),
                "com.vayunmathur.clock",
                "com.vayunmathur.clock.MainActivity",
            )
        assertEquals(0L, tile.freshnessIntervalMillis)
    }

    @Test
    fun layoutResolvesRelativeLaunchClassNameAgainstPackageName() {
        val root =
            TileLayout.build(
                TileSnapshot(appName = "Weather", primary = "21°"),
                "com.vayunmathur.weather",
                ".MainActivity",
            )
        val proto = root.toString()
        assertTrue(proto.contains("com.vayunmathur.weather.MainActivity"), proto)
    }
}
