package com.vayunmathur.maps.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.maps.data.MapLinkParser
import com.vayunmathur.maps.domain.RouteService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * External link intent E2E: cold-start and warm-start (`singleTop`) handling of
 * `geo:`, `google.navigation:`, and Google Maps web links (`/place/`,
 * `/search/`, `/dir/`), plus malformed-link resilience and parser coverage.
 */
@RunWith(AndroidJUnit4::class)
class MapsIntentLinkE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    private fun prepareOfflineEnvironment() {
        MapsE2eHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        MapsE2eHarness.installOfflineArchiveStub(targetContext)
        MapsE2eHarness.installOfflinePoiFixture(targetContext)
        MapsE2eHarness.resetAppState(targetContext, consentAsked = true, googleServices = false)
    }

    @Test
    fun geoIntent_labelledPoint_opensPlaceSheetWithActions() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "geo:0,0?q=37.7749,-122.4194(Golden Gate Bridge)&z=16",
        )
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "labelled geo: intent never opened PlaceSheet with label",
            device.wait(Until.findObject(By.text("Golden Gate Bridge")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "PlaceSheet missing Directions action",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "PlaceSheet missing Share action",
            device.wait(Until.findObject(By.text("Share")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "PlaceSheet missing Save action",
            device.wait(Until.findObject(By.text("Save")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun geoIntent_barePointAwayFromPois_fallsBackToDroppedPin() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(targetContext, "geo:37.8199,-122.4783?z=15")
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "bare geo: point never opened Dropped pin PlaceSheet",
            device.wait(Until.findObject(By.text("Dropped pin")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Dropped pin sheet missing Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun geoIntent_barePointAtFixturePoi_reverseGeocodesOffline() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "geo:${MapsE2eHarness.FIXTURE_CAFE_LAT},${MapsE2eHarness.FIXTURE_CAFE_LON}",
        )
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "offline reverse geocode did not resolve nearby fixture POI",
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.FIXTURE_CAFE_NAME)),
                MapsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "reverse-geocoded PlaceSheet missing Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun geoIntent_queryOnly_selectsOfflinePoi() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(targetContext, "geo:0,0?q=Harbor%20Bistro")
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "geo: query intent did not select offline fixture POI",
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.FIXTURE_RESTAURANT_NAME)),
                MapsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "PlaceSheet missing Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun googleMapsPlaceWebLink_opensPlaceSheet() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "https://www.google.com/maps/place/Ferry+Building/@37.7955,-122.3937,16z",
        )
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "Google Maps /place/ link never opened PlaceSheet",
            device.wait(Until.findObject(By.text("Ferry Building")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "PlaceSheet missing Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun googleMapsSearchWebLink_selectsOfflinePoi() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "https://www.google.com/maps/search/Civic+Park/@34.056,-118.246,15z",
        )
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "Google Maps /search/ link did not select offline fixture POI",
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.FIXTURE_PARK_NAME)),
                MapsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "PlaceSheet missing Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun googleNavigationIntent_offlineWithoutGraph_fallsBackToDestinationPlaceSheet() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "google.navigation:q=37.7749,-122.4194&mode=w",
        )
        MapsE2eHarness.assertGatesCleared(device)

        // Without a live GPS fix or routing graph, navigateTo waits up to 8s
        // for a fix and then falls back to opening the destination PlaceSheet.
        assertNotNull(
            "google.navigation: link did not fall back to destination PlaceSheet",
            device.wait(Until.findObject(By.text("Dropped pin")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "fallback PlaceSheet missing Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun googleMapsDirWebLink_offlineWithoutGraph_fallsBackToDestinationPlaceSheet() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "https://www.google.com/maps/dir/?api=1&destination=37.8080,-122.4177&travelmode=driving",
        )
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "Google Maps /dir/ link did not fall back to destination PlaceSheet",
            device.wait(Until.findObject(By.text("Dropped pin")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "fallback PlaceSheet missing Directions",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun warmStart_singleTopGeoIntent_updatesSelectedPlace() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "geo:0,0?q=37.7749,-122.4194(Golden Gate Bridge)",
            clearTask = true,
        )
        assertNotNull(
            "initial geo: intent never opened",
            device.wait(Until.findObject(By.text("Golden Gate Bridge")), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Warm-start onNewIntent delivery into the existing singleTop Activity.
        MapsE2eHarness.launchViewIntent(
            targetContext,
            "geo:0,0?q=37.8024,-122.4058(Coit Tower)",
            clearTask = false,
        )
        assertNotNull(
            "warm-start geo: intent did not update PlaceSheet to Coit Tower",
            MapsE2eHarness.waitText(device, "Coit Tower", MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun malformedGeoIntent_ignoredWithoutCrash() {
        prepareOfflineEnvironment()
        MapsE2eHarness.launchViewIntent(targetContext, "geo:not-a-valid-coordinate")
        MapsE2eHarness.assertGatesCleared(device)

        assertNotNull(
            "browse map did not remain usable after malformed geo: intent",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun mapLinkParser_allSupportedSchemesAndEdgeCases() {
        val labelledGeo = MapLinkParser.parse("geo:0,0?q=37.7749,-122.4194(Pier%2039)&z=17")
        assertNotNull(labelledGeo)
        assertEquals("Pier 39", labelledGeo!!.query)
        assertEquals(37.7749, labelledGeo.lat!!, 1e-6)
        assertEquals(-122.4194, labelledGeo.lng!!, 1e-6)
        assertEquals(17.0, labelledGeo.zoom!!, 1e-6)
        assertFalse(labelledGeo.navigate)

        val navWalk = MapLinkParser.parse("google.navigation:q=38.5,-121.7&mode=w")
        assertNotNull(navWalk)
        assertTrue(navWalk!!.navigate)
        assertEquals(RouteService.TravelMode.WALK, navWalk.mode)
        assertEquals(38.5, navWalk.lat!!, 1e-6)
        assertEquals(-121.7, navWalk.lng!!, 1e-6)

        val navBike = MapLinkParser.parse("google.navigation:q=Golden+Gate&mode=b")
        assertNotNull(navBike)
        assertTrue(navBike!!.navigate)
        assertEquals(RouteService.TravelMode.BICYCLE, navBike.mode)
        assertEquals("Golden Gate", navBike.query)

        val dirTransit =
            MapLinkParser.parse(
                "https://www.google.com/maps/dir/?api=1&destination=Union+Station&travelmode=transit",
            )
        assertNotNull(dirTransit)
        assertTrue(dirTransit!!.navigate)
        assertEquals(RouteService.TravelMode.TRANSIT, dirTransit.mode)
        assertEquals("Union Station", dirTransit.query)

        val searchWeb = MapLinkParser.parse("https://www.google.com/maps/search/coffee/@37.77,-122.41,15z")
        assertNotNull(searchWeb)
        assertTrue(searchWeb!!.isSearch)
        assertEquals("coffee", searchWeb.query)
        assertEquals(15.0, searchWeb.zoom!!, 1e-6)

        assertNull(MapLinkParser.parse(""))
        assertNull(MapLinkParser.parse("geo:999.0,999.0"))
        assertNull(MapLinkParser.parse("https://example.com/not-maps"))
    }
}
