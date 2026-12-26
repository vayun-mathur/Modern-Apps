package com.vayunmathur.health.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.MedicationStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * Self-contained journey: seeds a deterministic medication, opens it on the
 * Medical tab, toggles dose reminders on, saves, and verifies persistence in
 * [HealthRepository] before cleaning up.
 */
@RunWith(AndroidJUnit4::class)
class MedicationReminderJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Test
    fun medicationWithReminders_saves() {
        val repo = HealthRepository.get(targetContext)
        val seeded =
            MedicationEntry(
                id = MED_ID,
                displayName = MED_NAME,
                strength = "500 MG",
                status = MedicationStatus.Active,
                startedAt = Instant.ofEpochMilli(FIXED_TS),
                doseTimes = listOf(8 * 3600),
                remindersEnabled = false,
            )
        runBlocking { repo.upsertMedication(seeded) }
        try {
            grantAll()
            val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
            assertNotNull("no launcher intent", intent)
            intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            targetContext.startActivity(intent)
            assertNotNull("today never appeared", device.wait(Until.findObject(By.text("Quick stats")), 15_000L))

            val medical = device.wait(Until.findObject(By.text("Medical")), 5_000L)
            assertNotNull("medical tab not found", medical)
            medical!!.click()
            val section = device.wait(Until.findObject(By.text("Medications")), 10_000L)
            assertNotNull("medications section never appeared", section)
            section!!.click()

            var medRow = device.wait(Until.findObject(By.textStartsWith(MED_NAME)), 5_000L)
            if (medRow == null) {
                device.swipe(
                    device.displayWidth / 2,
                    device.displayHeight * 3 / 4,
                    device.displayWidth / 2,
                    device.displayHeight / 4,
                    20,
                )
                medRow = device.wait(Until.findObject(By.textStartsWith(MED_NAME)), 10_000L)
            }
            assertNotNull("seeded medication row not found", medRow)
            medRow!!.click()

            // Scroll the form to the reminders section and turn it on.
            var remind = device.wait(Until.findObject(By.textContains("Remind me")), 3_000L)
            var tries = 0
            while (remind == null && tries < 6) {
                device.swipe(
                    device.displayWidth / 2,
                    device.displayHeight * 3 / 4,
                    device.displayWidth / 2,
                    device.displayHeight / 4,
                    20,
                )
                Thread.sleep(400L)
                remind = device.findObject(By.textContains("Remind me"))
                tries++
            }
            assertNotNull("reminders section never appeared", remind)
            val rowSwitch =
                device
                    .findObjects(By.checkable(true))
                    .orEmpty()
                    .firstOrNull {
                        kotlin.math.abs(
                            it.visibleBounds.centerY() - remind!!.visibleBounds.centerY(),
                        ) < 100
                    }
            if (rowSwitch != null) {
                rowSwitch.click()
            } else {
                device.click(device.displayWidth - 60, remind!!.visibleBounds.centerY())
            }
            Thread.sleep(500L)

            val save = device.wait(Until.findObject(By.text("Save")), 10_000L)
            assertNotNull("save not found", save)
            save!!.click()
            assertNotNull(
                "did not return to medical page",
                device.wait(Until.findObject(By.text("Medications")), 10_000L),
            )
            assertTrue(
                "remindersEnabled did not persist in repository",
                runBlocking { repo.getMedication(MED_ID)?.remindersEnabled == true },
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking { repo.getMedication(MED_ID)?.let { repo.deleteMedication(it) } }
        }
    }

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

    private companion object {
        const val MED_ID = "e2e-reminder-med-1"
        const val MED_NAME = "E2E ReminderMed"
        const val FIXED_TS = 1_781_000_000_000L
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
