package com.vayunmathur.auto.ui

import android.content.ComponentName
import androidx.car.app.CarAppService
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarLauncherActions
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.PhoneStatus
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import com.vayunmathur.auto.R as AutoR

@RunWith(RobolectricTestRunner::class)
class LauncherRootTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun app(
        pkg: String,
        label: String,
        categories: Set<String> = emptySet(),
    ) = DiscoveredApp(
        ComponentName(pkg, "$pkg.Main"),
        label,
        null,
        categories,
    )

    private val maps = app("com.example.maps", "Maps", setOf(CarAppService.CATEGORY_NAVIGATION_APP))
    private val music = app("com.example.music", "Music", setOf("androidx.car.app.category.MEDIA"))

    @BeforeTest
    fun reset() {
        CarLauncherState.selectApp(null)
        CarLauncherState.setDiscovered(emptyList())
        CarLauncherState.setPinnedOrder(emptyList())
        CarLauncherState.setActiveCall(null)
        CarLauncherState.clearMirroredMessages()
        CarLauncherState.setPhoneStatus(PhoneStatus())
        CarLauncherState.setDrivingRestricted(false)
        CarLauncherState.setNowPlaying(
            NowPlayingInfo(title = null, artist = null, playing = false, positionMs = 0L, durationMs = null),
        )
        CarLauncherState.hideNowPlaying()
        CarLauncherState.updateActions { CarLauncherActions() }
    }

    @Test
    fun `default opens Coolwalk dashboard and tapping rail toggle opens app launcher`() {
        CarLauncherState.setDiscovered(listOf(maps, music))
        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }

        // Dashboard shows Maps nav card and media card by default.
        rule.onNodeWithText("Maps").assertExists()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_media_nothing_playing)).assertExists()

        // Tap 9-dot rail button to switch to App Launcher.
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_dock_apps)).performClick()
        rule.onNodeWithText("Music").assertExists()
        // Rail toggle switches to Dashboard icon while in App Launcher.
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_dock_home)).assertExists()

        // Tap an app in the App Launcher to select it.
        rule.onNodeWithText("Music").performClick()
        assertEquals(music.id, CarLauncherState.selectedApp.value)
    }

    @Test
    fun `empty dashboard shows fallback navigation card and empty app launcher shows no-apps label`() {
        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }
        rule.onNodeWithText(ctx.getString(AutoR.string.car_nav_no_app)).assertExists()
        assertNull(CarLauncherState.selectedApp.value)

        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_dock_apps)).performClick()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_no_apps)).assertExists()
    }

    @Test
    fun `selected app shows its screen and ongoing media widget appears in horizontal rail`() {
        CarLauncherState.setDiscovered(listOf(maps, music))
        CarLauncherState.setNowPlaying(
            NowPlayingInfo(
                title = "Highway Star",
                artist = "Deep Purple",
                playing = true,
                positionMs = 10_000L,
                durationMs = 200_000L,
                hasNext = true,
            ),
        )
        CarLauncherState.selectApp(maps.id)
        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }
        rule.onNodeWithText(ctx.getString(AutoR.string.car_no_apps)).assertDoesNotExist()
        rule.onNodeWithText("Highway Star").assertExists()
    }

    @Test
    fun `tapping status pill opens notification center and clear all empties messages`() {
        CarLauncherState.setDiscovered(listOf(maps, music))
        CarLauncherState.addMirroredMessage(
            CarMirroredMessage(
                id = "m-1",
                threadId = "t-1",
                sender = "Alex",
                body = "Almost there!",
                timestampMs = 1_768_651_200_000L,
            ),
        )
        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }
        rule.onNodeWithText("Almost there!").assertExists()

        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_dock_status)).performClick()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_notifications_title)).assertExists()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_notifications_clear_all)).performClick()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_notifications_empty)).assertExists()
        assertEquals(emptyList(), CarLauncherState.messages.value)
    }

    @Test
    fun `tapping call card opens in-call screen and clearing call returns to dashboard`() {
        CarLauncherState.setDiscovered(listOf(maps, music))
        CarLauncherState.setActiveCall(
            ActiveCallInfo(telecomState = 4, number = "555-0100", acceptedMs = 1_768_651_100_000L),
        )
        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }
        rule.onNodeWithText("555-0100").performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_in_call_back)).assertExists()

        CarLauncherState.setActiveCall(null)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_in_call_back)).assertDoesNotExist()
    }

    @Test
    fun `pre-selected app moves host focus on composition`() {
        val focused = mutableListOf<ComponentName>()
        CarLauncherState.setDiscovered(listOf(maps, music))
        CarLauncherState.selectApp(music.id)
        CarLauncherState.updateActions { it.copy(onAppSelected = { c -> focused += c }) }
        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }
        assertEquals(listOf(music.component), focused)
    }

    @Test
    fun `tapping open app dock icon fires home tap action`() {
        var homeTaps = 0
        CarLauncherState.setDiscovered(listOf(maps, music))
        CarLauncherState.setPinnedOrder(listOf(maps.id))
        CarLauncherState.selectApp(maps.id)
        CarLauncherState.updateActions { it.copy(onAppHomeTap = { homeTaps++ }) }
        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }
        rule.onNode(hasClickAction().and(hasContentDescription("Maps"))).performClick()
        assertEquals(1, homeTaps)
    }
}
