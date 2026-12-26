package com.vayunmathur.screentime.ui

import android.content.ComponentName
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.screentime.data.ScreenTimePrefs
import com.vayunmathur.screentime.data.ScreenTimeRules
import com.vayunmathur.screentime.data.WindDownSchedule
import com.vayunmathur.screentime.intents.ScreenTimeEntryIntent
import com.vayunmathur.screentime.platform.EnforcementSupport
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Expanded offline-reliable E2E suite covering all `:screentime` user actions and states:
 * - Usage-access permission gate (denied -> granted transition + Settings launch action)
 * - Dashboard weekly/daily views, date pager swipe, entry aliases, seeded rows, Limits tab
 * - AppDetails fallback, suspended-app `package:` URI entry, AppTimerPickerDialog Cancel/Confirm/Clear,
 *   and per-app Pause toggle persistence
 * - Wind Down (Bedtime settings): disabled gate, enable persistence, Start/End time picker dialogs
 *   Cancel & Save, weekday filter chips, Grayscale/Do Not Disturb effects, and Custom wind down
 * - FrictionActivity mindful nudge (`Continue`), spent timer (`Open anyway`), and `Take a break`
 */
@RunWith(AndroidJUnit4::class)
class ScreenTimeComprehensiveE2eTest {
    @Before
    fun setUp() {
        ScreenTimeE2eHarness.resetState()
        ScreenTimeE2eHarness.grantAllPermissions(grantUsageAccess = true)
    }

    @After
    fun tearDown() {
        ScreenTimeE2eHarness.resetState()
        ScreenTimeE2eHarness.setUsageAccess(true)
    }

    // -------------------------------------------------------------------------
    // 1. Usage-access permission gate & granted state
    // -------------------------------------------------------------------------

    @Test
    fun usageAccessDenied_showsPermissionGate_andGrantingTransitionsToDashboard() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        ScreenTimeE2eHarness.setUsageAccess(false)
        ScreenTimeE2eHarness.launchMain(device, context)

        if (ScreenTimeE2eHarness.canSelfGrantUsageAccess(context)) {
            // On MAOS with MANAGE_APP_OPS_MODES, UsageAccess.ensure self-grants honestly.
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
            assertEquals(pkg, device.currentPackageName)
            return
        }

