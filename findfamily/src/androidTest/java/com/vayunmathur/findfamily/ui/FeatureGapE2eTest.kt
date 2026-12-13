package com.vayunmathur.findfamily.ui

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
import com.vayunmathur.findfamily.BuildConfig
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e (device-level, UiDevice polling — see ComprehensiveE2eTest
 * for why not compose-test): a seeded person's sheet and history, adding a
 * waypoint through the UI, the share-link dialog's empty-title gate, the
 * dev-only tracker dialog, and the missing-features dialog when reachable.
 *
 * Not covered by ComprehensiveE2eTest, which only covers add-person bad
 * code, a repository-seeded waypoint rendering, and a sharing toggle.
 * People are seeded through [FindFamilyRepository.upsertUser] (the same
 * Room seam the comprehensive test uses for waypoints) as
 * MUTUAL_CONNECTION so they land in the family list. Every asserted string
 * is verified against src/main (Route.kt, strings.xml, MainFabOverlay,
 * PersonSheet/PersonDetailSheet, PersonHistoryContent, WaypointSheet,
 * AddLinkDialog, AddTrackerDialog, MissingFeaturesDialog): the tracker FAB
 * item exists only under BuildConfig.DEV_BUILD, and MissingFeaturesDialog
 * has no manual entry point — Navigation auto-pushes it when the view
 * model reports missing features, so that test asserts it only when it
 * actually appears and otherwise asserts the honest home surface.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }
    private fun grantAll() {
        val ua = instrumentation.uiAutomation; val pm = targetContext.packageManager
        val info = try { pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) } catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package not installed", e) }
        for (p in info.requestedPermissions.orEmpty()) try { ua.executeShellCommand("pm grant $packageName $p").close() } catch (e: Exception) {}
        for (c in SPECIAL) try { ua.executeShellCommand(c.format(packageName)).close() } catch (e: Exception) {}
    }
    private fun waitText(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), timeout)
        assertNotNull("never appeared: $text", o); return o!!
    }
    private fun waitTextContains(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.textContains(text)), timeout)
        assertNotNull("never appeared (contains): $text", o); return o!!
    }
    private fun waitDesc(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.desc(text)), timeout)
        assertNotNull("never appeared desc: $text", o); return o!!
    }
    private fun waitAny(vararg texts: String, timeout: Long = TIMEOUT_MS): String {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }
    private fun clickText(text: String) {
        val o = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 3000)
        if (clickable != null) clickable.click() else { val b = o.visibleBounds; device.click(b.centerX(), b.centerY()) }
        Thread.sleep(700)
    }
    private fun clickDesc(text: String) { waitDesc(text).click(); Thread.sleep(700) }
    private fun clickTextIfPresent(text: String, waitMs: Long = 3000): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), waitMs) ?: return false
        val b = o.visibleBounds; device.click(b.centerX(), b.centerY()); Thread.sleep(700); return true
    }
    private fun clickDescIfPresent(text: String, waitMs: Long = 3000): Boolean {
        val o = device.wait(Until.findObject(By.desc(text)), waitMs) ?: return false
        o.click(); Thread.sleep(700); return true
    }
    private fun fillField(index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields); assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click(); fields[index].setText(value); Thread.sleep(400)
    }
    private fun fillFieldIfPresent(index: Int, value: String): Boolean {
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        if (fields.size <= index) return false
        fields[index].click(); fields[index].setText(value); Thread.sleep(400); return true
    }
    private fun swipeUp() { device.swipe(device.displayWidth/2, (device.displayHeight*0.75).toInt(), device.displayWidth/2, (device.displayHeight*0.35).toInt(), 20); Thread.sleep(400) }
    private fun scrollToText(text: String): UiObject2 {
        repeat(8) { device.findObject(By.text(text))?.let { return it }; swipeUp() }
        return waitText(text, 3000)
    }

    // ---- Feature-gap helpers ----

    private suspend fun seedPerson(repo: FindFamilyRepository): Long = repo.upsertUser(
        User(
            name = SEEDED_PERSON,
            photo = null,
            locationName = "Unknown Location",
            sendingEnabled = true,
            requestStatus = RequestStatus.MUTUAL_CONNECTION,
        ),
    )

    private suspend fun deletePerson(repo: FindFamilyRepository, id: Long) {
        repo.deleteUser(
            User(
                name = SEEDED_PERSON,
                photo = null,
                locationName = "Unknown Location",
                sendingEnabled = true,
                requestStatus = RequestStatus.MUTUAL_CONNECTION,
                id = id,
            ),
        )
    }

    private fun waitHome() {
        waitAny("Saved Places", "No family yet. Tap + to add a person.", SEEDED_PERSON, "Find Family")
    }

    /** Opens the map FAB add-menu (MainFabOverlay) and taps one item by its text. */
    private fun openAddMenuItem(item: String) {
        if (device.findObject(By.text(item)) == null) {
            val opened = clickDescIfPresent("Open add menu", 5000) || clickDescIfPresent("Add", 3000)
            assertTrue("add menu never opened for $item", opened)
        }
        clickText(item)
    }

    private fun openSeededPersonSheet() {
        waitHome()
        scrollToText(SEEDED_PERSON)
        clickText(SEEDED_PERSON)
        // PersonSheet replaces the family list in the bottom panel.
        waitText(SEEDED_PERSON)
    }

    @Test fun personSheet_seededPerson_showsNameAndActions() = runBlocking {
        val repo = FindFamilyRepository.get(targetContext)
        val id = seedPerson(repo)
        try {
            launch()
            openSeededPersonSheet()
            // PersonDetailSheet actions for another person.
            scrollToText("Change connected contact")
            waitText("Delete person")
            assertNotNull(
                "history action missing while a person is selected",
                device.wait(Until.findObject(By.desc("Show location history")), TIMEOUT_MS),
            )
            assertEquals(packageName, device.currentPackageName)
        } finally { deletePerson(repo, id) }
        Unit
    }

    @Test fun waypointAdd_viaUi_rendersUnderSavedPlaces() = runBlocking {
        val repo = FindFamilyRepository.get(targetContext)
        try {
            launch(); waitHome()
            // FAB menu item fab_location="Location" pushes Route.WaypointSheet(0).
            openAddMenuItem("Location")
            // WaypointSheetContent: Name (library-ui) + Radius (preset "100").
            waitText("Name")
            fillField(0, SEEDED_PLACE_UI)
            // Save button is android.R.string.ok ("OK"); saving pops to the list.
            clickText("OK")
            scrollToText("Saved Places")
            waitText(SEEDED_PLACE_UI)
            // Effect in the repository, not just on screen.
            assertTrue(
                "waypoint not persisted",
                repo.waypointStore.getAll().any { it.name == SEEDED_PLACE_UI },
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            repo.waypointStore.getAll().filter { it.name == SEEDED_PLACE_UI }.forEach { repo.waypointStore.delete(it) }
        }
        Unit
    }

    @Test fun personHistory_fromPersonSheet_showsHistoryTitle() = runBlocking {
        val repo = FindFamilyRepository.get(targetContext)
        val id = seedPerson(repo)
        try {
            launch()
            openSeededPersonSheet()
            // While a person is selected the FAB is the history action
            // (fab_history_content_description="Show location history").
            clickDesc("Show location history")
            // PersonHistoryContent: AppScaffold title history_title="History: %1$s".
            waitText("History: $SEEDED_PERSON")
            waitAny("-5m", "+5m", "-1m")
            assertEquals(packageName, device.currentPackageName)
        } finally { deletePerson(repo, id) }
        Unit
    }

    @Test fun addLinkDialog_emptyTitle_createDisabledOrStaysOpen() = runBlocking {
        val repo = FindFamilyRepository.get(targetContext)
        val before = repo.temporaryLinks.first().size
        launch(); waitHome()
        // FAB menu item fab_link="Link" pushes Route.AddLinkDialog.
        openAddMenuItem("Link")
        // AddLinkDialog: add_link_title="Share via link", Title field empty.
        waitText("Share via link")
        waitText("Title")
        val create = waitText("Create Temporary Link")
        if (create.isEnabled) {
            // Enabled-looking node whose handler no-ops on a blank title:
            // the honest effect is the dialog staying open, no link made.
            val b = create.visibleBounds; device.click(b.centerX(), b.centerY()); Thread.sleep(700)
            assertNotNull(
                "link dialog closed on an empty title",
                device.wait(Until.findObject(By.text("Share via link")), 3000),
            )
        } else {
            assertFalse("Create Temporary Link must be disabled for an empty title", create.isEnabled)
        }
        assertEquals("empty title created a link", before, repo.temporaryLinks.first().size)
        assertEquals(packageName, device.currentPackageName)
        Unit
    }

    @Test fun trackerDialog_devOnly_showsScanningOrIsAbsentFromMenu() {
        launch(); waitHome()
        if (device.findObject(By.text("Tracker")) == null) {
            val opened = clickDescIfPresent("Open add menu", 5000) || clickDescIfPresent("Add", 3000)
            assertTrue("add menu never opened", opened)
        }
        if (BuildConfig.DEV_BUILD) {
            // FAB tracker item (fab_tracker="Tracker", DEV_BUILD only) pushes
            // Route.AddTrackerDialog: add_tracker_title + scanning state.
            clickText("Tracker")
            waitText("Add tracker")
            waitAny("Scanning for trackers…", "Put tracker in pairing mode, then tap it.")
            clickText("Cancel")
            assertNull(
                "tracker dialog did not dismiss on Cancel",
                device.wait(Until.findObject(By.text("Add tracker")), 3000),
            )
        } else {
            // Release/dev-variant seam: no tracker item in the menu at all.
            assertNull(
                "Tracker must not be offered outside DEV_BUILD",
                device.wait(Until.findObject(By.text("Tracker")), 3000),
            )
            waitText("Person")
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun missingFeaturesDialog_whenReachable_showsRequiredFeaturesText() {
        launch()
        // No manual entry point: Navigation auto-pushes Route.MissingFeaturesDialog
        // when the view model reports missing features on this device.
        val dialog = device.wait(Until.findObject(By.text("Required Features Disabled")), 8000)
        if (dialog != null) {
            waitText("Enable Network Location and Geocoder to continue.")
            clickText("OK")
            assertNull(
                "missing-features dialog did not dismiss on OK",
                device.wait(Until.findObject(By.text("Required Features Disabled")), 3000),
            )
        } else {
            // Not reachable on this device: the honest home surface is the effect.
            waitHome()
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")
        const val SEEDED_PERSON = "E2E Alice"
        const val SEEDED_PLACE_UI = "E2E UI Place"
    }
}
