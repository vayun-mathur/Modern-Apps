package com.vayunmathur.things.ui

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.things.data.ThingsPrefs
import com.vayunmathur.things.platform.BleManager
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.DeviceController.LinkState
import com.vayunmathur.things.platform.DeviceService
import com.vayunmathur.things.platform.ScaleBleManager
import com.vayunmathur.things.platform.ScaleProfile
import com.vayunmathur.things.platform.Sex
import com.vayunmathur.things.platform.loadScaleProfile
import com.vayunmathur.things.platform.stopBottleScan
import com.vayunmathur.things.platform.stopScaleScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared instrumentation harness for `:things` E2E tests.
 *
 * Uses UiAutomator polling rather than compose-test (Compose's Espresso idle-sync reflects on
 * hidden InputManager APIs removed on current releases) and provides deterministic in-process
 * fixture seeding and full teardown across the process-scoped [DeviceController] singleton and
 * [ThingsPrefs] store.
 */
internal object ThingsE2eHarness {
    const val CONTENT_TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    private const val POLL_MS = 200L
    private const val CLICK_SETTLE_MS = 450L
    private const val SCROLL_SETTLE_MS = 350L
    private const val EDIT_TEXT_CLASS = "android.widget.EditText"

    // Deterministic fixture constants (no wall-clock or random values).
    const val TEST_BOTTLE_NAME = "MA-Bottle-Test"
    const val TEST_BOTTLE_ADDRESS = "AA:BB:CC:DD:EE:01"
    const val TEST_SCALE_NAME = "MA-Scale-Test"
    const val TEST_SCALE_ADDRESS = "AA:BB:CC:DD:EE:02"
    const val FIXED_BOTTLE_UPDATED_MILLIS = 1_700_000_000_000L

    // Exact UI strings from things/src/main/res/values/strings.xml and library/ui.
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val APP_NAME = "Things"
    const val BACK_DESC = "Back"
    const val NO_DEVICES = "No devices added"
    const val ADD_DEVICE = "Add device"
    const val CONNECT_BOTTLE = "Connect new water bottle"
    const val CONNECT_SCALE = "Connect new scale"
    const val PICKER_TITLE = "Select a device"
    const val SEARCHING = "Searching…"
    const val NO_DEVICES_FOUND = "No devices found"
    const val CANCEL = "Cancel"
    const val RESET = "Reset"
    const val FORGET_DEVICE = "Forget device"
    const val BOTTLE_STATUS = "Bottle status"
    const val WAITING_FOR_DATA = "Waiting for data…"
    const val LABEL_BATTERY = "Battery"
    const val LABEL_WATER_LEVEL = "Water level"
    const val LABEL_TEMPERATURE = "Temperature"
    const val LABEL_PURITY = "Purity"
    const val LAST_UPDATED_PREFIX = "Updated "
    const val SCALE_TITLE = "Body Scale"
    const val SCALE_PROFILE = "Profile"
    const val SEX_MALE = "Male"
    const val SEX_FEMALE = "Female"
    const val ATHLETE_MODE = "Athlete mode"
    const val SYNCS_TO_HEALTH_CONNECT = "Measurements sync to Health Connect"
    const val SCALE_USER_UNREGISTERED = "Not registered on scale"
    const val SCALE_RESET_USERS = "Reset scale users"
    const val SCALE_RESET_TITLE = "Reset scale users?"
    const val SCALE_RESET_MESSAGE = "Erases all 8 scale profiles. Health Connect data stays."
    const val SCALE_RESET_SCHEDULED = "Scale will reset on next connection"
    const val RATIONALE_TITLE = "Health Connect access"
    const val RATIONALE_BODY_SNIPPET = "Things runs entirely on-device with no account or cloud."
    const val RATIONALE_USAGE_SNIPPET = "Things writes hydration, weight, body fat"
    const val RATIONALE_DONE = "Done"

    // SharedPreferences keys owned by DeviceController / DeviceSessions.
    const val KEY_BOTTLE_ADDRESS = "bottle_address"
    const val KEY_BOTTLE_TEMP = "bottle_temp"
    const val KEY_BOTTLE_TDS = "bottle_tds"
    const val KEY_BOTTLE_BATTERY = "bottle_battery"
    const val KEY_BOTTLE_VOLUME = "bottle_volume"
    const val KEY_BOTTLE_CHARGING = "bottle_charging"
    const val KEY_BOTTLE_UPDATED = "bottle_updated"
    const val KEY_SCALE_ADDRESS = "scale_address"
    const val KEY_SCALE_USER_INDEX = "scale_user_index"
    const val KEY_SCALE_SEX = "scale_sex"
    const val KEY_SCALE_AGE = "scale_age"
    const val KEY_SCALE_HEIGHT = "scale_height"
    const val KEY_SCALE_ATHLETE = "scale_athlete"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName

