package com.vayunmathur.travel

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
 * Feature-gap e2e for Travel: OfferReview/Passengers, Trips, Settings,
 * stays detail.
 *
 * Mirrors ui/TravelHomeTest + ui/ComprehensiveEffectE2eTest: launcher-intent
 * launch after granting every requested permission, then UiDevice text
 * polling (no compose-test; see TravelHomeTest for why). Home bottom bar is
 * Flights/Stays; Settings opens from the top-bar settings icon.
 *
 * Honest-only gaps: TravelApi is a Kotlin `object` over the real
 * api.maproj.org proxy (network/TravelApi.kt) with no override/fake seam,
 * so no offer can be seeded from androidTest. OfferReview/Passengers and
 * StayDetail (which need a live offer/result row) therefore assert the
 * honest results journey (results title, empty state, or surfaced error)
 * instead of faking a booking flow. Trips likewise has no UI entry until a
 * trip exists (HomeScreen only shows "My trips" when trips.isNotEmpty()).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun offerReviewPassengers_honestOnly_noFakeApiSeam_resultsJourney() {
        val device = launch()
        fillEditText(device, 0, ORIGIN_CODE)
        fillEditText(device, 1, DESTINATION_CODE)
        pickRange(device, DEPART_LABEL)
        clickText(device, SEARCH_FLIGHTS)
        // Effect: the form is left behind for a results/empty/error surface.
        // Without a reachable backend offer there is no row to open
        // OfferReview (Route.OfferReview) or Passengers from — honest-only.
        val landed = waitAny(device, RESULTS_SNIPPET, NO_FLIGHTS, NO_FLIGHTS_FOR_LEG)
        assertTrue("unexpected results surface: $landed", landed.isNotEmpty())
        assertNull(
            "search form still showing after submit",
            device.findObject(By.text(SEARCH_FLIGHTS)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun tripsScreen_honestOnly_noTripsSeeded_noEntryOnFreshHome() {
        val device = launch()
        // Route.Trips is only pushed from the "My trips" affordance, which
        // HomeScreen renders only when a booked trip exists. With no seeded
        // trip (Room is not writable from androidTest) the honest fresh-home
        // state has no Trips entry; never fake one.
        assertNull(
            "My trips entry appeared with no booked trips",
            device.findObject(By.text(MY_TRIPS)),
        )
        waitText(device, FLIGHTS_TAB)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun settings_fromHomeIcon_showsFrequentFlyerAndProfiles() {
        val device = launch()
        clickSettingsIcon(device)
        waitText(device, SETTINGS_TITLE)
        waitText(device, FREQUENT_FLYER)
        waitText(device, BOOKING_PROFILES)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun staysDetail_honestOnly_viaStaySearchEmptyResults() {
        val device = launch()
        clickText(device, STAYS_TAB)
        waitText(device, SEARCH_HOTELS)
        fillEditText(device, 0, STAY_PLACE)
        pickRange(device, CHECK_IN_LABEL)
        clickText(device, SEARCH_HOTELS)
        // StayDetail (Route.StayDetail) needs a result row; headless the
        // honest terminal states are the results title or the empty state.
        val landed = waitAny(device, HOTELS_IN_SNIPPET, NO_HOTELS)
        assertTrue("unexpected stays surface: $landed", landed.isNotEmpty())
        assertNull(
            "stays form still showing after submit",
            device.findObject(By.text(SEARCH_HOTELS)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Launch + UiAutomator helpers (pattern copied from TravelHomeTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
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
        waitText(device, FLIGHTS_TAB)
        return device
    }

    private fun clickSettingsIcon(device: UiDevice) {
        // Icon-only top-bar action: content description first, else the
        // clickable node nearest the top-end of the app bar.
        device.wait(Until.findObject(By.desc(SETTINGS_TITLE)), SHORT_MS)?.let {
            clickCenter(device, it)
            return
        }
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val candidate = device.findObjects(By.clickable(true)).orEmpty()
                .filter { it.visibleBounds.top < device.displayHeight / 6 }
                .maxByOrNull { it.visibleBounds.right }
            if (candidate != null) {
                clickCenter(device, candidate)
                return
            }
            Thread.sleep(250)
        }
        throw AssertionError("settings icon (top-end clickable) never appeared")
    }

    /** Opens the date-range picker and picks fixed days two months ahead. */
    private fun pickRange(device: UiDevice, fieldLabel: String) {
        val field = device.wait(Until.findObject(By.descContains(fieldLabel)), TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.text(fieldLabel)), TIMEOUT_MS)
        assertNotNull("date field never appeared: $fieldLabel", field)
        field!!.click()
        waitText(device, SELECT_DATES)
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
            for (text in texts) {
                if (device.findObject(By.textContains(text)) != null) return text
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
        if (clickable != null) clickable.click() else clickCenter(device, obj)
        Thread.sleep(600)
    }

    private fun clickCenter(device: UiDevice, obj: UiObject2) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun grantAll(uiAutomation: UiAutomation, packageManager: PackageManager, pkg: String) {
        val info = try {
            packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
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

    private companion object {
        const val TIMEOUT_MS = 25_000L
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val GATE_TITLE = "Grant Required Permissions"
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
        const val STAY_PLACE = "Paris"
        const val RESULTS_SNIPPET = "→"
        const val NO_FLIGHTS = "No flights found."
        const val NO_FLIGHTS_FOR_LEG = "No flights available."
        const val HOTELS_IN_SNIPPET = "Hotels in"
        const val NO_HOTELS = "No hotels found."
        const val MY_TRIPS = "My trips"
        const val SETTINGS_TITLE = "Settings"
        const val FREQUENT_FLYER = "Frequent flyer numbers"
        const val BOOKING_PROFILES = "Booking profiles"
        val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
