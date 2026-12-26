package com.vayunmathur.travel.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.travel.data.TravelRepository
import com.vayunmathur.travel.network.travelTransport
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * Shared UiAutomator + Room seeding harness for `:travel` E2E tests.
 *
 * Uses UiDevice text/desc polling (never Compose Espresso rules; see
 * `build-logic/src/main/kotlin/common-conventions-app.gradle.kts`) and waits
 * for `"Search flights"` on launch so `Route.Loading` has resolved onto
 * `Route.FlightsHome` before any test interacts with home controls.
 */
object TravelE2eHarness {

    const val TIMEOUT_MS = 25_000L
    const val SHORT_MS = 5_000L
    const val GATE_MS = 3_000L
    const val SETTLE_MS = 450L

    private const val GATE_TITLE = "Grant Required Permissions"
    private const val SEARCH_FLIGHTS = "Search flights"
    private const val BACK_DESC = "Back"

    private val SPECIAL_ACCESS_COMMANDS = arrayOf(
        "appops set %s SCHEDULE_EXACT_ALARM allow",
        "appops set %s USE_FULL_SCREEN_INTENT allow",
    )

    fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    fun repository(): TravelRepository =
        TravelRepository.get(InstrumentationRegistry.getInstrumentation().targetContext)

    /** Clears all Room tables and resets the test HTTP transport seam. */
    fun clearAllState() {
        travelTransport = null
        val repo = repository()
        runBlocking {
            repo.clearRecent()
            repo.getAllBookedTrips().forEach { repo.deleteBookedTripById(it.orderId) }
            repo.getAllFrequentFlyers().forEach { repo.deleteFrequentFlyer(it.airlineIata) }
            repo.observeCustomers().first().forEach { repo.deleteCustomerById(it.id) }
        }
    }

    /** Clears state first, then runs [seed] against the app's live Room repo. */
    fun resetAndSeed(seed: suspend (TravelRepository) -> Unit) {
        clearAllState()
        val repo = repository()
        runBlocking { seed(repo) }
    }

