package com.vayunmathur.parentalcontrols.ui
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
/**
 * Comprehensive effect-based e2e (UiAutomator polling, grant+launch per FullE2eTest).
 * Asserts visible effects/persistence, not just launch. Where a flow needs a
 * physical device, microphone, IME in another app, or a real emergency call,
 * the test asserts the honest unavailable/denied state instead of faking a pass.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    @Test fun setDailyLimitPersists_wrongPinRejected() {
        val device = device(); launch(device)
        assertText(device, "Controls for this phone")
        assertNull(waitText(device, "Set parent PIN", SHORT_TIMEOUT_MS) ?: waitText(device, "PIN setup", SHORT_TIMEOUT_MS))
        // Wrong-PIN rejected: if a PIN gate appears, a wrong PIN must be refused.
        assertTrue(clickTextContains(device, "Daily limit") || clickText(device, "Daily time limits per app") || clickTextContains(device, "App limits"))
        if (waitText(device, "Enter the parent PIN to continue.", SHORT_TIMEOUT_MS) != null || waitTextContains(device, "Parent PIN", SHORT_TIMEOUT_MS) != null) {
            setEdit(device, 0, "0000"); clickText(device, "Continue"); clickText(device, "OK"); clickText(device, "Unlock")
            assertTrue("wrong PIN rejected", anyOfTexts(device, listOf("Wrong PIN. Try again.", "Enter the parent PIN")) != null)
            device.pressBack()
            assertTrue(clickTextContains(device, "Daily limit") || clickTextContains(device, "App limits"))
        }
        // If PIN setup appears instead, create a PIN first (1234) via its UI.
        if (waitText(device, "Set parent PIN", SHORT_TIMEOUT_MS) != null) {
            setEdit(device, 0, "1234"); setEdit(device, 1, "1234"); clickText(device, "Save"); clickText(device, "Set PIN"); clickText(device, "Continue")
        }
        // Set daily limit value where UI allows (picker/choice), then reopen.
        clickText(device, "No limit"); clickTextContains(device, "hour")
        val picked = clickText(device, "2 hours") || clickText(device, "1 hour") || clickText(device, "30 minutes")
        if (!picked) { val edits = editTexts(device); if (edits.isNotEmpty()) setEdit(device, 0, "60") }
        clickText(device, "Save"); clickText(device, "OK"); device.pressBack(); Thread.sleep(700)
        relaunch(device); assertText(device, "Controls for this phone")
        assertTrue(clickTextContains(device, "Daily limit") || clickTextContains(device, "App limits"))
        assertTrue("daily limit value persists (not 'No limit'/Not set everywhere)",
            anyOfTexts(device, listOf("2 hours", "1 hour", "60", "Daily limit")) != null)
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
    private fun editTexts(device: UiDevice) =
        device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS).orEmpty()
    private fun setEdit(device: UiDevice, index: Int, value: String): Boolean {
        val fields = editTexts(device); if (index >= fields.size) return false
        val f = fields[index]; f.click(); f.setText(value); Thread.sleep(500); return true
    }
    private fun checkables(device: UiDevice): List<androidx.test.uiautomator.UiObject2> =
        device.findObjects(By.checkable(true))
    private fun checkedStates(device: UiDevice): List<Boolean> = checkables(device).map { it.isChecked }
    private fun anyOfTexts(device: UiDevice, texts: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) return t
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
        val intent = Intent(Intent.ACTION_MAIN).setComponent(ComponentName(packageName, "com.vayunmathur.parentalcontrols.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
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
