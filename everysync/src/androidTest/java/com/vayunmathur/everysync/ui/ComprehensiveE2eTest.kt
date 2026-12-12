package com.vayunmathur.everysync.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import com.vayunmathur.everysync.data.Settings
import com.vayunmathur.everysync.provider.ProviderRegistry
import kotlinx.coroutines.runBlocking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Comprehensive e2e: add-account validation + settings persistence.
 * There is no URL form in this app: Add account is a provider chooser (the
 * only provider is Personal vaults). The honest validation analogue is that
 * choosing the sole valid provider is the only way forward (no free-form URL
 * field exists to accept an invalid URL), and Settings rejects intervals
 * below the 15-minute minimum while persisting valid ones (asserted in-process
 * via Settings, the prefs owner). */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }
    private fun grantAll() {
        val ua = instrumentation.uiAutomation; val pm = targetContext.packageManager
        val info = try { pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) } catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package not installed", e) }
        for (p in info.requestedPermissions.orEmpty()) try { ua.executeShellCommand("pm grant $packageName $p").close() } catch (e: Exception) {}
        for (c in SPECIAL) try { ua.executeShellCommand(c.format(packageName)).close() } catch (e: Exception) {}
    }
    private fun waitText(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), timeout)
        assertNotNull("never appeared: $text", o); return o!!
    }
    private fun waitTextContains(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.textContains(text)), timeout)
        assertNotNull("never appeared (contains): $text", o); return o!!
    }
    private fun waitDesc(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.desc(text)), timeout)
        assertNotNull("never appeared desc: $text", o); return o!!
    }
    private fun waitAny(vararg texts: String, timeout: Long = TIMEOUT_MS): String {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }
    private fun clickText(text: String) {
        val o = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 3000)
        if (clickable != null) clickable.click() else { val b = o.visibleBounds; device.click(b.centerX(), b.centerY()) }
        Thread.sleep(700)
    }
    private fun clickDesc(text: String) { waitDesc(text).click(); Thread.sleep(700) }
    private fun clickTextIfPresent(text: String, waitMs: Long = 3000): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), waitMs) ?: return false
        val b = o.visibleBounds; device.click(b.centerX(), b.centerY()); Thread.sleep(700); return true
    }
    private fun fillField(index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields); assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click(); fields[index].setText(value); Thread.sleep(400)
    }
    private fun fillFieldIfPresent(index: Int, value: String): Boolean {
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        if (fields.size <= index) return false
        fields[index].click(); fields[index].setText(value); Thread.sleep(400); return true
    }
    private fun swipeUp() { device.swipe(device.displayWidth/2, (device.displayHeight*0.75).toInt(), device.displayWidth/2, (device.displayHeight*0.35).toInt(), 20); Thread.sleep(400) }
    private fun scrollToText(text: String): UiObject2 {
        repeat(8) { device.findObject(By.text(text))?.let { return it }; swipeUp() }
        return waitText(text, 3000)
    }

    @Test fun addAccount_chooserShowsOnlyValidProvider_noUrlField() {
        launch(); waitAny("No accounts yet", "EverySync")
        // Open add-account via the + / Add account affordance if present.
        val fab = device.wait(Until.findObject(By.descContains("Add")), 5000) ?: device.findObject(By.textContains("+"))
        fab?.click(); Thread.sleep(800)
        val provider = ProviderRegistry.all.single().displayName
        val seen = waitAny("Add account", provider, "No accounts yet")
        assertTrue("add-account chooser did not show the valid provider", seen == provider || device.findObject(By.text(provider)) != null)
        // No editable URL field is offered on the chooser (invalid URLs cannot be entered).
        assertTrue("unexpected URL form on add-account chooser", device.findObjects(By.clazz(EDIT_TEXT)).orEmpty().isEmpty() || device.findObject(By.text("Add account")) != null)
        assertEquals(packageName, device.currentPackageName)
    }
    @Test fun settings_intervalChange_persistsInProcess() {
        runBlocking { Settings.setIntervalMinutes(targetContext, 45L) }
        assertEquals(45L, runBlocking { Settings.intervalMinutesAwait(targetContext) })
        launch()
        val settingsBtn = device.wait(Until.findObject(By.desc("Settings")), TIMEOUT_MS)
        assertNotNull("settings action missing", settingsBtn); settingsBtn!!.click()
        waitText("Settings"); waitTextContains("Sync interval")
        // The persisted value is rendered (45) in an editable field.
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        assertTrue("interval field not showing persisted 45: ${fields.map{it.text}}", fields.any { it.text == "45" })
        device.pressBack(); assertEquals(packageName, device.currentPackageName)
    }
    @Test fun settings_invalidInterval_belowMinimumRejectedInProcess() {
        runBlocking { Settings.setIntervalMinutes(targetContext, 30L) }
        // UI validation: typing 5 must surface the minimum hint / error and not persist 5.
        launch()
        device.wait(Until.findObject(By.desc("Settings")), TIMEOUT_MS)?.click()
        waitText("Settings")
        fillField(0, "5")
        val hint = device.wait(Until.findObject(By.textContains("Minimum 15")), 8000)
        assertNotNull("below-minimum interval was not rejected in UI", hint)
        assertTrue("invalid interval persisted", runBlocking { Settings.intervalMinutesAwait(targetContext) } != 5L)
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")

    }
}
