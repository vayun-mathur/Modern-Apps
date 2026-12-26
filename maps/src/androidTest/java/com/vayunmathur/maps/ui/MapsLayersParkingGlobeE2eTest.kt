package com.vayunmathur.maps.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.maps.data.ParkingSpot
import com.vayunmathur.maps.data.ParkingStore
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.platform.NavigationSessionManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.minutes

/**
 * Layers sheet, Parking sheet, Globe body selector, and Navigation overlay
 * E2E flows — all deterministic and fully offline without the 50 GB archive.
 */
@RunWith(AndroidJUnit4::class)
class MapsLayersParkingGlobeE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    @Test
    fun layersSheet_toggleAllAvailableLayers_persistAndSatelliteHidden() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openLayers(device)

        // Satellite is gated off while no raster tile source is hosted.
        assertNull("Satellite row should be hidden while unavailable", device.findObject(By.text("Satellite")))

        val trafficBefore = MapsE2eHarness.switchNear(device, "Traffic")!!
        val transitBefore = MapsE2eHarness.switchNear(device, "Transit")!!
        val safetyBefore = MapsE2eHarness.switchNear(device, "Safety layers")!!
        assertTrue("Traffic should default to on", trafficBefore.isChecked)
        assertFalse("Transit should default to off", transitBefore.isChecked)
        assertFalse("Safety layers should default to off", safetyBefore.isChecked)

        MapsE2eHarness.clickSwitch(device, trafficBefore)
        assertTrue(
            "Traffic did not flip off",
            MapsE2eHarness.awaitSwitchStateNear(device, "Traffic", expected = false),
        )
        MapsE2eHarness.clickSwitch(device, MapsE2eHarness.switchNear(device, "Transit")!!)
        assertTrue(
            "Transit did not flip on",
            MapsE2eHarness.awaitSwitchStateNear(device, "Transit", expected = true),
        )
        MapsE2eHarness.clickSwitch(device, MapsE2eHarness.switchNear(device, "Safety layers")!!)
        assertTrue(
            "Safety layers did not flip on",
            MapsE2eHarness.awaitSwitchStateNear(device, "Safety layers", expected = true),
        )

        // Dismiss and reopen Layers: all three toggles must persist.
        device.pressBack()
        assertTrue(
            "Layers sheet did not dismiss",
            device.wait(Until.gone(By.text("Map layers")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        MapsE2eHarness.openLayers(device)
        assertFalse("Traffic did not persist off", MapsE2eHarness.switchNear(device, "Traffic")!!.isChecked)
        assertTrue("Transit did not persist on", MapsE2eHarness.switchNear(device, "Transit")!!.isChecked)
        assertTrue("Safety layers did not persist on", MapsE2eHarness.switchNear(device, "Safety layers")!!.isChecked)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun parkingSheet_openEditNoteDirectionsAndClear() {
        val spot =
            ParkingSpot(
                lat = MapsE2eHarness.FIXTURE_CAFE_LAT,
                lon = MapsE2eHarness.FIXTURE_CAFE_LON,
                timestamp = MapsE2eHarness.FIXED_PARKING_TIMESTAMP_MS,
                note = null,
            )
        MapsE2eHarness.launchOntoMap(
            device = device,
            instrumentation = instrumentation,
            context = targetContext,
            parkingSpot = spot,
        )

        // Tapping the Parking FAB with an active spot opens ParkingSheet.
        val parkingFab =
            device.wait(
                Until.findObject(By.desc(MapsE2eHarness.PARKING_DESC)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("Parking FAB missing", parkingFab)
        parkingFab!!.click()

        assertNotNull(
            "Parking sheet title never appeared",
            device.wait(Until.findObject(By.text("Parking")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Parked timestamp text missing",
            device.wait(Until.findObject(By.textContains("Parked ")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val noteField =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("parking note field missing", noteField)
        noteField!!.click()
        noteField.setText(PARKING_NOTE)

        // Dismiss sheet (pressBack once for IME if open, again for the ModalBottomSheet).
        device.pressBack()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        if (device.findObject(By.text("Clear")) != null) {
            device.pressBack()
        }
        assertTrue(
            "Parking sheet did not dismiss",
            device.wait(Until.gone(By.text("Clear")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Reopen Parking sheet: note must have persisted.
        device.wait(Until.findObject(By.desc(MapsE2eHarness.PARKING_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        assertNotNull(
            "persisted parking note missing on reopen",
            device.wait(Until.findObject(By.text(PARKING_NOTE)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Directions from ParkingSheet opens RoutePlanSheet with "Parking" as destination.
        val directionsBtn = device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Parking Directions button missing", directionsBtn)
        directionsBtn!!.click()
        assertNotNull(
            "RoutePlanSheet did not show Drive tab from Parking Directions",
            device.wait(Until.findObject(By.text("Drive")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "WaypointList did not show Parking destination",
            device.wait(Until.findObject(By.text("Parking")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Close RoutePlanSheet, reopen ParkingSheet, and Clear the parked spot.
        device.pressBack()
        assertNotNull(
            "search pill did not return after closing RoutePlanSheet",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc(MapsE2eHarness.PARKING_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        val clearBtn = device.wait(Until.findObject(By.text("Clear")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Parking Clear button missing", clearBtn)
        clearBtn!!.click()
        assertTrue(
            "Parking sheet did not dismiss after Clear",
            device.wait(Until.gone(By.text("Clear")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        val parkingStore = ParkingStore(DataStoreUtils.getInstance(targetContext))
        assertTrue(
            "active parking spot was not cleared in ParkingStore",
            MapsE2eHarness.waitUntil { parkingStore.activeInitial() == null },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun globeBodySelector_switchesBodies_resetsOnRelaunch_andRestoresChipsWhenDisabled() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)

        // Enable Globe view in Settings and return to the map.
        MapsE2eHarness.openSettings(device)
        val globeSwitch = MapsE2eHarness.switchNear(device, "Globe view")!!
        MapsE2eHarness.clickSwitch(device, globeSwitch)
        assertTrue(
            "Globe view switch did not turn on",
            MapsE2eHarness.awaitSwitchStateNear(device, "Globe view", expected = true),
        )
        device.pressBack()

        // Below GLOBE_DETAIL_ZOOM, the category chips collapse into the Earth body switch.
        val earthChip = device.wait(Until.findObject(By.text("Earth")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Globe body selector chip 'Earth' never appeared", earthChip)
        assertNull(
            "category chips should be replaced by body dropdown on zoomed-out globe",
            device.findObject(By.text("Restaurants")),
        )

        // Open the body menu and verify all 9 celestial bodies are offered.
        earthChip!!.click()
        for (bodyName in ALL_BODIES) {
            assertNotNull(
                "body '$bodyName' missing from globe selector dropdown",
                device.wait(Until.findObject(By.text(bodyName)), MapsE2eHarness.NAV_TIMEOUT_MS),
            )
        }

        // Select Mars -> chip updates to Mars.
        device.findObject(By.text("Mars"))!!.click()
        assertNotNull(
            "body chip did not update to Mars",
            device.wait(Until.findObject(By.text("Mars")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Switch Mars -> Saturn -> chip updates to Saturn.
        device.findObject(By.text("Mars"))!!.click()
        device.wait(Until.findObject(By.text("Saturn")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        assertNotNull(
            "body chip did not update to Saturn",
            device.wait(Until.findObject(By.text("Saturn")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Body selection is session-only: a fresh Activity launch resets back to Earth.
        MapsE2eHarness.launchLauncherIntent(targetContext)
        assertNotNull(
            "body chip did not reset to Earth on relaunch",
            device.wait(Until.findObject(By.text("Earth")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Disabling Globe view in Settings restores the browse category chips.
        MapsE2eHarness.openSettings(device)
        MapsE2eHarness.clickSwitch(device, MapsE2eHarness.switchNear(device, "Globe view")!!)
        assertTrue(MapsE2eHarness.awaitSwitchStateNear(device, "Globe view", expected = false))
        device.pressBack()

        assertNotNull(
            "category chips did not return after disabling Globe view",
            device.wait(Until.findObject(By.text("Restaurants")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun navigationOverlay_activeSessionStartingAndStop_updatesMapChrome() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)

        val route =
            RouteService.Route(
                duration = 5.minutes,
                distanceMeters = 1_500.0,
                polyline =
                    listOf(
                        GeoPoint(MapsE2eHarness.FIXTURE_CAFE_LON, MapsE2eHarness.FIXTURE_CAFE_LAT),
                        GeoPoint(MapsE2eHarness.FIXTURE_RESTAURANT_LON, MapsE2eHarness.FIXTURE_RESTAURANT_LAT),
                    ),
                step =
                    listOf(
                        RouteService.Step(
                            distanceMeters = 1_500.0,
                            staticDuration = 5.minutes,
                            polyline =
                                listOf(
                                    GeoPoint(
                                        MapsE2eHarness.FIXTURE_CAFE_LON,
                                        MapsE2eHarness.FIXTURE_CAFE_LAT,
                                    ),
                                    GeoPoint(
                                        MapsE2eHarness.FIXTURE_RESTAURANT_LON,
                                        MapsE2eHarness.FIXTURE_RESTAURANT_LAT,
                                    ),
                                ),
                            navInstruction =
                                RouteService.API.NavInstruction(
                                    maneuver = RouteService.API.Maneuver.DEPART,
                                    instructions = "Head east toward Harbor Bistro",
                                ),
                            travelMode = RouteService.TravelMode.DRIVE,
                        ),
                    ),
            )
        NavigationSessionManager.init(targetContext)
        NavigationSessionManager.start(
            route = route,
            mode = RouteService.TravelMode.DRIVE,
            destination = GeoPoint(MapsE2eHarness.FIXTURE_RESTAURANT_LON, MapsE2eHarness.FIXTURE_RESTAURANT_LAT),
            destinationLabel = MapsE2eHarness.FIXTURE_RESTAURANT_NAME,
        )

        // Active navigation replaces browse chrome with the navigation overlay.
        assertNotNull(
            "navigation overlay did not appear when session started",
            MapsE2eHarness.waitAnyText(
                device,
                "Starting navigation…",
                "Head east toward Harbor Bistro",
                "You have arrived",
                timeoutMs = MapsE2eHarness.NAV_TIMEOUT_MS,
            ),
        )
        assertTrue(
            "browse search pill should hide while navigating",
            device.wait(Until.gone(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Stopping the session returns the UI cleanly to browse mode.
        NavigationSessionManager.stop()
        assertNotNull(
            "browse search pill did not return after stopping navigation",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val PARKING_NOTE = "Level 3, Bay B12"
        private val ALL_BODIES =
            listOf(
                "Earth",
                "Mercury",
                "Venus",
                "Mars",
                "Jupiter",
                "Saturn",
                "Uranus",
                "Neptune",
                "Moon",
            )
    }
}
