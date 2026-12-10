package com.vayunmathur.watch.wear.service

import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitServiceTest {
    @Test
    fun `selectConduitSelfStartAction never requests foreground start without Bluetooth permission`() {
        assertEquals(
            ConduitSelfStartAction.PLAIN_ONLY,
            selectConduitSelfStartAction(permissionGranted = false, alreadyForeground = false),
        )
        assertEquals(
            ConduitSelfStartAction.SKIP,
            selectConduitSelfStartAction(permissionGranted = false, alreadyForeground = true),
        )
        assertEquals(
            ConduitSelfStartAction.FOREGROUND_WITH_FALLBACK,
            selectConduitSelfStartAction(permissionGranted = true, alreadyForeground = false),
        )
        assertEquals(
            ConduitSelfStartAction.SKIP,
            selectConduitSelfStartAction(permissionGranted = true, alreadyForeground = true),
        )
    }

    @Test
    fun `shouldStartConduitOnResume only triggers when permission is granted and conduit is idle`() {
        assertTrue(shouldStartConduitOnResume(permissionGranted = true, linkState = ConduitProtocol.STATUS_STOPPED))
        assertTrue(
            shouldStartConduitOnResume(
                permissionGranted = true,
                linkState = ConduitProtocol.STATUS_PERMISSION_MISSING,
            ),
        )
        assertFalse(shouldStartConduitOnResume(permissionGranted = false, linkState = ConduitProtocol.STATUS_STOPPED))
        assertFalse(
            shouldStartConduitOnResume(
                permissionGranted = false,
                linkState = ConduitProtocol.STATUS_PERMISSION_MISSING,
            ),
        )
        assertFalse(shouldStartConduitOnResume(permissionGranted = true, linkState = ConduitProtocol.STATUS_CONNECTED))
        assertFalse(shouldStartConduitOnResume(permissionGranted = true, linkState = ConduitProtocol.STATUS_CONNECTING))
    }

    @Test
    fun `hasLoaded flips true when marked loaded`() {
        ConduitService.resetLoadedForTest()
        assertFalse(ConduitService.hasLoaded.value)
        ConduitService.markLoaded()
        assertTrue(ConduitService.hasLoaded.value)
    }
}
