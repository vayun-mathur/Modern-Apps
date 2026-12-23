package com.vayunmathur.auto.ui

import android.content.ComponentName
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.PhoneStatus
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import com.vayunmathur.auto.R as AutoR

/**
 * Auto module: [LauncherBottomBar] — adaptive Coolwalk navigation rail
 * (horizontal and vertical), launcher/dashboard toggle, circular hotseat dock,
 * ongoing rail widget, and clickable status bar cluster.
 */
@RunWith(RobolectricTestRunner::class)
class LauncherBottomBarTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun app(
        packageName: String,
        className: String,
        label: String,
    ) = DiscoveredApp(
        component = ComponentName(packageName, className),
        label = label,
        icon = null,
        categories = emptySet(),
    )

    @BeforeTest
    fun resetStatus() {
        CarLauncherState.setPhoneStatus(PhoneStatus())
    }

    @Test
    fun `home and pin taps route to their callbacks`() {
        var homes = 0
        val pins = mutableListOf<String>()
        val icon = android.graphics.drawable.ColorDrawable(android.graphics.Color.BLUE)
        val maps = app("com.example.maps", "com.example.maps.MapsService", "Maps").copy(icon = icon)
        val music = app("com.example.music", "com.example.music.MusicService", "Music").copy(icon = icon)
        rule.setContent {
            LauncherBottomBar(
                pinned = listOf(maps, music),
                selectedId = "com.example.maps/com.example.maps.MapsService",
                onHome = { homes++ },
                onPin = { pins += it },
            )
        }
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription("Music")).fetchSemanticsNodes().size == 1
        }
        rule.onNode(hasClickAction().and(hasContentDescription("Music"))).performClick()
        assertEquals(listOf("com.example.music/com.example.music.MusicService"), pins)
        rule.onNode(hasClickAction().and(hasContentDescription("Maps"))).performClick()
        assertEquals(
            listOf(
                "com.example.music/com.example.music.MusicService",
                "com.example.maps/com.example.maps.MapsService",
            ),
            pins,
        )
        assertEquals(0, homes)
    }

    @Test
    fun `full status renders unread badge omits battery percent text and routes status click`() {
        var statusClicks = 0
        CarLauncherState.setPhoneStatus(
            PhoneStatus(
                signalBars = 4,
                batteryPercent = 80,
                batteryCharging = false,
                doNotDisturb = true,
                notificationCount = 3,
            ),
        )
        rule.setContent {
            LauncherBottomBar(
                state = CarRailState(),
                callbacks = CarRailCallbacks(onStatusClick = { statusClicks++ }),
            )
        }
        rule.onAllNodes(hasText("80%")).assertCountEquals(0)
        rule.onNodeWithText("3").assertExists()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_dock_status)).performClick()
        assertEquals(1, statusClicks)
    }

    @Test
    fun `absent sources stay gone and zero hides the badge`() {
        CarLauncherState.setPhoneStatus(PhoneStatus())
        rule.setContent {
            LauncherBottomBar(
                pinned = emptyList(),
                selectedId = null,
                onHome = {},
                onPin = {},
            )
        }
        rule.onAllNodes(hasText("80%")).assertCountEquals(0)
        rule.onAllNodes(hasText("3")).assertCountEquals(0)
    }

    @Test
    fun `low battery omits numeric percent string on compact rail`() {
        CarLauncherState.setPhoneStatus(PhoneStatus(batteryPercent = 5, batteryCharging = false))
        rule.setContent {
            LauncherBottomBar(
                pinned = emptyList(),
                selectedId = null,
                onHome = {},
                onPin = {},
            )
        }
        rule.onAllNodes(hasText("5%")).assertCountEquals(0)
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_dock_status)).assertExists()
    }

    @Test
    fun `toggle switches content description between apps and dashboard home`() {
        var toggles = 0
        rule.setContent {
            LauncherBottomBar(
                state = CarRailState(inAppLauncher = true, vertical = true),
                callbacks = CarRailCallbacks(onToggleHome = { toggles++ }),
            )
        }
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_dock_home)).performClick()
        assertEquals(1, toggles)
    }

    @Test
    fun `horizontal rail widget renders ongoing media controls and routes taps`() {
        var playPause = 0
        var next = 0
        var opened = 0
        val media =
            NowPlayingInfo(
                title = "Nightcall",
                artist = "Kavinsky",
                playing = true,
                positionMs = 15_000L,
                durationMs = 240_000L,
                hasNext = true,
            )
        rule.setContent {
            LauncherBottomBar(
                state =
                    CarRailState(
                        vertical = false,
                        ongoingWidget = CarRailWidgetModel.Media(media),
                    ),
                callbacks =
                    CarRailCallbacks(
                        widgetCallbacks =
                            CarRailWidgetCallbacks(
                                onOpenMedia = { opened++ },
                                onPlayPause = { playPause++ },
                                onNext = { next++ },
                            ),
                    ),
            )
        }
        rule.onNodeWithText("Nightcall").performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_media_pause)).performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_media_next)).performClick()
        assertEquals(1, opened)
        assertEquals(1, playPause)
        assertEquals(1, next)
    }

    @Test
    fun `horizontal rail widget renders ongoing call pill and end action`() {
        var opened = 0
        var ended = 0
        val call = ActiveCallInfo(telecomState = 4, number = "555-9999", acceptedMs = 1_000L)
        rule.setContent {
            LauncherBottomBar(
                state =
                    CarRailState(
                        vertical = false,
                        ongoingWidget = CarRailWidgetModel.Call(call),
                    ),
                callbacks =
                    CarRailCallbacks(
                        widgetCallbacks =
                            CarRailWidgetCallbacks(
                                onOpenCall = { opened++ },
                                onEndCall = { ended++ },
                            ),
                    ),
            )
        }
        rule.onNodeWithText("555-9999").performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_call_end)).performClick()
        assertEquals(1, opened)
        assertEquals(1, ended)
    }
}
