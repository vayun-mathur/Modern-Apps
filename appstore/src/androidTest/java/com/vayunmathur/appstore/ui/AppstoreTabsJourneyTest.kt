package com.vayunmathur.appstore.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Journey over every bottom tab and the pushed Sources route opened from the
 * Library FAB, asserting screen-specific content (not just static chrome).
 * Also toggles a source off and back on and asserts the state survives leaving
 * and returning to Sources.
 */
@RunWith(AndroidJUnit4::class)
class AppstoreTabsJourneyTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun tabs_eachTabShowsItsOwnContent() {
        seedOwnApp()
        restoreDefaultSources()
        launch()

        openTab("Library")
        assertNotNull(
            "Library tab never showed its installed-apps surface",
            waitObj { device.findObject(By.textContains("Installed")) },
        )
        openSourcesFromLibrary()
        assertNotNull(
            "Sources screen never listed F-Droid",
            scrollToText("F-Droid"),
        )
        assertNotNull(
            "Sources screen never listed Accrescent",
            waitObj { device.findObject(By.textContains("Accrescent")) },
        )
        clickSafe { device.findObject(By.pkg(packageName).desc("Back")) }
        openTab("Search")
        assertNotNull(
            "Search tab never showed its field",
            waitObj { device.findObject(By.clazz("android.widget.EditText")) },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun sources_toggleSource_persistsAcrossNavigation() {
        seedOwnApp()
        restoreDefaultSources()
        try {
            launch()
            openTab("Library")
            openSourcesFromLibrary()
            val row = scrollToText("F-Droid")
            assertNotNull("F-Droid source row missing", row)
            val rowSwitch = findSwitchForRow(row!!)
            assertNotNull("no switch found on the F-Droid row", rowSwitch)
            val wasChecked = rowSwitch!!.isChecked
            clickCenter(rowSwitch)
            Thread.sleep(SETTLE_MS)

            clickSafe { device.findObject(By.pkg(packageName).desc("Back")) }
            openTab("Home")
            openTab("Library")
            openSourcesFromLibrary()
            val rowAfter = scrollToText("F-Droid")
            assertNotNull("F-Droid source row missing after return", rowAfter)
            val switchAfter = findSwitchForRow(rowAfter!!)
            assertNotNull("no switch found on the F-Droid row after return", switchAfter)
            assertEquals("source toggle must persist across navigation", !wasChecked, switchAfter!!.isChecked)
            // Restore the user's original state.
            clickCenter(switchAfter)
            Thread.sleep(SETTLE_MS)
        } finally {
            restoreDefaultSources()
        }
    }

    private fun launch() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "Home tab never appeared",
            waitObj { device.findObject(By.text("Home")) },
        )
    }

    private fun seedOwnApp() {
        val db = AppStoreDatabaseRepository.get(targetContext).database
        val info = targetContext.packageManager.getPackageInfo(packageName, 0)
        val ownApp =
            UnifiedApp(
                packageName = packageName,
                source = AppSource.MODERN_APPS,
                name = "App Store",
                summary = "Security-first open-source app store",
                description = "Seeded local catalogue listing for tabs journey verification.",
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

    private fun restoreDefaultSources() {
        val scope = CoroutineScope(Dispatchers.IO)
        try {
            val settings = SettingsRepository(targetContext, scope)
            runBlocking {
                for (source in AppSource.TOGGLEABLE) {
                    settings.setSourceEnabled(source, source in AppSource.DEFAULT_ENABLED)
                }
            }
        } finally {
            scope.cancel()
        }
    }

    private fun openTab(label: String) {
        clickSafe { device.findObject(By.text(label)) }
        Thread.sleep(SETTLE_MS)
    }

    private fun openSourcesFromLibrary() {
        clickSafe { device.findObject(By.pkg(packageName).desc("Sources")) }
        assertNotNull(
            "Sources screen never appeared",
            waitObj { device.findObject(By.text("Sources")) },
        )
    }

    private fun findSwitchForRow(row: UiObject2): UiObject2? {
        runCatching { instrumentation.uiAutomation.clearCache() }
        val rowCenterY = row.visibleBounds.centerY()
        return device
            .findObjects(By.checkable(true))
            .orEmpty()
            .firstOrNull { kotlin.math.abs(it.visibleBounds.centerY() - rowCenterY) < 100 }
    }

    private fun scrollToText(text: String): UiObject2? {
        waitObj(timeoutMs = 3_000L) { device.findObject(By.text(text)) }?.let { return it }
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(6) {
            device.swipe(w / 2, (h * 0.75).toInt(), w / 2, (h * 0.30).toInt(), 18)
            Thread.sleep(400L)
            runCatching { instrumentation.uiAutomation.clearCache() }
            device.findObject(By.text(text))?.let { return it }
        }
        return waitObj { device.findObject(By.text(text)) }
    }

    private fun clickSafe(finder: () -> UiObject2?) {
        val deadline = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < deadline) {
            runCatching { instrumentation.uiAutomation.clearCache() }
            val target = finder()
            if (target != null) {
                try {
                    clickCenter(target)
                    return
                } catch (_: StaleObjectException) {
                    // Recomposition mid-transition; retry against the fresh hierarchy.
                }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("target never became clickable within ${TIMEOUT}ms")
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun waitObj(
        timeoutMs: Long = TIMEOUT,
        finder: () -> UiObject2?,
    ): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCatching { instrumentation.uiAutomation.clearCache() }
            finder()?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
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
        const val POLL_MS = 200L
        const val SETTLE_MS = 500L
        const val FIXED_TS = 1_781_000_000_000L
    }
}
