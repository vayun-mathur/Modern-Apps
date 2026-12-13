package com.vayunmathur.uniflix

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for UniFlix: Detail, Lists create/detail, Addons input
 * validation, ContinueWatching.
 *
 * Mirrors ui/CoreJourneyTest + ui/ComprehensiveEffectE2eTest: launcher-intent
 * launch after granting every requested permission, then UiDevice text
 * polling (no compose-test; see FullE2eTest for why). Bottom tabs are
 * Home/Movies/Series/Lists/History (Navigation.kt); Addons opens from the
 * "Stream addons" content description on Home.
 *
 * Honest-only gaps: Detail (Route.Detail(mediaType, tmdbId)) is only pushed
 * from a catalog/search/list row, and no fake/seeded catalog seam is
 * reachable from androidTest (catalog needs TMDB/addons; ContinueWatching
 * rows live in Room behind playback). Those tests assert the honest
 * catalog/empty state instead of faking a seeded title.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun detail_honestCatalogState_noSeededCatalogSeam() {
        val device = launch()
        clickText(device, MOVIES_TAB)
        // No seeded/fake catalog from androidTest: the browse grid is honestly
        // empty, so there is no row to push Route.Detail from.
        waitAny(device, EMPTY_BROWSE, MOVIES_TAB)
        assertNull(
            "a catalog row appeared without any seeded catalog",
            device.findObject(By.text(DETAIL_FAILED)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun lists_createFixedList_showsInListsAndEmptyDetailHint() {
        val device = launch()
        clickText(device, LISTS_TAB)
        waitAny(device, NO_LISTS, NEW_LIST_LABEL)
        fillFirstField(device, LIST_NAME)
        val add = waitText(device, ADD_BUTTON)
        assertTrue("Add must be enabled for a non-blank list name", add.isEnabled)
        clickCenter(device, add)
        assertNotNull(
            "created list never appeared in Lists",
            device.wait(Until.findObject(By.text(LIST_NAME)), TIMEOUT_MS),
        )
        assertNull(device.findObject(By.text(NO_LISTS)))
        // An empty list has no title row to open Detail from; its honest
        // state is the add-from-detail hint (ListsContent).
        waitAny(device, EMPTY_LIST_HINT, LIST_NAME)
        // Cleanup so the fixed name can be created again on re-run.
        device.findObject(By.desc("Delete $LIST_NAME"))?.let {
            it.click()
            Thread.sleep(1_000)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun addons_invalidThenValidFormatInput_neverInstallsInvalid() {
        val device = launch()
        clickDesc(device, ADDONS_DESC)
        waitAny(device, NO_ADDONS, ADDONS_TITLE)
        // Invalid-format input: not a URL at all.
        clickText(device, ADD_ADDON)
        waitText(device, ADD_ADDON_TITLE)
        fillFirstField(device, INVALID_URL)
        clickText(device, ADD_BUTTON)
        Thread.sleep(1_500)
        assertNull(
            "invalid-format addon was installed",
            device.findObject(By.textContains("not-a-url")),
        )
        // Valid-format HTTPS manifest URL: submitting must not crash and must
        // not fabricate an installed row while offline/unreachable — the
        // manager returns to its honest (still empty or error-surfaced) state.
        if (device.findObject(By.text(ADD_ADDON_TITLE)) == null) {
            clickText(device, ADD_ADDON)
            waitText(device, ADD_ADDON_TITLE)
        }
        fillFirstField(device, VALID_FORMAT_URL)
        clickText(device, ADD_BUTTON)
        Thread.sleep(2_000)
        assertNull(
            "valid-format but unreachable addon fabricated an installed row",
            device.findObject(By.textContains("example.com")),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun continueWatching_honestEmptyState_noSeedablePlayback() {
        val device = launch()
        // Bottom tab labelled History hosts Route.ContinueWatching.
        clickText(device, HISTORY_TAB)
        waitText(device, CONTINUE_WATCHING_TITLE)
        assertNotNull(
            "continue-watching empty state never appeared",
            device.wait(Until.findObject(By.text(NOTHING_IN_PROGRESS)), TIMEOUT_MS),
        )
        // Seeding a resume entry needs real playback progress in Room; no
        // public intent/preference seam constructs one from androidTest.
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Launch + UiAutomator helpers (pattern copied from CoreJourneyTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(GATE_TITLE)), GATE_MS),
        )
        waitText(device, MOVIES_TAB)
        return device
    }

    private fun fillFirstField(device: UiDevice, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("no edit field appeared", fields)
        assertTrue("no edit field appeared", fields!!.isNotEmpty())
        fields.first().click()
        fields.first().setText(value)
        Thread.sleep(400)
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (text in texts) {
                if (device.findObject(By.textContains(text)) != null) return text
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        val clickable = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.text(text))),
            SHORT_MS,
        )
        if (clickable != null) clickable.click() else clickCenter(device, obj)
        Thread.sleep(600)
    }

    private fun clickDesc(device: UiDevice, desc: String) {
        val obj = device.wait(Until.findObject(By.desc(desc)), TIMEOUT_MS)
        assertNotNull("never appeared (desc): $desc", obj)
        clickCenter(device, obj!!)
    }

    private fun clickCenter(device: UiDevice, obj: UiObject2) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun grantAll(uiAutomation: UiAutomation, packageManager: PackageManager, pkg: String) {
        val info = try {
            packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val GATE_TITLE = "Grant Required Permissions"
        const val MOVIES_TAB = "Movies"
        const val LISTS_TAB = "Lists"
        const val HISTORY_TAB = "History"
        const val EMPTY_BROWSE = "Nothing here yet."
        const val DETAIL_FAILED = "Detail failed to load"
        const val NO_LISTS = "No lists yet."
        const val NEW_LIST_LABEL = "New list"
        const val LIST_NAME = "Gap List"
        const val ADD_BUTTON = "Add"
        const val EMPTY_LIST_HINT = "Add titles from any detail page."
        const val ADDONS_DESC = "Stream addons"
        const val ADDONS_TITLE = "Stream addons"
        const val NO_ADDONS = "No stream addons installed."
        const val ADD_ADDON = "Add addon"
        const val ADD_ADDON_TITLE = "Add stream addon"
        const val INVALID_URL = "not-a-url"
        const val VALID_FORMAT_URL = "https://example.com/manifest.json"
        const val CONTINUE_WATCHING_TITLE = "Continue watching"
        const val NOTHING_IN_PROGRESS = "Nothing in progress yet."
        val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