    /**
     * Grants permissions, launches `MainActivity` fresh, asserts the permission
     * gate is absent, and waits until `Route.FlightsHome` is interactive.
     */
    fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(GATE_TITLE)), GATE_MS),
        )
        waitText(device, SEARCH_FLIGHTS)
        return device
    }

    fun waitText(device: UiDevice, text: String, timeoutMs: Long = TIMEOUT_MS): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("never appeared (text): $text", obj)
        return obj!!
    }

    fun waitTextContains(device: UiDevice, snippet: String, timeoutMs: Long = TIMEOUT_MS): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(snippet)), timeoutMs)
        assertNotNull("never appeared (textContains): $snippet", obj)
        return obj!!
    }

    fun waitDesc(device: UiDevice, desc: String, timeoutMs: Long = TIMEOUT_MS): UiObject2 {
        val obj = device.wait(Until.findObject(By.desc(desc)), timeoutMs)
        assertNotNull("never appeared (desc): $desc", obj)
        return obj!!
    }

    fun waitDescContains(device: UiDevice, snippet: String, timeoutMs: Long = TIMEOUT_MS): UiObject2 {
        val obj = device.wait(Until.findObject(By.descContains(snippet)), timeoutMs)
        assertNotNull("never appeared (descContains): $snippet", obj)
        return obj!!
    }

    fun waitGone(device: UiDevice, text: String, timeoutMs: Long = SHORT_MS) {
        val gone = device.wait(Until.gone(By.text(text)), timeoutMs)
        assertTrue("expected text to disappear: $text", gone || device.findObject(By.text(text)) == null)
    }

    fun clickText(device: UiDevice, text: String) {
        val obj = scrollToText(device, text)
        val clickable = device.findObject(By.clickable(true).hasDescendant(By.text(text)))
        if (clickable != null) clickable.click() else clickCenter(device, obj)
        Thread.sleep(SETTLE_MS)
    }

    fun clickTextContains(device: UiDevice, snippet: String) {
        val obj = scrollToTextContains(device, snippet)
        val clickable = device.findObject(By.clickable(true).hasDescendant(By.textContains(snippet)))
        if (clickable != null) clickable.click() else clickCenter(device, obj)
        Thread.sleep(SETTLE_MS)
    }

    fun clickDesc(device: UiDevice, desc: String) {
        val obj = scrollToDesc(device, desc)
        clickCenter(device, obj)
    }

    fun clickDescContains(device: UiDevice, snippet: String) {
        val obj = waitDescContains(device, snippet)
        clickCenter(device, obj)
    }

    fun clickCenter(device: UiDevice, obj: UiObject2) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(SETTLE_MS)
    }

    fun scrollToText(device: UiDevice, text: String, maxSwipes: Int = 6): UiObject2 {
        device.wait(Until.findObject(By.text(text)), 2_000L)?.let { return it }
        repeat(maxSwipes) {
            swipeDown(device)
            device.wait(Until.findObject(By.text(text)), 800L)?.let { return it }
        }
        repeat(maxSwipes) {
            swipeUp(device)
            device.wait(Until.findObject(By.text(text)), 800L)?.let { return it }
        }
        return waitText(device, text)
    }

    fun scrollToTextContains(device: UiDevice, snippet: String, maxSwipes: Int = 6): UiObject2 {
        device.wait(Until.findObject(By.textContains(snippet)), 2_000L)?.let { return it }
        repeat(maxSwipes) {
            swipeDown(device)
            device.wait(Until.findObject(By.textContains(snippet)), 800L)?.let { return it }
        }
        repeat(maxSwipes) {
            swipeUp(device)
            device.wait(Until.findObject(By.textContains(snippet)), 800L)?.let { return it }
        }
        return waitTextContains(device, snippet)
    }

    fun scrollToDesc(device: UiDevice, desc: String, maxSwipes: Int = 6): UiObject2 {
        device.wait(Until.findObject(By.desc(desc)), 2_000L)?.let { return it }
        repeat(maxSwipes) {
            swipeDown(device)
            device.wait(Until.findObject(By.desc(desc)), 800L)?.let { return it }
        }
        repeat(maxSwipes) {
            swipeUp(device)
            device.wait(Until.findObject(By.desc(desc)), 800L)?.let { return it }
        }
        return waitDesc(device, desc)
    }

    fun swipeDown(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.72f).toInt()
        val endY = (device.displayHeight * 0.28f).toInt()
        device.swipe(x, startY, x, endY, 16)
        Thread.sleep(300)
    }

    fun swipeUp(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.28f).toInt()
        val endY = (device.displayHeight * 0.72f).toInt()
        device.swipe(x, startY, x, endY, 16)
        Thread.sleep(300)
    }

    fun navigateBack(device: UiDevice) = clickDesc(device, BACK_DESC)

    fun fillLabeledField(device: UiDevice, label: String, value: String) =
        TravelE2ePickers.fillLabeledField(device, label, value)

    fun pickAirportSuggestion(device: UiDevice, label: String, query: String, suggestionSnippet: String) =
        TravelE2ePickers.pickAirportSuggestion(device, label, query, suggestionSnippet)

    fun pickDateRange(device: UiDevice, fieldLabel: String, confirm: Boolean = true) =
        TravelE2ePickers.pickDateRange(device, fieldLabel, confirm)

    fun pickSingleDate(device: UiDevice, fieldLabel: String, future: Boolean = true, confirm: Boolean = true) =
        TravelE2ePickers.pickSingleDate(device, fieldLabel, future, confirm)

    fun openSettings(device: UiDevice) = TravelE2ePickers.openSettings(device)

    fun assertButtonEnabled(device: UiDevice, label: String, expectedEnabled: Boolean) =
        TravelE2ePickers.assertButtonEnabled(device, label, expectedEnabled)

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }
}