    fun grantAllRequestedPermissions() {
        val uiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable on this API level.
            } catch (_: IOException) {
                // Shell pipe failed; downstream content assertions report any ungranted gate.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop absent on this release.
            } catch (_: IOException) {
                // Shell pipe failed; downstream content assertions report any ungranted gate.
            }
        }
    }

    /**
     * Resets both persisted [ThingsPrefs] and the process-scoped [DeviceController] Compose states
     * so every test starts and ends with a clean empty installation state.
     */
    fun resetState() {
        val context = targetContext.applicationContext
        DeviceService.stop(context)
        ThingsPrefs.open(context).edit().clear().commit()
        instrumentation.runOnMainSync {
            DeviceController.init(context)
            DeviceController.stopBottleScan()
            DeviceController.stopScaleScan()
            DeviceController.closeManagers()
            DeviceController.bottlePaired.value = false
            DeviceController.bottleLink.value = LinkState.Waiting
            DeviceController.connectionState.value = "Disconnected"
            DeviceController.scanning.value = false
            DeviceController.discoveredDevices.clear()
            DeviceController.waterTempC.value = null
            DeviceController.tds.value = null
            DeviceController.batteryPct.value = null
            DeviceController.charging.value = false
            DeviceController.bottleVolumePct.value = null
            DeviceController.bottleLastUpdated.value = null
            DeviceController.scalePaired.value = false
            DeviceController.scaleLink.value = LinkState.Waiting
            DeviceController.scaleConnectionState.value = "Disconnected"
            DeviceController.scaleScanning.value = false
            DeviceController.scaleDevices.clear()
            DeviceController.scaleUserSlot.value = null
            DeviceController.scaleRealtimeWeight.value = null
            DeviceController.scaleWeight.value = null
            DeviceController.scaleR50.value = null
            DeviceController.scaleR500.value = null
            DeviceController.scaleMetrics.value = null
            DeviceController.scaleSex.value = Sex.Male
            DeviceController.scaleAge.value = "30"
            DeviceController.scaleHeight.value = "175"
            DeviceController.scaleAthlete.value = false
            DeviceController.scaleProfile.value = ScaleProfile()
        }
    }

    /**
     * Seeds a paired bottle in both [ThingsPrefs] and [DeviceController] with deterministic
     * telemetry values (pass null for telemetry fields to exercise the "Waiting for data…" state).
     */
    fun seedPairedBottle(
        address: String = TEST_BOTTLE_ADDRESS,
        link: LinkState = LinkState.Connected,
        connectionState: String = "Connected",
        tempC: Int? = 22,
        tds: Int? = 45,
        batteryPct: Int? = 80,
        charging: Boolean = false,
        volumePct: Int? = 65,
        lastUpdatedMillis: Long? = FIXED_BOTTLE_UPDATED_MILLIS,
    ) {
        val context = targetContext.applicationContext
        val prefs = ThingsPrefs.open(context)
        prefs.edit().apply {
            putString(KEY_BOTTLE_ADDRESS, address)
            if (tempC != null) putInt(KEY_BOTTLE_TEMP, tempC) else remove(KEY_BOTTLE_TEMP)
            if (tds != null) putInt(KEY_BOTTLE_TDS, tds) else remove(KEY_BOTTLE_TDS)
            if (batteryPct != null) putInt(KEY_BOTTLE_BATTERY, batteryPct) else remove(KEY_BOTTLE_BATTERY)
            if (volumePct != null) putInt(KEY_BOTTLE_VOLUME, volumePct) else remove(KEY_BOTTLE_VOLUME)
            putBoolean(KEY_BOTTLE_CHARGING, charging)
            if (lastUpdatedMillis != null) {
                putLong(KEY_BOTTLE_UPDATED, lastUpdatedMillis)
            } else {
                remove(KEY_BOTTLE_UPDATED)
            }
        }.commit()
        instrumentation.runOnMainSync {
            DeviceController.init(context)
            DeviceController.bottlePaired.value = true
            DeviceController.bottleLink.value = link
            DeviceController.connectionState.value = connectionState
            DeviceController.waterTempC.value = tempC
            DeviceController.tds.value = tds
            DeviceController.batteryPct.value = batteryPct
            DeviceController.charging.value = charging
            DeviceController.bottleVolumePct.value = volumePct
            DeviceController.bottleLastUpdated.value = lastUpdatedMillis
        }
    }

    /**
     * Seeds a paired scale in both [ThingsPrefs] and [DeviceController] with deterministic profile
     * and user-slot values.
     */
    fun seedPairedScale(
        address: String = TEST_SCALE_ADDRESS,
        link: LinkState = LinkState.Waiting,
        connectionState: String = "Waiting for scale",
        userSlot: Int? = 3,
        sex: Sex = Sex.Male,
        age: Int = 30,
        height: String = "175",
        athlete: Boolean = false,
    ) {
        val context = targetContext.applicationContext
        val prefs = ThingsPrefs.open(context)
        prefs.edit().apply {
            putString(KEY_SCALE_ADDRESS, address)
            if (userSlot != null) putInt(KEY_SCALE_USER_INDEX, userSlot) else remove(KEY_SCALE_USER_INDEX)
            putString(KEY_SCALE_SEX, sex.name)
            putInt(KEY_SCALE_AGE, age)
            putString(KEY_SCALE_HEIGHT, height)
            putString(KEY_SCALE_ATHLETE, athlete.toString())
        }.commit()
        instrumentation.runOnMainSync {
            DeviceController.init(context)
            DeviceController.scalePaired.value = true
            DeviceController.scaleLink.value = link
            DeviceController.scaleConnectionState.value = connectionState
            DeviceController.scaleUserSlot.value = userSlot
            DeviceController.loadScaleProfile()
        }
    }

    fun seedDiscoveredBottle(
        name: String = TEST_BOTTLE_NAME,
        address: String = TEST_BOTTLE_ADDRESS,
        searching: Boolean = false,
    ) {
        instrumentation.runOnMainSync {
            DeviceController.discoveredDevices.clear()
            DeviceController.discoveredDevices.add(BleManager.BleDevice(name, address))
            DeviceController.scanning.value = searching
        }
    }

    fun seedDiscoveredScale(
        name: String = TEST_SCALE_NAME,
        address: String = TEST_SCALE_ADDRESS,
        searching: Boolean = false,
    ) {
        instrumentation.runOnMainSync {
            DeviceController.scaleDevices.clear()
            DeviceController.scaleDevices.add(ScaleBleManager.ScaleBleDevice(name, address))
            DeviceController.scaleScanning.value = searching
        }
    }

    /**
     * Grants permissions, launches MainActivity cleanly, waits for [expectedHomeText] to settle
     * past the async Health Connect probe (avoiding false matches on the transient probing frame),
     * and asserts the permission gate is absent and the app remains in front.
     */
    fun launchMainActivity(expectedHomeText: String = NO_DEVICES) {
        grantAllRequestedPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        requireNotNull(intent).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        val landed = device.wait(Until.findObject(By.text(expectedHomeText)), CONTENT_TIMEOUT_MS)
        if (landed == null) {
            val gateVisible = device.findObject(By.text(PERMISSION_GATE_TITLE)) != null
            val reason =
                if (gateVisible) {
                    "permission gate blocked launch; expected '$expectedHomeText'"
                } else {
                    "expected '$expectedHomeText' never appeared after launch"
                }
            throw AssertionError(reason)
        }
        assertNull(
            "permission gate is still visible alongside home content",
            device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return requireNotNull(obj)
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(substring)), timeoutMs)
        assertNotNull("never appeared (contains): $substring", obj)
        return requireNotNull(obj)
    }

    fun waitDesc(
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.desc(description)), timeoutMs)
        assertNotNull("never appeared desc: $description", obj)
        return requireNotNull(obj)
    }

    fun waitAny(
        vararg texts: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            for (text in texts) {
                if (device.findObject(By.text(text)) != null) return text
            }
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitTextGone(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (device.findObject(By.text(text)) == null) return
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("text did not disappear: $text")
    }

    fun clickText(text: String) {
        val obj = waitText(text)
        val clickable = device.findObject(By.clickable(true).hasDescendant(By.text(text)))
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    fun clickDesc(description: String) {
        waitDesc(description).click()
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    fun swipeUp() {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.75).toInt()
        val endY = (device.displayHeight * 0.25).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(SCROLL_SETTLE_MS)
    }

    fun scrollToText(text: String): UiObject2 {
        repeat(8) {
            device.findObject(By.text(text))?.let { return it }
            swipeUp()
        }
        return waitText(text, SHORT_TIMEOUT_MS)
    }

    fun scrollToTextContains(substring: String): UiObject2 {
        repeat(8) {
            device.findObject(By.textContains(substring))?.let { return it }
            swipeUp()
        }
        return waitTextContains(substring, SHORT_TIMEOUT_MS)
    }

    fun setEditFieldText(
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("no edit fields visible", fields)
        val list = requireNotNull(fields)
        assertTrue("missing field $index of ${list.size}", list.size > index)
        val target = list[index]
        target.setText(value)
        SystemClock.sleep(CLICK_SETTLE_MS)
        val updated = device.findObjects(By.clazz(EDIT_TEXT_CLASS)).getOrNull(index)
        if (updated?.text != value) {
            target.click()
            SystemClock.sleep(POLL_MS)
            device.findObjects(By.clazz(EDIT_TEXT_CLASS)).getOrNull(index)?.setText(value)
            SystemClock.sleep(CLICK_SETTLE_MS)
        }
    }
}
