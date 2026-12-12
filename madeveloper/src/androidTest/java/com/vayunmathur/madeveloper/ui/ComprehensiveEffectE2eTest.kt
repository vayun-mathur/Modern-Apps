package com.vayunmathur.madeveloper.ui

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for Developer: assertions are effects visible in
 * the accessibility tree after a real interaction, not launch smoke.
 *
 * There is no androidTest-usable fake seam for git-host data: the repository
 * fetcher is a constructor seam inside the app process (instrumented tests
 * run in the test APK's process), so tests assert whichever honest branch
 * the device produces — real rows when the host answers, or the explicit
 * empty/error states when it does not. The interaction must still change
 * the screen in either branch.
 *
 * Repo detail in this app has no stars/readme surface (verified in src/main:
 * RepoScreenContent shows Clone URL, Branch, Recent commits and the file
 * tree, with "No files" / "Couldn't load repository" as its honest empty
 * states); those real fields are what the detail test asserts.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun catalogThenRepoDetail_showsDetailContentOrHonestEmpty() {
        val device = launchApp()

        // Catalog leg: the read-only builds catalog renders its subtitle and
        // then either build rows or its honest empty/error state.
        waitText(device, "Pushed installs")
        clickText(device, "Available builds")
        waitText(device, "Read-only catalog")
        waitAny(device, "No builds", "Couldn't load catalog", "Builds")
        device.pressBack()

        // Repo leg: with no hosted repos the honest "No repositories" state
        // is the effect (repo detail is IMPOSSIBLE offline). Otherwise open
        // the first repository row below the section header.
        waitText(device, "Repositories")
        if (device.wait(Until.findObject(By.text("No repositories")), SHORT_MS) != null) {
            waitText(device, "No repositories")
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        openFirstRepoRow(device)

        // Detail effect: repo chrome and real detail fields (or the repo's
        // own honest loading/error/empty states) replace the home dashboard.
        waitAny(
            device,
            "Clone URL",
            "Recent commits",
            "Loading repository…",
            "Couldn't load repository",
            "No files",
        )
        assertNull(
            "home quick links must be replaced by the repo detail",
            device.findObject(By.text("Quick links")),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun testsPage_showsTestListOrHonestEmptyState() {
        val device = launchApp()

        waitText(device, "Pushed installs")
        clickText(device, "Test history")

        // Effect: the CI page renders its title plus a real run list
        // (Latest/History/Running rows) or its honest empty/offline states.
        waitText(device, "CI tests")
        waitAny(
            device,
            "No CI runs",
            "Latest",
            "History",
            "No previous runs",
            "Running now",
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    /** Taps the first clickable row rendered below the Repositories header. */
    private fun openFirstRepoRow(device: UiDevice) {
        val header = waitText(device, "Repositories")
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val candidate = device.findObjects(By.clickable(true)).firstOrNull { obj ->
                obj.visibleBounds.top >= header.visibleBounds.bottom &&
                    !obj.text.isNullOrBlank()
            }
            if (candidate != null) {
                val bounds = candidate.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                Thread.sleep(600)
                return
            }
            Thread.sleep(250)
        }
        throw AssertionError("no repository row appeared below the Repositories header")
    }

    // -- Launch / permissions -------------------------------------------------

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        val intent =
            checkNotNull(targetContext.packageManager.getLaunchIntentForPackage(pkg)) {
                "no launcher intent for $pkg"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        return device
    }

    private fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Non-grantable permission (e.g. REQUEST_INSTALL_PACKAGES).
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report any gate.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    // -- UiAutomator helpers (same pattern as CoreJourneyTest) ----------------

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s REQUEST_INSTALL_PACKAGES allow",
            )
    }
}
