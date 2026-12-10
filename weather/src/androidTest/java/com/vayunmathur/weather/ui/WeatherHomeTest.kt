package com.vayunmathur.weather.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: launch onto the home empty state, open location search, typing shows no match.
 *
 * Weather lands on its home list; a fresh install has no saved locations, so the empty-state
 * headline is always composed first. Tapping Add a location opens the on-device place search
 * (no network needed), and typing a nonsense query lands on the stable no-matches empty state,
 * proving the search round-trip worked without a crash.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class WeatherHomeTest {

    @Test
    fun locationSearch_typeNonsense_showsNoMatches() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        // Past the permission screen: the gate wall never appears and the empty state shows.
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "empty state never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(EMPTY_STATE_HEADLINE)), CONTENT_TIMEOUT_MS),
        )

        // Core interaction: open location search.
        val addLocation = device.wait(Until.findObject(By.text(ADD_LOCATION_BUTTON)), SHORT_TIMEOUT_MS)
        assertNotNull("add location button never appeared", addLocation)
        addLocation!!.click()
        assertNotNull(
            "location search never opened after tapping Add a location",
            device.wait(Until.findObject(By.text(SEARCH_FIELD_HINT)), CONTENT_TIMEOUT_MS),
        )

        // Type a nonsense query; the on-device search answers with its empty state.
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        val cityField = fields?.firstOrNull()
        assertNotNull("city search field never appeared", cityField)
        cityField!!.click()
        cityField.setText(NONSENSE_QUERY)
        assertNotNull(
            "no-matches state never appeared after typing",
            device.wait(Until.findObject(By.text(NO_MATCHES_LABEL)), CONTENT_TIMEOUT_MS),
        )
        // Still alive in front: the process did not crash after the search round-trip.
        assertEquals(packageName, device.currentPackageName)
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the permission stays ungranted and the
                // content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val EMPTY_STATE_HEADLINE = "No locations yet"
        private const val ADD_LOCATION_BUTTON = "Add a location"
        private const val SEARCH_FIELD_HINT = "Search"
        private const val NO_MATCHES_LABEL = "No matches"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val NONSENSE_QUERY = "zzzqqqx"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        /**
         * Special access behind some apps' gates: exact alarms + full-screen intent
         * have no pm-grantable permission, but the shell can flip their appops.
         * Ignored where the appop does not exist; the gate assertion reports it.
         */
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
