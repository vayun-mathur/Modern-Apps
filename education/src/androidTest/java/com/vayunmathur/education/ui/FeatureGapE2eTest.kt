package com.vayunmathur.education.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for `:education`: VideoPlayer (offline-safe + Retry),
 * K-2 lesson chrome, Badges gallery (empty & band-specific titles),
 * ParentGate PIN lifecycle (short PIN, Cancel, wrong PIN, correct PIN, PIN change),
 * and DeadlineDatePickerDialog lifecycle (Cancel, Confirm, Home Due-soon jump,
 * Change + Cancel, and Delete).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun videoPlayer_fromK2Lesson_showsPlayerChromeAndHandlesRetry() {
        val device = EducationE2eHarness.launchClean()
        openK2Lesson(device)

        EducationE2eHarness.clickText(device, VIDEO_TITLE)
        EducationE2eHarness.waitText(device, VIDEO_TITLE)

        // Offline-reliable check: poll for either the seek bar (if streaming)
        // or the offline error chrome ("Couldn't load video" / Retry) without
        // waiting out a full timeout on one branch first.
        val resolved = waitForVideoChrome(device)
        assertTrue(
            "video player showed neither its seek bar nor its load-error chrome",
            resolved,
        )

        val retry = device.findObject(By.text(RETRY_LABEL))
        if (retry != null) {
            EducationE2eHarness.waitText(device, VIDEO_ERROR_TITLE)
            EducationE2eHarness.waitText(device, VIDEO_ERROR_SUBTITLE)
            // Regression check: tapping Retry creates a fresh ExoPlayer without crashing.
            retry.click()
            device.waitForIdle()
            EducationE2eHarness.waitText(device, VIDEO_TITLE)
        }

        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, WATCH_LABEL)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun k2Lesson_fromCatalog_showsWatchAndExerciseAndNavigatesBack() {
        val device = EducationE2eHarness.launchClean()
        openK2Lesson(device)

        EducationE2eHarness.waitText(device, WATCH_LABEL)
        EducationE2eHarness.waitText(device, VIDEO_TITLE)
        EducationE2eHarness.waitText(device, EXERCISE_TITLE)

        // Back chain unwinds cleanly Lesson -> Unit -> Course -> Home.
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, UNIT_TITLE)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, COURSE_TITLE)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun badges_fromHome_showsEmptyGalleryAndAdaptsTitleByBand() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.openBadges(device)

        // Fresh install defaults to Kindergarten (K-2 band) -> "My Stickers".
        EducationE2eHarness.waitText(device, STICKERS_TITLE)
        EducationE2eHarness.waitTextContains(device, BADGE_FIRST_STAR)
        EducationE2eHarness.waitTextContains(device, BADGE_PERFECT)
        EducationE2eHarness.waitDesc(device, BADGE_LOCKED_DESC)
        EducationE2eHarness.scrollUntilVisibleContains(device, BADGE_COURSE_MASTER)
        EducationE2eHarness.waitTextContains(device, BADGE_COURSE_MASTER)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        // Switch to Scholar band in Parent settings -> gallery title becomes "Badges".
        EducationE2eHarness.openParentSettings(device)
        EducationE2eHarness.clickDesc(device, BAND_AUTO_DESC)
        EducationE2eHarness.clickText(device, BAND_SCHOLAR_LABEL)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        EducationE2eHarness.openBadges(device)
        EducationE2eHarness.waitText(device, BADGES_TITLE)
        EducationE2eHarness.waitTextContains(device, BADGE_FIRST_STAR)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun parentPin_setCancelRejectAcceptAndChange() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.openParentSettings(device)

        // Too-short PIN (< 4 digits) keeps Save disabled; 4-digit PIN enables Save -> Saved.
        EducationE2eHarness.scrollUntilVisible(device, EducationE2eHarness.NEW_PIN_LABEL)
        EducationE2eHarness.scrollUntilVisible(device, EducationE2eHarness.SAVE_LABEL)
        EducationE2eHarness.enterEditTextNear(device, EducationE2eHarness.SAVE_LABEL, SHORT_PIN)
        assertFalse(
            "Save should stay disabled for a 3-digit PIN",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, EducationE2eHarness.SAVE_LABEL)),
        )
        EducationE2eHarness.enterEditTextNear(device, EducationE2eHarness.SAVE_LABEL, CORRECT_PIN)
        assertTrue(
            "Save should enable for a 4-digit PIN",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, EducationE2eHarness.SAVE_LABEL)),
        )
        EducationE2eHarness.clickText(device, EducationE2eHarness.SAVE_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.SAVED_LABEL)

        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        // Dialog Cancel: dismisses PIN gate without opening Parent settings.
        EducationE2eHarness.openParentArea(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.GATE_TITLE)
        EducationE2eHarness.clickText(device, EducationE2eHarness.CANCEL_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)
        assertNull(
            "Parent settings opened after Cancel on PIN gate",
            device.findObject(By.text(EducationE2eHarness.PARENT_TITLE)),
        )

        // Re-open gate: too-short PIN keeps Enter disabled, wrong PIN rejects, correct PIN unlocks.
        EducationE2eHarness.openParentArea(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.GATE_TITLE)
        EducationE2eHarness.enterSingleEditText(device, SHORT_PIN)
        assertFalse(
            "Enter should stay disabled for a 3-digit PIN",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, EducationE2eHarness.ENTER_LABEL)),
        )

        EducationE2eHarness.enterSingleEditText(device, WRONG_PIN)
        EducationE2eHarness.clickText(device, EducationE2eHarness.ENTER_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.INCORRECT_PIN_LABEL)
        assertNotNull("gate dismissed after a wrong PIN", device.findObject(By.text(EducationE2eHarness.GATE_TITLE)))
        assertNull(
            "parent settings opened after a wrong PIN",
            device.findObject(By.text(EducationE2eHarness.PARENT_TITLE)),
        )

        EducationE2eHarness.enterSingleEditText(device, CORRECT_PIN)
        EducationE2eHarness.clickText(device, EducationE2eHarness.ENTER_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.PARENT_TITLE)

        // Change PIN to a new value and verify old PIN is rejected while new PIN works.
        EducationE2eHarness.scrollUntilVisible(device, EducationE2eHarness.SAVE_LABEL)
        EducationE2eHarness.enterEditTextNear(device, EducationE2eHarness.SAVE_LABEL, UPDATED_PIN)
        EducationE2eHarness.clickText(device, EducationE2eHarness.SAVE_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.SAVED_LABEL)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        EducationE2eHarness.openParentArea(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.GATE_TITLE)
        EducationE2eHarness.enterSingleEditText(device, CORRECT_PIN)
        EducationE2eHarness.clickText(device, EducationE2eHarness.ENTER_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.INCORRECT_PIN_LABEL)

        EducationE2eHarness.enterSingleEditText(device, UPDATED_PIN)
        EducationE2eHarness.clickText(device, EducationE2eHarness.ENTER_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.PARENT_TITLE)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun deadline_cancelConfirmNavigateChangeAndDelete() {
        val device = EducationE2eHarness.launchClean()
        // Empty state: no "Due soon" section on Home before any deadline is set.
        assertNull("Due soon should not appear without deadlines", device.findObject(By.text(DUE_SOON_LABEL)))

        EducationE2eHarness.openParentSettings(device)
        EducationE2eHarness.scrollUntilVisible(device, DEADLINES_LABEL)
        EducationE2eHarness.waitText(device, DEADLINES_LABEL)

        // 1. Open dialog for the first bundled unit ("Cells") and Cancel.
        EducationE2eHarness.clickButtonInRow(device, DEADLINE_UNIT_TITLE, SET_DATE_LABEL)
        val initialOk = EducationE2eHarness.waitText(device, EducationE2eHarness.OK_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.CANCEL_LABEL)
        assertFalse(
            "OK should start disabled when no date is selected",
            EducationE2eHarness.isControlEnabled(initialOk),
        )
        EducationE2eHarness.clickText(device, EducationE2eHarness.CANCEL_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.PARENT_TITLE)
        assertNull(
            "Delete action should not appear after Cancel",
            device.findObject(By.desc(EducationE2eHarness.DELETE_DESC)),
        )

        // 2. Open dialog again, pick next month's 15th, and Confirm.
        EducationE2eHarness.clickButtonInRow(device, DEADLINE_UNIT_TITLE, SET_DATE_LABEL)
        EducationE2eHarness.selectNextMonthDay15(device)
        val enabledOk = EducationE2eHarness.waitText(device, EducationE2eHarness.OK_LABEL)
        assertTrue("OK should enable after selecting a date", EducationE2eHarness.isControlEnabled(enabledOk))
        EducationE2eHarness.clickText(device, EducationE2eHarness.OK_LABEL)

        // Effect on ParentPage: row updates to "Due ...", button reads "Change", Delete appears.
        EducationE2eHarness.waitText(device, EducationE2eHarness.PARENT_TITLE)
        EducationE2eHarness.scrollUntilVisible(device, CHANGE_LABEL)
        EducationE2eHarness.waitTextContains(device, DUE_PREFIX)
        EducationE2eHarness.waitDesc(device, EducationE2eHarness.DELETE_DESC)

        // 3. Navigate back to Home: "Due soon" appears and tapping the card opens the unit.
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)
        EducationE2eHarness.waitText(device, DUE_SOON_LABEL)
        EducationE2eHarness.waitTextContains(device, DUE_IN_PREFIX)
        EducationE2eHarness.clickText(device, DEADLINE_UNIT_TITLE)
        EducationE2eHarness.waitText(device, DEADLINE_UNIT_LESSON)
        EducationE2eHarness.waitTextContains(device, DUE_IN_PREFIX)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        // 4. Re-open Parent settings: Change -> Cancel preserves the deadline, Delete removes it.
        EducationE2eHarness.openParentSettings(device)
        EducationE2eHarness.scrollUntilVisible(device, CHANGE_LABEL)
        EducationE2eHarness.clickText(device, CHANGE_LABEL)
        assertTrue(
            "OK should already be enabled when editing an existing deadline",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, EducationE2eHarness.OK_LABEL)),
        )
        EducationE2eHarness.clickText(device, EducationE2eHarness.CANCEL_LABEL)
        EducationE2eHarness.waitText(device, CHANGE_LABEL)

        EducationE2eHarness.clickDesc(device, EducationE2eHarness.DELETE_DESC)
        assertNull(
            "Change button should revert to Set date after deleting deadline",
            device.findObject(By.text(CHANGE_LABEL)),
        )
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)
        assertNull(
            "Due soon should disappear after deleting the only deadline",
            device.findObject(By.text(DUE_SOON_LABEL)),
        )
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    private fun openK2Lesson(device: UiDevice) {
        EducationE2eHarness.clickText(device, COURSE_TITLE)
        EducationE2eHarness.clickText(device, UNIT_TITLE)
        EducationE2eHarness.clickText(device, LESSON_TITLE)
        EducationE2eHarness.waitText(device, LESSON_TITLE)
    }

    private fun waitForVideoChrome(device: UiDevice): Boolean {
        val deadlineNanos = System.nanoTime() + EducationE2eHarness.CONTENT_TIMEOUT_MS * 1_000_000L
        while (System.nanoTime() < deadlineNanos) {
            EducationE2eHarness.clearA11yCache()
            if (device.findObject(By.desc(VIDEO_SEEK_DESC)) != null) return true
            if (device.findObject(By.text(RETRY_LABEL)) != null) return true
            device.waitForIdle(250L)
        }
        return false
    }

    private companion object {
        // Bundled math_k2.json titles (fixed content pack).
        private const val COURSE_TITLE = "Counting and shapes"
        private const val UNIT_TITLE = "Counting"
        private const val LESSON_TITLE = "Count to 5"
        private const val VIDEO_TITLE = "Counting with small numbers"
        private const val EXERCISE_TITLE = "Count with me"
        private const val WATCH_LABEL = "Watch"
        private const val VIDEO_SEEK_DESC = "Video progress"
        private const val VIDEO_ERROR_TITLE = "Couldn't load video"
        private const val VIDEO_ERROR_SUBTITLE = "Check your connection and retry."
        private const val RETRY_LABEL = "Retry"

        // Badges & band labels.
        private const val STICKERS_TITLE = "My Stickers"
        private const val BADGES_TITLE = "Badges"
        private const val BADGE_FIRST_STAR = "First Star"
        private const val BADGE_PERFECT = "Perfect!"
        private const val BADGE_COURSE_MASTER = "Course Master"
        private const val BADGE_LOCKED_DESC = "Locked"
        private const val BAND_AUTO_DESC = "Band override: Automatic (by grade)"
        private const val BAND_SCHOLAR_LABEL = "6-12 · Scholar"

        // PINs.
        private const val SHORT_PIN = "123"
        private const val CORRECT_PIN = "2468"
        private const val WRONG_PIN = "0000"
        private const val UPDATED_PIN = "1357"

        // Deadlines (first unit in sorted assets/content/ is biology_scholar.json -> Cells).
        private const val DEADLINES_LABEL = "Module deadlines"
        private const val DEADLINE_UNIT_TITLE = "Cells"
        private const val DEADLINE_UNIT_LESSON = "Cell theory"
        private const val SET_DATE_LABEL = "Set date"
        private const val CHANGE_LABEL = "Change"
        private const val DUE_PREFIX = "Due "
        private const val DUE_SOON_LABEL = "Due soon"
        private const val DUE_IN_PREFIX = "Due in "
    }
}
