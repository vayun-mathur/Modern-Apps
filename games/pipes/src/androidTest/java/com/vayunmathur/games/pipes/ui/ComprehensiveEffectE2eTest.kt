package com.vayunmathur.games.pipes.ui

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
 * Effect tests for Pipes. This game has no rotatable tiles — it is Numberlink:
 * a stroke drawn from a dot claims cells for that colour. The per-cell TalkBack
 * nodes ("Row 2, column 3, empty" / "…, pipe A" / "…, dot A") sit exactly over
 * the canvas cells, so a real finger swipe from a dot into its neighbour is the
 * honest equivalent of the requested rotation: the neighbour's state description
 * must flip from empty to pipe, and undoing must flip it back.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun drawPipe_cellStateFlipsToPipe_undoFlipsBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        openFirstLevel(device, targetContext, packageName, instrumentation.uiAutomation)

        val cellsBefore = cellDescriptions(device)
        assertTrue("no board cells exposed to TalkBack", cellsBefore.isNotEmpty())
        val dot = firstDot(device)
        assertNotNull("no dot cell on the first level board", dot)
        val (dotRow, dotCol) = rowCol(dot!!.contentDescription!!)
        val neighbour = emptyNeighbour(device, dotRow, dotCol)
        assertNotNull("dot at row $dotRow column $dotCol has no empty neighbour to draw into", neighbour)
        val neighbourDescBefore = neighbour!!.contentDescription
        assertTrue(
            "neighbour was not empty before drawing: $neighbourDescBefore",
            neighbourDescBefore!!.contains(EMPTY_MARK),
        )
        val (neighbourRow, neighbourCol) = rowCol(neighbourDescBefore)

        // A real stroke: finger down on the dot, across into the neighbour, lift.
        val from = dot.visibleBounds
        val to = neighbour.visibleBounds
        device.swipe(from.centerX(), from.centerY(), to.centerX(), to.centerY(), SWIPE_STEPS)

        val flipped =
            waitUntil(EFFECT_TIMEOUT_MS) {
                val now = cellAt(device, neighbourRow, neighbourCol)?.contentDescription
                now != null && now.contains(PIPE_MARK)
            }
        assertTrue(
            "drawing from the dot changed no cell state; before=$neighbourDescBefore " +
                "cells after=${cellDescriptions(device)}",
            flipped,
        )

        // Undo is enabled only once a move exists; tapping it must revert the cell.
        val undo = device.wait(Until.findObject(By.text(BOARD_UNDO)), CONTENT_TIMEOUT_MS)
        assertNotNull("undo button never appeared on the board", undo)
        undo!!.click()
        val reverted =
            waitUntil(EFFECT_TIMEOUT_MS) {
                cellDescriptions(device) == cellsBefore ||
                    cellAt(device, neighbourRow, neighbourCol)?.contentDescription?.contains(EMPTY_MARK) == true
            }
        assertTrue(
            "undo did not revert the drawn pipe; cells=${cellDescriptions(device)}",
            reverted,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun openFirstLevel(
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
            "pipes pack list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val pack = device.wait(Until.findObject(By.text(FIRST_PACK_NAME)), CONTENT_TIMEOUT_MS)
        assertNotNull("first pack never appeared; the pack list did not load", pack)
        pack!!.click()
        assertNotNull(
            "level grid never appeared; tapping the pack may not have navigated",
            device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val level = device.wait(Until.findObject(By.text(FIRST_LEVEL_CELL)), CONTENT_TIMEOUT_MS)
        assertNotNull("first level cell never appeared; the grid did not load", level)
        level!!.click()
        assertNotNull(
            "pipes board never appeared; opening the level may have crashed",
            device.wait(Until.findObject(By.descStartsWith(CELL_DESC_PREFIX)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun cells(device: UiDevice): List<UiObject2> = device.findObjects(By.descStartsWith(CELL_DESC_PREFIX))

    private fun cellDescriptions(device: UiDevice): List<String> = cells(device).mapNotNull { it.contentDescription }

    private fun cellAt(
        device: UiDevice,
        row: Int,
        col: Int,
    ): UiObject2? =
        cells(device).firstOrNull { node ->
            val desc = node.contentDescription ?: return@firstOrNull false
            val (r, c) = rowCol(desc)
            r == row && c == col
        }

    private fun firstDot(device: UiDevice): UiObject2? =
        cells(device).firstOrNull { it.contentDescription?.contains(DOT_MARK) == true }

    /** The first orthogonally adjacent empty cell of the dot at ([row], [col]), if any. */
    private fun emptyNeighbour(
        device: UiDevice,
        row: Int,
        col: Int,
    ): UiObject2? {
        val all = cells(device)
        val byPos = all.associateBy { node -> rowCol(node.contentDescription!!) }
        for ((dr, dc) in NEIGHBOUR_OFFSETS) {
            val candidate = byPos[row + dr to col + dc] ?: continue
            if (candidate.contentDescription!!.contains(EMPTY_MARK)) return candidate
        }
        return null
    }

    private fun rowCol(desc: String): Pair<Int, Int> {
        val match = CELL_PATTERN.matcher(desc)
        check(match.find()) { "unreadable cell description: $desc" }
        return match.group(1)!!.toInt() to match.group(2)!!.toInt()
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
        private const val EFFECT_TIMEOUT_MS = 10_000L
        private const val POLL_MS = 250L
        private const val SWIPE_STEPS = 12
        private const val PACK_SELECT_TITLE = "Pack Select"
        private const val FIRST_PACK_NAME = "5×5"
        private const val LEVEL_SELECT_TITLE = "Level Select"
        private const val FIRST_LEVEL_CELL = "1"
        private const val BOARD_UNDO = "Undo"
        private const val CELL_DESC_PREFIX = "Row "
        private const val DOT_MARK = ", dot "
        private const val PIPE_MARK = ", pipe "
        private const val EMPTY_MARK = ", empty"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val CELL_PATTERN: Pattern = Pattern.compile("Row (\\d+), column (\\d+)")
        private val NEIGHBOUR_OFFSETS = listOf(0 to 1, 1 to 0, 0 to -1, -1 to 0)

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
