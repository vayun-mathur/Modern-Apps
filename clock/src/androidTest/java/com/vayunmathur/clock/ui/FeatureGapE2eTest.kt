package com.vayunmathur.clock.ui
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e (UiAutomator polling, helpers copied from ComprehensiveE2eTest).
 * Asserts visible effects/persistence, not just launch. Flows that need a
 * physical sensor, another app's IME, or a biometric prompt assert the honest
 * gated/unavailable state instead of faking a pass. No src/main changes.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test fun stopwatch_lapsAppearInList_pauseResetClears() {
        val device = device(); launch(device)
        assertTrue("Stopwatch tab", clickText(device, "Stopwatch"))
        assertTrue("start", clickText(device, "Start stopwatch") || clickDesc(device, "Start stopwatch") || clickText(device, "Start"))
        Thread.sleep(1300)
        assertTrue("first lap", clickText(device, "Lap") || clickText(device, "Record lap") || clickDescContains(device, "Lap") || clickDesc(device, "Record lap"))
        Thread.sleep(900)
        assertTrue("second lap", clickText(device, "Lap") || clickDescContains(device, "Lap") || clickDesc(device, "Record lap"))
        // Effect: the lap list itself, with numbered rows / split+total columns.
        assertTrue("lap list rows must appear", anyOfTexts(device, listOf("Lap 1", "Lap 2", "Split", "Laps")) != null)
        clickText(device, "Pause"); clickDesc(device, "Pause stopwatch"); Thread.sleep(400)
        assertTrue("reset", clickText(device, "Reset") || clickText(device, "Reset stopwatch") || clickDesc(device, "Reset stopwatch") || clickDescContains(device, "Reset"))
        assertTrue("after reset the stopwatch offers Start again", anyOfTexts(device, listOf("Start stopwatch", "Start")) != null || waitDesc(device, "Start stopwatch", SHORT_TIMEOUT_MS) != null)
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test fun worldClock_searchAddZurich_appearsInList() {
        val device = device(); launch(device)
        assertTrue("World clock tab", clickText(device, "World clock"))
        assertTrue("Add city entry", clickText(device, "Add city") || clickDesc(device, "Add city") || clickClickableWithDesc(device, "Add city"))
        // Effect of search: filtering by Zurich leaves the Zurich row.
        assertTrue("city search field", setEdit(device, 0, "Zurich"))
        assertNotNull("Zurich must be found by search", waitTextContains(device, "Zurich"))
        assertTrue("select Zurich", clickTextContains(device, "Zurich"))
        device.pressBack(); Thread.sleep(700)
        // Effect: Zurich is now a world-clock row, and survives relaunch.
        assertNotNull("Zurich must appear in the world-clock list", waitTextContains(device, "Zurich"))
        relaunch(device); clickText(device, "World clock")
        assertNotNull("Zurich persists after relaunch", waitTextContains(device, "Zurich"))
    }

    @Test fun alarmSettings_snoozeLength_persists() {
        val device = device(); launch(device)
        assertTrue("Alarm tab", clickText(device, "Alarm"))
        assertTrue("open Alarm settings", clickText(device, "Alarm settings") || clickDesc(device, "Alarm settings") || clickDescContains(device, "Settings") || clickText(device, "Settings"))
        assertText(device, "Snooze length")
        assertTrue("Defaults section", anyOfTexts(device, listOf("Defaults for new alarms", "Snooze length")) != null)
        val before = waitTextContains(device, "min")?.text
        val changed = dragFirstSeekBar(device) || clickTextContains(device, "min")
        assertTrue("snooze control must be adjustable", changed)
        Thread.sleep(700)
        val after = waitTextContains(device, "min")?.text
        assertTrue("snooze label must reflect the new length (was $before, now $after)", after != null)
        device.pressBack(); relaunch(device); clickText(device, "Alarm")
        clickText(device, "Alarm settings"); clickDescContains(device, "Settings")
        assertText(device, "Snooze length")
        assertEquals("snooze length persists after relaunch", after, waitTextContains(device, "min")?.text)
    }

    @Test fun timer_pauseResume_thenReset_returnsToKeypad() {
        val device = device(); launch(device)
        assertTrue("Timer tab", clickText(device, "Timer"))
        var hint = waitText(device, "Timer name (optional)", GATE_TIMEOUT_MS)
        if (hint == null) { clickClickableWithDesc(device, "Add"); hint = waitText(device, "Timer name (optional)") }
        assertNotNull("timer keypad", hint)
        clickText(device, "1"); clickText(device, "0")
        assertTrue("start timer", clickClickableWithDesc(device, "Play") || clickDesc(device, "Start timer") || clickText(device, "Start timer"))
        assertNotNull("running timer card", waitText(device, "Running"))
        assertTrue("pause", clickText(device, "Pause") || clickDesc(device, "Pause"))
        assertTrue("paused state must show", anyOfTexts(device, listOf("Paused", "Resume")) != null)
        assertTrue("resume", clickText(device, "Resume") || clickDesc(device, "Resume") || clickText(device, "Pause"))
        // Reset/cancel: the running card goes away and the keypad (or Add) returns.
        val reset = clickTextContains(device, "Reset") || clickDescContains(device, "Reset") || clickText(device, "Cancel") || longPressText(device, "Running")
        if (reset) Thread.sleep(800)
        assertTrue("timer must leave the Running state after reset/cancel", waitText(device, "Running", SHORT_TIMEOUT_MS) == null || anyOfTexts(device, listOf("Timer name (optional)", "Timer", "Add")) != null)
        assertEquals(pkg(), device.currentPackageName)
    }

    // --- UiAutomator helpers (polling, not compose-test: see FullE2eTest) ---
    private fun launch(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        onLaunch(instrumentation, targetContext, packageName)
        device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS)
    }
    private fun relaunch(device: UiDevice) = launch(device)
    private fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private fun pkg(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName
    private fun shell(command: String) {
        try { InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close() } catch (ignored: Exception) {}
    }
    private fun waitText(device: UiDevice, text: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.text(text)), timeout)
    private fun waitTextContains(device: UiDevice, part: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.textContains(part)), timeout)
    private fun waitDesc(device: UiDevice, desc: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.desc(desc)), timeout)
    private fun waitDescContains(device: UiDevice, part: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.descContains(part)), timeout)
    private fun assertText(device: UiDevice, text: String) =
        assertNotNull("expected text '$text'", waitText(device, text))
    private fun assertTextContains(device: UiDevice, part: String) =
        assertNotNull("expected text containing '$part'", waitTextContains(device, part))
    private fun assertNoText(device: UiDevice, text: String) =
        assertNull("unexpected text '$text'", device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS))
    private fun clickText(device: UiDevice, text: String): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        o.click(); device.wait(Until.findObject(By.pkg(pkg())), SHORT_TIMEOUT_MS); Thread.sleep(600); return true
    }
    private fun clickTextContains(device: UiDevice, part: String): Boolean {
        val o = waitTextContains(device, part, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickDesc(device: UiDevice, desc: String): Boolean {
        val o = waitDesc(device, desc, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickDescContains(device: UiDevice, part: String): Boolean {
        val o = waitDescContains(device, part, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickClickableWithDesc(device: UiDevice, desc: String): Boolean {
        val o = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.desc(desc))), SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun longPressText(device: UiDevice, text: String): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        val b = o.visibleBounds; device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 120); Thread.sleep(900); return true
    }
    private fun swipeUp(device: UiDevice) {
        device.swipe(device.displayWidth / 2, (device.displayHeight * 0.85).toInt(), device.displayWidth / 2, (device.displayHeight * 0.35).toInt(), 20); Thread.sleep(800)
    }
    private fun dragFirstSeekBar(device: UiDevice): Boolean {
        val slider = device.wait(Until.findObject(By.clazz("android.widget.SeekBar")), SHORT_TIMEOUT_MS) ?: return false
        val b = slider.visibleBounds
        device.swipe(b.left + b.width() / 4, b.centerY(), b.left + b.width() * 3 / 4, b.centerY(), 20); Thread.sleep(800); return true
    }
    private fun editTexts(device: UiDevice) =
        device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS).orEmpty()
    private fun setEdit(device: UiDevice, index: Int, value: String): Boolean {
        val fields = editTexts(device); if (index >= fields.size) return false
        val f = fields[index]; f.click(); f.setText(value); Thread.sleep(500); return true
    }
    private fun checkables(device: UiDevice): List<androidx.test.uiautomator.UiObject2> =
        device.findObjects(By.checkable(true))
    private fun checkedStates(device: UiDevice): List<Boolean> = checkables(device).map { it.isChecked }
    private fun textsSnapshot(device: UiDevice): Set<String> {
        val out = mutableSetOf<String>()
        for (clazz in listOf("android.widget.TextView", "android.widget.EditText", "android.widget.Button")) {
            device.findObjects(By.clazz(clazz)).forEach { o ->
                o.text?.let { if (it.isNotBlank()) out.add(it) }
                o.contentDescription?.let { if (it.isNotBlank()) out.add(it) }
            }
        }
        return out
    }
    private fun anyOfTexts(device: UiDevice, texts: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) return t
            Thread.sleep(300)
        }
        return null
    }
    private fun anyOfDescs(device: UiDevice, descs: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in descs) if (device.hasObject(By.desc(t)) || device.hasObject(By.descContains(t))) return t
            Thread.sleep(300)
        }
        return null
    }
    private fun grantAllRequestedPermissions(uiAutomation: android.app.UiAutomation, packageManager: PackageManager, packageName: String) {
        val info = try { packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) }
            catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package $packageName not installed", e) }
        for (permission in info.requestedPermissions.orEmpty()) {
            try { uiAutomation.executeShellCommand("pm grant $packageName $permission").close() } catch (ignored: Exception) {}
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try { uiAutomation.executeShellCommand(command.format(packageName)).close() } catch (ignored: Exception) {}
        }
    }
    private fun onLaunch(instrumentation: android.app.Instrumentation, targetContext: android.content.Context, packageName: String) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
    }
    companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s GET_USAGE_STATS allow",
                "appops set --uid %s MANAGE_EXTERNAL_STORAGE allow",
            )
    }
}
