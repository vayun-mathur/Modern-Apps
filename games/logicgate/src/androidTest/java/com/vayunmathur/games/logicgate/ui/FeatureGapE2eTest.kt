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
import java.io.IOException
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for games/logicgate: the Sandbox component editor — open a
 * new component and place a chip in it — which the level-map tests never do.
 *
 * Custom-canvas honesty: the board is one canvas with no per-gate semantics,
 * so a placed gate cannot be asserted on the canvas itself. Placement is
 * observable only through the editor chrome around it: tapping a tray card
 * opens its ChipInfoSheet ("Add to board"), and the test/sandbox panel's
 * cost readout ("<n> NAND", from `lg_cost`) rises by the placed chip's cost.
 * That cost change is the place assertion; no board geometry, wire, or
 * circuit-correctness claim is made. (The cost-readout pattern mirrors the
 * one already proven in this module's GamePlayTest.)
 *
 * UiDevice polling, not compose-test (same rationale as FullE2eTest here).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun componentEditor_openFromSandbox_showsEditorChrome() {
        val device = launch()

        clickText(device, SANDBOX_TAB_LABEL)
        waitText(device, SANDBOX_TITLE)
        clickText(device, NEW_COMPONENT_LABEL)

        // Route.Component opens GameScreen over the new component: its name
        // ("Component <n>") titles the scaffold and the undo action shows.
        assertNotNull(
            "component editor never appeared",
            device.wait(Until.findObject(By.desc(UNDO_DESC)), CONTENT_TIMEOUT_MS),
        )
        waitTextContains(device, COMPONENT_TITLE_PREFIX)
        assertNotNull(
            "sandbox status line never appeared in the editor",
            device.wait(Until.findObject(By.textContains(SANDBOX_STATUS_SNIPPET)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun componentEditor_placeNand_costRisesByOne() {
        val device = launch()

        clickText(device, SANDBOX_TAB_LABEL)
        clickText(device, NEW_COMPONENT_LABEL)
        assertNotNull(
            "component editor never appeared",
            device.wait(Until.findObject(By.desc(UNDO_DESC)), CONTENT_TIMEOUT_MS),
        )

        val before = costShown(device)
        // Tray card -> ChipInfoSheet -> "Add to board" places at board centre.
        val nand = device.wait(Until.findObject(By.descStartsWith(NAND_CARD_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("chip tray has no NAND card", nand)
        nand!!.click()
        clickText(device, ADD_TO_BOARD_LABEL)
        assertNotNull(
            "placing a NAND did not raise the panel cost from $before NAND",
            device.wait(Until.findObject(cost(before + 1)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Journey helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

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
            "level map never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(TAGLINE)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    /** The panel header merges its texts, so match the cost anywhere inside it. */
    private fun cost(n: Int) = By.text(Pattern.compile("(.*\\D)?$n NAND(\\D.*)?", Pattern.DOTALL))

    private fun costShown(device: UiDevice): Int {
        val label = device.wait(Until.findObject(By.text(COST_PATTERN)), CONTENT_TIMEOUT_MS)
        assertNotNull("no cost readout in the editor panel", label)
        val match = COST_PATTERN.matcher(label!!.text)
        return if (match.matches()) match.group(1)!!.toInt() else error("unreadable cost: ${label.text}")
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitTextContains(device: UiDevice, snippet: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(snippet)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    private fun clickText(device: UiDevice, text: String) {
        waitText(device, text).click()
        device.waitForIdle()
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
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val TAGLINE = "Start with NAND. End with a computer."
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val SANDBOX_TAB_LABEL = "Sandbox"
        private const val SANDBOX_TITLE = "Sandbox"
        private const val NEW_COMPONENT_LABEL = "New component"
        private const val COMPONENT_TITLE_PREFIX = "Component"
        private const val SANDBOX_STATUS_SNIPPET = "Sandbox"
        private const val UNDO_DESC = "Undo"
        private const val NAND_CARD_DESC = "NAND, costs"
        private const val ADD_TO_BOARD_LABEL = "Add to board"
        private val COST_PATTERN: Pattern = Pattern.compile("(?:.*\\D)?(\\d+) NAND(?:\\D.*)?", Pattern.DOTALL)
    }
}
