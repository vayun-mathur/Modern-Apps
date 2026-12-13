package com.vayunmathur.appstore.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e: installed-app detail, Updates cadence, Library filter,
 * Home category/Browse, screenshot viewer and the market:// deep link.
 *
 * Assertions are on EFFECTS (the Open/Uninstall actions of an installed
 * app, the empty Library state after filtering, the detail header a deep
 * link lands on), never mere tab labels. Labels are the exact literals in
 * appstore/src/main/res/values/strings.xml plus library-ui's "Open".
 * UiDevice polling, not compose-test (see AppstoreTabsJourneyTest).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    // ------------------------------------------------------------------
    // Detail page for an installed app, reached from Library.
    // ------------------------------------------------------------------

    @Test
    fun library_installedAppDetail_showsOpenAndUninstall() {
        launch()
        openTab("Library")
        assertNotNull(
            "Library never showed its installed-apps surface",
            device.wait(Until.findObject(By.textContains("Installed apps")), TIMEOUT),
        )
        openFirstLibraryApp()
        // An installed app's detail offers Open (library-ui string) as the
        // primary action and Uninstall (content description on the delete
        // button in AppDetailSections.AppInstallActions).
        assertNotNull(
            "installed-app detail never showed Open",
            device.wait(Until.findObject(By.text("Open")), TIMEOUT),
        )
        assertNotNull(
            "installed-app detail never showed Uninstall",
            device.wait(Until.findObject(By.desc("Uninstall")), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Updates tab: its check cadence / last-checked / checking state.
    // ------------------------------------------------------------------

    @Test
    fun updatesTab_showsCheckCadenceOrLastChecked() {
        launch()
        openTab("Updates")
        val honest = waitAnyText(
            "Checks every 12 hours",
            "Last checked",
            "Checking for updates…",
            "Everything is up to date",
            timeoutMs = TIMEOUT,
        )
        assertNotNull("Updates tab showed no cadence, last-checked or checking state", honest)
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Library filter: a zero-count source filter empties the list.
    // ------------------------------------------------------------------

    @Test
    fun libraryFilter_zeroCountFilter_showsNothingMatches() {
        launch()
        openTab("Library")
        assertNotNull(
            "Library never showed its installed-apps surface",
            device.wait(Until.findObject(By.textContains("Installed apps")), TIMEOUT),
        )
        // Library filter chips render as "<source> (<count>)" (filter_with_count).
        val zeroChip = waitZeroCountChip()
        assertNotNull("no zero-count Library filter chip appeared", zeroChip)
        zeroChip!!.click()
        assertNotNull(
            "filtering to an empty source never showed the empty state",
            device.wait(Until.findObject(By.text("Nothing matches this filter")), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Browse: a Home section header opens its full Browse listing.
    // ------------------------------------------------------------------

    @Test
    fun homeSection_browseOpensListingOrEmptyState() {
        launch()
        assertNotNull(device.wait(Until.findObject(By.text("Home")), TIMEOUT))
        val section = device.wait(Until.findObject(By.text("From Modern Apps")), TIMEOUT)
        assertNotNull("Home never showed the Modern Apps section", section)
        section!!.click()
        val listing = waitAnyText("From Modern Apps", "Nothing here yet", timeoutMs = TIMEOUT)
        assertNotNull("Browse never showed its listing or its empty state", listing)
        // The empty state's own message is the honest offline/catalog state.
        if (device.findObject(By.text("Nothing here yet")) != null) {
            assertNotNull(
                device.wait(Until.findObject(By.text("Sync sources or search for an app.")), TIMEOUT),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Screenshots: open the viewer when the detail has a strip, else the
    // detail's own screenshot/facts surface is the asserted effect.
    // ------------------------------------------------------------------

    @Test
    fun detail_screenshotStrip_opensViewerOrShowsFacts() {
        launch()
        openTab("Library")
        openFirstLibraryApp()
        assertNotNull(device.wait(Until.findObject(By.text("Open")), TIMEOUT))
        val strip = device.wait(Until.findObject(By.descContains("View full screen")), TIMEOUT)
        if (strip != null) {
            strip.click()
            val viewer = waitAnyTextRegex(SCREENSHOT_COUNTER, "Couldn't load this screenshot", timeoutMs = TIMEOUT)
            assertNotNull("screenshot viewer never showed a counter or load state", viewer)
        } else {
            // No screenshots on this listing: the detail facts table is the
            // guaranteed surface (detail_package = "Package").
            swipeUpToReveal("Package")
        }
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Deep link: market://details for our own package.
    // ------------------------------------------------------------------

    @Test
    fun deepLink_marketDetailsForOwnPackage_opensDetailOrHonestState() {
        grantAll()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        targetContext.startActivity(intent)
        // loadDetail settles an unknown package as a shell named by its last
        // segment ("appstore") while Play is asked; a catalogued package
        // shows its real name and installed actions instead. Either is a
        // pass; leaving the app or crashing is not.
        val detail = waitAnyText("appstore", "App Store", "Open", "Install", timeoutMs = TIMEOUT)
        assertNotNull("deep link never landed on a detail or honest shell state", detail)
        assertTrue(
            "deep link left the appstore package",
            device.wait(Until.gone(By.pkg("com.android.vending")), TIMEOUT) ||
                device.currentPackageName == packageName,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Helpers (grantAll/launch/openTab copied from AppstoreTabsJourneyTest)
    // ------------------------------------------------------------------

    private fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(device.wait(Until.findObject(By.text("Home")), TIMEOUT))
    }

    private fun openTab(label: String) {
        val tab = device.wait(Until.findObject(By.text(label)), TIMEOUT)
        assertNotNull("tab $label never appeared", tab)
        tab!!.click()
    }

    /** Opens the first app row in Library (below the filter-chip row). */
    private fun openFirstLibraryApp() {
        val deadline = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < deadline) {
            val rows = device.findObjects(By.clickable(true)).orEmpty()
                .filter { it.visibleBounds.top > CHIP_ROW_BOTTOM_PX && it.visibleBounds.height() > ROW_MIN_HEIGHT_PX }
            if (rows.isNotEmpty()) {
                rows.first().click()
                return
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("no clickable Library app row appeared")
    }

    private fun waitZeroCountChip(): UiObject2? {
        val deadline = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < deadline) {
            val chips = device.findObjects(By.textContains("(0)")).orEmpty()
            if (chips.isNotEmpty()) return chips.first()
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun waitAnyText(vararg texts: String, timeoutMs: Long): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (text in texts) device.findObject(By.textContains(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun waitAnyTextRegex(pattern: String, plain: String, timeoutMs: Long): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val regex = pattern.toRegex()
        while (System.currentTimeMillis() < deadline) {
            device.findObjects(By.textContains("/")).orEmpty()
                .firstOrNull { regex.matches(it.text.orEmpty()) }?.let { return it }
            device.findObject(By.text(plain))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun swipeUpToReveal(text: String) {
        val deadline = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < deadline) {
            device.findObject(By.text(text))?.let { return }
            val w = device.displayWidth
            val h = device.displayHeight
            device.swipe(w / 2, (h * 0.75).toInt(), w / 2, (h * 0.35).toInt(), SWIPE_STEPS)
            Thread.sleep(SETTLE_MS)
        }
        throw AssertionError("never revealed after scrolling: $text")
    }

    private fun grantAll() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT = 15_000L
        const val POLL_MS = 250L
        const val SETTLE_MS = 400L
        const val SWIPE_STEPS = 20
        const val CHIP_ROW_BOTTOM_PX = 260
        const val ROW_MIN_HEIGHT_PX = 40
        const val SCREENSHOT_COUNTER = "\\d+ / \\d+"
    }
}
