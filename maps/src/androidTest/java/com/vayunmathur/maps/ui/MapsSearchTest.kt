package com.vayunmathur.maps.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Search and recent-searches E2E: idle prompt, short-query guard, clear button,
 * offline POI name search, category-chip search, coordinate-query resolution,
 * honest empty state, recent searches record/tap/clear, and browse category
 * chip toggle.
 */
@RunWith(AndroidJUnit4::class)
class MapsSearchTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    @Test
    fun search_typeQuery_leavesIdlePrompt() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSearch(device)

        val idle = device.wait(Until.findObject(By.text(MapsE2eHarness.IDLE_PROMPT)), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("search sheet idle prompt never appeared", idle)

        val field = device.wait(
            Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
            MapsE2eHarness.NAV_TIMEOUT_MS,
        )
        assertNotNull("search field never appeared", field)
        field!!.click()
        field.setText(MapsE2eHarness.FIXTURE_CAFE_NAME)

        val row = MapsE2eHarness.waitResultRow(device, MapsE2eHarness.FIXTURE_CAFE_NAME)
        assertNotNull("offline POI result row never appeared", row)
        assertTrue(
            "idle prompt still showing after results arrived",
            device.wait(Until.gone(By.text(MapsE2eHarness.IDLE_PROMPT)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_shortQueryClearButtonAndBackArrow_workCleanly() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSearch(device)

        assertNotNull(
            "idle prompt never appeared",
            device.wait(Until.findObject(By.text(MapsE2eHarness.IDLE_PROMPT)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val field = device.wait(
            Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
            MapsE2eHarness.NAV_TIMEOUT_MS,
        )
        assertNotNull("search field missing", field)
        field!!.click()
        field.setText("a")

        // Queries shorter than 2 characters stay on the idle prompt and reveal the Clear icon.
        assertNotNull(
            "idle prompt disappeared for 1-char query",
            device.wait(Until.findObject(By.text(MapsE2eHarness.IDLE_PROMPT)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val clearIcon = device.wait(Until.findObject(By.desc(MapsE2eHarness.CLEAR_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("clear query icon never appeared", clearIcon)
        clearIcon!!.click()

        assertTrue(
            "clear icon did not disappear after clearing query",
            device.wait(Until.gone(By.desc(MapsE2eHarness.CLEAR_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val back = device.wait(Until.findObject(By.desc(MapsE2eHarness.BACK_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("search back arrow never appeared", back)
        back!!.click()

        assertNotNull(
            "browse map search pill did not return after closing search",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_categoryChipAndCoordinateQueryAndEmptyState() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSearch(device)

        // Category chip inside SearchSheet runs the category search offline.
        val restaurantsChip = device.wait(Until.findObject(By.text("Restaurants")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Restaurants category chip missing in SearchSheet", restaurantsChip)
        restaurantsChip!!.click()
        assertNotNull(
            "Restaurants chip did not return offline restaurant fixture",
            MapsE2eHarness.waitResultRow(device, MapsE2eHarness.FIXTURE_RESTAURANT_NAME),
        )

        // Coordinate query resolves directly without needing any archive or POI index.
        val field = device.wait(
            Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
            MapsE2eHarness.NAV_TIMEOUT_MS,
        )
        assertNotNull("search field missing", field)
        field!!.setText("37.7749, -122.4194")
        val coordRow = MapsE2eHarness.waitResultRow(device, "37.77490, -122.41940")
        assertNotNull("coordinate query did not resolve offline", coordRow)

        // Non-existent query shows honest empty state.
        field.setText("zzzznonexistentplace999")
        assertNotNull(
            "no-results empty state never appeared",
            device.wait(Until.findObject(By.text(MapsE2eHarness.NO_RESULTS_TEXT)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Picking the coordinate result opens its PlaceSheet.
        field.setText("37.7749, -122.4194")
        val pickedCoord = MapsE2eHarness.waitResultRow(device, "37.77490, -122.41940")
        assertNotNull("coordinate result missing on re-entry", pickedCoord)
        pickedCoord!!.click()
        assertNotNull(
            "PlaceSheet never opened for coordinate result",
            device.wait(Until.findObject(By.text("Directions")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_recentSearches_recordReplayAndClear() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)

        // Selecting a search result records it in RecentSearchStore.
        MapsE2eHarness.openPlaceSheetViaSearch(device, MapsE2eHarness.FIXTURE_CAFE_NAME)
        device.pressBack()
        assertNotNull(
            "search pill did not return after closing PlaceSheet",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Reopening search now shows the Recent section with the recorded query.
        MapsE2eHarness.openSearch(device)
        assertNotNull(
            "Recent searches header never appeared",
            device.wait(Until.findObject(By.text(MapsE2eHarness.RECENT_HEADER)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val recentRow = MapsE2eHarness.waitResultRow(device, MapsE2eHarness.FIXTURE_CAFE_NAME)
        assertNotNull("recorded recent query missing", recentRow)

        // Tapping a recent row replays the query and shows matching results.
        recentRow!!.click()
        assertNotNull(
            "tapping recent row did not show result row",
            MapsE2eHarness.waitResultRow(device, "Cafe"),
        )

        // Clear the query text so the Recent list returns, then tap Clear recents.
        val clearQuery = device.wait(
            Until.findObject(By.desc(MapsE2eHarness.CLEAR_DESC)),
            MapsE2eHarness.NAV_TIMEOUT_MS,
        )
        assertNotNull("clear query icon missing", clearQuery)
        clearQuery!!.click()
        val clearRecents = device.wait(Until.findObject(By.text("Clear")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Clear recents button never appeared", clearRecents)
        clearRecents!!.click()

        assertTrue(
            "Recent header stayed visible after clearing recents",
            device.wait(Until.gone(By.text(MapsE2eHarness.RECENT_HEADER)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "idle prompt did not return after clearing recents",
            device.wait(Until.findObject(By.text(MapsE2eHarness.IDLE_PROMPT)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun browseCategoryChips_tapTogglesSelectedState() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)

        val chip = device.wait(Until.findObject(By.text("Coffee")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Coffee browse chip never appeared", chip)
        val initialActive = chip!!.isSelected || chip.isChecked
        assertFalse("Coffee chip should start unselected", initialActive)

        chip.click()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        assertTrue(
            "Coffee chip did not become selected on tap",
            MapsE2eHarness.waitUntil {
                val node = device.findObject(By.text("Coffee"))
                node != null && (node.isSelected || node.isChecked)
            },
        )

        device.findObject(By.text("Coffee"))!!.click()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        assertTrue(
            "Coffee chip did not toggle back off on second tap",
            MapsE2eHarness.waitUntil {
                val node = device.findObject(By.text("Coffee"))
                node != null && !node.isSelected && !node.isChecked
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
