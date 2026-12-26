package com.vayunmathur.games.wordmaker.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Point
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Effect journey: spelling CAT on the wheel fills its crossword cells.
 *
 * Level 1 is a designed asset (assets/levels/1.txt): the grid is CAT across with ACT down through
 * the A, so the wheel deterministically holds exactly A, C, T and CAT is a solution word. The test
 * swipes C -> A -> T through the wheel tiles' live centres (the same drag the game hit-tests in
 * LetterChooser), then asserts the word's effect: the "CAT found" live-region announcement and/or
 * the crossword gaining filled C/A/T letter cells beyond the wheel tiles themselves.
 * Assumes a fresh level-1 board, as on a first install / cleared test run.
 */
@RunWith(AndroidJUnit4::class)
class EffectJourneyTest {
    @Test
    fun swipeCat_solutionWord_fillsCrossword() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        WordMakerE2eHarness.resetAppState(targetContext)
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
            "wordmaker board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.desc(SHUFFLE_BUTTON_DESC)), CONTENT_TIMEOUT_MS),
        )

        val tiles =
            listOf(LETTER_C, LETTER_A, LETTER_T).map { letter ->
                val tile = device.wait(Until.findObject(By.desc(letter)), CONTENT_TIMEOUT_MS)
                assertNotNull("wheel tile $letter never appeared on level 1", tile)
                val bounds = tile!!.visibleBounds
                Point(bounds.centerX(), bounds.centerY())
            }
        val cCountBefore = device.findObjects(By.text(LETTER_TEXT_C)).size

        // Spell CAT: one continuous swipe through the three tile centres.
        device.swipe(tiles.toTypedArray(), SWIPE_SEGMENT_STEPS)

        // Effect: the word is credited — announced found, and its letters land in the crossword
        // (a second standalone "C" text beyond the wheel's own tile).
        assertTrue(
            "submitting CAT had no effect: no found announcement and no filled crossword cells",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.descContains(FOUND_SUFFIX)) != null ||
                    device.findObjects(By.text(LETTER_TEXT_C)).size > cCountBefore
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
            WordMakerE2eHarness.clearA11yCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        WordMakerE2eHarness.clearA11yCache()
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
        private const val SWIPE_SEGMENT_STEPS = 24
        private const val SHUFFLE_BUTTON_DESC = "Shuffle"
        private const val LETTER_A = "Letter A"
        private const val LETTER_C = "Letter C"
        private const val LETTER_T = "Letter T"
        private const val LETTER_TEXT_C = "C"
        private const val FOUND_SUFFIX = "found"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
