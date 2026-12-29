package com.vayunmathur.health.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.HealthAPI
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.data.RepeatUnit
import com.vayunmathur.health.platform.HealthChartData
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.platform.MetricDetailsActions
import com.vayunmathur.health.platform.MetricDetailsUiState
import com.vayunmathur.health.ui.components.DosageTimingSection
import com.vayunmathur.library.util.Tuple3
import com.vayunmathur.library.util.databases
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.util.Locale
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * End-to-end locale first-day-of-week tests across weekly chart labels, weekly history rows,
 * monthly weekly-bucket aggregation, chart header date ranges, and medication weekday toggles.
 */
@RunWith(RobolectricTestRunner::class)
class HealthFirstDayOfWeekUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    // 2026-12-29 is a Tuesday in a year-rollover week.
    private val tuesdayRollover = LocalDate(2026, 12, 29)
    private val sundayStartUs = Locale.US
    private val mondayStartOverride = Locale.forLanguageTag("en-US-u-fw-mon")
    private val saturdayStartOverride = Locale.forLanguageTag("en-US-u-fw-sat")

    @BeforeTest
    fun setup() {
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] =
                    Room
                        .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                        .allowMainThreadQueries()
                        .build()
            }
        }
        HealthAPI.initLocal(context, HealthRepository.get(context))
    }

    @Test
    fun `weekly chart labels and history rows follow locale first day of week`() {
        val rawPairs = listOf(Tuple3(tuesdayRollover.toEpochDays(), 8400.0, 0.0))

        // Sunday-start (en-US): Sun..Sat, Tuesday at slot 2.
        val usStart = HealthChartData.startOfWeek(tuesdayRollover, sundayStartUs)
        val (usChart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = usStart,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = sundayStartUs,
            )
        assertEquals(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"), usChart.map { it.first })
        assertEquals(8400.0, usChart[2].second)
        val usHistory =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = usStart,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = sundayStartUs,
            )
        assertEquals(
            listOf("Saturday", "Friday", "Thursday", "Wednesday", "Tuesday", "Monday", "Sunday"),
            usHistory.map { it.label },
        )

        // Monday-start (en-US-u-fw-mon): Mon..Sun, Tuesday at slot 1.
        val monStart = HealthChartData.startOfWeek(tuesdayRollover, mondayStartOverride)
        val (monChart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = monStart,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = mondayStartOverride,
            )
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), monChart.map { it.first })
        assertEquals(8400.0, monChart[1].second)
        val monHistory =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = monStart,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = mondayStartOverride,
            )
        assertEquals(
            listOf("Sunday", "Saturday", "Friday", "Thursday", "Wednesday", "Tuesday", "Monday"),
            monHistory.map { it.label },
        )

        // Saturday-start (en-US-u-fw-sat): Sat..Fri, Tuesday at slot 3.
        val satStart = HealthChartData.startOfWeek(tuesdayRollover, saturdayStartOverride)
        val (satChart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = satStart,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = saturdayStartOverride,
            )
        assertEquals(listOf("Sat", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri"), satChart.map { it.first })
        assertEquals(8400.0, satChart[3].second)
        val satHistory =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = satStart,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = saturdayStartOverride,
            )
        assertEquals(
            listOf("Friday", "Thursday", "Wednesday", "Tuesday", "Monday", "Sunday", "Saturday"),
            satHistory.map { it.label },
        )
    }

    @Test
    fun `weekly period aggregation buckets Sunday by locale first day of week`() =
        runTest {
            val repo = HealthRepository.get(context)
            // Sun 2026-12-27 12:00 UTC (same calendar day in UTC and near-UTC zones).
            val sundayNoon = Instant.parse("2026-12-27T12:00:00Z")
            val id = "fdow-weekly-sun-20261227"
            repo.deleteByIds(listOf(id))
            repo.upsert(
                listOf(
                    Record(
                        id = id,
                        index = 0,
                        type = RecordType.Steps,
                        startTime = sundayNoon,
                        endTime = sundayNoon,
                        value = 4321.0,
                    ),
                ),
            )
            val queryStart = kotlin.time.Instant.parse("2026-12-27T00:00:00Z")
            val queryEnd = kotlin.time.Instant.parse("2026-12-28T00:00:00Z")

            val usBuckets =
                HealthAPI.getListOfSums(
                    repo,
                    RecordType.Steps,
                    queryStart,
                    queryEnd,
                    HealthAPI.PeriodType.Weekly,
                    sundayStartUs,
                )
            assertEquals(listOf(LocalDate(2026, 12, 27).toEpochDays()), usBuckets.map { it.first })

            val deBuckets =
                HealthAPI.getListOfSums(
                    repo,
                    RecordType.Steps,
                    queryStart,
                    queryEnd,
                    HealthAPI.PeriodType.Weekly,
                    Locale.GERMANY,
                )
            assertEquals(listOf(LocalDate(2026, 12, 21).toEpochDays()), deBuckets.map { it.first })

            val satBuckets =
                HealthAPI.getListOfSums(
                    repo,
                    RecordType.Steps,
                    queryStart,
                    queryEnd,
                    HealthAPI.PeriodType.Weekly,
                    saturdayStartOverride,
                )
            assertEquals(listOf(LocalDate(2026, 12, 26).toEpochDays()), satBuckets.map { it.first })

            repo.deleteByIds(listOf(id))
        }

    @Test
    fun `bar chart weekly header shows Sunday-start date range for US locale`() {
        rule.setContent {
            BarChartDetailsScreen(
                state = MetricDetailsUiState(config = HealthMetricConfig.STEPS, today = tuesdayRollover),
                actions = MetricDetailsActions.Noop,
                initialTab = 1,
                initialAnchorDate = tuesdayRollover,
                locale = sundayStartUs,
            )
        }
        rule.onNodeWithText("Dec 27, 2026 – Jan 2, 2027").assertIsDisplayed()
    }

    @Test
    fun `bar chart weekly header shows Monday-start date range for Monday-start locale`() {
        rule.setContent {
            BarChartDetailsScreen(
                state = MetricDetailsUiState(config = HealthMetricConfig.STEPS, today = tuesdayRollover),
                actions = MetricDetailsActions.Noop,
                initialTab = 1,
                initialAnchorDate = tuesdayRollover,
                locale = mondayStartOverride,
            )
        }
        rule.onNodeWithText("Dec 28, 2026 – Jan 3, 2027").assertIsDisplayed()
    }

    @Test
    fun `bar chart weekly header shows Saturday-start date range for Saturday-start locale`() {
        rule.setContent {
            BarChartDetailsScreen(
                state = MetricDetailsUiState(config = HealthMetricConfig.STEPS, today = tuesdayRollover),
                actions = MetricDetailsActions.Noop,
                initialTab = 1,
                initialAnchorDate = tuesdayRollover,
                locale = saturdayStartOverride,
            )
        }
        rule.onNodeWithText("Dec 26, 2026 – Jan 1, 2027").assertIsDisplayed()
    }

    @Test
    fun `dosage timing weekday toggles follow locale order while preserving bitmask bits`() {
        var draft =
            MedicalViewModel.MedicationDraft(
                remindersEnabled = true,
                times = listOf(8 * 3600),
                repeatUnit = RepeatUnit.Weekly,
                daysOfWeek = 0,
            )
        rule.setContent {
            DosageTimingSection(
                draft = draft,
                onEdit = { transform -> draft = transform(draft) },
                onPickTime = {},
                locale = mondayStartOverride,
            )
        }
        // In Monday-start order, Monday is first and Sunday is last, while DoseSchedule bit 0
        // remains Sunday and bit 1 remains Monday.
        rule.onNodeWithContentDescription("Monday").performClick()
        rule.runOnIdle { assertEquals(1 shl 1, draft.daysOfWeek) }
        rule.onNodeWithContentDescription("Sunday").performClick()
        rule.runOnIdle { assertEquals((1 shl 1) or (1 shl 0), draft.daysOfWeek) }
        // First "S" button in Mon..Sun order is Saturday (bit 6), not Sunday (bit 0).
        rule.onAllNodesWithText("S")[0].performClick()
        rule.runOnIdle { assertEquals((1 shl 1) or (1 shl 0) or (1 shl 6), draft.daysOfWeek) }
    }
}
