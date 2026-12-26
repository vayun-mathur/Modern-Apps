package com.vayunmathur.games.hub.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Feature-gap e2e for games/hub: the Activity feed, the Profile tab, and the
 * Play on TV controller entry that FullE2eTest (games tab only) never opens.
 *
 * Honest-only notes: Play on TV discovery depends on LAN mDNS, so this test
 * asserts only the screen chrome (its title and the looking/rescan state),
 * never that a TV is found, paired, or joined. The Activity feed test seeds
 * one deterministic event in Room (cleared in `finally`) so Dashboard's
 * "Recent activity -> See all" section is actually rendered and navigable.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike (same pattern as FullE2eTest in this module).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun activity_fromDashboard_seeAll_showsFeedChrome() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
            try {
                HubE2eHarness.repository.activity.upsertActivity(
                    ActivityEventEntity(
                        timestamp = HubE2eHarness.FIXED_PAST_TS,
                        type = ActivityEventEntity.TYPE_GAME_REGISTERED,
                        gameId = "chess",
                        title = SEEDED_ACTIVITY_TITLE,
                    ),
                )
                val device = launch()

                // Dashboard -> "See all" beside the Recent activity section pushes
                // MainRoute.Activity (ActivityFeedScreen, title "Activity").
                scrollUntilVisible(device, SEE_ALL_LABEL)
                clickText(device, SEE_ALL_LABEL)
                waitText(device, ACTIVITY_TITLE)
                waitText(device, SEEDED_ACTIVITY_TITLE)
                assertEquals(packageName(), device.currentPackageName)
            } finally {
                HubE2eHarness.clearAllHubData()
            }
        }

    @Test
    fun profile_tab_showsPlayerAndStats() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
            val device = launch()

            clickText(device, PROFILE_TAB_LABEL)
            // ProfileScreen has no scaffold title; the player card (default name
            // "Player" on a clean install) and the Stats / Level table sections
            // are its stable chrome.
            waitText(device, PLAYER_LABEL)
            scrollUntilVisible(device, STATS_LABEL)
            waitText(device, STATS_LABEL)
            scrollUntilVisible(device, LEVEL_TABLE_LABEL)
            waitText(device, LEVEL_TABLE_LABEL)
            assertEquals(packageName(), device.currentPackageName)
        }

    @Test
    fun playOnTv_fromDashboard_showsControllerChrome() {
        val device = launch()

        // Dashboard card "Connect to TV" pushes MainRoute.PlayOnTv.
        scrollUntilVisible(device, CONNECT_TO_TV_LABEL)
        clickText(device, CONNECT_TO_TV_LABEL)
        waitText(device, PLAY_ON_TV_TITLE)
        // Chrome only: the pad is either still looking for TVs on this Wi-Fi
        // or offering Rescan. No TV presence is asserted (see class doc).
        val looking = device.wait(Until.findObject(By.text(LOOKING_LABEL)), CONTENT_TIMEOUT_MS)
        val rescan = device.findObject(By.text(RESCAN_LABEL))
        assertNotNull(
            "play-on-TV pad showed neither its looking state nor Rescan",
            looking ?: rescan,
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Journey helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "games tab never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(GAMES_TAB_LABEL)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        waitText(device, text).click()
        device.waitForIdle()
    }

    private fun scrollUntilVisible(
        device: UiDevice,
        text: String,
    ) {
        repeat(MAX_SCROLLS) {
            if (device.findObject(By.text(text)) != null) return
            device.swipe(500, 1200, 500, 400, SCROLL_STEPS)
            device.waitForIdle()
        }
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the permission stays ungranted and the
                // content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val MAX_SCROLLS = 8
        private const val SCROLL_STEPS = 20
        private const val GAMES_TAB_LABEL = "Games"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val ACTIVITY_TITLE = "Activity"
        private const val SEEDED_ACTIVITY_TITLE = "Registered Chess"
        private const val SEE_ALL_LABEL = "See all"
        private const val PROFILE_TAB_LABEL = "Profile"
        private const val PLAYER_LABEL = "Player"
        private const val STATS_LABEL = "Stats"
        private const val LEVEL_TABLE_LABEL = "Level table"
        private const val CONNECT_TO_TV_LABEL = "Connect to TV"
        private const val PLAY_ON_TV_TITLE = "Play on TV"
        private const val LOOKING_LABEL = "Looking for TVs on this Wi-Fi…"
        private const val RESCAN_LABEL = "Rescan"

        /**
         * Special access behind some apps' gates: exact alarms + full-screen intent
         * have no pm-grantable permission, but the shell can flip their appops.
         * Ignored where the appop does not exist; the gate assertion reports it.
         */
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
