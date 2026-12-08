package com.vayunmathur.library.xr.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class XrLayoutTest {

    @Test
    fun noCapabilitiesRendersFlat() {
        assertEquals(XrLayoutMode.FLAT, decideLayout(XrCapabilitiesSnapshot.None))
        assertEquals(XrLayoutMode.FLAT, decideLayout(XrCapabilitiesSnapshot()))
    }

    @Test
    fun spatialUiEnablesPanel() {
        assertEquals(
            XrLayoutMode.SPATIAL_PANEL,
            decideLayout(XrCapabilitiesSnapshot(isSpatialUiEnabled = true)),
        )
    }

    @Test
    fun extrasAloneNeverEnablePanel() {
        assertEquals(
            XrLayoutMode.FLAT,
            decideLayout(
                XrCapabilitiesSnapshot(
                    isContent3dEnabled = true,
                    isAppEnvironmentEnabled = true,
                    isPassthroughControlEnabled = true,
                    isSpatialAudioEnabled = true,
                ),
            ),
        )
    }

    @Test
    fun spatialUiWinsWithExtrasPresent() {
        assertEquals(
            XrLayoutMode.SPATIAL_PANEL,
            decideLayout(
                XrCapabilitiesSnapshot(
                    isSpatialUiEnabled = true,
                    isContent3dEnabled = true,
                    isSpatialAudioEnabled = true,
                ),
            ),
        )
    }

    @Test
    fun panelDefaultsArePositive() {
        assertEquals(1488, MAIN_PANEL_WIDTH_DP)
        assertEquals(1056, MAIN_PANEL_HEIGHT_DP)
    }
}
