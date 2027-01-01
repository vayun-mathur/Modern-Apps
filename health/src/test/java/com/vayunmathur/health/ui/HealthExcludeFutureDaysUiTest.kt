package com.vayunmathur.health.ui

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.platform.HealthChartData
import com.vayunmathur.health.platform.MetricDetailsActions
import com.vayunmathur.health.platform.MetricDetailsUiState
import com.vayunmathur.library.util.Tuple3
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.Test

/**
 * Compose UI tests for #1057: the metric detail screen hides future-day history rows
 * and computes both the header and bar-chart Y-axis averages over elapsed days only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h915dp")
class HealthExcludeFutureDaysUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val mondayLocale = Locale.forLanguageTag("en-US-u-fw-mon")

    // Mon 2026-12-28 .. Sun 2027-01-03, viewing on Wed 2026-12-30.
    private val weekStartMon = LocalDate(2026, 12, 28)
    private val tueDec29 = LocalDate(2026, 12, 29)
    private val wedDec30 = LocalDate(2026, 12, 30)

    @Test
    fun `week view renders only elapsed days in history list and excludes future days from average`() {
        val rawPairs =
            listOf(
                Tuple3(weekStartMon.toEpochDays(), 8_000.0, 0.0),
                Tuple3(tueDec29.toEpochDays(), 10_000.0, 0.0),
                Tuple3(wedDec30.toEpochDays(), 6_000.0, 0.0),
            )
        val (chart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = mondayLocale,
                today = wedDec30,
            )
        val history =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = mondayLocale,
                today = wedDec30,
            )
        val dashboard =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                mappedChart = chart,
                mappedSecondaryChart = null,
                history = history,
                today = wedDec30,
            )

        rule.setContent {
            BarChartDetailsScreen(
                state =
                    MetricDetailsUiState(
                        config = HealthMetricConfig.STEPS,
                        today = wedDec30,
                        data = dashboard,
                    ),
                actions = MetricDetailsActions.Noop,
                initialTab = 1,
                initialAnchorDate = wedDec30,
                locale = mondayLocale,
            )
        }

        // Header shows 8,000 steps per day (24,000 / 3), and Y-axis average matches.
        rule.onNodeWithText("8,000").assertIsDisplayed()
        rule.onNodeWithText("avg 8,000").assertIsDisplayed()

        // Elapsed days appear in the breakdown list.
        rule.onNodeWithText("Wednesday").assertIsDisplayed()
        rule.onNodeWithText("Tuesday").assertIsDisplayed()
        rule.onNodeWithText("Monday").assertIsDisplayed()

        // Future days never appear as zero-value rows in the breakdown list.
        rule.onNodeWithText("Thursday").assertDoesNotExist()
        rule.onNodeWithText("Friday").assertDoesNotExist()
        rule.onNodeWithText("Saturday").assertDoesNotExist()
        rule.onNodeWithText("Sunday").assertDoesNotExist()

        // Calendar X-axis keeps all 7 weekday labels readable.
        rule.onNodeWithText("Mon").assertIsDisplayed()
        rule.onNodeWithText("Sun").assertIsDisplayed()
    }

    @Test
    fun `bar chart Y-axis average ignores future slots beyond activeBarCount`() {
        rule.setContent {
            GenericBarChart(
                data =
                    listOf(
                        "Mon" to 9_000.0,
                        "Tue" to 3_000.0,
                        "Wed" to 0.0,
                        "Thu" to 0.0,
                        "Fri" to 0.0,
                        "Sat" to 0.0,
                        "Sun" to 0.0,
                    ),
                totalBarCount = 7,
                goalValue = 10_000.0,
                barColor = Color.Blue,
                goalColor = Color.Red,
                activeBarCount = 2,
            )
        }

        // Average of active slots (Mon 9,000 + Tue 3,000) / 2 = 6,000, not 12,000 / 7 = 1,714.
        rule.onNodeWithText("avg 6,000").assertIsDisplayed()
    }
}
