package com.vayunmathur.parentalcontrols.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.data.SupervisionRules
import com.vayunmathur.parentalcontrols.domain.TimeWindow
import com.vayunmathur.parentalcontrols.platform.SupervisionAvailability
import com.vayunmathur.parentalcontrols.platform.WebContentFilters
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full user-action and persistence E2E for every rule editor in Parental Controls:
 * Daily limit, App limits, Bedtime, Downtime, School time, and Web content filters.
 *
 * Asserts disabled-state guards, dialog Cancel & Confirm paths, day-chip and per-app toggles,
 * dashboard summary updates, honest unprivileged copy, and persistence across full relaunches.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Before
    fun setUp() {
        ParentalControlsE2eHarness.grantAllRequestedPermissions()
        ParentalControlsE2eHarness.resetAppState()
        ParentPin.get(ParentalControlsE2eHarness.targetContext()).set(ParentalControlsE2eHarness.TEST_PIN)
    }

    @Test
    fun dailyLimit_dialogCancelConfirmAndClear_persistsAcrossRelaunch() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.DAILY_LIMIT_ROW,
            ParentalControlsE2eHarness.DAILY_BUDGET,
        )
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.NO_LIMIT)

        // Dialog Cancel leaves budget unchanged.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.DAILY_BUDGET)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.NO_LIMIT)

        // Dialog Confirm ("2 h") updates screen, DB, and Dashboard summary.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.DAILY_BUDGET)
        ParentalControlsE2eHarness.clickInDialog(device, "2 h")
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, "2 h")
        ParentalControlsE2eHarness.waitUntil("dailyLimit == 120") {
            runBlocking { SupervisionRules.get(context).dailyLimitNow() == 120 }
        }

        device.pressBack()
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, "2 h")

        // Persists across full relaunch, then clear back to No limit.
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, "2 h")
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.DAILY_LIMIT_ROW,
            ParentalControlsE2eHarness.DAILY_BUDGET,
        )
        ParentalControlsE2eHarness.waitText(device, "2 h")

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.DAILY_BUDGET)
        ParentalControlsE2eHarness.clickInDialog(device, ParentalControlsE2eHarness.NO_LIMIT)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.NO_LIMIT)
        ParentalControlsE2eHarness.waitUntil("dailyLimit cleared") {
            runBlocking { SupervisionRules.get(context).dailyLimitNow() == null }
        }

        device.pressBack()
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.SUMMARY_NOT_SET)
    }

    @Test
    fun appLimits_dialogCancelConfirmAndClear_persistsAcrossRelaunch() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val targetApp = ParentalControlsE2eHarness.firstSupervisableApp(context)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.APP_LIMITS_ROW,
            ParentalControlsE2eHarness.APP_LIMITS_ROW,
        )

        if (targetApp == null) {
            ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.APPS_EMPTY)
            return
        }

        val (pkg, label) = targetApp
        ParentalControlsE2eHarness.scrollToText(device, label)

        // Dialog Cancel leaves app uncapped.
        ParentalControlsE2eHarness.clickText(device, label)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.CANCEL)
        assertEquals(null, runBlocking { SupervisionRules.get(context).rule(pkg)?.dailyLimitMinutes })

        // Dialog Confirm ("30 min") saves cap and updates Dashboard summary.
        ParentalControlsE2eHarness.clickText(device, label)
        ParentalControlsE2eHarness.clickInDialog(device, "30 min")
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, "30 min")
        ParentalControlsE2eHarness.waitUntil("app limit == 30") {
            runBlocking { SupervisionRules.get(context).rule(pkg)?.dailyLimitMinutes == 30 }
        }

        device.pressBack()
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.SUMMARY_APP_LIMITS_SET)

        // Persists across full relaunch, then clear back to No limit.
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.SUMMARY_APP_LIMITS_SET)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.APP_LIMITS_ROW,
            ParentalControlsE2eHarness.APP_LIMITS_ROW,
        )
        ParentalControlsE2eHarness.scrollToText(device, label)
        ParentalControlsE2eHarness.waitText(device, "30 min")

        ParentalControlsE2eHarness.clickText(device, label)
        ParentalControlsE2eHarness.clickInDialog(device, ParentalControlsE2eHarness.NO_LIMIT)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitUntil("app rule deleted") {
            runBlocking { SupervisionRules.get(context).rule(pkg) == null }
        }

        device.pressBack()
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.SUMMARY_NO_APP_LIMITS)
    }

    @Test
    fun bedtime_disabledGuard_timePickersCancelAndSave_daysAndAppPersist() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val targetApp = ParentalControlsE2eHarness.firstSupervisableApp(context)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.BEDTIME_ROW,
            ParentalControlsE2eHarness.BEDTIME_ENABLE,
        )

        // Disabled by default: default window 21:00-07:00 shown, Starts at tap does not open dialog.
        assertFalse(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.BEDTIME_ENABLE))
        ParentalControlsE2eHarness.waitText(device, "21:00")
        ParentalControlsE2eHarness.waitText(device, "07:00")
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.STARTS_AT)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.SAVE)

        // Enable bedtime schedule.
        ParentalControlsE2eHarness.ensureSwitchState(device, ParentalControlsE2eHarness.BEDTIME_ENABLE, true)

        // Starts at picker: Cancel then Save.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.STARTS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.STARTS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        // Ends at picker: Cancel then Save.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.ENDS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.ENDS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        // Toggle Monday day chip OFF (bit 0 cleared).
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.DAYS)
        ParentalControlsE2eHarness.clickDesc(device, "Monday")
        ParentalControlsE2eHarness.waitUntil("Monday toggled off in BedtimeSchedule") {
            runBlocking { !SupervisionRules.get(context).scheduleNow().isDaySet(0) }
        }

        // Toggle first supervisable app bedtime block ON (when available).
        if (targetApp != null) {
            val (pkg, label) = targetApp
            ParentalControlsE2eHarness.ensureSwitchState(device, label, true)
            ParentalControlsE2eHarness.waitUntil("app bedtime block persisted") {
                runBlocking { SupervisionRules.get(context).rule(pkg)?.blockedAtBedtime == true }
            }
        }

        // Dashboard shows active window summary and state persists across relaunch.
        device.pressBack()
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, "9:00 PM – 7:00 AM")

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, "9:00 PM – 7:00 AM")
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.BEDTIME_ROW,
            ParentalControlsE2eHarness.BEDTIME_ENABLE,
        )
        assertTrue(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.BEDTIME_ENABLE))
        assertFalse(runBlocking { SupervisionRules.get(context).scheduleNow().isDaySet(0) })

        // Disabling returns Dashboard summary to Off.
        ParentalControlsE2eHarness.ensureSwitchState(device, ParentalControlsE2eHarness.BEDTIME_ENABLE, false)
        device.pressBack()
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.assertTextAbsent(device, "9:00 PM – 7:00 AM")
    }

    @Test
    fun downtime_disabledGuard_timePickersCancelAndSave_daysAndAppPersist() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val targetApp = ParentalControlsE2eHarness.firstSupervisableApp(context)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.DOWNTIME_ROW,
            ParentalControlsE2eHarness.DOWNTIME_ENABLE,
        )

        assertFalse(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.DOWNTIME_ENABLE))
        ParentalControlsE2eHarness.waitText(device, "12:00")
        ParentalControlsE2eHarness.waitText(device, "14:00")
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.STARTS_AT)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.SAVE)

        ParentalControlsE2eHarness.ensureSwitchState(device, ParentalControlsE2eHarness.DOWNTIME_ENABLE, true)

        // Starts at & Ends at dialogs: Cancel and Save.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.STARTS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.ENDS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        // Toggle Tuesday chip OFF (bit 1).
        ParentalControlsE2eHarness.clickDesc(device, "Tuesday")
        ParentalControlsE2eHarness.waitUntil("Tuesday toggled off in DowntimeSchedule") {
            val maskAfter = runBlocking { SupervisionRules.get(context).downtimeNow().daysMask }
            ((maskAfter shr 1) and 1) == 0
        }

        // Toggle first supervisable approved app ON.
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.DOWNTIME_APPS)
        if (targetApp != null) {
            val (pkg, label) = targetApp
            ParentalControlsE2eHarness.ensureSwitchState(device, label, true)
            ParentalControlsE2eHarness.waitUntil("approved app persisted") {
                runBlocking { SupervisionRules.get(context).rule(pkg)?.allowedInDowntime == true }
            }
        }

        // Relaunch and confirm Dashboard summary + persisted state.
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, "12:00 PM – 2:00 PM")
    }

    @Test
    fun schoolTime_weekdayDefaults_timePickersCancelAndSave_daysAndAppPersist() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val targetApp = ParentalControlsE2eHarness.firstSupervisableApp(context)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.SCHOOL_TIME_ROW,
            ParentalControlsE2eHarness.SCHOOL_ENABLE,
        )

        assertFalse(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.SCHOOL_ENABLE))
        ParentalControlsE2eHarness.waitText(device, "08:00")
        ParentalControlsE2eHarness.waitText(device, "15:00")
        assertEquals(
            TimeWindow.WEEKDAYS,
            runBlocking { SupervisionRules.get(context).schoolTimeNow().daysMask },
        )

        ParentalControlsE2eHarness.ensureSwitchState(device, ParentalControlsE2eHarness.SCHOOL_ENABLE, true)

        // Starts at & Ends at dialogs: Cancel and Save.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.STARTS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.ENDS_AT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SAVE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.SAVE)

        // Toggle Saturday chip ON (bit 5).
        ParentalControlsE2eHarness.clickDesc(device, "Saturday")
        ParentalControlsE2eHarness.waitUntil("Saturday toggled on in SchoolTimeSchedule") {
            val maskAfter = runBlocking { SupervisionRules.get(context).schoolTimeNow().daysMask }
            ((maskAfter shr 5) and 1) == 1
        }

        // Toggle first supervisable learning app ON.
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.SCHOOL_APPS)
        if (targetApp != null) {
            val (pkg, label) = targetApp
            ParentalControlsE2eHarness.ensureSwitchState(device, label, true)
            ParentalControlsE2eHarness.waitUntil("learning app persisted") {
                runBlocking { SupervisionRules.get(context).rule(pkg)?.allowedInDowntime == true }
            }
        }

        // Relaunch and confirm Dashboard summary.
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.scrollToText(device, "8:00 AM – 3:00 PM")
    }

    @Test
    fun webFilters_honestEnforcementCopyAndToggle_persistsAcrossReentryAndRelaunch() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val expectedHonestCopy =
            if (SupervisionAvailability.isAvailable(context)) {
                ParentalControlsE2eHarness.WEB_FILTERS_NOT_ENFORCED
            } else {
                ParentalControlsE2eHarness.WEB_FILTERS_SUPERVISED_ONLY
            }

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.WEB_FILTERS_ROW,
            ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES,
        )

        ParentalControlsE2eHarness.waitText(device, expectedHonestCopy)
        assertFalse(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES))

        // Flip ON and verify both UI and backing preference.
        ParentalControlsE2eHarness.ensureSwitchState(device, ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES, true)
        assertTrue(WebContentFilters.isEnabled(context))

        // Back and re-enter preserves ON state.
        device.pressBack()
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.WEB_FILTERS_ROW,
            ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES,
        )
        assertTrue(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES))

        // Full relaunch preserves ON state, then toggle back OFF and verify persistence.
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.WEB_FILTERS_ROW,
            ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES,
        )
        assertTrue(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES))

        ParentalControlsE2eHarness.ensureSwitchState(device, ParentalControlsE2eHarness.FILTER_EXPLICIT_SITES, false)
        assertFalse(WebContentFilters.isEnabled(context))
        assertEquals(context.packageName, device.currentPackageName)
    }
}
