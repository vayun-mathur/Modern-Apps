package com.vayunmathur.findfamily.sync

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.findfamily.domain.DeviceUwbSample
import com.vayunmathur.findfamily.domain.DeviceUwbSmoothing
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.findfamily.platform.AndroidDeviceUwbRanger
import com.vayunmathur.findfamily.platform.DeviceUwbRanger
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeviceUwbCoordinatorTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val fixedNow = 1_700_000_000_000L
    private val addrA = byteArrayOf(0x01, 0x02)
    private val addrB = byteArrayOf(0x03, 0x04)
    private val key8 = ByteArray(8) { (it + 1).toByte() }

    private lateinit var prevRanger: DeviceUwbRanger
    private lateinit var prevClock: () -> Long
    private var prevTimeout: Long = DeviceUwbCoordinator.CONTROLEE_INACTIVITY_TIMEOUT_MS

    @BeforeTest
    fun setUp() {
        prevRanger = DeviceUwbCoordinator.ranger
        prevClock = DeviceUwbCoordinator.clock
        prevTimeout = DeviceUwbCoordinator.controleeTimeoutMs
        DeviceUwbCoordinator.clock = { fixedNow }
        DeviceUwbCoordinator.stopLocal()
    }

    @AfterTest
    fun tearDown() {
        DeviceUwbCoordinator.stopLocal()
        DeviceUwbCoordinator.ranger = prevRanger
        DeviceUwbCoordinator.clock = prevClock
        DeviceUwbCoordinator.controleeTimeoutMs = prevTimeout
    }

    private fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!predicate() && System.nanoTime() < deadline) {
            Thread.sleep(15)
        }
        return predicate()
    }

    @Test
    fun androidRangerRequiresRangingPermissionForAvailabilityAndControlee() {
        val app = ctx as Application
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_UWB, true)
        Shadows.shadowOf(app).denyPermissions(AndroidDeviceUwbRanger.RANGING_PERMISSION)

        assertFalse(AndroidDeviceUwbRanger.isAvailable(ctx))
        assertNull(AndroidDeviceUwbRanger.controleeAddress(ctx))
        assertNull(AndroidDeviceUwbRanger.controllerParams(ctx))

        Shadows.shadowOf(app).grantPermissions(AndroidDeviceUwbRanger.RANGING_PERMISSION)
        assertTrue(AndroidDeviceUwbRanger.isAvailable(ctx))
        assertNotNull(AndroidDeviceUwbRanger.controleeAddress(ctx))
    }

    @Test
    fun rangingExceptionIsCaughtAndTransitionsToUnavailableInsteadOfCrashing() = runBlocking {
        DeviceUwbCoordinator.ranger = object : DeviceUwbRanger {
            override fun isAvailable(context: Context): Boolean = true
            override fun controllerParams(context: Context) =
                DeviceUwbRanger.ControllerParams(addrA, 77, key8, 9, 10)
            override fun controleeAddress(context: Context): ByteArray = addrB
            override fun range(
                context: Context,
                role: DeviceUwbRanger.Role,
                localAddress: ByteArray,
                peerAddress: ByteArray,
                sessionId: Int,
                sessionKey: ByteArray,
                channel: Int,
                preamble: Int,
            ): Flow<DeviceUwbSample> = flow {
                throw IllegalStateException("RangingSession open failed (reason=4)")
            }
        }

        val sent = CopyOnWriteArrayList<WearDeviceUwbMessage>()
        assertTrue(DeviceUwbCoordinator.startFinding(ctx) { sent.add(it); true })
        DeviceUwbCoordinator.handleMessage(
            ctx,
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_ACCEPT,
                sessionId = 77,
                localAddressB64 = Base64.encode(addrB),
                requestedAtMillis = fixedNow,
            ),
        ) { true }

        assertTrue(waitUntil { DeviceUwbCoordinator.error.value != null })
        assertFalse(DeviceUwbCoordinator.active.value)
        val uiState = DeviceUwbSmoothing.state(
            DeviceUwbCoordinator.samples.value,
            fixedNow,
            available = DeviceUwbCoordinator.error.value == null,
        )
        assertEquals(DeviceUwbState.Unavailable, uiState)
    }

    @Test
    fun stopFindingSendsFindStopWithSessionIdAndStopsLocal() = runBlocking {
        DeviceUwbCoordinator.ranger = object : DeviceUwbRanger {
            override fun isAvailable(context: Context): Boolean = true
            override fun controllerParams(context: Context) =
                DeviceUwbRanger.ControllerParams(addrA, 55, key8, 9, 10)
            override fun controleeAddress(context: Context): ByteArray = addrB
            override fun range(
                context: Context,
                role: DeviceUwbRanger.Role,
                localAddress: ByteArray,
                peerAddress: ByteArray,
                sessionId: Int,
                sessionKey: ByteArray,
                channel: Int,
                preamble: Int,
            ): Flow<DeviceUwbSample> = flow { awaitCancellation() }
        }

        val sent = CopyOnWriteArrayList<WearDeviceUwbMessage>()
        assertTrue(DeviceUwbCoordinator.startFinding(ctx) { sent.add(it); true })
        assertTrue(DeviceUwbCoordinator.hasActiveSession())

        DeviceUwbCoordinator.stopFinding { sent.add(it); true }
        assertFalse(DeviceUwbCoordinator.active.value)
        assertFalse(DeviceUwbCoordinator.hasActiveSession())
        val stopMsg = sent.last()
        assertEquals(WearDeviceUwbKind.FIND_STOP, stopMsg.kind)
        assertEquals(55, stopMsg.sessionId)
    }

    @Test
    fun findRequestValidatesBase64AndFreshnessBeforeSendingAccept() {
        var controleeCalls = 0
        DeviceUwbCoordinator.ranger = object : DeviceUwbRanger {
            override fun isAvailable(context: Context): Boolean = true
            override fun controllerParams(context: Context) = null
            override fun controleeAddress(context: Context): ByteArray {
                controleeCalls++
                return addrB
            }
            override fun range(
                context: Context,
                role: DeviceUwbRanger.Role,
                localAddress: ByteArray,
                peerAddress: ByteArray,
                sessionId: Int,
                sessionKey: ByteArray,
                channel: Int,
                preamble: Int,
            ): Flow<DeviceUwbSample> = flow { awaitCancellation() }
        }

        val sent = CopyOnWriteArrayList<WearDeviceUwbMessage>()
        // Stale request rejected before touching ranger or sending FIND_ACCEPT.
        DeviceUwbCoordinator.handleMessage(
            ctx,
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_REQUEST,
                sessionId = 1,
                channel = 9,
                preamble = 10,
                sessionKeyB64 = Base64.encode(key8),
                localAddressB64 = Base64.encode(addrA),
                requestedAtMillis = fixedNow - 120_000L,
            ),
        ) { sent.add(it); true }

        // Malformed base64 address rejected before calling controleeAddress or sending FIND_ACCEPT.
        DeviceUwbCoordinator.handleMessage(
            ctx,
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_REQUEST,
                sessionId = 2,
                channel = 9,
                preamble = 10,
                sessionKeyB64 = Base64.encode(key8),
                localAddressB64 = "!!!not-base64!!!",
                requestedAtMillis = fixedNow,
            ),
        ) { sent.add(it); true }

        // Malformed session key rejected before calling controleeAddress or sending FIND_ACCEPT.
        DeviceUwbCoordinator.handleMessage(
            ctx,
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_REQUEST,
                sessionId = 3,
                channel = 9,
                preamble = 10,
                sessionKeyB64 = Base64.encode(byteArrayOf(1, 2, 3)),
                localAddressB64 = Base64.encode(addrA),
                requestedAtMillis = fixedNow,
            ),
        ) { sent.add(it); true }

        Thread.sleep(100)
        assertEquals(0, controleeCalls)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun findAcceptRequiresMatchingSessionIdAndPropagatesPeerDisconnected() = runBlocking {
        var startedSessions = 0
        DeviceUwbCoordinator.ranger = object : DeviceUwbRanger {
            override fun isAvailable(context: Context): Boolean = true
            override fun controllerParams(context: Context) =
                DeviceUwbRanger.ControllerParams(addrA, 123, key8, 9, 10)
            override fun controleeAddress(context: Context): ByteArray = addrB
            override fun range(
                context: Context,
                role: DeviceUwbRanger.Role,
                localAddress: ByteArray,
                peerAddress: ByteArray,
                sessionId: Int,
                sessionKey: ByteArray,
                channel: Int,
                preamble: Int,
            ): Flow<DeviceUwbSample> = flow {
                startedSessions++
                emit(DeviceUwbSample(1.8, 10.0, fixedNow))
                emit(DeviceUwbSample(null, null, fixedNow + 500L, peerDisconnected = true))
                awaitCancellation()
            }
        }

        assertTrue(DeviceUwbCoordinator.startFinding(ctx) { true })

        // Wrong sessionId must be ignored.
        DeviceUwbCoordinator.handleMessage(
            ctx,
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_ACCEPT,
                sessionId = 999,
                localAddressB64 = Base64.encode(addrB),
                requestedAtMillis = fixedNow,
            ),
        ) { true }
        Thread.sleep(100)
        assertEquals(0, startedSessions)

        // Matching sessionId starts controller ranging and collects peerDisconnected.
        DeviceUwbCoordinator.handleMessage(
            ctx,
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_ACCEPT,
                sessionId = 123,
                localAddressB64 = Base64.encode(addrB),
                requestedAtMillis = fixedNow,
            ),
        ) { true }

        assertTrue(waitUntil { DeviceUwbCoordinator.samples.value.any { it.peerDisconnected } })
        assertEquals(1, startedSessions)
        val state = DeviceUwbSmoothing.state(DeviceUwbCoordinator.samples.value, fixedNow + 600L, available = true)
        assertTrue(state is DeviceUwbState.Ranging && state.stale)
    }

    @Test
    fun controleeInactivityTimeoutStopsOrphanedSession() {
        DeviceUwbCoordinator.controleeTimeoutMs = 150L
        DeviceUwbCoordinator.ranger = object : DeviceUwbRanger {
            override fun isAvailable(context: Context): Boolean = true
            override fun controllerParams(context: Context) = null
            override fun controleeAddress(context: Context): ByteArray = addrB
            override fun range(
                context: Context,
                role: DeviceUwbRanger.Role,
                localAddress: ByteArray,
                peerAddress: ByteArray,
                sessionId: Int,
                sessionKey: ByteArray,
                channel: Int,
                preamble: Int,
            ): Flow<DeviceUwbSample> = flow { awaitCancellation() }
        }

        val sent = CopyOnWriteArrayList<WearDeviceUwbMessage>()
        DeviceUwbCoordinator.handleMessage(
            ctx,
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_REQUEST,
                sessionId = 777,
                channel = 9,
                preamble = 10,
                sessionKeyB64 = Base64.encode(key8),
                localAddressB64 = Base64.encode(addrA),
                requestedAtMillis = fixedNow,
            ),
        ) { sent.add(it); true }

        assertTrue(waitUntil { sent.any { it.kind == WearDeviceUwbKind.FIND_ACCEPT } })
        assertTrue(waitUntil { DeviceUwbCoordinator.active.value })
        // Without samples or FIND_STOP, inactivity timeout tears down the controlee session.
        assertTrue(waitUntil(timeoutMs = 2_000L) { !DeviceUwbCoordinator.active.value })
    }
}
