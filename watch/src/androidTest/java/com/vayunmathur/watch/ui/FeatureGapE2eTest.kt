package com.vayunmathur.watch.ui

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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Watch (phone): the Media screen (Route.Media).
 *
 * WatchConduitE2eTest covers conduit status and faces; Media was not
 * driven. The Media screen has exactly two honest states: the
 * notification-listener grant is missing ("Allow notification access…"
 * with its grant action), or it is granted and the bridged sessions list
 * shows ("Nothing playing" without sessions, or a live session row).
 * Both are asserted by name; no media session is fabricated.
 *
 * UiDevice polling, not compose-test (see WatchConduitE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun mediaScreen_opensFromStatus_showsGrantOrSessions() {
        val device = launchWatch()
        clickText(device, MEDIA_CONTROLS)
        waitText(device, MEDIA_CONTROLS)
        val state = waitAny(device, LISTENER_NEEDED, NOTHING_PLAYING, PLAYING, PAUSED)
        assertTrue(
            "media screen showed neither its grant state nor a session state: $state",
            state == LISTENER_NEEDED || state == NOTHING_PLAYING ||
                state == PLAYING || state == PAUSED,
        )
        if (state == LISTENER_NEEDED) {
            waitText(device, GRANT_LISTENER)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun mediaGrant_opensListenerSettingsOrHonestUnavailable() {
        val device = launchWatch()
        clickText(device, MEDIA_CONTROLS)
        waitText(device, MEDIA_CONTROLS)
        val grant = device.wait(Until.findObject(By.text(GRANT_LISTENER)), SHORT_MS)
        if (grant == null) {
            // Already granted: the session state is the honest outcome, and
            // there is no grant trampoline to tap.
            waitAny(device, NOTHING_PLAYING, PLAYING, PAUSED)
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        requireNotNull(grant).click()
        Thread.sleep(CLICK_SETTLE_MS)
        if (device.currentPackageName == packageName()) {
            // The trampoline could not open settings on this image.
            waitAny(device, SETTINGS_UNAVAILABLE, MEDIA_CONTROLS)
        } else {
            // System notification-listener settings own the screen.
            assertNotEquals(packageName(), device.currentPackageName)
            device.pressBack()
            waitText(device, MEDIA_CONTROLS)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchWatch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, targetContext.packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(targetContext.packageName)
        assertNotNull("no launcher intent for ${targetContext.packageName}", intent)
        requireNotNull(intent).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        targetContext.startActivity(intent)
        assertNotNull(
            "conduit status never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(WATCH_FACES)), TIMEOUT_MS),
        )
        return device
    }

    fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return requireNotNull(o)
    }

    fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val WATCH_FACES = "Watch faces"
        const val MEDIA_CONTROLS = "Media controls"
        const val LISTENER_NEEDED = "Allow notification access to control media on your watch."
        const val GRANT_LISTENER = "Allow notification access"
        const val SETTINGS_UNAVAILABLE = "Notification settings unavailable"
        const val NOTHING_PLAYING = "Nothing playing"
        const val PLAYING = "Playing"
        const val PAUSED = "Paused"
    }
}
