package com.vayunmathur.astronomy.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_SEARCH
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_SKY_MAP_PREFIX
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.assertText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.device
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.ensureDeterministicLocation
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.launch
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.openObjectDetailViaSearch
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.pkg
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitDesc
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitDescContains
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full smoke e2e test: grants every manifest permission, launches past the
 * location permission gate onto the live sky map, runs one deterministic core
 * catalog search -> detail -> back journey, and confirms the app stays alive.
 *
 * Uses UiAutomator polling (see [AstronomyE2eHarness]) because Compose Espresso
 * idle-sync reflects on removed InputManager APIs on current Android releases.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsSkyMap() {
        val device = device()
        val packageName = pkg()

        launch(device)
        assertNotNull(
            "sky canvas accessibility node never appeared",
            waitDescContains(device, DESC_SKY_MAP_PREFIX),
        )

        // Seed deterministic observer coordinates so Mars detail computes
        // Rise / Transit / Set even on headless emulators with no GPS fix.
        ensureDeterministicLocation(device)

        // Core offline interaction: Search -> Mars -> ObjectDetail -> Back -> SkyMap.
        openObjectDetailViaSearch(device, query = "Mars", resultSubtitle = "Planet")
        assertText(device, "Mars")

        device.pressBack()
        assertNotNull(
            "sky map never reappeared after Back",
            waitDesc(device, DESC_SEARCH),
        )
        assertNotNull(
            "sky map should reflect Mars selection after closing detail",
            waitDescContains(device, "Mars selected"),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
