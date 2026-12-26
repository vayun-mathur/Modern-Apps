package com.vayunmathur.health.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.health.data.HealthAPI
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.domain.Kilograms
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * Comprehensive e2e: log a body metric via the Body FAB dialog (`Log Weight`),
 * assert it renders on Body and persists in [HealthRepository], then delete it
 * and re-assert absence.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun logBodyMetric_viaUi_persistsAndRenders_thenDelete() {
        val repo = HealthRepository.get(targetContext)
        launch()
        waitText("Available")
        clickText("Body")
        waitText("Body Composition")

        // Body logging lives in the Body FAB menu -> Weight -> Log Weight dialog.
        tapFabToggle()
        val weightItems = device.findObjects(By.text("Weight")).orEmpty()
        assertTrue("Weight FAB item never appeared", weightItems.isNotEmpty())
        // The FAB menu item sits below the Body Composition list row.
        val fabItem = weightItems.maxBy { it.visibleBounds.centerY() }
        val b = fabItem.visibleBounds
        device.click(b.centerX(), b.centerY())
        waitText("Log Weight")

        fillField(0, "72.5")
        clickText("Save")

        // Ground truth in repository + rendered value on Body.
        var last = runBlocking { repo.getLastRecord(RecordType.Weight) }
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline &&
            (last == null || kotlin.math.abs(last.value - 72.5) >= 0.01)
        ) {
            Thread.sleep(250L)
            last = runBlocking { repo.getLastRecord(RecordType.Weight) }
        }
        assertTrue("logged weight not in repository: $last", last != null && kotlin.math.abs(last.value - 72.5) < 0.01)
        waitText("72.5")
        clickText("Today")
        assertEquals(packageName, device.currentPackageName)

        // Clean up the logged record (Room + Health Connect) and assert deletion.
        runBlocking { HealthAPI.deleteRecord(last!!) }
        assertNull(
            "deleted weight still in repository",
            runBlocking { repo.getLastRecord(RecordType.Weight) }?.takeIf { it.id == last!!.id },
        )
    }

    @Test
    fun weight_seedAndAssertOnBody() =
        runBlocking {
            val repo = HealthRepository.get(targetContext)
            val seedTs =
                maxOf(
                    FIXED_TS,
                    (repo.getLastRecord(RecordType.Weight)?.startTime?.toEpochMilli() ?: 0L) + 1_000L,
                )
            repo.upsertWeight(SEEDED_ID, Instant.ofEpochMilli(seedTs), Kilograms(71.0))
            try {
                assertEquals(71.0, repo.getLastRecord(RecordType.Weight)?.value ?: -1.0, 0.01)
                launch()
                waitText("Available")
                clickText("Body")
                waitText("Body Composition")
                assertEquals(packageName, device.currentPackageName)
            } finally {
                repo.deleteByIds(listOf(SEEDED_ID))
            }
            Unit
        }

    private fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }

    private fun grantAll() {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            runCatching { ua.executeShellCommand("pm grant $packageName $p").close() }
        }
        for (c in SPECIAL) {
            runCatching { ua.executeShellCommand(c.format(packageName)).close() }
        }
    }

    private fun tapFabToggle() {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val candidate =
                device
                    .findObjects(By.clickable(true))
                    .orEmpty()
                    .filter {
                        it.visibleBounds.width() < device.displayWidth * 0.35 &&
                            it.visibleBounds.centerX() > device.displayWidth * 0.6 &&
                            it.visibleBounds.centerY() > device.displayHeight * 0.5 &&
                            it.visibleBounds.centerY() < device.displayHeight * 0.88
                    }.maxByOrNull { it.visibleBounds.centerY() }
            if (candidate != null) {
                candidate.click()
                Thread.sleep(600L)
                return
            }
            Thread.sleep(250L)
        }
        throw AssertionError("Body FAB toggle not found")
    }

    private fun waitText(
        text: String,
        timeout: Long = TIMEOUT_MS,
    ): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), timeout)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun clickText(text: String) {
        val o = waitText(text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(600L)
    }

    private fun fillField(
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click()
        fields[index].setText(value)
        Thread.sleep(400L)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 4_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
        const val SEEDED_ID = "e2e-weight-1"
        const val FIXED_TS = 1_781_000_000_000L
    }
}
