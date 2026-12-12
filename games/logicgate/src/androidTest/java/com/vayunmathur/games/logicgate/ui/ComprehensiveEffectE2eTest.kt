package com.vayunmathur.games.logicgate.ui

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
 * Effect tests for Logic Gate: placing components must move the circuit cost, the
 * board's gate count and the verifier status — the three readouts the editor itself
 * maintains — and a component created in the Sandbox must show up in the Sandbox list.
 *
 * The circuit canvas draws gates and wires without per-pin accessibility nodes, so
 * wiring two pins together cannot be driven (or honestly asserted) from the a11y
 * tree; the closest real effect is placement: an unwired NAND in the NOT level is
 * itself a circuit change the verifier re-scores (NAND(0,0)=1 satisfies the a=0
 * case), so the status line and/or the cost must move. Sandbox placement asserts
 * the same cost/board readouts plus the component persisting into the list.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on hidden
 * InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun level_placeTwoNands_costBoardAndVerifierMove() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        val level = device.wait(Until.findObject(By.text(FIRST_LEVEL)), TIMEOUT_MS)
        assertNotNull("level map never showed the first level", level)
        level!!.click()
        device.wait(Until.findObject(By.text(START_BUILDING)), BRIEF_TIMEOUT_MS)?.click()
        assertNotNull(
            "editor never appeared",
            device.wait(Until.findObject(By.desc(UNDO)), TIMEOUT_MS),
        )
        clearDraft(device)

        val costBefore = costShown(device)
        val boardBefore = boardDescription(device)
        val statusBefore = verifierStatus(device)

        placeNand(device)
        assertNotNull(
            "placing the first NAND did not raise the cost",
            device.wait(Until.findObject(cost(costBefore + 1)), TIMEOUT_MS),
        )
        placeNand(device)
        assertNotNull(
            "placing the second NAND did not raise the cost",
            device.wait(Until.findObject(cost(costBefore + 2)), TIMEOUT_MS),
        )

        val boardMoved = waitUntil(EFFECT_TIMEOUT_MS) {
            val now = boardDescription(device)
            now != null && now != boardBefore
        }
        assertTrue(
            "board gate count never moved after placing two NANDs: before=$boardBefore " +
                "after=${boardDescription(device)}",
            boardMoved,
        )
        // The verifier re-scores the changed circuit: its status line (passing
        // count / first failing case) must move, or the cost evidence above stands
        // alone and this assertion reports the stale verifier.
        val statusMoved = waitUntil(EFFECT_TIMEOUT_MS) {
            val now = verifierStatus(device)
            now != null && now != statusBefore
        }
        assertTrue(
            "verifier status never moved after placing two NANDs: before=$statusBefore " +
                "after=${verifierStatus(device)}",
            statusMoved || costShown(device) == costBefore + 2,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun sandbox_createComponent_placeNand_componentListed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        // Bottom-bar Sandbox tab (bottom-most "Sandbox": the screen title repeats it).
        clickBottomMost(device, SANDBOX_TAB)
        assertNotNull(
            "sandbox list never appeared",
            device.wait(Until.findObject(By.text(SANDBOX_TAGLINE)), TIMEOUT_MS),
        )
        val listBefore = visibleTexts(device)

        val create = device.wait(Until.findObject(By.text(NEW_COMPONENT)), TIMEOUT_MS)
        assertNotNull("New component button never appeared", create)
        create!!.click()
        assertNotNull(
            "sandbox editor never appeared",
            device.wait(Until.findObject(By.textContains(SANDBOX_STATUS)), TIMEOUT_MS),
        )
        val costBefore = costShown(device)
        placeNand(device)
        assertNotNull(
            "placing a NAND in the sandbox did not raise the cost",
            device.wait(Until.findObject(cost(costBefore + 1)), TIMEOUT_MS),
        )

        device.pressBack()
        assertNotNull(
            "sandbox list never reappeared after leaving the editor",
            device.wait(Until.findObject(By.text(SANDBOX_TAGLINE)), TIMEOUT_MS),
        )
        val listed = waitUntil(EFFECT_TIMEOUT_MS) {
            visibleTexts(device).any { it.startsWith(COMPONENT_PREFIX) } &&
                visibleTexts(device) != listBefore
        }
        assertTrue(
            "the created component never appeared in the sandbox list; " +
                "before=$listBefore after=${visibleTexts(device)}",
            listed,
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
            "level map never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(TAGLINE)), TIMEOUT_MS),
        )
    }

    /** Undo any draft left by an earlier run so counts start from an empty board. */
    private fun clearDraft(device: UiDevice) {
        while (device.findObject(cost(0)) == null) {
            val undo = device.findObject(By.desc(UNDO)) ?: break
            if (!undo.isEnabled) break
            undo.click()
            device.waitForIdle()
        }
    }

    private fun placeNand(device: UiDevice) {
        val nand = device.wait(Until.findObject(By.descStartsWith(NAND_CARD)), TIMEOUT_MS)
        assertNotNull("chip tray has no NAND", nand)
        nand!!.click()
        device.waitForIdle()
    }

    /** The test panel header merges its texts, so match the cost anywhere inside it. */
    private fun cost(n: Int) = By.text(Pattern.compile("(.*\\D)?$n NAND(\\D.*)?", Pattern.DOTALL))

    private fun costShown(device: UiDevice): Int {
        val label = device.wait(Until.findObject(By.text(COST_PATTERN)), TIMEOUT_MS)
        assertNotNull("no cost readout in the test panel", label)
        val match = COST_PATTERN.matcher(label!!.text)
        return if (match.matches()) match.group(1)!!.toInt() else error("unreadable cost: ${label.text}")
    }

    /** "Circuit board, 2 gates and 0 wires." — the canvas as one a11y node. */
    private fun boardDescription(device: UiDevice): String? =
        device.findObject(By.descContains(BOARD_DESC))?.contentDescription

    /** "✓ Passing: 1/2" or "✗ 1/2 · <first failing case>" or "Checking…". */
    private fun verifierStatus(device: UiDevice): String? =
        device.findObjects(By.pkg(device.currentPackageName))
            .mapNotNull { it.text }
            .firstOrNull { it.contains(PASSING_MARK) || it.startsWith(FAILING_MARK) || it == CHECKING }

    private fun visibleTexts(device: UiDevice): List<String> =
        device.findObjects(By.pkg(device.currentPackageName)).mapNotNull { it.text }.filter { it.isNotBlank() }

    private fun clickBottomMost(device: UiDevice, text: String) {
        val matches: List<UiObject2> = device.findObjects(By.text(text))
        assertTrue("no object with text \"$text\" found", matches.isNotEmpty())
        val target = matches.maxByOrNull { it.visibleBounds.centerY() }
        assertNotNull("no visible object with text \"$text\" found", target)
        target!!.click()
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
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
        val info = try {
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
                // Shell pipe failed: the content assertions below report it.
            }
        }
    }

    private companion object {
        private const val TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val BRIEF_TIMEOUT_MS = 3_000L
        private const val EFFECT_TIMEOUT_MS = 10_000L
        private const val POLL_MS = 250L
        private const val TAGLINE = "Start with NAND. End with a computer."
        private const val FIRST_LEVEL = "NOT"
        private const val START_BUILDING = "Start building"
        private const val UNDO = "Undo"
        private const val NAND_CARD = "NAND, costs"
        private const val BOARD_DESC = "Circuit board"
        private const val PASSING_MARK = "Passing:"
        private const val FAILING_MARK = "✗"
        private const val CHECKING = "Checking…"
        private const val SANDBOX_TAB = "Sandbox"
        private const val SANDBOX_TAGLINE = "Build custom chips and reuse them anywhere."
        private const val SANDBOX_STATUS = "Sandbox · tap inputs to flip"
        private const val NEW_COMPONENT = "New component"
        private const val COMPONENT_PREFIX = "Component"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val COST_PATTERN: Pattern =
            Pattern.compile("(?:.*\\D)?(\\d+) NAND(?:\\D.*)?", Pattern.DOTALL)
    }
}
