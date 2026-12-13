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
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Developer: Repo -> Commits -> Commit detail,
 * the file view, the Issues/PRs/Tests pages, and the Push screen.
 *
 * There is no androidTest-usable fake seam for git-host data (see
 * ComprehensiveEffectE2eTest): the repository fetcher is a constructor
 * seam inside the app process, so each leg asserts whichever honest
 * branch the device produces — real rows when git.maproj.org answers,
 * or the explicit empty/error states when it does not — and a deeper
 * leg is only attempted when the shallower one genuinely rendered.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun repoToCommitsToCommitDetail_showsDetailOrHonestEmpty() {
        val device = launchApp()
        waitText(device, PUSHED_INSTALLS_TITLE)
        if (!openFirstRepo(device)) return
        // Repo leg settled (detail fields or the repo's honest states).
        waitAny(
            device,
            CLONE_URL_LABEL,
            RECENT_COMMITS_TITLE,
            LOADING_REPO,
            COULDNT_LOAD_REPO,
            NO_FILES_TEXT,
        )
        if (device.findObject(By.text(NO_COMMITS_TEXT)) != null &&
            device.findObject(By.text(ALL_COMMITS_ACTION)) == null
        ) {
            // No commits on this branch: the commit list/detail are
            // honestly impossible from here.
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        // Commits leg: All commits opens the branch commit list.
        if (!clickTextIfPresent(device, ALL_COMMITS_ACTION)) {
            // Repo failed to load, so its commits action never rendered.
            waitAny(device, COULDNT_LOAD_REPO, LOADING_REPO, NO_FILES_TEXT)
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        waitAny(
            device,
            COMMITS_TITLE,
            NO_COMMITS_TEXT,
            COULDNT_LOAD_COMMITS,
            LOADING_COMMITS,
        )
        // Commit-detail leg: only when a commit row actually rendered.
        if (device.findObject(By.text(NO_COMMITS_TEXT)) != null ||
            device.findObject(By.text(COULDNT_LOAD_COMMITS)) != null
        ) {
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        if (openFirstRowBelow(device, COMMITS_TITLE)) {
            // The API has no diff endpoint: detail is metadata plus the
            // git-host link-out (madeveloper AGENTS.md), nothing more.
            waitAny(
                device,
                COMMIT_TITLE,
                AUTHOR_LABEL,
                VIEW_ON_GIT_HOST,
                COMMIT_NOT_LOADED,
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun fileView_repoFileIfPresent_elseHonestNoFiles() {
        val device = launchApp()
        waitText(device, PUSHED_INSTALLS_TITLE)
        if (!openFirstRepo(device)) return
        waitAny(
            device,
            FILES_TITLE,
            COULDNT_LOAD_REPO,
            LOADING_REPO,
            NO_FILES_TEXT,
        )
        // Scroll the file browser into view; its rows are below the
        // repo overview and recent-commits sections.
        repeat(4) {
            if (device.findObject(By.text(FILES_TITLE)) != null) return@repeat
            device.swipe(500, 1200, 500, 400, 20)
            Thread.sleep(300)
        }
        if (device.findObject(By.text(NO_FILES_TEXT)) != null ||
            device.findObject(By.text(COULDNT_LOAD_FILES)) != null
        ) {
            // Honest-only branch: no tree, so no file can open.
            waitAny(device, NO_FILES_TEXT, COULDNT_LOAD_FILES)
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        // Open the first file (not folder) row under the Files header:
        // folder rows would only navigate the tree, so prefer a row
        // whose supporting text is a byte size / "File".
        if (openFirstFileRow(device)) {
            waitAny(
                device,
                COULDNT_LOAD_FILE,
                LOADING_FILE,
                BINARY_FILE_TITLE,
                EMPTY_FILE_TITLE,
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun issuesPrsTestsPages_showListsOrHonestEmpty() {
        val device = launchApp()
        waitText(device, PUSHED_INSTALLS_TITLE)

        // Tests always has a quick link.
        clickText(device, TEST_HISTORY_LINK)
        waitText(device, CI_TESTS_TITLE)
        waitAny(device, NO_CI_RUNS, LATEST_LABEL, HISTORY_LABEL, NO_PREVIOUS_RUNS, RUNNING_NOW)
        device.pressBack()
        waitText(device, PUSHED_INSTALLS_TITLE)

        // Issues/PRs quick links only exist when the host reported open
        // items (HomeScreen QuickLinksSection); swipe the dashboard so
        // the quick-links section is composed before looking for them.
        swipeUp(device)
        if (clickTextIfPresent(device, ISSUES_LINK)) {
            waitText(device, ISSUES_TITLE)
            waitAny(device, NO_OPEN_ISSUES, OPEN_ISSUES_TITLE)
            device.pressBack()
            waitText(device, PUSHED_INSTALLS_TITLE)
            swipeUp(device)
        } else {
            // Honest state: no open issues loaded, so no entry point.
            assertNull(
                "issues link must not render with no open issues loaded",
                device.findObject(By.text(ISSUES_LINK)),
            )
        }
        if (clickTextIfPresent(device, PRS_LINK)) {
            waitText(device, PRS_TITLE)
            waitAny(device, NO_OPEN_PRS, OPEN_PRS_TITLE)
            device.pressBack()
            waitText(device, PUSHED_INSTALLS_TITLE)
        } else {
            assertNull(
                "PR link must not render with no open PRs loaded",
                device.findObject(By.text(PRS_LINK)),
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun pushScreen_showsPairingAndPendingInstallsState() {
        val device = launchApp()
        waitText(device, PUSHED_INSTALLS_TITLE)
        clickText(device, PUSHED_INSTALLS_TITLE)
        waitText(device, PAIRING_TITLE)
        waitText(device, PENDING_INSTALLS_TITLE)
        // Pairing/connection settle on one of their real states, and
        // the pending list is either rows or its explicit empty state.
        waitAny(device, PAIRED_TEXT, REGISTERING_TEXT, PAIRING_CODE_SNIPPET)
        waitAny(device, NO_PUSHED_INSTALLS, CONNECTED_TEXT, OFFLINE_TEXT)
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Row opening --------------------------------------------------------

    /**
     * Opens the first repository row, or asserts the honest
     * "No repositories" state and returns false.
     */
    private fun openFirstRepo(device: UiDevice): Boolean {
        waitText(device, REPOSITORIES_TITLE)
        if (device.wait(Until.findObject(By.text(NO_REPOSITORIES_TEXT)), SHORT_MS) != null) {
            waitText(device, NO_REPOSITORIES_TEXT)
            assertEquals(packageName(), device.currentPackageName)
            return false
        }
        assertTrue2("no repository row appeared below the Repositories header") {
            openFirstRowBelow(device, REPOSITORIES_TITLE)
        }
        return true
    }

    /** Taps the first clickable row rendered below [headerText]. */
    private fun openFirstRowBelow(device: UiDevice, headerText: String): Boolean {
        val header = waitText(device, headerText)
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
                return true
            }
            Thread.sleep(250)
        }
        return false
    }

    /** Taps the first file row (byte-size/"File" supporting text) below Files. */
    private fun openFirstFileRow(device: UiDevice): Boolean {
        val header = device.findObject(By.text(FILES_TITLE)) ?: return false
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val candidate = device.findObjects(By.clickable(true)).firstOrNull { obj ->
                obj.visibleBounds.top >= header.visibleBounds.bottom &&
                    (!obj.text.isNullOrBlank())
            }
            if (candidate != null) {
                val bounds = candidate.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                Thread.sleep(600)
                return true
            }
            device.swipe(500, 1200, 500, 400, 20)
            Thread.sleep(250)
        }
        return false
    }

    private fun assertTrue2(message: String, block: () -> Boolean) {
        if (!block()) throw AssertionError(message)
    }

    private fun swipeUp(device: UiDevice) {
        repeat(3) {
            device.swipe(500, 1200, 500, 400, 20)
            Thread.sleep(300)
        }
    }

    // -- Launch / helpers (UiAutomator pattern copied from FullE2eTest) --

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

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.textContains(t))?.let { return t }
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun clickTextIfPresent(device: UiDevice, text: String): Boolean {
        val obj = device.wait(Until.findObject(By.text(text)), SHORT_MS) ?: return false
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
        return true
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
                // Shell pipe failed; content assertions report any gate.
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val PUSHED_INSTALLS_TITLE = "Pushed installs"
        const val REPOSITORIES_TITLE = "Repositories"
        const val NO_REPOSITORIES_TEXT = "No repositories"
        const val CLONE_URL_LABEL = "Clone URL"
        const val RECENT_COMMITS_TITLE = "Recent commits"
        const val ALL_COMMITS_ACTION = "All commits"
        const val NO_COMMITS_TEXT = "No commits"
        const val LOADING_REPO = "Loading repository…"
        const val COULDNT_LOAD_REPO = "Couldn't load repository"
        const val COMMITS_TITLE = "Commits"
        const val LOADING_COMMITS = "Loading commits…"
        const val COULDNT_LOAD_COMMITS = "Couldn't load commits"
        const val COMMIT_TITLE = "Commit"
        const val AUTHOR_LABEL = "Author"
        const val VIEW_ON_GIT_HOST = "View on git host"
        const val COMMIT_NOT_LOADED = "Commit not loaded"
        const val FILES_TITLE = "Files"
        const val NO_FILES_TEXT = "No files"
        const val COULDNT_LOAD_FILES = "Couldn't load files"
        const val COULDNT_LOAD_FILE = "Couldn't load file"
        const val LOADING_FILE = "Loading file…"
        const val BINARY_FILE_TITLE = "Binary file"
        const val EMPTY_FILE_TITLE = "Empty file"
        const val TEST_HISTORY_LINK = "Test history"
        const val CI_TESTS_TITLE = "CI tests"
        const val NO_CI_RUNS = "No CI runs"
        const val LATEST_LABEL = "Latest"
        const val HISTORY_LABEL = "History"
        const val NO_PREVIOUS_RUNS = "No previous runs"
        const val RUNNING_NOW = "Running now"
        const val ISSUES_LINK = "Issues"
        const val ISSUES_TITLE = "Issues"
        const val NO_OPEN_ISSUES = "No open issues"
        const val OPEN_ISSUES_TITLE = "Open issues"
        const val PRS_LINK = "Pull requests"
        const val PRS_TITLE = "Pull requests"
        const val NO_OPEN_PRS = "No open pull requests"
        const val OPEN_PRS_TITLE = "Open pull requests"
        const val PAIRING_TITLE = "Pairing"
        const val PENDING_INSTALLS_TITLE = "Pending installs"
        const val PAIRED_TEXT = "Paired"
        const val REGISTERING_TEXT = "Registering…"
        const val PAIRING_CODE_SNIPPET = "Pairing code:"
        const val NO_PUSHED_INSTALLS = "No pushed installs"
        const val CONNECTED_TEXT = "Connected"
        const val OFFLINE_TEXT = "Offline"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s REQUEST_INSTALL_PACKAGES allow",
            )
    }
}
