package com.vayunmathur.rageshake.service

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.rageshake.RageshakeContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end lifecycle tests for [RageshakeService]: binding, 0↔1↔0
 * accelerometer registration driven by [RageshakeClientRegistry], duplicate
 * registration replacement, multi-connection lifetimes, death-recipient
 * pruning, unbind cleanup, and full teardown/rebind cycles.
 */
@RunWith(AndroidJUnit4::class)
class RageshakeServiceLifecycleE2eTest {
    @After
    fun tearDown() {
        RageshakeTestHarness.awaitServiceDestroyed()
    }

    @Test
    fun bindAlone_doesNotRegisterClientOrStartAccelerometer() {
        val context = RageshakeTestHarness.targetContext()
        RageshakeTestHarness.bindService(context).use { session ->
            assertEquals(0, session.clientCount())
            assertFalse("Binding without MSG_REGISTER must not start accelerometer", session.isSensorRegistered())
        }
    }

    @Test
    fun registerAndUnregister_drivesZeroToOneToZeroSensorLifecycle() {
        val context = RageshakeTestHarness.targetContext()
        val hasAccel = RageshakeTestHarness.hasDeviceAccelerometer(context)
        TestClientMessenger("lifecycle-a").use { clientA ->
            TestClientMessenger("lifecycle-b").use { clientB ->
                RageshakeTestHarness.bindService(context).use { session ->
                    session.register(clientA.messenger)
                    assertEquals(1, session.clientCount())
                    assertEquals(hasAccel, session.isSensorRegistered())

                    session.register(clientB.messenger)
                    assertEquals(2, session.clientCount())
                    assertEquals(hasAccel, session.isSensorRegistered())

                    session.unregister(clientA.messenger)
                    assertEquals(1, session.clientCount())
                    assertEquals(hasAccel, session.isSensorRegistered())

                    session.unregister(clientB.messenger)
                    assertEquals(0, session.clientCount())
                    assertFalse("Accelerometer must stop when last client unregisters", session.isSensorRegistered())

                    // Re-registering on the same bound connection must restart the sensor.
                    session.register(clientA.messenger)
                    assertEquals(1, session.clientCount())
                    assertEquals(hasAccel, session.isSensorRegistered())
                }
            }
        }
    }

    @Test
    fun duplicateRegistration_replacesEntryAndUnlinksPreviousDeathRecipient() {
        val context = RageshakeTestHarness.targetContext()
        val hasAccel = RageshakeTestHarness.hasDeviceAccelerometer(context)
        val fakeBinder = FakeClientBinder()

        RageshakeTestHarness.bindService(context).use { session ->
            session.register(fakeBinder.messenger)
            assertEquals(1, session.clientCount())
            assertEquals(1, fakeBinder.linkCount)
            assertEquals(0, fakeBinder.unlinkCount)
            assertEquals(hasAccel, session.isSensorRegistered())

            session.register(fakeBinder.messenger)
            assertEquals(1, session.clientCount())
            assertEquals(2, fakeBinder.linkCount)
            assertEquals(1, fakeBinder.unlinkCount)
            assertEquals(hasAccel, session.isSensorRegistered())

            session.unregister(fakeBinder.messenger)
            assertEquals(0, session.clientCount())
            assertEquals(2, fakeBinder.unlinkCount)
            assertFalse(session.isSensorRegistered())
        }
    }

    @Test
    fun unbindWithoutExplicitUnregister_clearsClientsStopsSensorAndDestroysService() {
        val context = RageshakeTestHarness.targetContext()
        val hasAccel = RageshakeTestHarness.hasDeviceAccelerometer(context)
        val fakeA = FakeClientBinder()
        val fakeB = FakeClientBinder()

        val session = RageshakeTestHarness.bindService(context)
        val serviceRef = session.service
        session.register(fakeA.messenger)
        session.register(fakeB.messenger)
        assertEquals(2, session.clientCount())
        assertEquals(hasAccel, session.isSensorRegistered())

        session.unbind()
        RageshakeTestHarness.awaitServiceDestroyed()

        assertEquals(0, RageshakeTestHarness.readOnMain { serviceRef.registeredClientCount })
        assertFalse(RageshakeTestHarness.readOnMain { serviceRef.isSensorRegistered })
        assertEquals(1, fakeA.unlinkCount)
        assertEquals(1, fakeB.unlinkCount)
    }

