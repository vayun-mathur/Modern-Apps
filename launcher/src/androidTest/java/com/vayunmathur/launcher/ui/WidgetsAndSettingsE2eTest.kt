package com.vayunmathur.launcher.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.launcher.data.LauncherItemEntity
import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.LauncherItemType
import com.vayunmathur.launcher.domain.toRaw
import com.vayunmathur.launcher.platform.KEY_ADD_APPS_TO_HOME
import com.vayunmathur.launcher.platform.KEY_COLUMNS
import com.vayunmathur.launcher.platform.KEY_DRAWER_LIST_LAYOUT
import com.vayunmathur.launcher.platform.KEY_DRAWER_TWO_LINE
import com.vayunmathur.launcher.platform.KEY_HOTSEAT
import com.vayunmathur.launcher.platform.KEY_ICON_SCALE
import com.vayunmathur.launcher.platform.KEY_NOTIFICATION_DOTS
import com.vayunmathur.launcher.platform.KEY_ROWS
import com.vayunmathur.launcher.platform.KEY_SHOW_LABELS
import com.vayunmathur.launcher.platform.KEY_THEMED_ICONS
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for widgets and every Home Settings control (`WidgetPickerContent`,
 * `MissingWidget`, `SettingsContent`):
 * - Widget picker from Workspace options and from Home settings, provider list / search /
 *   no-match empty state / clear / cancel via Back.
 * - Missing-widget placeholder rendering, item menu (omits App info & Uninstall), resize,
 *   and removal from workspace.
 * - Every Grid customization choice (Columns, Rows, Favorites row) with cold-restart persistence.
 * - Every Icons control (Show labels + live workspace effect, Icon size slider, Add app icons to
 *   Home screen, Notification dots + Grant notification access visibility, Themed icons).
 * - Every Apps list settings toggle (List layout, Show long app names).
 */
