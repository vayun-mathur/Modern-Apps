package com.vayunmathur.education.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Parent settings & experience-band E2E for `:education`: verifies initial
 * empty settings state, learner Name, Daily goal stepper bounds, Grade and Band
 * override dropdowns, live Explorer vs Scholar course-shell switching, and full
 * persistence across a cold activity relaunch.
 */
@RunWith(AndroidJUnit4::class)
class ParentSettingsAndBandsE2eTest {
    @Test
    fun parentSettings_nameGoalGradeAndBandOverride_switchShellsAndPersistAcrossRelaunch() {
        val device = EducationE2eHarness.launchClean()
        EducationE2eHarness.openParentSettings(device)

        // 1. Fresh/empty settings defaults.
        EducationE2eHarness.waitDesc(device, GRADE_KINDERGARTEN_DESC)
        EducationE2eHarness.waitDesc(device, BAND_AUTO_DESC)
        EducationE2eHarness.waitText(device, ACTIVE_BAND_K2)
        EducationE2eHarness.waitText(device, DAILY_GOAL_1)
        assertFalse(
            "Decrease daily goal should be disabled at goal = 1",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitDesc(device, DECREASE_GOAL_DESC)),
        )
        EducationE2eHarness.scrollUntilVisible(device, ZERO_SKILLS_WITH_STARS)
        EducationE2eHarness.waitText(device, ZERO_SKILLS_WITH_STARS)

        // 2. Edit learner Name -> "Maya", step Daily goal 1 -> 3 -> 2, and pick Grade 6 (Scholar).
        EducationE2eHarness.scrollUntilVisible(device, LEARNER_SECTION)
        EducationE2eHarness.enterEditTextNear(device, NAME_LABEL, LEARNER_NAME)

        EducationE2eHarness.clickDesc(device, INCREASE_GOAL_DESC)
        EducationE2eHarness.waitText(device, DAILY_GOAL_2)
        assertTrue(
            "Decrease daily goal should enable when goal > 1",
            EducationE2eHarness.isControlEnabled(EducationE2eHarness.waitDesc(device, DECREASE_GOAL_DESC)),
        )
        EducationE2eHarness.clickDesc(device, INCREASE_GOAL_DESC)
        EducationE2eHarness.waitText(device, DAILY_GOAL_3)
        EducationE2eHarness.clickDesc(device, DECREASE_GOAL_DESC)
        EducationE2eHarness.waitText(device, DAILY_GOAL_2)

        EducationE2eHarness.clickDesc(device, GRADE_KINDERGARTEN_DESC)
        EducationE2eHarness.clickText(device, GRADE_6_LABEL)
        EducationE2eHarness.waitDesc(device, GRADE_6_DESC)
        EducationE2eHarness.waitText(device, ACTIVE_BAND_SCHOLAR)

        // 3. Home reflects learner name; Scholar band renders ScholarCourseScreen (description + lesson count).
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, GREETING_MAYA)

        EducationE2eHarness.clickText(device, COURSE_ALGEBRA)
        EducationE2eHarness.waitText(device, ALGEBRA_DESCRIPTION)
        EducationE2eHarness.waitText(device, TWO_LESSONS_LABEL)
        assertNull(
            "Explorer 'Start here' badge must not render in Scholar band",
            device.findObject(By.text(START_HERE_LABEL)),
        )
        EducationE2eHarness.navigateUp(device)
        EducationE2eHarness.waitText(device, GREETING_MAYA)

        // 4. Override band to K-2, relaunch the app, and confirm all edits persisted across restart.
        EducationE2eHarness.openParentSettings(device)
        EducationE2eHarness.clickDesc(device, BAND_AUTO_DESC)
        EducationE2eHarness.clickText(device, BAND_K2_LABEL)
        EducationE2eHarness.waitDesc(device, BAND_K2_DESC)
        EducationE2eHarness.waitText(device, ACTIVE_BAND_K2)

        val relaunched = EducationE2eHarness.relaunch(expectedHomeTitle = GREETING_MAYA)

        // K-2 band override renders ExplorerCoursePage ("Start here") for CoursePage and "My Stickers" for Badges.
        EducationE2eHarness.clickText(relaunched, COURSE_ALGEBRA)
        EducationE2eHarness.waitText(relaunched, START_HERE_LABEL)
        EducationE2eHarness.navigateUp(relaunched)
        EducationE2eHarness.waitText(relaunched, GREETING_MAYA)

        EducationE2eHarness.openBadges(relaunched)
        EducationE2eHarness.waitText(relaunched, STICKERS_TITLE)
        EducationE2eHarness.navigateUp(relaunched)
        EducationE2eHarness.waitText(relaunched, GREETING_MAYA)

        // ParentPage still shows every persisted value; resetting Band override to Automatic restores Scholar.
        EducationE2eHarness.openParentSettings(relaunched)
        EducationE2eHarness.waitText(relaunched, LEARNER_NAME)
        EducationE2eHarness.waitDesc(relaunched, GRADE_6_DESC)
        EducationE2eHarness.waitDesc(relaunched, BAND_K2_DESC)
        EducationE2eHarness.waitText(relaunched, DAILY_GOAL_2)

        EducationE2eHarness.clickDesc(relaunched, BAND_K2_DESC)
        EducationE2eHarness.clickText(relaunched, BAND_AUTO_LABEL)
        EducationE2eHarness.waitDesc(relaunched, BAND_AUTO_DESC)
        EducationE2eHarness.waitText(relaunched, ACTIVE_BAND_SCHOLAR)
        assertEquals(EducationE2eHarness.packageName(), relaunched.currentPackageName)
    }

    private companion object {
        private const val LEARNER_SECTION = "Learner"
        private const val NAME_LABEL = "Name"
        private const val LEARNER_NAME = "Maya"
        private const val GREETING_MAYA = "Hi, Maya"

        private const val GRADE_KINDERGARTEN_DESC = "Grade: Kindergarten"
        private const val GRADE_6_LABEL = "Grade 6"
        private const val GRADE_6_DESC = "Grade: Grade 6"

        private const val BAND_AUTO_LABEL = "Automatic (by grade)"
        private const val BAND_AUTO_DESC = "Band override: Automatic (by grade)"
        private const val BAND_K2_LABEL = "K-2 · Guided Playground"
        private const val BAND_K2_DESC = "Band override: K-2 · Guided Playground"
        private const val ACTIVE_BAND_K2 = "Active band: K-2 · Guided Playground"
        private const val ACTIVE_BAND_SCHOLAR = "Active band: 6-12 · Scholar"

        private const val DECREASE_GOAL_DESC = "Decrease daily goal"
        private const val INCREASE_GOAL_DESC = "Increase daily goal"
        private const val DAILY_GOAL_1 = "Daily goal: 1 activity"
        private const val DAILY_GOAL_2 = "Daily goal: 2 activities"
        private const val DAILY_GOAL_3 = "Daily goal: 3 activities"
        private const val ZERO_SKILLS_WITH_STARS = "0 skills with stars"

        private const val COURSE_ALGEBRA = "Algebra basics"
        private const val ALGEBRA_DESCRIPTION =
            "Foundations of algebra: variables, expressions, and solving equations."
        private const val TWO_LESSONS_LABEL = "2 lessons"
        private const val START_HERE_LABEL = "Start here"
        private const val STICKERS_TITLE = "My Stickers"
    }
}
