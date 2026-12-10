package com.vayunmathur.clock.ui

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.clock.MainActivity
import com.vayunmathur.clock.Navigation
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.platform.AlarmActivity
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.navigateToSiblingOffset
import kotlinx.serialization.json.Json
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.vayunmathur.testsupport.awaitWithMainIdle

/** Tests for the page binders, [Navigation], [Route] serialization, MainActivity and AlarmActivity. */
@RunWith(AndroidJUnit4::class)
class ClockPagesUiTest {
    @Before fun setUp() = FakeAndroidKeyStore.install()

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private fun vm() = ClockViewModel(ctx as android.app.Application, ClockRepository.get(ctx))
    private fun ds() = DataStoreUtils.getInstance(ctx)

    @Test
    fun routeSerializationRoundTrips() {
        val routes: List<Route> = listOf(
            Route.Loading, Route.Alarm, Route.Clock, Route.WorldClock, Route.Timer, Route.Stopwatch,
            Route.AlarmSettings, Route.SelectTimeZonesDialog,
            Route.NewTimerDialog(300, "tea"), Route.NewAlarmDialog(7, 30, "wake", arrayListOf(1, 3), false),
        )
        for (route in routes) {
            val encoded = Json.encodeToString(Route.serializer(), route)
            val decoded = Json.decodeFromString(Route.serializer(), encoded)
            assertEquals(route.toString(), decoded.toString(), "route $route via $encoded")
        }
        val setTime = Route.AlarmSetTimeDialog(5, kotlinx.datetime.LocalTime(8, 15))
        val encoded = Json.encodeToString(Route.serializer(), setTime)
        assertEquals(setTime.toString(), Json.decodeFromString(Route.serializer(), encoded).toString())
    }

    @Test
    fun loadingRouteShowsHomeChromeAndTabsWithoutEmptyState() {
        val backStack = NavBackStack(arrayOf<Route>(Route.Loading))
        rule.setContent { ClockTabs(backStack, ds(), vm(), loadingTabRoute = Route.Alarm) }
        rule.waitForIdle()
        rule.onNodeWithText("Alarm").assertExists()
        rule.onNodeWithText("World clock").assertExists()
        rule.onNodeWithText("Set an alarm").assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        assertEquals(Route.AlarmSettings, backStack.last())
    }

    @Test
    fun clockLoadingScreenWiresSettingsAndAddActions() {
        var openedSettings = false
        var addedAlarm = false
        rule.setContent {
            ClockLoadingScreen(
                onOpenSettings = { openedSettings = true },
                onAddAlarm = { addedAlarm = true },
            )
        }
        rule.onNodeWithText("Set an alarm").assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithContentDescription("Add").performClick()
        assertTrue(openedSettings)
        assertTrue(addedAlarm)
    }

    @Test
    fun tabsRenderWithStopwatchInitialTab() {
        val backStack = NavBackStack(arrayOf<Route>(Route.Stopwatch))
        rule.setContent { ClockTabs(backStack, ds(), vm()) }
        rule.waitForIdle()
        // Bottom navigation labels for the five tabs are composed.
        rule.onNodeWithText("Alarm").assertExists()
        rule.onNodeWithText("World clock").assertExists()
        assertEquals(listOf(Route.Stopwatch), backStack.backStack)
    }

    @Test
    fun tabSelectSwapsDestinationAndDetailStillPushes() {
        val backStack = NavBackStack(arrayOf<Route>(Route.Stopwatch))
        rule.setContent { ClockTabs(backStack, ds(), vm()) }
        rule.waitForIdle()
        rule.onNodeWithText("Clock").performClick()
        rule.waitForIdle()
        // Selecting a tab resets the stack to exactly that sibling route.
        assertEquals(listOf(Route.Clock), backStack.backStack)
        // A pushed destination still goes on top and pops back to the tab.
        backStack.add(Route.AlarmSettings)
        assertEquals(Route.AlarmSettings, backStack.last())
        backStack.pop()
        assertEquals(listOf(Route.Clock), backStack.backStack)
    }

    @Test
    fun navigationClockRouteRenders() {
        rule.setContent { Navigation(ds(), vm(), Route.Clock) }
        rule.waitForIdle()
    }

    @Test
    fun stopwatchPageBindsViewModel() {
        rule.setContent { StopwatchPage(vm()) }
        rule.onNodeWithText("Laps").assertIsDisplayed()
    }

    @Test
    fun clockPageBindsViewModel() {
        rule.setContent { ClockPage() }
        rule.waitForIdle()
    }

    @Test
    fun worldClockPageBindsViewModel() {
        val backStack = NavBackStack(arrayOf<Route>(Route.WorldClock))
        rule.setContent { WorldClockPage(backStack, ds(), vm()) }
        rule.waitForIdle()
    }

    @Test
    fun swipePagesReplaceWithinTrioOnly() {
        // The swipe group is exactly the clock face, world clock and alarms,
        // in that order: stepping replaces the top (never pushes), stops at
        // either end, and does not move off Timer/Stopwatch.
        val stack = NavBackStack(arrayOf<Route>(Route.Clock))
        stack.navigateToSiblingOffset(CLOCK_SWIPE_PAGES, 1)
        assertEquals(listOf(Route.WorldClock), stack.backStack)
        stack.navigateToSiblingOffset(CLOCK_SWIPE_PAGES, 1)
        assertEquals(listOf(Route.Alarm), stack.backStack)
        stack.navigateToSiblingOffset(CLOCK_SWIPE_PAGES, 1)
        assertEquals(listOf(Route.Alarm), stack.backStack)
        stack.navigateToSiblingOffset(CLOCK_SWIPE_PAGES, -1)
        assertEquals(listOf(Route.WorldClock), stack.backStack)
        val timerStack = NavBackStack(arrayOf<Route>(Route.Timer))
        timerStack.navigateToSiblingOffset(CLOCK_SWIPE_PAGES, 1)
        assertEquals(listOf(Route.Timer), timerStack.backStack)
    }

    @Test
    fun mainActivityLaunches() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).create().start().resume()
        assertNotNull(controller.get())
        controller.pause().stop().destroy()
    }

    @Test
    fun alarmActivityWithoutIdFinishes() {
        val controller = Robolectric.buildActivity(AlarmActivity::class.java, Intent()).create()
        assertTrue(controller.get().isFinishing)
        controller.destroy()
    }

    @Test
    fun alarmActivityWithUnknownIdFinishesAfterLoadFails() {
        val intent = Intent(ctx, AlarmActivity::class.java).apply { putExtra("ALARM_ID", 987654L) }
        val controller = Robolectric.buildActivity(AlarmActivity::class.java, intent).create().start()
        // DB lookup fails under Robolectric, which finishes the activity:
        // wait on that terminal activity state, pumping the main looper.
        awaitWithMainIdle("alarm activity finishes after load fails", maxSteps = 100_000) { controller.get().isFinishing }
        assertTrue(controller.get().isFinishing)
        controller.destroy()
    }
}
