package com.vayunmathur.things.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.things.data.ThingsPrefs
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.Sex
import com.vayunmathur.things.platform.loadScaleProfile
import com.vayunmathur.things.platform.scaleResetPending
import com.vayunmathur.things.ui.ThingsE2eHarness.ADD_DEVICE
import com.vayunmathur.things.ui.ThingsE2eHarness.ATHLETE_MODE
import com.vayunmathur.things.ui.ThingsE2eHarness.BOTTLE_STATUS
import com.vayunmathur.things.ui.ThingsE2eHarness.CANCEL
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_BOTTLE
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_SCALE
import com.vayunmathur.things.ui.ThingsE2eHarness.FORGET_DEVICE
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_BOTTLE_ADDRESS
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_SCALE_ADDRESS
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_SCALE_AGE
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_SCALE_ATHLETE
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_SCALE_HEIGHT
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_SCALE_SEX
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_SCALE_USER_INDEX
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES_FOUND
import com.vayunmathur.things.ui.ThingsE2eHarness.PICKER_TITLE
import com.vayunmathur.things.ui.ThingsE2eHarness.RESET
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_PROFILE
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_RESET_MESSAGE
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_RESET_SCHEDULED
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_RESET_TITLE
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_RESET_USERS
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_TITLE
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_USER_UNREGISTERED
import com.vayunmathur.things.ui.ThingsE2eHarness.SEARCHING
import com.vayunmathur.things.ui.ThingsE2eHarness.SEX_FEMALE
import com.vayunmathur.things.ui.ThingsE2eHarness.SEX_MALE
import com.vayunmathur.things.ui.ThingsE2eHarness.SYNCS_TO_HEALTH_CONNECT
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage across all `:things` user actions and states:
 * - Devices scan & picker dismissal
 * - ScaleCard profile editing (Sex chips, Age/Height inputs, Athlete toggle) and persistence across relaunch
 * - ResetScaleConfirmDialog Cancel & Confirm paths (slot preservation vs reset scheduling + snackbar)
 * - Dual-device seeded Home state with independent Forget actions returning to empty state
 * - Corrupt ThingsPrefs recovery on launch
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Before
    fun setUp() {
        ThingsE2eHarness.resetState()
    }

    @After
    fun tearDown() {
        ThingsE2eHarness.resetState()
    }

    @Test
    fun devicesScan_openBottlePicker_showsPickerOrHonestNoDevices() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)
        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        ThingsE2eHarness.waitText(CONNECT_SCALE)
        ThingsE2eHarness.clickText(CONNECT_BOTTLE)
        ThingsE2eHarness.waitAny(PICKER_TITLE, SEARCHING, NO_DEVICES_FOUND)
        ThingsE2eHarness.device.pressBack()
        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun scaleCard_profileControlsEditAndPersistAcrossRelaunch() {
        ThingsE2eHarness.seedPairedScale(
            userSlot = 3,
            sex = Sex.Male,
            age = 30,
            height = "175",
            athlete = false,
        )
        ThingsE2eHarness.launchMainActivity(expectedHomeText = SCALE_TITLE)

        ThingsE2eHarness.waitText("Scale user 3 of 8")
        ThingsE2eHarness.waitText(SCALE_PROFILE)
        ThingsE2eHarness.waitText(SYNCS_TO_HEALTH_CONNECT)

        // Drive every ScaleCard profile control through the live UI.
        ThingsE2eHarness.clickText(SEX_FEMALE)
        ThingsE2eHarness.setEditFieldText(index = 0, value = "34")
        ThingsE2eHarness.setEditFieldText(index = 1, value = "181.5")
        ThingsE2eHarness.scrollToText(ATHLETE_MODE)
        ThingsE2eHarness.clickText(ATHLETE_MODE)

        val prefs = ThingsPrefs.open(ThingsE2eHarness.targetContext)
        assertEquals(Sex.Female, DeviceController.scaleSex.value)
        assertEquals(Sex.Female, ThingsPrefs.getSex(prefs, KEY_SCALE_SEX))
        assertEquals("34", DeviceController.scaleAge.value)
        assertEquals(34, ThingsPrefs.getIntOrNull(prefs, KEY_SCALE_AGE))
        assertEquals("181.5", DeviceController.scaleHeight.value)
        assertEquals("181.5", ThingsPrefs.getString(prefs, KEY_SCALE_HEIGHT))
        assertTrue(DeviceController.scaleAthlete.value)
        assertTrue(ThingsPrefs.getAthlete(prefs, KEY_SCALE_ATHLETE, false))

        // Relaunch MainActivity and verify the edited profile renders and persists intact.
        ThingsE2eHarness.launchMainActivity(expectedHomeText = SCALE_TITLE)
        ThingsE2eHarness.waitText("Scale user 3 of 8")
        ThingsE2eHarness.waitText("34")
        ThingsE2eHarness.waitText("181.5")

        // Flip Sex and Athlete back to confirm bidirectional persistence.
        ThingsE2eHarness.clickText(SEX_MALE)
        ThingsE2eHarness.scrollToText(ATHLETE_MODE)
        ThingsE2eHarness.clickText(ATHLETE_MODE)
        assertEquals(Sex.Male, ThingsPrefs.getSex(prefs, KEY_SCALE_SEX))
        assertFalse(ThingsPrefs.getAthlete(prefs, KEY_SCALE_ATHLETE, true))
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun resetScaleDialog_cancelPreservesSlot_confirmSchedulesResetAndClearsSlot() {
        ThingsE2eHarness.seedPairedScale(userSlot = 3)
        ThingsE2eHarness.launchMainActivity(expectedHomeText = SCALE_TITLE)
        ThingsE2eHarness.waitText("Scale user 3 of 8")

        // Open ResetScaleConfirmDialog and tap Cancel.
        ThingsE2eHarness.scrollToText(SCALE_RESET_USERS)
        ThingsE2eHarness.clickText(SCALE_RESET_USERS)
        ThingsE2eHarness.waitText(SCALE_RESET_TITLE)
        ThingsE2eHarness.waitText(SCALE_RESET_MESSAGE)
        ThingsE2eHarness.waitText(RESET)
        ThingsE2eHarness.waitText(CANCEL)

        ThingsE2eHarness.clickText(CANCEL)
        ThingsE2eHarness.waitTextGone(SCALE_RESET_TITLE)
        ThingsE2eHarness.waitText("Scale user 3 of 8")
        assertFalse(DeviceController.scaleResetPending())
        assertEquals(3, DeviceController.scaleUserSlot.value)

        // Re-open ResetScaleConfirmDialog and confirm Reset.
        ThingsE2eHarness.scrollToText(SCALE_RESET_USERS)
        ThingsE2eHarness.clickText(SCALE_RESET_USERS)
        ThingsE2eHarness.waitText(SCALE_RESET_TITLE)
        ThingsE2eHarness.clickText(RESET)

        ThingsE2eHarness.waitTextGone(SCALE_RESET_TITLE)
        ThingsE2eHarness.waitText(SCALE_USER_UNREGISTERED)
        ThingsE2eHarness.waitText(SCALE_RESET_SCHEDULED)
        assertTrue(DeviceController.scaleResetPending())
        assertNull(DeviceController.scaleUserSlot.value)
        val prefs = ThingsPrefs.open(ThingsE2eHarness.targetContext)
        assertNull(ThingsPrefs.getIntOrNull(prefs, KEY_SCALE_USER_INDEX))
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun bothDevicesPaired_forgetEachIndependently_returnsToEmptyState() {
        ThingsE2eHarness.seedPairedBottle(tempC = 20, tds = 50, batteryPct = 85, volumePct = 70)
        ThingsE2eHarness.seedPairedScale(userSlot = null)
        ThingsE2eHarness.launchMainActivity(expectedHomeText = BOTTLE_STATUS)

        ThingsE2eHarness.waitTextContains("85%")
        ThingsE2eHarness.waitTextContains("20°C")

        // Bottle card is rendered first; forgetting it keeps the Scale card intact.
        ThingsE2eHarness.clickText(FORGET_DEVICE)
        ThingsE2eHarness.waitTextGone(BOTTLE_STATUS)
        ThingsE2eHarness.waitText(SCALE_TITLE)
        ThingsE2eHarness.waitText(SCALE_USER_UNREGISTERED)

        val prefs = ThingsPrefs.open(ThingsE2eHarness.targetContext)
        assertFalse(DeviceController.bottlePaired.value)
        assertTrue(DeviceController.scalePaired.value)
        assertNull(ThingsPrefs.getString(prefs, KEY_BOTTLE_ADDRESS))

        // Forgetting the remaining Scale card returns Home to the empty state.
        ThingsE2eHarness.scrollToText(FORGET_DEVICE)
        ThingsE2eHarness.clickText(FORGET_DEVICE)
        ThingsE2eHarness.waitText(NO_DEVICES)
        assertFalse(DeviceController.scalePaired.value)
        assertNull(ThingsPrefs.getString(prefs, KEY_SCALE_ADDRESS))
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun corruptScalePreferences_recoverToDefaultsOnLaunch() {
        ThingsE2eHarness.seedPairedScale(userSlot = 2)
        val prefs = ThingsPrefs.open(ThingsE2eHarness.targetContext)
        prefs.edit()
            .putString(KEY_SCALE_SEX, "INVALID_ENUM")
            .putString(KEY_SCALE_ATHLETE, "not_a_boolean")
            .commit()
        ThingsE2eHarness.instrumentation.runOnMainSync { DeviceController.loadScaleProfile() }

        ThingsE2eHarness.launchMainActivity(expectedHomeText = SCALE_TITLE)
        ThingsE2eHarness.waitText("Scale user 2 of 8")
        assertEquals(Sex.Male, DeviceController.scaleSex.value)
        assertFalse(DeviceController.scaleAthlete.value)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }
}
