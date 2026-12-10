package com.vayunmathur.findfamily

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.FFDatabase
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TestFindFamilyRepository
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.domain.DeviceUwbSample
import com.vayunmathur.findfamily.domain.DeviceUwbSmoothing
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.findfamily.intents.CreateLinkData
import com.vayunmathur.findfamily.intents.CreateLinkIntent
import com.vayunmathur.findfamily.network.InboundFix
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.network.WS_OP_REPORT_GET_RESP
import com.vayunmathur.findfamily.network.WS_OP_RESOLVE_RESP
import com.vayunmathur.findfamily.network.dispatchLiveFrame
import com.vayunmathur.findfamily.network.fetchTrackerReports
import com.vayunmathur.findfamily.network.registerPoweredOffEids
import com.vayunmathur.findfamily.network.resolveTrackerBundle
import com.vayunmathur.findfamily.platform.DeviceUwbRanger
import com.vayunmathur.findfamily.platform.LocationTrackingService
import com.vayunmathur.findfamily.platform.MapPageState
import com.vayunmathur.findfamily.platform.enrichIncomingLocations
import com.vayunmathur.findfamily.platform.processIncomingFixes
import com.vayunmathur.findfamily.platform.processIncomingLocations
import com.vayunmathur.findfamily.sync.DeviceUwbCoordinator
import com.vayunmathur.findfamily.ui.dialogs.assembleNoShowExpectedAt
import com.vayunmathur.findfamily.ui.dialogs.formatNoShowDate
import com.vayunmathur.library.network.WebSocketClient
import com.vayunmathur.library.network.WsSession
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val FIXED_TS = Instant.parse("2026-12-10T12:00:00Z")
private const val FIXED_DEC10_UTC_MILLIS = 1796860800000L // 2026-12-10T00:00:00Z

