package com.vayunmathur.education.intents

import com.vayunmathur.education.data.ContentRepository
import com.vayunmathur.education.data.Deadline
import com.vayunmathur.education.data.Learner
import com.vayunmathur.education.data.SkillProgress
import com.vayunmathur.education.domain.ContentPack
import com.vayunmathur.education.domain.Course
import com.vayunmathur.education.domain.CourseUnit
import com.vayunmathur.education.domain.Exercise
import com.vayunmathur.education.domain.Lesson
import com.vayunmathur.education.domain.NumericQuestion
import com.vayunmathur.education.domain.Prompt
import com.vayunmathur.education.domain.Skill
import com.vayunmathur.education.domain.Subject
import com.vayunmathur.library.intents.education.EducationProgressData
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins the aggregates-only contract of `education_get_progress`. */
class EducationProgressSummaryTest {

    private val longTitle = "C".repeat(200)

    private fun content(): ContentRepository {
        val questions = listOf("s1" to "q1", "s2" to "q2", "s3" to "q3").map { (skill, id) ->
            NumericQuestion(id = id, skillId = skill, prompt = Prompt("SECRET_PROMPT_$id"), answer = 1.0)
        }
        val math = Course(
            id = "c-math", subject = Subject.MATH, title = longTitle, gradeLevel = 4,
            units = listOf(
                CourseUnit(
                    "u-math", "Units",
                    lessons = listOf(Lesson("l-math", "Lessons", exercise = Exercise("ex-math", questionIds = listOf("q1", "q2")))),
                ),
            ),
        )
        val reading = Course(
            id = "c-read", subject = Subject.READING, title = "Reading", gradeLevel = 4,
            units = listOf(
                CourseUnit(
                    "u-read", "Stories",
                    lessons = listOf(Lesson("l-read", "Story", exercise = Exercise("ex-read", questionIds = listOf("q3")))),
                ),
            ),
        )
        return ContentRepository(
            listOf(
                ContentPack(
                    id = "p", name = "Pack",
                    skills = listOf(
                        Skill("s1", Subject.MATH, "One"),
                        Skill("s2", Subject.MATH, "Two"),
                        Skill("s3", Subject.READING, "Three"),
                    ),
                    courses = listOf(math, reading),
                    questions = questions,
                ),
            ),
        )
    }

    private fun build(
        deadlines: List<Deadline> = emptyList(),
        learner: Learner? = Learner(name = "Ada Lovelace", gradeLevel = 4, streakCount = 5, totalStars = 7),
    ): EducationProgressData = EducationProgressSummary.build(
        learner = learner,
        progress = listOf(
            SkillProgress("s1", stars = 3, attempts = 2),
            SkillProgress("s2", stars = 1, attempts = 1),
            SkillProgress("s3", stars = 0, attempts = 2),
            SkillProgress("orphan", stars = 3, attempts = 9),
        ),
        content = content(),
        deadlines = deadlines,
        todayEpochDay = TODAY,
    )

    @Test fun aggregatesPerCourseAndSubject() {
        val data = build()
        assertEquals("Ada", data.learnerFirstName)
        assertEquals("ELEMENTARY", data.band)
        assertEquals(5, data.streakDays)
        assertEquals(7, data.totalStars)
        assertEquals(3, data.totalSkills)
        assertEquals(3, data.skillsStarted)
        assertEquals(1, data.skillsMastered)

        val math = data.courses.single { it.courseId == "c-math" }
        assertEquals(2, math.totalSkills)
        assertEquals(2, math.startedSkills)
        assertEquals(1, math.masteredSkills)
        assertEquals(50, math.completionPercent)
        assertEquals(120, math.title.length)

        val readingSubject = data.subjects.single { it.subject == "READING" }
        assertEquals(1, readingSubject.totalSkills)
        assertEquals(1, readingSubject.startedSkills)
        assertEquals(0, readingSubject.masteredSkills)
        assertEquals(0, readingSubject.completionPercent)
    }

    @Test fun deadlinesAreUpcomingSortedCappedAndTruncated() {
        val deadlines = buildList {
            add(Deadline(moduleType = "COURSE", moduleId = "c-math", dueEpochDay = TODAY - 1, note = "SECRET_NOTE"))
            (0..6).forEach { i ->
                add(Deadline(moduleType = "COURSE", moduleId = "c-read", dueEpochDay = TODAY + 7 - i, note = "SECRET_NOTE"))
            }
            add(Deadline(moduleType = "LESSON", moduleId = "l-math", dueEpochDay = TODAY, note = "SECRET_NOTE"))
        }
        val data = build(deadlines)
        assertEquals(5, data.upcomingDeadlines.size)
        assertEquals(TODAY, data.upcomingDeadlines.first().dueEpochDay)
        assertTrue(data.upcomingDeadlines.all { it.dueEpochDay >= TODAY })
        assertTrue(data.upcomingDeadlines.zipWithNext().all { (a, b) -> a.dueEpochDay <= b.dueEpochDay })
        assertTrue(data.upcomingDeadlines.all { it.title.length <= 120 })
    }

    @Test fun serializedSummaryContainsNoContentOrNotes() {
        val deadlines = listOf(
            Deadline(moduleType = "COURSE", moduleId = "c-math", dueEpochDay = TODAY, note = "SECRET_NOTE"),
        )
        val encoded = Json.encodeToString(EducationProgressData.serializer(), build(deadlines))
        assertFalse(encoded.contains("SECRET_NOTE"), encoded)
        assertFalse(encoded.contains("SECRET_PROMPT"), encoded)
        assertFalse(encoded.contains("\"note\""), encoded)
        assertFalse(encoded.contains("\"content\""), encoded)
        assertFalse(encoded.contains("\"question"), encoded)
        assertFalse(encoded.contains("\"answer"), encoded)
        assertFalse(encoded.contains("\"prompt\""), encoded)
    }

    @Test fun emptyStateIsZeroed() {
        val data = EducationProgressSummary.build(
            learner = null,
            progress = emptyList(),
            content = ContentRepository(emptyList()),
            deadlines = emptyList(),
            todayEpochDay = TODAY,
        )
        assertEquals(0, data.totalSkills)
        assertEquals(0, data.skillsStarted)
        assertTrue(data.courses.isEmpty())
        assertTrue(data.upcomingDeadlines.isEmpty())
        assertEquals(null, data.learnerFirstName)
    }

    private companion object {
        const val TODAY = 20_000L
    }
}
