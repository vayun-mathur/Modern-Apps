package com.vayunmathur.travel.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.travel.data.TravelRepository
import com.vayunmathur.travel.network.travelTransport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator + Room seeding harness for `:travel` E2E tests.
 *
 * Uses UiDevice text/desc polling with Android 16 accessibility cache clearing
 * and waits for `"Search flights"` on launch so `Route.Loading` has resolved onto
 * `Route.FlightsHome` before any test interacts with home controls.
 */
object TravelE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_MS = 5_000L
    const val GATE_MS = 3_000L
    const val SETTLE_MS = 350L
    private const val POLL_MS = 150L

    private const val GATE_TITLE = "Grant Required Permissions"
    private const val SEARCH_FLIGHTS = "Search flights"
    private const val BACK_DESC = "Back"

    @Volatile
    private var permissionsGranted = false

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    fun waitFor(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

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
        var sawHome = false
        var sawGate = false
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(SEARCH_FLIGHTS)) != null) {
                sawHome = true
                break
            }
            if (device.findObject(By.text(GATE_TITLE)) != null) {
                sawGate = true
                break
            }
            SystemClock.sleep(POLL_MS)
        }
        assertNull(
            "permission gate is showing; grants did not clear it",
            if (sawGate) GATE_TITLE else device.findObject(By.text(GATE_TITLE)),
        )
        assertTrue("never appeared (text): $SEARCH_FLIGHTS", sawHome)
        return device
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFor(device, By.text(text), timeoutMs)
        assertNotNull("never appeared (text): $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        snippet: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFor(device, By.textContains(snippet), timeoutMs)
        assertNotNull("never appeared (textContains): $snippet", obj)
        return obj!!
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFor(device, By.desc(desc), timeoutMs)
        assertNotNull("never appeared (desc): $desc", obj)
        return obj!!
    }

    fun waitDescContains(
        device: UiDevice,
        snippet: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFor(device, By.descContains(snippet), timeoutMs)
        assertNotNull("never appeared (descContains): $snippet", obj)
        return obj!!
    }

    fun waitGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = SHORT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(text)) == null) return
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        assertTrue("expected text to disappear: $text", device.findObject(By.text(text)) == null)
    }

    fun waitDescGone(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = SHORT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.desc(desc)) == null) return
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        assertTrue("expected desc to disappear: $desc", device.findObject(By.desc(desc)) == null)
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = scrollToText(device, text)
        clickCenter(device, obj)
    }

    fun clickTextContains(
        device: UiDevice,
        snippet: String,
    ) {
        val obj = scrollToTextContains(device, snippet)
        clickCenter(device, obj)
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        val obj = scrollToDesc(device, desc)
        clickCenter(device, obj)
    }

    fun clickDescContains(
        device: UiDevice,
        snippet: String,
    ) {
        val obj = waitDescContains(device, snippet)
        clickCenter(device, obj)
    }

    fun clickCenter(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun dismissImeIfOpen(device: UiDevice) {
        val shown =
            try {
                device.executeShellCommand("dumpsys input_method").contains("mInputShown=true")
            } catch (_: IOException) {
                false
            }
        if (shown) {
            device.pressBack()
            SystemClock.sleep(350)
            clearAccessibilityCache()
        }
    }

    fun scrollToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        waitFor(device, By.text(text), 1_500L)?.let { return it }
        dismissImeIfOpen(device)
        waitFor(device, By.text(text), 800L)?.let { return it }
        repeat(maxSwipes) {
            swipeDown(device)
            waitFor(device, By.text(text), 800L)?.let { return it }
        }
        repeat(maxSwipes) {
            swipeUp(device)
            waitFor(device, By.text(text), 800L)?.let { return it }
        }
        return waitText(device, text)
    }

    fun scrollToTextContains(
        device: UiDevice,
        snippet: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        waitFor(device, By.textContains(snippet), 1_500L)?.let { return it }
        dismissImeIfOpen(device)
        waitFor(device, By.textContains(snippet), 800L)?.let { return it }
        repeat(maxSwipes) {
            swipeDown(device)
            waitFor(device, By.textContains(snippet), 800L)?.let { return it }
        }
        repeat(maxSwipes) {
            swipeUp(device)
            waitFor(device, By.textContains(snippet), 800L)?.let { return it }
        }
        return waitTextContains(device, snippet)
    }

    fun scrollToDesc(
        device: UiDevice,
        desc: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        waitFor(device, By.desc(desc), 1_500L)?.let { return it }
        dismissImeIfOpen(device)
        waitFor(device, By.desc(desc), 800L)?.let { return it }
        repeat(maxSwipes) {
            swipeDown(device)
            waitFor(device, By.desc(desc), 800L)?.let { return it }
        }
        repeat(maxSwipes) {
            swipeUp(device)
            waitFor(device, By.desc(desc), 800L)?.let { return it }
        }
        return waitDesc(device, desc)
    }

    fun swipeDown(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.72f).toInt()
        val endY = (device.displayHeight * 0.28f).toInt()
        device.swipe(x, startY, x, endY, 16)
        SystemClock.sleep(300)
    }

    fun swipeUp(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.28f).toInt()
        val endY = (device.displayHeight * 0.72f).toInt()
        device.swipe(x, startY, x, endY, 16)
        SystemClock.sleep(300)
    }

    fun navigateBack(device: UiDevice) {
        val back = waitFor(device, By.pkg(packageName()).desc(BACK_DESC), SHORT_MS)
        if (back != null) {
            clickCenter(device, back)
        } else {
            device.pressBack()
            SystemClock.sleep(SETTLE_MS)
        }
    }

    fun fillLabeledField(
        device: UiDevice,
        label: String,
        value: String,
    ) = TravelE2ePickers.fillLabeledField(device, label, value)

    fun pickAirportSuggestion(
        device: UiDevice,
        label: String,
        query: String,
        suggestionSnippet: String,
    ) = TravelE2ePickers.pickAirportSuggestion(device, label, query, suggestionSnippet)

    fun pickDateRange(
        device: UiDevice,
        fieldLabel: String,
        confirm: Boolean = true,
    ) = TravelE2ePickers.pickDateRange(device, fieldLabel, confirm)

    fun pickSingleDate(
        device: UiDevice,
        fieldLabel: String,
        future: Boolean = true,
        confirm: Boolean = true,
    ) = TravelE2ePickers.pickSingleDate(device, fieldLabel, future, confirm)

    fun openSettings(device: UiDevice) = TravelE2ePickers.openSettings(device)

    fun assertButtonEnabled(
        device: UiDevice,
        label: String,
        expectedEnabled: Boolean,
    ) = TravelE2ePickers.assertButtonEnabled(device, label, expectedEnabled)

    private fun grantAll(
        uiAutomation: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        if (permissionsGranted) return
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            if (targetContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                continue
            }
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        permissionsGranted = true
    }
}
