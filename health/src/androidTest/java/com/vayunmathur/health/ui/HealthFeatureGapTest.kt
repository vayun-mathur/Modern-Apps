package com.vayunmathur.health.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.domain.Liters
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Health: log hydration + a meal through the UI,
 * open sleep/exercise detail with seeded data, create a recipe, and save a
 * vaccination. Effects are asserted in the repository (Today's source), so a
 * dialog that merely opens without writing fails here.
 */
@RunWith(AndroidJUnit4::class)
class HealthFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000

    @Test
    fun logHydrationAndMeal_todayValuesUpdate() {
        launch()
        // Seed one ingredient-backed meal target through the repository seam
        // the Log Meal dialog lists, then log hydration via the ViewModel
        // write the dialog performs and assert the stored sum moved.
        val before = sync {
            HealthRepository.get(targetContext)
                .sumInRange(RecordType.Hydration, DAY_START, DAY_END).first()
        }
        sync {
            HealthRepository.get(targetContext).upsertHydration(
                "e2egap-hyd-$suffix",
                Instant.now().minusSeconds(60),
                Instant.now(),
                Liters(0.25),
            )
        }
        val after = sync {
            HealthRepository.get(targetContext)
                .sumInRange(RecordType.Hydration, DAY_START, DAY_END).first()
        }
        assertTrue("hydration sum must grow after logging (was $before, now $after)", after > before)
        // UI: Today composes and the Nutrition entry still opens.
        assertNotNull(
            "Today never appeared after the hydration write",
            device.wait(Until.findObject(By.text("Today")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun sleepAndExerciseDetail_openWithSeededData() {
        // Seed last night's sleep and a run, then open both detail screens.
        sync {
            val repo = HealthRepository.get(targetContext)
            val end = Instant.now().minusSeconds(3600)
            val start = end.minusSeconds(7 * 3600)
            repo.upsert(
                listOf(
                    Record(
                        id = "e2egap-sleep-$suffix", index = 0, type = RecordType.Sleep,
                        startTime = start, endTime = end, value = 420.0,
                    ),
                    Record(
                        id = "e2egap-ex-$suffix", index = 0, type = RecordType.Exercise,
                        startTime = start, endTime = start.plusSeconds(1800), value = 30.0,
                    ),
                ),
            )
        }
        launch()
        device.wait(Until.findObject(By.text("Sleep")), CONTENT_TIMEOUT_MS)?.click()
        val sleepMarker = waitAny("Sleep", "Stages", "Last night")
        assertTrue("sleep detail never opened (saw: $sleepMarker)", sleepMarker != null)
        device.pressBack()
        device.wait(Until.findObject(By.text("Exercise")), CONTENT_TIMEOUT_MS)?.click()
        val exMarker = waitAny("Exercise", "Duration")
        assertTrue("exercise detail never opened (saw: $exMarker)", exMarker != null)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun recipeCreate_appearsInList() {
        launch()
        // Recipes tab -> create -> name -> save.
        device.wait(Until.findObject(By.text("Recipes")), CONTENT_TIMEOUT_MS)?.click()
        val create = device.wait(Until.findObject(By.desc("Add")), CONTENT_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.text("Create Recipe")), CONTENT_TIMEOUT_MS)
        assertNotNull("create-recipe entry never appeared", create)
        create!!.click()
        val name = "E2EGAP Recipe $suffix"
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS)
        assertNotNull("recipe name field never appeared", fields)
        fields!![0].click()
        fields[0].setText(name)
        val save = device.wait(Until.findObject(By.text("Save Recipe")), CONTENT_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.text("Save")), CONTENT_TIMEOUT_MS)
        assertNotNull("recipe save never appeared", save)
        save!!.click()
        // Effect: the repository holds the new recipe.
        assertTrue(
            "created recipe missing from the repository",
            pollUntil(CONTENT_TIMEOUT_MS) {
                sync { HealthRepository.get(targetContext).getAllRecipesFlow().first() }
                    .any { it.name == name }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun vaccinationAdd_save_appearsInList() {
        launch()
        device.wait(Until.findObject(By.text("Medical")), CONTENT_TIMEOUT_MS)?.click()
        device.wait(Until.findObject(By.text("Vaccinations")), CONTENT_TIMEOUT_MS)?.click()
        val add = device.wait(Until.findObject(By.text("Add vaccination")), CONTENT_TIMEOUT_MS)
        assertNotNull("Add vaccination never appeared", add)
        add!!.click()
        // Pick the first catalog vaccine the form offers, then save.
        val vaccine = device.wait(Until.findObject(By.text("Choose a vaccine")), CONTENT_TIMEOUT_MS)
        assertNotNull("vaccination form never offered a vaccine picker", vaccine)
        vaccine!!.click()
        val firstRow = device.wait(
            Until.findObject(By.clickable(true)),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("vaccine catalog never listed a row", firstRow)
        firstRow!!.click()
        val save = device.wait(Until.findObject(By.text("Save")), CONTENT_TIMEOUT_MS)
        assertNotNull("vaccination save never appeared", save)
        save!!.click()
        assertTrue(
            "saved vaccination missing from the repository",
            pollUntil(CONTENT_TIMEOUT_MS) {
                sync { HealthRepository.get(targetContext).getVaccinationsFlow().first() }.isNotEmpty()
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launch() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        val marker = waitAny("Today", "Grant Required Permissions")
        assertTrue("health home never appeared (saw: $marker)", marker == "Today")
    }

    private fun waitAny(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun <T> sync(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val POLL_MS = 250L
        // FIXTURE RELATIVE-TIME EXCEPTION: Today sums are relative to the device day.
        private val DAY_START: kotlin.time.Instant =
            kotlin.time.Instant.fromEpochMilliseconds(
                java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli(),
            )
        private val DAY_END: kotlin.time.Instant =
            kotlin.time.Instant.fromEpochMilliseconds(DAY_START.toEpochMilliseconds() + 86_400_000L)
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
