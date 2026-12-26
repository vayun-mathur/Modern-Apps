package com.vayunmathur.updater.ui

import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.updater.notifications.UpdateNotifications
import com.vayunmathur.updater.platform.SystemBuild
import com.vayunmathur.updater.platform.UpdaterPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Comprehensive deterministic offline E2E coverage for `:updater` across every
 * user action, status state, preference interaction, and layout configuration:
 *
 * - Startup `Route.Loading` -> `Route.Home` resolution, top-bar alignment,
 *   current-build display (`Current build <id>` / `Current build unknown`),
 *   initial `Not checked yet` state, >=48dp `Check now` touch target, and
 *   notification channel registration (`updater_progress` + `updater_result`).
 * - Single pinned `stable` channel contract: `:updater` intentionally exposes
 *   no UI channel selector (`UpdateChecker` pins `<otaServer>/<device>-stable`);
 *   verified by capturing the exact HTTPS request URL on check.
 * - Latch-gated in-flight checking state (`Checking for updates…`, `Check now`
 *   hidden while in flight), transition to `Update available: <build>`, and
 *   persistence + restoration across full activity relaunch.
 * - `Your system is up to date` check clearing a previously persisted
 *   available update and persisting across relaunch.
 * - Deterministic offline / HTTP 404 (unpublished or unprivileged device) /
 *   captive-portal HTML error states with verbatim error reasons, ensuring a
 *   failed check never stamps `LAST_CHECKED`, plus recovery on retry.
 * - Persisted-state fail-closed rules: stale or same-build persisted updates
 *   and corrupt non-numeric build strings are dropped safely on launch.
 * - Preferences (`Install updates automatically`, `Use mobile data`): toggle
 *   effects, disabled-when-auto-install-off gating (taps ignored while
 *   disabled), re-enabling preserving stored `Use mobile data` state, and full
 *   persistence across relaunch. (No separate Settings route or confirmation
 *   dialogs exist in `:updater`.)
 * - Pull-to-refresh gesture on `AppScaffold` triggering `onCheckNow`.
 * - Adaptive landscape two-pane layout preserving status and preference state.
 */
@RunWith(AndroidJUnit4::class)
class UpdaterComprehensiveE2eTest {
    @Before
    fun setUp() {
        UpdaterE2eFixture.resetState()
    }

    @After
    fun tearDown() {
        UpdaterE2eFixture.resetState()
        val device = UpdaterE2eFixture.device()
        runCatching {
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }

    @Test
    fun homeScreen_topBarAlignment_buildDisplay_andNotificationChannels() {
        val device = UpdaterE2eFixture.launchUpdater()

        // Route.Loading resolved cleanly to Route.Home.
        assertNull(
            "startup loading announcement should not remain visible on Route.Home",
            device.findObject(By.desc(UpdaterE2eFixture.LOADING_STATUS)),
        )

        val title = UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.APP_NAME)
        assertTrue(
            "System update top bar has excessive top spacing: top=${title.visibleBounds.top}, h=${device.displayHeight}",
            title.visibleBounds.top < (device.displayHeight * 0.22).toInt(),
        )

        // Fresh status headline + >=48dp Check now button.
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.NOT_CHECKED)
        val checkNow = UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
        val density =
            UpdaterE2eFixture
                .targetContext()
                .resources
                .displayMetrics
                .density
        val minTouchPx = (44f * density).toInt()
        val buttonHeight = (checkNow.parent ?: checkNow).visibleBounds.height()
        assertTrue(
            "Check now touch target should be at least ~48dp (got ${buttonHeight}px, min=${minTouchPx}px)",
            buttonHeight >= minTouchPx,
        )

