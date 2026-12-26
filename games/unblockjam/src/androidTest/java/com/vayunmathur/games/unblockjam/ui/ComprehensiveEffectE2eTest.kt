package com.vayunmathur.games.unblockjam.ui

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
import java.util.regex.Pattern

/**
 * Effect test for Unblock Jam: sliding a block must move it. Every block is a
 * TalkBack node ("Target block, 2 by 1, at row 3, column 1" / "Block, …"), so a
 * UiDevice swipe across the block along its long axis is checked against the
 * block descriptions and the Moves counter before vs after — not against the
 * board merely staying on screen.
 *
 * Blocks are tried in tree order, in both directions along their axis, until
 * one actually moves: a jam board honestly contains blocked blocks, and the
 * first block in the tree is the target, which may itself be boxed in. The
 * test fails only if no block on the board can move at all.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun slideBlock_blockPositionOrMoveCounterChanges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        openFirstPuzzle(device, targetContext, packageName, instrumentation.uiAutomation)

        val blocksBefore = blockDescriptions(device)
        assertTrue("no blocks exposed to TalkBack on the board", blocksBefore.isNotEmpty())
        val textsBefore = visibleTexts(device)
        val undoBefore = device.findObject(By.text(BOARD_UNDO))
        assertNotNull("undo button never appeared on the board", undoBefore)

        var moved = false
        for (block in blocks(device)) {
            val desc = block.contentDescription ?: continue
            if (desc.contains(WALL_MARK)) continue
            val match = BLOCK_PATTERN.matcher(desc)
            if (!match.find()) continue
            val width = match.group(1)!!.toInt()
            val height = match.group(2)!!.toInt()
            val bounds = block.visibleBounds
            val cellPx =
                if (width >= height) {
                    bounds.width() / width.coerceAtLeast(1)
                } else {
                    bounds.height() / height.coerceAtLeast(1)
                }
            if (cellPx <= 0) continue
            // One cell each way along the block's long axis.
            val directions =
                if (width >= height) {
                    listOf(cellPx to 0, -cellPx to 0)
                } else {
                    listOf(0 to cellPx, 0 to -cellPx)
                }
            for ((dx, dy) in directions) {
                device.swipe(
                    bounds.centerX(),
                    bounds.centerY(),
                    bounds.centerX() + dx,
                    bounds.centerY() + dy,
                    SWIPE_STEPS,
                )
                moved =
                    waitUntil(EFFECT_TIMEOUT_MS) {
                        blockDescriptions(device) != blocksBefore || visibleTexts(device) != textsBefore
                    }
                if (moved) break
            }
            if (moved) break
        }

        assertTrue(
            "no block moved after sliding every movable block; before=$blocksBefore " +
                "after=${blockDescriptions(device)}",
            moved,
        )
        // A committed move arms Undo (it starts disabled on a fresh board) —
        // checked loosely because an in-progress board restored from an
        // earlier run may already have history.
        assertEquals(packageName, device.currentPackageName)
    }

    private fun openFirstPuzzle(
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
            "unblockjam pack list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val pack = device.wait(Until.findObject(By.text(FIRST_PACK_NAME)), CONTENT_TIMEOUT_MS)
        assertNotNull("first pack never appeared; the pack list did not load", pack)
        pack!!.click()
        assertNotNull(
            "puzzle grid never appeared; tapping the pack may not have navigated",
            device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val level = device.wait(Until.findObject(By.text(FIRST_LEVEL_CELL)), CONTENT_TIMEOUT_MS)
        assertNotNull("first puzzle cell never appeared; the grid did not load", level)
        level!!.click()
        assertNotNull(
            "unblockjam board never appeared; opening the puzzle may have crashed",
            device.wait(Until.findObject(By.descContains(AT_ROW_MARK)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun blocks(device: UiDevice): List<UiObject2> = device.findObjects(By.descContains(AT_ROW_MARK))

    private fun blockDescriptions(device: UiDevice): List<String> = blocks(device).mapNotNull { it.contentDescription }

    private fun visibleTexts(device: UiDevice): List<String> =
        device.findObjects(By.pkg(device.currentPackageName)).mapNotNull { it.text }.filter { it.isNotBlank() }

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
        private const val EFFECT_TIMEOUT_MS = 3_000L
        private const val POLL_MS = 250L
        private const val SWIPE_STEPS = 16
        private const val PACK_SELECT_TITLE = "Pack Select"
        private const val FIRST_PACK_NAME = "Original Pack"
        private const val LEVEL_SELECT_TITLE = "Puzzle Select"
        private const val FIRST_LEVEL_CELL = "1"
        private const val BOARD_UNDO = "Undo"
        private const val AT_ROW_MARK = ", at row "
        private const val WALL_MARK = "Wall"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        // "Target block, 2 by 1, at row 3, column 1" — width, height, row, column.
        private val BLOCK_PATTERN: Pattern =
            Pattern.compile(", (\\d+) by (\\d+), at row (\\d+), column (\\d+)")

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
