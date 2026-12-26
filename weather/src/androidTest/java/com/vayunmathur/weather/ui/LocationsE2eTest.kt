package com.vayunmathur.weather.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.ui.WeatherE2eSupport.CATALOGUE_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONFIRM_DELETE
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONTENT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_COUNTRY
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_PARIS
import com.vayunmathur.weather.ui.WeatherE2eSupport.EDIT_TEXT_CLASS
import com.vayunmathur.weather.ui.WeatherE2eSupport.EMPTY_STATE_HEADLINE
import com.vayunmathur.weather.ui.WeatherE2eSupport.LOCATIONS_TITLE
import com.vayunmathur.weather.ui.WeatherE2eSupport.SEARCH_LOCATION_TITLE
import com.vayunmathur.weather.ui.WeatherE2eSupport.SHORT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.UNITS_BUTTON
import com.vayunmathur.weather.ui.WeatherE2eSupport.USE_CURRENT_LOCATION
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.grantAllPermissions
import com.vayunmathur.weather.ui.WeatherE2eSupport.launchApp
import com.vayunmathur.weather.ui.WeatherE2eSupport.openLocationsDrawer
import com.vayunmathur.weather.ui.WeatherE2eSupport.preparePlacesCatalogue
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedBerlin
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedParis
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitGone
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitSearchResultRow
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitUntil
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage for saved-location management and in-drawer settings
 * surfaces (Units + Backup/Restore controls; Weather has no standalone
 * Settings screen):
 * - Adding a second location from the Locations drawer via offline `places.db.br`
 * - Reordering saved locations by long-press dragging the "Reorder" handle
 * - Long-press deleting one location and deleting the last location -> empty state
 * - Current-device location label & hiding of the "Use current location" card
 * - Closing the Locations drawer via the Back button
 * - Backup/Restore warning dialog + cancel and Units regional-settings launch
 */
