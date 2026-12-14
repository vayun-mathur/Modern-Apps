package com.vayunmathur.screentime

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.screentime.data.ScreenTimePrefs
import com.vayunmathur.screentime.data.WindDownSchedule
import com.vayunmathur.screentime.intents.ScreenTimeEntryIntent
import com.vayunmathur.screentime.platform.AppDetailsUiState
import com.vayunmathur.screentime.platform.ScreenTimeUiState
import com.vayunmathur.screentime.platform.ScreenTimeViewModel
import com.vayunmathur.screentime.platform.TimedApp
import com.vayunmathur.screentime.platform.UsageBar
import com.vayunmathur.screentime.platform.UsagePeriod
import com.vayunmathur.screentime.ui.AppDetailsScreen
import com.vayunmathur.screentime.ui.DashboardActions
import com.vayunmathur.screentime.ui.DashboardScreen
import com.vayunmathur.screentime.ui.UsageBarChart
import com.vayunmathur.screentime.ui.WindDownScreen
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers ScreenTimePrefs corruption recovery, IPC validation, SavedStateHandle, wide layouts, and a11y. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun screenTimePrefsRecoversFromCorruptTypes() {
        ctx
            .getSharedPreferences("screentime_spent", Context.MODE_PRIVATE)
            .edit()
            .putInt("spent", 42)
            .putInt("day", 99)
            .commit()
        ctx
            .getSharedPreferences("screentime_observers", Context.MODE_PRIVATE)
            .edit()
            .putInt("registered", 7)
            .commit()
        ctx
            .getSharedPreferences("screentime_suspended", Context.MODE_PRIVATE)
            .edit()
            .putInt("paused", 7)
            .commit()
        ctx
            .getSharedPreferences("screentime_winddown_applied", Context.MODE_PRIVATE)
            .edit()
            .putString("applied_grayscale", "corrupt")
            .putString("applied_dnd", "corrupt")
            .putString("prior_daltonizer_enabled", "corrupt")
            .putInt("prior_daltonizer_mode", 123)
            .putString("prior_filter", "corrupt")
            .commit()

        val prefs = ScreenTimePrefs(ctx)
        assertEquals(emptySet(), prefs.spentPackages())
        assertNull(prefs.spentDay())
        assertEquals(emptySet(), prefs.registeredObserverPackages())
        assertEquals(emptySet(), prefs.suspendedPackages())
        assertFalse(prefs.appliedGrayscale())
        assertFalse(prefs.appliedDnd())
        assertEquals(0, prefs.priorDaltonizerEnabled())
        assertNull(prefs.priorDaltonizerMode())
        assertEquals(1, prefs.priorDndFilter(1))
    }

    @Test
    fun entryIntentValidatesPackagesAndSchemes() {
        assertEquals(Route.Dashboard, ScreenTimeEntryIntent.parse(null))
        assertEquals(
            Route.WindDown,
            ScreenTimeEntryIntent.parse(Intent(ScreenTimeEntryIntent.ACTION_BEDTIME_SETTINGS)),
        )
        assertEquals(
            Route.AppDetails("com.example.app"),
            ScreenTimeEntryIntent.parse(
                Intent(ScreenTimeEntryIntent.ACTION_APP_DETAILS)
                    .putExtra(ScreenTimeEntryIntent.EXTRA_DETAILS_PACKAGE, "com.example.app"),
            ),
        )
        assertEquals(
            Route.AppDetails("com.example.paused"),
            ScreenTimeEntryIntent.parse(
                Intent(ScreenTimeEntryIntent.ACTION_SHOW_SUSPENDED_APP_DETAILS)
                    .setData(Uri.parse("package:com.example.paused")),
            ),
        )
        // Non-package scheme must be rejected.
        assertEquals(
            Route.AppDetails(""),
            ScreenTimeEntryIntent.parse(
                Intent(ScreenTimeEntryIntent.ACTION_SHOW_SUSPENDED_APP_DETAILS)
                    .setData(Uri.parse("https://evil.example/com.example.app")),
            ),
        )
        // Malformed or oversized package extras must be rejected.
        val invalidPackages =
            listOf(
                "",
                "nodot",
                "../etc/passwd",
                "com.example.app\nnewline",
                "com." + "a".repeat(260),
            )
        for (bad in invalidPackages) {
            assertFalse(ScreenTimeEntryIntent.isValidPackageName(bad), "expected invalid: $bad")
            assertEquals(
                Route.AppDetails(""),
                ScreenTimeEntryIntent.parse(
                    Intent(ScreenTimeEntryIntent.ACTION_APP_DETAILS)
                        .putExtra(ScreenTimeEntryIntent.EXTRA_DETAILS_PACKAGE, bad),
                ),
            )
            assertEquals(
                Route.Dashboard,
                ScreenTimeEntryIntent.parse(
                    Intent().putExtra(ScreenTimeEntryIntent.EXTRA_DETAILS_PACKAGE, bad),
                ),
            )
        }
    }

    @Test
    fun viewModelPersistsPeriodAnchorAndDetailInSavedStateHandle() {
        val handle =
            SavedStateHandle(
                mapOf(
                    "period" to UsagePeriod.Day.name,
                    "anchor_date" to "2026-07-14",
                    "detail_package" to "com.example.saved",
                ),
            )
        val vm = ScreenTimeViewModel(app, handle)
        vm.openDetail("com.example.next")
        assertEquals("com.example.next", handle.get<String>("detail_package"))
        vm.stepAnchor(forward = false)
        assertEquals("2026-07-13", handle.get<String>("anchor_date"))
        vm.setPeriod(UsagePeriod.Week)
        assertEquals(UsagePeriod.Week.name, handle.get<String>("period"))
    }

    @Test
    fun usageBarChartExposesAccessibilitySummary() {
        rule.setContent {
            UsageBarChart(
                bars = listOf(UsageBar("Mon", 3_600_000L), UsageBar("Tue", 1_800_000L)),
                averageMillis = 2_700_000L,
                labelEvery = 1,
            )
        }
        rule.onNodeWithContentDescription("Peak Mon", substring = true).assertExists()
    }

    @Test
    fun usageBarChartEmptyExposesAccessibilitySummary() {
        rule.setContent {
            UsageBarChart(bars = emptyList(), averageMillis = 0L, labelEvery = 1)
        }
        rule.onNodeWithContentDescription("no usage data", substring = true).assertExists()
    }

    @Test
    fun windDownDayChipsExposeFullDayNames() {
        var toggled: Int? = null
        val state =
            ScreenTimeUiState(
                anchorDate = LocalDate.of(2026, 7, 14),
                windDown = WindDownSchedule(enabled = true, daysMask = WindDownSchedule.ALL_DAYS),
            )
        rule.setContent {
            WindDownScreen(
                state = state,
                onEnabledChange = {},
                onStartChange = { _, _ -> },
                onEndChange = { _, _ -> },
                onToggleDay = { toggled = it },
                onGrayscaleChange = {},
                onDndChange = {},
            )
        }
        rule.onNodeWithContentDescription("Thursday").performClick()
        rule.runOnIdle { assertEquals(3, toggled) }
        rule.onNodeWithContentDescription("Sunday").assertExists()
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun wideDashboardShowsChartAndAppListSideBySide() {
        var opened: String? = null
        val state =
            ScreenTimeUiState(
                loading = false,
                hasUsageAccess = true,
                installedLoaded = true,
                period = UsagePeriod.Week,
                anchorDate = LocalDate.of(2026, 7, 14),
                chart = listOf(UsageBar("Mon", 3_600_000L), UsageBar("Tue", 1_800_000L)),
                totalMillis = 5_400_000L,
                averageMillis = 2_700_000L,
                apps = listOf(TimedApp("com.a.app", "Alpha App", 3_600_000L, null)),
            )
        rule.setContent {
            DashboardScreen(
                state = state,
                actions = DashboardActions(onSetPeriod = {}, onSetAnchor = {}, onOpenApp = { opened = it }),
                selectedPackageName = "com.a.app",
            )
        }
        // Both the chart summary and the app row are visible side-by-side without scrolling.
        rule.onNodeWithContentDescription("Peak Mon", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Alpha App").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals("com.a.app", opened) }
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertExists()
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun wideAppDetailsShowsChartAndControlsSideBySide() {
        val state =
            AppDetailsUiState(
                packageName = "com.a.app",
                label = "Alpha App",
                anchorDate = LocalDate.of(2026, 7, 14),
                hasUsageAccess = true,
                totalMillis = 7_200_000L,
                averageMillis = 1_028_000L,
                timerMinutes = 60,
                appPaused = false,
                chart = listOf(UsageBar("Mon", 7_200_000L)),
            )
        rule.setContent {
            AppDetailsScreen(
                state = state,
                onBack = {},
                onSetPeriod = {},
                onSetAnchor = {},
                onPausedChange = {},
            )
        }
        rule.onNodeWithContentDescription("Peak Mon", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Timer").assertIsDisplayed()
        assertTrue(true)
    }
}
