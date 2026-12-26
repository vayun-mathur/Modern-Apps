package com.vayunmathur.astronomy.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_CLOSE
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_SEARCH
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_SETTINGS
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_SKY_MAP_PREFIX
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DETERMINISTIC_LAT
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DETERMINISTIC_LON
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.assertNoText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.assertText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.assertTextContains
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.clickDesc
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.clickText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.device
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.dragSlider
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.editTextsSorted
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.ensureDeterministicLocation
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.findCheckableByText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.findSettingsSlider
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.launch
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.launchApplicationPreferences
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.navigateBackToSkyMap
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.openObjectDetailViaSearch
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.pkg
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.relaunch
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.scrollDownUntilText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.scrollUpUntilText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.setEdit
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.setSettingsCoordinateField
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.setSwitchChecked
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitDesc
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitDescContains
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitForCheckedState
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitTextContains
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitUntil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Comprehensive effect-based E2E suite for `:astronomy` covering Search (empty,
 * non-matching, clear, back, all catalog categories including non-navigable
 * constellations), ObjectDetail (Planet, Sun, normal/circumpolar/never-rises
 * Stars, Messier Deep Sky, Close & Back), Settings (Constellation dropdown,
 * all Display toggles including red Night mode, Magnitude limit & FOV sliders,
 * persistence across relaunch, manual location validation & save, GPS refresh,
 * Support section), and the `APPLICATION_PREFERENCES` entry point.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Test
    fun searchAndObjectDetails_allCatalogTypesAndRiseSetStates() {
        val device = device()
        launch(device)
        ensureDeterministicLocation(device)

        // 1. Blank query state -> no-match empty state -> clear -> Back to SkyMap.
        assertTrue("open Search", clickDesc(device, DESC_SEARCH))
        assertTrue("search EditText present", editTextsSorted(device).isNotEmpty())
        assertNoText(device, "No matching objects")

        assertTrue("type unmatched query", setEdit(device, 0, "zzznonexistentobject999"))
        assertText(device, "No matching objects")
        assertTrue("clear search query", clickDesc(device, DESC_CLOSE))
        assertNoText(device, "No matching objects")
        navigateBackToSkyMap(device)

        // 2. Non-navigable Constellation result stays on SearchScreen.
        assertTrue("reopen Search", clickDesc(device, DESC_SEARCH))
        assertTrue("search constellation", setEdit(device, 0, "Cassiopeia"))
        assertText(device, "Constellation Cas")
        assertTrue("tap constellation row", clickText(device, "Constellation Cas"))
        assertNoText(device, "Rise / Transit / Set")
        assertTrue("still on Search after tapping constellation", editTextsSorted(device).isNotEmpty())
        navigateBackToSkyMap(device)

        // 3. Planet detail (Mars) -> verify coordinates, distance, trajectory, Close -> SkyMap selection.
        openObjectDetailViaSearch(device, query = "Mars", resultSubtitle = "Planet")
        assertText(device, "Mars")
        assertText(device, "Planet")
        assertTextContains(device, "RA:")
        assertTextContains(device, "RA h:")
        assertTextContains(device, "Alt:")
        assertTextContains(device, "Mag:")
        assertTextContains(device, "Distance ")
        assertText(device, "24h path shown in yellow on map")
        assertTrue("tap Close on Mars detail", clickText(device, "Close"))
        assertNotNull("sky map returns after Close", waitDesc(device, DESC_SEARCH))
        assertNotNull("Mars selected reflected on SkyCanvas", waitDescContains(device, "Mars selected"))

        // 4. Sun detail -> Star subtitle, -26.7 magnitude, Back dismissal.
        openObjectDetailViaSearch(device, query = "Sun", resultSubtitle = "Planet")
        assertText(device, "Sun")
        assertText(device, "Star")
        assertTextContains(device, "Mag: -26.7")
        assertTextContains(device, "Distance ")
        device.pressBack()
        assertNotNull("sky map returns after Back from Sun", waitDesc(device, DESC_SEARCH))
        assertNotNull("Sun selected reflected on SkyCanvas", waitDescContains(device, "Sun selected"))

        // 5. Star details across all 3 Rise/Transit/Set branches from northern mid-latitude (37.77°N):
        //    - Sirius (Dec -16.7°): normal Rise / Transit / Set
        openObjectDetailViaSearch(device, query = "Sirius", resultSubtitle = "Star mag -1.44")
        assertText(device, "Sirius")
        assertText(device, "CMa")
        assertTextContains(device, "BV ")
        assertTextContains(device, "Rise:")
        assertTextContains(device, "Transit:")
        assertTextContains(device, "Set:")
        assertTrue("close Sirius detail", clickText(device, "Close"))
        assertNotNull(waitDesc(device, DESC_SEARCH))

        //    - Polaris (Dec +89.3°): Circumpolar — never sets
        openObjectDetailViaSearch(device, query = "Polaris", resultSubtitle = "Star mag 1.97")
        assertText(device, "Polaris")
        assertText(device, "UMi")
        assertText(device, "Circumpolar — never sets")
        assertTrue("close Polaris detail", clickText(device, "Close"))
        assertNotNull(waitDesc(device, DESC_SEARCH))

        //    - Acrux (Dec -63.1°): Never rises here
        openObjectDetailViaSearch(device, query = "Acrux", resultSubtitle = "Star mag 0.77")
        assertText(device, "Acrux")
        assertText(device, "Cru")
        assertText(device, "Never rises here")
        assertTrue("close Acrux detail", clickText(device, "Close"))
        assertNotNull(waitDesc(device, DESC_SEARCH))

        // 6. Messier Deep-Sky detail (M31 Andromeda Galaxy).
        openObjectDetailViaSearch(device, query = "M31", resultSubtitle = "galaxy")
        assertText(device, "M31 Andromeda Galaxy")
        assertText(device, "Galaxy")
        assertTextContains(device, "Mag: 3.4")
        assertTextContains(device, "Size 178 arcmin")
        assertTrue("close M31 detail", clickText(device, "Close"))
        assertNotNull("M31 selected reflected on SkyCanvas", waitDescContains(device, "M31 Andromeda Galaxy selected"))
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun settings_displayToggles_constellations_sliders_nightMode_persistAcrossRelaunch() {
        val device = device()
        launch(device)

        assertTrue("open Settings", clickDesc(device, DESC_SETTINGS))
        assertText(device, "Settings")
        assertText(device, "Display")

        try {
            // 1. Constellation mode dropdown: cycle Off -> Lines + art.
            selectConstellationMode(device, "Off")
            selectConstellationMode(device, "Lines + art")

            // 2. Flip all 4 Display toggles and verify each checked state updates.
            val gridInitial = requireSwitchChecked(device, "Coordinate grid")
            val deepInitial = requireSwitchChecked(device, "Deep sky (Messier)")
            val planetsInitial = requireSwitchChecked(device, "Planets, Sun & Moon")

            val gridTarget = !gridInitial
            val deepTarget = !deepInitial
            val planetsTarget = !planetsInitial

            setSwitchChecked(device, "Coordinate grid", gridTarget)
            setSwitchChecked(device, "Deep sky (Messier)", deepTarget)
            setSwitchChecked(device, "Planets, Sun & Moon", planetsTarget)
            setSwitchChecked(device, "Night mode (red)", true)

            // Verify red Night mode overlay does not block SkyMap navigation/interactivity.
            navigateBackToSkyMap(device)
            assertTrue("open Search under red night mode", clickDesc(device, DESC_SEARCH))
            assertTrue("search EditText reachable under night mode", editTextsSorted(device).isNotEmpty())
            navigateBackToSkyMap(device)
            assertTrue("reopen Settings under red night mode", clickDesc(device, DESC_SETTINGS))
            assertText(device, "Display")

            // 3. Magnitude limit slider (first slider, keyed by semantics description).
            val magLabelBefore = waitTextContains(device, "Magnitude limit:")?.text
            assertNotNull("Magnitude limit label", magLabelBefore)
            val magSlider = findSettingsSlider(device, labelPrefix = "Magnitude limit:", fallbackIndex = 0)
            assertNotNull("Magnitude limit slider", magSlider)
            val magValueBefore = parseFirstFloat(magLabelBefore!!) ?: 6.0f
            if (magValueBefore > 4.0f) {
                dragSlider(device, magSlider!!, startFraction = 0.75f, endFraction = 0.22f)
            } else {
                dragSlider(device, magSlider!!, startFraction = 0.25f, endFraction = 0.78f)
            }
            assertTrue(
                "Magnitude limit should change after slider drag",
                waitUntil(SHORT_TIMEOUT_MS) {
                    val now = waitTextContains(device, "Magnitude limit:", 300L)?.text
                    now != null && now != magLabelBefore
                },
            )
            val magLabelAfter = waitTextContains(device, "Magnitude limit:")!!.text

            // 4. FOV slider (second slider, keyed explicitly by "FOV:" so it never hits Magnitude limit).
            val fovLabelBefore = waitTextContains(device, "FOV:")?.text
            assertNotNull("FOV slider label", fovLabelBefore)
            val fovSlider = findSettingsSlider(device, labelPrefix = "FOV:", fallbackIndex = 1)
            assertNotNull("FOV slider", fovSlider)
            val fovValueBefore = parseFirstInt(fovLabelBefore!!) ?: 70
            if (fovValueBefore > 65) {
                dragSlider(device, fovSlider!!, startFraction = 0.65f, endFraction = 0.22f)
            } else {
                dragSlider(device, fovSlider!!, startFraction = 0.25f, endFraction = 0.78f)
            }
            assertTrue(
                "FOV should change after slider drag",
                waitUntil(SHORT_TIMEOUT_MS) {
                    val now = waitTextContains(device, "FOV:", 300L)?.text
                    now != null && now != fovLabelBefore
                },
            )
            val fovLabelAfter = waitTextContains(device, "FOV:")!!.text
            val fovAfterInt = parseFirstInt(fovLabelAfter)
            assertNotNull("parsed FOV int from '$fovLabelAfter'", fovAfterInt)

            // Confirm FOV propagates live to SkyCanvas accessibility description (±1° for toInt vs roundToInt).
            navigateBackToSkyMap(device)
            val canvasDesc = waitDescContains(device, DESC_SKY_MAP_PREFIX)?.contentDescription
            assertNotNull("SkyCanvas contentDescription", canvasDesc)
            val canvasFov = parseFieldOfViewDegrees(canvasDesc!!)
            assertNotNull("parsed FOV from SkyCanvas desc '$canvasDesc'", canvasFov)
            assertTrue(
                "SkyCanvas FOV ($canvasFov) should match Settings FOV ($fovAfterInt ± 1°)",
                abs(canvasFov!! - fovAfterInt!!) <= 1,
            )

            // Allow DataStore background writes to flush before CLEAR_TASK relaunch.
            SystemClock.sleep(500L)

            // 5. Relaunch app and assert every Display setting persisted.
            relaunch(device)
            assertTrue("open Settings after relaunch", clickDesc(device, DESC_SETTINGS))
            assertText(device, "Display")
            assertText(device, "Lines + art")
            assertTrue(
                "Coordinate grid should persist as $gridTarget",
                waitForCheckedState(device, "Coordinate grid", gridTarget),
            )
            assertTrue(
                "Deep sky should persist as $deepTarget",
                waitForCheckedState(device, "Deep sky (Messier)", deepTarget),
            )
            assertTrue(
                "Planets, Sun & Moon should persist as $planetsTarget",
                waitForCheckedState(device, "Planets, Sun & Moon", planetsTarget),
            )
            assertTrue(
                "Night mode (red) should persist as true",
                waitForCheckedState(device, "Night mode (red)", true),
            )
            assertEquals(
                "Magnitude limit persists after relaunch",
                magLabelAfter,
                waitTextContains(device, "Magnitude limit:")?.text,
            )
            assertEquals(
                "FOV persists after relaunch",
                fovLabelAfter,
                waitTextContains(device, "FOV:")?.text,
            )
            assertEquals(pkg(), device.currentPackageName)
        } finally {
            // Restore default display preferences so subsequent tests start cleanly.
            runCatching {
                if (waitText(device, "Display", 1_500L) == null) {
                    clickDesc(device, DESC_SETTINGS, 1_500L)
                }
                scrollUpUntilText(device, "Display", maxSwipes = 3)
                selectConstellationMode(device, "Lines only")
                setSwitchChecked(device, "Coordinate grid", true)
                setSwitchChecked(device, "Deep sky (Messier)", true)
                setSwitchChecked(device, "Planets, Sun & Moon", true)
                setSwitchChecked(device, "Night mode (red)", false)
                SystemClock.sleep(400L)
            }
        }
    }

    @Test
    fun settings_manualLocationValidation_save_andUseCurrentLocation() {
        val device = device()
        launch(device)

        assertTrue("open Settings", clickDesc(device, DESC_SETTINGS))
        assertText(device, "Settings")
        assertTrue("scroll to Location section", scrollDownUntilText(device, "Use current location"))
        assertText(device, "Location")

        // 1. Non-numeric latitude shows validation error and disables Save location.
        assertTrue("enter non-numeric latitude", setSettingsCoordinateField(device, index = 0, value = "north"))
        assertText(device, "Enter -90 to 90")
        scrollDownUntilText(device, "Save location")
        clickText(device, "Save location")
        assertNoText(device, "Location saved")

        // 2. Out-of-range latitude & longitude show both validation errors.
        assertTrue("enter out-of-range latitude", setSettingsCoordinateField(device, index = 0, value = "95"))
        scrollDownUntilText(device, "Save location")
        assertTrue("enter out-of-range longitude", setSettingsCoordinateField(device, index = 1, value = "200"))
        assertText(device, "Enter -90 to 90")
        assertText(device, "Enter -180 to 180")
        scrollDownUntilText(device, "Save location")
        clickText(device, "Save location")
        assertNoText(device, "Location saved")

        // 3. Valid coordinates clear errors, save, show snackbar, and survive round-trip to SkyMap.
        assertTrue("enter valid latitude", setSettingsCoordinateField(device, index = 0, value = DETERMINISTIC_LAT))
        scrollDownUntilText(device, "Save location")
        assertTrue("enter valid longitude", setSettingsCoordinateField(device, index = 1, value = DETERMINISTIC_LON))
        assertNoText(device, "Enter -90 to 90")
        assertNoText(device, "Enter -180 to 180")
        assertTrue("scroll to Save location", scrollDownUntilText(device, "Save location"))
        assertTrue("tap Save location", clickText(device, "Save location"))
        assertText(device, "Location saved", SHORT_TIMEOUT_MS)

        navigateBackToSkyMap(device)
        assertTrue("reopen Settings to verify saved coordinates", clickDesc(device, DESC_SETTINGS))
        assertTrue("scroll to Location section", scrollDownUntilText(device, "Use current location"))
        val savedFields = editTextsSorted(device)
        assertTrue("expected 2 coordinate fields", savedFields.size >= 2)
        assertTrue(
            "saved latitude should contain $DETERMINISTIC_LAT (was '${savedFields[0].text}')",
            savedFields[0].text.orEmpty().contains(DETERMINISTIC_LAT),
        )
        assertTrue(
            "saved longitude should contain $DETERMINISTIC_LON (was '${savedFields[1].text}')",
            savedFields[1].text.orEmpty().contains(DETERMINISTIC_LON),
        )

        // 4. Use current location exercises GPS lookup (updates or shows unavailable notice cleanly).
        assertTrue("tap Use current location", clickText(device, "Use current location"))
        SystemClock.sleep(800L)
        assertEquals(pkg(), device.currentPackageName)
        assertText(device, "Location")

        // 5. Support section at bottom of SettingsPage is reachable.
        assertTrue("scroll to Support / Report a problem", scrollDownUntilText(device, "Report a problem"))
        assertText(device, "Support")
        assertText(device, "Report a problem")
    }

    @Test
    fun applicationPreferencesIntent_opensSettingsDirectly_andBackReturnsToSkyMap() {
        val device = device()
        launchApplicationPreferences(device)

        assertText(device, "Settings")
        assertText(device, "Display")
        navigateBackToSkyMap(device)
        assertNotNull(
            "SkyCanvas must appear after navigating back from Settings",
            waitDescContains(device, DESC_SKY_MAP_PREFIX),
        )
        assertEquals(pkg(), device.currentPackageName)
    }

    private fun requireSwitchChecked(
        device: UiDevice,
        label: String,
    ): Boolean {
        val row = findCheckableByText(device, label)
        assertNotNull("switch row '$label' not found", row)
        return row!!.isChecked
    }

    private fun selectConstellationMode(
        device: UiDevice,
        optionLabel: String,
    ) {
        val otherOption = if (optionLabel == "Off") "Lines + art" else "Off"
        assertTrue("open Constellations dropdown", clickText(device, "Constellations"))
        assertTrue(
            "Constellations dropdown should show '$optionLabel' and '$otherOption'",
            waitUntil(SHORT_TIMEOUT_MS) {
                device.hasObject(By.text(optionLabel)) && device.hasObject(By.text(otherOption))
            },
        )
        val candidates = device.findObjects(By.text(optionLabel))
        assertTrue("option '$optionLabel' not found in dropdown", candidates.isNotEmpty())
        // Tap the last occurrence so if the row itself already displays the same label,
        // the popup menu item (drawn after/above the row) receives the click.
        candidates.last().click()
        assertTrue(
            "Constellations dropdown should close and select '$optionLabel'",
            waitUntil(SHORT_TIMEOUT_MS) {
                device.hasObject(By.text(optionLabel)) && !device.hasObject(By.text(otherOption))
            },
        )
    }

    private fun parseFirstFloat(text: String): Float? = FLOAT_REGEX.find(text)?.value?.toFloatOrNull()

    private fun parseFirstInt(text: String): Int? = INT_REGEX.find(text)?.value?.toIntOrNull()

    private fun parseFieldOfViewDegrees(description: String): Int? {
        val match = FOV_DESC_REGEX.find(description) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()
    }

    private companion object {
        private val FLOAT_REGEX = Regex("\\d+(?:\\.\\d+)?")
        private val INT_REGEX = Regex("\\d+")
        private val FOV_DESC_REGEX = Regex("field of view\\s+(\\d+)\\s+degrees")
    }
}
