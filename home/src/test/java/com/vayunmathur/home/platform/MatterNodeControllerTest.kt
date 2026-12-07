package com.vayunmathur.home.platform

import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.MatterCommissioning
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.OnOffCommand
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The Matter node controller never fakes success without a transport. */
class MatterNodeControllerTest {
    private val matterDevice =
        HubDeviceState(
            nodeId = 1_003_840L,
            name = "Matter device",
            backend = DeviceBackend.MATTER_NODE,
        )

    @Test
    fun commandRefusedWhenTransportUnavailable() =
        runBlocking {
            val controller = MatterNodeController { false }
            assertFalse(controller.isAvailable())
            assertFalse(
                controller.applyCommand(matterDevice, 1, ClusterId.ON_OFF, OnOffCommand.ON, emptyMap()),
            )
        }

    @Test
    fun commissionReportsUnavailableReason() =
        runBlocking {
            val controller = MatterNodeController { false }
            val outcome = controller.commission(matterDevice)
            assertFalse(outcome.applied)
            assertEquals(MatterCommissioning.TRANSPORT_UNAVAILABLE, outcome.detail)
        }
}
