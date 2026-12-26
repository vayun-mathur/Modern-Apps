package com.vayunmathur.parentalcontrols.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.parentalcontrols.MainActivity
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.data.ParentalControlsPrefs
import com.vayunmathur.parentalcontrols.intents.ParentalControlsIntentContract
import com.vayunmathur.parentalcontrols.platform.SupervisionMaster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based E2E for setup, PIN, role/intent routing, master switch, and
 * lifecycle re-challenge flows in Parental Controls.
 *
 * Covers:
 * - First-run PIN setup validation (short PIN, mismatch error, Cancel, Save)
 * - PIN gate validation (short PIN, wrong PIN, Cancel, 5-attempt brute-force lockout)
 * - PIN change through Manage your PIN (verifies old PIN rejected and new PIN accepted)
 * - Master switch ("Controls for this phone") PIN-gated Cancel & Confirm + persistence
 * - Direct host entry intents (`EXTRA_PIN_SETUP`, `ACTION_*` gated routes) & unprivileged `SetupActivity`
 * - Background pause/resume re-challenge revoking verification and dismissing open dialogs
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    @Before
    fun setUp() {
        ParentalControlsE2eHarness.grantAllRequestedPermissions()
        ParentalControlsE2eHarness.resetAppState()
    }

    @Test
    fun pinSetup_validationCancelAndSave_works() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.MANAGE_PIN_ROW)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_SETUP_TITLE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_SETUP_HINT)

        // Short PIN (<4 digits) keeps Save disabled.
        ParentalControlsE2eHarness.fillField(device, 0, "12")
        ParentalControlsE2eHarness.fillField(device, 1, "12")
        assertFalse(
            "Save must be disabled for a 2-digit PIN",
            ParentalControlsE2eHarness.isEffectivelyEnabled(device, ParentalControlsE2eHarness.SAVE),
        )

        // Mismatched PINs show error and keep Save disabled.
        ParentalControlsE2eHarness.fillField(device, 0, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.fillField(device, 1, ParentalControlsE2eHarness.WRONG_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_MISMATCH)
        assertFalse(
            "Save must be disabled when PINs do not match",
            ParentalControlsE2eHarness.isEffectivelyEnabled(device, ParentalControlsE2eHarness.SAVE),
        )

        // Cancel returns to Dashboard without storing a PIN.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertFalse("Cancel must not create a PIN", ParentPin.get(context).isSet())

        // Valid matching PIN saves and returns to Dashboard.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.MANAGE_PIN_ROW)
        ParentalControlsE2eHarness.createPinFromSetupScreen(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertTrue("PIN must be stored after Save", ParentPin.get(context).isSet())
    }

    @Test
    fun pinGate_shortEntryWrongPinCancelAndBruteForceLockout() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        ParentPin.get(context).set(ParentalControlsE2eHarness.TEST_PIN)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        // Open a gated destination -> lands on Parent PIN challenge, not the editor.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.DAILY_LIMIT_ROW)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_GATE_TITLE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.DAILY_BUDGET)

        // Short entry keeps Unlock disabled.
        ParentalControlsE2eHarness.fillField(device, 0, "12")
        assertFalse(
            "Unlock must stay disabled for <4 digits",
            ParentalControlsE2eHarness.isEffectivelyEnabled(device, ParentalControlsE2eHarness.PIN_UNLOCK),
        )

        // Wrong PIN is rejected with explicit error.
        ParentalControlsE2eHarness.fillField(device, 0, ParentalControlsE2eHarness.WRONG_PIN)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.PIN_UNLOCK)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_WRONG)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.DAILY_BUDGET)

        // Cancel leaves gate back to Dashboard without exposing editor.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        // Trigger 4 more wrong attempts (5 total = FREE_ATTEMPTS) to verify brute-force lockout.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.DAILY_LIMIT_ROW)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        val prefs = ParentalControlsPrefs.get(context)
        val wrongAttempts = listOf("1111", "2222", "3333", "4444")
        wrongAttempts.forEachIndexed { offset, attempt ->
            val expectedCount = offset + 2
            ParentalControlsE2eHarness.fillField(device, 0, attempt)
            ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.PIN_UNLOCK)
            ParentalControlsE2eHarness.waitUntil("failed attempt count >= $expectedCount") {
                prefs.pinFailedAttempts() >= expectedCount
            }
        }
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_LOCKED_OUT)
        assertTrue("ParentPin should report lockout after 5 failures", ParentPin.get(context).isLockedOut())
        assertFalse(
            "Unlock must be disabled during lockout",
            ParentalControlsE2eHarness.isEffectivelyEnabled(device, ParentalControlsE2eHarness.PIN_UNLOCK),
        )
    }

    @Test
    fun managePin_requiresCurrentPinAndReplacesVerifier() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        ParentPin.get(context).set(ParentalControlsE2eHarness.TEST_PIN)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        // With a PIN already set, Manage your PIN must challenge the existing PIN first.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.MANAGE_PIN_ROW)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.PIN_SETUP_TITLE)

        // Cancel returns to Dashboard without changing the PIN.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        // Unlock with old PIN -> reach Set parent PIN -> replace with ALT_PIN.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.MANAGE_PIN_ROW)
        ParentalControlsE2eHarness.unlockPinGate(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.createPinFromSetupScreen(device, ParentalControlsE2eHarness.ALT_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        // Old PIN must now fail; new PIN must unlock a gated editor.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.DAILY_LIMIT_ROW)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.fillField(device, 0, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.PIN_UNLOCK)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_WRONG)

        ParentalControlsE2eHarness.fillField(device, 0, ParentalControlsE2eHarness.ALT_PIN)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.PIN_UNLOCK)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.DAILY_BUDGET)
    }

    @Test
    fun masterSwitch_pinGatedCancelAndConfirm_persistsAcrossRelaunch() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertTrue(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE))

        // First-run toggle without PIN: setup -> PIN gate -> Cancel must drop pending toggle.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.createPinFromSetupScreen(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertTrue(
            "cancelling PIN gate must leave Controls for this phone ON",
            ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE),
        )
        assertTrue(SupervisionMaster.isEnabled(context))

        // With PIN set: toggle -> Cancel keeps ON.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertTrue(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE))

        // Confirm OFF -> persists across full relaunch.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.unlockPinGate(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertFalse(
            "master switch must flip OFF after PIN unlock",
            ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE),
        )
        assertFalse(SupervisionMaster.isEnabled(context))

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertFalse(
            "master switch OFF state must persist across relaunch",
            ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE),
        )

        // Confirm back ON -> persists across full relaunch.
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.unlockPinGate(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertTrue(ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE))
        assertTrue(SupervisionMaster.isEnabled(context))
    }

    @Test
    fun entryIntentsAndSetupActivity_enforceGateAndHonestFallback() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()

        // 1. Direct EXTRA_PIN_SETUP with no PIN -> lands on Set parent PIN; Cancel returns to Dashboard.
        ParentalControlsE2eHarness.launchMain(
            device = device,
            context = context,
            extras = { putExtra(ParentalControlsIntentContract.EXTRA_PIN_SETUP, true) },
        )
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_SETUP_TITLE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.CANCEL)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        // 2. SetupActivity (ACTION_INSTALL_SUPERVISION_APP) with no PIN -> launches PIN setup cleanly
        //    even when platform ENABLE_SUPERVISION is unavailable on an unprivileged device.
        ParentalControlsE2eHarness.launchSetupActivity(context)
        SystemClock.sleep(800L)
        if (device.currentPackageName != context.packageName) {
            // Platform Settings opened on an image that handles ENABLE_SUPERVISION: return to our task.
            device.pressBack()
            SystemClock.sleep(600L)
        }
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_SETUP_TITLE)
        assertEquals(context.packageName, device.currentPackageName)

        // 3. Direct ACTION_BEDTIME with no PIN -> starts at PinSetup -> PinGate -> BedtimeScreen.
        ParentalControlsE2eHarness.launchMain(
            device = device,
            context = context,
            action = MainActivity.ACTION_BEDTIME,
        )
        ParentalControlsE2eHarness.createPinFromSetupScreen(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.unlockPinGate(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.BEDTIME_ENABLE)

        // 4. Direct EXTRA_PIN_SETUP when PIN IS already set -> defence-in-depth opens PinGate, not PinSetup.
        ParentalControlsE2eHarness.launchMain(
            device = device,
            context = context,
            extras = { putExtra(ParentalControlsIntentContract.EXTRA_PIN_SETUP, true) },
        )
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.PIN_SETUP_TITLE)

        // 5. Direct ACTION_DAILY_LIMIT when PIN is set -> starts at PinGate -> unlocks DailyLimitScreen.
        ParentalControlsE2eHarness.launchMain(
            device = device,
            context = context,
            action = MainActivity.ACTION_DAILY_LIMIT,
        )
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.DAILY_BUDGET)
        ParentalControlsE2eHarness.unlockPinGate(device, ParentalControlsE2eHarness.TEST_PIN)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.DAILY_BUDGET)
    }

    @Test
    fun rechallenge_onPauseAndResume_dismissesDialogAndRePromptsPin() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        ParentPin.get(context).set(ParentalControlsE2eHarness.TEST_PIN)

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        // Unlock Daily limit and open its picker dialog route.
        ParentalControlsE2eHarness.openGatedScreen(
            device,
            ParentalControlsE2eHarness.DAILY_LIMIT_ROW,
            ParentalControlsE2eHarness.DAILY_BUDGET,
        )
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.DAILY_BUDGET)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CANCEL)

        // Pause MainActivity by starting an in-app lock activity on top, then dismiss it to resume MainActivity.
        ParentalControlsE2eHarness.launchLockActivity(context, BedtimeLockActivity::class.java)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.LOCK_BEDTIME_TITLE)
        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.LOCK_OK)

        // Returning to MainActivity must revoke verification, pop the picker dialog, and show Parent PIN.
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.PIN_CHALLENGE_HINT)
        ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.DAILY_BUDGET)
    }
}
