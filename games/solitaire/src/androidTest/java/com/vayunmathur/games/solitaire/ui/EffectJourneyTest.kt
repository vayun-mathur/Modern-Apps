package com.vayunmathur.games.solitaire.ui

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
 * Effect journey: a Klondike stock draw moves a card stock -> waste, and Undo moves it back.
 *
 * The stock speaks its remaining count ("Stock, 24 cards left") and the waste starts as
 * "Empty waste pile" (KlondikeBoard); after a draw the waste top card speaks "<rank> of <suit>,
 * face up" (DraggableCard). Those descriptions are the board state, so this asserts a legal move's
 * effect without depending on which tableau move a random deal happens to offer. Undo then proves
 * the move was recorded by reversing exactly it.
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {
    @Test
    fun klondike_drawFromStock_cardMovesToWaste_undoMovesItBack() {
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
        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("solitaire home never appeared; the app may have crashed on launch", newGame)
        newGame!!.click()
        clickDialogButton(device, SELECT_MODE_TITLE, KLONDIKE_MODE, CONTENT_TIMEOUT_MS)
        // Klondike needs its config dialog (draw-one defaults); FreeCell would have started already.
        if (device.wait(Until.findObject(By.descContains(STOCK_PREFIX)), SHORT_TIMEOUT_MS) == null) {
            clickDialogButton(device, KLONDIKE_MODE, NEW_GAME_BUTTON, CONTENT_TIMEOUT_MS)
        }
        val stock = device.wait(Until.findObject(By.descContains(STOCK_PREFIX)), CONTENT_TIMEOUT_MS)
        assertNotNull("klondike board never appeared after starting a game", stock)
        assertNotNull(
            "waste did not start empty on a fresh deal",
            device.findObject(By.desc(EMPTY_WASTE)),
        )
        val stockBefore = stock!!.contentDescription

        // Effect 1: draw — waste gains a face-up card and the stock count drops.
        stock.click()
        assertTrue(
            "drawing from the stock put no face-up card on the waste",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.descContains(FACE_UP_SUFFIX)) != null },
        )
        assertTrue(
            "stock count did not drop after the draw (was '$stockBefore')",
            pollUntil(CONTENT_TIMEOUT_MS) {
                val now = device.findObject(By.descContains(STOCK_PREFIX))?.contentDescription
                now != null && now != stockBefore
            },
        )

        // Effect 2: Undo reverses the draw — waste empty again, stock count restored.
        val undo = device.wait(Until.findObject(By.text(UNDO_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("undo button never appeared on the solitaire board", undo)
        undo!!.click()
        assertTrue(
            "undo did not return the drawn card to the stock",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(EMPTY_WASTE)) != null &&
                    device.findObject(By.descContains(STOCK_PREFIX))?.contentDescription == stockBefore
            },
        )
        assertEquals(packageName, device.currentPackageName)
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

    private fun clickDialogButton(
        device: UiDevice,
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long,
    ) {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), timeoutMs)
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
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val DIALOG_PARENT_DEPTH = 8
        private const val NEW_GAME_BUTTON = "New Game"
        private const val SELECT_MODE_TITLE = "Select Mode"
        private const val KLONDIKE_MODE = "Klondike"
        private const val UNDO_BUTTON = "Undo"
        private const val STOCK_PREFIX = "Stock, "
        private const val EMPTY_WASTE = "Empty waste pile"
        private const val FACE_UP_SUFFIX = ", face up"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
