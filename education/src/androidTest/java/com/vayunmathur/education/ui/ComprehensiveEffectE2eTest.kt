package com.vayunmathur.education.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect E2E for `:education`: verifies real accessibility-tree
 * effects across the bundled offline catalog, quiz grading, cross-screen
 * progress/badge propagation, and parent-gate rejection.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun catalogSubjectsAndCourseToLesson_showsAllBundledContent() {
        val device = EducationE2eHarness.launchClean()

        // All bundled subjects and courses appear on the unified Learn catalog.
        EducationE2eHarness.waitText(device, SUBJECT_MATH)
        EducationE2eHarness.waitText(device, COURSE_K2_MATH)
        EducationE2eHarness.waitText(device, COURSE_TITLE)
        EducationE2eHarness.scrollUntilVisible(device, COURSE_ALGEBRA)
        EducationE2eHarness.waitText(device, COURSE_ALGEBRA)
        EducationE2eHarness.scrollUntilVisible(device, SUBJECT_SCIENCE)
        EducationE2eHarness.waitText(device, SUBJECT_SCIENCE)
        EducationE2eHarness.waitText(device, COURSE_SCIENCE)
        EducationE2eHarness.scrollUntilVisible(device, COURSE_BIOLOGY)
        EducationE2eHarness.waitText(device, COURSE_BIOLOGY)
        EducationE2eHarness.scrollUntilVisible(device, SUBJECT_READING)
        EducationE2eHarness.waitText(device, SUBJECT_READING)
        EducationE2eHarness.scrollUntilVisible(device, COURSE_READING)
        EducationE2eHarness.waitText(device, COURSE_READING)

        // Catalog -> course -> unit -> lesson.
        EducationE2eHarness.clickText(device, COURSE_TITLE)
        EducationE2eHarness.clickText(device, UNIT_MULTIPLICATION)
        EducationE2eHarness.clickText(device, LESSON_MULTIPLICATION)

        // LessonPage effect: Watch heading, video row, and exercise CTA.
        EducationE2eHarness.waitText(device, WATCH_LABEL)
        EducationE2eHarness.waitText(device, VIDEO_INTRO)
        EducationE2eHarness.waitText(device, EXERCISE_GROUPS)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun quiz_answerAllQuestions_updatesResultsProgressAndBadges() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.clickText(device, COURSE_TITLE)
        EducationE2eHarness.clickText(device, UNIT_FRACTIONS)
        EducationE2eHarness.clickText(device, LESSON_FRACTION)
        // Video duration formatting is shown for videos with durationSeconds > 0 (341s -> 5:41).
        EducationE2eHarness.waitText(device, VIDEO_FRACTION_DURATION)
        EducationE2eHarness.clickText(device, EXERCISE_FRACTIONS)

        // Q1 (multiple choice): "Which fraction means one out of two equal parts?" -> 1/2.
        EducationE2eHarness.waitText(device, QUESTION_ONE_OF_TWO)
        EducationE2eHarness.waitText(device, QUESTION_FRACTION_HALF)
        EducationE2eHarness.clickText(device, ANSWER_HALF)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        // FeedbackCard uses mergeDescendants = true, combining "Correct!" and the explanation.
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.waitTextContains(device, EXPLANATION_HALF)
        EducationE2eHarness.clickText(device, NEXT_BUTTON)

        // Q2 (short text): pizza fraction -> 1/4.
        EducationE2eHarness.waitText(device, QUESTION_TWO_OF_TWO)
        EducationE2eHarness.waitTextContains(device, QUESTION_PIZZA_SNIPPET)
        EducationE2eHarness.enterSingleEditText(device, ANSWER_QUARTER)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, FINISH_BUTTON)

        // ResultsPage effect: 2/2 correct, 3 stars, encouragement, 1-day streak.
        EducationE2eHarness.waitText(device, RESULTS_TITLE)
        EducationE2eHarness.waitTextContains(device, SCORE_TWO_OF_TWO)
        EducationE2eHarness.waitTextContains(device, ENCOURAGEMENT_PERFECT)
        EducationE2eHarness.waitDescContains(device, THREE_OF_THREE_STARS)
        EducationE2eHarness.waitText(device, ONE_DAY_STREAK)

        // Home button resets back stack to Learn and shows updated streak + stars.
        EducationE2eHarness.clickText(device, HOME_BUTTON)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)
        EducationE2eHarness.waitText(device, ONE_DAY_STREAK)
        EducationE2eHarness.waitDescContains(device, THREE_STARS_DESC)

        // Progress propagates to UnitPage's lesson StarRow.
        EducationE2eHarness.clickText(device, COURSE_TITLE)
        EducationE2eHarness.clickText(device, UNIT_FRACTIONS)
        EducationE2eHarness.waitDescContains(device, THREE_OF_THREE_STARS)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        // Progress propagates to ParentPage's skill count.
        EducationE2eHarness.openParentSettings(device)
        EducationE2eHarness.scrollUntilVisible(device, ONE_SKILL_WITH_STARS)
        EducationE2eHarness.waitText(device, ONE_SKILL_WITH_STARS)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        // BadgesPage reflects unlocked First Star & Perfect! badges plus progress counters.
        EducationE2eHarness.openBadges(device)
        EducationE2eHarness.waitDesc(device, BADGE_UNLOCKED_DESC)
        EducationE2eHarness.waitTextContains(device, BADGE_FIRST_STAR)
        EducationE2eHarness.waitTextContains(device, BADGE_PERFECT)
        EducationE2eHarness.scrollUntilVisibleContains(device, PROGRESS_THREE_OF_TEN)
        EducationE2eHarness.waitTextContains(device, PROGRESS_THREE_OF_TEN)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun parentGate_wrongPin_rejectedAndGateStays() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.openParentSettings(device)

        EducationE2eHarness.scrollUntilVisible(device, EducationE2eHarness.SAVE_LABEL)
        EducationE2eHarness.enterEditTextNear(device, EducationE2eHarness.SAVE_LABEL, CORRECT_PIN)
        EducationE2eHarness.clickText(device, EducationE2eHarness.SAVE_LABEL)
        EducationE2eHarness.waitText(device, EducationE2eHarness.SAVED_LABEL)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)

        EducationE2eHarness.openParentArea(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.GATE_TITLE)
        EducationE2eHarness.enterSingleEditText(device, WRONG_PIN)
        EducationE2eHarness.clickText(device, EducationE2eHarness.ENTER_LABEL)

        EducationE2eHarness.waitText(device, EducationE2eHarness.INCORRECT_PIN_LABEL)
        assertNotNull(
            "gate dismissed after a wrong PIN",
            device.findObject(By.text(EducationE2eHarness.GATE_TITLE)),
        )
        assertNull(
            "parent settings opened after a wrong PIN",
            device.findObject(By.text(EducationE2eHarness.PARENT_TITLE)),
        )
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        // Bundled subjects & courses.
        private const val SUBJECT_MATH = "Math"
        private const val SUBJECT_SCIENCE = "Science"
        private const val SUBJECT_READING = "Reading & Language Arts"
        private const val COURSE_K2_MATH = "Counting and shapes"
        private const val COURSE_TITLE = "3rd grade math"
        private const val COURSE_ALGEBRA = "Algebra basics"
        private const val COURSE_SCIENCE = "4th grade science"
        private const val COURSE_BIOLOGY = "Biology"
        private const val COURSE_READING = "3rd grade reading"

        // Bundled math_elementary.json titles.
        private const val UNIT_MULTIPLICATION = "Multiplication"
        private const val LESSON_MULTIPLICATION = "What is multiplication?"
        private const val WATCH_LABEL = "Watch"
        private const val VIDEO_INTRO = "Intro to multiplication"
        private const val EXERCISE_GROUPS = "Practice: groups"
        private const val UNIT_FRACTIONS = "Fractions"
        private const val LESSON_FRACTION = "What is a fraction?"
        private const val VIDEO_FRACTION_DURATION = "5:41"
        private const val EXERCISE_FRACTIONS = "Practice: fractions"
        private const val QUESTION_ONE_OF_TWO = "Question 1 of 2"
        private const val QUESTION_TWO_OF_TWO = "Question 2 of 2"
        private const val QUESTION_FRACTION_HALF = "Which fraction means one out of two equal parts?"
        private const val EXPLANATION_HALF = "One out of two equal parts is 1/2."
        private const val ANSWER_HALF = "1/2"
        private const val QUESTION_PIZZA_SNIPPET = "what fraction did you eat"
        private const val ANSWER_QUARTER = "1/4"
        private const val CHECK_BUTTON = "Check"
        private const val NEXT_BUTTON = "Next"
        private const val FINISH_BUTTON = "Finish"
        private const val CORRECT_FEEDBACK = "Correct!"
        private const val RESULTS_TITLE = "Results"
        private const val SCORE_TWO_OF_TWO = "2 / 2 correct"
        private const val ENCOURAGEMENT_PERFECT = "Perfect! You mastered this."
        private const val THREE_OF_THREE_STARS = "3 of 3 stars"
        private const val ONE_DAY_STREAK = "1 day"
        private const val THREE_STARS_DESC = "3 stars"
        private const val HOME_BUTTON = "Home"
        private const val ONE_SKILL_WITH_STARS = "1 skill with stars"
        private const val BADGE_UNLOCKED_DESC = "Unlocked"
        private const val BADGE_FIRST_STAR = "First Star"
        private const val BADGE_PERFECT = "Perfect!"
        private const val PROGRESS_THREE_OF_TEN = "3 / 10"
        private const val CORRECT_PIN = "2468"
        private const val WRONG_PIN = "9999"
    }
}
