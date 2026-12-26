package com.vayunmathur.maps.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import androidx.work.WorkManager
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.maps.data.MapPreferences
import com.vayunmathur.maps.data.MapTileCache
import com.vayunmathur.maps.data.ParkingSpot
import com.vayunmathur.maps.data.ParkingStore
import com.vayunmathur.maps.data.PoiIndex
import com.vayunmathur.maps.data.RecentSearchStore
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.maps.data.SavedPlaceStore
import com.vayunmathur.maps.domain.spatialFromE7
import com.vayunmathur.maps.platform.NavigationSessionManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Shared deterministic offline harness for `:maps` instrumentation E2E tests.
 *
 * Uses [SystemClock.uptimeMillis] for every wait deadline (never wall-clock
 * time), seeds a tiny sentinel `basemap.mamaps` stub when no real planet
 * archive is on disk so `InitialDownloadChecker` passes offline without
 * fetching the 50 GB archive, and writes a minimal deterministic
 * `poi_index.bin` + `poi_names.bin` side-file pair for offline POI search.
 * A real on-device archive (`length > STUB_MAX_BYTES`) is never modified or
 * removed.
 */
internal object MapsE2eHarness {
    const val CONTENT_TIMEOUT_MS = 25_000L
    const val NAV_TIMEOUT_MS = 15_000L
    const val GATE_TIMEOUT_MS = 4_000L
    const val SHORT_TIMEOUT_MS = 2_000L
    const val SETTLE_MS = 450L
    const val POLL_MS = 200L

    const val SEARCH_PILL = "Search"
    const val IDLE_PROMPT = "Type at least 2 characters to search"
    const val NO_RESULTS_TEXT = "No results found in this area"
    const val RECENT_HEADER = "Recent"

    const val DOWNLOAD_GATE_TITLE = "Initializing System"
    const val DOWNLOAD_GATE_SUBTITLE = "Downloading required files."
    const val DOWNLOAD_BASEMAP_LABEL = "Downloading map data…"
    const val LOCATION_GATE_TITLE = "Grant Location Permission"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    const val CONSENT_TITLE = "Enable Google services?"
    const val CONSENT_MESSAGE = "Load place photos, hours, and Street View from Google."
    const val CONSENT_ENABLE = "Enable"
    const val CONSENT_KEEP_OFFLINE = "Keep offline"

    const val SETTINGS_DESC = "Settings"
    const val LAYERS_DESC = "Map layers"
    const val PARKING_DESC = "Parking"
    const val MY_LOCATION_DESC = "My location"
    const val STREET_VIEW_PEG_DESC = "Drag onto the map to open Street View"
    const val MORE_DESC = "More"
    const val DELETE_DESC = "Delete"
    const val CLOSE_DESC = "Close"
    const val BACK_DESC = "Back"
    const val CLEAR_DESC = "Clear"

    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    /** Deterministic fixed epoch ms (2023-11-14T22:13:20Z) for parking fixtures. */
    const val FIXED_PARKING_TIMESTAMP_MS = 1_700_000_000_000L

    /** Deterministic offline POI fixture names near the LA fallback centre. */
    const val FIXTURE_CAFE_NAME = "Berlin Central Cafe"
    const val FIXTURE_RESTAURANT_NAME = "Harbor Bistro"
    const val FIXTURE_PARK_NAME = "Civic Park"
    const val FIXTURE_STATION_NAME = "Union Station"

    const val FIXTURE_CAFE_LAT = 34.052235
    const val FIXTURE_CAFE_LON = -118.243683
    const val FIXTURE_RESTAURANT_LAT = 34.053500
    const val FIXTURE_RESTAURANT_LON = -118.241000
    const val FIXTURE_PARK_LAT = 34.056000
    const val FIXTURE_PARK_LON = -118.246000
    const val FIXTURE_STATION_LAT = 34.056200
    const val FIXTURE_STATION_LON = -118.236500

    private const val STUB_ARCHIVE_SENTINEL = "MA_MAPS_E2E_STUB_ARCHIVE_V1\n"
    private const val STUB_MAX_BYTES = 1024L
    private const val POI_FIXTURE_MARKER = ".e2e_poi_fixture"
    private const val ROW_MATCH_TOLERANCE_PX = 140
    private const val SCROLL_STEPS = 18

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private data class FixturePoi(
        val latE7: Int,
        val lonE7: Int,
        val type: Int,
        val name: String,
    )

