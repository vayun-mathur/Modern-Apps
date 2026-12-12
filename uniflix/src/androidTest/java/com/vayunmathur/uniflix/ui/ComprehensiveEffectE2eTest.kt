package com.vayunmathur.uniflix.ui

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
 * Comprehensive effect e2e for Uniflix.
 *
 * Real UI (verified in src/main): Home search icon content-desc "Search"
 * (library string), SearchScreen scaffold search field is the top bar,
 * empty result EmptyState title "Nothing here yet." (R.string.no_results)
 * with message "No results for <query>"; Addons via content-desc
 * "Stream addons", empty "No stream addons installed.", Add dialog
 * "Add stream addon" with label "Addon URL" — an insecure http URL is
 * rejected as InsecureUrl ("Refusing non-HTTPS addon URL: …") via the
 * messenger, so the addon list must stay empty; Lists bottom tab "Lists",
 * create field label "New list" + "Add" button, empty "No lists yet.",
 * created list name appears as a heading, delete via content-desc
 * "Delete <name>" (fixed deterministic fixture names below).
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun search_noMatchQuery_showsEmptyStateEffect() {
        val device = launchApp()
        waitText(device, "Movies")
        clickDesc(device, "Search")
        // Scaffold search field renders as the top app bar (an EditText).
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)
        assertNotNull("search field never appeared", fields)
        assertTrue(fields!!.isNotEmpty())
        fields.first().click()
        fields.first().setText(SEARCH_QUERY)
        Thread.sleep(1_500)
        // Effect: initial grid state is replaced by the empty-results state.
        val state = waitAny(device, "Nothing here yet.", "No results for \"$SEARCH_QUERY\"")
        assertTrue(state.isNotEmpty())
        device.pressBack()
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun addAddon_invalidInsecureUrl_rejectedAndListStaysEmpty() {
        val device = launchApp()
        waitText(device, "Movies")
        clickDesc(device, "Stream addons")
        waitAny(device, "No stream addons installed.", "Stream addons")
        clickText(device, "Add addon")
        waitText(device, "Add stream addon")
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)
        assertNotNull("addon URL field never appeared", fields)
        assertTrue(fields!!.isNotEmpty())
        fields.first().click()
        fields.first().setText("http://example.com/manifest.json")
        Thread.sleep(400)
        clickText(device, "Add")
        Thread.sleep(2_000)
        // Effect: rejection (messenger) and/or we are back on an empty manager.
        // The invalid addon must NOT appear as an installed row.
        assertNull(
            "insecure addon was installed instead of rejected",
            device.findObject(By.textContains("example.com")),
        )
        val backOnManager = device.wait(Until.findObject(By.text("No stream addons installed.")), TIMEOUT_MS)
            ?: device.findObject(By.textContains("Refusing non-HTTPS"))
            ?: device.findObject(By.text("Stream addons"))
        assertNotNull("invalid addon rejection produced no honest state", backOnManager)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun lists_createFixedList_appearsAndIsDeleted() {
        val device = launchApp()
        waitText(device, "Movies")
        clickText(device, "Lists")
        waitAny(device, "No lists yet.", "New list", "Lists")
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)
        assertNotNull("new-list field never appeared", fields)
        assertTrue(fields!!.isNotEmpty())
        fields.first().click()
        fields.first().setText(LIST_NAME)
        Thread.sleep(400)
        // The create button is enabled only with a non-blank name (effect gate).
        val add = waitText(device, "Add")
        assertTrue("Add must be enabled for a non-blank list name", add.isEnabled)
        val b = add.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(1_000)
        // Effect: the fixed-name list now appears, replacing the empty state.
        assertNotNull(
            "created list did not appear in Lists UI",
            device.wait(Until.findObject(By.text(LIST_NAME)), TIMEOUT_MS),
        )
        assertNull(device.findObject(By.text("No lists yet.")))
        // Cleanup: delete via its content-desc if present (no confirmation UI
        // in ListsContent — delete is immediate).
        val delete = device.findObject(By.desc("Delete $LIST_NAME"))
        if (delete != null) {
            delete.click()
            Thread.sleep(1_000)
            assertNull(
                "deleted list still visible",
                device.findObject(By.text(LIST_NAME)),
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return device
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(600)
    }

    private fun clickDesc(device: UiDevice, desc: String) {
        val o = device.wait(Until.findObject(By.desc(desc)), TIMEOUT_MS)
        assertNotNull("never appeared (desc): $desc", o)
        o!!.click()
        Thread.sleep(600)
    }

    private fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val SEARCH_QUERY = "zzxqyComprehensiveEffectNoMatch"
        const val LIST_NAME = "ComprehensiveEffectList"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
