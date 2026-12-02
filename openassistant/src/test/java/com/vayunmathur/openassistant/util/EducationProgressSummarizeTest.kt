package com.vayunmathur.openassistant.util

import com.vayunmathur.library.intents.education.CourseProgressData
import com.vayunmathur.library.intents.education.EducationProgressData
import com.vayunmathur.library.intents.education.SubjectProgressData
import com.vayunmathur.library.intents.education.UpcomingDeadlineData
import com.vayunmathur.openassistant.platform.summarizeEducationProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Host summarizer for `education_get_progress`: aggregates in, capped text out. */
class EducationProgressSummarizeTest {

    @Test fun summarizesAggregatesAndCapsDeadlinesAndTitles() {
        val longTitle = "T".repeat(200)
        val data = EducationProgressData(
            learnerFirstName = "Ada",
            band = "ELEMENTARY",
            streakDays = 5,
            totalStars = 7,
            totalSkills = 3,
            skillsStarted = 3,
            skillsMastered = 1,
            courses = listOf(CourseProgressData("c-math", longTitle, "MATH", 2, 2, 1, 50)),
            subjects = listOf(SubjectProgressData("MATH", 2, 2, 1, 50)),
            upcomingDeadlines = (1..7).map { UpcomingDeadlineData(longTitle, "COURSE", 20_000L + it) },
        )
        val text = summarizeEducationProgress(data)
        assertTrue(text.contains("1/3 skills mastered"), text)
        assertTrue(text.contains("subject MATH: 1/2 mastered (50%)"), text)
        assertEquals(5, text.lines().count { it.startsWith("deadline ") })
        assertTrue(text.lines().all { it.length <= 200 }, text)
    }

    @Test fun emptySummaryIsOneLine() {
        val text = summarizeEducationProgress(EducationProgressData())
        assertTrue(text.contains("0/0 skills mastered"), text)
    }
}
