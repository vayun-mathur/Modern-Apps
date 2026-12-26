package com.vayunmathur.screentime.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.screentime.data.ScreenTimeRules
import com.vayunmathur.screentime.data.WindDownSchedule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for Screen Time: Wind Down and the AppTimer picker.
 *
 * Wind Down is entered through its real Settings entry point
 * (`android.settings.BEDTIME_SETTINGS`, mapped by `ScreenTimeEntryIntent` to
 * `Route.WindDown`). The AppTimer picker is entered through `Route.AppDetails`
 * for a real deterministic launchable package on the device.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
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

    @Test
    fun windDown_opensViaBedtimeSettings_showsScheduleControls() {
        val device = ScreenTimeE2eHarness.device()
        val packageName = ScreenTimeE2eHarness.packageName()

        ScreenTimeE2eHarness.launchWindDown(device)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_ENABLE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_START)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_END)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun windDownEffectsRows_arePresentBelowSchedule() {
        val device = ScreenTimeE2eHarness.device()
        val packageName = ScreenTimeE2eHarness.packageName()

        ScreenTimeE2eHarness.launchWindDown(device)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.WINDDOWN_EFFECTS)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_GRAYSCALE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_DND)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun windDownStartTimePicker_opensAndCancelsBackToSchedule() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val packageName = context.packageName

        ScreenTimeE2eHarness.seedWindDown(context, WindDownSchedule(enabled = true))
        ScreenTimeE2eHarness.launchWindDown(device, context)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.WINDDOWN_START)

        // Material3 TimePicker dialog carries Save/Cancel actions.
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.SAVE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_TITLE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.WINDDOWN_START)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun appTimerPicker_pickThirtyMinutes_timerShowsOnAppDetails() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val packageName = context.packageName
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        ScreenTimeE2eHarness.launchAppDetails(device, context, fixturePkg)
        ScreenTimeE2eHarness.waitText(device, fixtureLabel)
        val timerRow = ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_TIMER)
        ScreenTimeE2eHarness.clickCenter(device, timerRow)

        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_NONE)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.TIMER_30_MIN)

        // Effect: dialog dismisses, details Timer row shows 30 min, and Room persists it.
        ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.CANCEL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_30_MIN)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.DETAILS_TIMER)
        ScreenTimeE2eHarness.waitUntil("timer persisted at 30 min") {
            runBlocking { ScreenTimeRules.get(context).timer(fixturePkg)?.dailyLimitMinutes == 30 }
        }
        assertEquals(packageName, device.currentPackageName)
    }
}
