package com.vayunmathur.maps.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E: RoutePlan travel modes + waypoint edit, Layers Transit
 * toggle, PlaceSheet actions, saved place-to-list via overflow menu, Street
 * View peg opt-in gating & offline drop honesty, and PlaceSheet Departures
 * honest fallback.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    @Test
    fun routePlan_fromPlaceSheet_switchAllTravelModesAndEditWaypoint() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        val directions = MapsE2eHarness.openPlaceSheetViaSearch(device, POI_QUERY)
        directions.click()

        for (modeLabel in listOf("Drive", "Walk", "Bicycle", "Transit")) {
            val tab = device.wait(Until.findObject(By.text(modeLabel)), MapsE2eHarness.NAV_TIMEOUT_MS)
            assertNotNull("RoutePlan never showed $modeLabel tab", tab)
        }

        // Switch through Walk, Bicycle, and Transit and assert an honest surface each time.
        for (modeLabel in listOf("Walk", "Bicycle", "Transit")) {
            MapsE2eHarness.clickText(device, modeLabel)
            val surface =
                MapsE2eHarness.waitAnyText(
                    device,
                    "No route found",
                    "Finding route…",
                    "Start Navigation",
                )
            assertNotNull("switching to $modeLabel showed no route surface or honest empty state", surface)
        }

        // Tapping the "Your location" origin waypoint opens SearchSheet to pick an origin.
        val originRow = device.wait(Until.findObject(By.text("Your location")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("WaypointList missing Your location row", originRow)
        originRow!!.click()
        val field =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("waypoint edit did not open SearchSheet", field)
        field!!.setText(MapsE2eHarness.FIXTURE_RESTAURANT_NAME)
        val pickOrigin = MapsE2eHarness.waitResultRow(device, MapsE2eHarness.FIXTURE_RESTAURANT_NAME)
        assertNotNull("offline origin candidate did not appear", pickOrigin)
        pickOrigin!!.click()

        assertNotNull(
            "WaypointList did not update origin to selected place",
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.FIXTURE_RESTAURANT_NAME)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun layers_toggleTransit_flipsAndPersistsOnReopen() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openLayers(device)
        val before = MapsE2eHarness.switchNear(device, "Transit")
        assertNotNull("Transit layer switch never appeared", before)
        val wasChecked = before!!.isChecked
        MapsE2eHarness.clickSwitch(device, before)
        assertTrue(
            "Transit switch did not flip",
            MapsE2eHarness.awaitSwitchStateNear(device, "Transit", expected = !wasChecked),
        )

        device.pressBack()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        MapsE2eHarness.openLayers(device)
        val after = MapsE2eHarness.switchNear(device, "Transit")
        assertNotNull("Transit switch missing after reopening Layers", after)
        assertEquals("Transit toggle did not persist on reopen", !wasChecked, after!!.isChecked)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun placeSheet_fromSearchResult_showsDirectionsShareAndSave() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openPlaceSheetViaSearch(device, POI_QUERY)

        assertNotNull(
            "PlaceSheet never showed Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "PlaceSheet never showed Share",
            device.wait(Until.findObject(By.text("Share")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val save = MapsE2eHarness.waitAnyText(device, "Save", "Saved")
        assertNotNull("PlaceSheet never showed its Save action", save)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun savedPlace_addToNewList_placeAppearsInList() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openPlaceSheetViaSearch(device, POI_QUERY)

        val save = MapsE2eHarness.waitSettled(device, By.text("Save"), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("PlaceSheet never showed Save", save)
        save!!.click()
        assertNotNull(
            "Save action did not flip to Saved",
            MapsE2eHarness.waitText(device, "Saved", MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        MapsE2eHarness.openSavedPlaces(device)
        assertNotNull(
            "saved place never appeared in Saved places",
            device.wait(Until.findObject(By.text(POI_QUERY)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        MapsE2eHarness.clickIconNearRow(device, POI_QUERY, MapsE2eHarness.MORE_DESC)
        val addToList = device.wait(Until.findObject(By.text("Add to list")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("saved-place menu never showed Add to list", addToList)
        addToList!!.click()

        val field =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("add-to-list dialog never showed its new-list field", field)
        field!!.setText(LIST_NAME)
        val create = device.wait(Until.findObject(By.text("Create")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("add-to-list dialog never showed Create", create)
        create!!.click()

        assertNotNull(
            "created list never appeared in Saved places",
            MapsE2eHarness.scrollToText(device, LIST_NAME),
        )
        assertNotNull(
            "created list count did not show 1 place",
            device.wait(Until.findObject(By.text("1 place")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun streetView_pegGatedOnGoogleServices_andDropShowsHonestState() {
        // Default (Google services OFF): peg must not render at all.
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext, googleServices = false)
        assertNull(
            "Street View peg must stay hidden when Google services is off",
            device.wait(
                Until.findObject(By.desc(MapsE2eHarness.STREET_VIEW_PEG_DESC)),
                MapsE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        // Opt-in (Google services ON): peg appears and dropping it offline reports unavailable honestly.
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext, googleServices = true)
        val peg =
            device.wait(
                Until.findObject(By.desc(MapsE2eHarness.STREET_VIEW_PEG_DESC)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("Street View peg never appeared with Google services enabled", peg)
        val start = peg!!.visibleBounds
        device.drag(
            start.centerX(),
            start.centerY(),
            device.displayWidth / 2,
            device.displayHeight / 2,
            DRAG_STEPS,
        )
        val honest =
            MapsE2eHarness.waitAnyText(
                device,
                "Street View is not available here",
                "Loading…",
                "Street View",
            )
        assertNotNull("dropping the Street View peg showed no unavailable or viewer state", honest)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun departures_fromPlaceSheet_showsBoardOrHonestFallback() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openPlaceSheetViaSearch(device, POI_QUERY)

        val departures = device.wait(Until.findObject(By.text("Departures")), MapsE2eHarness.SHORT_TIMEOUT_MS)
        if (departures != null) {
            departures.click()
            val board =
                MapsE2eHarness.waitAnyText(
                    device,
                    "Departures",
                    "No upcoming departures",
                    "Departures unavailable",
                    "Loading departures…",
                )
            assertNotNull("Departures board showed no board or honest unavailable state", board)
        } else {
            // Non-station POIs omit the Departures row; PlaceSheet stays up honestly with Directions.
            assertNotNull(
                "PlaceSheet closed instead of staying honest without a Departures row",
                device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val DRAG_STEPS = 40
        private const val POI_QUERY = MapsE2eHarness.FIXTURE_CAFE_NAME
        private const val LIST_NAME = "E2EGapList"
    }
}
