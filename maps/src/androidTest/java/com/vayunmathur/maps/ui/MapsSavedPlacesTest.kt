package com.vayunmathur.maps.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.maps.data.SavedPlace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Saved-places and lists E2E: empty state, star/unstar from PlaceSheet,
 * named-list create (Cancel + Confirm) & delete, rename saved place
 * (Cancel + Confirm), add to existing list, remove member from list,
 * inline create-and-add list, and remove saved place.
 */
@RunWith(AndroidJUnit4::class)
class MapsSavedPlacesTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    @Test
    fun savedPlaces_emptyState_showsPromptAndListsSection() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSavedPlaces(device)

        assertNotNull(
            "Saved section header missing",
            device.wait(Until.findObject(By.text("Saved")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "empty saved places prompt missing",
            device.wait(Until.findObject(By.text("Places you save appear here")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Lists section header missing",
            device.wait(Until.findObject(By.text("Lists")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "New list row missing",
            device.wait(Until.findObject(By.text("New list")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun savedPlaces_starAndUnstarFromPlaceSheet_persists() {
        MapsE2eHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        MapsE2eHarness.installOfflineArchiveStub(targetContext)
        MapsE2eHarness.installOfflinePoiFixture(targetContext)
        MapsE2eHarness.resetAppState(targetContext, consentAsked = true, googleServices = false)

        MapsE2eHarness.launchViewIntent(
            targetContext,
            "geo:0,0?q=37.7749,-122.4194(Golden Gate Bridge)",
        )
        assertNotNull(
            "PlaceSheet never opened",
            device.wait(Until.findObject(By.text("Golden Gate Bridge")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        val saveBtn = MapsE2eHarness.waitSettled(device, By.text("Save"), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Save button missing on PlaceSheet", saveBtn)
        saveBtn!!.click()
        assertNotNull(
            "Save button did not flip to Saved",
            MapsE2eHarness.waitText(device, "Saved", MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Verify the starred place is persisted on SavedPlacesPage.
        MapsE2eHarness.openSavedPlaces(device)
        assertNotNull(
            "starred place missing in Saved places",
            device.wait(Until.findObject(By.text("Golden Gate Bridge")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNull(
            "empty saved prompt should disappear once a place is saved",
            device.findObject(By.text("Places you save appear here")),
        )

        // Navigate back to PlaceSheet (SavedPlaces -> Settings -> MapPage with PlaceSheet) and unstar.
        device.pressBack()
        assertNotNull(
            "did not return to Settings",
            device.wait(Until.findObject(By.text("Map theme")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        device.pressBack()
        val savedBtn = MapsE2eHarness.waitSettled(device, By.text("Saved"), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Saved button missing on PlaceSheet after returning", savedBtn)
        savedBtn!!.click()
        assertNotNull(
            "Saved button did not flip back to Save on unstar",
            MapsE2eHarness.waitText(device, "Save", MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun savedPlaces_createList_cancelThenCreateAndDelete() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSavedPlaces(device)

        // Cancel create-list dialog leaves no list behind.
        val newList = device.wait(Until.findObject(By.text("New list")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("New list row missing", newList)
        newList!!.click()
        val cancelField =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("create-list dialog field never appeared", cancelField)
        cancelField!!.setText("CancelledList")
        val cancelBtn = device.wait(Until.findObject(By.text("Cancel")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Cancel button missing", cancelBtn)
        cancelBtn!!.click()
        assertTrue(
            "create-list dialog did not close on Cancel",
            device.wait(Until.gone(By.text("Cancel")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNull("cancelled list should not be created", device.findObject(By.text("CancelledList")))

        // Confirm create-list dialog creates the list with "0 places".
        device.wait(Until.findObject(By.text("New list")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        val nameField =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("create-list dialog never reopened", nameField)
        nameField!!.setText(LIST_NAME)
        val createBtn = device.wait(Until.findObject(By.text("Create")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Create button missing", createBtn)
        createBtn!!.click()

        assertNotNull(
            "created list never appeared",
            device.wait(Until.findObject(By.text(LIST_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "empty list count label missing",
            device.wait(Until.findObject(By.text("0 places")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Delete the list via its trailing Delete icon button and verify persistence.
        MapsE2eHarness.clickIconNearRow(device, LIST_NAME, MapsE2eHarness.DELETE_DESC)
        assertTrue(
            "list still visible after deleting",
            device.wait(Until.gone(By.text(LIST_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        device.pressBack()
        assertNotNull(
            "did not return to Settings",
            device.wait(Until.findObject(By.text("Map theme")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        val savedRow = MapsE2eHarness.scrollToText(device, "Saved places")
        assertNotNull("Saved places row missing in Settings", savedRow)
        MapsE2eHarness.waitSettled(device, By.text("Saved places"), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Saved places did not reopen",
            device.wait(Until.findObject(By.text("Lists")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNull("deleted list reappeared after reopening", device.findObject(By.text(LIST_NAME)))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun savedPlaces_renamePlace_cancelThenConfirm_persists() {
        val seedPlace =
            SavedPlace(
                name = INITIAL_PLACE_NAME,
                lat = MapsE2eHarness.FIXTURE_RESTAURANT_LAT,
                lon = MapsE2eHarness.FIXTURE_RESTAURANT_LON,
            )
        MapsE2eHarness.launchOntoMap(
            device = device,
            instrumentation = instrumentation,
            context = targetContext,
            savedPlaces = listOf(seedPlace),
        )
        MapsE2eHarness.openSavedPlaces(device)
        assertNotNull(
            "seeded saved place missing",
            device.wait(Until.findObject(By.text(INITIAL_PLACE_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Open overflow -> Rename -> Cancel preserves the original name.
        MapsE2eHarness.clickIconNearRow(device, INITIAL_PLACE_NAME, MapsE2eHarness.MORE_DESC)
        val renameItem = device.wait(Until.findObject(By.text("Rename")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Rename menu item missing", renameItem)
        renameItem!!.click()
        assertNotNull(
            "Rename dialog title missing",
            device.wait(Until.findObject(By.text("Rename place")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val cancelField =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("Rename dialog input missing", cancelField)
        cancelField!!.setText("ShouldNotApply")
        device.wait(Until.findObject(By.text("Cancel")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        assertTrue(
            "Rename dialog did not dismiss on Cancel",
            device.wait(Until.gone(By.text("Rename place")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "original name vanished after cancelling rename",
            device.wait(Until.findObject(By.text(INITIAL_PLACE_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Open overflow -> Rename -> Confirm applies and persists.
        MapsE2eHarness.clickIconNearRow(device, INITIAL_PLACE_NAME, MapsE2eHarness.MORE_DESC)
        device.wait(Until.findObject(By.text("Rename")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        val editField =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("Rename dialog input missing on reopen", editField)
        editField!!.setText(RENAMED_PLACE_NAME)
        device.wait(Until.findObject(By.text("Rename")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()

        assertNotNull(
            "renamed place never appeared",
            device.wait(Until.findObject(By.text(RENAMED_PLACE_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertTrue(
            "old place name remained after rename",
            device.wait(Until.gone(By.text(INITIAL_PLACE_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Leave and return to confirm persistence.
        device.pressBack()
        assertNotNull(
            "did not return to Settings",
            device.wait(Until.findObject(By.text("Map theme")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        assertNotNull("Saved places row missing in Settings", MapsE2eHarness.scrollToText(device, "Saved places"))
        MapsE2eHarness.waitSettled(device, By.text("Saved places"), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        assertNotNull(
            "renamed place did not persist after reopening Saved places",
            device.wait(Until.findObject(By.text(RENAMED_PLACE_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun savedPlaces_addToExistingAndNewList_removeMemberAndRemovePlace() {
        val seedPlace =
            SavedPlace(
                name = INITIAL_PLACE_NAME,
                lat = MapsE2eHarness.FIXTURE_RESTAURANT_LAT,
                lon = MapsE2eHarness.FIXTURE_RESTAURANT_LON,
            )
        MapsE2eHarness.launchOntoMap(
            device = device,
            instrumentation = instrumentation,
            context = targetContext,
            savedPlaces = listOf(seedPlace),
            savedLists = mapOf(EXISTING_LIST_NAME to emptyList()),
        )
        MapsE2eHarness.openSavedPlaces(device)

        assertNotNull(
            "existing list missing",
            device.wait(Until.findObject(By.text(EXISTING_LIST_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Add the saved place to the existing list via Add to list dialog.
        MapsE2eHarness.clickIconNearRow(device, INITIAL_PLACE_NAME, MapsE2eHarness.MORE_DESC)
        device.wait(Until.findObject(By.text("Add to list")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Add to list dialog did not open",
            device.wait(Until.findObject(By.text("Cancel")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(EXISTING_LIST_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()

        assertNotNull(
            "existing list count did not update to 1 place",
            device.wait(Until.findObject(By.text("1 place")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Remove the member from the named list using the member row's trailing Close icon.
        val listHeader = device.wait(Until.findObject(By.text(EXISTING_LIST_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("list header missing", listHeader)
        MapsE2eHarness.clickIconNearRow(
            device = device,
            rowText = INITIAL_PLACE_NAME,
            iconDesc = MapsE2eHarness.CLOSE_DESC,
            belowY = listHeader!!.visibleBounds.bottom,
        )
        assertNotNull(
            "list count did not return to 0 places after removing member",
            device.wait(Until.findObject(By.text("0 places")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Add the saved place to a brand-new list created inline inside AddSavedPlaceToListDialog.
        MapsE2eHarness.clickIconNearRow(device, INITIAL_PLACE_NAME, MapsE2eHarness.MORE_DESC)
        device.wait(Until.findObject(By.text("Add to list")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        val inlineField =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("inline new-list field missing", inlineField)
        inlineField!!.setText(INLINE_LIST_NAME)
        device.wait(Until.findObject(By.text("Create")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()

        assertNotNull(
            "inline-created list never appeared",
            MapsE2eHarness.scrollToText(device, INLINE_LIST_NAME),
        )
        assertNotNull(
            "inline-created list count did not show 1 place",
            device.wait(Until.findObject(By.text("1 place")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Remove the place from the flat Saved section via overflow -> Remove.
        MapsE2eHarness.scrollUpToText(device, "Saved")
        MapsE2eHarness.clickIconNearRow(device, INITIAL_PLACE_NAME, MapsE2eHarness.MORE_DESC)
        val removeItem = device.wait(Until.findObject(By.text("Remove")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Remove menu item missing", removeItem)
        removeItem!!.click()

        assertNotNull(
            "empty saved places prompt did not reappear after removing last saved place",
            device.wait(Until.findObject(By.text("Places you save appear here")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val LIST_NAME = "JourneyList"
        private const val EXISTING_LIST_NAME = "WeekendTrip"
        private const val INLINE_LIST_NAME = "InlinePlaces"
        private const val INITIAL_PLACE_NAME = "Harbor Bistro"
        private const val RENAMED_PLACE_NAME = "Harbor Terrace"
    }
}