        // Denied state renders the full NoAccessSection and hides the totals card.
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.NO_ACCESS_TITLE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.NO_ACCESS_HINT)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.NO_ACCESS_ACTION)
        ScreenTimeE2eHarness.assertNoText(device, ScreenTimeE2eHarness.STAT_TOTAL)

        // Grant usage access and relaunch -> transitions cleanly into granted dashboard.
        ScreenTimeE2eHarness.setUsageAccess(true)
        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        ScreenTimeE2eHarness.assertNoText(device, ScreenTimeE2eHarness.NO_ACCESS_TITLE)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun usageAccessGate_openUsageAccessAction_launchesSettingsOrShowsFallback() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        if (ScreenTimeE2eHarness.canSelfGrantUsageAccess(context)) {
            ScreenTimeE2eHarness.launchMain(device, context)
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
            return
        }

        ScreenTimeE2eHarness.setUsageAccess(false)
        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.NO_ACCESS_TITLE)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.NO_ACCESS_ACTION)

        // Either system Settings opened (package changed) or ExternalIntents showed the
        // unavailable snackbar without crashing.
        ScreenTimeE2eHarness.waitUntil("Settings launched or unavailable message shown") {
            device.currentPackageName != pkg ||
                device.findObject(By.text(ScreenTimeE2eHarness.NO_ACCESS_UNAVAILABLE)) != null
        }

        // Restore granted state and verify clean return to Screen Time.
        ScreenTimeE2eHarness.setUsageAccess(true)
        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        assertEquals(pkg, device.currentPackageName)
    }

    // -------------------------------------------------------------------------
    // 2. Dashboard, Weekly & Daily views, Date Pager, Aliases & Limits tab
    // -------------------------------------------------------------------------

    @Test
    fun dashboard_aliasesAndGrantedState_renderChartAndEmptyOrUsageList() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        // Enter via Settings dashboard alias action.
        ScreenTimeE2eHarness.launchDashboardAlias(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.APP_NAME)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        ScreenTimeE2eHarness.waitDescContains(device, ScreenTimeE2eHarness.CHART_DESC_PREFIX)
        ScreenTimeE2eHarness.waitTextContains(device, ScreenTimeE2eHarness.WEEK_RANGE_SEP)

        // On a clean emulator with no usage yet, verify the empty-state hint as well.
        if (device.findObject(By.text(ScreenTimeE2eHarness.NO_USAGE_TITLE)) != null) {
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.NO_USAGE_HINT)
        }

        // On non-MAOS installs, LauncherAlias resolves via getLaunchIntentForPackage.
        if (!EnforcementSupport.limitsSupported(context)) {
            val launcherIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            assertNotNull("expected enabled LauncherAlias on non-MAOS install", launcherIntent)
            launcherIntent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launcherIntent)
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun mainActivity_singleTaskOnNewIntent_reroutesBetweenDashboardWindDownAndDetails() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        // Start on Dashboard.
        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)

        // Re-route live singleTask host to WindDown via onNewIntent (no CLEAR_TASK).
        val windDownIntent =
            Intent(ScreenTimeEntryIntent.ACTION_BEDTIME_SETTINGS)
                .setComponent(ComponentName(pkg, ScreenTimeE2eHarness.MAIN_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(windDownIntent)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)

        // Re-route live host to AppDetails via onNewIntent.
        val detailsIntent =
            Intent(ScreenTimeEntryIntent.ACTION_APP_DETAILS)
                .setComponent(ComponentName(pkg, ScreenTimeE2eHarness.MAIN_ACTIVITY))
                .putExtra(ScreenTimeEntryIntent.EXTRA_DETAILS_PACKAGE, fixturePkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(detailsIntent)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)

        // Re-route live host back to Dashboard via ACTION_DASHBOARD.
        val dashIntent =
            Intent(ScreenTimeEntryIntent.ACTION_DASHBOARD)
                .setComponent(ComponentName(pkg, ScreenTimeE2eHarness.MAIN_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(dashIntent)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun dashboard_periodToggleAndDatePagerSwipe_updatesWeekAndDayRanges() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)

        // Week view horizontal pager: swipe right to previous week, then left back to current week.
        val currentWeekLabel =
            ScreenTimeE2eHarness.readTextContains(device, ScreenTimeE2eHarness.WEEK_RANGE_SEP)
        ScreenTimeE2eHarness.swipeUsageCard(device, toPreviousPage = true)
        var previousWeekLabel: String? = null
        ScreenTimeE2eHarness.waitUntil("week range label moved to previous week") {
            val labels =
                ScreenTimeE2eHarness.visibleTextsContains(device, ScreenTimeE2eHarness.WEEK_RANGE_SEP)
            val settled = labels.firstOrNull { it != currentWeekLabel }
            if (settled != null && labels.all { it == settled }) {
                previousWeekLabel = settled
                true
            } else {
                false
            }
        }
        assertNotEquals(currentWeekLabel, previousWeekLabel)

        ScreenTimeE2eHarness.swipeUsageCard(device, toPreviousPage = false)
        ScreenTimeE2eHarness.waitText(device, currentWeekLabel)

        // Switch to Day view -> Today eyebrow appears; swipe right to yesterday -> Today disappears.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_DAY)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_HOURLY_AVERAGE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.RANGE_TODAY)

        ScreenTimeE2eHarness.swipeUsageCard(device, toPreviousPage = true)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.RANGE_TODAY)

        ScreenTimeE2eHarness.swipeUsageCard(device, toPreviousPage = false)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.RANGE_TODAY)

        // Switch back to Week view.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_WEEK)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun dashboard_seededTimerAndPausedRow_showsBadgesAndNavigatesToDetailsAndBack() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        ScreenTimeE2eHarness.seedTimer(context, fixturePkg, 60)
        ScreenTimeE2eHarness.seedPaused(context, listOf(fixturePkg))
        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)

        val row = ScreenTimeE2eHarness.scrollToText(device, fixtureLabel)
        ScreenTimeE2eHarness.waitTextContains(device, ScreenTimeE2eHarness.APP_PAUSED)
        ScreenTimeE2eHarness.waitTextContains(device, "Timer: ${ScreenTimeE2eHarness.TIMER_1_H}")

        // Navigate to AppDetails and verify seeded state.
        ScreenTimeE2eHarness.clickCenter(device, row)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_TIMER)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_1_H)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_PAUSE_APP)
        val pausedChecked = ScreenTimeE2eHarness.findRowSwitchChecked(device, ScreenTimeE2eHarness.DETAILS_PAUSE_APP)
        if (pausedChecked != null) {
            assertTrue("expected Pause switch checked for seeded paused app", pausedChecked)
        }

        // Navigate back to Dashboard (scroll position may be below UsageCard when other apps have usage).
        device.pressBack()
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.APP_NAME)
        ScreenTimeE2eHarness.scrollUpToText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun limitsTab_matchesDeviceEnforcementCapability() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)

        if (!EnforcementSupport.limitsSupported(context)) {
            // Honest non-MAOS gating: Limits tab is hidden when SUSPEND_APPS/OBSERVE_APP_USAGE are absent.
            ScreenTimeE2eHarness.assertNoText(device, ScreenTimeE2eHarness.PERIOD_LIMITS)
            assertEquals(pkg, device.currentPackageName)
            return
        }

        // MAOS path: open Limits tab, verify copy, open picker, cancel, pick, and return to Week.
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_LIMITS)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.LIMITS_TITLE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.LIMITS_HINT)

        val row = ScreenTimeE2eHarness.scrollToText(device, fixtureLabel)
        ScreenTimeE2eHarness.clickCenter(device, row)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_NONE)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.CANCEL)

        ScreenTimeE2eHarness.clickCenter(device, ScreenTimeE2eHarness.scrollToText(device, fixtureLabel))
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.TIMER_30_MIN)
        ScreenTimeE2eHarness.waitUntil("Limits tab persisted 30 min timer") {
            runBlocking { ScreenTimeRules.get(context).timer(fixturePkg)?.dailyLimitMinutes == 30 }
        }

        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_WEEK)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        assertEquals(pkg, device.currentPackageName)
    }

    // -------------------------------------------------------------------------
    // 3. AppDetails, AppTimerPickerDialog (Cancel & Confirm & Clear), Pause
    // -------------------------------------------------------------------------

    @Test
    fun appDetails_missingOrInvalidPackage_showsEmptyFallbackAndBackReturnsToDashboard() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        // Missing package extra.
        ScreenTimeE2eHarness.launchAppDetails(device, context, targetPackage = null)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.DETAILS_TITLE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.DETAILS_NO_APP)

        // Malformed package name rejected by ScreenTimeEntryIntent.
        ScreenTimeE2eHarness.launchAppDetails(device, context, targetPackage = "not a valid pkg!")
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.DETAILS_NO_APP)

        // Back pops to Dashboard.
        device.pressBack()
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun appTimerPickerDialog_cancelPreservesTimer_confirmPersistsAndClearRemoves() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        ScreenTimeE2eHarness.seedTimer(context, fixturePkg, 45)
        ScreenTimeE2eHarness.launchAppDetails(device, context, fixturePkg)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)
        val timerRow = ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_TIMER)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_45_MIN)

        // Open dialog and Cancel -> existing 45 min timer stays intact.
        ScreenTimeE2eHarness.clickCenter(device, timerRow)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_NONE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_15_MIN)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_30_MIN)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_45_MIN)
        assertEquals(45, runBlocking { ScreenTimeRules.get(context).timer(fixturePkg)?.dailyLimitMinutes })

        // Open dialog and Confirm a new duration (1 h) -> updates UI & persists across relaunch.
        ScreenTimeE2eHarness.clickCenter(
            device,
            ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_TIMER),
        )
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.TIMER_1_H)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_1_H)
        ScreenTimeE2eHarness.waitUntil("timer updated to 60 min") {
            runBlocking { ScreenTimeRules.get(context).timer(fixturePkg)?.dailyLimitMinutes == 60 }
        }

        ScreenTimeE2eHarness.launchAppDetails(device, context, fixturePkg)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_TIMER)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_1_H)

        // Open dialog and select "No timer" -> clears timer in UI & Room.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.DETAILS_TIMER)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.TIMER_NONE)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_NONE)
        ScreenTimeE2eHarness.waitUntil("timer cleared from Room") {
            runBlocking { ScreenTimeRules.get(context).timer(fixturePkg) == null }
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun appDetails_pauseToggle_persistsAcrossRelaunchAndReflectsOnDashboard() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        // Seed a timer so the app remains listed on the dashboard at 0 ms usage.
        ScreenTimeE2eHarness.seedTimer(context, fixturePkg, 30)
        ScreenTimeE2eHarness.launchAppDetails(device, context, fixturePkg)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)

        val pauseRow = ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_PAUSE_APP)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.DETAILS_PAUSE_APP_HINT)
        ScreenTimeE2eHarness.clickCenter(device, pauseRow)

        ScreenTimeE2eHarness.waitUntil("package added to paused set") {
            runBlocking { fixturePkg in ScreenTimeRules.get(context).pausedNow().pausedPackages }
        }

        // Relaunch Dashboard -> paused status badge persists on the app row.
        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.scrollToText(device, fixtureLabel)
        ScreenTimeE2eHarness.waitTextContains(device, ScreenTimeE2eHarness.APP_PAUSED)

        // Open details again and unpause -> clears from Room.
        ScreenTimeE2eHarness.launchAppDetails(device, context, fixturePkg)
        val unpauseRow = ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_PAUSE_APP)
        ScreenTimeE2eHarness.clickCenter(device, unpauseRow)
        ScreenTimeE2eHarness.waitUntil("package removed from paused set") {
            runBlocking { fixturePkg !in ScreenTimeRules.get(context).pausedNow().pausedPackages }
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun appDetails_suspendedAppUriEntryAndPeriodToggle_worksEndToEnd() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        ScreenTimeE2eHarness.launchSuspendedAppDetails(device, context, fixturePkg)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_TIMER)

        // Switch period inside AppDetailsScreen between Day and Week.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_DAY)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.RANGE_TODAY)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_WEEK)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.RANGE_TODAY)
        assertEquals(pkg, device.currentPackageName)
    }

    // -------------------------------------------------------------------------
    // 4. Wind Down (Bedtime Settings): schedule, time pickers, days, effects, custom
    // -------------------------------------------------------------------------

    @Test
    fun windDown_disabledControlsGated_andEnablePersistsAcrossRelaunch() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_ENABLE_HINT)
        ScreenTimeE2eHarness.waitText(device, "22:00")
        ScreenTimeE2eHarness.waitText(device, "07:00")

        // Disabled Starts at row must not open the time picker dialog.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_START)
        ScreenTimeE2eHarness.assertNoText(device, ScreenTimeE2eHarness.SAVE)

        // Enable Wind Down -> persists in Room and survives relaunch.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_ENABLE)
        ScreenTimeE2eHarness.waitUntil("windDown enabled in Room") {
            runBlocking { ScreenTimeRules.get(context).windDownNow().enabled }
        }

        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        val checked = ScreenTimeE2eHarness.findRowSwitchChecked(device, ScreenTimeE2eHarness.WINDDOWN_ENABLE)
        if (checked != null) {
            assertTrue("expected Use wind-down switch to persist checked", checked)
        }
        assertTrue(runBlocking { ScreenTimeRules.get(context).windDownNow().enabled })
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun windDown_startAndEndTimePickers_cancelAndSavePersist() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        ScreenTimeE2eHarness.seedWindDown(
            context,
            WindDownSchedule(
                enabled = true,
                startMinute = 22 * 60,
                endMinute = 7 * 60,
            ),
        )
        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, "22:00")
        ScreenTimeE2eHarness.waitText(device, "07:00")

        // Start picker Cancel: mutate AM/PM if in 12h clock, then Cancel -> stays 22:00.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_START)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.clickTextIfPresent(device, "AM")
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.waitText(device, "22:00")
        assertEquals(22 * 60, runBlocking { ScreenTimeRules.get(context).windDownNow().startMinute })

        // Start picker Save: flip to AM in 12h mode (22:00 -> 10:00) and Save.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_START)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.SAVE)
        val flippedStartToAm = ScreenTimeE2eHarness.clickTextIfPresent(device, "AM")
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.SAVE)
        val expectedStartMinute = if (flippedStartToAm) 10 * 60 else 22 * 60
        val expectedStartText = if (flippedStartToAm) "10:00" else "22:00"
        ScreenTimeE2eHarness.waitText(device, expectedStartText)
        ScreenTimeE2eHarness.waitUntil("startMinute persisted as $expectedStartMinute") {
            runBlocking { ScreenTimeRules.get(context).windDownNow().startMinute == expectedStartMinute }
        }

        // End picker Cancel: mutate PM if in 12h clock, then Cancel -> stays 07:00.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_END)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.clickTextIfPresent(device, "PM")
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.waitText(device, "07:00")
        assertEquals(7 * 60, runBlocking { ScreenTimeRules.get(context).windDownNow().endMinute })

        // End picker Save: flip to PM in 12h mode (07:00 -> 19:00) and Save.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_END)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.SAVE)
        val flippedEndToPm = ScreenTimeE2eHarness.clickTextIfPresent(device, "PM")
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.SAVE)
        val expectedEndMinute = if (flippedEndToPm) 19 * 60 else 7 * 60
        val expectedEndText = if (flippedEndToPm) "19:00" else "07:00"
        ScreenTimeE2eHarness.waitText(device, expectedEndText)
        ScreenTimeE2eHarness.waitUntil("endMinute persisted as $expectedEndMinute") {
            runBlocking { ScreenTimeRules.get(context).windDownNow().endMinute == expectedEndMinute }
        }

        // Relaunch Wind Down -> saved schedule values persist.
        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, expectedStartText)
        ScreenTimeE2eHarness.waitText(device, expectedEndText)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun windDown_weekdayChipsAndEffectsToggles_persistAcrossRelaunch() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName

        ScreenTimeE2eHarness.seedWindDown(
            context,
            WindDownSchedule(
                enabled = true,
                daysMask = WindDownSchedule.ALL_DAYS,
                grayscale = true,
                doNotDisturb = true,
            ),
        )
        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)

        // Toggle Monday (bit 0) and Friday (bit 4) FilterChips off via accessibility descriptions.
        ScreenTimeE2eHarness.clickDesc(device, "Monday")
        ScreenTimeE2eHarness.waitUntil("Monday bit cleared in daysMask") {
            val mask = runBlocking { ScreenTimeRules.get(context).windDownNow().daysMask }
            (mask and (1 shl 0)) == 0
        }
        ScreenTimeE2eHarness.clickDesc(device, "Friday")
        ScreenTimeE2eHarness.waitUntil("Friday bit cleared in daysMask") {
            val mask = runBlocking { ScreenTimeRules.get(context).windDownNow().daysMask }
            (mask and (1 shl 4)) == 0
        }

        // Scroll to Effects section and verify Grayscale capability gating + Do Not Disturb toggle.
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.WINDDOWN_EFFECTS)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_GRAYSCALE)
        if (EnforcementSupport.grayscaleSupported(context)) {
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_GRAYSCALE_HINT)
            ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_GRAYSCALE)
            ScreenTimeE2eHarness.waitUntil("grayscale toggled off") {
                runBlocking { !ScreenTimeRules.get(context).windDownNow().grayscale }
            }
        } else {
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_GRAYSCALE_UNAVAILABLE)
            ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_GRAYSCALE)
            assertTrue(
                "disabled grayscale row must not mutate Room on non-MAOS",
                runBlocking { ScreenTimeRules.get(context).windDownNow().grayscale },
            )
        }

        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.WINDDOWN_DND)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_DND_HINT)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_DND)
        ScreenTimeE2eHarness.waitUntil("doNotDisturb toggled off") {
            runBlocking { !ScreenTimeRules.get(context).windDownNow().doNotDisturb }
        }

        // Relaunch and confirm persistence, then toggle Monday back on.
        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        val persisted = runBlocking { ScreenTimeRules.get(context).windDownNow() }
        assertEquals(0, persisted.daysMask and (1 shl 0))
        assertEquals(0, persisted.daysMask and (1 shl 4))
        assertFalse(persisted.doNotDisturb)

        ScreenTimeE2eHarness.clickDesc(device, "Monday")
        ScreenTimeE2eHarness.waitUntil("Monday bit restored in daysMask") {
            val mask = runBlocking { ScreenTimeRules.get(context).windDownNow().daysMask }
            (mask and (1 shl 0)) != 0
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun windDown_customManualWindDown_startPersistsAndEndNowClears() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val pkg = context.packageName
        val prefs = ScreenTimePrefs(context)

        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.WINDDOWN_CUSTOM)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.WINDDOWN_FOR_2_H)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_FOR_30_MIN)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_FOR_1_H)

        // Start a 30-minute manual wind-down.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_FOR_30_MIN)
        ScreenTimeE2eHarness.waitTextContains(device, ScreenTimeE2eHarness.WINDDOWN_ACTIVE_UNTIL_PREFIX)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_END_NOW)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.WINDDOWN_FOR_30_MIN)
        ScreenTimeE2eHarness.waitUntil("manualWindDownUntil stored in prefs") {
            prefs.manualWindDownUntil() > System.currentTimeMillis()
        }

        // Relaunch Wind Down -> active manual wind-down persists.
        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.WINDDOWN_END_NOW)
        ScreenTimeE2eHarness.waitTextContains(device, ScreenTimeE2eHarness.WINDDOWN_ACTIVE_UNTIL_PREFIX)

        // Tap "End now" -> clears manual wind-down and restores duration choices.
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_END_NOW)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.WINDDOWN_END_NOW)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_FOR_30_MIN)
        ScreenTimeE2eHarness.waitUntil("manualWindDownUntil cleared in prefs") {
            prefs.manualWindDownUntil() == 0L
        }
        assertEquals(pkg, device.currentPackageName)
    }

    // -------------------------------------------------------------------------
    // 5. FrictionActivity (focus nudge & spent-timer sheet)
    // -------------------------------------------------------------------------

    @Test
    fun frictionActivity_nudgeContinue_spentOpenAnyway_andTakeABreak() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        // Keep MainActivity in the background task so finishing FrictionActivity lands cleanly.
        ScreenTimeE2eHarness.launchMain(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)

        // 1) Mindful nudge mode: Continue dismisses without marking package spent.
        ScreenTimeE2eHarness.launchFriction(device, context, fixturePkg, nudge = true)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.FRICTION_NUDGE_TITLE)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.FRICTION_NUDGE_HINT)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.FRICTION_BREAK)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.FRICTION_CONTINUE)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.FRICTION_NUDGE_TITLE)
        assertFalse(ScreenTimeE2eHarness.isSpent(context, fixturePkg))

        // 2) Spent-timer mode: Open anyway dismisses cleanly.
        ScreenTimeE2eHarness.launchFriction(device, context, fixturePkg, nudge = false)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.FRICTION_SPENT_TITLE)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.FRICTION_SPENT_HINT)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.FRICTION_OPEN_ANYWAY)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.FRICTION_SPENT_TITLE)

        // 3) Take a break marks package spent and finishes the sheet.
        ScreenTimeE2eHarness.launchFriction(device, context, fixturePkg, nudge = true)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.FRICTION_NUDGE_TITLE)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.FRICTION_BREAK)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.FRICTION_NUDGE_TITLE)
        ScreenTimeE2eHarness.waitUntil("Take a break marked package spent") {
            ScreenTimeE2eHarness.isSpent(context, fixturePkg)
        }
        assertTrue(device.wait(Until.hasObject(By.pkg(context.packageName)), ScreenTimeE2eHarness.SHORT_TIMEOUT_MS))
    }
}
