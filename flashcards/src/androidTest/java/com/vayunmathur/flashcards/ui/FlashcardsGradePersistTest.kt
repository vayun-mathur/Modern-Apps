package com.vayunmathur.flashcards.ui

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
 * Effect journey: grading Good in a study session persists the FSRS schedule change.
 *
 * Setup mirrors FlashcardsStudyTest (deck -> card -> Study -> Show answer -> Good). The new part
 * is the persistence assertion afterwards: a fresh card counts as due/new, so the deck offers
 * Study; once graded Good its due date moves into the future, so back in the deck the Study
 * action is gone while the card itself remains — the schedule write, not the review screen's
 * transient "All caught up!", is what survived navigation.
 */
@RunWith(AndroidJUnit4::class)
class FlashcardsGradePersistTest {

    @Test
    fun gradeGood_reopenDeck_cardNoLongerDue() {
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
        assertNotNull("decks tab never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(DECKS_TAB)), CONTENT_TIMEOUT_MS))

        // Deck + one fresh (due) card.
        val deckFab = device.wait(Until.findObject(By.desc(ADD_DESCRIPTION)), SHORT_TIMEOUT_MS)
        assertNotNull("create-deck FAB never appeared", deckFab)
        deckFab!!.click()
        assertNotNull("new-deck dialog never opened",
            device.wait(Until.findObject(By.text(NEW_DECK_TITLE)), CONTENT_TIMEOUT_MS))
        val nameFields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("deck name field never appeared", nameFields)
        nameFields!![0].click()
        nameFields[0].setText(DECK_NAME)
        device.wait(Until.findObject(By.text(ADD_CONFIRM)), SHORT_TIMEOUT_MS)!!.click()
        val deckRow = device.wait(Until.findObject(By.text(DECK_NAME)), CONTENT_TIMEOUT_MS)
        assertNotNull("created deck is not listed", deckRow)
        deckRow!!.click()
        assertNotNull("deck card list never opened",
            device.wait(Until.findObject(By.text(NO_CARDS)), CONTENT_TIMEOUT_MS))
        val cardFab = device.wait(Until.findObject(By.desc(ADD_DESCRIPTION)), SHORT_TIMEOUT_MS)
        assertNotNull("add-card FAB never appeared", cardFab)
        cardFab!!.click()
        assertNotNull("card editor never opened",
            device.wait(Until.findObject(By.text(NEW_CARD_TITLE)), CONTENT_TIMEOUT_MS))
        val cardFields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("card fields never appeared", cardFields)
        cardFields!![0].click()
        cardFields[0].setText(FRONT_TEXT)
        if (cardFields.size > 1) { cardFields[1].click(); cardFields[1].setText(BACK_TEXT) }
        device.wait(Until.findObject(By.desc(SAVE_DESCRIPTION)), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull("saved card never appeared in the deck",
            device.wait(Until.findObject(By.text(FRONT_TEXT)), CONTENT_TIMEOUT_MS))

        // Before grading: the fresh card is due, so Study is offered.
        assertNotNull("study button never appeared for the fresh card",
            device.wait(Until.findObject(By.text(STUDY_BUTTON)), CONTENT_TIMEOUT_MS))

        // Grade it Good.
        device.findObject(By.text(STUDY_BUTTON))!!.click()
        assertNotNull("study card never appeared",
            device.wait(Until.findObject(By.text(FRONT_TEXT)), CONTENT_TIMEOUT_MS))
        device.wait(Until.findObject(By.text(SHOW_ANSWER)), CONTENT_TIMEOUT_MS)!!.click()
        val good = device.wait(Until.findObject(By.text(GRADE_GOOD)), CONTENT_TIMEOUT_MS)
        assertNotNull("grade buttons never appeared after revealing", good)
        good!!.click()
        assertNotNull("review never finished after grading",
            device.wait(Until.findObject(By.text(REVIEW_DONE)), CONTENT_TIMEOUT_MS))

        // Effect, after leaving the session: the card persists but is no longer due —
        // Study is no longer offered for this deck.
        device.pressBack()
        assertTrue("graded card vanished from its deck",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(FRONT_TEXT)) != null })
        assertTrue(
            "card still offered for study after grading Good; the schedule did not persist",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(STUDY_BUTTON)) == null },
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
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val DECKS_TAB = "Decks"
        private const val NEW_DECK_TITLE = "New deck"
        private const val ADD_DESCRIPTION = "Add"
        private const val ADD_CONFIRM = "Add"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val DECK_NAME = "Journey Grade Deck"
        private const val NO_CARDS = "No cards yet"
        private const val NEW_CARD_TITLE = "New card"
        private const val SAVE_DESCRIPTION = "Save"
        private const val FRONT_TEXT = "Journey Grade Front"
        private const val BACK_TEXT = "Journey Grade Back"
        private const val STUDY_BUTTON = "Study"
        private const val SHOW_ANSWER = "Show answer"
        private const val GRADE_GOOD = "Good"
        private const val REVIEW_DONE = "All caught up!"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

    }
}
