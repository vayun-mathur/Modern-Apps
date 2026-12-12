package com.vayunmathur.travel.ui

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for travel.
 *
 * Flight journey: fill origin/destination through the real
 * [com.vayunmathur.travel.ui.FlightSearchForm] (raw IATA text, the
 * form's documented free-text fallback), pick a depart/return range in
 * the real range calendar, submit, and assert the results surface —
 * never that the form merely stayed on screen. Headless there is no
 * reachable Duffel backend, so the honest terminal states are the
 * results title ("LON → NYC"), the empty text, or a surfaced error;
 * any of them proves the search ran and the form was left behind.
 *
 * Stays journey: same shape through the Stays product tab.
 *
 * UiDevice polling, not compose-test (see FullE2eTest). Fixed typed
 * fixtures only (LON/NYC/Paris); calendar days are picked by their
 * visible day numbers in the real picker, two taps on "Next month"
 * first so the picked days are always in the future.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun flightSearch_submit_leavesFormForResultsOrHonestEmpty() {
        val device = launch()
        fillEditText(device, 0, ORIGIN_CODE)
        fillEditText(device, 1, DESTINATION_CODE)
        pickRange(device, DEPART_LABEL)
        clickText(device, SEARCH_FLIGHTS)
        // Effect: the form is gone and a results/empty/error surface
        // replaced it.
        val landed = waitAny(
            device,
            RESULTS_TITLE_SNIPPET,
            NO_FLIGHTS,
            NO_FLIGHTS_FOR_LEG,
        )
        assertTrue("unexpected results surface: $landed", landed.isNotEmpty())
        assertNull(
            "search form still showing after submit",
            device.findObject(By.text(SEARCH_FLIGHTS)),
        )
        assertEquals(device.currentPackageName, packageOf(device))
    }

    @Test
    fun staysSearch_submit_leavesFormForResultsOrHonestEmpty() {
        val device = launch()
        clickText(device, STAYS_TAB)
        waitText(device, SEARCH_HOTELS)
        fillEditText(device, 0, STAY_PLACE)
        pickRange(device, CHECK_IN_LABEL)
        clickText(device, SEARCH_HOTELS)
        val landed = waitAny(
            device,
            HOTELS_IN_SNIPPET,
            NO_HOTELS,
        )
        assertTrue("unexpected stays surface: $landed", landed.isNotEmpty())
        assertNull(
            "stays form still showing after submit",
            device.findObject(By.text(SEARCH_HOTELS)),
        )
        assertEquals(device.currentPackageName, packageOf(device))
    }

    // -- Helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageOf(device: UiDevice): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        waitText(device, FLIGHTS_TAB)
        return device
    }

    /** Opens the date-range picker from [fieldLabel] and picks the
     *  fixed visible days 15 -> 20 two months ahead, then confirms. */
    private fun pickRange(device: UiDevice, fieldLabel: String) {
        val field = device.wait(Until.findObject(By.descContains(fieldLabel)), TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.text(fieldLabel)), TIMEOUT_MS)
        assertNotNull("date field never appeared: $fieldLabel", field)
        field!!.click()
        waitText(device, SELECT_DATES)
        // Move two months ahead so the fixed day numbers are enabled.
        repeat(2) {
            val next = device.wait(Until.findObject(By.desc(NEXT_MONTH)), TIMEOUT_MS)
            assertNotNull("next-month arrow never appeared", next)
            next!!.click()
            Thread.sleep(600)
        }
        clickDay(device, DAY_DEPART)
        clickDay(device, DAY_RETURN)
        clickText(device, OK_BUTTON)
    }

    private fun clickDay(device: UiDevice, dayNumber: String) {
        val day = device.wait(Until.findObject(By.text(dayNumber)), TIMEOUT_MS)
        assertNotNull("calendar day never appeared: $dayNumber", day)
        day!!.click()
        Thread.sleep(400)
    }

    private fun fillEditText(device: UiDevice, index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("edit fields never appeared", fields)
        assertTrue("missing edit field $index", fields!!.size > index)
        fields[index].click()
        fields[index].setText(value)
        Thread.sleep(400)
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                if (device.findObject(By.textContains(t)) != null) return t
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        val clickable = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.text(text))),
            SHORT_MS,
        )
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        Thread.sleep(600)
    }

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
        for (command in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 25_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val FLIGHTS_TAB = "Flights"
        const val STAYS_TAB = "Stays"
        const val SEARCH_FLIGHTS = "Search flights"
        const val SEARCH_HOTELS = "Search hotels"
        const val DEPART_LABEL = "Depart"
        const val CHECK_IN_LABEL = "Check-in"
        const val SELECT_DATES = "Select dates"
        const val NEXT_MONTH = "Next month"
        const val OK_BUTTON = "OK"
        const val DAY_DEPART = "15"
        const val DAY_RETURN = "20"
        const val ORIGIN_CODE = "LON"
        const val DESTINATION_CODE = "NYC"
        const val RESULTS_TITLE_SNIPPET = "→"
        const val NO_FLIGHTS = "No flights found."
        const val NO_FLIGHTS_FOR_LEG = "No flights available."
        const val STAY_PLACE = "Paris"
        const val HOTELS_IN_SNIPPET = "Hotels in"
        const val NO_HOTELS = "No hotels found."
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