    private val OFFLINE_POIS =
        listOf(
            FixturePoi(340_522_350, -1_182_436_830, 1, FIXTURE_CAFE_NAME),
            FixturePoi(340_535_000, -1_182_410_000, 0, FIXTURE_RESTAURANT_NAME),
            FixturePoi(340_560_000, -1_182_460_000, 12, FIXTURE_PARK_NAME),
            FixturePoi(340_562_000, -1_182_365_000, 50, FIXTURE_STATION_NAME),
        )

    fun archiveFile(context: Context): File? =
        context.getExternalFilesDir(null)?.let { File(it, MapTileCache.BASEMAP_ARCHIVE_FILE) }

    fun hasRealArchive(context: Context): Boolean {
        val file = archiveFile(context) ?: return false
        return file.isFile && file.length() > STUB_MAX_BYTES
    }

    fun isStubArchive(file: File): Boolean {
        if (!file.isFile || file.length() > STUB_MAX_BYTES) return false
        return runCatching { file.readText(Charsets.UTF_8) == STUB_ARCHIVE_SENTINEL }.getOrDefault(false)
    }

    /**
     * Ensures `basemap.mamaps` exists so `InitialDownloadChecker` opens the
     * map immediately offline. Never overwrites a real archive.
     */
    fun installOfflineArchiveStub(context: Context) {
        val file = archiveFile(context) ?: return
        if (file.isFile) return
        file.parentFile?.mkdirs()
        file.writeText(STUB_ARCHIVE_SENTINEL, Charsets.UTF_8)
    }

    /** Removes only the tiny sentinel stub created by [installOfflineArchiveStub]. */
    fun removeOfflineArchiveStub(context: Context) {
        val file = archiveFile(context) ?: return
        if (isStubArchive(file)) {
            file.delete()
        }
        val dir = file.parentFile ?: return
        File(dir, "${MapTileCache.BASEMAP_ARCHIVE_FILE}.part").takeIf { it.isFile }?.delete()
        File(dir, "${MapTileCache.BASEMAP_ARCHIVE_FILE}.part.chunks").takeIf { it.isFile }?.delete()
    }

