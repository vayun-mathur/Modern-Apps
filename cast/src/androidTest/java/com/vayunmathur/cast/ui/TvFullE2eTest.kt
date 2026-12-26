package com.vayunmathur.cast.ui

import android.content.ComponentName
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.cast.R
import com.vayunmathur.cast.platform.FormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full TV-receiver e2e test: starts from the runner-cleared clean state, grants every requested
 * permission, and asserts it reaches the ready-to-receive idle screen on TV form factors.
 *
 * `MainActivity` routes phones to the sender (`Navigation`) and Android TV / Google TV devices
 * to the receiver (`TvNavigation`) via [FormFactor.isTv], so on phone devices (such as headless
 * `Medium_Phone`) this test skips by assumption rather than failing against the sender UI.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class TvFullE2eTest {
    @Test
    fun launch_grantsPermissions_showsReadyToReceive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        assumeTrue(
            "TV form factor required (FormFactor.isTv is false on phone)",
            FormFactor.isTv(targetContext),
        )
        val device = UiDevice.getInstance(instrumentation)
        val packageName = targetContext.packageName

        CastE2eHarness.grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        // Leanback-only launcher entry on TV: address the exported host by component.
        val intent =
            Intent(Intent.ACTION_MAIN)
                .setComponent(ComponentName(packageName, MAIN_ACTIVITY_CLASS))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(
                Until.findObject(By.text(CastE2eHarness.PERMISSION_GATE_TITLE)),
                CastE2eHarness.GATE_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "receiver ready screen never appeared; the app may have crashed on launch",
            device.wait(
                Until.findObject(By.text(targetContext.getString(R.string.tv_ready_title))),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.cast.MainActivity"
    }
}
