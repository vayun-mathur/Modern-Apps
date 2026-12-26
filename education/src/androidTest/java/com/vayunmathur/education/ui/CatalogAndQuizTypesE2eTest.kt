package com.vayunmathur.education.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Expanded quiz & catalog E2E coverage for `:education`: exercises every
 * bundled question type (multiple choice, short text, numeric, matching,
 * multiple select, ordering, tracing), progressive hints, wrong/partial/perfect
 * grading, Results "Keep going" vs "Home", unit quizzes, and course challenges.
 */
@RunWith(AndroidJUnit4::class)
class CatalogAndQuizTypesE2eTest {
    @Test
    fun quiz_hintsWrongAnswersAndZeroStarResults_keepGoingReturnsToLesson() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.clickText(device, COURSE_READING)
        EducationE2eHarness.clickText(device, UNIT_STORIES)
        EducationE2eHarness.clickText(device, LESSON_MAIN_IDEA)
        EducationE2eHarness.clickText(device, EXERCISE_READING)

        // Q1 (multiple choice with hint): Check starts disabled; hint reveals and hides button.
        EducationE2eHarness.waitText(device, QUESTION_ONE_OF_THREE)
        assertFalse(
            "Check should start disabled before an answer is selected",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )
        EducationE2eHarness.clickText(device, SHOW_HINT_BUTTON)
        EducationE2eHarness.waitTextContains(device, READING_HINT_TEXT)
        assertNull(
            "Show a hint should disappear once all hints are revealed",
            device.findObject(By.text(SHOW_HINT_BUTTON)),
        )
        // Wrong answer -> "Not quite." feedback.
        EducationE2eHarness.clickText(device, READING_Q1_WRONG)
        assertTrue(
            "Check should enable after picking a choice",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, NOT_QUITE_FEEDBACK)
        EducationE2eHarness.clickText(device, NEXT_BUTTON)

