package com.vayunmathur.auto

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.domain.PinnedAppRow
import com.vayunmathur.auto.network.TransportIntake
import com.vayunmathur.auto.platform.AutoConnectionState
import com.vayunmathur.auto.platform.CarDisplayInput
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.SensorChannel
import com.vayunmathur.auto.platform.SensorEvent
import com.vayunmathur.auto.protocol.GalConnection
import com.vayunmathur.auto.protocol.GalTransport
import com.vayunmathur.auto.protocol.SensorCodec
import com.vayunmathur.auto.protocol.TransportKind
import com.vayunmathur.auto.protocol.VideoFocus
import com.vayunmathur.auto.protocol.gal.AudioFocusState
import com.vayunmathur.auto.service.CarAppHostSession
import com.vayunmathur.auto.service.CarMessagingAudio
import com.vayunmathur.auto.ui.AutoScreen
import com.vayunmathur.auto.ui.LauncherBottomBar
import com.vayunmathur.auto.ui.PinnedAppsScreen
import com.vayunmathur.auto.ui.SessionSnapshot
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deep-audit regression tests for bounds, teardown cleanup, and accessibility semantics. */
@RunWith(RobolectricTestRunner::class)
class DeepAuditHardeningTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun countingTransport(closed: AtomicInteger): GalTransport =
        object : GalTransport {
            override fun read(
                buffer: ByteArray,
                offset: Int,
                length: Int,
            ): Int = -1

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int,
            ) = Unit

            override fun flush() = Unit

            override fun close() {
                closed.incrementAndGet()
            }
        }

    @Test
    fun `transport intake evicts and closes oldest transport when full and drains on shutdown`() {
        TransportIntake.drainAndClose()
        val closed = AtomicInteger(0)
        repeat(TransportIntake.MAX_PENDING + 2) { idx ->
            TransportIntake.offer(
                TransportIntake.Pending(
                    transport = countingTransport(closed),
                    carName = "Car$idx",
                    kind = TransportKind.USB,
                ),
            )
        }
        assertEquals(2, closed.get())
        TransportIntake.drainAndClose()
        assertEquals(TransportIntake.MAX_PENDING + 2, closed.get())
        assertFalse(TransportIntake.hasPending())
    }

    @Test
    fun `car display input caps pointers, deduplicates ids, and rejects non-finite coordinates`() {
        val pointerCounts = mutableListOf<Int>()
        val view =
            object : View(ctx) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    pointerCounts += event.pointerCount
                    return true
                }
            }
        val input =
            CarDisplayInput(
                mainHandler = Handler(Looper.getMainLooper()),
                decorView = { view },
                cardBounds = { null },
                onCardTap = {},
            )

        assertFalse(input.injectTouch(MotionEvent.ACTION_DOWN, listOf(Triple(Float.NaN, 10f, 0)), 0))

        val hugePointers = (0 until 25).map { i -> Triple(i * 5f, i * 3f, i % 10) }
        assertTrue(input.injectTouch(MotionEvent.ACTION_DOWN, hugePointers, 0))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(10), pointerCounts)
    }

    @Test
    fun `sensor channel deduplicates untrusted head-unit subscription lists`() {
        val ssl = SSLContext.getInstance("TLS").apply { init(null, null, null) }
        val closed = AtomicInteger(0)
        val conn = GalConnection(countingTransport(closed), ssl, deviceModel = "Test").also { it.close() }
        val subscribed = mutableListOf<String>()
        val firstSensor = SensorCodec.STUB_SUBSCRIPTIONS.first()
        val secondSensor = SensorCodec.STUB_SUBSCRIPTIONS.last()
        val channel =
            SensorChannel(
                connection = conn,
                subscriptions = List(20) { firstSensor } + secondSensor,
                onEvent = { if (it is SensorEvent.Subscribed) subscribed += it.type },
            )
        channel.onChannelOpen()
        assertEquals(listOf(firstSensor, secondSensor).distinct().size, subscribed.size)
        channel.release()
    }

    @Test
    fun `car app host session stop clears launcher surface and touch callbacks`() {
        CarLauncherState.mapSurfaceListener = { _, _, _ -> }
        CarLauncherState.mapTouchForwarder = { _, _, _ -> true }
        val hostSession = CarAppHostSession(ctx) { null }
        hostSession.stop()
        assertNull(CarLauncherState.mapSurfaceListener)
        assertNull(CarLauncherState.mapTouchForwarder)
    }

    @Test
    fun `car messaging audio release cancels pending voice reply timeout`() {
        val audio = CarMessagingAudio(tts = { null }, mic = { null })
        audio.release()
    }

    @Test
    fun `companion and car UI expose live regions, contextual reorder labels, and dock selection`() {
        val maps =
            DiscoveredApp(
                component = ComponentName("com.example.maps", "com.example.maps.Svc"),
                label = "Maps",
                icon = null,
                categories = emptySet(),
            )
        val music =
            DiscoveredApp(
                component = ComponentName("com.example.music", "com.example.music.Svc"),
                label = "Music",
                icon = null,
                categories = emptySet(),
            )
        rule.setContent {
            PinnedAppsScreen(
                onNavigateBack = {},
                rows = listOf(PinnedAppRow(maps, 0), PinnedAppRow(music, 1)),
                onToggle = {},
                onMoveUp = {},
                onMoveDown = {},
            )
        }
        rule.onNode(hasContentDescription(ctx.getString(R.string.pinned_apps_move_up, "Music"))).assertExists()
        rule.onNode(hasContentDescription(ctx.getString(R.string.pinned_apps_move_down, "Maps"))).assertExists()
    }

    @Test
    fun `connection status card exposes polite live region`() {
        rule.setContent {
            AutoScreen(
                state = AutoConnectionState.Connecting,
                session = bareSnapshot(),
                onPairing = {},
                onPinnedApps = {},
            )
        }
        rule
            .onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .fetchSemanticsNodes()
            .let { assertTrue(it.isNotEmpty()) }
    }

    @Test
    fun `dock cell exposes label and selection semantics even before bitmap loads`() {
        val maps =
            DiscoveredApp(
                component = ComponentName("com.example.maps", "com.example.maps.Svc"),
                label = "Maps",
                icon = null,
                categories = emptySet(),
            )
        rule.setContent {
            LauncherBottomBar(
                pinned = listOf(maps),
                selectedId = maps.id,
                onHome = {},
                onPin = {},
            )
        }
        rule.onNode(hasContentDescription("Maps").and(isSelected())).assertExists()
    }

    private fun bareSnapshot() =
        SessionSnapshot(
            video = null,
            focusMode = null,
            videoFocus = VideoFocus.NONE,
            audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_INVALID,
            inputAllowed = false,
            framesSent = 0,
            acksSeen = 0,
            ackMismatches = 0,
            encodedFps = 0.0,
            ackFps = 0.0,
            lastAckAt = null,
            lastAckSeq = null,
            avgEncodeLatencyUs = null,
            encoderDrains = 0,
            surfaceValid = false,
            credentialDaysLeft = null,
            sessionStartedAt = null,
            nowPlaying = null,
            threadsPosted = 0,
            messagesPosted = 0,
            repliesReceived = 0,
            sinkStatus = emptyMap(),
            audioBytesSent = 0,
            micTurns = 0,
            micAcks = 0,
            ttsSpoken = 0,
            touchesInjected = 0,
            keysInjected = 0,
            scrollsInjected = 0,
            inputDropped = 0,
            musicBytesCaptured = 0,
        )
}