@RunWith(AndroidJUnit4::class)
class FindFamilyBugFixRegressionTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: FFDatabase
    private lateinit var repo: FindFamilyRepository

    @BeforeTest
    fun setup() {
        runCatching {
            androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build())
        }
        db = Room.inMemoryDatabaseBuilder(ctx, FFDatabase::class.java).allowMainThreadQueries().build()
        repo = FindFamilyRepository(ctx, db)
    }

    @AfterTest
    fun teardown() {
        Networking.stopLive()
        DeviceUwbCoordinator.stopLocal()
        db.close()
    }

    private fun fakeSession(): WsSession {
        val clientCtor = WebSocketClient::class.java.getDeclaredConstructor(
            Socket::class.java,
            java.io.InputStream::class.java,
            java.io.OutputStream::class.java,
            Map::class.java,
            Map::class.java,
        ).apply { isAccessible = true }
        val client = clientCtor.newInstance(
            Socket(),
            ByteArrayInputStream(ByteArray(0)),
            ByteArrayOutputStream(),
            emptyMap<String, List<String>>(),
            emptyMap<String, String>(),
        )
        return WsSession::class.java.getDeclaredConstructor(WebSocketClient::class.java)
            .apply { isAccessible = true }
            .newInstance(client)
    }

    @Test
    fun noShowDatePickerPreservesUtcCalendarDateAcrossTimezones() {
        assertEquals("2026-12-10", formatNoShowDate(FIXED_DEC10_UTC_MILLIS))

        val laZone = ZoneId.of("America/Los_Angeles")
        val laInstant = assembleNoShowExpectedAt(FIXED_DEC10_UTC_MILLIS, 18, 30, laZone)
        val laExpected = ZonedDateTime.of(2026, 12, 10, 18, 30, 0, 0, laZone).toInstant().toEpochMilli()
        assertEquals(laExpected, laInstant?.toEpochMilliseconds())

        val tokyoZone = ZoneId.of("Asia/Tokyo")
        val tokyoInstant = assembleNoShowExpectedAt(FIXED_DEC10_UTC_MILLIS, 8, 15, tokyoZone)
        val tokyoExpected = ZonedDateTime.of(2026, 12, 10, 8, 15, 0, 0, tokyoZone).toInstant().toEpochMilli()
        assertEquals(tokyoExpected, tokyoInstant?.toEpochMilliseconds())

        assertNull(assembleNoShowExpectedAt(null, 8, 15, laZone))
        assertNull(assembleNoShowExpectedAt(FIXED_DEC10_UTC_MILLIS, null, 15, laZone))
    }

    @Test
    fun sameBatchPairIdPinRejectsMismatchedSecondFixAndProtectsPlatform() = runBlocking {
        val service = Robolectric.buildService(LocationTrackingService::class.java).create().get()
        service.repositoryOverride = repo
        val peerId = repo.upsertUser(
            User(
                name = "Alice",
                photo = null,
                locationName = "Elsewhere",
                sendingEnabled = true,
                requestStatus = RequestStatus.MUTUAL_CONNECTION,
                lastLocationChangeTime = FIXED_TS,
                platform = "android",
            )
        )
        val first = LocationValue(peerId, Coord(37.77, -122.42), 0f, 5f, FIXED_TS, 80f, FIXED_TS, LocationSource.LIVE)
        val second = LocationValue(
            peerId,
            Coord(37.78, -122.43),
            0f,
            5f,
            Instant.fromEpochSeconds(FIXED_TS.epochSeconds + 60),
            80f,
            Instant.fromEpochSeconds(FIXED_TS.epochSeconds + 60),
            LocationSource.LIVE,
        )
        service.processIncomingFixes(
            listOf(
                InboundFix(first, pairId = "good-pair", senderPlatform = "android"),
                InboundFix(second, pairId = "forged-pair", senderPlatform = "ios"),
            )
        )
        val stored = repo.locationHistory(peerId).first()
        assertEquals(1, stored.size)
        assertEquals(37.77, stored.single().coord.lat)
        assertEquals("good-pair", repo.getUser(peerId)?.inboundPairId)
        assertEquals("android", repo.getUser(peerId)?.platform)
    }

    @Test
    fun inboundFiltersInvalidCoordinatesAndNegativeBatteryDoesNotAlert() = runBlocking {
        val service = Robolectric.buildService(LocationTrackingService::class.java).create().get()
        service.repositoryOverride = repo
        val peerId = repo.upsertUser(
            User(
                name = "Bob",
                photo = null,
                locationName = "Elsewhere",
                sendingEnabled = true,
                requestStatus = RequestStatus.MUTUAL_CONNECTION,
                lastLocationChangeTime = FIXED_TS,
            )
        )
        service.processIncomingLocations(
            listOf(
                LocationValue(peerId, Coord(95.0, 0.0), 0f, 5f, FIXED_TS, 50f, FIXED_TS),
                LocationValue(peerId, Coord(0.0, -190.0), 0f, 5f, FIXED_TS, 50f, FIXED_TS),
                LocationValue(peerId, Coord(Double.NaN, 0.0), 0f, 5f, FIXED_TS, 50f, FIXED_TS),
            )
        )
        assertTrue(repo.locationHistory(peerId).first().isEmpty())

        val nm = ctx.getSystemService(NotificationManager::class.java)
        val before = Shadows.shadowOf(nm).allNotifications.size
        val unknownBatteryFix = LocationValue(peerId, Coord(37.77, -122.42), 0f, 5f, FIXED_TS, -1f, FIXED_TS)
        service.enrichIncomingLocations(listOf(unknownBatteryFix), emptyMap())
        assertEquals(before, Shadows.shadowOf(nm).allNotifications.size)
    }

    @Test
    fun reportGetRespHandlesMalformedMaxIntLengthWithoutOverflowCrash() = runBlocking {
        Networking.init(repo, DataStoreUtils.getInstance(ctx), "Me")
        Networking.wsSession = fakeSession()
        val epoch = ByteArray(16) { 2 }
        val reports = async { Networking.fetchTrackerReports(listOf(epoch)) }
        delay(100)
        // [op][count=1][len=0x7FFFFFFF] -> off + len would overflow Int if unchecked.
        val badFrame = byteArrayOf(
            WS_OP_REPORT_GET_RESP,
            0x00,
            0x01,
            0x7F,
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
        )
        dispatchLiveFrame(badFrame, {}, {})
        assertTrue(reports.await().isEmpty())
    }

    @Test
    fun concurrentGetKeyAndResolveCoalesceIntoSharedResponse() = runBlocking {
        Networking.init(repo, DataStoreUtils.getInstance(ctx), "Me")
        Networking.wsSession = fakeSession()

        val k1 = async { Networking.peerCryptoStatus(91234L) }
        val k2 = async { Networking.peerCryptoStatus(91234L) }
        delay(100)
        val keyResp = ByteArray(Networking.KEYRESP_HEADER_LEN + 2)
        keyResp[0] = Networking.WS_OP_GETKEY_RESP
        keyResp[Networking.KEYRESP_STATUS_OFFSET] = 2
        Networking.putU64Be(keyResp, Networking.KEYRESP_TARGET_OFFSET, 91234uL)
        keyResp[Networking.KEYRESP_HEADER_LEN] = 7
        keyResp[Networking.KEYRESP_HEADER_LEN + 1] = 8
        dispatchLiveFrame(keyResp, {}, {})
        assertEquals(Networking.PeerCrypto.PQC, k1.await())
        assertEquals(Networking.PeerCrypto.PQC, k2.await())

        val epoch = ByteArray(16) { (it + 5).toByte() }
        val r1 = async { Networking.resolveTrackerBundle(epoch) }
        val r2 = async { Networking.resolveTrackerBundle(epoch) }
        delay(100)
        val resFrame = ByteArray(Networking.RESOLVE_RESP_MIN_LEN + 2)
        resFrame[0] = WS_OP_RESOLVE_RESP
        resFrame[Networking.RESOLVE_STATUS_OFFSET] = Networking.RESOLVE_FOUND_STATUS.toByte()
        epoch.copyInto(resFrame, Networking.RESOLVE_EPOCH_OFFSET)
        resFrame[Networking.RESOLVE_RESP_MIN_LEN] = 9
        resFrame[Networking.RESOLVE_RESP_MIN_LEN + 1] = 10
        dispatchLiveFrame(resFrame, {}, {})
        assertContentEquals(byteArrayOf(9, 10), r1.await())
        assertContentEquals(byteArrayOf(9, 10), r2.await())

        // Short EIDs must not throw IndexOutOfBoundsException.
        assertFalse(Networking.registerPoweredOffEids(1L, listOf(ByteArray(4)), byteArrayOf(1)))
    }

    @Test
    fun mapPageStateRejectsNonPositiveOrNonFiniteWaypointRange() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MapPageState(scope, repo)
            state.setWaypointName("Home")
            state.setWaypointRange("0")
            assertFalse(state.saveCurrentWaypoint(0L))
            state.setWaypointRange("-50")
            assertFalse(state.saveCurrentWaypoint(0L))
            state.setWaypointRange("NaN")
            assertFalse(state.saveCurrentWaypoint(0L))
            state.setWaypointRange("Infinity")
            assertFalse(state.saveCurrentWaypoint(0L))
            state.setWaypointRange("150")
            assertTrue(state.saveCurrentWaypoint(0L))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun createLinkIntentRejectsInvalidExpiryAndBlankName() {
        TestFindFamilyRepository.install(ctx)
        fun runCreate(data: CreateLinkData): Int? {
            var code: Int? = null
            val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    code = resultCode
                }
            }
            val intent = Intent(ctx, CreateLinkIntent::class.java).apply {
                putExtra("DATA", Json.encodeToString(data))
                putExtra("RECEIVER", receiver)
            }
            Robolectric.buildActivity(CreateLinkIntent::class.java, intent).create()
            val deadline = System.currentTimeMillis() + 5_000
            while (code == null && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(20)
            }
            return code
        }
        assertEquals(Activity.RESULT_CANCELED, runCreate(CreateLinkData("   ", 60_000L)))
        assertEquals(Activity.RESULT_CANCELED, runCreate(CreateLinkData("Trip", 0L)))
        assertEquals(Activity.RESULT_CANCELED, runCreate(CreateLinkData("Trip", -5_000L)))
        assertEquals(Activity.RESULT_CANCELED, runCreate(CreateLinkData("Trip", Long.MAX_VALUE)))
    }

    @Test
    fun deviceUwbSmoothingIgnoresNonFiniteAndNegativeSamples() {
        val samples = listOf(
            DeviceUwbSample(distanceMeters = Double.NaN, azimuthDeg = Double.NaN, atMillis = 1_000L),
            DeviceUwbSample(distanceMeters = -2.0, azimuthDeg = Double.POSITIVE_INFINITY, atMillis = 2_000L),
            DeviceUwbSample(distanceMeters = 3.5, azimuthDeg = 15.0, atMillis = 3_000L),
        )
        val state = DeviceUwbSmoothing.state(samples, nowMillis = 4_000L, available = true)
        assertTrue(state is DeviceUwbState.Ranging)
        assertEquals(3.5, state.distanceMeters)
        assertEquals(15.0, state.azimuthDeg)
    }

    @Test
    fun deviceUwbCoordinatorStopDuringInFlightAcceptPreventsRangingStart() = runBlocking {
        var rangeStarted = false
        val acceptGate = CompletableDeferred<Unit>()
        val previousRanger = DeviceUwbCoordinator.ranger
        val previousClock = DeviceUwbCoordinator.clock
        try {
            DeviceUwbCoordinator.clock = { 10_000L }
            DeviceUwbCoordinator.ranger = object : DeviceUwbRanger {
                override fun isAvailable(context: Context): Boolean = true
                override fun controllerParams(context: Context): DeviceUwbRanger.ControllerParams? = null
                override fun controleeAddress(context: Context): ByteArray = byteArrayOf(1, 2)
                override fun range(
                    context: Context,
                    role: DeviceUwbRanger.Role,
                    localAddress: ByteArray,
                    peerAddress: ByteArray,
                    sessionId: Int,
                    sessionKey: ByteArray,
                    channel: Int,
                    preamble: Int,
                ): Flow<DeviceUwbSample> {
                    rangeStarted = true
                    return emptyFlow()
                }
            }
            val request = WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_REQUEST,
                sessionId = 42,
                channel = 9,
                preamble = 10,
                sessionKeyB64 = Base64.encode(ByteArray(8) { 1 }),
                localAddressB64 = Base64.encode(byteArrayOf(3, 4)),
                requestedAtMillis = 10_000L,
            )
            DeviceUwbCoordinator.handleMessage(ctx, request) {
                acceptGate.await()
                true
            }
            delay(50)
            DeviceUwbCoordinator.handleMessage(
                ctx,
                WearDeviceUwbMessage(kind = WearDeviceUwbKind.FIND_STOP, sessionId = 42, requestedAtMillis = 10_000L),
            ) { true }
            acceptGate.complete(Unit)
            delay(150)
            assertFalse(rangeStarted, "FIND_STOP during in-flight FIND_ACCEPT must prevent ranging start")
            assertFalse(DeviceUwbCoordinator.hasActiveSession())
        } finally {
            DeviceUwbCoordinator.stopLocal()
            DeviceUwbCoordinator.ranger = previousRanger
            DeviceUwbCoordinator.clock = previousClock
        }
    }
}