    @Test
    fun rebindAfterFullTeardown_createsFreshServiceInstanceAndDeliversShakes() {
        val context = RageshakeTestHarness.targetContext()
        val firstService: RageshakeService
        TestClientMessenger("rebind-first").use { firstClient ->
            RageshakeTestHarness.bindService(context).use { firstSession ->
                firstService = firstSession.service
                firstSession.register(firstClient.messenger)
                assertEquals(1, firstSession.clientCount())
            }
        }
        RageshakeTestHarness.awaitServiceDestroyed()

        TestClientMessenger("rebind-second").use { secondClient ->
            RageshakeTestHarness.bindService(context).use { secondSession ->
                assertNotSame(firstService, secondSession.service)
                assertEquals(0, secondSession.clientCount())
                secondSession.register(secondClient.messenger)
                assertTrue(secondSession.feedThreeFirmJolts(10_000L))
                assertEquals(RageshakeContract.MSG_SHAKE, secondClient.awaitNextMessage().what)
            }
        }
    }

    @Test
    fun multipleConnections_keepServiceAliveUntilFinalConnectionUnbinds() {
        val context = RageshakeTestHarness.targetContext()
        TestClientMessenger("multi-conn-1").use { client1 ->
            TestClientMessenger("multi-conn-2").use { client2 ->
                val session1 = RageshakeTestHarness.bindService(context)
                val session2 = RageshakeTestHarness.bindService(context)
                try {
                    session1.register(client1.messenger)
                    session2.register(client2.messenger)
                    assertEquals(2, session2.clientCount())

                    session1.unregister(client1.messenger)
                    session1.unbind()
                    RageshakeTestHarness.drainMainLooper()

                    assertTrue(
                        "Service must remain active while second connection is bound",
                        RageshakeTestHarness.readOnMain { RageshakeService.activeInstanceOrNull() != null },
                    )
                    assertEquals(1, session2.clientCount())
                    assertTrue(session2.feedThreeFirmJolts(20_000L))
                    assertEquals(RageshakeContract.MSG_SHAKE, client2.awaitNextMessage().what)
                    client1.flush()
                    assertTrue(client1.messages.isEmpty())
                } finally {
                    session1.unbind()
                    session2.unbind()
                }
            }
        }
    }

    @Test
    fun deadBinderOnRegistration_isRejectedAndNeverStartsSensor() {
        val context = RageshakeTestHarness.targetContext()
        val deadBinder = FakeClientBinder(failLinkToDeath = true)

        RageshakeTestHarness.bindService(context).use { session ->
            session.register(deadBinder.messenger)
            assertEquals(0, session.clientCount())
            assertFalse(session.isSensorRegistered())
        }
    }

    @Test
    fun deathRecipientCallback_prunesDeadClientAndStopsSensorWhenLast() {
        val context = RageshakeTestHarness.targetContext()
        val hasAccel = RageshakeTestHarness.hasDeviceAccelerometer(context)
        val fakeBinder = FakeClientBinder()

        RageshakeTestHarness.bindService(context).use { session ->
            session.register(fakeBinder.messenger)
            assertEquals(1, session.clientCount())
            assertEquals(hasAccel, session.isSensorRegistered())

            fakeBinder.simulateDeath()
            RageshakeTestHarness.awaitMainCondition("dead client pruned by DeathRecipient") {
                session.service.registeredClientCount == 0
            }
            assertFalse(session.isSensorRegistered())
            assertEquals(1, fakeBinder.unlinkCount)
        }
    }
}
