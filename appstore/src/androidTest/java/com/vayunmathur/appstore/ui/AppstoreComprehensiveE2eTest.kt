package com.vayunmathur.appstore.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.AppStoreDatabaseRepository
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Comprehensive E2E coverage for App Store across all tabs, #963 Library
 * source filter chips + Sources FAB, #1004 AppSource.PRIORITY ordering on
 * Sources, Search filtering, App Detail, Uninstall confirmation dialog, and
 * Settings/Sources toggles.
 *
 * Seeds deterministic [UnifiedApp] rows into [AppStoreDatabaseRepository] so
 * every journey executes reliably offline on a headless emulator.
 */
@RunWith(AndroidJUnit4::class)
class AppstoreComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun homeDiscover_categoryChipsAndBrowseSection() {
        seedCatalog()
        restoreDefaultSources()
        launch()

        // Home renders seeded Modern Apps section and category chips.
        waitText("New from Modern Apps")
        waitText("All")
        val utilitiesChip = waitText(CAT_UTILITIES)
        clickCenter(utilitiesChip)
        waitText(SAMPLE_APP_NAME)

        // Clearing back to All restores the home sections.
        clickCenter(waitText("All"))
        waitText("New from Modern Apps")

        // Browse action opens Route.Browse for the section.
        clickCenter(waitText("Browse"))
        waitText(SAMPLE_APP_NAME)
        device.pressBack()
        waitText("Home")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun searchTab_emptyPromptResultsSourceChipsAndNoMatch() {
        seedCatalog()
        launch()
        openTab("Search")

        // Blank search shows prompt + source filter chips.
        waitText("Search apps")
        waitText("Search by app or package name.")
        waitText("All")
        waitText("Modern Apps")

        // Search finds seeded app offline.
        setSearchQuery(SAMPLE_APP_NAME)
        waitText(SAMPLE_APP_NAME)

        // Switching source filter to Proprietary hides the Modern Apps listing.
        clickCenter(waitText("Proprietary"))
        waitTextContains("No results for")
        waitText("Try a different name or package ID.")

        // Switching source filter to Modern Apps brings the listing back.
        clickCenter(waitText("Modern Apps"))
        waitText(SAMPLE_APP_NAME)

        // Unmatched query displays explicit no-results empty state.
        setSearchQuery("ZqxjkvAppstoreNoMatch")
        waitTextContains("No results for")
        assertNull("seeded app leaked into no-match query", device.findObject(By.text(SAMPLE_APP_NAME)))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun librarySourceFilterChips_filterInstalledApps_andFabOpensPrioritySources() {
        seedCatalog()
        restoreDefaultSources()
        launch()
        openTab("Library")

        // #963: Library renders Installed header and source-repo filter chip carousel with counts.
        waitText("Installed")
        waitTextContains("All (")
        waitTextContains("Modern Apps (")
        waitText("App Store")

        // Filtering to a repo with 0 installed apps hides our Modern Apps entry.
        val zeroChip = findLibraryChip("Proprietary (0)") ?: findLibraryChip("F-Droid (0)")
        assertNotNull("expected a zero-count source filter chip in Library", zeroChip)
        clickCenter(zeroChip!!)
        assertNull(
            "Modern Apps installed row leaked into a zero-count repo filter",
            device.wait(Until.findObject(By.text("App Store")), SHORT_TIMEOUT),
        )

        // Switching back to Modern Apps restores the installed app row.
        val modernAppsChip = findLibraryChip("Modern Apps (")
        assertNotNull("Modern Apps chip missing in Library", modernAppsChip)
        clickCenter(modernAppsChip!!)
        waitText("App Store")

        // #963: Sources FAB opens pushed Route.Sources screen.
        val sourcesFab = waitDesc("Sources")
        clickCenter(sourcesFab)
        waitText("Sources")
        waitText("Background update checks")
        waitText("Automatically install updates")

        // #1004: Verify AppSource.PRIORITY ordering on Sources:
        // Modern Apps -> Proprietary -> Accrescent -> F-Droid -> IzzyOnDroid -> Play Store (anonymous).
        val expectedOrder =
            listOf(
                "Modern Apps",
                "Proprietary",
                "Accrescent",
                "F-Droid",
                "IzzyOnDroid",
                "Play Store (anonymous)",
            )
        val seenPositions = mutableListOf<Pair<String, Int>>()
        var scrollOffset = 0
        for (label in expectedOrder) {
            var node = device.findObject(By.text(label))
            var attempts = 0
            while (node == null && attempts < 6) {
                swipeUp()
                scrollOffset += 1_000
                attempts++
                node = device.findObject(By.text(label))
            }
            assertNotNull("Sources screen missing repo in priority list: $label", node)
            seenPositions.add(label to (scrollOffset + node!!.visibleBounds.top))
        }
        for (i in 0 until seenPositions.lastIndex) {
            val (earlierName, earlierY) = seenPositions[i]
            val (laterName, laterY) = seenPositions[i + 1]
            assertTrue(
                "expected $earlierName (y=$earlierY) above $laterName (y=$laterY) in AppSource.PRIORITY order",
                earlierY < laterY,
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun sourcesSettings_autoInstallToggleAndAllDisabledWarning() {
        seedCatalog()
        restoreDefaultSources()
        try {
            launch()
            openTab("Library")
            clickCenter(waitDesc("Sources"))
            waitText("Sources")

            // Toggle Automatically install updates and verify persistence across navigation.
            val autoRow = waitText("Automatically install updates")
            val autoSwitchBefore = findSwitchForRow(autoRow)
            assertNotNull("auto-install switch missing", autoSwitchBefore)
            val wasAutoChecked = autoSwitchBefore!!.isChecked
            autoSwitchBefore.click()
            Thread.sleep(SETTLE_MS)

            clickCenter(waitDesc("Back"))
            waitText("Installed")
            clickCenter(waitDesc("Sources"))
            val autoSwitchAfter = findSwitchForRow(waitText("Automatically install updates"))
            assertNotNull("auto-install switch missing after return", autoSwitchAfter)
            assertEquals("auto-install toggle must persist", !wasAutoChecked, autoSwitchAfter!!.isChecked)
            // Restore original auto-install toggle.
            autoSwitchAfter.click()
            Thread.sleep(SETTLE_MS)

            // Turn off the enabled first-party sources to verify the all-disabled warning banner.
            for (source in listOf("Modern Apps", "Proprietary")) {
                val row = scrollToText(source)
                val sw = findSwitchForRow(row)
                if (sw != null && sw.isChecked) {
                    sw.click()
                    Thread.sleep(SETTLE_MS)
                }
            }
            // Scroll back to top so the banner is visible.
            repeat(3) { swipeDown() }
            waitText("All sources are off. Turn one on to browse apps.")
            assertEquals(packageName, device.currentPackageName)
        } finally {
            restoreDefaultSources()
        }
    }

    @Test
    fun appDetail_nonInstalledFactsAndInstalledUninstallDialog() {
        seedCatalog()
        restoreDefaultSources()
        launch()

        // 1. Non-installed seeded app detail via Search: Install button, description, What's new, Package.
        openTab("Search")
        setSearchQuery(SAMPLE_APP_NAME)
        clickCenter(waitText(SAMPLE_APP_NAME))
        waitText(SAMPLE_APP_NAME)
        waitText("Install")
        val readMore = device.wait(Until.findObject(By.text("Read more")), SHORT_TIMEOUT)
        if (readMore != null) {
            clickCenter(readMore)
            waitText("Show less")
        }
        scrollToText("What's new")
        scrollToText("Package")
        waitText(SAMPLE_PKG)
        device.pressBack()

        // 2. Installed own-package detail via Library: Open + Uninstall confirmation dialog (Cancel).
        openTab("Library")
        waitText("Installed")
        clickCenter(waitText("App Store"))
        waitText("Open")
        val uninstallBtn = waitDesc("Uninstall")
        clickCenter(uninstallBtn)
        waitText("Uninstall App Store?")
        waitText("Remove $packageName. You can reinstall it anytime.")
        clickCenter(waitText("Cancel"))
        assertNull(
            "uninstall dialog still showing after Cancel",
            device.wait(Until.findObject(By.text("Uninstall App Store?")), SHORT_TIMEOUT),
        )
        waitText("Open")
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Seeding & prefs helpers
    // ------------------------------------------------------------------

    private fun seedCatalog() {
        val db = AppStoreDatabaseRepository.get(targetContext).database
        val info = targetContext.packageManager.getPackageInfo(packageName, 0)
        val ownApp =
            UnifiedApp(
                packageName = packageName,
                source = AppSource.MODERN_APPS,
                name = "App Store",
                summary = "Security-first open-source app store",
                description = "Seeded local catalogue entry for installed App Store detail and Library tests.",
                categories = listOf(CAT_UTILITIES),
                versionName = info.versionName ?: "2.7.1",
                versionCode = info.longVersionCode,
                sizeBytes = 4_000_000L,
                repoUrl = DefaultRepos.MODERN_APPS.url,
                lastUpdated = FIXED_TS,
                addedTimestamp = FIXED_TS,
            )
        val sampleApp =
            UnifiedApp(
                packageName = SAMPLE_PKG,
                source = AppSource.MODERN_APPS,
                name = SAMPLE_APP_NAME,
                summary = "Deterministic offline utility fixture",
                description =
                    "Line one of the seeded utility description for E2E detail verification.\n" +
                        "Line two expands the body across multiple paragraphs.\n" +
                        "Line three ensures Read more collapses and expands on phone screens.\n" +
                        "Line four keeps the description comfortably above the collapse threshold.\n" +
                        "Line five completes the deterministic sample description text.",
                author = "Modern Apps",
                categories = listOf(CAT_UTILITIES),
                versionName = "1.4.0",
                versionCode = 140L,
                sizeBytes = 2_400_000L,
                targetSdk = 36,
                license = "GPL-3.0-only",
                whatsNew = "Deterministic offline release notes for E2E verification.",
                repoUrl = DefaultRepos.MODERN_APPS.url,
                lastUpdated = FIXED_TS + 1_000L,
                addedTimestamp = FIXED_TS + 1_000L,
            )
        runBlocking {
            db.cachedAppDao().upsertAll(listOf(ownApp.toEntity(), sampleApp.toEntity()))
        }
    }

    private fun restoreDefaultSources() {
        val scope = CoroutineScope(Dispatchers.IO)
        try {
            val settings = SettingsRepository(targetContext, scope)
            runBlocking {
                for (source in AppSource.TOGGLEABLE) {
                    settings.setSourceEnabled(source, source in AppSource.DEFAULT_ENABLED)
                }
                settings.setAutoInstallUpdates(SettingsRepository.DEFAULT_AUTO_INSTALL_UPDATES)
            }
        } finally {
            scope.cancel()
        }
    }

    // ------------------------------------------------------------------
    // UiAutomator helpers
    // ------------------------------------------------------------------

    private fun launch() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT),
        )
        waitText("Home")
    }

    private fun openTab(label: String) {
        clickCenter(waitText(label))
    }

    private fun setSearchQuery(query: String) {
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT)
        assertNotNull("search input field never appeared", field)
        field!!.click()
        field.setText(query)
        Thread.sleep(SETTLE_MS)
    }

    private fun findLibraryChip(prefix: String): UiObject2? {
        device.wait(Until.findObject(By.textContains(prefix)), 2_000L)?.let { return it }
        val anchor = device.findObject(By.textContains("All (")) ?: return null
        val y = anchor.visibleBounds.centerY()
        val w = device.displayWidth
        repeat(4) {
            device.swipe((w * 0.85).toInt(), y, (w * 0.15).toInt(), y, 12)
            Thread.sleep(350L)
            device.findObject(By.textContains(prefix))?.let { return it }
        }
        repeat(4) {
            device.swipe((w * 0.15).toInt(), y, (w * 0.85).toInt(), y, 12)
            Thread.sleep(350L)
            device.findObject(By.textContains(prefix))?.let { return it }
        }
        return null
    }

    private fun findSwitchForRow(row: UiObject2): UiObject2? =
        device
            .findObjects(By.checkable(true))
            .orEmpty()
            .firstOrNull { kotlin.math.abs(it.visibleBounds.centerY() - row.visibleBounds.centerY()) < 100 }

    private fun waitText(text: String): UiObject2 {
        val obj = waitWithClearCache { device.findObject(By.text(text)) }
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitTextContains(snippet: String): UiObject2 {
        val obj = waitWithClearCache { device.findObject(By.textContains(snippet)) }
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    private fun waitDesc(desc: String): UiObject2 {
        val obj = waitWithClearCache { device.findObject(By.pkg(packageName).desc(desc)) }
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    private fun waitWithClearCache(
        timeoutMs: Long = TIMEOUT,
        finder: () -> UiObject2?,
    ): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCatching { instrumentation.uiAutomation.clearCache() }
            finder()?.let { return it }
            Thread.sleep(200L)
        }
        return null
    }

    private fun scrollToText(text: String): UiObject2 {
        repeat(8) {
            device.findObject(By.text(text))?.let { return it }
            swipeUp()
        }
        return waitText(text)
    }

    private fun swipeUp() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.75).toInt(), w / 2, (h * 0.30).toInt(), 18)
        Thread.sleep(400L)
    }

    private fun swipeDown() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.30).toInt(), w / 2, (h * 0.80).toInt(), 18)
        Thread.sleep(400L)
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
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
        const val TIMEOUT = 20_000L
        const val SHORT_TIMEOUT = 3_000L
        const val GATE_TIMEOUT = 4_000L
        const val SETTLE_MS = 600L
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        const val CAT_UTILITIES = "Utilities"
        const val SAMPLE_PKG = "com.example.e2e.utility"
        const val SAMPLE_APP_NAME = "E2E Utility App"
        const val FIXED_TS = 1_781_000_000_000L
    }
}