        // Q2 (multiple choice): right answer -> "Correct!".
        EducationE2eHarness.waitText(device, QUESTION_TWO_OF_THREE)
        EducationE2eHarness.clickText(device, READING_Q2_RIGHT)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, NEXT_BUTTON)

        // Q3 (short text): wrong answer -> "Not quite." -> Finish.
        EducationE2eHarness.waitText(device, QUESTION_THREE_OF_THREE)
        EducationE2eHarness.enterSingleEditText(device, READING_Q3_WRONG)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, NOT_QUITE_FEEDBACK)
        EducationE2eHarness.clickText(device, FINISH_BUTTON)

        // 1/3 correct (< 40%) -> 0 stars and "Keep practicing" encouragement.
        EducationE2eHarness.waitText(device, RESULTS_TITLE)
        EducationE2eHarness.waitTextContains(device, SCORE_ONE_OF_THREE)
        EducationE2eHarness.waitTextContains(device, ENCOURAGEMENT_KEEP_PRACTICING)
        EducationE2eHarness.waitDescContains(device, ZERO_OF_THREE_STARS)

        // "Keep going" pops Results back to the lesson screen.
        EducationE2eHarness.clickText(device, KEEP_GOING_BUTTON)
        EducationE2eHarness.waitText(device, LESSON_MAIN_IDEA)
        EducationE2eHarness.waitText(device, EXERCISE_READING)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun quiz_numericAndMatching_gradesCorrect() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.clickText(device, COURSE_GRADE3_MATH)
        EducationE2eHarness.clickText(device, UNIT_MULTIPLICATION)
        EducationE2eHarness.clickText(device, LESSON_TIMES_TABLES)
        EducationE2eHarness.clickText(device, EXERCISE_FACTS)

        // Q1 (numeric): "What is 3 × 4?" -> 12.
        EducationE2eHarness.waitText(device, QUESTION_THREE_BY_FOUR)
        assertFalse(
            "Check should start disabled for blank numeric input",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )
        EducationE2eHarness.enterSingleEditText(device, ANSWER_TWELVE)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, NEXT_BUTTON)

        // Q2 (matching): 2 × 3 -> 6, 4 × 4 -> 16, 5 × 2 -> 10.
        EducationE2eHarness.waitText(device, QUESTION_MATCH_MULT)
        assertFalse(
            "Check should stay disabled until every matching pair is chosen",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )
        pickNextMatch(device, MATCH_OPT_SIX)
        assertFalse(
            "Check should stay disabled with unmatched rows remaining",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )
        pickNextMatch(device, MATCH_OPT_SIXTEEN)
        pickNextMatch(device, MATCH_OPT_TEN)
        assertTrue(
            "Check should enable once all matching rows are selected",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, FINISH_BUTTON)

        EducationE2eHarness.waitText(device, RESULTS_TITLE)
        EducationE2eHarness.waitTextContains(device, SCORE_TWO_OF_TWO)
        EducationE2eHarness.waitTextContains(device, ENCOURAGEMENT_PERFECT)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun quiz_multipleSelectAndCourseChallenge_fromBiology() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.clickText(device, COURSE_BIOLOGY)

        // Verify Course challenge opens from CoursePage and Back returns to Biology.
        EducationE2eHarness.clickText(device, COURSE_CHALLENGE_BUTTON)
        EducationE2eHarness.waitText(device, QUESTION_ONE_OF_FOUR)
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, COURSE_BIOLOGY)

        // Drill into Cell theory lesson -> Practice: cell theory (multiple_select + multiple_choice).
        EducationE2eHarness.clickText(device, UNIT_CELLS)
        EducationE2eHarness.clickText(device, LESSON_CELL_THEORY)
        EducationE2eHarness.clickText(device, EXERCISE_CELL_THEORY)

        // Toggle a wrong choice on and off to verify checkbox deselection disables Check again.
        EducationE2eHarness.waitTextContains(device, QUESTION_CELL_THEORY_SNIPPET)
        EducationE2eHarness.clickText(device, CELL_CHOICE_WRONG)
        assertTrue(
            "Check should enable after checking one option",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )
        EducationE2eHarness.clickText(device, CELL_CHOICE_WRONG)
        assertFalse(
            "Check should disable again after unchecking the only option",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
        )

        // Select all three true cell-theory tenets.
        EducationE2eHarness.clickText(device, CELL_CHOICE_1)
        EducationE2eHarness.clickText(device, CELL_CHOICE_2)
        EducationE2eHarness.clickText(device, CELL_CHOICE_3)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, NEXT_BUTTON)

        // Q2 (multiple choice): smallest unit of life -> A cell.
        EducationE2eHarness.clickText(device, CELL_ANSWER_SMALLEST)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, FINISH_BUTTON)

        EducationE2eHarness.waitText(device, RESULTS_TITLE)
        EducationE2eHarness.waitTextContains(device, SCORE_TWO_OF_TWO)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun quiz_ordering_sortsItemsAndGradesCorrect() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.clickText(device, COURSE_SCIENCE)
        EducationE2eHarness.clickText(device, UNIT_LIFE_CYCLES)
        EducationE2eHarness.clickText(device, LESSON_FROG_CYCLE)
        EducationE2eHarness.clickText(device, EXERCISE_LIFE_CYCLES)

        // Q1 (ordering): sort Egg -> Tadpole -> Froglet -> Frog via Move-up buttons.
        EducationE2eHarness.waitText(device, QUESTION_FROG_ORDER)
        sortOrderingItems(device, FROG_ORDER)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, NEXT_BUTTON)

        // Q2 (multiple choice): stage with tail in water -> Tadpole.
        EducationE2eHarness.clickText(device, ANSWER_TADPOLE)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, FINISH_BUTTON)

        EducationE2eHarness.waitText(device, RESULTS_TITLE)
        EducationE2eHarness.waitTextContains(device, SCORE_TWO_OF_TWO)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun quiz_tracing_completesAllThreeConsecutiveGlyphs() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.clickText(device, COURSE_K2_MATH)
        EducationE2eHarness.clickText(device, UNIT_WRITING_NUMBERS)
        EducationE2eHarness.clickText(device, LESSON_TRACE_123)
        EducationE2eHarness.clickText(device, EXERCISE_TRACE)

        for ((idx, glyph) in listOf("1", "2", "3").withIndex()) {
            assertFalse(
                "Check should start disabled before tracing $glyph",
                EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
            )
            EducationE2eHarness.traceGlyph(device, "Trace $glyph")
            assertTrue(
                "Check should enable after tracing $glyph",
                EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitText(device, CHECK_BUTTON)),
            )
            EducationE2eHarness.clickText(device, CHECK_BUTTON)
            EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
            EducationE2eHarness.clickText(device, if (idx < 2) NEXT_BUTTON else FINISH_BUTTON)
        }

        EducationE2eHarness.waitText(device, RESULTS_TITLE)
        EducationE2eHarness.waitTextContains(device, SCORE_THREE_OF_THREE)
        EducationE2eHarness.waitTextContains(device, ENCOURAGEMENT_PERFECT)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun unitQuiz_fromUnitPage_partialScoreShowsOneStar() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.clickText(device, COURSE_READING)
        EducationE2eHarness.clickText(device, UNIT_STORIES)
        EducationE2eHarness.clickText(device, UNIT_QUIZ_READING)

        // Q1 right, Q2 wrong -> 1/2 (50% >= 40%) = 1 star.
        EducationE2eHarness.clickText(device, READING_Q1_RIGHT)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, CORRECT_FEEDBACK)
        EducationE2eHarness.clickText(device, NEXT_BUTTON)

        EducationE2eHarness.clickText(device, READING_Q2_WRONG)
        EducationE2eHarness.clickText(device, CHECK_BUTTON)
        EducationE2eHarness.waitTextContains(device, NOT_QUITE_FEEDBACK)
        EducationE2eHarness.clickText(device, FINISH_BUTTON)

        EducationE2eHarness.waitText(device, RESULTS_TITLE)
        EducationE2eHarness.waitTextContains(device, SCORE_ONE_OF_TWO)
        EducationE2eHarness.waitTextContains(device, ENCOURAGEMENT_GOOD)
        EducationE2eHarness.waitDescContains(device, ONE_OF_THREE_STARS)
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    private fun pickNextMatch(
        device: UiDevice,
        optionText: String,
    ) {
        EducationE2eHarness.scrollUntilVisible(device, CHOOSE_LABEL)
        val buttons = device.findObjects(By.text(CHOOSE_LABEL))
        assertTrue("expected an unselected '$CHOOSE_LABEL' button", buttons.isNotEmpty())
        val topMost = buttons.minByOrNull { it.visibleBounds.centerY() }!!
        topMost.click()
        device.waitForIdle()
        EducationE2eHarness.clickText(device, optionText)
    }

    private fun sortOrderingItems(
        device: UiDevice,
        desiredOrder: List<String>,
    ) {
        for (targetIdx in desiredOrder.indices) {
            val target = desiredOrder[targetIdx]
            val laterItems = desiredOrder.drop(targetIdx + 1)
            repeat(desiredOrder.size) {
                val targetY = EducationE2eHarness.waitText(device, target).visibleBounds.centerY()
                val anyLaterAbove =
                    laterItems.any { later ->
                        val laterObj = device.findObject(By.text(later))
                        laterObj != null && laterObj.visibleBounds.centerY() < targetY
                    }
                if (!anyLaterAbove) return@repeat
                EducationE2eHarness.clickDescContains(device, "Move $target up")
            }
        }
    }

    private companion object {
        // Common quiz & results labels.
        private const val CHECK_BUTTON = "Check"
        private const val NEXT_BUTTON = "Next"
        private const val FINISH_BUTTON = "Finish"
        private const val SHOW_HINT_BUTTON = "Show a hint"
        private const val CORRECT_FEEDBACK = "Correct!"
        private const val NOT_QUITE_FEEDBACK = "Not quite."
        private const val CHOOSE_LABEL = "Choose…"
        private const val RESULTS_TITLE = "Results"
        private const val KEEP_GOING_BUTTON = "Keep going"
        private const val QUESTION_ONE_OF_THREE = "Question 1 of 3"
        private const val QUESTION_TWO_OF_THREE = "Question 2 of 3"
        private const val QUESTION_THREE_OF_THREE = "Question 3 of 3"
        private const val QUESTION_ONE_OF_FOUR = "Question 1 of 4"
        private const val SCORE_ONE_OF_THREE = "1 / 3 correct"
        private const val SCORE_ONE_OF_TWO = "1 / 2 correct"
        private const val SCORE_TWO_OF_TWO = "2 / 2 correct"
        private const val SCORE_THREE_OF_THREE = "3 / 3 correct"
        private const val ENCOURAGEMENT_PERFECT = "Perfect! You mastered this."
        private const val ENCOURAGEMENT_GOOD = "Good effort — keep going!"
        private const val ENCOURAGEMENT_KEEP_PRACTICING = "Keep practicing — you've got this!"
        private const val ZERO_OF_THREE_STARS = "0 of 3 stars"
        private const val ONE_OF_THREE_STARS = "1 of 3 stars"

        // Reading (reading_elementary.json).
        private const val COURSE_READING = "3rd grade reading"
        private const val UNIT_STORIES = "Understanding stories"
        private const val LESSON_MAIN_IDEA = "Main idea and details"
        private const val EXERCISE_READING = "Practice: reading"
        private const val UNIT_QUIZ_READING = "Unit quiz: Understanding stories"
        private const val READING_HINT_TEXT = "What is the whole passage mostly about?"
        private const val READING_Q1_RIGHT = "Maya grew tomatoes by caring for her plants."
        private const val READING_Q1_WRONG = "It rained a lot."
        private const val READING_Q2_RIGHT = "very small"
        private const val READING_Q2_WRONG = "very loud"
        private const val READING_Q3_WRONG = "slept"

        // Math elementary (math_elementary.json).
        private const val COURSE_GRADE3_MATH = "3rd grade math"
        private const val UNIT_MULTIPLICATION = "Multiplication"
        private const val LESSON_TIMES_TABLES = "Times tables"
        private const val EXERCISE_FACTS = "Practice: facts"
        private const val QUESTION_THREE_BY_FOUR = "What is 3 × 4?"
        private const val ANSWER_TWELVE = "12"
        private const val QUESTION_MATCH_MULT = "Match each multiplication to its answer."
        private const val MATCH_OPT_SIX = "6"
        private const val MATCH_OPT_SIXTEEN = "16"
        private const val MATCH_OPT_TEN = "10"

        // Biology (biology_scholar.json).
        private const val COURSE_BIOLOGY = "Biology"
        private const val COURSE_CHALLENGE_BUTTON = "Course challenge"
        private const val UNIT_CELLS = "Cells"
        private const val LESSON_CELL_THEORY = "Cell theory"
        private const val EXERCISE_CELL_THEORY = "Practice: cell theory"
        private const val QUESTION_CELL_THEORY_SNIPPET = "part of cell theory"
        private const val CELL_CHOICE_1 = "All living things are made of cells."
        private const val CELL_CHOICE_2 = "Cells are the basic unit of life."
        private const val CELL_CHOICE_3 = "All cells come from pre-existing cells."
        private const val CELL_CHOICE_WRONG = "Cells are always visible to the naked eye."
        private const val CELL_ANSWER_SMALLEST = "A cell"

        // Science (science_elementary.json).
        private const val COURSE_SCIENCE = "4th grade science"
        private const val UNIT_LIFE_CYCLES = "Life cycles"
        private const val LESSON_FROG_CYCLE = "The frog life cycle"
        private const val EXERCISE_LIFE_CYCLES = "Practice: life cycles"
        private const val QUESTION_FROG_ORDER = "Put the frog life cycle in order."
        private val FROG_ORDER = listOf("Egg", "Tadpole", "Froglet", "Frog")
        private const val ANSWER_TADPOLE = "Tadpole"

        // K-2 tracing (math_k2.json).
        private const val COURSE_K2_MATH = "Counting and shapes"
        private const val UNIT_WRITING_NUMBERS = "Writing numbers"
        private const val LESSON_TRACE_123 = "Trace 1, 2, 3"
        private const val EXERCISE_TRACE = "Trace with me"
    }
}
