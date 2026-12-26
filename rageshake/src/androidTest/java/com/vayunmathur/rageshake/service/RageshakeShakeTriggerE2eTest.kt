package com.vayunmathur.rageshake.service

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.rageshake.RageshakeContract
import com.vayunmathur.library.rageshake.ShakePatternDetector
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end shake trigger handling tests against the live bound
 * [RageshakeService]: deterministic three-jolt recognition, multi-client
 * fan-out, empty-payload privacy contract (zero raw sensor data leaked),
 * threshold/gap/window rejection, cooldown enforcement, unregister isolation,
 * and dead-client pruning during broadcast.
 */
@RunWith(AndroidJUnit4::class)
class RageshakeShakeTriggerE2eTest {
    @After
    fun tearDown() {
        RageshakeTestHarness.awaitServiceDestroyed()
    }

    @Test
    fun firmThreeJoltShake_broadcastsEmptyMsgShakeToAllRegisteredClients() {
        val context = RageshakeTestHarness.targetContext()
        TestClientMessenger("shake-fanout-a").use { clientA ->
            TestClientMessenger("shake-fanout-b").use { clientB ->
                RageshakeTestHarness.bindService(context).use { session ->
                    session.register(clientA.messenger)
                    session.register(clientB.messenger)

                    val jolt = RageshakeTestHarness.FIRM_JOLT_MPS2
                    assertFalse(session.feedSample(jolt, 0f, 0f, 10_000L))
                    assertFalse(session.feedSample(0f, jolt, 0f, 10_300L))
                    assertTrue(session.feedSample(0f, 0f, jolt, 10_600L))

                    for (client in listOf(clientA, clientB)) {
                        val msg = client.awaitNextMessage()
                        assertEquals(RageshakeContract.MSG_SHAKE, msg.what)
                        assertEquals("MSG_SHAKE must not carry arg1 sensor data", 0, msg.arg1)
                        assertEquals("MSG_SHAKE must not carry arg2 sensor data", 0, msg.arg2)
                        assertNull("MSG_SHAKE must not carry obj payload", msg.obj)
                        assertFalse("MSG_SHAKE must not carry Bundle data", msg.hasData)
                        client.flush()
                        assertEquals(1, client.messages.size)
                    }
                }
            }
        }
    }

    @Test
    fun restingSubThresholdRapidAndExpiredPatterns_neverTriggerShake() {
        val context = RageshakeTestHarness.targetContext()
        TestClientMessenger("shake-reject-client").use { client ->
            RageshakeTestHarness.bindService(context).use { session ->
                session.register(client.messenger)

                // Resting gravity (~1g) never triggers.
                val g = RageshakeTestHarness.GRAVITY_MPS2
                assertFalse(session.feedSample(0f, g, 0f, 1_000L))
                assertFalse(session.feedSample(0f, g, 0f, 1_300L))
                assertFalse(session.feedSample(0f, g, 0f, 1_600L))

                // Sub-threshold acceleration (2.0g < 2.5g) never triggers.
                val gentle = RageshakeTestHarness.SUB_THRESHOLD_MPS2
                assertFalse(session.feedSample(gentle, 0f, 0f, 2_000L))
                assertFalse(session.feedSample(gentle, 0f, 0f, 2_300L))
                assertFalse(session.feedSample(gentle, 0f, 0f, 2_600L))

                // Rapid crossings within MIN_JOLT_GAP_MS (200ms) collapse into one jolt.
                val firm = RageshakeTestHarness.FIRM_JOLT_MPS2
                assertFalse(session.feedSample(firm, 0f, 0f, 3_000L))
                assertFalse(session.feedSample(firm, 0f, 0f, 3_050L))
                assertFalse(session.feedSample(firm, 0f, 0f, 3_100L))
                assertFalse(session.feedSample(firm, 0f, 0f, 3_150L))

                // Advancing past WINDOW_MS (1500ms) restarts the count, so two more jolts are still < 3.
                assertFalse(session.feedSample(firm, 0f, 0f, 8_000L))
                assertFalse(session.feedSample(firm, 0f, 0f, 8_300L))

                client.flush()
                assertTrue("No rejected pattern may deliver MSG_SHAKE", client.messages.isEmpty())
            }
        }
    }