@RunWith(AndroidJUnit4::class)
class LocationsE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun setUp() {
        clearAllLocations(targetContext)
    }

    @After
    fun tearDown() {
        clearAllLocations(targetContext)
    }

    @Test
    fun locations_addFromDrawer_persistsAndSwitchesHome() {
        preparePlacesCatalogue(targetContext)
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded Berlin never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        openLocationsDrawer(device)

        assertNotNull(
            "Use current location card missing when no device row exists",
            device.wait(Until.findObject(By.text(USE_CURRENT_LOCATION)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Detect automatically subtitle missing",
            device.wait(Until.findObject(By.text("Detect automatically")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Last updated freshness subtitle missing on cached location",
            device.wait(Until.findObject(By.textContains("Last updated")), SHORT_TIMEOUT_MS),
        )

        device.wait(Until.findObject(By.text(SEARCH_LOCATION_TITLE)), SHORT_TIMEOUT_MS)!!.click()
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search EditText never opened from drawer", field)
        val fieldBottom = field!!.visibleBounds.bottom
        field.click()
        field.setText("Tokyo")

        val row = waitSearchResultRow(device, "Tokyo", fieldBottom, CATALOGUE_TIMEOUT_MS)
        assertNotNull("places.db.br returned no row for Tokyo", row)
        val bounds = row!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())

        assertNotNull(
            "Home did not switch to newly added Tokyo",
            device.wait(Until.findObject(By.textContains("Tokyo")), CONTENT_TIMEOUT_MS),
        )
        val repo = WeatherRepository.get(targetContext)
        val names =
            waitUntil(SHORT_TIMEOUT_MS) {
                runBlocking { repo.getLocations().map { it.name } }.takeIf { it.size == 2 }
            }
        assertNotNull("expected 2 locations in WeatherRepository after adding Tokyo", names)
        assertTrue("expected E2E Berlin retained", names!!.contains(E2E_BERLIN))
        assertTrue("expected Tokyo persisted", names.contains("Tokyo"))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun locations_reorderByDragHandle_persistsNewOrder() {
        seedBerlin(targetContext, order = 0)
        seedParis(targetContext, order = 1)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "first location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        openLocationsDrawer(device)

        val berlinBefore = device.wait(Until.findObject(By.text(E2E_BERLIN)), SHORT_TIMEOUT_MS)
        val parisBefore = device.wait(Until.findObject(By.text(E2E_PARIS)), SHORT_TIMEOUT_MS)
        assertNotNull("Berlin row missing in drawer", berlinBefore)
        assertNotNull("Paris row missing in drawer", parisBefore)
        assertTrue(
            "expected Berlin above Paris before drag",
            berlinBefore!!.visibleBounds.top < parisBefore!!.visibleBounds.top,
        )

        // Each row renders IconDragHandle ("Reorder") when 2+ locations exist.
        val handles =
            waitUntil(SHORT_TIMEOUT_MS) {
                device
                    .findObjects(By.desc("Reorder"))
                    .orEmpty()
                    .sortedBy { it.visibleBounds.top }
                    .takeIf { it.size >= 2 }
            }
        assertNotNull("expected 2 Reorder drag handles", handles)

        val repo = WeatherRepository.get(targetContext)
        val expectedOrder = listOf(E2E_PARIS, E2E_BERLIN)
        // draggableHandle uses detectDragGesturesAfterLongPress with DRAG_THRESHOLD=18px per step.
        // UiDevice.drag holds long-press, then moves in `steps` chunks > 18px each.
        for (steps in listOf(4, 6)) {
            val currentHandles =
                device
                    .findObjects(By.desc("Reorder"))
                    .orEmpty()
                    .sortedBy { it.visibleBounds.top }
            if (currentHandles.size < 2) break
            val topHandle = currentHandles[0].visibleBounds
            val bottomHandle = currentHandles[1].visibleBounds
            device.drag(
                topHandle.centerX(),
                topHandle.centerY(),
                bottomHandle.centerX(),
                bottomHandle.bottom + 36,
                steps,
            )
            val reordered =
                waitUntil(REORDER_WAIT_MS) {
                    runBlocking { repo.getLocations().map { it.name } }.takeIf { it == expectedOrder }
                }
            if (reordered != null) break
        }

        val persistedNames = runBlocking { repo.getLocations().map { it.name } }
        assertEquals("reordered location order was not persisted in Room", expectedOrder, persistedNames)

        val parisAfter = device.wait(Until.findObject(By.text(E2E_PARIS)), SHORT_TIMEOUT_MS)
        val berlinAfter = device.wait(Until.findObject(By.text(E2E_BERLIN)), SHORT_TIMEOUT_MS)
        assertNotNull("Paris row missing after reorder", parisAfter)
        assertNotNull("Berlin row missing after reorder", berlinAfter)
        assertTrue(
            "expected Paris above Berlin in UI after reorder",
            parisAfter!!.visibleBounds.top < berlinAfter!!.visibleBounds.top,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun locations_longPressDelete_removesLocationFromUiAndRepository() {
        seedBerlin(targetContext, order = 0)
        seedParis(targetContext, order = 1)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "first location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        openLocationsDrawer(device)

        val parisRow = device.wait(Until.findObject(By.text(E2E_PARIS)), SHORT_TIMEOUT_MS)
        assertNotNull("Paris row missing in drawer", parisRow)
        parisRow!!.longClick()

        val confirmDelete = device.wait(Until.findObject(By.text(CONFIRM_DELETE)), SHORT_TIMEOUT_MS)
        assertNotNull("delete confirmation bottom sheet never opened on long-press", confirmDelete)
        confirmDelete!!.click()

        assertTrue(
            "delete confirmation sheet did not dismiss",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text(CONFIRM_DELETE)) },
        )
        assertTrue(
            "deleted location still visible in Locations drawer",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text(E2E_PARIS)) },
        )
        val repo = WeatherRepository.get(targetContext)
        val remaining =
            waitUntil(SHORT_TIMEOUT_MS) {
                runBlocking { repo.getLocations().map { it.name } }.takeIf { it == listOf(E2E_BERLIN) }
            }
        assertEquals("only E2E Berlin should remain in Room", listOf(E2E_BERLIN), remaining)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun locations_deleteLastLocation_returnsToEmptyHome() {
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        openLocationsDrawer(device)

        val berlinRow = device.wait(Until.findObject(By.text(E2E_BERLIN)), SHORT_TIMEOUT_MS)
        assertNotNull("Berlin row missing in drawer", berlinRow)
        berlinRow!!.longClick()

        val confirmDelete = device.wait(Until.findObject(By.text(CONFIRM_DELETE)), SHORT_TIMEOUT_MS)
        assertNotNull("Confirm delete button never appeared", confirmDelete)
        confirmDelete!!.click()

        assertNotNull(
            "deleting last location did not return to No locations yet empty state",
            device.wait(Until.findObject(By.text(EMPTY_STATE_HEADLINE)), CONTENT_TIMEOUT_MS),
        )
        val count = runBlocking { WeatherRepository.get(targetContext).getLocations().size }
        assertEquals("repository should be empty after deleting last location", 0, count)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun locations_currentDeviceLocation_showsLabelHidesUseCurrentCardAndClosesDrawer() {
        seedBerlin(targetContext, order = -1, isCurrent = true)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "current location header missing on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Current location subtitle missing in MainSearchBar",
            device.wait(Until.findObject(By.text("Current location")), SHORT_TIMEOUT_MS),
        )

        openLocationsDrawer(device)
        assertNotNull(
            "Current location overline missing on LocationItem",
            device.wait(Until.findObject(By.text("Current location")), SHORT_TIMEOUT_MS),
        )
        assertNull(
            "Use current location card should be hidden when a current-device row already exists",
            device.findObject(By.text(USE_CURRENT_LOCATION)),
        )

        // Close drawer via top-bar Back icon button.
        val close = device.wait(Until.findObject(By.desc("Back")), SHORT_TIMEOUT_MS)
        assertNotNull("Locations drawer Back button missing", close)
        close!!.click()
        assertTrue(
            "Locations drawer did not close after tapping Back",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text(LOCATIONS_TITLE)) },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun locations_backupRestoreWarningAndUnitsSettingsControls() {
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        openLocationsDrawer(device)

        // Top-bar BackupButtons: Backup + Restore icons.
        assertNotNull(
            "Backup top-bar button missing in Locations drawer",
            device.wait(Until.findObject(By.desc("Backup")), SHORT_TIMEOUT_MS),
        )
        val restore = device.wait(Until.findObject(By.desc("Restore")), SHORT_TIMEOUT_MS)
        assertNotNull("Restore top-bar button missing in Locations drawer", restore)
        restore!!.click()

        // Tapping Restore opens the overwrite warning dialog; Cancel keeps data untouched.
        assertNotNull(
            "Import backup warning dialog title never appeared",
            device.wait(Until.findObject(By.text("Import backup?")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Import backup Continue button missing",
            device.wait(Until.findObject(By.text("Continue")), SHORT_TIMEOUT_MS),
        )
        val cancel = device.wait(Until.findObject(By.text("Cancel")), SHORT_TIMEOUT_MS)
        assertNotNull("Import backup Cancel button missing", cancel)
        cancel!!.click()
        assertTrue(
            "Import backup warning dialog did not dismiss on Cancel",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text("Import backup?")) },
        )
        assertNotNull(
            "saved location disappeared after cancelling Restore",
            device.wait(Until.findObject(By.text(E2E_BERLIN)), SHORT_TIMEOUT_MS),
        )

        // Bottom "Units" button launches system regional-preferences / locale settings.
        val units = device.wait(Until.findObject(By.text(UNITS_BUTTON)), SHORT_TIMEOUT_MS)
        assertNotNull("Units button missing in Locations drawer", units)
        units!!.click()

        val leftAppOrMessaged =
            waitUntil(SHORT_TIMEOUT_MS) {
                if (device.currentPackageName != packageName) {
                    device.currentPackageName
                } else {
                    device.findObject(By.text("Could not open settings"))?.text
                }
            }
        assertNotNull(
            "tapping Units neither launched system Settings nor showed honest fallback message",
            leftAppOrMessaged,
        )

        // Return cleanly to Weather.
        if (device.currentPackageName != packageName) {
            device.pressBack()
            val returned =
                waitUntil(SHORT_TIMEOUT_MS) {
                    if (device.currentPackageName == packageName) true else null
                }
            if (returned == null) {
                launchApp(instrumentation, device, checkPermissionGate = false)
            }
        }
        assertNotNull(
            "Weather did not resume cleanly after Units settings",
            device.wait(Until.findObject(By.textContains(E2E_BERLIN)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val REORDER_WAIT_MS = 5_000L
    }
}