    /**
     * Writes deterministic offline POI side files (`poi_index.bin` +
     * `poi_names.bin`) when no real planet archive is installed, then reloads
     * [PoiIndex].
     */
    fun installOfflinePoiFixture(context: Context) {
        if (hasRealArchive(context)) return
        val dir = context.getExternalFilesDir(null) ?: return
        dir.mkdirs()

        val sorted =
            OFFLINE_POIS.sortedWith { a, b ->
                java.lang.Long.compareUnsigned(
                    spatialFromE7(a.latE7, a.lonE7),
                    spatialFromE7(b.latE7, b.lonE7),
                )
            }
        val nameOffsets = LinkedHashMap<String, Int>()
        val namesOut = ByteArrayOutputStream()
        for (poi in sorted) {
            if (poi.name !in nameOffsets) {
                nameOffsets[poi.name] = namesOut.size()
                namesOut.write(poi.name.toByteArray(Charsets.UTF_8))
                namesOut.write(0)
            }
        }
        val indexBuf =
            ByteBuffer
                .allocate(sorted.size * PoiIndex.RECORD_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
        for (poi in sorted) {
            indexBuf.putInt(poi.latE7)
            indexBuf.putInt(poi.lonE7)
            indexBuf.putInt(nameOffsets.getValue(poi.name))
            indexBuf.putShort(poi.type.toShort())
        }
        File(dir, PoiIndex.NAMES_FILE).writeBytes(namesOut.toByteArray())
        File(dir, PoiIndex.INDEX_FILE).writeBytes(indexBuf.array())
        File(dir, POI_FIXTURE_MARKER).writeText("1", Charsets.UTF_8)
        PoiIndex.reload(context)
    }

    /** Removes only the side files created by [installOfflinePoiFixture]. */
    fun removeOfflinePoiFixture(context: Context) {
        val dir = context.getExternalFilesDir(null) ?: return
        val marker = File(dir, POI_FIXTURE_MARKER)
        if (!marker.isFile) return
        File(dir, PoiIndex.INDEX_FILE).delete()
        File(dir, PoiIndex.NAMES_FILE).delete()
        marker.delete()
        PoiIndex.reload(context)
    }

    /** Cancels pending download/overlay WorkManager work so offline runs stay quiet. */
    fun cancelBackgroundWork(context: Context) {
        runCatching { WorkManager.getInstance(context).cancelAllWork() }
    }

    /** Resets DataStore preferences, saved places, recents, parking, and nav state. */
    fun resetAppState(
        context: Context,
        consentAsked: Boolean = true,
        googleServices: Boolean = false,
        savedPlaces: List<SavedPlace> = emptyList(),
        savedLists: Map<String, List<SavedPlace>> = emptyMap(),
        recents: List<String> = emptyList(),
        parkingSpot: ParkingSpot? = null,
    ) {
        runCatching { NavigationSessionManager.stop() }
        cancelBackgroundWork(context)
        val ds = DataStoreUtils.getInstance(context)
        runBlocking {
            MapPreferences.resetAll(ds)
            ds.setBoolean(MapPreferences.KEY_GOOGLE_CONSENT_ASKED, consentAsked)
            ds.setBoolean(MapPreferences.KEY_GOOGLE_SERVICES, googleServices)
            ds.setDouble(MapPreferences.KEY_LAST_LAT, 0.0)
            ds.setDouble(MapPreferences.KEY_LAST_LON, 0.0)
            val savedStore = SavedPlaceStore(ds)
            savedStore.setSaved(savedPlaces)
            savedStore.setLists(savedLists)
            val recentStore = RecentSearchStore.get(context)
            recentStore.clear()
            for (query in recents.reversed()) {
                recentStore.add(query)
            }
            val parkingStore = ParkingStore(ds)
            parkingStore.setActive(parkingSpot)
            parkingStore.setHistory(emptyList())
        }
    }

    fun grantAllRequestedPermissions(
        instrumentation: Instrumentation,
        context: Context,
    ) {
        // Keep UiAutomator idle waits short: VectorMap's live TextureView keeps
        // invalidating frames, so the default 10s waitForIdleTimeout stalls
        // every findObject/wait call for 10s and masks in-place Compose updates.
        Configurator.getInstance().waitForIdleTimeout = 200L
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = context.packageManager
        val packageName = context.packageName
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    fun launchLauncherIntent(context: Context) {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        assertNotNull("no launcher intent for ${context.packageName}", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun launchViewIntent(
        context: Context,
        uri: String,
        clearTask: Boolean = true,
    ) {
        val flags =
            if (clearTask) {
                Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK
            } else {
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                setPackage(context.packageName)
                addFlags(flags)
            }
        context.startActivity(intent)
    }

    /**
     * Grants permissions, installs the offline archive stub + POI fixture,
     * launches the app, clears gates, and waits for the browse map search pill.
     */
    fun launchOntoMap(
        device: UiDevice,
        instrumentation: Instrumentation,
        context: Context,
        consentAsked: Boolean = true,
        googleServices: Boolean = false,
        savedPlaces: List<SavedPlace> = emptyList(),
        savedLists: Map<String, List<SavedPlace>> = emptyMap(),
        recents: List<String> = emptyList(),
        parkingSpot: ParkingSpot? = null,
    ) {
        grantAllRequestedPermissions(instrumentation, context)
        installOfflineArchiveStub(context)
        installOfflinePoiFixture(context)
        resetAppState(
            context = context,
            consentAsked = consentAsked,
            googleServices = googleServices,
            savedPlaces = savedPlaces,
            savedLists = savedLists,
            recents = recents,
            parkingSpot = parkingSpot,
        )
        launchLauncherIntent(context)
        assertGatesCleared(device)
        if (consentAsked) {
            dismissConsentIfVisible(device)
            assertNotNull(
                "map search pill never appeared",
                device.wait(Until.findObject(By.text(SEARCH_PILL)), CONTENT_TIMEOUT_MS),
            )
        }
    }

    fun assertGatesCleared(device: UiDevice) {
        assertNull(
            "download gate is showing despite archive stub",
            device.wait(Until.findObject(By.text(DOWNLOAD_GATE_TITLE)), SHORT_TIMEOUT_MS),
        )
        assertNull(
            "location gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(LOCATION_GATE_TITLE)), SHORT_TIMEOUT_MS),
        )
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), SHORT_TIMEOUT_MS),
        )
    }

    fun dismissConsentIfVisible(device: UiDevice) {
        val keepOffline = device.findObject(By.text(CONSENT_KEEP_OFFLINE))
        if (keepOffline != null) {
            keepOffline.click()
            device.wait(Until.gone(By.text(CONSENT_TITLE)), NAV_TIMEOUT_MS)
        }
    }

    fun openSettings(device: UiDevice) {
        val gear = device.wait(Until.findObject(By.desc(SETTINGS_DESC)), NAV_TIMEOUT_MS)
        assertNotNull("settings gear never appeared", gear)
        gear!!.click()
        assertNotNull(
            "settings page never opened",
            device.wait(Until.findObject(By.text("Map theme")), NAV_TIMEOUT_MS),
        )
    }

    fun openSavedPlaces(device: UiDevice) {
        openSettings(device)
        val savedRow = scrollToText(device, "Saved places")
        assertNotNull("saved-places row never appeared", savedRow)
        savedRow!!.click()
        assertNotNull(
            "saved-places page never opened",
            device.wait(Until.findObject(By.text("Lists")), NAV_TIMEOUT_MS),
        )
    }

    fun openLayers(device: UiDevice) {
        val button = device.wait(Until.findObject(By.desc(LAYERS_DESC)), NAV_TIMEOUT_MS)
        assertNotNull("layers button never appeared", button)
        button!!.click()
        assertNotNull(
            "layers sheet never opened",
            device.wait(Until.findObject(By.text("Map layers")), NAV_TIMEOUT_MS),
        )
    }

    fun openSearch(device: UiDevice) {
        val pill = device.wait(Until.findObject(By.text(SEARCH_PILL)), CONTENT_TIMEOUT_MS)
        assertNotNull("map search pill never appeared", pill)
        pill!!.click()
        assertNotNull(
            "search field never appeared",
            device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), NAV_TIMEOUT_MS),
        )
    }

    fun openPlaceSheetViaSearch(
        device: UiDevice,
        query: String,
    ): UiObject2 {
        openSearch(device)
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), NAV_TIMEOUT_MS)
        assertNotNull("search field never appeared", field)
        field!!.click()
        field.setText(query)
        val row = waitResultRow(device, query, NAV_TIMEOUT_MS)
        assertNotNull("no offline POI result row appeared for $query", row)
        row!!.click()
        val directions = waitSettled(device, By.text("Directions"), NAV_TIMEOUT_MS)
        assertNotNull("PlaceSheet never opened for $query", directions)
        return directions!!
    }

    /**
     * Waits until an object matching [selector] is visible and its bounds remain
     * stationary across two consecutive polls, preventing clicks from missing
     * mid-animation while a sheet slides or the IME animates.
     */
    fun waitSettled(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastBounds: android.graphics.Rect? = null
        while (SystemClock.uptimeMillis() < deadline) {
            val node = runCatching { device.findObject(selector) }.getOrNull()
            if (node != null) {
                val bounds = runCatching { node.visibleBounds }.getOrNull()
                if (bounds != null && !bounds.isEmpty && bounds == lastBounds) {
                    return node
                }
                lastBounds = bounds
            } else {
                lastBounds = null
            }
            SystemClock.sleep(POLL_MS)
        }
        return runCatching { device.findObject(selector) }.getOrNull()
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache() }
        }
    }

    fun waitUntil(
        timeoutMs: Long = NAV_TIMEOUT_MS,
        pollMs: Long = POLL_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            SystemClock.sleep(pollMs)
        }
        clearAccessibilityCache()
        return condition()
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ): UiObject2? {
        var found: UiObject2? = null
        waitUntil(timeoutMs = timeoutMs) {
            found = runCatching { device.findObject(By.text(text)) }.getOrNull()
            found != null
        }
        return found
    }

    fun waitGone(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ): Boolean =
        waitUntil(timeoutMs = timeoutMs) {
            runCatching { device.findObject(selector) }.getOrNull() == null
        }

    fun clickText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ) {
        val clicked =
            waitUntil(timeoutMs = timeoutMs) {
                val node = runCatching { device.findObject(By.text(text)) }.getOrNull() ?: return@waitUntil false
                runCatching {
                    node.click()
                    true
                }.getOrDefault(false)
            }
        if (!clicked) {
            throw AssertionError("could not click '$text'")
        }
    }

    fun waitAnyText(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                device.findObject(By.textContains(text))?.let { return it }
            }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    /** First non-EditText node whose text contains [query]. */
    fun waitResultRow(
        device: UiDevice,
        query: String,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val rows =
                device
                    .findObjects(By.textContains(query))
                    .orEmpty()
                    .filter { it.className != EDIT_TEXT_CLASS }
            if (rows.isNotEmpty()) return rows.first()
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    /** Scrolls vertically until [text] is visible, returning the matched node or null. */
    fun scrollToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 5,
    ): UiObject2? {
        device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)?.let { return it }
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78f).toInt()
        val endY = (device.displayHeight * 0.25f).toInt()
        repeat(maxSwipes) {
            device.swipe(cx, startY, cx, endY, SCROLL_STEPS)
            SystemClock.sleep(SETTLE_MS)
            device.findObject(By.text(text))?.let { return it }
        }
        return device.findObject(By.text(text))
    }

    /** Scrolls back up until [text] is visible. */
    fun scrollUpToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 5,
    ): UiObject2? {
        device.findObject(By.text(text))?.let { return it }
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.28f).toInt()
        val endY = (device.displayHeight * 0.80f).toInt()
        repeat(maxSwipes) {
            device.swipe(cx, startY, cx, endY, SCROLL_STEPS)
            SystemClock.sleep(SETTLE_MS)
            device.findObject(By.text(text))?.let { return it }
        }
        return device.findObject(By.text(text))
    }

    /** The checkable row/switch vertically closest to [rowText]. */
    fun switchNear(
        device: UiDevice,
        rowText: String,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ): UiObject2? {
        val row =
            device.wait(Until.findObject(By.text(rowText)), timeoutMs)
                ?: scrollToText(device, rowText)
                ?: return null
        if (row.isCheckable) return row
        val switches = device.findObjects(By.checkable(true)).orEmpty()
        return switches.minByOrNull { abs(it.visibleBounds.centerY() - row.visibleBounds.centerY()) }
    }

    fun awaitSwitchStateNear(
        device: UiDevice,
        rowText: String,
        expected: Boolean,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ): Boolean =
        waitUntil(timeoutMs = timeoutMs) {
            val sw = switchNear(device, rowText, timeoutMs = POLL_MS)
            sw != null && sw.isChecked == expected
        }

    fun clickSwitch(
        device: UiDevice,
        switchNode: UiObject2,
    ) {
        val b = switchNode.visibleBounds
        device.click(b.centerX(), b.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    /**
     * Clicks the icon button with [iconDesc] on the same horizontal row as [rowText].
     * When [belowY] is given, only considers [rowText] nodes whose vertical centre is below [belowY].
     */
    fun clickIconNearRow(
        device: UiDevice,
        rowText: String,
        iconDesc: String,
        belowY: Int = -1,
        timeoutMs: Long = NAV_TIMEOUT_MS,
    ) {
        val found =
            waitUntil(timeoutMs = timeoutMs) {
                val row =
                    device
                        .findObjects(By.text(rowText))
                        .orEmpty()
                        .filter { it.visibleBounds.centerY() > belowY }
                        .minByOrNull { it.visibleBounds.top }
                        ?: return@waitUntil false
                val icons = device.findObjects(By.desc(iconDesc)).orEmpty()
                val target =
                    icons.minByOrNull { abs(it.visibleBounds.centerY() - row.visibleBounds.centerY()) }
                        ?: return@waitUntil false
                if (abs(target.visibleBounds.centerY() - row.visibleBounds.centerY()) > ROW_MATCH_TOLERANCE_PX) {
                    return@waitUntil false
                }
                target.click()
                true
            }
        if (!found) {
            throw AssertionError("could not find '$iconDesc' icon on row '$rowText'")
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun tearDown(context: Context) {
        runCatching { NavigationSessionManager.stop() }
        cancelBackgroundWork(context)
        runCatching { resetAppState(context) }
        runCatching { removeOfflinePoiFixture(context) }
        runCatching { removeOfflineArchiveStub(context) }
    }
}
