package com.vayunmathur.health.ui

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
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Tab journey and dose-reminder journey on a real device.
 */
@RunWith(AndroidJUnit4::class)
class HealthJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    private fun grantAll() {
        val info = targetContext.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            runCatching {
                instrumentation.uiAutomation
                    .executeShellCommand(
                        "pm grant $packageName $permission",
                    ).close()
            }
        }
        for (cmd in SPECIAL) {
            runCatching { instrumentation.uiAutomation.executeShellCommand(cmd.format(packageName)).close() }
        }
    }

    private fun launchApp() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "today content never appeared",
            device.wait(Until.findObject(By.text("Available")), 15_000L),
        )
    }

    private fun tapTab(
        label: String,
        marker: String,
    ) {
        val tab = device.wait(Until.findObject(By.text(label)), 5_000L)
        assertNotNull("tab $label not found", tab)
        tab!!.click()
        assertNotNull(
            "marker $marker never appeared after tapping $label",
            device.wait(Until.findObject(By.text(marker)), 10_000L),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun tapFabToggle() {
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
        assertNotNull("Medical FAB toggle not found", candidate)
        candidate!!.click()
    }

    @Test
    fun tabs_eachTabComposes() {
        launchApp()
        tapTab("Body", "Body Composition")
        tapTab("Medical", "Vaccinations")
        tapTab("Nutrition", "Protein")
        tapTab("Today", "Available")
    }

    @Test
    fun chartAndFormJourney_opensDetailsAndAddForms() {
        launchApp()
        tapTab("Today", "Available")
        val allToggle = device.wait(Until.findObject(By.text("All")), 5_000L)
        assertNotNull("All filter toggle not found", allToggle)
        allToggle!!.click()
        try {
            val sleep = device.wait(Until.findObject(By.text("Sleep")), 5_000L)
            assertNotNull("sleep row not found", sleep)
            sleep!!.click()
            device.wait(Until.findObject(By.text("Sleep")), 10_000L)
            device.pressBack()
            device.wait(Until.findObject(By.text("Quick stats")), 10_000L)
        } finally {
            device.wait(Until.findObject(By.text("Available")), 5_000L)?.click()
        }

        // Medical -> add-vaccination form via the FAB speed dial.
        tapTab("Medical", "Vaccinations")
        tapFabToggle()
        val addVaccination = device.wait(Until.findObject(By.text("Add vaccination")), 5_000L)
        assertNotNull("Add vaccination FAB item never appeared", addVaccination)
        addVaccination!!.click()
        assertNotNull(
            "vaccination form never appeared",
            device.wait(Until.findObject(By.text("Choose a vaccine")), 10_000L),
        )
        device.pressBack()
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun doseSoundService_startsAndStops() {
        grantAll()
        val intent =
            Intent().apply {
                component = ComponentName(packageName, "com.vayunmathur.health.service.DoseSoundService")
                putExtra("MEDICATION_NAME", "Journey Med")
            }
        targetContext.startForegroundService(intent)
        Thread.sleep(2_000)
        targetContext.stopService(intent)
        launchApp()
    }

    @Test
    fun doseReminder_showsTakenAndSnooze() {
        grantAll()
        val intent =
            Intent().apply {
                component = ComponentName(packageName, "com.vayunmathur.health.platform.DoseReminderActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("SCHEDULE_ID", "journey-sched")
                putExtra("MEDICATION_ID", "journey-med")
            }
        targetContext.startActivity(intent)
        assertNotNull(
            "Taken action never appeared on the dose reminder",
            device.wait(Until.findObject(By.text("Taken")), 10_000L),
        )
        assertNotNull(
            "Snooze action never appeared on the dose reminder",
            device.wait(Until.findObject(By.text("Snooze")), 5_000L),
        )
        assertEquals(packageName, device.currentPackageName)
        device.findObject(By.text("Taken"))!!.click()
        Thread.sleep(1_000)
    }

    private companion object {
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
