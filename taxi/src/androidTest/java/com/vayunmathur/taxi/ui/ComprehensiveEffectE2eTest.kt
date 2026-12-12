package com.vayunmathur.taxi.ui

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
 * Comprehensive effect e2e for taxi.
 *
 * Destination journey: typing a fixed destination must change the
 * screen state — the geocoder search starts ("Searching…") and/or a
 * suggestion row (a non-edit-field node carrying the query) renders.
 * The test records whichever effect the platform geocoder produces;
 * it never asserts that the form merely stayed unchanged. Note the
 * app renders no empty-state text for a geocoder miss (RideInputs
 * shows only the suggestion list or the searching row), so a miss is
 * proven by the searching state having run, not by an invented label.
 *
 * Card journey: the Add-card dialog is only reachable from the
 * Accounts screen while signed in to Lyft (the "Add card" button is
 * gated on `lyftSignedIn` in AccountsScreen), and Lyft sign-in is a
 * live OAuth flow — headless it cannot be completed, so the invalid-
 * card submission cannot be reached. The closest honest effect is
 * asserted instead: the Accounts screen states the sign-in gate for
 * payment methods. See the report for the IMPOSSIBLE note.
 *
 * UiDevice polling, not compose-test (see FullE2eTest).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun destinationType_searchesAndStateChanges() {
        val device = launch()
        waitText(device, DESTINATION_PLACEHOLDER)
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("ride fields never appeared", fields)
        assertTrue("destination field missing", fields!!.size > 1)
        // Destination is the second field (pickup is the first).
        fields[1].click()
        fields[1].setText(DESTINATION_QUERY)

        // Poll for a real state change: the searching row appears, or
        // a suggestion row (non-EditText node carrying the query)
        // renders under the fields.
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        var searchingSeen = false
        var suggestionSeen = false
        while (System.currentTimeMillis() < deadline && !suggestionSeen) {
            if (device.findObject(By.text(SEARCHING)) != null) searchingSeen = true
            val matches = device.findObjects(By.textContains(DESTINATION_QUERY))
            suggestionSeen = matches.any { it.className != EDIT_TEXT_CLASS }
            if (suggestionSeen) break
            // Searching finished with no rows: the state changed (the
            // lookup ran) even though the geocoder returned nothing.
            if (searchingSeen && device.findObject(By.text(SEARCHING)) == null) break
            Thread.sleep(200)
        }
        assertTrue(
            "destination typing changed nothing: no searching state, no suggestions",
            searchingSeen || suggestionSeen,
        )
        assertEquals(device.currentPackageName, packageOf(device))
    }

    @Test
    fun accounts_signedOut_showsPaymentSignInGate() {
        val device = launch()
        clickText(device, SETTINGS_TAB)
        // AccountsScreen effect while signed out: payment methods are
        // gated behind Lyft sign-in and no Add-card affordance exists.
        waitText(device, PAYMENT_GATE_TEXT)
        assertNull(
            "Add card offered while signed out; sign-in gate missing",
            device.findObject(By.text(ADD_CARD)),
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
        waitText(device, RIDE_TAB)
        return device
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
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
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val RIDE_TAB = "Ride"
        const val SETTINGS_TAB = "Settings"
        const val DESTINATION_PLACEHOLDER = "Where to?"
        const val DESTINATION_QUERY = "Central Park"
        const val SEARCHING = "Searching…"
        const val PAYMENT_GATE_TEXT = "Sign in to Lyft to manage payments"
        const val ADD_CARD = "Add card"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