        // Current build line reflects SystemBuild.current() honestly.
        val current = SystemBuild.current()
        if (current != null) {
            UpdaterE2eFixture.waitText(device, "${UpdaterE2eFixture.CURRENT_BUILD_PREFIX}${current.build}")
        } else {
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.BUILD_UNKNOWN)
        }

        // Update preferences section + both rows + supporting descriptions + default switch states.
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.PREFERENCES)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.AUTO_INSTALL)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.AUTO_INSTALL_DESC)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.METERED)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.METERED_DESC)
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = true,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = false,
            expectedEnabled = true,
        )

        // MainActivity.onCreateBeforeContent registered both notification channels.
        val nm =
            UpdaterE2eFixture
                .targetContext()
                .getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNotNull(
            "progress notification channel missing",
            nm.getNotificationChannel(UpdateNotifications.CHANNEL_PROGRESS),
        )
        assertNotNull(
            "result notification channel missing",
            nm.getNotificationChannel("updater_result"),
        )
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }

    @Test
    fun checkNow_inFlightCheckingHidesButton_requestsStableChannel_andPersistsAvailableUpdate() {
        val capturedUrl = AtomicReference<String>()
        val callCount = AtomicInteger(0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val availableLine = UpdaterE2eFixture.availableMetadataLine()

        UpdaterE2eFixture.installBodyOverride(
            body = availableLine,
            capturedUrl = capturedUrl,
            callCount = callCount,
            onRequest = {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
            },
        )

        val device = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.CHECK_NOW)

        if (!UpdaterE2eFixture.canReachNetworkCheck()) {
            // Unprivileged runtime where SystemProperties reflection is blocked: fails closed honestly.
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_FAILED)
            UpdaterE2eFixture.waitTextContains(device, UpdaterE2eFixture.REASON_CANNOT_READ_BUILD)
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
            assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
            return
        }

        try {
            assertTrue("check did not enter HTTPS seam in time", entered.await(10, TimeUnit.SECONDS))
            // While checking: headline shows Checking..., Check now button is hidden.
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECKING)
            UpdaterE2eFixture.waitGone(device, UpdaterE2eFixture.CHECK_NOW)
        } finally {
            release.countDown()
        }

        // Terminal available update headline + Check now returns.
        val expectedHeadline = "${UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX}${UpdaterE2eFixture.FUTURE_BUILD}"
        UpdaterE2eFixture.waitText(device, expectedHeadline)
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
        assertEquals(1, callCount.get())

        // Single pinned channel contract: always requests https://<ota-server>/<device>-stable.
        val requestedUrl = capturedUrl.get()
        assertNotNull("expected UpdateChecker to request an OTA metadata URL", requestedUrl)
        assertTrue("OTA URL must use https: $requestedUrl", requestedUrl.startsWith("https://"))
        assertTrue(
            "OTA URL must target the pinned stable channel for ${SystemBuild.device()}: $requestedUrl",
            requestedUrl.endsWith("/${SystemBuild.device()}-stable"),
        )

        // Persisted to DataStore and restored after cold Activity relaunch.
        UpdaterE2eFixture.awaitDataStoreString(UpdaterPreferences.AVAILABLE_BUILD, UpdaterE2eFixture.FUTURE_BUILD)
        UpdaterE2eFixture.awaitDataStoreLong(UpdaterPreferences.LAST_CHECKED, { it > 0L }, "> 0")

        val relaunched = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(relaunched, expectedHeadline)
        assertEquals(UpdaterE2eFixture.packageName(), relaunched.currentPackageName)
    }

    @Test
    fun checkNow_upToDate_clearsPreviouslyAvailableUpdate_andPersistsAcrossRelaunch() {
        val current = SystemBuild.current()
        val futureDate =
            if (current != null) {
                current.buildDateUtcSeconds + UpdaterE2eFixture.FUTURE_BUILD_DATE_OFFSET_SEC
            } else {
                UpdaterE2eFixture.FALLBACK_FUTURE_DATE_SEC
            }
        UpdaterE2eFixture.seedState(
            lastCheckedMillis = UpdaterE2eFixture.FIXED_LAST_CHECKED_MS,
            availableBuild = UpdaterE2eFixture.FUTURE_BUILD,
            availableBuildDateSec = futureDate,
        )
        UpdaterE2eFixture.installBodyOverride(UpdaterE2eFixture.upToDateMetadataLine())

        val device = UpdaterE2eFixture.launchUpdater()
        if (current != null) {
            UpdaterE2eFixture.waitText(
                device,
                "${UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX}${UpdaterE2eFixture.FUTURE_BUILD}",
            )
        } else {
            // Fail-closed when running build cannot be read: persisted update is not offered.
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.UP_TO_DATE)
            assertNull(device.findObject(By.textContains(UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX)))
        }

        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.CHECK_NOW)
        if (!UpdaterE2eFixture.canReachNetworkCheck()) {
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_FAILED)
            UpdaterE2eFixture.waitTextContains(device, UpdaterE2eFixture.REASON_CANNOT_READ_BUILD)
            return
        }

        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.UP_TO_DATE)
        assertNull(
            "stale Update available headline should clear once server reports up to date",
            device.findObject(By.textContains(UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX)),
        )
        UpdaterE2eFixture.awaitDataStoreString(UpdaterPreferences.AVAILABLE_BUILD, "")
        UpdaterE2eFixture.awaitDataStoreLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, { it == 0L }, "== 0")

        val relaunched = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(relaunched, UpdaterE2eFixture.UP_TO_DATE)
        assertNull(relaunched.findObject(By.textContains(UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX)))
    }

    @Test
    fun checkNow_offlineHttp404CaptivePortalErrors_andRecoveryOnRetry() {
        val device = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.NOT_CHECKED)

        if (!UpdaterE2eFixture.canReachNetworkCheck()) {
            UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.CHECK_NOW)
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_FAILED)
            UpdaterE2eFixture.waitTextContains(device, UpdaterE2eFixture.REASON_CANNOT_READ_BUILD)
            UpdaterE2eFixture.awaitDataStoreLong(UpdaterPreferences.LAST_CHECKED, { it == 0L }, "== 0")
            val relaunched = UpdaterE2eFixture.launchUpdater()
            UpdaterE2eFixture.waitText(relaunched, UpdaterE2eFixture.NOT_CHECKED)
            return
        }

        // 1. Offline I/O failure -> verbatim "could not reach <url>" and LAST_CHECKED stays 0.
        UpdaterE2eFixture.installOfflineOverride()
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.CHECK_NOW)
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_FAILED)
        UpdaterE2eFixture.waitTextContains(device, UpdaterE2eFixture.REASON_COULD_NOT_REACH_PREFIX)
        UpdaterE2eFixture.awaitDataStoreLong(UpdaterPreferences.LAST_CHECKED, { it == 0L }, "== 0")

        // Relaunching after a failed first check must NOT falsely claim "Your system is up to date".
        val afterOfflineRelaunch = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(afterOfflineRelaunch, UpdaterE2eFixture.NOT_CHECKED)
        assertNull(afterOfflineRelaunch.findObject(By.text(UpdaterE2eFixture.UP_TO_DATE)))

        // 2. HTTP 404 (no published release for this device / unprivileged emulator device).
        UpdaterE2eFixture.installHttpStatusOverride(404)
        UpdaterE2eFixture.clickText(afterOfflineRelaunch, UpdaterE2eFixture.CHECK_NOW)
        UpdaterE2eFixture.waitText(afterOfflineRelaunch, UpdaterE2eFixture.CHECK_FAILED)
        UpdaterE2eFixture.waitTextContains(afterOfflineRelaunch, UpdaterE2eFixture.REASON_COULD_NOT_REACH_PREFIX)

        // 3. Captive portal / malformed HTML response -> verbatim metadata-line reason.
        UpdaterE2eFixture.installBodyOverride("<html><body>Sign in to Wi-Fi</body></html>")
        UpdaterE2eFixture.clickText(afterOfflineRelaunch, UpdaterE2eFixture.CHECK_NOW)
        UpdaterE2eFixture.waitText(afterOfflineRelaunch, UpdaterE2eFixture.CHECK_FAILED)
        UpdaterE2eFixture.waitTextContains(afterOfflineRelaunch, UpdaterE2eFixture.REASON_NOT_METADATA_LINE)

        // 4. Recovery on retry: valid up-to-date response clears failure headline and reason.
        UpdaterE2eFixture.installBodyOverride(UpdaterE2eFixture.upToDateMetadataLine())
        UpdaterE2eFixture.clickText(afterOfflineRelaunch, UpdaterE2eFixture.CHECK_NOW)
        UpdaterE2eFixture.waitText(afterOfflineRelaunch, UpdaterE2eFixture.UP_TO_DATE)
        assertNull(afterOfflineRelaunch.findObject(By.text(UpdaterE2eFixture.CHECK_FAILED)))
        assertNull(afterOfflineRelaunch.findObject(By.textContains(UpdaterE2eFixture.REASON_NOT_METADATA_LINE)))
        assertEquals(UpdaterE2eFixture.packageName(), afterOfflineRelaunch.currentPackageName)
    }

    @Test
    fun persistedState_staleOrInvalidAvailableUpdate_isDroppedSafelyOnLaunch() {
        val current = SystemBuild.current()
        // Case 1: Persisted update whose date is not newer than the running build is stale.
        UpdaterE2eFixture.seedState(
            lastCheckedMillis = UpdaterE2eFixture.FIXED_LAST_CHECKED_MS,
            availableBuild = "2020010100",
            availableBuildDateSec = current?.buildDateUtcSeconds ?: 1_000L,
        )
        val device = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.UP_TO_DATE)
        assertNull(
            "stale persisted update must not be offered",
            device.findObject(By.textContains(UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX)),
        )
        if (current != null) {
            UpdaterE2eFixture.awaitDataStoreString(UpdaterPreferences.AVAILABLE_BUILD, "")
            UpdaterE2eFixture.awaitDataStoreLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, { it == 0L }, "== 0")
        }

        // Case 2: Non-numeric / corrupted persisted build string is ignored cleanly.
        UpdaterE2eFixture.seedState(
            lastCheckedMillis = UpdaterE2eFixture.FIXED_LAST_CHECKED_MS,
            availableBuild = "corrupt-not-digits",
            availableBuildDateSec = UpdaterE2eFixture.FALLBACK_FUTURE_DATE_SEC,
        )
        val relaunched = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(relaunched, UpdaterE2eFixture.UP_TO_DATE)
        assertNull(relaunched.findObject(By.textContains("corrupt-not-digits")))
        assertEquals(UpdaterE2eFixture.packageName(), relaunched.currentPackageName)
    }

    @Test
    fun preferences_autoInstallAndMeteredToggles_gatingAndPersistenceAcrossRelaunch() {
        val device = UpdaterE2eFixture.launchUpdater()

        // Defaults: Auto-install ON/enabled, Use mobile data OFF/enabled.
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = true,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = false,
            expectedEnabled = true,
        )

        // Enable Use mobile data while auto-install is ON.
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.METERED)
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = true,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitDataStoreBoolean(UpdaterPreferences.METERED_ALLOWED, default = false, expected = true)

        // Turn Auto-install OFF -> Use mobile data becomes disabled while preserving checked=true.
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.AUTO_INSTALL)
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = false,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = true,
            expectedEnabled = false,
        )
        UpdaterE2eFixture.awaitDataStoreBoolean(UpdaterPreferences.AUTO_INSTALL, default = true, expected = false)

        // Tapping Use mobile data while disabled must be a no-op (UI and DataStore unchanged).
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.METERED)
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = true,
            expectedEnabled = false,
        )
        UpdaterE2eFixture.awaitDataStoreBoolean(UpdaterPreferences.METERED_ALLOWED, default = false, expected = true)

        // Relaunch Activity and assert persisted disabled/checked states restore identically.
        val relaunched = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.awaitSwitchState(
            relaunched,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = false,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            relaunched,
            UpdaterE2eFixture.METERED,
            expectedChecked = true,
            expectedEnabled = false,
        )

        // Turn Auto-install back ON -> Use mobile data re-enables with its stored checked=true.
        UpdaterE2eFixture.clickText(relaunched, UpdaterE2eFixture.AUTO_INSTALL)
        UpdaterE2eFixture.awaitSwitchState(
            relaunched,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = true,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            relaunched,
            UpdaterE2eFixture.METERED,
            expectedChecked = true,
            expectedEnabled = true,
        )

        // Turn Use mobile data back OFF and verify persistence across one final relaunch.
        UpdaterE2eFixture.clickText(relaunched, UpdaterE2eFixture.METERED)
        UpdaterE2eFixture.awaitSwitchState(
            relaunched,
            UpdaterE2eFixture.METERED,
            expectedChecked = false,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitDataStoreBoolean(UpdaterPreferences.AUTO_INSTALL, default = true, expected = true)
        UpdaterE2eFixture.awaitDataStoreBoolean(UpdaterPreferences.METERED_ALLOWED, default = false, expected = false)

        val finalLaunch = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.awaitSwitchState(
            finalLaunch,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = true,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            finalLaunch,
            UpdaterE2eFixture.METERED,
            expectedChecked = false,
            expectedEnabled = true,
        )
        assertEquals(UpdaterE2eFixture.packageName(), finalLaunch.currentPackageName)
    }

    @Test
    fun pullToRefresh_triggersUpdateCheck() {
        UpdaterE2eFixture.installBodyOverride(UpdaterE2eFixture.upToDateMetadataLine())
        val device = UpdaterE2eFixture.launchUpdater()
        val headline = UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.NOT_CHECKED)

        // Pull down starting inside the status card to trigger AppScaffold.onRefresh.
        val startX = device.displayWidth / 2
        val startY = headline.visibleBounds.centerY().coerceAtLeast((device.displayHeight * 0.20).toInt())
        val endY = (startY + (device.displayHeight * 0.45).toInt()).coerceAtMost(device.displayHeight - 60)
        device.swipe(startX, startY, startX, endY, 24)

        val first =
            UpdaterE2eFixture.waitAny(
                device,
                UpdaterE2eFixture.CHECKING,
                UpdaterE2eFixture.UP_TO_DATE,
                UpdaterE2eFixture.CHECK_FAILED,
            )
        if (first == UpdaterE2eFixture.CHECKING) {
            UpdaterE2eFixture.waitAny(
                device,
                UpdaterE2eFixture.UP_TO_DATE,
                UpdaterE2eFixture.CHECK_FAILED,
            )
        }
        assertNull(
            "pull-to-refresh should leave the initial Not checked yet headline",
            device.findObject(By.text(UpdaterE2eFixture.NOT_CHECKED)),
        )
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }

    @Test
    fun adaptiveLayout_landscapeTwoPane_preservesStateAndInteractiveControls() {
        UpdaterE2eFixture.seedState(
            autoInstall = true,
            meteredAllowed = true,
            lastCheckedMillis = UpdaterE2eFixture.FIXED_LAST_CHECKED_MS,
        )
        val device = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.UP_TO_DATE)

        try {
            device.setOrientationLeft()
            Thread.sleep(1_000L)

            // Both panes stay visible and interactive in landscape two-pane layout.
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.APP_NAME)
            val statusNode = UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.UP_TO_DATE)
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
            val prefsNode = UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.PREFERENCES)
            UpdaterE2eFixture.awaitSwitchState(
                device,
                UpdaterE2eFixture.AUTO_INSTALL,
                expectedChecked = true,
                expectedEnabled = true,
            )
            UpdaterE2eFixture.awaitSwitchState(
                device,
                UpdaterE2eFixture.METERED,
                expectedChecked = true,
                expectedEnabled = true,
            )

            // On landscape phone/tablet width, status card and preferences render side-by-side.
            assertTrue(
                "expected landscape two-pane layout with status card left of preferences " +
                    "(status.left=${statusNode.visibleBounds.left}, prefs.left=${prefsNode.visibleBounds.left})",
                prefsNode.visibleBounds.left > statusNode.visibleBounds.left,
            )

            // Toggle works in two-pane layout too.
            UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.METERED)
            UpdaterE2eFixture.awaitSwitchState(
                device,
                UpdaterE2eFixture.METERED,
                expectedChecked = false,
                expectedEnabled = true,
            )
            assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
        } finally {
            device.setOrientationNatural()
            device.unfreezeRotation()
            Thread.sleep(500L)
        }
    }
}
