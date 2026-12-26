package com.vayunmathur.games.minesweeper.ui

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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Feature-gap e2e: changing the field configuration (size + mine density) in
 * the New Field dialog, which the sibling tests never change (they confirm
 * the defaults).
 *
 * The mine summary line in the dialog is spoken as "<mines> cells" via its
 * content description, so the config change is asserted through the dialog
 * chrome (Field size / Mines headings + the chosen segments) and, after
 * starting, through the field chrome (Dig segment + first cell description).
 * Mine positions are generated per game and are never asserted.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun configDialog_largeExpert_startField_showsFieldChrome() {
        val (device, packageName) = launchApp()

        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("minesweeper home never appeared; the app may have crashed on launch", newGame)
        newGame!!.click()

        // Config dialog chrome: both config headings render.
        assertNotNull(
            "new field dialog never appeared",
            device.wait(Until.findObject(By.text(NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "field size config never appeared in the dialog",
            device.wait(Until.findObject(By.text(FIELD_SIZE_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "mines config never appeared in the dialog",
            device.wait(Until.findObject(By.text(MINES_LABEL)), CONTENT_TIMEOUT_MS),
        )

        // Change both axes away from the defaults, inside the dialog subtree
        // (the same labels also sit on home stat cards behind the scrim).
        clickDialogText(device, NEW_FIELD_TITLE, SIZE_LARGE_LABEL)
        clickDialogText(device, NEW_FIELD_TITLE, DIFFICULTY_EXPERT_LABEL)
        clickDialogText(device, NEW_FIELD_TITLE, NEW_GAME_BUTTON)

        // Dealt field: the Dig tap-mode segment + first covered cell.
        assertNotNull(
            "minesweeper field never appeared after starting a large expert field",
            device.wait(Until.findObject(By.text(DIG_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "no minesweeper cell appeared on the new field",
            device.wait(Until.findObject(By.descContains(CELL_DESC_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun configDialog_smallEasy_startField_showsFieldChrome() {
        val (device, packageName) = launchApp()

        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("minesweeper home never appeared; the app may have crashed on launch", newGame)
        newGame!!.click()

        assertNotNull(
            "new field dialog never appeared",
            device.wait(Until.findObject(By.text(NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS),
        )

        // Opposite corner of the config space: smallest field + fewest mines.
        clickDialogText(device, NEW_FIELD_TITLE, SIZE_SMALL_LABEL)
        clickDialogText(device, NEW_FIELD_TITLE, DIFFICULTY_EASY_LABEL)
        clickDialogText(device, NEW_FIELD_TITLE, NEW_GAME_BUTTON)

        assertNotNull(
            "minesweeper field never appeared after starting a small easy field",
            device.wait(Until.findObject(By.text(DIG_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "no minesweeper cell appeared on the new field",
            device.wait(Until.findObject(By.descContains(CELL_DESC_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    /**
     * Clicks [buttonText] inside the dialog titled [dialogTitle].
     *
     * The confirm button and the size/difficulty labels duplicate home labels
     * behind the scrim, so walking up from the unique dialog title stays
     * inside the dialog subtree (mirrors GamePlayTest's helper).
     */
    private fun clickDialogText(
        device: UiDevice,
        dialogTitle: String,
        buttonText: String,
    ) {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), CONTENT_TIMEOUT_MS)
        assertNotNull("config dialog $dialogTitle never appeared", title)
        var node = title!!.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button $buttonText not inside $dialogTitle dialog")
            val match = findTextInTree(current, buttonText)
            if (match != null) {
                match.click()
                return
            }
            node = current.parent
        }
        throw AssertionError("button $buttonText not inside $dialogTitle dialog")
    }

    private fun findTextInTree(
        root: UiObject2,
        text: String,
    ): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
    }

    private fun launchApp(): Pair<UiDevice, String> {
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
        return device to packageName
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
        private const val DIALOG_PARENT_DEPTH = 8
        private const val NEW_GAME_BUTTON = "New Game"
        private const val NEW_FIELD_TITLE = "New Field"
        private const val FIELD_SIZE_LABEL = "Field size"
        private const val MINES_LABEL = "Mines"
        private const val SIZE_SMALL_LABEL = "Small"
        private const val SIZE_LARGE_LABEL = "Large"
        private const val DIFFICULTY_EASY_LABEL = "Easy"
        private const val DIFFICULTY_EXPERT_LABEL = "Expert"
        private const val DIG_BUTTON = "Dig"
        private const val CELL_DESC_PREFIX = "Row 1, column 1"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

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
