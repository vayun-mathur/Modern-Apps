package com.vayunmathur.launcher.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.launcher.domain.ContainerRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for the home workspace:
 * - Multi-page grid rendering, horizontal swiping between pages, and [PageIndicator] updates.
 * - Hotseat bar persistence and label-free rendering (`showLabel = false`).
 * - Workspace long-press options popup (Wallpaper & style, Widgets, Apps list, Home settings)
 *   plus dismissal via Back and outside scrim tap.
 * - Workspace item long-press popup (App info vs Uninstall for system vs removable apps, dismiss).
 * - `Route.UninstallDialog` BOTH Cancel and Confirm flows (verifying dialog dismisses cleanly
 *   and `Route.Home` stays on the back stack after Confirm).
 * - Unavailable (`hidden = true`) workspace item tap refusal.
 */
@RunWith(AndroidJUnit4::class)
class HomeWorkspaceE2eTest {
    private lateinit var installedApps: List<InstalledLaunchableApp>
    private lateinit var systemApp: InstalledLaunchableApp
    private lateinit var removableApp: InstalledLaunchableApp

    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = true)
        installedApps = LauncherE2eHarness.discoverInstalledApps()
        systemApp = LauncherE2eHarness.pickSystemApp(installedApps)
        removableApp = LauncherE2eHarness.pickRemovableApp(installedApps)
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = false)
    }

    @Test
    fun workspaceGridPagingPageIndicatorAndHotseat() {
        val page0Title = "Alpha Page Zero"
        val page1Title = "Beta Page One"
        val hotseatTitle = "Pinned Hotseat App"
        runBlocking {
            val r = LauncherE2eHarness.repo()
            r.upsert(systemApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = page0Title))
            r.upsert(removableApp.toDesktopEntity(screen = 1, cellX = 0, cellY = 0, title = page1Title))
            r.upsert(systemApp.toHotseatEntity(rank = 0, title = hotseatTitle))
        }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = page0Title)

        // Page 0 renders its item and PageIndicator reports Page 1 of 2.
        assertNotNull("page 0 item missing", LauncherE2eHarness.waitText(device, page0Title))
        assertNotNull(
            "page indicator 'Page 1 of 2' missing",
            LauncherE2eHarness.waitDesc(device, "Page 1 of 2"),
        )
        // Hotseat items intentionally suppress labels (HotseatBar showLabel = false), while
        // remaining persisted in the hotseat container.
        assertFalse(
            "hotseat item should not draw a visible text label",
            device.hasObject(By.text(hotseatTitle)),
        )
        runBlocking {
            val hotseatRows =
                LauncherE2eHarness
                    .repo()
                    .getAll()
                    .filter { it.container == ContainerRef.Hotseat }
            assertEquals(1, hotseatRows.size)
            assertEquals(hotseatTitle, hotseatRows.single().title)
        }

        // Swipe left to Page 1 -> PageIndicator updates to Page 2 of 2 and Page 1 item appears.
        LauncherE2eHarness.swipeToNextPage(device)
        assertNotNull(
            "page 1 item did not appear after swiping",
            LauncherE2eHarness.waitText(device, page1Title),
        )
        assertNotNull(
            "page indicator did not update to 'Page 2 of 2'",
            LauncherE2eHarness.waitDesc(device, "Page 2 of 2"),
        )

        // Swipe right back to Page 0 -> PageIndicator returns to Page 1 of 2.
        LauncherE2eHarness.swipeToPrevPage(device)
        assertNotNull(
            "page 0 item did not return after swiping back",
            LauncherE2eHarness.waitText(device, page0Title),
        )
        assertNotNull(
            "page indicator did not return to 'Page 1 of 2'",
            LauncherE2eHarness.waitDesc(device, "Page 1 of 2"),
        )
    }

    @Test
    fun workspaceOptionsMenuAllRowsAndDismiss() {
        val label = "Workspace Anchor"
        runBlocking {
            LauncherE2eHarness.repo().upsert(
                systemApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = label),
            )
        }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = label)

        // Open workspace options and verify all four rows exist.
        assertTrue("workspace options popup never opened", LauncherE2eHarness.openWorkspaceOptions(device))
        assertNotNull("Wallpaper & style missing", LauncherE2eHarness.waitText(device, "Wallpaper & style"))
        assertNotNull("Widgets missing", LauncherE2eHarness.waitText(device, "Widgets"))
        assertNotNull("Apps list missing", LauncherE2eHarness.waitText(device, "Apps list"))
        assertNotNull("Home settings missing", LauncherE2eHarness.waitText(device, "Home settings"))

        // Dismiss via Back -> all popup rows disappear.
        device.pressBack()
        assertTrue(
            "workspace options popup did not dismiss on Back",
            LauncherE2eHarness.waitTextGone(device, "Wallpaper & style"),
        )

        // Re-open and tap Apps list -> opens app drawer overlay.
        assertTrue(LauncherE2eHarness.openWorkspaceOptions(device))
        LauncherE2eHarness.waitText(device, "Apps list")!!.click()
        assertNotNull(
            "Apps list action did not open drawer",
            LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER),
        )
        device.pressBack()
        assertTrue(LauncherE2eHarness.waitTextGone(device, LauncherE2eHarness.SEARCH_PLACEHOLDER))

        // Re-open and tap Widgets -> opens widget picker sheet.
        assertTrue(LauncherE2eHarness.openWorkspaceOptions(device))
        LauncherE2eHarness.waitText(device, "Widgets")!!.click()
        assertNotNull("Widgets sheet did not open", LauncherE2eHarness.waitText(device, "Widgets"))
        assertNotNull("Widgets search pill missing", LauncherE2eHarness.findSearchEditText(device))
        device.pressBack()
        assertTrue(LauncherE2eHarness.waitTextGone(device, "Widgets"))

        // Re-open and tap Home settings -> navigates to Route.Settings.
        assertTrue(LauncherE2eHarness.openWorkspaceOptions(device))
        LauncherE2eHarness.waitText(device, "Home settings")!!.click()
        assertNotNull("Home settings did not open", LauncherE2eHarness.waitText(device, "Columns"))
        device.pressBack()
        assertNotNull("did not return to home screen", LauncherE2eHarness.waitText(device, label))

        // Re-open and tap Wallpaper & style safely offline: either an external wallpaper picker
        // opens (dismissed immediately via Back) or the honest unavailable message appears.
        assertTrue(LauncherE2eHarness.openWorkspaceOptions(device))
        LauncherE2eHarness.waitText(device, "Wallpaper & style")!!.click()
        SystemClock.sleep(800L)
        if (device.currentPackageName != LauncherE2eHarness.pkg()) {
            device.pressBack()
            SystemClock.sleep(500L)
        }
        LauncherE2eHarness.launchHome(device, waitForLabel = label)
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun itemMenuSystemVsRemovableAndDismiss() {
        val sysTitle = "Sys Item"
        val remTitle = "Rem Item"
        runBlocking {
            val r = LauncherE2eHarness.repo()
            r.upsert(systemApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = sysTitle))
            r.upsert(removableApp.toDesktopEntity(screen = 0, cellX = 2, cellY = 0, title = remTitle))
        }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = sysTitle)

        // System app item menu shows App info and omits Uninstall.
        val sysNode = LauncherE2eHarness.waitText(device, sysTitle)
        assertNotNull(sysNode)
        LauncherE2eHarness.longPressObject(device, sysNode!!)
        assertNotNull("App info missing for system app", LauncherE2eHarness.waitText(device, "App info"))
        assertFalse(
            "Uninstall must not appear for system app",
            device.hasObject(By.text("Uninstall")),
        )
        // Dismiss popup via Back.
        device.pressBack()
        assertTrue("item menu did not dismiss on Back", LauncherE2eHarness.waitTextGone(device, "App info"))

        // Removable app item menu shows BOTH App info and Uninstall.
        val remNode = LauncherE2eHarness.waitText(device, remTitle)
        assertNotNull(remNode)
        LauncherE2eHarness.longPressObject(device, remNode!!)
        assertNotNull("App info missing for removable app", LauncherE2eHarness.waitText(device, "App info"))
        assertNotNull("Uninstall missing for removable app", LauncherE2eHarness.waitText(device, "Uninstall"))

        // Dismiss by tapping outside the popup on bare wallpaper.
        device.click((device.displayWidth * 0.50).toInt(), (device.displayHeight * 0.72).toInt())
        assertTrue(
            "item menu did not dismiss on outside scrim tap",
            LauncherE2eHarness.waitTextGone(device, "App info"),
        )
    }

    @Test
    fun uninstallDialogCancelAndConfirmFlow() {
        val remTitle = "Removable App"
        val removableId =
            runBlocking {
                LauncherE2eHarness.repo().upsert(
                    removableApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = remTitle),
                )
            }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = remTitle)

        // Open item menu -> Uninstall -> verify Route.UninstallDialog content -> tap Cancel.
        val iconNode = LauncherE2eHarness.waitText(device, remTitle)
        assertNotNull(iconNode)
        LauncherE2eHarness.longPressObject(device, iconNode!!)
        LauncherE2eHarness.waitText(device, "Uninstall")!!.click()

        assertNotNull(
            "Uninstall dialog title missing",
            LauncherE2eHarness.waitText(device, "Uninstall $remTitle?"),
        )
        assertNotNull(
            "Uninstall dialog message missing",
            LauncherE2eHarness.waitText(device, "Remove this app and its data."),
        )
        val cancelButton = LauncherE2eHarness.waitText(device, "Cancel")
        assertNotNull("Cancel button missing", cancelButton)
        cancelButton!!.click()

        // Cancel dismisses the dialog and preserves the workspace item.
        assertTrue(
            "Uninstall dialog did not close on Cancel",
            LauncherE2eHarness.waitTextGone(device, "Remove this app and its data."),
        )
        assertNotNull("workspace item should remain after Cancel", LauncherE2eHarness.waitText(device, remTitle))
        assertNotNull(runBlocking { LauncherE2eHarness.repo().get(removableId) })

        // Re-open item menu -> Uninstall -> tap Confirm ("Uninstall") inside Route.UninstallDialog.
        LauncherE2eHarness.longPressObject(device, LauncherE2eHarness.waitText(device, remTitle)!!)
        LauncherE2eHarness.waitText(device, "Uninstall")!!.click()
        assertNotNull(LauncherE2eHarness.waitText(device, "Remove this app and its data."))

        // The dialog Confirm button has text "Uninstall" while the popup menu is already dismissed.
        val confirmButton = LauncherE2eHarness.waitText(device, "Uninstall")
        assertNotNull("Uninstall confirm button missing", confirmButton)
        confirmButton!!.click()

        // Immediately cancel any system ACTION_DELETE prompt without confirming system uninstall.
        SystemClock.sleep(800L)
        if (device.currentPackageName != LauncherE2eHarness.pkg()) {
            device.pressBack()
            SystemClock.sleep(500L)
        }
        // Verify launcher returns to Route.Home (not blanked by a double-pop) with dialog gone.
        if (device.currentPackageName != LauncherE2eHarness.pkg()) {
            LauncherE2eHarness.launchHome(device, waitForLabel = remTitle)
        }
        assertTrue(
            "Uninstall dialog should be dismissed after Confirm",
            LauncherE2eHarness.waitTextGone(device, "Remove this app and its data."),
        )
        assertNotNull(
            "Route.Home must remain intact on back stack after confirming UninstallDialog",
            LauncherE2eHarness.waitText(device, remTitle),
        )
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun unavailableHiddenItemShowsUnavailableWithoutLaunching() {
        val anchorTitle = "Ready Anchor"
        val unavailableTitle = "Offline Storage App"
        runBlocking {
            LauncherE2eHarness.repo().upsert(
                systemApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = anchorTitle),
            )
        }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = anchorTitle)

        // Insert a hidden=true (temporarily unavailable) row after resume so reconcile does not
        // unhide it immediately, matching an unavailable-package / quiet-profile state.
        runBlocking {
            LauncherE2eHarness.repo().upsert(
                systemApp.toDesktopEntity(
                    screen = 0,
                    cellX = 1,
                    cellY = 0,
                    title = unavailableTitle,
                    hidden = true,
                ),
            )
        }

        val hiddenNode = LauncherE2eHarness.waitText(device, unavailableTitle)
        assertNotNull("hidden unavailable item did not render", hiddenNode)
        hiddenNode!!.click()
        SystemClock.sleep(500L)

        // Tapping a hidden/unavailable item must NOT launch the app; launcher stays in foreground.
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
        assertNotNull(LauncherE2eHarness.waitText(device, anchorTitle))
    }
}
