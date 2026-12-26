package com.vayunmathur.games.nonogram.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Effect journey: filling and crossing change a cell's spoken state.
 *
 * Nonogram cells are not canvas-only: each carries its position as content description and its mark
 * ("Blank" / "Filled" / "Crossed out" / "Empty, revealed by a mistake", BoardCell/CellLabels) as the
 * accessibility state description. UiObject2 cannot read state descriptions, so [stateOf] walks the
 * live AccessibilityNodeInfo tree — screenshot-independent UI-tree state, exactly as TalkBack sees it.
 * A fill-mode tap deterministically leaves Blank either way: a picture cell becomes Filled, a wrong
 * cell becomes revealed-blank. A cross-mode tap on a blank cell becomes Crossed out.
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {
    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @After
    fun tearDown() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        NonogramE2eHarness.finishAllActivities(instrumentation)
        NonogramE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @Test
    fun fillCell_crossCell_cellStatesChange() {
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
            "nonogram board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(MARK_MODE_FILL)), CONTENT_TIMEOUT_MS),
        )

        // Effect 1 (Fill mode): the top-left cell leaves Blank.
        assertTrue(
            "first cell did not start Blank",
            pollUntil(CONTENT_TIMEOUT_MS) { stateOf(instrumentation, FIRST_CELL) == BLANK_STATE },
        )
        device.findObject(By.desc(FIRST_CELL))!!.click()
        assertTrue(
            "fill-mode tap left the first cell Blank (no Filled/revealed effect)",
            pollUntil(CONTENT_TIMEOUT_MS) {
                val s = stateOf(instrumentation, FIRST_CELL)
                s == FILLED_STATE || s == REVEALED_STATE
            },
        )

        // Effect 2 (Cross mode): mode switch changes what a tap does — a blank cell is crossed out.
        val cross = device.wait(Until.findObject(By.text(MARK_MODE_CROSS)), CONTENT_TIMEOUT_MS)
        assertNotNull("cross toggle never appeared; the board did not finish painting", cross)
        cross!!.click()
        val blankCell = firstBlankCell(instrumentation, device)
        assertNotNull("no blank cell remained to cross", blankCell)
        val blankDesc = blankCell!!.contentDescription
        blankCell.click()
        assertTrue(
            "cross-mode tap did not cross out $blankDesc",
            pollUntil(CONTENT_TIMEOUT_MS) { stateOf(instrumentation, blankDesc) == CROSSED_STATE },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    /** First cell (row-major) whose spoken state is still Blank, or null when the board is full. */
    private fun firstBlankCell(
        instrumentation: android.app.Instrumentation,
        device: UiDevice,
    ): UiObject2? {
        for (obj in device.findObjects(By.descContains(CELL_DESC_PREFIX))) {
            val desc = obj.contentDescription ?: continue
            if (stateOf(instrumentation, desc) == BLANK_STATE) return obj
        }
        return null
    }

    private fun stateOf(
        instrumentation: android.app.Instrumentation,
        exactDesc: String,
    ): String? {
        val rootNode = instrumentation.uiAutomation.rootInActiveWindow ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(rootNode)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val desc = node.contentDescription?.toString()
            if (desc == exactDesc) return node.stateDescription?.toString()
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun pollUntil(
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
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val MARK_MODE_FILL = "Fill"
        private const val MARK_MODE_CROSS = "Cross"
        private const val CELL_DESC_PREFIX = "Row "
        private const val FIRST_CELL = "Row 1, column 1"
        private const val BLANK_STATE = "Blank"
        private const val FILLED_STATE = "Filled"
        private const val CROSSED_STATE = "Crossed out"
        private const val REVEALED_STATE = "Empty, revealed by a mistake"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
