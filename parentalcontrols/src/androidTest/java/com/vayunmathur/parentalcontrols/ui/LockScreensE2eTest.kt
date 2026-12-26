package com.vayunmathur.parentalcontrols.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.platform.LimitState
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for all five full-screen restriction lock activities and the [PinGateActivity]
 * parent-bonus approval flow.
 */
@RunWith(AndroidJUnit4::class)
class LockScreensE2eTest {

    @Before
    fun setUp() {
        ParentalControlsE2eHarness.grantAllRequestedPermissions()
        ParentalControlsE2eHarness.resetAppState()
        ParentPin.get(ParentalControlsE2eHarness.targetContext()).set(ParentalControlsE2eHarness.TEST_PIN)
    }

    @Test
    fun scheduleLockActivities_showReasonWithoutBonusAndDismissOnOk() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val targetApp = ParentalControlsE2eHarness.firstSupervisableApp(context)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        val cases =
            listOf(
                Triple(
                    BedtimeLockActivity::class.java,
                    ParentalControlsE2eHarness.LOCK_BEDTIME_TITLE,
                    ParentalControlsE2eHarness.LOCK_BEDTIME_HINT,
                ),
                Triple(
                    DowntimeLockActivity::class.java,
                    ParentalControlsE2eHarness.LOCK_DOWNTIME_TITLE,
                    ParentalControlsE2eHarness.LOCK_DOWNTIME_HINT,
                ),
                Triple(
                    SchoolTimeLockActivity::class.java,
                    ParentalControlsE2eHarness.LOCK_SCHOOL_TITLE,
                    ParentalControlsE2eHarness.LOCK_SCHOOL_HINT,
                ),
            )

        for ((activityClass, expectedTitle, expectedHint) in cases) {
            ParentalControlsE2eHarness.launchLockActivity(
                context = context,
                activityClass = activityClass,
                blockedPackage = targetApp?.first,
            )
            ParentalControlsE2eHarness.waitText(device, expectedTitle)
            ParentalControlsE2eHarness.waitText(device, expectedHint)
            if (targetApp != null) {
                ParentalControlsE2eHarness.waitText(device, targetApp.second)
            }
            ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.LOCK_ASK_PARENT)
            ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.LOCK_OK)
            ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        }
    }

    @Test
    fun dailyLimitLockActivity_bonusFlowRejectsWrongPinSupportsCancelAndGrantsOnVerify() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        ParentalControlsE2eHarness.launchLockActivity(context, DailyLimitLockActivity::class.java)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.LOCK_DAILY_TITLE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.LOCK_DAILY_HINT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.LOCK_ASK_PARENT)

        // Ask parent -> wrong PIN rejected -> Cancel returns to lock screen without dismissing it.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.LOCK_ASK_PARENT)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.fillField(device, 0, ParentalControlsE2eHarness.WRONG_PIN)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.PIN_UNLOCK)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_WRONG)

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.LOCK_DAILY_TITLE)

        // Ask parent -> valid PIN grants 15-min bonus and dismisses the lock activity.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.LOCK_ASK_PARENT)
        ParentalControlsE2eHarness.unlockPinGate(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.LOCK_DAILY_TITLE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
    }

    @Test
    fun appLimitLockActivity_bonusPinVerifyClearsReachedMarkAndDismisses() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val targetApp = ParentalControlsE2eHarness.firstSupervisableApp(context)
        val blockedPkg = targetApp?.first ?: "com.example.blocked"
        val limitState = LimitState(context)
        limitState.markReached(blockedPkg)
        assertTrue(limitState.hasReached(blockedPkg))

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        ParentalControlsE2eHarness.launchLockActivity(
            context = context,
            activityClass = AppLimitLockActivity::class.java,
            blockedPackage = blockedPkg,
        )
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.LOCK_APPLIMIT_TITLE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.LOCK_APPLIMIT_HINT)
        if (targetApp != null) {
            ParentalControlsE2eHarness.waitText(device, targetApp.second)
        }

        // Valid parent PIN grants bonus, clears LimitState spent mark, and finishes the lock screen.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.LOCK_ASK_PARENT)
        ParentalControlsE2eHarness.unlockPinGate(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitGone(device, ParentalControlsE2eHarness.LOCK_APPLIMIT_TITLE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.waitUntil("per-app bonus grant clears spent mark") {
            !limitState.hasReached(blockedPkg)
        }
    }
}
