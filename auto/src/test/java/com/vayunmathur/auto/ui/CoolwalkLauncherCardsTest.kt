package com.vayunmathur.auto.ui

import android.content.ComponentName
import androidx.car.app.CarAppService
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.notifications.MessageMirrorBus
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.protocol.NavSnapshot
import com.vayunmathur.auto.protocol.gal.MessagingMessage
import com.vayunmathur.auto.protocol.gal.MessagingThread
import com.vayunmathur.auto.service.CarLauncherMessageMirror
import com.vayunmathur.library.carhost.HostTemplate
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import com.vayunmathur.auto.R as AutoR

/**
 * Unit tests for Coolwalk dashboard cards, Notification Center, In-Call screen,
 * role resolution, and [CarLauncherMessageMirror].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h480dp-mdpi")
class CoolwalkLauncherCardsTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private val maps =
        DiscoveredApp(
            component = ComponentName("com.vayunmathur.maps", "com.vayunmathur.maps.MapsCarAppService"),
            label = "Maps",
            icon = null,
            categories = setOf(CarAppService.CATEGORY_NAVIGATION_APP),
        )

    private val music =
        DiscoveredApp(
            component = ComponentName("com.vayunmathur.music", "com.vayunmathur.music.MusicCarAppService"),
            label = "Music",
            icon = null,
            categories = setOf("androidx.car.app.category.MEDIA"),
        )

    private val communicate =
        DiscoveredApp(
            component =
                ComponentName(
                    "com.vayunmathur.communicate",
                    "com.vayunmathur.communicate.CommunicateCarAppService",
                ),
            label = "Communicate",
            icon = null,
            categories = setOf(CarAppService.CATEGORY_MESSAGING_APP),
        )

    @BeforeTest
    fun reset() {
        CarLauncherState.clearMirroredMessages()
    }

    @Test
    fun `dashboard shows active call card above media card and hides message card while call is live`() {
        var openInCall = 0
        var endCalls = 0
        var playPause = 0
        val call = ActiveCallInfo(telecomState = 4, number = "555-0142", acceptedMs = 100_000L)
        val msg =
            CarMirroredMessage(
                id = "m1",
                threadId = "t1",
                sender = "Alex",
                body = "See you soon",
                timestampMs = 120_000L,
            )
        val media =
            NowPlayingInfo(
                title = "Midnight Drive",
                artist = "Night Signals",
                playing = true,
                positionMs = 30_000L,
                durationMs = 180_000L,
                hasPrevious = true,
                hasNext = true,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarDashboard(
                    state =
                        CarDashboardState(
                            navApp = maps,
                            navTemplate =
                                HostTemplate.Navigation(
                                    navigating = true,
                                    cue = "Turn left onto Main St",
                                    road = "Main St",
                                    distanceText = "150 m",
                                    etaText = "8 min",
                                ),
                            mediaApp = music,
                            nowPlaying = media,
                            activeCall = call,
                            messages = listOf(msg),
                            nowMillis = 165_000L,
                        ),
                    callbacks =
                        CarDashboardCallbacks(
                            onOpenNav = {},
                            onOpenMedia = {},
                            onOpenInCall = { openInCall++ },
                            onOpenNotifications = {},
                            onDismissMessage = {},
                            onPlayPause = { playPause++ },
                            onPrevious = {},
                            onNext = {},
                            onAnswerCall = {},
                            onEndCall = { endCalls++ },
                            onMuteToggle = {},
                            onHoldToggle = {},
                        ),
                    mapContent = { mod -> Box(mod) },
                )
            }
        }
        rule.onNodeWithText("Turn left onto Main St").assertExists()
        rule.onNodeWithText("150 m").assertExists()
        rule.onNodeWithText("8 min").assertExists()
        rule.onNodeWithText("555-0142").assertExists()
        rule.onNodeWithText("1:05").assertExists()
        rule.onNodeWithText("Midnight Drive").assertExists()
        // Message card yields to active call card.
        rule.onNodeWithText("See you soon").assertDoesNotExist()

        rule.onNodeWithText("555-0142").performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_call_end)).performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_media_pause)).performClick()
        assertEquals(1, openInCall)
        assertEquals(1, endCalls)
        assertEquals(1, playPause)
    }

    @Test
    fun `dashboard nav card falls back to NavSnapshot when no template is published`() {
        var openedNav = 0
        val snapshot =
            NavSnapshot(
                latitudeE7 = 377_749_000L,
                longitudeE7 = -1_224_194_000L,
                guidanceActive = true,
                nextRoad = "Broadway",
                nextTurnDistanceM = 400,
                maneuver = "Turn right",
            )
        rule.setContent {
            CarTheme(darkTheme = false) {
                CarDashboardNavCard(
                    state = CarDashboardNavState(navApp = maps, template = null, snapshot = snapshot),
                    onOpenNav = { openedNav++ },
                    mapContent = { mod -> Box(mod) },
                )
            }
        }
        rule.onNodeWithText("400 m").assertExists()
        rule.onNodeWithText("Turn right").assertExists()
        rule.onNodeWithText("Broadway").performClick()
        assertEquals(1, openedNav)
    }

    @Test
    fun `media card hides transport buttons when drivingRestricted and wires prev next when enabled`() {
        var prev = 0
        var next = 0
        val info =
            NowPlayingInfo(
                title = "Track One",
                artist = "Artist One",
                playing = false,
                positionMs = 10_000L,
                durationMs = 100_000L,
                hasPrevious = true,
                hasNext = true,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarMediaCard(
                    state = CarMediaCardState(nowPlaying = info, drivingRestricted = false, hasMediaApp = true),
                    callbacks =
                        CarMediaCardCallbacks(
                            onOpenMedia = {},
                            onPlayPause = {},
                            onPrevious = { prev++ },
                            onNext = { next++ },
                        ),
                )
            }
        }
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_media_previous)).performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_media_next)).performClick()
        assertEquals(1, prev)
        assertEquals(1, next)
    }

    @Test
    fun `media card hides transport row under driving restriction`() {
        val info =
            NowPlayingInfo(
                title = "Locked Track",
                artist = "Artist",
                playing = true,
                positionMs = 0L,
                durationMs = 100_000L,
                hasPrevious = true,
                hasNext = true,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarMediaCard(
                    state = CarMediaCardState(nowPlaying = info, drivingRestricted = true, hasMediaApp = true),
                    callbacks = CarMediaCardCallbacks({}, {}, {}, {}),
                )
            }
        }
        rule.onNodeWithText("Locked Track").assertExists()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_media_pause)).assertDoesNotExist()
    }

    @Test
    fun `in-call screen routes incoming answer and decline actions`() {
        var answered = 0
        var declined = 0
        var backed = 0
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarInCallScreen(
                    call = ActiveCallInfo(telecomState = 2, number = "Taylor", acceptedMs = 0L),
                    callbacks =
                        CarInCallCallbacks(
                            onBack = { backed++ },
                            onAnswer = { answered++ },
                            onEnd = { declined++ },
                            onMuteToggle = {},
                            onHoldToggle = {},
                        ),
                )
            }
        }
        rule.onNodeWithText("Taylor").assertExists()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_call_incoming)).assertExists()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_call_answer)).performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_call_decline)).performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_in_call_back)).performClick()
        assertEquals(1, answered)
        assertEquals(1, declined)
        assertEquals(1, backed)
    }

    @Test
    fun `notifications screen routes reply dismiss clear all and close`() {
        val replied = mutableListOf<String>()
        val dismissed = mutableListOf<String>()
        var cleared = 0
        var closed = 0
        val msg =
            CarMirroredMessage(
                id = "msg-1",
                threadId = "thr-1",
                sender = "Jordan",
                body = "Dinner at 7?",
                timestampMs = 1_768_651_200_000L,
                canReply = true,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarNotificationsScreen(
                    messages = listOf(msg),
                    canOpenMessaging = true,
                    callbacks =
                        CarNotificationsCallbacks(
                            onClearAll = { cleared++ },
                            onClose = { closed++ },
                            onReply = { replied += it.id },
                            onDismiss = { dismissed += it },
                        ),
                )
            }
        }
        rule.onNodeWithText("Jordan").assertExists()
        rule.onNodeWithText("Dinner at 7?").assertExists()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_notifications_reply)).performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_notifications_dismiss)).performClick()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_notifications_clear_all)).performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_notifications_close)).performClick()
        assertEquals(listOf("msg-1"), replied)
        assertEquals(listOf("msg-1"), dismissed)
        assertEquals(1, cleared)
        assertEquals(1, closed)
    }

    @Test
    fun `CarAppRoles resolves navigation media messaging roles and formats call durations`() {
        val apps = listOf(maps, music, communicate)
        assertEquals(maps, CarAppRoles.findNavApp(apps))
        assertEquals(music, CarAppRoles.findMediaApp(apps))
        assertEquals(communicate, CarAppRoles.findMessagingApp(apps))
        assertEquals("0:45", CarAppRoles.formatCallDuration(acceptedMs = 10_000L, nowMs = 55_000L))
        assertEquals("1:02:05", CarAppRoles.formatCallDuration(acceptedMs = 0L, nowMs = 3_725_000L))
    }

    @Test
    fun `CarLauncherMessageMirror populates CarLauncherState from MessageMirrorBus and clears on stop`() {
        val mirror = CarLauncherMessageMirror(ctx)
        mirror.start()
        try {
            val thread =
                MessagingThread
                    .newBuilder()
                    .setThreadId("t-99")
                    .setTitle("Family")
                    .setSender("Maya")
                    .setLastMessageMs(1_768_651_200_000L)
                    .build()
            val message =
                MessagingMessage
                    .newBuilder()
                    .setThreadId("t-99")
                    .setMessageId("m-99")
                    .setSender("Maya")
                    .setBody("Don't forget milk")
                    .setTimestampMs(1_768_651_200_000L)
                    .build()
            MessageMirrorBus.post(thread, message, null)
            val stored = CarLauncherState.messages.value
            assertEquals(1, stored.size)
            assertEquals("Maya", stored.first().sender)
            assertEquals("Don't forget milk", stored.first().body)
        } finally {
            mirror.stop()
        }
        assertEquals(emptyList(), CarLauncherState.messages.value)
    }

    @Test
    fun `dashboard nav card with map island expands navigation instead of forwarding touches`() {
        var openedNav = 0
        var forwardedTouches = 0
        CarLauncherState.mapTouchForwarder = { _, _, _ ->
            forwardedTouches++
            true
        }
        try {
            rule.setContent {
                CarTheme(darkTheme = false) {
                    CarDashboardNavCard(
                        state = CarDashboardNavState(navApp = maps, template = null, snapshot = null),
                        onOpenNav = { openedNav++ },
                    )
                }
            }
            rule.onNodeWithText("Maps").performClick()
            assertEquals(1, openedNav)
            assertEquals(0, forwardedTouches)
        } finally {
            CarLauncherState.mapTouchForwarder = null
        }
    }

    @Test
    fun `coolwalk day palette keeps outer backdrop and launcher dark while cards switch light`() {
        assertEquals(
            androidx.compose.ui.graphics
                .Color(0xFF000000),
            CoolwalkLightPalette.backdrop,
        )
        assertEquals(
            androidx.compose.ui.graphics
                .Color(0xFF171717),
            CoolwalkLightPalette.launcherSurface,
        )
        assertEquals(
            androidx.compose.ui.graphics
                .Color(0xFFFFFFFF),
            CoolwalkLightPalette.cardSurface,
        )
        assertEquals(
            androidx.compose.ui.graphics
                .Color(0xFF1E1F20),
            CoolwalkDarkPalette.cardSurface,
        )
    }
}
