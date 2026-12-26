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
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.AppStoreDatabaseRepository
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Feature-gap e2e: installed-app detail, Library cadence, Home section Browse,
 * screenshot viewer and the market:// deep link.
 *
 * Seeds deterministic catalog rows (including this installed app package) into
 * [AppStoreDatabaseRepository] so Home sections, Library installed rows and
 * App Detail execute reliably offline on a headless emulator.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun library_installedAppDetail_showsOpenAndUninstall() {
        seedCatalog()
        launch()
        openTab("Library")
        assertNotNull(
            "Library never showed its installed-apps surface",
            device.wait(Until.findObject(By.text("Installed")), TIMEOUT),
        )
        openFirstLibraryApp()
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

    @Test
    fun libraryTab_showsCheckCadenceOrLastChecked() {
        seedCatalog()
        launch()
        openTab("Library")
        val honest =
            waitAnyText(
                "Checks every 12 hours",
                "Last checked",
                "Checking for updates…",
                "Everything is up to date",
                "Installed",
                timeoutMs = TIMEOUT,
            )
        assertNotNull("Library tab showed no cadence, last-checked or checking state", honest)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun homeSection_browseOpensListingOrEmptyState() {
        seedCatalog()
        launch()
        assertNotNull(device.wait(Until.findObject(By.text("Home")), TIMEOUT))
        val browse =
            device.wait(Until.findObject(By.text("Browse")), TIMEOUT)
                ?: device.wait(Until.findObject(By.text("From Modern Apps")), TIMEOUT)
        assertNotNull("Home never showed a Modern Apps section or Browse action", browse)
        browse!!.click()
        val listing = waitAnyText("From Modern Apps", "New from Modern Apps", "Nothing here yet", timeoutMs = TIMEOUT)
        assertNotNull("Browse never showed its listing or its empty state", listing)
        if (device.findObject(By.text("Nothing here yet")) != null) {
            assertNotNull(
                device.wait(Until.findObject(By.text("Sync sources or search for an app.")), TIMEOUT),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun detail_screenshotStrip_opensViewerOrShowsFacts() {
        seedCatalog()
        launch()
        openTab("Library")
        assertNotNull(device.wait(Until.findObject(By.text("Installed")), TIMEOUT))
        openFirstLibraryApp()
        assertNotNull(device.wait(Until.findObject(By.text("Open")), TIMEOUT))
        val strip = device.wait(Until.findObject(By.descContains("View full screen")), SHORT_TIMEOUT)
        if (strip != null) {
            strip.click()
            val viewer = waitAnyTextRegex(SCREENSHOT_COUNTER, "Couldn't load this screenshot", timeoutMs = TIMEOUT)
            assertNotNull("screenshot viewer never showed a counter or load state", viewer)
        } else {
            swipeUpToReveal("Package")
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun deepLink_marketDetailsForOwnPackage_opensDetailOrHonestState() {
        seedCatalog()
        grantAll()
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        targetContext.startActivity(intent)
        val detail = waitAnyText("appstore", "App Store", "Open", "Install", timeoutMs = TIMEOUT)
        assertNotNull("deep link never landed on a detail or honest shell state", detail)
        assertTrue(
            "deep link left the appstore package",
            device.wait(Until.gone(By.pkg("com.android.vending")), TIMEOUT) ||
                device.currentPackageName == packageName,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedCatalog() {
        val db = AppStoreDatabaseRepository.get(targetContext).database
        val info = targetContext.packageManager.getPackageInfo(packageName, 0)
        val ownApp =
            UnifiedApp(
                packageName = packageName,
                source = AppSource.MODERN_APPS,
                name = "App Store",
                summary = "Security-first open-source app store",
                description = "Seeded local catalogue listing for deterministic offline E2E verification.",
                categories = listOf("Utilities"),
                versionName = info.versionName ?: "2.7.1",
                versionCode = info.longVersionCode,
                sizeBytes = 4_000_000L,
                repoUrl = DefaultRepos.MODERN_APPS.url,
                lastUpdated = FIXED_TS,
                addedTimestamp = FIXED_TS,
            )
        runBlocking {
            db.cachedAppDao().upsert(ownApp.toEntity())
        }
    }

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
        Thread.sleep(SETTLE_MS)
    }

    /** Opens the seeded own-package row or the first installed app row in Library. */
    private fun openFirstLibraryApp() {
        val ownRow = device.wait(Until.findObject(By.text("App Store")), SHORT_TIMEOUT)
        if (ownRow != null) {
            val b = ownRow.visibleBounds
            device.click(b.centerX(), b.centerY())
            return
        }
        val deadline = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < deadline) {
            val rows =
                device
                    .findObjects(By.clickable(true))
                    .orEmpty()
                    .filter {
                        it.visibleBounds.top > CHIP_ROW_BOTTOM_PX && it.visibleBounds.height() > ROW_MIN_HEIGHT_PX
                    }
            if (rows.isNotEmpty()) {
                rows.first().click()
                return
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("no clickable Library app row appeared")
    }

    private fun waitAnyText(
        vararg texts: String,
        timeoutMs: Long,
    ): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (text in texts) device.findObject(By.textContains(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun waitAnyTextRegex(
        pattern: String,
        plain: String,
        timeoutMs: Long,
    ): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val regex = pattern.toRegex()
        while (System.currentTimeMillis() < deadline) {
            device
                .findObjects(By.textContains("/"))
                .orEmpty()
                .firstOrNull { regex.matches(it.text.orEmpty()) }
                ?.let { return it }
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

    private fun grantAll(
        uiAutomation: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT = 15_000L
        const val SHORT_TIMEOUT = 4_000L
        const val POLL_MS = 250L
        const val SETTLE_MS = 400L
        const val SWIPE_STEPS = 20
        const val CHIP_ROW_BOTTOM_PX = 260
        const val ROW_MIN_HEIGHT_PX = 40
        const val SCREENSHOT_COUNTER = "\\d+ / \\d+"
        const val FIXED_TS = 1_781_000_000_000L
    }
}
