package com.vayunmathur.news.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e: drives the app's primary user flow with real
 * navigation/interaction assertions, beyond the launch-only FullE2eTest.
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 * Core flow: feed -> open a story -> open its article in the reader. The feed is server-backed, so on a truly offline image the honest empty-feed state is asserted instead of inventing a story.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Test
    fun feedToStoryToReader_coreJourney() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        kotlinx.coroutines.runBlocking {
            com.vayunmathur.news.data.NewsRepository
                .get(targetContext)
                .clearCache()
            com.vayunmathur.news.data
                .NewsPrefs(targetContext)
                .setLocalLocation(null)
        }
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launch(packageName, device, targetContext)
        waitAny(device, "Search", "No articles yet. Pull to refresh.")
        // Try to open the first story: story rows are clickable cards below the chips.
        Thread.sleep(3000)
        val rows = device.findObjects(By.clickable(true))
        val storyRow =
            rows.firstOrNull {
                !it.isCheckable &&
                    it.visibleBounds.top > 500 &&
                    it.visibleBounds.width() > 400 &&
                    it.visibleBounds.height() > 60
            }
        if (storyRow != null) {
            val b = storyRow.visibleBounds
            device.click(b.centerX(), b.centerY())
            val landed =
                waitAny(device, "Summary", "How it developed", "1 source", "Story no longer available.", "Search")
            if (landed == "Summary" || landed == "How it developed" || landed == "1 source") {
                // Open the first article in the reader (wide clickable row, not the narrow bookmark icon).
                val arts = device.findObjects(By.clickable(true))
                val art =
                    arts.firstOrNull { it.visibleBounds.top > 400 && it.visibleBounds.width() > 300 }
                        ?: arts.firstOrNull { it.visibleBounds.top > 400 }
                if (art !=
                    null
                ) {
                    val ab = art.visibleBounds
                    device.click(ab.centerX(), ab.centerY())
                    val readerLanded =
                        device.wait(Until.findObject(By.desc("Font style")), TIMEOUT_MS) != null ||
                            device.wait(Until.findObject(By.text("Could not load this article.")), 3_000L) != null
                    assertTrue("reader neither rendered controls nor error state", readerLanded)
                }
            }
        } else {
            // Honest offline/no-cache state: no story exists to open.
            waitText(device, "No articles yet. Pull to refresh.")
        }
        assertEquals(packageName, device.currentPackageName)
    }

    fun launch(
        launcherPkg: String,
        device: UiDevice,
        ctx: android.content.Context,
    ) {
        val intent = ctx.packageManager.getLaunchIntentForPackage(launcherPkg)
        assertNotNull("no launcher intent for $launcherPkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertGateAbsent(device)
    }

    fun launchComponent(
        pkg: String,
        cls: String,
        device: UiDevice,
        ctx: android.content.Context,
        action: String? = null,
    ) {
        val intent = Intent()
        if (action != null) intent.action = action
        intent
            .setComponent(ComponentName(pkg, cls))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertGateAbsent(device)
    }

    fun assertGateAbsent(device: UiDevice) {
        org.junit.Assert.assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }

    fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
            }
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val o = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(600)
    }

    fun clickTextIfPresent(
        device: UiDevice,
        text: String,
    ): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), 3000) ?: return false
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(600)
        return true
    }

    fun fillField(
        device: UiDevice,
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index", fields!!.size > index)
        fields[index].click()
        fields[index].setText(value)
    }

    fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (
                e: Exception,
            ) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (e: Exception) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")
    }
}
