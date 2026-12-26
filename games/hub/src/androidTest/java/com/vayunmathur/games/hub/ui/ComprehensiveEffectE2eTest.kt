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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Effect tests for the hub: opening a game must replace the list with detail content,
 * and flipping an achievements filter chip must change the selection state and the
 * list underneath it — not merely keep a tab on screen.
 *
 * Branch honesty: games register with the hub only when sibling game apps have run,
 * and the hub also shows the first-party catalog as discover cards. So the detail
 * test takes whichever the device actually has: a card (Installed / Not installed
 * badge) opens its detail (stat row with the "Last" label, or the honest
 * "Game not found" for a stale id); with no card at all the asserted effect is the
 * stable empty state. The filter test works in both worlds: with no achievements
 * the list is the "No matching achievements" row before and after, and the effect
 * is the chips' selected state flipping; with achievements the row set changes too.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun games_openDetailOrEmpty_detailContentReplacesList() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        clickBottomMost(device, GAMES_TAB_LABEL)
        assertNotNull(
            "games list never appeared",
            device.wait(Until.findObject(By.text(SEARCH_PLACEHOLDER)), NAV_TIMEOUT_MS),
        )
        val listBefore = visibleTexts(device)

        val badge =
            device.wait(Until.findObject(By.text(INSTALLED_BADGE)), NAV_TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.text(NOT_INSTALLED_BADGE)), GATE_TIMEOUT_MS)
        if (badge != null) {
            badge.click()
            assertTrue(
                "search bar still showing; game detail never opened",
                device.wait(Until.gone(By.text(SEARCH_PLACEHOLDER)), NAV_TIMEOUT_MS),
            )
            val detailStats = device.wait(Until.findObject(By.text(DETAIL_LAST_LABEL)), NAV_TIMEOUT_MS)
            val missing = device.wait(Until.findObject(By.text(GAME_NOT_FOUND)), GATE_TIMEOUT_MS)
            assertTrue("game detail never appeared", detailStats != null || missing != null)
            assertTrue(
                "detail shows the same content as the list; opening it had no effect",
                visibleTexts(device) != listBefore,
            )
        } else {
            // Honest empty branch: no game has ever registered on this device.
            assertNotNull(
                "neither a game card nor the empty state is showing",
                device.wait(Until.findObject(By.textContains(EMPTY_STATE_PREFIX)), NAV_TIMEOUT_MS),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun achievements_filterChip_changesSelectionAndList() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        clickBottomMost(device, ACHIEVEMENTS_TAB_LABEL)
        val empty = device.wait(Until.findObject(By.text(EMPTY_STATE)), NAV_TIMEOUT_MS)
        val populated = device.wait(Until.findObject(By.text(ALL_GAMES_CHIP)), GATE_TIMEOUT_MS)
        assertTrue("achievements content never appeared", empty != null || populated != null)

        val allChip = chip(device, ALL_CHIP)
        assertNotNull("achievements filter row has no All chip", allChip)
        assertTrue(
            "All chip is not selected on a fresh achievements tab",
            waitUntil(EFFECT_TIMEOUT_MS) { HubE2eHarness.isChipSelected(device, ALL_CHIP) },
        )
        val listBefore = visibleTexts(device)

        val lockedChip = chip(device, LOCKED_CHIP)
        assertNotNull("achievements filter row has no Locked chip", lockedChip)
        lockedChip!!.click()

        val flipped =
            waitUntil(EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(device, LOCKED_CHIP) && !HubE2eHarness.isChipSelected(device, ALL_CHIP)
            }
        assertTrue("tapping Locked did not move the chip selection", flipped)
        // The list under the chips must react: different rows, or the filtered
        // empty state where results existed before (or vice versa).
        val listReacted = waitUntil(EFFECT_TIMEOUT_MS) { visibleTexts(device) != listBefore }
        assertTrue(
            "filter changed selection but the achievements list never reacted; " +
                "before=$listBefore after=${visibleTexts(device)}",
            listReacted || device.findObject(By.text(EMPTY_STATE)) != null,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launch(
        device: UiDevice,
        targetContext: android.content.Context,
        packageName: String,
        uiAutomation: UiAutomation,
    ) {
        grantAllRequestedPermissions(uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "hub tabs never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(GAMES_TAB_LABEL)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun chip(
        device: UiDevice,
        label: String,
    ): UiObject2? = device.findObjects(By.text(label)).minByOrNull { it.visibleBounds.centerY() }

    private fun visibleTexts(device: UiDevice): List<String> =
        device.findObjects(By.pkg(device.currentPackageName)).mapNotNull { it.text }.filter { it.isNotBlank() }

    private fun clickBottomMost(
        device: UiDevice,
        text: String,
    ) {
        val matches: List<UiObject2> = device.findObjects(By.text(text))
        assertTrue("no object with text \"$text\" found", matches.isNotEmpty())
        val target = matches.maxByOrNull { it.visibleBounds.centerY() }
        assertNotNull("no visible object with text \"$text\" found", target)
        target!!.click()
    }

    private fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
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
                // Shell pipe failed: the assertions below report it.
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
        private const val NAV_TIMEOUT_MS = 30_000L
        private const val EFFECT_TIMEOUT_MS = 10_000L
        private const val POLL_MS = 250L
        private const val GAMES_TAB_LABEL = "Games"
        private const val ACHIEVEMENTS_TAB_LABEL = "Achievements"
        private const val SEARCH_PLACEHOLDER = "Search"
        private const val INSTALLED_BADGE = "Installed"
        private const val NOT_INSTALLED_BADGE = "Not installed"
        private const val DETAIL_LAST_LABEL = "Last"
        private const val GAME_NOT_FOUND = "Game not found"
        private const val EMPTY_STATE_PREFIX = "No games registered"
        private const val EMPTY_STATE = "No matching achievements"
        private const val ALL_GAMES_CHIP = "All games"
        private const val ALL_CHIP = "All"
        private const val LOCKED_CHIP = "Locked"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
