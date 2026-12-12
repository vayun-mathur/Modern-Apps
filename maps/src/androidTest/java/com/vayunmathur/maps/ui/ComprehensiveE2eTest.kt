package com.vayunmathur.maps.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.maps.data.SavedPlaceStore
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive e2e: offline POI search effect, saved-places
 * create+delete, and a settings toggle that persists across leaving
 * and returning.
 *
 * Assertions are on EFFECTS: a search RESULT ROW (a non-field node
 * carrying the query text) rather than the idle prompt disappearing, a
 * created list that is then deleted and gone, and a switch whose
 * checked state is flipped after navigating away and back. The
 * saved-list cleanup also removes the test list from the store
 * directly so reruns start clean.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        runCatching {
            val store = SavedPlaceStore(DataStoreUtils.getInstance(targetContext))
            runBlocking { store.updateLists { lists -> lists - LIST_NAME } }
        }
    }

    // ------------------------------------------------------------------
    // Offline POI search: a result row appears for a known place.
    // ------------------------------------------------------------------

    @Test
    fun searchKnownPoi_resultRowAppears() {
        launchOntoMap()
        val pill = device.wait(Until.findObject(By.text(SEARCH_PILL)), CONTENT_TIMEOUT_MS)
        assertNotNull("map search pill never appeared", pill)
        pill!!.click()

        assertNotNull(
            "search sheet never opened",
            device.wait(Until.findObject(By.text(IDLE_PROMPT)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), GATE_TIMEOUT_MS)
        assertNotNull("search field never appeared", field)
        field!!.click()
        field.setText(POI_QUERY)

        val row = waitResultRow(POI_QUERY, SEARCH_TIMEOUT_MS)
        assertNotNull("no offline POI result row appeared for $POI_QUERY", row)
        assertTrue(
            "idle prompt still showing after a result row appeared",
            device.findObject(By.text(IDLE_PROMPT)) == null,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Saved places: create a list, then delete it, both in the UI.
    // ------------------------------------------------------------------

    @Test
    fun savedPlaces_createListThenDelete_listGone() {
        launchOntoMap()
        openSavedPlaces()

        // Clean slate for reruns: delete a leftover test list first.
        device.findObject(By.text(LIST_NAME))?.let { deleteListRow(it) }

        val newList = device.wait(Until.findObject(By.text(NEW_LIST_ROW)), NAV_TIMEOUT_MS)
        assertNotNull("new-list row never appeared", newList)
        newList!!.click()
        val nameField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), NAV_TIMEOUT_MS)
        assertNotNull("new-list dialog never opened", nameField)
        nameField!!.setText(LIST_NAME)
        val create = device.wait(Until.findObject(By.text(CREATE_BUTTON)), NAV_TIMEOUT_MS)
        assertNotNull("create button never appeared", create)
        create!!.click()

        val created = device.wait(Until.findObject(By.text(LIST_NAME)), NAV_TIMEOUT_MS)
        assertNotNull("created list never appeared", created)

        deleteListRow(created!!)
        assertTrue(
            "list still visible after deleting it",
            device.wait(Until.gone(By.text(LIST_NAME)), NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Settings: toggle persists after leaving and returning.
    // ------------------------------------------------------------------

    @Test
    fun settings_toggleVoiceGuidance_persistsAfterLeavingAndReturning() {
        launchOntoMap()
        openSettings()
        val before = voiceGuidanceSwitch()
        assertNotNull("voice-guidance switch never appeared", before)
        val wasChecked = before!!.isChecked

        try {
            clickSwitch(before)
            val flipped = awaitSwitchStateNear(VOICE_GUIDANCE_ROW, expected = !wasChecked)
            assertTrue("switch did not flip after tapping it", flipped)

            device.pressBack()
            Thread.sleep(SETTLE_MS)
            openSettings()
            val after = voiceGuidanceSwitch()
            assertNotNull("voice-guidance switch missing after returning", after)
            assertEquals(
                "toggle did not persist after leaving and returning",
                !wasChecked,
                after!!.isChecked,
            )
        } finally {
            // Restore the original value through the UI if it is flipped.
            val current = runCatching { voiceGuidanceSwitch() }.getOrNull()
            if (current != null && current.isChecked != wasChecked) {
                runCatching { clickSwitch(current) }
            }
        }
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Navigation helpers
    // ------------------------------------------------------------------

    private fun launchOntoMap() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        device.wait(Until.gone(By.text(DOWNLOAD_GATE_TITLE)), CONTENT_TIMEOUT_MS)
        assertNull(
            "location gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(LOCATION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "map search pill never appeared",
            device.wait(Until.findObject(By.text(SEARCH_PILL)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun openSettings() {
        val gear = device.wait(Until.findObject(By.desc(SETTINGS_DESC)), NAV_TIMEOUT_MS)
        assertNotNull("settings gear never appeared", gear)
        gear!!.click()
        assertNotNull(
            "settings never opened",
            device.wait(Until.findObject(By.text(MAP_THEME_ROW)), NAV_TIMEOUT_MS),
        )
    }

    private fun openSavedPlaces() {
        openSettings()
        val savedRow = device.wait(Until.findObject(By.text(SAVED_PLACES_TITLE)), NAV_TIMEOUT_MS)
        assertNotNull("saved-places row never appeared", savedRow)
        savedRow!!.click()
        assertNotNull(
            "saved-places page never opened",
            device.wait(Until.findObject(By.text(LISTS_HEADER)), NAV_TIMEOUT_MS),
        )
    }

    /** Deletes a named list via the trash button trailing its row. */
    private fun deleteListRow(row: UiObject2) {
        val bounds = row.visibleBounds
        // The delete IconButton trails the row: tap its right edge.
        device.click(bounds.right - DELETE_BUTTON_INSET_PX, bounds.centerY())
        Thread.sleep(SETTLE_MS)
    }

    /** The switch whose centre is vertically closest to the voice-guidance row. */
    private fun voiceGuidanceSwitch(): UiObject2? {
        val row = device.wait(Until.findObject(By.text(VOICE_GUIDANCE_ROW)), NAV_TIMEOUT_MS)
            ?: return null
        val switches = device.findObjects(By.checkable(true)).orEmpty()
            .filter { it.isChecked || true }
        return switches.minByOrNull { kotlin.math.abs(it.visibleBounds.centerY() - row.visibleBounds.centerY()) }
    }

    private fun awaitSwitchStateNear(rowText: String, expected: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + NAV_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val row = device.findObject(By.text(rowText)) ?: break
            val switches = device.findObjects(By.checkable(true)).orEmpty()
            val nearest = switches.minByOrNull {
                kotlin.math.abs(it.visibleBounds.centerY() - row.visibleBounds.centerY())
            }
            if (nearest != null && nearest.isChecked == expected) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    private fun clickSwitch(switch: UiObject2) {
        val b = switch.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    /** First non-field result node containing [query]. */
    private fun waitResultRow(query: String, timeoutMs: Long): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val rows = device.findObjects(By.textContains(query)).orEmpty()
                .filter { it.className != EDIT_TEXT_CLASS }
            if (rows.isNotEmpty()) return rows.first()
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun grantAll() {
        val uiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = try {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 300_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val NAV_TIMEOUT_MS = 30_000L
        private const val SEARCH_TIMEOUT_MS = 120_000L
        private const val SETTLE_MS = 600L
        private const val POLL_MS = 250L
        private const val DELETE_BUTTON_INSET_PX = 48

        private const val SEARCH_PILL = "Search."
        private const val IDLE_PROMPT = "Type at least 2 characters to search"
        private const val POI_QUERY = "Berlin"
        private const val SETTINGS_DESC = "Settings"
        private const val MAP_THEME_ROW = "Map theme"
        private const val VOICE_GUIDANCE_ROW = "Voice guidance"
        private const val SAVED_PLACES_TITLE = "Saved places"
        private const val LISTS_HEADER = "Lists"
        private const val NEW_LIST_ROW = "New list"
        private const val CREATE_BUTTON = "Create"
        private const val LIST_NAME = "E2EJourneyList"
        private const val DOWNLOAD_GATE_TITLE = "Initializing System"
        private const val LOCATION_GATE_TITLE = "Grant Location Permission"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
