package com.vayunmathur.games.chess.ui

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journey: local 2-player e2 -> e4 moves the pawn off e2.
 *
 * Every square speaks "<square>, <piece or empty>" (BoardGrid SquareSpeech: square_with_piece /
 * square_empty), so e2 starting as "e2, White Pawn" and ending as "e2, empty" with
 * "e4, White Pawn" present is the move's effect read straight from the board state.
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {

    @Test
    fun twoPlayer_e2e4_pawnLeavesE2_landsOnE4() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS))
        assertNotNull("offline tab never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(OFFLINE_TAB_LABEL)), CONTENT_TIMEOUT_MS))
        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("new game button never appeared on the offline board", newGame)
        newGame!!.click()
        val twoPlayer = device.wait(Until.findObject(By.text(TWO_PLAYER_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("new-game dialog never offered 2-player local", twoPlayer)
        twoPlayer!!.click()

        // Fresh board: the e2 pawn is home and e4 is empty.
        val e2 = device.wait(Until.findObject(By.desc(E2_PAWN)), CONTENT_TIMEOUT_MS)
        assertNotNull("white pawn never appeared on e2 on a fresh board", e2)
        assertNotNull("e4 was not empty on a fresh board", device.findObject(By.desc(E4_EMPTY)))

        // The move: select e2, then tap its legal two-square target e4.
        e2!!.click()
        val e4 = device.wait(Until.findObject(By.desc(E4_EMPTY)), CONTENT_TIMEOUT_MS)
        assertNotNull("e4 square vanished after selecting the e2 pawn", e4)
        e4!!.click()

        // Effect: pawn gone from e2, standing on e4.
        assertTrue(
            "pawn did not move: e4 still has no white pawn",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.desc(E4_PAWN)) != null },
        )
        assertTrue(
            "pawn did not leave e2 after e2-e4",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.desc(E2_EMPTY)) != null },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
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
        private const val OFFLINE_TAB_LABEL = "Offline Play"
        private const val NEW_GAME_BUTTON = "New Game"
        private const val TWO_PLAYER_LABEL = "2-Player Local"
        private const val E2_PAWN = "e2, White Pawn"
        private const val E2_EMPTY = "e2, empty"
        private const val E4_EMPTY = "e4, empty"
        private const val E4_PAWN = "e4, White Pawn"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

    }
}
