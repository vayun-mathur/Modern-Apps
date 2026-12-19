package com.vayunmathur.watch.wear.ui

import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.domain.RotaryVolumeAccumulator
import com.vayunmathur.watch.wear.domain.computeNowPlayingMetrics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchWearUiFormatTest {
    @Test
    fun `formatMediaTime formats seconds minutes and hours cleanly`() {
        assertEquals("0:00", formatMediaTime(-5_000L))
        assertEquals("0:00", formatMediaTime(0L))
        assertEquals("0:09", formatMediaTime(9_900L))
        assertEquals("3:05", formatMediaTime(185_000L))
        assertEquals("1:02:03", formatMediaTime(3_723_000L))
    }

    @Test
    fun `linkStateLabelRes maps every ConduitProtocol status and returns null for unknown`() {
        assertEquals(R.string.link_state_connected, linkStateLabelRes(ConduitProtocol.STATUS_CONNECTED))
        assertEquals(R.string.link_state_connecting, linkStateLabelRes(ConduitProtocol.STATUS_CONNECTING))
        assertEquals(R.string.link_state_stopped, linkStateLabelRes(ConduitProtocol.STATUS_STOPPED))
        assertEquals(
            R.string.link_state_permission_missing,
            linkStateLabelRes(ConduitProtocol.STATUS_PERMISSION_MISSING),
        )
        assertEquals(R.string.link_state_bluetooth_off, linkStateLabelRes(ConduitProtocol.STATUS_BLUETOOTH_OFF))
        assertEquals(R.string.link_state_no_bonded_peer, linkStateLabelRes(ConduitProtocol.STATUS_NO_BONDED_PEER))
        assertEquals(R.string.link_state_failed, linkStateLabelRes(ConduitProtocol.STATUS_FAILED))
        assertEquals(R.string.link_state_not_installed, linkStateLabelRes(ConduitProtocol.STATUS_NOT_INSTALLED))
        assertEquals(R.string.link_state_unavailable, linkStateLabelRes(ConduitProtocol.STATUS_UNAVAILABLE))
        assertNull(linkStateLabelRes("CustomState"))
    }

    @Test
    fun `computeNowPlayingMetrics scales three-band layout for large and small watch screens`() {
        val large = computeNowPlayingMetrics(screenHeightDp = 227, screenWidthDp = 227)
        assertTrue(large.isLargeScreen)
        assertEquals(30f, large.topPaddingDp)
        assertEquals(80f, large.controlRowHeightDp)
        assertEquals(73.5f, large.headerHeightDp)
        assertTrue(large.headerHeightDp + large.controlRowHeightDp < 227f)

        val small = computeNowPlayingMetrics(screenHeightDp = 192, screenWidthDp = 192)
        assertFalse(small.isLargeScreen)
        assertEquals(24f, small.topPaddingDp)
        assertEquals(64f, small.controlRowHeightDp)
        assertEquals(68f, small.headerHeightDp)
        assertTrue(small.headerHeightDp + small.controlRowHeightDp < 192f)
    }

    @Test
    fun `RotaryVolumeAccumulator matches stock Wear OS scroll direction and resets on reversal`() {
        val acc = RotaryVolumeAccumulator(detentPx = 48f)
        // Positive verticalScrollPixels maps to volume up (matching stock Wear OS RotaryVolumeControls).
        assertEquals(0, acc.onVerticalScrollPixels(24f))
        assertEquals(1, acc.onVerticalScrollPixels(24f))
        // Reversing direction clears partial remainder so opposing turn responds cleanly.
        assertEquals(0, acc.onVerticalScrollPixels(20f))
        assertEquals(-1, acc.onVerticalScrollPixels(-48f))
        // Fast spin clamps to +-5.
        assertEquals(5, acc.onVerticalScrollPixels(500f))
        assertEquals(-5, acc.onVerticalScrollPixels(-500f))
        // Raw Android AXIS_SCROLL negates into verticalScrollPixels, matching AndroidComposeView.
        acc.reset()
        assertEquals(1, acc.onAxisScroll(axisScroll = -0.5f, verticalScrollFactorPx = 96f))
        assertEquals(-1, acc.onAxisScroll(axisScroll = 0.5f, verticalScrollFactorPx = 96f))
    }
}
