package com.vayunmathur.findfamily.sync

import com.vayunmathur.library.wearlink.conduit.ConduitWakeContract
import com.vayunmathur.library.wearlink.findfamily.WearDeviceKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitWakeHandlerTest {
    @Test
    fun isTargetedMatchesOnlyFindFamilyWakeAction() {
        assertTrue(ConduitWakeHandler.isTargeted(ConduitWakeContract.ACTION, "findfamily"))
        assertFalse(ConduitWakeHandler.isTargeted(ConduitWakeContract.ACTION, "clock"))
        assertFalse(ConduitWakeHandler.isTargeted(ConduitWakeContract.ACTION, null))
        assertFalse(ConduitWakeHandler.isTargeted("other.action", "findfamily"))
    }

    @Test
    fun ringTargetMatchesDeviceFormFactor() {
        assertTrue(ConduitWakeHandler.ringTargetMatchesDevice(WearDeviceKind.WATCH, isWatch = true))
        assertFalse(ConduitWakeHandler.ringTargetMatchesDevice(WearDeviceKind.WATCH, isWatch = false))
        assertTrue(ConduitWakeHandler.ringTargetMatchesDevice(WearDeviceKind.PHONE, isWatch = false))
        assertFalse(ConduitWakeHandler.ringTargetMatchesDevice(WearDeviceKind.PHONE, isWatch = true))
    }
}