@RunWith(AndroidJUnit4::class)
class WidgetsAndSettingsE2eTest {
    private lateinit var systemApp: InstalledLaunchableApp

    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = true)
        val apps = LauncherE2eHarness.discoverInstalledApps()
        systemApp = LauncherE2eHarness.pickSystemApp(apps)
        runBlocking {
            LauncherE2eHarness.repo().upsert(
                systemApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = "Home Anchor"),
            )
        }
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = false)
    }

    @Test
    fun widgetPickerFromWorkspaceAndSettingsSearchEmptyStateAndCancel() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")

        // 1. Open widget picker from Workspace options -> Widgets.
        assertTrue(LauncherE2eHarness.openWorkspaceOptions(device))
        LauncherE2eHarness.waitText(device, "Widgets")!!.click()
        assertNotNull("Widgets heading missing", LauncherE2eHarness.waitText(device, "Widgets"))
        assertNotNull("Widgets search field missing", LauncherE2eHarness.findSearchEditText(device))

        // Wait for provider load to finish (either provider rows with "×" span or "No widgets available").
        assertTrue(
            "widget picker did not finish loading",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.CONTENT_TIMEOUT_MS) {
                !device.hasObject(By.text("Loading widgets"))
            },
        )
        val hasProviders = device.hasObject(By.textContains("×"))
        assertTrue(
            "widget picker should show either real providers or 'No widgets available'",
            hasProviders || device.hasObject(By.text("No widgets available")),
        )

        // Query with no match -> exact "No matching widgets" empty state.
        assertTrue(LauncherE2eHarness.setSearchQuery(device, "zzz-no-widget-match"))
        assertNotNull(
            "expected 'No matching widgets' empty state",
            LauncherE2eHarness.waitText(device, "No matching widgets"),
        )

        // Clear search restores provider list or "No widgets available".
        assertTrue(LauncherE2eHarness.setSearchQuery(device, ""))
        assertTrue(LauncherE2eHarness.waitTextGone(device, "No matching widgets"))

        // Cancel/dismiss widget picker via Back (first Back may dismiss IME if still open).
        assertTrue(
            "widget picker sheet did not dismiss on Back",
            LauncherE2eHarness.dismissWithBack(device, By.text("Widgets")),
        )

        // 2. Open widget picker from Home settings -> Widgets (verifies Settings pops & sheet opens).
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))
        assertNotNull("Wallpaper action missing in Settings", LauncherE2eHarness.waitText(device, "Wallpaper"))
        val settingsWidgetsRow = LauncherE2eHarness.waitText(device, "Widgets")
        assertNotNull("Widgets row missing in Settings", settingsWidgetsRow)
        settingsWidgetsRow!!.click()
        assertNotNull(
            "Widget picker did not open from Home settings",
            LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER),
        )
        assertTrue(
            "Home settings should have popped when opening Widget picker",
            LauncherE2eHarness.waitTextGone(device, "Columns"),
        )
        device.pressBack()
        assertNotNull("home screen did not return", LauncherE2eHarness.waitText(device, "Home Anchor"))
    }

    @Test
    fun missingWidgetRendersLongPressMenuResizeAndRemove() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")

        // Insert a missing-widget placeholder after resume so it renders live on the workspace.
        val missingTitle = "Missing Weather"
        val widgetRowId =
            runBlocking {
                LauncherE2eHarness.repo().upsert(
                    LauncherItemEntity(
                        itemType = LauncherItemType.APPWIDGET,
                        containerId = ContainerRef.Desktop.toRaw(),
                        screen = 0,
                        cellX = 0,
                        cellY = 1,
                        spanX = 2,
                        spanY = 1,
                        title = missingTitle,
                        appWidgetId = null,
                    ),
                )
            }

        val missingNode = LauncherE2eHarness.waitText(device, missingTitle)
        assertNotNull("MissingWidget placeholder did not render", missingNode)

        // Long-press the missing widget -> ItemMenuContent shows its heading but neither App info nor Uninstall.
        LauncherE2eHarness.longPressObject(device, missingNode!!)
        assertFalse(
            "APPWIDGET item menu must not offer App info",
            device.hasObject(By.text("App info")),
        )
        assertFalse(
            "APPWIDGET item menu must not offer Uninstall",
            device.hasObject(By.text("Uninstall")),
        )
        device.pressBack()
        SystemClock.sleep(300L)

        // Resize the widget row and verify persisted span.
        runBlocking {
            LauncherE2eHarness.repo().resizeTo(widgetRowId, CellRect(0, 1, spanX = 3, spanY = 2))
            val updated = LauncherE2eHarness.repo().get(widgetRowId)
            assertEquals(3, updated?.spanX)
            assertEquals(2, updated?.spanY)
        }

        // Remove the widget and confirm it vanishes from the workspace.
        runBlocking { LauncherE2eHarness.repo().remove(widgetRowId) }
        assertTrue(
            "removed missing widget still visible on workspace",
            LauncherE2eHarness.waitTextGone(device, missingTitle),
        )
    }

    @Test
    fun homeSettingsGridChoicesPersistAcrossColdRestart() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))

        // Change Columns: 5 -> 4
        LauncherE2eHarness.waitText(device, "Columns")!!.click()
        LauncherE2eHarness.waitText(device, "4")!!.click()
        assertTrue(
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.dataStore().getLongAwait(KEY_COLUMNS) == 4L }
            },
        )

        // Change Rows: 5 -> 6
        LauncherE2eHarness.waitText(device, "Rows")!!.click()
        LauncherE2eHarness.waitText(device, "6")!!.click()
        assertTrue(
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.dataStore().getLongAwait(KEY_ROWS) == 6L }
            },
        )

        // Change Favorites row: 5 -> 3
        LauncherE2eHarness.waitText(device, "Favorites row")!!.click()
        LauncherE2eHarness.waitText(device, "3")!!.click()
        assertTrue(
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.dataStore().getLongAwait(KEY_HOTSEAT) == 3L }
            },
        )

        // Cold restart and verify all three persisted grid values render in Home settings.
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))
        assertNotNull(LauncherE2eHarness.waitText(device, "4"))
        assertNotNull(LauncherE2eHarness.waitText(device, "6"))
        assertNotNull(LauncherE2eHarness.waitText(device, "3"))
        runBlocking {
            val ds = LauncherE2eHarness.dataStore()
            assertEquals(4L, ds.getLongAwait(KEY_COLUMNS))
            assertEquals(6L, ds.getLongAwait(KEY_ROWS))
            assertEquals(3L, ds.getLongAwait(KEY_HOTSEAT))
        }
    }

    @Test
    fun homeSettingsIconTogglesAndSliderPersistAcrossColdRestart() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))

        // 1. Show labels: default true -> toggle false -> hides workspace labels live!
        val showLabelsRow = LauncherE2eHarness.findSwitchRow(device, "Show labels")
        assertNotNull("Show labels toggle missing", showLabelsRow)
        showLabelsRow!!.click()
        assertTrue(
            "KEY_SHOW_LABELS did not persist false",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { !LauncherE2eHarness.dataStore().getBooleanAwait(KEY_SHOW_LABELS, true) }
            },
        )

        // Navigate back to workspace -> "Home Anchor" label is now hidden!
        device.pressBack()
        assertTrue(
            "workspace label should hide when Show labels is off",
            LauncherE2eHarness.waitTextGone(device, "Home Anchor"),
        )

        // Re-open Home settings and test Icon size slider.
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))
        assertNotNull("Icon size row missing", LauncherE2eHarness.scrollToText(device, "Icon size"))
        assertNotNull("default 100% scale label missing", LauncherE2eHarness.waitText(device, "100%"))
        val slider =
            LauncherE2eHarness.waitDesc(device, "Icon size")
                ?: device.wait(
                    Until.findObject(By.clazz(LauncherE2eHarness.SEEK_BAR_CLASS)),
                    LauncherE2eHarness.SHORT_TIMEOUT_MS,
                )
        assertNotNull("Icon size slider missing", slider)
        val b = slider!!.visibleBounds
        device.swipe(b.centerX(), b.centerY(), b.right - 8, b.centerY(), 20)
        assertTrue(
            "KEY_ICON_SCALE did not change after dragging Icon size slider",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking {
                    val saved = LauncherE2eHarness.dataStore().snapshot().getDouble(KEY_ICON_SCALE) ?: 1.0
                    saved > 1.05
                }
            },
        )
        assertFalse("value label should no longer be 100%", device.hasObject(By.text("100%")))

        // 2. Add app icons to Home screen: default true -> toggle false.
        val addAppsRow = LauncherE2eHarness.findSwitchRow(device, "Add app icons to Home screen")
        assertNotNull("Add app icons to Home screen toggle missing", addAppsRow)
        addAppsRow!!.click()
        assertTrue(
            "KEY_ADD_APPS_TO_HOME did not persist false",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { !LauncherE2eHarness.dataStore().getBooleanAwait(KEY_ADD_APPS_TO_HOME, true) }
            },
        )

        // 3. Notification dots: default true -> when listener ungranted, "Grant notification access"
        // is visible; toggling Notification dots OFF hides that row and persists false without
        // launching external system settings.
        val notifRow = LauncherE2eHarness.findSwitchRow(device, "Notification dots")
        assertNotNull("Notification dots toggle missing", notifRow)
        notifRow!!.click()
        assertTrue(
            "KEY_NOTIFICATION_DOTS did not persist false",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { !LauncherE2eHarness.dataStore().getBooleanAwait(KEY_NOTIFICATION_DOTS, true) }
            },
        )
        assertTrue(
            "Grant notification access row should hide when Notification dots is off",
            LauncherE2eHarness.waitTextGone(device, "Grant notification access"),
        )

        // 4. Themed icons: default false -> toggle true.
        val themedRow = LauncherE2eHarness.findSwitchRow(device, "Themed icons")
        assertNotNull("Themed icons toggle missing", themedRow)
        themedRow!!.click()
        assertTrue(
            "KEY_THEMED_ICONS did not persist true",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.dataStore().getBooleanAwait(KEY_THEMED_ICONS, false) }
            },
        )

        // Cold restart and verify all icon preferences persisted in DataStore and UI.
        LauncherE2eHarness.launchHome(device)
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))
        runBlocking {
            val snap = LauncherE2eHarness.dataStore().snapshot()
            assertEquals(false, snap.getBoolean(KEY_SHOW_LABELS, true))
            assertNotEquals(1.0, snap.getDouble(KEY_ICON_SCALE) ?: 1.0, 0.05)
            assertEquals(false, snap.getBoolean(KEY_ADD_APPS_TO_HOME, true))
            assertEquals(false, snap.getBoolean(KEY_NOTIFICATION_DOTS, true))
            assertEquals(true, snap.getBoolean(KEY_THEMED_ICONS, false))
        }
    }

    @Test
    fun homeSettingsAppsListTogglesPersistAcrossColdRestart() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))

        // Scroll to Apps list settings section and toggle both switches ON.
        assertNotNull(
            "Apps list settings section missing",
            LauncherE2eHarness.scrollToText(device, "Apps list settings"),
        )

        val listLayoutRow = LauncherE2eHarness.findSwitchRow(device, "List layout")
        assertNotNull("List layout toggle missing", listLayoutRow)
        listLayoutRow!!.click()
        assertTrue(
            "KEY_DRAWER_LIST_LAYOUT did not persist true",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.dataStore().getBooleanAwait(KEY_DRAWER_LIST_LAYOUT, false) }
            },
        )

        val twoLineRow = LauncherE2eHarness.findSwitchRow(device, "Show long app names")
        assertNotNull("Show long app names toggle missing", twoLineRow)
        twoLineRow!!.click()
        assertTrue(
            "KEY_DRAWER_TWO_LINE did not persist true",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.dataStore().getBooleanAwait(KEY_DRAWER_TWO_LINE, false) }
            },
        )

        // Cold restart and verify both toggles persist in DataStore and remain checked in UI.
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openHomeSettingsFromWorkspace(device))
        assertNotNull(LauncherE2eHarness.scrollToText(device, "Show long app names"))
        runBlocking {
            val ds = LauncherE2eHarness.dataStore()
            assertEquals(true, ds.getBooleanAwait(KEY_DRAWER_LIST_LAYOUT, false))
            assertEquals(true, ds.getBooleanAwait(KEY_DRAWER_TWO_LINE, false))
        }
    }
}
