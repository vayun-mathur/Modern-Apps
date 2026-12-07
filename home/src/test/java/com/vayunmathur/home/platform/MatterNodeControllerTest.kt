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
import kotlin.test.assertTrue

/** The Matter node controller never fakes success without a transport. */
class MatterNodeControllerTest {
    private val matterDevice =
        HubDeviceState(
            nodeId = 1_003_840L,
            name = "Matter device",
            backend = DeviceBackend.MATTER_NODE,
        )

    /** A transport that records its calls and answers as scripted. */
    private class FakeTransport(
        var commissionOutcome: CommissionOutcome = CommissionOutcome(applied = true),
        var invokeResult: Boolean = true,
    ) : MatterTransport {
        var commissionCalls: Int = 0
        var lastSetupCode: String = ""
        var invokeCalls: Int = 0

        override suspend fun commission(
            nodeId: Long,
            setupCode: String,
        ): CommissionOutcome {
            commissionCalls++
            lastSetupCode = setupCode
            return commissionOutcome
        }

        override suspend fun invoke(
            device: HubDeviceState,
            endpointId: Int,
            clusterId: Int,
            commandId: Int,
            args: Map<String, String>,
        ): Boolean {
            invokeCalls++
            return invokeResult
        }
    }

    @Test
    fun commandRefusedWhenTransportUnavailable() =
        runBlocking {
            val controller = MatterNodeController(transportAvailable = { false })
            assertFalse(controller.isAvailable())
            assertFalse(
                controller.applyCommand(matterDevice, 1, ClusterId.ON_OFF, OnOffCommand.ON, emptyMap()),
            )
        }

    @Test
    fun commissionReportsUnavailableReason() =
        runBlocking {
            val controller = MatterNodeController(transportAvailable = { false })
            val outcome = controller.commission(matterDevice, "34970112332")
            assertFalse(outcome.applied)
            assertEquals(MatterCommissioning.TRANSPORT_UNAVAILABLE, outcome.detail)
        }

    @Test
    fun commissionRequiresSetupCode() =
        runBlocking {
            val transport = FakeTransport()
            val controller = MatterNodeController(transportAvailable = { true }, transportProvider = { transport })
            val noCode = controller.commission(matterDevice)
            assertFalse(noCode.applied)
            assertEquals(MatterCommissioning.SETUP_CODE_REQUIRED, noCode.detail)
            val badCode = controller.commission(matterDevice, "12345")
            assertFalse(badCode.applied)
            // A malformed code must never reach the transport.
            assertEquals(0, transport.commissionCalls)
        }

    @Test
    fun commissionDelegatesNormalizedCodeToTransport() =
        runBlocking {
            val transport = FakeTransport()
            val controller = MatterNodeController(transportAvailable = { true }, transportProvider = { transport })
            assertTrue(controller.isAvailable())
            val outcome = controller.commission(matterDevice, "3497 0112 332")
            assertTrue(outcome.applied)
            assertEquals(1, transport.commissionCalls)
            assertEquals("34970112332", transport.lastSetupCode)
        }

    @Test
    fun commissionFailureStaysNotApplied() =
        runBlocking {
            val transport =
                FakeTransport(commissionOutcome = CommissionOutcome(applied = false, detail = "No route."))
            val controller = MatterNodeController(transportAvailable = { true }, transportProvider = { transport })
            val outcome = controller.commission(matterDevice, "34970112332")
            assertFalse(outcome.applied)
            assertEquals("No route.", outcome.detail)
        }

    @Test
    fun commandDelegatesToTransport() =
        runBlocking {
            val transport = FakeTransport(invokeResult = true)
            val controller = MatterNodeController(transportAvailable = { true }, transportProvider = { transport })
            assertTrue(
                controller.applyCommand(matterDevice, 1, ClusterId.ON_OFF, OnOffCommand.ON, emptyMap()),
            )
            assertEquals(1, transport.invokeCalls)
            transport.invokeResult = false
            assertFalse(
                controller.applyCommand(matterDevice, 1, ClusterId.ON_OFF, OnOffCommand.OFF, emptyMap()),
            )
        }
}