    @Test
    fun cooldownWindow_suppressesImmediateRetriggerAndAllowsShakeAfterExpiry() {
        val context = RageshakeTestHarness.targetContext()
        TestClientMessenger("shake-cooldown-client").use { client ->
            RageshakeTestHarness.bindService(context).use { session ->
                session.register(client.messenger)

                assertTrue(session.feedThreeFirmJolts(20_000L))
                assertEquals(RageshakeContract.MSG_SHAKE, client.awaitNextMessage().what)

                // Trigger completed at 20_600ms; cooldown lasts COOLDOWN_MS (3000ms) until 23_600ms.
                assertFalse(session.feedThreeFirmJolts(20_900L))
                assertFalse(session.feedThreeFirmJolts(22_000L))
                client.flush()
                assertEquals(1, client.messages.size)

                // Once cooldown expires at 20_600 + COOLDOWN_MS, a fresh shake triggers again.
                val afterCooldown = 20_600L + ShakePatternDetector.COOLDOWN_MS
                assertTrue(session.feedThreeFirmJolts(afterCooldown))
                assertEquals(RageshakeContract.MSG_SHAKE, client.awaitNextMessage().what)
                client.flush()
                assertEquals(2, client.messages.size)
            }
        }
    }

    @Test
    fun unregisteredClient_stopsReceivingShakesWhileRemainingClientReceives() {
        val context = RageshakeTestHarness.targetContext()
        TestClientMessenger("shake-stay").use { stayClient ->
            TestClientMessenger("shake-leave").use { leaveClient ->
                RageshakeTestHarness.bindService(context).use { session ->
                    session.register(stayClient.messenger)
                    session.register(leaveClient.messenger)
                    session.unregister(leaveClient.messenger)

                    assertTrue(session.feedThreeFirmJolts(30_000L))

                    assertEquals(RageshakeContract.MSG_SHAKE, stayClient.awaitNextMessage().what)
                    leaveClient.flush()
                    assertTrue("Unregistered client must not receive MSG_SHAKE", leaveClient.messages.isEmpty())
                }
            }
        }
    }

    @Test
    fun deadClientDuringFanOut_isPrunedWhileLiveClientStillReceives() {
        val context = RageshakeTestHarness.targetContext()
        val hasAccel = RageshakeTestHarness.hasDeviceAccelerometer(context)
        val deadOnSend = FakeClientBinder(failTransact = true)

        TestClientMessenger("shake-live-peer").use { liveClient ->
            RageshakeTestHarness.bindService(context).use { session ->
                session.register(liveClient.messenger)
                session.register(deadOnSend.messenger)
                assertEquals(2, session.clientCount())

                assertTrue(session.feedThreeFirmJolts(40_000L))

                assertEquals(RageshakeContract.MSG_SHAKE, liveClient.awaitNextMessage().what)
                assertEquals(1, deadOnSend.transactCount)
                assertEquals(1, deadOnSend.unlinkCount)
                assertEquals(1, session.clientCount())
                assertEquals(hasAccel, session.isSensorRegistered())
            }
        }
    }

    @Test
    fun soleDeadClientDuringFanOut_isPrunedAndStopsAccelerometer() {
        val context = RageshakeTestHarness.targetContext()
        val hasAccel = RageshakeTestHarness.hasDeviceAccelerometer(context)
        val deadOnSend = FakeClientBinder(failTransact = true)

        RageshakeTestHarness.bindService(context).use { session ->
            session.register(deadOnSend.messenger)
            assertEquals(1, session.clientCount())
            assertEquals(hasAccel, session.isSensorRegistered())

            assertTrue(session.feedThreeFirmJolts(50_000L))

            assertEquals(1, deadOnSend.transactCount)
            assertEquals(1, deadOnSend.unlinkCount)
            assertEquals(0, session.clientCount())
            assertFalse("Sensor must stop after pruning the last dead client", session.isSensorRegistered())
        }
    }

    @Test
    fun shakeWithZeroRegisteredClients_isNoOpWithoutError() {
        val context = RageshakeTestHarness.targetContext()
        RageshakeTestHarness.bindService(context).use { session ->
            assertEquals(0, session.clientCount())
            assertTrue(session.feedThreeFirmJolts(60_000L))
            assertEquals(0, session.clientCount())
            assertFalse(session.isSensorRegistered())
        }
    }

    @Test
    fun unregisterLastClient_resetsInProgressShakePatternWhenSensorStops() {
        val context = RageshakeTestHarness.targetContext()
        val hasAccel = RageshakeTestHarness.hasDeviceAccelerometer(context)
        TestClientMessenger("shake-reset-client").use { client ->
            RageshakeTestHarness.bindService(context).use { session ->
                session.register(client.messenger)
                val firm = RageshakeTestHarness.FIRM_JOLT_MPS2
                assertFalse(session.feedSample(firm, 0f, 0f, 70_000L))
                assertFalse(session.feedSample(firm, 0f, 0f, 70_300L))

                session.unregister(client.messenger)
                session.register(client.messenger)

                if (hasAccel) {
                    // Two prior jolts were cleared by stopAccelerometer() -> detector.reset(),
                    // so a single third jolt must NOT complete the old pattern.
                    assertFalse(session.feedSample(firm, 0f, 0f, 70_600L))
                    client.flush()
                    assertTrue(client.messages.isEmpty())
                }
            }
        }
    }
}
