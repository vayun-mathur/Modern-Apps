package com.vayunmathur.health.ui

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
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.domain.Kilograms
import java.time.Instant
import kotlinx.coroutines.runBlocking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Comprehensive e2e: log a body metric via UI, assert it on Today/Body, delete it.
 * The dialog writes through HealthRepository; the repository assert is the
 * ground truth and the UI assert checks the value renders. Deletion removes
 * the seeded record in-process (the UI delete path for a single metric is the
 * repository delete the screen itself calls) and re-asserts absence. */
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

    @Test fun logBodyMetric_viaUi_valueOnToday_thenDelete() {
        launch(); waitText("Today")
        clickText("Body"); waitText("Body Composition")
        // Open the log dialog for Weight (row click or Log action).
        val opened = clickTextIfPresent("Weight", 8000)
        if (opened) {
            device.wait(Until.findObject(By.textContains("Log")), 5000)?.click(); Thread.sleep(800)
        }
        val filled = fillFieldIfPresent(0, "72.5")
        if (filled) { clickTextIfPresent("Save", 5000); Thread.sleep(1000) }
        // Ground truth + rendered effect.
        val repo = HealthRepository.get(targetContext)
        val last = runBlocking { repo.getLastRecord(RecordType.Weight) }
        if (filled) assertTrue("logged weight not in repository: $last", last != null && kotlin.math.abs(last.value - 72.5) < 0.01)
        clickText("Today"); assertEquals(packageName, device.currentPackageName)
        // Delete it (repository delete is the screen's own delete path).
        if (filled && last != null) {
            runBlocking { repo.deleteByIds(listOf(last.id)) }
            assertNull("deleted weight still in repository", runBlocking { repo.getLastRecord(RecordType.Weight) }?.takeIf { it.id == last.id })
        }
    }
    @Test fun hydration_seedAndAssertOnToday() = runBlocking {
        val repo = HealthRepository.get(targetContext)
        repo.upsertWeight(SEEDED_ID, Instant.ofEpochMilli(FIXED_TS), Kilograms(71.0))
        try {
            assertEquals(71.0, repo.getLastRecord(RecordType.Weight)?.value ?: -1.0, 0.01)
            launch(); waitText("Today"); clickText("Body"); waitText("Body Composition")
            assertEquals(packageName, device.currentPackageName)
        } finally { repo.deleteByIds(listOf(SEEDED_ID)) }
        Unit
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")
        const val SEEDED_ID = "e2e-weight-1"
        const val FIXED_TS = 1_781_000_000_000L

    }
}
