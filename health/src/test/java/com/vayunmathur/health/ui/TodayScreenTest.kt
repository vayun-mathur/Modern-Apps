package com.vayunmathur.health.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.HealthPrefs
import com.vayunmathur.health.platform.MainPageMetrics
import com.vayunmathur.health.platform.TodayActions
import com.vayunmathur.health.platform.TodayUiState
import com.vayunmathur.health.platform.formatDuration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Compose tests for the Today dashboard screen, its hero, and the Available/All filter.
 *
 * The screen is ViewModel-free (state in, navigation and toggle out), so canned states
 * exercise the whole layout: the rings, Available filtering, All placeholders, and clicks.
 */
@RunWith(RobolectricTestRunner::class)
class TodayScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun state(showAllMetrics: Boolean = false) = TodayUiState(
        steps = 8_432,
        activeCalories = 320,
        mindfulnessMinutes = 10,
        heartRateMin = 58,
        heartRateMax = 120,
        metrics = MainPageMetrics(
            sleepMinutes = 450,
            bloodPressure = 118.0 to 76.0,
            spo2 = 98.4,
            rhr = 58,
        ),
        showAllMetrics = showAllMetrics,
    )

    @Test
    fun `today shows rings vitals and sleep`() {
        var opened: HealthMetricConfig? = null
        var sleepOpened = 0
        val actions = object : TodayActions {
            override fun openSleepDetails() {
                sleepOpened++
            }

            override fun openMetric(config: HealthMetricConfig) {
                opened = config
            }
        }
        rule.setContent { TodayScreen(state = state(), actions = actions) }

        rule.onNodeWithText("Available").assertIsDisplayed()
        rule.onNodeWithText("All").assertIsDisplayed()
        rule.onNodeWithText("Last night").assertIsDisplayed()
        rule.onNodeWithText("Sleep").performClick()
        assertEquals(1, sleepOpened)

        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Latest vitals"))
        rule.onNodeWithText("Latest vitals").assertIsDisplayed()
        rule.onNodeWithText("58-120").assertIsDisplayed()
        // Merged row text; the section may sit below the fold, so existence
        // rather than visibility is what is pinned.
        rule.onNodeWithText("118/76", substring = true).assertExists()
        rule.onNodeWithText("98.4", substring = true).assertExists()

        rule.onNodeWithText("Heart Rate").performClick()
        assertEquals(HealthMetricConfig.HEART_RATE, opened)
    }

    @Test
    fun `available mode hides empty sections and zero metrics`() {
        val partial = TodayUiState(
            steps = 6_307,
            activeCalories = 377,
            distanceKm = 4.82,
            showAllMetrics = false,
        )
        rule.setContent { TodayScreen(state = partial, actions = TodayActions.Noop) }

        rule.onNodeWithText("Available").assertIsDisplayed()
        rule.onNodeWithText("All").assertIsDisplayed()
        rule.onNodeWithText("Quick stats").assertIsDisplayed()
        rule.onNodeWithText("Distance").assertIsDisplayed()
        // Mindfulness is 0, so it is hidden from the hero legend; empty sections & zero rows are hidden.
        rule.onNodeWithText("Mindfulness").assertDoesNotExist()
        rule.onNodeWithText("Last night").assertDoesNotExist()
        rule.onNodeWithText("Latest vitals").assertDoesNotExist()
        rule.onNodeWithText("Floors").assertDoesNotExist()
        rule.onNodeWithText("Elevation").assertDoesNotExist()
        rule.onNodeWithText("Wheelchair Pushes").assertDoesNotExist()
        rule.onNodeWithText("Exercise").assertDoesNotExist()
        rule.onNodeWithText("Hydration").assertDoesNotExist()
    }

    @Test
    fun `empty today in available mode hides placeholder rows and shows empty hint`() {
        rule.setContent { TodayScreen(state = TodayUiState(showAllMetrics = false), actions = TodayActions.Noop) }
        rule.onNodeWithText("No activity yet today").assertIsDisplayed()
        rule.onNodeWithText("No data yet today").assertIsDisplayed()
        rule.onNodeWithText("Last night").assertDoesNotExist()
        rule.onNodeWithText("Latest vitals").assertDoesNotExist()
        rule.onNodeWithText("Quick stats").assertDoesNotExist()
        assertEquals(0, rule.onAllNodesWithText("--", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `empty today in all mode shows placeholders`() {
        rule.setContent { TodayScreen(state = TodayUiState(showAllMetrics = true), actions = TodayActions.Noop) }
        rule.onNodeWithText("Mindfulness").assertIsDisplayed()
        rule.onNodeWithText("Last night").assertIsDisplayed()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Latest vitals"))
        rule.onNodeWithText("Latest vitals").assertIsDisplayed()
        // Every unknown metric renders a double dash, not a zero: five rows (1 sleep + 4 vitals).
        assertEquals(5, rule.onAllNodesWithText("--", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `toggle callbacks report available and all selection`() {
        val selected = mutableListOf<Boolean>()
        val actions = object : TodayActions {
            override fun setShowAllMetrics(showAll: Boolean) {
                selected += showAll
            }
        }
        rule.setContent { TodayScreen(state = TodayUiState(showAllMetrics = false), actions = actions) }
        rule.onNodeWithText("All").performClick()
        rule.onNodeWithText("Available").performClick()
        assertEquals(listOf(true, false), selected)
    }

    @Test
    fun `health prefs persists and recovers today show all metrics`() {
        val ctx: Context = ApplicationProvider.getApplicationContext<Application>()
        HealthPrefs.uiPreferences(ctx).edit { clear() }
        assertFalse(HealthPrefs.todayShowAllMetrics(ctx))

        HealthPrefs.setTodayShowAllMetrics(ctx, true)
        assertTrue(HealthPrefs.todayShowAllMetrics(ctx))

        HealthPrefs.setTodayShowAllMetrics(ctx, false)
        assertFalse(HealthPrefs.todayShowAllMetrics(ctx))

        // Corrupt preference type recovers cleanly to default (false = Available).
        HealthPrefs.uiPreferences(ctx).edit { putString("today_show_all_metrics", "corrupt") }
        assertFalse(HealthPrefs.todayShowAllMetrics(ctx))
    }

    @Test
    fun `activity rings hero scales to its goals`() {
        rule.setContent {
            ActivityRingsHero(stepsToday = 5_000, activeCaloriesToday = 250, mindfulnessToday = 10)
        }
        rule.onNodeWithText("5000").assertIsDisplayed()
        rule.onNodeWithText("250").assertIsDisplayed()
        rule.onNodeWithText("10").assertIsDisplayed()
    }

    @Test
    fun `durations format without a clock`() {
        assertEquals("7h 30m", formatDuration(450))
        assertEquals("25m", formatDuration(25))
        assertEquals("0m", formatDuration(0))
    }

    @Test
    fun `sleep formats through the shared duration`() {
        assertEquals("7h 30m", formatSleep(450))
        assertTrue(TodayScreenTest::class.simpleName!!.isNotBlank())
    }
}
